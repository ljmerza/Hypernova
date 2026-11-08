package com.prudnikweb.hypernova.data.activity

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Thrown when a report can't be read; the page treats it as a failed fetch. */
class MalformedReport(message: String) : Exception(message)

/**
 * Reads a report tolerantly: unknown fields are ignored, the optional parts (`perAgent.codex`, `older`)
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
        val periodName = o.str("period")
        val period = periodOf(periodName) ?: throw MalformedReport("unknown period $periodName")
        val effort = o.obj("effort")
        val asked = o.obj("asked")
        val toolRuns = o.obj("toolRuns")
        val decisions = o.obj("decisions")
        val limits = o.obj("limitsReached")
        val perAgent = o.obj("perAgent")
        return ActivityReport(
            period = period,
            periodStart = o.long("periodStart"),
            periodEnd = o.long("periodEnd"),
            lookedAt = o.long("lookedAt"),
            firstWorkDay = o.optStr("firstWorkDay"),
            localCountsSince = o.long("localCountsSince"),
            effort = Effort(effort.long("summedMs"), effort.long("elapsedMs"), effort.long("helperMs")),
            usage = tally(o.obj("usage")),
            newSessions = o.long("newSessions"),
            helpersStarted = o.long("helpersStarted"),
            asked = Asked(asked.long("all"), asked.long("viaApp"), asked.long("dictated")),
            toolRuns = ToolRuns(
                toolRuns.long("all"),
                toolRuns.arr("top").objects().map { ToolCount(it.str("tool"), it.long("runs")) },
            ),
            distinctFilesChanged = o.long("distinctFilesChanged"),
            decisions = Decisions(decisions.long("all"), decisions.long("onPhone"), decisions.long("onServer")),
            limitsReached = Limits(limits.long("shortWindow"), limits.long("weeklyWindow"), limits.long("modelWindow")),
            peakDay = o.optObj("peakDay")?.let { PeakDay(it.str("date"), it.long("ms"), it.long("tokens")) },
            longestRun = o.optObj("longestRun")?.let {
                LongestRun(it.str("id"), it.str("title"), it.str("project"), it.long("ms"), it.long("startedAt"))
            },
            runOfDays = o.long("runOfDays"),
            projects = o.arr("projects").objects().map {
                ProjectShare(it.str("name"), it.str("path"), it.long("ms"), it.long("tokens"), it.long("sessions"))
            },
            trailing30 = o.arr("trailing30").objects().map {
                DayTally(
                    it.str("date"), it.long("ms"), it.long("codexMs"), it.long("elapsedMs"),
                    it.long("tokens"), it.long("sessions"), it.long("asked"),
                )
            },
            perAgent = PerAgent(agent(perAgent.obj("claude")), perAgent.optObj("codex")?.let(::agent)),
            older = o.optObj("older")?.let {
                Older(it.str("from"), it.str("firstCountedDay"), it.long("sessions"), it.long("toolRuns"))
            },
        )
    }

    fun periodOf(wire: String): Period? = when (wire) {
        "day" -> Period.Day
        "week" -> Period.Week
        "month" -> Period.Month
        "year" -> Period.Year
        "lifetime" -> Period.Lifetime
        else -> null
    }

    fun wireName(p: Period): String = when (p) {
        Period.Day -> "day"
        Period.Week -> "week"
        Period.Month -> "month"
        Period.Year -> "year"
        Period.Lifetime -> "lifetime"
    }

    private fun tally(o: JSONObject) = Tally(o.long("fresh"), o.long("written"), o.long("cacheRead"), o.long("cacheStored"))

    private fun agent(o: JSONObject) =
        AgentTally(o.long("ms"), o.long("tokens"), o.long("sessions"), o.long("asked"), o.long("toolRuns"))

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
