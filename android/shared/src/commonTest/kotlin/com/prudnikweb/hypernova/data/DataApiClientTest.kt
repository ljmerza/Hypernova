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

    private fun local(base: String, client: OkHttpClient = Net.client) = NetRoute(base, RouteKind.Remote, client)

    private inline fun fails(block: () -> Unit): ApiException {
        try {
            block()
        } catch (e: ApiException) {
            return e
        }
        fail("expected an ApiException")
        throw AssertionError()
    }

    // ── Headers, url, route ──

    @Test fun bearerHeaderWithTokenAndNoneWithout() = server { s, base ->
        s.enqueue(MockResponse().setBody("{}"))
        s.enqueue(MockResponse().setBody("{}"))
        runBlocking {
            Api(base, "tok123456", local(base)).get("/api/a")
            Api(base, null, local(base)).get("/api/b")
        }
        assertEquals("Bearer tok123456", s.takeRequest().getHeader("Authorization"))
        assertNull(s.takeRequest().getHeader("Authorization"))
    }

    @Test fun urlWithAndWithoutTrailingSlash() {
        assertEquals("http://h:1/api/x", Api("http://h:1/", null, local("http://h:1/")).url("/api/x"))
        assertEquals("http://h:1/api/x", Api("http://h:1", null, local("http://h:1")).url("/api/x"))
        assertEquals("http://h:1/api/x", Api("http://h:1/", null).url("/api/x"))
        assertEquals("http://h:1/api/x?q=a", Api("http://h:1", null).url("/api/x?q=a"))
    }

    @Test fun urlFollowsTheFixedRouteNotTheBase() {
        val api = Api("https://paired:1", null, local("http://127.0.0.1:2/"))
        assertEquals("http://127.0.0.1:2/api/x", api.url("/api/x"))
    }

    @Test fun routeIsFixedOrActiveRoutes() {
        val fixed = local("http://h:1")
        assertSame(fixed, Api("http://x:1", null, fixed).route())
        val r = Api("http://x:1", null).route()
        assertEquals("http://x:1", r.base)
        assertSame(Net.client, r.client)
        assertSame(Net.uploads, r.uploads)
    }

    // ── The JSON calls ──

    @Test fun eachJsonMethodSendsItsMethodPathBodyAndType() = server { s, base ->
        repeat(6) { s.enqueue(MockResponse().setBody("""{"success":true}""")) }
        val api = Api(base, "tok123456")
        runBlocking {
            assertTrue(api.get("/api/get").getBoolean("success"))
            api.post("/api/post", JSONObject().put("a", 1))
            api.post("/api/post-default")
            api.put("/api/put", JSONObject().put("b", "x"))
            api.delete("/api/del")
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
        val api = Api(base, null, local(base, client))
        runBlocking {
            api.get("/get"); api.post("/post"); api.put("/put", JSONObject()); api.delete("/delete")
            api.getSlow("/getSlow"); api.postSlow("/postSlow")
            api.upload("/upload", Upload("f", "text/plain", 2) { it.write("hi".toByteArray()) })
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
        val up = Upload("big.bin", "application/octet-stream", length) { out ->
            repeat(48) { out.write(chunk); writes++ }
            out.close() // the caller's code may close what it was given
        }
        val answer = runBlocking { Api(base, "tok123456").upload("/api/upload", up) }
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
        val up = Upload("big.bin", "not a media type", -1) { out -> repeat(40) { out.write(chunk) } }
        runBlocking { Api(base, null).upload("/api/upload", up) }
        val r = s.takeRequest()
        assertNull(r.getHeader("Content-Length"))
        assertEquals("chunked", r.getHeader("Transfer-Encoding"))
        assertNull(r.getHeader("Content-Type"))
        assertEquals(40L * chunk.size, r.bodySize)
    }

    // ── bytes ──

    @Test fun bytesWithTypeAndViewOnly() = server { s, base ->
        s.enqueue(MockResponse().setBody("hello").setHeader("Content-Type", "text/plain; charset=utf-8").setHeader("Watch-Only", "1"))
        s.enqueue(MockResponse().setBody("x").setHeader("Watch-Only", "0"))
        s.enqueue(MockResponse().setResponseCode(404).setBody("""{"refusal":{"cause":"nothing_there","sentence":"No file"}}"""))
        s.enqueue(MockResponse().setBody("0123456789"))
        val api = Api(base, "tok123456")
        runBlocking {
            val f = api.bytes("/api/file")
            assertEquals("hello", String(f.bytes))
            assertEquals("text/plain", f.type)
            assertTrue(f.viewOnly)
            val g = api.bytes("/api/file2")
            assertNull(g.type)
            assertFalse(g.viewOnly)
            val e = fails { api.bytes("/api/missing") }
            assertEquals(Problem.Server, e.problem); assertEquals(404, e.status); assertEquals("nothing_there", e.code)
            val big = fails { api.bytes("/api/big", max = 5) }
            assertEquals(413, big.status); assertEquals("too_large", big.code)
        }
        assertEquals("GET", s.takeRequest().method)
    }

    // ── Reading an answer ──

    @Test fun tooLargeByDeclaredLength() = server { s, base ->
        s.enqueue(MockResponse().setBody("{\"a\":\"" + "x".repeat(100) + "\"}"))
        val e = runBlocking { fails { Api(base, null).get("/api/a", max = 50) } }
        assertEquals(Problem.Server, e.problem); assertEquals(413, e.status); assertEquals("too_large", e.code)
    }

    @Test fun tooLargeByBytesRead() = server { s, base ->
        s.enqueue(MockResponse().setChunkedBody("{\"a\":\"" + "x".repeat(100) + "\"}", 7))
        s.enqueue(MockResponse().setChunkedBody("{\"a\":1}", 3))
        runBlocking {
            val e = fails { Api(base, null).get("/api/a", max = 50) }
            assertEquals(Problem.Server, e.problem); assertEquals(413, e.status); assertEquals("too_large", e.code)
            assertEquals(1, Api(base, null).get("/api/b", max = 7).getInt("a"))
        }
    }

    @Test fun errorWithAndWithoutTheServersErrorObject() = server { s, base ->
        s.enqueue(MockResponse().setResponseCode(409).setBody("""{"refusal":{"cause":"occupied","sentence":"It's busy","nowIn":"s2"}}"""))
        s.enqueue(MockResponse().setResponseCode(500).setBody("<html>oops</html>"))
        runBlocking {
            val api = Api(base, null)
            val e = fails { api.post("/api/x") }
            assertEquals(Problem.Server, e.problem); assertEquals(409, e.status); assertEquals("occupied", e.code)
            assertEquals("It's busy", e.serverMessage); assertEquals("It's busy", e.message)
            assertEquals("s2", e.error!!.getString("nowIn"))
            val f = fails { api.get("/api/y") }
            assertEquals(Problem.Server, f.problem); assertEquals(500, f.status)
            assertNull(f.code); assertNull(f.serverMessage); assertNull(f.error); assertEquals("Server", f.message)
        }
    }

    @Test fun proxyErrorsWithAndWithoutTheErrorObject() = server { s, base ->
        for (status in listOf(502, 503, 504)) {
            s.enqueue(MockResponse().setResponseCode(status).setBody("Bad gateway"))
            s.enqueue(MockResponse().setResponseCode(status).setBody("""{"refusal":{"cause":"still_launching","sentence":"Wait"}}"""))
        }
        runBlocking {
            val api = Api(base, null)
            for (status in listOf(502, 503, 504)) {
                val bare = fails { api.get("/api/x") }
                assertEquals(Problem.NotRunning, bare.problem); assertEquals(status, bare.status)
                val withError = fails { api.get("/api/x") }
                assertEquals(Problem.Server, withError.problem); assertEquals("still_launching", withError.code)
            }
        }
    }

    @Test fun unauthorized() = server { s, base ->
        s.enqueue(MockResponse().setResponseCode(401).setBody("""{"refusal":{"cause":"unpaired","sentence":"Pair again"}}"""))
        val e = runBlocking { fails { Api(base, "tok123456").get("/api/x") } }
        assertEquals(Problem.Unauthorized, e.problem); assertEquals(401, e.status); assertEquals("unpaired", e.code)
    }

    @Test fun emptyGetFailsAndEmptyPostIsAnEmptyObject() = server { s, base ->
        s.enqueue(MockResponse().setBody(""))
        s.enqueue(MockResponse().setBody("  \n "))
        s.enqueue(MockResponse().setResponseCode(204))
        s.enqueue(MockResponse().setBody(" \n"))
        s.enqueue(MockResponse().setBody(""))
        runBlocking {
            val api = Api(base, null)
            val e = fails { api.get("/api/a") }
            assertEquals(Problem.Server, e.problem); assertEquals(200, e.status); assertEquals("empty_body", e.code)
            assertEquals("empty_body", fails { api.getSlow("/api/b") }.code)
            assertEquals(0, api.post("/api/c").length())
            assertEquals(0, api.put("/api/d", JSONObject()).length())
            assertEquals(0, api.delete("/api/e").length())
        }
    }

    @Test fun badJson() = server { s, base ->
        s.enqueue(MockResponse().setBody("not json"))
        s.enqueue(MockResponse().setBody("[1,2]"))
        runBlocking {
            val api = Api(base, null)
            val e = fails { api.get("/api/a") }
            assertEquals(Problem.Server, e.problem); assertEquals(200, e.status); assertEquals("bad_json", e.code)
            assertEquals("bad_json", fails { api.post("/api/b") }.code)
        }
    }

    @Test fun aFailedConnectionIsClassified() {
        // A port nothing listens on: bind one, note it, close it.
        val port = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val e = runBlocking { fails { Api("http://127.0.0.1:$port", null).get("/api/a") } }
        assertTrue(e.cause is java.net.ConnectException)
        assertEquals(Problem.NotRunning, e.problem)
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
            val job = async(Dispatchers.Default, start = CoroutineStart.DEFAULT) { Api(base, null, local(base, client)).get("/api/hang") }
            assertTrue(s.takeRequest(10, TimeUnit.SECONDS) != null)
            job.cancel()
            assertTrue("the HTTP call ended", failed.await(10, TimeUnit.SECONDS))
            assertTrue(calls.single().isCanceled())
            assertTrue(job.isCancelled)
        }
    }

    // ── socket ──

    @Test fun socketOpensWsWithTheBearerHeader() = server { s, base ->
        val serverSide = object : WebSocketListener() {}
        s.enqueue(MockResponse().withWebSocketUpgrade(serverSide))
        val opened = CountDownLatch(1)
        val ws = Api(base + "/", "tok123456").socket("/api/live", object : WebSocketListener() {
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
        val api = Api(base, "tok123456")
        try {
            Net.httpsOnly = true
            val e = runBlocking { fails { api.get("/api/a") } }
            assertEquals(Problem.Cleartext, e.problem)
            assertTrue(e.cause is UnknownServiceException)
            val failure = CountDownLatch(1)
            var why: Throwable? = null
            api.socket("/api/live", object : WebSocketListener() {
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { why = t; failure.countDown() }
            })
            assertTrue(failure.await(10, TimeUnit.SECONDS))
            assertEquals(Problem.Cleartext, Net.classify(why!!).problem)
            assertEquals(0, s.requestCount)
        } finally {
            Net.httpsOnly = false
        }
        assertTrue(runBlocking { api.get("/api/a") }.getBoolean("success"))
        assertEquals(1, s.requestCount)
    }

    // ── errorOf, q, DebugScrub ──

    @Test fun errorOfReadsTheServersError() {
        val e = Api.errorOf(400, """{"refusal":{"cause":"address_wrong","sentence":"Not a URL","field":"endpoint"}}""")
        assertEquals(Problem.Server, e.problem); assertEquals(400, e.status); assertEquals("address_wrong", e.code)
        assertEquals("Not a URL", e.serverMessage); assertEquals("endpoint", e.error!!.getString("field"))
        val numbers = Api.errorOf(400, """{"refusal":{"cause":5,"sentence":null}}""")
        assertEquals("5", numbers.code); assertNull(numbers.serverMessage)
        val noError = Api.errorOf(400, """{"sentence":"x"}""")
        assertNull(noError.code); assertNull(noError.error); assertEquals("Server", noError.message)
        val notObject = Api.errorOf(400, """{"refusal":"text"}""")
        assertNull(notObject.error); assertNull(notObject.code)
        assertEquals(Problem.Unauthorized, Api.errorOf(401, "").problem)
        assertEquals(Problem.Unauthorized, Api.errorOf(401, """{"refusal":{"cause":"x"}}""").problem)
        for (st in listOf(502, 503, 504)) {
            assertEquals(Problem.NotRunning, Api.errorOf(st, "gateway").problem)
            assertEquals(Problem.NotRunning, Api.errorOf(st, """{"refusal":"text"}""").problem)
            assertEquals(Problem.Server, Api.errorOf(st, """{"refusal":{}}""").problem)
        }
        assertEquals(Problem.Server, Api.errorOf(500, "").problem)
        assertEquals(Problem.Server, Api.errorOf(501, "").problem)
    }

    @Test fun apiExceptionMessageAndCause() {
        val cause = IOException("x")
        val e = ApiException(Problem.Tls, cause = cause)
        assertEquals("Tls", e.message); assertNull(e.serverMessage); assertSame(cause, e.cause)
        assertEquals(0, e.status); assertNull(e.code); assertNull(e.error)
        val m = ApiException(Problem.Server, 418, "teapot", "Short and stout")
        assertEquals("Short and stout", m.message); assertEquals("Short and stout", m.serverMessage)
        assertEquals(listOf("NoNetwork", "NoName", "Unreachable", "NotRunning", "Tls", "Cleartext", "Unauthorized", "CodeExpired", "Server", "AppOutdated", "ServerOutdated"), Problem.values().map { it.name })
    }

    @Test fun qEncodesForAQuery() {
        assertEquals("%2Fa+b", Api.q("/a b"))
        assertEquals("%2FUsers%2Fme%2Fd%C3%A9j%C3%A0%26x%3D1", Api.q("/Users/me/déjà&x=1"))
        assertEquals("", Api.q(""))
    }

    @Test fun theTokenIsHandedToDebugScrub() {
        val token = "zebracarpetlampshade"
        assertTrue(DebugScrub.line("sent zebracarpetlampshade now").contains(token))
        Api("http://127.0.0.1:1", token)
        val line = DebugScrub.line("sent zebracarpetlampshade now")
        assertFalse(line.contains(token))
        assertEquals("sent … now", line)
    }
}
