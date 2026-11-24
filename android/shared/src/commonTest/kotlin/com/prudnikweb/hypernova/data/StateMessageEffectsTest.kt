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
        h.msg("""{"topic":"overview.full","overview":${snapshot(listOf(session("x")))}}""")
        assertEquals(listOf("x"), h.state.sessions.map { it.id })
    }

    @Test fun sessionChangedStoresAndTellsTheUpdate() {
        val h = ready()
        val before = h.events.published
        h.msg("""{"topic":"chat.changed","chat":${session("n")}}""")
        assertEquals("Title n", h.state.session("n")!!.name)
        assertTrue(h.events.updated.isEmpty())
        assertEquals(before + 1, h.events.published)
        h.msg("""{"topic":"chat.changed","chat":${session("n", "busy")}}""")
        assertEquals("resting", h.events.updated.single().first.state)
        assertEquals("busy", h.events.updated.single().second.state)
        assertEquals("busy", h.state.wire("n")!!.state)
    }

    @Test fun sessionRemovedWithReplacementMovesFirst() {
        val h = ready()
        h.msg("""{"topic":"chat.changed","chat":${session("new", "resting", "recentTime" to BASE + 5)}}""")
        h.events.log.clear()
        h.msg("""{"topic":"chat.gone","ref":"s","replacedBy":"new"}""")
        assertEquals(listOf("replaced:s", "published"), h.events.log)
        assertNull(h.state.wire("s"))
        assertEquals("new", h.state.replacedBy("s"))
        h.msg("""{"topic":"chat.gone","ref":"s","replacedBy":"new"}""")
        assertEquals(listOf("s"), h.events.replaced)
        h.msg("""{"topic":"chat.gone","ref":"new"}""")
        assertTrue(h.state.sessions.isEmpty())
    }

    @Test fun jobEndedIsSaidOncePerNotice() {
        val h = ready()
        val died = """{"topic":"job.died","chatRef":"s","cause":"exit 1","moment":5}"""
        h.msg(died)
        h.msg(died)
        val first = JobDied.parse(JSONObject(died))!!.notice("Title s", h.word(Str.notice_job_died))
        assertEquals(listOf(first), h.events.notices)
        // An unknown session: the untitled words.
        val unknown = """{"topic":"job.died","chatRef":"unknown","moment":6}"""
        h.msg(unknown)
        val second = JobDied.parse(JSONObject(unknown))!!.notice(h.word(Str.untitled_session), h.word(Str.notice_job_died))
        assertEquals(listOfNotNull(first, second.takeIf { it.id != first.id }), h.events.notices)
    }

    @Test fun jobEndedOnScreenIsABannerNamedByTheCardElseTheTitle() {
        val h = StateHarness(visible = true)
        h.snap(snapshot(listOf(session("s", "resting", "heading" to "\n  Fix it  \nmore"))))
        val died = """{"topic":"job.died","chatRef":"s","cause":"exit 1","moment":7}"""
        h.msg(died)
        assertEquals(listOf(JobDied.parse(JSONObject(died))!!.notice("Fix it", h.word(Str.notice_job_died))), h.banners())
        assertTrue(h.events.notices.isEmpty())
    }

    @Test fun approvalAskedAndResolved() {
        val h = ready()
        h.msg("""{"topic":"permit.opened","permit":${approval("1", "s")}}""")
        assertEquals(setOf("1"), h.state.approvals.keys)
        assertEquals(SessionState.NeedsYou, h.state.session("s")!!.state)
        assertEquals("1", h.events.approvals.single().first.id)
        h.msg("""{"topic":"permit.settled","ref":"1","chatRef":"s","verdict":"grant","actor":"handset"}""")
        assertTrue(h.state.approvals.isEmpty())
        assertEquals(Resolved("grant", "handset"), h.state.resolved["1"])
        assertEquals(listOf("1"), h.events.gone)
        assertEquals(SessionState.Idle, h.state.session("s")!!.state)
    }

    @Test fun projectsChangedSorted() {
        val h = ready()
        h.msg("""{"topic":"workspaces.changed","workspaces":[{"location":"/a","recentTime":1},{"location":"/b","recentTime":9},{"location":"/c"}]}""")
        assertEquals(listOf("b", "a", "c"), h.state.projects.map { it.name })
    }

    @Test fun providersChangedMovesModelsEpochOnlyOnIdsOrModels() {
        val h = ready()
        assertEquals(0, h.state.modelsEpoch)
        fun send(vararg p: JSONObject) = h.msg(JSONObject().put("topic", "backends.changed").put("backends", JSONArray(p.toList())).toString())
        send(StateKit.anthropic())
        assertEquals(0, h.state.modelsEpoch)
        send(StateKit.anthropic(), provider("x", "X", default = "m1"))
        assertEquals(1, h.state.modelsEpoch)
        // A new name or status only: no new epoch.
        send(StateKit.anthropic(), provider("x", "Ex", default = "m1", status = obj("condition" to "unreachable_now", "content" to "down")))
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
        send("""{"topic":"codex.changed","codex":{"present":false,"isOn":false,"linked":true}}""")
        send("""{"topic":"codex.changed","codex":{"present":true,"isOn":false,"linked":true}}""")
        send("""{"topic":"codex.changed","codex":{"present":true,"isOn":false,"linked":false}}""")
        send("""{"topic":"codex.changed","codex":{"present":true,"isOn":true,"linked":false}}""")
        send("""{"topic":"codex.changed"}""")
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
        h.msg("""{"topic":"claude.changed","claude":{"present":false,"release":"2"}}""")
        assertEquals(ClaudeState.parse(obj("present" to false, "release" to "2")), h.state.claude)
        h.msg("""{"topic":"power.changed","power":{"charge":84,"plugged":false,"onMains":false}}""")
        assertEquals(MacBattery(84, false, false), h.state.mac(true, "local", null).battery)
        h.msg("""{"topic":"browsing.changed","browsing":{"openBeyondWorkspaces":true}}""")
        assertEquals(true, h.state.browseOutsideProjects)
        assertEquals(true, h.state.mac(true, "local", null).browseOutsideProjects)
        val update = """{"automatic":false,"present":true,"condition":"setting_up"}"""
        h.msg("""{"topic":"upgrade.changed","upgrade":$update}""")
        val expectedUpdate = ServerUpdate.parse(JSONObject(update))
        assertEquals(expectedUpdate, h.state.serverUpdate)
        assertEquals(expectedUpdate, h.state.mac(true, "local", null).update)
        h.msg("""{"topic":"tracing.changed","tracing":{"engaged":true,"endTime":9}}""")
        val expectedDebug = ServerDebug.parse(obj("engaged" to true, "endTime" to 9))
        assertEquals(expectedDebug, h.state.serverDebug)
        assertEquals(expectedDebug, h.state.mac(true, "local", null).debug)
        assertEquals(0, h.state.agentSettingsVersion)
        h.msg("""{"topic":"preferences.changed"}""")
        h.msg("""{"topic":"preferences.changed"}""")
        assertEquals(2, h.state.agentSettingsVersion)
    }

    @Test fun appChangedOnlyAfterASnapshot() {
        val h = StateHarness(visible = false)
        h.msg("""{"topic":"latest_apk.changed","latestApk":{"build":4300,"release":"0.43.0"}}""")
        assertNull(h.state.appUpdate)
        h.snap(snapshot(mac = mac("latestApk" to obj("build" to 50))))
        assertNull("not newer than this app", h.state.appUpdate)
        h.msg("""{"topic":"latest_apk.changed","latestApk":{"build":4300,"release":"0.43.0"}}""")
        val update = AppUpdate("0.43.0", 4300, "https://pair.example/download/android", server = "srv")
        assertEquals(update, h.state.appUpdate)
        assertEquals(listOf(updateNotice(h.platform.strings, update)), h.events.notices)
        h.msg("""{"topic":"latest_apk.changed"}""")
        assertNull(h.state.appUpdate)
    }

    @Test fun deferredTextsPerSession() {
        val h = ready()
        val items = """[{"ref":"1","chatRef":"a","content":"one"},{"ref":"2","chatRef":"b","content":"two"},{"ref":"3","chatRef":"a","content":"three"},{"ref":"4","chatRef":null,"startChat":{"directory":"/x"}}]"""
        h.msg("""{"topic":"later.changed","scheduled":$items}""")
        assertEquals(JSONArray(items).toString(), h.state.scheduledJson())
        val a = JSONArray(h.state.deferredJson("a"))
        assertEquals(listOf("1", "3"), (0 until a.length()).map { a.getJSONObject(it).getString("ref") })
        assertEquals("2", JSONArray(h.state.deferredJson("b")).getJSONObject(0).getString("ref"))
        assertEquals("[]", h.state.deferredJson("c"))
        h.msg("""{"topic":"later.changed","scheduled":[{"ref":"2","chatRef":"b","content":"two"}]}""")
        assertEquals("[]", h.state.deferredJson("a"))
        assertEquals(1, JSONArray(h.state.deferredJson("b")).length())
        h.state.deferredChanged("a", "[{\"ref\":\"9\"}]")
        assertEquals("[{\"ref\":\"9\"}]", h.state.deferredJson("a"))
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
            h.msg("""{"topic":"notice.raised","notice":$json}""")
            assertEquals(theirBanners, h.banners())
            assertEquals(theirs.posted, h.platform.noteNotifier.posted)
        }
        note("""{"ref":"no_1","handle":"Waiting message","content":"couldn't be sent","toward":"handset"}""")
        note("""{"ref":"no_1","handle":"Waiting message","content":"again","toward":"handset"}""")
        h.visible = false
        visible = false
        note("""{"ref":"no_2","handle":"N","content":"t","toward":"handset"}""")
        note("""{"ref":"no_3","handle":"M","content":"for the computer","toward":"computer"}""")
        // One ServerNotes, made once, on this server's notifier.
        assertEquals(listOf("srv"), h.platform.notesAskedFor)
    }

    @Test fun chatAndLinkMessagesChangeNothing() {
        val h = ready()
        val sessions = h.state.sessions
        val approvals = h.state.approvals
        val published = h.events.published
        h.msg("""{"topic":"post.added","chatRef":"s","post":{"ref":"n:1","category":"heads_up","content":"x"}}""")
        h.msg("""{"topic":"post.gone","chatRef":"s","ref":"n:1"}""")
        h.msg("""{"topic":"worker.changed","worker":{"ref":"a1","chatRef":"s"}}""")
        h.msg("""{"topic":"pipeline.changed","pipeline":{"ref":"w1","chatRef":"s"}}""")
        h.msg("""{"topic":"process.changed","process":{"ref":"b1","chatRef":"s"}}""")
        h.msg("""{"topic":"local_net.changed","localNet":{"certHash":"${"ab".repeat(32)}"}}""")
        assertSame(sessions, h.state.sessions)
        assertSame(approvals, h.state.approvals)
        assertEquals(published, h.events.published)
        assertTrue(h.events.notices.isEmpty())
        assertFalse(h.banners().isNotEmpty())
    }
}
