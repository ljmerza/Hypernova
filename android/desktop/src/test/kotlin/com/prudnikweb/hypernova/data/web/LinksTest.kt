package com.prudnikweb.hypernova.data.web

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinksTest {
    @Test fun webAddressesStay() {
        for (u in listOf("http://a.example/", "https://a.example/x", "HTTP://A.EXAMPLE", "HTTPS://a.example", "HtTpS://a.example", "hTTp://a"))
            assertEquals(LinkFate.StayHere, linkFateOf(u), u)
    }

    @Test fun refuseListInBothCases() {
        val refused = listOf("file", "content", "javascript", "data", "blob", "about", "intent", "android-app", "hypernova")
        for (s in refused) {
            assertEquals(LinkFate.Refuse, linkFateOf("$s:something"), s)
            assertEquals(LinkFate.Refuse, linkFateOf("${s.uppercase()}:something"), s.uppercase())
            assertEquals(LinkFate.Refuse, linkFateOf("${s.replaceFirstChar { it.uppercase() }}://x"), s)
        }
        assertEquals(LinkFate.Refuse, linkFateOf("javascript:alert(1)"))
        assertEquals(LinkFate.Refuse, linkFateOf("about:blank"))
        assertEquals(LinkFate.Refuse, linkFateOf("intent://scan/#Intent;scheme=zxing;end"))
    }

    @Test fun otherSchemesGoToTheSystem() {
        assertEquals(LinkFate.ToSystem, linkFateOf("mailto:someone@example.com"))
        assertEquals(LinkFate.ToSystem, linkFateOf("tel:+15551234"))
        assertEquals(LinkFate.ToSystem, linkFateOf("sms:123"))
        assertEquals(LinkFate.ToSystem, linkFateOf("GEO:0,0"))
    }

    @Test fun noSchemeIsRefused() {
        assertEquals(LinkFate.Refuse, linkFateOf(null))
        assertEquals(LinkFate.Refuse, linkFateOf(""))
        assertEquals(LinkFate.Refuse, linkFateOf("   "))
        assertEquals(LinkFate.Refuse, linkFateOf("example.com/page"))
        assertEquals(LinkFate.Refuse, linkFateOf(":nothing-before"))
        assertEquals(LinkFate.Refuse, linkFateOf("/relative/path"))
    }

    @Test fun downloads() {
        assertTrue(mayFetchDownload("http://a.example/f.zip"))
        assertTrue(mayFetchDownload("https://a.example/f.zip"))
        assertTrue(mayFetchDownload("HTTPS://a.example/f.zip"))
        assertFalse(mayFetchDownload("data:text/plain,hi"))
        assertFalse(mayFetchDownload("blob:https://a.example/123"))
        assertFalse(mayFetchDownload(null))
        assertFalse(mayFetchDownload(""))
        assertFalse(mayFetchDownload("  "))
        assertFalse(mayFetchDownload("file:///sdcard/x"))
    }

    private val listener = PinnedListener("https://192.168.1.20:47323", "https://mac.example.com:47321", "00")

    @Test fun outsideTakesCurrentWebAddress() {
        assertEquals("http://a.example/x?y#z", outsideAddress("http://a.example/x?y#z", "https://first.example/", null))
    }

    @Test fun outsideFallsBackToFirst() {
        assertEquals("https://first.example/", outsideAddress("about:blank", "https://first.example/", null))
        assertEquals("https://first.example/", outsideAddress(null, "https://first.example/", null))
    }

    @Test fun outsideNeitherIsNull() {
        assertNull(outsideAddress("about:blank", "file:///x", null))
        assertNull(outsideAddress(null, "", listener))
    }

    @Test fun outsideOnListenerRebased() {
        assertEquals(
            "https://mac.example.com:47321/preview/5173/?a=1#top",
            outsideAddress("https://192.168.1.20:47323/preview/5173/?a=1#top", "https://192.168.1.20:47323/", listener),
        )
        assertEquals(
            "https://mac.example.com:47321/start",
            outsideAddress("data:x", "https://192.168.1.20:47323/start", listener),
        )
    }

    @Test fun outsideNotOnListenerUnchanged() {
        assertEquals("https://other.example/a", outsideAddress("https://other.example/a", "https://192.168.1.20:47323/", listener))
        assertEquals("http://192.168.1.20:47323/a", outsideAddress("http://192.168.1.20:47323/a", "x", listener))
    }
}
