package com.prudnikweb.hypernova.data

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import com.prudnikweb.hypernova.data.DataApiFakes.server
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.UnknownServiceException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class DataApiClientTest {

    private fun local(base: String, client: OkHttpClient = Http.plain) = HttpLane(base, LaneKind.Far, client)

    private inline fun fails(block: () -> Unit): CallerException {
        try {
            block()
        } catch (e: CallerException) {
            return e
        }
        fail("expected an ApiException")
        throw AssertionError()
    }

    // ── Headers, address, lane ──

    @Test fun bearerHeaderWithTokenAndNoneWithout() = server { s, base ->
        s.enqueue(MockResponse().setBody("{}"))
        s.enqueue(MockResponse().setBody("{}"))
        runBlocking {
            Caller(base, "tok123456", local(base)).get("/api/a")
            Caller(base, null, local(base)).get("/api/b")
        }
        assertEquals("Bearer tok123456", s.takeRequest().getHeader("Authorization"))
        assertNull(s.takeRequest().getHeader("Authorization"))
    }

    @Test fun urlWithAndWithoutTrailingSlash() {
        assertEquals("http://h:1/api/x", Caller("http://h:1/", null, local("http://h:1/")).address("/api/x"))
        assertEquals("http://h:1/api/x", Caller("http://h:1", null, local("http://h:1")).address("/api/x"))
        assertEquals("http://h:1/api/x", Caller("http://h:1/", null).address("/api/x"))
        assertEquals("http://h:1/api/x?q=a", Caller("http://h:1", null).address("/api/x?q=a"))
    }

    @Test fun urlFollowsTheFixedRouteNotTheBase() {
        val api = Caller("https://paired:1", null, local("http://127.0.0.1:2/"))
        assertEquals("http://127.0.0.1:2/api/x", api.address("/api/x"))
    }

    @Test fun routeIsFixedOrActiveRoutes() {
        val fixed = local("http://h:1")
        assertSame(fixed, Caller("http://x:1", null, fixed).lane())
        val r = Caller("http://x:1", null).lane()
        assertEquals("http://x:1", r.root)
        assertSame(Http.plain, r.http)
        assertSame(Http.transfers, r.transfers)
    }

    // ── The JSON calls ──

    @Test fun eachJsonMethodSendsItsMethodPathBodyAndType() = server { s, base ->
        repeat(6) { s.enqueue(MockResponse().setBody("""{"success":true}""")) }
        val api = Caller(base, "tok123456")
        runBlocking {
            assertTrue(api.get("/api/get").getBoolean("success"))
            api.send("/api/post", JSONObject().put("a", 1))
            api.send("/api/post-default")
            api.replace("/api/put", JSONObject().put("b", "x"))
            api.erase("/api/del")
            api.postSlow("/api/slow", JSONObject().put("c", true))
        }
        val get = s.takeRequest()
        assertEquals("GET", get.method); assertEquals("/api/get", get.path); assertEquals(0L, get.bodySize)
        val post = s.takeRequest()
        assertEquals("POST", post.method); assertEquals("/api/post", post.path)
        assertEquals("""{"a":1}""", post.body.readUtf8())
        assertEquals("application/json; charset=utf-8", post.getHeader("Content-Type"))
        val postDefault = s.takeRequest()
        assertEquals("{}", postDefault.body.readUtf8())
        assertEquals("application/json; charset=utf-8", postDefault.getHeader("Content-Type"))
        val put = s.takeRequest()
        assertEquals("PUT", put.method); assertEquals("/api/put", put.path)
        assertEquals("""{"b":"x"}""", put.body.readUtf8())
        assertEquals("application/json; charset=utf-8", put.getHeader("Content-Type"))
        val del = s.takeRequest()
        assertEquals("DELETE", del.method); assertEquals("/api/del", del.path)
        val slow = s.takeRequest()
        assertEquals("POST", slow.method); assertEquals("""{"c":true}""", slow.body.readUtf8())
        assertEquals("application/json; charset=utf-8", slow.getHeader("Content-Type"))
    }

    @Test fun slowCallsAndUploadsGoThroughTheRoutesUploads() = server { s, base ->
        val seen = Collections.synchronizedMap(HashMap<String, Int>())
        val client = OkHttpClient.Builder()
            .readTimeout(11, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                seen[chain.request().url.encodedPath] = chain.readTimeoutMillis()
                chain.proceed(chain.request())
            }
            .build()
        repeat(7) { s.enqueue(MockResponse().setBody("{}")) }
        val api = Caller(base, null, local(base, client))
        runBlocking {
            api.get("/get"); api.send("/post"); api.replace("/put", JSONObject()); api.erase("/delete")
            api.getSlow("/getSlow"); api.postSlow("/postSlow")
            api.transfer("/upload", Transfer("f", "text/plain", 2) { it.write("hi".toByteArray()) })
        }
        for (p in listOf("/get", "/post", "/put", "/delete")) assertEquals(p, 11_000, seen[p])
        for (p in listOf("/getSlow", "/postSlow", "/upload")) assertEquals(p, 120_000, seen[p])
        assertEquals("GET", s.takeRequest().method)
    }

    @Test fun uploadStreamsAKnownLength() = server { s, base ->
        s.enqueue(MockResponse().setBody("""{"location":"/up/f"}"""))
        val chunk = ByteArray(64 * 1024) { (it % 251).toByte() }
        var writes = 0
        val length = chunk.size * 48L // 3 MiB
        val up = Transfer("big.bin", "application/octet-stream", length) { out ->
            repeat(48) { out.write(chunk); writes++ }
            out.close() // the caller's code may close what it was given
        }
        val answer = runBlocking { Caller(base, "tok123456").transfer("/api/upload", up) }
        assertEquals("/up/f", answer.getString("location"))
        val r = s.takeRequest()
        assertEquals("POST", r.method)
        assertEquals(length.toString(), r.getHeader("Content-Length"))
        assertNull(r.getHeader("Transfer-Encoding"))
        assertEquals("application/octet-stream", r.getHeader("Content-Type"))
        assertEquals(length, r.bodySize)
        assertEquals(48, writes)
        val got = r.body.readByteArray(chunk.size.toLong())
        assertArrayEquals(chunk, got)
    }

    @Test fun uploadStreamsAnUnknownLengthChunked() = server { s, base ->
        s.enqueue(MockResponse().setBody("{}"))
        val chunk = ByteArray(32 * 1024) { 7 }
        val up = Transfer("big.bin", "not a media type", -1) { out -> repeat(40) { out.write(chunk) } }
        runBlocking { Caller(base, null).transfer("/api/upload", up) }
        val r = s.takeRequest()
        assertNull(r.getHeader("Content-Length"))
        assertEquals("chunked", r.getHeader("Transfer-Encoding"))
        assertNull(r.getHeader("Content-Type"))
        assertEquals(40L * chunk.size, r.bodySize)
    }

    // ── openFile ──

    @Test fun bytesWithTypeAndViewOnly() = server { s, base ->
        s.enqueue(MockResponse().setBody("hello").setHeader("Content-Type", "text/plain; charset=utf-8").setHeader("Watch-Only", "1"))
        s.enqueue(MockResponse().setBody("x").setHeader("Watch-Only", "0"))
        s.enqueue(MockResponse().setResponseCode(404).setBody("""{"refusal":{"cause":"nothing_there","sentence":"No file"}}"""))
        s.enqueue(MockResponse().setBody("0123456789"))
        val api = Caller(base, "tok123456")
        runBlocking {
            val f = api.openFile("/api/file")
            assertEquals("hello", String(f.bytes))
            assertEquals("text/plain", f.type)
            assertTrue(f.viewOnly)
            val g = api.openFile("/api/file2")
            assertNull(g.type)
            assertFalse(g.viewOnly)
            val e = fails { api.openFile("/api/missing") }
            assertEquals(Issue.HostFault, e.issue); assertEquals(404, e.httpCode); assertEquals("nothing_there", e.causeWord)
            val big = fails { api.openFile("/api/big", max = 5) }
            assertEquals(413, big.httpCode); assertEquals("too_large", big.causeWord)
        }
        assertEquals("GET", s.takeRequest().method)
    }

    // ── Reading an answer ──

    @Test fun tooLargeByDeclaredLength() = server { s, base ->
        s.enqueue(MockResponse().setBody("{\"a\":\"" + "x".repeat(100) + "\"}"))
        val e = runBlocking { fails { Caller(base, null).get("/api/a", max = 50) } }
        assertEquals(Issue.HostFault, e.issue); assertEquals(413, e.httpCode); assertEquals("too_large", e.causeWord)
    }

    @Test fun tooLargeByBytesRead() = server { s, base ->
        s.enqueue(MockResponse().setChunkedBody("{\"a\":\"" + "x".repeat(100) + "\"}", 7))
        s.enqueue(MockResponse().setChunkedBody("{\"a\":1}", 3))
        runBlocking {
            val e = fails { Caller(base, null).get("/api/a", max = 50) }
            assertEquals(Issue.HostFault, e.issue); assertEquals(413, e.httpCode); assertEquals("too_large", e.causeWord)
            assertEquals(1, Caller(base, null).get("/api/b", max = 7).getInt("a"))
        }
    }

    @Test fun errorWithAndWithoutTheServersErrorObject() = server { s, base ->
        s.enqueue(MockResponse().setResponseCode(409).setBody("""{"refusal":{"cause":"occupied","sentence":"It's busy","nowIn":"s2"}}"""))
        s.enqueue(MockResponse().setResponseCode(500).setBody("<html>oops</html>"))
        runBlocking {
            val api = Caller(base, null)
            val e = fails { api.send("/api/x") }
            assertEquals(Issue.HostFault, e.issue); assertEquals(409, e.httpCode); assertEquals("occupied", e.causeWord)
            assertEquals("It's busy", e.sentence); assertEquals("It's busy", e.message)
            assertEquals("s2", e.trouble!!.getString("nowIn"))
            val f = fails { api.get("/api/y") }
            assertEquals(Issue.HostFault, f.issue); assertEquals(500, f.httpCode)
            assertNull(f.causeWord); assertNull(f.sentence); assertNull(f.trouble); assertEquals("Server", f.message)
        }
    }

    @Test fun proxyErrorsWithAndWithoutTheErrorObject() = server { s, base ->
        for (status in listOf(502, 503, 504)) {
            s.enqueue(MockResponse().setResponseCode(status).setBody("Bad gateway"))
            s.enqueue(MockResponse().setResponseCode(status).setBody("""{"refusal":{"cause":"still_launching","sentence":"Wait"}}"""))
        }
        runBlocking {
            val api = Caller(base, null)
            for (status in listOf(502, 503, 504)) {
                val bare = fails { api.get("/api/x") }
                assertEquals(Issue.Stopped, bare.issue); assertEquals(status, bare.httpCode)
                val withError = fails { api.get("/api/x") }
                assertEquals(Issue.HostFault, withError.issue); assertEquals("still_launching", withError.causeWord)
            }
        }
    }

    @Test fun unauthorized() = server { s, base ->
        s.enqueue(MockResponse().setResponseCode(401).setBody("""{"refusal":{"cause":"unpaired","sentence":"Pair again"}}"""))
        val e = runBlocking { fails { Caller(base, "tok123456").get("/api/x") } }
        assertEquals(Issue.Unenrolled, e.issue); assertEquals(401, e.httpCode); assertEquals("unpaired", e.causeWord)
    }

    @Test fun emptyGetFailsAndEmptyPostIsAnEmptyObject() = server { s, base ->
        s.enqueue(MockResponse().setBody(""))
        s.enqueue(MockResponse().setBody("  \n "))
        s.enqueue(MockResponse().setResponseCode(204))
        s.enqueue(MockResponse().setBody(" \n"))
        s.enqueue(MockResponse().setBody(""))
        runBlocking {
            val api = Caller(base, null)
            val e = fails { api.get("/api/a") }
            assertEquals(Issue.HostFault, e.issue); assertEquals(200, e.httpCode); assertEquals("empty_body", e.causeWord)
            assertEquals("empty_body", fails { api.getSlow("/api/b") }.causeWord)
            assertEquals(0, api.send("/api/c").length())
            assertEquals(0, api.replace("/api/d", JSONObject()).length())
            assertEquals(0, api.erase("/api/e").length())
        }
    }

    @Test fun badJson() = server { s, base ->
        s.enqueue(MockResponse().setBody("not json"))
        s.enqueue(MockResponse().setBody("[1,2]"))
        runBlocking {
            val api = Caller(base, null)
            val e = fails { api.get("/api/a") }
            assertEquals(Issue.HostFault, e.issue); assertEquals(200, e.httpCode); assertEquals("bad_json", e.causeWord)
            assertEquals("bad_json", fails { api.send("/api/b") }.causeWord)
        }
    }

    @Test fun aFailedConnectionIsClassified() {
        // A port nothing listens on: bind one, note it, close it.
        val port = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val e = runBlocking { fails { Caller("http://127.0.0.1:$port", null).get("/api/a") } }
        assertTrue(e.cause is java.net.ConnectException)
        assertEquals(Issue.Stopped, e.issue)
    }

    @Test fun cancellingTheCoroutineCancelsTheCall() = server { s, base ->
        s.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val failed = CountDownLatch(1)
        val calls = Collections.synchronizedList(ArrayList<Call>())
        val client = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun callStart(call: Call) { calls += call }
            override fun callFailed(call: Call, ioe: IOException) { failed.countDown() }
        }).build()
        runBlocking {
            val job = async(Dispatchers.Default, start = CoroutineStart.DEFAULT) { Caller(base, null, local(base, client)).get("/api/hang") }
            assertTrue(s.takeRequest(10, TimeUnit.SECONDS) != null)
            job.cancel()
            assertTrue("the HTTP call ended", failed.await(10, TimeUnit.SECONDS))
            assertTrue(calls.single().isCanceled())
            assertTrue(job.isCancelled)
        }
    }

    // ── openLive ──

    @Test fun socketOpensWsWithTheBearerHeader() = server { s, base ->
        val serverSide = object : WebSocketListener() {}
        s.enqueue(MockResponse().withWebSocketUpgrade(serverSide))
        val opened = CountDownLatch(1)
        val ws = Caller(base + "/", "tok123456").openLive("/api/live", object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { opened.countDown() }
        })
        try {
            assertTrue(opened.await(10, TimeUnit.SECONDS))
            val r = s.takeRequest()
            assertEquals("/api/live", r.path)
            assertEquals("Bearer tok123456", r.getHeader("Authorization"))
            assertEquals("websocket", r.getHeader("Upgrade"))
        } finally {
            ws.cancel()
        }
    }

    // ── httpsOnly ──

    @Test fun httpsOnlyRefusesPlainHttpAndAllowsItOnceOff() = server { s, base ->
        s.enqueue(MockResponse().setBody("""{"success":true}"""))
        val api = Caller(base, "tok123456")
        try {
            Http.httpsOnly = true
            val e = runBlocking { fails { api.get("/api/a") } }
            assertEquals(Issue.Unencrypted, e.issue)
            assertTrue(e.cause is UnknownServiceException)
            val failure = CountDownLatch(1)
            var why: Throwable? = null
            api.openLive("/api/live", object : WebSocketListener() {
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { why = t; failure.countDown() }
            })
            assertTrue(failure.await(10, TimeUnit.SECONDS))
            assertEquals(Issue.Unencrypted, Http.problemOf(why!!).issue)
            assertEquals(0, s.requestCount)
        } finally {
            Http.httpsOnly = false
        }
        assertTrue(runBlocking { api.get("/api/a") }.getBoolean("success"))
        assertEquals(1, s.requestCount)
    }

    // ── refusalOf, escape, DebugScrub ──

    @Test fun errorOfReadsTheServersError() {
        val e = Caller.refusalOf(400, """{"refusal":{"cause":"address_wrong","sentence":"Not a URL","field":"endpoint"}}""")
        assertEquals(Issue.HostFault, e.issue); assertEquals(400, e.httpCode); assertEquals("address_wrong", e.causeWord)
        assertEquals("Not a URL", e.sentence); assertEquals("endpoint", e.trouble!!.getString("field"))
        val numbers = Caller.refusalOf(400, """{"refusal":{"cause":5,"sentence":null}}""")
        assertEquals("5", numbers.causeWord); assertNull(numbers.sentence)
        val noError = Caller.refusalOf(400, """{"sentence":"x"}""")
        assertNull(noError.causeWord); assertNull(noError.trouble); assertEquals("Server", noError.message)
        val notObject = Caller.refusalOf(400, """{"refusal":"text"}""")
        assertNull(notObject.trouble); assertNull(notObject.causeWord)
        assertEquals(Issue.Unenrolled, Caller.refusalOf(401, "").issue)
        assertEquals(Issue.Unenrolled, Caller.refusalOf(401, """{"refusal":{"cause":"x"}}""").issue)
        for (st in listOf(502, 503, 504)) {
            assertEquals(Issue.Stopped, Caller.refusalOf(st, "gateway").issue)
            assertEquals(Issue.Stopped, Caller.refusalOf(st, """{"refusal":"text"}""").issue)
            assertEquals(Issue.HostFault, Caller.refusalOf(st, """{"refusal":{}}""").issue)
        }
        assertEquals(Issue.HostFault, Caller.refusalOf(500, "").issue)
        assertEquals(Issue.HostFault, Caller.refusalOf(501, "").issue)
    }

    @Test fun apiExceptionMessageAndCause() {
        val cause = IOException("x")
        val e = CallerException(Issue.BadTls, cause = cause)
        assertEquals("Tls", e.message); assertNull(e.sentence); assertSame(cause, e.cause)
        assertEquals(0, e.httpCode); assertNull(e.causeWord); assertNull(e.trouble)
        val m = CallerException(Issue.HostFault, 418, "teapot", "Short and stout")
        assertEquals("Short and stout", m.message); assertEquals("Short and stout", m.sentence)
        assertEquals(listOf("Offline", "NoName", "NoRoute", "Stopped", "BadTls", "Unencrypted", "Unenrolled", "CodeSpent", "HostFault", "AppOutdated", "ServerOutdated"), Issue.values().map { it.name })
    }

    @Test fun qEncodesForAQuery() {
        assertEquals("%2Fa+b", Caller.escape("/a b"))
        assertEquals("%2FUsers%2Fme%2Fd%C3%A9j%C3%A0%26x%3D1", Caller.escape("/Users/me/déjà&x=1"))
        assertEquals("", Caller.escape(""))
    }

    @Test fun theTokenIsHandedToDebugScrub() {
        val token = "zebracarpetlampshade"
        assertTrue(DebugScrub.line("sent zebracarpetlampshade now").contains(token))
        Caller("http://127.0.0.1:1", token)
        val line = DebugScrub.line("sent zebracarpetlampshade now")
        assertFalse(line.contains(token))
        assertEquals("sent … now", line)
    }
}
