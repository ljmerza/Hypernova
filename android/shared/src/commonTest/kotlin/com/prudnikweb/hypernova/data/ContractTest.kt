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
        const val PLAIN = "a0123456789abcdef"
        const val SURVEYOR = "a2222222222222222"
        const val RUN = "wf_0a1b2c3d-4e5"
        const val CWD = "/home/me/Projects/app-parser-fix"
        const val STARTED = "c0ffee00-0000-4000-8000-00000000f001"
    }

    private val dir: File by lazy {
        val url = javaClass.classLoader!!.getResource("fixtures") ?: error("protocol/fixtures is not on the test classpath (shared/build.gradle.kts)")
        File(url.toURI())
    }

    private fun fixture(name: String): JSONObject = JSONObject(File(dir, "$name.json").readText())

    /** A live-feed message of type [t]. */
    private fun ws(o: JSONObject, t: String): JSONObject = o.also { assertEquals(t, it.str("topic")) }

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
        "rest-activity-bad-period" to { o -> assertEquals("bad_period", o.obj("refusal")!!.str("cause")) },
        "rest-deferred" to { o -> assertEquals(2, o.arr("scheduled")!!.length()); assertTrue(o.has("onHold")) },
        "rest-deferred-added" to { o -> assertEquals("queued_up", o.obj("planned")!!.str("progress")) },
        "rest-deferred-edited" to { o -> assertEquals("Run the whole suite.", o.obj("planned")!!.str("content")) },
        "rest-deferred-retry" to { o -> assertTrue(o.has("planned")) },
        "rest-deferred-send-now" to { o -> assertTrue(o.has("planned")) },
        "rest-deferred-paused" to { o -> assertTrue(o.has("onHold")) },
        "rest-deferred-bad-text" to { o -> assertEquals("words_wrong", o.obj("refusal")!!.str("cause")) },
        "rest-deferred-not-found" to { o -> assertEquals("nothing_there", o.obj("refusal")!!.str("cause")) },
        "rest-deferred-files" to { o -> assertEquals(2, o.obj("planned")!!.arr("documents")!!.length()); assertEquals("Read these.", o.obj("planned")!!.str("content")) },
        "rest-deferred-files-only" to { o -> assertEquals(1, o.obj("planned")!!.arr("documents")!!.length()); assertEquals("", o.obj("planned")!!.str("content")) },
        "rest-deferred-file-removed" to { o -> assertEquals(1, o.obj("planned")!!.arr("documents")!!.length()); assertEquals("Read only these.", o.obj("planned")!!.str("content")) },
        "rest-deferred-new-session" to { o -> val i = o.obj("planned")!!; assertTrue(i.isNull("chatRef")); assertEquals("claude", i.obj("startChat")!!.str("engine")); assertTrue(i.isNull("lastChatRef")) },
        "rest-deferred-bypass-refused" to { o -> assertEquals("confirm_run", o.obj("refusal")!!.str("cause")) },
        "ws-deferred-new-session" to { o -> assertTrue(ws(o, "later.changed").arr("scheduled")!!.getJSONObject(0).obj("startChat")!!.isNull("askMode")) },
        "ws-deferred" to { o -> assertTrue(ws(o, "later.changed").arr("scheduled")!!.length() > 0) },
        "ws-deferred-files" to { o -> assertEquals("", ws(o, "later.changed").arr("scheduled")!!.getJSONObject(1).str("content")); assertEquals(1, o.arr("scheduled")!!.getJSONObject(1).arr("documents")!!.length()) },
        // ── The live feed ──
        "ws-session" to { o ->
            val s = Wire.session(ws(o, "chat.changed").obj("chat")!!)
            assertEquals("sess-died", s.id)
            assertTrue(s.died)
            assertEquals("died0001", s.agentJob)
            assertEquals(false, s.agentRunning)
            assertEquals("resting", s.state)
        },
        "ws-session-removed" to { o -> assertEquals("sess-gone", ws(o, "chat.gone").str("ref")) },
        // Open in a terminal Hypernova doesn't hold, on a server whose Remove from list leaves it open (DeleteKind.LeaveOpen).
        "ws-session-elsewhere" to { o ->
            val s = Wire.session(ws(o, "chat.changed").obj("chat")!!)
            assertEquals("tty", s.origin)
            assertNull(s.term)
            assertTrue(s.removeLeavesOpen)
        },
        // LiveHub: a rewind's copy took its place, and whatever names the old id goes there.
        "ws-session-replaced" to { o ->
            assertEquals("00000000-0000-4000-8000-000000000001", ws(o, "chat.gone").str("ref"))
            assertEquals("00000000-0000-4000-8000-000000000002", o.str("replacedBy"))
        },
        "ws-job-died" to { o -> assertEquals(JobDied("sess-died", "exit 1 — Error: the API refused the request", T), JobDied.parse(ws(o, "job.died"))) },
        "ws-event-approval" to { o ->
            ws(o, "post.added")
            assertEquals(MAIN, o.str("chatRef"))
            val e = Wire.event(o.obj("post")!!) as WEvent.Approval
            assertTrue(e.approvalId.isNotBlank())
            assertEquals("a:${e.approvalId}", e.id)
            assertEquals("Bash: npm test --prefix daemon", e.summary)
            assertNull(e.resolution)
        },
        "ws-event-notice" to { o ->
            ws(o, "post.added")
            val e = Wire.event(o.obj("post")!!) as WEvent.Notice
            assertEquals("Claude Code restarted", e.text)
            assertEquals("alert", e.tone)
            assertEquals(T, e.ts)
        },
        "ws-event-removed" to { o ->
            val (sid, id) = removedEvent(ws(o, "post.gone"))!!
            assertEquals(MAIN, sid)
            assertTrue(id.startsWith("n:"))
        },
        "ws-approval" to { o -> toolApproval(Wire.approval(ws(o, "permit.opened").obj("permit")!!)) },
        "ws-approval-resolved" to { o ->
            ws(o, "permit.settled")
            assertNotNull(o.str("ref"))
            assertEquals(MAIN, o.str("chatRef"))
            assertEquals("grant", o.str("verdict"))
            assertEquals("handset", o.str("actor"))
        },
        "ws-usage" to { o -> usageWithoutFiveHours(Wire.usage(ws(o, "allowance.changed").obj("allowance"))) },
        "ws-agent" to { o ->
            val j = ws(o, "worker.changed").obj("worker")!!
            assertFalse(j.bool("superseded"))
            val a = Wire.agent(j)!!
            assertEquals(PLAIN, a.id)
            assertEquals(MAIN, a.sessionId)
            assertEquals("toolu_agent", a.toolUseId)
            assertEquals("Review the parser", a.label)
            assertEquals("Explore", a.type)
            assertEquals("claude-sonnet-5-5", a.model)
            assertTrue(a.background)
            assertTrue(a.running)
        },
        "ws-workflow" to { o -> workflow(Wire.workflow(ws(o, "pipeline.changed").obj("pipeline")!!)!!) },
        "ws-shell" to { o ->
            val s = Wire.shell(ws(o, "process.changed").obj("process")!!)!!
            assertEquals("bwatch004", s.id)
            assertEquals("sess-shells", s.sessionId)
            assertEquals("tail -f app.log", s.command)
            assertEquals("Watch the log", s.description)
            assertTrue(s.running)
            assertFalse(s.monitor)
        },
        "ws-session-shells" to { o ->
            val s = Wire.session(ws(o, "chat.changed").obj("chat")!!)
            assertEquals("sess-shells", s.id)
            assertEquals(1, s.shellsRunning)
            assertEquals("no Monitor on the wire reads as none", 0, s.monitorsRunning)
        },
        "ws-session-monitors" to { o ->
            val s = Wire.session(ws(o, "chat.changed").obj("chat")!!)
            assertEquals("sess-shells", s.id)
            assertEquals("resting", s.state)
            assertEquals(3, s.shellsRunning)
            assertEquals(1, s.monitorsRunning)
        },
        "ws-projects" to { o ->
            val p = ws(o, "workspaces.changed").arr("workspaces").mapObjects(Wire::project)
            assertEquals(o.arr("workspaces")!!.length(), p.size)
            assertEquals(setOf("demo", "app", "app-parser-fix"), p.map { it.name }.toSet())
            assertEquals(10, p.first { it.name == "app-parser-fix" }.sessionCount)
            assertEquals("/home/me/Projects/demo", p.first { it.name == "demo" }.path)
        },
        "ws-providers" to { o -> builtInProvider(ws(o, "backends.changed").arr("backends").mapObjects(Wire::provider)) },
        // On the limit a transcript said (rest-session-events-limit).
        "ws-account" to { o ->
            val a = Wire.account(ws(o, "identity.changed").obj("identity")!!)
            assertEquals("capped", a.state)
            assertEquals("anthropic", a.providerId)
            assertEquals(Account.Limit("short_window", "session limit", T, null, false), a.limit)
            assertEquals("You've hit your session limit · resets 2am", a.text)
            assertEquals(T, a.since)
            assertEquals(LIMITED, a.sessionId)
            assertNull(a.login)
            // Known only from a check of a stored claude.ai sign-in: none here.
            assertNull(a.loginExpiresAt)
        },
        // Signed in from the phone: the check after it read when that sign-in ends (Settings' line, Home's notice).
        "ws-account-signed-in" to { o ->
            val a = Wire.account(ws(o, "identity.changed").obj("identity")!!)
            assertEquals(Account.OK, a.state)
            assertEquals("max", a.plan)
            assertEquals(T, a.loginExpiresAt)
            assertNull(a.login)
        },
        "ws-session-turn" to { o ->
            val s = Wire.session(ws(o, "chat.changed").obj("chat")!!)
            assertEquals(T, s.turnStartedAt)
            assertEquals(TurnNow(0L, null, 2900L, TurnStep("Bash", "npm test", T, 2)), s.turn)
            // No working word read: none sent, as from an older daemon.
            assertNull(s.verb)
        },
        "ws-session-verb" to { o ->
            // Claude Code's own working word, as its spinner drew it ("✻ Ruminating… (5s · ↓ 1.5k tokens)"): the word alone.
            val s = Wire.session(ws(o, "chat.changed").obj("chat")!!)
            assertEquals("Ruminating", s.verb)
            assertEquals("Thinking", s.activity)
            assertEquals("Ruminating…", WorkingWord.line(s.activity ?: "", s.verb, generic = ""))
        },
        "ws-session-turn-waiting" to { o ->
            val s = Wire.session(ws(o, "chat.changed").obj("chat")!!)
            assertEquals(TurnNow(0L, T, 2900L, null), s.turn)
        },
        "ws-session-limited" to { o ->
            val s = Wire.session(ws(o, "chat.changed").obj("chat")!!)
            assertEquals(LIMITED, s.id)
            // Out of a turn, and what an older daemon sends: none.
            assertNull(s.turn)
            assertEquals(Blocked("cap_hit", "You've hit your session limit · resets 2am", T, null, null), s.blocked)
            assertNull(s.turnStartedAt)
        },
        "ws-usage-limited" to { o ->
            val u = Wire.usage(ws(o, "allowance.changed").obj("allowance"))!!
            assertEquals(Window(100.0, T), u.fiveHour)
            assertEquals(Window(62.0, T), u.sevenDay)
        },
        "ws-codex" to { o -> codexOff(CodexWire.state(ws(o, "codex.changed").obj("codex"))) },
        "ws-claude" to { o -> assertEquals(ClaudeState(true, "2.1.314", agents = true, loginContinue = true, startMode = "default"), ClaudeState.parse(ws(o, "claude.changed").obj("claude"))) },
        "ws-claude-update" to { o ->
            val c = ClaudeState.parse(ws(o, "claude.changed").obj("claude"))
            assertEquals(AgentUpdateNotice("2.1.320", canUpdate = true, command = null, updating = false), c?.update)
            assertEquals(true, AgentUpdates.waiting(c, null))
        },
        "ws-files" to { o -> assertTrue(ws(o, "browsing.changed").obj("browsing")?.bool("openBeyondWorkspaces") == true) },
        "ws-update" to { o ->
            val u = ServerUpdate.parse(ws(o, "upgrade.changed").obj("upgrade"))!!
            assertTrue(u.auto)
            assertEquals(false, u.available)
            assertTrue(u.reason!!.isNotBlank())
            assertEquals(ServerUpdate.IDLE, u.state)
            assertNull(u.last)
            assertNull(u.failure)
        },
        "ws-debug" to { o ->
            val d = ServerDebug.parse(ws(o, "tracing.changed").obj("tracing"))!!
            assertTrue(d.on)
            assertTrue(d.until!! > 0)
        },
        "ws-debug-off" to { o -> assertEquals(ServerDebug(false, null), ServerDebug.parse(ws(o, "tracing.changed").obj("tracing"))) },
        "ws-update-failed" to { o ->
            val f = ServerUpdate.parse(ws(o, "upgrade.changed").obj("upgrade"))!!.failure!!
            assertEquals("v0.9.0", f.tag)
            assertEquals("the new daemon didn’t answer, so the old one is back; still 0.5.0", f.why)
            assertEquals(T, f.at)
            assertEquals(T + 3600_000L, f.next)
        },
        "ws-lan" to { o ->
            val lan = LanInfo.parse(ws(o, "local_net.changed").obj("localNet"))!!
            assertEquals(47323, lan.port)
            assertEquals(listOf("192.168.1.20"), lan.addresses)
            assertEquals(64, lan.fingerprint.length)
            assertFalse(lan.deviceCert)
        },
        "ws-app" to { o ->
            val before = Wire.mac(fixture("snapshot").obj("computer")!!)
            val after = Wire.withApp(before, ws(o, "latest_apk.changed").obj("latestApk"))
            assertEquals(4300, after.appVersionCode)
            assertEquals("0.43.0", after.appVersionName)
        },
        // ── The routes ──
        "rest-session-events" to { o ->
            val ev = events(o)
            val user = ev.filterIsInstance<WEvent.User>()
            assertEquals("Fix the parser so it trims its input", user[0].text)
            assertNull(user[0].command)
            assertEquals(CommandRun("/effort", "high", "local"), user[1].command)
            assertEquals(CommandKind.Local, user[1].command!!.type)
            assertEquals(40, ev.filterIsInstance<WEvent.Thinking>().single().chars)
            assertEquals("I will make the parser trim its input.", ev.filterIsInstance<WEvent.Assistant>().single().text)
            val tools = ev.filterIsInstance<WEvent.Tool>().associateBy { it.name }
            val edit = tools.getValue("Edit")
            assertEquals("finished", edit.status)
            assertEquals("$CWD/parser.ts", edit.path)
            assertEquals("$CWD/parser.ts", edit.input["file_path"])
            val diff = edit.diff!!
            assertEquals(1, diff.added)
            assertEquals(1, diff.removed)
            assertEquals(listOf("-export const parse = (s: string) => s", "+export const parse = (s: string) => s.trim()"), diff.hunks.single().lines)
            val bash = tools.getValue("Bash")
            assertEquals(0, bash.exitCode)
            assertEquals("ok 82 tests", bash.output)
            assertEquals(1000L, bash.durationMs)
            assertEquals("npm test", bash.input["command"])
            assertEquals("in_flight", tools.getValue("Agent").status)
            assertEquals("in_flight", tools.getValue("Workflow").status)
            assertEquals("finished", tools.getValue("TodoWrite").status)
            // Claude Code's chart tool: the chart the daemon read from the MCP result before it.
            assertNull(tools.getValue("mcp__ci__test_runs").chart)
            val chart = tools.getValue("mcp__easel__chart").chart!!
            assertEquals(ChartForm.Columns, chart.form)
            assertEquals("Test runs", chart.title)
            assertEquals(listOf("2026-11-20", "2026-11-21"), chart.labels)
            assertEquals(listOf(WChart.Series("passed", listOf(80.0, 82.0)), WChart.Series("failed", listOf(2.0, 0.0))), chart.series)
            assertEquals(2, chart.times!!.size)
            assertFalse(chart.stacked)
            val unsent = ev.filterIsInstance<WEvent.Notice>().single().unsent!!
            assertTrue(unsent.returned)
            assertEquals(listOf(Unsent.Prompt("Run the linter too", null)), unsent.prompts)
            assertEquals("grant", ev.filterIsInstance<WEvent.Approval>().single().resolution)
        },
        "rest-session-events-limit" to { o ->
            val n = events(o).filterIsInstance<WEvent.Notice>().single()
            assertEquals(Blocked.LIMIT, n.blocker)
            assertEquals("alert", n.tone)
            assertTrue(n.text.startsWith("You've hit your session limit"))
        },
        "rest-agents-shells" to { o ->
            val shells = o.arr("processes").mapObjects(Wire::shell).associateBy { it.id }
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
            assertTrue(JSONObject("{}").arr("processes").mapObjects(Wire::shell).isEmpty())
            assertEquals(0, o.arr("processes")!!.length())
            val agents = o.arr("workers").mapObjects(Wire::agent).associateBy { it.id }
            assertEquals(o.arr("workers")!!.length(), agents.size)
            val plain = agents.getValue(PLAIN)
            assertTrue(plain.running)
            assertEquals("Read: app-parser-fix/parser.ts", plain.activity)
            assertEquals(20100L, plain.tokens)
            assertEquals(1, plain.toolUses)
            val s = agents.getValue(SURVEYOR)
            assertEquals(RUN, s.workflowId)
            assertEquals("Survey", s.phase)
            assertEquals("finished", s.status)
            assertEquals("The parser never trims", s.result)
            workflow(o.arr("pipelines").mapObjects(Wire::workflow).single())
        },
        "rest-agent-events" to { o ->
            val ev = events(o)
            assertEquals(listOf(WEvent.User::class, WEvent.Assistant::class, WEvent.Tool::class), ev.map { it::class })
            assertEquals("cursor", o.str("pageMark"))
            assertTrue(!o.has("whole") || o.bool("whole"))
            assertFalse(o.has("starting") && o.bool("starting"))
        },
        // LiveHub.agentEvents reads it so: AgentStarting, nothing kept.
        "rest-agent-events-starting" to { o -> assertTrue(o.has("launching") && o.bool("launching")) },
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
            assertEquals(o.obj("rulesInForce")!!.arr("settingFiles")!!.length(), p.sources.size)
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
            val h = HistorySearch.wire(o)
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
            assertTrue(o.bool("wasParked"))
            assertTrue(o.has("addedToUpcoming") && o.bool("addedToUpcoming"))
            val s = Wire.session(o.obj("chat")!!)
            assertEquals("sess-held", s.id)
            assertEquals(listOf("Also run the linter" to "client-held-1", "Then commit it" to "client-held-2"), s.held.map { it.text to it.clientId })
            assertEquals(o.str("parkedRef"), s.held.last().id)
        },
        "rest-allow" to { o -> assertEquals(2, o.optJSONArray("granted")?.length()) },
        "rest-session-effort" to { o ->
            val s = Wire.session(o.obj("chat")!!)
            assertEquals("max", s.effort)
            assertEquals(TermLink("term-id", 0, 0), s.term)
            assertEquals("eff00001", s.agentJob)
            assertEquals("immediately", o.str("takesEffect"))
        },
        "rest-models" to { o ->
            val list = ModelCatalog.wire(o).single()
            assertEquals("anthropic", list.providerId)
            assertEquals("claude", list.source)
            assertNull(list.error)
            assertEquals(listOf(null, "sonnet", "sonnet[1m]"), list.models.map { it.value })
            assertEquals("Default", list.models[0].name)
            assertEquals("claude-opus-5-5", list.models[0].model)
            assertEquals(1_000_000L, list.models[0].context)
            // The default the owner set: the New session sheet's Default names it, and still sends no model.
            assertEquals(SetDefault("sonnet", "claude-sonnet-5-5", "Sonnet"), list.setDefault)
            assertEquals("Sonnet", ModelCatalog.shown(ModelCatalog.startingOn(list.models, list.setDefault).first { it.value == null }, list.models))
        },
        "rest-session-model" to { o ->
            assertEquals("claude-sonnet-5-5", o.str("llm"))
            assertEquals("immediately", o.str("takesEffect"))
            assertEquals("claude-sonnet-5-5", Wire.session(o.obj("chat")!!).model)
        },
        "rest-session-model-confirm" to { o ->
            val e = Api.errorOf(409, o.toString())
            val asked = SwitchAsked.of(e)!!
            assertEquals("Switch model?", asked.title)
            assertEquals(2, asked.warning.size)
            assertTrue(asked.warning[1], asked.warning[1].endsWith("means the full history gets re-read."))
            // What a phone from before the code shows: the message alone, Claude Code's words in it.
            assertTrue(e.serverMessage!!, e.serverMessage!!.contains("Switching to Sonnet 5.5 means the full history gets re-read."))
        },
        "rest-session-effort-confirm" to { o ->
            val e = Api.errorOf(409, o.toString())
            val asked = SwitchAsked.of(e)!!
            assertEquals("Change effort level?", asked.title)
            assertEquals(2, asked.warning.size)
            assertTrue(asked.warning[1], asked.warning[1].endsWith("Switching to low means the full history gets re-read."))
            // What a phone from before the code shows: the message alone, Claude Code's words in it.
            assertTrue(e.serverMessage!!, e.serverMessage!!.contains("Switching to low means the full history gets re-read."))
        },
        "rest-session-mode" to { o ->
            assertEquals("plan", Wire.session(o.obj("chat")!!).permissionMode)
            assertNull(o.str("applies"))
        },
        "rest-session-rename" to { o -> assertEquals("Parser fix", Wire.session(o.obj("chat")!!).title) },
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
            val e = Api.errorOf(409, o.toString())
            assertEquals("dialog_open", e.code)
            assertTrue(e.serverMessage!!, e.serverMessage!!.startsWith("Claude is asking in the terminal: “Bash command: Do you want to proceed?” (1. Yes · "))
        },
        "rest-session-stop" to { o -> assertEquals("sess-stop", Wire.session(o.obj("chat")!!).id) },
        "rest-session-respawn" to { o ->
            val s = Wire.session(o.obj("chat")!!)
            assertEquals("sess-respawn", s.id)
            assertNull(s.agentOutdated)
        },
        "rest-jobs-respawn" to { o -> assertEquals(listOf(JobRestart("sess-all", true, "Done all00001")), OutdatedJobs.results(o)) },
        "rest-update" to { o -> assertEquals(true, ServerUpdate.parse(o.obj("upgrade"))?.auto) },
        "rest-debug" to { o ->
            val d = ServerDebug.parse(o.obj("tracing"))!!
            assertTrue(d.on)
            assertTrue(d.until!! > 0)
        },
        "rest-debug-off" to { o -> assertEquals(ServerDebug(false, null), ServerDebug.parse(o.obj("tracing"))) },
        "rest-claude" to { o -> assertEquals(ClaudeState(true, "2.1.314", agents = true, loginContinue = true, startMode = "default"), ClaudeState.parse(o.obj("claude"))) },
        "rest-claude-login-continue" to { o -> assertEquals(false, ClaudeState.parse(o.obj("claude"))?.loginContinue) },
        // What a v0.27.0 app's row is told, in words it shows: nothing's saved.
        "rest-claude-start-mode" to { o -> refusal(o, 400, "start_mode_moved") },
        "rest-codex-start-mode" to { o -> refusal(o, 400, "start_mode_moved") },
        // ── Sessions: starting one, its chat, its terminal ──
        // LiveHub.start: the session it applies and opens.
        "rest-sessions-start" to { o ->
            val s = Wire.session(o.obj("chat")!!)
            assertEquals(STARTED, s.id)
            assertEquals("Tidy the README", s.title)
            assertEquals(CWD, s.cwd)
            assertEquals("launching", s.state)
            assertEquals("sonnet", s.model)
            assertEquals("high", s.effort)
            assertEquals("acceptEdits", s.permissionMode)
        },
        // A refusal: Api.errorOf's code and the daemon's words, which LiveHub.start shows as they are.
        "rest-sessions-bad-project" to { o -> refusal(o, 400, "workspace_missing") },
        "rest-projects" to { o ->
            val p = o.arr("workspaces").mapObjects(Wire::project)
            assertEquals(listOf("app", "app-parser-fix", "demo", "sketchpad"), p.map { it.name })
            assertEquals("/home/me/Projects/sketchpad", p.last().path)
            assertEquals(1, p.last().sessionCount)
            assertEquals("/home/me/Projects", o.str("topFolder"))
        },
        "rest-project-new" to { o ->
            val p = Wire.project(o.obj("workspace")!!)
            assertEquals("notebook", p.name)
            assertEquals("/home/me/Projects/notebook", p.path)
            assertEquals(0, p.sessionCount)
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
            val l = ClientLogSaved.wire(o.obj("journal"))!!
            assertEquals("/tmp/hn/support/client-logs/phone/2027-01-15T08-00-00-000Z-0a1b2c.log", l.path)
            assertEquals("2027-01-15T08-00-00-000Z-0a1b2c.log", l.name)
            assertEquals(39L, l.size)
            assertEquals(1800000000000L, l.at)
        },
        // LiveHub.sendClientLog: the rate limit's refusal, its words shown as they are.
        "rest-client-log-too-many" to { o ->
            val e = Api.errorOf(429, o.toString())
            assertEquals("too_many_logs", e.code)
            assertEquals(Problem.Server, e.problem)
            assertTrue(e.serverMessage!!.isNotBlank())
        },
        // LiveHub.upload: the attachment the prompt then carries by its path.
        "rest-attachment" to { o ->
            val a = Wire.attachment(o.obj("upload")!!)!!
            assertEquals("/tmp/hn/support/attachments/0123456789ab/notes -draft-.txt", a.path)
            assertEquals("notes -draft-.txt", a.name)
            assertEquals("text/plain", a.mime)
            assertEquals(23L, a.size)
        },
        // LiveHub.sendNow without hold: not held, not queued, the session it went to.
        "rest-prompt" to { o ->
            assertFalse(o.bool("held"))
            assertTrue(o.has("addedToUpcoming") && !o.bool("addedToUpcoming"))
            val s = Wire.session(o.obj("chat")!!)
            assertEquals("sess-prompt", s.id)
            assertEquals("prm00001", s.agentJob)
            assertEquals(TermLink("term-id", 0, 0), s.term)
        },
        // The offline queue drops the files of a prompt whose files are gone (LiveHub's flush).
        "rest-prompt-attachment-gone" to { o -> refusal(o, 410, "upload_missing") },
        // LiveHub.editHeld and removeHeld apply the session.
        "rest-held-edit" to { o ->
            val s = Wire.session(o.obj("chat")!!)
            assertEquals(listOf("Also run the linter" to "client-held-1", "Then commit it, with a message" to "client-held-2"), s.held.map { it.text to it.clientId })
        },
        "rest-held-remove" to { o -> assertEquals(listOf("Then commit it, with a message"), Wire.session(o.obj("chat")!!).held.map { it.text }) },
        // LiveHub.openWaitingEdit, saveWaitingEdit, removeWaitingMessage.
        "rest-held-editing" to { o -> assertEquals(listOf(false, true), Wire.session(o.obj("chat")!!).held.map { it.editing }) },
        "rest-queue-remove" to { o ->
            val s = Wire.session(o.obj("chat")!!)
            assertEquals(listOf("Run the tests too"), s.queue.map { it.text })
            assertTrue(s.queueEdit)
        },
        "rest-queue-edit" to { o ->
            val s = Wire.session(o.obj("chat")!!)
            assertEquals(emptyList<WQueued>(), s.queue)
            assertEquals(listOf(Triple(o.str("parkedRef"), "Run the tests too", true)), s.held.map { Triple(it.id, it.text, it.editing) })
            assertEquals("Run the tests too", o.str("content"))
        },
        // ActionsTest: it says so in the chat, the daemon's notice.
        "rest-queue-gone" to { o -> refusal(o, 404, "no_queued") },
        "rest-approval-answer" to { o -> assertTrue(o.bool("success")) },
        // ErrorsTest.anApprovalAnsweredElsewhereSaysSoAndCountsAsDone: 409 `resolved`.
        "rest-approval-already" to { o -> refusal(o, 409, "settled_already") },
        // LiveHub.terminal: the ticket's path on the route in use.
        "rest-session-terminal" to { o ->
            assertEquals("term-id", o.str("ttyRef"))
            val t = TermTicket.of(o.getString("link"), NetRoute.remote("http://10.0.2.2:47321"))
            assertEquals("ws://10.0.2.2:47321/api/ttys/term-id/live?pass=ticket", t.url)
            assertNull(t.client)
        },
        "rest-session-interrupt" to { o -> assertTrue(o.bool("success")) },
        // LiveHub.resume: the session that carries on (this one: not a fork).
        // LiveHub.deleteSession; `…/resume`, which a client can call (this app resumes by a prompt).
        "rest-session-remove" to { o -> assertEquals("over", Wire.session(o.obj("chat")!!).state) },
        // A terminal Hypernova doesn't hold: removed, its terminal left open, and nothing more to say once it's in History.
        "rest-session-remove-elsewhere" to { o ->
            val s = Wire.session(o.obj("chat")!!)
            assertEquals("over", s.state)
            assertFalse(s.removeLeavesOpen)
        },
        "rest-session-resume" to { o ->
            assertEquals("sess-history", Wire.session(o.obj("chat")!!).id)
            assertFalse(o.bool("branchedOff"))
        },
        "rest-session-continue" to { o ->
            assertEquals("sess-back", Wire.session(o.obj("chat")!!).id)
            assertFalse(o.bool("forked"))
        },
        // ChatRepo.usage and todos.
        "rest-session-usage" to { o ->
            val u = ChatRepo.parseUsage(o.getJSONObject("spend"))
            assertNull(u.contextPct)
            assertEquals(12L, u.input)
            assertEquals(88L, u.output)
            assertEquals(20_000L, u.cacheRead)
            assertEquals(20_100L, u.agentTokens)
            assertEquals(20_100L, u.tokens)
            assertEquals(0.0029, u.costUsd!!, 1e-9)
            assertFalse(u.costExact)
        },
        "rest-session-todos" to { o ->
            assertEquals(
                listOf(
                    Todo("1", "Trim the input", "Trimming the input", TodoStatus.Done),
                    Todo("2", "Run the tests", "Running the tests", TodoStatus.Active),
                    Todo("3", "Update the docs", "Updating the docs", TodoStatus.Pending),
                ),
                ChatRepo.parseTodos(o),
            )
        },
        // ChatRepo.rewind: the new session, and the message for the prompt box.
        "rest-session-rewind" to { o ->
            val s = Wire.session(o.obj("chat")!!)
            assertEquals("Sketch the lexer", s.title)
            assertNotEquals("c0ffee00-0000-4000-8000-0000000000aa", s.id)
            assertEquals("Now make it faster", o.str("content"))
            assertEquals(0, o.arr("documents")!!.length())
            // Null: the original went. A server older than this says nothing (ChatRepoTest).
            assertTrue(o.has("originalStays"))
            assertEquals(null, o.str("originalStays"))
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
            assertEquals("sess-blocked", Wire.session(o.obj("chat")!!).id)
            assertEquals(listOf("WebFetch"), BlockedWire.list(o).map { it.tool })
        },
        "rest-blocked-dismiss" to { o -> assertEquals(emptyList<BlockedCall>(), BlockedWire.list(o)) },
        // LiveHub.autoContinue and switchProvider apply the session.
        "rest-session-auto-continue" to { o ->
            val s = Wire.session(o.obj("chat")!!)
            assertEquals("openrouter-1", s.providerId)
            val b = s.blocked!!
            assertEquals(Blocked.PROVIDER, b.kind)
            assertNull(b.autoResumeAt)
            assertEquals(Resume(Resume.OFF, T, byClaude = false, canCancel = false, canArm = true, why = "called_off"), b.resume)
        },
        "rest-session-provider" to { o ->
            val s = Wire.session(o.obj("chat")!!)
            assertEquals("anthropic", s.providerId)
            assertNull(s.blocked)
            assertFalse(o.bool("branchedOff"))
        },
        // LiveHub.commands: the "/" list (left out on the Mac: terminal-bound and removed ones).
        "rest-commands" to { o ->
            assertEquals(
                listOf(
                    SlashCommand("review", "Review a pull request", "[pr-number]", emptyList(), false, false),
                    SlashCommand("compact", "Clear the conversation history but keep a summary in context", "<optional custom summarization instructions>", emptyList(), true, false),
                    SlashCommand("config", "Open the config panel", "", listOf("settings"), true, true),
                    // A skill from an MCP server names its server; the server's prompt doesn't.
                    SlashCommand("issue_tracker:triage", "Sorts the open issues by how urgent they are", "", emptyList(), false, false, connector = "issue tracker"),
                    SlashCommand("issue tracker:digest (MCP)", "A summary of this week’s issues", "", emptyList(), false, false),
                ),
                Wire.commands(o),
            )
        },
        // ── Settings: providers, the account, usage, the checklist (LiveHub's calls read these) ──
        // saveProvider: the provider, the check its new key or address got, whether the key stayed behind.
        "rest-provider-save" to { o ->
            val p = Wire.provider(o.obj("backend")!!)
            assertEquals(Provider("prov-gateway", "Gateway", "self_hosted", "https://gateway.example.com", hasKey = true, models = ProviderModels(default = "gateway-large", haiku = "gateway-small"), builtIn = false), p)
            assertEquals(ProviderCheck("fine", "Key works. 2 models.", listOf("gateway-large", "gateway-small"), null, T), ProviderWire.check(o.obj("trial")))
            assertFalse(o.bool("keyLost"))
        },
        "rest-provider-save-balance" to { o ->
            val p = Wire.provider(o.obj("backend")!!)
            assertEquals("openrouter", p.kind)
            assertEquals(OPENROUTER_BALANCE, p.balance)
            val c = ProviderWire.check(o.obj("trial"))!!
            assertTrue(c.ok)
            assertEquals("Key works. \$4.20 left.", c.text)
            assertNull(c.models)
            assertEquals(OPENROUTER_BALANCE, c.balance)
        },
        // checkNewProvider reads `check`.
        "rest-provider-check" to { o -> assertEquals(ProviderCheck("fine", "Key works. 2 models.", listOf("gateway-large", "gateway-small"), null, T), ProviderWire.check(o.obj("trial"))) },
        // checkProvider (a balance read now) reads `provider`.
        "rest-provider-balance" to { o ->
            val p = Wire.provider(o.obj("backend")!!)
            assertEquals("prov-openrouter", p.id)
            assertEquals(OPENROUTER_BALANCE, p.balance)
        },
        // Moved to another host without a new key: the key stayed behind (the editor says so).
        "rest-provider-edit" to { o ->
            val p = Wire.provider(o.obj("backend")!!)
            assertEquals("https://other.example.com", p.baseUrl)
            assertFalse(p.hasKey)
            assertTrue(o.bool("keyLost"))
        },
        "rest-providers" to { o ->
            val list = o.arr("backends").mapObjects(Wire::provider)
            assertEquals(listOf("anthropic", "prov-openrouter", "prov-gateway"), list.map { it.id })
            assertTrue(list.first().builtIn)
        },
        "rest-provider-delete" to { o -> assertTrue(o.bool("success")) },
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
            // Its default model: Claude Code's own list by its names, and first, null to take it out (docs/DECISIONS.md, "A default model for each agent").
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
        "rest-mcp-added" to { o -> assertTrue(o.bool("success")); assertNotNull(o.str("digest")) },
        "rest-mcp-refused-run" to { o -> assertEquals("confirm_run", Api.errorOf(403, o.toString()).code) },
        "rest-mcp-file-changed" to { o -> assertEquals(AgentSettingRefused.FILE_CHANGED, Api.errorOf(409, o.toString()).code) },
        "rest-mcp-toggled" to { o -> assertTrue(o.bool("success")); assertFalse(o.bool("isOn")) },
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
            val tools = o.arr("functions").mapObjects(SessionMcp::tool)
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
        "rest-session-mcp-refused" to { o -> assertEquals("dialog_open", Api.errorOf(409, o.toString()).code) },
        "rest-session-mcp-watched" to { o ->
            val r = SessionMcpLive.wire(o)
            assertEquals(SessionMcp.WATCHED, r.kind)
            assertEquals(false, r.live)
            assertTrue(r.servers.all { it.actions.isEmpty() })
            assertEquals(listOf("create_issue", "list_issues"), r.servers.single { it.name == "github" }.tools.map { it.name })
        },
        "rest-session-mcp-not-here" to { o -> assertEquals("not_here", Api.errorOf(409, o.toString()).code) },
        "rest-mcp-reconnected" to { o -> assertEquals(Mcp.CONNECTED, o.obj("connector")?.let(McpLiveReply::one)?.status) },
        "rest-mcp-not-trusted" to { o -> assertEquals("not_trusted", Api.errorOf(409, o.toString()).code) },
        "rest-mcp-list-undo" to { o ->
            val u = McpList.wire(o).undo!!
            assertEquals("reword", u.op)
            assertTrue(u.needsCheck)
            assertTrue(u.command!!.contains("•••"))
        },
        "rest-mcp-undone" to { o -> assertTrue(o.bool("success")) },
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
        "rest-agent-status-refused" to { o -> assertEquals("unknown_engine", Api.errorOf(400, o.toString()).code) },
        "rest-agent-version-refused" to { o -> assertEquals("confirm_run", Api.errorOf(403, o.toString()).code) },
        "rest-agent-version-check-first" to { o -> assertEquals("check_first", Api.errorOf(409, o.toString()).code) },
        "rest-plugin-install-refused" to { o -> assertEquals("confirm_run", Api.errorOf(403, o.toString()).code) },
        "rest-plugin-update-refused" to { o -> assertEquals("confirm_run", Api.errorOf(403, o.toString()).code) },
        "rest-codex-too-old" to { o ->
            val e = Api.errorOf(409, o.toString())
            assertEquals("codex_outdated", e.code)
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
        "rest-skill-set" to { o -> assertTrue(o.bool("success")); assertEquals(SkillsReply.NAME_ONLY, o.str("condition")) },
        "rest-skill-refused" to { o -> assertEquals("bad_state", Api.errorOf(400, o.toString()).code) },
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
        "rest-env-set" to { o -> assertEquals("DISABLE_TELEMETRY", o.str("handle")); assertEquals("0", o.str("setTo")); assertFalse(o.bool("isToggle")) },
        "rest-env-stale" to { o -> assertEquals(AgentSettingRefused.FILE_CHANGED, Api.errorOf(409, o.toString()).code) },
        "rest-env-confirm" to { o ->
            val e = Api.errorOf(403, o.toString())
            assertEquals(EnvReply.CONFIRM_RUN, e.code)
            assertTrue(e.serverMessage!!.contains("LD_PRELOAD: (not set) → /tmp/x.so"))
        },
        "rest-env-refused" to { o -> assertEquals("env_refused", Api.errorOf(403, o.toString()).code) },
        "rest-env-undo-offer" to { o ->
            val u = EnvReply.undo(o)!!
            assertEquals("DISABLE_TELEMETRY", u.name)
            assertFalse(u.needsCheck)
            assertEquals("DISABLE_TELEMETRY: 0 → 1", u.change)
        },
        "rest-env-undone" to { o -> assertTrue(o.bool("success")) },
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
            val e = Api.errorOf(403, o.toString())
            assertEquals(AgentRulesReply.CONFIRM_NEEDED, e.code)
            assertTrue(e.serverMessage!!.contains("Bypass"))
        },
        "rest-rules-bad" to { o ->
            val e = Api.errorOf(400, o.toString())
            assertEquals(AgentRulesReply.BAD_RULE, e.code)
            assertTrue(e.serverMessage!!.isNotBlank())
        },
        "rest-rules-stale" to { o -> assertEquals(AgentSettingRefused.FILE_CHANGED, Api.errorOf(409, o.toString()).code) },
        "rest-rules-placeholder" to { o -> assertEquals("placeholder_unknown", Api.errorOf(400, o.toString()).code) },
        "rest-rules-changed" to { o ->
            val c = RuleChanged.wire(o)
            assertTrue(c.changed)
            assertEquals("file-hash", c.hash)
            assertFalse(c.loosened)
        },
        "rest-rules-undo-offer" to { o ->
            assertTrue(o.bool("needsConfirm"))
            assertTrue(o.str("edit")!!.contains("goes on Allow"))
        },
        "rest-rules-undo-confirm" to { o -> assertEquals(AgentRulesReply.CONFIRM_NEEDED, Api.errorOf(403, o.toString()).code) },
        "rest-rules-undone" to { o ->
            assertTrue(o.bool("success"))
            assertEquals("permissions.rules", o.str("field"))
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
            val e = Api.errorOf(400, o.toString())
            assertEquals("unparsable_text", e.code)
            assertTrue(e.serverMessage!!.startsWith("Line 2, column"))
        },
        "rest-raw-refused" to { o ->
            val e = Api.errorOf(403, o.toString())
            assertEquals("raw_refused", e.code)
            assertTrue(e.serverMessage!!.contains("permissions.defaultMode"))
        },
        "rest-raw-confirm" to { o ->
            val e = Api.errorOf(403, o.toString())
            assertEquals(EnvReply.CONFIRM_RUN, e.code)
            assertTrue(e.serverMessage!!.contains("statusLine"))
        },
        "rest-raw-stale" to { o -> assertEquals(AgentSettingRefused.FILE_CHANGED, Api.errorOf(409, o.toString()).code) },
        "rest-raw-undone" to { o -> assertTrue(o.bool("success")) },
        "rest-mcp-not-saved" to { o ->
            val e = Api.errorOf(502, o.toString())
            assertEquals("not_saved", e.code)
            assertTrue(e.serverMessage!!.contains("still off"))
        },
        "rest-mcp-no-server" to { o -> assertEquals("no_server", Api.errorOf(404, o.toString()).code) },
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
        "rest-settings-form-undone" to { o -> assertTrue(o.bool("success")) },
        "rest-settings-form-confirm" to { o ->
            val e = Api.errorOf(403, o.toString())
            assertEquals(SettingsFormLogic.CONFIRM_NEEDED, e.code)
            assertTrue(e.serverMessage!!.startsWith("hooks"))
        },
        "rest-settings-form-refused" to { o -> assertEquals("value_not_allowed", Api.errorOf(403, o.toString()).code) },
        "rest-settings-form-managed" to { o -> assertEquals("managed_only", Api.errorOf(403, o.toString()).code) },
        "rest-settings-form-bad-value" to { o -> assertEquals("setting_wrong", Api.errorOf(400, o.toString()).code) },
        "rest-agent-settings-put" to { o ->
            val c = SettingChange.wire(o)
            assertTrue(c.changed)
            assertFalse(c.loosened)
            assertNotNull(c.hash)
        },
        "rest-agent-settings-undo" to { o -> assertTrue(o.bool("success")) },
        "rest-agent-settings-refused-key" to { o -> assertEquals("key_not_editable", Api.errorOf(403, o.toString()).code) },
        "rest-agent-settings-refused-value" to { o -> assertEquals("value_not_allowed", Api.errorOf(403, o.toString()).code) },
        "rest-agent-settings-file-changed" to { o ->
            val e = Api.errorOf(409, o.toString())
            assertEquals(Problem.Server, e.problem)
            assertEquals(AgentSettingRefused.FILE_CHANGED, e.code)
            assertTrue(e.serverMessage!!.contains("changed on the server"))
        },
        "rest-agent-settings-undo-nothing" to { o -> assertEquals("nothing_to_undo", Api.errorOf(409, o.toString()).code) },
        "ws-agent-settings" to { o -> assertEquals("claude", ws(o, "preferences.changed").str("engine"))
        },
        // A refusal the editor puts under the address (saveProvider's ProviderRefused keeps the code).
        "rest-provider-refused" to { o ->
            val e = Api.errorOf(400, o.toString())
            assertEquals(Problem.Server, e.problem)
            assertEquals("address_not_safe", e.code)
            assertEquals("The key would travel unencrypted. Use the https:// address.", e.serverMessage)
            assertEquals(com.prudnikweb.hypernova.data.providers.EditorPart.Address, com.prudnikweb.hypernova.data.providers.editorPartFor(e.code))
        },
        // checkAccount and signIn apply the account an answer carries.
        "rest-account-check" to { o ->
            val a = Wire.account(o.obj("identity")!!)
            assertEquals(Account.LOGGED_OUT, a.state)
            assertEquals("signed_out", a.reason)
            assertEquals(T, a.checkedAt)
            assertNull(a.login)
            assertNull("signed out: none", a.loginExpiresAt)
            assertTrue(a.eclipsed)
        },
        "rest-account-login" to { o -> assertEquals(Account.Login("launching", null, false, null), Wire.account(o.obj("identity")!!).login) },
        // The sign-in page to open, as the socket brings it.
        "ws-account-sign-in" to { o ->
            val l = Wire.account(ws(o, "identity.changed").obj("identity")!!).login!!
            assertEquals("code_awaited", l.state)
            assertFalse(l.onMac)
            assertTrue(l.url!!.startsWith("https://claude.ai/oauth/authorize?"))
            assertNull(l.error)
        },
        "rest-account-login-cancel" to { o -> assertTrue(o.bool("success")) },
        "rest-account-login-code" to { o -> assertTrue(o.bool("success")) },
        "rest-account-login-code-refused" to { o ->
            val e = Api.errorOf(409, o.toString())
            assertEquals("signin_missing", e.code)
            assertEquals("No sign-in is running. Start it again.", e.serverMessage)
        },
        // GET /v1/usage is the usage itself; the refresh's answer carries it (the phone leaves it to the socket).
        "rest-usage" to { o -> staleUsage(Wire.usage(o)!!) },
        "rest-usage-refresh" to { o -> staleUsage(Wire.usage(o.obj("allowance"))!!) },
        // checklist(): the page's address, rebased onto the route in use.
        "rest-qa" to { o -> assertEquals("http://127.0.0.1:47321/qa?k=qa-key", o.str("url")) },
        // Pairing.pair reads these three.
        "rest-pair" to { o ->
            assertEquals("device-token", o.str("secret"))
            assertEquals("device-id", o.str("phoneRef"))
            assertEquals("server", o.obj("computer")?.str("handle"))
            assertEquals("mac-id", o.obj("computer")?.str("ref"))
        },
        // ── Connecting, the device certificate, forgetting this phone ──
        // The router's probe goes by the status alone; the body says it's Hypernova.
        "rest-health" to { o ->
            assertTrue(o.bool("success"))
            assertEquals(WireCheck.VERSION, o.int("wireVersion"))
            assertEquals("server", o.str("handle"))
            assertEquals(4200, o.obj("latestApk")!!.int("build"))
        },
        // LiveHub answers it with {"topic":"beat.returned"} and reads nothing else.
        "ws-ping" to { o -> assertEquals(listOf("topic"), ws(o, "beat.sent").keys().asSequence().toList()) },
        // DeviceCertStore.request reads these three (the daemon's DER is normalised away here: its parsing is MutualTlsTest's).
        "rest-device-cert" to { o ->
            assertTrue(o.str("certificate")!!.isNotBlank())
            assertTrue(o.str("authority")!!.isNotBlank())
            assertEquals(64, o.str("certHash")!!.length)
        },
        // LiveHub.forget only needs the 200.
        "rest-devices-me" to { o -> assertTrue(o.bool("success")) },
        // The old Mac app's list of phones changed: nothing on the phone reads it (LiveHub's dispatch ignores the type).
        "ws-devices" to { o -> assertEquals(listOf("topic"), ws(o, "phones.changed").keys().asSequence().toList()) },
        // ── Mac-only features ──
        "ws-battery" to { o ->
            assertEquals(MacBattery(84, charging = false, onAC = false, minutesLeft = 312), Wire.battery(ws(o, "power.changed").obj("power")))
        },
        // A Linux server's refusal: Api.errorOf keeps the sentence the phone shows, and the feature.
        "rest-session-open-unavailable" to { o ->
            val e = Api.errorOf(501, o.toString())
            assertEquals(Problem.Server, e.problem)
            assertEquals("feature_missing", e.code)
            assertTrue(e.serverMessage!!.isNotBlank())
            assertEquals(Mac.FEATURE_OPEN_WINDOW, e.error?.str("capability"))
        },
    ) + FeatureContracts.checks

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
        val e = Api.errorOf(status, JSONObject().put("refusal", o.getJSONObject("refusal")).toString())
        assertEquals(Problem.Server, e.problem)
        assertEquals(status, e.status)
        assertEquals(code, e.code)
        assertTrue(e.serverMessage!!.isNotBlank())
    }

    /** OpenRouter's balance as the contract's stand-in answered it (contract.test.ts, "the providers"). */
    private val OPENROUTER_BALANCE = Balance(4.2, 0.31, 37, 50, T, null)

    /** Signed out: the last numbers known, no longer moving. */
    private fun staleUsage(u: WUsage) {
        assertEquals(Window(100.0, T), u.fiveHour)
        assertEquals(Window(62.0, T), u.sevenDay)
        assertEquals("outdated", u.source)
        assertEquals(T, u.observedAt)
        assertEquals(listOf("Sonnet"), u.models.map { it.label })
    }

    private fun events(o: JSONObject): List<WEvent> {
        val ev = o.arr("posts").mapObjects(Wire::event)
        assertEquals("every event read", o.arr("posts")!!.length(), ev.size)
        assertEquals("no event of a kind the app doesn't know", emptyList<WEvent>(), ev.filterIsInstance<WEvent.Unknown>())
        return ev
    }

    private fun toolApproval(a: WApproval) {
        assertEquals(MAIN, a.sessionId)
        assertEquals("call", a.kind)
        assertEquals("Bash", a.toolName)
        assertEquals("npm test --prefix daemon", a.input["command"])
        assertTrue(a.canAlways)
        assertFalse(a.canSession)
        assertEquals(listOf("Bash(npm test *)"), a.alwaysRules)
        assertEquals("project", a.alwaysScope)
        assertEquals(AlwaysScope.Project, AlwaysScope.of(a.alwaysScope))
        val why = a.why!!
        assertEquals("safety", why.kind)
        assertEquals("hypernova", why.source)
        assertEquals("Bash(npm test *)", why.rule)
        assertFalse(a.autoDeny)
        assertEquals(T, a.expiresAt)
    }

    private fun usageWithoutFiveHours(u: WUsage?) {
        assertNotNull(u)
        assertNull(u!!.fiveHour)
        assertEquals(Window(62.0, T), u.sevenDay)
        assertEquals("from_anthropic", u.source)
        assertEquals(T, u.observedAt)
        assertEquals(listOf(WModelWeek("Sonnet", 12.0, T)), u.models)
        assertEquals(UsageRate(null, null), u.rate)
    }

    private fun workflow(w: WWorkflow) {
        assertEquals(RUN, w.id)
        assertEquals(MAIN, w.sessionId)
        assertEquals("toolu_wf", w.toolUseId)
        assertEquals("parser-survey", w.name)
        assertEquals("Survey the parser, then fix it", w.summary)
        assertTrue(w.running)
        assertEquals(listOf(WPhase("Survey", "Read the code"), WPhase("Implement", null)), w.phases)
        assertEquals(1, w.agentCount)
        assertEquals(1, w.done)
        assertEquals(0, w.failed)
    }

    private fun builtInProvider(p: List<Provider>) {
        val a = p.single()
        assertEquals("anthropic", a.id)
        assertEquals("anthropic", a.kind)
        assertTrue(a.builtIn)
        assertFalse(a.hasKey)
        assertNull(a.status)
    }

    private fun codexOff(c: CodexState?) {
        assertNotNull(c)
        assertTrue(c!!.available)
        assertFalse(c.enabled)
        assertFalse(c.connected)
        assertEquals("0.163.0", c.version)
        assertEquals("0.163.0", c.min)
        assertEquals("/tmp/hn/codex", c.path)
        assertNull(c.problem)
        assertNull(c.account)
    }

    // ── GET /v1/snapshot ──

    private fun snapshot(o: JSONObject) {
        val s = Wire.snapshot(o)
        val mac = s.mac
        assertEquals("mac-id", mac.id)
        assertEquals("server", mac.name)
        assertEquals("0.0.0", mac.daemonVersion)
        assertEquals("2.1.314", mac.claudeVersion)
        assertEquals("/home/me/Projects", mac.projectsRoot)
        assertEquals(4200, mac.appVersionCode)
        assertEquals("0.42.0", mac.appVersionName)
        assertNull(mac.battery)
        assertEquals(Mac.LINUX, mac.platform)
        assertEquals(false, mac.browseOutsideProjects)
        assertEquals(true, mac.update!!.auto) // on by default (owner, 2026-11-01)
        assertEquals(false, mac.update!!.available)
        assertEquals(ServerDebug(false, null), mac.debug)
        assertEquals(setOf("power", "showWindow"), mac.unavailable.keys)
        usageWithoutFiveHours(s.usage)

        val sessions = s.sessions.associateBy { it.id }
        assertEquals("every session read", o.arr("chats")!!.length(), sessions.size)
        assertEquals("every approval read", o.arr("permits")!!.length(), s.approvals.size)
        val approvals = s.approvals.associateBy { it.kind }

        val main = sessions.getValue(MAIN)
        assertEquals("Fix the parser so it trims its input", main.title)
        assertEquals(CWD, main.cwd)
        assertEquals("app-parser-fix", main.projectName)
        assertEquals("tty", main.origin)
        assertEquals("your_turn", main.state)
        assertEquals("claude-opus-5-5", main.model)
        assertEquals("high", main.effort)
        assertEquals("acceptEdits", main.permissionMode)
        assertEquals(42.5, main.contextPct!!, 0.0)
        assertEquals(1.25, main.costUsd!!, 0.0)
        assertEquals("I will make the parser trim its input.", main.lastText)
        assertEquals("Bash: npm test --prefix daemon", main.activity)
        assertEquals(listOf(approvals.getValue("call").id), main.pendingApprovalIds)
        assertEquals(T, main.turnStartedAt)
        assertEquals(TodoNow("Running the tests", 1, 3), main.todo)
        assertEquals(1, main.agentsRunning)
        assertEquals(1, main.queued)
        assertEquals(listOf("Check the lexer as well"), main.queue.map { it.text })
        assertTrue(main.browsable)
        assertFalse(main.outsideProjects)
        assertEquals(AgentKind.CLAUDE, main.agent)
        assertNull(main.agentJob)
        assertNull(main.agentRunning)
        assertFalse(main.died)

        // Claude Code's own permission dialog on the terminal's screen: an approval card.
        val dialog = sessions.getValue("sess-dialog").menu!!
        assertEquals(listOf("Yes", "No"), dialog.options.map { it.label })
        // When this showing came up: a notification's answer sends it back.
        assertEquals(1_800_000_000_000L, dialog.shownAt)
        assertNull("an older daemon's menus have none", sessions.getValue("sess-form").menu!!.shownAt)
        assertTrue(dialog.cancel)
        assertNull(dialog.steps)
        val perm = dialog.permission!!
        assertEquals("Bash command", perm.tool)
        assertTrue(perm.command!!.startsWith("/media/cubxi/docker/projects/arc/.venv/bin/python "))
        assertEquals("Do you want to proceed?", perm.question)
        assertEquals(Why("ask_rule", "Ask rule Bash(python:*) overrides auto mode for this command.", "Bash(python:*)", "claude"), perm.why)

        // AskUserQuestion's form of two questions: its tabs.
        val form = sessions.getValue("sess-form").menu!!
        assertEquals(TermMenu.Steps(listOf("Versioning", "First version"), listOf(false, false)), form.steps)
        assertEquals("Which versioning scheme should releases use?", form.title)
        assertEquals(5, form.options.size)
        assertEquals("MAJOR.MINOR.PATCH, bumped from the commit types", form.options[0].detail)
        assertNull(form.permission)
        assertFalse(form.checklist)
        assertNull(form.submit)

        // A job that ended its turn on a question in words: Claude's own question beside the job list's words.
        val reply = sessions.getValue("sess-reply")
        assertEquals("install it now or hold it?", reply.question)
        assertEquals("Do you want it installed now, or held for the next batch?", reply.questionText)
        assertNull("only while it waits on words alone", sessions.getValue("sess-dialog").questionText)

        // Claude Code's checklist of new project MCP servers: each row's tick, and its submit item.
        val list = sessions.getValue("sess-checklist").menu!!
        assertTrue(list.checklist)
        assertEquals(listOf("alpha", "bravo", "charlie", "Enable selected"), list.options.map { it.label })
        assertEquals(listOf(true, false, true, null), list.options.map { it.checked })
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
        assertEquals("busy", job.state)
        assertEquals(T, job.turnStartedAt)

        val held = sessions.getValue("sess-held")
        assertEquals(listOf("Also run the linter"), held.held.map { it.text })
        assertEquals("client-held-1", held.held.single().clientId)
        assertEquals(T, held.held.single().at)
        assertEquals(listOf(approvals.getValue("inquiry").id), held.pendingApprovalIds)

        val limited = sessions.getValue("sess-limit")
        assertEquals(Blocked(Blocked.LIMIT, "You’ve hit your session limit · resets 2am", T, null, null), limited.blocked)
        assertNull(limited.turnStartedAt)

        assertEquals("this_app", sessions.getValue("sess-plan").origin)

        // The approvals: one from a hook (Always's rules, why), a question that says no by itself, a plan that waits.
        toolApproval(approvals.getValue("call"))
        val q = approvals.getValue("inquiry")
        assertEquals("sess-held", q.sessionId)
        assertTrue(q.autoDeny)
        assertEquals(T, q.expiresAt)
        assertEquals(emptyList<String>(), q.alwaysRules)
        assertNull(q.why)
        val question = q.questions.single()
        assertEquals("Which version comes first?", question.question)
        assertEquals("Version", question.header)
        assertFalse(question.multiSelect)
        assertEquals(listOf(Question.Option("1.0", "The stable one"), Question.Option("2.0", "The new parser")), question.options)
        val plan = approvals.getValue("proposal")
        assertEquals("1. Split the lexer out\n2. Trim the input", plan.plan)
        assertNull(plan.expiresAt)
        assertFalse(plan.autoDeny)

        assertEquals(setOf("app", "app-parser-fix"), s.projects.map { it.name }.toSet())
        builtInProvider(s.providers)
        assertEquals(Account(), s.account)
        assertNull(s.lan)
        codexOff(s.codex)
        assertEquals(ClaudeState(true, "2.1.314", agents = true, loginContinue = true, startMode = "default"), s.claude)
    }
}
