package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StateMessagesTest {
    private fun read(json: String): HubMessage? = HubMessage.read(JSONObject(json))
    private inline fun <reified T> readAs(json: String): T {
        val m = read(json)
        assertTrue("expected ${T::class.simpleName}, got $m", m is T)
        return m as T
    }

    // ── Every row of the table, in the fixtures' shapes ──

    @Test fun snapshotReadsTheWholeState() {
        val m = readAs<HubMessage.Resync>("""{"t":"snapshot","snapshot":{"mac":{"id":"mac-id","name":"server","platform":"linux","app":{"versionCode":4200,"versionName":"0.42.0"}},"sessions":[{"id":"s1","state":"idle"}],"approvals":[],"replaced":{"a":"b"}}}""")
        assertEquals("server", m.snapshot.mac.name)
        assertEquals(Mac.LINUX, m.snapshot.mac.platform)
        assertEquals(listOf("s1"), m.snapshot.sessions.map { it.id })
        assertEquals(mapOf("a" to "b"), m.snapshot.replaced)
    }

    @Test fun snapshotNeedsAnObject() {
        assertNull(read("""{"t":"snapshot"}"""))
        assertNull(read("""{"t":"snapshot","snapshot":"x"}"""))
        assertNull(read("""{"t":"snapshot","snapshot":[1]}"""))
    }

    @Test fun sessionReadsWithWire() {
        val m = readAs<HubMessage.SessionChanged>("""{"t":"session","session":{"id":"sess-died","title":"Crashy","state":"idle","agentJob":"died0001","agentRunning":false,"died":{"reason":"exit 1"},"queueEdit":true}}""")
        assertEquals("sess-died", m.session.id)
        assertTrue(m.session.died)
        assertEquals(false, m.session.agentRunning)
    }

    @Test fun sessionNeedsAnObjectWithAnId() {
        assertNull(read("""{"t":"session"}"""))
        assertNull(read("""{"t":"session","session":5}"""))
        assertNull(read("""{"t":"session","session":{"title":"no id"}}"""))
        assertNull(read("""{"t":"session","session":{"id":7}}"""))
    }

    @Test fun sessionRemovedWithAndWithoutReplacement() {
        assertEquals(HubMessage.SessionRemoved("sess-gone", null), read("""{"t":"session.removed","id":"sess-gone"}"""))
        assertEquals(HubMessage.SessionRemoved("a", "b"), read("""{"t":"session.removed","id":"a","replacedBy":"b"}"""))
        assertEquals(HubMessage.SessionRemoved("a", null), read("""{"t":"session.removed","id":"a","replacedBy":"  "}"""))
        assertEquals(HubMessage.SessionRemoved("a", null), read("""{"t":"session.removed","id":"a","replacedBy":null}"""))
        assertEquals(HubMessage.SessionRemoved("a", null), read("""{"t":"session.removed","id":"a","replacedBy":5}"""))
        assertNull(read("""{"t":"session.removed"}"""))
        assertNull(read("""{"t":"session.removed","id":12}"""))
        assertNull(read("""{"t":"session.removed","id":""}"""))
    }

    /** What [HubMessage.read] must give when it hands [json] to a host reader: [wrap] of the reader's result, null when that is null. */
    private fun <T : Any> viaHost(json: String, reader: (JSONObject) -> T?, wrap: (T) -> HubMessage): HubMessage? = reader(JSONObject(json))?.let(wrap)

    @Test fun jobDied() {
        for (json in listOf(
            """{"t":"job.died","sessionId":"sess-died","job":"died0001","reason":"exit 1","at":1800000000000}""",
            """{"t":"job.died","reason":"x"}""",
        )) assertEquals(json, viaHost(json, { JobDied.parse(it) }) { HubMessage.JobEnded(it) }, read(json))
        assertTrue(read("""{"t":"job.died","sessionId":"sess-died","job":"died0001","reason":"exit 1","at":1800000000000}""") is HubMessage.JobEnded)
    }

    @Test fun eventArrives() {
        val m = readAs<HubMessage.EventArrived>("""{"t":"event","sessionId":"s","event":{"id":"n:1","kind":"notice","ts":1800000000000,"text":"Claude Code restarted","tone":"warn"}}""")
        assertEquals("s", m.sessionId)
        assertEquals("n:1", m.event.id)
        readAs<HubMessage.EventArrived>("""{"t":"event","sessionId":"s","event":{"id":"a:1","kind":"approval","ts":1,"approvalId":"1","summary":"x","resolution":null}}""")
    }

    @Test fun eventNeedsSessionAndEvent() {
        assertNull(read("""{"t":"event","event":{"id":"x"}}"""))
        assertNull(read("""{"t":"event","sessionId":5,"event":{"id":"x"}}"""))
        assertNull(read("""{"t":"event","sessionId":"s"}"""))
        assertNull(read("""{"t":"event","sessionId":"s","event":"x"}"""))
        assertNull(read("""{"t":"event","sessionId":"s","event":{"kind":"user"}}"""))
    }

    @Test fun eventRemoved() {
        assertEquals(HubMessage.EventWithdrawn("s", "n:1"), read("""{"t":"event.removed","sessionId":"s","id":"n:1"}"""))
        assertNull(read("""{"t":"event.removed","sessionId":"s"}"""))
        assertNull(read("""{"t":"event.removed","id":"x"}"""))
    }

    @Test fun approvalAsked() {
        val m = readAs<HubMessage.ApprovalAsked>(
            """{"t":"approval","approval":{"sessionId":"s","kind":"tool","toolName":"Bash","summary":"Bash: npm test","input":{"command":"npm test"},"canAlways":true,"alwaysRules":["Bash(npm test *)"],"questions":null,"agentId":null,"id":"1","createdAt":1800000000000,"expiresAt":1800000000000}}""",
        )
        assertEquals("1", m.approval.id)
        assertEquals(listOf("Bash(npm test *)"), m.approval.alwaysRules)
        assertNull(read("""{"t":"approval"}"""))
        assertNull(read("""{"t":"approval","approval":{"sessionId":"s"}}"""))
    }

    @Test fun approvalResolved() {
        assertEquals(HubMessage.ApprovalResolved("1", "s", "allow", "phone"), read("""{"t":"approval.resolved","id":"1","sessionId":"s","decision":"allow","by":"phone"}"""))
        assertEquals(HubMessage.ApprovalResolved("1", null, "deny", null), read("""{"t":"approval.resolved","id":"1"}"""))
        assertEquals(HubMessage.ApprovalResolved("1", null, "deny", null), read("""{"t":"approval.resolved","id":"1","decision":null,"sessionId":null,"by":null}"""))
        assertNull(read("""{"t":"approval.resolved","decision":"allow"}"""))
        assertNull(read("""{"t":"approval.resolved","id":3}"""))
    }

    @Test fun usageAndNullUsage() {
        val m = readAs<HubMessage.UsageChanged>("""{"t":"usage","usage":{"fiveHour":null,"sevenDay":{"pct":62,"resetsAt":1800000000000},"models":[{"label":"Sonnet","pct":12,"resetsAt":1800000000000}],"source":"official","observedAt":1800000000000}}""")
        assertEquals(62.0, m.usage!!.sevenDay!!.pct, 0.0)
        assertNull(m.usage!!.fiveHour)
        assertEquals(HubMessage.UsageChanged(null), read("""{"t":"usage"}"""))
        assertEquals(HubMessage.UsageChanged(null), read("""{"t":"usage","usage":null}"""))
    }

    @Test fun agentWithSuperseded() {
        val m = readAs<HubMessage.AgentChanged>("""{"t":"agent","agent":{"id":"a01","sessionId":"s","label":"Review","type":"Explore","status":"running","startedAt":1800000000000}}""")
        assertEquals("a01", m.agent.id)
        assertFalse(m.superseded)
        assertTrue(readAs<HubMessage.AgentChanged>("""{"t":"agent","agent":{"id":"a01","superseded":true}}""").superseded)
        assertTrue(readAs<HubMessage.AgentChanged>("""{"t":"agent","agent":{"id":"a01","superseded":"TRUE"}}""").superseded)
        assertFalse(readAs<HubMessage.AgentChanged>("""{"t":"agent","superseded":true,"agent":{"id":"a01"}}""").superseded)
        assertNull(read("""{"t":"agent"}"""))
        assertNull(read("""{"t":"agent","agent":{"id":"  "}}"""))
    }

    @Test fun workflowAndShell() {
        val w = readAs<HubMessage.WorkflowChanged>("""{"t":"workflow","workflow":{"id":"wf_1","sessionId":"s","name":"parser-survey","status":"running","phases":[{"title":"Survey","detail":"Read"}],"agentCount":1}}""")
        assertEquals("parser-survey", w.workflow.name)
        assertNull(read("""{"t":"workflow"}"""))
        assertNull(read("""{"t":"workflow","workflow":{"name":"x"}}"""))
        val s = readAs<HubMessage.ShellChanged>("""{"t":"shell","shell":{"id":"bwatch004","sessionId":"sess-shells","kind":"shell","command":"tail -f app.log","status":"running","startedAt":1800000000000}}""")
        assertEquals("bwatch004", s.shell.id)
        assertNull(read("""{"t":"shell"}"""))
        assertNull(read("""{"t":"shell","shell":{}}"""))
    }

    @Test fun projectsAndProviders() {
        val p = readAs<HubMessage.ProjectsChanged>("""{"t":"projects","projects":[{"path":"/home/me/Projects/demo","name":"demo","lastActivityAt":1800000000000,"sessionCount":0},{"name":"no path"},7]}""")
        assertEquals(listOf("demo"), p.projects.map { it.name })
        assertEquals(HubMessage.ProjectsChanged(emptyList()), read("""{"t":"projects"}"""))
        val v = readAs<HubMessage.ProvidersChanged>("""{"t":"providers","providers":[{"id":"anthropic","name":"Claude (your subscription)","kind":"anthropic","models":{},"builtIn":true}]}""")
        assertEquals("anthropic", v.providers.single().id)
        assertEquals(HubMessage.ProvidersChanged(emptyList()), read("""{"t":"providers","providers":"x"}"""))
    }

    @Test fun account() {
        val json = """{"t":"account","account":{"state":"limited","limit":{"window":"five_hour","resetsAt":1800000000000,"usingCredits":false},"since":1800000000000}}"""
        val m = readAs<HubMessage.AccountChanged>(json)
        assertEquals(Wire.account(JSONObject(json).getJSONObject("account")), m.account)
        assertEquals(Account.LIMITED, m.account.state)
        assertNull(read("""{"t":"account"}"""))
        assertNull(read("""{"t":"account","account":"ok"}"""))
    }

    @Test fun codexAndClaude() {
        val codex = """{"t":"codex","codex":{"available":true,"enabled":false,"connected":false,"version":"0.163.0"}}"""
        assertEquals(HubMessage.CodexChanged(CodexWire.state(JSONObject(codex).getJSONObject("codex"))), read(codex))
        assertEquals(HubMessage.CodexChanged(CodexWire.state(null)), read("""{"t":"codex"}"""))
        val claude = """{"t":"claude","claude":{"available":true,"version":"2.1.314","agents":true}}"""
        assertEquals(viaHost(claude, { ClaudeState.parse(it.optJSONObject("claude")) }) { HubMessage.ClaudeChanged(it) }, read(claude))
        assertTrue(read(claude) is HubMessage.ClaudeChanged)
        assertNull(read("""{"t":"claude"}"""))
        assertNull(read("""{"t":"claude","claude":[]}"""))
    }

    @Test fun battery() {
        val b = readAs<HubMessage.BatteryChanged>("""{"t":"battery","battery":{"percent":84,"charging":false,"onAC":false,"minutesLeft":312}}""")
        assertEquals(84, b.battery!!.percent)
        assertEquals(HubMessage.BatteryChanged(null), read("""{"t":"battery","battery":null}"""))
        assertEquals(HubMessage.BatteryChanged(null), read("""{"t":"battery","battery":{"percent":"lots"}}"""))
    }

    @Test fun files() {
        assertEquals(HubMessage.BrowseChanged(true), read("""{"t":"files","files":{"browseOutsideProjects":true}}"""))
        assertEquals(HubMessage.BrowseChanged(true), read("""{"t":"files","files":{"browseOutsideProjects":"true"}}"""))
        assertEquals(HubMessage.BrowseChanged(false), read("""{"t":"files","files":{}}"""))
        assertEquals(HubMessage.BrowseChanged(false), read("""{"t":"files"}"""))
        assertEquals(HubMessage.BrowseChanged(false), read("""{"t":"files","files":true}"""))
    }

    @Test fun updateAndDebug() {
        val update = """{"t":"update","update":{"auto":true,"available":true,"state":"idle","failure":{"tag":"v0.9.0","why":"the new daemon didn't answer","at":1800000000000,"next":1800003600000}}}"""
        readAs<HubMessage.UpdateChanged>(update)
        assertEquals(viaHost(update, { ServerUpdate.parse(it.optJSONObject("update")) }) { HubMessage.UpdateChanged(it) }, read(update))
        assertNull(read("""{"t":"update"}"""))
        for (debug in listOf("""{"t":"debug","debug":{"on":true,"until":1800000000000}}""", """{"t":"debug","debug":{"on":false,"until":null}}""")) {
            readAs<HubMessage.DebugChanged>(debug)
            assertEquals(viaHost(debug, { ServerDebug.parse(it.optJSONObject("debug")) }) { HubMessage.DebugChanged(it) }, read(debug))
        }
        assertNull(read("""{"t":"debug"}"""))
    }

    @Test fun agentSettingsNoteLanApp() {
        assertEquals(HubMessage.AgentSettingsChanged, read("""{"t":"agent_settings","agent":"claude"}"""))
        val note = """{"t":"note","note":{"id":"no_1","name":"Waiting message","text":"couldn't be sent","to":"phone","at":1800000000000}}"""
        readAs<HubMessage.NoteArrived>(note)
        assertEquals(viaHost(note, { ServerNote.of(it.optJSONObject("note")) }) { HubMessage.NoteArrived(it) }, read(note))
        assertNull(read("""{"t":"note"}"""))
        val noId = """{"t":"note","note":{"name":"no id"}}"""
        assertEquals(viaHost(noId, { ServerNote.of(it.optJSONObject("note")) }) { HubMessage.NoteArrived(it) }, read(noId))
        val lan = readAs<HubMessage.LanChanged>("""{"t":"lan","lan":{"port":47323,"addresses":["192.168.1.20"],"fingerprint":"${"ab".repeat(32)}"}}""")
        assertEquals(47323, lan.lan!!.port)
        assertEquals(HubMessage.LanChanged(null), read("""{"t":"lan","lan":{"fingerprint":"short"}}"""))
        assertEquals(HubMessage.LanChanged(null), read("""{"t":"lan"}"""))
        val app = readAs<HubMessage.AppChanged>("""{"t":"app","app":{"versionCode":4300,"versionName":"0.43.0"}}""")
        assertEquals(4300, app.app!!.getInt("versionCode"))
        assertEquals(HubMessage.AppChanged(null), read("""{"t":"app"}"""))
    }

    @Test fun deferred() {
        val d = readAs<HubMessage.DeferredChanged>("""{"t":"deferred","items":[{"id":"1","sessionId":"s","text":"Run the whole suite."}]}""")
        assertEquals(1, d.items.length())
        readAs<HubMessage.DeferredChanged>("""{"t":"deferred","items":[]}""")
        assertNull(read("""{"t":"deferred"}"""))
        assertNull(read("""{"t":"deferred","items":{}}"""))
    }

    @Test fun unknownKindsAndPingAreNull() {
        assertNull(read("""{"t":"ping"}"""))
        assertNull(read("""{"t":"devices"}"""))
        assertNull(read("""{"t":"what"}"""))
        assertNull(read("""{}"""))
        assertNull(read("""{"t":5}"""))
        assertNull(read("""{"t":null}"""))
    }

    @Test fun neverThrowsOnMalformedValues() {
        val kinds = listOf(
            "snapshot", "session", "session.removed", "job.died", "event", "event.removed", "approval", "approval.resolved", "usage",
            "agent", "workflow", "shell", "projects", "providers", "account", "codex", "claude", "battery", "files", "update", "debug",
            "agent_settings", "note", "lan", "app", "deferred", "ping",
        )
        val values = listOf("1", "\"x\"", "true", "null", "[]", "{}", "[1,\"a\",null,{}]", "{\"id\":[],\"sessionId\":{}}", "-1e400", "\"NaN\"")
        val keys = listOf(
            "snapshot", "session", "id", "replacedBy", "sessionId", "event", "approval", "decision", "by", "usage", "agent", "workflow", "shell",
            "projects", "providers", "account", "codex", "claude", "battery", "files", "update", "debug", "note", "lan", "app", "items", "at", "reason",
        )
        for (t in kinds) for (k in keys) for (v in values) {
            val o = JSONObject("""{"t":"$t","$k":$v}""")
            HubMessage.read(o) // must not throw
        }
        // Nested wrong types inside otherwise good shapes.
        HubMessage.read(JSONObject("""{"t":"snapshot","snapshot":{"mac":5,"sessions":{},"approvals":"x","projects":[1],"providers":[{"id":3}],"account":[],"replaced":"x"}}"""))
        HubMessage.read(JSONObject("""{"t":"session","session":{"id":"s","menu":{"id":"m","options":"x"},"blocked":"x","turn":{"step":5},"todo":{"total":"x"}}}"""))
        HubMessage.read(JSONObject("""{"t":"usage","usage":{"fiveHour":{"pct":"x"},"sevenDay":5,"models":{},"rate":"x"}}"""))
        HubMessage.read(JSONObject("""{"t":"account","account":{"limit":5,"login":"x","since":"soon"}}"""))
        HubMessage.read(JSONObject("""{"t":"codex","codex":{"available":"x"}}"""))
    }

    @Test fun theRemainingFixtureShapes() {
        // ws-account-sign-in: a sign-in under way.
        val signIn = readAs<HubMessage.AccountChanged>(
            """{"t":"account","account":{"state":"logged_out","providerId":"anthropic","plan":null,"limit":null,"reason":"not_logged_in","text":null,"since":1800000000000,"sessionId":null,"checkedAt":1800000000000,"loginExpiresAt":null,"login":{"state":"waiting_code","url":"https://claude.ai/oauth/authorize?code=true","where":"phone","method":"subscription","error":null}}}""",
        )
        assertEquals("waiting_code", signIn.account.login!!.state)
        assertEquals(Account.LOGGED_OUT, signIn.account.state)
        // ws-account-signed-in.
        assertEquals(Account.OK, readAs<HubMessage.AccountChanged>("""{"t":"account","account":{"state":"ok","plan":"max","limit":null,"since":null,"checkedAt":1800000000000,"loginExpiresAt":1800000000000,"login":null}}""").account.state)
        // ws-session-limited: a blocked session.
        val limited = readAs<HubMessage.SessionChanged>("""{"t":"session","session":{"id":"c0ffee00-beef","title":"Port the plugin","state":"idle","blocked":{"kind":"limit","text":"You've hit your session limit","resetsAt":1800000000000,"autoResumeAt":null,"resume":null}}}""")
        assertEquals("limit", limited.session.blocked!!.kind)
        // ws-session-monitors / ws-session-shells.
        val monitors = readAs<HubMessage.SessionChanged>("""{"t":"session","session":{"id":"sess-shells","state":"idle","shellsRunning":3,"monitorsRunning":1}}""")
        assertEquals(1, monitors.session.monitorsRunning)
        assertEquals(3, monitors.session.shellsRunning)
        // ws-session-turn / ws-session-turn-waiting.
        val turn = readAs<HubMessage.SessionChanged>("""{"t":"session","session":{"id":"f00d","state":"working","activity":"Bash: gh run watch 123","turnStartedAt":1800000000000,"turn":{"waitedMs":0,"waitingSince":null,"tokens":2900,"step":{"tool":"Bash","command":"npm test","startedAt":1800000000000,"running":2}}}}""")
        assertEquals(2, turn.session.turn!!.step!!.running)
        val waiting = readAs<HubMessage.SessionChanged>("""{"t":"session","session":{"id":"f00d","state":"needs_you","activity":"wants to run git push","turn":{"waitedMs":0,"waitingSince":1800000000000,"tokens":2900,"step":null}}}""")
        assertEquals(1800000000000L, waiting.session.turn!!.waitingSince)
        // ws-session-elsewhere.
        assertTrue(readAs<HubMessage.SessionChanged>("""{"t":"session","session":{"id":"sess-elsewhere","title":"New session","state":"idle","removeLeavesOpen":true}}""").session.removeLeavesOpen)
        // ws-session-replaced.
        assertEquals(HubMessage.SessionRemoved("1", "2"), read("""{"t":"session.removed","id":"1","replacedBy":"2"}"""))
        // ws-usage-limited.
        val full = readAs<HubMessage.UsageChanged>("""{"t":"usage","usage":{"fiveHour":{"pct":100,"resetsAt":1800000000000},"sevenDay":{"pct":62,"resetsAt":1800000000000},"models":[{"label":"Sonnet","pct":12,"resetsAt":1800000000000}],"modelsObservedAt":1800000000000,"modelsStale":false,"probe":{"ok":true,"since":null},"source":"official","observedAt":1800000000000,"rate":{"fiveHour":null,"sevenDay":null,"working":true}}}""")
        assertEquals(100.0, full.usage!!.fiveHour!!.pct, 0.0)
        assertEquals("Sonnet", full.usage!!.models.single().label)
        // ws-claude-update.
        val claudeUpdate = """{"t":"claude","claude":{"available":true,"version":"2.1.314","sdk":true,"agents":true,"loginContinue":true,"startMode":"acceptEdits","update":{"latest":"2.1.320","canUpdate":true,"command":null,"updating":false}}}"""
        readAs<HubMessage.ClaudeChanged>(claudeUpdate)
        assertEquals(viaHost(claudeUpdate, { ClaudeState.parse(it.optJSONObject("claude")) }) { HubMessage.ClaudeChanged(it) }, read(claudeUpdate))
        // ws-deferred-new-session: an item with no session.
        assertEquals(1, readAs<HubMessage.DeferredChanged>("""{"t":"deferred","items":[{"id":"1","sessionId":null,"newSession":{"folder":"/tmp/hn/later-folder","agent":"claude"},"text":"Write the report.","when":{"kind":"repeat","days":[1,2],"time":"09:00"},"files":[]}]}""").items.length())
        // ws-update (no failure) and ws-debug-off.
        val plainUpdate = """{"t":"update","update":{"auto":true,"available":false,"reason":"checkout","state":"idle","target":null,"last":null,"failure":null}}"""
        readAs<HubMessage.UpdateChanged>(plainUpdate)
        assertEquals(viaHost(plainUpdate, { ServerUpdate.parse(it.optJSONObject("update")) }) { HubMessage.UpdateChanged(it) }, read(plainUpdate))
    }

    // ── removedEvent ──

    @Test fun removedEventWithBoth() {
        assertEquals("s" to "n:1", removedEvent(JSONObject("""{"t":"event.removed","sessionId":"s","id":"n:1"}""")))
        assertEquals("s" to "n:1", removedEvent(JSONObject("""{"sessionId":"s","id":"n:1"}""")))
    }

    @Test fun removedEventWithEitherMissing() {
        assertNull(removedEvent(JSONObject("""{"t":"event.removed","id":"n:1"}""")))
        assertNull(removedEvent(JSONObject("""{"t":"event.removed","sessionId":"s"}""")))
        assertNull(removedEvent(JSONObject("""{"t":"event.removed"}""")))
        assertNull(removedEvent(JSONObject("""{"sessionId":null,"id":"n:1"}""")))
    }

    @Test fun removedEventWithBlanksOrNonText() {
        assertNull(removedEvent(JSONObject("""{"sessionId":"","id":"n:1"}""")))
        assertNull(removedEvent(JSONObject("""{"sessionId":"s","id":"  "}""")))
        assertNull(removedEvent(JSONObject("""{"sessionId":"s","id":5}""")))
        assertNull(removedEvent(JSONObject("""{"sessionId":{},"id":"x"}""")))
    }
}
