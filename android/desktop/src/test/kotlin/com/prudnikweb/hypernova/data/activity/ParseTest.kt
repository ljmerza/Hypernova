package com.prudnikweb.hypernova.data.activity

import com.prudnikweb.hypernova.data.activity.Samples.H
import com.prudnikweb.hypernova.data.activity.Samples.M
import org.json.JSONArray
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
        for ((wire, p) in listOf(
            "today" to Period.Day, "last7" to Period.Week, "last30" to Period.Month,
            "sinceJanuary" to Period.Year, "lifetime" to Period.Lifetime,
        )) {
            assertEquals(p, Samples.parse(Samples.full(wire)).period)
            assertEquals(p, ReportParser.periodOf(wire))
            assertEquals(wire, ReportParser.wireName(p))
        }
    }

    @Test fun oldPeriodWordsAreUnknownWords() {
        for (old in listOf("day", "week", "month", "year")) {
            assertNull(ReportParser.periodOf(old), old)
            assertFailsWith<MalformedReport>(old) { Samples.parse(Samples.full(old)) }
        }
        // What the page asks the server for never uses an old word.
        val sent = Period.entries.map(ReportParser::wireName)
        assertEquals(listOf("today", "last7", "last30", "sinceJanuary", "lifetime"), sent)
    }

    @Test fun theOldPeriodKeyIsNotRead() {
        val o = Samples.full().apply { remove("span") }.put("period", "last7")
        assertFailsWith<MalformedReport> { Samples.parse(o) }
    }

    @Test fun anAnswerWithOnlyTheOldNamesIsNotAReport() {
        val old = oldNames(Samples.full()).put("period", "week")
        assertFailsWith<MalformedReport> { ReportParser.parse(old.toString()) }
        assertNull(ReportParser.parseOrNull(old.toString()))
        // Even with the new period word, the other old keys still aren't read.
        assertNull(ReportParser.parseOrNull(oldNames(Samples.full()).put("span", "last7").toString()))
    }

    @Test fun eachRenamedKeyUnderItsOldNameIsMissing() {
        // Required keys, as path to the object holding them, new name and old name.
        val renamed = listOf(
            Pair(listOf<String>(), "computedTime" to "lookedAt"),
            Pair(listOf<String>(), "timeUse" to "effort"),
            Pair(listOf<String>(), "unitTotals" to "usage"),
            Pair(listOf<String>(), "newChats" to "newSessions"),
            Pair(listOf<String>(), "prompted" to "asked"),
            Pair(listOf<String>(), "perEngine" to "perAgent"),
            Pair(listOf<String>(), "workspaces" to "projects"),
            Pair(listOf("prompted"), "overall" to "all"),
            Pair(listOf("prompted"), "spoken" to "dictated"),
            Pair(listOf("decisions"), "overall" to "all"),
            Pair(listOf("toolRuns"), "overall" to "all"),
            Pair(listOf("toolRuns"), "leaders" to "top"),
            Pair(listOf("unitTotals"), "newUnits" to "fresh"),
            Pair(listOf("unitTotals"), "outUnits" to "written"),
            Pair(listOf("unitTotals"), "reusedUnits" to "cacheRead"),
            Pair(listOf("peakDay"), "timeSpent" to "ms"),
            Pair(listOf("peakDay"), "units" to "tokens"),
            Pair(listOf("longestRun"), "ref" to "id"),
            Pair(listOf("longestRun"), "heading" to "title"),
            Pair(listOf("longestRun"), "workspace" to "project"),
            Pair(listOf("longestRun"), "timeSpent" to "ms"),
            Pair(listOf("longestRun"), "launchTime" to "startedAt"),
            Pair(listOf("perEngine", "claude"), "timeSpent" to "ms"),
            Pair(listOf("perEngine", "claude"), "units" to "tokens"),
            Pair(listOf("perEngine", "claude"), "chats" to "sessions"),
            Pair(listOf("perEngine", "claude"), "prompted" to "asked"),
        )
        for ((path, names) in renamed) {
            val (new, old) = names
            val o = Samples.full()
            val holder = path.fold(o) { at, k -> at.getJSONObject(k) }
            holder.put(old, holder.get(new)); holder.remove(new)
            assertFailsWith<MalformedReport>("$path $old") { Samples.parse(o) }
        }
        // Inside lists: a project, a day, a tool.
        val inLists = listOf(
            Triple("workspaces", "handle", "name"), Triple("workspaces", "location", "path"),
            Triple("workspaces", "timeSpent", "ms"), Triple("workspaces", "units", "tokens"), Triple("workspaces", "chats", "sessions"),
            Triple("trailing30", "timeSpent", "ms"), Triple("trailing30", "codexTimeSpent", "codexMs"),
            Triple("trailing30", "units", "tokens"), Triple("trailing30", "chats", "sessions"), Triple("trailing30", "prompted", "asked"),
        )
        for ((list, new, old) in inLists) {
            val o = Samples.full()
            val item = o.getJSONArray(list).getJSONObject(0)
            item.put(old, item.get(new)); item.remove(new)
            assertFailsWith<MalformedReport>("$list $old") { Samples.parse(o) }
        }
        for ((new, old) in listOf("function" to "tool", "tally" to "runs")) {
            val o = Samples.full()
            val item = o.getJSONObject("toolRuns").getJSONArray("leaders").getJSONObject(0)
            item.put(old, item.get(new)); item.remove(new)
            assertFailsWith<MalformedReport>("tool $old") { Samples.parse(o) }
        }
    }

    @Test fun earlierVersionsUnderItsNewNamesOnly() {
        val older = JSONObject().put("startDay", "2024-01-05").put("firstCountedDay", "2025-03-01").put("chats", 12).put("toolRuns", 300)
        assertEquals(Older("2024-01-05", "2025-03-01", 12, 300), Samples.parse(Samples.full().put("earlierVersions", older)).older)
        // Under its old name the optional part is simply not there.
        assertNull(Samples.parse(Samples.full().put("older", older)).older)
        // Its own keys under their old names are malformed, as any missing required key is.
        val oldInside = JSONObject().put("from", "2024-01-05").put("firstCountedDay", "2025-03-01").put("chats", 12).put("toolRuns", 300)
        assertFailsWith<MalformedReport> { Samples.parse(Samples.full().put("earlierVersions", oldInside)) }
        val oldSessions = JSONObject().put("startDay", "2024-01-05").put("firstCountedDay", "2025-03-01").put("sessions", 12).put("toolRuns", 300)
        assertFailsWith<MalformedReport> { Samples.parse(Samples.full().put("earlierVersions", oldSessions)) }
    }

    @Test fun keptNamesAreReadAsBefore() {
        val r = Samples.parse(Samples.full())
        assertEquals(Samples.noon(Samples.today.minusDays(6)), r.periodStart)
        assertEquals(Limits(2, 1, 0), r.limitsReached)
        assertEquals(Decisions(40, 25, 15), r.decisions)
        assertEquals(64, r.distinctFilesChanged)
        assertEquals(4, r.runOfDays)
        assertEquals(200_000, r.usage.cacheStored)
        assertEquals(Effort(12 * H + 3 * M, 9 * H, 2 * H), r.effort)
        assertEquals(PeakDay("2026-10-24", 5 * H + 26 * M, 2_000_000), r.peakDay)
        assertEquals(LongestRun("r1", "Fix the login", "nebrio", 3 * H, Samples.now - 5 * H), r.longestRun)
        assertEquals(ProjectShare("nebrio", "/srv/nebrio", 5 * H + 26 * M, 2_900_000, 6), r.projects[0])
        assertEquals(DayTally(Samples.today.toString(), 2 * H, 0, 2 * H, 2_000_000, 1, 0), r.trailing30.last())
        assertEquals(ToolCount("Bash", 200), r.toolRuns.top[0])
        assertEquals(12 * H + 3 * M, r.perAgent.claude.ms)
    }

    /** Puts every key of [o] (deeply) back under the name it had before the rename. */
    private fun oldNames(o: JSONObject): JSONObject {
        val back = mapOf(
            "span" to "period", "computedTime" to "lookedAt", "timeUse" to "effort", "unitTotals" to "usage",
            "newChats" to "newSessions", "prompted" to "asked", "perEngine" to "perAgent", "workspaces" to "projects",
            "earlierVersions" to "older", "overall" to "all", "spoken" to "dictated", "leaders" to "top",
            "function" to "tool", "tally" to "runs", "newUnits" to "fresh", "outUnits" to "written",
            "reusedUnits" to "cacheRead", "ref" to "id", "heading" to "title", "workspace" to "project",
            "timeSpent" to "ms", "launchTime" to "startedAt", "units" to "tokens", "chats" to "sessions",
            "handle" to "name", "location" to "path", "codexTimeSpent" to "codexMs", "startDay" to "from",
        )
        fun conv(v: Any?): Any? = when (v) {
            is JSONObject -> JSONObject().also { out -> for (k in v.keys()) out.put(back[k] ?: k, conv(v.get(k))) }
            is JSONArray -> JSONArray().also { out -> for (i in 0 until v.length()) out.put(conv(v.get(i))) }
            else -> v
        }
        return conv(o) as JSONObject
    }

    @Test fun optionalPartsMayBeAbsentOrNull() {
        val o = Samples.full()
        o.remove("firstWorkDay"); o.remove("longestRun"); o.put("peakDay", JSONObject.NULL)
        val r = Samples.parse(o)
        assertNull(r.firstWorkDay); assertNull(r.longestRun); assertNull(r.peakDay); assertNull(r.older); assertNull(r.perAgent.codex)
    }

    @Test fun optionalPartsWhenPresent() {
        val o = Samples.full()
        o.getJSONObject("perEngine").put("codex", Samples.agent(H, 10, 1, 2, 3))
        o.put("earlierVersions", JSONObject().put("startDay", "2024-01-05").put("firstCountedDay", "2025-03-01").put("chats", 12).put("toolRuns", 300))
        val r = Samples.parse(o)
        assertEquals(AgentTally(H, 10, 1, 2, 3), r.perAgent.codex)
        assertEquals(Older("2024-01-05", "2025-03-01", 12, 300), r.older)
    }

    @Test fun unknownFieldsAreIgnoredAndWholeDoublesAccepted() {
        val o = Samples.full().put("newField", JSONObject().put("x", 1)).put("newChats", 3.0)
        o.getJSONObject("timeUse").put("extra", true)
        assertEquals(3, Samples.parse(o).newSessions)
    }

    @Test fun malformedReports() {
        val bad = listOf(
            "not json",
            "[]",
            "",
            Samples.full().put("span", "fortnight").toString(),
            Samples.full().apply { remove("timeUse") }.toString(),
            Samples.full().put("newChats", "three").toString(),
            Samples.full().put("workspaces", "none").toString(),
            Samples.full().put("peakDay", 5).toString(),
            Samples.full().apply { getJSONObject("unitTotals").remove("newUnits") }.toString(),
            Samples.full().apply { getJSONObject("perEngine").remove("claude") }.toString(),
        )
        for (json in bad) {
            assertFailsWith<MalformedReport>(json.take(60)) { ReportParser.parse(json) }
            assertNull(ReportParser.parseOrNull(json))
        }
        assertNotNull(ReportParser.parseOrNull(Samples.full().toString()))
    }
}
