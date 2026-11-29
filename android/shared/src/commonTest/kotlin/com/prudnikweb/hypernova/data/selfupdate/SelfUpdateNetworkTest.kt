package com.prudnikweb.hypernova.data.selfupdate

import com.prudnikweb.hypernova.data.Server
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
import com.prudnikweb.hypernova.data.PackageCheck
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.UpgradeTrouble
import com.prudnikweb.hypernova.data.UpgradeSteps
import com.prudnikweb.hypernova.data.UpgradeRules
import com.prudnikweb.hypernova.data.UpgradeState

/** Rules 1 to 3 and the download's table: what is fetched, from where, how, and what is kept. */
class SelfUpdateNetworkTest {
    private val rig = SelfUpdateRigTest()

    @After
    fun tearDown() = rig.close()

    private fun failedWith(failure: UpgradeTrouble): UpgradeState.Broke {
        val s = rig.state
        assertTrue("expected Failed($failure), was $s", s is UpgradeState.Broke)
        assertEquals(failure, (s as UpgradeState.Broke).trouble)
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
        assertEquals(UpgradeRules.DOWNLOAD_FILE, req.path)
        // Only the route's own client stamps this header: the request went through that client.
        assertEquals(rig.servers[1].pairing.address, req.getHeader("X-Route-Client"))
        assertEquals(listOf(rig.servers[1].pairing.address), rig.routesAsked)
        assertEquals(UpgradeState.AskingOwner(101, onScreen = false), rig.state)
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

        assertEquals("/relay/xyz" + UpgradeRules.DOWNLOAD_FILE, a.takeRequest().path)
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
        assertEquals(UpgradeState.AskingOwner(101, onScreen = false), rig.state)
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
        assertEquals(UpgradeState.AskingOwner(101, onScreen = false), rig.state)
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

        failedWith(UpgradeTrouble.Offline)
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

        failedWith(UpgradeTrouble.Offline)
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

        assertEquals(UpgradeState.AskingOwner(101, onScreen = false), rig.state)
        assertArrayEquals(bytes, rig.apk.readBytes())
        assertArrayEquals(bytes, rig.archivesRead.single())
    }

    @Test
    fun rule3_aCancelledDownloadStopsItsCallAndLeavesNothing() {
        val a = rig.server()
        a.enqueue(MockResponse().setBody(bodyOf(apkBytes(2_000_000))).throttleBody(16 * 1024, 50, TimeUnit.MILLISECONDS))
        rig.servers = listOf(rig.pair("a", a))

        rig.onMain { start(rig.offer()) }
        rig.awaitState("some bytes") { it is UpgradeState.Fetching && it.got > 0 }
        val before = rig.onMain { cleanUp(); rig.events.size }
        rig.settle()

        assertTrue(rig.calls.single().isCanceled())
        assertFalse(rig.updateDir.exists())
        Thread.sleep(200)
        val ended = rig.events.subList(before - 2, rig.events.size).toList()
        assertEquals(
            "cleanUp's own events, and none after",
            listOf(UpgradeSteps.Signal.Broke(UpgradeTrouble.Offline), UpgradeSteps.Signal.Wave),
            ended,
        )
        assertEquals(UpgradeState.Quiet, rig.state)
        assertFalse(rig.events.any { it == UpgradeSteps.Signal.Fetched })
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

        failedWith(UpgradeTrouble.Absent)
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

            assertEquals("for $code", UpgradeTrouble.Offline, (rig.state as UpgradeState.Broke).trouble)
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
        failedWith(UpgradeTrouble.Offline)
        assertNothingKept()

        rig.onMain { start(rig.offer()) }
        rig.settle()
        failedWith(UpgradeTrouble.Offline)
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

        val steps = rig.events.filterIsInstance<UpgradeSteps.Signal.Advance>()
        assertTrue(steps.size in 2..101)
        var last = 0L
        for (p in steps) {
            assertEquals(size.toLong(), p.count)
            assertTrue("step $p after $last", UpgradeRules.worthRedraw(last, p.got, p.count))
            last = p.got
        }
        assertEquals(size.toLong(), steps.last().got)
        assertTrue(rig.eventThreads.all { it.startsWith(SelfUpdateRigTest.MAIN_THREAD) })
        val order = rig.events.map { it::class.simpleName }
        assertEquals(listOf("Begin"), order.take(1))
        assertEquals(listOf("Fetched", "Vetted"), order.filter { it != "Advance" }.drop(1))
    }

    @Test
    fun download_progressWithAnUnknownSizeComesEvery256KiB() {
        val size = 1_100_000
        val a = rig.server()
        a.enqueue(MockResponse().setChunkedBody(bodyOf(apkBytes(size)), 8192))
        rig.servers = listOf(rig.pair("a", a))

        rig.onMain { start(rig.offer()) }
        rig.settle()

        val steps = rig.events.filterIsInstance<UpgradeSteps.Signal.Advance>()
        assertEquals(4, steps.size) // 256K, 512K, 768K, 1024K
        var last = 0L
        for (p in steps) {
            assertEquals(-1L, p.count)
            assertTrue(UpgradeRules.worthRedraw(last, p.got, -1))
            last = p.got
        }
        assertEquals(UpgradeState.AskingOwner(101, onScreen = false), rig.state)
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

        failedWith(UpgradeTrouble.NoRoom)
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
        failedWith(UpgradeTrouble.NoRoom)
        assertNothingKept()
    }

    @Test
    fun download_noSpaceInAnyCaseIsStorage() {
        failingWith(IOException("NO SPACE on volume"))
        rig.onMain { start(rig.offer()) }
        rig.settle()
        failedWith(UpgradeTrouble.NoRoom)
        assertNothingKept()
    }

    @Test
    fun download_anyOtherIoErrorIsNetwork() {
        failingWith(IOException("connection reset"))
        rig.onMain { start(rig.offer()) }
        rig.settle()
        failedWith(UpgradeTrouble.Offline)
        assertNothingKept()
    }

    @Test
    fun download_aLostConnectionIsNetwork() {
        val a = rig.server()
        repeat(3) { a.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)) }
        rig.servers = listOf(rig.pair("a", a))
        rig.onMain { start(rig.offer()) }
        rig.settle()
        failedWith(UpgradeTrouble.Offline)
        assertNothingKept()
    }

    /**
     * A server that sends part of the body and then stops for good. The route's `transfers` keeps its own 2-minute read
     * timeout whatever the route's `http` says, so the test sets a whole-call timeout on `http`, which `transfers`
     * (made with `http.newBuilder()`) keeps.
     */
    @Test
    fun download_aStalledDownloadTimesOutAsNetwork() {
        val stalled = StalledServer(declared = 100_000, sent = 3_000)
        try {
            rig.servers = listOf(Server("a", Enrolment(stalled.baseUrl, "t", "Mac a", null, null)))
            val plain = rig.paired
            rig.clientFor = { base -> rig.routeClient(base, OkHttpClient.Builder().callTimeout(800, TimeUnit.MILLISECONDS)) }
            val t0 = System.nanoTime()
            rig.onMain { start(rig.offer()) }
            stalled.awaitServed()
            rig.settle()
            val ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
            assertTrue("ended by the call's own timeout ($ms ms)", ms < 15_000)
            failedWith(UpgradeTrouble.Offline)
            assertNothingKept()
            assertEquals(1, rig.calls.size)
            assertEquals(1, stalled.connections)
            // The client used is the route's transfers: its read timeout is the host's 2 minutes, not the client's.
            val route = plain.route(stalled.baseUrl)
            assertEquals(120_000, route.transfers.readTimeoutMillis)
            assertEquals(800, route.transfers.callTimeoutMillis)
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
        assertTrue(rig.servers[0].pairing.address.startsWith("https://"))

        // A route whose client doesn't trust the server's certificate: refused.
        rig.clientFor = { base -> rig.routeClient(base) }
        rig.onMain { start(rig.offer()) }
        rig.settle()
        failedWith(UpgradeTrouble.Offline)
        assertNothingKept()

        // The route's client pinned to the server's certificate: fetched.
        val trusting = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        rig.clientFor = { base ->
            rig.routeClient(base, OkHttpClient.Builder().sslSocketFactory(trusting.sslSocketFactory(), trusting.trustManager))
        }
        rig.onMain { start(rig.offer()) }
        rig.settle()
        assertEquals(UpgradeState.AskingOwner(101, onScreen = false), rig.state)
    }

    @Test
    fun download_theWholeFileIsDownloadedThenChecked() {
        val bytes = apkBytes(9000)
        rig.downloadToConfirming(bytes = bytes)
        val kinds = rig.events.filter { it !is UpgradeSteps.Signal.Advance }
        assertEquals(
            listOf(
                UpgradeSteps.Signal.Begin(101, true),
                UpgradeSteps.Signal.Fetched,
                UpgradeSteps.Signal.Vetted(PackageCheck.Fine),
            ),
            kinds,
        )
        assertArrayEquals(bytes, rig.archivesRead.single())
        assertEquals(listOf("Hypernova.apk"), rig.filesInUpdateDir())
    }
}
