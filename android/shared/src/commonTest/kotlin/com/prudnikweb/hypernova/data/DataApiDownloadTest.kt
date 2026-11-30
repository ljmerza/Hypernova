package com.prudnikweb.hypernova.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import com.prudnikweb.hypernova.data.DataApiFakes.server
import com.prudnikweb.hypernova.data.files.FetchResult
import com.prudnikweb.hypernova.data.files.ResumePoint
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.EOFException
import java.io.File
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class DataApiDownloadTest {
    private val dir: File = Files.createTempDirectory("dataapi-dl").toFile()
    private val content = ByteArray(300_000) { (it * 31 % 256).toByte() }

    @After fun cleanUp() {
        dir.deleteRecursively()
    }

    /** What the callbacks saw, in order: `start:<etag>` and `done/total`. */
    private val events: MutableList<String> = Collections.synchronizedList(ArrayList())

    private suspend fun fetch(api: Caller, path: String, target: File, resume: ResumePoint?): FetchResult =
        api.fetch(path, target, resume, onStart = { events += "start:$it" }, onProgress = { d, t -> events += "$d/$t" })

    private fun body(bytes: ByteArray) = Buffer().write(bytes)

    private inline fun fails(block: () -> Unit): CallerException {
        try {
            block()
        } catch (e: CallerException) {
            return e
        }
        fail("expected an ApiException")
        throw AssertionError()
    }

    @Test fun wholeFileIntoNewFolders() = server { s, base ->
        s.enqueue(MockResponse().setBody(body(content)).setHeader("ETag", "\"e1\""))
        val target = File(dir, "a/b/file.bin")
        val result = runBlocking { fetch(Caller(base, "tok123456"), "/api/files/x", target, null) }
        assertEquals(FetchResult(content.size.toLong(), "\"e1\""), result)
        assertArrayEquals(content, target.readBytes())
        val r = s.takeRequest()
        assertEquals("/api/files/x", r.path)
        assertEquals("Bearer tok123456", r.getHeader("Authorization"))
        assertNull(r.getHeader("Range")); assertNull(r.getHeader("If-Range"))
        assertEquals("start:\"e1\"", events.first())
        assertEquals("0/${content.size}", events[1])
        assertEquals("${content.size}/${content.size}", events.last())
        // Progress never goes back.
        val dones = events.drop(1).map { it.substringBefore('/').toLong() }
        assertEquals(dones.sorted(), dones)
    }

    @Test fun resumedFrom206Appends() = server { s, base ->
        val from = 100_000
        s.enqueue(
            MockResponse().setResponseCode(206).setBody(body(content.copyOfRange(from, content.size)))
                .setHeader("Content-Range", "bytes $from-${content.size - 1}/${content.size}").setHeader("ETag", "e1"),
        )
        val target = File(dir, "part.bin").apply { writeBytes(content.copyOfRange(0, from)) }
        val result = runBlocking { fetch(Caller(base, null), "/api/files/x", target, ResumePoint(from.toLong(), "e1")) }
        assertEquals(FetchResult(content.size.toLong(), "e1"), result)
        assertArrayEquals(content, target.readBytes())
        val r = s.takeRequest()
        assertEquals("bytes=$from-", r.getHeader("Range"))
        assertEquals("e1", r.getHeader("If-Range"))
        assertNull(r.getHeader("Authorization"))
        assertEquals(listOf("start:e1", "$from/${content.size}"), events.take(2))
        assertEquals("${content.size}/${content.size}", events.last())
    }

    @Test fun a200ToAResumeStartsOver() = server { s, base ->
        s.enqueue(MockResponse().setBody(body(content)).setHeader("ETag", "e2"))
        val target = File(dir, "part.bin").apply { writeBytes(ByteArray(5_000) { 9 }) }
        val result = runBlocking { fetch(Caller(base, null), "/api/files/x", target, ResumePoint(5_000, "e1")) }
        assertEquals(FetchResult(content.size.toLong(), "e2"), result)
        assertArrayEquals(content, target.readBytes())
        assertEquals("0/${content.size}", events[1])
    }

    @Test fun a416DeletesTheTarget() = server { s, base ->
        s.enqueue(MockResponse().setResponseCode(416))
        val target = File(dir, "part.bin").apply { writeBytes(ByteArray(10)) }
        val e = runBlocking { fails { fetch(Caller(base, null), "/api/files/x", target, ResumePoint(10, "e1")) } }
        assertEquals(Issue.NoRoute, e.issue); assertEquals(416, e.httpCode); assertEquals("range", e.causeWord)
        assertFalse(target.exists())
        assertTrue(events.isEmpty())
    }

    @Test fun a206ThatDoesNotFitDeletesTheTarget() = server { s, base ->
        s.enqueue(MockResponse().setResponseCode(206).setBody(body(content.copyOfRange(0, 1000))).setHeader("Content-Range", "bytes 0-999/${content.size}"))
        s.enqueue(MockResponse().setResponseCode(206).setBody(body(content.copyOfRange(0, 1000))))
        val target = File(dir, "part.bin").apply { writeBytes(ByteArray(10)) }
        runBlocking {
            val e = fails { fetch(Caller(base, null), "/api/files/x", target, ResumePoint(10, "e1")) }
            assertEquals(Issue.NoRoute, e.issue); assertEquals(206, e.httpCode); assertEquals("bad_range", e.causeWord)
            assertFalse(target.exists())
            target.writeBytes(ByteArray(10))
            assertEquals("bad_range", fails { fetch(Caller(base, null), "/api/files/x", target, ResumePoint(10, "e1")) }.causeWord)
            assertFalse(target.exists())
        }
        assertTrue(events.isEmpty())
    }

    @Test fun anotherErrorStatusIsTheServersError() = server { s, base ->
        s.enqueue(MockResponse().setResponseCode(404).setBody("""{"refusal":{"cause":"nothing_there","sentence":"Gone"}}"""))
        val e = runBlocking { fails { fetch(Caller(base, null), "/api/files/x", File(dir, "x"), null) } }
        assertEquals(Issue.HostFault, e.issue); assertEquals(404, e.httpCode); assertEquals("nothing_there", e.causeWord)
    }

    @Test fun fewerBytesThanTheTotalIsADroppedConnection() = server { s, base ->
        s.enqueue(MockResponse().setResponseCode(206).setBody(body(content.copyOfRange(0, 1000))).setHeader("Content-Range", "bytes 0-999/5000"))
        val target = File(dir, "part.bin")
        val e = runBlocking { fails { fetch(Caller(base, null), "/api/files/x", target, null) } }
        assertEquals(Issue.NoRoute, e.issue)
        assertTrue(e.cause is EOFException)
        assertEquals("The connection dropped.", e.cause!!.message)
        assertEquals("1000/5000", events.last())
    }

    @Test fun aConnectionCutShortIsClassified() = server { s, base ->
        s.enqueue(MockResponse().setBody(body(content)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        val e = runBlocking { fails { fetch(Caller(base, null), "/api/files/x", File(dir, "part.bin"), null) } }
        assertEquals(Issue.NoRoute, e.issue)
        assertTrue(e.cause is java.io.IOException)
    }

    @Test fun aWholeUrlIsUsedAsItIs() = server { s, base ->
        s.enqueue(MockResponse().setBody("abc"))
        val api = Caller("https://elsewhere.invalid:1", "tok123456", HttpLane("http://127.0.0.1:1", LaneKind.Far, Http.plain))
        val result = runBlocking { fetch(api, "$base/download/abc?pass=t", File(dir, "f"), null) }
        assertEquals(3L, result.totalBytes)
        assertNull(result.tag)
        val r = s.takeRequest()
        assertEquals("/download/abc?pass=t", r.path)
        assertEquals("Bearer tok123456", r.getHeader("Authorization"))
        assertEquals(listOf("start:null", "0/3", "3/3"), events.toList())
    }

    @Test fun anUnknownLengthCountsWithoutATotal() = server { s, base ->
        s.enqueue(MockResponse().setChunkedBody(body(content.copyOfRange(0, 5000)), 1024))
        val result = runBlocking { fetch(Caller(base, null), "/f", File(dir, "f"), null) }
        assertEquals(5000L, result.totalBytes)
        assertEquals("0/-1", events[1])
        assertEquals("5000/-1", events.last())
    }

    @Test fun cancellingStopsTheDownloadAsCancelled() = server { s, base ->
        s.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        runBlocking {
            val job = async(Dispatchers.Default) { fetch(Caller(base, null), "/f", File(dir, "f"), null) }
            assertTrue(s.takeRequest(10, TimeUnit.SECONDS) != null)
            job.cancel()
            val ended = CountDownLatch(1)
            var cause: Throwable? = null
            job.invokeOnCompletion { cause = it; ended.countDown() }
            assertTrue(ended.await(10, TimeUnit.SECONDS))
            assertTrue(cause is CancellationException)
            assertFalse(cause is CallerException)
        }
    }
}
