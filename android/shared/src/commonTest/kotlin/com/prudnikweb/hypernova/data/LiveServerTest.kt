package com.prudnikweb.hypernova.data

import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

/** Change 3: the fake server counts only the hub's (OkHttp's) requests; another program's are set aside. */
class LiveServerTest {
    private val rig = LiveRig()
    private val server get() = rig.server

    @After
    fun tearDown() = rig.close()

    /**
     * Plays the other program: one request on a connection of its own to 127.0.0.1, then reads the answer's
     * status line, so the server has handled it before the test goes on. Returns the status code.
     */
    private fun stranger(path: String, host: String = "127.0.0.1", userAgent: String? = "Go-http-client/1.1"): Int =
        Socket(InetAddress.getByName("127.0.0.1"), server.port).use { s ->
            s.soTimeout = 10_000
            val head = buildString {
                append("GET $path HTTP/1.1\r\n")
                append("Host: $host:${server.port}\r\n")
                if (userAgent != null) append("User-Agent: $userAgent\r\n")
                append("Connection: close\r\n")
                append("Accept-Encoding: gzip\r\n")
                append("\r\n")
            }
            s.getOutputStream().apply { write(head.toByteArray(Charsets.US_ASCII)); flush() }
            val input = s.getInputStream()
            val line = StringBuilder()
            while (true) {
                val c = input.read()
                if (c == -1 || c == '\n'.code) break
                line.append(c.toChar())
            }
            // "HTTP/1.1 404 Client Error"
            line.toString().trim().split(' ')[1].toInt()
        }

    /**
     * The two `GET /` the other program sends soon after a port starts listening. The real program may knock
     * on the same port while a test runs, with requests just like these, so `strangers` is checked to have
     * grown by at least these two and to hold nothing but `GET /`.
     */
    private fun theTwoKnocks() {
        val before = server.strangers.size
        assertEquals(404, stranger("/", host = "127.0.0.1"))
        assertEquals(404, stranger("/", host = "localhost"))
        assertTrue("both knocks are set aside", server.strangers.size >= before + 2)
        assertTrue(server.strangers.all { it.method == "GET" && it.path == "/" })
    }

    @Test
    fun bothKnocksOnAFreshServerAreAnswered404AndSetAside() {
        theTwoKnocks()
        assertTrue("the list of requests stays empty", server.requests.isEmpty())
        assertTrue(server.strangers.size >= 2)
    }

    @Test
    fun theServersOwnPathsAndASetAnswerAre404ForAStranger() {
        val used = AtomicInteger()
        server.reply("GET", "/api/chats") { used.incrementAndGet(); server.json(200, "{}") }
        assertEquals(404, stranger("/api/health"))
        assertEquals(404, stranger("/api/overview"))
        assertEquals(404, stranger("/api/chats"))
        assertTrue(server.requests.isEmpty())
        assertEquals(0, used.get())
        // The real other program only ever asks for `/`, so these three are this test's own, in order.
        assertEquals(listOf("/api/health", "/api/overview", "/api/chats"), server.strangers.map { it.path }.filter { it != "/" })
        assertEquals(0, server.opened.get())
    }

    @Test
    fun aRequestWithNoUserAgentIsAStrangerToo() {
        assertEquals(404, stranger("/api/health", userAgent = null))
        assertTrue(server.requests.isEmpty())
        assertEquals(listOf("/api/health"), server.strangers.map { it.path }.filter { it != "/" })
    }

    @Test
    fun netClientIsCountedSoAStrayRequestFromTheAppStillShows() {
        Http.plain.newCall(Request.Builder().url("${server.baseUrl}/").build()).execute().use { assertEquals(200, it.code) }
        assertEquals(listOf("GET /"), server.requests.map { "${it.method} ${it.path}" })
        // `strangers` can't be required empty: the real other program may knock meanwhile with its own `GET /`.
        // That the app's request is in the list of requests above is what shows it wasn't set aside.
    }

    @Test
    fun aHubMadeButNotStartedStillAsksNothingWhenStrangersKnock() {
        rig.make()
        theTwoKnocks()
        rig.idle(200)
        assertTrue("nothing is asked before start()", server.requests.isEmpty())
    }

    @Test
    fun knocksAfterUnpairingDoNotChangeTheCount() {
        server.reply("GET", "/api/overview", 401, LiveJson.refusal("not_signed", "this device was removed"))
        val hub = rig.make()
        hub.start()
        rig.pump("unpaired") { hub.reach.condition == ReachState.Unenrolled }
        val before = server.requests.size
        theTwoKnocks()
        rig.idle(200)
        assertEquals("nothing is requested after unpairing", before, server.requests.size)
        assertEquals(0, server.opened.get())
    }
}
