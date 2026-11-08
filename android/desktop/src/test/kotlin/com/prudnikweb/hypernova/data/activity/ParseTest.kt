package com.prudnikweb.hypernova.data.activity

import com.prudnikweb.hypernova.data.activity.Samples.H
import com.prudnikweb.hypernova.data.activity.Samples.M
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ParseTest {
    @Test fun readsAFullReport() {
        val r = Samples.parse(Samples.full())
        assertEquals(Period.Week, r.period)
        assertEquals(12 * H + 3 * M, r.effort.summedMs)
        assertEquals(2_000_000, r.usage.total)
        assertEquals(1_700_000, r.usage.cache)
        assertEquals(Asked(45, 12, 3), r.asked)
        assertEquals(listOf("Bash", "Edit", "Other"), r.toolRuns.top.map { it.tool })
        assertEquals("2025-03-02", r.firstWorkDay)
        assertEquals("Fix the login", r.longestRun?.title)
        assertEquals(30, r.trailing30.size)
        assertEquals(3, r.projects.size)
        assertNull(r.perAgent.codex)
        assertNull(r.older)
    }

    @Test fun everyPeriodName() {
        for ((wire, p) in listOf("day" to Period.Day, "week" to Period.Week, "month" to Period.Month, "year" to Period.Year, "lifetime" to Period.Lifetime)) {
            assertEquals(p, Samples.parse(Samples.full(wire)).period)
            assertEquals(wire, ReportParser.wireName(p))
        }
    }

    @Test fun optionalPartsMayBeAbsentOrNull() {
        val o = Samples.full()
        o.remove("firstWorkDay"); o.remove("longestRun"); o.put("peakDay", JSONObject.NULL)
        val r = Samples.parse(o)
        assertNull(r.firstWorkDay); assertNull(r.longestRun); assertNull(r.peakDay); assertNull(r.older); assertNull(r.perAgent.codex)
    }

    @Test fun optionalPartsWhenPresent() {
        val o = Samples.full()
        o.getJSONObject("perAgent").put("codex", Samples.agent(H, 10, 1, 2, 3))
        o.put("older", JSONObject().put("from", "2024-01-05").put("firstCountedDay", "2025-03-01").put("sessions", 12).put("toolRuns", 300))
        val r = Samples.parse(o)
        assertEquals(AgentTally(H, 10, 1, 2, 3), r.perAgent.codex)
        assertEquals(Older("2024-01-05", "2025-03-01", 12, 300), r.older)
    }

    @Test fun unknownFieldsAreIgnoredAndWholeDoublesAccepted() {
        val o = Samples.full().put("newField", JSONObject().put("x", 1)).put("newSessions", 3.0)
        o.getJSONObject("effort").put("extra", true)
        assertEquals(3, Samples.parse(o).newSessions)
    }

    @Test fun malformedReports() {
        val bad = listOf(
            "not json",
            "[]",
            "",
            Samples.full().put("period", "fortnight").toString(),
            Samples.full().apply { remove("effort") }.toString(),
            Samples.full().put("newSessions", "three").toString(),
            Samples.full().put("projects", "none").toString(),
            Samples.full().put("peakDay", 5).toString(),
            Samples.full().apply { getJSONObject("usage").remove("fresh") }.toString(),
            Samples.full().apply { getJSONObject("perAgent").remove("claude") }.toString(),
        )
        for (json in bad) {
            assertFailsWith<MalformedReport>(json.take(60)) { ReportParser.parse(json) }
            assertNull(ReportParser.parseOrNull(json))
        }
        assertNotNull(ReportParser.parseOrNull(Samples.full().toString()))
    }
}
