package com.prudnikweb.hypernova.data

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import java.io.File
import java.net.InetAddress
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.security.PublicKey
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Words that are their own ids, so tests can see which was chosen. */
class LinkIdStrings(private val prefix: String = "") : Strings {
    override fun text(key: Str): String = prefix + key.name
    override fun quantityText(key: Plural, quantity: Int): String = prefix + key.name
    override val locale: Locale get() = Locale.ROOT
    override fun timePattern(withDay: Boolean): String = if (withDay) "EEE HH:mm" else "HH:mm"
}

class LinkFakeNetwork : NetworkWatcher {
    @Volatile var up = true
    @Volatile var linkCallback: (() -> Unit)? = null
    val stopped = AtomicInteger()
    val hasNetworkThreads = CopyOnWriteArrayList<String>()

    /** The phone's own subnets; one that holds 127.0.0.1 makes the router wait for Local. */
    @Volatile var phoneSubnets: List<Pair<String, Int>> = emptyList()

    override fun hasNetwork(): Boolean = up
    override fun kind(): Carrier = if (up) Carrier.Wireless else Carrier.Offline
    override fun words(): String = if (up) "Wi-Fi" else "no network"
    override fun subnets(): List<Pair<String, Int>> = phoneSubnets
    override fun hotspotGateways(): List<String> = emptyList() // never sweep a real network
    override fun active(): Any? = if (up) "wifi-1" else null
    override fun watchLink(onChange: () -> Unit): Watch {
        linkCallback = onChange
        return Watch { stopped.incrementAndGet(); linkCallback = null }
    }
    override fun watchRoute(changed: (why: String) -> Unit): Watch? = Watch { }

    /** The network changed, as the system tells it: from a thread of its own. */
    fun change() {
        val cb = linkCallback ?: return
        val t = Thread { cb() }
        t.start()
        t.join()
    }
}

class LinkFakeScreen : ScreenWatcher {
    @Volatile var callback: (() -> Unit)? = null
    val stopped = AtomicInteger()
    override fun watch(onScreenOn: () -> Unit): Watch {
        callback = onScreenOn
        return Watch { stopped.incrementAndGet(); callback = null }
    }
    fun on() { callback?.invoke() }
}

/** An alarm the test fires itself. [lastFire] is kept even after a cancel, to play an alarm racing it. */
class LinkFakeAlarm : RetryAlarm {
    @Volatile var armedFor: Long? = null
    @Volatile var fire: (() -> Unit)? = null
    @Volatile var lastFire: (() -> Unit)? = null
    val sets = AtomicInteger()
    val cancels = AtomicInteger()
    override fun set(waitMs: Long, fire: () -> Unit) {
        sets.incrementAndGet()
        armedFor = waitMs
        this.fire = fire
        lastFire = fire
    }
    override fun cancel() {
        cancels.incrementAndGet()
        armedFor = null
        fire = null
    }
}

/** Preferences kept in memory: what the host's [PhoneCredentialStore] reads when made and writes when a certificate comes. */
class LinkMemoryPrefs : Prefs {
    private val map = ConcurrentHashMap<String, Any>()
    override fun getString(key: String, default: String?): String? = map[key] as? String ?: default
    override fun getInt(key: String, default: Int): Int = map[key] as? Int ?: default
    override fun getLong(key: String, default: Long): Long = map[key] as? Long ?: default
    override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
    override fun contains(key: String): Boolean = map.containsKey(key)
    override val all: Map<String, *> get() = HashMap(map)
    override fun edit(): PrefsEditor = object : PrefsEditor {
        private val puts = LinkedHashMap<String, Any?>()
        private var clear = false
        override fun putString(key: String, value: String?) = also { puts[key] = value }
        override fun putInt(key: String, value: Int) = also { puts[key] = value }
        override fun putLong(key: String, value: Long) = also { puts[key] = value }
        override fun putBoolean(key: String, value: Boolean) = also { puts[key] = value }
        override fun remove(key: String) = also { puts[key] = null }
        override fun clear() = also { clear = true }
        override fun apply() {
            synchronized(map) {
                if (clear) map.clear()
                puts.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
            }
        }
    }
}

class LinkMemoryStorage : Storage {
    private val files = ConcurrentHashMap<String, LinkMemoryPrefs>()
    val opened = CopyOnWriteArrayList<String>()
    override fun prefs(name: String): Prefs { opened += name; return files.getOrPut(name) { LinkMemoryPrefs() } }
    override val filesDir: File = File("build/tmp/test-files")
}

/** The device's key pair: a real EC P-256 pair, made by the first [ensure]. */
class LinkDeviceKeys : DeviceKeys {
    @Volatile private var pair: KeyPair? = null
    val ensured = AtomicInteger()
    @Synchronized override fun ensure(): Pair<PublicKey, PrivateKey> {
        ensured.incrementAndGet()
        val p = pair ?: KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().also { pair = it }
        return p.public to p.private
    }
    override fun privateKey(): PrivateKey? = pair?.private
    override fun publicKey(): PublicKey? = pair?.public
    override fun delete() { pair = null }
}

/** The CA every fake server signs device certificates with, and every TLS listener trusts. */
object LinkDeviceCa {
    val held: HeldCertificate = HeldCertificate.Builder().commonName("Test device CA").certificateAuthority(0).build()

    /**
     * A device certificate for [pub], with [deviceId] as its common name. The key and the id are what the test
     * itself knows (its own [LinkDeviceKeys] and the pairing): the request's `csr` is never read, because in the
     * host it is a real PKCS#10 request and the stand-in's format is the stand-in's alone.
     */
    fun issue(pub: PublicKey, deviceId: String): X509Certificate {
        // HeldCertificate wants a whole pair; only the public half goes into the certificate.
        val pair = KeyPair(pub, held.keyPair.private)
        return HeldCertificate.Builder().commonName(deviceId).keyPair(pair).signedBy(held).build().certificate
    }

    fun b64(c: X509Certificate): String = Base64.getEncoder().encodeToString(c.encoded)
}

class LinkFakePlatform(override val ticks: Ticks, override val network: LinkFakeNetwork, override val screen: LinkFakeScreen, val alarm: LinkFakeAlarm) : Platform {
    val warnings = CopyOnWriteArrayList<String>()
    val alarmsMade = AtomicInteger()
    override val strings: Strings = LinkIdStrings()
    override val storage: LinkMemoryStorage = LinkMemoryStorage()
    override val log: Log = object : Log {
        override fun d(tag: String, message: String) {}
        override fun w(tag: String, message: String) { warnings += "$tag: $message" }
    }
    override val appInfo: AppInfo = object : AppInfo {
        override val versionCode = 1
        override val versionName = "1"
    }
    override val deviceKeys: LinkDeviceKeys = LinkDeviceKeys()
    override fun retryAlarm(): RetryAlarm { alarmsMade.incrementAndGet(); return alarm }
    override fun notes(server: String?): NoteNotifier = throw UnsupportedOperationException()
    override fun thumbOf(path: String): Any? = null

    // The rest of the host's platform: the link doesn't use these.
    override val main: MainThread = MainThread { it() }
    override val device: DeviceInfo = object : DeviceInfo {
        override val name = "Test phone"
        override val model = "Test"
    }
    override val background: BackgroundLink = object : BackgroundLink {
        override val running = false
        override fun start() {}
        override fun stop() {}
    }
    override fun notifier(): Alerter = object : Alerter {
        override fun mayAlert() = false
        override fun permit(a: PermitRecord, s: Chat?, failed: Boolean, server: String?) {}
        override fun permitSettled(id: String) {}
        override fun alert(n: Alert, server: String?) {}
        override fun gotReply(sessionId: String, server: String?) {}
        override fun cancelSilenced() {}
        override fun replyBroke(sessionId: String, title: String, why: String, server: String?) {}
        override fun cancelIdentity(server: String?) {}
        override fun cancelServerUpdate(server: String?) {}
        override fun cancelPermit(id: String) {}
        override fun cancelAllPermits(server: String?) {}
    }
    override fun started() {}
}

/** Records what the link hands over, and on which thread. */
class LinkRecordingEvents(private val mainThread: () -> Thread) : LinkEvents<String> {
    val snapshots = CopyOnWriteArrayList<Overview>()
    val messages = CopyOnWriteArrayList<String>()
    val readThreads = CopyOnWriteArrayList<Thread>()
    val offMain = CopyOnWriteArrayList<String>()
    val connected = AtomicInteger()
    @Volatile var snapshotThrows = false
    @Volatile var onSnapshot: ((Overview) -> Unit)? = null

    override fun snapshot(s: Overview) {
        if (Thread.currentThread() !== mainThread()) offMain += "snapshot"
        if (snapshotThrows) throw IllegalStateException("the hub could not use this snapshot")
        snapshots += s
        onSnapshot?.invoke(s)
    }

    override fun read(message: JSONObject): String? {
        readThreads += Thread.currentThread()
        val v = message.optString("v")
        if (v == "drop") return null
        if (v == "throw") throw IllegalArgumentException("unreadable")
        return v
    }

    override fun message(m: String) {
        if (Thread.currentThread() !== mainThread()) offMain += "message"
        messages += m
    }

    override fun connected() {
        if (Thread.currentThread() !== mainThread()) offMain += "connected"
        connected.incrementAndGet()
    }
}

/** A server played by MockWebServer on 127.0.0.1, plain http or (with [tls]) https. */
class LinkFakeServer(val tls: HandshakeCertificates? = null) {
    val server = MockWebServer()
    val paths = CopyOnWriteArrayList<String>()
    val sockets = CopyOnWriteArrayList<WebSocket>()
    val received = CopyOnWriteArrayList<String>()
    val socketsClosed = AtomicInteger()
    val release = CountDownLatch(1)

    /** `GET /api/health`, the version check (and the router's first probe): a protocol 2 server by default. */
    @Volatile var health: (RecordedRequest) -> MockResponse = { json(healthJson()) }
    /** `GET /v1/health`, the legacy door every server keeps for older apps: only its status is ever looked at. */
    @Volatile var oldHealth: (RecordedRequest) -> MockResponse = { json("{\"ok\":true}") }
    @Volatile var snapshot: () -> MockResponse = { json(snapshotJson()) }
    @Volatile var socket: () -> MockResponse = { MockResponse().withWebSocketUpgrade(listener) }
    /** Device certificates this server issued, in order. */
    val issued = CopyOnWriteArrayList<X509Certificate>()
    /** Each request's path and the client certificate it came with (null: none), in order. */
    val clientCerts = CopyOnWriteArrayList<Pair<String, X509Certificate?>>()
    @Volatile var cert: (RecordedRequest) -> MockResponse = { issue(it) }
    /** The public key a certificate is issued for: the test's own device keys (set by [LinkHarness]). */
    @Volatile var deviceKey: () -> PublicKey? = { null }
    /** The device id a certificate names: the pairing's (set by [LinkHarness]). */
    @Volatile var deviceId: () -> String? = { null }
    /** Certificate requests that came without a `csr` (or with a blank one). */
    val csrMissing = AtomicInteger()
    /** Each counted request's `Protocol` header (null: none), in order. */
    val protocols = CopyOnWriteArrayList<Pair<String, String?>>()
    /**
     * Requests from another program (any whose `User-Agent` doesn't start with `okhttp/`), as `"<METHOD> <path>"`
     * without the query, in arrival order. Each was answered 404 and touched nothing else: not [paths], [total],
     * [clientCerts], [issued] or any hook.
     */
    val strangers = CopyOnWriteArrayList<String>()

    private fun isOkHttp(request: RecordedRequest): Boolean = request.getHeader("User-Agent")?.startsWith("okhttp/") == true

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { sockets += webSocket }
        override fun onMessage(webSocket: WebSocket, text: String) { received += text }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { socketsClosed.incrementAndGet() }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { socketsClosed.incrementAndGet() }
    }

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty().substringBefore('?')
                // Another program on this computer may knock on any port listening on 127.0.0.1: only OkHttp's
                // requests (the link's, Net.client's, a test's own) are counted or served.
                if (!isOkHttp(request)) {
                    strangers += "${request.method} $path"
                    return MockResponse().setResponseCode(404)
                }
                paths += "${request.method} $path"
                protocols += "${request.method} $path" to request.getHeader("Protocol")
                clientCerts += path to (request.handshake?.peerCertificates?.firstOrNull() as? X509Certificate)
                return when (path) {
                    HEALTH -> health(request)
                    OLD_HEALTH -> oldHealth(request)
                    OVERVIEW -> snapshot()
                    LIVE -> socket()
                    CERT, STAND_IN_CERT -> cert(request)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        if (tls != null) {
            server.useHttps(tls.sslSocketFactory(), false)
            server.requestClientAuth() // asks for, but doesn't need, the device's certificate
        }
        server.start(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0)
    }

    val base: String get() = "${if (tls != null) "https" else "http"}://127.0.0.1:${server.port}"
    val port: Int get() = server.port

    fun count(path: String): Int = paths.count { it.endsWith(" $path") }

    /** Requests for a device certificate, on either of the routes [issue] answers. */
    fun certCount(): Int = count(CERT) + count(STAND_IN_CERT)
    val total: Int get() = paths.size

    /** The newest socket the server holds. */
    fun ws(): WebSocket = sockets.last()

    /**
     * Issues a device certificate signed by [LinkDeviceCa] for the key [deviceKey] gives (the test's own
     * [LinkDeviceKeys]), named [deviceId] (the pairing's). The request's certificate request is only checked to be
     * present, non-empty text: it is never decoded or parsed.
     *
     * Protocol 2's route is [CERT], with `{certRequest}` and the answer's `certificate`, `authority`: what the
     * host's real `PhoneCredentialStore` sends and reads. `host/Host.kt`'s stand-in store (which these tests can't change)
     * still posts to [STAND_IN_CERT] with `{csr}` and reads `cert`, `ca`, so that route is answered in its words.
     */
    fun issue(request: RecordedRequest): MockResponse {
        val standIn = request.path.orEmpty().substringBefore('?') == STAND_IN_CERT
        val body = runCatching { JSONObject(request.body.readUtf8()) }.getOrNull()
        val csr = body?.opt(if (standIn) "csr" else "certRequest")
        if (csr !is String || csr.isBlank()) {
            csrMissing.incrementAndGet()
            return refuse(400, "no_csr")
        }
        val key = deviceKey() ?: return refuse(500, "no_device_key")
        val id = deviceId() ?: return refuse(500, "no_device_id")
        val c = LinkDeviceCa.issue(key, id)
        issued += c
        val cert = LinkDeviceCa.b64(c)
        val ca = LinkDeviceCa.b64(LinkDeviceCa.held.certificate)
        val answer = if (standIn) JSONObject().put("cert", cert).put("ca", ca) else JSONObject().put("certificate", cert).put("authority", ca)
        return json(answer.toString())
    }

    /** The client certificate the newest request to [path] came with. */
    fun clientCert(path: String): X509Certificate? = clientCerts.last { it.first == path }.second

    /** A refusal as protocol 2 sends it: `{"refusal": {"cause", "sentence"}}`. */
    fun refuse(code: Int, errorCode: String? = null): MockResponse {
        val err = JSONObject().put("sentence", "refused")
        if (errorCode != null) err.put("cause", errorCode)
        return MockResponse().setResponseCode(code).setBody(JSONObject().put("refusal", err).toString())
    }

    fun shutdown() {
        release.countDown()
        sockets.forEach { runCatching { it.cancel() } }
        runCatching { server.shutdown() }
    }

    companion object {
        // The server's routes (protocol 2), and the legacy health door it keeps.
        const val HEALTH = "/api/health"
        const val OLD_HEALTH = "/v1/health"
        const val OVERVIEW = "/api/overview"
        const val LIVE = "/api/live"
        const val CERT = "/api/phones/certificate"
        /** The route `host/Host.kt`'s stand-in `PhoneCredentialStore` still posts to (see [issue]). */
        const val STAND_IN_CERT = "/v1/device/cert"

        fun json(body: String): MockResponse = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

        /** `GET /api/health`'s answer: the protocol the server speaks and, when given, the Android app it offers. */
        fun healthJson(version: Int = 2, offerBuild: Int? = null, offerRelease: String? = null): String {
            val o = JSONObject().put("success", true).put("wireVersion", version).put("handle", "server")
            if (offerBuild != null) o.put("latestApk", JSONObject().put("build", offerBuild).put("release", offerRelease))
            return o.toString()
        }

        /** `GET /api/overview`'s answer (the old snapshot), in protocol 2's names. */
        fun snapshotJson(name: String = "Studio", lan: JSONObject? = null): String {
            val o = JSONObject()
                .put("computer", JSONObject().put("ref", "mac-1").put("handle", name))
                .put("chats", org.json.JSONArray())
                .put("permits", org.json.JSONArray())
                .put("workspaces", org.json.JSONArray())
                .put("backends", org.json.JSONArray())
            if (lan != null) o.put("localNet", lan)
            return o.toString()
        }

        /** The overview's `localNet` (context `Lan`). */
        fun lanJson(port: Int, fingerprint: String, deviceCert: Boolean): JSONObject = JSONObject()
            .put("listenOn", port)
            .put("ips", org.json.JSONArray().put("127.0.0.1"))
            .put("certHash", fingerprint)
            .put("hasDeviceCertificate", deviceCert)
    }
}

/** A pinned TLS listener on 127.0.0.1 and its pin. */
class LinkTlsListener {
    val held: HeldCertificate = HeldCertificate.Builder().addSubjectAlternativeName("127.0.0.1").build()
    val certs: HandshakeCertificates = HandshakeCertificates.Builder().heldCertificate(held).addTrustedCertificate(LinkDeviceCa.held.certificate).build()
    val pin: String = Anchor.certHash(held.certificate)
    val server = LinkFakeServer(certs)
    fun info(deviceCert: Boolean) = LocalNetFacts(server.port, listOf("127.0.0.1"), pin, deviceCert)
}

/**
 * The common ground of the link tests: a test dispatcher driven by hand (it is "the main thread"), a fake
 * platform, servers on 127.0.0.1, and helpers to wait for real requests while running the dispatcher.
 */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class LinkHarness {
    val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)
    val errors = CopyOnWriteArrayList<Throwable>()
    val scope = CoroutineScope(SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, e -> errors += e })

    /** Time the device slept: the clocks moved, the coroutines' delays didn't. */
    @Volatile var slept = 0L
    val clock: () -> Long = { EPOCH + scheduler.currentTime + slept }
    val net = LinkFakeNetwork()
    val screen = LinkFakeScreen()
    val alarm = LinkFakeAlarm()
    val platform = LinkFakePlatform(Ticks { scheduler.currentTime + slept }, net, screen, alarm)

    @Volatile var onScreen = true
    @Volatile var heldOpen = false

    lateinit var mainThread: Thread
    val events = LinkRecordingEvents { mainThread }
    private val servers = CopyOnWriteArrayList<LinkFakeServer>()
    private val links = CopyOnWriteArrayList<HubLink<String>>()

    @Before
    fun harnessUp() {
        mainThread = Thread.currentThread()
        DialLog.clear()
        DebugLog.on = true
    }

    @After
    fun harnessDown() {
        links.forEach { runCatching { it.close() } }
        runCatching { scheduler.runCurrent() }
        scope.cancel()
        servers.forEach { it.release.countDown() }
        // Let calls still in flight finish against their own server: a call cut off by the shutdown is retried by
        // OkHttp, and could reach the next test's server should it be given the same port.
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (Http.plain.dispatcher.runningCallsCount() > 0 && System.nanoTime() < until) Thread.sleep(5)
        servers.forEach { it.shutdown() }
        Http.plain.connectionPool.evictAll()
        DebugLog.on = false
        if (errors.isNotEmpty()) throw AssertionError("uncaught in the link's scope", errors.first())
    }

    /** The device id of the newest pairing a link was made for: what the fake servers name in a certificate. */
    @Volatile var pairedDeviceId: String? = null

    /** Fake servers sign for the key this test's device holds, named by the pairing; they never read the `csr`. */
    private fun knowsTheDevice(s: LinkFakeServer): LinkFakeServer = s.also {
        it.deviceKey = { platform.deviceKeys.publicKey() }
        it.deviceId = { pairedDeviceId }
        servers += it
    }

    fun server(): LinkFakeServer = knowsTheDevice(LinkFakeServer())

    fun tlsListener(): LinkTlsListener = LinkTlsListener().also { knowsTheDevice(it.server) }

    fun pairing(
        base: String,
        fingerprint: String? = null,
        lanAddresses: List<String> = emptyList(),
        lanPort: Int = 47323,
        deviceId: String? = "device-1",
    ) = Enrolment(base, "secret-token", "Studio", "mac-1", deviceId, fingerprint, lanAddresses, lanPort)

    fun link(p: Enrolment): HubLink<String> {
        pairedDeviceId = p.phoneId
        val api = Caller(p.address, p.secret)
        val certs = PhoneCredentialStore(platform.storage, platform.deviceKeys, "s1")
        return HubLink(platform, scope, p, api, certs, clock, { heldOpen }, { onScreen }, events).also { links += it }
    }

    /** A store over the same storage and keys as [link]'s, to read back what it kept. */
    fun certStore() = PhoneCredentialStore(platform.storage, platform.deviceKeys, "s1")

    /** Runs the dispatcher (no virtual time passes) until [cond] holds, waiting for real I/O meanwhile. */
    fun pump(what: String, timeoutMs: Long = 15_000, cond: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (true) {
            scheduler.runCurrent()
            if (cond()) return
            if (System.nanoTime() > until) fail("timed out waiting for $what; log:\n" + logTexts().joinToString("\n"))
            Thread.sleep(2)
        }
    }

    /** Runs the dispatcher for a while of real time, for checks that nothing happens. */
    fun settle(ms: Long = 300) {
        val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms)
        while (System.nanoTime() < until) {
            scheduler.runCurrent()
            Thread.sleep(5)
        }
        scheduler.runCurrent()
    }

    /** Moves virtual time on by [ms], running everything due. */
    fun advance(ms: Long) {
        scheduler.advanceTimeBy(ms)
        scheduler.runCurrent()
    }

    /** The connection log, oldest first. */
    fun log(): List<DialEntry> = DialLog.entries().reversed()
    fun logTexts(): List<String> = log().mapNotNull { it.content }

    fun connect(l: HubLink<String>, s: LinkFakeServer) {
        l.start()
        pump("the socket to open") { l.link.condition == ReachState.Open && s.sockets.isNotEmpty() }
    }

    fun assertLogHas(text: String) = assertTrue("the log has \"$text\": ${logTexts()}", logTexts().contains(text))

    companion object {
        const val EPOCH = 1_700_000_000_000L
    }
}
