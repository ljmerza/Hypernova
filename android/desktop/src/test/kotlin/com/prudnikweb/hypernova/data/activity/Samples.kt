package com.prudnikweb.hypernova.data.activity

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/** Hand-made reports for the tests. */
object Samples {
    const val M = 60_000L
    const val H = 3_600_000L
    val today: LocalDate = LocalDate.of(2026, 10, 27) // a Tuesday

    fun noon(d: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Long =
        d.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    val now: Long get() = noon(today)

    /** Thirty days ending [end]; [ms] maps days-before-end to hours worked. */
    fun days(ms: Map<Int, Long> = emptyMap(), end: LocalDate = today, tokens: Long = 2_000_000): JSONArray {
        val a = JSONArray()
        for (back in 29 downTo 0) {
            val m = ms[back] ?: 0
            a.put(
                JSONObject()
                    .put("date", end.minusDays(back.toLong()).toString())
                    .put("timeSpent", m).put("codexTimeSpent", 0).put("elapsedMs", m)
                    .put("units", if (m > 0) tokens else 0).put("chats", if (m > 0) 1 else 0).put("prompted", 0),
            )
        }
        return a
    }

    fun tool(name: String, runs: Long) = JSONObject().put("function", name).put("tally", runs)

    fun project(name: String, ms: Long, tokens: Long = 2_900_000, sessions: Long = 6, path: String = "/srv/$name") =
        JSONObject().put("handle", name).put("location", path).put("timeSpent", ms).put("units", tokens).put("chats", sessions)

    fun agent(ms: Long, tokens: Long = 0, sessions: Long = 0, asked: Long = 0, toolRuns: Long = 0) =
        JSONObject().put("timeSpent", ms).put("units", tokens).put("chats", sessions).put("prompted", asked).put("toolRuns", toolRuns)

    /** A busy week with every part present. */
    fun full(period: String = "last7"): JSONObject = JSONObject()
        .put("span", period)
        .put("periodStart", noon(today.minusDays(6)))
        .put("periodEnd", noon(today.plusDays(1)))
        .put("computedTime", now)
        .put("firstWorkDay", "2025-03-02")
        .put("localCountsSince", noon(today.minusDays(400)))
        .put("timeUse", JSONObject().put("summedMs", 12 * H + 3 * M).put("elapsedMs", 9 * H).put("helperMs", 2 * H))
        .put("unitTotals", JSONObject().put("newUnits", 100_000).put("outUnits", 200_000).put("reusedUnits", 1_500_000).put("cacheStored", 200_000))
        .put("newChats", 3)
        .put("helpersStarted", 4)
        .put("prompted", JSONObject().put("overall", 45).put("viaApp", 12).put("spoken", 3))
        .put("toolRuns", JSONObject().put("overall", 420).put("leaders", JSONArray().put(tool("Bash", 200)).put(tool("Edit", 120)).put(tool("Other", 100))))
        .put("distinctFilesChanged", 64)
        .put("decisions", JSONObject().put("overall", 40).put("onPhone", 25).put("onServer", 15))
        .put("limitsReached", JSONObject().put("shortWindow", 2).put("weeklyWindow", 1).put("modelWindow", 0))
        .put("peakDay", JSONObject().put("date", "2026-10-24").put("timeSpent", 5 * H + 26 * M).put("units", 2_000_000))
        .put("longestRun", JSONObject().put("ref", "r1").put("heading", "Fix the login").put("workspace", "nebrio").put("timeSpent", 3 * H).put("launchTime", now - 5 * H))
        .put("runOfDays", 4)
        .put("workspaces", JSONArray().put(project("nebrio", 5 * H + 26 * M)).put(project("site", 2 * H)).put(project("tools", 30 * M)))
        .put("trailing30", days(mapOf(0 to 2 * H, 1 to 3 * H, 2 to 5 * H + 26 * M, 3 to H)))
        .put("perEngine", JSONObject().put("claude", agent(12 * H + 3 * M)))
        .put("unknownField", "ignored")

    /** Nothing at all happened. */
    fun empty(period: String = "last7"): JSONObject = full(period)
        .put("timeUse", JSONObject().put("summedMs", 0).put("elapsedMs", 0).put("helperMs", 0))
        .put("unitTotals", JSONObject().put("newUnits", 0).put("outUnits", 0).put("reusedUnits", 0).put("cacheStored", 0))
        .put("newChats", 0).put("helpersStarted", 0)
        .put("prompted", JSONObject().put("overall", 0).put("viaApp", 0).put("spoken", 0))
        .put("toolRuns", JSONObject().put("overall", 0).put("leaders", JSONArray()))
        .put("distinctFilesChanged", 0)
        .put("decisions", JSONObject().put("overall", 0).put("onPhone", 0).put("onServer", 0))
        .put("limitsReached", JSONObject().put("shortWindow", 0).put("weeklyWindow", 0).put("modelWindow", 0))
        .put("peakDay", JSONObject.NULL)
        .put("longestRun", JSONObject.NULL)
        .put("runOfDays", 0)
        .put("workspaces", JSONArray())
        .put("trailing30", days())
        .put("perEngine", JSONObject().put("claude", agent(0)))
        .put("localCountsSince", 0)

    fun parse(o: JSONObject): ActivityReport = ReportParser.parse(o.toString())
}
