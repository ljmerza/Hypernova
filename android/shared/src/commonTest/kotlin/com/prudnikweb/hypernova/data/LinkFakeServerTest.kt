package com.prudnikweb.hypernova.data

import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

/**
 * The fake server tells the link's requests (OkHttp's) from another program's: a stranger is answered 404 and
 * leaves the server's counts and state as they were.
 */
class LinkFakeServerTest : LinkHarness() {

    /**
     * Plays the other program: one request on a plain socket to 127.0.0.1, its own connection, and the start of
     * the answer read back, so the server has handled it by the time this returns. Gives the answer's status.
     */
    private fun stranger(
        s: LinkFakeServer,
        method: String = "GET",
        path: String = "/",
        host: String = "127.0.0.1",
        userAgent: String? = "Go-http-client/1.1",
        body: String? = null,
    ): Int {
        Socket().use { sock ->
            sock.soTimeout = 10_000
            sock.connect(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), s.port), 5_000)
            val bytes = body?.toByteArray(Charsets.UTF_8)
            val head = buildString {
                append("$method $path HTTP/1.1\r\n")
                append("Host: $host:${s.port}\r\n")
                if (userAgent != null) append("User-Agent: $userAgent\r\n")
                append("Connection: close\r\n")
                append("Accept-Encoding: gzip\r\n")
                if (bytes != null) {
                    append("Content-Type: application/json\r\n")
                    append("Content-Length: ${bytes.size}\r\n")
                }
                append("\r\n")
            }
            val out = sock.getOutputStream()
            out.write(head.toByteArray(Charsets.US_ASCII))
            if (bytes != null) out.write(bytes)
            out.flush()
            val status = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.US_ASCII)).readLine()
                ?: throw AssertionError("no answer to $method $path")
            assertTrue("a status line: $status", status.startsWith("HTTP/1.1 "))
            return status.split(' ')[1].toInt()
        }
    }

    /** The two requests the other program on the test computer sends. */
    private fun theTwoKnocks(s: LinkFakeServer) {
        assertEquals(404, stranger(s, host = "127.0.0.1"))
        assertEquals(404, stranger(s, host = "localhost"))
    }

    /**
     * The real other program runs while these tests do and may add its own two `GET /` to [LinkFakeServer.strangers]
     * at any moment. So a test's own `GET /` knocks are checked as "at least two more, all `GET /`", and its other
     * requests with every `GET /` left out. [LinkFakeServer.strangers] only ever grows, so what was gained since
     * [before] is everything from that index on.
     */
    private fun gained(s: LinkFakeServer, before: Int = 0): List<String> = s.strangers.toList().drop(before)

    private fun withoutKnocks(entries: List<String>): List<String> = entries.filter { it != "GET /" }

    /** [strangers][LinkFakeServer.strangers] gained at least the two knocks a test wrote, and nothing but `GET /`. */
    private fun assertGainedTheTwoKnocks(s: LinkFakeServer, before: Int) {
        val got = gained(s, before)
        assertTrue("at least the two knocks written: $got", got.size >= 2)
        assertEquals("only GET / gained: $got", emptyList<String>(), withoutKnocks(got))
    }

    @Test
    fun theOtherProgramsTwoRequests_are404_andNotCounted() {
        val s = server()
        val before = s.strangers.size
        theTwoKnocks(s)
        assertEquals(0, s.total)
        assertEquals(emptyList<String>(), s.paths.toList())
        assertEquals(0, s.count("/"))
        assertEquals(emptyList<Pair<String, Any?>>(), s.clientCerts.toList())
        assertGainedTheTwoKnocks(s, before)
    }

    @Test
    fun aStrangerAskingForTheServersOwnPaths_is404_andChangesNothing() {
        val s = server()
        val hooks = AtomicInteger()
        s.health = { hooks.incrementAndGet(); LinkFakeServer.json(LinkFakeServer.healthJson()) }
        s.snapshot = { hooks.incrementAndGet(); LinkFakeServer.json(LinkFakeServer.snapshotJson()) }
        s.cert = { hooks.incrementAndGet(); s.issue(it) }
        s.deviceKey = { platform.deviceKeys.ensure().first }
        s.deviceId = { "device-1" }
        val before = s.strangers.size

        assertEquals(404, stranger(s, path = "/api/health"))
        assertEquals(404, stranger(s, path = "/api/overview?since=1"))
        assertEquals(404, stranger(s, method = "POST", path = "/api/phones/certificate", body = "{\"certRequest\":\"abc\"}"))

        assertEquals(0, hooks.get())
        assertEquals(0, s.total)
        assertEquals(0, s.count("/api/health"))
        assertEquals(0, s.count("/api/overview"))
        assertEquals(0, s.certCount())
        assertEquals(emptyList<Any>(), s.issued.toList())
        assertEquals(0, s.csrMissing.get())
        assertEquals(emptyList<Any>(), s.clientCerts.toList())
        assertEquals(emptyList<Any>(), s.sockets.toList())
        assertEquals(
            listOf("GET /api/health", "GET /api/overview", "POST /api/phones/certificate"),
            withoutKnocks(gained(s, before)),
        )
    }

    @Test
    fun aRequestWithNoUserAgent_isAStrangerToo() {
        val s = server()
        val before = s.strangers.size
        assertEquals(404, stranger(s, path = "/api/health", userAgent = null))
        assertEquals(0, s.total)
        assertEquals(listOf("GET /api/health"), withoutKnocks(gained(s, before)))
    }

    @Test
    fun anOkHttpRequestForSlash_isCounted_soAStrayRequestFromTheAppStillShows() {
        val s = server()
        val before = s.strangers.size
        Http.plain.newCall(Request.Builder().url("${s.base}/").build()).execute().use { assertEquals(404, it.code) }
        assertEquals(1, s.total)
        assertEquals(listOf("GET /"), s.paths.toList())
        assertEquals(1, s.count("/"))
        assertEquals(emptyList<String>(), withoutKnocks(gained(s, before)))
    }

    @Test
    fun theTwoRequestsArrivingAfterAnUnpairing_leaveTheCountAsItWas() {
        val s = server()
        s.snapshot = { s.refuse(401) }
        val l = link(pairing(s.base))
        l.start()
        pump("unpaired") { l.link.condition == ReachState.Unenrolled }
        pump("every request started before the 401") { s.total == 3 }
        val before = s.strangers.size
        theTwoKnocks(s)
        settle(200)
        assertEquals("requests: ${s.paths}", 3, s.total)
        assertEquals(listOf("GET /api/health", "GET /api/health", "GET /api/overview"), s.paths.toList())
        assertGainedTheTwoKnocks(s, before)
        assertEquals(Reach(ReachState.Unenrolled, Issue.Unenrolled), l.link)
    }
}
