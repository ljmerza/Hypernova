package com.prudnikweb.hypernova.data.live

import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.X509Certificate
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedTrustManager

/**
 * A scripted daemon (docs/PROTOCOL.md) on plain HTTP: `GET /v1/health` for the router's probe,
 * `GET /api/health`, `GET /api/overview`, the `/api/live` socket, and whatever a test [on]s. Everything the phone asks is
 * kept in [requests]; everything it says on the socket in [received]. [port]: 0, any free one.
 *
 * With [lan], also the daemon's local listener (docs/PROTOCOL.md, "Local network (direct HTTPS)"),
 * as daemon/src/lan.ts and http.ts run it: HTTPS on loopback with its own self-signed certificate
 * (the phone pins [fingerprint]), a client certificate asked for but not required, and a device CA
 * that signs the phone's request at `POST /api/phones/certificate`. Without a certificate this CA signed
 * (the latest one, for the device it names), only health, pairing and the certificate route answer
 * there (401 `device_cert_required`), and the socket's upgrade is refused. The snapshot then says
 * the listener (`lan`), with `deviceCert` true once a certificate is out.
 */
class FakeDaemon(val name: String = "z2", val lan: Boolean = false, port: Int = 0) : AutoCloseable {
    private val named = port != 0
    private val server = MockWebServer()
    private val lanServer: MockWebServer? = if (lan) MockWebServer() else null

    /** The listener's own certificate (self-signed, as the daemon's is), which the phone pins. */
    val listenerCert: HeldCertificate? = if (lan) HeldCertificate.Builder().commonName("Hypernova $name").addSubjectAlternativeName("127.0.0.1").build() else null
    /** The device CA that signs the phones' certificates. */
    val deviceCa: HeldCertificate? = if (lan) HeldCertificate.Builder().commonName("Hypernova device CA").certificateAuthority(0).build() else null
    /** Lowercase hex SHA-256 of the listener's certificate (DER), as the pairing link and the snapshot say it. */
    val fingerprint: String? get() = listenerCert?.let { sha256(it.certificate.encoded) }
    /** The listener's port. */
    val lanPort: Int get() = lanServer?.port ?: error("no listener")
    /** The device certificates issued, newest last; only the newest gets in (a new one replaces the old). */
    val issued = CopyOnWriteArrayList<X509Certificate>()
    /** The certificate route refuses with this status and code (null: it issues). */
    @Volatile var certRefusal: Pair<Int, String>? = null
    /** Forget the issued certificates (the server lost them): the snapshot says `deviceCert: false` again. */
    fun forgetCerts() = issued.clear()

    /** A request the phone made; [overLan]: on the listener, with the [clientCert] its handshake presented (if any). */
    data class Req(val method: String, val path: String, val body: String, val auth: String?, val overLan: Boolean = false, val clientCert: X509Certificate? = null, val headers: Map<String, String> = emptyMap()) {
        val bare: String get() = path.substringBefore('?')
        val json: JSONObject get() = if (body.isBlank()) JSONObject() else JSONObject(body)
        val query: String get() = path.substringAfter('?', "")
    }

    /** The overview `GET /api/overview` answers with. */
    @Volatile var snapshot: JSONObject = snapshot()
    /** Nothing answers: every request's connection closes without a reply (the server asleep, off the network). */
    @Volatile var down = false
    /** Every request but the health probe is refused with 401 (the server forgot this phone). */
    @Volatile var unauthorized = false
    /** The socket's upgrade is refused with this status (null: it opens). */
    @Volatile var socketStatus: Int? = null
    /**
     * The protocol this server speaks (door-spec.md 2.1). 2 is this app's. Below 2, an old server: it has no `/api/` at all
     * (an old daemon answers an unknown path with 404 to a paired caller) and only `/v1/health` answers. Above 2, a newer
     * one: its `/api/health` says so, with [latestApk], and every other `/api/` request gets a 426 `app_too_old`.
     */
    @Volatile var wire: Int = 2
    /** The Android app this server offers in its `/api/health` answer: its build and release (null: none). */
    @Volatile var latestApk: Pair<Int, String>? = null

    val requests = CopyOnWriteArrayList<Req>()
    /**
     * Requests from other programs on this computer, answered 404 and kept apart from [requests]: anything may
     * try a port that starts listening on 127.0.0.1 (one on the test machine sends two `GET /` from Go's HTTP
     * client; docs/DECISIONS.md, "No request after unpairing: the stray GET / (2026-11-17)"). A request is the
     * app's when its `User-Agent` is OkHttp's, the only HTTP client the app has.
     */
    val strangers = CopyOnWriteArrayList<Req>()
    val received = CopyOnWriteArrayList<String>()
    private val routes = ConcurrentHashMap<String, (Req) -> MockResponse>()
    @Volatile var socket: WebSocket? = null
        private set
    /** How many sockets the phone has opened. */
    val opened = AtomicInteger()

    /**
     * By its address, as a paired computer is. By the name `localhost` a dropped request goes on to the
     * other address the name may have (`::1`, in a dual-stack hosts file), where nothing listens, and "refused" reads
     * as Hypernova not running. The name only where a picture shows the address ([port]: the one case).
     */
    val base: String get() = "http://${if (named) "localhost" else LOOPBACK.hostAddress}:${server.port}"

    init {
        server.dispatcher = object : Dispatcher() {
            // Down: each request is read (so the tries can be counted), then its connection closes
            // unanswered. (DISCONNECT_AT_START from dispatch() would answer 200: MockWebServer reads it from peek().)
            override fun dispatch(request: RecordedRequest): MockResponse {
                val hs = request.handshake
                val r = Req(
                    request.method ?: "GET", request.path ?: "/", request.body.readUtf8(), request.getHeader("Authorization"),
                    overLan = hs != null, clientCert = hs?.peerCertificates?.firstOrNull() as? X509Certificate,
                    headers = request.headers.associate { (k, v) -> k.lowercase() to v },
                )
                if (!fromTheApp(request)) {
                    strangers += r
                    return refusal(404, "nothing_there", "No such route")
                }
                requests += r
                tap(r)
                if (down) return drop()
                // The version check, open to anyone (door-spec 1.1), and the legacy door's health, which every server keeps.
                if (r.bare == "/v1/health") return json(200, JSONObject().put("ok", true).put("protocol", 1).put("name", name))
                // An old server knows nothing under /api/, the version check included.
                if (wire < 2 && r.bare.startsWith("/api/")) {
                    return json(404, JSONObject().put("error", JSONObject().put("code", "not_found").put("message", "No such route")))
                }
                if (r.bare == "/api/health") return json(200, health())
                // Every other request says which protocol it speaks; a newer server refuses this app's.
                if (r.bare.startsWith("/api/") && (r.headers["protocol"] != "2" || wire > 2)) {
                    return refusal(426, "app_too_old", "This server speaks a newer protocol than this app. Update the app to use it.") { put("wireVersion", wire) }
                }
                // The listener: a certified device, or one of the routes open to anyone there (http.ts, openOnLan).
                if (r.overLan && !certified(r.clientCert) && !openOnLan(r)) {
                    return if (r.bare == "/api/live") MockResponse().setResponseCode(401)
                    else refusal(401, "certificate_needed", "This route needs your device certificate on the local network.")
                }
                if (unauthorized) return refusal(401, "not_signed", "Unknown device")
                routes["${r.method} ${r.bare}"]?.let { return it(r) }
                if (lan && r.method == "POST" && r.bare == "/api/phones/certificate") return issue(r)
                return when (r.bare) {
                    "/api/overview" -> json(200, withLan(snapshot))
                    "/api/live" -> socketStatus?.let { refusal(it, "nope", null) } ?: MockResponse().withWebSocketUpgrade(listener)
                    else -> refusal(404, "nothing_there", "No such route")
                }
            }
        }
        // A fixed [port] only where a picture shows the address (0: any free one).
        server.start(LOOPBACK, port)
        lanServer?.let { l ->
            l.dispatcher = server.dispatcher
            l.useHttps(listenerContext().socketFactory, false)
            // Asked for, not required: a phone without one still reaches health, pairing and the certificate route.
            l.requestClientAuth()
            l.start(LOOPBACK, 0)
        }
    }

    /** `GET /api/health`'s answer (door-spec.md 1.1): the protocol, the name and the app on offer. */
    private fun health(): JSONObject = JSONObject().put("success", true).put("wireVersion", wire).put("handle", name)
        .put("latestApk", latestApk?.let { (build, release) -> JSONObject().put("build", build).put("release", release) } ?: JSONObject.NULL)

    private fun openOnLan(r: Req): Boolean =
        (r.method == "GET" && (r.bare == "/api/health" || r.bare == "/v1/health")) || (r.method == "POST" && (r.bare == "/api/link-phone" || r.bare == "/api/phones/certificate"))

    /** Signed by the device CA, and the latest one issued (lan.ts, lanDevice). */
    private fun certified(c: X509Certificate?): Boolean {
        val ca = deviceCa ?: return false
        if (c == null) return false
        val signed = runCatching { c.verify(ca.certificate.publicKey); true }.getOrDefault(false)
        return signed && issued.lastOrNull()?.encoded?.contentEquals(c.encoded) == true
    }

    private fun withLan(snap: JSONObject): JSONObject {
        if (!lan || snap.has("localNet")) return snap
        return JSONObject(snap.toString()).put(
            "localNet",
            JSONObject().put("listenOn", lanPort).put("ips", JSONArray(listOf("127.0.0.1"))).put("certHash", fingerprint).put("hasDeviceCertificate", issued.isNotEmpty()),
        )
    }

    /**
     * `POST /api/phones/certificate {certRequest}`: the request's signature checked with its own key, then a
     * certificate for that key, CN as the request names it, signed by the device CA
     * (daemon/src/tls.ts, issueDeviceCert). Answers `{cert, ca, fingerprint}`, base64 DER.
     */
    private fun issue(r: Req): MockResponse {
        certRefusal?.let { (status, code) -> return refusal(status, code, "No certificate for you") }
        val csr = runCatching { Csr.read(Base64.getDecoder().decode(r.json.getString("certRequest"))) }.getOrNull()
            ?: return refusal(400, "cert_request_wrong", "That isn't a certificate request.")
        // HeldCertificate keeps a private key with the certificate; the phone's never leaves the phone, so any stands in.
        val stand = KeyPairGenerator.getInstance("EC").generateKeyPair().private
        val cert = HeldCertificate.Builder().keyPair(csr.publicKey, stand).commonName(csr.cn).signedBy(deviceCa!!).build().certificate
        issued += cert
        return json(
            200,
            JSONObject().put("certificate", b64(cert.encoded)).put("authority", b64(deviceCa.certificate.encoded)).put("certHash", fingerprint),
        )
    }

    /** The listener's TLS: its own certificate, and any client chain let through to the routes, which judge it ([certified]): Node's rejectUnauthorized false. */
    private fun listenerContext(): SSLContext {
        val km = HandshakeCertificates.Builder().heldCertificate(listenerCert!!).build().keyManager
        val tm = object : X509ExtendedTrustManager() {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = Unit
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = throw java.security.cert.CertificateException("a server")
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = throw java.security.cert.CertificateException("a server")
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = throw java.security.cert.CertificateException("a server")
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf(deviceCa!!.certificate)
        }
        return SSLContext.getInstance("TLS").apply { init(arrayOf(km), arrayOf(tm), SecureRandom()) }
    }

    /** Just enough of a PKCS#10 request: its subject's CN and its key, its signature checked. */
    class Csr(val cn: String, val publicKey: java.security.PublicKey) {
        companion object {
            /** One DER element at [at]: its tag, where its body starts and where it ends. */
            private class Tlv(val tag: Int, val start: Int, val bodyAt: Int, val end: Int)

            private fun tlv(b: ByteArray, at: Int): Tlv {
                val tag = b[at].toInt() and 0xff
                var i = at + 1
                val first = b[i++].toInt() and 0xff
                val len = if (first < 0x80) first else (0 until (first and 0x7f)).fold(0) { acc, _ -> (acc shl 8) or (b[i++].toInt() and 0xff) }
                return Tlv(tag, at, i, i + len)
            }

            private fun children(b: ByteArray, t: Tlv): List<Tlv> {
                val out = ArrayList<Tlv>()
                var i = t.bodyAt
                while (i < t.end) tlv(b, i).also { out += it; i = it.end }
                return out
            }

            fun read(der: ByteArray): Csr {
                val top = tlv(der, 0)
                val (info, _, sig) = children(der, top)
                val (version, subject, spki) = children(der, info)
                check(version.tag == 0x02 && der[version.bodyAt].toInt() == 0) { "version 0" }
                val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der.copyOfRange(spki.start, spki.end)))
                // BIT STRING: its first byte counts the unused bits (none).
                val signature = der.copyOfRange(sig.bodyAt + 1, sig.end)
                val ok = Signature.getInstance("SHA256withECDSA").run { initVerify(key); update(der, info.start, info.end - info.start); verify(signature) }
                check(ok) { "the request's signature doesn't verify" }
                // Subject: SEQUENCE { SET { SEQUENCE { OID 2.5.4.3, UTF8String } } }
                val atv = children(der, children(der, children(der, subject).single()).single())
                val value = atv[1]
                return Csr(String(der, value.bodyAt, value.end - value.bodyAt, Charsets.UTF_8), key)
            }
        }
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            socket = webSocket
            opened.incrementAndGet()
        }
        override fun onMessage(webSocket: WebSocket, text: String) { received += text }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
    }

    /** Answer `METHOD /path` (no query) with [answer]. */
    fun on(method: String, path: String, answer: (Req) -> MockResponse) { routes["$method $path"] = answer }

    /** Answer `METHOD /path` with 200 and [body]. */
    fun ok(method: String, path: String, body: JSONObject = JSONObject()) = on(method, path) { json(200, body) }

    /** Pushes a message over the live socket. */
    fun push(msg: JSONObject) {
        val s = socket ?: error("no socket open")
        check(s.send(msg.toString())) { "the socket is closed" }
    }

    /** The server closes the socket (a restart of the daemon, say). */
    fun closeSocket(code: Int = 1001, reason: String = "going away") {
        socket?.close(code, reason)
    }

    /** The phone's requests to [method] [path] (no query), in order. */
    fun calls(method: String, path: String): List<Req> = requests.filter { it.method == method && it.bare == path }

    fun count(method: String, path: String): Int = calls(method, path).size

    override fun close() {
        runCatching { socket?.cancel() }
        runCatching { server.shutdown() }
        runCatching { lanServer?.shutdown() }
    }

    companion object {
        private val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

        /** Whether [request] came from the app's own HTTP client (OkHttp), not another program on this computer. */
        private fun fromTheApp(request: RecordedRequest): Boolean = request.getHeader("User-Agent").orEmpty().startsWith("okhttp/")

        /** No answer at all: the connection closes once the request is read (nothing answered, for the phone). */
        fun drop() = MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)

        fun json(status: Int, body: JSONObject) = MockResponse().setResponseCode(status)
            .setHeader("Content-Type", "application/json").setBody(body.toString())

        /** The daemon's `{error: {code, message}}` with [status]. */
        fun refusal(status: Int, code: String, message: String?, extra: JSONObject.() -> Unit = {}) = json(
            status,
            JSONObject().put("refusal", JSONObject().put("cause", code).apply { if (message != null) put("sentence", message) }.apply(extra)),
        )

        fun session(
            id: String,
            state: String = "resting",
            title: String = "Session $id",
            lastActivityAt: Long = 1_000L,
            more: JSONObject.() -> Unit = {},
        ): JSONObject = JSONObject()
            .put("ref", id).put("heading", title).put("workFolder", "/home/me/proj-$id").put("workspaceName", "proj-$id")
            .put("startedIn", "this_app").put("condition", state).put("askMode", "default")
            .put("madeTime", 500L).put("recentTime", lastActivityAt)
            .apply(more)

        fun approval(
            id: String,
            sessionId: String,
            summary: String = "Bash: ls",
            kind: String = "call",
            more: JSONObject.() -> Unit = {},
        ): JSONObject = JSONObject()
            .put("ref", id).put("chatRef", sessionId).put("category", kind).put("function", "Bash")
            .put("gist", summary).put("madeTime", 900L).put("toolArgs", JSONObject().put("command", "ls"))
            .apply(more)

        fun usage(fivePct: Double, sevenPct: Double, fiveReset: Long, sevenReset: Long): JSONObject = JSONObject()
            .put("comesFrom", "from_anthropic")
            .put("shortWindow", JSONObject().put("percentUsed", fivePct).put("refillTime", fiveReset))
            .put("weeklyWindow", JSONObject().put("percentUsed", sevenPct).put("refillTime", sevenReset))

        fun snapshot(
            name: String = "z2",
            sessions: List<JSONObject> = emptyList(),
            approvals: List<JSONObject> = emptyList(),
            usage: JSONObject? = null,
            platform: String = "linux",
            more: JSONObject.() -> Unit = {},
        ): JSONObject = JSONObject()
            .put("computer", JSONObject().put("ref", "m-$name").put("handle", name).put("release", "1.0.0").put("os", platform))
            .put("chats", JSONArray(sessions))
            .put("permits", JSONArray(approvals))
            .put("workspaces", JSONArray())
            .put("backends", JSONArray())
            .apply { if (usage != null) put("allowance", usage) }
            .apply(more)

        fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

        fun b64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)

        /**
         * With `WIRE_TAP` set to a file, every request the app makes is appended to it as JSON Lines: its path and
         * query as `{"requested": …}` (a value, so `oldnames.py --routes` checks it), then its body when that is JSON.
         * The old-name check reads the file (wire rename).
         */
        private fun tap(r: Req) {
            val file = System.getenv("WIRE_TAP")?.takeIf { it.isNotBlank() } ?: return
            val lines = buildString {
                append(JSONObject().put("requested", r.path).toString()).append('\n')
                val body = r.body.trim()
                if (body.startsWith("{") || body.startsWith("[")) runCatching { append(JSONObject(body).toString()).append('\n') }
            }
            synchronized(FakeDaemon::class.java) { java.io.File(file).appendText(lines) }
        }

        fun msg(t: String, build: JSONObject.() -> Unit = {}): JSONObject = JSONObject().put("topic", t).apply(build)
    }
}
