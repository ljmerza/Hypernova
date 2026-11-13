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
import kotlinx.coroutines.channels.Channel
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
import java.net.NetworkInterface
import java.net.Proxy
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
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

    /** For a whole hotspot subnet at once; only ever from a pinned client (anything else is refused). */
    fun sweep(client: OkHttpClient): OkHttpClient {
        require(isPinned(client)) { "not a pinned client" }
        val d = Dispatcher().apply {
            maxRequests = RoutePolicy.PARALLEL
            maxRequestsPerHost = RoutePolicy.PARALLEL
        }
        return client.newBuilder()
            .dispatcher(d)
            .connectTimeout(RoutePolicy.SWEEP_CONNECT_MS, TimeUnit.MILLISECONDS)
            .build()
    }

    private fun isPinned(client: OkHttpClient): Boolean {
        val sf = try {
            client.sslSocketFactory
        } catch (e: IllegalStateException) {
            return false
        }
        val tm = synchronized(made) { made[sf] } ?: return false
        return tm === client.x509TrustManager && client.hostnameVerifier === anyHost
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
    /** For big transfers; derived from [client], so a pinned client stays pinned (rule 5). */
    val uploads: OkHttpClient by lazy {
        if (client === Net.client) {
            Net.uploads
        } else {
            client.newBuilder()
                .dispatcher(Dispatcher())
                .readTimeout(2, TimeUnit.MINUTES)
                .writeTimeout(2, TimeUnit.MINUTES)
                .build()
        }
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

/** Chooses the route for one paired server and keeps it current. */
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

    /** The scope's own thread: all of the router's state is touched only there. */
    private val home: CoroutineContext =
        scope.coroutineContext[ContinuationInterceptor] ?: Dispatchers.Default.limitedParallelism(1)

    private val chooser = RouteChooser(pairing.baseUrl, pairing.lanPort)

    @Volatile private var closed = false
    private var started = false
    private var watch: Watch? = null
    private var ticker: Job? = null
    private var current: Round? = null
    private var cached: Pinned? = null
    private var identityGen = 0
    private var decidedAt: Long? = null
    private var trouble = 0L
    private var troubleAtDecision = 0L

    /** The server's latest word on its listener (null until one says). */
    var lan: LanInfo? = null
        set(v) {
            val old = field
            val pinBefore = pinInEffect()
            field = v
            val changed = when {
                old == null && v == null -> false
                old == null || v == null -> true
                else -> old.addresses != v.addresses || old.fingerprint != v.fingerprint || old.port != v.port
            }
            if (!changed || closed) return
            // Change 2 / rule 13: what decides is the pin in effect, not `lan`'s own fingerprint. The same pin
            // keeps the same client (so a round settling at the same base publishes nothing new); another pin
            // drops it, and a client is never used for a pin other than its own (`pinnedClient` checks that too).
            if (pinInEffect() != pinBefore) cached = null
            val text = if (v == null) {
                "the Mac's local listener is off"
            } else {
                val at = v.addresses.take(3).joinToString(", ").ifEmpty { "no local address" }
                "the Mac is at $at on port ${v.port}"
            }
            ConnLog.add(ConnKind.Mac, ConnResult.Info, RouteKind.Local, null, text)
            startRound("the Mac's local addresses")
        }

    var route: NetRoute by mutableStateOf(NetRoute.remote(pairing.baseUrl))
        private set

    val kind: RouteKind get() = route.kind

    var report: RouteReport? by mutableStateOf(null)
        private set

    // ---- lifecycle ------------------------------------------------------------------------------

    fun start() {
        if (closed || started) return
        started = true
        ActiveRoutes.register(pairing.baseUrl, this)
        scope.launch(home) {
            val w = try {
                withContext(Dispatchers.IO + NonCancellable) { network.watchRoute { why -> heard(why) } }
            } catch (e: Exception) {
                null
            }
            if (closed) {
                if (w != null) stopQuietly(w)
                return@launch
            }
            watch = w
            if (w == null) startRound("start")
            restartTicker()
        }
    }

    fun close() {
        if (closed) return
        closed = true
        ActiveRoutes.unregister(pairing.baseUrl, this)
        val w = watch
        watch = null
        if (w != null) stopQuietly(w)
        ticker?.cancel()
        ticker = null
        current?.job?.cancel()
    }

    private fun stopQuietly(w: Watch) {
        try {
            w.stop()
        } catch (e: Exception) {
            // ignored: the router is closed either way
        }
    }

    private fun heard(why: String) {
        scope.launch(home) {
            if (closed) return@launch
            startRound(why)
            restartTicker()
        }
    }

    // ---- what the hub tells the router -----------------------------------------------------------

    fun failed(kind: RouteKind) {
        if (closed) return
        trouble++
        val hold = chooser.failedInUse(kind, ticks.elapsed())
        if (hold > 0) {
            ConnLog.add(ConnKind.Wait, ConnResult.Info, kind, null, "failed again within minutes: tried after the other routes for ${hold / 1000}s")
        }
        if (chooser.kind == RouteKind.Local) {
            chooser.localFailed()
            publish(null, notify = false)
        }
    }

    fun hold(kind: RouteKind, ms: Long, why: String) {
        if (closed) return
        chooser.hold(kind, ticks.elapsed() + ms)
        trouble++
        ConnLog.add(ConnKind.Wait, ConnResult.Info, kind, null, "$why: tried after the other routes for ${ms / 1000}s")
        if (chooser.kind == kind && kind == RouteKind.Local) {
            chooser.localFailed()
            publish(null, notify = false)
        }
    }

    /**
     * Change 1: on Local, the route holds a client with the new identity **before this returns** (the hub's
     * very next request goes through it), so the identity is read right here, on the caller's thread: the one
     * exception to reading it on IO. No suspension, no coroutine. Off Local: a round, as before.
     */
    fun identityChanged() {
        if (closed) return
        identityGen++ // a client a round is building meanwhile holds the old identity: it is never cached
        cached = null
        if (chooser.kind != RouteKind.Local) {
            startRound("a new device certificate")
            return
        }
        val pin = pinInEffect()
        // Rule 13: the route keeps the pin that answered. If the pin in effect is another one now (the server's
        // word changed and its round hasn't decided yet), this is no swap: leave Local and let a round decide.
        if (pin == null || pin != route.fingerprint) {
            leaveLocalAndLook()
            return
        }
        val p = try {
            val id = identity()
            Pinned(pin, id, PinnedTls.client(pin, id)) // rule 6: the identity only ever in a pinned client
        } catch (e: Exception) {
            // The new identity can't be read: don't keep presenting the old one; let a round find the way.
            leaveLocalAndLook()
            return
        }
        cached = p
        publish(p, notify = false) // same base, same pin, the new identity and client; no round, no onRoute
    }

    private fun leaveLocalAndLook() {
        chooser.localFailed()
        publish(null, notify = false)
        startRound("a new device certificate")
    }

    fun recheck(reason: String = "re-check") {
        if (closed) return
        startRound(reason)
    }

    suspend fun prepare(reason: String): RouteReport = withContext(home) {
        if (closed) throw CancellationException("the router is closed")
        val last = report
        val at = decidedAt
        if (last != null && last.winner != null && at != null &&
            ticks.elapsed() - at < RoutePolicy.FRESH_MS && trouble == troubleAtDecision
        ) {
            return@withContext last
        }
        var round = current?.takeIf { !it.decided && !it.result.isCompleted }
            ?: startRound(reason)
            ?: throw CancellationException("the router is closed")
        var rounds = 1
        while (true) {
            val r = round.result.await()
            if (closed) throw CancellationException("the router is closed")
            if (r != null) return@withContext r
            val next = round.next
            if (next == null || rounds >= MAX_FOLLOWED) return@withContext report ?: emptyReport()
            round = next
            rounds++
        }
        @Suppress("UNREACHABLE_CODE")
        throw IllegalStateException()
    }

    // ---- the pin, the port, the addresses ---------------------------------------------------------

    private fun pinInEffect(): String? = wellFormedPin(lan?.fingerprint ?: pairing.fingerprint)

    private fun port(): Int = lan?.port ?: pairing.lanPort

    private fun knownAddresses(): List<String> = (lan?.addresses ?: emptyList()) + pairing.lanAddresses

    private class Pinned(val fingerprint: String, val identity: DeviceIdentity?, val client: OkHttpClient) {
        val sweep: OkHttpClient by lazy { PinnedTls.sweep(client) }
    }

    /** The pinned client for the pin in effect (null without one), built on IO and kept while the pin is. */
    private suspend fun pinnedClient(): Pinned? {
        val pin = pinInEffect() ?: return null
        cached?.let { if (it.fingerprint == pin) return it }
        val gen = identityGen
        val p = withContext(Dispatchers.IO) {
            val id = identity()
            Pinned(pin, id, PinnedTls.client(pin, id))
        }
        if (!closed && gen == identityGen && pinInEffect() == pin) cached = p
        return p
    }

    // ---- publishing ------------------------------------------------------------------------------

    private fun publish(p: Pinned?, notify: Boolean) {
        if (closed) return
        val next = if (chooser.kind == RouteKind.Local && p != null) {
            NetRoute(chooser.base, RouteKind.Local, p.client, p.fingerprint, p.identity)
        } else {
            NetRoute.remote(pairing.baseUrl)
        }
        val cur = route
        if (cur.base == next.base && cur.kind == next.kind && cur.client === next.client) return
        route = next
        if (notify) onRoute(next)
    }

    private fun emptyReport() = RouteReport(System.currentTimeMillis(), NetKind.None, false, emptyList(), null)

    // ---- the ticker ------------------------------------------------------------------------------

    private class TickNet(val kind: NetKind, val gateways: List<String>, val active: Any?, val subnets: List<Pair<String, Int>>)

    private fun restartTicker() {
        ticker?.cancel()
        ticker = null
        if (closed) return
        ticker = scope.launch(home) {
            val backoff = RecheckBackoff(ticks.elapsed())
            while (true) {
                delay(RoutePolicy.TICK_MS)
                if (chooser.kind == RouteKind.Local) continue
                try {
                    val s = withContext(Dispatchers.IO) {
                        TickNet(network.kind(), network.hotspotGateways(), network.active(), network.subnets())
                    }
                    if (closed) return@launch
                    val addrs = knownAddresses()
                    val near = s.kind == NetKind.Wifi && RoutePolicy.sameSubnet(s.subnets, chooser.known(addrs))
                    if (backoff.due(ticks.elapsed(), s.gateways, s.active, near) &&
                        chooser.wantsRecheck(s.kind, s.gateways.isNotEmpty(), addrs, s.gateways)
                    ) {
                        startRound(if (near) "looking for Local again (same subnet as the Mac)" else "periodic re-check")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // the network couldn't be read this time; the next tick tries again
                }
            }
        }
    }

    // ---- rounds ----------------------------------------------------------------------------------

    private class Round(val reason: String) {
        /** The round's first decision; null when it ended without one (replaced, cancelled). */
        val result = CompletableDeferred<RouteReport?>()
        var job: Job? = null
        var decided = false
        var next: Round? = null
    }

    private fun startRound(reason: String): Round? {
        if (closed) return null
        val r = Round(reason)
        val old = current
        current = r
        if (old != null) {
            old.next = r // before cancelling, so whoever waits on it moves on to this one
            old.job?.cancel()
        }
        val job = scope.launch(home) { runRound(r) }
        r.job = job
        job.invokeOnCompletion { r.result.complete(null) } // also when cancelled before it began
        return r
    }

    private suspend fun runRound(round: Round) {
        try {
            roundBody(round)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Rule 12: a round that throws changes no route and reports that nothing answered.
            ConnLog.add(ConnKind.Route, ConnResult.Failed, null, null, "the round stopped: ${e.javaClass.simpleName}")
            if (current === round && !closed && !round.decided) {
                val rep = emptyReport()
                report = rep
                round.result.complete(rep)
            }
        }
    }

    private class NetNow(val kind: NetKind, val gateways: List<String>, val subnets: List<Pair<String, Int>>, val words: String)

    private class Tried(val t: RouteTry, val winner: String?)

    private class Probe(val result: ConnResult, val detail: String?, val ms: Long)

    private suspend fun roundBody(round: Round) {
        val t0 = ticks.elapsed()
        val pinned = pinnedClient()
        val net = withContext(Dispatchers.IO) {
            NetNow(network.kind(), network.hotspotGateways(), network.subnets(), network.words())
        }
        val known = chooser.known(knownAddresses())
        val hotspot = net.gateways.isNotEmpty()
        val near = net.kind == NetKind.Wifi && RoutePolicy.sameSubnet(net.subnets, known)
        val port = port()

        ConnLog.add(
            ConnKind.Network, ConnResult.Info, null, null,
            buildString {
                append(round.reason).append(": ").append(net.words)
                if (near) append(", same subnet as the Mac")
                if (hotspot) append(", hosting a hotspot")
            },
        )

        val tries = ArrayList<RouteTry>()
        val probeLocal = pinned != null && RoutePolicy.shouldProbe(net.kind, hotspot)
        val candidates = if (probeLocal) RoutePolicy.candidates(known, net.gateways) else emptyList()
        val localSkip = when {
            pinned == null -> "no certificate pin from the Mac yet"
            net.kind == NetKind.None && !hotspot -> "no network"
            !RoutePolicy.shouldProbe(net.kind, hotspot) -> "on mobile data: the Mac can't be next door"
            candidates.isEmpty() -> "no local address known"
            else -> null
        }
        if (localSkip != null) {
            tries += RouteTry(RouteKind.Local, ConnResult.Skipped, why = localSkip)
            ConnLog.add(ConnKind.Probe, ConnResult.Skipped, RouteKind.Local, null, localSkip)
        }
        // Rule 11: the listener itself is never an ordinary site.
        val baseIsListener = RoutePolicy.isListener(pairing.baseUrl, known, port)
        if (baseIsListener) {
            val why = "the base URL is the local listener"
            tries += RouteTry(RouteKind.Remote, ConnResult.Skipped, why = why)
            ConnLog.add(ConnKind.Probe, ConnResult.Skipped, RouteKind.Remote, null, why)
        }

        val judge = RoundJudge(waitForLocal = near || hotspot, demoted = chooser.demoted(t0))
        coroutineScope {
            val done = Channel<Tried>(Channel.UNLIMITED)
            val pending = LinkedHashSet<RouteKind>()
            val jobs = ArrayList<Job>()
            if (localSkip == null && pinned != null) {
                pending += RouteKind.Local
                jobs += launch { done.send(tryLocal(pinned, candidates, known, port)) }
            }
            if (!baseIsListener) {
                pending += RouteKind.Remote
                jobs += launch { done.send(tryBase()) }
            }
            val answered = LinkedHashSet<RouteKind>()
            var settled: RouteKind? = null
            var localWinner: String? = null
            fun decideOn(k: RouteKind?, upgrade: Boolean) =
                decide(round, k, localWinner, pinned, net.kind, near, tries, t0, port, upgrade)
            while (pending.isNotEmpty()) {
                val r = done.receive()
                val k = r.t.route
                pending -= k
                tries += r.t
                if (r.t.result == ConnResult.Ok) {
                    answered += k
                    if (k == RouteKind.Local) localWinner = r.winner
                }
                val s = settled
                if (s == null) {
                    val now = judge.settle(answered, pending) ?: continue
                    settled = now
                    decideOn(now, upgrade = false)
                    if (!judge.mayImprove(now, pending)) break
                } else if (r.t.result == ConnResult.Ok && judge.upgrade(s, k)) {
                    settled = k
                    decideOn(k, upgrade = true)
                    break
                }
            }
            jobs.forEach { it.cancel() } // the losers: their calls cancelled, their sockets closed
            if (settled == null) decideOn(null, upgrade = false)
        }
    }

    private fun decide(
        round: Round,
        k: RouteKind?,
        localWinner: String?,
        pinned: Pinned?,
        net: NetKind,
        near: Boolean,
        tries: List<RouteTry>,
        t0: Long,
        port: Int,
        upgrade: Boolean,
    ) {
        if (closed || current !== round) return
        // Never Local without an answer through a client holding the pin in effect (rules 12, 13).
        if (k == RouteKind.Local && (pinned == null || localWinner == null || pinned.fingerprint != pinInEffect())) return
        chooser.settle(if (k == RouteKind.Local) localWinner else null, lanPort = port)
        val rep = RouteReport(System.currentTimeMillis(), net, near, tries.toList(), k)
        // Logged before the report shows, so whoever sees the report finds its line already written.
        ConnLog.add(
            ConnKind.Route,
            if (k != null) ConnResult.Ok else ConnResult.Failed,
            k ?: RouteKind.Remote,
            ConnScrub.hostPort(chooser.base),
            RouteWords.summary(rep, upgrade),
            ticks.elapsed() - t0,
        )
        report = rep
        decidedAt = ticks.elapsed()
        troubleAtDecision = trouble
        round.decided = true
        // A newer identity's client with the same pin, if one was made meanwhile.
        val use = if (k == RouteKind.Local) cached?.takeIf { it.fingerprint == pinned?.fingerprint } ?: pinned else pinned
        publish(use, notify = true)
        round.result.complete(rep)
    }

    private suspend fun tryBase(): Tried {
        val target = ConnScrub.hostPort(pairing.baseUrl)
        val t = ticks.elapsed()
        val p = withTimeoutOrNull(RoutePolicy.BASE_PROBE_MS) { probe(Net.client, baseHealth(pairing.baseUrl)) }
        val result = p?.result ?: ConnResult.Timeout
        val detail = if (p == null) "no answer in 8s" else p.detail
        val ms = p?.ms ?: (ticks.elapsed() - t)
        ConnLog.add(ConnKind.Probe, result, RouteKind.Remote, target, "the base URL as it is" + (detail?.let { ": $it" } ?: ""), ms)
        return Tried(RouteTry(RouteKind.Remote, result, target, ms, detail), null)
    }

    private suspend fun tryLocal(p: Pinned, candidates: List<String>, known: List<String>, port: Int): Tried {
        val named = known.map { it.trim() }.filter { it.isNotEmpty() }.toHashSet()
        // Probes never follow a redirect: an answer is from the address asked (rule 10).
        val namedClient = noRedirects(p.client)
        val sweepClient by lazy { noRedirects(p.sweep) }
        val got = ConcurrentHashMap<String, Probe>()
        val started = ConcurrentHashMap.newKeySet<String>()
        val winner = RoutePolicy.choose(candidates) { addr ->
            started += addr
            val isNamed = addr in named
            val base = RoutePolicy.baseOf(addr, port)
            val r = probe(if (isNamed) namedClient else sweepClient, localHealth(addr, port))
            currentCoroutineContext().ensureActive() // one cut short reports nothing
            got[addr] = r
            val responded = r.result == ConnResult.Ok || r.result == ConnResult.Http
            if (isNamed || responded) {
                ConnLog.add(ConnKind.Probe, r.result, RouteKind.Local, ConnScrub.hostPort(base), r.detail ?: if (isNamed) null else "on this phone's hotspot", r.ms)
            }
            r.result == ConnResult.Ok
        }
        if (winner != null) {
            val ms = got[winner]?.ms
            return Tried(RouteTry(RouteKind.Local, ConnResult.Ok, ConnScrub.hostPort(RoutePolicy.baseOf(winner, port)), ms), winner)
        }
        val verdicts = candidates.filter { it in named }.map { addr ->
            addr to (got[addr] ?: Probe(ConnResult.Timeout, "no answer in 4s", 4000).also {
                ConnLog.add(ConnKind.Probe, it.result, RouteKind.Local, ConnScrub.hostPort(RoutePolicy.baseOf(addr, port)), it.detail, it.ms)
            })
        }
        val swept = candidates.count { it !in named && it in started }
        if (swept > 0) {
            ConnLog.add(ConnKind.Probe, ConnResult.Timeout, RouteKind.Local, null, "hotspot sweep: $swept addresses, none answered")
        }
        val worst = RoutePolicy.worst(verdicts.map { it.second.result }) ?: ConnResult.Timeout
        val first = verdicts.firstOrNull { it.second.result == worst }
        return Tried(
            RouteTry(
                RouteKind.Local, worst,
                first?.let { ConnScrub.hostPort(RoutePolicy.baseOf(it.first, port)) },
                first?.second?.ms,
                first?.second?.detail,
            ),
            null,
        )
    }

    /** One `GET <base>/v1/health`, nothing else on it (rule 7); cancellable, never blocking. */
    private suspend fun probe(client: OkHttpClient, url: HttpUrl?): Probe {
        val start = ticks.elapsed()
        val (result, detail) = try {
            if (url == null) throw IllegalArgumentException("not a usable address")
            val code = call(client, Request.Builder().url(url).get().build())
            if (code in 200..299) ConnResult.Ok to null else ConnResult.Http to "HTTP $code"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val (r, d) = RoutePolicy.classify(e)
            r to scrub(d)
        }
        return Probe(result, detail, ticks.elapsed() - start)
    }

    private suspend fun call(client: OkHttpClient, req: Request): Int = suspendCancellableCoroutine { cont ->
        val c = client.newCall(req)
        cont.invokeOnCancellation { c.cancel() }
        c.enqueue(object : Callback {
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
        private const val MAX_FOLLOWED = 20

        /** A run as long as a fingerprint or a key, with a digit in it: never in the log. */
        private val LONG_RUN = Regex("[A-Za-z0-9+/=_-]{24,}")
        private val URLISH = Regex("[A-Za-z][A-Za-z0-9+.-]*://\\S*")

        private fun wellFormedPin(fp: String?): String? {
            if (fp == null) return null
            val p = fp.lowercase()
            if (p.length != 64 || !p.all { it in '0'..'9' || it in 'a'..'f' }) return null
            return p
        }

        private fun noRedirects(c: OkHttpClient): OkHttpClient =
            c.newBuilder().followRedirects(false).followSslRedirects(false).build()

        /** `https://<address>:<port>/v1/health`, only when the address really is just a host (rule 10). */
        private fun localHealth(address: String, port: Int): HttpUrl? {
            val u = RoutePolicy.baseOf(address, port).toHttpUrlOrNull() ?: return null
            if (u.scheme != "https" || u.port != port || u.encodedPath != "/" || u.query != null ||
                u.fragment != null || u.username.isNotEmpty() || u.password.isNotEmpty()
            ) {
                return null
            }
            return u.newBuilder().encodedPath("/v1/health").build()
        }

        /** `<base>/v1/health`: the base's own path, without its query, fragment or user info (rule 7). */
        private fun baseHealth(base: String): HttpUrl? {
            val u = base.toHttpUrlOrNull() ?: return null
            val path = u.encodedPath.trimEnd('/')
            return u.newBuilder().encodedPath("$path/v1/health").query(null).fragment(null).username("").password("").build()
        }

        /** Rule 15: a verdict's detail on one line, with no URL beyond `host:port` and no key-like run. */
        private fun scrub(d: String?): String? {
            if (d == null) return null
            var s = d.substringBefore('\n').substringBefore('\r')
            s = URLISH.replace(s) { m -> ConnScrub.hostPort(m.value) ?: "…" }
            s = LONG_RUN.replace(s) { m -> if (m.value.any { it.isDigit() }) "…" else m.value }
            return s
        }

        fun phoneSubnets(): List<Pair<String, Int>> = try {
            val out = ArrayList<Pair<String, Int>>()
            for (ni in interfaces()) {
                for (ia in ni.interfaceAddresses ?: emptyList()) {
                    val a = ia?.address
                    if (a is Inet4Address && a.isSiteLocalAddress) {
                        val text = a.hostAddress ?: continue
                        out += text to ia.networkPrefixLength.toInt()
                    }
                }
            }
            out
        } catch (e: Exception) {
            emptyList()
        }

        fun hotspotGateways(): List<String> = try {
            val out = ArrayList<String>()
            for (ni in interfaces()) {
                for (ia in ni.interfaceAddresses ?: emptyList()) {
                    val a = ia?.address
                    if (a is Inet4Address && a.isSiteLocalAddress && (a.address[3].toInt() and 0xff) == 1) {
                        val text = a.hostAddress
                        if (!text.isNullOrEmpty()) out += text
                    }
                }
            }
            out
        } catch (e: Exception) {
            emptyList()
        }

        /** Up, non-loopback interfaces; one whose state can't be read is skipped. */
        private fun interfaces(): List<NetworkInterface> {
            val all = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            return all.toList().filter { ni ->
                try {
                    ni.isUp && !ni.isLoopback
                } catch (e: Exception) {
                    false
                }
            }
        }
    }
}
