package com.prudnikweb.hypernova.data

import kotlinx.coroutines.runBlocking
import com.prudnikweb.hypernova.data.DataApiFakes.server
import com.prudnikweb.hypernova.data.files.ResumePoint
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The failures `Caller` makes itself with one of its fixed codes carry no cause (CHANGE-1). */
class DataApiNoCauseTest {
    private inline fun fails(block: () -> Unit): CallerException {
        try {
            block()
        } catch (e: CallerException) {
            return e
        }
        fail("expected an ApiException")
        throw AssertionError()
    }

    private fun assertFixed(e: CallerException, problem: Issue, status: Int, code: String) {
        assertEquals(problem, e.issue)
        assertEquals(status, e.httpCode)
        assertEquals(code, e.causeWord)
        assertNull("$code must carry no cause", e.cause)
    }

    @Test fun htmlAnswerIsBadJsonWithNoCause() = server { s, base ->
        s.enqueue(MockResponse().setResponseCode(200).setBody("<html>not json</html>"))
        val e = runBlocking { fails { Caller(base, null).get("/api/a") } }
        assertFixed(e, Issue.HostFault, 200, "bad_json")
        assertEquals("GET", s.takeRequest().method)
    }

    @Test fun emptyBodyHasNoCause() = server { s, base ->
        s.enqueue(MockResponse().setBody(""))
        val e = runBlocking { fails { Caller(base, null).get("/api/a") } }
        assertFixed(e, Issue.HostFault, 200, "empty_body")
    }

    @Test fun tooLargeHasNoCause() = server { s, base ->
        s.enqueue(MockResponse().setBody("{\"a\":\"" + "x".repeat(100) + "\"}"))
        s.enqueue(MockResponse().setChunkedBody("{\"a\":\"" + "x".repeat(100) + "\"}", 7))
        runBlocking {
            assertFixed(fails { Caller(base, null).get("/api/a", max = 50) }, Issue.HostFault, 413, "too_large")
            assertFixed(fails { Caller(base, null).get("/api/b", max = 50) }, Issue.HostFault, 413, "too_large")
        }
    }

    @Test fun rangeAndBadRangeHaveNoCause() = server { s, base ->
        val dir: File = Files.createTempDirectory("dataapi-nocause").toFile()
        try {
            s.enqueue(MockResponse().setResponseCode(416))
            s.enqueue(MockResponse().setResponseCode(206).setBody(Buffer().write(ByteArray(1000))))
            val target = File(dir, "part.bin")
            runBlocking {
                target.writeBytes(ByteArray(10))
                val range = fails { Caller(base, null).fetch("/api/files/x", target, ResumePoint(10, "e1"), onStart = {}, onProgress = { _, _ -> }) }
                assertFixed(range, Issue.NoRoute, 416, "range")
                target.writeBytes(ByteArray(10))
                val bad = fails { Caller(base, null).fetch("/api/files/x", target, ResumePoint(10, "e1"), onStart = {}, onProgress = { _, _ -> }) }
                assertFixed(bad, Issue.NoRoute, 206, "bad_range")
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
