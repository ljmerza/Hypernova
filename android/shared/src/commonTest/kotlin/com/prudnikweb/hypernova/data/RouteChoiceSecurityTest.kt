@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.prudnikweb.hypernova.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException

/** One or more tests per rule of SPEC.md's SECURITY section. */
class RouteChoiceSecurityTest {

    // ---- rule 1: only the addresses given, and the hotspots' own /24s ----

    /** Everything allowed: the given addresses (trimmed) and the other hosts of each valid gateway's /24. */
    private fun allowed(known: List<String>, gateways: List<String>): Set<String> {
        val out = known.map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()
        for (g in gateways) {
            val p = g.trim().split('.')
            if (p.size != 4 || p.any { s -> s.isEmpty() || s.length > 3 || !s.all { it in '0'..'9' } || s.toInt() > 255 }) continue
            val net = p.take(3).joinToString(".") { it.toInt().toString() }
            for (h in 1..254) if (h != p[3].toInt()) out.add("$net.$h")
        }
        return out
    }

    private fun assertOnlyAllowed(known: List<String>, gateways: List<String>) {
        val c = RoutePolicy.candidates(known, gateways)
        val ok = allowed(known, gateways)
        for (a in c) assertTrue("unexpected candidate $a", a in ok)
        assertEquals("duplicates in $c", c.size, c.toSet().size)
        assertTrue(c.size <= RoutePolicy.MAX_CANDIDATES)
        // A gateway is only ever there because it was handed in as known, never from its own sweep.
        for (g in gateways) if (known.none { it.trim() == g.trim() }) assertFalse("gateway $g is a candidate", g.trim() in c)
    }

    @Test
    fun rule1_candidatesAreOnlyKnownAndHotspotSubnets() {
        assertOnlyAllowed(listOf("192.168.1.20", " 192.168.1.20", "fd7a:115c::1"), listOf("192.168.43.1"))
        assertOnlyAllowed(listOf("10.0.0.5"), emptyList())
        assertEquals(listOf("10.0.0.5"), RoutePolicy.candidates(listOf("10.0.0.5"), emptyList()))
    }

    @Test
    fun rule1_blankAndDuplicatedKnownAddresses() {
        val c = RoutePolicy.candidates(listOf("", "   ", "a", " a ", "a\t", "b"), emptyList())
        assertEquals(listOf("a", "b"), c)
        assertEquals(emptyList<String>(), RoutePolicy.candidates(listOf(" ", ""), emptyList()))
    }

    @Test
    fun rule1_malformedGatewaysAddNothing() {
        val bad = listOf(
            "not-an-address", "", " ", "192.168.43", "192.168.43.1.5", "192.168.43.256", "192.168.-1.1",
            "192.168.43.x", "fd00::1", "192..43.1", "1234.1.1.1", "192.168.43.1/24", "mac.example.com",
            "١٩٢.168.43.1", // non-ASCII digits
        )
        for (g in bad) {
            assertEquals("gateway '$g'", listOf("10.0.0.5"), RoutePolicy.candidates(listOf("10.0.0.5"), listOf(g)))
        }
    }

    @Test
    fun rule1_neverTheGatewayNeverTwiceNeverOverCap() {
        val gws = listOf("192.168.43.1", "192.168.43.1", "172.20.10.1", "10.9.8.7")
        val known = listOf("192.168.43.5", "192.168.43.1", "x")
        val c = RoutePolicy.candidates(known, gws)
        assertEquals(RoutePolicy.MAX_CANDIDATES, c.size)
        assertEquals(c.size, c.toSet().size)
        // The gateway itself was in known, so it is there as given; but never added from its own /24 sweep.
        assertEquals(1, c.count { it == "192.168.43.1" })
        assertFalse("172.20.10.1" in c)
        assertOnlyAllowed(known, gws)
        val c2 = RoutePolicy.candidates(emptyList(), gws)
        assertFalse("192.168.43.1" in c2)
        assertFalse("172.20.10.1" in c2)
        assertOnlyAllowed(emptyList(), gws)
    }

    @Test
    fun rule1_moreKnownThanTheCapKeepsTheFirst() {
        val known = (1..500).map { "k$it" }
        val c = RoutePolicy.candidates(known, listOf("192.168.43.1"))
        assertEquals(known.take(300), c)
    }

    @Test
    fun rule1_nothingOutsideTheGatewaysOwnSlash24() {
        val c = RoutePolicy.candidates(emptyList(), listOf("192.168.43.77"))
        assertEquals(253, c.size)
        assertTrue(c.all { it.startsWith("192.168.43.") })
        assertFalse("192.168.43.0" in c)
        assertFalse("192.168.43.255" in c)
        assertFalse("192.168.43.77" in c)
    }

    // ---- rule 2: the local listener is https, always ----

    @Test
    fun rule2_baseOfIsAlwaysHttps() {
        val inputs = listOf(
            "192.168.1.20", "fd7a:115c::1%wlan0", "fe80::1", "[fd00::5]", " 10.0.0.1 ", "", "http://evil",
            "mac.example.com", "%", "::", "a b", "HTTP://x",
        )
        for (a in inputs) for (port in listOf(47323, 1, 65535, 0, -1)) {
            val b = RoutePolicy.baseOf(a, port)
            assertTrue("baseOf('$a') = $b", b.startsWith("https://"))
        }
    }

    @Test
    fun rule2_noFunctionProducesHttpFromHttpsOrAddresses() {
        val ch = RouteChooser("https://mac.example.com:47321", 47323)
        ch.settle("192.168.1.20")
        assertTrue(ch.base.startsWith("https://"))
        ch.settle("fe80::1%wlan0", lanPort = 47000)
        assertEquals("https://[fe80::1]:47000", ch.base)
        assertTrue(RoutePolicy.rebase("http://x/p?q", "https://192.168.1.20:47323").startsWith("https://"))
    }

    // ---- rule 3: a base URL counts as the listener only exactly ----

    @Test
    fun rule3_isListenerOnlyExactly() {
        val a = listOf("192.168.1.48", "fd00::1")
        assertTrue(RoutePolicy.isListener("https://192.168.1.48:47323", a, 47323))
        assertTrue(RoutePolicy.isListener("https://[fd00::1]:47323/", a, 47323))
        assertFalse("http", RoutePolicy.isListener("http://192.168.1.48:47323", a, 47323))
        assertFalse("wss", RoutePolicy.isListener("wss://192.168.1.48:47323", a, 47323))
        assertFalse("port", RoutePolicy.isListener("https://192.168.1.48:47321", a, 47323))
        assertFalse("default port", RoutePolicy.isListener("https://192.168.1.48", a, 47323))
        assertFalse("host", RoutePolicy.isListener("https://192.168.1.49:47323", a, 47323))
        assertFalse("name", RoutePolicy.isListener("https://mac.example.com:47323", a, 47323))
        assertFalse("prefix", RoutePolicy.isListener("https://192.168.1.4:47323", a, 47323))
        assertFalse("suffix", RoutePolicy.isListener("https://192.168.1.48.evil.com:47323", a, 47323))
        assertFalse("unparsable", RoutePolicy.isListener("https://192.168.1.48:47323/a b", a, 47323))
        assertFalse("unparsable2", RoutePolicy.isListener("::::", a, 47323))
        assertFalse("empty", RoutePolicy.isListener("", a, 47323))
        assertFalse("no addresses", RoutePolicy.isListener("https://192.168.1.48:47323", emptyList(), 47323))
        assertFalse("blank address", RoutePolicy.isListener("https://192.168.1.48:47323", listOf("", " "), 47323))
        assertFalse(RoutePolicy.isListener("http://10.0.2.2:47321", a, 47323))
    }

    // ---- rule 4: same origin means scheme, host and port ----

    @Test
    fun rule4_sameOriginNeedsAllThree() {
        val p = "https://192.168.1.20:47323/p/x"
        assertTrue(RoutePolicy.sameOrigin(p, "https://192.168.1.20:47323/other?q=1"))
        assertFalse("scheme", RoutePolicy.sameOrigin(p, "http://192.168.1.20:47323/p/x"))
        assertFalse("host", RoutePolicy.sameOrigin(p, "https://192.168.1.21:47323/p/x"))
        assertFalse("port", RoutePolicy.sameOrigin(p, "https://192.168.1.20:47324/p/x"))
        assertFalse("default port", RoutePolicy.sameOrigin(p, "https://192.168.1.20/p/x"))
        assertFalse("unparsable", RoutePolicy.sameOrigin(p, "https://192.168.1.20:47323/a b"))
        assertFalse("unparsable both", RoutePolicy.sameOrigin("a b", "a b"))
        assertFalse("no host", RoutePolicy.sameOrigin("file:/x", "file:/x"))
        assertFalse("relative", RoutePolicy.sameOrigin("/x", "/x"))
        assertFalse("http default vs https default", RoutePolicy.sameOrigin("http://h", "https://h"))
        assertFalse("http:443 vs https", RoutePolicy.sameOrigin("http://h:443", "https://h"))
    }

    // ---- rule 5: no fingerprint, no listener ----

    @Test
    fun rule5_parseNeedsA64HexFingerprint() {
        val good = "AB".repeat(32)
        assertEquals(good.lowercase(), LanInfo.parse(JSONObject().put("fingerprint", good))!!.fingerprint)
        assertNull("missing", LanInfo.parse(JSONObject().put("port", 47323)))
        assertNull("null", LanInfo.parse(JSONObject("{\"fingerprint\":null}")))
        assertNull("short", LanInfo.parse(JSONObject().put("fingerprint", "ab".repeat(31) + "a")))
        assertNull("long", LanInfo.parse(JSONObject().put("fingerprint", "ab".repeat(32) + "a")))
        assertNull("non-hex", LanInfo.parse(JSONObject().put("fingerprint", "ag".repeat(32))))
        assertNull("colons", LanInfo.parse(JSONObject().put("fingerprint", List(32) { "ab" }.joinToString(":"))))
        assertNull("spaces", LanInfo.parse(JSONObject().put("fingerprint", " " + "ab".repeat(32))))
        assertNull("number", LanInfo.parse(JSONObject().put("fingerprint", 12345)))
        assertNull("empty", LanInfo.parse(JSONObject().put("fingerprint", "")))
        assertNull("null object", LanInfo.parse(null))
    }

    // ---- rule 6: a pin refusal is recognised as one ----

    @Test
    fun rule6_pinRefusalRecognisedWrappedTwice() {
        val wrong = RuntimeException("io", SSLHandshakeException("handshake failed").apply {
            initCause(CertificateException("pinned certificate: Wrong"))
        })
        assertEquals(ConnResult.PinWrong to null, RoutePolicy.classify(wrong))
        val expired = IllegalStateException("x", RuntimeException("connection reset", CertificateException("pinned certificate: Expired")))
        assertEquals(ConnResult.PinExpired to null, RoutePolicy.classify(expired))
    }

    @Test
    fun rule6_pinRefusalBeatsOtherWords() {
        val e = java.net.ConnectException("Connection refused timed out unreachable").apply {
            initCause(CertificateException("pinned certificate: Wrong"))
        }
        assertEquals(ConnResult.PinWrong, RoutePolicy.classify(e).first)
    }

    // ---- rule 7: only an answer is an answer ----

    @Test
    fun rule7_chooseNeverReturnsFalseThrowingOrLateProbe() = runTest {
        val r = RoutePolicy.choose(listOf("false", "throws", "late", "cancels"), timeoutMs = 1_000) { c ->
            when (c) {
                "false" -> false
                "throws" -> throw IllegalStateException("boom")
                "late" -> { delay(1_001); true }
                else -> throw kotlinx.coroutines.CancellationException("own")
            }
        }
        assertNull(r)
    }

    @Test
    fun rule7_chooseReturnsOnlyTheAnsweringOne() = runTest {
        val r = RoutePolicy.choose(listOf("false", "throws", "late", "ok"), timeoutMs = 1_000) { c ->
            when (c) {
                "false" -> false
                "throws" -> throw IllegalStateException("boom")
                "late" -> { delay(1_500); true }
                else -> { delay(900); true }
            }
        }
        assertEquals("ok", r)
    }

    @Test
    fun rule7_nothingAfterTheOverallTime() = runTest {
        // A probe that ignores its own timeout (it never suspends cancellably) cannot win after the round ends.
        val start = testScheduler.currentTime
        val r = RoutePolicy.choose(listOf("a"), timeoutMs = 100) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { delay(10_000) }
            true
        }
        assertNull(r)
        assertTrue(testScheduler.currentTime - start >= 10_000)
    }

    @Test
    fun rule7_roundEndsWithinItsOverallTime() = runTest {
        val start = testScheduler.currentTime
        val r = RoutePolicy.choose(List(10) { "h$it" }, timeoutMs = 100, parallel = 5) { delay(1_000_000); true }
        assertNull(r)
        assertTrue(testScheduler.currentTime - start <= 2 * 100 + 500)
    }

    @Test
    fun rule7_settleOnlyFromAnswered() {
        val all = RouteKind.entries.toList()
        val sets = listOf(emptySet(), setOf(RouteKind.Local), setOf(RouteKind.Remote), all.toSet())
        for (wait in listOf(true, false)) for (dem in sets) for (ans in sets) for (pend in sets) {
            val s = RoundJudge(waitForLocal = wait, demoted = dem).settle(answered = ans, pending = pend)
            if (ans.isEmpty()) assertNull(s)
            if (s != null) assertTrue("$s not in $ans", s in ans)
        }
    }

    // ---- rule 8: nothing secret in the words ----

    @Test
    fun rule8_wordsHoldNoFingerprintOrUrl() {
        val fp = "ab".repeat(32)
        val rep = RouteReport(
            at = 1L, net = NetKind.Wifi, near = true,
            tries = listOf(
                RouteTry(RouteKind.Local, ConnResult.PinWrong, target = "192.168.1.20:47323", ms = 12),
                RouteTry(RouteKind.Remote, ConnResult.Timeout, target = "mac.example.com:47321/secret?token=$fp", ms = 4000),
            ),
            winner = null,
        )
        for (up in listOf(true, false)) {
            val s = RouteWords.summary(rep, up)
            assertFalse(s.contains(fp))
            assertFalse(s.contains("secret"))
            assertFalse(s.contains("192.168"))
            assertFalse(s.contains("mac.example"))
            assertFalse(s.contains("://"))
        }
        for (r in ConnResult.entries) assertFalse(RouteWords.result(r).contains("://"))
    }

    @Test
    fun rule8_classifyDetailOnlyFromFixedWordsOrTheExceptionsOwnMessage() {
        val withUrlCause = RuntimeException("connection reset", RuntimeException("https://x/secret?token=abc"))
        assertEquals(ConnResult.Closed to "connection reset", RoutePolicy.classify(withUrlCause))
        // A cause's message never reaches the detail: only e's own.
        val tls = javax.net.ssl.SSLException("short", RuntimeException("https://x/secret?token=abc"))
        assertEquals(ConnResult.Tls to "short", RoutePolicy.classify(tls))
        val failed = IllegalStateException(null, RuntimeException("https://x/secret?token=abc"))
        assertEquals(ConnResult.Failed to "IllegalStateException: ", RoutePolicy.classify(failed))
        val pin = SSLHandshakeException("handshake failed").apply { initCause(CertificateException("pinned certificate: Wrong $SECRET")) }
        assertNull(RoutePolicy.classify(pin).second)
        // and it is short
        assertTrue(RoutePolicy.classify(IllegalStateException("x".repeat(500))).second!!.length <= 100)
        assertTrue(RoutePolicy.classify(javax.net.ssl.SSLException("x".repeat(500))).second!!.length <= 80)
    }

    private companion object {
        const val SECRET = "0123456789abcdef"
    }
}
