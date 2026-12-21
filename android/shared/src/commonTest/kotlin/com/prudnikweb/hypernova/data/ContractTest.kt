package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.changes.FileState
import com.prudnikweb.hypernova.data.changes.RowKind
import com.prudnikweb.hypernova.data.changes.readChangeList
import com.prudnikweb.hypernova.data.changes.readDiffRows
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The protocol's contract fixtures (docs/PROTOCOL.md, "Contract fixtures"): every file in
 * protocol/fixtures/ is what the daemon really sends (daemon/test/contract.test.ts builds each one
 * through the daemon's own code and fails when it no longer matches), run here through the app's
 * own parsers. A change on either side the other doesn't follow fails one of the two suites.
 *
 * Gradle puts the folder on the test classpath (shared/build.gradle.kts), so a changed fixture runs
 * this again. Every fixture needs its check below, and every check its fixture.
 *
 * The live feed's messages go to the parser LiveHub's own dispatch calls for their `t`
 * (LiveHub.parse, which is private): the same function, on the same part of the message.
 */
class ContractTest {
    private companion object {
        /** The daemon's normalised time (contract.test.ts, `T`). */
        const val T = 1_800_000_000_000L
        const val MAIN = "c0ffee00-0000-4000-8000-00000000c0de"
        const val LIMITED = "c0ffee00-0000-4000-8000-00000000beef"
        const val REVIEWER = "a5e1c7d3b9f208641"
        const val FINDER = "a3c8b1e6f9d04a72e"
        const val SWEEP = "wf_8e2d4c6a-1b9"
        const val CWD = "/home/me/Projects/app-parser-fix"
        const val STARTED = "c0ffee00-0000-4000-8000-00000000f001"
    }

    private val dir: File by lazy {
        val url = javaClass.classLoader!!.getResource("fixtures") ?: error("protocol/fixtures is not on the test classpath (shared/build.gradle.kts)")
        File(url.toURI())
    }

    private fun fixture(name: String): JSONObject = JSONObject(File(dir, "$name.json").readText())

    /** A live-feed message of type [t]. */
    private fun ws(o: JSONObject, t: String): JSONObject = o.also { assertEquals(t, it.text("topic")) }

    private val checks: Map<String, (JSONObject) -> Unit> = mapOf(
        "snapshot" to ::snapshot,
        // ── Activity and messages sent later (the module's own parser; a sent-later item's fields: desktop's LaterContractTest) ──
        "rest-activity" to { o ->
            val r = com.prudnikweb.hypernova.data.activity.ReportParser.parse(o.toString())
            assertEquals(com.prudnikweb.hypernova.data.activity.Period.Week, r.period)
            assertEquals(3, r.newSessions)
            assertEquals(30, r.trailing30.size)
        },
        "rest-activity-older" to { o -> assertEquals("2020-03-01", com.prudnikweb.hypernova.data.activity.ReportParser.parse(o.toString()).older!!.from) },
        "rest-activity-bad-period" to { o -> assertEquals("bad_period", o.child("refusal")!!.text("cause")) },
        "rest-deferred" to { o -> assertEquals(2, o.list("scheduled")!!.length()); assertTrue(o.has("onHold")) },
        "rest-deferred-added" to { o -> assertEquals("queued_up", o.child("planned")!!.text("progress")) },
        "rest-deferred-edited" to { o -> assertEquals("Run the whole suite.", o.child("planned")!!.text("content")) },
        "rest-deferred-retry" to { o -> assertTrue(o.has("planned")) },
        "rest-deferred-send-now" to { o -> assertTrue(o.has("planned")) },
        "rest-deferred-paused" to { o -> assertTrue(o.has("onHold")) },
        "rest-deferred-bad-text" to { o -> assertEquals("words_wrong", o.child("refusal")!!.text("cause")) },
        "rest-deferred-not-found" to { o -> assertEquals("nothing_there", o.child("refusal")!!.text("cause")) },
        "rest-deferred-files" to { o -> assertEquals(2, o.child("planned")!!.list("documents")!!.length()); assertEquals("Read these.", o.child("planned")!!.text("content")) },
        "rest-deferred-files-only" to { o -> assertEquals(1, o.child("planned")!!.list("documents")!!.length()); assertEquals("", o.child("planned")!!.text("content")) },
        "rest-deferred-file-removed" to { o -> assertEquals(1, o.child("planned")!!.list("documents")!!.length()); assertEquals("Read only these.", o.child("planned")!!.text("content")) },
        "rest-deferred-new-session" to { o -> val i = o.child("planned")!!; assertTrue(i.isNull("chatRef")); assertEquals("claude", i.child("startChat")!!.text("engine")); assertTrue(i.isNull("lastChatRef")) },
        "rest-deferred-bypass-refused" to { o -> assertEquals("confirm_run", o.child("refusal")!!.text("cause")) },
        "ws-deferred-new-session" to { o -> assertTrue(ws(o, "later.changed").list("scheduled")!!.getJSONObject(0).child("startChat")!!.isNull("askMode")) },
        "ws-deferred" to { o -> assertTrue(ws(o, "later.changed").list("scheduled")!!.length() > 0) },
        "ws-deferred-files" to { o -> assertEquals("", ws(o, "later.changed").list("scheduled")!!.getJSONObject(1).text("content")); assertEquals(1, o.list("scheduled")!!.getJSONObject(1).list("documents")!!.length()) },
        // ── The live feed ──
        "ws-session" to { o ->
            val s = Decode.chat(ws(o, "chat.changed").child("chat")!!)
            assertEquals("sess-died", s.ref)
            assertTrue(s.died)
            assertEquals("died0001", s.agentJob)
            assertEquals(false, s.agentRunning)
            assertEquals("resting", s.condition)
        },
        "ws-session-removed" to { o -> assertEquals("sess-gone", ws(o, "chat.gone").text("ref")) },
        // Open in a terminal Hypernova doesn't hold, on a server whose Remove from list leaves it open (DeleteKind.LeaveOpen).
        "ws-session-elsewhere" to { o ->
            val s = Decode.chat(ws(o, "chat.changed").child("chat")!!)
            assertEquals("tty", s.startedIn)
            assertNull(s.tty)
            assertTrue(s.removeLeavesOpen)
        },
        // LiveHub: a rewind's copy took its place, and whatever names the old id goes there.
        "ws-session-replaced" to { o ->
            assertEquals("00000000-0000-4000-8000-000000000001", ws(o, "chat.gone").text("ref"))
            assertEquals("00000000-0000-4000-8000-000000000002", o.text("replacedBy"))
        },
        "ws-isolated-ending" to { o -> assertEquals(IsolatedEnding("00000000-0000-4000-8000-000000000001", T + 10 * 60_000, T), IsolatedEnding.parse(ws(o, "isolated.ending"))) },
        "ws-job-died" to { o -> assertEquals(JobDied("sess-died", "exit 1 — Error: the API refused the request", T), JobDied.parse(ws(o, "job.died"))) },
        "ws-event-approval" to { o ->
            ws(o, "post.added")
            assertEquals(MAIN, o.text("chatRef"))
            val e = Decode.post(o.child("post")!!) as PostRecord.Permit
            assertTrue(e.permitRef.isNotBlank())
            assertEquals("a:${e.permitRef}", e.ref)
            assertEquals("Bash: npm test --prefix daemon", e.gist)
            assertNull(e.settledAs)
        },
        "ws-event-notice" to { o ->
            ws(o, "post.added")
            val e = Decode.post(o.child("post")!!) as PostRecord.Alert
            assertEquals("Claude Code restarted", e.content)
            assertEquals("alert", e.mood)
            assertEquals(T, e.stamp)
            assertNull(e.haltedBy)
        },
        // A stopped turn's line: who stopped it, from Claude Code's Interrupt hook.
        "ws-event-stopped" to { o ->
            ws(o, "post.added")
            assertEquals("sess-stopped", o.text("chatRef"))
            val e = Decode.post(o.child("post")!!) as PostRecord.Alert
            assertEquals("Stopped.", e.content)
            assertEquals("plain", e.mood)
            assertEquals("person", e.haltedBy)
            assertNull(e.holdup)
            assertTrue(e.ref.startsWith("halt:"))
        },
        "ws-event-removed" to { o ->
            val (sid, id) = removedEvent(ws(o, "post.gone"))!!
            assertEquals(MAIN, sid)
            assertTrue(id.startsWith("n:"))
        },
        "ws-approval" to { o -> toolApproval(Decode.permit(ws(o, "permit.opened").child("permit")!!)) },
        "ws-approval-resolved" to { o ->
            ws(o, "permit.settled")
            assertNotNull(o.text("ref"))
            assertEquals(MAIN, o.text("chatRef"))
            assertEquals("grant", o.text("verdict"))
            assertEquals("handset", o.text("actor"))
        },
        "ws-usage" to { o -> usageWithoutFiveHours(Decode.allowance(ws(o, "allowance.changed").child("allowance"))) },
        "ws-agent" to { o ->
            val j = ws(o, "worker.changed").child("worker")!!
            assertFalse(j.flag("superseded"))
            val a = Decode.worker(j)!!
            assertEquals(REVIEWER, a.ref)
            assertEquals(MAIN, a.chatRef)
            assertEquals("toolu_agent", a.callRef)
            assertEquals("Check the error messages", a.caption)
            assertEquals("Explore", a.variety)
            assertEquals("claude-sonnet-5-5", a.llm)
            assertTrue(a.detached)
            assertTrue(a.inFlight)
        },
        "ws-workflow" to { o -> workflow(Decode.pipeline(ws(o, "pipeline.changed").child("pipeline")!!)!!) },
        "ws-shell" to { o ->
            val s = Decode.shell(ws(o, "process.changed").child("process")!!)!!
            assertEquals("bwatch004", s.id)
            assertEquals("sess-shells", s.sessionId)
            assertEquals("tail -f app.log", s.command)
            assertEquals("Watch the log", s.description)
            assertTrue(s.running)
            assertFalse(s.monitor)
        },
        "ws-session-shells" to { o ->
            val s = Decode.chat(ws(o, "chat.changed").child("chat")!!)
            assertEquals("sess-shells", s.ref)
            assertEquals(1, s.shellsRunning)
            assertEquals("no Monitor on the wire reads as none", 0, s.monitorsRunning)
        },
        "ws-session-monitors" to { o ->
            val s = Decode.chat(ws(o, "chat.changed").child("chat")!!)
            assertEquals("sess-shells", s.ref)
            assertEquals("resting", s.condition)
            assertEquals(3, s.shellsRunning)
            assertEquals(1, s.monitorsRunning)
        },
        "ws-projects" to { o ->
            val p = ws(o, "workspaces.changed").list("workspaces").eachChild(Decode::workspace)
            assertEquals(o.list("workspaces")!!.length(), p.size)
            assertEquals(setOf("demo", "app", "app-parser-fix"), p.map { it.name }.toSet())
            assertEquals(10, p.first { it.name == "app-parser-fix" }.chatCount)
            assertEquals("/home/me/Projects/demo", p.first { it.name == "demo" }.location)
        },
        "ws-providers" to { o -> builtInProvider(ws(o, "backends.changed").list("backends").eachChild(Decode::backend)) },
        // On the limit a transcript said (rest-session-events-limit).
        "ws-account" to { o ->
            val a = Decode.identity(ws(o, "identity.changed").child("identity")!!)
            assertEquals("capped", a.condition)
            assertEquals("anthropic", a.backendRef)
            assertEquals(Identity.Cap("short_window", "session limit", T, null, false), a.cap)
            assertEquals("You've hit your session limit · resets 2am", a.content)
            assertEquals(T, a.beganTime)
            assertEquals(LIMITED, a.chatRef)
            assertNull(a.signinFlow)
            // Known only from a check of a stored claude.ai sign-in: none here.
            assertNull(a.loginExpiresAt)
        },
        // Signed in from the phone: the check after it read when that sign-in ends (Settings' line, Home's notice).
        "ws-account-signed-in" to { o ->
            val a = Decode.identity(ws(o, "identity.changed").child("identity")!!)
            assertEquals(Identity.FINE, a.condition)
            assertEquals("max", a.tier)
            assertEquals(T, a.loginExpiresAt)
            assertNull(a.signinFlow)
        },
        "ws-session-turn" to { o ->
            val s = Decode.chat(ws(o, "chat.changed").child("chat")!!)
            assertEquals(T, s.turnStartedAt)
            assertEquals(TurnNow(0L, null, 2900L, TurnStep("Bash", "npm test", T, 2)), s.turn)
            // No working word read: none sent, as from an older daemon.
            assertNull(s.verb)
        },
        "ws-session-verb" to { o ->
            // Claude Code's own working word, as its spinner drew it ("✻ Ruminating… (5s · ↓ 1.5k tokens)"): the word alone.
            val s = Decode.chat(ws(o, "chat.changed").child("chat")!!)
            assertEquals("Ruminating", s.verb)
            assertEquals("Thinking", s.busyWith)
            assertEquals("Ruminating…", WorkingWord.line(s.busyWith ?: "", s.verb, generic = ""))
        },
        "ws-session-turn-waiting" to { o ->
            val s = Decode.chat(ws(o, "chat.changed").child("chat")!!)
            assertEquals(TurnNow(0L, T, 2900L, null), s.turn)
        },
        "ws-session-limited" to { o ->
            val s = Decode.chat(ws(o, "chat.changed").child("chat")!!)
            assertEquals(LIMITED, s.ref)
            // Out of a turn, and what an older daemon sends: none.
            assertNull(s.turn)
            assertEquals(HoldUp("cap_hit", "You've hit your session limit · resets 2am", T, null, null), s.heldUp)
            assertNull(s.turnStartedAt)
        },
        "ws-usage-limited" to { o ->
            val u = Decode.allowance(ws(o, "allowance.changed").child("allowance"))!!
            assertEquals(Bucket(100.0, T), u.shortWindow)
            assertEquals(Bucket(62.0, T), u.weeklyWindow)
        },
        "ws-codex" to { o -> codexOff(CodexDecode.facts(ws(o, "codex.changed").child("codex"))) },
        "ws-claude" to { o -> assertEquals(ClaudeFacts(true, "2.1.314", agents = true, loginContinue = true, startMode = "default"), ClaudeFacts.read(ws(o, "claude.changed").child("claude"))) },
        "ws-claude-update" to { o ->
            val c = ClaudeFacts.read(ws(o, "claude.changed").child("claude"))
            assertEquals(AgentUpdateNotice("2.1.320", canUpdate = true, command = null, updating = false), c?.update)
            assertEquals(true, AgentUpdates.waiting(c, null))
        },
        "ws-files" to { o -> assertTrue(ws(o, "browsing.changed").child("browsing")?.flag("openBeyondWorkspaces") == true) },
        "ws-update" to { o ->
            val u = ServerUpdate.parse(ws(o, "upgrade.changed").child("upgrade"))!!
            assertTrue(u.auto)
            assertEquals(false, u.available)
            assertTrue(u.reason!!.isNotBlank())
            assertEquals(ServerUpdate.IDLE, u.state)
            assertNull(u.last)
            assertNull(u.failure)
        },
        "ws-debug" to { o ->
            val d = ServerDebug.parse(ws(o, "tracing.changed").child("tracing"))!!
            assertTrue(d.on)
            assertTrue(d.until!! > 0)
        },
        "ws-debug-off" to { o -> assertEquals(ServerDebug(false, null), ServerDebug.parse(ws(o, "tracing.changed").child("tracing"))) },
        "ws-update-failed" to { o ->
            val f = ServerUpdate.parse(ws(o, "upgrade.changed").child("upgrade"))!!.failure!!
            assertEquals("v0.9.0", f.tag)
            assertEquals("the new daemon didn’t answer, so the old one is back; still 0.5.0", f.why)
            assertEquals(T, f.at)
            assertEquals(T + 3600_000L, f.next)
        },
        "ws-lan" to { o ->
            val lan = LocalNetFacts.read(ws(o, "local_net.changed").child("localNet"))!!
            assertEquals(47323, lan.listenOn)
            assertEquals(listOf("192.168.1.20"), lan.ips)
            assertEquals(64, lan.certHash.length)
            assertFalse(lan.phoneCredential)
        },
        "ws-app" to { o ->
            val before = Decode.computer(fixture("snapshot").child("computer")!!)
            val after = Decode.withApp(before, ws(o, "latest_apk.changed").child("latestApk"))
            assertEquals(4300, after.appBuild)
            assertEquals("0.43.0", after.appRelease)
        },
        // ── The routes ──
        "rest-session-events" to { o ->
            val ev = events(o)
            val user = ev.filterIsInstance<PostRecord.Mine>()
            assertEquals("Fix the parser so it trims its input", user[0].content)
            assertNull(user[0].slashCall)
            assertEquals(ShortcutCall("/effort", "high", "local"), user[1].slashCall)
            assertEquals(ShortcutKind.Native, user[1].slashCall!!.variety)
            assertEquals(40, ev.filterIsInstance<PostRecord.Musing>().single().letterCount)
            assertEquals("I will make the parser trim its input.", ev.filterIsInstance<PostRecord.Reply>().single().content)
            val tools = ev.filterIsInstance<PostRecord.Call>().associateBy { it.name }
            val edit = tools.getValue("Edit")
            assertEquals("finished", edit.progress)
            assertEquals("$CWD/parser.ts", edit.location)
            assertEquals("$CWD/parser.ts", edit.toolArgs["file_path"])
            val diff = edit.patch!!
            assertEquals(1, diff.linesIn)
            assertEquals(1, diff.linesOut)
            assertEquals(listOf("-export const parse = (s: string) => s", "+export const parse = (s: string) => s.trim()"), diff.chunks.single().textRows)
            val bash = tools.getValue("Bash")
            assertEquals(0, bash.exitStatus)
            assertEquals("47 passing", bash.printout)
            assertEquals(1000L, bash.tookMs)
            assertEquals("npm test", bash.toolArgs["command"])
            assertEquals("in_flight", tools.getValue("Agent").progress)
            assertEquals("in_flight", tools.getValue("Workflow").progress)
            assertEquals("finished", tools.getValue("TodoWrite").progress)
            // Claude Code's chart tool: the chart the daemon read from the MCP result before it.
            assertNull(tools.getValue("mcp__ci__test_runs").chart)
            val chart = tools.getValue("mcp__easel__chart").chart!!
            assertEquals(ChartForm.Columns, chart.form)
            assertEquals("Test runs", chart.title)
            assertEquals(listOf("2026-11-20", "2026-11-21"), chart.labels)
            assertEquals(listOf(WChart.Series("passed", listOf(80.0, 82.0)), WChart.Series("failed", listOf(2.0, 0.0))), chart.series)
            assertEquals(2, chart.times!!.size)
            assertFalse(chart.stacked)
            val unsent = ev.filterIsInstance<PostRecord.Alert>().single().notDelivered!!
            assertTrue(unsent.cameBack)
            assertEquals(listOf(Returned.Draft("Run the linter too", null)), unsent.drafts)
            assertEquals("grant", ev.filterIsInstance<PostRecord.Permit>().single().settledAs)
        },
        "rest-session-events-limit" to { o ->
            val n = events(o).filterIsInstance<PostRecord.Alert>().single()
            assertEquals(HoldUp.CAP, n.holdup)
            assertEquals("alert", n.mood)
            assertTrue(n.content.startsWith("You've hit your session limit"))
        },
        "rest-agents-shells" to { o ->
            val shells = o.list("processes").eachChild(Decode::shell).associateBy { it.id }
            assertEquals(3, shells.size)
            val running = shells.getValue("bserver01")
            assertTrue(running.running)
            // Masked by the Mac: a phone never has the key to show.
            assertEquals("API_TOKEN=••• npm run dev", running.command)
            assertEquals(null, running.endedAt)
            val failed = shells.getValue("bbuild002")
            assertEquals("broke", failed.status)
            assertEquals(3, failed.exitCode)
            assertTrue(failed.endedAt != null)
            val gone = shells.getValue("bgone0003")
            assertTrue(gone.unknown)
            assertFalse(gone.running)
            assertEquals(null, gone.endedAt)
        },
        "rest-agents" to { o ->
            // An older Mac's has no `shells`: an empty list, nothing more.
            assertTrue(JSONObject("{}").list("processes").eachChild(Decode::shell).isEmpty())
            assertEquals(0, o.list("processes")!!.length())
            val agents = o.list("workers").eachChild(Decode::worker).associateBy { it.ref }
            assertEquals(o.list("workers")!!.length(), agents.size)
            val plain = agents.getValue(REVIEWER)
            assertTrue(plain.inFlight)
            assertEquals("Read: app-parser-fix/lexer.ts", plain.busyWith)
            assertEquals(20100L, plain.units)
            assertEquals(1, plain.callCount)
            val s = agents.getValue(FINDER)
            assertEquals(SWEEP, s.pipelineRef)
            assertEquals("Find", s.stage)
            assertEquals("finished", s.progress)
            assertEquals("Two pages name an old flag", s.finalWords)
            workflow(o.list("pipelines").eachChild(Decode::pipeline).single())
        },
        "rest-agent-events" to { o ->
            val ev = events(o)
            assertEquals(listOf(PostRecord.Mine::class, PostRecord.Reply::class, PostRecord.Call::class), ev.map { it::class })
            assertEquals("cursor", o.text("pageMark"))
            assertTrue(!o.has("whole") || o.flag("whole"))
            assertFalse(o.has("starting") && o.flag("starting"))
        },
        // LiveHub.agentEvents reads it so: AgentStarting, nothing kept.
        "rest-agent-events-starting" to { o -> assertTrue(o.has("launching") && o.flag("launching")) },
        "rest-changes" to { o ->
            val c = readChangeList(o.getJSONObject("gitStatus"))
            assertTrue(c.inRepository)
            assertEquals("parser-fix", c.branch)
            assertTrue(c.justThisSession)
            val f = c.files.single()
            assertEquals("parser.ts", f.path)
            assertEquals(FileState.Edited, f.state)
            assertEquals(1, f.added)
            assertEquals(1, f.removed)
            assertTrue(f.bySession)
            assertFalse(f.untracked)
            assertEquals(2, c.elsewhereCount)
            assertEquals(0, c.secretCount)
            assertEquals("origin/main", c.upstream)
            assertEquals(2, c.ahead)
            assertEquals(1, c.behind)
            assertEquals(3, c.uncommitted)
            assertEquals("app-parser-fix", c.worktree)
        },
        "rest-changes-diff" to { o ->
            val rows = readDiffRows(o.optString("patch"))
            assertEquals(listOf(RowKind.Section, RowKind.Removed, RowKind.Added), rows.map { it.kind })
            assertEquals("export const parse = (s: string) => s.trim()", rows.last().text)
            assertFalse(o.optBoolean("cutShort"))
            assertFalse(o.optBoolean("nonText"))
        },
        "rest-permissions" to { o ->
            val p = PermissionRulesWire.of(o)
            assertFalse(p.managedOnly)
            assertEquals(o.child("rulesInForce")!!.list("settingFiles")!!.length(), p.sources.size)
            val by = p.sources.associateBy { it.source }
            assertEquals(RuleSource.MISSING, by.getValue(RuleSource.LOCAL).state)
            val project = by.getValue(RuleSource.PROJECT)
            assertEquals("$CWD/.claude/settings.json", project.path)
            assertEquals(listOf("Bash(npm test *)"), project.allow)
            assertEquals(listOf("Read(./.env)"), project.deny)
            assertEquals("acceptEdits", project.defaultMode)
            val user = by.getValue(RuleSource.USER)
            assertTrue(user.ok)
            assertEquals(listOf("Bash(git push *)"), user.ask)
            assertEquals(listOf("~/shared"), user.additionalDirectories)
        },
        "rest-history-search" to { o ->
            val h = PastSearch.wire(o)
            assertFalse(h.partial)
            val hit = h.hits.single()
            assertEquals(MAIN, hit.id)
            assertEquals("Fix the parser so it trims its input", hit.snippet)
            assertEquals(listOf(8 until 14, 21 until 26), hit.marks)
            assertFalse(hit.fromClaude)
            assertEquals(3, hit.matches)
        },
        "rest-prompt-held" to { o ->
            // LiveHub.sendNow: held, so the session's `held` shows it, not the phone's copy.
            assertTrue(o.flag("wasParked"))
            assertTrue(o.has("addedToUpcoming") && o.flag("addedToUpcoming"))
            val s = Decode.chat(o.child("chat")!!)
            assertEquals("sess-held", s.ref)
            assertEquals(listOf("Also run the linter" to "client-held-1", "Then commit it" to "client-held-2"), s.held.map { it.content to it.sendRef })
            assertEquals(o.text("parkedRef"), s.held.last().ref)
        },
        "rest-allow" to { o -> assertEquals(2, o.optJSONArray("granted")?.length()) },
        "rest-session-effort" to { o ->
            val s = Decode.chat(o.child("chat")!!)
            assertEquals("max", s.effort)
            assertEquals(TtyLine("term-id", 0, 0), s.tty)
            assertEquals("eff00001", s.agentJob)
            assertEquals("immediately", o.text("takesEffect"))
        },
        "rest-models" to { o ->
            val list = LlmCatalog.decode(o).single()
            assertEquals("anthropic", list.backendId)
            assertEquals("claude", list.comesFrom)
            assertNull(list.trouble)
            assertEquals(listOf(null, "sonnet", "sonnet[1m]"), list.llms.map { it.setTo })
            assertEquals("Default", list.llms[0].name)
            assertEquals("claude-opus-5-5", list.llms[0].llm)
            assertEquals(1_000_000L, list.llms[0].windowTokens)
            // The default the owner set: the New session sheet's Default names it, and still sends no model.
            assertEquals(SetDefault("sonnet", "claude-sonnet-5-5", "Sonnet"), list.setDefault)
            assertEquals("Sonnet", LlmCatalog.caption(LlmCatalog.startingOn(list.llms, list.setDefault).first { it.setTo == null }, list.llms))
        },
        "rest-session-model" to { o ->
            assertEquals("claude-sonnet-5-5", o.text("llm"))
            assertEquals("immediately", o.text("takesEffect"))
            assertEquals("claude-sonnet-5-5", Decode.chat(o.child("chat")!!).llm)
        },
        "rest-session-model-confirm" to { o ->
            val e = Caller.refusalOf(409, o.toString())
            val asked = SwitchAsked.of(e)!!
            assertEquals("Switch model?", asked.title)
            assertEquals(2, asked.warning.size)
            assertTrue(asked.warning[1], asked.warning[1].endsWith("means the full history gets re-read."))
            // What a phone from before the code shows: the message alone, Claude Code's words in it.
            assertTrue(e.sentence!!, e.sentence!!.contains("Switching to Sonnet 5.5 means the full history gets re-read."))
        },
        "rest-session-effort-confirm" to { o ->
            val e = Caller.refusalOf(409, o.toString())
            val asked = SwitchAsked.of(e)!!
            assertEquals("Change effort level?", asked.title)
            assertEquals(2, asked.warning.size)
            assertTrue(asked.warning[1], asked.warning[1].endsWith("Switching to low means the full history gets re-read."))
            // What a phone from before the code shows: the message alone, Claude Code's words in it.
            assertTrue(e.sentence!!, e.sentence!!.contains("Switching to low means the full history gets re-read."))
        },
        "rest-session-mode" to { o ->
            assertEquals("plan", Decode.chat(o.child("chat")!!).askMode)
            assertNull(o.text("applies"))
        },
        "rest-session-rename" to { o -> assertEquals("Parser fix", Decode.chat(o.child("chat")!!).heading) },
        "rest-session-rename-pending" to { o ->
            assertTrue(o.flag("pending"))
            val s = Decode.chat(o.child("chat")!!)
            assertEquals("Mine", s.heading)
            assertEquals("Parser fix, later", s.pendingHeading)
        },
        "rest-btw-ask" to { o ->
            val a = AsideWire.of(o)!!
            assertTrue(a.asking)
            assertEquals("Why does the parser wrap around?", a.question)
            assertNull(a.answer)
            assertEquals(T, a.askedAt)
        },
        "rest-btw" to { o ->
            val a = AsideWire.of(o)!!
            assertEquals(Aside.ANSWERED, a.state)
            assertTrue(a.answer!!.startsWith("The parser keeps its tokens in a ring buffer"))
            assertFalse(a.clipped)
            assertNull(a.error)
        },
        // A side question refused for a dialog in the terminal: the phone shows the server's words, which name it.
        "rest-btw-refused-menu" to { o ->
            val e = Caller.refusalOf(409, o.toString())
            assertEquals("dialog_open", e.causeWord)
            assertTrue(e.sentence!!, e.sentence!!.startsWith("Claude is asking in the terminal: “Bash command: Do you want to proceed?” (1. Yes · "))
        },
        "rest-session-stop" to { o -> assertEquals("sess-stop", Decode.chat(o.child("chat")!!).ref) },
        "rest-session-respawn" to { o ->
            val s = Decode.chat(o.child("chat")!!)
            assertEquals("sess-respawn", s.ref)
            assertNull(s.agentOutdated)
        },
        "rest-jobs-respawn" to { o -> assertEquals(listOf(JobRestart("sess-all", true, "Done all00001")), OutdatedJobs.results(o)) },
        "rest-update" to { o -> assertEquals(true, ServerUpdate.parse(o.child("upgrade"))?.auto) },
        "rest-debug" to { o ->
            val d = ServerDebug.parse(o.child("tracing"))!!
            assertTrue(d.on)
            assertTrue(d.until!! > 0)
        },
        "rest-debug-off" to { o -> assertEquals(ServerDebug(false, null), ServerDebug.parse(o.child("tracing"))) },
        "rest-claude" to { o -> assertEquals(ClaudeFacts(true, "2.1.314", agents = true, loginContinue = true, startMode = "default"), ClaudeFacts.read(o.child("claude"))) },
        "rest-claude-login-continue" to { o -> assertEquals(false, ClaudeFacts.read(o.child("claude"))?.loginContinue) },
        // What a v0.27.0 app's row is told, in words it shows: nothing's saved.
        "rest-claude-start-mode" to { o -> refusal(o, 400, "start_mode_moved") },
        "rest-codex-start-mode" to { o -> refusal(o, 400, "start_mode_moved") },
        // ── Sessions: starting one, its chat, its terminal ──
        // LiveHub.start: the session it applies and opens.
        "rest-sessions-start" to { o ->
            val s = Decode.chat(o.child("chat")!!)
            assertEquals(STARTED, s.ref)
            assertEquals("Tidy the README", s.heading)
            assertEquals(CWD, s.workFolder)
            assertEquals("launching", s.condition)
            assertEquals("sonnet", s.llm)
            assertEquals("high", s.effort)
            assertEquals("acceptEdits", s.askMode)
        },
        // A refusal: Api.errorOf's code and the daemon's words, which LiveHub.start shows as they are.
        "rest-sessions-bad-project" to { o -> refusal(o, 400, "workspace_missing") },
        // A folder Claude Code hasn't trusted: its question, which the new-session sheet and pane ask (FolderTrustAsked).
        "rest-sessions-untrusted" to { o ->
            val e = Caller.refusalOf(409, o.toString())
            val asked = FolderTrustAsked.of(e)!!
            assertEquals("/tmp/hn/untrusted-notes", asked.folder)
            // Claude Code 2.1.353's own warning on its trust question (the server sends the current words).
            assertEquals(listOf("Files here can run code without asking."), asked.words)
            assertTrue(e.sentence!!, e.sentence!!.contains("trust this folder"))
            // Yes sends the same start in that folder, trusting it first; HubCalls.start adds confirmRun.
            val yes = asked.yes(ChatOrder(null, "notes", "Fix it", null, null, "default"))
            assertEquals("/tmp/hn/untrusted-notes", yes.workspacePath)
            assertNull(yes.createWorkspace)
            assertEquals("/tmp/hn/untrusted-notes", yes.trustWorkspace)
        },
        // Yes without the confirm: the server's own refusal, shown as it is.
        "rest-sessions-trust-unconfirmed" to { o ->
            refusal(o, 403, "confirm_run")
            assertNull(FolderTrustAsked.of(Caller.refusalOf(403, o.toString())))
        },
        // Isolated sessions (stage 1: the server only; no client sends them yet). Their refusals read as any other,
        // in the daemon's words, and an isolated session reads as a session.
        "rest-sessions-isolated-off" to { o -> refusal(o, 403, "isolated_off") },
        "rest-sessions-isolated-unconfirmed" to { o -> refusal(o, 403, "confirm_isolated") },
        "rest-sessions-isolated-folder-refused" to { o ->
            refusal(o, 400, "isolated_folder_refused")
            assertTrue(Caller.refusalOf(400, o.toString()).sentence!!.startsWith("/home/me can’t go into an isolated session"))
        },
        "ws-session-isolated" to { o ->
            val s = Decode.chat(ws(o, "chat.changed").child("chat")!!)
            assertEquals("00000000-0000-4000-8000-000000000001", s.ref)
            assertEquals("Tidy the parser", s.heading)
        },
        "rest-projects" to { o ->
            val p = o.list("workspaces").eachChild(Decode::workspace)
            assertEquals(listOf("app", "app-parser-fix", "demo", "sketchpad"), p.map { it.name })
            assertEquals("/home/me/Projects/sketchpad", p.last().location)
            assertEquals(1, p.last().chatCount)
            assertEquals("/home/me/Projects", o.text("topFolder"))
        },
        "rest-project-new" to { o ->
            val p = Decode.workspace(o.child("workspace")!!)
            assertEquals("notebook", p.name)
            assertEquals("/home/me/Projects/notebook", p.location)
            assertEquals(0, p.chatCount)
        },
        // LiveHub.folders.
        "rest-folders" to { o ->
            val f = FolderPick.wire(o)
            assertEquals("/home/me/Projects", f.path)
            assertEquals("/home/me", f.parent)
            assertEquals("/home/me", f.home)
            assertEquals(listOf("app", "app-parser-fix", "demo", "notebook", "sketchpad"), f.folders.map { it.name })
            assertEquals("/home/me/Projects/app", f.folders.first().path)
            assertFalse(f.truncated)
            assertEquals(5, f.total)
        },
        // LiveHub.sendClientLog: where the server kept a client's debug log.
        "rest-client-log" to { o ->
            val l = ClientLogSaved.wire(o.child("journal"))!!
            assertEquals("/tmp/hn/support/client-logs/phone/2027-01-15T08-00-00-000Z-0a1b2c.log", l.path)
            assertEquals("2027-01-15T08-00-00-000Z-0a1b2c.log", l.name)
            assertEquals(39L, l.size)
            assertEquals(1800000000000L, l.at)
        },
        // LiveHub.sendClientLog: the rate limit's refusal, its words shown as they are.
        "rest-client-log-too-many" to { o ->
            val e = Caller.refusalOf(429, o.toString())
            assertEquals("too_many_logs", e.causeWord)
            assertEquals(Issue.HostFault, e.issue)
            assertTrue(e.sentence!!.isNotBlank())
        },
        // LiveHub.upload: the attachment the prompt then carries by its path.
        "rest-attachment" to { o ->
            val a = Decode.enclosure(o.child("upload")!!)!!
            assertEquals("/tmp/hn/support/attachments/0123456789ab/notes -draft-.txt", a.location)
            assertEquals("notes -draft-.txt", a.name)
            assertEquals("text/plain", a.mediaType)
            assertEquals(23L, a.byteCount)
        },
        // LiveHub.sendNow without hold: not held, not queued, the session it went to.
        "rest-prompt" to { o ->
            assertFalse(o.flag("held"))
            assertTrue(o.has("addedToUpcoming") && !o.flag("addedToUpcoming"))
            val s = Decode.chat(o.child("chat")!!)
            assertEquals("sess-prompt", s.ref)
            assertEquals("prm00001", s.agentJob)
            assertEquals(TtyLine("term-id", 0, 0), s.tty)
        },
        // The offline queue drops the files of a prompt whose files are gone (LiveHub's flush).
        "rest-prompt-attachment-gone" to { o -> refusal(o, 410, "upload_missing") },
        // LiveHub.editHeld and removeHeld apply the session.
        "rest-held-edit" to { o ->
            val s = Decode.chat(o.child("chat")!!)
            assertEquals(listOf("Also run the linter" to "client-held-1", "Then commit it, with a message" to "client-held-2"), s.held.map { it.content to it.sendRef })
        },
        "rest-held-remove" to { o -> assertEquals(listOf("Then commit it, with a message"), Decode.chat(o.child("chat")!!).held.map { it.content }) },
        // LiveHub.openWaitingEdit, saveWaitingEdit, removeWaitingMessage.
        "rest-held-editing" to { o -> assertEquals(listOf(false, true), Decode.chat(o.child("chat")!!).held.map { it.editing }) },
        "rest-queue-remove" to { o ->
            val s = Decode.chat(o.child("chat")!!)
            assertEquals(listOf("Run the tests too"), s.upcoming.map { it.content })
            assertTrue(s.queueEdit)
        },
        "rest-queue-edit" to { o ->
            val s = Decode.chat(o.child("chat")!!)
            assertEquals(emptyList<UpcomingRecord>(), s.upcoming)
            assertEquals(listOf(Triple(o.text("parkedRef"), "Run the tests too", true)), s.held.map { Triple(it.ref, it.content, it.editing) })
            assertEquals("Run the tests too", o.text("content"))
        },
        // ActionsTest: it says so in the chat, the daemon's notice.
        "rest-queue-gone" to { o -> refusal(o, 404, "no_queued") },
        "rest-approval-answer" to { o -> assertTrue(o.flag("success")) },
        // ErrorsTest.anApprovalAnsweredElsewhereSaysSoAndCountsAsDone: 409 `resolved`.
        "rest-approval-already" to { o -> refusal(o, 409, "settled_already") },
        // LiveHub.terminal: the ticket's path on the route in use.
        "rest-session-terminal" to { o ->
            assertEquals("term-id", o.text("ttyRef"))
            val t = TtyPass.forLane(o.getString("link"), HttpLane.far("http://10.0.2.2:47321"))
            assertEquals("ws://10.0.2.2:47321/api/ttys/term-id/live?pass=ticket", t.link)
            assertNull(t.http)
        },
        "rest-session-interrupt" to { o -> assertTrue(o.flag("success")) },
        // LiveHub.resume: the session that carries on (this one: not a fork).
        // LiveHub.deleteSession; `…/resume`, which a client can call (this app resumes by a prompt).
        "rest-session-remove" to { o -> assertEquals("over", Decode.chat(o.child("chat")!!).condition) },
        // A terminal Hypernova doesn't hold: removed, its terminal left open, and nothing more to say once it's in History.
        "rest-session-remove-elsewhere" to { o ->
            val s = Decode.chat(o.child("chat")!!)
            assertEquals("over", s.condition)
            assertFalse(s.removeLeavesOpen)
        },
        "rest-session-resume" to { o ->
            assertEquals("sess-history", Decode.chat(o.child("chat")!!).ref)
            assertFalse(o.flag("branchedOff"))
        },
        "rest-session-continue" to { o ->
            assertEquals("sess-back", Decode.chat(o.child("chat")!!).ref)
            assertFalse(o.flag("forked"))
        },
        // ChatRepo.usage and todos.
        "rest-session-usage" to { o ->
            val u = ChatCalls.readSpend(o.getJSONObject("spend"))
            assertNull(u.windowPercent)
            assertEquals(12L, u.promptUnits)
            assertEquals(88L, u.replyUnits)
            assertEquals(20_000L, u.cacheHits)
            assertEquals(20_100L, u.workerUnits)
            assertEquals(20_100L, u.units)
            assertEquals(0.0029, u.dollars!!, 1e-9)
            assertFalse(u.preciseCost)
        },
        "rest-session-todos" to { o ->
            assertEquals(
                listOf(
                    Task("1", "Trim the input", "Trimming the input", TaskStatus.Finished),
                    Task("2", "Run the tests", "Running the tests", TaskStatus.Ongoing),
                    Task("3", "Update the docs", "Updating the docs", TaskStatus.Awaiting),
                ),
                ChatCalls.readTasks(o),
            )
        },
        // ChatRepo.rewind: the new session, and the message for the prompt box.
        "rest-session-rewind" to { o ->
            val s = Decode.chat(o.child("chat")!!)
            assertEquals("Sketch the lexer", s.heading)
            assertNotEquals("c0ffee00-0000-4000-8000-0000000000aa", s.ref)
            assertEquals("Now make it faster", o.text("content"))
            assertEquals(0, o.list("documents")!!.length())
            // Null: the original went. A server older than this says nothing (ChatRepoTest).
            assertTrue(o.has("originalStays"))
            assertEquals(null, o.text("originalStays"))
        },
        // LiveHub.blocked, retryBlocked and dismissBlocked.
        "rest-blocked" to { o ->
            val b = BlockedWire.list(o)
            assertEquals(setOf("Bash", "WebFetch"), b.map { it.tool }.toSet())
            val bash = b.first { it.tool == "Bash" }
            assertEquals("git push origin main", bash.target)
            assertEquals(BlockedCall.AUTO_MODE, bash.reason)
            assertEquals("Pushes to the default branch", bash.why)
            assertEquals(T, bash.at)
            assertEquals("sess-blocked", bash.sessionId)
            assertNull(b.first { it.tool == "WebFetch" }.why)
        },
        "rest-blocked-retry" to { o ->
            assertEquals("sess-blocked", Decode.chat(o.child("chat")!!).ref)
            assertEquals(listOf("WebFetch"), BlockedWire.list(o).map { it.tool })
        },
        "rest-blocked-dismiss" to { o -> assertEquals(emptyList<BlockedCall>(), BlockedWire.list(o)) },
        // LiveHub.autoContinue and switchProvider apply the session.
        "rest-session-auto-continue" to { o ->
            val s = Decode.chat(o.child("chat")!!)
            assertEquals("openrouter-1", s.backendRef)
            val b = s.heldUp!!
            assertEquals(HoldUp.BACKEND, b.cause)
            assertNull(b.wakeTime)
            assertEquals(PickUp(PickUp.INACTIVE, T, claudeDoesIt = false, canAbort = false, canSchedule = true, because = "called_off"), b.pickUp)
        },
        "rest-session-provider" to { o ->
            val s = Decode.chat(o.child("chat")!!)
            assertEquals("anthropic", s.backendRef)
            assertNull(s.heldUp)
            assertFalse(o.flag("branchedOff"))
        },
        // LiveHub.commands: the "/" list (left out on the Mac: terminal-bound and removed ones).
        "rest-commands" to { o ->
            assertEquals(
                listOf(
                    Shortcut("review", "Review a pull request", "[pr-number]", emptyList(), false, false),
                    Shortcut("compact", "Clear the conversation history but keep a summary in context", "<optional custom summarization instructions>", emptyList(), true, false),
                    Shortcut("config", "Open the config panel", "", listOf("settings"), true, true),
                    // A skill from an MCP server names its server; so does a server's prompt, in either of Claude
                    // Code's forms, with the prompt's own name.
                    Shortcut("issue_tracker:triage", "Sorts the open issues by how urgent they are", "", emptyList(), false, false, connector = "issue tracker"),
                    Shortcut("mcp__issue_tracker__digest", "A summary of this week’s issues", "", emptyList(), false, false, connector = "issue tracker", connectorPrompt = "digest"),
                    Shortcut("notebook:outline (MCP)", "Outlines the open notebook", "", emptyList(), false, false, connector = "notebook", connectorPrompt = "outline"),
                ),
                Decode.shortcuts(o),
            )
        },
        // ── Settings: providers, the account, usage, the checklist (LiveHub's calls read these) ──
        // saveProvider: the provider, the check its new key or address got, whether the key stayed behind.
        "rest-provider-save" to { o ->
            val p = Decode.backend(o.child("backend")!!)
            assertEquals(BackendInfo("prov-gateway", "Gateway", "self_hosted", "https://gateway.example.com", secretStored = true, llms = BackendLlms(main = "gateway-large", haiku = "gateway-small"), shipped = false), p)
            assertEquals(BackendTrial("fine", "Key works. 2 models.", listOf("gateway-large", "gateway-small"), null, T), BackendDecode.trial(o.child("trial")))
            assertFalse(o.flag("keyLost"))
        },
        "rest-provider-save-balance" to { o ->
            val p = Decode.backend(o.child("backend")!!)
            assertEquals("openrouter", p.category)
            assertEquals(OPENROUTER_BALANCE, p.credit)
            val c = BackendDecode.trial(o.child("trial"))!!
            assertTrue(c.success)
            assertEquals("Key works. \$4.20 left.", c.content)
            assertNull(c.llms)
            assertEquals(OPENROUTER_BALANCE, c.credit)
        },
        // checkNewProvider reads `check`.
        "rest-provider-check" to { o -> assertEquals(BackendTrial("fine", "Key works. 2 models.", listOf("gateway-large", "gateway-small"), null, T), BackendDecode.trial(o.child("trial"))) },
        // checkProvider (a balance read now) reads `provider`.
        "rest-provider-balance" to { o ->
            val p = Decode.backend(o.child("backend")!!)
            assertEquals("prov-openrouter", p.ref)
            assertEquals(OPENROUTER_BALANCE, p.credit)
        },
        // Moved to another host without a new key: the key stayed behind (the editor says so).
        "rest-provider-edit" to { o ->
            val p = Decode.backend(o.child("backend")!!)
            assertEquals("https://other.example.com", p.endpoint)
            assertFalse(p.secretStored)
            assertTrue(o.flag("keyLost"))
        },
        "rest-providers" to { o ->
            val list = o.list("backends").eachChild(Decode::backend)
            assertEquals(listOf("anthropic", "prov-openrouter", "prov-gateway"), list.map { it.ref })
            assertTrue(list.first().shipped)
        },
        "rest-provider-delete" to { o -> assertTrue(o.flag("success")) },
        // A session's folder: what each server may say, never its args, env or whole URL.
        "rest-session-mcp" to { o ->
            assertEquals(
                SessionMcpReply(
                    AgentSettingsFile.OK,
                    listOf(
                        SessionMcpServer("db-tools", "local", "stdio", "uvx", null, null),
                        SessionMcpServer("docs", "project", "http", null, "docs.example.com", null),
                    ),
                    2,
                    0,
                    0,
                ),
                SessionMcpReply.wire(o),
            )
        },
        // The agents' settings: the fixed list and the summaries, each agent's own.
        "rest-agent-settings" to { o ->
            val r = AgentSettingsReply.wire(o)
            assertEquals(AgentSettingsFile.OK, r.claude.state)
            assertEquals(
                listOf(
                    ShownSetting("effortLevel", ShownSetting.SET, "high", null),
                    ShownSetting("permissions.defaultMode", ShownSetting.SET, "acceptEdits", null),
                    ShownSetting("showThinkingSummaries", ShownSetting.SET, null, true),
                    ShownSetting("autoDreamEnabled", ShownSetting.UNSET, null, null),
                    ShownSetting("includeCoAuthoredBy", ShownSetting.SET, null, false),
                    ShownSetting("autoUpdatesChannel", ShownSetting.UNRECOGNISED, null, null),
                    ShownSetting("inputNeededNotifEnabled", ShownSetting.UNSET, null, null),
                    ShownSetting("agentPushNotifEnabled", ShownSetting.UNSET, null, null),
                    ShownSetting("model", ShownSetting.UNSET, null, null),
                ),
                r.claude.values,
            )
            assertEquals(
                ClaudeSettingsSummary(2, 1, 0, listOf(PluginSetting("formatter", true), PluginSetting("linter", false)), listOf("home-assistant"), listOf("Stop", "PreToolUse"), 0, hiddenHooks = 0),
                r.claude.claude,
            )
            assertNull(r.claude.codex)
            // Beside the summary, each scope's names; an older app reads the summary's own list.
            assertEquals(
                ClaudeMcp(
                    AgentSettingsFile.OK,
                    listOf(
                        McpName("home-assistant", "user", null),
                        McpName("github", "user", null),
                        McpName("db-tools", "local", "app-parser-fix"),
                        McpName("docs", "project", "app-parser-fix"),
                    ),
                    0,
                    0,
                ),
                r.claude.mcp,
            )
            assertNull(r.codex.mcp)
            assertEquals(AgentSettingsFile.OK, r.codex.state)
            assertEquals(ShownSetting("model", ShownSetting.SET, "gpt-6.1-sol", null), r.codex.values[0])
            assertEquals(ShownSetting.UNRECOGNISED, r.codex.values.single { it.key == "approval_policy" }.state)
            assertEquals(CodexSettingsSummary(2, listOf("fetch"), 0), r.codex.codex)
            assertNull(r.codex.claude)
            // What can be changed: the hash to send back, the allowed values, and what would loosen.
            assertNotNull(r.claude.hash)
            assertNull(r.claude.undo)
            assertNull(r.claude.whyNot)
            val mode = r.claude.editable.single { it.key == "permissions.defaultMode" }
            assertEquals(listOf("plan", "default", "dontAsk", "acceptEdits", "auto"), mode.choices.map { it.text })
            assertEquals(listOf("auto"), mode.choices.filter { it.loosens }.map { it.text })
            assertEquals(listOf(true, false), r.claude.editable.single { it.key == "showThinkingSummaries" }.choices.map { it.on })
            assertEquals(listOf("latest", "stable"), r.claude.editable.single { it.key == "autoUpdatesChannel" }.choices.map { it.text })
            // Its default model: Claude Code's own list by its names, and first, null to take it out.
            val model = r.claude.editable.single { it.key == "model" }
            assertTrue(model.choices.first().clears)
            assertEquals(listOf(null, "sonnet", "sonnet[1m]"), model.choices.map { it.text })
            assertEquals(listOf(null, "Sonnet", "Sonnet (1M context)"), model.choices.map { it.label })
            assertTrue(model.choices.none { it.loosens })
            // Nothing view-only is offered, and approvals as a table can't be edited in place.
            assertEquals(listOf("model", "permissions.defaultMode", "showThinkingSummaries", "autoUpdatesChannel"), r.claude.editable.map { it.key })
            assertEquals(listOf("model_reasoning_effort", "sandbox_mode", "web_search"), r.codex.editable.map { it.key })
            // Effort per model, beside the fixed list: a row per model, and null to take one out.
            val effort = r.claude.effort!!
            assertEquals(ShownSetting.SET, effort.rows.single { it.model == "claude-opus-5-5" }.shown.state)
            assertEquals("low", effort.rows.single { it.model == "claude-opus-5-5" }.shown.text)
            assertEquals(ShownSetting.UNSET, effort.rows.single { it.model == "claude-sonnet-5-5" }.shown.state)
            assertEquals(listOf("low", "medium", "high", "xhigh", null), effort.choices.map { it.text })
            assertTrue(effort.choices.last().clears)
            assertNull(r.codex.effort)
        },
        "rest-mcp-list" to { o ->
            val l = McpList.wire(o)
            assertEquals("claude", l.agent)
            assertEquals(AgentSettingsFile.OK, l.state)
            assertEquals("stdio", l.servers.single { it.name == "github" }.transport)
            assertEquals(Mcp.USER, l.servers.single { it.name == "github" }.scope)
            assertEquals(Mcp.LOCAL, l.servers.single { it.name == "db-tools" }.scope)
            val docs = l.servers.single { it.name == "docs" }
            assertEquals(Mcp.PROJECT, docs.scope)
            assertEquals("http", docs.transport)
            assertEquals("docs.example.com", docs.summary)
            assertEquals("awaiting", docs.approval)
            assertNotNull(docs.folder)
            assertEquals(Mcp.HOME, l.folders.first().id)
            assertTrue(l.folders.any { it.id == docs.folder })
        },
        "rest-mcp-status" to { o ->
            val r = McpLiveReply.wire(o)
            assertEquals(Mcp.HOME, r.folder)
            val gh = r.servers.single { it.name == "github" }
            assertEquals(Mcp.CONNECTED, gh.status)
            assertEquals(Mcp.USER, gh.source)
            assertEquals("github-mcp", gh.serverName)
            assertEquals("2.1.0", gh.version)
            assertEquals(listOf("create_issue", "list_issues"), gh.tools.map { it.name })
            assertTrue(gh.tools[0].destructive)
            assertTrue(gh.tools[1].readOnly)
            assertTrue(gh.tools[1].openWorld)
            assertNull(gh.setup)
            val p = r.servers.single { it.source == Mcp.PLUGIN }
            assertEquals(Mcp.NEEDS_AUTH, p.status)
            assertEquals("https://mcp.example.com/mcp?key=•••", p.setup?.url)
        },
        "rest-mcp-server" to { o ->
            val s = McpServer.wire(o)
            assertEquals("docs", s.name)
            assertEquals(Mcp.PROJECT, s.scope)
            assertEquals("http", s.setup.transport)
            assertEquals("https://•••@docs.example.com/mcp?key=•••", s.setup.url)
            assertEquals(listOf("Authorization"), s.setup.headerNames)
            assertEquals("awaiting", s.approval)
            assertNotNull(s.hash)
            assertTrue(s.editable)
            assertTrue(s.where!!.endsWith(".mcp.json"))
        },
        "rest-mcp-tools" to { o ->
            val f = McpFacts.wire(o)
            assertNull(f.whyNot)
            val echo = f.tools.single { it.name == "echo" }
            assertEquals("Echo", echo.title)
            assertEquals(true, echo.readOnly)
            assertEquals(false, echo.openWorld)
            assertNull(echo.destructive)
            assertTrue(echo.description!!.contains("key=•••"))
            assertEquals(listOf("text", "times", "mode"), echo.params.map { it.name })
            assertEquals(listOf(true, false, false), echo.params.map { it.required })
            assertEquals("1", echo.params[1].default)
            assertEquals(listOf("plain", "loud"), echo.params[2].choices)
            assertNotNull(echo.schema)
            assertEquals(true, f.tools.single { it.name == "wipe" }.idempotent)
            assertEquals("hello", f.prompts.single().name)
            assertEquals(listOf("who"), f.prompts.single().args)
            assertEquals("tiny://notes", f.resources.single().uri)
            assertEquals("A tiny server.", f.instructions)
        },
        "rest-mcp-added" to { o -> assertTrue(o.flag("success")); assertNotNull(o.text("digest")) },
        "rest-mcp-refused-run" to { o -> assertEquals("confirm_run", Caller.refusalOf(403, o.toString()).causeWord) },
        "rest-mcp-file-changed" to { o -> assertEquals(AgentSettingRefused.FILE_CHANGED, Caller.refusalOf(409, o.toString()).causeWord) },
        "rest-mcp-toggled" to { o -> assertTrue(o.flag("success")); assertFalse(o.flag("isOn")) },
        // One session's own connections (docs/PROTOCOL.md, "A session's MCP connections").
        "rest-session-mcp-live" to { o ->
            val r = SessionMcpLive.wire(o)
            assertEquals(SessionMcp.TERMINAL, r.kind)
            assertTrue(r.live)
            val many = r.servers.single { it.name == "many" }
            assertEquals(Mcp.CONNECTED, many.status)
            assertEquals(30, many.toolCount)
            assertEquals("local", many.source)
            assertEquals(listOf(SessionMcp.RECONNECT, SessionMcp.DISABLE), many.actions)
            assertEquals(Mcp.FAILED, r.servers.single { it.name == "broken" }.status)
            assertEquals(null, r.servers.single { it.name == "broken" }.toolCount)
            // A page without Claude Code's "Server message" row: none, as before.
            assertTrue(r.servers.all { it.serverMessage == null })
        },
        // Claude Code 2.1.329: a remote server that refused the connection, and what it said, whole and masked.
        "rest-session-mcp-message" to { o ->
            val r = SessionMcpLive.wire(o)
            val gate = r.servers.single { it.name == "gate403" }
            assertEquals(Mcp.NEEDS_AUTH, gate.status)
            assertTrue(gate.signIn)
            assertTrue(gate.serverMessage!!.startsWith("This server only accepts connections from approved clients."))
            assertTrue(gate.serverMessage!!.endsWith("--token •••"))
            assertFalse(gate.serverMessage!!.contains("RECsecretValue"))
            assertEquals(null, r.servers.single { it.name == "gate" }.serverMessage)
        },
        "rest-session-mcp-acted" to { o ->
            val a = SessionMcpActed.wire(o)
            assertEquals(SessionMcp.DONE, a.outcome)
            assertEquals(SessionMcp.RECONNECT, a.action)
            assertEquals("Successfully reconnected to many", a.said)
            assertEquals(Mcp.CONNECTED, a.server?.status)
            assertTrue(a.reply.servers.isNotEmpty())
        },
        "rest-session-mcp-failed" to { o ->
            val a = SessionMcpActed.wire(o)
            assertEquals(SessionMcp.FAILED, a.outcome)
            assertEquals(Mcp.FAILED, a.server?.status)
        },
        "rest-session-mcp-tools" to { o ->
            val tools = o.list("functions").eachChild(SessionMcp::tool)
            assertEquals("tool_00", tools.first().name)
            assertTrue(tools.first().readOnly)
            assertTrue(tools[1].destructive)
        },
        "rest-session-mcp-unread" to { o ->
            val r = SessionMcpLive.wire(o)
            assertEquals("unsent_text", r.unreadCode)
            assertTrue(r.unreadWords!!.contains("unsent text"))
            assertTrue(r.servers.isEmpty())
        },
        "rest-session-mcp-refused" to { o -> assertEquals("dialog_open", Caller.refusalOf(409, o.toString()).causeWord) },
        "rest-session-mcp-watched" to { o ->
            val r = SessionMcpLive.wire(o)
            assertEquals(SessionMcp.WATCHED, r.kind)
            assertEquals(false, r.live)
            assertTrue(r.servers.all { it.actions.isEmpty() })
            assertEquals(listOf("create_issue", "list_issues"), r.servers.single { it.name == "github" }.tools.map { it.name })
        },
        "rest-session-mcp-not-here" to { o -> assertEquals("not_here", Caller.refusalOf(409, o.toString()).causeWord) },
        "rest-mcp-reconnected" to { o -> assertEquals(Mcp.CONNECTED, o.child("connector")?.let(McpLiveReply::one)?.status) },
        "rest-mcp-not-trusted" to { o -> assertEquals("not_trusted", Caller.refusalOf(409, o.toString()).causeWord) },
        "rest-mcp-list-undo" to { o ->
            val u = McpList.wire(o).undo!!
            assertEquals("reword", u.op)
            assertTrue(u.needsCheck)
            assertTrue(u.command!!.contains("•••"))
        },
        "rest-mcp-undone" to { o -> assertTrue(o.flag("success")) },
        "rest-mcp-codex-list" to { o ->
            val l = McpList.wire(o)
            assertEquals(AgentSettingsReply.CODEX, l.agent)
            assertEquals(listOf(Mcp.USER), l.scopes)
            assertEquals(listOf("fetch", "web"), l.servers.map { it.name })
            assertEquals(listOf(Mcp.HOME), l.folders.map { it.id })
        },
        "rest-mcp-codex-server" to { o ->
            val s = McpServer.wire(o)
            assertEquals("~/.codex/config.toml", s.where)
            assertEquals(listOf("API_KEY", "INHERITED"), s.setup.envNames)
            assertEquals(false, s.enabled)
            assertEquals(listOf("--token", "•••"), s.setup.args)
            assertEquals(listOf("wipe"), s.setup.toolsOff)
            assertEquals(20, s.setup.startupTimeout)
            assertEquals("unsupported", s.authStatus)
        },
        "rest-mcp-codex-web" to { o ->
            val s = McpServer.wire(o)
            assertEquals(Mcp.HTTP, s.setup.transport)
            assertEquals("MY_TOKEN", s.setup.bearerEnv)
            assertEquals(listOf("X-Key"), s.setup.headerNames)
        },
        "rest-mcp-codex-status" to { o ->
            val r = McpLiveReply.wire(o)
            assertEquals(Mcp.DISABLED, r.servers.single { it.name == "fetch" }.status)
            val web = r.servers.single { it.name == "web" }
            assertEquals(Mcp.CONNECTED, web.status)
            assertEquals(listOf("lookup"), web.tools.map { it.name })
            assertEquals(Mcp.PLUGIN, r.servers.single { it.name == "bundled" }.source)
        },
        "rest-mcp-codex-tools" to { o ->
            val f = McpFacts.wire(o)
            assertEquals("Looks it up.", f.tools.single().description)
            assertEquals(listOf("q"), f.tools.single().params.map { it.name })
        },
        "rest-plugins" to { o ->
            val r = PluginsReply.wire(o)
            val (p, own) = r.plugins
            assertEquals(2, r.plugins.size)
            assertEquals("hello@testmp", p.id)
            assertEquals("hello", p.name)
            assertEquals("testmp", p.marketplace)
            assertEquals(Mcp.USER, p.scope)
            assertTrue(p.enabled)
            assertTrue(p.hasConfig)
            assertEquals(listOf("hellomcp"), p.mcpServers)
            assertFalse(p.shipped)
            // Claude Code's own (2.1.332 on): marked shipped, read-only in the apps.
            assertEquals("cc-plugin-privacy@builtin", own.id)
            assertEquals("builtin", own.marketplace)
            assertTrue(own.shipped)
            assertFalse(own.enabled)
            assertEquals(Marketplace("testmp", "github", "acme/plugins"), r.marketplaces.single())
            assertEquals(listOf("user", "project", "local"), r.scopes)
            assertEquals(Mcp.HOME, r.folders.first().id)
        },
        "rest-plugins-codex" to { o ->
            val r = PluginsReply.wire(o)
            assertEquals(listOf(Mcp.USER), r.scopes)
            assertEquals("local · /srv/mp/hello", r.plugins.single().source)
            assertEquals("/srv/mp", r.marketplaces.single().where)
        },
        "rest-plugins-available" to { o ->
            val r = AvailableReply.wire(o)
            assertEquals(1, r.total)
            assertEquals("./plugins/hello", r.plugins.single().source)
            assertEquals("A test plugin", r.plugins.single().description)
        },
        "rest-plugin-detail" to { o ->
            val d = PluginDetail.wire(o)
            assertEquals(listOf("greet", "hi"), d.skills)
            assertEquals(listOf("helper"), d.agents)
            assertEquals(listOf("SessionStart"), d.hooks)
            assertEquals(listOf("hellomcp"), d.mcpServers)
            assertEquals(17, d.alwaysOnTokens)
            assertEquals("A test plugin", d.description)
            val secret = d.options.single { it.key == "api_token" }
            assertTrue(secret.sensitive)
            assertTrue(secret.set)
            assertNull(secret.value)
            assertEquals("eu", d.options.single { it.key == "region" }.value)
        },
        "rest-follow-default" to { o -> assertTrue(followWire(o)) },
        "rest-agent-version" to { o ->
            val v = AgentVersion.wire(o)
            assertTrue(v.installed)
            assertEquals("2.1.316", v.version)
            assertEquals(null, v.latest)
            assertFalse(v.canUpdate)
            assertEquals(null, v.job)
        },
        "rest-agent-version-checked" to { o ->
            val v = AgentVersion.wire(o)
            assertEquals("the native installer", v.words)
            assertEquals("2.1.320", v.latest)
            assertTrue(v.newer && v.canUpdate)
            assertEquals(true, v.autoUpdates)
            assertTrue(v.effect!!, v.effect!!.contains("keeps its jobs"))
        },
        "rest-agent-version-updated" to { o ->
            val v = AgentVersion.wire(o)
            assertEquals("2.1.320", v.version)
            assertFalse(v.canUpdate)
            val job = v.job!!
            assertEquals(AgentUpdateJob.UPDATED, job.state)
            assertEquals("2.1.316", job.from)
            assertEquals("2.1.320", job.to)
            assertTrue(job.message!!, job.message!!.contains("now 2.1.320"))
            assertEquals("Installing update...", job.output.first())
        },
        "rest-agent-version-not-installed" to { o ->
            val v = AgentVersion.wire(o)
            assertFalse(v.installed)
            assertEquals(null, v.version)
            assertFalse(v.canUpdate)
        },
        "rest-agent-status" to { o ->
            val s = ClaudeStatus.wire(o)
            assertTrue(s.installed && s.read)
            assertEquals(null, s.error)
            assertEquals("2.1.327", s.version)
            assertEquals(StatusSignIn("auth_token", "Auth token", "ANTHROPIC_AUTH_TOKEN"), s.signIn)
            assertEquals(listOf("User settings", "Command line arguments"), s.settingSources)
            assertTrue(s.problemsShown && s.hasProblems)
            assertEquals(9, s.problems.size)
            val agent = s.problems.single { it.file?.endsWith("/agents/no-description.md") == true }
            assertTrue(agent.message, agent.message.startsWith("not loaded: "))
            assertEquals("/broken-command", s.problems.single { it.message.contains("did not parse as YAML") }.subject)
            assertTrue(s.problems.any { it.file?.endsWith("/keybindings.json") == true })
            assertTrue(s.rows.any { it.first == "Auto mode server" })
            assertFalse(s.rows.any { it.first == "Session ID" || it.first == "cwd" })
        },
        "rest-agent-status-none" to { o ->
            val s = ClaudeStatus.wire(o)
            assertTrue(s.problemsShown)
            assertFalse(s.hasProblems)
        },
        "rest-agent-status-older" to { o ->
            val s = ClaudeStatus.wire(o)
            assertEquals("2.1.326", s.version)
            assertFalse(s.problemsShown)
            assertEquals(emptyList<StatusProblem>(), s.problems)
        },
        "rest-agent-status-failed" to { o ->
            val s = ClaudeStatus.wire(o)
            assertEquals("Claude Code didn’t open its prompt in time.", s.error)
            assertEquals("2.1.326", s.version)
            assertTrue(s.read)
        },
        "rest-agent-status-refused" to { o -> assertEquals("unknown_engine", Caller.refusalOf(400, o.toString()).causeWord) },
        "rest-agent-version-refused" to { o -> assertEquals("confirm_run", Caller.refusalOf(403, o.toString()).causeWord) },
        "rest-agent-version-check-first" to { o -> assertEquals("check_first", Caller.refusalOf(409, o.toString()).causeWord) },
        "rest-plugin-install-refused" to { o -> assertEquals("confirm_run", Caller.refusalOf(403, o.toString()).causeWord) },
        "rest-plugin-update-refused" to { o -> assertEquals("confirm_run", Caller.refusalOf(403, o.toString()).causeWord) },
        "rest-codex-too-old" to { o ->
            val e = Caller.refusalOf(409, o.toString())
            assertEquals("codex_outdated", e.causeWord)
            assertTrue(e.message!!, e.message!!.contains("0.39.0") && e.message!!.contains("0.163.0"))
        },
        "rest-plugin-installed" to { o ->
            val c = PluginChange.wire(o)
            assertTrue(c.ok)
            assertNull(c.acceptCommand)
            assertTrue(c.message!!.contains("installed"))
        },
        "rest-skills" to { o ->
            val r = SkillsReply.wire(o)
            assertEquals(listOf(SkillsReply.ON, SkillsReply.NAME_ONLY, SkillsReply.USER_ONLY, SkillsReply.OFF), r.states)
            val mine = r.skills.single { it.name == "mine" }
            assertEquals("One of mine.", mine.description)
            assertEquals("user", mine.source)
            assertEquals(5, mine.tokens)
            assertNull(mine.lockedBy)
            assertEquals(SkillsReply.OFF, r.skills.single { it.name == "own" }.state)
            assertEquals("plugin", r.skills.single { it.name == "hello:greet" }.lockedBy)
        },
        "rest-skills-codex" to { o ->
            val r = SkillsReply.wire(o)
            assertEquals(listOf(SkillsReply.ON, SkillsReply.OFF), r.states)
            assertEquals("Image Gen", r.skills.single().displayName)
            assertEquals("built-in", r.skills.single().source)
        },
        "rest-skill-set" to { o -> assertTrue(o.flag("success")); assertEquals(SkillsReply.NAME_ONLY, o.text("condition")) },
        "rest-skill-refused" to { o -> assertEquals("bad_state", Caller.refusalOf(400, o.toString()).causeWord) },
        "rest-env" to { o ->
            val r = EnvReply.wire(o)
            assertEquals(Mcp.HOME, r.folder)
            val file = r.files.single { it.scope == Mcp.USER }
            assertEquals("~/.claude/settings.json", file.where)
            assertEquals(EnvFile.OK, file.state)
            assertNotNull(file.hash)
            val secret = r.vars.single { it.name == "SECRET" }
            assertTrue(secret.masked)
            assertNull(secret.value)
            assertNull(secret.flag)
            assertEquals(true, r.vars.single { it.name == "DISABLE_TELEMETRY" }.flag)
            assertEquals("30000", r.vars.single { it.name == "BASH_MAX_OUTPUT_LENGTH" }.value)
            assertTrue(r.vars.single { it.name == "PATH" }.guarded)
            assertTrue(r.vars.all { it.effective })
            assertNull(r.undo)
        },
        "rest-env-codex" to { o ->
            val r = EnvReply.wire(o)
            assertEquals("~/.codex/config.toml", r.files.single().where)
            assertEquals("sha256:abc", r.files.single().hash)
            assertEquals(true, r.vars.single { it.name == "HN_FLAG" }.flag)
            assertTrue(r.vars.single { it.name == "API_KEY" }.masked)
        },
        "rest-env-set" to { o -> assertEquals("DISABLE_TELEMETRY", o.text("handle")); assertEquals("0", o.text("setTo")); assertFalse(o.flag("isToggle")) },
        "rest-env-stale" to { o -> assertEquals(AgentSettingRefused.FILE_CHANGED, Caller.refusalOf(409, o.toString()).causeWord) },
        "rest-env-confirm" to { o ->
            val e = Caller.refusalOf(403, o.toString())
            assertEquals(EnvReply.CONFIRM_RUN, e.causeWord)
            assertTrue(e.sentence!!.contains("LD_PRELOAD: (not set) → /tmp/x.so"))
        },
        "rest-env-refused" to { o -> assertEquals("env_refused", Caller.refusalOf(403, o.toString()).causeWord) },
        "rest-env-undo-offer" to { o ->
            val u = EnvReply.undo(o)!!
            assertEquals("DISABLE_TELEMETRY", u.name)
            assertFalse(u.needsCheck)
            assertEquals("DISABLE_TELEMETRY: 0 → 1", u.change)
        },
        "rest-env-undone" to { o -> assertTrue(o.flag("success")) },
        "rest-rules" to { o ->
            val r = AgentRulesReply.wire(o)
            assertTrue(r.supported)
            assertEquals("file-hash", r.hash)
            assertEquals("~/.claude/settings.json", r.where)
            assertTrue(r.editable)
            assertNull(r.undo)
            val allow = r.list(AgentRulesReply.ALLOW).rules!!
            assertEquals(5, allow.size)
            assertEquals("Bash(npm run test:*)", allow[0].text)
            assertNotNull(allow[1].broad)
            assertTrue(allow[2].masked)
            assertTrue(allow[2].text.contains("<hidden on the server 1>"))
            assertEquals(AgentRulesReply.ASK, allow[3].overriddenBy)
            assertEquals("Read", allow[3].overrides)
            assertNotNull(allow[4].problem)
            assertEquals(1, r.list(AgentRulesReply.DENY).rules!!.size)
        },
        "rest-rules-codex" to { o ->
            val r = AgentRulesReply.wire(o)
            assertFalse(r.supported)
            assertEquals(0, r.rulesFiles)
            assertFalse(r.editable)
        },
        "rest-rules-confirm" to { o ->
            val e = Caller.refusalOf(403, o.toString())
            assertEquals(AgentRulesReply.CONFIRM_NEEDED, e.causeWord)
            assertTrue(e.sentence!!.contains("Bypass"))
        },
        "rest-rules-bad" to { o ->
            val e = Caller.refusalOf(400, o.toString())
            assertEquals(AgentRulesReply.BAD_RULE, e.causeWord)
            assertTrue(e.sentence!!.isNotBlank())
        },
        "rest-rules-stale" to { o -> assertEquals(AgentSettingRefused.FILE_CHANGED, Caller.refusalOf(409, o.toString()).causeWord) },
        "rest-rules-placeholder" to { o -> assertEquals("placeholder_unknown", Caller.refusalOf(400, o.toString()).causeWord) },
        "rest-rules-changed" to { o ->
            val c = RuleChanged.wire(o)
            assertTrue(c.changed)
            assertEquals("file-hash", c.hash)
            assertFalse(c.loosened)
        },
        "rest-rules-undo-offer" to { o ->
            assertTrue(o.flag("needsConfirm"))
            assertTrue(o.text("edit")!!.contains("goes on Allow"))
        },
        "rest-rules-undo-confirm" to { o -> assertEquals(AgentRulesReply.CONFIRM_NEEDED, Caller.refusalOf(403, o.toString()).causeWord) },
        "rest-rules-undone" to { o ->
            assertTrue(o.flag("success"))
            assertEquals("permissions.rules", o.text("field"))
        },
        "rest-raw" to { o ->
            val r = RawFile.wire(o)
            assertEquals(Mcp.USER, r.scope)
            assertEquals(RawFile.OK, r.state)
            assertEquals("<hidden on the server>", r.placeholder)
            assertTrue(r.text!!.contains("<hidden on the server>"))
            assertNotNull(r.hash)
            assertTrue(r.hidden >= 1)
            assertEquals(Mcp.HOME, r.folder)
            assertEquals(Mcp.HOME, r.folders.first().id)
            assertNull(r.undo)
            assertTrue(JsonFold.parse(r.text!!) is JsonFold.Parsed.Ok)
        },
        "rest-raw-saved" to { o ->
            val s = RawSaved.wire(o)
            assertTrue(s.changed)
            assertEquals("file-hash", s.hash)
        },
        "rest-raw-bad-json" to { o ->
            val e = Caller.refusalOf(400, o.toString())
            assertEquals("unparsable_text", e.causeWord)
            assertTrue(e.sentence!!.startsWith("Line 2, column"))
        },
        "rest-raw-refused" to { o ->
            val e = Caller.refusalOf(403, o.toString())
            assertEquals("raw_refused", e.causeWord)
            assertTrue(e.sentence!!.contains("permissions.defaultMode"))
        },
        "rest-raw-confirm" to { o ->
            val e = Caller.refusalOf(403, o.toString())
            assertEquals(EnvReply.CONFIRM_RUN, e.causeWord)
            assertTrue(e.sentence!!.contains("statusLine"))
        },
        "rest-raw-stale" to { o -> assertEquals(AgentSettingRefused.FILE_CHANGED, Caller.refusalOf(409, o.toString()).causeWord) },
        "rest-raw-undone" to { o -> assertTrue(o.flag("success")) },
        "rest-mcp-not-saved" to { o ->
            val e = Caller.refusalOf(502, o.toString())
            assertEquals("not_saved", e.causeWord)
            assertTrue(e.sentence!!.contains("still off"))
        },
        "rest-mcp-no-server" to { o -> assertEquals("no_server", Caller.refusalOf(404, o.toString()).causeWord) },
        "rest-settings-form" to { o ->
            val r = SettingsFormReply.wire(o)
            assertEquals("claude", r.agent)
            assertEquals("file-hash", r.hash)
            assertTrue(r.canChange)
            val rows = r.rows.associateBy { it.key }
            fun row(key: String) = rows[key] ?: error("no row for $key")
            assertEquals(FormRow.SWITCH, row("verbose").control)
            assertEquals(true, row("verbose").on)
            assertEquals(FormRow.NUMBER, row("cleanupPeriodDays").control)
            assertEquals("30", row("cleanupPeriodDays").number)
            assertEquals(1.0, row("cleanupPeriodDays").rules.min)
            assertEquals(FormRow.LIST, row("availableModels").control)
            assertEquals(listOf("opus"), row("availableModels").items)
            assertEquals(FormRow.JSON, row("attribution").control)
            assertTrue(row("attribution").json!!.contains("\"commit\""))
            assertEquals(FormRow.PICK, row("theme").control)
            assertEquals("dark", row("theme").string)
            assertEquals(r.placeholder, row("apiKeyHelper").string)
            assertEquals("executes", row("apiKeyHelper").asks)
            assertEquals(1, row("apiKeyHelper").hidden)
            assertEquals("variables", row("env").screen)
            assertEquals(FormRow.LINK, row("env").control)
            assertEquals("policy_lists", row("permissions.allow").screen)
            assertEquals("org_policy", row("allowManagedHooksOnly").readOnly)
            assertTrue(row("laterKey").notInSchema)
            assertEquals("unclear", row("laterKey").asks)
            assertEquals("bypassPermissions", row("permissions.defaultMode").string)
            assertFalse(row("permissions.defaultMode").choices.any { it.text == "bypassPermissions" })
            assertEquals("new_chats", row("permissions.defaultMode").applies)
            assertFalse(row("editorMode").isSet)
            assertEquals("normal", row("editorMode").defaultWords)
        },
        "rest-settings-form-saved" to { o ->
            val s = FormSaved.wire(o)
            assertTrue(s.changed)
            assertEquals("file-hash", s.hash)
        },
        "rest-settings-form-undone" to { o -> assertTrue(o.flag("success")) },
        "rest-settings-form-confirm" to { o ->
            val e = Caller.refusalOf(403, o.toString())
            assertEquals(SettingsFormLogic.CONFIRM_NEEDED, e.causeWord)
            assertTrue(e.sentence!!.startsWith("hooks"))
        },
        "rest-settings-form-refused" to { o -> assertEquals("value_not_allowed", Caller.refusalOf(403, o.toString()).causeWord) },
        "rest-settings-form-managed" to { o -> assertEquals("managed_only", Caller.refusalOf(403, o.toString()).causeWord) },
        "rest-settings-form-bad-value" to { o -> assertEquals("setting_wrong", Caller.refusalOf(400, o.toString()).causeWord) },
        "rest-agent-settings-put" to { o ->
            val c = SettingChange.wire(o)
            assertTrue(c.changed)
            assertFalse(c.loosened)
            assertNotNull(c.hash)
        },
        "rest-agent-settings-undo" to { o -> assertTrue(o.flag("success")) },
        "rest-agent-settings-refused-key" to { o -> assertEquals("key_not_editable", Caller.refusalOf(403, o.toString()).causeWord) },
        "rest-agent-settings-refused-value" to { o -> assertEquals("value_not_allowed", Caller.refusalOf(403, o.toString()).causeWord) },
        "rest-agent-settings-file-changed" to { o ->
            val e = Caller.refusalOf(409, o.toString())
            assertEquals(Issue.HostFault, e.issue)
            assertEquals(AgentSettingRefused.FILE_CHANGED, e.causeWord)
            assertTrue(e.sentence!!.contains("changed on the server"))
        },
        "rest-agent-settings-undo-nothing" to { o -> assertEquals("nothing_to_undo", Caller.refusalOf(409, o.toString()).causeWord) },
        "ws-agent-settings" to { o -> assertEquals("claude", ws(o, "preferences.changed").text("engine"))
        },
        // A refusal the editor puts under the address (saveProvider's ProviderRefused keeps the code).
        "rest-provider-refused" to { o ->
            val e = Caller.refusalOf(400, o.toString())
            assertEquals(Issue.HostFault, e.issue)
            assertEquals("address_not_safe", e.causeWord)
            assertEquals("The key would travel unencrypted. Use the https:// address.", e.sentence)
            assertEquals(com.prudnikweb.hypernova.data.providers.EditorPart.Address, com.prudnikweb.hypernova.data.providers.editorPartFor(e.causeWord))
        },
        // checkAccount and signIn apply the account an answer carries.
        "rest-account-check" to { o ->
            val a = Decode.identity(o.child("identity")!!)
            assertEquals(Identity.SIGNED_OUT, a.condition)
            assertEquals("signed_out", a.cause)
            assertEquals(T, a.verifiedTime)
            assertNull(a.signinFlow)
            assertNull("signed out: none", a.loginExpiresAt)
            assertTrue(a.shutOut)
        },
        "rest-account-login" to { o -> assertEquals(Identity.Signin("launching", null, false, null), Decode.identity(o.child("identity")!!).signinFlow) },
        // The sign-in page to open, as the socket brings it.
        "ws-account-sign-in" to { o ->
            val l = Decode.identity(ws(o, "identity.changed").child("identity")!!).signinFlow!!
            assertEquals("code_awaited", l.condition)
            assertFalse(l.onComputer)
            assertTrue(l.link!!.startsWith("https://claude.ai/oauth/authorize?"))
            assertNull(l.trouble)
        },
        "rest-account-login-cancel" to { o -> assertTrue(o.flag("success")) },
        "rest-account-login-code" to { o -> assertTrue(o.flag("success")) },
        "rest-account-login-code-refused" to { o ->
            val e = Caller.refusalOf(409, o.toString())
            assertEquals("signin_missing", e.causeWord)
            assertEquals("No sign-in is running. Start it again.", e.sentence)
        },
        // GET /v1/usage is the usage itself; the refresh's answer carries it (the phone leaves it to the socket).
        "rest-usage" to { o -> staleUsage(Decode.allowance(o)!!) },
        "rest-usage-refresh" to { o -> staleUsage(Decode.allowance(o.child("allowance"))!!) },
        // checklist(): the page's address, rebased onto the route in use.
        "rest-qa" to { o -> assertEquals("http://127.0.0.1:47321/qa?k=qa-key", o.text("url")) },
        // Pairing.pair reads these three.
        "rest-pair" to { o ->
            assertEquals("device-token", o.text("secret"))
            assertEquals("device-id", o.text("phoneRef"))
            assertEquals("server", o.child("computer")?.text("handle"))
            assertEquals("mac-id", o.child("computer")?.text("ref"))
        },
        // ── Connecting, the device certificate, forgetting this phone ──
        // The router's probe goes by the status alone; the body says it's Hypernova.
        "rest-health" to { o ->
            assertTrue(o.flag("success"))
            assertEquals(WireCheck.VERSION, o.wholeNumber("wireVersion"))
            assertEquals("server", o.text("handle"))
            assertEquals(4200, o.child("latestApk")!!.wholeNumber("build"))
        },
        // LiveHub answers it with {"topic":"beat.returned"} and reads nothing else.
        "ws-ping" to { o -> assertEquals(listOf("topic"), ws(o, "beat.sent").keys().asSequence().toList()) },
        // DeviceCertStore.request reads these three (the daemon's DER is normalised away here: its parsing is MutualTlsTest's).
        "rest-device-cert" to { o ->
            assertTrue(o.text("certificate")!!.isNotBlank())
            assertTrue(o.text("authority")!!.isNotBlank())
            assertEquals(64, o.text("certHash")!!.length)
        },
        // LiveHub.forget only needs the 200.
        "rest-devices-me" to { o -> assertTrue(o.flag("success")) },
        // The old Mac app's list of phones changed: nothing on the phone reads it (LiveHub's dispatch ignores the type).
        "ws-devices" to { o -> assertEquals(listOf("topic"), ws(o, "phones.changed").keys().asSequence().toList()) },
        // ── Mac-only features ──
        "ws-battery" to { o ->
            assertEquals(Power(84, plugged = false, onMains = false, runtimeLeft = 312), Decode.power(ws(o, "power.changed").child("power")))
        },
        // A Linux server's refusal: Api.errorOf keeps the sentence the phone shows, and the feature.
        "rest-session-open-unavailable" to { o ->
            val e = Caller.refusalOf(501, o.toString())
            assertEquals(Issue.HostFault, e.issue)
            assertEquals("feature_missing", e.causeWord)
            assertTrue(e.sentence!!.isNotBlank())
            assertEquals(Computer.FEATURE_RAISE_WINDOW, e.trouble?.text("capability"))
        },
    ) + FeatureContracts.checks + IsolatedContracts.checks + AccountsContracts.checks

    @Test fun everyFixtureHasItsChecksAndEveryCheckItsFixture() {
        val files = dir.listFiles { f -> f.name.endsWith(".json") }!!.map { it.name.removeSuffix(".json") }.toSortedSet()
        assertTrue("no fixtures in $dir", files.isNotEmpty())
        assertEquals("fixtures without a check here (left), or checks without a fixture (right)", files.toList(), checks.keys.sorted())
    }

    @Test fun everyFixtureParsesAsTheDaemonMeantIt() {
        val failures = checks.mapNotNull { (name, check) ->
            val file = File(dir, "$name.json")
            if (!file.isFile) return@mapNotNull null
            runCatching { check(JSONObject(file.readText())) }.exceptionOrNull()?.let { "$name.json: ${it::class.simpleName}: ${it.message}" }
        }
        if (failures.isNotEmpty()) fail("protocol/fixtures the app doesn't read as the daemon sends them:\n" + failures.joinToString("\n"))
    }

    // ── Shared checks ──

    /** A refusal fixture (`{status, refusal}`) as Api.errorOf reads it: the code, and the daemon's own words. */
    private fun refusal(o: JSONObject, status: Int, code: String) {
        assertEquals(status, o.getInt("status"))
        val e = Caller.refusalOf(status, JSONObject().put("refusal", o.getJSONObject("refusal")).toString())
        assertEquals(Issue.HostFault, e.issue)
        assertEquals(status, e.httpCode)
        assertEquals(code, e.causeWord)
        assertTrue(e.sentence!!.isNotBlank())
    }

    /** OpenRouter's balance as the contract's stand-in answered it (contract.test.ts, "the providers"). */
    private val OPENROUTER_BALANCE = Credit(4.2, 0.31, 37, 50, T, null)

    /** Signed out: the last numbers known, no longer moving. */
    private fun staleUsage(u: AllowanceRecord) {
        assertEquals(Bucket(100.0, T), u.shortWindow)
        assertEquals(Bucket(62.0, T), u.weeklyWindow)
        assertEquals("outdated", u.comesFrom)
        assertEquals(T, u.seenTime)
        assertEquals(listOf("Sonnet"), u.perLlm.map { it.caption })
    }

    private fun events(o: JSONObject): List<PostRecord> {
        val ev = o.list("posts").eachChild(Decode::post)
        assertEquals("every event read", o.list("posts")!!.length(), ev.size)
        assertEquals("no event of a kind the app doesn't know", emptyList<PostRecord>(), ev.filterIsInstance<PostRecord.Unrecognised>())
        return ev
    }

    private fun toolApproval(a: PermitRecord) {
        assertEquals(MAIN, a.chatRef)
        assertEquals("call", a.category)
        assertEquals("Bash", a.function)
        assertEquals("npm test --prefix daemon", a.toolArgs["command"])
        assertTrue(a.canRemember)
        assertFalse(a.canForChat)
        assertEquals(listOf("Bash(npm test *)"), a.alwaysRules)
        assertEquals("project", a.alwaysScope)
        assertEquals(AlwaysScope.Project, AlwaysScope.of(a.alwaysScope))
        val why = a.why!!
        assertEquals("safety", why.kind)
        assertEquals("hypernova", why.source)
        assertEquals("Bash(npm test *)", why.rule)
        assertFalse(a.autoDeny)
        assertEquals(T, a.lapseTime)
    }

    private fun usageWithoutFiveHours(u: AllowanceRecord?) {
        assertNotNull(u)
        assertNull(u!!.shortWindow)
        assertEquals(Bucket(62.0, T), u.weeklyWindow)
        assertEquals("from_anthropic", u.comesFrom)
        assertEquals(T, u.seenTime)
        assertEquals(listOf(LlmWeekRecord("Sonnet", 12.0, T)), u.perLlm)
        assertEquals(AllowancePace(null, null), u.pace)
    }

    private fun workflow(w: PipelineRecord) {
        assertEquals(SWEEP, w.ref)
        assertEquals(MAIN, w.chatRef)
        assertEquals("toolu_wf", w.callRef)
        assertEquals("docs-sweep", w.name)
        assertEquals("Find stale docs, then update them", w.gist)
        assertTrue(w.inFlight)
        assertEquals(listOf(StageRecord("Find", "List the docs"), StageRecord("Update", null)), w.stages)
        assertEquals(1, w.workerCount)
        assertEquals(1, w.finishedCount)
        assertEquals(0, w.brokeCount)
    }

    private fun builtInProvider(p: List<BackendInfo>) {
        val a = p.single()
        assertEquals("anthropic", a.ref)
        assertEquals("anthropic", a.category)
        assertTrue(a.shipped)
        assertFalse(a.secretStored)
        assertNull(a.standing)
    }

    private fun codexOff(c: CodexFacts?) {
        assertNotNull(c)
        assertTrue(c!!.present)
        assertFalse(c.isOn)
        assertFalse(c.linked)
        assertEquals("0.163.0", c.release)
        assertEquals("0.163.0", c.lower)
        assertEquals("/tmp/hn/codex", c.location)
        assertNull(c.issue)
        assertNull(c.identity)
    }

    // ── GET /v1/snapshot ──

    private fun snapshot(o: JSONObject) {
        val s = Decode.overview(o)
        val mac = s.computer
        assertEquals("mac-id", mac.ref)
        assertEquals("server", mac.name)
        assertEquals("0.0.0", mac.release)
        assertEquals("2.1.314", mac.claudeRelease)
        assertEquals("/home/me/Projects", mac.workspacesBase)
        assertEquals(4200, mac.appBuild)
        assertEquals("0.42.0", mac.appRelease)
        assertNull(mac.power)
        assertEquals(Computer.LINUX, mac.os)
        assertEquals(false, mac.browseOutsideWorkspaces)
        assertEquals(true, mac.update!!.auto) // on by default (owner, 2026-11-01)
        assertEquals(false, mac.update!!.available)
        assertEquals(ServerDebug(false, null), mac.debug)
        assertEquals(setOf("power", "showWindow"), mac.missingFeatures.keys)
        usageWithoutFiveHours(s.allowance)

        val sessions = s.chats.associateBy { it.ref }
        assertEquals("every session read", o.list("chats")!!.length(), sessions.size)
        assertEquals("every approval read", o.list("permits")!!.length(), s.permits.size)
        val approvals = s.permits.associateBy { it.category }

        val main = sessions.getValue(MAIN)
        assertEquals("Fix the parser so it trims its input", main.heading)
        assertEquals(CWD, main.workFolder)
        assertEquals("app-parser-fix", main.workspaceName)
        assertEquals("tty", main.startedIn)
        assertEquals("your_turn", main.condition)
        assertEquals("claude-opus-5-5", main.llm)
        assertEquals("high", main.effort)
        assertEquals("acceptEdits", main.askMode)
        assertEquals(42.5, main.contextUsedPercent!!, 0.0)
        assertEquals(1.25, main.dollars!!, 0.0)
        assertEquals("I will make the parser trim its input.", main.latestWords)
        assertEquals("Bash: npm test --prefix daemon", main.busyWith)
        assertEquals(listOf(approvals.getValue("call").ref), main.openPermitRefs)
        assertEquals(T, main.turnStartedAt)
        assertEquals(TodoNow("Running the tests", 1, 3), main.todo)
        assertEquals(1, main.busyWorkerCount)
        assertEquals(1, main.waitingCount)
        assertEquals(listOf("Check the lexer as well"), main.upcoming.map { it.content })
        assertTrue(main.canOpenFolder)
        assertFalse(main.beyondWorkspaces)
        assertEquals(EngineKind.CLAUDE, main.engine)
        assertNull(main.agentJob)
        assertNull(main.agentRunning)
        assertFalse(main.died)

        // Claude Code's own permission dialog on the terminal's screen: an approval card.
        val dialog = sessions.getValue("sess-dialog").dialog!!
        assertEquals(listOf("Yes", "No"), dialog.alternatives.map { it.caption })
        // When this showing came up: a notification's answer sends it back.
        assertEquals(1_800_000_000_000L, dialog.shownAt)
        assertNull("an older daemon's menus have none", sessions.getValue("sess-form").dialog!!.shownAt)
        assertTrue(dialog.backOut)
        assertNull(dialog.steps)
        val perm = dialog.permission!!
        assertEquals("Bash command", perm.tool)
        assertTrue(perm.command!!.startsWith("/srv/dev/workspaces/projects/owl/.venv/bin/python "))
        assertEquals("Do you want to proceed?", perm.question)
        assertEquals(Why("ask_rule", "Ask rule Bash(python:*) overrides auto mode for this command.", "Bash(python:*)", "claude"), perm.why)

        // AskUserQuestion's form of two questions: its tabs.
        val form = sessions.getValue("sess-form").dialog!!
        assertEquals(Dialog.Steps(listOf("Versioning", "First version"), listOf(false, false)), form.steps)
        assertEquals("Which versioning scheme should releases use?", form.heading)
        assertEquals(5, form.alternatives.size)
        assertEquals("MAJOR.MINOR.PATCH, bumped from the commit types", form.alternatives[0].subline)
        assertNull(form.permission)
        assertFalse(form.checklist)
        assertNull(form.submit)

        // A job that ended its turn on a question in words: Claude's own question beside the job list's words.
        val reply = sessions.getValue("sess-reply")
        assertEquals("install it now or hold it?", reply.question)
        assertEquals("Do you want it installed now, or held for the next batch?", reply.questionText)
        assertNull("only while it waits on words alone", sessions.getValue("sess-dialog").questionText)

        // Claude Code's checklist of new project MCP servers: each row's tick, and its submit item.
        val list = sessions.getValue("sess-checklist").dialog!!
        assertTrue(list.checklist)
        assertEquals(listOf("alpha", "bravo", "charlie", "Enable selected"), list.alternatives.map { it.caption })
        assertEquals(listOf(true, false, true, null), list.alternatives.map { it.checked })
        assertEquals(3, list.submit)
        assertNull(TerminalAsk.of(list))

        val died = sessions.getValue("sess-died")
        assertTrue(died.died)
        assertEquals("died0001", died.agentJob)
        assertEquals(false, died.agentRunning)

        val job = sessions.getValue("sess-job")
        assertEquals("old00001", job.agentJob)
        assertEquals(true, job.agentRunning)
        assertEquals(OutdatedClaude("2.1.312", "2.1.314"), job.agentOutdated)
        assertEquals("busy", job.condition)
        assertEquals(T, job.turnStartedAt)
        assertEquals("busy: never Ready for review", 0, job.reviewPrs)

        // Claude Code's Ready for review: a resting job whose pull requests want the owner, with only their count.
        val review = sessions.getValue("sess-review")
        assertEquals(1, review.reviewPrs)
        assertEquals("review01", review.agentJob)
        assertEquals(false, review.agentRunning)
        assertEquals("resting", review.condition)
        assertEquals("no other session carries a count", listOf("sess-review"), sessions.values.filter { it.reviewPrs > 0 }.map { it.ref })

        val held = sessions.getValue("sess-held")
        assertEquals(listOf("Also run the linter"), held.held.map { it.content })
        assertEquals("client-held-1", held.held.single().sendRef)
        assertEquals(T, held.held.single().moment)
        assertEquals(listOf(approvals.getValue("inquiry").ref), held.openPermitRefs)

        val limited = sessions.getValue("sess-limit")
        assertEquals(HoldUp(HoldUp.CAP, "You’ve hit your session limit · resets 2am", T, null, null), limited.heldUp)
        assertNull(limited.turnStartedAt)

        assertEquals("this_app", sessions.getValue("sess-plan").startedIn)

        // The approvals: one from a hook (Always's rules, why), a question that says no by itself, a plan that waits.
        toolApproval(approvals.getValue("call"))
        val q = approvals.getValue("inquiry")
        assertEquals("sess-held", q.chatRef)
        assertTrue(q.autoDeny)
        assertEquals(T, q.lapseTime)
        assertEquals(emptyList<String>(), q.alwaysRules)
        assertNull(q.why)
        val question = q.inquiries.single()
        assertEquals("Which version comes first?", question.inquiry)
        assertEquals("Version", question.chip)
        assertFalse(question.pickMany)
        assertEquals(listOf(Inquiry.Choice("1.0", "The stable one"), Inquiry.Choice("2.0", "The new parser")), question.alternatives)
        val plan = approvals.getValue("proposal")
        assertEquals("1. Split the lexer out\n2. Trim the input", plan.proposal)
        assertNull(plan.lapseTime)
        assertFalse(plan.autoDeny)

        assertEquals(setOf("app", "app-parser-fix"), s.workspaces.map { it.name }.toSet())
        builtInProvider(s.backends)
        assertEquals(Identity(), s.identity)
        assertNull(s.localNet)
        codexOff(s.codex)
        assertEquals(ClaudeFacts(true, "2.1.314", agents = true, loginContinue = true, startMode = "default"), s.claude)
    }
}
