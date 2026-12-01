package com.prudnikweb.hypernova.ui.term

import org.junit.Assert.assertEquals
import org.junit.Test

class TtyPageMimeTest {
    private val octet = "application/octet-stream"

    @Test fun knownExtensions() {
        assertEquals("text/html", mimeTypeFor("index.html"))
        assertEquals("text/javascript", mimeTypeFor("term.js"))
        assertEquals("text/css", mimeTypeFor("style.css"))
        assertEquals("font/ttf", mimeTypeFor("mono.ttf"))
    }

    @Test fun upperCase() {
        assertEquals("text/html", mimeTypeFor("INDEX.HTML"))
        assertEquals("text/javascript", mimeTypeFor("TERM.JS"))
        assertEquals("text/css", mimeTypeFor("STYLE.CSS"))
        assertEquals("font/ttf", mimeTypeFor("MONO.TTF"))
    }

    @Test fun mixedCase() {
        assertEquals("text/html", mimeTypeFor("a.Html"))
        assertEquals("text/javascript", mimeTypeFor("a.Js"))
        assertEquals("text/css", mimeTypeFor("a.cSs"))
        assertEquals("font/ttf", mimeTypeFor("a.TtF"))
    }

    @Test fun otherExtensionsAreOctetStream() {
        assertEquals(octet, mimeTypeFor("logo.png"))
        assertEquals(octet, mimeTypeFor("data.json"))
        assertEquals(octet, mimeTypeFor("page.htm"))
    }

    @Test fun noExtension() {
        assertEquals(octet, mimeTypeFor("README"))
        assertEquals(octet, mimeTypeFor(""))
        assertEquals(octet, mimeTypeFor("trailing."))
    }

    @Test fun dotOnlyInFolderName() {
        assertEquals(octet, mimeTypeFor("web.js/readme"))
        assertEquals(octet, mimeTypeFor("assets/v1.html/file"))
        assertEquals("text/css", mimeTypeFor("v1.2/site.css"))
    }

    @Test fun doubleExtensionUsesTheLast() {
        assertEquals("text/javascript", mimeTypeFor("a.min.js"))
        assertEquals(octet, mimeTypeFor("a.js.map"))
        assertEquals("text/css", mimeTypeFor("dir/a.min.css"))
    }
}
