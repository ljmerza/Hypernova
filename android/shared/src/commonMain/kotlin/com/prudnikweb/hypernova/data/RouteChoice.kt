package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

/** The server's description of its local listener (from its snapshot). */
@Immutable
data class LanInfo(val port: Int, val addresses: List<String>, val fingerprint: String, val deviceCert: Boolean) {
    companion object {
        const val DEFAULT_PORT = 47323

        private val NUMBER = Regex("^[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?$")

        /** Null when there is no well-formed SHA-256 fingerprint to pin (security rule 5). */
        fun parse(o: JSONObject?): LanInfo? {
            if (o == null) return null
            val fp = fingerprintOf(o.opt("fingerprint")) ?: return null
            return LanInfo(
                port = portOf(o.opt("port")),
                addresses = addressesOf(o.opt("addresses")),
                fingerprint = fp,
                deviceCert = deviceCertOf(o.opt("deviceCert")),
            )
        }

        private fun fingerprintOf(v: Any?): String? {
            if (v !is String) return null // absent, JSONObject.NULL, or not a string
            val fp = v.lowercase()
            if (fp.length != 64) return null
            if (!fp.all { it in '0'..'9' || it in 'a'..'f' }) return null
            return fp
        }

        private fun portOf(v: Any?): Int {
            val d: Double = when (v) {
                is Number -> v.toDouble()
                is String -> {
                    val s = v.trim()
                    if (!NUMBER.matches(s)) return DEFAULT_PORT
                    s.toDoubleOrNull() ?: return DEFAULT_PORT
                }
                else -> return DEFAULT_PORT
            }
            if (d.isNaN() || d.isInfinite()) return DEFAULT_PORT
            // Whole number by dropping any fraction; range checked before converting so nothing wraps.
            if (d < 1.0 || d >= 65536.0) return DEFAULT_PORT
            val p = d.toLong().toInt()
            return if (p in 1..65535) p else DEFAULT_PORT
        }

        private fun addressesOf(v: Any?): List<String> {
            if (v !is JSONArray) return emptyList()
            val out = ArrayList<String>()
            for (i in 0 until v.length()) {
                val e = v.opt(i)
                if (e == null || e == JSONObject.NULL) continue
                val s = e.toString().trim()
                if (s.isNotEmpty()) out.add(s)
            }
            return out
        }

        private fun deviceCertOf(v: Any?): Boolean = when (v) {
            is Boolean -> v
            is String -> v.equals("true", ignoreCase = true)
            else -> false
        }
    }
}

enum class RouteKind { Local, Remote }

enum class NetKind { None, Mobile, Wifi }

object RoutePolicy {
    const val MAX_CANDIDATES = 300
    const val RECHECK_MS = 120_000L
    const val RECHECK_MAX_MS = 1_800_000L
    const val PROBE_TIMEOUT_MS = 4_000L
    const val BASE_PROBE_MS = 8_000L
    const val FAILED_RECHECK_MS = 8_000L
    const val TICK_MS = 30_000L
    const val NEAR_RECHECK_MS = 30_000L
    const val FRESH_MS = 3_000L
    const val PARALLEL = 128
    const val SWEEP_CONNECT_MS = 1_500L

    /** Grace added to a round's overall time in [choose]. */
    private const val ROUND_GRACE_MS = 500L

    /** How many causes [classify] looks at, `e` included. */
    private const val CHAIN_MAX = 8

    // ---- the numbers ----------------------------------------------------------------------------

    fun failedRecheckMs(failures: Int): Long =
        minOf(FAILED_RECHECK_MS shl failures.coerceIn(0, 8), RECHECK_MS)

    fun nearRecheckMs(tries: Int): Long =
        minOf(NEAR_RECHECK_MS shl tries.coerceIn(0, 8), RECHECK_MS)

    fun recheckDelayMs(tries: Int): Long {
        if (tries >= 5) return RECHECK_MAX_MS
        return minOf(RECHECK_MS shl tries.coerceAtLeast(0), RECHECK_MAX_MS)
    }

    fun shouldProbe(net: NetKind, hotspot: Boolean): Boolean = net != NetKind.None || hotspot

    // ---- addresses ------------------------------------------------------------------------------

    /**
     * The four parts of a strict dotted-quad IPv4 address (trimmed), or null. Each part is 1 to 3
     * ASCII digits with a value 0..255.
     */
    private fun ipv4Parts(s: String): IntArray? {
        val parts = s.trim().split('.')
        if (parts.size != 4) return null
        val out = IntArray(4)
        for ((i, p) in parts.withIndex()) {
            if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' }) return null
            val n = p.toInt()
            if (n > 255) return null
            out[i] = n
        }
        return out
    }

    private fun ipv4Bits(s: String): Long? {
        val p = ipv4Parts(s) ?: return null
        return (p[0].toLong() shl 24) or (p[1].toLong() shl 16) or (p[2].toLong() shl 8) or p[3].toLong()
    }

    fun sameSubnet(phone: List<Pair<String, Int>>, mac: List<String>): Boolean {
        val macs = mac.mapNotNull { ipv4Bits(it) }
        if (macs.isEmpty()) return false
        for ((addr, prefix) in phone) {
            if (prefix !in 8..30) continue
            val a = ipv4Bits(addr) ?: continue
            val mask = (0xFFFF_FFFFL shl (32 - prefix)) and 0xFFFF_FFFFL
            if (macs.any { (it and mask) == (a and mask) }) return true
        }
        return false
    }

    /** Security rule 1: only what was given, plus the hotspots' own /24s; never a gateway; capped. */
    fun candidates(known: List<String>, hotspotGateways: List<String>): List<String> {
        val out = LinkedHashSet<String>()
        for (k in known) {
            if (out.size >= MAX_CANDIDATES) break
            val t = k.trim()
            if (t.isNotEmpty()) out.add(t)
        }
        for (g in hotspotGateways) {
            if (out.size >= MAX_CANDIDATES) break
            val p = ipv4Parts(g) ?: continue
            val net = "${p[0]}.${p[1]}.${p[2]}"
            for (h in 1..254) {
                if (out.size >= MAX_CANDIDATES) break
                if (h == p[3]) continue // the gateway is this phone itself
                out.add("$net.$h")
            }
        }
        return out.toList()
    }

    /** Security rule 2: always `https://`. */
    fun baseOf(address: String, port: Int): String {
        var h = address.trim()
        val zone = h.indexOf('%')
        if (zone >= 0) h = h.substring(0, zone)
        if (h.contains(':') && !h.startsWith("[")) h = "[$h]"
        return "https://$h:$port"
    }

    /** Security rule 3: https, exactly the listener's port, exactly one of its addresses. */
    fun isListener(base: String, addresses: List<String>, port: Int): Boolean {
        val o = originOf(base) ?: return false
        if (o.scheme != "https" || o.port != port) return false
        return addresses.any { a ->
            val h = hostOf(a.trim().substringBefore('%'))
            h.isNotEmpty() && h == o.host
        }
    }

    // ---- failures -------------------------------------------------------------------------------

    private fun chainOf(e: Throwable): List<Throwable> {
        val out = ArrayList<Throwable>()
        var cur: Throwable? = e
        while (cur != null && out.size < CHAIN_MAX) {
            out.add(cur)
            val next = cur.cause
            if (next === cur) break
            cur = next
        }
        return out
    }

    fun classify(e: Throwable): Pair<ConnResult, String?> {
        val chain = chainOf(e)
        // 1. The pin refusal, wherever it is (security rule 6).
        for (x in chain) {
            if (x !is CertificateException) continue
            val m = x.message ?: continue
            if (m.contains("pinned certificate: Wrong")) return ConnResult.PinWrong to null
            if (m.contains("pinned certificate: Expired")) return ConnResult.PinExpired to null
        }
        val msgs = chain.mapNotNull { it.message?.lowercase() }
        fun anyMsg(p: (String) -> Boolean) = msgs.any(p)
        return when {
            chain.any { it is UnknownHostException } -> ConnResult.NoName to null
            chain.any { it is NoRouteToHostException } || anyMsg { "unreachable" in it } ->
                ConnResult.Unreachable to null
            anyMsg { "refused" in it } -> ConnResult.Refused to null
            anyMsg { "connection reset" in it || "broken pipe" in it } -> ConnResult.Closed to "connection reset"
            chain.any { it is SocketTimeoutException } || anyMsg { "timed out" in it || it == "timeout" } ->
                ConnResult.Timeout to null
            chain.any { it is ConnectException } -> ConnResult.Unreachable to null
            chain.any { it is SSLException } -> ConnResult.Tls to e.message?.take(80)
            else -> ConnResult.Failed to "${e.javaClass.simpleName}: ${e.message ?: ""}".take(100)
        }
    }

    private val WORST_ORDER = listOf(
        ConnResult.PinWrong, ConnResult.PinExpired, ConnResult.Refused, ConnResult.Tls, ConnResult.Http,
        ConnResult.Unreachable, ConnResult.Timeout, ConnResult.NoName, ConnResult.Failed,
    )

    fun worst(results: Collection<ConnResult>): ConnResult? = WORST_ORDER.firstOrNull { it in results }

    // ---- the round ------------------------------------------------------------------------------

    /**
     * Security rule 7: returns only a candidate whose probe returned `true` within [timeoutMs] of its
     * own start, and nothing once the round's overall time is up.
     */
    suspend fun choose(
        candidates: List<String>,
        timeoutMs: Long = PROBE_TIMEOUT_MS,
        parallel: Int = PARALLEL,
        probe: suspend (String) -> Boolean,
    ): String? {
        if (candidates.isEmpty()) return null
        val width = parallel.coerceAtLeast(1)
        val waves = ((candidates.size.toLong() + width - 1) / width).coerceAtLeast(1)
        val overall = when {
            timeoutMs <= 0 -> ROUND_GRACE_MS
            timeoutMs > (Long.MAX_VALUE - ROUND_GRACE_MS) / waves -> Long.MAX_VALUE
            else -> timeoutMs * waves + ROUND_GRACE_MS
        }
        val list = candidates.toList() // a snapshot: the caller's list may change under us
        return withTimeoutOrNull(overall) {
            coroutineScope {
                val winner = CompletableDeferred<String?>()
                val slots = Semaphore(width)
                launch {
                    coroutineScope {
                        for (c in list) {
                            slots.acquire()
                            if (winner.isCompleted) {
                                slots.release()
                                break
                            }
                            // UNDISPATCHED: the probe has begun before the next candidate can, so
                            // candidates always start in list order, whatever the dispatcher.
                            launch(start = CoroutineStart.UNDISPATCHED) {
                                try {
                                    if (answers(c, timeoutMs, probe)) winner.complete(c)
                                } finally {
                                    slots.release()
                                }
                            }
                        }
                    }
                    winner.complete(null) // everyone finished and nobody answered
                }
                val r = winner.await()
                coroutineContext.cancelChildren() // the losers, running or waiting
                r
            }
        }
    }

    /** Whether one probe answered `true` in its time. Only the caller's cancellation escapes. */
    private suspend fun answers(c: String, timeoutMs: Long, probe: suspend (String) -> Boolean): Boolean =
        try {
            withTimeoutOrNull(timeoutMs) { probe(c) } == true
        } catch (e: Throwable) {
            // Our own cancellation propagates; anything else, a probe's stray CancellationException
            // (e.g. its own inner timeout) included, is simply not an answer.
            currentCoroutineContext().ensureActive()
            false
        }

    // ---- URLs -----------------------------------------------------------------------------------

    data class Origin(val scheme: String, val host: String, val port: Int)

    private fun uriOf(s: String): URI? = try {
        URI(s.trim())
    } catch (e: Exception) {
        null
    }

    fun originOf(url: String): Origin? {
        val u = uriOf(url) ?: return null
        val scheme = u.scheme?.lowercase() ?: return null
        val rawHost = u.host ?: return null
        val host = hostOf(rawHost)
        if (host.isEmpty()) return null
        val port = if (u.port != -1) u.port else when (scheme) {
            "https", "wss" -> 443
            "http", "ws" -> 80
            else -> -1
        }
        return Origin(scheme, host, port)
    }

    fun hostOf(host: String): String {
        var h = host.trim()
        if (h.startsWith("[")) h = h.substring(1)
        if (h.endsWith("]")) h = h.substring(0, h.length - 1)
        return h.lowercase()
    }

    /** Security rule 4: scheme, host and port, all three; anything unparsable is never the same. */
    fun sameOrigin(a: String, b: String): Boolean {
        val oa = originOf(a) ?: return false
        val ob = originOf(b) ?: return false
        return oa == ob
    }

    fun rebase(url: String, base: String): String {
        val u = uriOf(url) ?: return url
        val path = u.rawPath.let { if (it.isNullOrEmpty()) "/" else it }
        val sb = StringBuilder(base.trimEnd('/')).append(path)
        u.rawQuery?.let { sb.append('?').append(it) }
        u.rawFragment?.let { sb.append('#').append(it) }
        return sb.toString()
    }
}

/** The route held between rounds. */
class RouteChooser(private val remoteBase: String, private val port: Int) {
    var kind: RouteKind = RouteKind.Remote
        private set
    var localBase: String? = null
        private set
    var lastWinner: String? = null
        private set

    private val failures = IntArray(RouteKind.entries.size)
    private val lastFailure = arrayOfNulls<Long>(RouteKind.entries.size)
    private val demotedUntil = arrayOfNulls<Long>(RouteKind.entries.size)

    val base: String
        get() = when (kind) {
            RouteKind.Local -> localBase ?: remoteBase
            RouteKind.Remote -> remoteBase
        }

    fun settle(winner: String?, lanPort: Int = port) {
        if (winner != null) {
            kind = RouteKind.Local
            localBase = RoutePolicy.baseOf(winner, lanPort)
            lastWinner = winner
        } else {
            kind = RouteKind.Remote
            localBase = null
        }
    }

    fun known(reported: List<String>): List<String> {
        val w = lastWinner ?: return reported
        return listOf(w) + reported
    }

    fun localFailed() {
        kind = RouteKind.Remote
        localBase = null
    }

    fun failedInUse(k: RouteKind, now: Long): Long {
        val i = k.ordinal
        val prev = lastFailure[i]
        failures[i] = if (prev == null || now - prev > HEALTH_WINDOW_MS) 1 else failures[i] + 1
        lastFailure[i] = now
        val hold = if (failures[i] <= 1) 0L else RoutePolicy.failedRecheckMs(failures[i] - 2)
        demotedUntil[i] = now + hold
        return hold
    }

    fun hold(k: RouteKind, until: Long) {
        val i = k.ordinal
        val cur = demotedUntil[i]
        if (cur == null || until > cur) demotedUntil[i] = until
    }

    fun demoted(now: Long): Set<RouteKind> =
        RouteKind.entries.filterTo(LinkedHashSet()) { k -> demotedUntil[k.ordinal]?.let { it > now } == true }

    fun wantsRecheck(net: NetKind, hotspot: Boolean, known: List<String>, hotspotGateways: List<String>): Boolean {
        if (kind == RouteKind.Local) return false
        if (!RoutePolicy.shouldProbe(net, hotspot)) return false
        return RoutePolicy.candidates(known(known), hotspotGateways).isNotEmpty()
    }

    companion object {
        const val HEALTH_WINDOW_MS = 300_000L
    }
}

/** How often to look for Local again while not on it. */
class RecheckBackoff(now: Long) {
    private var dueAt: Long = now + RoutePolicy.recheckDelayMs(0)
    private var tries: Int = 1
    private var first = true
    private var hadGateways = false
    private var lastNetwork: Any? = null
    private var wasNear = false

    fun due(now: Long, gateways: List<String>, network: Any?, near: Boolean = false): Boolean {
        val startOver = (gateways.isNotEmpty() && !hadGateways) ||
            (!first && network != lastNetwork) ||
            (near && !wasNear)
        if (startOver) {
            dueAt = now
            tries = 0
        }
        first = false
        hadGateways = gateways.isNotEmpty()
        lastNetwork = network
        wasNear = near
        if (now < dueAt) return false
        dueAt = now + if (near) RoutePolicy.nearRecheckMs(tries) else RoutePolicy.recheckDelayMs(tries)
        if (tries < Int.MAX_VALUE) tries++
        return true
    }
}

@Immutable
data class RouteTry(
    val route: RouteKind,
    val result: ConnResult,
    val target: String? = null,
    val ms: Long? = null,
    val why: String? = null,
) {
    val tried: Boolean get() = result != ConnResult.Skipped
}

@Immutable
data class RouteReport(val at: Long, val net: NetKind, val near: Boolean, val tries: List<RouteTry>, val winner: RouteKind?) {
    fun of(k: RouteKind): RouteTry? = tries.lastOrNull { it.route == k }
}

/** When a round may settle. */
class RoundJudge(private val waitForLocal: Boolean, private val demoted: Set<RouteKind> = emptySet()) {
    // Local before Remote, but every demoted route after every route that isn't.
    private val order: List<RouteKind> =
        RouteKind.entries.filter { it !in demoted } + RouteKind.entries.filter { it in demoted }

    private fun rank(k: RouteKind) = order.indexOf(k)

    /** Security rule 7: only ever a route in [answered]; null when nothing answered. */
    fun settle(answered: Set<RouteKind>, pending: Set<RouteKind>): RouteKind? {
        val chosen = answered.minByOrNull { rank(it) } ?: return null
        val better = pending.filter { rank(it) < rank(chosen) }
        if (better.isEmpty()) return chosen
        if (chosen in demoted) return null
        if (waitForLocal && RouteKind.Local in better) return null
        return chosen
    }

    fun upgrade(current: RouteKind, k: RouteKind): Boolean =
        k == RouteKind.Local && current != RouteKind.Local && RouteKind.Local !in demoted

    fun mayImprove(current: RouteKind, pending: Set<RouteKind>): Boolean = pending.any { upgrade(current, it) }
}

enum class RouteProblem { LocalOnly, WrongMac }

/** The words a log shows. Security rule 8: fixed words, route names, results and the given `why` only. */
object RouteWords {
    fun result(r: ConnResult): String = when (r) {
        ConnResult.Ok -> "answered"
        ConnResult.Refused -> "refused"
        ConnResult.Timeout -> "no answer"
        ConnResult.Unreachable -> "unreachable"
        ConnResult.NoName -> "no such name"
        ConnResult.PinWrong -> "another certificate"
        ConnResult.PinExpired -> "certificate out of date"
        ConnResult.Tls -> "TLS failed"
        ConnResult.Http -> "an error status"
        ConnResult.Closed -> "closed"
        ConnResult.Failed -> "failed"
        ConnResult.Skipped -> "not tried"
        ConnResult.Info -> "noted"
    }

    private fun nameOf(k: RouteKind) = when (k) {
        RouteKind.Local -> "Local"
        RouteKind.Remote -> "base URL"
    }

    fun summary(rep: RouteReport, upgrade: Boolean): String {
        val others = RouteKind.entries
            .filter { it != rep.winner }
            .mapNotNull { k ->
                val t = rep.of(k) ?: return@mapNotNull null
                if (t.tried) "${nameOf(k)} ${result(t.result)}"
                else "${nameOf(k)} not tried (${t.why ?: "nothing to try"})"
            }
            .joinToString(", ")
        return when (rep.winner) {
            RouteKind.Local -> {
                val head = if (upgrade) "Local answered after all: moving to it" else "Local answered"
                if (others.isEmpty()) head else "$head; $others"
            }
            RouteKind.Remote -> {
                val head = "the base URL answered as it is"
                if (others.isEmpty()) head else "$head; $others"
            }
            null -> {
                val head = if (others.isEmpty()) "nothing answered" else "nothing answered: $others"
                "$head; the base URL is the fallback"
            }
        }
    }

    fun problem(r: RouteReport?): RouteProblem? {
        if (r == null || r.winner != null) return null
        val t = r.of(RouteKind.Local) ?: return null
        if (!t.tried) return null
        return if (t.result == ConnResult.PinWrong) RouteProblem.WrongMac else RouteProblem.LocalOnly
    }
}
