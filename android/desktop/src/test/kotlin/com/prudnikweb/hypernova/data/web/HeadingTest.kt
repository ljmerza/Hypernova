package com.prudnikweb.hypernova.data.web

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class HeadingTest {
    @Test fun shownAddressHostAndPort() {
        assertEquals("192.168.1.20:47323", shownAddress("https://192.168.1.20:47323/preview/5173/?q=1#x"))
        assertEquals("localhost:5173", shownAddress("http://localhost:5173"))
    }

    @Test fun shownAddressNoPort() {
        assertEquals("example.com", shownAddress("https://example.com/a/b"))
        assertEquals("example.com", shownAddress("https://example.com"))
    }

    @Test fun shownAddressDropsUser() {
        assertEquals("evil.example", shownAddress("https://good.example:p@evil.example/x"))
        assertEquals("evil.example:8080", shownAddress("https://user:pw@good.example@evil.example:8080/"))
    }

    @Test fun shownAddressIpv6KeepsBrackets() {
        assertEquals("[::1]:8080", shownAddress("http://[::1]:8080/x"))
        assertEquals("[fe80::1]", shownAddress("https://[fe80::1]/"))
    }

    @Test fun shownAddressNothing() {
        for (u in listOf(null, "", "   ", "https://", "https:///path", "example.com/x", "nonsense", "::::", "http://[::1", "http://a:port/", "mailto:a@b.c", "https://a b/", "%%%://x"))
            assertEquals("", shownAddress(u), u.toString())
    }

    @Test fun shownAddressNeverThrows() {
        val odd = listOf("\u0000", "http://\u0000/", "https://[]/", "http://:80/", "http://@/", "a:", ":", "//host/x", "http://a:99999999999/")
        for (u in odd) shownAddress(u)
    }

    private val addr = "https://192.168.1.20:47323/preview/5173/"

    @Test fun previewWithTitle() {
        val h = headingFor("localhost:5173", "  My app  ", addr, preview = true)
        assertEquals(PageHeading("localhost:5173", "My app"), h)
    }

    @Test fun previewWithoutTitle() {
        for (t in listOf(null, "", "   ", addr, "http://whatever/", "HTTPS://x", "${addr}index.html", "localhost:5173", " localhost:5173 "))
            assertEquals(PageHeading("localhost:5173", null), headingFor("localhost:5173", t, addr, preview = true), t.toString())
    }

    @Test fun previewNeverContainsAddress() {
        for (t in listOf(null, "Home", addr, "${addr}x", "Served from $addr", "Running on 192.168.1.20:47323")) {
            val h = headingFor("index.html", t, addr, preview = true)
            assertFalse(h.title.contains(addr) || (h.detail?.contains(addr) ?: false), t.toString())
            assertFalse(h.title.contains("192.168.1.20") || (h.detail?.contains("192.168.1.20") ?: false), t.toString())
        }
    }

    @Test fun pageWithOwnTitle() {
        assertEquals(PageHeading("Checklist", "mac.example.com"), headingFor("Release", " Checklist ", "mac.example.com", preview = false))
    }

    @Test fun pageWithoutOwnTitle() {
        assertEquals(PageHeading("Release", "mac.example.com"), headingFor("Release", null, "mac.example.com", preview = false))
        assertEquals(PageHeading("Release", "mac.example.com"), headingFor("Release", "mac.example.com/list", "mac.example.com", preview = false))
        assertEquals(PageHeading("Release", "mac.example.com"), headingFor("Release", "https://mac.example.com/", "mac.example.com", preview = false))
        assertEquals(PageHeading("Release", ""), headingFor("Release", "  ", "", preview = false))
        val h = headingFor("Release", "Release", "a", preview = false)
        assertEquals("Release", h.title)
        assertEquals("a", h.detail)
    }

    @Test fun emptyAddressDoesNotSwallowTitles() {
        assertEquals(PageHeading("x", "Title"), headingFor("x", "Title", "", preview = true))
    }

    @Test fun troubleOfLoadErrors() {
        assertEquals(PageTrouble.UnknownHost, troubleOfLoadError(-2))
        assertEquals(PageTrouble.NoAnswer, troubleOfLoadError(-6))
        assertEquals(PageTrouble.NoAnswer, troubleOfLoadError(-7))
        assertEquals(PageTrouble.TooSlow, troubleOfLoadError(-8))
        assertEquals(PageTrouble.SecureLinkFailed, troubleOfLoadError(-11))
        assertEquals(PageTrouble.Other, troubleOfLoadError(-1))
        assertEquals(PageTrouble.Other, troubleOfLoadError(0))
        assertEquals(PageTrouble.Other, troubleOfLoadError(-16))
    }

    @Test fun troubleOfStatuses() {
        for (s in listOf(502, 503, 504)) {
            assertEquals(PageTrouble.DevServerStopped(5173), troubleOfStatus(s, 5173))
            assertEquals(PageTrouble.DevServerStopped(null), troubleOfStatus(s, null))
        }
        for (s in listOf(200, 404, 500, 501, 505)) assertNull(troubleOfStatus(s, 5173))
    }

    @Test fun words() {
        assertEquals("Your server didn't answer. Make sure it's running and that this phone can reach its network.", WebWords.troubleBody(PageTrouble.NoAnswer))
        assertEquals("This phone doesn't know where your server is. It may need your server's Wi-Fi or VPN.", WebWords.troubleBody(PageTrouble.UnknownHost))
        assertEquals("Your server is slow to respond. Make sure it's running.", WebWords.troubleBody(PageTrouble.TooSlow))
        assertEquals("The secure link to this page couldn't be set up.", WebWords.troubleBody(PageTrouble.SecureLinkFailed))
        assertEquals("Port 5173 isn't answering on your server. Start its dev server again.", WebWords.troubleBody(PageTrouble.DevServerStopped(5173)))
        assertEquals("Port 8080 isn't answering on your server. Start its dev server again.", WebWords.troubleBody(PageTrouble.DevServerStopped(8080)))
        assertEquals("The dev server behind this preview has stopped. Start it again on your server.", WebWords.troubleBody(PageTrouble.DevServerStopped(null)))
        assertEquals("Something stopped this page from opening.", WebWords.troubleBody(PageTrouble.Other))
        assertEquals("Refresh", WebWords.refresh)
        assertEquals("Open in another app", WebWords.openOutside)
        assertEquals("This page didn't open", WebWords.troubleHeading)
        assertEquals("Load it again", WebWords.tryAgain)
    }

    @Test fun wordsAreNeverAllCapitals() {
        val all = listOf(WebWords.refresh, WebWords.openOutside, WebWords.troubleHeading, WebWords.tryAgain) +
            listOf(PageTrouble.NoAnswer, PageTrouble.UnknownHost, PageTrouble.TooSlow, PageTrouble.SecureLinkFailed,
                PageTrouble.DevServerStopped(1), PageTrouble.DevServerStopped(null), PageTrouble.Other).map(WebWords::troubleBody)
        for (w in all) {
            assertFalse(w == w.uppercase(), w)
            assertFalse(Regex("\\b\\w \\w \\w\\b").containsMatchIn(w), w)
        }
    }
}
