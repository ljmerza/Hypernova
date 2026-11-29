package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

class RouteChoicePolicyTest {

    // ---- numbers ----

    @Test
    fun constants() {
        assertEquals(30 * 60_000L, LaneRules.RETEST_MAX_MS)
        assertEquals(300, LaneRules.MOST_ADDRESSES)
        assertEquals(120_000L, LaneRules.RETEST_MS)
        assertEquals(4_000L, LaneRules.PING_TIMEOUT_MS)
        assertEquals(8_000L, LaneRules.LANE_PING_MS)
        assertEquals(8_000L, LaneRules.BROKE_RETEST_MS)
        assertEquals(30_000L, LaneRules.BEAT_MS)
        assertEquals(30_000L, LaneRules.NEAR_RETEST_MS)
        assertEquals(3_000L, LaneRules.RECENT_MS)
        assertEquals(128, LaneRules.AT_ONCE)
        assertEquals(1_500L, LaneRules.SWEEP_DIAL_MS)
        assertEquals(47323, LocalNetFacts.USUAL_PORT)
        assertEquals(300_000L, LaneChooser.HEALTH_BUCKET_MS)
    }

    @Test
    fun brokeRetestMs() {
        assertEquals(8_000L, LaneRules.brokeRetestMs(0))
        assertEquals(16_000L, LaneRules.brokeRetestMs(1))
        assertEquals(32_000L, LaneRules.brokeRetestMs(2))
        assertEquals(64_000L, LaneRules.brokeRetestMs(3))
        assertEquals(120_000L, LaneRules.brokeRetestMs(4))
        assertEquals(120_000L, LaneRules.brokeRetestMs(8))
        assertEquals(120_000L, LaneRules.brokeRetestMs(1000))
        assertEquals(120_000L, LaneRules.brokeRetestMs(Int.MAX_VALUE))
        assertEquals(8_000L, LaneRules.brokeRetestMs(-5))
    }

    @Test
    fun nearRetestMs() {
        assertEquals(30_000L, LaneRules.nearRetestMs(0))
        assertEquals(60_000L, LaneRules.nearRetestMs(1))
        assertEquals(120_000L, LaneRules.nearRetestMs(2))
        assertEquals(120_000L, LaneRules.nearRetestMs(3))
        assertEquals(120_000L, LaneRules.nearRetestMs(100))
        assertEquals(30_000L, LaneRules.nearRetestMs(-1))
    }

    @Test
    fun retestDelayMs() {
        val m = 60_000L
        assertEquals(listOf(2 * m, 4 * m, 8 * m, 16 * m, 30 * m, 30 * m, 30 * m), (0..6).map { LaneRules.retestDelayMs(it) })
        assertEquals(2 * m, LaneRules.retestDelayMs(-3))
        assertEquals(30 * m, LaneRules.retestDelayMs(Int.MAX_VALUE))
        assertEquals(2 * m, LaneRules.retestDelayMs(Int.MIN_VALUE))
    }

    @Test
    fun worthPing() {
        assertTrue(LaneRules.worthPing(Carrier.Wireless, false))
        assertTrue(LaneRules.worthPing(Carrier.Cellular, false))
        assertTrue(LaneRules.worthPing(Carrier.Offline, true))
        assertTrue(LaneRules.worthPing(Carrier.Wireless, true))
        assertFalse(LaneRules.worthPing(Carrier.Offline, false))
    }

    // ---- sharesSubnet ----

    @Test
    fun sameSubnetExamples() {
        assertTrue(LaneRules.sharesSubnet(listOf("192.168.0.207" to 24), listOf("192.168.0.149")))
        assertFalse(LaneRules.sharesSubnet(listOf("192.168.0.207" to 24), listOf("192.168.1.149")))
        assertTrue(LaneRules.sharesSubnet(listOf("10.1.2.3" to 16), listOf("10.1.200.4")))
        assertFalse(LaneRules.sharesSubnet(listOf("10.1.2.3" to 24), listOf("10.1.200.4")))
        assertFalse(LaneRules.sharesSubnet(listOf("10.1.2.3" to 32), listOf("10.1.2.3")))
        assertFalse(LaneRules.sharesSubnet(listOf("x" to 24), listOf("192.168.0.149")))
    }

    @Test
    fun sameSubnetEdges() {
        assertFalse(LaneRules.sharesSubnet(listOf("10.1.2.3" to 31), listOf("10.1.2.2")))
        assertTrue(LaneRules.sharesSubnet(listOf("10.1.2.3" to 30), listOf("10.1.2.0")))
        assertTrue(LaneRules.sharesSubnet(listOf("10.1.2.3" to 8), listOf("10.200.2.0")))
        assertFalse(LaneRules.sharesSubnet(listOf("10.1.2.3" to 7), listOf("10.200.2.0")))
        assertFalse(LaneRules.sharesSubnet(listOf("10.1.2.3" to 24), emptyList()))
        assertFalse(LaneRules.sharesSubnet(emptyList(), listOf("10.1.2.3")))
        assertFalse(LaneRules.sharesSubnet(listOf("fd00::1" to 24), listOf("fd00::2")))
        assertTrue(LaneRules.sharesSubnet(listOf(" 192.168.0.207 " to 24), listOf("fd00::1", "nonsense", " 192.168.0.1 ")))
        assertFalse(LaneRules.sharesSubnet(listOf("192.168.0.256" to 24), listOf("192.168.0.1")))
        assertFalse(LaneRules.sharesSubnet(listOf("192.168.0.2" to 24), listOf("192.168.0")))
        // high bit set: no sign trouble
        assertTrue(LaneRules.sharesSubnet(listOf("200.1.2.3" to 8), listOf("200.9.9.9")))
        assertFalse(LaneRules.sharesSubnet(listOf("200.1.2.3" to 8), listOf("201.1.2.3")))
        // one counted entry among uncounted ones is enough
        assertTrue(LaneRules.sharesSubnet(listOf("10.0.0.1" to 32, "192.168.0.5" to 24), listOf("192.168.0.9")))
    }

    // ---- sortOut ----

    private fun c(e: Throwable) = LaneRules.sortOut(e)

    @Test
    fun classifySpecExamples() {
        assertEquals(DialResult.Rejected to null, c(ConnectException("failed to connect to /192.168.0.149 (port 47323) after 3ms: isConnected failed: ECONNREFUSED (Connection refused)")))
        assertEquals(DialResult.TooSlow to null, c(SocketTimeoutException("timeout")))
        assertEquals(DialResult.TooSlow to null, c(SocketTimeoutException("failed to connect to /192.168.0.149 (port 47323) after 4000ms")))
        assertEquals(DialResult.NoRoute to null, c(ConnectException("failed to connect: ENETUNREACH (Network is unreachable)")))
        assertEquals(DialResult.AnchorWrong to null, c(SSLHandshakeException("handshake failed").apply { initCause(CertificateException("pinned certificate: Wrong")) }))
        assertEquals(DialResult.BadTls to "Connection closed by peer", c(SSLHandshakeException("Connection closed by peer")))
        assertEquals(DialResult.Shut to "connection reset", c(SocketException("Connection reset")))
        assertEquals(DialResult.Broke to "IllegalStateException: odd", c(IllegalStateException("odd")))
    }

    @Test
    fun classifyPin() {
        assertEquals(DialResult.AnchorWrong to null, c(CertificateException("pinned certificate: Wrong")))
        assertEquals(DialResult.AnchorStale to null, c(CertificateException("pinned certificate: Expired")))
        // Missing is not a pin verdict: a CertificateException alone is just a failure.
        assertEquals(DialResult.Broke, c(CertificateException("pinned certificate: Missing")).first)
        // the first matching in the chain decides
        val both = CertificateException("pinned certificate: Expired", CertificateException("pinned certificate: Wrong"))
        assertEquals(DialResult.AnchorStale, c(both).first)
        val missingThenWrong = CertificateException("pinned certificate: Missing", CertificateException("pinned certificate: Wrong"))
        assertEquals(DialResult.AnchorWrong, c(missingThenWrong).first)
        // only a CertificateException counts
        assertEquals(DialResult.Broke, c(IllegalStateException("pinned certificate: Wrong")).first)
        // case matters for the pin text
        assertEquals(DialResult.Broke, c(CertificateException("pinned certificate: wrong")).first)
        // a subclass counts
        assertEquals(DialResult.AnchorWrong, c(java.security.cert.CertificateExpiredException("pinned certificate: Wrong")).first)
    }

    @Test
    fun classifyPinBeyondEightIsNotSeen() {
        var e: Throwable = CertificateException("pinned certificate: Wrong")
        repeat(8) { e = RuntimeException("w$it", e) }
        assertEquals(DialResult.Broke, c(e).first)
        var f: Throwable = CertificateException("pinned certificate: Wrong")
        repeat(7) { f = RuntimeException("w$it", f) }
        assertEquals(DialResult.AnchorWrong, c(f).first)
    }

    @Test
    fun classifyEachBranch() {
        assertEquals(DialResult.NoDns to null, c(RuntimeException(UnknownHostException("mac.example.com"))))
        assertEquals(DialResult.NoDns to null, c(UnknownHostException("connection refused")))
        assertEquals(DialResult.NoRoute to null, c(NoRouteToHostException("x")))
        assertEquals(DialResult.NoRoute to null, c(NoRouteToHostException()))
        assertEquals(DialResult.NoRoute to null, c(RuntimeException("Host UNREACHABLE; refused")))
        assertEquals(DialResult.Rejected to null, c(RuntimeException("x", RuntimeException("REFUSED"))))
        assertEquals(DialResult.Shut to "connection reset", c(SocketException("Broken pipe")))
        assertEquals(DialResult.Shut to "connection reset", c(RuntimeException("io", SocketException("Connection reset by peer"))))
        assertEquals(DialResult.TooSlow to null, c(SocketTimeoutException()))
        assertEquals(DialResult.TooSlow to null, c(RuntimeException("Read timed out")))
        assertEquals(DialResult.TooSlow to null, c(RuntimeException("TIMEOUT")))
        assertEquals(DialResult.Broke, c(RuntimeException("a timeout here")).first) // not exactly "timeout"
        assertEquals(DialResult.NoRoute to null, c(ConnectException("something")))
        assertEquals(DialResult.NoRoute to null, c(ConnectException()))
        assertEquals(DialResult.BadTls to "x".repeat(80), c(SSLException("x".repeat(200))))
        assertEquals(DialResult.BadTls to null, c(SSLException(null as String?)))
        assertEquals(DialResult.BadTls to "outer", c(RuntimeException("outer", SSLException("inner"))))
        assertEquals(DialResult.Broke to "IllegalStateException: ", c(IllegalStateException()))
        val long = c(IllegalArgumentException("y".repeat(300)))
        assertEquals(DialResult.Broke, long.first)
        assertEquals(100, long.second!!.length)
        assertTrue(long.second!!.startsWith("IllegalArgumentException: yyy"))
    }

    @Test
    fun classifyOrderOfBranches() {
        // name beats unreachable, unreachable beats refused, refused beats reset, reset beats timeout,
        // timeout beats ConnectException, ConnectException beats SSLException
        assertEquals(DialResult.NoDns, c(UnknownHostException("unreachable")).first)
        assertEquals(DialResult.NoRoute, c(RuntimeException("refused", NoRouteToHostException())).first)
        assertEquals(DialResult.Rejected, c(RuntimeException("connection reset, refused")).first)
        assertEquals(DialResult.Shut, c(SocketTimeoutException("connection reset")).first)
        assertEquals(DialResult.TooSlow, c(ConnectException("timed out")).first)
        assertEquals(DialResult.NoRoute, c(SSLException("x", ConnectException("y"))).first)
    }

    @Test
    fun classifySelfCauseAndLongChainsEnd() {
        val selfish = object : RuntimeException("odd") {
            override val cause: Throwable get() = this
        }
        assertEquals(DialResult.Broke, c(selfish).first)
        val a = RuntimeException("a")
        val b = RuntimeException("b", a)
        a.initCause(b) // a loop
        assertEquals(DialResult.Broke to "RuntimeException: a", c(a))
    }

    // ---- gravest ----

    @Test
    fun worstEachPosition() {
        val order = listOf(
            DialResult.AnchorWrong, DialResult.AnchorStale, DialResult.Rejected, DialResult.BadTls, DialResult.BadHttp,
            DialResult.NoRoute, DialResult.TooSlow, DialResult.NoDns, DialResult.Broke,
        )
        for (i in order.indices) {
            val rest = order.drop(i)
            assertEquals(order[i], LaneRules.gravest(rest.reversed() + DialResult.Fine + DialResult.Shut))
            assertEquals(order[i], LaneRules.gravest(setOf(order[i])))
        }
        assertNull(LaneRules.gravest(emptyList()))
        assertNull(LaneRules.gravest(listOf(DialResult.Fine, DialResult.Shut, DialResult.Passed, DialResult.Note)))
    }

    // ---- addressesToTry ----

    @Test
    fun candidatesExample() {
        val c = LaneRules.addressesToTry(listOf("192.168.1.20", " 192.168.1.20", "fd7a:115c::1"), listOf("192.168.43.1"))
        assertEquals(255, c.size)
        assertEquals(listOf("192.168.1.20", "fd7a:115c::1", "192.168.43.2"), c.take(3))
        assertEquals("192.168.43.254", c.last())
        assertEquals((2..254).map { "192.168.43.$it" }, c.drop(2))
        assertFalse("192.168.43.1" in c)
    }

    @Test
    fun candidatesTwoHotspotsExactly300() {
        val c = LaneRules.addressesToTry(emptyList(), listOf("192.168.43.1", "172.20.10.1"))
        assertEquals(300, c.size)
        assertEquals((2..254).map { "192.168.43.$it" }, c.take(253))
        assertEquals((2..48).map { "172.20.10.$it" }, c.drop(253))
    }

    @Test
    fun candidatesBadGatewayAndEmpty() {
        assertEquals(emptyList<String>(), LaneRules.addressesToTry(emptyList(), listOf("not-an-address")))
        assertEquals(emptyList<String>(), LaneRules.addressesToTry(emptyList(), emptyList()))
        val c = LaneRules.addressesToTry(emptyList(), listOf("10.0.0.254"))
        assertEquals((1..253).map { "10.0.0.$it" }, c)
    }

    @Test
    fun candidatesKnownAddressFromAHotspotKeepsItsFirstPlace() {
        val c = LaneRules.addressesToTry(listOf("192.168.43.100"), listOf("192.168.43.1"))
        assertEquals("192.168.43.100", c[0])
        assertEquals(253, c.size)
        assertEquals(1, c.count { it == "192.168.43.100" })
    }

    // ---- urlFor ----

    @Test
    fun baseOfExamples() {
        assertEquals("https://192.168.1.20:47323", LaneRules.urlFor("192.168.1.20", 47323))
        assertEquals("https://[fd7a:115c::1]:47323", LaneRules.urlFor("fd7a:115c::1%wlan0", 47323))
        assertEquals("https://[fd00::5]:1", LaneRules.urlFor(" fd00::5 ", 1))
        assertEquals("https://[fd00::5]:47323", LaneRules.urlFor("[fd00::5]", 47323))
        assertEquals("https://mac.local:8443", LaneRules.urlFor("mac.local", 8443))
        assertEquals("https://10.0.0.1:47323", LaneRules.urlFor("10.0.0.1%eth0", 47323))
    }

    // ---- URLs ----

    @Test
    fun hostOf() {
        assertEquals("fd00::1", LaneRules.normalHost(" [FD00::1] "))
        assertEquals("mac.example.com", LaneRules.normalHost("MAC.Example.com"))
        assertEquals("[x]", LaneRules.normalHost("[[x]]")) // only one of each removed
        assertEquals("", LaneRules.normalHost("[]"))
    }

    @Test
    fun originOf() {
        assertEquals(LaneRules.Site("https", "mac.example.com", 443), LaneRules.siteOf("https://MAC.example.com:443"))
        assertEquals(LaneRules.Site("https", "mac.example.com", 443), LaneRules.siteOf("https://mac.example.com/x"))
        assertEquals(LaneRules.siteOf("https://MAC.example.com:443"), LaneRules.siteOf("https://mac.example.com/x"))
        assertEquals(LaneRules.Site("https", "fd00::1", 47323), LaneRules.siteOf("https://[fd00::1]:47323/"))
        assertEquals(LaneRules.Site("http", "h", 80), LaneRules.siteOf(" HTTP://h "))
        assertEquals(LaneRules.Site("ws", "h", 80), LaneRules.siteOf("ws://h/x"))
        assertEquals(LaneRules.Site("wss", "h", 443), LaneRules.siteOf("wss://h/x"))
        assertEquals(LaneRules.Site("ftp", "h", -1), LaneRules.siteOf("ftp://h/x"))
        assertNull(LaneRules.siteOf("a b"))
        assertNull(LaneRules.siteOf("/relative/path"))
        assertNull(LaneRules.siteOf("mailto:x@y"))
        assertNull(LaneRules.siteOf(""))
        assertNull(LaneRules.siteOf("https://"))
    }

    @Test
    fun sameSite() {
        assertTrue(LaneRules.sameSite("https://MAC.example.com:443", "https://mac.example.com/x"))
        assertTrue(LaneRules.sameSite("https://[FD00::1]:47323/a", "https://[fd00::1]:47323/b?c#d"))
        assertTrue(LaneRules.sameSite("http://h:80/", "http://h"))
        assertFalse(LaneRules.sameSite("https://h", "wss://h"))
    }

    @Test
    fun rebaseExamples() {
        assertEquals(
            "https://192.168.1.20:47323/p/AbC_9/index%20page.html?x=1#top",
            LaneRules.moveTo("https://mac.example.com:47321/p/AbC_9/index%20page.html?x=1#top", "https://192.168.1.20:47323"),
        )
        assertEquals(
            "https://mac.example.com:47321/v1/terms/t1/ws?ticket=k",
            LaneRules.moveTo("/v1/terms/t1/ws?ticket=k", "https://mac.example.com:47321"),
        )
        assertEquals("https://192.168.1.20:47323/", LaneRules.moveTo("https://192.168.1.20:47323", "https://192.168.1.20:47323"))
        assertEquals("https://192.168.1.20:47323/a", LaneRules.moveTo("https://x/a", "https://192.168.1.20:47323/"))
        assertEquals("https://192.168.1.20:47323/a", LaneRules.moveTo("https://x/a", "https://192.168.1.20:47323//"))
    }

    @Test
    fun rebaseEdges() {
        assertEquals("not a url", LaneRules.moveTo("not a url", "https://b"))
        assertEquals("https://b/?q=%20", LaneRules.moveTo("https://x?q=%20", "https://b"))
        assertEquals("https://b/#f", LaneRules.moveTo("https://x#f", "https://b"))
        assertEquals("https://b/p?", LaneRules.moveTo("https://x/p?", "https://b"))
        assertEquals("https://b/a%2Fb?x=%26#%23", LaneRules.moveTo(" https://x/a%2Fb?x=%26#%23 ", "https://b"))
    }

    // ---- isListener ----

    @Test
    fun isListenerExamples() {
        val a = listOf("192.168.1.48", "fd00::1")
        assertTrue(LaneRules.isListener("https://192.168.1.48:47323", a, 47323))
        assertTrue(LaneRules.isListener("https://[fd00::1]:47323/", a, 47323))
        for (u in listOf(
            "https://192.168.1.48:47321", "http://192.168.1.48:47323", "https://192.168.1.49:47323",
            "http://10.0.2.2:47321", "https://mac.example.com:47323",
        )) assertFalse(u, LaneRules.isListener(u, a, 47323))
    }

    @Test
    fun isListenerZonesCaseAndBrackets() {
        assertTrue(LaneRules.isListener("https://[FE80::1]:47323", listOf(" fe80::1%wlan0 "), 47323))
        assertTrue(LaneRules.isListener("https://[fd00::1]:47323", listOf("[fd00::1]"), 47323))
        assertTrue(LaneRules.isListener("HTTPS://192.168.1.48:47323/x?y", listOf("192.168.1.48"), 47323))
        assertTrue(LaneRules.isListener("https://192.168.1.48", listOf("192.168.1.48"), 443))
    }
}
