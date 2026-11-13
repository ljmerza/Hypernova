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
        assertEquals(30 * 60_000L, RoutePolicy.RECHECK_MAX_MS)
        assertEquals(300, RoutePolicy.MAX_CANDIDATES)
        assertEquals(120_000L, RoutePolicy.RECHECK_MS)
        assertEquals(4_000L, RoutePolicy.PROBE_TIMEOUT_MS)
        assertEquals(8_000L, RoutePolicy.BASE_PROBE_MS)
        assertEquals(8_000L, RoutePolicy.FAILED_RECHECK_MS)
        assertEquals(30_000L, RoutePolicy.TICK_MS)
        assertEquals(30_000L, RoutePolicy.NEAR_RECHECK_MS)
        assertEquals(3_000L, RoutePolicy.FRESH_MS)
        assertEquals(128, RoutePolicy.PARALLEL)
        assertEquals(1_500L, RoutePolicy.SWEEP_CONNECT_MS)
        assertEquals(47323, LanInfo.DEFAULT_PORT)
        assertEquals(300_000L, RouteChooser.HEALTH_WINDOW_MS)
    }

    @Test
    fun failedRecheckMs() {
        assertEquals(8_000L, RoutePolicy.failedRecheckMs(0))
        assertEquals(16_000L, RoutePolicy.failedRecheckMs(1))
        assertEquals(32_000L, RoutePolicy.failedRecheckMs(2))
        assertEquals(64_000L, RoutePolicy.failedRecheckMs(3))
        assertEquals(120_000L, RoutePolicy.failedRecheckMs(4))
        assertEquals(120_000L, RoutePolicy.failedRecheckMs(8))
        assertEquals(120_000L, RoutePolicy.failedRecheckMs(1000))
        assertEquals(120_000L, RoutePolicy.failedRecheckMs(Int.MAX_VALUE))
        assertEquals(8_000L, RoutePolicy.failedRecheckMs(-5))
    }

    @Test
    fun nearRecheckMs() {
        assertEquals(30_000L, RoutePolicy.nearRecheckMs(0))
        assertEquals(60_000L, RoutePolicy.nearRecheckMs(1))
        assertEquals(120_000L, RoutePolicy.nearRecheckMs(2))
        assertEquals(120_000L, RoutePolicy.nearRecheckMs(3))
        assertEquals(120_000L, RoutePolicy.nearRecheckMs(100))
        assertEquals(30_000L, RoutePolicy.nearRecheckMs(-1))
    }

    @Test
    fun recheckDelayMs() {
        val m = 60_000L
        assertEquals(listOf(2 * m, 4 * m, 8 * m, 16 * m, 30 * m, 30 * m, 30 * m), (0..6).map { RoutePolicy.recheckDelayMs(it) })
        assertEquals(2 * m, RoutePolicy.recheckDelayMs(-3))
        assertEquals(30 * m, RoutePolicy.recheckDelayMs(Int.MAX_VALUE))
        assertEquals(2 * m, RoutePolicy.recheckDelayMs(Int.MIN_VALUE))
    }

    @Test
    fun shouldProbe() {
        assertTrue(RoutePolicy.shouldProbe(NetKind.Wifi, false))
        assertTrue(RoutePolicy.shouldProbe(NetKind.Mobile, false))
        assertTrue(RoutePolicy.shouldProbe(NetKind.None, true))
        assertTrue(RoutePolicy.shouldProbe(NetKind.Wifi, true))
        assertFalse(RoutePolicy.shouldProbe(NetKind.None, false))
    }

    // ---- sameSubnet ----

    @Test
    fun sameSubnetExamples() {
        assertTrue(RoutePolicy.sameSubnet(listOf("192.168.0.207" to 24), listOf("192.168.0.149")))
        assertFalse(RoutePolicy.sameSubnet(listOf("192.168.0.207" to 24), listOf("192.168.1.149")))
        assertTrue(RoutePolicy.sameSubnet(listOf("10.1.2.3" to 16), listOf("10.1.200.4")))
        assertFalse(RoutePolicy.sameSubnet(listOf("10.1.2.3" to 24), listOf("10.1.200.4")))
        assertFalse(RoutePolicy.sameSubnet(listOf("10.1.2.3" to 32), listOf("10.1.2.3")))
        assertFalse(RoutePolicy.sameSubnet(listOf("x" to 24), listOf("192.168.0.149")))
    }

    @Test
    fun sameSubnetEdges() {
        assertFalse(RoutePolicy.sameSubnet(listOf("10.1.2.3" to 31), listOf("10.1.2.2")))
        assertTrue(RoutePolicy.sameSubnet(listOf("10.1.2.3" to 30), listOf("10.1.2.0")))
        assertTrue(RoutePolicy.sameSubnet(listOf("10.1.2.3" to 8), listOf("10.200.2.0")))
        assertFalse(RoutePolicy.sameSubnet(listOf("10.1.2.3" to 7), listOf("10.200.2.0")))
        assertFalse(RoutePolicy.sameSubnet(listOf("10.1.2.3" to 24), emptyList()))
        assertFalse(RoutePolicy.sameSubnet(emptyList(), listOf("10.1.2.3")))
        assertFalse(RoutePolicy.sameSubnet(listOf("fd00::1" to 24), listOf("fd00::2")))
        assertTrue(RoutePolicy.sameSubnet(listOf(" 192.168.0.207 " to 24), listOf("fd00::1", "nonsense", " 192.168.0.1 ")))
        assertFalse(RoutePolicy.sameSubnet(listOf("192.168.0.256" to 24), listOf("192.168.0.1")))
        assertFalse(RoutePolicy.sameSubnet(listOf("192.168.0.2" to 24), listOf("192.168.0")))
        // high bit set: no sign trouble
        assertTrue(RoutePolicy.sameSubnet(listOf("200.1.2.3" to 8), listOf("200.9.9.9")))
        assertFalse(RoutePolicy.sameSubnet(listOf("200.1.2.3" to 8), listOf("201.1.2.3")))
        // one counted entry among uncounted ones is enough
        assertTrue(RoutePolicy.sameSubnet(listOf("10.0.0.1" to 32, "192.168.0.5" to 24), listOf("192.168.0.9")))
    }

    // ---- classify ----

    private fun c(e: Throwable) = RoutePolicy.classify(e)

    @Test
    fun classifySpecExamples() {
        assertEquals(ConnResult.Refused to null, c(ConnectException("failed to connect to /192.168.0.149 (port 47323) after 3ms: isConnected failed: ECONNREFUSED (Connection refused)")))
        assertEquals(ConnResult.Timeout to null, c(SocketTimeoutException("timeout")))
        assertEquals(ConnResult.Timeout to null, c(SocketTimeoutException("failed to connect to /192.168.0.149 (port 47323) after 4000ms")))
        assertEquals(ConnResult.Unreachable to null, c(ConnectException("failed to connect: ENETUNREACH (Network is unreachable)")))
        assertEquals(ConnResult.PinWrong to null, c(SSLHandshakeException("handshake failed").apply { initCause(CertificateException("pinned certificate: Wrong")) }))
        assertEquals(ConnResult.Tls to "Connection closed by peer", c(SSLHandshakeException("Connection closed by peer")))
        assertEquals(ConnResult.Closed to "connection reset", c(SocketException("Connection reset")))
        assertEquals(ConnResult.Failed to "IllegalStateException: odd", c(IllegalStateException("odd")))
    }

    @Test
    fun classifyPin() {
        assertEquals(ConnResult.PinWrong to null, c(CertificateException("pinned certificate: Wrong")))
        assertEquals(ConnResult.PinExpired to null, c(CertificateException("pinned certificate: Expired")))
        // Missing is not a pin verdict: a CertificateException alone is just a failure.
        assertEquals(ConnResult.Failed, c(CertificateException("pinned certificate: Missing")).first)
        // the first matching in the chain decides
        val both = CertificateException("pinned certificate: Expired", CertificateException("pinned certificate: Wrong"))
        assertEquals(ConnResult.PinExpired, c(both).first)
        val missingThenWrong = CertificateException("pinned certificate: Missing", CertificateException("pinned certificate: Wrong"))
        assertEquals(ConnResult.PinWrong, c(missingThenWrong).first)
        // only a CertificateException counts
        assertEquals(ConnResult.Failed, c(IllegalStateException("pinned certificate: Wrong")).first)
        // case matters for the pin text
        assertEquals(ConnResult.Failed, c(CertificateException("pinned certificate: wrong")).first)
        // a subclass counts
        assertEquals(ConnResult.PinWrong, c(java.security.cert.CertificateExpiredException("pinned certificate: Wrong")).first)
    }

    @Test
    fun classifyPinBeyondEightIsNotSeen() {
        var e: Throwable = CertificateException("pinned certificate: Wrong")
        repeat(8) { e = RuntimeException("w$it", e) }
        assertEquals(ConnResult.Failed, c(e).first)
        var f: Throwable = CertificateException("pinned certificate: Wrong")
        repeat(7) { f = RuntimeException("w$it", f) }
        assertEquals(ConnResult.PinWrong, c(f).first)
    }

    @Test
    fun classifyEachBranch() {
        assertEquals(ConnResult.NoName to null, c(RuntimeException(UnknownHostException("mac.example.com"))))
        assertEquals(ConnResult.NoName to null, c(UnknownHostException("connection refused")))
        assertEquals(ConnResult.Unreachable to null, c(NoRouteToHostException("x")))
        assertEquals(ConnResult.Unreachable to null, c(NoRouteToHostException()))
        assertEquals(ConnResult.Unreachable to null, c(RuntimeException("Host UNREACHABLE; refused")))
        assertEquals(ConnResult.Refused to null, c(RuntimeException("x", RuntimeException("REFUSED"))))
        assertEquals(ConnResult.Closed to "connection reset", c(SocketException("Broken pipe")))
        assertEquals(ConnResult.Closed to "connection reset", c(RuntimeException("io", SocketException("Connection reset by peer"))))
        assertEquals(ConnResult.Timeout to null, c(SocketTimeoutException()))
        assertEquals(ConnResult.Timeout to null, c(RuntimeException("Read timed out")))
        assertEquals(ConnResult.Timeout to null, c(RuntimeException("TIMEOUT")))
        assertEquals(ConnResult.Failed, c(RuntimeException("a timeout here")).first) // not exactly "timeout"
        assertEquals(ConnResult.Unreachable to null, c(ConnectException("something")))
        assertEquals(ConnResult.Unreachable to null, c(ConnectException()))
        assertEquals(ConnResult.Tls to "x".repeat(80), c(SSLException("x".repeat(200))))
        assertEquals(ConnResult.Tls to null, c(SSLException(null as String?)))
        assertEquals(ConnResult.Tls to "outer", c(RuntimeException("outer", SSLException("inner"))))
        assertEquals(ConnResult.Failed to "IllegalStateException: ", c(IllegalStateException()))
        val long = c(IllegalArgumentException("y".repeat(300)))
        assertEquals(ConnResult.Failed, long.first)
        assertEquals(100, long.second!!.length)
        assertTrue(long.second!!.startsWith("IllegalArgumentException: yyy"))
    }

    @Test
    fun classifyOrderOfBranches() {
        // name beats unreachable, unreachable beats refused, refused beats reset, reset beats timeout,
        // timeout beats ConnectException, ConnectException beats SSLException
        assertEquals(ConnResult.NoName, c(UnknownHostException("unreachable")).first)
        assertEquals(ConnResult.Unreachable, c(RuntimeException("refused", NoRouteToHostException())).first)
        assertEquals(ConnResult.Refused, c(RuntimeException("connection reset, refused")).first)
        assertEquals(ConnResult.Closed, c(SocketTimeoutException("connection reset")).first)
        assertEquals(ConnResult.Timeout, c(ConnectException("timed out")).first)
        assertEquals(ConnResult.Unreachable, c(SSLException("x", ConnectException("y"))).first)
    }

    @Test
    fun classifySelfCauseAndLongChainsEnd() {
        val selfish = object : RuntimeException("odd") {
            override val cause: Throwable get() = this
        }
        assertEquals(ConnResult.Failed, c(selfish).first)
        val a = RuntimeException("a")
        val b = RuntimeException("b", a)
        a.initCause(b) // a loop
        assertEquals(ConnResult.Failed to "RuntimeException: a", c(a))
    }

    // ---- worst ----

    @Test
    fun worstEachPosition() {
        val order = listOf(
            ConnResult.PinWrong, ConnResult.PinExpired, ConnResult.Refused, ConnResult.Tls, ConnResult.Http,
            ConnResult.Unreachable, ConnResult.Timeout, ConnResult.NoName, ConnResult.Failed,
        )
        for (i in order.indices) {
            val rest = order.drop(i)
            assertEquals(order[i], RoutePolicy.worst(rest.reversed() + ConnResult.Ok + ConnResult.Closed))
            assertEquals(order[i], RoutePolicy.worst(setOf(order[i])))
        }
        assertNull(RoutePolicy.worst(emptyList()))
        assertNull(RoutePolicy.worst(listOf(ConnResult.Ok, ConnResult.Closed, ConnResult.Skipped, ConnResult.Info)))
    }

    // ---- candidates ----

    @Test
    fun candidatesExample() {
        val c = RoutePolicy.candidates(listOf("192.168.1.20", " 192.168.1.20", "fd7a:115c::1"), listOf("192.168.43.1"))
        assertEquals(255, c.size)
        assertEquals(listOf("192.168.1.20", "fd7a:115c::1", "192.168.43.2"), c.take(3))
        assertEquals("192.168.43.254", c.last())
        assertEquals((2..254).map { "192.168.43.$it" }, c.drop(2))
        assertFalse("192.168.43.1" in c)
    }

    @Test
    fun candidatesTwoHotspotsExactly300() {
        val c = RoutePolicy.candidates(emptyList(), listOf("192.168.43.1", "172.20.10.1"))
        assertEquals(300, c.size)
        assertEquals((2..254).map { "192.168.43.$it" }, c.take(253))
        assertEquals((2..48).map { "172.20.10.$it" }, c.drop(253))
    }

    @Test
    fun candidatesBadGatewayAndEmpty() {
        assertEquals(emptyList<String>(), RoutePolicy.candidates(emptyList(), listOf("not-an-address")))
        assertEquals(emptyList<String>(), RoutePolicy.candidates(emptyList(), emptyList()))
        val c = RoutePolicy.candidates(emptyList(), listOf("10.0.0.254"))
        assertEquals((1..253).map { "10.0.0.$it" }, c)
    }

    @Test
    fun candidatesKnownAddressFromAHotspotKeepsItsFirstPlace() {
        val c = RoutePolicy.candidates(listOf("192.168.43.100"), listOf("192.168.43.1"))
        assertEquals("192.168.43.100", c[0])
        assertEquals(253, c.size)
        assertEquals(1, c.count { it == "192.168.43.100" })
    }

    // ---- baseOf ----

    @Test
    fun baseOfExamples() {
        assertEquals("https://192.168.1.20:47323", RoutePolicy.baseOf("192.168.1.20", 47323))
        assertEquals("https://[fd7a:115c::1]:47323", RoutePolicy.baseOf("fd7a:115c::1%wlan0", 47323))
        assertEquals("https://[fd00::5]:1", RoutePolicy.baseOf(" fd00::5 ", 1))
        assertEquals("https://[fd00::5]:47323", RoutePolicy.baseOf("[fd00::5]", 47323))
        assertEquals("https://mac.local:8443", RoutePolicy.baseOf("mac.local", 8443))
        assertEquals("https://10.0.0.1:47323", RoutePolicy.baseOf("10.0.0.1%eth0", 47323))
    }

    // ---- URLs ----

    @Test
    fun hostOf() {
        assertEquals("fd00::1", RoutePolicy.hostOf(" [FD00::1] "))
        assertEquals("mac.example.com", RoutePolicy.hostOf("MAC.Example.com"))
        assertEquals("[x]", RoutePolicy.hostOf("[[x]]")) // only one of each removed
        assertEquals("", RoutePolicy.hostOf("[]"))
    }

    @Test
    fun originOf() {
        assertEquals(RoutePolicy.Origin("https", "mac.example.com", 443), RoutePolicy.originOf("https://MAC.example.com:443"))
        assertEquals(RoutePolicy.Origin("https", "mac.example.com", 443), RoutePolicy.originOf("https://mac.example.com/x"))
        assertEquals(RoutePolicy.originOf("https://MAC.example.com:443"), RoutePolicy.originOf("https://mac.example.com/x"))
        assertEquals(RoutePolicy.Origin("https", "fd00::1", 47323), RoutePolicy.originOf("https://[fd00::1]:47323/"))
        assertEquals(RoutePolicy.Origin("http", "h", 80), RoutePolicy.originOf(" HTTP://h "))
        assertEquals(RoutePolicy.Origin("ws", "h", 80), RoutePolicy.originOf("ws://h/x"))
        assertEquals(RoutePolicy.Origin("wss", "h", 443), RoutePolicy.originOf("wss://h/x"))
        assertEquals(RoutePolicy.Origin("ftp", "h", -1), RoutePolicy.originOf("ftp://h/x"))
        assertNull(RoutePolicy.originOf("a b"))
        assertNull(RoutePolicy.originOf("/relative/path"))
        assertNull(RoutePolicy.originOf("mailto:x@y"))
        assertNull(RoutePolicy.originOf(""))
        assertNull(RoutePolicy.originOf("https://"))
    }

    @Test
    fun sameOrigin() {
        assertTrue(RoutePolicy.sameOrigin("https://MAC.example.com:443", "https://mac.example.com/x"))
        assertTrue(RoutePolicy.sameOrigin("https://[FD00::1]:47323/a", "https://[fd00::1]:47323/b?c#d"))
        assertTrue(RoutePolicy.sameOrigin("http://h:80/", "http://h"))
        assertFalse(RoutePolicy.sameOrigin("https://h", "wss://h"))
    }

    @Test
    fun rebaseExamples() {
        assertEquals(
            "https://192.168.1.20:47323/p/AbC_9/index%20page.html?x=1#top",
            RoutePolicy.rebase("https://mac.example.com:47321/p/AbC_9/index%20page.html?x=1#top", "https://192.168.1.20:47323"),
        )
        assertEquals(
            "https://mac.example.com:47321/v1/terms/t1/ws?ticket=k",
            RoutePolicy.rebase("/v1/terms/t1/ws?ticket=k", "https://mac.example.com:47321"),
        )
        assertEquals("https://192.168.1.20:47323/", RoutePolicy.rebase("https://192.168.1.20:47323", "https://192.168.1.20:47323"))
        assertEquals("https://192.168.1.20:47323/a", RoutePolicy.rebase("https://x/a", "https://192.168.1.20:47323/"))
        assertEquals("https://192.168.1.20:47323/a", RoutePolicy.rebase("https://x/a", "https://192.168.1.20:47323//"))
    }

    @Test
    fun rebaseEdges() {
        assertEquals("not a url", RoutePolicy.rebase("not a url", "https://b"))
        assertEquals("https://b/?q=%20", RoutePolicy.rebase("https://x?q=%20", "https://b"))
        assertEquals("https://b/#f", RoutePolicy.rebase("https://x#f", "https://b"))
        assertEquals("https://b/p?", RoutePolicy.rebase("https://x/p?", "https://b"))
        assertEquals("https://b/a%2Fb?x=%26#%23", RoutePolicy.rebase(" https://x/a%2Fb?x=%26#%23 ", "https://b"))
    }

    // ---- isListener ----

    @Test
    fun isListenerExamples() {
        val a = listOf("192.168.1.48", "fd00::1")
        assertTrue(RoutePolicy.isListener("https://192.168.1.48:47323", a, 47323))
        assertTrue(RoutePolicy.isListener("https://[fd00::1]:47323/", a, 47323))
        for (u in listOf(
            "https://192.168.1.48:47321", "http://192.168.1.48:47323", "https://192.168.1.49:47323",
            "http://10.0.2.2:47321", "https://mac.example.com:47323",
        )) assertFalse(u, RoutePolicy.isListener(u, a, 47323))
    }

    @Test
    fun isListenerZonesCaseAndBrackets() {
        assertTrue(RoutePolicy.isListener("https://[FE80::1]:47323", listOf(" fe80::1%wlan0 "), 47323))
        assertTrue(RoutePolicy.isListener("https://[fd00::1]:47323", listOf("[fd00::1]"), 47323))
        assertTrue(RoutePolicy.isListener("HTTPS://192.168.1.48:47323/x?y", listOf("192.168.1.48"), 47323))
        assertTrue(RoutePolicy.isListener("https://192.168.1.48", listOf("192.168.1.48"), 443))
    }
}
