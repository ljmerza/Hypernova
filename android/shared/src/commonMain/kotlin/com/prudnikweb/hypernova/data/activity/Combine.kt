package com.prudnikweb.hypernova.data.activity

/** Adds several servers' reports for the same period into one. */
object Combiner {
    const val OTHER = "Other"
    const val TOP_TOOLS = 8
    const val TOP_PROJECTS = 8
    const val DAYS = 30

    fun combine(reports: List<ActivityReport>): ActivityReport {
        require(reports.isNotEmpty()) { "nothing to combine" }
        if (reports.size == 1) return reports[0]
        val days = mergeDays(reports.map { it.trailing30 })
        val codexes = reports.mapNotNull { it.perAgent.codex }
        val olders = reports.mapNotNull { it.older }
        return ActivityReport(
            period = reports[0].period,
            periodStart = reports.minOf { it.periodStart },
            periodEnd = reports.maxOf { it.periodEnd },
            lookedAt = reports.maxOf { it.lookedAt },
            firstWorkDay = reports.mapNotNull { it.firstWorkDay }.minOrNull(),
            localCountsSince = reports.minOf { it.localCountsSince },
            effort = reports.map { it.effort }.reduce(Effort::plus),
            usage = reports.map { it.usage }.reduce(Tally::plus),
            newSessions = reports.sumOf { it.newSessions },
            helpersStarted = reports.sumOf { it.helpersStarted },
            asked = reports.map { it.asked }.reduce(Asked::plus),
            toolRuns = ToolRuns(reports.sumOf { it.toolRuns.all }, mergeTools(reports.map { it.toolRuns.top })),
            distinctFilesChanged = reports.sumOf { it.distinctFilesChanged },
            decisions = reports.map { it.decisions }.reduce(Decisions::plus),
            limitsReached = reports.map { it.limitsReached }.reduce(Limits::plus),
            peakDay = peak(reports.mapNotNull { it.peakDay }, days),
            longestRun = reports.mapNotNull { it.longestRun }.maxByOrNull { it.ms },
            runOfDays = maxOf(runOfDays(days), reports.maxOf { it.runOfDays }),
            projects = mergeProjects(reports.map { it.projects }),
            trailing30 = days,
            perAgent = PerAgent(
                claude = reports.map { it.perAgent.claude }.reduce(AgentTally::plus),
                codex = if (codexes.isEmpty()) null else codexes.reduce(AgentTally::plus),
            ),
            older = if (olders.isEmpty()) null else Older(
                from = olders.minOf { it.from },
                firstCountedDay = olders.minOf { it.firstCountedDay },
                sessions = olders.sumOf { it.sessions },
                toolRuns = olders.sumOf { it.toolRuns },
            ),
        )
    }

    /** Sums by tool, keeps the eight busiest (most runs, then by name) and folds the rest, and every "Other", into "Other" at the end. */
    fun mergeTools(lists: List<List<ToolCount>>): List<ToolCount> {
        val sums = LinkedHashMap<String, Long>()
        for (l in lists) for (t in l) sums[t.tool] = (sums[t.tool] ?: 0) + t.runs
        var other = sums.remove(OTHER) ?: 0
        val sorted = sums.entries.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
        val kept = sorted.take(TOP_TOOLS).map { ToolCount(it.key, it.value) }
        other += sorted.drop(TOP_TOOLS).sumOf { it.value }
        return if (other > 0) kept + ToolCount(OTHER, other) else kept
    }

    /** Sums by name plus path and keeps the eight with most hours. */
    fun mergeProjects(lists: List<List<ProjectShare>>): List<ProjectShare> {
        val sums = LinkedHashMap<Pair<String, String>, ProjectShare>()
        for (l in lists) for (p in l) {
            val key = p.name to p.path
            val had = sums[key]
            sums[key] = if (had == null) p else had.copy(ms = had.ms + p.ms, tokens = had.tokens + p.tokens, sessions = had.sessions + p.sessions)
        }
        return sums.values.sortedWith(compareByDescending<ProjectShare> { it.ms }.thenBy { it.name }.thenBy { it.path }).take(TOP_PROJECTS)
    }

    /** Sums by date, oldest first, keeping the latest thirty dates. */
    fun mergeDays(lists: List<List<DayTally>>): List<DayTally> {
        val sums = HashMap<String, DayTally>()
        for (l in lists) for (d in l) sums[d.date] = sums[d.date]?.plus(d) ?: d
        return sums.values.sortedBy { it.date }.takeLast(DAYS)
    }

    /** Consecutive days with work ending today, or ending yesterday when today has none yet. */
    fun runOfDays(days: List<DayTally>): Long {
        var i = days.lastIndex
        if (i >= 0 && days[i].ms <= 0) i--
        var n = 0L
        while (i >= 0 && days[i].ms > 0) { n++; i-- }
        return n
    }

    private fun peak(peaks: List<PeakDay>, days: List<DayTally>): PeakDay? {
        val server = peaks.maxByOrNull { it.ms }
        val best = days.filter { it.ms > 0 }.maxByOrNull { it.ms }?.let { PeakDay(it.date, it.ms, it.tokens) }
        return when {
            server == null -> best
            best != null && best.ms > server.ms -> best
            else -> server
        }
    }
}
