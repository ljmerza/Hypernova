package com.prudnikweb.hypernova.data.activity

/** The span of time a report covers. */
enum class Period { Day, Week, Month, Year, Lifetime }

/** What one server said when asked for a report. */
sealed interface Fetched {
    data class Report(val json: String) : Fetched
    /** This server has no such report: it needs updating. */
    data object TooOld : Fetched
    /** Words to show. */
    data class Failed(val why: String) : Fetched
}

/** One server the page can ask. */
class ActivitySource(val id: String, val name: String, val fetch: suspend (Period) -> Fetched)

data class Tally(val fresh: Long, val written: Long, val cacheRead: Long, val cacheStored: Long) {
    val total: Long get() = fresh + written + cacheRead + cacheStored
    val cache: Long get() = cacheRead + cacheStored
    operator fun plus(o: Tally) = Tally(fresh + o.fresh, written + o.written, cacheRead + o.cacheRead, cacheStored + o.cacheStored)

    companion object { val Zero = Tally(0, 0, 0, 0) }
}

data class Effort(val summedMs: Long, val elapsedMs: Long, val helperMs: Long) {
    operator fun plus(o: Effort) = Effort(summedMs + o.summedMs, elapsedMs + o.elapsedMs, helperMs + o.helperMs)
}

data class Asked(val all: Long, val viaApp: Long, val dictated: Long) {
    operator fun plus(o: Asked) = Asked(all + o.all, viaApp + o.viaApp, dictated + o.dictated)
}

data class ToolCount(val tool: String, val runs: Long)

data class ToolRuns(val all: Long, val top: List<ToolCount>)

data class Decisions(val all: Long, val onPhone: Long, val onServer: Long) {
    operator fun plus(o: Decisions) = Decisions(all + o.all, onPhone + o.onPhone, onServer + o.onServer)
}

data class Limits(val shortWindow: Long, val weeklyWindow: Long, val modelWindow: Long) {
    val total: Long get() = shortWindow + weeklyWindow + modelWindow
    operator fun plus(o: Limits) = Limits(shortWindow + o.shortWindow, weeklyWindow + o.weeklyWindow, modelWindow + o.modelWindow)
}

/** [date] is "YYYY-MM-DD". */
data class PeakDay(val date: String, val ms: Long, val tokens: Long)

data class LongestRun(val id: String, val title: String, val project: String, val ms: Long, val startedAt: Long)

data class ProjectShare(val name: String, val path: String, val ms: Long, val tokens: Long, val sessions: Long)

/** One day of the trailing 30; [date] is "YYYY-MM-DD". */
data class DayTally(
    val date: String, val ms: Long, val codexMs: Long, val elapsedMs: Long,
    val tokens: Long, val sessions: Long, val asked: Long,
) {
    operator fun plus(o: DayTally) = DayTally(
        date, ms + o.ms, codexMs + o.codexMs, elapsedMs + o.elapsedMs,
        tokens + o.tokens, sessions + o.sessions, asked + o.asked,
    )
}

data class AgentTally(val ms: Long, val tokens: Long, val sessions: Long, val asked: Long, val toolRuns: Long) {
    operator fun plus(o: AgentTally) = AgentTally(ms + o.ms, tokens + o.tokens, sessions + o.sessions, asked + o.asked, toolRuns + o.toolRuns)

    companion object { val Zero = AgentTally(0, 0, 0, 0, 0) }
}

data class PerAgent(val claude: AgentTally, val codex: AgentTally?)

/** Totals that survive from before detailed counting began; dates are "YYYY-MM-DD". */
data class Older(val from: String, val firstCountedDay: String, val sessions: Long, val toolRuns: Long)

/** One server's (or several servers' summed) report for one period. */
data class ActivityReport(
    val period: Period,
    val periodStart: Long,
    val periodEnd: Long,
    val lookedAt: Long,
    val firstWorkDay: String?,
    val localCountsSince: Long,
    val effort: Effort,
    val usage: Tally,
    val newSessions: Long,
    val helpersStarted: Long,
    val asked: Asked,
    val toolRuns: ToolRuns,
    val distinctFilesChanged: Long,
    val decisions: Decisions,
    val limitsReached: Limits,
    val peakDay: PeakDay?,
    val longestRun: LongestRun?,
    val runOfDays: Long,
    val projects: List<ProjectShare>,
    val trailing30: List<DayTally>,
    val perAgent: PerAgent,
    val older: Older?,
)
