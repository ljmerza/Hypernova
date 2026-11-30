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
data class LocalNetFacts(val listenOn: Int, val ips: List<String>, val certHash: String, val phoneCredential: Boolean) {
    companion object {
        const val USUAL_PORT = 47323

        private val NUMBER = Regex("^[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?$")

        /** Null when there is no well-formed SHA-256 fingerprint to pin (security rule 5). */
        fun read(o: JSONObject?): LocalNetFacts? {
            if (o == null) return null
            val fp = fingerprintOf(o.opt("certHash")) ?: return null
            return LocalNetFacts(
                listenOn = portOf(o.opt("listenOn")),
                ips = addressesOf(o.opt("ips")),
                certHash = fp,
                phoneCredential = deviceCertOf(o.opt("hasDeviceCertificate")),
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
                    if (!NUMBER.matches(s)) return USUAL_PORT
                    s.toDoubleOrNull() ?: return USUAL_PORT
                }
                else -> return USUAL_PORT
            }
            if (d.isNaN() || d.isInfinite()) return USUAL_PORT
            // Whole number by dropping any fraction; range checked before converting so nothing wraps.
            if (d < 1.0 || d >= 65536.0) return USUAL_PORT
            val p = d.toLong().toInt()
            return if (p in 1..65535) p else USUAL_PORT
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

enum class LaneKind { Near, Far }

enum class Carrier { Offline, Cellular, Wireless }

object LaneRules {
    const val MOST_ADDRESSES = 300
    const val RETEST_MS = 120_000L
    const val RETEST_MAX_MS = 1_800_000L
    const val PING_TIMEOUT_MS = 4_000L
    const val LANE_PING_MS = 8_000L
    const val BROKE_RETEST_MS = 8_000L
    const val BEAT_MS = 30_000L
    const val NEAR_RETEST_MS = 30_000L
    const val RECENT_MS = 3_000L
    const val AT_ONCE = 128
    const val SWEEP_DIAL_MS = 1_500L

    /** Grace added to a round's overall time in [pick]. */
    private const val ROUND_GRACE_MS = 500L

    /** How many exceptions [sortOut] looks at, `e` included. */
    private const val CHAIN_MAX = 8

    // ---- the numbers ----------------------------------------------------------------------------
    //
    // Each back-off is a short table whose last entry repeats for ever; an argument picks its row,
    // anything below the first row reading as the first and anything past the end as the last.

    private val FAILED_STEPS = longArrayOf(8_000, 16_000, 32_000, 64_000, RETEST_MS)
    private val NEAR_STEPS = longArrayOf(NEAR_RETEST_MS, 60_000, RETEST_MS)
    private val DELAY_STEPS = longArrayOf(RETEST_MS, 240_000, 480_000, 960_000, RETEST_MAX_MS)

    private fun LongArray.row(n: Int): Long = this[n.coerceIn(0, lastIndex)]

    fun brokeRetestMs(failures: Int): Long = FAILED_STEPS.row(failures)

    fun nearRetestMs(tries: Int): Long = NEAR_STEPS.row(tries)

    fun retestDelayMs(tries: Int): Long = DELAY_STEPS.row(tries)

    fun worthPing(net: Carrier, hotspot: Boolean): Boolean = net != Carrier.Offline || hotspot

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

    fun sharesSubnet(phone: List<Pair<String, Int>>, mac: List<String>): Boolean {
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
    fun addressesToTry(known: List<String>, hotspotGateways: List<String>): List<String> {
        val given = known.asSequence().map(String::trim).filter(String::isNotEmpty)
        val swept = hotspotGateways.asSequence().flatMap(::hotspotHosts)
        return (given + swept).distinct().take(MOST_ADDRESSES).toList()
    }

    /** Security rule 2: always `https://`. */
    fun urlFor(address: String, port: Int): String {
        var h = address.trim()
        val zone = h.indexOf('%')
        if (zone >= 0) h = h.substring(0, zone)
        if (h.contains(':') && !h.startsWith("[")) h = "[$h]"
        return "https://$h:$port"
    }

    /** Security rule 3: https, exactly the listener's port, exactly one of its addresses. */
    fun isListener(base: String, addresses: List<String>, port: Int): Boolean {
        val o = siteOf(base) ?: return false
        if (o.protocol != "https" || o.listenOn != port) return false
        return addresses.any { a ->
            val h = normalHost(a.trim().substringBefore('%'))
            h.isNotEmpty() && h == o.hostname
        }
    }

    // ---- failures -------------------------------------------------------------------------------

    /** What [sortOut] reads: `e` and its causes, at most [CHAIN_MAX], ending at a self-cause. */
    private class Chain(val top: Throwable) {
        val items: List<Throwable> =
            generateSequence(top) { t -> t.cause?.takeUnless { it === t } }.take(CHAIN_MAX).toList()
        private val said: List<String> = items.mapNotNull { it.message?.lowercase() }

        fun has(type: Class<out Throwable>): Boolean = items.any(type::isInstance)
        fun says(vararg words: String): Boolean = said.any { m -> words.any { it in m } }
        fun saysExactly(word: String): Boolean = word in said
    }

    private fun verdict(r: DialResult, detail: String? = null) = r to detail

    /** Security rule 6: the first pin refusal in chain order, read case-sensitively. */
    private fun pinOf(chain: Chain): Pair<DialResult, String?>? = chain.items
        .filterIsInstance<CertificateException>()
        .firstNotNullOfOrNull { x ->
            val m = x.message ?: ""
            when {
                "pinned certificate: Wrong" in m -> verdict(DialResult.AnchorWrong)
                "pinned certificate: Expired" in m -> verdict(DialResult.AnchorStale)
                else -> null
            }
        }

    /** The rows of [sortOut] after the pin, top to bottom; the first that applies decides. */
    private val ROWS: List<(Chain) -> Pair<DialResult, String?>?> = listOf(
        { c -> if (c.has(UnknownHostException::class.java)) verdict(DialResult.NoDns) else null },
        { c ->
            if (c.has(NoRouteToHostException::class.java) || c.says("unreachable")) verdict(DialResult.NoRoute)
            else null
        },
        { c -> if (c.says("refused")) verdict(DialResult.Rejected) else null },
        { c -> if (c.says("connection reset", "broken pipe")) verdict(DialResult.Shut, "connection reset") else null },
        { c ->
            if (c.has(SocketTimeoutException::class.java) || c.says("timed out") || c.saysExactly("timeout"))
                verdict(DialResult.TooSlow)
            else null
        },
        { c -> if (c.has(ConnectException::class.java)) verdict(DialResult.NoRoute) else null },
        { c -> if (c.has(SSLException::class.java)) verdict(DialResult.BadTls, c.top.message?.take(80)) else null },
    )

    fun sortOut(e: Throwable): Pair<DialResult, String?> {
        val chain = Chain(e)
        return pinOf(chain)
            ?: ROWS.firstNotNullOfOrNull { it(chain) }
            ?: verdict(DialResult.Broke, "${classWord(e)}: ${e.message.orEmpty()}".take(100))
    }

    /**
     * An exception's class simple name as the log has always shown it: a class the app's names table renamed
     * (CHANGE-7) shows its old name, kept as data; any other class shows its own.
     */
    private fun classWord(e: Throwable): String = e.javaClass.simpleName.let { OLD_CLASS_NAMES[it] ?: it }

    /** Each class the names table renames: its new simple name to its old one. */
    private val OLD_CLASS_NAMES: Map<String, String> = mapOf(
        "Issue" to "Problem", "CallerException" to "ApiException", "Http" to "Net", "Caller" to "Api",
        "DialKind" to "ConnKind", "DialResult" to "ConnResult", "DialEntry" to "ConnEntry",
        "DialRing" to "ConnRing", "DialScrub" to "ConnScrub", "DialText" to "ConnText", "DialLog" to "ConnLog",
        "Asn1" to "Der", "SigningRequest" to "Csr", "PhoneKeys" to "DeviceIdentity",
        "PhoneCredentialStore" to "DeviceCertStore", "ReachState" to "LinkState", "Reach" to "Link",
        "Ruling" to "Answer", "Replies" to "Answers", "ChatOrder" to "NewSessionRequest", "Station" to "Hub",
        "StationException" to "HubException", "TtyBusy" to "TerminalBusy", "LlmChange" to "ModelSwitch",
        "PaidLlm" to "PaidModel", "AnchorResult" to "PinResult", "Anchor" to "Pin", "AnchoredTls" to "PinnedTls",
        "HttpLane" to "NetRoute", "OpenLanes" to "ActiveRoutes", "LocalNetLanes" to "LanRouter",
        "ChatState" to "SessionState", "ChatStage" to "Phase", "Chat" to "Session", "HoldUp" to "Blocked",
        "Identity" to "Account", "Cap" to "Limit", "Signin" to "Login", "AllowancePace" to "UsageRate",
        "Allowance" to "Usage", "Computer" to "Mac", "Power" to "MacBattery", "PermitKind" to "ApprovalKind",
        "Mood" to "Tone", "ShortcutKind" to "CommandKind", "Delivery" to "SendStatus", "Post" to "Item",
        "Mine" to "User", "Reply" to "Assistant", "Call" to "Tool", "Shell" to "Terminal", "Patch" to "Diff",
        "Permit" to "Approval", "Musing" to "Thinking", "RoundEnd" to "Result", "Alert" to "Notice",
        "WorkerCard" to "AgentCard", "PipelineCard" to "WorkflowCard", "WorkerState" to "AgentState",
        "WorkerView" to "AgentView", "StageState" to "PhaseState", "StageView" to "PhaseView",
        "PipelineView" to "WorkflowView", "ShortcutPrintout" to "CommandOutput", "PatchLine" to "DiffLine",
        "Inquiry" to "Question", "Choice" to "Option", "Settlement" to "Resolution", "Screen" to "Route",
        "Documents" to "Files", "Document" to "FileView", "Page" to "Web", "Tty" to "Terminal",
        "Worker" to "Agent", "BackendEdit" to "ProviderEdit", "Navigator" to "Nav", "EnrolSteps" to "PairFlow",
        "Busy" to "Working", "Finished" to "Done", "Broke" to "Failed", "Flash" to "Toast",
        "AreYouSure" to "Confirm", "Enrolment" to "Pairing", "EnrolUrl" to "PairLink",
        "EnrolUrls" to "PairLinks", "Sort" to "Kind", "EnrolmentStore" to "PairingStore", "Enroller" to "Pairer",
        "LocalNetFacts" to "LanInfo", "LaneKind" to "RouteKind", "Carrier" to "NetKind",
        "LaneRules" to "RoutePolicy", "Site" to "Origin", "LaneChooser" to "RouteChooser",
        "RetestEasing" to "RecheckBackoff", "LaneTry" to "RouteTry", "LaneReport" to "RouteReport",
        "RoundReferee" to "RoundJudge", "LaneIssue" to "RouteProblem", "LaneText" to "RouteWords",
    )

    private val WORST_ORDER = listOf(
        DialResult.AnchorWrong, DialResult.AnchorStale, DialResult.Rejected, DialResult.BadTls, DialResult.BadHttp,
        DialResult.NoRoute, DialResult.TooSlow, DialResult.NoDns, DialResult.Broke,
    )

    fun gravest(results: Collection<DialResult>): DialResult? = WORST_ORDER.firstOrNull { it in results }

    // ---- the round ------------------------------------------------------------------------------

    /**
     * Security rule 7: returns only a candidate whose probe returned `true` within [timeoutMs] of its
     * own start, and nothing once the round's overall time is up.
     *
     * One loop owns the round: it starts probes in list order while fewer than `parallel` are out,
     * then waits for the next outcome on a channel. The first answer ends the round.
     */
    suspend fun pick(
        candidates: List<String>,
        timeoutMs: Long = PING_TIMEOUT_MS,
        parallel: Int = AT_ONCE,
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

    data class Site(val protocol: String, val hostname: String, val listenOn: Int)

    /**
     * One reading of a URL into the parts this file needs; every URL function works from it.
     *
     * [origin] is the URL's origin, null unless it has a scheme and a non-empty host. [tail] is
     * the path (or `/`), `?query` and `#fragment`, exactly as written: what [moveTo] carries over.
     */
    private class Url private constructor(val origin: Site?, val tail: String) {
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

            private fun originOf(u: URI): Site? {
                val scheme = u.scheme?.lowercase() ?: return null
                val host = normalHost(u.host ?: return null).ifEmpty { return null }
                val port = if (u.port >= 0) u.port else DEFAULT_PORTS[scheme] ?: -1
                return Site(scheme, host, port)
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

    fun siteOf(url: String): Site? = Url.read(url)?.origin

    fun normalHost(host: String): String = Url.normalHost(host)

    /** Security rule 4: scheme, host and port, all three; anything unparsable is never the same. */
    fun sameSite(a: String, b: String): Boolean {
        val oa = siteOf(a) ?: return false
        return oa == siteOf(b)
    }

    fun moveTo(url: String, base: String): String {
        val u = Url.read(url) ?: return url
        return base.trimEnd('/') + u.tail
    }
}

/** The route held between rounds. */
class LaneChooser(private val remoteBase: String, private val port: Int) {
    var category: LaneKind = LaneKind.Far
        private set
    var nearUrl: String? = null
        private set
    var lastPick: String? = null
        private set

    /** One route kind's failures in use: the current streak, when it last failed, and its demotion end. */
    private class Fitness {
        var streak = 0
        var lastFailure: Long? = null
        var demotedUntil: Long? = null
    }

    private val health: Map<LaneKind, Fitness> = LaneKind.entries.associateWith { Fitness() }

    val url: String
        get() = nearUrl?.takeIf { category == LaneKind.Near } ?: remoteBase

    fun fix(winner: String?, lanPort: Int = port) {
        if (winner != null) {
            category = LaneKind.Near
            nearUrl = LaneRules.urlFor(winner, lanPort)
            lastPick = winner
        } else {
            category = LaneKind.Far
            nearUrl = null
        }
    }

    fun merged(reported: List<String>): List<String> {
        val w = lastPick ?: return reported
        return listOf(w) + reported
    }

    fun localBroke() {
        category = LaneKind.Far
        nearUrl = null
    }

    fun brokeInUse(k: LaneKind, now: Long): Long {
        val h = health.getValue(k)
        val continues = h.lastFailure?.let { now - it <= HEALTH_BUCKET_MS } == true
        h.streak = if (continues) (h.streak + 1).coerceAtMost(STREAK_HOLDS.size) else 1
        h.lastFailure = now
        val hold = STREAK_HOLDS[h.streak - 1]
        h.demotedUntil = now + hold // replaces any end, a later one included
        return hold
    }

    fun pause(k: LaneKind, until: Long) {
        val h = health.getValue(k)
        h.demotedUntil = maxOf(h.demotedUntil ?: until, until)
    }

    fun sidelined(now: Long): Set<LaneKind> =
        health.filterValues { h -> h.demotedUntil.let { it != null && it > now } }.keys

    fun wantsRetest(net: Carrier, hotspot: Boolean, known: List<String>, hotspotGateways: List<String>): Boolean =
        category != LaneKind.Near &&
            LaneRules.worthPing(net, hotspot) &&
            (merged(known).any(String::isNotBlank) || LaneRules.addressesToTry(emptyList(), hotspotGateways).isNotEmpty())

    companion object {
        const val HEALTH_BUCKET_MS = 300_000L

        /** The hold after a failure, by the streak's length (1, 2, …); the last one for longer streaks. */
        private val STREAK_HOLDS = longArrayOf(0, 8_000, 16_000, 32_000, 64_000, 120_000)
    }
}

/** How often to look for Local again while not on it. */
class RetestEasing(now: Long) {
    /** What one call to [time] saw, to compare the next call with. */
    private data class Seen(val hotspot: Boolean, val network: Any?, val near: Boolean)

    private var previous: Seen? = null

    /** When the next re-check falls due. Gap 0 counts as set when this was made. */
    private var nextAt: Long = now + LaneRules.retestDelayMs(0)

    /** The number of the next gap to set (saturating; every table is flat by then). */
    private var gapNo: Int = 1

    private fun startsOver(was: Seen?, now: Seen): Boolean =
        (now.hotspot && was?.hotspot != true) ||
            (was != null && now.network != was.network) ||
            (now.near && was?.near != true)

    fun time(now: Long, gateways: List<String>, network: Any?, near: Boolean = false): Boolean {
        val seen = Seen(gateways.isNotEmpty(), network, near)
        if (startsOver(previous, seen)) {
            nextAt = now
            gapNo = 0
        }
        previous = seen
        if (now < nextAt) return false
        nextAt = now + if (near) LaneRules.nearRetestMs(gapNo) else LaneRules.retestDelayMs(gapNo)
        gapNo = (gapNo + 1).coerceAtMost(GAP_CAP)
        return true
    }

    private companion object {
        const val GAP_CAP = 64
    }
}

@Immutable
data class LaneTry(
    val lane: LaneKind,
    val outcome: DialResult,
    val aim: String? = null,
    val timeSpent: Long? = null,
    val because: String? = null,
) {
    val attempted: Boolean get() = outcome != DialResult.Passed
}

@Immutable
data class LaneReport(val moment: Long, val carrier: Carrier, val local: Boolean, val attempts: List<LaneTry>, val pick: LaneKind?) {
    fun forLane(k: LaneKind): LaneTry? = attempts.lastOrNull { it.lane == k }
}

/** When a round may settle. */
class RoundReferee(private val waitForLocal: Boolean, private val demoted: Set<LaneKind> = emptySet()) {
    /** Most preferred first: not demoted before demoted, then Local before Remote. */
    private val preference: Comparator<LaneKind> = compareBy({ it in demoted }, { it.ordinal })

    /** Security rule 7: only ever a route in [answered]; null when nothing answered. */
    fun decide(answered: Set<LaneKind>, pending: Set<LaneKind>): LaneKind? {
        val best = answered.minWithOrNull(preference) ?: return null
        val couldBeatIt = (pending - answered).filter { preference.compare(it, best) < 0 }
        return when {
            couldBeatIt.isEmpty() -> best
            best in demoted -> null // a demoted route is only taken once nothing better can come
            waitForLocal && LaneKind.Near in couldBeatIt -> null
            else -> best
        }
    }

    private val localUsable: Boolean get() = LaneKind.Near !in demoted

    fun better(current: LaneKind, k: LaneKind): Boolean =
        current == LaneKind.Far && k == LaneKind.Near && localUsable

    fun couldImprove(current: LaneKind, pending: Set<LaneKind>): Boolean =
        current == LaneKind.Far && LaneKind.Near in pending && localUsable
}

enum class LaneIssue { NearOnly, WrongComputer }

/** The words a log shows. Security rule 8: fixed words, route names, results and the given `why` only. */
object LaneText {
    fun outcomeText(r: DialResult): String = when (r) {
        DialResult.Fine -> "answered"
        DialResult.Rejected -> "refused"
        DialResult.TooSlow -> "no answer"
        DialResult.NoRoute -> "unreachable"
        DialResult.NoDns -> "no such name"
        DialResult.AnchorWrong -> "another certificate"
        DialResult.AnchorStale -> "certificate out of date"
        DialResult.BadTls -> "TLS failed"
        DialResult.BadHttp -> "an error status"
        DialResult.Shut -> "closed"
        DialResult.Broke -> "failed"
        DialResult.Passed -> "not tried"
        DialResult.Note -> "noted"
    }

    private fun nameOf(k: LaneKind) = when (k) {
        LaneKind.Near -> "Local"
        LaneKind.Far -> "base URL"
    }

    fun gist(rep: LaneReport, upgrade: Boolean): String {
        val others = LaneKind.entries
            .filter { it != rep.pick }
            .mapNotNull { k ->
                val t = rep.forLane(k) ?: return@mapNotNull null
                if (t.attempted) "${nameOf(k)} ${outcomeText(t.outcome)}"
                else "${nameOf(k)} not tried (${t.because ?: "nothing to try"})"
            }
            .joinToString(", ")
        return when (rep.pick) {
            LaneKind.Near -> {
                val head = if (upgrade) "Local answered after all: moving to it" else "Local answered"
                if (others.isEmpty()) head else "$head; $others"
            }
            LaneKind.Far -> {
                val head = "the base URL answered as it is"
                if (others.isEmpty()) head else "$head; $others"
            }
            null -> {
                val head = if (others.isEmpty()) "nothing answered" else "nothing answered: $others"
                "$head; the base URL is the fallback"
            }
        }
    }

    fun issue(r: LaneReport?): LaneIssue? {
        val local = r?.takeIf { it.pick == null }?.forLane(LaneKind.Near)?.takeIf { it.attempted } ?: return null
        return if (local.outcome == DialResult.AnchorWrong) LaneIssue.WrongComputer else LaneIssue.NearOnly
    }
}
