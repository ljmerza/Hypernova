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

/** What [Pin.check] found. */
enum class PinResult { Ok, Wrong, Expired, Missing }

/**
 * The pin: the SHA-256 of the listener certificate's DER encoding, learnt at pairing. It is the only trust
 * there is for the local listener (SPEC security rules 1 to 4).
 */
object Pin {
    private val HEX = "0123456789abcdef".toCharArray()

    /** 64 lowercase hexadecimal digits. */
    fun sha256Hex(bytes: ByteArray): String {
        val d = MessageDigest.getInstance("SHA-256").digest(bytes)
        val out = CharArray(d.size * 2)
        for (i in d.indices) {
            val v = d[i].toInt() and 0xff
            out[2 * i] = HEX[v ushr 4]
            out[2 * i + 1] = HEX[v and 0x0f]
        }
        return String(out)
    }

    fun fingerprint(cert: X509Certificate): String = sha256Hex(cert.encoded)

    /**
     * Rule 1: only the first certificate counts, by fingerprint alone (letter case ignored); a blank or
     * malformed pin matches nothing. Rule 2: the pinned certificate within its dates, both ends valid.
     */
    fun check(chain: Array<out X509Certificate>?, fingerprint: String, now: Long = System.currentTimeMillis()): PinResult {
        if (chain == null || chain.isEmpty()) return PinResult.Missing
        @Suppress("USELESS_CAST")
        val first = chain[0] as X509Certificate? ?: return PinResult.Missing // Java may hand us a null
        val pin = wellFormed(fingerprint) ?: return PinResult.Wrong
        val actual = try {
            fingerprint(first)
        } catch (e: Exception) {
            return PinResult.Wrong
        }
        if (!MessageDigest.isEqual(actual.toByteArray(Charsets.US_ASCII), pin.toByteArray(Charsets.US_ASCII))) {
            return PinResult.Wrong
        }
        val start = first.notBefore?.time ?: return PinResult.Expired
        val end = first.notAfter?.time ?: return PinResult.Expired
        if (now < start || now > end) return PinResult.Expired
        return PinResult.Ok
    }

    /** Rules 1 to 4: a trust manager for servers only, trusting nothing but the pin. */
    fun trustManager(fingerprint: String, now: () -> Long = System::currentTimeMillis): X509TrustManager =
        PinTrustManager(fingerprint, now)

    /** The pin lowercased when it is exactly 64 hexadecimal digits; anything else is no pin at all. */
    private fun wellFormed(fp: String?): String? {
        if (fp == null) return null
        val p = fp.lowercase()
        if (p.length != 64 || !p.all { it in '0'..'9' || it in 'a'..'f' }) return null
        return p
    }

    /**
     * Extended, so the platform adds no checks of its own around it (no hostname, no chain building): what
     * this says is all there is. Every refusal is a [CertificateException] whose message holds only the
     * verdict (rule 3).
     */
    private class PinTrustManager(private val fingerprint: String, private val now: () -> Long) : X509ExtendedTrustManager() {
        private fun server(chain: Array<out X509Certificate>?) {
            val r = try {
                check(chain, fingerprint, now())
            } catch (e: Exception) {
                PinResult.Wrong
            }
            if (r != PinResult.Ok) throw CertificateException("pinned certificate: ${r.name}")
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
object PinnedTls {
    /** Every pinned socket factory made here, with the trust manager its context holds. */
    private val made = WeakHashMap<SSLSocketFactory, X509TrustManager>()

    /** The pin replaces the host name check (addresses are IP addresses). Only ever on a pinned client. */
    private val anyHost = HostnameVerifier { _, _ -> true }

    fun client(fingerprint: String, identity: DeviceIdentity?, connectTimeoutMs: Long = 4_000): OkHttpClient {
        val tm = Pin.trustManager(fingerprint)
        // Rule 6: the identity's key manager, or none at all (never the platform's default key store).
        val kms: Array<KeyManager> = if (identity != null) arrayOf(identity.keyManager()) else arrayOf()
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
    fun sweep(client: OkHttpClient): OkHttpClient {
        require(isOurs(client)) { "not a pinned client" }
        val queue = Dispatcher()
        queue.maxRequests = RoutePolicy.PARALLEL
        queue.maxRequestsPerHost = RoutePolicy.PARALLEL
        return client.newBuilder()
            .dispatcher(queue)
            .connectTimeout(RoutePolicy.SWEEP_CONNECT_MS, TimeUnit.MILLISECONDS)
            .build()
    }

    /** Built by [client] here: its socket factory is one of ours, with its own trust manager and the any-host check. */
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
class NetRoute(
    val base: String,
    val kind: RouteKind,
    val client: OkHttpClient,
    val fingerprint: String? = null,
    val identity: DeviceIdentity? = null,
) {
    /** For big transfers: made on first use, then the same object. */
    val uploads: OkHttpClient by lazy(::forTransfers)

    /** The app's own uploads client for [Net.client]; else [client]'s very TLS setup (rule 5) with a queue of its own. */
    private fun forTransfers(): OkHttpClient {
        if (client === Net.client) return Net.uploads
        val slow = TimeUnit.MINUTES.toMillis(2)
        return client.newBuilder()
            .dispatcher(Dispatcher())
            .readTimeout(slow, TimeUnit.MILLISECONDS)
            .writeTimeout(slow, TimeUnit.MILLISECONDS)
            .build()
    }

    override fun toString() = "NetRoute($kind)" // nothing about the pin or the identity

    companion object {
        fun remote(base: String): NetRoute = NetRoute(base, RouteKind.Remote, Net.client)
    }
}


/** Every request for a server asks here for its route (rules 14 and 16). Safe from any thread. */
object ActiveRoutes {
    private val routers = LinkedHashMap<String, LanRouter>()

    private fun key(base: String) = base.trimEnd('/')

    fun register(base: String, r: LanRouter) {
        synchronized(routers) { routers[key(base)] = r }
    }

    fun unregister(base: String, r: LanRouter) {
        synchronized(routers) {
            val k = key(base)
            if (routers[k] === r) routers.remove(k)
        }
    }

    fun route(base: String): NetRoute {
        val r = synchronized(routers) { routers[key(base)] }
        return r?.route ?: NetRoute.remote(base)
    }

    fun listenerFor(url: String): Pair<PinnedListener, DeviceIdentity?>? {
        val all = synchronized(routers) { routers.entries.map { it.key to it.value } }
        for ((paired, r) in all) {
            val route = r.route
            if (route.kind != RouteKind.Local) continue
            val fp = route.fingerprint ?: continue
            if (!RoutePolicy.sameOrigin(route.base, url)) continue
            return PinnedListener(listenerBase = route.base, pairedBase = paired, pinSha256 = fp) to route.identity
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
 *   identity are read on `Dispatchers.IO` (except in [identityChanged] on Local, CHANGE-1).
 * - **What it holds.** [held] is the Local hold (the address that answered, its port, and the [Keys] it answered
 *   through) or null for the base URL; [route] is only ever derived from it ([show]). The rules file's
 *   [RouteChooser] is kept as the [ledger]: failure streaks, holds, demotions, the last address that answered,
 *   and whether a re-check is worth it.
 * - **Keys.** One pinned client per (pin, identity epoch), kept in [keys] for reuse while both stay the same.
 * - **Passes.** A round is a [Pass]; only the [newest] one may decide. Its tries race on a [Board], which applies
 *   the rules file's [RoundJudge] as each try reports, and ends the pass by completing `Board.over`.
 * - **The lookout.** A coroutine that, while not on Local, looks at the network every tick and asks the
 *   rules file's [RecheckBackoff] whether to look for Local again.
 */
class LanRouter(
    private val network: NetworkWatcher,
    private val ticks: Ticks,
    private val scope: CoroutineScope,
    private val pairing: Pairing,
    private val identity: () -> DeviceIdentity?,
    private val onRoute: (NetRoute) -> Unit,
) {
    constructor(
        network: NetworkWatcher,
        ticks: Ticks,
        scope: CoroutineScope,
        pairing: Pairing,
        certs: DeviceCertStore,
        onRoute: (NetRoute) -> Unit,
    ) : this(network, ticks, scope, pairing, { certs.identity() }, onRoute)

    // ---- the model -------------------------------------------------------------------------------

    /** The pinned client for one pin and one identity (of one identity epoch), with the probing views of it. */
    private class Keys(val pin: String, val identity: DeviceIdentity?, val epoch: Int, val http: OkHttpClient) {
        /** For a named address: the same client, never following a redirect (an answer is from the address asked). */
        val direct: OkHttpClient by lazy { http.newBuilder().followRedirects(false).followSslRedirects(false).build() }

        /** For hotspot neighbours: the sweep of the same client, likewise. */
        val sweep: OkHttpClient by lazy { PinnedTls.sweep(http).newBuilder().followRedirects(false).followSslRedirects(false).build() }
    }

    /** Holding Local: where it answered, and through which keys. */
    private class Held(val address: String, val port: Int, val keys: Keys) {
        val base: String get() = RoutePolicy.baseOf(address, port)
    }

    /** One round. [outcome] is its first decision, or null when it ended without one. */
    private class Pass(val serial: Int) {
        val outcome = CompletableDeferred<RouteReport?>()
        var job: Job? = null
    }

    /** The latest decided report, when it was decided and how many failures and holds had been noted by then. */
    private class Freshness(val report: RouteReport, val at: Long, val mishaps: Int)

    /** What a pass sees of the server at its start. */
    private class Word(val pin: String?, val port: Int, val addresses: List<String>)

    /** What a pass sees of the network at its start. */
    private class Sight(val kind: NetKind, val gateways: List<String>, val subnets: List<Pair<String, Int>>, val words: String)

    /** What the lookout sees of the network at a tick. */
    private class Look(val kind: NetKind, val gateways: List<String>, val active: Any?, val subnets: List<Pair<String, Int>>)

    /** One probe's verdict. */
    private class Answer(val result: ConnResult, val detail: String?, val ms: Long)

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

    private val ledger = RouteChooser(pairing.baseUrl, pairing.lanPort)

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
    var lan: LanInfo? = null
        set(value) {
            val before = field
            val pinBefore = pin()
            field = value
            if (!differs(before, value) || closed) return
            // CHANGE-2 / rule 13: the keys go only when the pin in effect changes.
            if (pin() != pinBefore) keys = null
            ConnLog.add(ConnKind.Mac, ConnResult.Info, RouteKind.Local, null, macWords(value))
            begin(LAN_REASON)
        }

    var route: NetRoute by mutableStateOf(NetRoute.remote(pairing.baseUrl))
        private set

    val kind: RouteKind get() = route.kind

    var report: RouteReport? by mutableStateOf(null)
        private set

    // ---- lifecycle -------------------------------------------------------------------------------

    fun start() {
        if (phase != Phase.Idle) return
        phase = Phase.Running
        ActiveRoutes.register(pairing.baseUrl, this)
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

    fun close() {
        if (closed) return
        phase = Phase.Closed
        ActiveRoutes.unregister(pairing.baseUrl, this)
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

    fun failed(kind: RouteKind) {
        if (closed) return
        mishaps++
        val holdMs = ledger.failedInUse(kind, ticks.elapsed())
        if (holdMs > 0) {
            ConnLog.add(ConnKind.Wait, ConnResult.Info, kind, null, "failed again within minutes: tried after the other routes for ${holdMs / 1000}s")
        }
        if (held != null) leaveLocal()
    }

    fun hold(kind: RouteKind, ms: Long, why: String) {
        if (closed) return
        ledger.hold(kind, ticks.elapsed() + ms)
        mishaps++
        ConnLog.add(ConnKind.Wait, ConnResult.Info, kind, null, "$why: tried after the other routes for ${ms / 1000}s")
        if (kind == RouteKind.Local && held != null) leaveLocal()
    }

    /**
     * CHANGE-1: on Local the route holds keys with the new identity **before this returns**, read right here on
     * the caller's thread, with no suspension. If that can't be done with the route's own pin, Local is left at
     * once and a round looks again. Off Local: a round.
     */
    fun identityChanged() {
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
                Keys(pin, id, epoch, PinnedTls.client(pin, id)) // rule 6: the identity only ever in a pinned client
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

    fun recheck(reason: String = "re-check") {
        if (!closed) begin(reason)
    }

    suspend fun prepare(reason: String): RouteReport = withContext(loop) {
        ensureOpen()
        reusable() ?: awaitDecision(newest?.takeIf { !it.outcome.isCompleted } ?: begin(reason) ?: throw closedError())
    }

    // ---- the server's word --------------------------------------------------------------------------

    private fun pin(): String? = normalPin(lan?.fingerprint ?: pairing.fingerprint)

    private fun port(): Int = lan?.port ?: pairing.lanPort

    /** The last address that answered Local, then `lan`'s addresses, then the pairing's. */
    private fun knownAddresses(): List<String> = ledger.known(lan?.addresses.orEmpty() + pairing.lanAddresses)

    private fun differs(a: LanInfo?, b: LanInfo?): Boolean = when {
        a == null || b == null -> (a == null) != (b == null)
        else -> a.addresses != b.addresses || a.fingerprint != b.fingerprint || a.port != b.port
    }

    private fun macWords(v: LanInfo?): String {
        if (v == null) return "the Mac's local listener is off"
        val at = v.addresses.take(3).joinToString(", ").ifEmpty { "no local address" }
        return "the Mac is at $at on port ${v.port}"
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
            Keys(pin, id, at, PinnedTls.client(pin, id))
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

    /** Makes [route] follow [held]; a route with the same base, kind and client is left as the very same object. */
    private fun show(notify: Boolean) {
        if (closed) return
        val h = held
        val next = if (h != null) {
            NetRoute(h.base, RouteKind.Local, h.keys.http, h.keys.pin, h.keys.identity)
        } else {
            NetRoute.remote(pairing.baseUrl)
        }
        val now = route
        if (now.base == next.base && now.kind == next.kind && now.client === next.client) return
        route = next
        if (notify) onRoute(next)
    }

    private fun leaveLocal() {
        held = null
        ledger.localFailed()
        show(notify = false)
    }

    // ---- prepare ------------------------------------------------------------------------------------

    private fun ensureOpen() {
        if (closed) throw closedError()
    }

    private fun closedError() = CancellationException("the router is closed")

    private fun reusable(): RouteReport? {
        val f = freshness ?: return null
        val fresh = f.report === report && f.report.winner != null && f.mishaps == mishaps &&
            ticks.elapsed() - f.at < RoutePolicy.FRESH_MS
        return if (fresh) f.report else null
    }

    /** The first decision of [first], or of the passes that replaced it before it decided (at most 20 in all). */
    private suspend fun awaitDecision(first: Pass): RouteReport {
        var pass = first
        var followed = 1
        while (true) {
            val got = pass.outcome.await()
            ensureOpen()
            if (got != null) return got
            val successor = newest?.takeIf { it.serial > pass.serial }
            if (successor == null || followed >= FOLLOW_AT_MOST) return report ?: blankReport()
            pass = successor
            followed++
        }
    }

    private fun blankReport() = RouteReport(System.currentTimeMillis(), NetKind.None, false, emptyList(), null)

    // ---- the lookout --------------------------------------------------------------------------------

    private fun restartLookout() {
        lookout?.cancel()
        lookout = if (closed) null else scope.launch(loop) { keepLooking() }
    }

    private suspend fun keepLooking() {
        val schedule = RecheckBackoff(ticks.elapsed())
        while (true) {
            delay(RoutePolicy.TICK_MS)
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
            val near = look.kind == NetKind.Wifi && RoutePolicy.sameSubnet(look.subnets, known)
            val due = schedule.due(ticks.elapsed(), look.gateways, look.active, near)
            if (due && ledger.wantsRecheck(look.kind, look.gateways.isNotEmpty(), known, look.gateways)) {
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
            ConnLog.add(ConnKind.Route, ConnResult.Failed, null, null, "the round stopped: ${e.javaClass.simpleName}")
            if (newest === pass && !pass.outcome.isCompleted) {
                val blank = blankReport()
                report = blank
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
        val near = sight.kind == NetKind.Wifi && RoutePolicy.sameSubnet(sight.subnets, word.addresses)
        ConnLog.add(
            ConnKind.Network, ConnResult.Info, null, null,
            "$reason: ${sight.words}" + (if (near) ", same subnet as the Mac" else "") + (if (hotspot) ", hosting a hotspot" else ""),
        )

        val candidates = if (word.pin != null && RoutePolicy.shouldProbe(sight.kind, hotspot)) {
            RoutePolicy.candidates(word.addresses, sight.gateways)
        } else {
            emptyList()
        }
        val localSkip = when {
            word.pin == null -> "no certificate pin from the Mac yet"
            sight.kind == NetKind.None && !hotspot -> "no network"
            !RoutePolicy.shouldProbe(sight.kind, hotspot) -> "on mobile data: the Mac can't be next door"
            candidates.isEmpty() -> "no local address known"
            else -> null
        }
        // Rule 11: the listener itself is never an ordinary site.
        val baseSkip = if (RoutePolicy.isListener(pairing.baseUrl, word.addresses, word.port)) "the base URL is the local listener" else null

        val board = Board(pass, began, sight.kind, near, word.port, RoundJudge(waitForLocal = near || hotspot, demoted = ledger.demoted(began)))
        localSkip?.let { board.skip(RouteKind.Local, it) }
        baseSkip?.let { board.skip(RouteKind.Remote, it) }
        val localKeys = if (localSkip == null) keysFor(word.pin!!) else null
        board.keys = localKeys

        val entrants = LinkedHashMap<RouteKind, suspend () -> Pair<RouteTry, String?>>()
        if (localKeys != null) entrants[RouteKind.Local] = { askLocal(localKeys, candidates, word) }
        if (baseSkip == null) entrants[RouteKind.Remote] = { askBase() to null }
        board.race(entrants)
        if (board.settled == null) decide(board, null, upgrade = false)
    }

    /** The race of one pass's tries, judged as each one reports (all on [loop]). */
    private inner class Board(
        val pass: Pass,
        val began: Long,
        val net: NetKind,
        val near: Boolean,
        val port: Int,
        val judge: RoundJudge,
    ) {
        val tries = ArrayList<RouteTry>()
        private val pending = LinkedHashSet<RouteKind>()
        private val answered = LinkedHashSet<RouteKind>()
        private val over = CompletableDeferred<Unit>()
        var settled: RouteKind? = null
            private set
        var winner: String? = null
            private set
        var keys: Keys? = null

        fun skip(k: RouteKind, why: String) {
            tries += RouteTry(k, ConnResult.Skipped, why = why)
            ConnLog.add(ConnKind.Probe, ConnResult.Skipped, k, null, why)
        }

        /** Runs every entrant at once until the pass ends; then every try still running is cancelled. */
        suspend fun race(entrants: Map<RouteKind, suspend () -> Pair<RouteTry, String?>>) {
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

        private fun reported(t: RouteTry, address: String?) {
            if (over.isCompleted) return
            pending -= t.route
            tries += t
            if (t.result == ConnResult.Ok) {
                answered += t.route
                if (t.route == RouteKind.Local) winner = address
            }
            val on = settled
            if (on == null) {
                val pick = judge.settle(answered, pending)
                if (pick != null) {
                    settled = pick
                    decide(this, pick, upgrade = false)
                    if (!judge.mayImprove(pick, pending)) over.complete(Unit)
                }
            } else if (t.result == ConnResult.Ok && judge.upgrade(on, t.route)) {
                settled = t.route
                decide(this, t.route, upgrade = true)
                over.complete(Unit)
            }
            if (pending.isEmpty()) over.complete(Unit)
        }
    }

    /** A decision of [board]'s pass, on [kind] or on none; any but the newest pass's, or after close, is ignored. */
    private fun decide(board: Board, kind: RouteKind?, upgrade: Boolean) {
        if (closed || newest !== board.pass) return
        val next = if (kind == RouteKind.Local) {
            // Never Local without an answer through keys holding the pin still in effect (rules 12, 13).
            val address = board.winner ?: return
            Held(address, board.port, usable(board.keys) ?: return)
        } else {
            null
        }
        ledger.settle(next?.address, lanPort = board.port)
        held = next
        val rep = RouteReport(System.currentTimeMillis(), board.net, board.near, board.tries.toList(), kind)
        // Logged before the report shows, so whoever sees the report finds its line already written.
        ConnLog.add(
            ConnKind.Route,
            if (kind != null) ConnResult.Ok else ConnResult.Failed,
            kind ?: RouteKind.Remote,
            ConnScrub.hostPort(next?.base ?: pairing.baseUrl),
            RouteWords.summary(rep, upgrade),
            ticks.elapsed() - board.began,
        )
        report = rep
        freshness = Freshness(rep, ticks.elapsed(), mishaps)
        show(notify = true)
        board.pass.outcome.complete(rep)
    }

    // ---- the tries ----------------------------------------------------------------------------------

    /** Local: the candidates through [RoutePolicy.choose]; the try, and the address that answered. */
    private suspend fun askLocal(k: Keys, candidates: List<String>, word: Word): Pair<RouteTry, String?> {
        val named = word.addresses.mapNotNullTo(HashSet()) { a -> a.trim().ifEmpty { null } }
        val heard = ConcurrentHashMap<String, Answer>()
        val neighbours = AtomicInteger()
        fun target(address: String) = ConnScrub.hostPort(RoutePolicy.baseOf(address, word.port))

        val winner = RoutePolicy.choose(candidates) { address ->
            val isNamed = address in named
            if (!isNamed) neighbours.incrementAndGet()
            val a = health(if (isNamed) k.direct else k.sweep, listenerHealth(address, word.port))
            currentCoroutineContext().ensureActive() // one cut short reports nothing
            heard[address] = a
            if (isNamed || a.result == ConnResult.Ok || a.result == ConnResult.Http) {
                val text = a.detail ?: if (isNamed) null else "on this phone's hotspot"
                ConnLog.add(ConnKind.Probe, a.result, RouteKind.Local, target(address), text, a.ms)
            }
            a.result == ConnResult.Ok
        }
        if (winner != null) {
            return RouteTry(RouteKind.Local, ConnResult.Ok, target(winner), heard[winner]?.ms) to winner
        }

        val namedAnswers = candidates.filter { it in named }.map { address ->
            address to (heard[address] ?: Answer(ConnResult.Timeout, "no answer in 4s", RoutePolicy.PROBE_TIMEOUT_MS).also {
                ConnLog.add(ConnKind.Probe, it.result, RouteKind.Local, target(address), it.detail, it.ms)
            })
        }
        if (neighbours.get() > 0) {
            ConnLog.add(ConnKind.Probe, ConnResult.Timeout, RouteKind.Local, null, "hotspot sweep: ${neighbours.get()} addresses, none answered")
        }
        val worst = RoutePolicy.worst(namedAnswers.map { it.second.result }) ?: ConnResult.Timeout
        val telling = namedAnswers.firstOrNull { it.second.result == worst }
        val t = RouteTry(
            RouteKind.Local, worst,
            telling?.let { target(it.first) },
            telling?.second?.ms,
            telling?.second?.detail,
        )
        return t to null
    }

    /** The base URL, exactly as stored, through [Net.client]. */
    private suspend fun askBase(): RouteTry {
        val target = ConnScrub.hostPort(pairing.baseUrl)
        val from = ticks.elapsed()
        val a = withTimeoutOrNull(RoutePolicy.BASE_PROBE_MS) { health(Net.client, baseHealth(pairing.baseUrl)) }
            ?: Answer(ConnResult.Timeout, "no answer in 8s", ticks.elapsed() - from)
        ConnLog.add(ConnKind.Probe, a.result, RouteKind.Remote, target, "the base URL as it is" + (a.detail?.let { ": $it" } ?: ""), a.ms)
        return RouteTry(RouteKind.Remote, a.result, target, a.ms, a.detail)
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
            if (code in 200..299) ConnResult.Ok to null else ConnResult.Http to "HTTP $code"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val (r, d) = RoutePolicy.classify(e)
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
            val u = RoutePolicy.baseOf(address, port).toHttpUrlOrNull() ?: return null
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
            val noUrls = URL_IN_TEXT.replace(line) { m -> ConnScrub.hostPort(m.value) ?: "…" }
            return KEYLIKE.replace(noUrls) { m -> if (m.value.any(Char::isDigit)) "…" else m.value }
        }

        fun phoneSubnets(): List<Pair<String, Int>> =
            privateV4 { ia -> ia.address.hostAddress?.let { it to ia.networkPrefixLength.toInt() } }

        fun hotspotGateways(): List<String> =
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
