package com.prudnikweb.hypernova.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.fail
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.cert.X509Certificate
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.LockSupport
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509ExtendedTrustManager

/**
 * Shared test kit. Everything here stays on 127.0.0.1 with certificates made on the spot; nothing resolves a
 * name, and nothing reads this machine's real interfaces unless a test asks.
 */
internal object LanTrustKit {
    val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    const val TOKEN = "LANTRUST-TOKEN-7f3c9a1e55d0"
    const val WIFI_WORDS = "Wi-Fi"

    // ---- certificates ---------------------------------------------------------------------------

    fun serverCert(name: String = "lantrust-listener", notBefore: Long? = null, notAfter: Long? = null): HeldCertificate {
        val b = HeldCertificate.Builder().commonName(name).addSubjectAlternativeName("lantrust.invalid")
        if (notBefore != null && notAfter != null) b.validityInterval(notBefore, notAfter)
        return b.build()
    }

    fun fp(c: HeldCertificate): String = Anchor.certHash(c.certificate)

    fun identity(name: String = "lantrust-device"): PhoneKeys {
        val ca = HeldCertificate.Builder().commonName("lantrust-device-ca").certificateAuthority(0).build()
        val leaf = HeldCertificate.Builder().commonName(name).signedBy(ca).build()
        return PhoneKeys(arrayOf(leaf.certificate, ca.certificate), leaf.keyPair.private)
    }

    // ---- servers --------------------------------------------------------------------------------

    enum class ClientAuth { None, Want, Need }

    fun ok(): MockResponse = MockResponse().setResponseCode(200).setBody("{\"ok\":true}")

    /**
     * An https MockWebServer on 127.0.0.1 presenting [cert] (then [more]), asking for a client certificate as
     * [auth] says. It records every client chain it is shown, every connection it accepts and every request.
     */
    class TlsServer(
        cert: HeldCertificate,
        more: List<X509Certificate> = emptyList(),
        auth: ClientAuth = ClientAuth.Want,
        @Volatile var respond: (RecordedRequest) -> MockResponse = { ok() },
    ) : Closeable {
        val server = MockWebServer()
        val clientChains = CopyOnWriteArrayList<List<X509Certificate>>()
        val connections = AtomicInteger()
        val requests = CopyOnWriteArrayList<RecordedRequest>()

        init {
            val hc = HandshakeCertificates.Builder().heldCertificate(cert, *more.toTypedArray()).build()
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(arrayOf(hc.keyManager), arrayOf(Recording(clientChains)), null)
            server.useHttps(Counting(ctx.socketFactory, connections), false)
            when (auth) {
                ClientAuth.None -> server.noClientAuth()
                ClientAuth.Want -> server.requestClientAuth()
                ClientAuth.Need -> server.requireClientAuth()
            }
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    return respond(request)
                }
            }
            server.start(LOOPBACK, 0)
        }

        val port: Int get() = server.port
        val base: String get() = "https://127.0.0.1:$port"

        override fun close() = server.shutdown()
    }

    /** A plain-http MockWebServer on 127.0.0.1 answering 200 to everything, recording what it gets. */
    class PlainServer(@Volatile var respond: (RecordedRequest) -> MockResponse = { ok() }) : Closeable {
        val server = MockWebServer()
        val requests = CopyOnWriteArrayList<RecordedRequest>()

        init {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    return respond(request)
                }
            }
            server.start(LOOPBACK, 0)
        }

        val port: Int get() = server.port
        val base: String get() = "http://127.0.0.1:$port"

        override fun close() = server.shutdown()
    }

    /** A TCP listener on 127.0.0.1 that only counts the connections made to it. */
    class CountingSocket : Closeable {
        private val ss = ServerSocket(0, 50, LOOPBACK)
        val accepted = AtomicInteger()
        private val t = Thread {
            while (!ss.isClosed) {
                try {
                    ss.accept().use { accepted.incrementAndGet() }
                } catch (e: Exception) {
                    // closed
                }
            }
        }.apply { isDaemon = true; start() }

        val port: Int get() = ss.localPort

        override fun close() {
            ss.close()
            t.join(10_000)
        }
    }

    /** A loopback port nothing listens on (a connection there is refused). */
    fun closedPort(): Int = ServerSocket(0, 1, LOOPBACK).use { it.localPort }

    /** The server side's trust: records every client chain it is shown, and accepts it. */
    private class Recording(val seen: MutableList<List<X509Certificate>>) : X509ExtendedTrustManager() {
        private fun client(chain: Array<out X509Certificate>?) {
            if (chain != null && chain.isNotEmpty()) seen += chain.toList()
        }

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = client(chain)
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = client(chain)
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = client(chain)
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
    }

    /** Counts the connections a MockWebServer wraps in TLS (one `createSocket` per accepted connection). */
    private class Counting(val d: SSLSocketFactory, val n: AtomicInteger) : SSLSocketFactory() {
        override fun getDefaultCipherSuites(): Array<String> = d.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = d.supportedCipherSuites
        override fun createSocket(s: Socket?, host: String?, port: Int, autoClose: Boolean): Socket {
            n.incrementAndGet()
            return d.createSocket(s, host, port, autoClose)
        }
        override fun createSocket(host: String?, port: Int): Socket = d.createSocket(host, port).also { n.incrementAndGet() }
        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            d.createSocket(host, port, localHost, localPort).also { n.incrementAndGet() }
        override fun createSocket(host: InetAddress?, port: Int): Socket = d.createSocket(host, port).also { n.incrementAndGet() }
        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
            d.createSocket(address, port, localAddress, localPort).also { n.incrementAndGet() }
    }

    // ---- the device -----------------------------------------------------------------------------

    enum class WatchMode { Report, Null, Throw }

    /** A stand-in network: never the machine's real interfaces. */
    class FakeNet(
        @Volatile var kind: Carrier = Carrier.Wireless,
        @Volatile var words: String = WIFI_WORDS,
        @Volatile var subnets: List<Pair<String, Int>> = emptyList(),
        @Volatile var gateways: List<String> = emptyList(),
        @Volatile var active: Any? = "lantrust-net-1",
        @Volatile var mode: WatchMode = WatchMode.Report,
        @Volatile var firstWhy: String = "network is Wi-Fi",
    ) : NetworkWatcher {
        @Volatile var broken = false
        val kindCalls = AtomicInteger()
        val activeCalls = AtomicInteger()
        val watchCalls = AtomicInteger()
        val stopped = AtomicBoolean()
        @Volatile var report: ((String) -> Unit)? = null

        override fun hasNetwork() = kind != Carrier.Offline
        override fun kind(): Carrier {
            kindCalls.incrementAndGet()
            if (broken) throw IllegalStateException("lantrust watcher broke")
            return kind
        }
        override fun words() = words
        override fun subnets() = subnets
        override fun hotspotGateways() = gateways
        override fun active(): Any? {
            activeCalls.incrementAndGet()
            return active
        }
        override fun watchLink(onChange: () -> Unit) = Watch { }
        override fun watchRoute(changed: (why: String) -> Unit): Watch? = when (mode.also { watchCalls.incrementAndGet() }) {
            WatchMode.Report -> {
                report = changed
                changed(firstWhy)
                Watch { stopped.set(true) }
            }
            WatchMode.Null -> null
            WatchMode.Throw -> throw IllegalStateException("no watch here")
        }
    }

    class Clock(start: Long = 1_000_000L) : Ticks {
        val now = AtomicLong(start)
        override fun elapsed() = now.get()
    }

    /** The hub's "main thread": one thread of our own, with a scope on it. */
    class Main : Closeable {
        private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "lantrust-main").apply { isDaemon = true } }
        val dispatcher: ExecutorCoroutineDispatcher = exec.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)

        fun <T> on(block: () -> T): T = runBlocking(dispatcher) { block() }

        override fun close() {
            scope.cancel()
            dispatcher.close()
        }
    }

    fun pairing(
        base: String,
        fingerprint: String?,
        port: Int,
        addresses: List<String> = listOf("127.0.0.1"),
        token: String = TOKEN,
    ) = Enrolment(
        address = base, secret = token, computerName = "LanTrust Mac", computerId = "lantrust-mac", phoneId = "lantrust-device",
        certHash = fingerprint, localnetAddresses = addresses, localnetPort = port,
    )

    /** A router on its own main thread, with a stand-in network and clock; collects every `onRoute`. */
    class Rig(
        val pairing: Enrolment,
        val net: FakeNet = FakeNet(),
        @Volatile var identity: PhoneKeys? = null,
        val clock: Clock = Clock(),
    ) : Closeable {
        val main = Main()
        val published = LinkedBlockingQueue<HttpLane>()
        val router = LocalNetLanes(net, clock, main.scope, pairing, { identity }) { published.add(it) }

        fun start() = main.on { router.begin() }

        fun <T> on(block: LocalNetLanes.() -> T): T = main.on { router.block() }

        fun prepare(reason: String = "lantrust prepare"): LaneReport =
            runBlocking { withTimeout(30_000) { router.ready(reason) } }

        fun nextRoute(): HttpLane = published.poll(20, TimeUnit.SECONDS) ?: run { fail("no onRoute"); throw AssertionError() }

        /** Starts the router and waits for the first round to decide. */
        fun startAndSettle(): LaneReport {
            start()
            waitFor("the first decision") { router.findings != null }
            return router.findings!!
        }

        /**
         * Waits until the latest round that logged its network line has also logged a decision. More than one
         * round may legitimately run (the watch, the ticker, `prepare`, `recheck`), so tests compare what a rule
         * is about rather than how many rounds there were.
         */
        fun waitIdle() = waitFor("the router to be idle") {
            val l = log()
            val lastNet = l.indexOfLast { it.category == DialKind.Net }
            lastNet >= 0 && l.drop(lastNet + 1).any { it.category == DialKind.Lane }
        }

        override fun close() {
            try {
                main.on { router.shut() }
            } finally {
                main.close()
            }
        }
    }

    fun waitFor(what: String, timeoutMs: Long = 20_000, cond: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (!cond()) {
            if (System.nanoTime() > end) fail("timed out waiting for $what")
            LockSupport.parkNanos(5_000_000)
        }
    }

    fun log(): List<DialEntry> = DialLog.entries().reversed() // oldest first

    fun logOf(kind: DialKind): List<DialEntry> = log().filter { it.category == kind }

    /** Closes everything given, even when one throws. */
    fun closeAll(vararg cs: Closeable?) {
        var first: Throwable? = null
        for (c in cs) {
            try {
                c?.close()
            } catch (t: Throwable) {
                if (first == null) first = t
            }
        }
        if (first != null) throw first
    }
}
