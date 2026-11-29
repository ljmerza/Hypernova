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

    private inline fun fails(block: () -> Unit): CallerException {
        try {
            block()
        } catch (e: CallerException) {
            return e
        }
        fail("expected an ApiException")
        throw AssertionError()
    }

    @Test fun theProtocolConstantsAndProblems() {
        assertEquals(2, Caller.PROTOCOL)
        assertEquals("Protocol", Caller.PROTOCOL_HEADER)
        val names = Issue.values().map { it.name }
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
            val withToken = Caller(base, "tok123456")
            val noToken = Caller(base, null)
            runBlocking {
                withToken.get("/api/get")
                noToken.get("/api/get-no-token")
                withToken.getSlow("/api/get-slow")
                withToken.send("/api/post", JSONObject().put("a", 1))
                withToken.postSlow("/api/post-slow")
                withToken.replace("/api/put", JSONObject())
                withToken.erase("/api/delete")
                withToken.transfer("/api/uploads", Transfer("f", "text/plain", 2) { it.write("hi".toByteArray()) })
                withToken.openFile("/api/document")
                withToken.fetch("/api/download", File(dir, "a"), null) { _, _ -> }
                withToken.fetch("$base/download/whole", File(dir, "b"), null) { _, _ -> }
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
        val ws = Caller(base, null).openLive("/api/live", object : WebSocketListener() {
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
        val server = Caller.refusalOf(426, """{"refusal":{"cause":"server_too_old","sentence":"Update the server"}}""")
        assertEquals(Issue.ServerOutdated, server.issue); assertEquals(426, server.httpCode)
        assertEquals("server_too_old", server.causeWord); assertEquals("Update the server", server.sentence)
        assertEquals("server_too_old", server.trouble!!.getString("cause"))
        val app = Caller.refusalOf(426, """{"refusal":{"cause":"app_too_old","sentence":"Update the app"}}""")
        assertEquals(Issue.AppOutdated, app.issue); assertEquals(426, app.httpCode); assertEquals("app_too_old", app.causeWord)
        assertEquals("Update the app", app.sentence)
        val unknown = Caller.refusalOf(426, """{"refusal":{"cause":"something_new"}}""")
        assertEquals(Issue.AppOutdated, unknown.issue); assertEquals("something_new", unknown.causeWord)
        val none = Caller.refusalOf(426, "")
        assertEquals(Issue.AppOutdated, none.issue); assertEquals(426, none.httpCode); assertNull(none.causeWord); assertNull(none.trouble)
        // The old shape is no refusal: a 426 in it is still the app's to update.
        val old = Caller.refusalOf(426, """{"error":{"code":"server_too_old","message":"x"}}""")
        assertEquals(Issue.AppOutdated, old.issue); assertNull(old.causeWord)
    }

    @Test fun a426FromTheServerAndA401() = server { s, base ->
        s.enqueue(MockResponse().setResponseCode(426).setBody("""{"refusal":{"cause":"server_too_old","sentence":"Old server"}}"""))
        s.enqueue(MockResponse().setResponseCode(426).setBody("""{"refusal":{"cause":"app_too_old","sentence":"Old app"}}"""))
        s.enqueue(MockResponse().setResponseCode(426))
        s.enqueue(MockResponse().setResponseCode(401).setBody("""{"refusal":{"cause":"not_signed","sentence":"Pair again"}}"""))
        val api = Caller(base, "tok123456")
        runBlocking {
            val a = fails { api.get("/api/a") }
            assertEquals(Issue.ServerOutdated, a.issue); assertEquals(426, a.httpCode); assertEquals("server_too_old", a.causeWord)
            val b = fails { api.send("/api/b") }
            assertEquals(Issue.AppOutdated, b.issue); assertEquals(426, b.httpCode); assertEquals("app_too_old", b.causeWord)
            val c = fails { api.get("/api/c") }
            assertEquals(Issue.AppOutdated, c.issue); assertEquals(426, c.httpCode); assertNull(c.causeWord)
            val d = fails { api.get("/api/d") }
            assertEquals(Issue.Unenrolled, d.issue); assertEquals(401, d.httpCode); assertEquals("not_signed", d.causeWord)
        }
    }

    @Test fun theOldErrorShapeIsNoLongerARefusal() {
        val e = Caller.refusalOf(409, """{"error":{"code":"busy","message":"It's busy"}}""")
        assertEquals(Issue.HostFault, e.issue); assertEquals(409, e.httpCode)
        assertNull(e.causeWord); assertNull(e.sentence); assertNull(e.trouble)
        // Behind a proxy, an old-shape body counts as no refusal at all.
        assertEquals(Issue.Stopped, Caller.refusalOf(503, """{"error":{"code":"starting"}}""").issue)
        // The new shape with the old inner names: the refusal is there, but no cause or sentence is read.
        val inner = Caller.refusalOf(409, """{"refusal":{"code":"busy","message":"It's busy"}}""")
        assertNull(inner.causeWord); assertNull(inner.sentence); assertTrue(inner.trouble != null)
    }

    @Test fun onlyWatchOnlyMarksAFileViewOnly() = server { s, base ->
        s.enqueue(MockResponse().setBody("a").setHeader("Watch-Only", "1"))
        s.enqueue(MockResponse().setBody("b").setHeader("X-Hypernova-View-Only", "1"))
        val api = Caller(base, null)
        runBlocking {
            assertTrue(api.openFile("/api/document").viewOnly)
            assertFalse(api.openFile("/api/document").viewOnly)
        }
    }

    @Test fun oldNamesAreNoLongerRead() {
        // Providers: each reader finds nothing in the old names.
        assertNull(BackendDecode.trial(JSONObject("""{"state":"ok","text":"Key works.","models":["a"],"checkedAt":7}""")))
        assertNull(BackendDecode.pickUp(JSONObject("""{"state":"armed","at":5,"by":"claude"}""")))
        assertNull(BackendDecode.health(JSONObject("""{"state":"no_credit","text":"Out","since":10}""")))
        assertEquals(
            Credit(null, null, null, null, 0L, null),
            BackendDecode.credit(JSONObject("""{"remaining":4.2,"usedToday":1.1,"freeLeft":3,"freeLimit":5,"checkedAt":9,"error":"timeout"}""")),
        )
        // The old words no longer match.
        assertFalse(PickUp("armed", 5L, false, false, false, null).scheduled)
        assertFalse(PickUp("off", null, false, false, false, null).inactive)
        assertFalse(PickUp("ready", null, false, false, false, null).due)
        assertFalse(BackendTrial("ok", "", null, null, 0L).success)
        assertFalse(CodexIdentity(true, "apiKey", null).onKey)
        assertNull(LlmCatalog.defaultName(listOf(LlmList("anthropic", "stock", LlmCatalog.STOCK)), null, false))
        assertEquals("Opus 5.5", LlmCatalog.defaultName(listOf(LlmList("anthropic", "builtin", LlmCatalog.STOCK)), null, false))
        // Codex.
        assertEquals(
            CodexFacts(false, false, false),
            CodexDecode.facts(JSONObject("""{"available":true,"enabled":true,"connected":true,"version":"1","problem":"p","account":{"signedIn":true},"usage":{"fiveHour":{"pct":3}}}""")),
        )
        assertEquals(emptyList<CodexLlm>(), CodexDecode.llms(JSONObject("""{"models":[{"value":"gpt-5","name":"GPT-5"}]}""")))
        assertEquals(MoveDryRun("", 0, 0, CodexDecode.MOVE_MAX_BYTES), CodexDecode.dryRun(JSONObject("""{"text":"Hi","messages":3,"bytes":12,"maxBytes":40}""")))
        // The model catalogue.
        assertEquals(emptyList<LlmList>(), LlmCatalog.decode(JSONObject("""{"providers":[{"providerId":"anthropic","source":"claude","models":[{"name":"Opus"}]}]}""")))
        assertNull(LlmCatalog.choice(JSONObject("""{"name":"Opus","value":"opus"}""")))
        assertNull(LlmCatalog.setDefault(JSONObject("""{"value":"opus"}""")))
        // A price in the earlier names (the word defaults) is no longer read; a provider's old `limited` is no limit.
        assertNull(LlmCatalog.choice(JSONObject("""{"handle":"N","cost":{"toolArgs":1,"printout":2}}"""))!!.cost)
        assertEquals(LlmCost(1.0, 2.0), LlmCatalog.choice(JSONObject("""{"handle":"N","cost":{"promptRate":1,"replyRate":2}}"""))!!.cost)
        assertTrue(BackendText.worthAlert(BackendStatus("limited", "", null, 1L), 0L))
        assertFalse(BackendText.worthAlert(BackendStatus("capped", "", null, 1L), 0L))
        // Through the host's snapshot reader.
        val snap = Decode.overview(
            JSONObject("""{"providers":[{"id":"or","status":{"state":"no_credit"}}],"codex":{"available":true,"enabled":true}}"""),
        )
        assertEquals(emptyList<BackendInfo>(), snap.backends)
        assertEquals(CodexFacts(false, false, false), snap.codex)
    }
}
