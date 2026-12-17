package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fold on a session's row (data/AgentFold.kt): which rows are open, how many agents a session has, and what a shut one hides. */
class AgentFoldTest {
    private class Map : KeyValue {
        val m = HashMap<String, String>()
        override fun get(key: String): String? = m[key]
        override fun put(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value }
    }

    private enum class G { Working, Done }

    private fun s(id: String, name: String = id, by: String? = null, stage: ChatStage = ChatStage.Resting, busy: Int = 0) = Chat(
        tag = id.take(2), ref = id, name = name, workspace = "p", condition = ChatState.Resting, llm = "opus", permissionLevel = "default",
        busyWith = "", touchedTime = 0L, stage = stage, busyWorkerCount = busy,
        isolation = by?.let { Isolation(Isolation.INTERNET, emptyList(), startedBy = it) },
    )

    private fun agent(id: String, progress: String = "in_flight", launched: Long = 1_000L, closed: Long? = null, caption: String = id) = WorkerRecord(
        ref = id, chatRef = "main", callRef = null, parentWorkerRef = null, pipelineRef = null, stage = null, caption = caption, variety = "general-purpose",
        llm = null, detached = false, progress = progress, busyWith = null, launchTime = launched, closeTime = closed, recentTime = closed ?: launched,
        units = null, callCount = null, finalWords = null,
    )

    private fun board(vararg a: WorkerRecord) = WorkerBoard(a.associateBy { it.ref }, emptyMap())

    // ═══ What's remembered ════════════════════════════════════════════════════════════════════════

    @Test fun everythingIsShutUntilARowIsOpened() {
        assertEquals(emptySet<String>(), AgentFolds.open(Map(), "vega"))
    }

    @Test fun aRowOpensAndShutsAndTheOthersStayAsTheyWere() {
        val kv = Map()
        assertEquals(setOf("s1"), AgentFolds.toggle(kv, "vega", "s1"))
        assertEquals(setOf("s1", "s2"), AgentFolds.toggle(kv, "vega", "s2"))
        assertEquals(setOf("s2"), AgentFolds.toggle(kv, "vega", "s1"))
        assertEquals(setOf("s2"), AgentFolds.open(kv, "vega"))
    }

    @Test fun whatIsKeptIsKeptForTheNextTimeTheAppRuns() {
        val kv = Map()
        AgentFolds.toggle(kv, "vega", "s1")
        // A new reader of the same storage: what a restart is.
        assertEquals(setOf("s1"), AgentFolds.open(kv, "vega"))
    }

    @Test fun eachServerKeepsItsOwn() {
        val kv = Map()
        AgentFolds.toggle(kv, "vega", "s1")
        assertEquals(emptySet<String>(), AgentFolds.open(kv, "altair"))
    }

    @Test fun nothingIsKeptWhenEveryRowIsShut() {
        val kv = Map()
        AgentFolds.toggle(kv, "vega", "s1")
        AgentFolds.toggle(kv, "vega", "s1")
        assertTrue(kv.m.isEmpty())
    }

    @Test fun theOldestOpenRowsAreForgottenPastTheCap() {
        val kv = Map()
        for (i in 1..AgentFolds.MOST + 5) AgentFolds.toggle(kv, "vega", "s$i")
        val open = AgentFolds.open(kv, "vega")
        assertEquals(AgentFolds.MOST, open.size)
        assertFalse("s1" in open)
        assertTrue("s${AgentFolds.MOST + 5}" in open)
    }

    // ═══ How many agents a session has ════════════════════════════════════════════════════════════

    @Test fun anOldServerAndNoBoardMeansNone() {
        // No busyWorkerCount on the wire is 0 (WireRecords), and a board never loaded is empty.
        val a = agentsOf(s("m"), WorkerBoard.Nothing)
        assertEquals(0, a.count)
        assertTrue(a.rows.isEmpty())
    }

    @Test fun theListKnowsHowManyRunBeforeTheBoardIsHere() {
        val a = agentsOf(s("m", busy = 2), WorkerBoard.Nothing)
        assertEquals(2, a.count)
        assertTrue("nothing to list until it's fetched", a.rows.isEmpty())
    }

    @Test fun theBoardCountsOnceItIsHereFinishedOnesToo() {
        val b = board(agent("a1"), agent("a2", "finished", closed = 5_000L), agent("a3", "broke", closed = 6_000L))
        val a = agentsOf(s("m", busy = 1), b)
        assertEquals(3, a.count)
        assertEquals(listOf("a1", "a3", "a2"), a.rows.map { it.ref })
    }

    @Test fun runningOnesFirstOldestFirstThenTheLatestEndedNewestFirstAndNotMoreThanFive() {
        val ended = (1..7).map { agent("e$it", "finished", launched = 100L * it, closed = 1_000L + it) }
        val b = board(agent("r2", launched = 2_000L), agent("r1", launched = 1_500L), *ended.toTypedArray())
        val a = agentsOf(s("m"), b)
        assertEquals(listOf("r1", "r2", "e7", "e6", "e5", "e4", "e3"), a.rows.map { it.ref })
        assertEquals(7, a.count)
    }

    @Test fun aSessionThatEndedHasNoRunningCount() {
        val a = agentsOf(s("m", stage = ChatStage.Over, busy = 3), WorkerBoard.Nothing)
        assertEquals(0, a.count)
    }

    // ═══ The rows ═════════════════════════════════════════════════════════════════════════════════

    private fun rowsOf(list: List<Chat>, agents: kotlin.collections.Map<String, SessionAgents> = emptyMap(), open: Set<String> = emptySet(), searching: Boolean = false) =
        foldedRows(
            familyRows(
                listOf(G.Done to list.sortedBy { it.name }), compareBy { it.name }, { false }, { it },
                starterOf = { c -> starterOf(c, find = { id -> list.firstOrNull { it.ref == id } }) },
            ),
            key = { it.ref }, agentsOf = { agents[it.ref] ?: SessionAgents.None }, open = { it in open }, searching = searching,
        )

    private fun read(rows: List<Pair<G, List<FoldedRow<Chat>>>>) = rows.joinToString(" | ") { (g, r) ->
        "$g: " + r.joinToString(", ") { f ->
            (if (f.row.under) (if (f.row.goesOn) "├ " else "└ ") else "") + f.row.item.name + (if (f.folds) " [${f.count}${if (f.open) " open" else ""}]" else "")
        }
    }

    private val family = listOf(s("a"), s("m", "main"), s("k1", "kid1", by = "m"), s("k2", "kid2", by = "m"), s("z"))

    @Test fun aShutRowShowsOnlyItsMarkWithTheCount() {
        assertEquals("Done: a, main [2], z", read(rowsOf(family)))
    }

    @Test fun anOpenRowShowsItsIsolatedSessionsAsTheyAreToday() {
        assertEquals("Done: a, main [2 open], ├ kid1, └ kid2, z", read(rowsOf(family, open = setOf("m"))))
    }

    @Test fun theCountAddsClaudeCodesAgentsToTheIsolatedSessions() {
        val three = SessionAgents(listOf(), 3)
        assertEquals("Done: a, main [5], z", read(rowsOf(family, mapOf("m" to three))))
    }

    @Test fun aSessionWithAgentsOnlyHasAMarkToo() {
        val one = agentsOf(s("a", busy = 1), WorkerBoard.Nothing)
        assertEquals("Done: a [1], main [2], z", read(rowsOf(family, mapOf("a" to one))))
    }

    @Test fun anOpenRowHandsOverItsAgentsToBeDrawnBelowIt() {
        val some = agentsOf(s("m"), board(agent("x1"), agent("x2")))
        val rows = rowsOf(family, mapOf("m" to some), open = setOf("m"))
        assertEquals("Done: a, main [4 open], ├ kid1, └ kid2, z", read(rows))
        assertEquals(listOf("x1", "x2"), rows[0].second[1].agents.map { it.ref })
    }

    @Test fun anIsolatedSessionWithAgentsOfItsOwnHasItsOwnMark() {
        val own = agentsOf(s("k1"), board(agent("y1")))
        assertEquals("Done: a, main [2 open], ├ kid1 [1], └ kid2, z", read(rowsOf(family, mapOf("k1" to own), open = setOf("m"))))
        // Shut, it is hidden with its starter, and the starter's count is what's under it, its agents' not added.
        assertEquals("Done: a, main [2], z", read(rowsOf(family, mapOf("k1" to own))))
    }

    @Test fun whatWasFetchedForASessionNeverOpenedCountsAndListsToo() {
        val got = listOf(agent("f1"), agent("f2", "finished", closed = 3_000L))
        val a = agentsOf(s("m"), WorkerBoard.Nothing, got)
        assertEquals(listOf("f1", "f2"), a.rows.map { it.ref })
        assertEquals(2, a.count)
    }

    @Test fun theBoardsOwnAgentWinsOverTheFetchedOneOfTheSameId() {
        val a = agentsOf(s("m"), board(agent("f1", "finished", closed = 9_000L)), listOf(agent("f1")))
        assertEquals(1, a.rows.size)
        assertEquals(WorkerState.Finished, a.rows[0].condition)
    }

    @Test fun aShutRowHandsOverNoAgentRows() {
        val some = agentsOf(s("m"), board(agent("x1")))
        assertTrue(rowsOf(family, mapOf("m" to some))[0].second.all { it.agents.isEmpty() })
    }

    @Test fun aSearchShowsWhatItFoundWithNoMarksAndNoAgents() {
        val some = agentsOf(s("m"), board(agent("x1")))
        assertEquals("Done: a, main, ├ kid1, └ kid2, z", read(rowsOf(family, mapOf("m" to some), searching = true)))
    }

    @Test fun aGroupKeepsItsStartersSoNeverEndsUpEmptyByTheFold() {
        val rows = rowsOf(listOf(s("m", "main"), s("k", "kid", by = "m")))
        assertEquals(1, rows.size)
        assertEquals(1, rows[0].second.size)
    }
}
