// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.prudnikweb.hypernova.data.web.PinnedListener
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionSpec
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.Inet4Address
import java.net.InterfaceAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** What [Anchor.test] found. */
enum class AnchorResult { Fine, Mismatch, Stale, Absent }

/**
 * The pin: the SHA-256 of the listener certificate's DER encoding, learnt at pairing. It is the only trust
 * there is for the local listener (SPEC security rules 1 to 4).
 */
object Anchor {
    private val HEX = "0123456789abcdef".toCharArray()

    /** 64 lowercase hexadecimal digits. */
    fun sha256Text(bytes: ByteArray): String {
        val d = MessageDigest.getInstance("SHA-256").digest(bytes)
        val out = CharArray(d.size * 2)
        for (i in d.indices) {
            val v = d[i].toInt() and 0xff
            out[2 * i] = HEX[v ushr 4]
            out[2 * i + 1] = HEX[v and 0x0f]
        }
        return String(out)
    }

    fun certHash(cert: X509Certificate): String = sha256Text(cert.encoded)

    /**
     * Rule 1: only the first certificate counts, by fingerprint alone (letter case ignored); a blank or
     * malformed pin matches nothing. Rule 2: the pinned certificate within its dates, both ends valid.
     */
    fun test(chain: Array<out X509Certificate>?, fingerprint: String, now: Long = System.currentTimeMillis()): AnchorResult {
        if (chain == null || chain.isEmpty()) return AnchorResult.Absent
        @Suppress("USELESS_CAST")
        val first = chain[0] as X509Certificate? ?: return AnchorResult.Absent // Java may hand us a null
        val pin = wellFormed(fingerprint) ?: return AnchorResult.Mismatch
        val actual = try {
            certHash(first)
        } catch (e: Exception) {
            return AnchorResult.Mismatch
        }
        if (!MessageDigest.isEqual(actual.toByteArray(Charsets.US_ASCII), pin.toByteArray(Charsets.US_ASCII))) {
            return AnchorResult.Mismatch
        }
        val start = first.notBefore?.time ?: return AnchorResult.Stale
        val end = first.notAfter?.time ?: return AnchorResult.Stale
        if (now < start || now > end) return AnchorResult.Stale
        return AnchorResult.Fine
    }

    /** Rules 1 to 4: a trust manager for servers only, trusting nothing but the pin. */
    fun trustCheck(fingerprint: String, now: () -> Long = System::currentTimeMillis): X509TrustManager =
        PinTrustManager(fingerprint, now)

    /** The pin lowercased when it is exactly 64 hexadecimal digits; anything else is no pin at all. */
    private fun wellFormed(fp: String?): String? {
        if (fp == null) return null
        val p = fp.lowercase()
        if (p.length != 64 || !p.all { it in '0'..'9' || it in 'a'..'f' }) return null
        return p
    }

    /**
     * The word a refusal's message carries for [r]: today's word for each entry (its name before CHANGE-7), kept
     * as data, because the message reaches the connection log a person reads and the rules file reads it back.
     */
    private fun wordOf(r: AnchorResult): String = when (r) {
        AnchorResult.Fine -> "Ok"
        AnchorResult.Mismatch -> "Wrong"
        AnchorResult.Stale -> "Expired"
        AnchorResult.Absent -> "Missing"
    }

    /**
     * Extended, so the platform adds no checks of its own around it (no hostname, no chain building): what
     * this says is all there is. Every refusal is a [CertificateException] whose message holds only the
     * verdict (rule 3).
     */
    private class PinTrustManager(private val fingerprint: String, private val now: () -> Long) : X509ExtendedTrustManager() {
        private fun server(chain: Array<out X509Certificate>?) {
            val r = try {
                test(chain, fingerprint, now())
            } catch (e: Exception) {
                AnchorResult.Mismatch
            }
            if (r != AnchorResult.Fine) throw CertificateException("pinned certificate: ${wordOf(r)}")
        }

        private fun client(): Nothing = throw CertificateException("pinned trust: never trusts a client")

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = server(chain)
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = server(chain)
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = server(chain)
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = client()
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = client()
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = client()
        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        override fun toString() = "PinTrustManager" // never the pin
    }
}

/** The pinned TLS client (rules 5, 6, 8, 9). */
object AnchoredTls {
    /** Every pinned socket factory made here, with the trust manager its context holds. */
    private val made = WeakHashMap<SSLSocketFactory, X509TrustManager>()

    /** The pin replaces the host name check (addresses are IP addresses). Only ever on a pinned client. */
    private val anyHost = HostnameVerifier { _, _ -> true }

    fun http(fingerprint: String, identity: PhoneKeys?, connectTimeoutMs: Long = 4_000): OkHttpClient {
        val tm = Anchor.trustCheck(fingerprint)
        // Rule 6: the identity's key manager, or none at all (never the platform's default key store).
        val kms: Array<KeyManager> = if (identity != null) arrayOf(identity.keyChooser()) else arrayOf()
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(kms, arrayOf(tm), null)
        val sf = ctx.socketFactory
        synchronized(made) { made[sf] = tm }
        return OkHttpClient.Builder()
            .sslSocketFactory(sf, tm)
            .hostnameVerifier(anyHost)
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS)) // TLS only: no plain http at all
            .followSslRedirects(false) // rule 9: never between https and http
            .proxy(Proxy.NO_PROXY) // the listener is on this network; no proxy learns where it is
            .cookieJar(CookieJar.NO_COOKIES)
            .cache(null)
            .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .eventListenerFactory(DebugNet.events)
            .build()
    }


    /**
     * For trying a whole hotspot subnet at once. Only ever made from a pinned client (anything else is refused,
     * so a sweep can never go out unpinned); it shares that client's TLS setup and has a queue of its own.
     */
    fun scanner(client: OkHttpClient): OkHttpClient {
        require(isOurs(client)) { "not a pinned client" }
        val queue = Dispatcher()
        queue.maxRequests = LaneRules.AT_ONCE
        queue.maxRequestsPerHost = LaneRules.AT_ONCE
        return client.newBuilder()
            .dispatcher(queue)
            .connectTimeout(LaneRules.SWEEP_DIAL_MS, TimeUnit.MILLISECONDS)
            .build()
    }

    /** Built by [http] here: its socket factory is one of ours, with its own trust manager and the any-host check. */
    private fun isOurs(client: OkHttpClient): Boolean {
        val factory = try {
            client.sslSocketFactory
        } catch (e: IllegalStateException) {
            return false // a client with no TLS of its own
        }
        val trust = synchronized(made) { made[factory] } ?: return false
        return trust === client.x509TrustManager && client.hostnameVerifier === anyHost
    }
}

/** Where requests for one server go. */
class HttpLane(
    val root: String,
    val category: LaneKind,
    val http: OkHttpClient,
    val certHash: String? = null,
    val keys: PhoneKeys? = null,
) {
    /** For big transfers: made on first use, then the same object. */
    val transfers: OkHttpClient by lazy(::forTransfers)

    /** The app's own uploads client for [Http.plain]; else [http]'s very TLS setup (rule 5) with a queue of its own. */
    private fun forTransfers(): OkHttpClient {
        if (http === Http.plain) return Http.transfers
        val slow = TimeUnit.MINUTES.toMillis(2)
        return http.newBuilder()
            .dispatcher(Dispatcher())
            .readTimeout(slow, TimeUnit.MILLISECONDS)
            .writeTimeout(slow, TimeUnit.MILLISECONDS)
            .build()
    }

    override fun toString() = "NetRoute($category)" // nothing about the pin or the identity

    companion object {
        fun far(base: String): HttpLane = HttpLane(base, LaneKind.Far, Http.plain)
    }
}


/** Every request for a server asks here for its route (rules 14 and 16). Safe from any thread. */
object OpenLanes {
    private val routers = LinkedHashMap<String, LocalNetLanes>()

    private fun key(base: String) = base.trimEnd('/')

    fun enlist(base: String, r: LocalNetLanes) {
        synchronized(routers) { routers[key(base)] = r }
    }

    fun delist(base: String, r: LocalNetLanes) {
        synchronized(routers) {
            val k = key(base)
            if (routers[k] === r) routers.remove(k)
        }
    }

    fun lane(base: String): HttpLane {
        val r = synchronized(routers) { routers[key(base)] }
        return r?.lane ?: HttpLane.far(base)
    }

    fun listenerFor(url: String): Pair<PinnedListener, PhoneKeys?>? {
        val all = synchronized(routers) { routers.entries.map { it.key to it.value } }
        for ((paired, r) in all) {
            val route = r.lane
            if (route.category != LaneKind.Near) continue
            val fp = route.certHash ?: continue
            if (!LaneRules.sameSite(route.root, url)) continue
            return PinnedListener(listenerBase = route.root, pairedBase = paired, pinSha256 = fp) to route.keys
        }
        return null
    }
}


/**
 * Chooses the route for one paired server and keeps it current: Local whenever it answers through the pin, the
 * paired base URL as it is otherwise.
 *
 * Inside, in a few words:
 * - **Confinement.** All of its state lives on the scope's own dispatcher ([loop]); the network watcher and the
 *   identity are read on `Dispatchers.IO` (except in [keysChanged] on Local, CHANGE-1).
 * - **What it holds.** [held] is the Local hold (the address that answered, its port, and the [Keys] it answered
 *   through) or null for the base URL; [lane] is only ever derived from it ([show]). The rules file's
 *   [LaneChooser] is kept as the [ledger]: failure streaks, holds, demotions, the last address that answered,
 *   and whether a re-check is worth it.
 * - **Keys.** One pinned client per (pin, identity epoch), kept in [keys] for reuse while both stay the same.
 * - **Passes.** A round is a [Pass]; only the [newest] one may decide. Its tries race on a [Board], which applies
 *   the rules file's [RoundReferee] as each try reports, and ends the pass by completing `Board.over`.
 * - **The lookout.** A coroutine that, while not on Local, looks at the network every tick and asks the
 *   rules file's [RetestEasing] whether to look for Local again.
 */
class LocalNetLanes(
    private val network: NetworkWatcher,
    private val ticks: Ticks,
    private val scope: CoroutineScope,
    private val pairing: Enrolment,
    private val identity: () -> PhoneKeys?,
    private val onRoute: (HttpLane) -> Unit,
) {
    constructor(
        network: NetworkWatcher,
        ticks: Ticks,
        scope: CoroutineScope,
        pairing: Enrolment,
        certs: PhoneCredentialStore,
        onRoute: (HttpLane) -> Unit,
    ) : this(network, ticks, scope, pairing, { certs.keys() }, onRoute)

    // ---- the model -------------------------------------------------------------------------------

    /** The pinned client for one pin and one identity (of one identity epoch), with the probing views of it. */
    private class Keys(val pin: String, val identity: PhoneKeys?, val epoch: Int, val http: OkHttpClient) {
        /** For a named address: the same client, never following a redirect (an answer is from the address asked). */
        val direct: OkHttpClient by lazy { http.newBuilder().followRedirects(false).followSslRedirects(false).build() }

        /** For hotspot neighbours: the sweep of the same client, likewise. */
        val sweep: OkHttpClient by lazy { AnchoredTls.scanner(http).newBuilder().followRedirects(false).followSslRedirects(false).build() }
    }

    /** Holding Local: where it answered, and through which keys. */
    private class Held(val address: String, val port: Int, val keys: Keys) {
        val base: String get() = LaneRules.urlFor(address, port)
    }

    /** One round. [outcome] is its first decision, or null when it ended without one. */
    private class Pass(val serial: Int) {
        val outcome = CompletableDeferred<LaneReport?>()
        var job: Job? = null
    }

    /** The latest decided report, when it was decided and how many failures and holds had been noted by then. */
    private class Freshness(val report: LaneReport, val at: Long, val mishaps: Int)

    /** What a pass sees of the server at its start. */
    private class Word(val pin: String?, val port: Int, val addresses: List<String>)

    /** What a pass sees of the network at its start. */
    private class Sight(val kind: Carrier, val gateways: List<String>, val subnets: List<Pair<String, Int>>, val words: String)

    /** What the lookout sees of the network at a tick. */
    private class Look(val kind: Carrier, val gateways: List<String>, val active: Any?, val subnets: List<Pair<String, Int>>)

    /** One probe's verdict. */
    private class Answer(val result: DialResult, val detail: String?, val ms: Long)

    /** Where one probe asks: the current version check, then (on 401 or 404 only) the legacy one. */
    private class Doors(val current: HttpUrl, val legacy: HttpUrl) {
        companion object {
            /** Both checks under [u] at [path] (no trailing `/`), without a query, fragment or user info. */
            fun under(u: HttpUrl, path: String): Doors {
                fun at(p: String) = u.newBuilder().encodedPath(path + p)
                    .query(null).fragment(null).username("").password("").build()
                return Doors(at(CURRENT_HEALTH), at(LEGACY_HEALTH))
            }
        }
    }

    private enum class Phase { Idle, Running, Closed }

    /** The scope's own dispatcher: the router's state is touched only there. */
    private val loop: CoroutineContext =
        scope.coroutineContext[ContinuationInterceptor] ?: Dispatchers.Default.limitedParallelism(1)

    private val ledger = LaneChooser(pairing.address, pairing.localnetPort)

    @Volatile private var phase = Phase.Idle
    private val closed: Boolean get() = phase == Phase.Closed

    private var watch: Watch? = null
    private var lookout: Job? = null
    private var held: Held? = null
    private var keys: Keys? = null
    private var epoch = 0
    private var newest: Pass? = null
    private var passes = 0
    private var mishaps = 0
    private var freshness: Freshness? = null

    // ---- the public state --------------------------------------------------------------------------

    /** The server's latest word on its listener (null until one says). */
    var localNet: LocalNetFacts? = null
        set(value) {
            val before = field
            val pinBefore = pin()
            field = value
            if (!differs(before, value) || closed) return
            // CHANGE-2 / rule 13: the keys go only when the pin in effect changes.
            if (pin() != pinBefore) keys = null
            DialLog.put(DialKind.Computer, DialResult.Note, LaneKind.Near, null, macWords(value))
            begin(LAN_REASON)
        }

    var lane: HttpLane by mutableStateOf(HttpLane.far(pairing.address))
        private set

    val category: LaneKind get() = lane.category

    var findings: LaneReport? by mutableStateOf(null)
        private set

    // ---- lifecycle -------------------------------------------------------------------------------

    fun begin() {
        if (phase != Phase.Idle) return
        phase = Phase.Running
        OpenLanes.enlist(pairing.address, this)
        scope.launch(loop) {
            val made = try {
                withContext(Dispatchers.IO + NonCancellable) { network.watchRoute(::heard) }
            } catch (e: Exception) {
                null
            }
            if (closed) {
                made?.let(::stopQuietly)
                return@launch
            }
            watch = made
            if (made == null) begin(START_REASON)
            restartLookout()
        }
    }

    fun shut() {
        if (closed) return
        phase = Phase.Closed
        OpenLanes.delist(pairing.address, this)
        watch?.let(::stopQuietly)
        watch = null
        lookout?.cancel()
        lookout = null
        newest?.job?.cancel()
    }

    /** The watch's report, from whichever thread it calls on. */
    private fun heard(why: String) {
        scope.launch(loop) {
            if (closed) return@launch
            begin(why)
            restartLookout()
        }
    }

    private fun stopQuietly(w: Watch) {
        try {
            w.stop()
        } catch (e: Exception) {
            // ignored: the router is closed either way
        }
    }

    // ---- what the hub tells it -----------------------------------------------------------------------

    fun broke(kind: LaneKind) {
        if (closed) return
        mishaps++
        val holdMs = ledger.brokeInUse(kind, ticks.elapsed())
        if (holdMs > 0) {
            DialLog.put(DialKind.Pause, DialResult.Note, kind, null, "failed again within minutes: tried after the other routes for ${holdMs / 1000}s")
        }
        if (held != null) leaveLocal()
    }

    fun pause(kind: LaneKind, ms: Long, why: String) {
        if (closed) return
        ledger.pause(kind, ticks.elapsed() + ms)
        mishaps++
        DialLog.put(DialKind.Pause, DialResult.Note, kind, null, "$why: tried after the other routes for ${ms / 1000}s")
        if (kind == LaneKind.Near && held != null) leaveLocal()
    }

    /**
     * CHANGE-1: on Local the route holds keys with the new identity **before this returns**, read right here on
     * the caller's thread, with no suspension. If that can't be done with the route's own pin, Local is left at
     * once and a round looks again. Off Local: a round.
     */
    fun keysChanged() {
        if (closed) return
        epoch++ // whatever keys a pass is building meanwhile hold the old identity: they are never kept or used
        keys = null
        val h = held
        if (h == null) {
            begin(IDENTITY_REASON)
            return
        }
        val pin = pin()
        val fresh = if (pin != null && pin == h.keys.pin) {
            try {
                val id = identity()
                Keys(pin, id, epoch, AnchoredTls.http(pin, id)) // rule 6: the identity only ever in a pinned client
            } catch (e: Exception) {
                null
            }
        } else {
            null // rule 13: never swap in a pin that hasn't answered
        }
        if (fresh == null) {
            leaveLocal()
            begin(IDENTITY_REASON)
            return
        }
        keys = fresh
        held = Held(h.address, h.port, fresh)
        show(notify = false)
    }

    fun retest(reason: String = "re-check") {
        if (!closed) begin(reason)
    }

    suspend fun ready(reason: String): LaneReport = withContext(loop) {
        ensureOpen()
        reusable() ?: awaitDecision(newest?.takeIf { !it.outcome.isCompleted } ?: begin(reason) ?: throw closedError())
    }

    // ---- the server's word --------------------------------------------------------------------------

    private fun pin(): String? = normalPin(localNet?.certHash ?: pairing.certHash)

    private fun port(): Int = localNet?.listenOn ?: pairing.localnetPort

    /** The last address that answered Local, then `lan`'s addresses, then the pairing's. */
    private fun knownAddresses(): List<String> = ledger.merged(localNet?.ips.orEmpty() + pairing.localnetAddresses)

    private fun differs(a: LocalNetFacts?, b: LocalNetFacts?): Boolean = when {
        a == null || b == null -> (a == null) != (b == null)
        else -> a.ips != b.ips || a.certHash != b.certHash || a.listenOn != b.listenOn
    }

    private fun macWords(v: LocalNetFacts?): String {
        if (v == null) return "the Mac's local listener is off"
        val at = v.ips.take(3).joinToString(", ").ifEmpty { "no local address" }
        return "the Mac is at $at on port ${v.listenOn}"
    }

    // ---- keys ---------------------------------------------------------------------------------------

    /** The kept keys, if they are for [pin] and the current identity. */
    private fun kept(pin: String): Keys? = keys?.takeIf { it.pin == pin && it.epoch == epoch }

    /** Keys for [pin]: the kept ones, or new ones built on IO (and kept while still current). */
    private suspend fun keysFor(pin: String): Keys {
        kept(pin)?.let { return it }
        val at = epoch
        val made = withContext(Dispatchers.IO) {
            val id = identity()
            Keys(pin, id, at, AnchoredTls.http(pin, id))
        }
        kept(pin)?.let { return it } // another pass kept some meanwhile: one client per pin and identity
        if (!closed && at == epoch && pin() == pin) keys = made
        return made
    }

    /** The keys a Local decision may hold: for the pin still in effect and the current identity, else none. */
    private fun usable(k: Keys?): Keys? {
        val pin = pin() ?: return null
        if (k == null || k.pin != pin) return null
        return kept(pin) ?: k.takeIf { it.epoch == epoch }
    }

    // ---- the route ----------------------------------------------------------------------------------

    /** Makes [lane] follow [held]; a route with the same base, kind and client is left as the very same object. */
    private fun show(notify: Boolean) {
        if (closed) return
        val h = held
        val next = if (h != null) {
            HttpLane(h.base, LaneKind.Near, h.keys.http, h.keys.pin, h.keys.identity)
        } else {
            HttpLane.far(pairing.address)
        }
        val now = lane
        if (now.root == next.root && now.category == next.category && now.http === next.http) return
        lane = next
        if (notify) onRoute(next)
    }

    private fun leaveLocal() {
        held = null
        ledger.localBroke()
        show(notify = false)
    }

    // ---- prepare ------------------------------------------------------------------------------------

    private fun ensureOpen() {
        if (closed) throw closedError()
    }

    private fun closedError() = CancellationException("the router is closed")

    private fun reusable(): LaneReport? {
        val f = freshness ?: return null
        val fresh = f.report === findings && f.report.pick != null && f.mishaps == mishaps &&
            ticks.elapsed() - f.at < LaneRules.RECENT_MS
        return if (fresh) f.report else null
    }

    /** The first decision of [first], or of the passes that replaced it before it decided (at most 20 in all). */
    private suspend fun awaitDecision(first: Pass): LaneReport {
        var pass = first
        var followed = 1
        while (true) {
            val got = pass.outcome.await()
            ensureOpen()
            if (got != null) return got
            val successor = newest?.takeIf { it.serial > pass.serial }
            if (successor == null || followed >= FOLLOW_AT_MOST) return findings ?: blankReport()
            pass = successor
            followed++
        }
    }

    private fun blankReport() = LaneReport(System.currentTimeMillis(), Carrier.Offline, false, emptyList(), null)

    // ---- the lookout --------------------------------------------------------------------------------

    private fun restartLookout() {
        lookout?.cancel()
        lookout = if (closed) null else scope.launch(loop) { keepLooking() }
    }

    private suspend fun keepLooking() {
        val schedule = RetestEasing(ticks.elapsed())
        while (true) {
            delay(LaneRules.BEAT_MS)
            if (closed) return
            if (held != null) continue // on Local there is nothing better to find
            val look = try {
                withContext(Dispatchers.IO) { Look(network.kind(), network.hotspotGateways(), network.active(), network.subnets()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                continue // the network couldn't be read this time
            }
            if (closed) return
            if (held != null) continue
            val known = knownAddresses()
            val near = look.kind == Carrier.Wireless && LaneRules.sharesSubnet(look.subnets, known)
            val due = schedule.time(ticks.elapsed(), look.gateways, look.active, near)
            if (due && ledger.wantsRetest(look.kind, look.gateways.isNotEmpty(), known, look.gateways)) {
                begin(if (near) NEAR_REASON else PERIODIC_REASON)
            }
        }
    }

    // ---- passes -------------------------------------------------------------------------------------

    /** A new pass, now, replacing the one under way (whose waiters move on to this one). */
    private fun begin(reason: String): Pass? {
        if (closed) return null
        val pass = Pass(++passes)
        val replaced = newest
        newest = pass
        replaced?.job?.cancel()
        val job = scope.launch(loop) { run(pass, reason) }
        pass.job = job
        job.invokeOnCompletion { pass.outcome.complete(null) } // also when cancelled before it began
        return pass
    }

    private suspend fun run(pass: Pass, reason: String) {
        try {
            contest(pass, reason)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (closed) return
            // Rule 12: a pass that throws changes no route, and reports that nothing answered.
            DialLog.put(DialKind.Lane, DialResult.Broke, null, null, "the round stopped: ${classWord(e)}")
            if (newest === pass && !pass.outcome.isCompleted) {
                val blank = blankReport()
                findings = blank
                freshness = null
                pass.outcome.complete(blank)
            }
        }
    }

    /** One pass: look, log, skip what can't be tried, race the rest on a [Board]. */
    private suspend fun contest(pass: Pass, reason: String) {
        val began = ticks.elapsed()
        val word = Word(pin(), port(), knownAddresses())
        val sight = withContext(Dispatchers.IO) {
            Sight(network.kind(), network.hotspotGateways(), network.subnets(), network.words())
        }
        val hotspot = sight.gateways.isNotEmpty()
        val near = sight.kind == Carrier.Wireless && LaneRules.sharesSubnet(sight.subnets, word.addresses)
        DialLog.put(
            DialKind.Net, DialResult.Note, null, null,
            "$reason: ${sight.words}" + (if (near) ", same subnet as the Mac" else "") + (if (hotspot) ", hosting a hotspot" else ""),
        )

        val candidates = if (word.pin != null && LaneRules.worthPing(sight.kind, hotspot)) {
            LaneRules.addressesToTry(word.addresses, sight.gateways)
        } else {
            emptyList()
        }
        val localSkip = when {
            word.pin == null -> "no certificate pin from the Mac yet"
            sight.kind == Carrier.Offline && !hotspot -> "no network"
            !LaneRules.worthPing(sight.kind, hotspot) -> "on mobile data: the Mac can't be next door"
            candidates.isEmpty() -> "no local address known"
            else -> null
        }
        // Rule 11: the listener itself is never an ordinary site.
        val baseSkip = if (LaneRules.isListener(pairing.address, word.addresses, word.port)) "the base URL is the local listener" else null

        val board = Board(pass, began, sight.kind, near, word.port, RoundReferee(waitForLocal = near || hotspot, demoted = ledger.sidelined(began)))
        localSkip?.let { board.skip(LaneKind.Near, it) }
        baseSkip?.let { board.skip(LaneKind.Far, it) }
        val localKeys = if (localSkip == null) keysFor(word.pin!!) else null
        board.keys = localKeys

        val entrants = LinkedHashMap<LaneKind, suspend () -> Pair<LaneTry, String?>>()
        if (localKeys != null) entrants[LaneKind.Near] = { askLocal(localKeys, candidates, word) }
        if (baseSkip == null) entrants[LaneKind.Far] = { askBase() to null }
        board.race(entrants)
        if (board.settled == null) decide(board, null, upgrade = false)
    }

    /** The race of one pass's tries, judged as each one reports (all on [loop]). */
    private inner class Board(
        val pass: Pass,
        val began: Long,
        val net: Carrier,
        val near: Boolean,
        val port: Int,
        val judge: RoundReferee,
    ) {
        val tries = ArrayList<LaneTry>()
        private val pending = LinkedHashSet<LaneKind>()
        private val answered = LinkedHashSet<LaneKind>()
        private val over = CompletableDeferred<Unit>()
        var settled: LaneKind? = null
            private set
        var winner: String? = null
            private set
        var keys: Keys? = null

        fun skip(k: LaneKind, why: String) {
            tries += LaneTry(k, DialResult.Passed, because = why)
            DialLog.put(DialKind.Ping, DialResult.Passed, k, null, why)
        }

        /** Runs every entrant at once until the pass ends; then every try still running is cancelled. */
        suspend fun race(entrants: Map<LaneKind, suspend () -> Pair<LaneTry, String?>>) {
            pending += entrants.keys // all of them before any can report
            if (pending.isEmpty()) return
            coroutineScope {
                for ((_, attempt) in entrants) {
                    launch {
                        val (t, address) = attempt()
                        reported(t, address)
                    }
                }
                over.await()
                coroutineContext.cancelChildren() // the losers: their calls cancelled, their sockets closed
            }
        }

        private fun reported(t: LaneTry, address: String?) {
            if (over.isCompleted) return
            pending -= t.lane
            tries += t
            if (t.outcome == DialResult.Fine) {
                answered += t.lane
                if (t.lane == LaneKind.Near) winner = address
            }
            val on = settled
            if (on == null) {
                val pick = judge.decide(answered, pending)
                if (pick != null) {
                    settled = pick
                    decide(this, pick, upgrade = false)
                    if (!judge.couldImprove(pick, pending)) over.complete(Unit)
                }
            } else if (t.outcome == DialResult.Fine && judge.better(on, t.lane)) {
                settled = t.lane
                decide(this, t.lane, upgrade = true)
                over.complete(Unit)
            }
            if (pending.isEmpty()) over.complete(Unit)
        }
    }

    /** A decision of [board]'s pass, on [kind] or on none; any but the newest pass's, or after close, is ignored. */
    private fun decide(board: Board, kind: LaneKind?, upgrade: Boolean) {
        if (closed || newest !== board.pass) return
        val next = if (kind == LaneKind.Near) {
            // Never Local without an answer through keys holding the pin still in effect (rules 12, 13).
            val address = board.winner ?: return
            Held(address, board.port, usable(board.keys) ?: return)
        } else {
            null
        }
        ledger.fix(next?.address, lanPort = board.port)
        held = next
        val rep = LaneReport(System.currentTimeMillis(), board.net, board.near, board.tries.toList(), kind)
        // Logged before the report shows, so whoever sees the report finds its line already written.
        DialLog.put(
            DialKind.Lane,
            if (kind != null) DialResult.Fine else DialResult.Broke,
            kind ?: LaneKind.Far,
            DialScrub.where(next?.base ?: pairing.address),
            LaneText.gist(rep, upgrade),
            ticks.elapsed() - board.began,
        )
        findings = rep
        freshness = Freshness(rep, ticks.elapsed(), mishaps)
        show(notify = true)
        board.pass.outcome.complete(rep)
    }

    // ---- the tries ----------------------------------------------------------------------------------

    /** Local: the candidates through [LaneRules.pick]; the try, and the address that answered. */
    private suspend fun askLocal(k: Keys, candidates: List<String>, word: Word): Pair<LaneTry, String?> {
        val named = word.addresses.mapNotNullTo(HashSet()) { a -> a.trim().ifEmpty { null } }
        val heard = ConcurrentHashMap<String, Answer>()
        val neighbours = AtomicInteger()
        fun target(address: String) = DialScrub.where(LaneRules.urlFor(address, word.port))

        val winner = LaneRules.pick(candidates) { address ->
            val isNamed = address in named
            if (!isNamed) neighbours.incrementAndGet()
            val a = health(if (isNamed) k.direct else k.sweep, listenerHealth(address, word.port))
            currentCoroutineContext().ensureActive() // one cut short reports nothing
            heard[address] = a
            if (isNamed || a.result == DialResult.Fine || a.result == DialResult.BadHttp) {
                val text = a.detail ?: if (isNamed) null else "on this phone's hotspot"
                DialLog.put(DialKind.Ping, a.result, LaneKind.Near, target(address), text, a.ms)
            }
            a.result == DialResult.Fine
        }
        if (winner != null) {
            return LaneTry(LaneKind.Near, DialResult.Fine, target(winner), heard[winner]?.ms) to winner
        }

        val namedAnswers = candidates.filter { it in named }.map { address ->
            address to (heard[address] ?: Answer(DialResult.TooSlow, "no answer in 4s", LaneRules.PING_TIMEOUT_MS).also {
                DialLog.put(DialKind.Ping, it.result, LaneKind.Near, target(address), it.detail, it.ms)
            })
        }
        if (neighbours.get() > 0) {
            DialLog.put(DialKind.Ping, DialResult.TooSlow, LaneKind.Near, null, "hotspot sweep: ${neighbours.get()} addresses, none answered")
        }
        val worst = LaneRules.gravest(namedAnswers.map { it.second.result }) ?: DialResult.TooSlow
        val telling = namedAnswers.firstOrNull { it.second.result == worst }
        val t = LaneTry(
            LaneKind.Near, worst,
            telling?.let { target(it.first) },
            telling?.second?.ms,
            telling?.second?.detail,
        )
        return t to null
    }

    /** The base URL, exactly as stored, through [Http.plain]. */
    private suspend fun askBase(): LaneTry {
        val target = DialScrub.where(pairing.address)
        val from = ticks.elapsed()
        val a = withTimeoutOrNull(LaneRules.LANE_PING_MS) { health(Http.plain, baseHealth(pairing.address)) }
            ?: Answer(DialResult.TooSlow, "no answer in 8s", ticks.elapsed() - from)
        DialLog.put(DialKind.Ping, a.result, LaneKind.Far, target, "the base URL as it is" + (a.detail?.let { ": $it" } ?: ""), a.ms)
        return LaneTry(LaneKind.Far, a.result, target, a.ms, a.detail)
    }

    /**
     * One probe: `GET …/api/health`, and only when that answers 401 or 404 (an older server), `GET …/v1/health`
     * once at the same address, whose answer is then the verdict. Each request carries `Protocol: 2` and nothing
     * else (rule 7). Its verdict, detail and ms (from the first request's start).
     */
    private suspend fun health(client: OkHttpClient, doors: Doors?): Answer {
        val from = ticks.elapsed()
        val (result, detail) = try {
            val d = doors ?: throw IllegalArgumentException("not a usable address")
            var code = statusOf(client, d.current)
            if (code == 401 || code == 404) code = statusOf(client, d.legacy)
            if (code in 200..299) DialResult.Fine to null else DialResult.BadHttp to "HTTP $code"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val (r, d) = LaneRules.sortOut(e)
            r to clean(d)
        }
        return Answer(result, detail, ticks.elapsed() - from)
    }

    /** The status of one call, enqueued (no thread blocks); cancelling cancels the call and closes its socket. */
    private suspend fun statusOf(client: OkHttpClient, url: HttpUrl): Int = suspendCancellableCoroutine { cont ->
        val call = client.newCall(Request.Builder().url(url).header(PROTOCOL_HEADER, PROTOCOL_VERSION).get().build())
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                cont.resumeWithException(e) // ignored once cancelled
            }

            override fun onResponse(call: Call, response: Response) {
                val code = response.use { it.code }
                cont.resume(code)
            }
        })
    }

    companion object {
        private const val FOLLOW_AT_MOST = 20
        private const val START_REASON = "start"
        private const val LAN_REASON = "the Mac's local addresses"
        private const val IDENTITY_REASON = "a new device certificate"
        private const val NEAR_REASON = "looking for Local again (same subnet as the Mac)"
        private const val PERIODIC_REASON = "periodic re-check"

        /** A run as long as a fingerprint or a key, with a digit in it: never in the log. */
        private val KEYLIKE = Regex("[A-Za-z0-9+/=_-]{24,}")
        private val URL_IN_TEXT = Regex("[A-Za-z][A-Za-z0-9+.-]*://\\S*")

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

        /** The pin lowercased when it is exactly 64 hexadecimal digits; anything else is no pin. */
        private fun normalPin(fp: String?): String? {
            val p = fp?.lowercase() ?: return null
            return p.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
        }

        /** The server's open version check (protocol 2), and the one every older server has. */
        private const val CURRENT_HEALTH = "/api/health"
        private const val LEGACY_HEALTH = "/v1/health"

        /** Sent with every probe request: the app's protocol number. */
        private const val PROTOCOL_HEADER = "Protocol"
        private const val PROTOCOL_VERSION = "2"

        /** `https://<address>:<port>`'s health checks, only when the address really is just a host (rule 10). */
        private fun listenerHealth(address: String, port: Int): Doors? {
            val u = LaneRules.urlFor(address, port).toHttpUrlOrNull() ?: return null
            val plain = u.scheme == "https" && u.port == port && u.encodedPath == "/" && u.query == null &&
                u.fragment == null && u.username.isEmpty() && u.password.isEmpty()
            return if (plain) Doors.under(u, "") else null
        }

        /** `<base>`'s health checks: the base's own path, without its query, fragment or user info (rule 7). */
        private fun baseHealth(base: String): Doors? {
            val u = base.toHttpUrlOrNull() ?: return null
            return Doors.under(u, u.encodedPath.trimEnd('/'))
        }

        /** Rule 15: a verdict's detail on one line, with no URL beyond `host:port` and no key-like run. */
        private fun clean(d: String?): String? {
            if (d == null) return null
            val line = d.lineSequence().firstOrNull().orEmpty()
            val noUrls = URL_IN_TEXT.replace(line) { m -> DialScrub.where(m.value) ?: "…" }
            return KEYLIKE.replace(noUrls) { m -> if (m.value.any(Char::isDigit)) "…" else m.value }
        }

        fun ownSubnets(): List<Pair<String, Int>> =
            privateV4 { ia -> ia.address.hostAddress?.let { it to ia.networkPrefixLength.toInt() } }

        fun tetherGateways(): List<String> =
            privateV4 { ia ->
                val lastByte = ia.address.address.last().toInt() and 0xff
                ia.address.hostAddress?.takeIf { lastByte == 1 && it.isNotEmpty() }
            }

        /**
         * [pick] of each site-local IPv4 interface address on every interface that is up and isn't loopback (one
         * whose state can't be read is left out); an empty list on any failure.
         */
        private fun <T : Any> privateV4(pick: (InterfaceAddress) -> T?): List<T> = try {
            val out = ArrayList<T>()
            val all = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (ni in all) {
                val usable = try {
                    ni.isUp && !ni.isLoopback
                } catch (e: Exception) {
                    false
                }
                if (!usable) continue
                for (ia in ni.interfaceAddresses.orEmpty()) {
                    val a = ia?.address
                    if (a is Inet4Address && a.isSiteLocalAddress) pick(ia)?.let(out::add)
                }
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }
}
