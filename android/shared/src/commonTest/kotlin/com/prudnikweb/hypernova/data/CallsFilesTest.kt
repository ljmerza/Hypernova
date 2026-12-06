package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.activity.Fetched
import com.prudnikweb.hypernova.data.activity.Period
import com.prudnikweb.hypernova.data.files.parseFolderPage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CallsFilesTest {

    private val dir = File("build/calls-tmp").apply { mkdirs() }

    // ── files ──

    @Test
    fun filesReadsThePage() = callsTest { rig ->
        val answer = """{"location":"/p/app","count":2,"listing":[]}"""
        rig.answer(answer)
        assertEquals(parseFolderPage(JSONObject(answer), "/p/app"), rig.calls.files("/p/app").getOrThrow())
    }

    @Test
    fun filesRefusedKeepsTheStatusAndCode() = callsTest { rig ->
        rig.refuse(403, "beyond_reach", "Outside the projects folder")
        val e = callsFailure(rig.calls.files("/etc"))
        assertTrue(e is FileRefused)
        e as FileRefused
        assertEquals(403, e.refusal.status)
        assertEquals("beyond_reach", e.refusal.code)
        assertEquals("Outside the projects folder", e.message)
    }

    @Test
    fun foldersJoinsOnlyThePartsThereAre() = callsTest { rig ->
        val answer = """{"location":"/home/me","userDir":"/home/me","directories":[]}"""
        repeat(3) { rig.answer(answer) }
        assertEquals(FolderPick.wire(JSONObject(answer)), rig.calls.folders(null).getOrThrow())
        assertEquals("/api/directories", rig.take().path)
        rig.calls.folders(null, hidden = true).getOrThrow()
        assertEquals("/api/directories?dotfiles=1", rig.take().path)
        rig.calls.folders("/a b").getOrThrow()
        assertEquals("/api/directories?location=%2Fa+b", rig.take().path)
    }

    @Test
    fun fileGivesTheBytes() = callsTest { rig ->
        rig.answer("hello")
        assertArrayEquals("hello".toByteArray(), rig.calls.file("/p/a.txt").getOrThrow().bytes)
        rig.refuse(413, "too_big", null)
        val e = callsFailure(rig.calls.file("/p/big"))
        assertTrue(e is FileRefused)
        assertEquals("fault_document", e.message)
    }

    @Test
    fun downloadFetchesAPathOrAFullUrl() = callsTest { rig ->
        rig.answer("abc")
        val target = File.createTempFile("calls-dl", ".bin", dir)
        var started = false
        val r = rig.calls.download("/p/a.txt", target, null, { started = true }, { _, _ -> }).getOrThrow()
        assertEquals(3L, r.totalBytes)
        assertTrue(started)
        assertEquals("abc", target.readText())
        assertEquals("/api/document?location=%2Fp%2Fa.txt&asFile=1", rig.take().path)
        rig.answer("xyz")
        rig.calls.download("${rig.base}/direct/file.zip", target, null, {}, { _, _ -> }).getOrThrow()
        assertEquals("/direct/file.zip", rig.take().path)
        rig.refuse(404, "gone", null)
        assertTrue(callsFailure(rig.calls.download("/p/x", target, null, {}, { _, _ -> })) is FileRefused)
    }

    @Test
    fun previewOpensOnTheRouteInUse() = callsTest { rig ->
        rig.answer("""{"link":"http://10.0.0.2:47321/preview/abc/"}""")
        assertEquals("${rig.base}/preview/abc/", rig.calls.preview(port = 8080).getOrThrow())
        callsAssertRequest(rig.take(), "POST", "/api/share-link", """{"listenOn":8080}""")
        rig.answer("{}")
        assertEquals("fault_peek", callsFailure(rig.calls.preview()).message)
        callsAssertRequest(rig.take(), "POST", "/api/share-link", "{}")
    }

    // ── the client's log ──

    @Test
    fun sendClientLogReadsWhatWasSaved() = callsTest { rig ->
        val log = JSONObject("""{"location":"/logs/a.txt","handle":"a.txt","byteCount":3,"moment":5}""")
        rig.answer(JSONObject().put("journal", log).toString())
        assertEquals(ClientLogSaved.wire(log), rig.calls.sendClientLog(Transfer("x", "text/plain", 3) { it.write("abc".toByteArray()) }).getOrThrow())
        assertEquals(3L, rig.take().bodySize)
    }

    @Test
    fun sendClientLogWithoutALogFails() = callsTest { rig ->
        rig.answer("{}")
        assertEquals("debuglog_send_failed", callsFailure(rig.calls.sendClientLog(Transfer("x", "text/plain", 0) {})).message)
    }

    @Test
    fun sendClientLogToAnOlderServerIsTooOld() = callsTest { rig ->
        rig.refuse(404, null, null)
        assertTrue(callsFailure(rig.calls.sendClientLog(Transfer("x", "text/plain", 0) {})) is ClientLogTooOld)
        rig.refuse(429, "over_count", "Too many logs")
        assertEquals("Too many logs", callsFailure(rig.calls.sendClientLog(Transfer("x", "text/plain", 0) {})).message)
    }

    // ── history ──

    @Test
    fun searchHistoryReadsTheHits() = callsTest { rig ->
        val answer = """{"hits":[{"ref":"s1","snippet":"hello"}],"incomplete":true}"""
        rig.answer(answer)
        assertEquals(PastSearch.wire(JSONObject(answer)), rig.calls.searchHistory("hello").getOrThrow())
    }

    @Test
    fun searchHistoryOnAnOlderServerIsNull() = callsTest { rig ->
        rig.refuse(404, null, null)
        assertNull(rig.calls.searchHistory("x").getOrThrow())
    }

    @Test
    fun searchHistoryFailsQuietlyWithTheThrowableItself() = callsTest { rig ->
        rig.refuse(500, "boom", "Broke")
        val e = callsFailure(rig.calls.searchHistory("x"))
        assertTrue(e is CallerException)
        assertEquals(500, (e as CallerException).httpCode)
        rig.refuse(401, null, null)
        assertTrue(callsFailure(rig.calls.searchHistory("x")) is CallerException)
        assertEquals(0, rig.unpaired)
    }

    // ── activity ──

    @Test
    fun activityReportGivesTheTextOrTooOldOrTheWords() = callsTest { rig ->
        rig.answer("""{"span":"today","count":3}""")
        assertEquals(Fetched.Report("""{"span":"today","count":3}"""), rig.calls.activityReport(Period.Day))
        assertEquals("/api/stats?span=today", rig.take().path)
        rig.refuse(404, null, null)
        assertEquals(Fetched.TooOld, rig.calls.activityReport(Period.Lifetime))
        assertEquals("/api/stats?span=lifetime", rig.take().path)
        rig.refuse(400, "bad_period", "No such period")
        assertEquals(Fetched.Failed("No such period"), rig.calls.activityReport(Period.Year))
        rig.refuse(401, null, null)
        assertEquals(Fetched.Failed("issue_unenrolled"), rig.calls.activityReport(Period.Month))
        assertEquals(1, rig.unpaired)
    }

    // ── projects ──

    @Test
    fun createProjectGivesThePath() = callsTest { rig ->
        rig.answer("""{"workspace":{"location":"/p/new","handle":"new"}}""")
        assertEquals("/p/new", rig.calls.createProject("new").getOrThrow())
    }

    @Test
    fun createProjectWithoutAProjectOrPathFails() = callsTest { rig ->
        rig.answer("{}")
        assertEquals("fault_general", callsFailure(rig.calls.createProject("new")).message)
        rig.answer("""{"workspace":{"handle":"new"}}""")
        assertEquals("fault_general", callsFailure(rig.calls.createProject("new")).message)
    }

    // ── send later ──

    private val items = JSONArray("""[{"ref":"d1","chatRef":"s1","content":"later"}]""")

    @Test
    fun loadDeferredReadsAnArray() = callsTest { rig ->
        rig.answer("  " + items.toString() + "\n")
        rig.calls.loadDeferred("s 1").getOrThrow()
        assertEquals("/api/later?chat=s+1", rig.take().path)
        assertTrue(callsSameJson(JSONArray(rig.state.deferredJson("s 1")), items))
    }

    @Test
    fun loadDeferredReadsAnObjectWithItems() = callsTest { rig ->
        rig.answer(JSONObject().put("scheduled", items).toString())
        rig.calls.loadDeferred("s1").getOrThrow()
        assertTrue(callsSameJson(JSONArray(rig.state.deferredJson("s1")), items))
    }

    @Test
    fun loadDeferredWithoutAListFails() = callsTest { rig ->
        rig.answer("""{"other":[]}""")
        assertEquals("fault_general", callsFailure(rig.calls.loadDeferred("s1")).message)
        rig.answer("not json")
        assertEquals("fault_general", callsFailure(rig.calls.loadDeferred("s1")).message)
        assertEquals("[]", rig.state.deferredJson("s1"))
    }

    @Test
    fun loadScheduledReadsBothShapes() = callsTest { rig ->
        rig.answer(JSONObject().put("scheduled", items).toString())
        rig.calls.loadScheduled().getOrThrow()
        assertTrue(callsSameJson(JSONArray(rig.state.scheduledJson()), items))
        rig.answer("[]")
        rig.calls.loadScheduled().getOrThrow()
        assertEquals("[]", rig.state.scheduledJson())
    }

    @Test
    fun theListAndAddRoutesAreTooOldOnA404() = callsTest { rig ->
        val tooOld = "deferred_too_old(Studio)"
        val calls = listOf<suspend () -> Result<Unit>>(
            { rig.calls.loadDeferred("s1") },
            { rig.calls.loadScheduled() },
            { rig.calls.addDeferred("s1", "t", """{"category":"once","moment":1}""") },
            { rig.calls.addDeferredNewSession("/p", "codex", "read-only", "t", """{"category":"once","moment":1}""") },
        )
        for (c in calls) {
            rig.refuse(404, null, null)
            val e = callsFailure(c())
            assertTrue(e is DeferredTooOld)
            assertEquals(tooOld, e.message)
        }
        assertEquals(0, rig.unpaired)
    }

    @Test
    fun oneMessagesRoutesAreNeverTooOld() = callsTest { rig ->
        val calls = listOf<suspend () -> Result<Unit>>(
            { rig.calls.editDeferred("d1", text = "x") },
            { rig.calls.cancelDeferred("d1") },
            { rig.calls.retryDeferred("d1") },
            { rig.calls.sendDeferredNow("d1") },
        )
        for (c in calls) {
            rig.refuse(404, "nothing_there", "That message has gone")
            val e = callsFailure(c())
            assertFalse(e is DeferredTooOld)
            assertEquals("That message has gone", e.message)
            rig.refuse(404, null, null)
            assertEquals("fault_general", callsFailure(c()).message)
        }
    }

    @Test
    fun addDeferredNewSessionSendsItsWholeBody() = callsTest { rig ->
        rig.answer("{}")
        rig.calls.addDeferredNewSession("/p", "codex", "read-only", "t", """{"category":"weekly","weekPattern":[1,2],"clock":"09:00"}""").getOrThrow()
        callsAssertRequest(
            rig.take(), "POST", "/api/later",
            """{"startChat":{"directory":"/p","engine":"codex","askMode":"read-only","heading":null},"content":"t","schedule":{"category":"weekly","weekPattern":[1,2],"clock":"09:00"}}""",
        )
    }

    @Test
    fun addDeferredSendsItsAttachments() = callsTest { rig ->
        rig.answer("{}")
        rig.calls.addDeferred("s1", "t", """{"category":"once","moment":1}""", listOf("/f/a", "/f/b")).getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/api/later", """{"chatRef":"s1","content":"t","schedule":{"category":"once","moment":1},"uploads":["/f/a","/f/b"]}""")
    }

    @Test
    fun editDeferredSendsOnlyWhatIsSet() = callsTest { rig ->
        repeat(2) { rig.answer("{}") }
        rig.calls.editDeferred("d1", whenJson = """{"category":"once","moment":9}""").getOrThrow()
        callsAssertRequest(rig.take(), "PUT", "/api/later/d1", """{"schedule":{"category":"once","moment":9}}""")
        rig.calls.editDeferred("d1").getOrThrow()
        callsAssertRequest(rig.take(), "PUT", "/api/later/d1", "{}")
    }

    @Test
    fun aMalformedWhenFailsWithoutARequest() = callsTest { rig ->
        val e = callsFailure(rig.calls.addDeferred("s1", "t", "not json"))
        assertTrue(e is StationException)
        assertEquals("fault_general", e.message)
        assertEquals(0, rig.server.requestCount)
    }
}
