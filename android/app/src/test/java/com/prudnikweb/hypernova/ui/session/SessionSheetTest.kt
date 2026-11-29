package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.data.ChatSpend
import com.prudnikweb.hypernova.data.WorkerBoard
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.TtyLine
import com.prudnikweb.hypernova.data.WorkerRecord
import com.prudnikweb.hypernova.data.WShell
import com.prudnikweb.hypernova.data.StageRecord
import com.prudnikweb.hypernova.data.PipelineRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the session sheet shows (ui/session/SessionSheetModel.kt) and the model id it names. */
class SessionSheetTest {
    private fun agent(id: String, status: String = "in_flight", at: Long = 0L, workflow: String? = null, parent: String? = null) =
        WorkerRecord(id, "s", "call-$id", parent, workflow, null, "label-$id", "Explore", null, false, status, null, at, null, at, null, null, null)

    private fun workflow(id: String, status: String = "in_flight", count: Int = 0, done: Int = 0, at: Long = 0L) =
        PipelineRecord(id, "s", "call-$id", "wf-$id", null, status, listOf(StageRecord("survey", null)), count, done, 0, at, null, null, null)

    private fun board(agents: List<WorkerRecord>, workflows: List<PipelineRecord> = emptyList()) =
        WorkerBoard(agents.associateBy { it.ref }, workflows.associateBy { it.ref })

    private fun shell(id: String, status: String, at: Long = 0L, ended: Long? = null, code: Int? = null, monitor: Boolean = false) =
        id to WShell(id, "s", monitor, "cmd-$id", null, status, at, ended, code)

    @Test fun shellsRunningFirstThenUnknownThenTheLastFewEnded() {
        val ended = (1..8).map { shell("d$it", "finished", at = it.toLong(), ended = 100L + it, code = 0) }
        val b = WorkerBoard(
            emptyMap(), emptyMap(),
            (ended + listOf(shell("r2", "in_flight", at = 50L), shell("r1", "in_flight", at = 10L, monitor = true), shell("u", "unclear", at = 5L), shell("n", "gone_elsewhere", at = 6L), shell("e", "broke", at = 7L, ended = 200L, code = 3), shell("e2", "broke", at = 7L, ended = 90L))).toMap(),
        )
        val list = sheetShells(b)
        assertEquals(listOf("r1", "r2"), list.take(2).map { it.id })
        assertEquals(ShellSay.MonitorRunning, list[0].say)
        assertEquals(ShellSay.Running, list[1].say)
        // A status this build doesn't know claims nothing.
        assertEquals(setOf("u", "n"), list.drop(2).take(2).map { it.id }.toSet())
        assertTrue(list.drop(2).take(2).all { it.say == ShellSay.Unknown })
        // Then newest first, the last five.
        assertEquals(listOf("e", "d8", "d7", "d6", "d5"), list.drop(4).map { it.id })
        assertEquals(ShellSay.FailedCode, list[4].say)
        assertEquals(3, list[4].exitCode)
    }

    @Test fun shellsAtWorkAreThoseRunningAndNoneOnceEnded() {
        val list = sheetShells(WorkerBoard(emptyMap(), emptyMap(), listOf(shell("a", "in_flight"), shell("b", "unclear"), shell("c", "finished", ended = 1L)).toMap()))
        assertEquals(1, shellsAtWork(session(), list))
        // The session's count, before the list is on this phone.
        assertEquals(2, shellsAtWork(session().copy(shellsRunning = 2), emptyList()))
        assertEquals(0, shellsAtWork(session(phase = ChatStage.Ended).copy(shellsRunning = 2), list))
        assertTrue(sheetShells(WorkerBoard.Nothing).isEmpty())
    }

    private fun session(phase: ChatStage = ChatStage.Working, agents: Int = 0, origin: String? = "this_app", term: TtyLine? = null, agentJob: String? = null) =
        Chat("00", "s", "s", "p", ChatState.Working, "claude-opus-5-5", "default", "", 0L, stage = phase, startedIn = origin, tty = term, busyWorkerCount = agents, agentJob = agentJob)

    @Test fun aClaudeAgentsJobsModeChangesWithoutATerminalUntilItEnds() {
        assertTrue(jobModeChangeable(session(origin = "tty", agentJob = "feedbeef")))
        assertFalse(jobModeChangeable(session(phase = ChatStage.Ended, origin = "tty", agentJob = "feedbeef")))
        // A plain terminal session the Mac only watches: still not from here.
        assertFalse(jobModeChangeable(session(origin = "tty")))
    }

    @Test fun onlyAgentsAtWorkAreListedOldestFirst() {
        val a = sheetAgents(board(listOf(agent("b", at = 20), agent("a", at = 10), agent("done", status = "finished"), agent("err", status = "broke"))))
        assertEquals(listOf("a", "b"), a.loose.map { it.ref })
        assertEquals(2, a.running)
        assertTrue(a.workflows.isEmpty())
    }

    @Test fun anAgentsOwnAgentsAreListedToo() {
        val a = sheetAgents(board(listOf(agent("a", at = 1), agent("child", at = 2, parent = "a"))))
        assertEquals(listOf("a", "child"), a.loose.map { it.ref })
    }

    @Test fun aRunningWorkflowCountsItsAgentsDoneOfStarted() {
        val b = board(
            listOf(agent("w1", workflow = "w"), agent("w2", status = "finished", workflow = "w"), agent("w3", status = "finished", workflow = "w"), agent("x")),
            listOf(workflow("w", count = 7, done = 1)),
        )
        val a = sheetAgents(b)
        val w = a.workflows.single()
        assertEquals("wf-w", w.name)
        // The phone has two done, more than the daemon's one; the daemon has started seven, more than the phone's three.
        assertEquals(2, w.done)
        assertEquals(7, w.started)
        assertEquals(listOf("w1"), w.agents.map { it.ref })
        // Its agents aren't listed again outside it.
        assertEquals(listOf("x"), a.loose.map { it.ref })
        assertEquals(2, a.running)
    }

    @Test fun theStartedCountGrowsWithTheBoard() {
        val b = board(listOf(agent("w1", workflow = "w"), agent("w2", workflow = "w")), listOf(workflow("w", count = 1, done = 0)))
        assertEquals(2, sheetAgents(b).workflows.single().started)
    }

    @Test fun aWorkflowBetweenPhasesStaysWithNoAgentsAtWork() {
        val b = board(listOf(agent("w1", status = "finished", workflow = "w")), listOf(workflow("w", count = 1, done = 1)))
        val w = sheetAgents(b).workflows.single()
        assertTrue(w.agents.isEmpty())
        assertEquals(1, w.done)
    }

    @Test fun aFinishedWorkflowIsNotListedNorAreItsAgentsLoose() {
        val b = board(listOf(agent("w1", status = "finished", workflow = "w")), listOf(workflow("w", status = "finished", count = 1, done = 1)))
        assertTrue(sheetAgents(b).isEmpty)
        // An agent still running in a finished workflow (an older daemon's late word) shows on its own.
        val late = board(listOf(agent("w1", workflow = "w")), listOf(workflow("w", status = "finished")))
        assertEquals(listOf("w1"), sheetAgents(late).loose.map { it.ref })
    }

    @Test fun workflowsAreInTheOrderTheyStarted() {
        val b = board(emptyList(), listOf(workflow("late", at = 20), workflow("early", at = 10)))
        assertEquals(listOf("early", "late"), sheetAgents(b).workflows.map { it.id })
    }

    @Test fun theCountIsTheSessionsOrTheBoardsWhicheverKnowsMore() {
        val two = sheetAgents(board(listOf(agent("a"), agent("b"))))
        assertEquals(3, agentsAtWork(session(agents = 3), two))
        assertEquals(2, agentsAtWork(session(agents = 1), two))
        assertEquals(0, agentsAtWork(session(agents = 0), sheetAgents(WorkerBoard.Nothing)))
        assertEquals(0, agentsAtWork(session(phase = ChatStage.Ended, agents = 3), two))
    }

    @Test fun whereItRuns() {
        assertEquals(RunsIn.Terminal, runsIn(session(term = TtyLine("t", 0, 1))))
        assertEquals(RunsIn.Terminal, runsIn(session(origin = "tty", term = TtyLine("t", 1, 0))))
        assertEquals(RunsIn.Mac, runsIn(session(origin = "this_app")))
        assertEquals(RunsIn.Watched, runsIn(session(origin = "tty")))
    }

    @Test fun theModelIdFollowsASwitchBeforeTheUsageDoes() {
        val u = ChatSpend("claude-sonnet-4-5", "Sonnet 4.5", null, null, null, false, 0, 0, 0, 0, 0, null, false)
        // Before the Mac has answered, and while the usage is still about the model before /model.
        assertEquals("claude-opus-5-5", modelId(null, "claude-opus-5-5", "Default"))
        assertEquals("claude-opus-5-5", modelId(u, "claude-opus-5-5", "Default"))
        // A session nobody has named a model for yet: the usage's.
        assertEquals("claude-sonnet-4-5", modelId(u, "Default", "Default"))
    }

    @Test fun theSheetOpensOnPermissionsFromTheBlockedMarkElseOnOverview() {
        assertEquals(SheetTab.Permissions, openingTab(atBlocked = true))
        assertEquals(SheetTab.Overview, openingTab(atBlocked = false))
    }

    @Test fun theTabsAreInTheOwnersOrder() {
        assertEquals(listOf(SheetTab.Overview, SheetTab.Btw, SheetTab.Permissions, SheetTab.Agents, SheetTab.Mcp, SheetTab.Commands, SheetTab.Session), SheetTab.entries.toList())
    }

    @Test fun theTabsAreAllAsWideAsTheWidestWhenThatFits() {
        // 4 × 90 = 360 in 400: 100 each.
        assertEquals(listOf(100, 100, 100, 100), tabWidths(intArrayOf(80, 90, 60, 70), 400).toList())
        // What doesn't divide goes a px at a time to the first ones.
        assertEquals(listOf(101, 101, 100), tabWidths(intArrayOf(50, 90, 60), 302).toList())
    }

    @Test fun theTabsShareWhatsLeftWhenTheWidestDoesntFitFourTimes() {
        // 4 × 110 = 440 > 400; their own 320 fits: 20 more each.
        assertEquals(listOf(100, 130, 80, 90), tabWidths(intArrayOf(80, 110, 60, 70), 400).toList())
    }

    @Test fun theTabsKeepTheirOwnWidthsWhenTheyDontFit() {
        assertEquals(listOf(80, 110, 60, 70), tabWidths(intArrayOf(80, 110, 60, 70), 300).toList())
        assertTrue(tabWidths(IntArray(0), 300).isEmpty())
    }

    private fun summarised(mode: String = "auto", model: String = "claude-opus-5-5", created: Long = 1_000L, updated: Long = 721_000L, agents: Int = 0, blocked: Int = 0) =
        Chat("00", "s", "s", "p", ChatState.Working, model, mode, "", updated, madeTime = created, busyWorkerCount = agents, blockedCalls = blocked)

    @Test fun theSummarySaysTheModeTheModelAndHowLongItHasRun() {
        val sum = sheetSummary(summarised(), atWork = 0)
        assertEquals("auto", sum.mode)
        assertEquals("Opus 5.5", sum.model)
        // Start to last activity: 12 minutes.
        assertEquals(720_000L, sum.ranMs)
        assertFalse(sum.showsAgents)
        assertFalse(sum.showsBlocked)
    }

    @Test fun theSummaryNamesTheModelAsTheStripDoes() {
        assertEquals("Sonnet 4.5", sheetSummary(summarised(), atWork = 0, model = "Sonnet 4.5").model)
        assertEquals(null, sheetSummary(summarised(model = ""), atWork = 0).model)
    }

    @Test fun theSummaryHasNoTimeWhileTheStartIsUnknown() {
        assertEquals(null, sheetSummary(summarised(created = 0L), atWork = 0).ranMs)
        // A clock that went back: never less than nothing.
        assertEquals(0L, sheetSummary(summarised(created = 900_000L), atWork = 0).ranMs)
    }

    @Test fun theSummaryCountsAgentsAndBlockedCallsOnlyWhenThereAreAny() {
        val sum = sheetSummary(summarised(blocked = 2), atWork = 3)
        assertTrue(sum.showsAgents)
        assertEquals(3, sum.atWork)
        assertTrue(sum.showsBlocked)
        assertEquals(2, sum.blocked)
        assertFalse(sheetSummary(summarised(), atWork = -1).showsAgents)
    }
}
