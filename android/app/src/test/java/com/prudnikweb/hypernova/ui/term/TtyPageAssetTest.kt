package com.prudnikweb.hypernova.ui.term

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TtyPageAssetTest {
    private val host = "app.local"
    private val files = mapOf("/" to "index.html", "/term.js" to "term.js", "/font.ttf" to "font.ttf")
    private val assetFor: (String?) -> String? = { files[it] }

    private fun stream(text: String): InputStream = ByteArrayInputStream(text.toByteArray())

    private fun assertNotFound(answer: AssetAnswer?) {
        assertNotNull(answer)
        answer!!
        assertEquals("text/plain", answer.mimeType)
        assertEquals("utf-8", answer.encoding)
        assertEquals(404, answer.status)
        assertEquals("Not Found", answer.reason)
        assertTrue(answer.headers.isEmpty())
        assertEquals(-1, answer.body.read())
    }

    @Test fun otherHostIsNotIntercepted() {
        val answer = answerAssetRequest("example.com", "/term.js", host, assetFor) {
            fail("must not open anything"); stream("")
        }
        assertNull(answer)
    }

    @Test fun nullHostIsNotIntercepted() {
        assertNull(answerAssetRequest(null, "/", host, assetFor) { stream("") })
    }

    @Test fun hostDifferingOnlyInCaseIsNotIntercepted() {
        assertNull(answerAssetRequest("App.Local", "/term.js", host, assetFor) { stream("") })
        assertNull(answerAssetRequest("APP.LOCAL", "/term.js", host, assetFor) { stream("") })
    }

    @Test fun hostMatchIsExactBothWays() {
        assertNotNull(answerAssetRequest("Mixed.Host", "/term.js", "Mixed.Host", assetFor) { stream("") })
        assertNull(answerAssetRequest("mixed.host", "/term.js", "Mixed.Host", assetFor) { stream("") })
        assertNull(answerAssetRequest("app.local.", "/term.js", host, assetFor) { stream("") })
    }

    @Test fun otherHostDoesNotConsultAssetFor() {
        var asked = false
        answerAssetRequest("other", "/", host, { asked = true; "x" }) { stream("") }
        assertTrue(!asked)
    }

    @Test fun knownFileIsServed() {
        val body = stream("console.log(1)")
        var opened: String? = null
        val answer = answerAssetRequest(host, "/term.js", host, assetFor) { opened = it; body }!!
        assertEquals("term.js", opened)
        assertEquals("text/javascript", answer.mimeType)
        assertEquals("utf-8", answer.encoding)
        assertEquals(200, answer.status)
        assertSame(body, answer.body)
    }

    @Test fun mimeFollowsTheFileNameNotThePath() {
        val answer = answerAssetRequest(host, "/", host, assetFor) { stream("<html>") }!!
        assertEquals("text/html", answer.mimeType)
        val font = answerAssetRequest(host, "/font.ttf", host, assetFor) { stream("") }!!
        assertEquals("font/ttf", font.mimeType)
    }

    @Test fun unknownFileIsNotFound() {
        assertNotFound(answerAssetRequest(host, "/missing.css", host, assetFor) {
            fail("must not open anything"); stream("")
        })
    }

    @Test fun failingOpenIsNotFound() {
        assertNotFound(answerAssetRequest(host, "/term.js", host, assetFor) { throw IOException("gone") })
    }

    @Test fun pathIsPassedAsGivenIncludingNull() {
        val seen = mutableListOf<String?>()
        val record: (String?) -> String? = { seen += it; null }
        answerAssetRequest(host, null, host, record) { stream("") }
        answerAssetRequest(host, "/a/b.js", host, record) { stream("") }
        assertEquals(listOf(null, "/a/b.js"), seen)
    }

    @Test fun nullPathMayStillNameAFile() {
        val answer = answerAssetRequest(host, null, host, { if (it == null) "index.html" else null }) { stream("") }!!
        assertEquals(200, answer.status)
        assertEquals("text/html", answer.mimeType)
    }

    @Test fun navigationIsAlwaysRefused() {
        assertTrue(refusesNavigation("https://example.com/"))
        assertTrue(refusesNavigation("https://$host/other.html"))
        assertTrue(refusesNavigation(null))
    }
}
