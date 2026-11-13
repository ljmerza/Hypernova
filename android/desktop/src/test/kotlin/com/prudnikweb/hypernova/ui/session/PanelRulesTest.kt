package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.data.AgentBoard
import com.prudnikweb.hypernova.data.AgentState
import com.prudnikweb.hypernova.data.AgentView
import com.prudnikweb.hypernova.data.ApprovalKind
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.data.PhaseState
import com.prudnikweb.hypernova.data.PhaseView
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.Todo
import com.prudnikweb.hypernova.data.TodoStatus
import com.prudnikweb.hypernova.data.TurnNow
import com.prudnikweb.hypernova.data.TurnStep
import com.prudnikweb.hypernova.data.WAgent
import com.prudnikweb.hypernova.data.WorkflowView
import com.prudnikweb.hypernova.data.Resolution
import com.prudnikweb.hypernova.data.Secrets
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PanelRulesTest {
    private fun input(
        phase: Phase = Phase.Working,
        state: SessionState = SessionState.Working,
        activity: String = "",
        sending: Boolean = false,
        agentsRunning: Int = 0,
        pending: Item.Approval? = null,
        todos: List<Todo> = emptyList(),
        trailingReads: Int = 0,
        workflow: WorkflowView? = null,
        stoppable: Boolean = true,
        agents: List<BarAgent> = emptyList(),
        monitorsRunning: Int = 0,
        reply: String? = null,
    ) = BarInput(phase, state, activity, sending, agentsRunning, pending, todos, trailingReads, workflow, stoppable, agents, monitorsRunning, reply)

    private fun todo(id: String, s: TodoStatus) = Todo(id, "t$id", null, s)
    private fun wf(state: AgentState = AgentState.Running, name: String = "survey", finished: Int = 2, count: Int = 5, tokens: Long? = null,
                   phases: List<PhaseView> = emptyList(), loose: List<AgentView> = emptyList()) =
        WorkflowView("w1", name, null, state, 1000L, null, tokens, count, 1, phases, finished, loose)
    private fun approval(kind: ApprovalKind = ApprovalKind.Tool, tool: String = "Bash", detail: String = "git push", resolved: Resolution? = null) =
        Item.Approval("a", tool, detail, "", resolved = resolved, kind = kind)
    private fun agent(id: String, startedAt: Long = 100L) = BarAgent(id, id, null, null, startedAt, null)
    private fun say(i: BarInput) = statusBar(i)!!.say

    // ─── statusBar's table, in order ────────────────────────────────────────

    @Test fun rule1EndedBeatsEverything() {
        assertNull(statusBar(input(phase = Phase.Ended, pending = approval(), sending = true, agentsRunning = 3)))
    }

    @Test fun rule2ErrorBeatsWaiting() {
        val m = statusBar(input(phase = Phase.Error, state = SessionState.NeedsYou, pending = approval(), reply = "q?"))!!
        assertEquals(BarTone.Error, m.tone)
        assertEquals(Say(SayKind.Failed), m.say)
        assertFalse(m.canStop)
    }

    @Test fun rule3ReplyTrimmed() {
        val m = statusBar(input(state = SessionState.NeedsYou, phase = Phase.Working, reply = "  Ship it?  "))!!
        assertEquals(BarTone.NeedsYou, m.tone)
        assertEquals(Say(SayKind.WaitReply, "Ship it?"), m.say)
        assertFalse(m.canStop)
        // phase NeedsYou alone also counts
        assertEquals(SayKind.WaitReply, say(input(state = SessionState.Idle, phase = Phase.NeedsYou, reply = "q")).kind)
    }

    @Test fun rule3NeedsNoPendingAndNotBlank() {
        val withPending = statusBar(input(state = SessionState.NeedsYou, pending = approval(), reply = "q", agentsRunning = 1))!!
        assertEquals(SayKind.WaitApprove, withPending.say.kind)
        val blank = statusBar(input(state = SessionState.NeedsYou, reply = "  ", agentsRunning = 1))!!
        assertEquals(SayKind.WaitYou, blank.say.kind)
        // reply while working is not a wait
        assertEquals(SayKind.Thinking, say(input(activity = "Thinking", reply = "q")).kind)
    }

    @Test fun rule4NothingElseGoingOnIsNull() {
        assertNull(statusBar(input(state = SessionState.NeedsYou)))
        assertNull(statusBar(input(pending = approval(), state = SessionState.Idle, phase = Phase.Idle)))
        assertNull(statusBar(input(state = SessionState.NeedsYou, todos = listOf(todo("1", TodoStatus.Done)))))
    }

    @Test fun rule4ShowsWithSomethingGoingOn() {
        val todos = statusBar(input(state = SessionState.NeedsYou, todos = listOf(todo("1", TodoStatus.Done), todo("2", TodoStatus.Pending))))!!
        assertEquals(BarTone.NeedsYou, todos.tone)
        assertEquals(1, todos.done); assertEquals(2, todos.total)
        val agents = statusBar(input(pending = approval(), agentsRunning = 1))!!
        assertEquals(BarTone.NeedsYou, agents.tone)
        assertFalse(agents.canStop)
        val run = statusBar(input(phase = Phase.NeedsYou, state = SessionState.Idle, workflow = wf()))!!
        assertEquals(BarTone.NeedsYou, run.tone)
        assertEquals("survey", run.workflow)
    }

    @Test fun rule4BeatsWorking() {
        assertEquals(SayKind.WaitApprove, say(input(pending = approval(), agentsRunning = 1, sending = true)).kind)
    }

    @Test fun rule5Working() {
        val m = statusBar(input(activity = "Thinking"))!!
        assertEquals(BarTone.Working, m.tone)
        assertEquals(Say(SayKind.Thinking), m.say)
        assertTrue(m.canStop)
        assertFalse(statusBar(input(activity = "Thinking", stoppable = false))!!.canStop)
        assertEquals(SayKind.Starting, say(input(phase = Phase.Starting, state = SessionState.Idle)).kind)
        assertEquals(SayKind.Sending, say(input(phase = Phase.Idle, state = SessionState.Idle, sending = true)).kind)
    }

    @Test fun rule6AgentsOrWorkflowAlone() {
        val m = statusBar(input(phase = Phase.Idle, state = SessionState.Idle, agentsRunning = 2))!!
        assertEquals(Say(SayKind.MainAndAgents, n = 2), m.say)
        assertEquals(Say(SayKind.MainWaiting), m.main)
        assertFalse(m.canStop)
        val w = statusBar(input(phase = Phase.Idle, state = SessionState.Idle, workflow = wf()))!!
        assertEquals(Say(SayKind.Workflow, "survey"), w.say)
        assertEquals(Say(SayKind.MainWaiting), w.main)
        assertFalse(w.canStop)
    }

    @Test fun rule7Monitors() {
        val m = statusBar(input(phase = Phase.Idle, state = SessionState.Idle, monitorsRunning = 2))!!
        assertEquals(Say(SayKind.WaitingMonitors, n = 2), m.say)
        assertEquals(BarTone.Working, m.tone)
        assertFalse(m.canStop)
        // agents beat monitors
        assertEquals(SayKind.MainAndAgents, say(input(phase = Phase.Idle, state = SessionState.Idle, monitorsRunning = 2, agentsRunning = 1)).kind)
    }

    @Test fun rule8Nothing() {
        assertNull(statusBar(input(phase = Phase.Idle, state = SessionState.Idle)))
        assertNull(statusBar(input(phase = Phase.Unknown, state = SessionState.Idle, todos = listOf(todo("1", TodoStatus.Pending)))))
    }

    @Test fun countsFromTodosOrWorkflow() {
        val todos = listOf(todo("1", TodoStatus.Done), todo("2", TodoStatus.Active), todo("3", TodoStatus.Done))
        val m = statusBar(input(activity = "Thinking", todos = todos))!!
        assertEquals(2, m.done); assertEquals(3, m.total)
        assertTrue(m.hasTodos); assertTrue(m.counted); assertFalse(m.hasWorkflow)
        val w = statusBar(input(activity = "Thinking", todos = todos, workflow = wf(finished = 1, count = 4), agentsRunning = 3))!!
        assertEquals(1, w.done); assertEquals(4, w.total)
        assertEquals(0, w.agents)
        assertFalse(w.hasTodos); assertTrue(w.hasWorkflow); assertFalse(w.hasAgents)
        assertEquals(0.25f, w.progress)
        // a workflow that isn't running doesn't count
        val ended = statusBar(input(activity = "Thinking", todos = todos, workflow = wf(state = AgentState.Done)))!!
        assertNull(ended.workflow); assertEquals(3, ended.total)
    }

    @Test fun agentsIsLargerOfCountAndList() {
        assertEquals(3, statusBar(input(activity = "Thinking", agentsRunning = 3, agents = listOf(agent("a"))))!!.agents)
        assertEquals(2, statusBar(input(activity = "Thinking", agentsRunning = 1, agents = listOf(agent("a"), agent("b"))))!!.agents)
    }

    // ─── "working" variants ─────────────────────────────────────────────────

    @Test fun workingWithWorkflow() {
        val m = statusBar(input(activity = "Read: a.kt", workflow = wf()))!!
        assertEquals(Say(SayKind.Workflow, "survey"), m.say)
        assertEquals(Say(SayKind.Reading, "a.kt"), m.main)
    }

    @Test fun workingWithAgents() {
        val m = statusBar(input(activity = "Bash: npm test", agentsRunning = 6))!!
        assertEquals(Say(SayKind.MainAndAgents, n = 6), m.say)
        assertEquals(Say(SayKind.Running, "npm test"), m.main)
        assertTrue(m.hasAgents)
    }

    @Test fun workingAgentsBecomesMainWaiting() {
        val m = statusBar(input(activity = "Task: survey", agentsRunning = 2))!!
        assertEquals(Say(SayKind.MainAndAgents, n = 2), m.say)
        assertEquals(Say(SayKind.MainWaiting), m.main)
    }

    @Test fun workingAlone() {
        val m = statusBar(input(activity = "Thinking"))!!
        assertEquals(m.say, m.main)
    }

    // ─── wait words ─────────────────────────────────────────────────────────

    @Test fun waitWordsFromApproval() {
        assertEquals(Say(SayKind.WaitAnswer), say(input(pending = approval(ApprovalKind.Question), agentsRunning = 1)))
        assertEquals(Say(SayKind.WaitPlan), say(input(pending = approval(ApprovalKind.Plan), agentsRunning = 1)))
        assertEquals(Say(SayKind.WaitApprove, "Edit Model.kt"), say(input(pending = approval(tool = "Edit", detail = "/src/Model.kt"), agentsRunning = 1)))
    }

    @Test fun waitWordsFromActivity() {
        val base = input(state = SessionState.NeedsYou, agentsRunning = 1)
        assertEquals(Say(SayKind.WaitApprove, "run git push"), say(base.copy(activity = "wants to   run git push  ")))
        assertEquals(Say(SayKind.WaitYou), say(base.copy(activity = "wants to   ")))
        assertEquals(Say(SayKind.WaitYou), say(base.copy(activity = "Wants to run")))
        assertEquals(Say(SayKind.WaitYou), say(base.copy(activity = "")))
    }

    // ─── work words ─────────────────────────────────────────────────────────

    @Test fun workWordsOrder() {
        assertEquals(Say(SayKind.Sending), say(input(phase = Phase.Idle, sending = true, activity = "Thinking")))
        // while the phase is Working, sending isn't said
        assertEquals(Say(SayKind.Thinking), say(input(phase = Phase.Working, sending = true, activity = "Thinking")))
        assertEquals(Say(SayKind.Starting), say(input(phase = Phase.Starting, activity = "Thinking")))
        assertEquals(Say(SayKind.Running, "ls  -la"), say(input(activity = "  $   ls  -la ")))
        assertEquals(Say(SayKind.Thinking), say(input(activity = "tHiNkInG")))
        assertEquals(Say(SayKind.Writing), say(input(activity = " WRITING ")))
        assertEquals(Say(SayKind.Retrying, "retrying in 5s (attempt 2)"), say(input(activity = " retrying in 5s (attempt 2) ")))
        assertEquals(Say(SayKind.Working), say(input(activity = "Thinking hard")))
    }

    // ─── tool words ─────────────────────────────────────────────────────────

    @Test fun toolWordsTable() {
        fun s(line: String, reads: Int = 0) = say(input(activity = line, trailingReads = reads))
        assertEquals(Say(SayKind.Reading, "App.kt"), s("Read: src/App.kt (lines 1-40)"))
        assertEquals(Say(SayKind.Reading, "App.kt"), s("Read: src/App.kt", reads = 1))
        assertEquals(Say(SayKind.ReadingMany, n = 3), s("Read: src/App.kt", reads = 3))
        for (t in listOf("Grep", "Glob", "LS", "ToolSearch")) assertEquals(Say(SayKind.Searching, "foo bar"), s("$t:  foo bar "))
        for (t in listOf("Edit", "MultiEdit", "NotebookEdit")) assertEquals(Say(SayKind.Editing, "M.kt"), s("$t: /a/M.kt"))
        assertEquals(Say(SayKind.Creating, "N.kt"), s("Write: /a/N.kt"))
        for (t in listOf("Bash", "BashOutput", "PowerShell")) assertEquals(Say(SayKind.Running, "npm test"), s("$t: npm test"))
        assertEquals(Say(SayKind.Fetching, "https://x.org"), s("WebFetch: https://x.org"))
        assertEquals(Say(SayKind.SearchingWeb, "kotlin"), s("WebSearch: kotlin"))
        for (t in listOf("Task", "Agent", "Workflow")) assertEquals(Say(SayKind.Agents, n = 1), s("$t: survey"))
        for (t in listOf("TodoWrite", "TaskCreate", "TaskUpdate")) assertEquals(Say(SayKind.Planning), s("$t: x"))
        assertEquals(Say(SayKind.Tool, "create issue"), s("mcp__github__create_issue: x"))
    }

    @Test fun agentsCountIsAtLeastOne() {
        // with agents beside, Agents becomes MainWaiting in main; check the raw tool words through agentSay's sibling
        val m = statusBar(input(activity = "Task: x", agentsRunning = 0))!!
        assertEquals(Say(SayKind.Agents, n = 1), m.say)
    }

    @Test fun toolNameEdges() {
        assertEquals(Say(SayKind.Working), say(input(activity = ":Read foo")))       // colon at index 0
        val forty = "A".repeat(40)
        assertEquals(Say(SayKind.Tool, forty), say(input(activity = "$forty: x")))  // colon at index 40
        assertEquals(Say(SayKind.Working), say(input(activity = "A".repeat(41) + ": x"))) // colon at 41
        assertEquals(Say(SayKind.Working), say(input(activity = "Some tool: x")))   // space in the name
        assertEquals(Say(SayKind.Working), say(input(activity = "")))
        assertEquals(Say(SayKind.Working), say(input(activity = "no colon here")))
    }

    // ─── small rules ────────────────────────────────────────────────────────

    @Test fun approvalTargetRules() {
        assertEquals("git push origin main", approvalTarget("Bash", "git push origin main\nmore"))
        assertEquals("Edit Model.kt", approvalTarget("Edit", "/src/Model.kt"))
        assertEquals("Edit", approvalTarget("Edit", ""))
        assertEquals("Bash", approvalTarget("Bash", "   "))
        assertEquals("ls /a/b", approvalTarget("Bash", "  ls /a/b  "))
        assertEquals("Write App.kt", approvalTarget("Write", "  src/App.kt (new)\nbody"))
    }

    @Test fun runningWorkflowIsLastRunning() {
        val a = wf(name = "a"); val b = wf(name = "b"); val c = wf(name = "c", state = AgentState.Done)
        val items = listOf(Item.WorkflowCard("1", a), Item.User("u", "x"), Item.WorkflowCard("2", b), Item.WorkflowCard("3", c))
        assertEquals("b", runningWorkflow(items)?.name)
        assertNull(runningWorkflow(listOf(Item.WorkflowCard("3", c))))
        assertNull(runningWorkflow(emptyList()))
    }

    @Test fun toolNameRules() {
        assertEquals("create issue", toolName("mcp__github__create_issue"))
        assertEquals("Read", toolName("Read"))
        assertEquals("mcp__x__", toolName("mcp__x__"))
        assertEquals("my tool", toolName("my_tool"))
    }

    @Test fun baseNameRules() {
        assertEquals("App.kt", baseName("src/App.kt (lines 1-40)"))
        assertEquals("b", baseName("/a/b/"))
        assertEquals("x", baseName("  x  "))
        assertEquals("/", baseName("/"))
        assertEquals("", baseName(""))
    }

    @Test fun trailingReadsRules() {
        fun read(k: String) = Item.Tool(k, "Read", "f")
        val think = Item.Thinking("t", 3)
        assertEquals(3, trailingReads(listOf(Item.User("u", "x"), read("1"), think, read("2"), think, read("3"))))
        assertEquals(1, trailingReads(listOf(read("1"), Item.Tool("g", "Grep", "x"), read("2"))))
        assertEquals(0, trailingReads(listOf(read("1"), Item.User("u", "x"))))
        assertEquals(0, trailingReads(emptyList()))
    }

    @Test fun clockTextRules() {
        assertEquals("0:07", clockText(7_000))
        assertEquals("12:34", clockText(754_000))
        assertEquals("1:02:03", clockText(3_723_000))
        assertEquals("0:00", clockText(-5_000))
        assertEquals("0:00", clockText(999))
    }

    @Test fun turnClockRules() {
        assertNull(turnClockMs(0, null, 10_000))
        assertNull(turnClockMs(-1, null, 10_000))
        assertEquals(9_000, turnClockMs(1_000, null, 10_000))
        assertEquals(7_000, turnClockMs(1_000, TurnNow(waitedMs = 2_000), 10_000))
        assertEquals(4_000, turnClockMs(1_000, TurnNow(waitedMs = 2_000, waitingSince = 7_000), 10_000))
        assertEquals(7_000, turnClockMs(1_000, TurnNow(waitedMs = 2_000, waitingSince = 12_000), 10_000)) // future stop takes nothing
        assertEquals(0, turnClockMs(1_000, TurnNow(waitedMs = 20_000), 10_000))
    }

    @Test fun barClockRules() {
        assertEquals(9_000, barClockMs(1_000, null, listOf(agent("a", 5_000)), 8_000, 10_000))
        assertEquals(7_000, barClockMs(0, null, listOf(agent("a", 5_000), agent("b", 3_000)), 8_000, 10_000))
        assertEquals(2_000, barClockMs(0, null, emptyList(), 8_000, 10_000))
        assertEquals(0, barClockMs(0, null, emptyList(), 12_000, 10_000))
    }

    @Test fun progressRules() {
        assertNull(progress(1, 0)); assertNull(progress(0, -1))
        assertEquals(0.5f, progress(1, 2))
        assertEquals(1f, progress(5, 2)); assertEquals(0f, progress(-1, 2))
    }

    @Test fun errorFoldedRules() {
        assertTrue(errorFolded(true, false))
        assertFalse(errorFolded(true, true)); assertFalse(errorFolded(false, false)); assertFalse(errorFolded(false, true))
    }

    @Test fun askingAgentsRules() {
        fun av(id: String, asking: Boolean) = AgentView(id, id, "t", AgentState.Running, null, 0, null, null, null, null, asking)
        val items = listOf(
            Item.AgentCard("1", av("a", true), listOf(av("b", false), av("c", true))),
            Item.AgentCard("2", av("d", false)),
            Item.User("u", "x"),
        )
        assertEquals(setOf("a", "c"), askingAgents(items))
    }

    @Test fun workflowTokensRules() {
        fun av(id: String, t: Long?) = AgentView(id, id, "t", AgentState.Running, null, 0, null, t, null, null)
        val phases = listOf(PhaseView("p", null, listOf(av("a", 100), av("b", null)), 0, PhaseState.Live))
        assertEquals(150, workflowTokens(wf(phases = phases, loose = listOf(av("c", 50)))))
        assertEquals(500, workflowTokens(wf(phases = phases, tokens = 500)))
        assertEquals(100, workflowTokens(wf(phases = phases, tokens = 50)))
        assertEquals(70, workflowTokens(wf(tokens = 70)))
        assertNull(workflowTokens(wf(phases = listOf(PhaseView("p", null, listOf(av("b", null)), 0, PhaseState.Live)))))
    }

    // ─── barDetails ─────────────────────────────────────────────────────────

    @Test fun detailsStepCommandBeatsLine() {
        val d = barDetails("Bash: other", 0, TurnNow(step = TurnStep("Bash", "npm test", 4_000, 1)), 10_000)
        assertEquals("$ npm test", d.doing); assertTrue(d.isCommand)
        assertEquals(6_000, d.stepMs); assertEquals(0, d.atOnce)
        assertNull(d.turnMs); assertNull(d.tokens)
    }

    @Test fun detailsDollarLine() {
        val d = barDetails("  $ ls  -la  ", 0, null, 0)
        assertEquals("$ ls  -la", d.doing); assertTrue(d.isCommand); assertTrue(d.any)
    }

    @Test fun detailsBashLine() {
        val d = barDetails("Bash: git status", 0, null, 0)
        assertEquals("$ git status", d.doing); assertTrue(d.isCommand)
        val empty = barDetails("Bash:   ", 0, null, 0)
        assertEquals("Bash:", empty.doing); assertFalse(empty.isCommand)
    }

    @Test fun detailsToolLine() {
        val d = barDetails("Read: src/App.kt", 1_000, TurnNow(tokens = 81_200), 6_000)
        assertEquals("Read: src/App.kt", d.doing); assertFalse(d.isCommand)
        assertEquals(5_000, d.turnMs); assertEquals(81_200, d.tokens); assertNull(d.stepMs)
    }

    @Test fun detailsThinkingHasNoDoing() {
        val d = barDetails("Thinking", 0, null, 0)
        assertNull(d.doing); assertFalse(d.any)
        assertNull(barDetails("Some tool: x", 0, null, 0).doing)
    }

    @Test fun detailsCut4000() {
        val long = "x".repeat(5_000)
        assertEquals("$ " + "x".repeat(4_000), barDetails("$ $long", 0, null, 0).doing)
        assertEquals("Grep: " + "x".repeat(3_994), barDetails("Grep: $long", 0, null, 0).doing)
    }

    // Change 3: what the masking changes is the host's; this checks that the shown text is the host's own masking of the input
    // (a command through Secrets.maskCommand, a tool line through Secrets.mask). The inputs hold "hunter2", which the stand-in masks, so
    // the calls are proven here too (not asserted, since the host's masking may leave them alone). The stand-in's exact output is checked in PanelRulesStandInTest.detailsMask.
    @Test fun detailsMask() {
        assertEquals("$ " + Secrets.maskCommand("echo hunter2"), barDetails("$ echo hunter2", 0, null, 0).doing)
        assertEquals(Secrets.mask("WebFetch: x?p=hunter2"), barDetails("WebFetch: x?p=hunter2", 0, null, 0).doing)
        assertEquals("$ " + Secrets.maskCommand("login hunter2"), barDetails("x", 0, TurnNow(step = TurnStep("Bash", "login hunter2", 0, 1)), 0).doing)
        // a Bash line's command is masked as a command
        assertEquals("$ " + Secrets.maskCommand("echo hunter2"), barDetails("Bash: echo hunter2", 0, null, 0).doing)
    }

    @Test fun detailsAtOnce() {
        assertEquals(0, barDetails("x", 0, TurnNow(step = TurnStep("Bash", null, 0, 1)), 0).atOnce)
        val two = barDetails("Thinking", 0, TurnNow(step = TurnStep("Bash", null, 0, 2)), 0)
        assertEquals(2, two.atOnce); assertTrue(two.any)
        assertEquals(0, barDetails("x", 0, TurnNow(step = TurnStep("Bash", null, 5_000, 1)), 1_000).stepMs)
    }

    // ─── times and counts ───────────────────────────────────────────────────

    @Test fun spinnerDurationExamples() {
        assertEquals("0s", spinnerDuration(0))
        assertEquals("0s", spinnerDuration(-10))
        assertEquals("42s", spinnerDuration(42_999))
        assertEquals("59s", spinnerDuration(59_900))
        assertEquals("1m 3s", spinnerDuration(63_000))
        assertEquals("1h 0m 0s", spinnerDuration(3_600_000))
        assertEquals("1d 2h 3m", spinnerDuration(93_780_000))
        assertEquals("2m 0s", spinnerDuration(119_600))
        assertEquals("1m 1s", spinnerDuration(60_500))
        assertEquals("1h 0m 0s", spinnerDuration(3_599_500))
        assertEquals("1d 0h 0m", spinnerDuration(86_399_500))
    }

    @Test fun ccDurationExamples() {
        assertEquals("0s", ccDuration(-3))
        assertEquals("42s", ccDuration(42_900))
        assertEquals("4m12s", ccDuration(252_000))
        assertEquals("19m08s", ccDuration(1_148_000))
        assertEquals("1h02m", ccDuration(3_720_000))
        assertEquals("2d03h", ccDuration(2 * 86_400_000L + 3 * 3_600_000L))
    }

    @Test fun ccTokensExamples() {
        assertEquals("980", ccTokens(980))
        assertEquals("0", ccTokens(-5))
        assertEquals("1.0k", ccTokens(1_000))
        assertEquals("81.2k", ccTokens(81_249))
        assertEquals("181.1k", ccTokens(181_100))
        assertEquals("1.0m", ccTokens(999_950))
        assertEquals("999.9k", ccTokens(999_949))
        assertEquals("1.2m", ccTokens(1_234_567))
        assertEquals("1.0b", ccTokens(999_950_000))
        assertEquals("1.0t", ccTokens(999_950_000_000))
        assertEquals("1.5k", ccTokens(1_450))
    }

    @Test fun spokenTokensExamples() {
        assertEquals(SpokenTokens(TokenScale.Units, "980", 980), spokenTokens(980))
        assertEquals(SpokenTokens(TokenScale.Units, "0", 0), spokenTokens(-1))
        assertEquals(SpokenTokens(TokenScale.Thousands, "81", 81), spokenTokens(81_200))
        assertEquals(SpokenTokens(TokenScale.Thousands, "1", 1), spokenTokens(1_000))
        assertEquals(SpokenTokens(TokenScale.Millions, "1.2", 1), spokenTokens(1_234_567))
        assertEquals(SpokenTokens(TokenScale.Millions, "2", 2), spokenTokens(1_999_999))
        assertEquals(SpokenTokens(TokenScale.Millions, "1", 1), spokenTokens(999_500))
    }

    // ─── agents ─────────────────────────────────────────────────────────────

    private fun wagent(id: String, label: String, type: String, activity: String?, startedAt: Long, status: String = "running", workflowId: String? = null) =
        WAgent(id, "s", null, null, workflowId, null, label, type, null, false, status, activity, startedAt, null, startedAt, 42L, null, null)

    @Test fun barAgentsRules() {
        val board = AgentBoard(
            mapOf(
                "b" to wagent("b", "", "Explore", "Read: /a/B.kt", 200),
                "a" to wagent("a", "Survey", "agent", "  ", 100),
                "c" to wagent("c", "Explore", "Explore", null, 300),
                "d" to wagent("d", "", "", "Thinking", 400),
                "e" to wagent("e", "Done one", "x", null, 50, status = "done"),
                "f" to wagent("f", "In run", "x", null, 60, workflowId = "w"),
            ),
            mapOf("w" to testWorkflow("w", "run", "running", agentCount = 1)),
        )
        val list = barAgents(board, setOf("b"))
        assertEquals(listOf("a", "b", "c", "d"), list.map { it.id })
        assertEquals(BarAgent("a", "Survey", null, null, 100, 42L, false), list[0])
        assertEquals(BarAgent("b", "Explore", null, Say(SayKind.Reading, "B.kt"), 200, 42L, true), list[1])
        assertEquals("Explore", list[2].title); assertNull(list[2].kind)
        assertEquals("", list[3].title); assertEquals(Say(SayKind.Thinking), list[3].doing)
        val labelled = barAgents(AgentBoard(mapOf("x" to wagent("x", "Survey", "Explore", null, 1)), emptyMap()))
        assertEquals("Explore", labelled[0].kind)
    }

    @Test fun agentSayRules() {
        assertEquals(Say(SayKind.Running, "ls"), agentSay("  $  ls "))
        assertEquals(Say(SayKind.Thinking), agentSay("THINKING"))
        assertEquals(Say(SayKind.Reading, "B.kt"), agentSay("Read: a/B.kt"))
        assertEquals(Say(SayKind.Raw, "Looking around"), agentSay(" Looking around "))
        assertEquals(Say(SayKind.Raw, "Task"), agentSay("Task: sub survey"))
        assertEquals(Say(SayKind.Raw, "Writing"), agentSay("Writing"))
    }

    // ─── room ───────────────────────────────────────────────────────────────

    @Test fun statusPanelMaxPxExamples() {
        fun f(r: Int, h: Int) = statusPanelMaxPx(r, h, 40, 71, 52)
        assertEquals(197, f(364, 100))
        assertEquals(182, f(340, 100))
        assertEquals(123, f(240, 100))
        assertEquals(90, f(190, 100))
        assertEquals(71, f(86, 100))
        assertEquals(71, f(71, 100))
        assertEquals(0, f(70, 100))
        assertEquals(0, f(0, 0))
        assertEquals(286, f(400, 0))
        for (r in 0..600 step 7) for (h in listOf(0, 50, 100, 300)) assertTrue(f(r, h) <= r)
    }

    // Change 1: a step's share of the width (not the share less a gap) must be at least three gaps.
    @Test fun stepsFitByShare() {
        assertTrue(stepsFit(10, 45f, 1.5f))
        assertFalse(stepsFit(10, 44f, 1.5f))
        assertFalse(stepsFit(1, 1000f, 1.5f))
        assertFalse(stepsFit(0, 1000f, 1.5f))
        assertTrue(stepsFit(2, 9f, 1.5f))
        assertFalse(stepsFit(2, 8.9f, 1.5f))
    }
}
