package com.prudnikweb.hypernova.data.activity

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Thrown when a report can't be read; the page treats it as a failed fetch. */
class MalformedReport(message: String) : Exception(message)

/**
 * Reads a report (in the server's renamed protocol, see NOTES.md "Change 2") tolerantly: unknown fields
 * are ignored, the optional parts (`perEngine.codex`, `earlierVersions`)
 * and the nullable ones (`firstWorkDay`, `peakDay`, `longestRun`) may be absent. Everything else must
 * be there with the right type, or the whole report is malformed.
 */
object ReportParser {
    fun parse(json: String): ActivityReport = try {
        val root = JSONObject(json)
        read(root)
    } catch (e: MalformedReport) {
        throw e
    } catch (e: JSONException) {
        throw MalformedReport(e.message ?: "not JSON")
    } catch (e: RuntimeException) {
        throw MalformedReport(e.message ?: e.toString())
    }

    /** Like [parse], but null instead of throwing. */
    fun parseOrNull(json: String): ActivityReport? = try { parse(json) } catch (_: MalformedReport) { null }

    private fun read(o: JSONObject): ActivityReport {
        val periodName = o.str("span")
        val period = periodOf(periodName) ?: throw MalformedReport("unknown period $periodName")
        val effort = o.obj("timeUse")
        val asked = o.obj("prompted")
        val toolRuns = o.obj("toolRuns")
        val decisions = o.obj("decisions")
        val limits = o.obj("limitsReached")
        val perAgent = o.obj("perEngine")
        return ActivityReport(
            period = period,
            periodStart = o.long("periodStart"),
            periodEnd = o.long("periodEnd"),
            lookedAt = o.long("computedTime"),
            firstWorkDay = o.optStr("firstWorkDay"),
            localCountsSince = o.long("localCountsSince"),
            effort = Effort(effort.long("summedMs"), effort.long("elapsedMs"), effort.long("helperMs")),
            usage = tally(o.obj("unitTotals")),
            newSessions = o.long("newChats"),
            helpersStarted = o.long("helpersStarted"),
            asked = Asked(asked.long("overall"), asked.long("viaApp"), asked.long("spoken")),
            toolRuns = ToolRuns(
                toolRuns.long("overall"),
                toolRuns.arr("leaders").objects().map { ToolCount(it.str("function"), it.long("tally")) },
            ),
            distinctFilesChanged = o.long("distinctFilesChanged"),
            decisions = Decisions(decisions.long("overall"), decisions.long("onPhone"), decisions.long("onServer")),
            limitsReached = Limits(limits.long("shortWindow"), limits.long("weeklyWindow"), limits.long("modelWindow")),
            peakDay = o.optObj("peakDay")?.let { PeakDay(it.str("date"), it.long("timeSpent"), it.long("units")) },
            longestRun = o.optObj("longestRun")?.let {
                LongestRun(it.str("ref"), it.str("heading"), it.str("workspace"), it.long("timeSpent"), it.long("launchTime"))
            },
            runOfDays = o.long("runOfDays"),
            projects = o.arr("workspaces").objects().map {
                ProjectShare(it.str("handle"), it.str("location"), it.long("timeSpent"), it.long("units"), it.long("chats"))
            },
            trailing30 = o.arr("trailing30").objects().map {
                DayTally(
                    it.str("date"), it.long("timeSpent"), it.long("codexTimeSpent"), it.long("elapsedMs"),
                    it.long("units"), it.long("chats"), it.long("prompted"),
                )
            },
            perAgent = PerAgent(agent(perAgent.obj("claude")), perAgent.optObj("codex")?.let(::agent)),
            older = o.optObj("earlierVersions")?.let {
                Older(it.str("startDay"), it.str("firstCountedDay"), it.long("chats"), it.long("toolRuns"))
            },
        )
    }

    /** The server's word for a period, or null for any other word (including the words used before the rename). */
    fun periodOf(wire: String): Period? = when (wire) {
        "today" -> Period.Day
        "last7" -> Period.Week
        "last30" -> Period.Month
        "sinceJanuary" -> Period.Year
        "lifetime" -> Period.Lifetime
        else -> null
    }

    /** The word the server uses for [p], in its answers and when asked. */
    fun wireName(p: Period): String = when (p) {
        Period.Day -> "today"
        Period.Week -> "last7"
        Period.Month -> "last30"
        Period.Year -> "sinceJanuary"
        Period.Lifetime -> "lifetime"
    }

    private fun tally(o: JSONObject) =
        Tally(o.long("newUnits"), o.long("outUnits"), o.long("reusedUnits"), o.long("cacheStored"))

    private fun agent(o: JSONObject) =
        AgentTally(o.long("timeSpent"), o.long("units"), o.long("chats"), o.long("prompted"), o.long("toolRuns"))

    private fun JSONObject.need(k: String): Any {
        if (!has(k) || isNull(k)) throw MalformedReport("missing $k")
        return get(k)
    }

    private fun JSONObject.long(k: String): Long {
        val v = need(k) as? Number ?: throw MalformedReport("$k is not a number")
        val d = v.toDouble()
        if (d.isNaN() || d.isInfinite()) throw MalformedReport("$k is not a finite number")
        return if (v is Long || v is Int) v.toLong() else Math.round(d)
    }

    private fun JSONObject.str(k: String): String = need(k) as? String ?: throw MalformedReport("$k is not text")

    private fun JSONObject.obj(k: String): JSONObject = need(k) as? JSONObject ?: throw MalformedReport("$k is not an object")

    private fun JSONObject.arr(k: String): JSONArray = need(k) as? JSONArray ?: throw MalformedReport("$k is not a list")

    private fun JSONObject.optStr(k: String): String? =
        if (!has(k) || isNull(k)) null else get(k) as? String ?: throw MalformedReport("$k is not text")

    private fun JSONObject.optObj(k: String): JSONObject? =
        if (!has(k) || isNull(k)) null else get(k) as? JSONObject ?: throw MalformedReport("$k is not an object")

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map {
        get(it) as? JSONObject ?: throw MalformedReport("list item is not an object")
    }
}
