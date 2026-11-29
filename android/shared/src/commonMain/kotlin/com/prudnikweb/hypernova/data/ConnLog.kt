// Modified by Leonardo Merza, 2026. See NOTICE.
// The connection log a person reads (Settings → the server → Connection log) and sends when asking for help:
// kept in memory and on disk, with nothing secret in it. SPEC.md, "ConnLog.kt"; rule 14 of its SECURITY section.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableIntStateOf
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class DialKind { Net, Ping, Lane, Reach, Live, Pause, Computer }

enum class DialResult {
    Fine, Rejected, TooSlow, NoRoute, NoDns, AnchorWrong, AnchorStale, BadTls, BadHttp, Shut, Broke, Passed, Note;

    val fine: Boolean get() = this == Fine

    /** A verdict that the route doesn't work now. */
    val broke: Boolean get() = this != Fine && this != Passed && this != Note
}

@Immutable
data class DialEntry(
    val moment: Long,
    val category: DialKind,
    val outcome: DialResult = DialResult.Note,
    val lane: LaneKind? = null,
    val aim: String? = null,
    val content: String? = null,
    val elapsed: Long? = null,
)

/**
 * The words the log stores (`k`, `r`, `rt`) and shows (in lower case) for each entry: the entries' names before
 * Change 4, kept as data so a log written before the rename still reads and the lines read as before.
 */
internal object DialWords {
    fun of(k: DialKind): String = when (k) {
        DialKind.Net -> "Network"
        DialKind.Ping -> "Probe"
        DialKind.Lane -> "Route"
        DialKind.Reach -> "Link"
        DialKind.Live -> "Socket"
        DialKind.Pause -> "Wait"
        DialKind.Computer -> "Mac"
    }

    fun of(r: DialResult): String = when (r) {
        DialResult.Fine -> "Ok"
        DialResult.Rejected -> "Refused"
        DialResult.TooSlow -> "Timeout"
        DialResult.NoRoute -> "Unreachable"
        DialResult.NoDns -> "NoName"
        DialResult.AnchorWrong -> "PinWrong"
        DialResult.AnchorStale -> "PinExpired"
        DialResult.BadTls -> "Tls"
        DialResult.BadHttp -> "Http"
        DialResult.Shut -> "Closed"
        DialResult.Broke -> "Failed"
        DialResult.Passed -> "Skipped"
        DialResult.Note -> "Info"
    }

    fun of(r: LaneKind): String = when (r) {
        LaneKind.Near -> "Local"
        LaneKind.Far -> "Remote"
    }

    fun kind(word: String?): DialKind? = DialKind.entries.firstOrNull { of(it) == word }

    fun result(word: String?): DialResult? = DialResult.entries.firstOrNull { of(it) == word }

    fun lane(word: String?): LaneKind? = LaneKind.entries.firstOrNull { of(it) == word }
}

/** The newest [capacity] entries, oldest first inside; safe from any thread. */
class DialRing(private val capacity: Int) {
    private val items = ArrayDeque<DialEntry>()
    private val lock = Any()

    fun put(e: DialEntry) = synchronized(lock) {
        items.addLast(e)
        trim()
    }

    /** Older entries in front: only those no later than the oldest one here (all, when empty), in their order. */
    fun putOlder(older: List<DialEntry>) = synchronized(lock) {
        val first = items.firstOrNull()?.moment
        val keep = if (first == null) older else older.filter { it.moment <= first }
        items.addAll(0, keep)
        trim()
    }

    fun latestFirst(): List<DialEntry> = synchronized(lock) { items.reversed() }

    fun tail(n: Int): List<DialEntry> = synchronized(lock) {
        if (n <= 0) emptyList() else items.toList().takeLast(n)
    }

    fun wipe() = synchronized(lock) { items.clear() }

    val length: Int get() = synchronized(lock) { items.size }

    private fun trim() {
        val cap = capacity.coerceAtLeast(0)
        while (items.size > cap) items.removeFirst()
    }
}

/** Rule 14: what may be kept of a phrase or a target. */
object DialScrub {
    const val LIMIT = 200

    private const val CUT = "…"
    private val URL = Regex("[A-Za-z][A-Za-z0-9+.-]*://\\S*")
    private val AUTH = Regex("(?i)(bearer|basic)\\s+\\S+")
    private val TOKEN = Regex("\\bhn[a-z]?_[A-Za-z0-9_-]{4,}")
    private val QUERY = Regex("[?&][A-Za-z0-9_.-]+=[^\\s&]*")
    private val LONG_RUN = Regex("[A-Za-z0-9_+/=-]{32,}")
    private val SPACES = Regex("[\\s\\u0085\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000]+")

    fun clean(s: String?): String? {
        if (s == null) return null
        var t = URL.replace(s) { m -> hostPortAsWritten(m.value) }
        t = AUTH.replace(t) { m -> "${m.groupValues[1]} $CUT" }
        t = TOKEN.replace(t, CUT)
        t = QUERY.replace(t, "")
        t = LONG_RUN.replace(t) { m -> m.value.take(6) + CUT }
        // Control characters are breaks too: an entry is one line.
        t = buildString(t.length) { for (c in t) append(if (Character.isISOControl(c)) ' ' else c) }
        t = SPACES.replace(t, " ").trim()
        return t.take(LIMIT).ifEmpty { null }
    }

    /** `host:port` of a base URL, the scheme's default port filled in; null for something that isn't one. */
    fun where(base: String?): String? {
        val o = LaneRules.siteOf(base ?: return null) ?: return null
        val host = if (o.hostname.contains(':')) "[${o.hostname}]" else o.hostname
        return if (o.listenOn >= 0) "$host:${o.listenOn}" else host
    }

    fun masked(e: DialEntry): DialEntry = e.copy(aim = clean(e.aim), content = clean(e.content))

    /** A URL's host and port as written: nothing up to an `@`, nothing from the first `/`, `?` or `#` on. */
    private fun hostPortAsWritten(url: String): String {
        val rest = url.substring(url.indexOf("://") + 3)
        var end = rest.length
        for (i in rest.indices) if (rest[i] == '/' || rest[i] == '?' || rest[i] == '#') { end = i; break }
        return rest.substring(0, end).substringAfterLast('@')
    }
}

/** The log as text. */
object DialText {
    fun since(now: Long, at: Long): String {
        val s = Math.floorDiv(now - at, 1000L).coerceAtLeast(0)
        return when {
            s < 5 -> "now"
            s < 60 -> "${s}s"
            s < 3_600 -> "${s / 60}m"
            s < 86_400 -> "${s / 3_600}h"
            else -> "${s / 86_400}d"
        }
    }

    fun laneName(r: LaneKind?): String = when (r) {
        LaneKind.Near -> "local"
        LaneKind.Far -> "base-url"
        null -> "-"
    }

    fun row(e: DialEntry, time: (Long) -> String = { clock(it) }): String {
        val cols = arrayListOf(
            time(e.moment),
            DialWords.of(e.category).lowercase(Locale.ROOT).padEnd(7),
            laneName(e.lane).padEnd(8),
            DialWords.of(e.outcome).lowercase(Locale.ROOT).padEnd(11),
        )
        e.aim?.takeIf { it.isNotEmpty() }?.let { cols += it }
        e.elapsed?.let { cols += "${it}ms" }
        e.content?.takeIf { it.isNotEmpty() }?.let { cols += it }
        return cols.joinToString("  ").trimEnd()
    }

    fun said(e: DialEntry): String {
        val parts = arrayListOf(DialWords.of(e.category).lowercase(Locale.ROOT))
        if (e.lane != null) parts += laneName(e.lane)
        if (e.outcome != DialResult.Note) parts += DialWords.of(e.outcome).lowercase(Locale.ROOT)
        e.aim?.takeIf { it.isNotEmpty() }?.let { parts += it }
        e.elapsed?.let { parts += "$it ms" }
        e.content?.takeIf { it.isNotEmpty() }?.let { parts += it }
        return parts.joinToString(", ")
    }

    fun clipboard(entries: List<DialEntry>, header: String, time: (Long) -> String = { clock(it) }): String {
        val sb = StringBuilder(header)
        if (header.isNotEmpty() && !header.endsWith('\n')) sb.append('\n')
        for (e in entries.sortedBy { it.moment }) sb.append(row(e, time)).append('\n')
        return sb.toString()
    }

    fun pack(e: DialEntry): String {
        val o = JSONObject()
            .put("at", e.moment)
            .put("k", DialWords.of(e.category))
            .put("r", DialWords.of(e.outcome))
        e.lane?.let { o.put("rt", DialWords.of(it)) }
        e.aim?.let { o.put("t", it) }
        e.content?.let { o.put("x", it) }
        e.elapsed?.let { o.put("ms", it) }
        return o.toString()
    }

    fun unpack(line: String): DialEntry? {
        val o = try {
            JSONObject(line)
        } catch (e: Exception) {
            return null
        }
        val at = o.bigNumber("at") ?: return null
        val k = o.text("k")
        val kind = DialWords.kind(k) ?: return null
        val r = o.text("r")
        val rt = o.text("rt")
        return DialEntry(
            moment = at,
            category = kind,
            outcome = DialWords.result(r) ?: DialResult.Note,
            lane = DialWords.lane(rt),
            aim = o.text("t")?.takeIf { it.isNotEmpty() },
            content = o.text("x")?.takeIf { it.isNotEmpty() },
            elapsed = o.bigNumber("ms"),
        )
    }

    /** The device's local time, `MM-dd HH:mm:ss.SSS` with US digits. */
    private fun clock(at: Long): String = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date(at))
}

/** Single process-wide instance of the connection log; any thread may add to it. */
object DialLog {
    const val TAG = "HypernovaConn"
    const val ROOM = 600
    const val RETAINED = 250

    private val book = Book()

    /** Bumped on the main thread after new entries; Compose snapshot state, so a screen reading it redraws. */
    val layoutNo: Int get() = book.version

    fun open(filesDir: File, main: MainThread, log: Log) = book.init(filesDir, main, log)

    fun put(e: DialEntry) = book.add(e)

    fun put(
        kind: DialKind,
        result: DialResult = DialResult.Note,
        route: LaneKind? = null,
        target: String? = null,
        text: String? = null,
        ms: Long? = null,
    ) = book.add(DialEntry(System.currentTimeMillis(), kind, result, route, target, text, ms))

    /** Newest first. */
    fun entries(): List<DialEntry> = book.entries()

    /** Empties what's in memory, not the file. */
    fun clear() = book.clear()

    /**
     * The log's workings, one per run: [DialLog] holds the app's one; a test makes its own to see a new run read
     * the file an earlier one wrote.
     */
    internal class Book(private val saveDelayMs: Long = SAVE_DELAY_MS) {
        private val ring = DialRing(ROOM)
        private val versionState = mutableIntStateOf(0)
        private val lock = Any()
        @Volatile private var main: MainThread? = null
        @Volatile private var log: Log? = null
        @Volatile private var file: File? = null
        private val bumpWaiting = AtomicBoolean(false)
        private val saveWaiting = AtomicBoolean(false)

        /** One background thread: reading the file, then saves, in that order. */
        private val worker: ScheduledExecutorService by lazy {
            Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "connlog").apply { isDaemon = true } }
        }

        val version: Int get() = versionState.intValue

        fun init(filesDir: File, main: MainThread, log: Log) {
            val first: Boolean
            synchronized(lock) {
                this.main = main
                this.log = log
                first = file == null
                if (first) file = File(filesDir, FILE)
            }
            if (first) {
                val f = file!!
                worker.execute { read(f) }
            }
        }

        fun add(e: DialEntry) {
            val s = DialScrub.masked(e) // rule 14: before it is kept anywhere
            ring.put(s)
            try {
                log?.d(TAG, DialText.row(s))
            } catch (x: Exception) {
                // ignored: the developer's log is a nicety
            }
            if (DebugLog.on) {
                try {
                    DebugLog.put(if (s.outcome.broke) DebugLevel.W else DebugLevel.I, "conn", DialText.said(s), null)
                } catch (x: Exception) {
                    // ignored likewise
                }
            }
            bump()
            saveSoon()
        }

        fun entries(): List<DialEntry> = ring.latestFirst()

        fun clear() {
            ring.wipe()
            bump()
        }

        /** At most one bump waiting at a time; nothing before [init]. */
        private fun bump() {
            val m = main ?: return
            if (!bumpWaiting.compareAndSet(false, true)) return
            try {
                m.post {
                    bumpWaiting.set(false)
                    versionState.intValue = versionState.intValue + 1
                }
            } catch (x: Exception) {
                bumpWaiting.set(false)
            }
        }

        /** At most one save waiting at a time; nothing before [init]. */
        private fun saveSoon() {
            val f = file ?: return
            if (!saveWaiting.compareAndSet(false, true)) return
            try {
                worker.schedule({ saveWaiting.set(false); save(f) }, saveDelayMs, TimeUnit.MILLISECONDS)
            } catch (x: Exception) {
                saveWaiting.set(false)
            }
        }

        private fun read(f: File) {
            val read = try {
                if (f.isFile) {
                    f.readLines(Charsets.UTF_8).mapNotNull { line -> DialText.unpack(line)?.let(DialScrub::masked) }
                } else {
                    emptyList()
                }
            } catch (x: Exception) {
                emptyList()
            }
            val before = ring.length
            if (read.isNotEmpty()) {
                ring.putOlder(read)
                bump()
            }
            // Entries added before init were never saved: now they can be.
            if (before > 0) saveSoon()
        }

        private fun save(f: File) {
            try {
                val text = buildString {
                    for (e in ring.tail(RETAINED)) append(DialText.pack(e)).append('\n')
                }
                val tmp = File(f.parentFile, "$FILE.tmp")
                tmp.writeText(text, Charsets.UTF_8)
                if (!tmp.renameTo(f)) {
                    f.delete()
                    tmp.renameTo(f)
                }
            } catch (x: Exception) {
                // ignored: the next entry saves again
            }
        }

        companion object {
            const val FILE = "connlog.jsonl"
            const val SAVE_DELAY_MS = 3_000L
        }
    }
}
