package com.prudnikweb.hypernova.data

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec
import java.util.Collections
import okhttp3.mockwebserver.QueueDispatcher
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject

/** Test doubles and helpers shared by the DataPairing tests. Everything on 127.0.0.1. */
object DataPairingFakes {
    val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    /** An in-memory [Prefs] with Android's apply() order: clear first, then the edits. */
    class MemPrefs : Prefs {
        val map = LinkedHashMap<String, Any?>()
        val applies = Collections.synchronizedList(ArrayList<Int>())

        override fun getString(key: String, default: String?): String? = synchronized(map) { map[key] as String? ?: default }
        override fun getInt(key: String, default: Int): Int = synchronized(map) { map[key] as Int? ?: default }
        override fun getLong(key: String, default: Long): Long = synchronized(map) { map[key] as Long? ?: default }
        override fun getBoolean(key: String, default: Boolean): Boolean = synchronized(map) { map[key] as Boolean? ?: default }
        override fun contains(key: String): Boolean = synchronized(map) { map.containsKey(key) }
        override val all: Map<String, *> get() = synchronized(map) { LinkedHashMap(map) }
        override fun edit(): PrefsEditor = Editor()

        private inner class Editor : PrefsEditor {
            private var clear = false
            private val ops = ArrayList<Pair<String, Any?>>()
            private val REMOVE = Any()
            override fun putString(key: String, value: String?) = also { ops += key to (value ?: REMOVE) }
            override fun putInt(key: String, value: Int) = also { ops += key to value }
            override fun putLong(key: String, value: Long) = also { ops += key to value }
            override fun putBoolean(key: String, value: Boolean) = also { ops += key to value }
            override fun remove(key: String) = also { ops += key to REMOVE }
            override fun clear() = also { clear = true }
            override fun apply() {
                synchronized(map) {
                    if (clear) map.clear()
                    for ((k, v) in ops) if (v === REMOVE) map.remove(k) else map[k] = v
                    applies += ops.size
                }
            }
        }
    }

    class MemStorage(override val filesDir: File = File("/nonexistent-data-pairing")) : Storage {
        val files = LinkedHashMap<String, MemPrefs>()
        override fun prefs(name: String): Prefs = synchronized(files) { files.getOrPut(name) { MemPrefs() } }
        fun mem(name: String): MemPrefs = prefs(name) as MemPrefs
    }

    fun ecPair(): KeyPair {
        val g = KeyPairGenerator.getInstance("EC")
        g.initialize(ECGenParameterSpec("secp256r1"))
        return g.generateKeyPair()
    }

    /** In-memory device keys; [knowsPublic] false behaves like a phone's keystore (publicKey() null). */
    class MemKeys(private val knowsPublic: Boolean = true, private val deleteThrows: Boolean = false) : DeviceKeys {
        @Volatile var pair: KeyPair? = null
        @Volatile var made = 0
        @Volatile var deletes = 0

        @Synchronized
        override fun ensure(): Pair<PublicKey, PrivateKey> {
            val p = pair ?: ecPair().also { pair = it; made++ }
            return p.public to p.private
        }

        override fun privateKey(): PrivateKey? = pair?.private
        override fun publicKey(): PublicKey? = if (knowsPublic) pair?.public else null
        override fun delete() {
            deletes++
            if (deleteThrows) throw IllegalStateException("keystore says no")
            pair = null
        }
    }

    class MemLog : Log {
        val lines = Collections.synchronizedList(ArrayList<String>())
        override fun d(tag: String, message: String) { lines += "D/$tag: $message" }
        override fun w(tag: String, message: String) { lines += "W/$tag: $message" }
        fun all(): List<String> = synchronized(lines) { lines.toList() }
    }

    class InlineMain : MainThread {
        @Volatile var posts = 0
        override fun post(block: () -> Unit) { posts++; block() }
    }

    /** What [Enroller.enrol] uses of a platform; the rest throws. */
    class FakePlatform(override val storage: Storage = MemStorage(), override val log: MemLog = MemLog()) : Platform {
        override val appInfo: AppInfo = object : AppInfo {
            override val versionCode = 42
            override val versionName = "4.2.0-test"
        }
        override val device: DeviceInfo = object : DeviceInfo {
            override val name = "Test Phone"
            override val model = "Acme T1"
        }
        override val deviceKeys: DeviceKeys = MemKeys()
        override val main: MainThread = InlineMain()
        override val strings: Strings get() = throw UnsupportedOperationException()
        override val ticks: Ticks get() = throw UnsupportedOperationException()
        override val network: NetworkWatcher get() = throw UnsupportedOperationException()
        override val screen: ScreenWatcher get() = throw UnsupportedOperationException()
        override val background: BackgroundLink get() = throw UnsupportedOperationException()
        override fun retryAlarm(): RetryAlarm = throw UnsupportedOperationException()
        override fun notes(server: String?): NoteNotifier = throw UnsupportedOperationException()
        override fun notifier(): Alerter = throw UnsupportedOperationException()
        override fun thumbOf(path: String): Any? = throw UnsupportedOperationException()
        override fun started() = throw UnsupportedOperationException()
    }

    // ---- servers -------------------------------------------------------------------------------

    fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun sha256Hex(b: ByteArray): String = hex(java.security.MessageDigest.getInstance("SHA-256").digest(b))

    fun serverCert(): HeldCertificate = HeldCertificate.Builder().commonName("listener").addSubjectAlternativeName("127.0.0.1").build()

    /** The pairing route (protocol 2). */
    const val PAIR_PATH = "/api/link-phone"
    const val HEALTH_PATH = "/api/health"
    const val OLD_HEALTH_PATH = "/v1/health"

    /** A protocol [version] server's answer to `GET /api/health`. */
    fun health(version: Int = 2) = json(200, """{"success":true,"wireVersion":$version,"handle":"Studio"}""")

    /**
     * A server's version check, answered by itself; every other request takes the next queued answer
     * ([MockWebServer.enqueue] still works). [version] null is an older server: `/api/health` is unknown (404) and
     * `/v1/health` answers. Every request is recorded in [seen].
     */
    class Wire(private val version: Int? = 2) : QueueDispatcher() {
        val seen: MutableList<RecordedRequest> = Collections.synchronizedList(ArrayList())

        override fun dispatch(request: RecordedRequest): MockResponse {
            seen += request
            return when {
                request.path == HEALTH_PATH && version != null -> health(version)
                request.path == HEALTH_PATH -> json(404, """{"error":{"code":"not_found"}}""")
                request.path == OLD_HEALTH_PATH && version == null -> json(200, """{"ok":true,"protocol":1,"name":"Studio"}""")
                else -> super.dispatch(request)
            }
        }
    }

    fun seen(s: MockWebServer): List<RecordedRequest> = (s.dispatcher as Wire).seen.let { synchronized(it) { it.toList() } }

    /** The pairing requests [s] received. */
    fun pairRequests(s: MockWebServer): List<RecordedRequest> = seen(s).filter { it.path == PAIR_PATH }

    fun pairCount(s: MockWebServer): Int = pairRequests(s).size

    /** A pinned listener: https on 127.0.0.1 with [cert], speaking protocol [version] (null: an older server). */
    fun listener(cert: HeldCertificate, clientAuth: Boolean = true, version: Int? = 2): MockWebServer {
        val hs = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val s = MockWebServer()
        s.dispatcher = Wire(version)
        s.useHttps(hs.sslSocketFactory(), false)
        if (clientAuth) s.requestClientAuth()
        s.start(LOOPBACK, 0)
        return s
    }

    fun plain(version: Int? = 2): MockWebServer = MockWebServer().also { it.dispatcher = Wire(version); it.start(LOOPBACK, 0) }

    fun baseOf(s: MockWebServer): String = "http://127.0.0.1:${s.port}"

    /** A port nobody listens on (bound, then closed). */
    fun closedPort(): Int = ServerSocket(0, 1, LOOPBACK).use { it.localPort }

    fun json(status: Int, body: String) = MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    fun paired(token: String = "hn_tok_0123456789abcdef", name: String = "Studio", id: String = "mac-1", deviceId: String = "dev-1") =
        json(200, """{"secret":"$token","phoneRef":"$deviceId","computer":{"handle":"$name","ref":"$id"}}""")

    /** A refusal as the server sends it: `{"refusal": {"cause", "sentence"}}`. */
    fun refusal(status: Int, cause: String, sentence: String? = null) =
        json(status, JSONObject().put("refusal", JSONObject().put("cause", cause).also { if (sentence != null) it.put("sentence", sentence) }).toString())

    fun closeAll(vararg servers: MockWebServer?) {
        for (s in servers) try { s?.shutdown() } catch (e: Exception) { }
    }

    /** Waits for [cond] with a deadline (never asserts on real time). */
    fun waitFor(timeoutMs: Long = 15_000, cond: () -> Boolean): Boolean {
        val end = System.nanoTime() + timeoutMs * 1_000_000
        while (System.nanoTime() < end) {
            if (cond()) return true
            java.util.concurrent.locks.LockSupport.parkNanos(20_000_000L) // a poll, not a wait for time to pass
        }
        return cond()
    }
}
