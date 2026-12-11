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
        val c = LaneRules.addressesToTry(known, gateways)
        val ok = allowed(known, gateways)
        for (a in c) assertTrue("unexpected candidate $a", a in ok)
        assertEquals("duplicates in $c", c.size, c.toSet().size)
        assertTrue(c.size <= LaneRules.MOST_ADDRESSES)
        // A gateway is only ever there because it was handed in as known, never from its own sweep.
        for (g in gateways) if (known.none { it.trim() == g.trim() }) assertFalse("gateway $g is a candidate", g.trim() in c)
    }

    @Test
    fun rule1_candidatesAreOnlyKnownAndHotspotSubnets() {
        assertOnlyAllowed(listOf("192.168.1.20", " 192.168.1.20", "fd7a:115c::1"), listOf("192.168.43.1"))
        assertOnlyAllowed(listOf("10.0.0.5"), emptyList())
        assertEquals(listOf("10.0.0.5"), LaneRules.addressesToTry(listOf("10.0.0.5"), emptyList()))
    }

    @Test
    fun rule1_blankAndDuplicatedKnownAddresses() {
        val c = LaneRules.addressesToTry(listOf("", "   ", "a", " a ", "a\t", "b"), emptyList())
        assertEquals(listOf("a", "b"), c)
        assertEquals(emptyList<String>(), LaneRules.addressesToTry(listOf(" ", ""), emptyList()))
    }

    @Test
    fun rule1_malformedGatewaysAddNothing() {
        val bad = listOf(
            "not-an-address", "", " ", "192.168.43", "192.168.43.1.5", "192.168.43.256", "192.168.-1.1",
            "192.168.43.x", "fd00::1", "192..43.1", "1234.1.1.1", "192.168.43.1/24", "mac.example.com",
            "١٩٢.168.43.1", // non-ASCII digits
        )
        for (g in bad) {
            assertEquals("gateway '$g'", listOf("10.0.0.5"), LaneRules.addressesToTry(listOf("10.0.0.5"), listOf(g)))
        }
    }

    @Test
    fun rule1_neverTheGatewayNeverTwiceNeverOverCap() {
        val gws = listOf("192.168.43.1", "192.168.43.1", "172.20.10.1", "10.9.8.7")
        val known = listOf("192.168.43.5", "192.168.43.1", "x")
        val c = LaneRules.addressesToTry(known, gws)
        assertEquals(LaneRules.MOST_ADDRESSES, c.size)
        assertEquals(c.size, c.toSet().size)
        // The gateway itself was in known, so it is there as given; but never added from its own /24 sweep.
        assertEquals(1, c.count { it == "192.168.43.1" })
        assertFalse("172.20.10.1" in c)
        assertOnlyAllowed(known, gws)
        val c2 = LaneRules.addressesToTry(emptyList(), gws)
        assertFalse("192.168.43.1" in c2)
        assertFalse("172.20.10.1" in c2)
        assertOnlyAllowed(emptyList(), gws)
    }

    @Test
    fun rule1_moreKnownThanTheCapKeepsTheFirst() {
        val known = (1..500).map { "k$it" }
        val c = LaneRules.addressesToTry(known, listOf("192.168.43.1"))
        assertEquals(known.take(300), c)
    }

    @Test
    fun rule1_nothingOutsideTheGatewaysOwnSlash24() {
        val c = LaneRules.addressesToTry(emptyList(), listOf("192.168.43.77"))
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
            val b = LaneRules.urlFor(a, port)
            assertTrue("urlFor('$a') = $b", b.startsWith("https://"))
        }
    }

    @Test
    fun rule2_noFunctionProducesHttpFromHttpsOrAddresses() {
        val ch = LaneChooser("https://mac.example.com:47321", 47323)
        ch.fix("192.168.1.20")
        assertTrue(ch.url.startsWith("https://"))
        ch.fix("fe80::1%wlan0", lanPort = 47000)
        assertEquals("https://[fe80::1]:47000", ch.url)
        assertTrue(LaneRules.moveTo("http://x/p?q", "https://192.168.1.20:47323").startsWith("https://"))
    }

    // ---- rule 3: a base URL counts as the listener only exactly ----

    @Test
    fun rule3_isListenerOnlyExactly() {
        val a = listOf("192.168.1.30", "fd00::1")
        assertTrue(LaneRules.isListener("https://192.168.1.30:47323", a, 47323))
        assertTrue(LaneRules.isListener("https://[fd00::1]:47323/", a, 47323))
        assertFalse("http", LaneRules.isListener("http://192.168.1.30:47323", a, 47323))
        assertFalse("wss", LaneRules.isListener("wss://192.168.1.30:47323", a, 47323))
        assertFalse("port", LaneRules.isListener("https://192.168.1.30:47321", a, 47323))
        assertFalse("default port", LaneRules.isListener("https://192.168.1.30", a, 47323))
        assertFalse("host", LaneRules.isListener("https://192.168.1.49:47323", a, 47323))
        assertFalse("name", LaneRules.isListener("https://mac.example.com:47323", a, 47323))
        assertFalse("prefix", LaneRules.isListener("https://192.168.1.3:47323", a, 47323))
        assertFalse("suffix", LaneRules.isListener("https://192.168.1.30.evil.com:47323", a, 47323))
        assertFalse("unparsable", LaneRules.isListener("https://192.168.1.30:47323/a b", a, 47323))
        assertFalse("unparsable2", LaneRules.isListener("::::", a, 47323))
        assertFalse("empty", LaneRules.isListener("", a, 47323))
        assertFalse("no addresses", LaneRules.isListener("https://192.168.1.30:47323", emptyList(), 47323))
        assertFalse("blank address", LaneRules.isListener("https://192.168.1.30:47323", listOf("", " "), 47323))
        assertFalse(LaneRules.isListener("http://10.0.2.2:47321", a, 47323))
    }

    // ---- rule 4: same origin means scheme, host and port ----

    @Test
    fun rule4_sameOriginNeedsAllThree() {
        val p = "https://192.168.1.20:47323/p/x"
        assertTrue(LaneRules.sameSite(p, "https://192.168.1.20:47323/other?q=1"))
        assertFalse("scheme", LaneRules.sameSite(p, "http://192.168.1.20:47323/p/x"))
        assertFalse("host", LaneRules.sameSite(p, "https://192.168.1.21:47323/p/x"))
        assertFalse("port", LaneRules.sameSite(p, "https://192.168.1.20:47324/p/x"))
        assertFalse("default port", LaneRules.sameSite(p, "https://192.168.1.20/p/x"))
        assertFalse("unparsable", LaneRules.sameSite(p, "https://192.168.1.20:47323/a b"))
        assertFalse("unparsable both", LaneRules.sameSite("a b", "a b"))
        assertFalse("no host", LaneRules.sameSite("file:/x", "file:/x"))
        assertFalse("relative", LaneRules.sameSite("/x", "/x"))
        assertFalse("http default vs https default", LaneRules.sameSite("http://h", "https://h"))
        assertFalse("http:443 vs https", LaneRules.sameSite("http://h:443", "https://h"))
    }

    // ---- rule 5: no fingerprint, no listener ----

    @Test
    fun rule5_parseNeedsA64HexFingerprint() {
        val good = "AB".repeat(32)
        assertEquals(good.lowercase(), LocalNetFacts.read(JSONObject().put("certHash", good))!!.certHash)
        assertNull("missing", LocalNetFacts.read(JSONObject().put("listenOn", 47323)))
        assertNull("null", LocalNetFacts.read(JSONObject("{\"certHash\":null}")))
        assertNull("short", LocalNetFacts.read(JSONObject().put("certHash", "ab".repeat(31) + "a")))
        assertNull("long", LocalNetFacts.read(JSONObject().put("certHash", "ab".repeat(32) + "a")))
        assertNull("non-hex", LocalNetFacts.read(JSONObject().put("certHash", "ag".repeat(32))))
        assertNull("colons", LocalNetFacts.read(JSONObject().put("certHash", List(32) { "ab" }.joinToString(":"))))
        assertNull("spaces", LocalNetFacts.read(JSONObject().put("certHash", " " + "ab".repeat(32))))
        assertNull("number", LocalNetFacts.read(JSONObject().put("certHash", 12345)))
        assertNull("empty", LocalNetFacts.read(JSONObject().put("certHash", "")))
        assertNull("null object", LocalNetFacts.read(null))
    }

    // ---- rule 6: a pin refusal is recognised as one ----

    @Test
    fun rule6_pinRefusalRecognisedWrappedTwice() {
        val wrong = RuntimeException("io", SSLHandshakeException("handshake failed").apply {
            initCause(CertificateException("pinned certificate: Wrong"))
        })
        assertEquals(DialResult.AnchorWrong to null, LaneRules.sortOut(wrong))
        val expired = IllegalStateException("x", RuntimeException("connection reset", CertificateException("pinned certificate: Expired")))
        assertEquals(DialResult.AnchorStale to null, LaneRules.sortOut(expired))
    }

    @Test
    fun rule6_pinRefusalBeatsOtherWords() {
        val e = java.net.ConnectException("Connection refused timed out unreachable").apply {
            initCause(CertificateException("pinned certificate: Wrong"))
        }
        assertEquals(DialResult.AnchorWrong, LaneRules.sortOut(e).first)
    }

    // ---- rule 7: only an answer is an answer ----

    @Test
    fun rule7_chooseNeverReturnsFalseThrowingOrLateProbe() = runTest {
        val r = LaneRules.pick(listOf("false", "throws", "late", "cancels"), timeoutMs = 1_000) { c ->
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
        val r = LaneRules.pick(listOf("false", "throws", "late", "ok"), timeoutMs = 1_000) { c ->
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
        val r = LaneRules.pick(listOf("a"), timeoutMs = 100) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { delay(10_000) }
            true
        }
        assertNull(r)
        assertTrue(testScheduler.currentTime - start >= 10_000)
    }

    @Test
    fun rule7_roundEndsWithinItsOverallTime() = runTest {
        val start = testScheduler.currentTime
        val r = LaneRules.pick(List(10) { "h$it" }, timeoutMs = 100, parallel = 5) { delay(1_000_000); true }
        assertNull(r)
        assertTrue(testScheduler.currentTime - start <= 2 * 100 + 500)
    }

    @Test
    fun rule7_settleOnlyFromAnswered() {
        val all = LaneKind.entries.toList()
        val sets = listOf(emptySet(), setOf(LaneKind.Near), setOf(LaneKind.Far), all.toSet())
        for (wait in listOf(true, false)) for (dem in sets) for (ans in sets) for (pend in sets) {
            val s = RoundReferee(waitForLocal = wait, demoted = dem).decide(answered = ans, pending = pend)
            if (ans.isEmpty()) assertNull(s)
            if (s != null) assertTrue("$s not in $ans", s in ans)
        }
    }

    // ---- rule 8: nothing secret in the words ----

    @Test
    fun rule8_wordsHoldNoFingerprintOrUrl() {
        val fp = "ab".repeat(32)
        val rep = LaneReport(
            moment = 1L, carrier = Carrier.Wireless, local = true,
            attempts = listOf(
                LaneTry(LaneKind.Near, DialResult.AnchorWrong, aim = "192.168.1.20:47323", timeSpent = 12),
                LaneTry(LaneKind.Far, DialResult.TooSlow, aim = "mac.example.com:47321/secret?token=$fp", timeSpent = 4000),
            ),
            pick = null,
        )
        for (up in listOf(true, false)) {
            val s = LaneText.gist(rep, up)
            assertFalse(s.contains(fp))
            assertFalse(s.contains("secret"))
            assertFalse(s.contains("192.168"))
            assertFalse(s.contains("mac.example"))
            assertFalse(s.contains("://"))
        }
        for (r in DialResult.entries) assertFalse(LaneText.outcomeText(r).contains("://"))
    }

    @Test
    fun rule8_classifyDetailOnlyFromFixedWordsOrTheExceptionsOwnMessage() {
        val withUrlCause = RuntimeException("connection reset", RuntimeException("https://x/secret?token=abc"))
        assertEquals(DialResult.Shut to "connection reset", LaneRules.sortOut(withUrlCause))
        // A cause's message never reaches the detail: only e's own.
        val tls = javax.net.ssl.SSLException("short", RuntimeException("https://x/secret?token=abc"))
        assertEquals(DialResult.BadTls to "short", LaneRules.sortOut(tls))
        val failed = IllegalStateException(null, RuntimeException("https://x/secret?token=abc"))
        assertEquals(DialResult.Broke to "IllegalStateException: ", LaneRules.sortOut(failed))
        val pin = SSLHandshakeException("handshake failed").apply { initCause(CertificateException("pinned certificate: Wrong $SECRET")) }
        assertNull(LaneRules.sortOut(pin).second)
        // and it is short
        assertTrue(LaneRules.sortOut(IllegalStateException("x".repeat(500))).second!!.length <= 100)
        assertTrue(LaneRules.sortOut(javax.net.ssl.SSLException("x".repeat(500))).second!!.length <= 80)
    }

    private companion object {
        const val SECRET = "0123456789abcdef"
    }
}
