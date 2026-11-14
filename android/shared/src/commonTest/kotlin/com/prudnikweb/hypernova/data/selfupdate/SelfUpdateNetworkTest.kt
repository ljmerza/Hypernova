package com.prudnikweb.hypernova.data.selfupdate

import com.prudnikweb.hypernova.data.ArchiveVerdict
import com.prudnikweb.hypernova.data.Pairing
import com.prudnikweb.hypernova.data.Server
import com.prudnikweb.hypernova.data.UpdateFailure
import com.prudnikweb.hypernova.data.UpdateFlow
import com.prudnikweb.hypernova.data.UpdatePolicy
import com.prudnikweb.hypernova.data.UpdateState
import com.prudnikweb.hypernova.data.selfupdate.SelfUpdateRigTest.Companion.apkBytes
import com.prudnikweb.hypernova.data.selfupdate.SelfUpdateRigTest.Companion.bodyOf
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Rules 1 to 3 and the download's table: what is fetched, from where, how, and what is kept. */
class SelfUpdateNetworkTest {
    private val rig = SelfUpdateRigTest()

    @After
    fun tearDown() = rig.close()

    private fun failedWith(failure: UpdateFailure): UpdateState.Failed {
        val s = rig.state
        assertTrue("expected Failed($failure), was $s", s is UpdateState.Failed)
        assertEquals(failure, (s as UpdateState.Failed).failure)
        return s
    }

    private fun assertNothingKept() {
        assertFalse("APK must not be kept", rig.apk.exists())
        assertTrue("nothing left in update/: ${rig.filesInUpdateDir()}", rig.filesInUpdateDir().isEmpty())
    }

    // ---- Rule 1: only the paired server, only over its route ----

    @Test
    fun rule1_offerNamingAPairedServerIsFetchedFromThatServersRouteWithItsUploadsClient() {
        val a = rig.server()
        val b = rig.server()
        val bytes = apkBytes(5000)
        rig.serve(b, bytes)
        rig.servers = listOf(rig.pair("a", a), rig.pair("b", b))

        rig.onMain { start(rig.offer(server = "b")) }
        rig.settle()

        assertEquals(0, a.requestCount)
        assertEquals(1, b.requestCount)
        val req = b.takeRequest()
        assertEquals(UpdatePolicy.APK_PATH, req.path)
        // Only the route's own client stamps this header: the request went through that client.
        assertEquals(rig.servers[1].pairing.baseUrl, req.getHeader("X-Route-Client"))
        assertEquals(listOf(rig.servers[1].pairing.baseUrl), rig.routesAsked)
        assertEquals(UpdateState.Confirming(101, shown = false), rig.state)
        assertArrayEquals(bytes, rig.apk.readBytes())
    }

    @Test
    fun rule1_theUrlIsTheRoutesBaseFollowedByTheApkPath() {
        val a = rig.server()
        rig.serve(a)
        rig.servers = listOf(rig.pair("a", a))
        rig.routeBaseFor = { base -> base.trimEnd('/') + "/relay/xyz/" }

        rig.onMain { start(rig.offer(server = "a")) }
        rig.settle()

        assertEquals("/relay/xyz" + UpdatePolicy.APK_PATH, a.takeRequest().path)
    }

    @Test
    fun rule1_theOffersOwnUrlIsNeverContacted() {
        val a = rig.server()
        val evil = rig.server()
        evil.enqueue(MockResponse().setBody("evil"))
        rig.serve(a)
        rig.servers = listOf(rig.pair("a", a))

        rig.onMain { start(rig.offer(server = "a", url = evil.url("/download/android/Hypernova.apk").toString())) }
        rig.settle()

        assertEquals(0, evil.requestCount)
        assertEquals(1, a.requestCount)
        assertEquals(UpdateState.Confirming(101, shown = false), rig.state)
    }

    @Test
    fun rule1_anHttpOfferUrlIsNeverContactedEither() {
        val a = rig.server()
        val evil = rig.server()
        rig.serve(a)
        rig.servers = listOf(rig.pair("a", a))
        val httpUrl = "http://127.0.0.1:${evil.port}/evil.apk"

        rig.onMain { start(rig.offer(server = null, url = httpUrl)) }
        rig.settle()

        assertEquals(0, evil.requestCount)
        assertEquals(1, a.requestCount)
        assertTrue(rig.calls.all { it.request().url.port == a.port })
    }

    @Test
    fun rule1_anUnknownServerIdFallsBackToTheServerOnScreen() {
        val a = rig.server()
        val b = rig.server()
        rig.serve(b)
        rig.servers = listOf(rig.pair("a", a), rig.pair("b", b))
        rig.useFirstAsOnScreen = false
        rig.onScreenOverride = rig.servers[1].pairing

        rig.onMain { start(rig.offer(server = "gone")) }
        rig.settle()

        assertEquals(0, a.requestCount)
        assertEquals(1, b.requestCount)
        assertEquals(UpdateState.Confirming(101, shown = false), rig.state)
    }

    @Test
    fun rule1_noServerIdUsesTheServerOnScreen() {
        val a = rig.server()
        rig.serve(a)
        rig.servers = listOf(rig.pair("a", a))

        rig.onMain { start(rig.offer(server = null)) }
        rig.settle()

        assertEquals(1, a.requestCount)
    }

    @Test
    fun rule1_noPairingFailsAsNetworkWithNoRequest() {
        val evil = rig.server()
        rig.servers = emptyList()

        rig.onMain { start(rig.offer(server = "a", url = evil.url("/x.apk").toString())) }
        rig.settle()

        failedWith(UpdateFailure.Network)
        assertEquals(0, evil.requestCount)
        assertTrue(rig.calls.isEmpty())
        assertTrue(rig.routesAsked.isEmpty())
    }

    // ---- Rule 2: no credential of the app's own ----

    @Test
    fun rule2_theDownloadIsAPlainGetWithNoAuthorizationAndNoCookie() {
        val a = rig.server()
        rig.serve(a)
        rig.servers = listOf(rig.pair("a", a, token = "TOKEN-123"))
        rig.clientFor = { OkHttpClient() } // no interceptor at all: only what this library adds

        rig.onMain { start(rig.offer(server = "a")) }
        rig.settle()

        val req = a.takeRequest()
        assertEquals("GET", req.method)
        assertNull(req.getHeader("Authorization"))
        assertNull(req.getHeader("Cookie"))
        assertEquals(0L, req.bodySize)
        for ((name, value) in req.headers) {
            assertFalse("header $name carries the token", value.contains("TOKEN-123"))
        }
        assertFalse(req.requestUrl.toString().contains("TOKEN-123"))
    }

    // ---- Rule 3: only a whole file is ever checked ----

    @Test
    fun rule3_aBodyShorterThanItsContentLengthFailsAsNetworkAndLeavesNothing() {
        val a = rig.server()
        a.enqueue(
            MockResponse().setBody(bodyOf(apkBytes(1000))).setHeader("Content-Length", "5000")
                .setSocketPolicy(SocketPolicy.DISCONNECT_AT_END),
        )
        rig.servers = listOf(rig.pair("a", a))

        rig.onMain { start(rig.offer()) }
        rig.settle()

        failedWith(UpdateFailure.Network)
        assertNothingKept()
        assertTrue(rig.archivesRead.isEmpty())
        assertTrue(rig.installer.specs.isEmpty())
    }

    @Test
    fun rule3_anUnknownSizeIsAcceptedAsWhateverArrived() {
        val a = rig.server()
        val bytes = apkBytes(70_000)
        a.enqueue(MockResponse().setChunkedBody(bodyOf(bytes), 1000))
        rig.servers = listOf(rig.pair("a", a))

        rig.onMain { start(rig.offer()) }
        rig.settle()

        assertEquals(UpdateState.Confirming(101, shown = false), rig.state)
        assertArrayEquals(bytes, rig.apk.readBytes())
        assertArrayEquals(bytes, rig.archivesRead.single())
    }

    @Test
    fun rule3_aCancelledDownloadStopsItsCallAndLeavesNothing() {
        val a = rig.server()
        a.enqueue(MockResponse().setBody(bodyOf(apkBytes(2_000_000))).throttleBody(16 * 1024, 50, TimeUnit.MILLISECONDS))
        rig.servers = listOf(rig.pair("a", a))

        rig.onMain { start(rig.offer()) }
        rig.awaitState("some bytes") { it is UpdateState.Downloading && it.read > 0 }
        val before = rig.onMain { cleanUp(); rig.events.size }
        rig.settle()

        assertTrue(rig.calls.single().isCanceled())
        assertFalse(rig.updateDir.exists())
        Thread.sleep(200)
        val ended = rig.events.subList(before - 2, rig.events.size).toList()
        assertEquals(
            "cleanUp's own events, and none after",
            listOf(UpdateFlow.Event.Failed(UpdateFailure.Network), UpdateFlow.Event.Dismiss),
            ended,
        )
        assertEquals(UpdateState.Idle, rig.state)
        assertFalse(rig.events.any { it == UpdateFlow.Event.Downloaded })
        assertTrue(rig.archivesRead.isEmpty())
    }

    // ---- The download's table ----

    @Test
    fun download_404IsMissingAndNothingKept() {
        val a = rig.server()
        a.enqueue(MockResponse().setResponseCode(404).setBody("not here"))
        rig.servers = listOf(rig.pair("a", a))

        rig.onMain { start(rig.offer()) }
        rig.settle()

        failedWith(UpdateFailure.Missing)
        assertNothingKept()
    }

    @Test
    fun download_otherNon2xxIsNetworkAndNothingKept() {
        for (code in listOf(500, 403, 302, 401)) {
            val a = rig.server()
            a.enqueue(MockResponse().setResponseCode(code).setBody("no"))
            rig.servers = listOf(rig.pair("a", a))
            rig.onMain { dismiss() }
            rig.settle()

            rig.onMain { start(rig.offer()) }
            rig.settle()

            assertEquals("for $code", UpdateFailure.Network, (rig.state as UpdateState.Failed).failure)
            assertNothingKept()
        }
    }

    @Test
    fun download_a2xxWithNoBodyIsNetwork() {
        val a = rig.server()
        a.enqueue(MockResponse().setResponseCode(204))
        a.enqueue(MockResponse().setResponseCode(200).setBody(""))
        rig.servers = listOf(rig.pair("a", a))

        rig.onMain { start(rig.offer()) }
        rig.settle()
        failedWith(UpdateFailure.Network)
        assertNothingKept()

        rig.onMain { start(rig.offer()) }
        rig.settle()
        failedWith(UpdateFailure.Network)
        assertNothingKept()
        assertTrue(rig.archivesRead.isEmpty())
    }

    @Test
    fun download_progressWithAKnownSizeFollowsProgressWorthShowingOnMain() {
        val size = 1_000_000
        val a = rig.server()
        a.enqueue(MockResponse().setBody(bodyOf(apkBytes(size))))
        rig.servers = listOf(rig.pair("a", a))

        rig.onMain { start(rig.offer()) }
        rig.settle()

        val steps = rig.events.filterIsInstance<UpdateFlow.Event.Progress>()
        assertTrue(steps.size in 2..101)
        var last = 0L
        for (p in steps) {
            assertEquals(size.toLong(), p.total)
            assertTrue("step $p after $last", UpdatePolicy.progressWorthShowing(last, p.read, p.total))
            last = p.read
        }
        assertEquals(size.toLong(), steps.last().read)
        assertTrue(rig.eventThreads.all { it.startsWith(SelfUpdateRigTest.MAIN_THREAD) })
        val order = rig.events.map { it::class.simpleName }
        assertEquals(listOf("Start"), order.take(1))
        assertEquals(listOf("Downloaded", "Checked"), order.filter { it != "Progress" }.drop(1))
    }

    @Test
    fun download_progressWithAnUnknownSizeComesEvery256KiB() {
        val size = 1_100_000
        val a = rig.server()
        a.enqueue(MockResponse().setChunkedBody(bodyOf(apkBytes(size)), 8192))
        rig.servers = listOf(rig.pair("a", a))

        rig.onMain { start(rig.offer()) }
        rig.settle()

        val steps = rig.events.filterIsInstance<UpdateFlow.Event.Progress>()
        assertEquals(4, steps.size) // 256K, 512K, 768K, 1024K
        var last = 0L
        for (p in steps) {
            assertEquals(-1L, p.total)
            assertTrue(UpdatePolicy.progressWorthShowing(last, p.read, -1))
            last = p.read
        }
        assertEquals(UpdateState.Confirming(101, shown = false), rig.state)
    }

    @Test
    fun download_theFileThatCantBePutUnderTheApksNameIsStorage() {
        val a = rig.server()
        rig.serve(a)
        rig.servers = listOf(rig.pair("a", a))
        // A non-empty folder where the APK goes: nothing can be renamed onto it.
        File(rig.apk, "blocker").apply { parentFile.mkdirs(); writeText("x") }

        rig.onMain { start(rig.offer()) }
        rig.settle()

        failedWith(UpdateFailure.Storage)
        assertFalse(rig.apk.isFile)
        assertEquals(listOf("Hypernova.apk"), rig.filesInUpdateDir())
        assertTrue(rig.archivesRead.isEmpty())
    }

    private fun failingWith(error: IOException) {
        val a = rig.server()
        rig.serve(a)
        rig.servers = listOf(rig.pair("a", a))
        rig.clientFor = { base ->
            rig.routeClient(base, OkHttpClient.Builder().addNetworkInterceptor { throw error })
        }
    }

    @Test
    fun download_anEnospcErrorIsStorage() {
        failingWith(IOException("write failed: ENOSPC (No space left on device)"))
        rig.onMain { start(rig.offer()) }
        rig.settle()
        failedWith(UpdateFailure.Storage)
        assertNothingKept()
    }

    @Test
    fun download_noSpaceInAnyCaseIsStorage() {
        failingWith(IOException("NO SPACE on volume"))
        rig.onMain { start(rig.offer()) }
        rig.settle()
        failedWith(UpdateFailure.Storage)
        assertNothingKept()
    }

    @Test
    fun download_anyOtherIoErrorIsNetwork() {
        failingWith(IOException("connection reset"))
        rig.onMain { start(rig.offer()) }
        rig.settle()
        failedWith(UpdateFailure.Network)
        assertNothingKept()
    }

    @Test
    fun download_aLostConnectionIsNetwork() {
        val a = rig.server()
        repeat(3) { a.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)) }
        rig.servers = listOf(rig.pair("a", a))
        rig.onMain { start(rig.offer()) }
        rig.settle()
        failedWith(UpdateFailure.Network)
        assertNothingKept()
    }

    /**
     * A server that sends part of the body and then stops for good. The route's `uploads` keeps its own 2-minute read
     * timeout whatever the route's `client` says, so the test sets a whole-call timeout on `client`, which `uploads`
     * (made with `client.newBuilder()`) keeps.
     */
    @Test
    fun download_aStalledDownloadTimesOutAsNetwork() {
        val stalled = StalledServer(declared = 100_000, sent = 3_000)
        try {
            rig.servers = listOf(Server("a", Pairing(stalled.baseUrl, "t", "Mac a", null, null)))
            val plain = rig.paired
            rig.clientFor = { base -> rig.routeClient(base, OkHttpClient.Builder().callTimeout(800, TimeUnit.MILLISECONDS)) }
            val t0 = System.nanoTime()
            rig.onMain { start(rig.offer()) }
            stalled.awaitServed()
            rig.settle()
            val ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
            assertTrue("ended by the call's own timeout ($ms ms)", ms < 15_000)
            failedWith(UpdateFailure.Network)
            assertNothingKept()
            assertEquals(1, rig.calls.size)
            assertEquals(1, stalled.connections)
            // The client used is the route's uploads: its read timeout is the host's 2 minutes, not the client's.
            val route = plain.route(stalled.baseUrl)
            assertEquals(120_000, route.uploads.readTimeoutMillis)
            assertEquals(800, route.uploads.callTimeoutMillis)
        } finally {
            stalled.close()
        }
    }

    /** One connection on 127.0.0.1: answers 200 with [declared] bytes said, sends [sent] of them, then nothing until closed. */
    private class StalledServer(declared: Int, sent: Int) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val served = CountDownLatch(1)
        private val open = Collections.synchronizedList(mutableListOf<Socket>())
        @Volatile var connections = 0
        val baseUrl = "http://127.0.0.1:${socket.localPort}/"

        private val thread = Thread {
            try {
                while (true) {
                    val s = socket.accept()
                    open += s
                    connections++
                    val input = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    while (true) {
                        val line = input.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = s.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: $declared\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                    out.write(apkBytes(sent))
                    out.flush()
                    served.countDown()
                }
            } catch (_: IOException) {
                // Closed.
            }
        }.apply { isDaemon = true; start() }

        fun awaitServed() = assertTrue("the download reached the server", served.await(10, TimeUnit.SECONDS))

        override fun close() {
            runCatching { socket.close() }
            open.forEach { runCatching { it.close() } }
            thread.join(5_000)
        }
    }

    @Test
    fun download_aTlsRefusalIsNetwork_andTheRoutesTrustIsWhatIsUsed() {
        val a = rig.server()
        val cert = HeldCertificate.Builder().addSubjectAlternativeName(a.hostName).build()
        val serverCerts = HandshakeCertificates.Builder().heldCertificate(cert).build()
        a.useHttps(serverCerts.sslSocketFactory(), false)
        a.enqueue(MockResponse().setBody(bodyOf(apkBytes(3000))))
        a.enqueue(MockResponse().setBody(bodyOf(apkBytes(3000))))
        rig.servers = listOf(rig.pair("a", a))
        assertTrue(rig.servers[0].pairing.baseUrl.startsWith("https://"))

        // A route whose client doesn't trust the server's certificate: refused.
        rig.clientFor = { base -> rig.routeClient(base) }
        rig.onMain { start(rig.offer()) }
        rig.settle()
        failedWith(UpdateFailure.Network)
        assertNothingKept()

        // The route's client pinned to the server's certificate: fetched.
        val trusting = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        rig.clientFor = { base ->
            rig.routeClient(base, OkHttpClient.Builder().sslSocketFactory(trusting.sslSocketFactory(), trusting.trustManager))
        }
        rig.onMain { start(rig.offer()) }
        rig.settle()
        assertEquals(UpdateState.Confirming(101, shown = false), rig.state)
    }

    @Test
    fun download_theWholeFileIsDownloadedThenChecked() {
        val bytes = apkBytes(9000)
        rig.downloadToConfirming(bytes = bytes)
        val kinds = rig.events.filter { it !is UpdateFlow.Event.Progress }
        assertEquals(
            listOf(
                UpdateFlow.Event.Start(101, true),
                UpdateFlow.Event.Downloaded,
                UpdateFlow.Event.Checked(ArchiveVerdict.Ok),
            ),
            kinds,
        )
        assertArrayEquals(bytes, rig.archivesRead.single())
        assertEquals(listOf("Hypernova.apk"), rig.filesInUpdateDir())
    }
}
