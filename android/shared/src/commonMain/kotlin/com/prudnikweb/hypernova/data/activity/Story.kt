package com.prudnikweb.hypernova.data.activity

import androidx.compose.runtime.Immutable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A run of text; [strong] runs are the important figures, drawn in ink. */
@Immutable
data class Bit(val text: String, val strong: Boolean = false)

@Immutable
data class Line(val bits: List<Bit>) {
    val text: String get() = bits.joinToString("") { it.text }

    companion object {
        fun of(vararg bits: Bit) = Line(bits.toList())
    }
}

/** One paragraph: what is drawn, and what a screen reader says for it. */
@Immutable
data class Paragraph(val line: Line, val spoken: String) {
    val text: String get() = line.text
}

@Immutable
data class Headline(
    /** The large figure, drawn with [Words.exact]; 0 when nothing ran. */
    val durationMs: Long,
    /** The smaller figures beside it: "10 sessions", "4.2M tokens". */
    val figures: List<String>,
    /** "Claude 5h 10m and Codex 1h 20m." when both agents worked. */
    val split: String?,
    /** "Nothing ran this week." */
    val nothing: String?,
    val spoken: String,
)

/** One day of the trailing 30, shared by both day charts. */
@Immutable
data class ChartDay(
    val date: LocalDate?,
    val ms: Long,
    val tokens: Long,
    val isToday: Boolean,
    /** "Tue 27 Oct: 5h 26m and 2M tokens." */
    val line: String,
    val spoken: String,
)

/** One bar chart over [Days.days]: [fractions] are bar heights from 0 to 1. */
@Immutable
data class DayChart(val title: String, val fractions: List<Float>, val summary: String)

@Immutable
data class Days(val days: List<ChartDay>, val hours: DayChart, val tokens: DayChart?)

/** A row of a bar list: label, bar, and the exact value at the right. */
@Immutable
data class BarRow(
    val label: String,
    /** 0 to 1, scaled to the list's largest. */
    val fraction: Float,
    val value: String,
    /** Under the label, in small; null for none. */
    val detail: String?,
    val emphasised: Boolean,
    val spoken: String,
)

@Immutable
data class BarList(val title: String, val rows: List<BarRow>)

/** One part of a split bar, with its amount for the legend. */
@Immutable
data class Segment(val label: String, val amount: Long, val value: String)

@Immutable
data class Split(val segments: List<Segment>, val spoken: String)

@Immutable
data class TokenMix(val split: Split, val cacheNote: String?)

@Immutable
data class TimePart(val bars: BarList, val helpersNote: String?)

/** "Asked 45" and its split. */
@Immutable
data class YouRow(val label: String, val total: String, val split: Split, val spoken: String)

@Immutable
data class YouPart(val rows: List<YouRow>, val edited: String?)

/** Everything the report shows, worked out once per answer. Absent parts are null or empty. */
@Immutable
data class Story(
    val headline: Headline,
    val days: Days,
    /** "Busiest: Sat 10 Oct, 5h 26m"; never for Today. */
    val peak: Paragraph?,
    val projects: BarList?,
    val tokenMix: TokenMix?,
    val tools: BarList?,
    val time: TimePart?,
    val agents: Split?,
    val you: YouPart?,
    /** The longest session; the run and limits. */
    val sentences: List<Paragraph>,
    val notes: List<Paragraph>,
)

/** Turns a report into what the page shows. */
object StoryWriter {
    fun write(
        r: ActivityReport,
        period: Period,
        combined: Boolean,
        serverName: String,
        zone: ZoneId,
        today: LocalDate,
    ): Story {
        val worked = r.effort.summedMs > 0
        return Story(
            headline = headline(r, period),
            // With no work, the "nothing ran" sentence and the hours chart are all there is.
            days = days(r.trailing30, today).let { if (worked) it else it.copy(tokens = null) },
            peak = if (period == Period.Day || !worked) null else peak(r.peakDay, today),
            projects = if (worked) projects(r.projects) else null,
            tokenMix = if (worked) tokenMix(r.usage) else null,
            tools = if (worked) tools(r.toolRuns) else null,
            time = if (worked) time(r) else null,
            agents = if (worked) agents(r.perAgent) else null,
            you = if (worked) you(r) else null,
            sentences = if (worked) listOfNotNull(longest(r.longestRun), runs(r.runOfDays, r.limitsReached)) else emptyList(),
            notes = notes(r, period, combined, serverName, zone, today),
        )
    }

    private fun strong(s: String) = Bit(s, true)
    private fun plain(s: String) = Bit(s)
    private fun fraction(v: Long, max: Long) = if (max <= 0 || v <= 0) 0f else (v.toDouble() / max).toFloat().coerceIn(0f, 1f)

    // 1. Headline
    fun headline(r: ActivityReport, period: Period): Headline {
        val ms = r.effort.summedMs
        if (ms <= 0) {
            val n = Words.nothingRan(period)
            return Headline(0, emptyList(), null, n, n)
        }
        val figures = listOfNotNull(
            r.newSessions.takeIf { it > 0 }?.let(Words::sessions),
            r.usage.total.takeIf { it > 0 }?.let(Words::tokens),
        )
        val spokenFigures = listOfNotNull(
            r.newSessions.takeIf { it > 0 }?.let(Words::sessions),
            r.usage.total.takeIf { it > 0 }?.let(Words::tokensSpoken),
        )
        val claudeMs = r.perAgent.claude.ms
        val codexMs = r.perAgent.codex?.ms ?: 0
        val both = claudeMs > 0 && codexMs > 0
        val split = if (both) Words.agentSplit(Words.exact(claudeMs), Words.exact(codexMs)) else null
        val spoken = Words.headlineSpoken(Words.exactSpoken(ms), spokenFigures) +
            if (both) " " + Words.agentSplit(Words.exactSpoken(claudeMs), Words.exactSpoken(codexMs)) else ""
        return Headline(ms, figures, split, null, spoken)
    }

    // 2–3. Day charts
    fun days(input: List<DayTally>, today: LocalDate): Days {
        val known = input.sortedBy { it.date }.takeLast(Combiner.DAYS)
        // Pad on the left so there are always thirty bars.
        val firstDate = known.firstOrNull()?.let { Words.parseDate(it.date) } ?: if (known.isEmpty()) today.plusDays(1) else null
        val missing = Combiner.DAYS - known.size
        val padded: List<Pair<LocalDate?, DayTally?>> =
            (missing downTo 1).map { k -> firstDate?.minusDays(k.toLong()) to null } +
                known.map { Words.parseDate(it.date) to it }
        val todayIndex = padded.indexOfLast { it.first == today }.takeIf { it >= 0 } ?: padded.lastIndex
        val days = padded.mapIndexed { i, (date, d) ->
            val ms = d?.ms ?: 0
            val tokens = d?.tokens ?: 0
            val label = date?.let(Words::shortDay) ?: d?.date ?: ""
            val labelSpoken = date?.let(Words::shortDaySpoken) ?: label
            val line = if (ms <= 0 && tokens <= 0) Words.dayNothing(label)
            else Words.dayLine(label, Words.exact(ms), if (tokens > 0) Words.tokens(tokens) else null)
            val spoken = if (ms <= 0 && tokens <= 0) Words.dayNothing(labelSpoken)
            else Words.dayLine(labelSpoken, Words.exactSpoken(ms), if (tokens > 0) Words.tokensSpoken(tokens) else null)
            ChartDay(date, ms, tokens, i == todayIndex, line, spoken)
        }
        fun spokenDay(d: ChartDay) = d.date?.let(Words::shortDaySpoken) ?: d.line.substringBefore(':')

        val maxMs = days.maxOf { it.ms }
        val busiest = days.filter { it.ms > 0 }.maxByOrNull { it.ms }
        val hours = DayChart(
            Words.hoursChart,
            days.map { fraction(it.ms, maxMs) },
            Words.hoursSummary(busiest?.let(::spokenDay), busiest?.let { Words.exactSpoken(it.ms) }.orEmpty()),
        )
        val maxTokens = days.maxOf { it.tokens }
        val most = days.filter { it.tokens > 0 }.maxByOrNull { it.tokens }
        val tokens = if (most == null) null else DayChart(
            Words.tokensChart,
            days.map { fraction(it.tokens, maxTokens) },
            Words.tokensSummary(spokenDay(most), Words.tokensSpoken(most.tokens)),
        )
        return Days(days, hours, tokens)
    }

    fun peak(peak: PeakDay?, today: LocalDate): Paragraph? {
        if (peak == null || peak.ms <= 0) return null
        val date = Words.parseDate(peak.date)
        val day = date?.let { Words.shortDayYear(it, today) } ?: peak.date
        val daySpoken = date?.let { Words.longDay(it, today) } ?: peak.date
        return Paragraph(
            Line.of(plain(Words.busiest), strong(day), plain(", "), strong(Words.exact(peak.ms))),
            Words.busiestSpoken(daySpoken, Words.exactSpoken(peak.ms)),
        )
    }

    // 5. Projects
    private fun projectName(p: ProjectShare) = p.name.ifBlank { p.path.trimEnd('/').substringAfterLast('/').ifBlank { Words.unnamedProject } }

    fun projects(projects: List<ProjectShare>): BarList? {
        val all = projects.sortedByDescending { it.ms }.take(Combiner.TOP_PROJECTS)
        if (all.isEmpty()) return null
        val max = all.maxOf { it.ms }
        val rows = all.mapIndexed { i, p ->
            val name = projectName(p)
            val detail = Words.projectDetail(p.sessions, p.tokens)
            BarRow(
                label = name,
                fraction = fraction(p.ms, max),
                value = Words.exact(p.ms),
                detail = detail.ifEmpty { null },
                emphasised = i == 0 && p.ms > 0,
                spoken = listOf(name, Words.exactSpoken(p.ms), Words.projectDetailSpoken(p.sessions, p.tokens))
                    .filter { it.isNotEmpty() }.joinToString(", "),
            )
        }
        return BarList(Words.projects, rows)
    }

    // 6. Token mix
    fun tokenMix(u: Tally): TokenMix? {
        if (u.total <= 0) return null
        val kinds = listOf(Words.fresh to u.fresh, Words.written to u.written, Words.cacheRead to u.cacheRead, Words.cacheStored to u.cacheStored)
        val segments = kinds.map { (label, n) -> Segment(label, n, Words.compact(n)) }
        val spoken = Words.splitSpoken(
            Words.tokenMix,
            kinds.map { (label, n) -> Words.tokenPartSpoken(label, Words.compactSpoken(n)) },
        )
        val note = if (u.cache * 10 > u.total * 9) Words.mostlyCache else null
        return TokenMix(Split(segments, spoken), note)
    }

    // 7. Tools
    fun tools(t: ToolRuns): BarList? {
        if (t.all <= 0) return null
        val entries = t.top.filter { it.tool != Combiner.OTHER } + t.top.filter { it.tool == Combiner.OTHER }
        val max = entries.maxOfOrNull { it.runs } ?: 0
        val first = entries.filter { it.runs > 0 }.maxByOrNull { it.runs }
        val rows = entries.map {
            BarRow(
                label = it.tool,
                fraction = fraction(it.runs, max),
                value = Words.count(it.runs),
                detail = null,
                emphasised = it === first,
                spoken = "${it.tool}, ${Words.runs(it.runs)}",
            )
        }
        return BarList(Words.toolsHeading(t.all), rows)
    }

    // 8. Time
    fun time(r: ActivityReport): TimePart? {
        val e = r.effort
        val kinds = listOfNotNull(
            Words.worked to e.summedMs,
            Words.onTheClock to e.elapsedMs,
            (Words.helpers to e.helperMs).takeIf { e.helperMs > 0 },
        )
        val max = kinds.maxOf { it.second }
        if (max <= 0) return null
        val rows = kinds.mapIndexed { i, (label, ms) ->
            BarRow(label, fraction(ms, max), Words.exact(ms), null, i == 0, "$label, ${Words.exactSpoken(ms)}")
        }
        val note = if (r.helpersStarted > 0) Words.helpersStarted(r.helpersStarted) else null
        return TimePart(BarList(Words.time, rows), note)
    }

    // 9. Agents
    fun agents(a: PerAgent): Split? {
        val claude = a.claude.ms
        val codex = a.codex?.ms ?: 0
        if (claude <= 0 || codex <= 0) return null
        return Split(
            listOf(Segment(Words.claude, claude, Words.exact(claude)), Segment(Words.codex, codex, Words.exact(codex))),
            Words.splitSpoken(
                Words.agents,
                listOf(Words.partSpoken(Words.claude, Words.exactSpoken(claude)), Words.partSpoken(Words.codex, Words.exactSpoken(codex))),
            ),
        )
    }

    // 10. You
    private fun youRow(label: String, total: Long, parts: List<Pair<String, Long>>): YouRow? {
        if (total <= 0) return null
        val shown = parts.map { it.first to it.second.coerceAtLeast(0) }.filter { it.second > 0 }
        val split = Split(
            shown.map { (l, n) -> Segment(l, n, Words.count(n)) },
            Words.splitSpoken("$label ${Words.count(total)}", shown.map { (l, n) -> Words.partSpoken(l, Words.count(n)) }),
        )
        val spoken = if (shown.isEmpty()) "$label ${Words.count(total)}." else split.spoken
        return YouRow(label, Words.count(total), split, spoken)
    }

    fun you(r: ActivityReport): YouPart? {
        val a = r.asked
        val d = r.decisions
        val rows = listOfNotNull(
            youRow(
                Words.asked, a.all,
                listOf(Words.phoneVoice to a.dictated, Words.phoneOther to a.viaApp - a.dictated, Words.elsewhere to a.all - a.viaApp),
            ),
            youRow(Words.approved, d.all, listOf(Words.onYourPhone to d.onPhone, Words.onTheServer to d.onServer)),
        )
        val edited = if (r.distinctFilesChanged > 0) Words.edited(r.distinctFilesChanged) else null
        if (rows.isEmpty() && edited == null) return null
        return YouPart(rows, edited)
    }

    // 11. Sentences
    fun longest(run: LongestRun?): Paragraph? {
        if (run == null || run.ms <= 0) return null
        val bits = mutableListOf(plain(Words.longest))
        val spoken = StringBuilder(Words.longest)
        if (run.title.isNotBlank()) {
            bits += strong(run.title.trim()); bits += plain(", ")
            spoken.append(run.title.trim()).append(", ")
        }
        bits += strong(Words.duration(run.ms))
        spoken.append(Words.durationSpoken(run.ms))
        if (run.project.isNotBlank()) {
            bits += plain(Words.inProject); bits += strong(run.project.trim())
            spoken.append(Words.inProject).append(run.project.trim())
        }
        bits += plain(".")
        spoken.append('.')
        return Paragraph(Line(bits), spoken.toString())
    }

    /** "the 5-hour limit once", or "limits 3 times: 2 five-hour, 1 weekly". */
    private fun limitsClause(l: Limits): List<Bit> {
        val kinds = listOf(
            Triple(Words.shortLimit, Words.shortKind, l.shortWindow),
            Triple(Words.weeklyLimit, Words.weeklyKind, l.weeklyWindow),
            Triple(Words.modelLimit, Words.modelKind, l.modelWindow),
        ).filter { it.third > 0 }
        val one = kinds.singleOrNull()
        if (one != null) return listOf(plain(one.first + " "), strong(Words.times(one.third)))
        val total = kinds.sumOf { it.third }
        return listOf(plain(Words.limitsWord), strong(Words.times(total)), plain(": ")) +
            kinds.flatMapIndexed { i, (_, kind, n) ->
                listOfNotNull(if (i > 0) plain(", ") else null, strong(Words.count(n)), plain(" $kind"))
            }
    }

    fun runs(runOfDays: Long, limits: Limits): Paragraph? {
        val run = runOfDays >= 2
        val hits = limits.total > 0
        if (!run && !hits) return null
        val bits = mutableListOf<Bit>()
        if (run) {
            bits += plain(Words.onA); bits += strong(Words.dayRun(runOfDays))
            if (hits) { bits += plain(Words.andHit); bits += limitsClause(limits) }
        } else {
            bits += plain(Words.youHit); bits += limitsClause(limits)
        }
        bits += plain(".")
        val line = Line(bits)
        return Paragraph(line, line.text)
    }

    // 12. Notes
    fun notes(r: ActivityReport, period: Period, combined: Boolean, server: String, zone: ZoneId, today: LocalDate): List<Paragraph> =
        buildList {
            fun note(s: String) = Paragraph(Line.of(plain(s)), s)
            if (r.periodStart < r.localCountsSince) {
                val d = Instant.ofEpochMilli(r.localCountsSince).atZone(zone).toLocalDate()
                add(note(Words.countedFrom(Words.dayMonth(d, today))))
            }
            val o = r.older
            if (period == Period.Lifetime && o != null) {
                fun day(s: String) = Words.parseDate(s)?.let { Words.dayMonth(it, today) } ?: s
                add(note(Words.olderTotals(day(o.firstCountedDay), o.sessions, o.toolRuns, day(o.from))))
            }
            add(note(if (combined) Words.countedOnAll else Words.countedOn(server)))
        }
}
