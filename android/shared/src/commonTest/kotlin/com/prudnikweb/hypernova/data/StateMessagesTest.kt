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
        val m = readAs<HubMessage.Resync>("""{"topic":"overview.full","overview":{"computer":{"ref":"mac-id","handle":"server","os":"linux","latestApk":{"build":4200,"release":"0.42.0"}},"chats":[{"ref":"s1","condition":"resting"}],"permits":[],"supersededBy":{"a":"b"}}}""")
        assertEquals("server", m.snapshot.computer.name)
        assertEquals(Computer.LINUX, m.snapshot.computer.os)
        assertEquals(listOf("s1"), m.snapshot.chats.map { it.ref })
        assertEquals(mapOf("a" to "b"), m.snapshot.replaced)
    }

    @Test fun snapshotNeedsAnObject() {
        assertNull(read("""{"topic":"overview.full"}"""))
        assertNull(read("""{"topic":"overview.full","overview":"x"}"""))
        assertNull(read("""{"topic":"overview.full","overview":[1]}"""))
    }

    @Test fun sessionReadsWithWire() {
        val m = readAs<HubMessage.SessionChanged>("""{"topic":"chat.changed","chat":{"ref":"sess-died","heading":"Crashy","condition":"resting","runsAsJob":"died0001","engineBusy":false,"died":{"cause":"exit 1"},"upcomingEdit":true}}""")
        assertEquals("sess-died", m.session.ref)
        assertTrue(m.session.died)
        assertEquals(false, m.session.agentRunning)
    }

    @Test fun sessionNeedsAnObjectWithAnId() {
        assertNull(read("""{"topic":"chat.changed"}"""))
        assertNull(read("""{"topic":"chat.changed","chat":5}"""))
        assertNull(read("""{"topic":"chat.changed","chat":{"heading":"no id"}}"""))
        assertNull(read("""{"topic":"chat.changed","chat":{"ref":7}}"""))
    }

    @Test fun sessionRemovedWithAndWithoutReplacement() {
        assertEquals(HubMessage.SessionRemoved("sess-gone", null), read("""{"topic":"chat.gone","ref":"sess-gone"}"""))
        assertEquals(HubMessage.SessionRemoved("a", "b"), read("""{"topic":"chat.gone","ref":"a","replacedBy":"b"}"""))
        assertEquals(HubMessage.SessionRemoved("a", null), read("""{"topic":"chat.gone","ref":"a","replacedBy":"  "}"""))
        assertEquals(HubMessage.SessionRemoved("a", null), read("""{"topic":"chat.gone","ref":"a","replacedBy":null}"""))
        assertEquals(HubMessage.SessionRemoved("a", null), read("""{"topic":"chat.gone","ref":"a","replacedBy":5}"""))
        assertNull(read("""{"topic":"chat.gone"}"""))
        assertNull(read("""{"topic":"chat.gone","ref":12}"""))
        assertNull(read("""{"topic":"chat.gone","ref":""}"""))
    }

    /** What [HubMessage.read] must give when it hands [json] to a host reader: [wrap] of the reader's result, null when that is null. */
    private fun <T : Any> viaHost(json: String, reader: (JSONObject) -> T?, wrap: (T) -> HubMessage): HubMessage? = reader(JSONObject(json))?.let(wrap)

    @Test fun jobDied() {
        for (json in listOf(
            """{"topic":"job.died","chatRef":"sess-died","chore":"died0001","cause":"exit 1","moment":1800000000000}""",
            """{"topic":"job.died","cause":"x"}""",
        )) assertEquals(json, viaHost(json, { JobDied.parse(it) }) { HubMessage.JobEnded(it) }, read(json))
        assertTrue(read("""{"topic":"job.died","chatRef":"sess-died","chore":"died0001","cause":"exit 1","moment":1800000000000}""") is HubMessage.JobEnded)
    }

    @Test fun eventArrives() {
        val m = readAs<HubMessage.EventArrived>("""{"topic":"post.added","chatRef":"s","post":{"ref":"n:1","category":"heads_up","stamp":1800000000000,"content":"Claude Code restarted","mood":"alert"}}""")
        assertEquals("s", m.sessionId)
        assertEquals("n:1", m.event.ref)
        readAs<HubMessage.EventArrived>("""{"topic":"post.added","chatRef":"s","post":{"ref":"a:1","category":"permit","stamp":1,"permitRef":"1","gist":"x","settledAs":null}}""")
    }

    @Test fun eventNeedsSessionAndEvent() {
        assertNull(read("""{"topic":"post.added","post":{"ref":"x"}}"""))
        assertNull(read("""{"topic":"post.added","chatRef":5,"post":{"ref":"x"}}"""))
        assertNull(read("""{"topic":"post.added","chatRef":"s"}"""))
        assertNull(read("""{"topic":"post.added","chatRef":"s","post":"x"}"""))
        assertNull(read("""{"topic":"post.added","chatRef":"s","post":{"category":"user"}}"""))
    }

    @Test fun eventRemoved() {
        assertEquals(HubMessage.EventWithdrawn("s", "n:1"), read("""{"topic":"post.gone","chatRef":"s","ref":"n:1"}"""))
        assertNull(read("""{"topic":"post.gone","chatRef":"s"}"""))
        assertNull(read("""{"topic":"post.gone","ref":"x"}"""))
    }

    @Test fun approvalAsked() {
        val m = readAs<HubMessage.ApprovalAsked>(
            """{"topic":"permit.opened","permit":{"chatRef":"s","category":"call","function":"Bash","gist":"Bash: npm test","toolArgs":{"command":"npm test"},"canRemember":true,"alwaysRules":["Bash(npm test *)"],"inquiries":null,"workerRef":null,"ref":"1","madeTime":1800000000000,"lapseTime":1800000000000}}""",
        )
        assertEquals("1", m.approval.ref)
        assertEquals(listOf("Bash(npm test *)"), m.approval.alwaysRules)
        assertNull(read("""{"topic":"permit.opened"}"""))
        assertNull(read("""{"topic":"permit.opened","permit":{"chatRef":"s"}}"""))
    }

    @Test fun approvalResolved() {
        assertEquals(HubMessage.ApprovalResolved("1", "s", "grant", "handset"), read("""{"topic":"permit.settled","ref":"1","chatRef":"s","verdict":"grant","actor":"handset"}"""))
        assertEquals(HubMessage.ApprovalResolved("1", null, "refuse", null), read("""{"topic":"permit.settled","ref":"1"}"""))
        assertEquals(HubMessage.ApprovalResolved("1", null, "refuse", null), read("""{"topic":"permit.settled","ref":"1","verdict":null,"chatRef":null,"actor":null}"""))
        assertNull(read("""{"topic":"permit.settled","verdict":"grant"}"""))
        assertNull(read("""{"topic":"permit.settled","ref":3}"""))
    }

    @Test fun usageAndNullUsage() {
        val m = readAs<HubMessage.UsageChanged>("""{"topic":"allowance.changed","allowance":{"shortWindow":null,"weeklyWindow":{"percentUsed":62,"refillTime":1800000000000},"perLlm":[{"caption":"Sonnet","percentUsed":12,"refillTime":1800000000000}],"comesFrom":"from_anthropic","seenTime":1800000000000}}""")
        assertEquals(62.0, m.usage!!.weeklyWindow!!.percentUsed, 0.0)
        assertNull(m.usage!!.shortWindow)
        assertEquals(HubMessage.UsageChanged(null), read("""{"topic":"allowance.changed"}"""))
        assertEquals(HubMessage.UsageChanged(null), read("""{"topic":"allowance.changed","allowance":null}"""))
    }

    @Test fun agentWithSuperseded() {
        val m = readAs<HubMessage.AgentChanged>("""{"topic":"worker.changed","worker":{"ref":"a01","chatRef":"s","caption":"Review","variety":"Explore","progress":"in_flight","launchTime":1800000000000}}""")
        assertEquals("a01", m.agent.ref)
        assertFalse(m.superseded)
        assertTrue(readAs<HubMessage.AgentChanged>("""{"topic":"worker.changed","worker":{"ref":"a01","outdated":true}}""").superseded)
        assertTrue(readAs<HubMessage.AgentChanged>("""{"topic":"worker.changed","worker":{"ref":"a01","outdated":"TRUE"}}""").superseded)
        assertFalse(readAs<HubMessage.AgentChanged>("""{"topic":"worker.changed","outdated":true,"worker":{"ref":"a01"}}""").superseded)
        assertNull(read("""{"topic":"worker.changed"}"""))
        assertNull(read("""{"topic":"worker.changed","worker":{"ref":"  "}}"""))
    }

    @Test fun workflowAndShell() {
        val w = readAs<HubMessage.WorkflowChanged>("""{"topic":"pipeline.changed","pipeline":{"ref":"wf_1","chatRef":"s","handle":"parser-survey","progress":"in_flight","stages":[{"heading":"Survey","subline":"Read"}],"workerCount":1}}""")
        assertEquals("parser-survey", w.workflow.name)
        assertNull(read("""{"topic":"pipeline.changed"}"""))
        assertNull(read("""{"topic":"pipeline.changed","pipeline":{"handle":"x"}}"""))
        val s = readAs<HubMessage.ShellChanged>("""{"topic":"process.changed","process":{"ref":"bwatch004","chatRef":"sess-shells","category":"process","invocation":"tail -f app.log","progress":"in_flight","launchTime":1800000000000}}""")
        assertEquals("bwatch004", s.shell.id)
        assertNull(read("""{"topic":"process.changed"}"""))
        assertNull(read("""{"topic":"process.changed","process":{}}"""))
    }

    @Test fun projectsAndProviders() {
        val p = readAs<HubMessage.ProjectsChanged>("""{"topic":"workspaces.changed","workspaces":[{"location":"/home/me/Projects/demo","handle":"demo","recentTime":1800000000000,"chatCount":0},{"handle":"no path"},7]}""")
        assertEquals(listOf("demo"), p.projects.map { it.name })
        assertEquals(HubMessage.ProjectsChanged(emptyList()), read("""{"topic":"workspaces.changed"}"""))
        val v = readAs<HubMessage.ProvidersChanged>("""{"topic":"backends.changed","backends":[{"ref":"anthropic","handle":"Claude (your subscription)","category":"anthropic","llms":{},"shipped":true}]}""")
        assertEquals("anthropic", v.providers.single().ref)
        assertEquals(HubMessage.ProvidersChanged(emptyList()), read("""{"topic":"backends.changed","backends":"x"}"""))
    }

    @Test fun account() {
        val json = """{"topic":"identity.changed","identity":{"condition":"capped","cap":{"bucket":"short_window","refillTime":1800000000000,"onCredits":false},"beganTime":1800000000000}}"""
        val m = readAs<HubMessage.AccountChanged>(json)
        assertEquals(Decode.identity(JSONObject(json).getJSONObject("identity")), m.account)
        assertEquals(Identity.CAPPED, m.account.condition)
        assertNull(read("""{"topic":"identity.changed"}"""))
        assertNull(read("""{"topic":"identity.changed","identity":"fine"}"""))
    }

    @Test fun codexAndClaude() {
        val codex = """{"topic":"codex.changed","codex":{"present":true,"isOn":false,"linked":false,"release":"0.163.0"}}"""
        assertEquals(HubMessage.CodexChanged(CodexDecode.facts(JSONObject(codex).getJSONObject("codex"))), read(codex))
        assertEquals(HubMessage.CodexChanged(CodexDecode.facts(null)), read("""{"topic":"codex.changed"}"""))
        val claude = """{"topic":"claude.changed","claude":{"present":true,"release":"2.1.314","asJobs":true}}"""
        assertEquals(viaHost(claude, { ClaudeFacts.read(it.optJSONObject("claude")) }) { HubMessage.ClaudeChanged(it) }, read(claude))
        assertTrue(read(claude) is HubMessage.ClaudeChanged)
        assertNull(read("""{"topic":"claude.changed"}"""))
        assertNull(read("""{"topic":"claude.changed","claude":[]}"""))
    }

    @Test fun battery() {
        val b = readAs<HubMessage.BatteryChanged>("""{"topic":"power.changed","power":{"charge":84,"plugged":false,"onMains":false,"runtimeLeft":312}}""")
        assertEquals(84, b.battery!!.charge)
        assertEquals(HubMessage.BatteryChanged(null), read("""{"topic":"power.changed","power":null}"""))
        assertEquals(HubMessage.BatteryChanged(null), read("""{"topic":"power.changed","power":{"charge":"lots"}}"""))
    }

    @Test fun files() {
        assertEquals(HubMessage.BrowseChanged(true), read("""{"topic":"browsing.changed","browsing":{"openBeyondWorkspaces":true}}"""))
        assertEquals(HubMessage.BrowseChanged(true), read("""{"topic":"browsing.changed","browsing":{"openBeyondWorkspaces":"true"}}"""))
        assertEquals(HubMessage.BrowseChanged(false), read("""{"topic":"browsing.changed","browsing":{}}"""))
        assertEquals(HubMessage.BrowseChanged(false), read("""{"topic":"browsing.changed"}"""))
        assertEquals(HubMessage.BrowseChanged(false), read("""{"topic":"browsing.changed","browsing":true}"""))
    }

    @Test fun updateAndDebug() {
        val update = """{"topic":"upgrade.changed","upgrade":{"automatic":true,"present":true,"condition":"resting","failure":{"marker":"v0.9.0","because":"the new daemon didn't answer","moment":1800000000000,"remedy":1800003600000}}}"""
        readAs<HubMessage.UpdateChanged>(update)
        assertEquals(viaHost(update, { ServerUpdate.parse(it.optJSONObject("upgrade")) }) { HubMessage.UpdateChanged(it) }, read(update))
        assertNull(read("""{"topic":"upgrade.changed"}"""))
        for (debug in listOf("""{"topic":"tracing.changed","tracing":{"engaged":true,"endTime":1800000000000}}""", """{"topic":"tracing.changed","tracing":{"engaged":false,"endTime":null}}""")) {
            readAs<HubMessage.DebugChanged>(debug)
            assertEquals(viaHost(debug, { ServerDebug.parse(it.optJSONObject("tracing")) }) { HubMessage.DebugChanged(it) }, read(debug))
        }
        assertNull(read("""{"topic":"tracing.changed"}"""))
    }

    @Test fun agentSettingsNoteLanApp() {
        assertEquals(HubMessage.AgentSettingsChanged, read("""{"topic":"preferences.changed","engine":"claude"}"""))
        val note = """{"topic":"notice.raised","notice":{"ref":"no_1","handle":"Waiting message","content":"couldn't be sent","toward":"handset","moment":1800000000000}}"""
        readAs<HubMessage.NoteArrived>(note)
        assertEquals(viaHost(note, { ServerNote.of(it.optJSONObject("notice")) }) { HubMessage.NoteArrived(it) }, read(note))
        assertNull(read("""{"topic":"notice.raised"}"""))
        val noId = """{"topic":"notice.raised","notice":{"handle":"no id"}}"""
        assertEquals(viaHost(noId, { ServerNote.of(it.optJSONObject("notice")) }) { HubMessage.NoteArrived(it) }, read(noId))
        val lan = readAs<HubMessage.LanChanged>("""{"topic":"local_net.changed","localNet":{"listenOn":47323,"ips":["192.168.1.20"],"certHash":"${"ab".repeat(32)}"}}""")
        assertEquals(47323, lan.lan!!.listenOn)
        assertEquals(HubMessage.LanChanged(null), read("""{"topic":"local_net.changed","localNet":{"certHash":"short"}}"""))
        assertEquals(HubMessage.LanChanged(null), read("""{"topic":"local_net.changed"}"""))
        val app = readAs<HubMessage.AppChanged>("""{"topic":"latest_apk.changed","latestApk":{"build":4300,"release":"0.43.0"}}""")
        assertEquals(4300, app.app!!.getInt("build"))
        assertEquals(HubMessage.AppChanged(null), read("""{"topic":"latest_apk.changed"}"""))
    }

    @Test fun deferred() {
        val d = readAs<HubMessage.DeferredChanged>("""{"topic":"later.changed","scheduled":[{"ref":"1","chatRef":"s","content":"Run the whole suite."}]}""")
        assertEquals(1, d.items.length())
        readAs<HubMessage.DeferredChanged>("""{"topic":"later.changed","scheduled":[]}""")
        assertNull(read("""{"topic":"later.changed"}"""))
        assertNull(read("""{"topic":"later.changed","scheduled":{}}"""))
    }

    @Test fun unknownKindsAndPingAreNull() {
        assertNull(read("""{"topic":"beat.sent"}"""))
        assertNull(read("""{"topic":"phones.changed"}"""))
        assertNull(read("""{"topic":"what"}"""))
        assertNull(read("""{}"""))
        assertNull(read("""{"topic":5}"""))
        assertNull(read("""{"topic":null}"""))
    }

    @Test fun neverThrowsOnMalformedValues() {
        val kinds = listOf(
            "overview.full", "chat.changed", "chat.gone", "job.died", "post.added", "post.gone", "permit.opened", "permit.settled",
            "allowance.changed", "worker.changed", "pipeline.changed", "process.changed", "workspaces.changed", "backends.changed",
            "identity.changed", "codex.changed", "claude.changed", "power.changed", "browsing.changed", "upgrade.changed",
            "tracing.changed", "preferences.changed", "notice.raised", "local_net.changed", "latest_apk.changed", "later.changed",
            "beat.sent",
        )
        val values = listOf("1", "\"x\"", "true", "null", "[]", "{}", "[1,\"a\",null,{}]", "{\"ref\":[],\"chatRef\":{}}", "-1e400", "\"NaN\"")
        val keys = listOf(
            "overview", "chat", "ref", "replacedBy", "chatRef", "post", "permit", "verdict", "actor", "allowance", "worker", "pipeline", "process",
            "workspaces", "backends", "identity", "codex", "claude", "power", "browsing", "upgrade", "tracing", "notice", "localNet", "latestApk",
            "scheduled", "moment", "cause", "chore",
        )
        for (t in kinds) for (k in keys) for (v in values) {
            val o = JSONObject("""{"topic":"$t","$k":$v}""")
            HubMessage.read(o) // must not throw
        }
        // Nested wrong types inside otherwise good shapes.
        HubMessage.read(JSONObject("""{"topic":"overview.full","overview":{"computer":5,"chats":{},"permits":"x","workspaces":[1],"backends":[{"ref":3}],"identity":[],"supersededBy":"x"}}"""))
        HubMessage.read(JSONObject("""{"topic":"chat.changed","chat":{"ref":"s","dialog":{"ref":"m","alternatives":"x"},"heldUp":"x","round":{"currentTool":5},"todo":{"count":"x"}}}"""))
        HubMessage.read(JSONObject("""{"topic":"allowance.changed","allowance":{"shortWindow":{"percentUsed":"x"},"weeklyWindow":5,"perLlm":{},"pace":"x"}}"""))
        HubMessage.read(JSONObject("""{"topic":"identity.changed","identity":{"cap":5,"signinFlow":"x","beganTime":"soon"}}"""))
        HubMessage.read(JSONObject("""{"topic":"codex.changed","codex":{"present":"x"}}"""))
    }

    @Test fun theRemainingFixtureShapes() {
        // ws-account-sign-in: a sign-in under way.
        val signIn = readAs<HubMessage.AccountChanged>(
            """{"topic":"identity.changed","identity":{"condition":"signed_out","backendRef":"anthropic","tier":null,"cap":null,"cause":"signed_out","content":null,"beganTime":1800000000000,"chatRef":null,"verifiedTime":1800000000000,"accessLapseTime":null,"signinFlow":{"condition":"code_awaited","link":"https://claude.ai/oauth/authorize?code=true","place":"handset","signinWay":"plan_signin","trouble":null}}}""",
        )
        assertEquals("code_awaited", signIn.account.signinFlow!!.condition)
        assertEquals(Identity.SIGNED_OUT, signIn.account.condition)
        // ws-account-signed-in.
        assertEquals(Identity.FINE, readAs<HubMessage.AccountChanged>("""{"topic":"identity.changed","identity":{"condition":"fine","tier":"max","cap":null,"beganTime":null,"verifiedTime":1800000000000,"accessLapseTime":1800000000000,"signinFlow":null}}""").account.condition)
        // ws-session-limited: a blocked session.
        val limited = readAs<HubMessage.SessionChanged>("""{"topic":"chat.changed","chat":{"ref":"c0ffee00-beef","heading":"Port the plugin","condition":"resting","heldUp":{"cause":"cap_hit","content":"You've hit your session limit","refillTime":1800000000000,"wakeTime":null,"pickUp":null}}}""")
        assertEquals(HoldUp.CAP, limited.session.heldUp!!.cause)
        // ws-session-monitors / ws-session-shells.
        val monitors = readAs<HubMessage.SessionChanged>("""{"topic":"chat.changed","chat":{"ref":"sess-shells","condition":"resting","shellsRunning":3,"monitorsRunning":1}}""")
        assertEquals(1, monitors.session.monitorsRunning)
        assertEquals(3, monitors.session.shellsRunning)
        // ws-session-turn / ws-session-turn-waiting.
        val turn = readAs<HubMessage.SessionChanged>("""{"topic":"chat.changed","chat":{"ref":"f00d","condition":"busy","busyWith":"Bash: gh run watch 123","roundLaunchTime":1800000000000,"round":{"waitedMs":0,"waitingSince":null,"units":2900,"currentTool":{"function":"Bash","invocation":"npm test","launchTime":1800000000000,"inFlight":2}}}}""")
        assertEquals(2, turn.session.turn!!.step!!.running)
        val waiting = readAs<HubMessage.SessionChanged>("""{"topic":"chat.changed","chat":{"ref":"f00d","condition":"your_turn","busyWith":"wants to run git push","round":{"waitedMs":0,"waitingSince":1800000000000,"units":2900,"currentTool":null}}}""")
        assertEquals(1800000000000L, waiting.session.turn!!.waitingSince)
        // ws-session-elsewhere.
        assertTrue(readAs<HubMessage.SessionChanged>("""{"topic":"chat.changed","chat":{"ref":"sess-elsewhere","heading":"New session","condition":"resting","removeLeavesOpen":true}}""").session.removeLeavesOpen)
        // ws-session-replaced.
        assertEquals(HubMessage.SessionRemoved("1", "2"), read("""{"topic":"chat.gone","ref":"1","replacedBy":"2"}"""))
        // ws-usage-limited.
        val full = readAs<HubMessage.UsageChanged>("""{"topic":"allowance.changed","allowance":{"shortWindow":{"percentUsed":100,"refillTime":1800000000000},"weeklyWindow":{"percentUsed":62,"refillTime":1800000000000},"perLlm":[{"caption":"Sonnet","percentUsed":12,"refillTime":1800000000000}],"perModelSeenTime":1800000000000,"perModelOld":false,"sampler":{"success":true,"beganTime":null},"comesFrom":"from_anthropic","seenTime":1800000000000,"pace":{"shortWindow":null,"weeklyWindow":null,"isBusy":true}}}""")
        assertEquals(100.0, full.usage!!.shortWindow!!.percentUsed, 0.0)
        assertEquals("Sonnet", full.usage!!.perLlm.single().caption)
        // ws-claude-update.
        val claudeUpdate = """{"topic":"claude.changed","claude":{"present":true,"release":"2.1.314","hasAgentKit":true,"asJobs":true,"loginContinue":true,"startMode":"acceptEdits","upgrade":{"latest":"2.1.320","canUpgrade":true,"invocation":null,"updating":false}}}"""
        readAs<HubMessage.ClaudeChanged>(claudeUpdate)
        assertEquals(viaHost(claudeUpdate, { ClaudeFacts.read(it.optJSONObject("claude")) }) { HubMessage.ClaudeChanged(it) }, read(claudeUpdate))
        // ws-deferred-new-session: an item with no session.
        assertEquals(1, readAs<HubMessage.DeferredChanged>("""{"topic":"later.changed","scheduled":[{"ref":"1","chatRef":null,"startChat":{"directory":"/tmp/hn/later-folder","engine":"claude"},"content":"Write the report.","schedule":{"category":"weekly","weekPattern":[1,2],"clock":"09:00"},"documents":[]}]}""").items.length())
        // ws-update (no failure) and ws-debug-off.
        val plainUpdate = """{"topic":"upgrade.changed","upgrade":{"automatic":true,"present":false,"cause":"checkout","condition":"resting","aim":null,"previous":null,"failure":null}}"""
        readAs<HubMessage.UpdateChanged>(plainUpdate)
        assertEquals(viaHost(plainUpdate, { ServerUpdate.parse(it.optJSONObject("upgrade")) }) { HubMessage.UpdateChanged(it) }, read(plainUpdate))
    }

    // ── The old (protocol 1) names are no longer read ──

    @Test fun messagesInTheOldNamesAreNoLongerRead() {
        // Each old message, exactly as the old server sent it: its type under `t`, its keys and words the old ones.
        for (old in listOf(
            """{"t":"snapshot","snapshot":{"mac":{"id":"mac-id","name":"server"},"sessions":[],"approvals":[]}}""",
            """{"t":"session","session":{"id":"s1","state":"idle"}}""",
            """{"t":"session.removed","id":"sess-gone"}""",
            """{"t":"event","sessionId":"s","event":{"id":"n:1","kind":"notice","ts":1,"text":"x"}}""",
            """{"t":"event.removed","sessionId":"s","id":"n:1"}""",
            """{"t":"approval","approval":{"id":"1","sessionId":"s","kind":"tool"}}""",
            """{"t":"approval.resolved","id":"1","sessionId":"s","decision":"allow","by":"phone"}""",
            """{"t":"usage","usage":{"source":"official"}}""",
            """{"t":"agent","agent":{"id":"a01","sessionId":"s"}}""",
            """{"t":"workflow","workflow":{"id":"wf_1","sessionId":"s"}}""",
            """{"t":"shell","shell":{"id":"b1","sessionId":"s"}}""",
            """{"t":"projects","projects":[]}""",
            """{"t":"providers","providers":[]}""",
            """{"t":"account","account":{"state":"ok"}}""",
            """{"t":"codex","codex":{"available":true}}""",
            """{"t":"claude","claude":{"available":true}}""",
            """{"t":"battery","battery":{"percent":84}}""",
            """{"t":"files","files":{"browseOutsideProjects":true}}""",
            """{"t":"update","update":{"state":"idle"}}""",
            """{"t":"debug","debug":{"on":true}}""",
            """{"t":"agent_settings","agent":"claude"}""",
            """{"t":"note","note":{"id":"no_1","to":"phone"}}""",
            """{"t":"lan","lan":{"port":47323,"fingerprint":"${"ab".repeat(32)}"}}""",
            """{"t":"app","app":{"versionCode":4300}}""",
            """{"t":"deferred","items":[]}""",
            """{"t":"job.died","sessionId":"sess-died","reason":"exit 1","at":1800000000000}""",
        )) assertNull(old, read(old))
        // The new type words under the old type key are not read either, nor the old type words under the new key.
        assertNull(read("""{"t":"chat.changed","chat":{"ref":"s1"}}"""))
        assertNull(read("""{"topic":"session","session":{"id":"s1"}}"""))
        // A new message whose payload keeps an old key reads as missing what it needs.
        assertNull(read("""{"topic":"chat.changed","session":{"ref":"s1"}}"""))
        assertNull(read("""{"topic":"chat.gone","id":"sess-gone"}"""))
        assertNull(read("""{"topic":"post.added","sessionId":"s","post":{"ref":"n:1"}}"""))
        assertNull(read("""{"topic":"permit.settled","id":"1"}"""))
        assertNull(read("""{"topic":"later.changed","items":[]}"""))
        // Old keys inside a new message are not read: no flag, no verdict, no browsing.
        assertFalse(readAs<HubMessage.AgentChanged>("""{"topic":"worker.changed","worker":{"ref":"a01","superseded":true}}""").superseded)
        assertEquals(HubMessage.ApprovalResolved("1", null, "refuse", null), read("""{"topic":"permit.settled","ref":"1","sessionId":"s","decision":"allow","by":"phone"}"""))
        assertEquals(HubMessage.BrowseChanged(false), read("""{"topic":"browsing.changed","browsing":{"browseOutsideProjects":true}}"""))
        assertNull(removedEvent(JSONObject("""{"sessionId":"s","id":"n:1"}""")))
    }

    // ── removedEvent ──

    @Test fun removedEventWithBoth() {
        assertEquals("s" to "n:1", removedEvent(JSONObject("""{"topic":"post.gone","chatRef":"s","ref":"n:1"}""")))
        assertEquals("s" to "n:1", removedEvent(JSONObject("""{"chatRef":"s","ref":"n:1"}""")))
    }

    @Test fun removedEventWithEitherMissing() {
        assertNull(removedEvent(JSONObject("""{"topic":"post.gone","ref":"n:1"}""")))
        assertNull(removedEvent(JSONObject("""{"topic":"post.gone","chatRef":"s"}""")))
        assertNull(removedEvent(JSONObject("""{"topic":"post.gone"}""")))
        assertNull(removedEvent(JSONObject("""{"chatRef":null,"ref":"n:1"}""")))
    }

    @Test fun removedEventWithBlanksOrNonText() {
        assertNull(removedEvent(JSONObject("""{"chatRef":"","ref":"n:1"}""")))
        assertNull(removedEvent(JSONObject("""{"chatRef":"s","ref":"  "}""")))
        assertNull(removedEvent(JSONObject("""{"chatRef":"s","ref":5}""")))
        assertNull(removedEvent(JSONObject("""{"chatRef":{},"ref":"x"}""")))
    }
}
