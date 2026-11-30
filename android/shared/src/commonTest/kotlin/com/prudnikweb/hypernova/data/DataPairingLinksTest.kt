package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading links (EnrolUrls), EnrolUrl's places, keptBase. */
class DataPairingLinksTest {
    private val fp = "0123456789abcdef".repeat(4)

    // ---- the web link ----

    @Test
    fun webLinkFromTheServersOwnPage() {
        val l = EnrolUrls.read("https://192.168.0.149:47323/pair?c=ABC123&n=Studio&fp=$fp&lan=192.168.0.149,%2010.0.0.2%20,,&lp=47324")!!
        assertEquals("https://192.168.0.149:47323", l.address)
        assertEquals("ABC123", l.passcode)
        assertEquals("Studio", l.computerName)
        assertEquals(fp, l.certHash)
        assertEquals(listOf("192.168.0.149", "10.0.0.2"), l.localNet)
        assertEquals(47324, l.localnetPort)
        assertTrue(l.hasLocalnet)
    }

    @Test
    fun webLinkWithWordsAroundAndTheOriginAsWritten() {
        val l = EnrolUrls.read("Open  HTTPS://Mac.Local:47323/pair?c=%20XYZ%20 to pair, thanks")!!
        assertEquals("https://Mac.Local:47323", l.address)
        assertEquals("XYZ", l.passcode)
        assertEquals("Mac", l.computerName)
        assertFalse(l.hasLocalnet)
    }

    @Test
    fun webLinkNameFallsBackToTheHostUpToItsFirstDot() {
        assertEquals("studio", EnrolUrls.read("http://studio.lan/pair?c=A1")!!.computerName)
        assertEquals("192", EnrolUrls.read("https://192.168.0.5:47323/pair?c=A1")!!.computerName)
        assertEquals("http://studio.lan", EnrolUrls.read("http://studio.lan/pair?c=A1")!!.address)
    }

    @Test
    fun webLinkBaseFromU() {
        val l = EnrolUrls.read("https://192.168.0.5:47323/pair?c=A1&u=%20https://mac.example.com/base//%20")!!
        assertEquals("https://mac.example.com/base", l.address)
        val notUrl = EnrolUrls.read("https://192.168.0.5:47323/pair?c=A1&u=mac.example.com")!!
        assertEquals("https://192.168.0.5:47323", notUrl.address)
    }

    @Test
    fun webLinkChecksRefuse() {
        assertNull("no code", EnrolUrls.read("https://192.168.0.5:47323/pair?n=Studio"))
        assertNull("empty code", EnrolUrls.read("https://192.168.0.5:47323/pair?c=%20%20"))
        assertNull("not /pair?", EnrolUrls.read("https://192.168.0.5:47323/pairing?c=A1"))
        assertNull("not /pair?", EnrolUrls.read("https://192.168.0.5:47323/x/pair?c=A1"))
        assertNull("no host", EnrolUrls.read("https:///pair?c=A1"))
        assertNull("upstream", EnrolUrls.read("https://hypernova.observer/pair?c=A1"))
        assertNull("not a scheme it reads", EnrolUrls.read("ftp://192.168.0.5/pair?c=A1"))
    }

    @Test
    fun webLinkIpv6Host() {
        val l = EnrolUrls.read("https://[fd00::5]:47323/pair?c=A1&n=V6")!!
        assertEquals("https://[fd00::5]:47323", l.address)
        assertEquals(listOf("[fd00::5]:47323"), l.places)
    }

    // ---- the app link ----

    @Test
    fun appLinkWithEverything() {
        val l = EnrolUrls.read("hypernova://pair?v=1&u=https%3A%2F%2Fmac.example.com%2F&c=CODE1&n=Office%20Mac&fp=${fp.uppercase()}&lan=10.0.0.5&lp=5000&ts=1&ti=x&ta=y&tc=z")!!
        assertEquals("https://mac.example.com", l.address)
        assertEquals("CODE1", l.passcode)
        assertEquals("Office Mac", l.computerName)
        assertEquals(fp, l.certHash)
        assertEquals(listOf("10.0.0.5"), l.localNet)
        assertEquals(5000, l.localnetPort)
    }

    @Test
    fun appLinkAnyLetterCaseForSchemeAndHost() {
        assertEquals("CODE1", EnrolUrls.read("HYPERNOVA://PAIR?u=https://m.example.com&c=CODE1")!!.passcode)
        assertEquals("CODE1", EnrolUrls.read("HyperNova://Pair/?u=https://m.example.com&c=CODE1")!!.passcode)
    }

    @Test
    fun appLinkVersion() {
        assertNull(EnrolUrls.read("hypernova://pair?v=2&u=https://m.example.com&c=CODE1"))
        assertEquals("CODE1", EnrolUrls.read("hypernova://pair?u=https://m.example.com&c=CODE1")!!.passcode)
        assertEquals("CODE1", EnrolUrls.read("hypernova://pair?v=1&u=https://m.example.com&c=CODE1")!!.passcode)
    }

    @Test
    fun appLinkBaseChecks() {
        assertNull("no u", EnrolUrls.read("hypernova://pair?c=CODE1"))
        assertNull("not http", EnrolUrls.read("hypernova://pair?u=ftp://m.example.com&c=CODE1"))
        assertNull("upper case scheme in u", EnrolUrls.read("hypernova://pair?u=HTTPS://m.example.com&c=CODE1"))
        assertNull("no scheme", EnrolUrls.read("hypernova://pair?u=m.example.com&c=CODE1"))
        assertEquals("http://10.0.2.2:47321", EnrolUrls.read("hypernova://pair?u=%20http://10.0.2.2:47321///%20&c=CODE1")!!.address)
    }

    @Test
    fun appLinkCodeChecks() {
        assertNull(EnrolUrls.read("hypernova://pair?u=https://m.example.com"))
        assertNull(EnrolUrls.read("hypernova://pair?u=https://m.example.com&c="))
        assertNull(EnrolUrls.read("hypernova://pair?u=https://m.example.com&c=%20"))
        assertEquals("CODE1", EnrolUrls.read("hypernova://pair?u=https://m.example.com&c=%20CODE1%20")!!.passcode)
    }

    @Test
    fun appLinkHostMustBePair() {
        assertNull(EnrolUrls.read("hypernova://other?u=https://m.example.com&c=CODE1"))
        assertNull(EnrolUrls.read("hypernova://x@pair?u=https://m.example.com&c=CODE1"))
    }

    @Test
    fun appLinkNameFallbacks() {
        assertEquals("10.0.0.5", EnrolUrls.read("hypernova://pair?u=https://10.0.0.5:47323&c=C1")!!.computerName)
        assertEquals("m.example.com", EnrolUrls.read("hypernova://pair?u=https://m.example.com&c=C1&n=%01%02")!!.computerName)
        assertEquals("Mac", EnrolUrls.read("hypernova://pair?u=https://:443&c=C1")!!.computerName)
    }

    @Test
    fun listenerPortRules() {
        fun lp(v: String) = EnrolUrls.read("hypernova://pair?u=https://m.example.com&c=C1&fp=$fp&lan=10.0.0.5&lp=$v")!!.localnetPort
        assertEquals(1, lp("1"))
        assertEquals(65535, lp("65535"))
        assertEquals(1234, lp("%201234%20"))
        assertEquals(LocalNetFacts.USUAL_PORT, lp("0"))
        assertEquals(LocalNetFacts.USUAL_PORT, lp("65536"))
        assertEquals(LocalNetFacts.USUAL_PORT, lp("-5"))
        assertEquals(LocalNetFacts.USUAL_PORT, lp("12.5"))
        assertEquals(LocalNetFacts.USUAL_PORT, lp("x"))
        assertEquals(LocalNetFacts.USUAL_PORT, EnrolUrls.read("hypernova://pair?u=https://m.example.com&c=C1&fp=$fp&lan=10.0.0.5")!!.localnetPort)
    }

    @Test
    fun listenerNeedsAddressesForHasLan() {
        val l = EnrolUrls.read("hypernova://pair?u=https://m.example.com&c=C1&fp=$fp&lan=%20,%20")!!
        assertEquals(emptyList<String>(), l.localNet)
        assertFalse(l.hasLocalnet)
    }

    // ---- the Android hand-over and the older link ----

    @Test
    fun intentLink() {
        val l = EnrolUrls.read("intent://pair?v=1&u=https%3A%2F%2F10.0.0.5%3A47323&c=C1&n=Studio#Intent;scheme=hypernova;package=app;end")!!
        assertEquals("https://10.0.0.5:47323", l.address)
        assertEquals("Studio", l.computerName)
        assertEquals("C1", EnrolUrls.read("INTENT://PAIR?u=https://m.example.com&c=C1#Intent;end")!!.passcode)
        assertNull("mixed case isn't replaced", EnrolUrls.read("Intent://pair?u=https://m.example.com&c=C1#Intent;end"))
    }

    @Test
    fun olderLinkReadFromItsFragment() {
        val l = EnrolUrls.read("HTTPS://HYPERNOVA.OBSERVER/pair#v=1&u=https%3A%2F%2Fm.example.com&c=C1&n=Old&fp=$fp&lan=10.0.0.5&lp=4000")!!
        assertEquals("https://m.example.com", l.address)
        assertEquals("Old", l.computerName)
        assertEquals(listOf("10.0.0.5"), l.localNet)
        assertEquals(4000, l.localnetPort)
        assertNull(EnrolUrls.read("https://hypernova.observer/pair#v=2&u=https://m.example.com&c=C1"))
    }

    @Test
    fun theFirstKindFoundDecides() {
        // An older link before an app link: the older one.
        val both = "https://hypernova.observer/pair#u=https://a.example.com&c=A1 hypernova://pair?u=https://b.example.com&c=B1"
        assertEquals("A1", EnrolUrls.read(both)!!.passcode)
        // An app link, even after a web link: the app link.
        assertEquals("B1", EnrolUrls.read("https://10.0.0.5/pair?c=W1 hypernova://pair?u=https://b.example.com&c=B1")!!.passcode)
        // The kind found fails its checks: null, without trying the next kind.
        assertNull(EnrolUrls.read("hypernova://pair?u=https://b.example.com https://10.0.0.5/pair?c=W1"))
        assertNull(EnrolUrls.read(null))
        assertNull(EnrolUrls.read("   "))
        assertNull(EnrolUrls.read("no link here"))
    }

    // ---- sortOf ----

    @Test
    fun kindOfTheAppsOwnLinks() {
        for (ok in listOf("hypernova://pair", "HYPERNOVA://PAIR/", " hypernova://pair?v=1&c=x ", "hypernova://pair#x", "hypernova://Pair/?a")) {
            assertEquals(ok, EnrolUrls.Sort.Enrol, EnrolUrls.sortOf(ok))
        }
        for (no in listOf(null, "", "hypernova://pair/x", "hypernova://other", "https://pair", "hypernova:pair", "not a url", "hypernova://pair:80", "hypernova://")) {
            assertNull(no, EnrolUrls.sortOf(no))
        }
    }

    // ---- fields ----

    @Test
    fun queryAsAMap() {
        val q = EnrolUrls.fields("x://h/p?b=1&a=%20two+words&b=2&&flag&k%3D=v%26#frag=1")
        assertEquals(listOf("b", "a", "flag", "k="), q.keys.toList())
        assertEquals("1", q["b"])
        assertEquals(" two words", q["a"])
        assertEquals("", q["flag"])
        assertEquals("v&", q["k="])
        assertEquals("%zz", EnrolUrls.fields("?a=%zz")["a"])
        assertEquals(emptyMap<String, String>(), EnrolUrls.fields("no query"))
        assertEquals(emptyMap<String, String>(), EnrolUrls.fields("x?"))
        assertEquals("a=b", EnrolUrls.fields("?q=a=b")["q"])
    }

    // ---- cleanName ----

    @Test
    fun cleanNameRules() {
        assertEquals("a b c", EnrolUrls.cleanName("  a \t\n b\u2028\u00a0 c  "))
        assertEquals("ab", EnrolUrls.cleanName("a\u0000b\u007f"))
        assertEquals("abc", EnrolUrls.cleanName("a\u202Eb\u200Bc\uFEFF"))
        assertEquals("x".repeat(60), EnrolUrls.cleanName("x".repeat(61)))
        assertEquals("x".repeat(60), EnrolUrls.cleanName("x".repeat(60)))
        assertEquals("", EnrolUrls.cleanName(" \u202E "))
    }

    // ---- place, places, keptBase ----

    @Test
    fun placeOfUrls() {
        assertEquals("192.168.0.149:47323", EnrolUrls.place("https://192.168.0.149:47323"))
        assertEquals("[fd00::5]:47323", EnrolUrls.place("https://[fd00::5]:47323/x"))
        assertEquals("mac.example.com:443", EnrolUrls.place("https://mac.example.com"))
        assertEquals("mac.local:8080", EnrolUrls.place("http://mac.local:8080/"))
        assertEquals("mac.local:80", EnrolUrls.place("http://mac.local"))
        assertEquals("host:5", EnrolUrls.place("https://user:pw@host:5"))
        assertEquals("not a url", EnrolUrls.place("not a url"))
        assertEquals("bad host", EnrolUrls.place("https://bad host"))
    }

    @Test
    fun placesInOrderWithoutDuplicates() {
        val l = EnrolUrl("https://10.0.0.5:47323", "C", "M", fp, listOf("10.0.0.5", "fd00::5", "10.0.0.6", "10.0.0.5"), 47323)
        assertEquals(listOf("10.0.0.5:47323", "[fd00::5]:47323", "10.0.0.6:47323"), l.places)
        val noLan = EnrolUrl("https://mac.example.com", "C", "M", null, listOf("10.0.0.5"))
        assertEquals(listOf("mac.example.com:443"), noLan.places)
        val other = EnrolUrl("http://10.0.2.2:47321", "C", "M", fp, listOf("192.168.0.2"), 5000)
        assertEquals(listOf("192.168.0.2:5000", "10.0.2.2:47321"), other.places)
    }

    @Test
    fun keptBaseCases() {
        val https = EnrolUrl("https://mac.example.com", "C", "M", fp, listOf("10.0.0.5"), 5000)
        assertEquals("https://mac.example.com", EnrolUrls.keptBase(https, null))
        assertEquals("https://mac.example.com", EnrolUrls.keptBase(https, "10.0.0.5"))
        val upper = https.copy(address = "HTTPS://mac.example.com")
        assertEquals("HTTPS://mac.example.com", EnrolUrls.keptBase(upper, "10.0.0.5"))
        val http = EnrolUrl("http://10.0.2.2:47321", "C", "M", fp, listOf("10.0.0.5"), 5000)
        assertEquals("http://10.0.2.2:47321", EnrolUrls.keptBase(http, null))
        assertEquals("https://10.0.0.5:5000", EnrolUrls.keptBase(http, "10.0.0.5"))
        assertEquals("https://[fd00::5]:5000", EnrolUrls.keptBase(http, "fd00::5"))
    }
}
