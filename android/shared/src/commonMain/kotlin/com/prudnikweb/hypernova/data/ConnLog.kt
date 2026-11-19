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

enum class ConnKind { Network, Probe, Route, Link, Socket, Wait, Mac }

enum class ConnResult {
    Ok, Refused, Timeout, Unreachable, NoName, PinWrong, PinExpired, Tls, Http, Closed, Failed, Skipped, Info;

    val ok: Boolean get() = this == Ok

    /** A verdict that the route doesn't work now. */
    val failed: Boolean get() = this != Ok && this != Skipped && this != Info
}

@Immutable
data class ConnEntry(
    val at: Long,
    val kind: ConnKind,
    val result: ConnResult = ConnResult.Info,
    val route: RouteKind? = null,
    val target: String? = null,
    val text: String? = null,
    val ms: Long? = null,
)

/** The newest [capacity] entries, oldest first inside; safe from any thread. */
class ConnRing(private val capacity: Int) {
    private val items = ArrayDeque<ConnEntry>()
    private val lock = Any()

    fun add(e: ConnEntry) = synchronized(lock) {
        items.addLast(e)
        trim()
    }

    /** Older entries in front: only those no later than the oldest one here (all, when empty), in their order. */
    fun prepend(older: List<ConnEntry>) = synchronized(lock) {
        val first = items.firstOrNull()?.at
        val keep = if (first == null) older else older.filter { it.at <= first }
        items.addAll(0, keep)
        trim()
    }

    fun newestFirst(): List<ConnEntry> = synchronized(lock) { items.reversed() }

    fun last(n: Int): List<ConnEntry> = synchronized(lock) {
        if (n <= 0) emptyList() else items.toList().takeLast(n)
    }

    fun clear() = synchronized(lock) { items.clear() }

    val size: Int get() = synchronized(lock) { items.size }

    private fun trim() {
        val cap = capacity.coerceAtLeast(0)
        while (items.size > cap) items.removeFirst()
    }
}

/** Rule 14: what may be kept of a phrase or a target. */
object ConnScrub {
    const val MAX = 200

    private const val CUT = "…"
    private val URL = Regex("[A-Za-z][A-Za-z0-9+.-]*://\\S*")
    private val AUTH = Regex("(?i)(bearer|basic)\\s+\\S+")
    private val TOKEN = Regex("\\bhn[a-z]?_[A-Za-z0-9_-]{4,}")
    private val QUERY = Regex("[?&][A-Za-z0-9_.-]+=[^\\s&]*")
    private val LONG_RUN = Regex("[A-Za-z0-9_+/=-]{32,}")
    private val SPACES = Regex("[\\s\\u0085\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000]+")

    fun text(s: String?): String? {
        if (s == null) return null
        var t = URL.replace(s) { m -> hostPortAsWritten(m.value) }
        t = AUTH.replace(t) { m -> "${m.groupValues[1]} $CUT" }
        t = TOKEN.replace(t, CUT)
        t = QUERY.replace(t, "")
        t = LONG_RUN.replace(t) { m -> m.value.take(6) + CUT }
        // Control characters are breaks too: an entry is one line.
        t = buildString(t.length) { for (c in t) append(if (Character.isISOControl(c)) ' ' else c) }
        t = SPACES.replace(t, " ").trim()
        return t.take(MAX).ifEmpty { null }
    }

    /** `host:port` of a base URL, the scheme's default port filled in; null for something that isn't one. */
    fun hostPort(base: String?): String? {
        val o = RoutePolicy.originOf(base ?: return null) ?: return null
        val host = if (o.host.contains(':')) "[${o.host}]" else o.host
        return if (o.port >= 0) "$host:${o.port}" else host
    }

    fun entry(e: ConnEntry): ConnEntry = e.copy(target = text(e.target), text = text(e.text))

    /** A URL's host and port as written: nothing up to an `@`, nothing from the first `/`, `?` or `#` on. */
    private fun hostPortAsWritten(url: String): String {
        val rest = url.substring(url.indexOf("://") + 3)
        var end = rest.length
        for (i in rest.indices) if (rest[i] == '/' || rest[i] == '?' || rest[i] == '#') { end = i; break }
        return rest.substring(0, end).substringAfterLast('@')
    }
}

/** The log as text. */
object ConnText {
    fun ago(now: Long, at: Long): String {
        val s = Math.floorDiv(now - at, 1000L).coerceAtLeast(0)
        return when {
            s < 5 -> "now"
            s < 60 -> "${s}s"
            s < 3_600 -> "${s / 60}m"
            s < 86_400 -> "${s / 3_600}h"
            else -> "${s / 86_400}d"
        }
    }

    fun routeName(r: RouteKind?): String = when (r) {
        RouteKind.Local -> "local"
        RouteKind.Remote -> "base-url"
        null -> "-"
    }

    fun line(e: ConnEntry, time: (Long) -> String = { clock(it) }): String {
        val cols = arrayListOf(
            time(e.at),
            e.kind.name.lowercase(Locale.ROOT).padEnd(7),
            routeName(e.route).padEnd(8),
            e.result.name.lowercase(Locale.ROOT).padEnd(11),
        )
        e.target?.takeIf { it.isNotEmpty() }?.let { cols += it }
        e.ms?.let { cols += "${it}ms" }
        e.text?.takeIf { it.isNotEmpty() }?.let { cols += it }
        return cols.joinToString("  ").trimEnd()
    }

    fun said(e: ConnEntry): String {
        val parts = arrayListOf(e.kind.name.lowercase(Locale.ROOT))
        if (e.route != null) parts += routeName(e.route)
        if (e.result != ConnResult.Info) parts += e.result.name.lowercase(Locale.ROOT)
        e.target?.takeIf { it.isNotEmpty() }?.let { parts += it }
        e.ms?.let { parts += "$it ms" }
        e.text?.takeIf { it.isNotEmpty() }?.let { parts += it }
        return parts.joinToString(", ")
    }

    fun copy(entries: List<ConnEntry>, header: String, time: (Long) -> String = { clock(it) }): String {
        val sb = StringBuilder(header)
        if (header.isNotEmpty() && !header.endsWith('\n')) sb.append('\n')
        for (e in entries.sortedBy { it.at }) sb.append(line(e, time)).append('\n')
        return sb.toString()
    }

    fun encode(e: ConnEntry): String {
        val o = JSONObject()
            .put("at", e.at)
            .put("k", e.kind.name)
            .put("r", e.result.name)
        e.route?.let { o.put("rt", it.name) }
        e.target?.let { o.put("t", it) }
        e.text?.let { o.put("x", it) }
        e.ms?.let { o.put("ms", it) }
        return o.toString()
    }

    fun decode(line: String): ConnEntry? {
        val o = try {
            JSONObject(line)
        } catch (e: Exception) {
            return null
        }
        val at = o.long("at") ?: return null
        val k = o.str("k")
        val kind = ConnKind.entries.firstOrNull { it.name == k } ?: return null
        val r = o.str("r")
        val rt = o.str("rt")
        return ConnEntry(
            at = at,
            kind = kind,
            result = ConnResult.entries.firstOrNull { it.name == r } ?: ConnResult.Info,
            route = RouteKind.entries.firstOrNull { it.name == rt },
            target = o.str("t")?.takeIf { it.isNotEmpty() },
            text = o.str("x")?.takeIf { it.isNotEmpty() },
            ms = o.long("ms"),
        )
    }

    /** The device's local time, `MM-dd HH:mm:ss.SSS` with US digits. */
    private fun clock(at: Long): String = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date(at))
}

/** Single process-wide instance of the connection log; any thread may add to it. */
object ConnLog {
    const val TAG = "HypernovaConn"
    const val CAPACITY = 600
    const val KEPT = 250

    private val book = Book()

    /** Bumped on the main thread after new entries; Compose snapshot state, so a screen reading it redraws. */
    val version: Int get() = book.version

    fun init(filesDir: File, main: MainThread, log: Log) = book.init(filesDir, main, log)

    fun add(e: ConnEntry) = book.add(e)

    fun add(
        kind: ConnKind,
        result: ConnResult = ConnResult.Info,
        route: RouteKind? = null,
        target: String? = null,
        text: String? = null,
        ms: Long? = null,
    ) = book.add(ConnEntry(System.currentTimeMillis(), kind, result, route, target, text, ms))

    /** Newest first. */
    fun entries(): List<ConnEntry> = book.entries()

    /** Empties what's in memory, not the file. */
    fun clear() = book.clear()

    /**
     * The log's workings, one per run: [ConnLog] holds the app's one; a test makes its own to see a new run read
     * the file an earlier one wrote.
     */
    internal class Book(private val saveDelayMs: Long = SAVE_DELAY_MS) {
        private val ring = ConnRing(CAPACITY)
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

        fun add(e: ConnEntry) {
            val s = ConnScrub.entry(e) // rule 14: before it is kept anywhere
            ring.add(s)
            try {
                log?.d(TAG, ConnText.line(s))
            } catch (x: Exception) {
                // ignored: the developer's log is a nicety
            }
            if (DebugLog.on) {
                try {
                    DebugLog.put(if (s.result.failed) DebugLevel.W else DebugLevel.I, "conn", ConnText.said(s), null)
                } catch (x: Exception) {
                    // ignored likewise
                }
            }
            bump()
            saveSoon()
        }

        fun entries(): List<ConnEntry> = ring.newestFirst()

        fun clear() {
            ring.clear()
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
                    f.readLines(Charsets.UTF_8).mapNotNull { line -> ConnText.decode(line)?.let(ConnScrub::entry) }
                } else {
                    emptyList()
                }
            } catch (x: Exception) {
                emptyList()
            }
            val before = ring.size
            if (read.isNotEmpty()) {
                ring.prepend(read)
                bump()
            }
            // Entries added before init were never saved: now they can be.
            if (before > 0) saveSoon()
        }

        private fun save(f: File) {
            try {
                val text = buildString {
                    for (e in ring.last(KEPT)) append(ConnText.encode(e)).append('\n')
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
