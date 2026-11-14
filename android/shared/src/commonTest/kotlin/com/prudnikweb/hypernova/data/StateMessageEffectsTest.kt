package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.StateKit.BASE
import com.prudnikweb.hypernova.data.StateKit.approval
import com.prudnikweb.hypernova.data.StateKit.mac
import com.prudnikweb.hypernova.data.StateKit.obj
import com.prudnikweb.hypernova.data.StateKit.provider
import com.prudnikweb.hypernova.data.StateKit.session
import com.prudnikweb.hypernova.data.StateKit.snapshot
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StateMessageEffectsTest {
    private fun ready(visible: Boolean = false): StateHarness = StateHarness(visible = visible).also { it.snap(snapshot(listOf(session("s")))) }

    @Test fun resyncIsASnapshot() {
        val h = ready()
        h.msg("""{"t":"snapshot","snapshot":${snapshot(listOf(session("x")))}}""")
        assertEquals(listOf("x"), h.state.sessions.map { it.id })
    }

    @Test fun sessionChangedStoresAndTellsTheUpdate() {
        val h = ready()
        val before = h.events.published
        h.msg("""{"t":"session","session":${session("n")}}""")
        assertEquals("Title n", h.state.session("n")!!.name)
        assertTrue(h.events.updated.isEmpty())
        assertEquals(before + 1, h.events.published)
        h.msg("""{"t":"session","session":${session("n", "working")}}""")
        assertEquals("idle", h.events.updated.single().first.state)
        assertEquals("working", h.events.updated.single().second.state)
        assertEquals("working", h.state.wire("n")!!.state)
    }

    @Test fun sessionRemovedWithReplacementMovesFirst() {
        val h = ready()
        h.msg("""{"t":"session","session":${session("new", "idle", "lastActivityAt" to BASE + 5)}}""")
        h.events.log.clear()
        h.msg("""{"t":"session.removed","id":"s","replacedBy":"new"}""")
        assertEquals(listOf("replaced:s", "published"), h.events.log)
        assertNull(h.state.wire("s"))
        assertEquals("new", h.state.replacedBy("s"))
        h.msg("""{"t":"session.removed","id":"s","replacedBy":"new"}""")
        assertEquals(listOf("s"), h.events.replaced)
        h.msg("""{"t":"session.removed","id":"new"}""")
        assertTrue(h.state.sessions.isEmpty())
    }

    @Test fun jobEndedIsSaidOncePerNotice() {
        val h = ready()
        val died = """{"t":"job.died","sessionId":"s","reason":"exit 1","at":5}"""
        h.msg(died)
        h.msg(died)
        val first = JobDied.parse(JSONObject(died))!!.notice("Title s", h.word(Str.notice_job_died))
        assertEquals(listOf(first), h.events.notices)
        // An unknown session: the untitled words.
        val unknown = """{"t":"job.died","sessionId":"unknown","at":6}"""
        h.msg(unknown)
        val second = JobDied.parse(JSONObject(unknown))!!.notice(h.word(Str.untitled_session), h.word(Str.notice_job_died))
        assertEquals(listOfNotNull(first, second.takeIf { it.id != first.id }), h.events.notices)
    }

    @Test fun jobEndedOnScreenIsABannerNamedByTheCardElseTheTitle() {
        val h = StateHarness(visible = true)
        h.snap(snapshot(listOf(session("s", "idle", "title" to "\n  Fix it  \nmore"))))
        val died = """{"t":"job.died","sessionId":"s","reason":"exit 1","at":7}"""
        h.msg(died)
        assertEquals(listOf(JobDied.parse(JSONObject(died))!!.notice("Fix it", h.word(Str.notice_job_died))), h.banners())
        assertTrue(h.events.notices.isEmpty())
    }

    @Test fun approvalAskedAndResolved() {
        val h = ready()
        h.msg("""{"t":"approval","approval":${approval("1", "s")}}""")
        assertEquals(setOf("1"), h.state.approvals.keys)
        assertEquals(SessionState.NeedsYou, h.state.session("s")!!.state)
        assertEquals("1", h.events.approvals.single().first.id)
        h.msg("""{"t":"approval.resolved","id":"1","sessionId":"s","decision":"allow","by":"phone"}""")
        assertTrue(h.state.approvals.isEmpty())
        assertEquals(Resolved("allow", "phone"), h.state.resolved["1"])
        assertEquals(listOf("1"), h.events.gone)
        assertEquals(SessionState.Idle, h.state.session("s")!!.state)
    }

    @Test fun projectsChangedSorted() {
        val h = ready()
        h.msg("""{"t":"projects","projects":[{"path":"/a","lastActivityAt":1},{"path":"/b","lastActivityAt":9},{"path":"/c"}]}""")
        assertEquals(listOf("b", "a", "c"), h.state.projects.map { it.name })
    }

    @Test fun providersChangedMovesModelsEpochOnlyOnIdsOrModels() {
        val h = ready()
        assertEquals(0, h.state.modelsEpoch)
        fun send(vararg p: JSONObject) = h.msg(JSONObject().put("t", "providers").put("providers", JSONArray(p.toList())).toString())
        send(StateKit.anthropic())
        assertEquals(0, h.state.modelsEpoch)
        send(StateKit.anthropic(), provider("x", "X", default = "m1"))
        assertEquals(1, h.state.modelsEpoch)
        // A new name or status only: no new epoch.
        send(StateKit.anthropic(), provider("x", "Ex", default = "m1", status = obj("state" to "down", "text" to "down")))
        assertEquals(1, h.state.modelsEpoch)
        send(StateKit.anthropic(), provider("x", "Ex", default = "m2"))
        assertEquals(2, h.state.modelsEpoch)
        assertEquals(listOf("anthropic", "x"), h.state.providers.map { it.id })
    }

    @Test fun codexEpochMovesOnlyOnEnabledOrAvailable() {
        val h = ready()
        assertEquals(0, h.state.codexEpoch)
        // Each message's Codex is what the host's CodexWire reads; the epoch moves when enabled or available differs.
        var expected = 0
        var current: CodexState? = null
        fun differs(a: CodexState?, b: CodexState?) = (a?.enabled == true) != (b?.enabled == true) || (a?.available == true) != (b?.available == true)
        fun send(json: String) {
            val c = JSONObject(json).optJSONObject("codex")?.let { CodexWire.state(it) }
            if (differs(current, c)) expected++
            current = c
            h.msg(json)
            assertEquals(json, expected, h.state.codexEpoch)
            assertEquals(c, h.state.codex)
        }
        send("""{"t":"codex","codex":{"available":false,"enabled":false,"connected":true}}""")
        send("""{"t":"codex","codex":{"available":true,"enabled":false,"connected":true}}""")
        send("""{"t":"codex","codex":{"available":true,"enabled":false,"connected":false}}""")
        send("""{"t":"codex","codex":{"available":true,"enabled":true,"connected":false}}""")
        send("""{"t":"codex"}""")
        assertNull(h.state.codex)
        // Locally: false and null are the same, so nothing moves.
        h.state.codexChanged(CodexState(available = false, enabled = false, connected = false))
        assertEquals(expected, h.state.codexEpoch)
        h.state.codexChanged(CodexState(available = true, enabled = false, connected = false))
        assertEquals(expected + 1, h.state.codexEpoch)
        h.state.codexChanged(CodexState(available = true, enabled = false, connected = true))
        assertEquals("connected alone doesn't count", expected + 1, h.state.codexEpoch)
    }

    @Test fun claudeBatteryBrowseUpdateDebugAgentSettings() {
        val h = ready()
        h.msg("""{"t":"claude","claude":{"available":false,"version":"2"}}""")
        assertEquals(ClaudeState.parse(obj("available" to false, "version" to "2")), h.state.claude)
        h.msg("""{"t":"battery","battery":{"percent":84,"charging":false,"onAC":false}}""")
        assertEquals(MacBattery(84, false, false), h.state.mac(true, "local", null).battery)
        h.msg("""{"t":"files","files":{"browseOutsideProjects":true}}""")
        assertEquals(true, h.state.browseOutsideProjects)
        assertEquals(true, h.state.mac(true, "local", null).browseOutsideProjects)
        val update = """{"auto":false,"available":true,"state":"downloading"}"""
        h.msg("""{"t":"update","update":$update}""")
        val expectedUpdate = ServerUpdate.parse(JSONObject(update))
        assertEquals(expectedUpdate, h.state.serverUpdate)
        assertEquals(expectedUpdate, h.state.mac(true, "local", null).update)
        h.msg("""{"t":"debug","debug":{"on":true,"until":9}}""")
        val expectedDebug = ServerDebug.parse(obj("on" to true, "until" to 9))
        assertEquals(expectedDebug, h.state.serverDebug)
        assertEquals(expectedDebug, h.state.mac(true, "local", null).debug)
        assertEquals(0, h.state.agentSettingsVersion)
        h.msg("""{"t":"agent_settings"}""")
        h.msg("""{"t":"agent_settings"}""")
        assertEquals(2, h.state.agentSettingsVersion)
    }

    @Test fun appChangedOnlyAfterASnapshot() {
        val h = StateHarness(visible = false)
        h.msg("""{"t":"app","app":{"versionCode":4300,"versionName":"0.43.0"}}""")
        assertNull(h.state.appUpdate)
        h.snap(snapshot(mac = mac("app" to obj("versionCode" to 50))))
        assertNull("not newer than this app", h.state.appUpdate)
        h.msg("""{"t":"app","app":{"versionCode":4300,"versionName":"0.43.0"}}""")
        val update = AppUpdate("0.43.0", 4300, "https://pair.example/download/android", server = "srv")
        assertEquals(update, h.state.appUpdate)
        assertEquals(listOf(updateNotice(h.platform.strings, update)), h.events.notices)
        h.msg("""{"t":"app"}""")
        assertNull(h.state.appUpdate)
    }

    @Test fun deferredTextsPerSession() {
        val h = ready()
        val items = """[{"id":"1","sessionId":"a","text":"one"},{"id":"2","sessionId":"b","text":"two"},{"id":"3","sessionId":"a","text":"three"},{"id":"4","sessionId":null,"newSession":{"folder":"/x"}}]"""
        h.msg("""{"t":"deferred","items":$items}""")
        assertEquals(JSONArray(items).toString(), h.state.scheduledJson())
        val a = JSONArray(h.state.deferredJson("a"))
        assertEquals(listOf("1", "3"), (0 until a.length()).map { a.getJSONObject(it).getString("id") })
        assertEquals("2", JSONArray(h.state.deferredJson("b")).getJSONObject(0).getString("id"))
        assertEquals("[]", h.state.deferredJson("c"))
        h.msg("""{"t":"deferred","items":[{"id":"2","sessionId":"b","text":"two"}]}""")
        assertEquals("[]", h.state.deferredJson("a"))
        assertEquals(1, JSONArray(h.state.deferredJson("b")).length())
        h.state.deferredChanged("a", "[{\"id\":\"9\"}]")
        assertEquals("[{\"id\":\"9\"}]", h.state.deferredJson("a"))
        h.state.scheduledChanged("[1]")
        assertEquals("[1]", h.state.scheduledJson())
    }

    @Test fun noteArrivesAsBannerOnScreenAndNotificationOff() {
        val h = ready(visible = true)
        // What the host's ServerNotes does with the same notes, on its own notifier, seen the same way.
        var visible = true
        val theirs = StateNotes()
        val theirBanners = ArrayList<Notice>()
        val reference = ServerNotes(theirs, { visible }) { theirBanners += it }
        fun note(json: String) {
            reference.arrived(ServerNote.of(JSONObject(json))!!)
            h.msg("""{"t":"note","note":$json}""")
            assertEquals(theirBanners, h.banners())
            assertEquals(theirs.posted, h.platform.noteNotifier.posted)
        }
        note("""{"id":"no_1","name":"Waiting message","text":"couldn't be sent","to":"phone"}""")
        note("""{"id":"no_1","name":"Waiting message","text":"again","to":"phone"}""")
        h.visible = false
        visible = false
        note("""{"id":"no_2","name":"N","text":"t","to":"phone"}""")
        note("""{"id":"no_3","name":"M","text":"for the computer","to":"mac"}""")
        // One ServerNotes, made once, on this server's notifier.
        assertEquals(listOf("srv"), h.platform.notesAskedFor)
    }

    @Test fun chatAndLinkMessagesChangeNothing() {
        val h = ready()
        val sessions = h.state.sessions
        val approvals = h.state.approvals
        val published = h.events.published
        h.msg("""{"t":"event","sessionId":"s","event":{"id":"n:1","kind":"notice","text":"x"}}""")
        h.msg("""{"t":"event.removed","sessionId":"s","id":"n:1"}""")
        h.msg("""{"t":"agent","agent":{"id":"a1","sessionId":"s"}}""")
        h.msg("""{"t":"workflow","workflow":{"id":"w1","sessionId":"s"}}""")
        h.msg("""{"t":"shell","shell":{"id":"b1","sessionId":"s"}}""")
        h.msg("""{"t":"lan","lan":{"fingerprint":"${"ab".repeat(32)}"}}""")
        assertSame(sessions, h.state.sessions)
        assertSame(approvals, h.state.approvals)
        assertEquals(published, h.events.published)
        assertTrue(h.events.notices.isEmpty())
        assertFalse(h.banners().isNotEmpty())
    }
}
