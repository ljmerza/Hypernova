package com.prudnikweb.hypernova.data.term

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TermKeysTest {
    @Test fun controlCodes() {
        assertEquals('\u0012', controlCodeOf('r'))
        assertEquals('\u0012', controlCodeOf('R'))
        assertEquals('\u0001', controlCodeOf('a'))
        assertEquals('\u001a', controlCodeOf('Z'))
        assertEquals('\u001b', controlCodeOf('['))
        assertEquals('\u0000', controlCodeOf('@'))
        assertEquals('\u001c', controlCodeOf('\\'))
        assertEquals('\u001f', controlCodeOf('_'))
        assertNull(controlCodeOf('1'))
        assertNull(controlCodeOf(' '))
        assertNull(controlCodeOf('!'))
        assertNull(controlCodeOf('~'))
        assertNull(controlCodeOf('é'))
    }

    private val refused: (String) -> Boolean = { url ->
        val l = url.lowercase()
        listOf("javascript:", "file:", "intent:", "hypernova:", "data:").any { l.startsWith(it) } ||
            l == "https://" || l == "http://"
    }

    @Test fun links() {
        assertEquals("http://x.org/a", linkToOpen("http://x.org/a", refused))
        assertEquals("https://x.org", linkToOpen("https://x.org", refused))
        assertEquals("HTTPS://X.ORG", linkToOpen("HTTPS://X.ORG", refused))
        assertEquals("HtTp://x", linkToOpen("HtTp://x", refused))
    }

    @Test fun linkLength() {
        val base = "https://x.org/"
        val ok = base + "a".repeat(8192 - base.length)
        assertEquals(ok, linkToOpen(ok, refused))
        assertNull(linkToOpen(ok + "a", refused))
    }

    @Test fun refusals() {
        for (u in listOf("javascript:alert(1)", "file:///etc/passwd", "intent://x#Intent;end", "hypernova:x", "data:text/html,hi", "ftp://x", "", "mailto:a@b")) {
            assertNull(linkToOpen(u, refused), u)
        }
        assertNull(linkToOpen("https://", refused))
        assertNull(linkToOpen("https://fine.org", { true }))
        var asked: String? = null
        linkToOpen("https://fine.org", { asked = it; false })
        assertEquals("https://fine.org", asked)
    }
}
