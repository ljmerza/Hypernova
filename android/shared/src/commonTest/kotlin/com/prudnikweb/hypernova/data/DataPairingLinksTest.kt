package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading links (PairLinks), PairLink's places, keptBase. */
class DataPairingLinksTest {
    private val fp = "0123456789abcdef".repeat(4)

    // ---- the web link ----

    @Test
    fun webLinkFromTheServersOwnPage() {
        val l = PairLinks.parse("https://192.168.0.149:47323/pair?c=ABC123&n=Studio&fp=$fp&lan=192.168.0.149,%2010.0.0.2%20,,&lp=47324")!!
        assertEquals("https://192.168.0.149:47323", l.baseUrl)
        assertEquals("ABC123", l.code)
        assertEquals("Studio", l.macName)
        assertEquals(fp, l.fingerprint)
        assertEquals(listOf("192.168.0.149", "10.0.0.2"), l.lan)
        assertEquals(47324, l.lanPort)
        assertTrue(l.hasLan)
    }

    @Test
    fun webLinkWithWordsAroundAndTheOriginAsWritten() {
        val l = PairLinks.parse("Open  HTTPS://Mac.Local:47323/pair?c=%20XYZ%20 to pair, thanks")!!
        assertEquals("https://Mac.Local:47323", l.baseUrl)
        assertEquals("XYZ", l.code)
        assertEquals("Mac", l.macName)
        assertFalse(l.hasLan)
    }

    @Test
    fun webLinkNameFallsBackToTheHostUpToItsFirstDot() {
        assertEquals("studio", PairLinks.parse("http://studio.lan/pair?c=A1")!!.macName)
        assertEquals("192", PairLinks.parse("https://192.168.0.5:47323/pair?c=A1")!!.macName)
        assertEquals("http://studio.lan", PairLinks.parse("http://studio.lan/pair?c=A1")!!.baseUrl)
    }

    @Test
    fun webLinkBaseFromU() {
        val l = PairLinks.parse("https://192.168.0.5:47323/pair?c=A1&u=%20https://mac.example.com/base//%20")!!
        assertEquals("https://mac.example.com/base", l.baseUrl)
        val notUrl = PairLinks.parse("https://192.168.0.5:47323/pair?c=A1&u=mac.example.com")!!
        assertEquals("https://192.168.0.5:47323", notUrl.baseUrl)
    }

    @Test
    fun webLinkChecksRefuse() {
        assertNull("no code", PairLinks.parse("https://192.168.0.5:47323/pair?n=Studio"))
        assertNull("empty code", PairLinks.parse("https://192.168.0.5:47323/pair?c=%20%20"))
        assertNull("not /pair?", PairLinks.parse("https://192.168.0.5:47323/pairing?c=A1"))
        assertNull("not /pair?", PairLinks.parse("https://192.168.0.5:47323/x/pair?c=A1"))
        assertNull("no host", PairLinks.parse("https:///pair?c=A1"))
        assertNull("upstream", PairLinks.parse("https://hypernova.observer/pair?c=A1"))
        assertNull("not a scheme it reads", PairLinks.parse("ftp://192.168.0.5/pair?c=A1"))
    }

    @Test
    fun webLinkIpv6Host() {
        val l = PairLinks.parse("https://[fd00::5]:47323/pair?c=A1&n=V6")!!
        assertEquals("https://[fd00::5]:47323", l.baseUrl)
        assertEquals(listOf("[fd00::5]:47323"), l.places)
    }

    // ---- the app link ----

    @Test
    fun appLinkWithEverything() {
        val l = PairLinks.parse("hypernova://pair?v=1&u=https%3A%2F%2Fmac.example.com%2F&c=CODE1&n=Office%20Mac&fp=${fp.uppercase()}&lan=10.0.0.5&lp=5000&ts=1&ti=x&ta=y&tc=z")!!
        assertEquals("https://mac.example.com", l.baseUrl)
        assertEquals("CODE1", l.code)
        assertEquals("Office Mac", l.macName)
        assertEquals(fp, l.fingerprint)
        assertEquals(listOf("10.0.0.5"), l.lan)
        assertEquals(5000, l.lanPort)
    }

    @Test
    fun appLinkAnyLetterCaseForSchemeAndHost() {
        assertEquals("CODE1", PairLinks.parse("HYPERNOVA://PAIR?u=https://m.example.com&c=CODE1")!!.code)
        assertEquals("CODE1", PairLinks.parse("HyperNova://Pair/?u=https://m.example.com&c=CODE1")!!.code)
    }

    @Test
    fun appLinkVersion() {
        assertNull(PairLinks.parse("hypernova://pair?v=2&u=https://m.example.com&c=CODE1"))
        assertEquals("CODE1", PairLinks.parse("hypernova://pair?u=https://m.example.com&c=CODE1")!!.code)
        assertEquals("CODE1", PairLinks.parse("hypernova://pair?v=1&u=https://m.example.com&c=CODE1")!!.code)
    }

    @Test
    fun appLinkBaseChecks() {
        assertNull("no u", PairLinks.parse("hypernova://pair?c=CODE1"))
        assertNull("not http", PairLinks.parse("hypernova://pair?u=ftp://m.example.com&c=CODE1"))
        assertNull("upper case scheme in u", PairLinks.parse("hypernova://pair?u=HTTPS://m.example.com&c=CODE1"))
        assertNull("no scheme", PairLinks.parse("hypernova://pair?u=m.example.com&c=CODE1"))
        assertEquals("http://10.0.2.2:47321", PairLinks.parse("hypernova://pair?u=%20http://10.0.2.2:47321///%20&c=CODE1")!!.baseUrl)
    }

    @Test
    fun appLinkCodeChecks() {
        assertNull(PairLinks.parse("hypernova://pair?u=https://m.example.com"))
        assertNull(PairLinks.parse("hypernova://pair?u=https://m.example.com&c="))
        assertNull(PairLinks.parse("hypernova://pair?u=https://m.example.com&c=%20"))
        assertEquals("CODE1", PairLinks.parse("hypernova://pair?u=https://m.example.com&c=%20CODE1%20")!!.code)
    }

    @Test
    fun appLinkHostMustBePair() {
        assertNull(PairLinks.parse("hypernova://other?u=https://m.example.com&c=CODE1"))
        assertNull(PairLinks.parse("hypernova://x@pair?u=https://m.example.com&c=CODE1"))
    }

    @Test
    fun appLinkNameFallbacks() {
        assertEquals("10.0.0.5", PairLinks.parse("hypernova://pair?u=https://10.0.0.5:47323&c=C1")!!.macName)
        assertEquals("m.example.com", PairLinks.parse("hypernova://pair?u=https://m.example.com&c=C1&n=%01%02")!!.macName)
        assertEquals("Mac", PairLinks.parse("hypernova://pair?u=https://:443&c=C1")!!.macName)
    }

    @Test
    fun listenerPortRules() {
        fun lp(v: String) = PairLinks.parse("hypernova://pair?u=https://m.example.com&c=C1&fp=$fp&lan=10.0.0.5&lp=$v")!!.lanPort
        assertEquals(1, lp("1"))
        assertEquals(65535, lp("65535"))
        assertEquals(1234, lp("%201234%20"))
        assertEquals(LanInfo.DEFAULT_PORT, lp("0"))
        assertEquals(LanInfo.DEFAULT_PORT, lp("65536"))
        assertEquals(LanInfo.DEFAULT_PORT, lp("-5"))
        assertEquals(LanInfo.DEFAULT_PORT, lp("12.5"))
        assertEquals(LanInfo.DEFAULT_PORT, lp("x"))
        assertEquals(LanInfo.DEFAULT_PORT, PairLinks.parse("hypernova://pair?u=https://m.example.com&c=C1&fp=$fp&lan=10.0.0.5")!!.lanPort)
    }

    @Test
    fun listenerNeedsAddressesForHasLan() {
        val l = PairLinks.parse("hypernova://pair?u=https://m.example.com&c=C1&fp=$fp&lan=%20,%20")!!
        assertEquals(emptyList<String>(), l.lan)
        assertFalse(l.hasLan)
    }

    // ---- the Android hand-over and the older link ----

    @Test
    fun intentLink() {
        val l = PairLinks.parse("intent://pair?v=1&u=https%3A%2F%2F10.0.0.5%3A47323&c=C1&n=Studio#Intent;scheme=hypernova;package=app;end")!!
        assertEquals("https://10.0.0.5:47323", l.baseUrl)
        assertEquals("Studio", l.macName)
        assertEquals("C1", PairLinks.parse("INTENT://PAIR?u=https://m.example.com&c=C1#Intent;end")!!.code)
        assertNull("mixed case isn't replaced", PairLinks.parse("Intent://pair?u=https://m.example.com&c=C1#Intent;end"))
    }

    @Test
    fun olderLinkReadFromItsFragment() {
        val l = PairLinks.parse("HTTPS://HYPERNOVA.OBSERVER/pair#v=1&u=https%3A%2F%2Fm.example.com&c=C1&n=Old&fp=$fp&lan=10.0.0.5&lp=4000")!!
        assertEquals("https://m.example.com", l.baseUrl)
        assertEquals("Old", l.macName)
        assertEquals(listOf("10.0.0.5"), l.lan)
        assertEquals(4000, l.lanPort)
        assertNull(PairLinks.parse("https://hypernova.observer/pair#v=2&u=https://m.example.com&c=C1"))
    }

    @Test
    fun theFirstKindFoundDecides() {
        // An older link before an app link: the older one.
        val both = "https://hypernova.observer/pair#u=https://a.example.com&c=A1 hypernova://pair?u=https://b.example.com&c=B1"
        assertEquals("A1", PairLinks.parse(both)!!.code)
        // An app link, even after a web link: the app link.
        assertEquals("B1", PairLinks.parse("https://10.0.0.5/pair?c=W1 hypernova://pair?u=https://b.example.com&c=B1")!!.code)
        // The kind found fails its checks: null, without trying the next kind.
        assertNull(PairLinks.parse("hypernova://pair?u=https://b.example.com https://10.0.0.5/pair?c=W1"))
        assertNull(PairLinks.parse(null))
        assertNull(PairLinks.parse("   "))
        assertNull(PairLinks.parse("no link here"))
    }

    // ---- kind ----

    @Test
    fun kindOfTheAppsOwnLinks() {
        for (ok in listOf("hypernova://pair", "HYPERNOVA://PAIR/", " hypernova://pair?v=1&c=x ", "hypernova://pair#x", "hypernova://Pair/?a")) {
            assertEquals(ok, PairLinks.Kind.Pair, PairLinks.kind(ok))
        }
        for (no in listOf(null, "", "hypernova://pair/x", "hypernova://other", "https://pair", "hypernova:pair", "not a url", "hypernova://pair:80", "hypernova://")) {
            assertNull(no, PairLinks.kind(no))
        }
    }

    // ---- query ----

    @Test
    fun queryAsAMap() {
        val q = PairLinks.query("x://h/p?b=1&a=%20two+words&b=2&&flag&k%3D=v%26#frag=1")
        assertEquals(listOf("b", "a", "flag", "k="), q.keys.toList())
        assertEquals("1", q["b"])
        assertEquals(" two words", q["a"])
        assertEquals("", q["flag"])
        assertEquals("v&", q["k="])
        assertEquals("%zz", PairLinks.query("?a=%zz")["a"])
        assertEquals(emptyMap<String, String>(), PairLinks.query("no query"))
        assertEquals(emptyMap<String, String>(), PairLinks.query("x?"))
        assertEquals("a=b", PairLinks.query("?q=a=b")["q"])
    }

    // ---- cleanName ----

    @Test
    fun cleanNameRules() {
        assertEquals("a b c", PairLinks.cleanName("  a \t\n b\u2028\u00a0 c  "))
        assertEquals("ab", PairLinks.cleanName("a\u0000b\u007f"))
        assertEquals("abc", PairLinks.cleanName("a\u202Eb\u200Bc\uFEFF"))
        assertEquals("x".repeat(60), PairLinks.cleanName("x".repeat(61)))
        assertEquals("x".repeat(60), PairLinks.cleanName("x".repeat(60)))
        assertEquals("", PairLinks.cleanName(" \u202E "))
    }

    // ---- place, places, keptBase ----

    @Test
    fun placeOfUrls() {
        assertEquals("192.168.0.149:47323", PairLinks.place("https://192.168.0.149:47323"))
        assertEquals("[fd00::5]:47323", PairLinks.place("https://[fd00::5]:47323/x"))
        assertEquals("mac.example.com:443", PairLinks.place("https://mac.example.com"))
        assertEquals("mac.local:8080", PairLinks.place("http://mac.local:8080/"))
        assertEquals("mac.local:80", PairLinks.place("http://mac.local"))
        assertEquals("host:5", PairLinks.place("https://user:pw@host:5"))
        assertEquals("not a url", PairLinks.place("not a url"))
        assertEquals("bad host", PairLinks.place("https://bad host"))
    }

    @Test
    fun placesInOrderWithoutDuplicates() {
        val l = PairLink("https://10.0.0.5:47323", "C", "M", fp, listOf("10.0.0.5", "fd00::5", "10.0.0.6", "10.0.0.5"), 47323)
        assertEquals(listOf("10.0.0.5:47323", "[fd00::5]:47323", "10.0.0.6:47323"), l.places)
        val noLan = PairLink("https://mac.example.com", "C", "M", null, listOf("10.0.0.5"))
        assertEquals(listOf("mac.example.com:443"), noLan.places)
        val other = PairLink("http://10.0.2.2:47321", "C", "M", fp, listOf("192.168.0.2"), 5000)
        assertEquals(listOf("192.168.0.2:5000", "10.0.2.2:47321"), other.places)
    }

    @Test
    fun keptBaseCases() {
        val https = PairLink("https://mac.example.com", "C", "M", fp, listOf("10.0.0.5"), 5000)
        assertEquals("https://mac.example.com", PairLinks.keptBase(https, null))
        assertEquals("https://mac.example.com", PairLinks.keptBase(https, "10.0.0.5"))
        val upper = https.copy(baseUrl = "HTTPS://mac.example.com")
        assertEquals("HTTPS://mac.example.com", PairLinks.keptBase(upper, "10.0.0.5"))
        val http = PairLink("http://10.0.2.2:47321", "C", "M", fp, listOf("10.0.0.5"), 5000)
        assertEquals("http://10.0.2.2:47321", PairLinks.keptBase(http, null))
        assertEquals("https://10.0.0.5:5000", PairLinks.keptBase(http, "10.0.0.5"))
        assertEquals("https://[fd00::5]:5000", PairLinks.keptBase(http, "fd00::5"))
    }
}
