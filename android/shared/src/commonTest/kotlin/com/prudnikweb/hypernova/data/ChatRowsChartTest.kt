package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ChatRowsFixtures.agent
import com.prudnikweb.hypernova.data.ChatRowsFixtures.rows
import com.prudnikweb.hypernova.data.ChatRowsFixtures.tool
import com.prudnikweb.hypernova.data.ChatRowsFixtures.waiting
import org.junit.Assert.*
import org.junit.Test

class ChatRowsChartTest {

    private fun single(e: PostRecord, active: Boolean = true): Post = rows(listOf(e), active = active).single()

    @Test
    fun toolRowCarriesTheEventsChartObject() {
        val chart = chartForTests("rainfall-by-month")
        val e = tool("t-chart-1", "mcp__plots__draw_chart", summary = "monthly rain").copy(chart = chart)
        val row = single(e) as Post.Call
        assertSame(chart, row.chart)
    }

    @Test
    fun toolRowWithoutChartHasNull() {
        val row = single(tool("t-chart-2", "Read", path = "/srv/garden/beds.txt")) as Post.Call
        assertNull(row.chart)
    }

    @Test
    fun failedAndRunningToolRowsCarryTheChartToo() {
        val chart = chartForTests("soil-ph")
        val failed = single(tool("t-chart-3", "Chart", status = "broke", output = "bad series").copy(chart = chart)) as Post.Call
        assertSame(chart, failed.chart)
        assertTrue(failed.broke)
        val running = single(tool("t-chart-4", "Chart", status = "in_flight").copy(chart = chart)) as Post.Call
        assertSame(chart, running.chart)
        assertTrue(running.inFlight)
    }

    @Test
    fun rowsOfEventsAlikeButForChartDifferOnlyInChart() {
        val plain = tool("t-chart-5", "mcp__plots__bar", summary = "seed counts", output = "see localhost:5174")
        val chart = chartForTests("seed-counts")
        val withChart = plain.copy(chart = chart)
        val a = single(plain) as Post.Call
        val b = single(withChart) as Post.Call
        assertNotEquals(a, b)
        assertEquals(a.copy(chart = chart), b)
        assertEquals(a, b.copy(chart = null))
    }

    @Test
    fun differentChartsGiveDifferentRows() {
        val base = tool("t-chart-6", "Chart", summary = "Chart: tomatoes")
        val a = single(base.copy(chart = chartForTests("tomatoes-2025"))) as Post.Call
        val b = single(base.copy(chart = chartForTests("tomatoes-2026"))) as Post.Call
        assertNotEquals(a, b)
        assertEquals(a.copy(chart = b.chart), b)
    }

    @Test
    fun bashEventWithChartGivesTheSameTerminalRow() {
        val plain = tool(
            "t-chart-7", "Bash", input = mapOf("command" to "du -sh compost"), output = "4.0K compost\n",
            exitCode = 0, durationMs = 120,
        )
        val withChart = plain.copy(chart = chartForTests("compost-size"))
        val a = single(plain)
        val b = single(withChart)
        assertTrue(a is Post.Shell)
        assertEquals(a, b)
        val stopped = plain.copy(progress = "in_flight", tookMs = null)
        assertEquals(single(stopped, active = false), single(stopped.copy(chart = chartForTests("x")), active = false))
    }

    @Test
    fun diffEventWithChartGivesTheSameDiffRow() {
        val d = PatchRecord("/srv/garden/plan.md", 1, 1, listOf(ChunkRecord(1, 1, 1, 1, listOf("-kale", "+chard"))))
        val plain = tool("t-chart-8", "Edit", diff = d, path = "/srv/garden/plan.md")
        val a = single(plain)
        val b = single(plain.copy(chart = chartForTests("plan-edits")))
        assertTrue(a is Post.Patch)
        assertEquals(a, b)
    }

    @Test
    fun helperCardIgnoresChart() {
        val board = WorkerBoard(mapOf("ag-9" to agent("ag-9", "call-9")), emptyMap())
        val plain = tool("t-chart-9", "Agent", status = "in_flight", toolUseId = "call-9")
        val a = rows(listOf(plain), board = board).single()
        val b = rows(listOf(plain.copy(chart = chartForTests("helper"))), board = board).single()
        assertTrue(a is Post.WorkerCard)
        assertEquals(a, b)
    }

    @Test
    fun hiddenToolWithChartStillGivesNoRow() {
        val e = tool("t-chart-10", "Bash", status = "in_flight", input = mapOf("command" to "make seeds"))
            .copy(chart = chartForTests("hidden"))
        val out = rows(listOf(e), approvals = mapOf("ap-10" to waiting("ap-10")))
        assertEquals(listOf("approval-ap-10"), out.map { it.rowId })
    }

    @Test
    fun cacheGivesNewChartForNewEventObjectUnderSameId() {
        val cache = Posts.Memo()
        val first = tool("t-chart-11", "Chart", summary = "Chart: harvest")
        val r1 = rows(listOf(first), cache = cache).single() as Post.Call
        assertNull(r1.chart)
        val chart = chartForTests("harvest")
        val second = first.copy(chart = chart)
        val r2 = rows(listOf(second), cache = cache).single() as Post.Call
        assertSame(chart, r2.chart)
        assertNotSame(r1, r2)
        assertSame(r2, rows(listOf(second), cache = cache).single())
        val r3 = rows(listOf(second.copy(chart = null)), cache = cache).single() as Post.Call
        assertNull(r3.chart)
    }
}
