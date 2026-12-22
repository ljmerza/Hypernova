package io.github.ljmerza.nebrio.data.term

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.ljmerza.nebrio.data.Caller
import io.github.ljmerza.nebrio.data.Http
import io.github.ljmerza.nebrio.data.Prefs
import io.github.ljmerza.nebrio.data.TtyPass
import io.github.ljmerza.nebrio.data.reply.LinkRules
import io.github.ljmerza.nebrio.data.vt.VtEvent
import io.github.ljmerza.nebrio.data.vt.VtInput
import io.github.ljmerza.nebrio.data.vt.VtKey
import io.github.ljmerza.nebrio.data.vt.VtMods
import io.github.ljmerza.nebrio.data.vt.VtMouse
import io.github.ljmerza.nebrio.data.vt.VtMouseButton
import io.github.ljmerza.nebrio.data.vt.VtMouseEncoding
import io.github.ljmerza.nebrio.data.vt.VtMouseKind
import io.github.ljmerza.nebrio.data.vt.VtMouseMode
import io.github.ljmerza.nebrio.data.vt.VtPoint
import io.github.ljmerza.nebrio.data.vt.VtScreen
import io.github.ljmerza.nebrio.data.vt.VtSelection
import io.github.ljmerza.nebrio.data.vt.VtSnapshot
import io.github.ljmerza.nebrio.data.vt.VtWidthRules
import io.github.ljmerza.nebrio.data.vt.find
import io.github.ljmerza.nebrio.data.vt.select
import io.github.ljmerza.nebrio.data.vt.selectLine
import io.github.ljmerza.nebrio.data.vt.selectWord
import io.github.ljmerza.nebrio.data.vt.textOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONException
import org.json.JSONObject
import java.util.Base64
import kotlin.math.abs

/** What the terminal tells whoever shows it: what the page tells the app over its bridge. */
class TermEvents(
    val state: (cols: Int, rows: Int, windows: Int) -> Unit,
    val closed: () -> Unit,
    val exited: () -> Unit,
    /** Whether the view is away from the latest. */
    val scrolled: (Boolean) -> Unit,
)

/** The narrowest and lowest a terminal is asked to be, as the page's. */
const val TERM_MIN_COLS = 20
const val TERM_MIN_ROWS = 6

/** The text's size in sp, as this device keeps it. */
const val TERM_TEXT_SP = 13f
private const val TEXT_MIN = 8
private const val TEXT_MAX = 28
private const val TEXT_KEY = "termTextSp"

private const val SIZE_WAIT_MS = 60L
private const val FRAME_MS = 16L
/** How long a program may hold the picture (2026) before it's drawn anyway, as xterm.js. */
private const val HOLD_MS = 1000L
private const val WHEEL_LINES = 3
private const val CTRL_END = "\u001b[1;5F"
private const val PG_UP = "\u001b[5~"
private const val PG_DN = "\u001b[6~"

/**
 * A session's live terminal without a screen and without a web view: the socket the page uses (docs/PROTOCOL.md,
 * "Terminal socket") over the route's own client, read into a [VtScreen], with the page's rules for the size, the
 * scrolling and what's sent back. Everything here is called, and everything read, on [scope]'s thread.
 */
@Stable
class TermSession(private val scope: CoroutineScope, private val prefs: Prefs, private val events: TermEvents) {
    private val screen = VtScreen(80, 24, onEvent = ::happened)

    var snapshot: VtSnapshot by mutableStateOf(screen.snapshot())
        private set

    /** The size of the text, chosen with Ctrl + and - and 0 and kept on this device. */
    var textSp: Float by mutableStateOf(prefs.getInt(TEXT_KEY, TERM_TEXT_SP.toInt()).coerceIn(TEXT_MIN, TEXT_MAX).toFloat())
        private set

    /** A window elsewhere holds the size, and this view shows the whole of it, smaller. */
    var following: Boolean by mutableStateOf(false)
        private set

    /** What fits here at [textSp]; 0 until the view has been measured. */
    var fitCols: Int by mutableIntStateOf(0)
        private set
    var fitRows: Int by mutableIntStateOf(0)
        private set

    /** The number of the first line shown, or null at the latest. */
    private var held: Long? by mutableStateOf(null)

    var selection: VtSelection? by mutableStateOf(null)
        private set

    /** What's being looked for, the places it stands, and which of them is shown. */
    var query: String by mutableStateOf("")
        private set
    var found: List<VtSelection> by mutableStateOf(emptyList())
        private set
    var foundAt: Int by mutableIntStateOf(-1)
        private set

    private var socket: WebSocket? = null
    private var queue: PageQueue? = null
    private var open = false
    private var ended = false
    private var disposed = false

    /** Terminal windows elsewhere have it open: they answer the program's questions. */
    private var elsewhere = 0
    private var serverCols = 0
    private var serverRows = 0

    /** The size the socket was opened with. */
    private var asked = 0 to 0

    /** Wheel turns or pages back in a program's own view. */
    private var count = 0
    private var pageLines = 0
    private var away = false

    private var sizing: Job? = null
    private var holding: Job? = null

    private val clock = object : PageClock {
        override fun post(block: () -> Unit) {
            scope.launch { block() }
        }

        override fun postDelayed(ms: Long, block: () -> Unit): () -> Unit {
            val job = scope.launch {
                delay(ms)
                block()
            }
            return { job.cancel() }
        }
    }
    private val pacer: PagePacer = PagePacer(clock, ::deliver)

    // ---- The socket

    /** Lets go of any socket and opens one to [pass], at the size that fits here. */
    fun attach(pass: TtyPass) {
        letGo()
        if (disposed) return
        elsewhere = 0
        serverCols = 0
        serverRows = 0
        following = false
        ended = false
        val cols = fitCols.takeIf { it > 0 } ?: screen.cols
        val rows = fitRows.takeIf { it > 0 } ?: screen.rows
        screen.resize(cols, rows)
        asked = cols to rows
        toLatest()
        publish()
        val next = PageQueue()
        queue = next
        pacer.current(next)
        val request = Request.Builder()
            .url(TtyPass.withCols(pass.link, cols, rows))
            .header(Caller.PROTOCOL_HEADER, Caller.PROTOCOL.toString())
            .build()
        socket = (pass.http ?: Http.plain).newWebSocket(request, Listener(next))
    }

    /** For good: the socket goes, the session goes on. */
    fun close() {
        disposed = true
        sizing?.cancel()
        holding?.cancel()
        letGo()
    }

    private fun letGo() {
        val old = socket ?: return
        socket = null
        queue = null
        pacer.current(null)
        if (open) old.close(1000, null) else old.cancel()
        open = false
    }

    private inner class Listener(private val into: PageQueue) : WebSocketListener() {
        private fun overflow(webSocket: WebSocket) {
            webSocket.cancel()
            into.overflowed()
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            into.opened()
            pacer.wake()
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (!into.bytes(bytes.toByteArray())) overflow(webSocket)
            pacer.wake()
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (!into.text(text)) overflow(webSocket)
            pacer.wake()
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            into.closed(code)
            pacer.wake()
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            into.closed(code)
            pacer.wake()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            into.closed(1006)
            pacer.wake()
        }
    }

    /** What the pacer hands over: one batch a frame, then one picture. */
    private fun deliver(items: List<String>) {
        val from = queue
        for (item in items) {
            // A message may have ended this connection.
            if (queue !== from) break
            val rest = item.substring(1)
            when (item[0]) {
                'o' -> open = true
                'b' -> screen.feed(Base64.getDecoder().decode(rest))
                't' -> message(rest)
                'c' -> {
                    open = false
                    socket = null
                    if (!ended) events.closed()
                }
            }
        }
        publish()
        clock.postDelayed(FRAME_MS) { pacer.took() }
    }

    private fun message(text: String) {
        val m = try {
            JSONObject(text)
        } catch (_: JSONException) {
            return
        }
        when (m.optString("topic")) {
            "tty.screen" -> {
                screen.reset()
                screen.feed(m.optString("contents"))
                toLatest()
                // Claude Code's own view comes down too.
                if (mouseOn()) scroll(CTRL_END)
            }
            "tty.opened" -> {
                screen.widths = if (m.optString("unicode") == "15-graphemes") VtWidthRules.Graphemes else VtWidthRules.Unicode6
                state(m)
            }
            "tty.status" -> state(m)
            "tty.closed" -> {
                ended = true
                events.exited()
            }
        }
    }

    private fun state(m: JSONObject) {
        if (m.has("tty")) elsewhere = m.optInt("tty", 0)
        val cols = m.optInt("width", 0)
        val rows = m.optInt("height", 0)
        if (cols > 0 && rows > 0) {
            val first = serverCols == 0
            serverCols = cols
            serverRows = rows
            // The holder took the size asked for and the view has changed since: that's no window's size to follow.
            if (first && asked == cols to rows && (fitCols != cols || fitRows != rows)) resize(fitCols, fitRows, tell = true)
            else follow()
        }
        events.state(cols, rows, elsewhere)
    }

    private fun publish() {
        val next = screen.snapshot()
        if (screen.modes.synchronized) {
            if (holding == null) {
                holding = scope.launch {
                    delay(HOLD_MS)
                    holding = null
                    shown(screen.snapshot(evenIfHeld = true))
                }
            }
        } else {
            holding?.cancel()
            holding = null
        }
        shown(next)
    }

    private fun shown(next: VtSnapshot) {
        val before = snapshot
        if (next === before) return
        if (next.modes.alternateScreen != before.modes.alternateScreen) {
            count = 0
            pageLines = 0
            held = null
            selection = null
        }
        snapshot = next
        if (query.isNotEmpty()) search(keep = found.getOrNull(foundAt))
        tellAway()
    }

    private fun happened(event: VtEvent) {
        // A clipboard ask is never obeyed, and a title and a bell aren't shown: as the page. Questions are answered
        // only where no terminal window elsewhere answers them.
        if (event is VtEvent.Reply && elsewhere == 0) send(event.text.toByteArray())
    }

    private fun send(bytes: ByteArray) {
        if (open) socket?.send(bytes.toByteString())
    }

    private fun say(message: JSONObject) {
        if (open) socket?.send(message.toString())
    }

    private fun scroll(data: String) = say(JSONObject().put("topic", "scroll").put("data", data))

    // ---- The size

    /** What fits here at [textSp], as the view measured it. A new one is told the server, unless it's being followed. */
    fun fit(cols: Int, rows: Int) {
        val c = maxOf(TERM_MIN_COLS, cols)
        val r = maxOf(TERM_MIN_ROWS, rows)
        if (c == fitCols && r == fitRows) return
        fitCols = c
        fitRows = r
        if (following) follow() else resize(c, r, tell = true)
        publish()
    }

    /** Takes the server's size, shrunk to fit, where it isn't what fits here. */
    private fun follow() {
        if (serverCols == 0 || fitCols == 0) return
        following = serverCols != fitCols || serverRows != fitRows
        resize(if (following) serverCols else fitCols, if (following) serverRows else fitRows, tell = false)
    }

    private fun resize(cols: Int, rows: Int, tell: Boolean) {
        if (screen.cols != cols || screen.rows != rows) {
            screen.resize(cols, rows)
            // The lines' numbers no longer mean the same words.
            held = null
            selection = null
        }
        if (!tell) return
        sizing?.cancel()
        sizing = scope.launch {
            delay(SIZE_WAIT_MS)
            // Told once a drag of the pane's line rests, not at each step of it.
            // And not before the server has said its size: a window elsewhere may hold it.
            if (!following && serverCols != 0 && (fitCols != serverCols || fitRows != serverRows)) {
                serverCols = fitCols
                serverRows = fitRows
                say(JSONObject().put("topic", "tty.sized").put("width", fitCols).put("height", fitRows))
            }
        }
    }

    /** The size back for this view: before a key, typed words or a paste. */
    private fun takeBack() {
        if (!following) return
        following = false
        resize(fitCols, fitRows, tell = true)
        publish()
    }

    /** Ctrl with + (1), - (-1) or 0 (0). */
    fun zoom(step: Int) {
        val next = if (step == 0) TERM_TEXT_SP.toInt() else (textSp.toInt() + step).coerceIn(TEXT_MIN, TEXT_MAX)
        takeBack()
        textSp = next.toFloat()
        prefs.edit().putInt(TEXT_KEY, next).apply()
    }

    // ---- Typing

    private fun prepare() {
        takeBack()
        latest(typing = true)
        selection = null
    }

    fun key(key: VtKey, mods: VtMods) {
        if (!open) return
        val bytes = VtInput.key(key, mods, screen.modes) ?: return
        prepare()
        send(bytes)
    }

    /** A key of the phone's key row. */
    fun key(key: TermKey) {
        if (!open) return
        prepare()
        send(VtInput.key(key, screen.modes))
    }

    fun type(text: String, alt: Boolean = false) = key(VtKey.Typed(text), VtMods(alt = alt))

    /** Whether [text] has to be asked about first: several lines, into a program that would run each as typed. */
    fun pasteAsks(text: String): Boolean = !screen.modes.bracketedPaste && text.any { it == '\n' || it == '\r' }

    fun paste(text: String) {
        if (!open || text.isEmpty()) return
        prepare()
        send(VtInput.paste(text, screen.modes))
    }

    // ---- Scrolling

    private fun mouseOn() = screen.modes.mouse >= VtMouseMode.Click

    /** The number of the first line shown. */
    val top: Long get() = held?.coerceIn(snapshot.firstLine, snapshot.screenLine) ?: snapshot.screenLine

    private fun toLatest() {
        held = null
        count = 0
        pageLines = 0
        selection = null
        tellAway()
    }

    private fun tellAway() {
        val now = top < snapshot.screenLine || count > 0
        if (now != away) {
            away = now
            events.scrolled(now)
        }
    }

    private fun show(line: Long) {
        held = line.coerceAtLeast(snapshot.firstLine).takeIf { it < snapshot.screenLine }
        tellAway()
    }

    /** Back to the latest, a program's own view too. */
    fun latest() = latest(typing = false)

    private fun latest(typing: Boolean) {
        held = null
        // Typing brings the program's view down by itself.
        if (!typing && count > 0) {
            if (mouseOn()) scroll(CTRL_END) else repeat(count) { scroll(PG_DN) }
        }
        count = 0
        pageLines = 0
        tellAway()
    }

    /** Notches of the wheel, positive back in time, over the screen's cell [col], [row]. */
    fun wheel(notches: Int, col: Int, row: Int, mods: VtMods) {
        if (notches == 0) return
        val modes = screen.modes
        when {
            mouseOn() -> {
                val button = if (notches > 0) VtMouseButton.WheelUp else VtMouseButton.WheelDown
                val bytes = VtInput.mouse(VtMouse(VtMouseKind.Press, button, col, row, mods), modes) ?: return
                repeat(abs(notches)) {
                    // The daemon takes only SGR reports as a scroll, which leaves the size alone.
                    if (modes.mouseEncoding == VtMouseEncoding.Sgr) scroll(String(bytes)) else send(bytes)
                }
                count = (count + notches).coerceAtLeast(0)
            }
            modes.alternateScreen -> {
                val per = maxOf(1, screen.rows - 2)
                pageLines += notches * WHEEL_LINES
                while (pageLines >= per) {
                    scroll(PG_UP)
                    count++
                    pageLines -= per
                }
                while (pageLines <= -per) {
                    scroll(PG_DN)
                    count = (count - 1).coerceAtLeast(0)
                    pageLines += per
                }
            }
            else -> show(top - notches * WHEEL_LINES)
        }
        tellAway()
    }

    /** One line of the history, for a drag past the top or bottom. */
    fun nudge(lines: Int) {
        if (!snapshot.modes.alternateScreen) show(top + lines)
    }

    // ---- Selecting, copying, links

    /** A drag from [from] to [to]; [unit] 2 takes words and 3 lines. */
    fun select(from: VtPoint, to: VtPoint, unit: Int = 1) {
        val s = snapshot
        selection = when (unit) {
            1 -> if (from == to) null else s.select(from, to)
            else -> {
                val a = if (unit == 2) s.selectWord(from) else s.selectLine(from)
                val b = if (unit == 2) s.selectWord(to) else s.selectLine(to)
                VtSelection(minOf(a.start, b.start), maxOf(a.end, b.end))
            }
        }
    }

    fun clearSelection() {
        selection = null
    }

    fun selectedText(): String? = selection?.let { snapshot.textOf(it) }?.takeIf { it.isNotEmpty() }

    /** The address at a cell that may be opened: one the program marked, else one written there. */
    fun linkAt(at: VtPoint): String? {
        val s = snapshot
        val marked = s.line(at.line)?.style(at.col)?.link?.uri
        val url = marked ?: written(s, at) ?: return null
        return linkToOpen(url) { LinkRules.target(it) == LinkRules.Target.Never }
    }

    private fun written(s: VtSnapshot, at: VtPoint): String? {
        var first = at.line
        while (s.line(first - 1)?.wrapped == true) first--
        val text = StringBuilder()
        var here = -1
        var line = first
        while (true) {
            val row = s.line(line) ?: break
            for (col in 0 until s.cols) {
                if (row.width(col) == 0) continue
                if (line == at.line && col <= at.col) here = text.length
                text.append(row.text(col).ifEmpty { " " })
            }
            if (!row.wrapped) break
            line++
        }
        return URL.findAll(text).firstOrNull { here in it.range }?.value
    }

    // ---- Finding

    /** Looks for [words], from the newest place. */
    fun find(words: String) {
        query = words
        search(keep = null)
        reveal()
    }

    /** The next place further back, or with [newer] the one after. */
    fun findNext(newer: Boolean = false) {
        if (found.isEmpty()) return
        foundAt = (foundAt + if (newer) 1 else -1).mod(found.size)
        reveal()
    }

    private fun search(keep: VtSelection?) {
        found = if (query.isEmpty()) emptyList() else snapshot.find(query)
        foundAt = found.indexOfLast { keep == null || it.start <= keep.start }
        if (foundAt < 0) foundAt = found.lastIndex
    }

    private fun reveal() {
        val at = found.getOrNull(foundAt) ?: return
        val line = at.start.line
        if (line < top || line >= top + snapshot.rows) show(line - snapshot.rows / 2)
    }

    private companion object {
        /** An address written in the text, as the page finds one. */
        val URL = Regex("""https?://[^\s"'!*(){}|\\^<>`]*[^\s"':,.!?{}|\\^~\[\]`()<>]""", RegexOption.IGNORE_CASE)
    }
}
