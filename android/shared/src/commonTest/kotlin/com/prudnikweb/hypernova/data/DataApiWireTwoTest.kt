package com.prudnikweb.hypernova.data

import kotlinx.coroutines.runBlocking
import com.prudnikweb.hypernova.data.DataApiFakes.server
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The server's protocol 2 (CHANGE-3): the version header, a 426, the refusal's shape, and old names no longer read. */
class DataApiWireTwoTest {

    private inline fun fails(block: () -> Unit): ApiException {
        try {
            block()
        } catch (e: ApiException) {
            return e
        }
        fail("expected an ApiException")
        throw AssertionError()
    }

    @Test fun theProtocolConstantsAndProblems() {
        assertEquals(2, Api.PROTOCOL)
        assertEquals("Protocol", Api.PROTOCOL_HEADER)
        val names = Problem.values().map { it.name }
        assertEquals(listOf("AppOutdated", "ServerOutdated"), names.takeLast(2))
        assertEquals(11, names.size)
    }

    @Test fun everyRequestCarriesTheProtocolHeader() = server { s, base ->
        val dir: File = Files.createTempDirectory("dataapi-wire2").toFile()
        try {
            repeat(8) { s.enqueue(MockResponse().setBody("{}")) }
            s.enqueue(MockResponse().setBody("bytes"))
            s.enqueue(MockResponse().setBody("abc"))
            s.enqueue(MockResponse().setBody("abc"))
            val withToken = Api(base, "tok123456")
            val noToken = Api(base, null)
            runBlocking {
                withToken.get("/api/get")
                noToken.get("/api/get-no-token")
                withToken.getSlow("/api/get-slow")
                withToken.post("/api/post", JSONObject().put("a", 1))
                withToken.postSlow("/api/post-slow")
                withToken.put("/api/put", JSONObject())
                withToken.delete("/api/delete")
                withToken.upload("/api/uploads", Upload("f", "text/plain", 2) { it.write("hi".toByteArray()) })
                withToken.bytes("/api/document")
                withToken.download("/api/download", File(dir, "a"), null) { _, _ -> }
                withToken.download("$base/download/whole", File(dir, "b"), null) { _, _ -> }
            }
            val paths = listOf(
                "/api/get", "/api/get-no-token", "/api/get-slow", "/api/post", "/api/post-slow", "/api/put", "/api/delete",
                "/api/uploads", "/api/document", "/api/download", "/download/whole",
            )
            for (p in paths) {
                val r = s.takeRequest()
                assertEquals(p, r.path)
                assertEquals(p, "2", r.getHeader("Protocol"))
                if (p == "/api/get-no-token") assertNull(r.getHeader("Authorization"))
                else assertEquals(p, "Bearer tok123456", r.getHeader("Authorization"))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun theSocketUpgradeCarriesTheProtocolHeader() = server { s, base ->
        s.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {}))
        val opened = CountDownLatch(1)
        val ws = Api(base, null).socket("/api/live", object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { opened.countDown() }
        })
        try {
            assertTrue(opened.await(10, TimeUnit.SECONDS))
            val r = s.takeRequest()
            assertEquals("/api/live", r.path)
            assertEquals("websocket", r.getHeader("Upgrade"))
            assertEquals("2", r.getHeader("Protocol"))
            assertNull(r.getHeader("Authorization"))
        } finally {
            ws.cancel()
        }
    }

    @Test fun a426IsAVersionMismatch() {
        val server = Api.errorOf(426, """{"refusal":{"cause":"server_too_old","sentence":"Update the server"}}""")
        assertEquals(Problem.ServerOutdated, server.problem); assertEquals(426, server.status)
        assertEquals("server_too_old", server.code); assertEquals("Update the server", server.serverMessage)
        assertEquals("server_too_old", server.error!!.getString("cause"))
        val app = Api.errorOf(426, """{"refusal":{"cause":"app_too_old","sentence":"Update the app"}}""")
        assertEquals(Problem.AppOutdated, app.problem); assertEquals(426, app.status); assertEquals("app_too_old", app.code)
        assertEquals("Update the app", app.serverMessage)
        val unknown = Api.errorOf(426, """{"refusal":{"cause":"something_new"}}""")
        assertEquals(Problem.AppOutdated, unknown.problem); assertEquals("something_new", unknown.code)
        val none = Api.errorOf(426, "")
        assertEquals(Problem.AppOutdated, none.problem); assertEquals(426, none.status); assertNull(none.code); assertNull(none.error)
        // The old shape is no refusal: a 426 in it is still the app's to update.
        val old = Api.errorOf(426, """{"error":{"code":"server_too_old","message":"x"}}""")
        assertEquals(Problem.AppOutdated, old.problem); assertNull(old.code)
    }

    @Test fun a426FromTheServerAndA401() = server { s, base ->
        s.enqueue(MockResponse().setResponseCode(426).setBody("""{"refusal":{"cause":"server_too_old","sentence":"Old server"}}"""))
        s.enqueue(MockResponse().setResponseCode(426).setBody("""{"refusal":{"cause":"app_too_old","sentence":"Old app"}}"""))
        s.enqueue(MockResponse().setResponseCode(426))
        s.enqueue(MockResponse().setResponseCode(401).setBody("""{"refusal":{"cause":"not_signed","sentence":"Pair again"}}"""))
        val api = Api(base, "tok123456")
        runBlocking {
            val a = fails { api.get("/api/a") }
            assertEquals(Problem.ServerOutdated, a.problem); assertEquals(426, a.status); assertEquals("server_too_old", a.code)
            val b = fails { api.post("/api/b") }
            assertEquals(Problem.AppOutdated, b.problem); assertEquals(426, b.status); assertEquals("app_too_old", b.code)
            val c = fails { api.get("/api/c") }
            assertEquals(Problem.AppOutdated, c.problem); assertEquals(426, c.status); assertNull(c.code)
            val d = fails { api.get("/api/d") }
            assertEquals(Problem.Unauthorized, d.problem); assertEquals(401, d.status); assertEquals("not_signed", d.code)
        }
    }

    @Test fun theOldErrorShapeIsNoLongerARefusal() {
        val e = Api.errorOf(409, """{"error":{"code":"busy","message":"It's busy"}}""")
        assertEquals(Problem.Server, e.problem); assertEquals(409, e.status)
        assertNull(e.code); assertNull(e.serverMessage); assertNull(e.error)
        // Behind a proxy, an old-shape body counts as no refusal at all.
        assertEquals(Problem.NotRunning, Api.errorOf(503, """{"error":{"code":"starting"}}""").problem)
        // The new shape with the old inner names: the refusal is there, but no cause or sentence is read.
        val inner = Api.errorOf(409, """{"refusal":{"code":"busy","message":"It's busy"}}""")
        assertNull(inner.code); assertNull(inner.serverMessage); assertTrue(inner.error != null)
    }

    @Test fun onlyWatchOnlyMarksAFileViewOnly() = server { s, base ->
        s.enqueue(MockResponse().setBody("a").setHeader("Watch-Only", "1"))
        s.enqueue(MockResponse().setBody("b").setHeader("X-Hypernova-View-Only", "1"))
        val api = Api(base, null)
        runBlocking {
            assertTrue(api.bytes("/api/document").viewOnly)
            assertFalse(api.bytes("/api/document").viewOnly)
        }
    }

    @Test fun oldNamesAreNoLongerRead() {
        // Providers: each reader finds nothing in the old names.
        assertNull(ProviderWire.check(JSONObject("""{"state":"ok","text":"Key works.","models":["a"],"checkedAt":7}""")))
        assertNull(ProviderWire.resume(JSONObject("""{"state":"armed","at":5,"by":"claude"}""")))
        assertNull(ProviderWire.status(JSONObject("""{"state":"no_credit","text":"Out","since":10}""")))
        assertEquals(
            Balance(null, null, null, null, 0L, null),
            ProviderWire.balance(JSONObject("""{"remaining":4.2,"usedToday":1.1,"freeLeft":3,"freeLimit":5,"checkedAt":9,"error":"timeout"}""")),
        )
        // The old words no longer match.
        assertFalse(Resume("armed", 5L, false, false, false, null).armed)
        assertFalse(Resume("off", null, false, false, false, null).off)
        assertFalse(Resume("ready", null, false, false, false, null).ready)
        assertFalse(ProviderCheck("ok", "", null, null, 0L).ok)
        assertFalse(CodexAccount(true, "apiKey", null).paid)
        assertNull(ModelCatalog.defaultName(listOf(ModelList("anthropic", "stock", ModelCatalog.CLAUDE)), null, false))
        assertEquals("Opus 5.5", ModelCatalog.defaultName(listOf(ModelList("anthropic", "builtin", ModelCatalog.CLAUDE)), null, false))
        // Codex.
        assertEquals(
            CodexState(false, false, false),
            CodexWire.state(JSONObject("""{"available":true,"enabled":true,"connected":true,"version":"1","problem":"p","account":{"signedIn":true},"usage":{"fiveHour":{"pct":3}}}""")),
        )
        assertEquals(emptyList<CodexModel>(), CodexWire.models(JSONObject("""{"models":[{"value":"gpt-5","name":"GPT-5"}]}""")))
        assertEquals(SwitchPreview("", 0, 0, CodexWire.SWITCH_MAX_BYTES), CodexWire.preview(JSONObject("""{"text":"Hi","messages":3,"bytes":12,"maxBytes":40}""")))
        // The model catalogue.
        assertEquals(emptyList<ModelList>(), ModelCatalog.wire(JSONObject("""{"providers":[{"providerId":"anthropic","source":"claude","models":[{"name":"Opus"}]}]}""")))
        assertNull(ModelCatalog.option(JSONObject("""{"name":"Opus","value":"opus"}""")))
        assertNull(ModelCatalog.setDefault(JSONObject("""{"value":"opus"}""")))
        // A price in the earlier names (the word defaults) is no longer read; a provider's old `limited` is no limit.
        assertNull(ModelCatalog.option(JSONObject("""{"handle":"N","cost":{"toolArgs":1,"printout":2}}"""))!!.price)
        assertEquals(ModelPrice(1.0, 2.0), ModelCatalog.option(JSONObject("""{"handle":"N","cost":{"promptRate":1,"replyRate":2}}"""))!!.price)
        assertTrue(ProviderWords.worthNotice(ProviderStatus("limited", "", null, 1L), 0L))
        assertFalse(ProviderWords.worthNotice(ProviderStatus("capped", "", null, 1L), 0L))
        // Through the host's snapshot reader.
        val snap = Wire.snapshot(
            JSONObject("""{"providers":[{"id":"or","status":{"state":"no_credit"}}],"codex":{"available":true,"enabled":true}}"""),
        )
        assertEquals(emptyList<Provider>(), snap.providers)
        assertEquals(CodexState(false, false, false), snap.codex)
    }
}
