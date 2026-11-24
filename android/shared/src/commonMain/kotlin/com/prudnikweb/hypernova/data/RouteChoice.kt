package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URISyntaxException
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
            val fp = fingerprintOf(o.opt("certHash")) ?: return null
            return LanInfo(
                port = portOf(o.opt("listenOn")),
                addresses = addressesOf(o.opt("ips")),
                fingerprint = fp,
                deviceCert = deviceCertOf(o.opt("hasDeviceCertificate")),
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

    /** How many exceptions [classify] looks at, `e` included. */
    private const val CHAIN_MAX = 8

    // ---- the numbers ----------------------------------------------------------------------------
    //
    // Each back-off is a short table whose last entry repeats for ever; an argument picks its row,
    // anything below the first row reading as the first and anything past the end as the last.

    private val FAILED_STEPS = longArrayOf(8_000, 16_000, 32_000, 64_000, RECHECK_MS)
    private val NEAR_STEPS = longArrayOf(NEAR_RECHECK_MS, 60_000, RECHECK_MS)
    private val DELAY_STEPS = longArrayOf(RECHECK_MS, 240_000, 480_000, 960_000, RECHECK_MAX_MS)

    private fun LongArray.row(n: Int): Long = this[n.coerceIn(0, lastIndex)]

    fun failedRecheckMs(failures: Int): Long = FAILED_STEPS.row(failures)

    fun nearRecheckMs(tries: Int): Long = NEAR_STEPS.row(tries)

    fun recheckDelayMs(tries: Int): Long = DELAY_STEPS.row(tries)

    fun shouldProbe(net: NetKind, hotspot: Boolean): Boolean = net != NetKind.None || hotspot

    // ---- addresses ------------------------------------------------------------------------------

    /**
     * A strict dotted-quad IPv4 address (surrounding whitespace ignored) as its 32 bits, or null:
     * exactly four parts, each 1 to 3 ASCII digits with a value 0..255.
     */
    private fun ipv4(s: String): Int? {
        val parts = s.trim().split('.')
        if (parts.size != 4) return null
        return parts.fold(0) { acc, part ->
            if (part.length !in 1..3 || part.any { it !in '0'..'9' }) return null
            val octet = part.toInt()
            if (octet > 255) return null
            (acc shl 8) or octet
        }
    }

    private fun dotted(bits: Int): String =
        (24 downTo 0 step 8).joinToString(".") { ((bits ushr it) and 0xFF).toString() }

    /** Whether [a] and [b] agree on their first [prefix] bits (prefix 1..31). */
    private fun samePrefix(a: Int, b: Int, prefix: Int): Boolean = (a xor b) ushr (32 - prefix) == 0

    fun sameSubnet(phone: List<Pair<String, Int>>, mac: List<String>): Boolean {
        val server = mac.mapNotNull(::ipv4)
        return phone.any { (address, prefix) ->
            val mine = if (prefix in 8..30) ipv4(address) else null
            mine != null && server.any { samePrefix(it, mine, prefix) }
        }
    }

    /** The hosts 1..254 of [gateway]'s own /24 but the gateway itself; nothing for a malformed one. */
    private fun hotspotHosts(gateway: String): Sequence<String> {
        val gw = ipv4(gateway) ?: return emptySequence()
        val net = gw and 0xFFFFFF00.toInt()
        return (1..254).asSequence().map { net or it }.filter { it != gw }.map(::dotted)
    }

    /** Security rule 1: only what was given, plus the hotspots' own /24s; never a gateway; capped. */
    fun candidates(known: List<String>, hotspotGateways: List<String>): List<String> {
        val given = known.asSequence().map(String::trim).filter(String::isNotEmpty)
        val swept = hotspotGateways.asSequence().flatMap(::hotspotHosts)
        return (given + swept).distinct().take(MAX_CANDIDATES).toList()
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

    /** What [classify] reads: `e` and its causes, at most [CHAIN_MAX], ending at a self-cause. */
    private class Chain(val top: Throwable) {
        val items: List<Throwable> =
            generateSequence(top) { t -> t.cause?.takeUnless { it === t } }.take(CHAIN_MAX).toList()
        private val said: List<String> = items.mapNotNull { it.message?.lowercase() }

        fun has(type: Class<out Throwable>): Boolean = items.any(type::isInstance)
        fun says(vararg words: String): Boolean = said.any { m -> words.any { it in m } }
        fun saysExactly(word: String): Boolean = word in said
    }

    private fun verdict(r: ConnResult, detail: String? = null) = r to detail

    /** Security rule 6: the first pin refusal in chain order, read case-sensitively. */
    private fun pinOf(chain: Chain): Pair<ConnResult, String?>? = chain.items
        .filterIsInstance<CertificateException>()
        .firstNotNullOfOrNull { x ->
            val m = x.message ?: ""
            when {
                "pinned certificate: Wrong" in m -> verdict(ConnResult.PinWrong)
                "pinned certificate: Expired" in m -> verdict(ConnResult.PinExpired)
                else -> null
            }
        }

    /** The rows of [classify] after the pin, top to bottom; the first that applies decides. */
    private val ROWS: List<(Chain) -> Pair<ConnResult, String?>?> = listOf(
        { c -> if (c.has(UnknownHostException::class.java)) verdict(ConnResult.NoName) else null },
        { c ->
            if (c.has(NoRouteToHostException::class.java) || c.says("unreachable")) verdict(ConnResult.Unreachable)
            else null
        },
        { c -> if (c.says("refused")) verdict(ConnResult.Refused) else null },
        { c -> if (c.says("connection reset", "broken pipe")) verdict(ConnResult.Closed, "connection reset") else null },
        { c ->
            if (c.has(SocketTimeoutException::class.java) || c.says("timed out") || c.saysExactly("timeout"))
                verdict(ConnResult.Timeout)
            else null
        },
        { c -> if (c.has(ConnectException::class.java)) verdict(ConnResult.Unreachable) else null },
        { c -> if (c.has(SSLException::class.java)) verdict(ConnResult.Tls, c.top.message?.take(80)) else null },
    )

    fun classify(e: Throwable): Pair<ConnResult, String?> {
        val chain = Chain(e)
        return pinOf(chain)
            ?: ROWS.firstNotNullOfOrNull { it(chain) }
            ?: verdict(ConnResult.Failed, "${e.javaClass.simpleName}: ${e.message.orEmpty()}".take(100))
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
     *
     * One loop owns the round: it starts probes in list order while fewer than `parallel` are out,
     * then waits for the next outcome on a channel. The first answer ends the round.
     */
    suspend fun choose(
        candidates: List<String>,
        timeoutMs: Long = PROBE_TIMEOUT_MS,
        parallel: Int = PARALLEL,
        probe: suspend (String) -> Boolean,
    ): String? {
        if (candidates.isEmpty()) return null
        val queue = ArrayDeque(candidates) // a snapshot: the caller's list may change under us
        val width = parallel.coerceAtLeast(1)
        return withTimeoutOrNull(roundLimit(queue.size, width, timeoutMs)) {
            coroutineScope {
                val outcomes = Channel<String?>(Channel.UNLIMITED) // the address that answered, or null
                var out = 0
                var winner: String? = null
                while (winner == null && (out > 0 || queue.isNotEmpty())) {
                    while (out < width && queue.isNotEmpty()) {
                        val c = queue.removeFirst()
                        out++
                        // UNDISPATCHED: this probe has begun before the next one is started.
                        launch(start = CoroutineStart.UNDISPATCHED) {
                            outcomes.trySend(c.takeIf { answers(c, timeoutMs, probe) })
                        }
                    }
                    winner = outcomes.receive()
                    out--
                }
                coroutineContext.cancelChildren() // the losers still out
                winner
            }
        }
    }

    /** `timeoutMs` for each wave of `width` candidates, plus the grace; saturating, never negative. */
    private fun roundLimit(count: Int, width: Int, timeoutMs: Long): Long {
        val waves = (count + width - 1L) / width
        val perWave = timeoutMs.coerceAtLeast(0)
        if (perWave != 0L && waves > (Long.MAX_VALUE - ROUND_GRACE_MS) / perWave) return Long.MAX_VALUE
        return perWave * waves + ROUND_GRACE_MS
    }

    /** Whether one probe answered `true` in its time. Only the caller's own cancellation escapes. */
    private suspend fun answers(c: String, timeoutMs: Long, probe: suspend (String) -> Boolean): Boolean {
        val said = runCatching { withTimeoutOrNull(timeoutMs) { probe(c) } }
        // A probe's failure, its own stray CancellationException included, is just not an answer;
        // but if this coroutine itself was cancelled, that propagates.
        currentCoroutineContext().ensureActive()
        return said.getOrNull() == true
    }

    // ---- URLs -----------------------------------------------------------------------------------

    data class Origin(val scheme: String, val host: String, val port: Int)

    /**
     * One reading of a URL into the parts this file needs; every URL function works from it.
     *
     * [origin] is the URL's origin, null unless it has a scheme and a non-empty host. [tail] is
     * the path (or `/`), `?query` and `#fragment`, exactly as written: what [rebase] carries over.
     */
    private class Url private constructor(val origin: Origin?, val tail: String) {
        companion object {
            private val DEFAULT_PORTS = mapOf("https" to 443, "wss" to 443, "http" to 80, "ws" to 80)

            /** [text] (surrounding whitespace ignored), or null when `java.net.URI` can't parse it. */
            fun read(text: String): Url? {
                val u = try {
                    URI(text.trim())
                } catch (e: URISyntaxException) {
                    return null
                }
                return Url(originOf(u), tailOf(u))
            }

            private fun originOf(u: URI): Origin? {
                val scheme = u.scheme?.lowercase() ?: return null
                val host = normalHost(u.host ?: return null).ifEmpty { return null }
                val port = if (u.port >= 0) u.port else DEFAULT_PORTS[scheme] ?: -1
                return Origin(scheme, host, port)
            }

            private fun tailOf(u: URI): String = buildString {
                append(u.rawPath.orEmpty().ifEmpty { "/" })
                u.rawQuery?.let { append('?').append(it) }
                u.rawFragment?.let { append('#').append(it) }
            }

            /**
             * A host as compared: whitespace around it ignored, then at most one `[` at the start and
             * one `]` at the end left out, in lower case. The two ends are found on the trimmed text
             * at once; they can't overlap, because one character can't be both brackets.
             */
            fun normalHost(host: String): String {
                val t = host.trim()
                val from = if (t.startsWith('[')) 1 else 0
                val to = if (t.endsWith(']')) t.length - 1 else t.length
                return t.substring(from, to).lowercase()
            }
        }
    }

    fun originOf(url: String): Origin? = Url.read(url)?.origin

    fun hostOf(host: String): String = Url.normalHost(host)

    /** Security rule 4: scheme, host and port, all three; anything unparsable is never the same. */
    fun sameOrigin(a: String, b: String): Boolean {
        val oa = originOf(a) ?: return false
        return oa == originOf(b)
    }

    fun rebase(url: String, base: String): String {
        val u = Url.read(url) ?: return url
        return base.trimEnd('/') + u.tail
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

    /** One route kind's failures in use: the current streak, when it last failed, and its demotion end. */
    private class Health {
        var streak = 0
        var lastFailure: Long? = null
        var demotedUntil: Long? = null
    }

    private val health: Map<RouteKind, Health> = RouteKind.entries.associateWith { Health() }

    val base: String
        get() = localBase?.takeIf { kind == RouteKind.Local } ?: remoteBase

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
        val h = health.getValue(k)
        val continues = h.lastFailure?.let { now - it <= HEALTH_WINDOW_MS } == true
        h.streak = if (continues) (h.streak + 1).coerceAtMost(STREAK_HOLDS.size) else 1
        h.lastFailure = now
        val hold = STREAK_HOLDS[h.streak - 1]
        h.demotedUntil = now + hold // replaces any end, a later one included
        return hold
    }

    fun hold(k: RouteKind, until: Long) {
        val h = health.getValue(k)
        h.demotedUntil = maxOf(h.demotedUntil ?: until, until)
    }

    fun demoted(now: Long): Set<RouteKind> =
        health.filterValues { h -> h.demotedUntil.let { it != null && it > now } }.keys

    fun wantsRecheck(net: NetKind, hotspot: Boolean, known: List<String>, hotspotGateways: List<String>): Boolean =
        kind != RouteKind.Local &&
            RoutePolicy.shouldProbe(net, hotspot) &&
            (known(known).any(String::isNotBlank) || RoutePolicy.candidates(emptyList(), hotspotGateways).isNotEmpty())

    companion object {
        const val HEALTH_WINDOW_MS = 300_000L

        /** The hold after a failure, by the streak's length (1, 2, …); the last one for longer streaks. */
        private val STREAK_HOLDS = longArrayOf(0, 8_000, 16_000, 32_000, 64_000, 120_000)
    }
}

/** How often to look for Local again while not on it. */
class RecheckBackoff(now: Long) {
    /** What one call to [due] saw, to compare the next call with. */
    private data class Seen(val hotspot: Boolean, val network: Any?, val near: Boolean)

    private var previous: Seen? = null

    /** When the next re-check falls due. Gap 0 counts as set when this was made. */
    private var nextAt: Long = now + RoutePolicy.recheckDelayMs(0)

    /** The number of the next gap to set (saturating; every table is flat by then). */
    private var gapNo: Int = 1

    private fun startsOver(was: Seen?, now: Seen): Boolean =
        (now.hotspot && was?.hotspot != true) ||
            (was != null && now.network != was.network) ||
            (now.near && was?.near != true)

    fun due(now: Long, gateways: List<String>, network: Any?, near: Boolean = false): Boolean {
        val seen = Seen(gateways.isNotEmpty(), network, near)
        if (startsOver(previous, seen)) {
            nextAt = now
            gapNo = 0
        }
        previous = seen
        if (now < nextAt) return false
        nextAt = now + if (near) RoutePolicy.nearRecheckMs(gapNo) else RoutePolicy.recheckDelayMs(gapNo)
        gapNo = (gapNo + 1).coerceAtMost(GAP_CAP)
        return true
    }

    private companion object {
        const val GAP_CAP = 64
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
    /** Most preferred first: not demoted before demoted, then Local before Remote. */
    private val preference: Comparator<RouteKind> = compareBy({ it in demoted }, { it.ordinal })

    /** Security rule 7: only ever a route in [answered]; null when nothing answered. */
    fun settle(answered: Set<RouteKind>, pending: Set<RouteKind>): RouteKind? {
        val best = answered.minWithOrNull(preference) ?: return null
        val couldBeatIt = (pending - answered).filter { preference.compare(it, best) < 0 }
        return when {
            couldBeatIt.isEmpty() -> best
            best in demoted -> null // a demoted route is only taken once nothing better can come
            waitForLocal && RouteKind.Local in couldBeatIt -> null
            else -> best
        }
    }

    private val localUsable: Boolean get() = RouteKind.Local !in demoted

    fun upgrade(current: RouteKind, k: RouteKind): Boolean =
        current == RouteKind.Remote && k == RouteKind.Local && localUsable

    fun mayImprove(current: RouteKind, pending: Set<RouteKind>): Boolean =
        current == RouteKind.Remote && RouteKind.Local in pending && localUsable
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
        val local = r?.takeIf { it.winner == null }?.of(RouteKind.Local)?.takeIf { it.tried } ?: return null
        return if (local.result == ConnResult.PinWrong) RouteProblem.WrongMac else RouteProblem.LocalOnly
    }
}
