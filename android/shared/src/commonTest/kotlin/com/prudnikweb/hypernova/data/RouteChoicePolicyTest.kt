package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.security.cert.CertificateNotYetValidException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLProtocolException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class RouteChoicePolicyTest {

    private val Duration.ms: Long get() = inWholeMilliseconds

    // ---- numbers ----

    @Test
    fun constants() {
        val durations = listOf(
            "RETEST_MAX_MS" to (LaneRules.RETEST_MAX_MS to 30.minutes),
            "RETEST_MS" to (LaneRules.RETEST_MS to 2.minutes),
            "PING_TIMEOUT_MS" to (LaneRules.PING_TIMEOUT_MS to 4.seconds),
            "LANE_PING_MS" to (LaneRules.LANE_PING_MS to 8.seconds),
            "BROKE_RETEST_MS" to (LaneRules.BROKE_RETEST_MS to 8.seconds),
            "BEAT_MS" to (LaneRules.BEAT_MS to 0.5.minutes),
            "NEAR_RETEST_MS" to (LaneRules.NEAR_RETEST_MS to 0.5.minutes),
            "RECENT_MS" to (LaneRules.RECENT_MS to 3.seconds),
            "SWEEP_DIAL_MS" to (LaneRules.SWEEP_DIAL_MS to 1.5.seconds),
            "HEALTH_BUCKET_MS" to (LaneChooser.HEALTH_BUCKET_MS to 5.minutes),
        )
        for ((name, row) in durations) assertEquals(name, row.second.ms, row.first)
        val counts = listOf(
            "MOST_ADDRESSES" to (LaneRules.MOST_ADDRESSES to 3 * 100),
            "AT_ONCE" to (LaneRules.AT_ONCE to (1 shl 7)),
            "USUAL_PORT" to (LocalNetFacts.USUAL_PORT to 47_323),
        )
        for ((name, row) in counts) assertEquals(name, row.second, row.first)
    }

    @Test
    fun brokeRetestMs() {
        val table = listOf(0 to 8.seconds, 1 to 16.seconds, 2 to 32.seconds, 3 to 64.seconds, 4 to 2.minutes)
        for ((n, d) in table) assertEquals("failures $n", d.ms, LaneRules.brokeRetestMs(n))
        // beyond the clamp, and where an unclamped shift would wrap
        for (n in listOf(9, 31, 32, 63, 64, Int.MAX_VALUE - 1)) assertEquals("failures $n", 2.minutes.ms, LaneRules.brokeRetestMs(n))
        for (n in listOf(-2, Int.MIN_VALUE + 1)) assertEquals("failures $n", 8.seconds.ms, LaneRules.brokeRetestMs(n))
    }

    @Test
    fun nearRetestMs() {
        val table = listOf(0 to 30.seconds, 1 to 1.minutes, 2 to 2.minutes, 3 to 2.minutes, 4 to 2.minutes)
        for ((n, d) in table) assertEquals("tries $n", d.ms, LaneRules.nearRetestMs(n))
        for (n in listOf(33, 65)) assertEquals("tries $n", 2.minutes.ms, LaneRules.nearRetestMs(n))
        assertEquals(30.seconds.ms, LaneRules.nearRetestMs(-7))
    }

    @Test
    fun retestDelayMs() {
        val expected = listOf(2.minutes, 4.minutes, 8.minutes, 16.minutes, 30.minutes, 30.minutes)
        assertEquals(expected.map { it.ms }, (0..5).map { LaneRules.retestDelayMs(it) })
        for (n in listOf(11, 40, Int.MAX_VALUE - 3)) assertEquals("tries $n", 30.minutes.ms, LaneRules.retestDelayMs(n))
        for (n in listOf(-9, Int.MIN_VALUE + 5)) assertEquals("tries $n", 2.minutes.ms, LaneRules.retestDelayMs(n))
    }

    @Test
    fun worthPing() {
        for (net in Carrier.entries) {
            for (hotspot in listOf(true, false)) {
                val expected = net != Carrier.Offline || hotspot
                assertEquals("$net hotspot=$hotspot", expected, LaneRules.worthPing(net, hotspot))
            }
        }
    }

    // ---- sharesSubnet ----

    @Test
    fun sameSubnetExamples() {
        assertTrue(LaneRules.sharesSubnet(listOf("172.16.40.11" to 24), listOf("172.16.40.250")))
        assertFalse(LaneRules.sharesSubnet(listOf("172.16.40.11" to 24), listOf("172.16.41.250")))
        assertTrue(LaneRules.sharesSubnet(listOf("10.66.3.4" to 16), listOf("10.66.150.9")))
        assertFalse(LaneRules.sharesSubnet(listOf("10.66.3.4" to 24), listOf("10.66.150.9")))
        assertFalse(LaneRules.sharesSubnet(listOf("10.66.3.4" to 32), listOf("10.66.3.4")))
        assertFalse(LaneRules.sharesSubnet(listOf("garbage" to 24), listOf("172.16.40.250")))
    }

    @Test
    fun sameSubnetEdges() {
        // /31 doesn't count, /30 does
        assertFalse(LaneRules.sharesSubnet(listOf("10.20.30.41" to 31), listOf("10.20.30.40")))
        assertTrue(LaneRules.sharesSubnet(listOf("10.20.30.41" to 30), listOf("10.20.30.43")))
        // /8 counts, /7 doesn't, even for addresses that agree on their first 8 bits
        assertTrue(LaneRules.sharesSubnet(listOf("11.1.2.3" to 8), listOf("11.250.0.7")))
        assertFalse(LaneRules.sharesSubnet(listOf("11.1.2.3" to 7), listOf("11.250.0.7")))
        // nothing on one side
        assertFalse(LaneRules.sharesSubnet(listOf("172.16.40.11" to 24), listOf()))
        assertFalse(LaneRules.sharesSubnet(listOf(), listOf("172.16.40.11")))
        // only IPv4 counts
        assertFalse(LaneRules.sharesSubnet(listOf("fe80::9" to 24), listOf("fe80::10")))
        // trimmed, and other entries ignored
        assertTrue(LaneRules.sharesSubnet(listOf(" 172.16.40.11 " to 24), listOf("::1", "???", " 172.16.40.99 ")))
        // a part over 255, and three parts, are not IPv4
        assertFalse(LaneRules.sharesSubnet(listOf("172.16.40.256" to 24), listOf("172.16.40.1")))
        assertFalse(LaneRules.sharesSubnet(listOf("172.16.40.5" to 24), listOf("172.16.40")))
        // high bit set: no sign trouble
        assertTrue(LaneRules.sharesSubnet(listOf("230.4.5.6" to 8), listOf("230.77.0.1")))
        assertFalse(LaneRules.sharesSubnet(listOf("230.4.5.6" to 8), listOf("231.4.5.6")))
        // one counted entry among uncounted ones is enough
        assertTrue(LaneRules.sharesSubnet(listOf("172.16.5.5" to 31, "10.88.1.1" to 16), listOf("10.88.200.3")))
    }

    // ---- sortOut ----

    private fun sort(e: Throwable) = LaneRules.sortOut(e)
    private fun verdict(e: Throwable) = LaneRules.sortOut(e).first

    @Test
    fun classifySpecExamples() {
        // the spec's kinds of failure, in values of our own
        assertEquals(
            DialResult.Rejected to null,
            sort(ConnectException("connect to /10.30.0.8:50443 failed after 12ms: ECONNREFUSED (Connection refused)")),
        )
        assertEquals(DialResult.TooSlow to null, sort(SocketTimeoutException("socket stalled")))
        assertEquals(DialResult.TooSlow to null, sort(SocketTimeoutException("failed to connect to /10.30.0.8 (port 50443) after 2500ms")))
        assertEquals(DialResult.NoRoute to null, sort(ConnectException("sendto failed: destination unreachable")))
        assertEquals(
            DialResult.AnchorWrong to null,
            sort(SSLException("TLS alert").apply { initCause(CertificateException("pinned certificate: Wrong")) }),
        )
        assertEquals(
            DialResult.BadTls to "Remote host terminated the handshake",
            sort(SSLHandshakeException("Remote host terminated the handshake")),
        )
        assertEquals(DialResult.Shut to "connection reset", sort(IOException("Connection reset while reading")))
        assertEquals(DialResult.Broke to "UnsupportedOperationException: nope", sort(UnsupportedOperationException("nope")))
    }

    @Test
    fun classifyPin() {
        assertEquals(DialResult.AnchorWrong to null, sort(CertificateException("TLS: pinned certificate: Wrong")))
        assertEquals(DialResult.AnchorStale to null, sort(CertificateException("pinned certificate: Expired since May")))
        // Missing is not a pin verdict: such a CertificateException is just a failure
        assertEquals(DialResult.Broke, verdict(CertificateException("pinned certificate: Missing (no pin stored)")))
        // the first matching one down the chain decides
        assertEquals(
            DialResult.AnchorStale,
            verdict(CertificateException("pinned certificate: Expired!", CertificateException("pinned certificate: Wrong!"))),
        )
        assertEquals(
            DialResult.AnchorWrong,
            verdict(CertificateException("pinned certificate: Missing!", CertificateException("pinned certificate: Wrong!"))),
        )
        // only a CertificateException counts
        assertEquals(DialResult.Broke, verdict(SecurityException("pinned certificate: Wrong")))
        // the pin text's case matters
        assertEquals(DialResult.Broke, verdict(CertificateException("PINNED CERTIFICATE: WRONG")))
        // a subclass counts
        assertEquals(DialResult.AnchorWrong, verdict(CertificateNotYetValidException("pinned certificate: Wrong")))
    }

    @Test
    fun classifyPinBeyondEightIsNotSeen() {
        fun wrapped(layers: Int): Throwable {
            var e: Throwable = CertificateException("pinned certificate: Expired")
            for (i in 1..layers) e = IllegalStateException("layer $i", e)
            return e
        }
        assertEquals(DialResult.Broke, verdict(wrapped(8))) // ninth in the chain: not seen
        assertEquals(DialResult.AnchorStale, verdict(wrapped(7))) // eighth: seen
    }

    @Test
    fun classifyEachBranch() {
        // NoDns
        assertEquals(DialResult.NoDns to null, sort(IllegalStateException(UnknownHostException("nas.home.arpa"))))
        assertEquals(DialResult.NoDns to null, sort(UnknownHostException("operation refused")))
        // NoRoute, by class or by the word
        assertEquals(DialResult.NoRoute to null, sort(NoRouteToHostException("No route to host")))
        assertEquals(DialResult.NoRoute to null, sort(NoRouteToHostException()))
        assertEquals(DialResult.NoRoute to null, sort(IllegalStateException("network Unreachable, refused")))
        // Rejected, from a cause's message
        assertEquals(DialResult.Rejected to null, sort(IOException("io", IOException("Refused by peer"))))
        // Shut
        assertEquals(DialResult.Shut to "connection reset", sort(IOException("write failed: BROKEN PIPE")))
        assertEquals(DialResult.Shut to "connection reset", sort(IllegalStateException("w", SocketException("Connection Reset"))))
        // TooSlow: by class, by "timed out", by exactly "timeout"
        assertEquals(DialResult.TooSlow to null, sort(SocketTimeoutException()))
        assertEquals(DialResult.TooSlow to null, sort(IOException("connect timed out")))
        assertEquals(DialResult.TooSlow to null, sort(IOException("Timeout")))
        assertEquals(DialResult.Broke, verdict(IOException("timeout!"))) // not exactly "timeout"
        // a ConnectException with nothing else to say
        assertEquals(DialResult.NoRoute to null, sort(ConnectException("connect failed")))
        assertEquals(DialResult.NoRoute to null, sort(ConnectException()))
        // BadTls: e's own message, at most 80 characters, null without one
        assertEquals(DialResult.BadTls to "z".repeat(80), sort(SSLException("z".repeat(81))))
        assertEquals(DialResult.BadTls to null, sort(SSLProtocolException(null)))
        assertEquals(DialResult.BadTls to "wrapper text", sort(IllegalStateException("wrapper text", SSLProtocolException("deep"))))
        // Broke: the class's simple name and the message, at most 100 characters
        assertEquals(DialResult.Broke to "UnsupportedOperationException: ", sort(UnsupportedOperationException()))
        val long = sort(ArithmeticException("q".repeat(150)))
        assertEquals(DialResult.Broke, long.first)
        assertEquals(100, long.second!!.length)
        assertTrue(long.second!!.startsWith("ArithmeticException: qqq"))
    }

    @Test
    fun classifyOrderOfBranches() {
        // name beats unreachable, unreachable beats refused, refused beats reset, reset beats timeout,
        // timeout beats ConnectException, ConnectException beats SSLException
        assertEquals(DialResult.NoDns, verdict(UnknownHostException("host unreachable")))
        assertEquals(DialResult.NoRoute, verdict(IllegalStateException("peer refused", NoRouteToHostException("gone"))))
        assertEquals(DialResult.Rejected, verdict(IOException("broken pipe, then refused")))
        assertEquals(DialResult.Shut, verdict(SocketTimeoutException("broken pipe")))
        assertEquals(DialResult.TooSlow, verdict(ConnectException("connect timed out")))
        assertEquals(DialResult.NoRoute, verdict(SSLException("tls", ConnectException("conn"))))
    }

    @Test
    fun classifySelfCauseAndLongChainsEnd() {
        val selfish = object : IllegalStateException("loopy") {
            override val cause: Throwable get() = this
        }
        assertEquals(DialResult.Broke, verdict(selfish))
        val first = IllegalArgumentException("first")
        val second = IllegalArgumentException("second", first)
        first.initCause(second) // a loop of two
        assertEquals(DialResult.Broke to "IllegalArgumentException: first", sort(first))
    }

    // ---- gravest ----

    @Test
    fun worstEachPosition() {
        val graveFirst = listOf(
            DialResult.AnchorWrong, DialResult.AnchorStale, DialResult.Rejected, DialResult.BadTls, DialResult.BadHttp,
            DialResult.NoRoute, DialResult.TooSlow, DialResult.NoDns, DialResult.Broke,
        )
        val others = DialResult.entries - graveFirst.toSet()
        assertEquals(setOf(DialResult.Fine, DialResult.Shut, DialResult.Passed, DialResult.Note), others.toSet())
        graveFirst.forEachIndexed { i, expected ->
            // it and every milder one, with the others mixed in front, in an order that isn't the ranking
            val milder = graveFirst.subList(i, graveFirst.size)
            val mixed = others + milder.drop(1) + expected
            assertEquals("position $i", expected, LaneRules.gravest(mixed))
            assertEquals("position $i alone", expected, LaneRules.gravest(listOf(expected)))
        }
        assertNull(LaneRules.gravest(setOf()))
        assertNull(LaneRules.gravest(others.toSet()))
    }

    // ---- addressesToTry ----

    @Test
    fun candidatesExample() {
        val c = LaneRules.addressesToTry(listOf("10.30.0.8", "10.30.0.8 ", "fd12:3456::9"), listOf("172.27.5.1"))
        assertEquals(255, c.size)
        assertEquals(listOf("10.30.0.8", "fd12:3456::9", "172.27.5.2"), c.take(3))
        assertEquals("172.27.5.254", c.last())
        assertEquals((2..254).map { "172.27.5.$it" }, c.drop(2))
        assertFalse("172.27.5.1" in c)
    }

    @Test
    fun candidatesTwoHotspotsExactly300() {
        val c = LaneRules.addressesToTry(listOf(), listOf("10.42.0.1", "192.168.137.1"))
        assertEquals(LaneRules.MOST_ADDRESSES, c.size)
        assertEquals((2..254).map { "10.42.0.$it" }, c.take(253))
        assertEquals((2..48).map { "192.168.137.$it" }, c.drop(253))
    }

    @Test
    fun candidatesBadGatewayAndEmpty() {
        assertEquals(listOf<String>(), LaneRules.addressesToTry(listOf(), listOf("gateway.local")))
        assertEquals(listOf<String>(), LaneRules.addressesToTry(listOf(), listOf()))
        // a gateway at the top of its /24: every other host, 1 to 253
        assertEquals((1..253).map { "172.27.9.$it" }, LaneRules.addressesToTry(listOf(), listOf("172.27.9.254")))
    }

    @Test
    fun candidatesKnownAddressFromAHotspotKeepsItsFirstPlace() {
        val c = LaneRules.addressesToTry(listOf("10.42.0.17"), listOf("10.42.0.129"))
        assertEquals("10.42.0.17", c.first())
        assertEquals(253, c.size)
        assertEquals(1, c.count { it == "10.42.0.17" })
        assertFalse("10.42.0.129" in c)
    }

    // ---- urlFor ----

    @Test
    fun baseOfExamples() {
        val cases = listOf(
            Triple("10.30.0.8", 50443, "https://10.30.0.8:50443"),
            Triple("fd12:3456::9%en0", 50443, "https://[fd12:3456::9]:50443"),
            Triple("  fe80::77  ", 2, "https://[fe80::77]:2"),
            Triple("[fd12::a]", 50443, "https://[fd12::a]:50443"),
            Triple("studio.local", 9443, "https://studio.local:9443"),
            Triple("172.27.5.9%wlan1", 50443, "https://172.27.5.9:50443"),
        )
        for ((address, port, expected) in cases) assertEquals(expected, LaneRules.urlFor(address, port))
    }

    // ---- URLs ----

    @Test
    fun hostOf() {
        assertEquals("fe80::ab", LaneRules.normalHost(" [FE80::AB] "))
        assertEquals("studio.lan.test", LaneRules.normalHost("Studio.LAN.Test"))
        assertEquals("[y.z]", LaneRules.normalHost("[[y.z]]")) // only one of each removed
        assertEquals("", LaneRules.normalHost(" [] "))
    }

    @Test
    fun originOf() {
        val studio = LaneRules.Site("https", "studio.lan.test", 443)
        assertEquals(studio, LaneRules.siteOf("https://Studio.LAN.test:443"))
        assertEquals(studio, LaneRules.siteOf("https://studio.lan.test/a/b"))
        assertEquals(LaneRules.siteOf("https://Studio.LAN.test:443"), LaneRules.siteOf("https://studio.lan.test/a/b"))
        assertEquals(LaneRules.Site("https", "fd12::a", 50443), LaneRules.siteOf("https://[FD12::A]:50443/"))
        assertEquals(LaneRules.Site("http", "nas", 80), LaneRules.siteOf("  Http://nas  "))
        assertEquals(LaneRules.Site("ws", "nas", 80), LaneRules.siteOf("ws://nas/feed"))
        assertEquals(LaneRules.Site("wss", "nas", 443), LaneRules.siteOf("wss://nas/feed"))
        assertEquals(LaneRules.Site("gopher", "nas", -1), LaneRules.siteOf("gopher://nas/1"))
        for (bad in listOf("two words", "/only/a/path", "mailto:someone@nas", "   ", "wss://")) {
            assertNull(bad, LaneRules.siteOf(bad))
        }
    }

    @Test
    fun sameSite() {
        assertTrue(LaneRules.sameSite("https://Studio.LAN.test:443", "https://studio.lan.test/p"))
        assertTrue(LaneRules.sameSite("https://[FE80::AB]:50443/a", "https://[fe80::ab]:50443/b?q#f"))
        assertTrue(LaneRules.sameSite("http://nas:80/", "http://nas"))
        assertFalse(LaneRules.sameSite("https://nas", "wss://nas"))
    }

    @Test
    fun rebaseExamples() {
        assertEquals(
            "https://10.30.0.8:50443/docs/Q_7/read%20me.txt?lang=en#s2",
            LaneRules.moveTo("https://studio.lan.test:9443/docs/Q_7/read%20me.txt?lang=en#s2", "https://10.30.0.8:50443"),
        )
        assertEquals(
            "https://studio.lan.test:9443/api/feed/f9/live?token=z",
            LaneRules.moveTo("/api/feed/f9/live?token=z", "https://studio.lan.test:9443"),
        )
        assertEquals("https://10.30.0.8:50443/", LaneRules.moveTo("https://10.30.0.8:50443", "https://10.30.0.8:50443"))
        // a base ending in '/' gives no double slash
        assertEquals("https://10.30.0.8:50443/b", LaneRules.moveTo("https://y/b", "https://10.30.0.8:50443/"))
        assertEquals("https://10.30.0.8:50443/b", LaneRules.moveTo("https://y/b", "https://10.30.0.8:50443//"))
    }

    @Test
    fun rebaseEdges() {
        assertEquals("two words here", LaneRules.moveTo("two words here", "https://nas"))
        assertEquals("https://nas/?k=%41", LaneRules.moveTo("https://y?k=%41", "https://nas"))
        assertEquals("https://nas/#frag", LaneRules.moveTo("https://y#frag", "https://nas"))
        assertEquals("https://nas/r?", LaneRules.moveTo("https://y/r?", "https://nas"))
        assertEquals("https://nas/c%2Fd?v=%3D#%25", LaneRules.moveTo(" https://y/c%2Fd?v=%3D#%25 ", "https://nas"))
    }

    // ---- isListener ----

    @Test
    fun isListenerExamples() {
        val addresses = listOf("10.30.0.8", "fd12::9")
        val port = 50443
        assertTrue(LaneRules.isListener("https://10.30.0.8:50443", addresses, port))
        assertTrue(LaneRules.isListener("https://[fd12::9]:50443/", addresses, port))
        for (u in listOf(
            "https://10.30.0.8:50444", // another port
            "http://10.30.0.8:50443", // http
            "https://10.30.0.9:50443", // another host
            "http://10.0.3.2:9443", // neither
            "https://studio.lan.test:50443", // a name
        )) assertFalse(u, LaneRules.isListener(u, addresses, port))
    }

    @Test
    fun isListenerZonesCaseAndBrackets() {
        assertTrue(LaneRules.isListener("https://[FE80::AB]:50443", listOf(" fe80::ab%en0 "), 50443))
        assertTrue(LaneRules.isListener("https://[fd12::9]:50443", listOf("[fd12::9]"), 50443))
        assertTrue(LaneRules.isListener("HTTPS://10.30.0.8:50443/z?w", listOf("10.30.0.8"), 50443))
        // no port in the URL: https's own, 443
        assertTrue(LaneRules.isListener("https://10.30.0.8", listOf("10.30.0.8"), 443))
    }
}
