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

/** The failures `Api` makes itself with one of its fixed codes carry no cause (CHANGE-1). */
class DataApiNoCauseTest {
    private inline fun fails(block: () -> Unit): ApiException {
        try {
            block()
        } catch (e: ApiException) {
            return e
        }
        fail("expected an ApiException")
        throw AssertionError()
    }

    private fun assertFixed(e: ApiException, problem: Problem, status: Int, code: String) {
        assertEquals(problem, e.problem)
        assertEquals(status, e.status)
        assertEquals(code, e.code)
        assertNull("$code must carry no cause", e.cause)
    }

    @Test fun htmlAnswerIsBadJsonWithNoCause() = server { s, base ->
        s.enqueue(MockResponse().setResponseCode(200).setBody("<html>not json</html>"))
        val e = runBlocking { fails { Api(base, null).get("/api/a") } }
        assertFixed(e, Problem.Server, 200, "bad_json")
        assertEquals("GET", s.takeRequest().method)
    }

    @Test fun emptyBodyHasNoCause() = server { s, base ->
        s.enqueue(MockResponse().setBody(""))
        val e = runBlocking { fails { Api(base, null).get("/api/a") } }
        assertFixed(e, Problem.Server, 200, "empty_body")
    }

    @Test fun tooLargeHasNoCause() = server { s, base ->
        s.enqueue(MockResponse().setBody("{\"a\":\"" + "x".repeat(100) + "\"}"))
        s.enqueue(MockResponse().setChunkedBody("{\"a\":\"" + "x".repeat(100) + "\"}", 7))
        runBlocking {
            assertFixed(fails { Api(base, null).get("/api/a", max = 50) }, Problem.Server, 413, "too_large")
            assertFixed(fails { Api(base, null).get("/api/b", max = 50) }, Problem.Server, 413, "too_large")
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
                val range = fails { Api(base, null).download("/api/files/x", target, ResumePoint(10, "e1"), onStart = {}, onProgress = { _, _ -> }) }
                assertFixed(range, Problem.Unreachable, 416, "range")
                target.writeBytes(ByteArray(10))
                val bad = fails { Api(base, null).download("/api/files/x", target, ResumePoint(10, "e1"), onStart = {}, onProgress = { _, _ -> }) }
                assertFixed(bad, Problem.Unreachable, 206, "bad_range")
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
