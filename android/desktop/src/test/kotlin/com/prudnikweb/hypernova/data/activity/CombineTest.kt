package com.prudnikweb.hypernova.data.activity

import com.prudnikweb.hypernova.data.activity.Samples.H
import com.prudnikweb.hypernova.data.activity.Samples.M
import org.json.JSONArray
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class CombineTest {
    private val a = Samples.parse(Samples.full())
    private val b = Samples.parse(
        Samples.full()
            .put("computedTime", Samples.now + 5000)
            .put("firstWorkDay", "2024-12-01")
            .put("localCountsSince", Samples.noon(Samples.today.minusDays(500)))
            .put("runOfDays", 1)
            .put("trailing30", Samples.days(mapOf(0 to H)))
            .put("toolRuns", JSONObject().put("overall", 100).put("leaders", JSONArray().put(Samples.tool("Read", 60)).put(Samples.tool("Bash", 40))))
            .put("peakDay", JSONObject().put("date", "2026-10-25").put("timeSpent", 4 * H).put("units", 1))
            .put("longestRun", JSONObject().put("ref", "r2").put("heading", "Big").put("workspace", "site").put("timeSpent", 4 * H).put("launchTime", 0))
            .put("workspaces", JSONArray().put(Samples.project("site", 4 * H, tokens = 100, sessions = 1)).put(Samples.project("site", H, path = "/other/site")))
            .put("perEngine", JSONObject().put("claude", Samples.agent(H, 1, 1, 1, 1)).put("codex", Samples.agent(2 * H, 2, 2, 2, 2)))
            .put("earlierVersions", JSONObject().put("startDay", "2024-02-01").put("firstCountedDay", "2025-01-01").put("chats", 5).put("toolRuns", 50)),
    )

    @Test fun oneReportIsItself() = assertSame(a, Combiner.combine(listOf(a)))

    @Test fun sumsEveryCount() {
        val c = Combiner.combine(listOf(a, b))
        assertEquals(Effort(2 * (12 * H + 3 * M), 18 * H, 4 * H), c.effort)
        assertEquals(Tally(200_000, 400_000, 3_000_000, 400_000), c.usage)
        assertEquals(6, c.newSessions)
        assertEquals(8, c.helpersStarted)
        assertEquals(Asked(90, 24, 6), c.asked)
        assertEquals(520, c.toolRuns.all)
        assertEquals(128, c.distinctFilesChanged)
        assertEquals(Decisions(80, 50, 30), c.decisions)
        assertEquals(Limits(4, 2, 0), c.limitsReached)
    }

    @Test fun earliestAndLatest() {
        val c = Combiner.combine(listOf(a, b))
        assertEquals("2024-12-01", c.firstWorkDay)
        assertEquals(b.localCountsSince, c.localCountsSince)
        assertEquals(Samples.now + 5000, c.lookedAt)
        val noFirst = a.copy(firstWorkDay = null)
        assertEquals("2025-03-02", Combiner.combine(listOf(noFirst, a)).firstWorkDay)
        assertNull(Combiner.combine(listOf(noFirst, noFirst)).firstWorkDay)
    }

    @Test fun toolsMergedByToolWithOtherLast() {
        val c = Combiner.combine(listOf(a, b))
        assertEquals(
            listOf(ToolCount("Bash", 240), ToolCount("Edit", 120), ToolCount("Read", 60), ToolCount("Other", 100)),
            c.toolRuns.top,
        )
    }

    @Test fun toolsBeyondEightFoldIntoOther() {
        val many = (1..10).map { ToolCount("T$it", it * 10L) }
        val merged = Combiner.mergeTools(listOf(many.take(5), many.drop(5) + ToolCount("Other", 7)))
        assertEquals(9, merged.size)
        assertEquals((10 downTo 3).map { "T$it" } + "Other", merged.map { it.tool })
        assertEquals(10L + 20 + 7, merged.last().runs)
        // No "Other" when nothing is left over.
        assertEquals(listOf("A", "B"), Combiner.mergeTools(listOf(listOf(ToolCount("B", 1)), listOf(ToolCount("A", 1)))).map { it.tool })
    }

    @Test fun projectsByNameAndPathMostHoursFirst() {
        val c = Combiner.combine(listOf(a, b))
        assertEquals(
            listOf("site" to "/srv/site", "nebrio" to "/srv/nebrio", "site" to "/other/site", "tools" to "/srv/tools"),
            c.projects.map { it.name to it.path },
        )
        val site = c.projects[0]
        assertEquals(6 * H, site.ms); assertEquals(2_900_100, site.tokens); assertEquals(7, site.sessions)
        val nine = (1..9).map { ProjectShare("p$it", "/p$it", it * H, 0, 0) }
        assertEquals((9 downTo 2).map { "p$it" }, Combiner.mergeProjects(listOf(nine.take(4), nine.drop(4))).map { it.name })
    }

    @Test fun trailingDaysByDate() {
        val other = Samples.parse(Samples.full().put("trailing30", Samples.days(mapOf(0 to H, 29 to H), end = Samples.today.plusDays(1))))
        val c = Combiner.combine(listOf(a, other))
        assertEquals(30, c.trailing30.size)
        assertEquals(Samples.today.plusDays(1).toString(), c.trailing30.last().date)
        assertEquals(Samples.today.minusDays(28).toString(), c.trailing30.first().date)
        assertEquals(H, c.trailing30.last().ms)
        assertEquals(2 * H, c.trailing30[c.trailing30.size - 2].ms) // today, only from a
        val same = Combiner.combine(listOf(a, a))
        assertEquals(4 * H, same.trailing30.last().ms)
        assertEquals(4_000_000, same.trailing30.last().tokens)
        assertEquals(2, same.trailing30.last().sessions)
    }

    @Test fun peakDayIsTheLargestOrTheMergedBest() {
        // a's 5h26m beats b's 4h; the merged best day only ties it, so the server's peak stands.
        assertEquals("2026-10-24", Combiner.combine(listOf(a, b)).peakDay?.date)
        // Merged trailing day (2 × 5h26m on 25 Oct) beats both servers' peaks.
        val c = Combiner.combine(listOf(a, a))
        assertEquals(Samples.today.minusDays(2).toString(), c.peakDay?.date)
        assertEquals(2 * (5 * H + 26 * M), c.peakDay?.ms)
        val none = a.copy(peakDay = null, trailing30 = emptyList())
        assertNull(Combiner.combine(listOf(none, none)).peakDay)
    }

    @Test fun longestRunAndRunOfDays() {
        val c = Combiner.combine(listOf(a, b))
        assertEquals("r2", c.longestRun?.id)
        assertEquals(4, c.runOfDays) // merged trailing30 has a 4-day run
        assertEquals(9, Combiner.combine(listOf(a.copy(runOfDays = 9), b)).runOfDays)
        val gap = Samples.parse(Samples.full().put("trailing30", Samples.days(mapOf(1 to H, 2 to H, 3 to H, 5 to H))).put("runOfDays", 0))
        assertEquals(3, Combiner.combine(listOf(gap, gap)).runOfDays) // today empty: counted to yesterday
        assertEquals(0L, Combiner.runOfDays(emptyList()))
    }

    @Test fun perAgentAndOlder() {
        val c = Combiner.combine(listOf(a, b))
        assertEquals(AgentTally(13 * H + 3 * M, 1, 1, 1, 1), c.perAgent.claude)
        assertEquals(AgentTally(2 * H, 2, 2, 2, 2), c.perAgent.codex)
        assertEquals(Older("2024-02-01", "2025-01-01", 5, 50), c.older)
        val b2 = b.copy(older = Older("2023-06-01", "2025-02-01", 1, 2))
        assertEquals(Older("2023-06-01", "2025-01-01", 6, 52), Combiner.combine(listOf(a, b, b2)).older)
        val ac = Combiner.combine(listOf(a, a))
        assertNull(ac.perAgent.codex)
        assertNull(ac.older)
    }
}
