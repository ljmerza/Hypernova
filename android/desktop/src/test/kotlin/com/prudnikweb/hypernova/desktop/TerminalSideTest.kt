package com.prudnikweb.hypernova.desktop

import androidx.compose.runtime.remember
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.term.TermEvents
import com.prudnikweb.hypernova.data.term.TermSession
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.refusal
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.main
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.BOX_TAG
import com.prudnikweb.hypernova.desktop.ui.CHAT_TAG
import com.prudnikweb.hypernova.desktop.ui.ChatKeys
import com.prudnikweb.hypernova.desktop.ui.LIST_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.ui.term.VtCellSize
import com.prudnikweb.hypernova.ui.term.VtActions
import com.prudnikweb.hypernova.ui.term.VtCells
import com.prudnikweb.hypernova.ui.term.VtView
import com.prudnikweb.hypernova.ui.term.vtRowsLaidOut
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

private const val ESC = "\u001b"

/**
 * The server's end of one session's terminal socket (docs/PROTOCOL.md, "Terminal socket"): on joining it says
 * `tty.opened` and draws [screen]; what the client sends is kept.
 */
private class TtyServer(private val d: FakeDaemon, val session: String, val tty: String) {
    @Volatile var screen = ""
    /** The terminal's size as the server says it; null: what the client asked for. */
    @Volatile var size: Pair<Int, Int>? = null
    /** Says nothing on joining until [greet]. */
    @Volatile var quiet = false
    /** How many terminal windows have it open. */
    @Volatile var windows = 0
    val urls = CopyOnWriteArrayList<String>()
    val headers = CopyOnWriteArrayList<String?>()
    val sockets = CopyOnWriteArrayList<WebSocket>()
    private val bytes = StringBuilder()
    val texts = CopyOnWriteArrayList<JSONObject>()
    @Volatile var closed = 0

    /** Everything typed, as text. */
    fun typed(): String = synchronized(bytes) { bytes.toString() }
    fun forget() {
        synchronized(bytes) { bytes.setLength(0) }
        texts.clear()
    }
    fun sized(): List<Pair<Int, Int>> = texts.filter { it.getString("topic") == "tty.sized" }.map { it.getInt("width") to it.getInt("height") }
    fun scrolls(): List<String> = texts.filter { it.getString("topic") == "scroll" }.map { it.getString("data") }
    fun asked(): Pair<Int, Int> {
        val q = urls.last().substringAfter('?').split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        return q.getValue("width").toInt() to q.getValue("height").toInt()
    }

    fun install() {
        d.ok("POST", "/api/chats/$session/tty", JSONObject().put("ttyRef", tty).put("link", "/api/ttys/$tty/live?pass=once"))
        d.on("GET", "/api/ttys/$tty/live") { r ->
            urls += r.path
            headers += r.headers["protocol"]
            MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    sockets += webSocket
                    if (!quiet) greet()
                }
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    synchronized(this@TtyServer.bytes) { this@TtyServer.bytes.append(bytes.utf8()) }
                }
                override fun onMessage(webSocket: WebSocket, text: String) { texts += JSONObject(text) }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    closed++
                    webSocket.close(1000, null)
                }
            })
        }
    }

    fun greet() {
        val (w, h) = size ?: asked()
        say(
            JSONObject().put("topic", "tty.opened").put("v", 1).put("id", tty).put("unicode", "15-graphemes")
                .put("width", w).put("height", h).put("tty", windows).put("handsetCols", 1).put("isRunning", true),
        )
        say(JSONObject().put("topic", "tty.screen").put("contents", screen))
    }

    fun print(text: String) { sockets.last().send(text.encodeUtf8()) }
    fun say(message: JSONObject) { sockets.last().send(message.toString()) }
}

private class ClipDesk : DeskActions {
    @Volatile var held: String? = null
    val copied = CopyOnWriteArrayList<String>()
    val browsed = CopyOnWriteArrayList<String>()
    override fun openFolder(folder: File) = false
    override fun copy(text: String) { copied += text }
    override fun browse(url: String): Boolean { browsed += url; return true }
    override fun pasteText(): String? = held
}

/** A session's live terminal in the window, through the real screen and hub over real mutual TLS (docs/PLATFORMS.md, "Live terminal"). */
@OptIn(ExperimentalTestApi::class)
class TerminalSideTest {
    private lateinit var d: FakeDaemon
    private lateinit var one: TtyServer
    private lateinit var two: TtyServer
    private val desk = ClipDesk()
    private var before: DeskActions? = null

    private val first = "Stream invoice exports"
    private val second = "Landing page copy"

    private fun withTty(id: String, title: String, tty: String) = session(id, state = "busy", title = title) {
        put("workspaceName", "ledger").put("tty", JSONObject().put("ref", tty).put("computerCols", 0).put("handsetCols", 0))
    }

    @Before fun fresh() {
        DesktopRig.allowSlowCpu()
        DesktopRig.reset()
        main {
            before = shell.desk
            shell.desk = desk
        }
        // Kept from one test to the next in the class's one home.
        DesktopRig.platform.storage.prefs("window").edit().remove("termTextSp").apply()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(withTty("s1", first, "t1"), withTty("s2", second, "t2")))
        one = TtyServer(d, "s1", "t1").also { it.install(); it.screen = "first terminal\r\n$ " }
        two = TtyServer(d, "s2", "t2").also { it.install(); it.screen = "second terminal\r\n$ " }
    }

    @After fun tearDown() {
        DesktopRig.reset()
        main { before?.let { shell.desk = it } }
        d.close()
    }

    private fun run(width: Int = 1600, height: Int = 900, block: ComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = width, height = height) {
            setContent { RootScreen(shell, reduced = true) }
            pairedWith(d)
            until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 2 }
            waitForIdle()
            block()
        }

    private fun ComposeUiTest.ctrl(k: Key, shift: Boolean = false) {
        onAllNodes(isRoot()).onLast().performKeyInput {
            withKeyDown(Key.CtrlLeft) { if (shift) withKeyDown(Key.ShiftLeft) { pressKey(k) } else pressKey(k) }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.key(k: Key) {
        onAllNodes(isRoot()).onLast().performKeyInput { pressKey(k) }
        waitForIdle()
    }

    /** As a person does: the session, its sheet, "Open the terminal". */
    private fun ComposeUiTest.open(name: String = first) {
        choose(name)
        fromSheet()
    }

    /** The sheet's "Session" tab has it, under where the session runs. */
    private fun ComposeUiTest.fromSheet() {
        ctrl(Key.I)
        onNodeWithText(DesktopStrings.getString(Str.session_sheet_title)).performClick()
        waitForIdle()
        onNodeWithText("Open the terminal").performScrollTo().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.term() = onNodeWithTag("vt")
    private fun ComposeUiTest.there(tag: String) = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.seen(): String =
        onAllNodes(hasTestTag("vt")).fetchSemanticsNodes().firstOrNull()
            ?.config?.getOrElseNullable(SemanticsProperties.ContentDescription) { null }?.joinToString("\n").orEmpty()
    private fun ComposeUiTest.sees(words: String) = until("\"$words\" drawn, not \"${seen()}\"") { words in seen() }
    private fun ComposeUiTest.cell(): VtCellSize = term().fetchSemanticsNode().config[VtCells]
    /** The middle of the cell at [col], [row], in the terminal. */
    private fun ComposeUiTest.at(col: Int, row: Int) = cell().let { Offset((col + 0.5f) * it.width, (row + 0.5f) * it.height) }
    private fun ComposeUiTest.arrives(what: String, server: TtyServer = one) = until("\"$what\" typed, not \"${server.typed()}\"") { what in server.typed() }

    private fun ComposeUiTest.opened(): ComposeUiTest {
        open()
        sees("first terminal")
        return this
    }

    private fun recorded() = File("../../daemon/test/fixtures/suggestion-screens/box-2.1.322.ansi").readText()

    // ---- Opening, the screen, the wire (points 2, 3, 7)

    @Test fun itOpensFromTheSheetAndShowsARecordedClaudeScreen() = run {
        one.screen = recorded()
        one.size = 100 to 34
        one.windows = 1
        open()
        sees("Claude Code v2.1.322")
        sees("check if the tests pass now")
        assertEquals("2", one.headers.single())
        val socket = d.requests.last { it.bare == "/api/ttys/t1/live" }
        assertTrue("over mutual TLS with this computer's certificate", socket.overLan && socket.clientCert != null)
        assertTrue("pass=once" in socket.path && "width=" in socket.path && "height=" in socket.path)
        assertEquals(1, d.count("POST", "/api/chats/s1/tty"))
        onAllNodes(hasText("A session's live terminal is on your phone.")).fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
    }

    @Test fun besideTheChatWhereThereIsRoomAndItFillsTheWindowAndBack() = run {
        opened()
        assertTrue("the chat stays beside it", there(CHAT_TAG))
        val narrow = cell().cols
        onNodeWithText("Fill window").performClick()
        waitForIdle()
        assertFalse(there(CHAT_TAG))
        assertFalse(there(LIST_TAG))
        until("more columns") { cell().cols > narrow }
        until("the server told") { one.sized().any { it.first > narrow } }
        onNodeWithText("Leave full window").performClick()
        waitForIdle()
        assertTrue(there(CHAT_TAG))
        assertTrue(there(LIST_TAG))
        assertEquals("the same connection all along", 1, one.sockets.size)
    }

    @Test fun inTheChatsPlaceWhereThereIsNoRoom() = run(width = 900, height = 700) {
        opened()
        assertFalse(there(CHAT_TAG))
        assertTrue(there(LIST_TAG))
    }

    @Test fun closingItLeavesTheSessionRunning() = run {
        opened()
        onNodeWithText("Close").performClick()
        waitForIdle()
        assertFalse(there("vt"))
        until("the socket closed") { one.closed == 1 }
        assertTrue(d.requests.none { it.method == "DELETE" || it.bare.endsWith("/stop") || it.bare.endsWith("/interrupt") })
        assertTrue(there(CHAT_TAG))
    }

    @Test fun aDropReconnectsAndDrawsAgain() = run {
        opened()
        one.screen = "drawn a second time"
        one.sockets.last().close(1011, "unavailable")
        sees("drawn a second time")
        assertEquals(2, d.count("POST", "/api/chats/s1/tty"))
        assertFalse("first terminal" in seen())
    }

    @Test fun twoSessionsAreKeptApart() = run {
        opened()
        choose(second)
        assertFalse("its terminal isn't the next one's", there("vt"))
        fromSheet()
        sees("second terminal")
        assertFalse("first terminal" in seen())
        key(Key.DirectionUp)
        arrives("$ESC[A", two)
        assertEquals("", one.typed())
        until("the first one's socket closed") { one.closed == 1 }
    }

    @Test fun itIsClosedForGoodWhenTheSessionEnds() = run {
        opened()
        one.say(JSONObject().put("topic", "tty.closed").put("exitStatus", 0))
        one.sockets.last().close(1000, "ended")
        until("over") { onAllNodes(hasText("The session is over.")).fetchSemanticsNodes().isNotEmpty() }
        mainClock.advanceTimeBy(10_000)
        waitForIdle()
        assertEquals(1, d.count("POST", "/api/chats/s1/tty"))
        onNodeWithText("Back").performClick()
        waitForIdle()
        assertFalse(there("vt"))
    }

    @Test fun aSizeHeldByAWindowElsewhereIsFollowedAndTakenBackByTyping() = run {
        one.size = 150 to 40
        one.windows = 1
        opened()
        until("the window's size") { cell().cols == 150 && cell().rows == 40 }
        assertTrue("only watching resizes nothing", one.sized().isEmpty())
        key(Key.Enter)
        arrives("\r")
        until("this view's size back") { one.sized().isNotEmpty() && cell().cols < 150 }
    }

    @Test fun nothingIsResizedBeforeTheServerHasSaidItsSize() = run {
        one.quiet = true
        one.size = 150 to 40
        one.windows = 1
        open()
        until("connected") { one.sockets.size == 1 }
        val before = cell().cols
        onNodeWithText("Fill window").performClick()
        until("more columns") { cell().cols > before }
        mainClock.advanceTimeBy(500)
        waitForIdle()
        assertTrue("told ${one.sized()} while a window may hold it", one.sized().isEmpty())
        one.greet()
        until("the window's size") { cell().cols == 150 }
        assertTrue(one.sized().isEmpty())
    }

    @Test fun questionsAreAnsweredOnlyWithNoWindowElsewhereAndAClipboardAskIsNeverObeyed() = run {
        opened()
        one.print("$ESC]52;c;aGVsbG8=\u0007$ESC[5n")
        arrives("$ESC[0n")
        assertTrue(desk.copied.isEmpty())
        one.say(JSONObject().put("topic", "tty.status").put("tty", 1))
        one.forget()
        one.print("$ESC[5n and after")
        sees("and after")
        key(Key.Enter)
        arrives("\r")
        assertFalse("$ESC[0n" in one.typed())
    }

    @Test fun aHeldPictureIsShownAfterASecond() = run {
        opened()
        one.print("$ESC[?2026h\r\nnever let go")
        sees("never let go")
    }

    @Test fun textLeftInTheTerminalOffersToOpenIt() = run {
        d.on("POST", "/api/chats/s1/say") { refusal(409, "unsent_text", "Unsent text") { put("unsentText", "half a command") } }
        choose(first)
        onNodeWithTag(BOX_TAG).performTextInput("hello")
        key(Key.Enter)
        until("the card") { onAllNodes(hasText("half a command")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Open the terminal").performClick()
        sees("first terminal")
    }

    // ---- The keyboard and the mouse (point 4)

    @Test fun everyKeyGoesToItWhileItHasThem() = run {
        opened()
        term().assertIsFocused()
        for ((k, sent) in listOf(
            Key.Escape to ESC, Key.DirectionUp to "$ESC[A", Key.DirectionDown to "$ESC[B", Key.DirectionLeft to "$ESC[D",
            Key.DirectionRight to "$ESC[C", Key.Tab to "\t", Key.Enter to "\r", Key.Backspace to "\u007f", Key.PageUp to "$ESC[5~",
        )) {
            one.forget()
            key(k)
            until("$k sent, not \"${one.typed()}\"") { one.typed() == sent }
        }
        assertTrue("Escape didn't close it", there("vt"))
        term().assertIsFocused()
        one.forget()
        ctrl(Key.I)
        arrives("\t")
        assertTrue("Ctrl+I didn't open the sheet", there("vt"))
        one.forget()
        ctrl(Key.K)
        arrives("\u000b")
    }

    @Test fun lettersAreTyped() = run {
        opened()
        term().performKeyInput {
            pressKey(Key.L)
            pressKey(Key.S)
        }
        arrives("ls")
    }

    /** A real keyboard's typing is AWT's KEY_TYPED, which the injected keys of these tests aren't. */
    @OptIn(InternalComposeUiApi::class)
    @Test fun whatAwtSaysWasTypedIsTyped() {
        fun typed(id: Int, c: Char): String? = DesktopUiPlatform.input.typedText(
            KeyEvent(
                Key.Unknown, KeyEventType.Unknown, codePoint = c.code,
                nativeEvent = java.awt.event.KeyEvent(javax.swing.JPanel(), id, 0L, 0, java.awt.event.KeyEvent.VK_UNDEFINED, c),
            ),
        )
        val typing = java.awt.event.KeyEvent.KEY_TYPED
        assertEquals("é", typed(typing, 'é'))
        assertEquals(" ", typed(typing, ' '))
        for (control in listOf('\n', '\t', '\b', '\u001b', '\u007f', '\u0003')) assertEquals(null, typed(typing, control))
        val rocket = "🚀"
        assertEquals(null, typed(typing, rocket[0]))
        assertEquals(rocket, typed(typing, rocket[1]))
    }

    @Test fun ctrlCCopiesASelectionAndElseGoesThrough() = run {
        opened()
        ctrl(Key.C)
        arrives("\u0003")
        one.forget()
        term().performMouseInput {
            moveTo(at(0, 0))
            press()
            moveTo(at(4, 0))
            release()
        }
        waitForIdle()
        ctrl(Key.C)
        until("copied") { desk.copied.lastOrNull() == "first" }
        assertEquals("", one.typed())
        // The selection is spent: the next one goes through.
        ctrl(Key.C)
        arrives("\u0003")
    }

    @Test fun doubleClickTakesAWordAndTripleALine() = run {
        opened()
        term().performMouseInput { doubleClick(at(8, 0)) }
        waitForIdle()
        ctrl(Key.C, shift = true)
        until("the word") { desk.copied.lastOrNull() == "terminal" }
        mainClock.advanceTimeBy(1000)
        term().performMouseInput {
            click(at(2, 0))
            advanceEventTime(50)
            click(at(2, 0))
            advanceEventTime(50)
            click(at(2, 0))
        }
        waitForIdle()
        ctrl(Key.C, shift = true)
        until("the line") { desk.copied.lastOrNull() == "first terminal" }
    }

    @Test fun ctrlShiftVPastes() = run {
        opened()
        desk.held = "git status"
        ctrl(Key.V, shift = true)
        arrives("git status")
    }

    @Test fun theWheelScrollsBack() = run {
        one.screen = (1..200).joinToString("\r\n") { "line $it" }
        open()
        sees("line 200")
        term().performMouseInput { scroll(-10f) }
        until("scrolled") { "line 200" !in seen() }
        assertEquals("", one.typed())
        assertTrue(one.scrolls().isEmpty())
        onNodeWithText("Back to latest").performClick()
        sees("line 200")
    }

    @Test fun theWheelGoesToAProgramThatAskedForTheMouse() = run {
        one.screen = "$ESC[?1049h$ESC[?1000h$ESC[?1006hfull screen"
        open()
        sees("full screen")
        one.forget()
        term().performMouseInput {
            moveTo(at(2, 1))
            scroll(-1f)
        }
        until("a wheel report, not ${one.scrolls()}") { "$ESC[<64;3;2M" in one.scrolls() }
        assertEquals("", one.typed())
    }

    @Test fun ctrlShiftFFinds() = run {
        one.screen = "needle at the top\r\n" + (1..200).joinToString("\r\n") { "line $it" }
        open()
        sees("line 200")
        ctrl(Key.F, shift = true)
        onNodeWithTag("term-find").performTextInput("needle")
        sees("needle at the top")
        onNodeWithText("1 of 1").assertIsDisplayed()
        assertEquals("the found word is marked", Color(0xFF2F7A4A), term().captureToImage().toPixelMap()[0, 0])
        key(Key.Escape)
        assertFalse(there("term-find"))
        term().assertIsFocused()
        assertEquals("", one.typed())
    }

    @Test fun ctrlPlusMinusAndZeroChangeTheTextsSizeAndItIsKept() = run {
        opened()
        val start = cell()
        ctrl(Key.Equals)
        ctrl(Key.Equals)
        until("bigger") { cell().textSp == start.textSp + 2 && cell().cols < start.cols }
        until("the server told") { one.sized().lastOrNull() == cell().cols to cell().rows }
        assertEquals((start.textSp + 2).toInt(), DesktopRig.platform.storage.prefs("window").getInt("termTextSp", 0))
        ctrl(Key.Minus)
        until("one smaller") { cell().textSp == start.textSp + 1 }
        ctrl(Key.Zero)
        until("as at first") { cell() == start }
        assertEquals("", one.typed())
    }

    @Test fun theWindowsOwnZoomGivesWayWhileTheTerminalHasTheKeys() = run {
        assertFalse(ChatKeys.terminalHasKeys)
        opened()
        assertTrue(ChatKeys.terminalHasKeys)
        assertEquals(null, windowZoomKey(Key.Equals, ctrl = true, alt = false, meta = false, terminalHasKeys = ChatKeys.terminalHasKeys))
        onNodeWithText("Give keys back to the window").performClick()
        waitForIdle()
        assertEquals(ZoomKey.In, windowZoomKey(Key.Equals, ctrl = true, alt = false, meta = false, terminalHasKeys = ChatKeys.terminalHasKeys))
    }

    @Test fun theKeysCanBeGivenBackWithTheMouseAndItSaysWhoHasThem() = run {
        opened()
        onNodeWithText("Keys go to the terminal.").assertIsDisplayed()
        val placed = term().fetchSemanticsNode().boundsInRoot
        onNodeWithText("Give keys back to the window").performClick()
        waitForIdle()
        term().assertIsNotFocused()
        onNodeWithText("Keys go to the window. Click the terminal to type in it.").assertIsDisplayed()
        assertEquals("nothing moved", placed, term().fetchSemanticsNode().boundsInRoot)
        one.forget()
        key(Key.Escape)
        assertFalse("Escape is the window's again, and puts the pane away", there("vt"))
        assertEquals("", one.typed())
    }

    // ---- Points 5, 6 and 1

    @Test fun thePhonesKeyRowIsNotDrawn() = run {
        opened()
        for (word in listOf("Esc", "Ctrl", "Paste", "⇧Tab")) {
            onAllNodes(hasText(word)).fetchSemanticsNodes().indices.forEach { onAllNodes(hasText(word))[it].assertIsNotDisplayed() }
        }
    }

    @Test fun aPasteOfSeveralLinesAsksFirstWithoutBracketedPaste() = run {
        opened()
        desk.held = "rm one\nrm two"
        ctrl(Key.V, shift = true)
        onNodeWithText("Paste more than one line?").assertIsDisplayed()
        assertEquals("", one.typed())
        onNodeWithText("Paste lines").performClick()
        arrives("rm one\rrm two")
        one.forget()
        one.print("$ESC[?2004h ready")
        sees("ready")
        ctrl(Key.V, shift = true)
        arrives("$ESC[200~rm one\rrm two$ESC[201~")
        onAllNodes(hasText("Paste more than one line?")).fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
    }

    @Test fun aLinkOpensUnderCtrlClickAndAsksFirst() = run {
        one.screen = "see https://example.com/a now\r\n$ESC]8;;https://example.com/marked$ESC\\the docs$ESC]8;;$ESC\\"
        open()
        sees("the docs")
        term().performMouseInput { click(at(6, 0)) }
        waitForIdle()
        onAllNodes(hasText("Open this link?")).fetchSemanticsNodes().let { assertTrue("a plain click opens nothing", it.isEmpty()) }
        for ((row, url) in listOf(0 to "https://example.com/a", 1 to "https://example.com/marked")) {
            term().performKeyInput { keyDown(Key.CtrlLeft) }
            term().performMouseInput { click(at(6, row)) }
            term().performKeyInput { keyUp(Key.CtrlLeft) }
            waitForIdle()
            onNodeWithText("Open this link?").assertIsDisplayed()
            assertTrue(desk.browsed.isEmpty() || desk.browsed.size == row)
            onNodeWithText("Open").performClick()
            until("$url opened, not ${desk.browsed}") { desk.browsed.lastOrNull() == url }
        }
    }

    @Test fun boxAndBlockCharactersFillTheirCellsWithoutGaps() = run {
        one.screen = "$ESC[?25l────────────\r\n████████████\r\n│\r\n│\r\n│"
        open()
        sees("████")
        val c = cell()
        val pixels = term().captureToImage().toPixelMap()
        val ground = pixels[pixels.width - 3, pixels.height - 3]
        val across = 0 until c.width * 12
        val line = (0 until c.height).filter { y -> pixels[c.width / 2, y] != ground }
        assertTrue("a line is drawn", line.isNotEmpty())
        assertTrue("no gap across the line", across.all { pixels[it, line.first()] != ground })
        for (y in c.height until c.height * 2) assertTrue("no gap in the block at row $y", across.all { pixels[it, y] != ground })
        val down = (0 until c.width).filter { x -> pixels[x, c.height * 2 + c.height / 2] != ground }
        assertTrue(down.isNotEmpty())
        for (y in c.height * 2 until c.height * 5) assertTrue("no gap down the line at $y", pixels[down.first(), y] != ground)
    }

    @Test fun onlyWhatChangedIsLaidOutAgain() = run {
        one.screen = (1..20).joinToString("\r\n") { "line $it" }
        open()
        sees("line 20")
        render("terminal-laid")
        val before = vtRowsLaidOut
        assertTrue(before > 0)
        one.print(" more")
        sees("line 20 more")
        render("terminal-laid")
        assertEquals("one row changed", 1, vtRowsLaidOut - before)
    }

    @Test fun theCursorHasTheShapeTheProgramAskedFor() = run {
        opened()
        /** Which of the cell's left edge, foot and middle the cursor paints. */
        fun painted(shape: Int): List<Boolean> {
            one.print("$ESC[$shape q$ESC[H$ESC[2Jshape $shape\r\n")
            sees("shape $shape")
            val c = cell()
            val pixels = term().captureToImage().toPixelMap()
            val ground = pixels[pixels.width - 3, pixels.height - 3]
            return listOf(Offset(0f, c.height / 2f), Offset(c.width / 2f, c.height - 1f), Offset(c.width / 2f, c.height / 2f))
                .map { pixels[it.x.toInt(), c.height + it.y.toInt()] != ground }
        }
        assertEquals("a block", listOf(true, true, true), painted(2))
        assertEquals("an underline", listOf(true, true, false), painted(4).let { listOf(true, it[1], it[2]) })
        assertEquals("a bar", listOf(true, false, false), painted(6).let { listOf(it[0], false, it[2]) })
    }

    @Test fun theCursorBlinksWhileTheTerminalHasTheKeys() {
        DesktopRig.shell
        runDesktopComposeUiTest(width = 400, height = 200) {
            lateinit var session: TermSession
            val focus = FocusRequester()
            mainClock.autoAdvance = false
            setContent {
                val scope = rememberCoroutineScope()
                session = remember { TermSession(scope, DesktopRig.platform.storage.prefs("window"), TermEvents({ _, _, _ -> }, {}, {}, {})) }
                VtView(session, VtActions({}, {}, {}, {}, {}), focus)
            }
            mainClock.advanceTimeBy(100)
            runOnIdle { focus.requestFocus() }
            mainClock.advanceTimeBy(100)
            fun leftEdge() = onNodeWithTag("vt").captureToImage().toPixelMap().let { it[0, 5] }
            val lit = leftEdge()
            mainClock.advanceTimeBy(550)
            val out = leftEdge()
            mainClock.advanceTimeBy(550)
            assertTrue("it goes out", lit != out)
            assertEquals("and comes back", lit, leftEdge())
        }
    }

    // ---- Pictures (point 7)

    private fun draw(width: Int, height: Int, fill: Boolean, name: String) = run(width, height) {
        one.screen = recorded()
        // The size it was recorded at, held by a window elsewhere: the whole of it, shrunk to fit.
        one.size = 100 to 34
        one.windows = 1
        open()
        sees("check if the tests pass now")
        if (fill) onNodeWithText("Fill window").performClick()
        waitForIdle()
        render("terminal-$name")
    }

    @Test fun picturesWide() = draw(1600, 900, false, "wide")
    @Test fun picturesOrdinary() = draw(1200, 800, false, "ordinary")
    @Test fun picturesNarrow() = draw(600, 700, false, "narrow")

    @Test fun picturesFilled() = run {
        one.screen = gallery()
        open()
        sees("colours")
        val narrow = cell().cols
        onNodeWithText("Fill window").performClick()
        until("laid out for the window") { cell().cols > narrow }
        sees("╞╡╟╢╤╧╥╨╪╫")
        render("terminal-gallery")
    }

    private fun gallery() = buildString {
        append("colours ")
        for (n in 0..15) append("$ESC[48;5;${n}m  ")
        append("$ESC[0m\r\n")
        for (n in 0..15) append("$ESC[38;5;${n}mAb")
        append("$ESC[0m \u001b[38;2;255;120;0mtrue colour$ESC[0m\r\n")
        append("$ESC[1mbold$ESC[0m $ESC[2mdim$ESC[0m $ESC[3mitalic$ESC[0m $ESC[4munder$ESC[0m $ESC[4:3mcurly$ESC[0m $ESC[21mdouble$ESC[0m $ESC[9mstrike$ESC[0m $ESC[7minverse$ESC[0m\r\n")
        append("wide 漢字 かな emoji 🚀 ✅ ❤️ e\u0301 |\r\n")
        append("┌──────┬──────┐ ╭──────╮ ╔══════╦══════╗ ┏━━━━┓\r\n")
        append("│      │      │ │      │ ║      ║      ║ ┃    ┃\r\n")
        append("├──────┼──────┤ │      │ ╠══════╬══════╣ ┣━━━━┫\r\n")
        append("└──────┴──────┘ ╰──────╯ ╚══════╩══════╝ ┗━━━━┛\r\n")
        append("▁▂▃▄▅▆▇█ ▉▊▋▌▍▎▏ ▀▐ ░▒▓ ▖▗▘▙▚▛▜▝▞▟ ╱╲╳ ┄┆ ╌╎ ╒╕╘╛ ╓╖╙╜ ╞╡╟╢╤╧╥╨╪╫\r\n")
        append("$ ")
    }
}
