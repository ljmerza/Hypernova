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

/** A label and a value in the expandable parts. */
@Immutable
data class Row(val label: String, val value: String, val spoken: String = "$label, $value")

@Immutable
data class Headline(
    /** "Claude put in"; null when nothing ran. */
    val who: String?,
    /** The large figure; drawn with [Words.duration]. */
    val durationMs: Long,
    /** "across 3 sessions, using 2M tokens." */
    val across: Line?,
    /** "Claude 5h 10m and Codex 1h 20m." when both agents worked. */
    val split: Line?,
    /** "Nothing ran this week." */
    val nothing: String?,
    val spoken: String,
)

@Immutable
data class StripDay(
    val date: LocalDate?,
    val ms: Long,
    /** Bar height, 0 to 1, before the stub for days with work. */
    val fraction: Float,
    val isToday: Boolean,
    val line: String,
    val spoken: String,
)

@Immutable
data class Strip(val days: List<StripDay>, val summary: String)

@Immutable
data class ProjectRow(val name: String, val fraction: Float, val duration: String, val detail: String, val spoken: String)

@Immutable
data class Where(val sentence: Paragraph, val toggle: String?, val rows: List<ProjectRow>)

@Immutable
data class Runs(val sentence: Paragraph, val toggle: String?, val rows: List<Row>)

@Immutable
data class Details(
    val time: List<Row>,
    /** fresh, written, cache read, cache stored; empty when there were no tokens. */
    val tokenSplit: List<Long>,
    val tokenSplitSpoken: String,
    val tokens: List<Row>,
    val cacheNote: String?,
    val tools: List<Row>,
    val started: List<Row>,
)

/** Everything the report says, worked out once per answer. Absent paragraphs are null. */
@Immutable
data class Story(
    val headline: Headline,
    val strip: Strip,
    val where: Where?,
    val biggestDay: Paragraph?,
    val longest: Paragraph?,
    val runs: Runs?,
    val happened: Paragraph?,
    val details: Details?,
    val notes: List<Paragraph>,
)

/** Turns a report into words. */
object StoryWriter {
    fun write(
        r: ActivityReport,
        period: Period,
        combined: Boolean,
        serverName: String,
        zone: ZoneId,
        today: LocalDate,
    ) = Story(
        headline = headline(r, period),
        strip = strip(r.trailing30, today),
        where = where(r.projects),
        biggestDay = if (period == Period.Day) null else biggestDay(r.peakDay, today),
        longest = longest(r.longestRun),
        runs = runs(r.runOfDays, r.limitsReached),
        happened = happened(r),
        details = details(r),
        notes = notes(r, period, combined, serverName, zone, today),
    )

    private fun strong(s: String) = Bit(s, true)
    private fun plain(s: String) = Bit(s)
    private fun para(vararg bits: Bit, spoken: String? = null): Paragraph {
        val line = Line(bits.toList())
        return Paragraph(line, spoken ?: line.text)
    }

    // 1. Headline
    fun headline(r: ActivityReport, period: Period): Headline {
        val ms = r.effort.summedMs
        if (ms <= 0) {
            val n = Words.nothingRan(period)
            return Headline(null, 0, null, null, n, n)
        }
        val claudeMs = r.perAgent.claude.ms
        val codexMs = r.perAgent.codex?.ms ?: 0
        val who = when {
            claudeMs > 0 && codexMs > 0 -> Words.yourAgents
            codexMs > 0 -> Words.codex
            claudeMs > 0 -> Words.claude
            r.perAgent.codex == null -> Words.claude
            else -> Words.yourAgents
        }
        val sessions = r.newSessions
        val tokens = r.usage.total
        val bits = mutableListOf<Bit>()
        val spokenBits = mutableListOf<String>()
        if (sessions > 0) {
            bits += plain(Words.across); bits += strong(Words.sessions(sessions))
            spokenBits += Words.across + Words.sessions(sessions)
        }
        if (tokens > 0) {
            if (bits.isNotEmpty()) { bits += plain(Words.acrossUsingJoin) }
            bits += plain(Words.using); bits += strong(Words.tokens(tokens))
            spokenBits += Words.using + Words.tokensSpoken(tokens)
        }
        val across = if (bits.isEmpty()) null else Line(bits + plain("."))
        val split = if (claudeMs > 0 && codexMs > 0) Line.of(
            plain("${Words.claude} "), strong(Words.exact(claudeMs)),
            plain(" and ${Words.codex} "), strong(Words.exact(codexMs)), plain("."),
        ) else null
        val spoken = buildString {
            append(Words.putIn(who)).append(' ').append(Words.durationSpoken(ms))
            if (spokenBits.isNotEmpty()) append(' ').append(spokenBits.joinToString(Words.acrossUsingJoin))
            append('.')
            if (split != null) {
                append(" ${Words.claude} ${Words.exactSpoken(claudeMs)} and ${Words.codex} ${Words.exactSpoken(codexMs)}.")
            }
        }
        return Headline(Words.putIn(who), ms, across, split, null, spoken)
    }

    // 2. Strip
    fun strip(input: List<DayTally>, today: LocalDate): Strip {
        val known = input.sortedBy { it.date }.takeLast(Combiner.DAYS)
        // Pad on the left so there are always thirty bars.
        val firstDate = known.firstOrNull()?.let { Words.parseDate(it.date) } ?: if (known.isEmpty()) today.plusDays(1) else null
        val missing = Combiner.DAYS - known.size
        val padded: List<Pair<LocalDate?, DayTally?>> =
            (missing downTo 1).map { k -> firstDate?.minusDays(k.toLong()) to null } +
                known.map { Words.parseDate(it.date) to it }
        val max = known.maxOfOrNull { it.ms } ?: 0
        val todayIndex = padded.indexOfLast { it.first == today }.takeIf { it >= 0 } ?: padded.lastIndex
        val days = padded.mapIndexed { i, (date, d) ->
            val ms = d?.ms ?: 0
            val tokens = d?.tokens ?: 0
            val label = date?.let(Words::shortDay) ?: d?.date ?: ""
            val labelSpoken = date?.let(Words::shortDaySpoken) ?: label
            val line = if (ms <= 0) Words.stripDayNothing(label)
            else Words.stripDay(label, Words.exact(ms), if (tokens > 0) Words.tokens(tokens) else null)
            val spoken = if (ms <= 0) Words.stripDayNothing(labelSpoken)
            else Words.stripDay(labelSpoken, Words.exactSpoken(ms), if (tokens > 0) Words.tokensSpoken(tokens) else null)
            StripDay(date, ms, if (max > 0) (ms.toDouble() / max).toFloat() else 0f, i == todayIndex, line, spoken)
        }
        val busiest = days.filter { it.ms > 0 }.maxByOrNull { it.ms }
        val summary = if (busiest == null) Words.stripSummaryEmpty()
        else Words.stripSummary(busiest.date?.let(Words::shortDaySpoken) ?: busiest.line.substringBefore(':'), Words.exactSpoken(busiest.ms))
        return Strip(days, summary)
    }

    // 3. Where it went
    private fun projectName(p: ProjectShare) = p.name.ifBlank { p.path.trimEnd('/').substringAfterLast('/').ifBlank { Words.unnamedProject } }

    fun where(projects: List<ProjectShare>): Where? {
        val all = projects.sortedByDescending { it.ms }
        val worked = all.filter { it.ms > 0 }
        if (worked.isEmpty()) return null
        val sentence = if (worked.size == 1) {
            para(plain(Words.allWentTo), strong(projectName(worked[0])), plain("."))
        } else {
            val (a, b) = worked
            para(
                plain(Words.mostWentTo), strong(projectName(a)), plain(" ("), strong(Words.exact(a.ms)), plain(")"),
                plain(Words.then), strong(projectName(b)), plain(" ("), strong(Words.exact(b.ms)), plain(")."),
                spoken = "${Words.mostWentTo}${projectName(a)}, ${Words.exactSpoken(a.ms)}${Words.then}${projectName(b)}, ${Words.exactSpoken(b.ms)}.",
            )
        }
        if (all.size <= 2) return Where(sentence, null, emptyList())
        val top = all[0].ms.coerceAtLeast(1)
        val rows = all.map {
            val detail = Words.projectDetail(it.sessions, it.tokens)
            val spokenDetail = Words.projectDetailSpoken(it.sessions, it.tokens)
            ProjectRow(
                name = projectName(it),
                fraction = (it.ms.toDouble() / top).toFloat().coerceIn(0f, 1f),
                duration = Words.exact(it.ms),
                detail = detail,
                spoken = listOf(projectName(it), Words.exactSpoken(it.ms), spokenDetail).filter { s -> s.isNotEmpty() }.joinToString(", "),
            )
        }
        return Where(sentence, Words.seeAllProjects(all.size), rows)
    }

    // 4. Biggest day
    fun biggestDay(peak: PeakDay?, today: LocalDate): Paragraph? {
        if (peak == null || peak.ms <= 0) return null
        val day = Words.parseDate(peak.date)?.let { Words.longDay(it, today) } ?: peak.date
        return para(
            plain(Words.biggestDay), strong(day), plain(Words.at), strong(Words.duration(peak.ms)), plain("."),
            spoken = "${Words.biggestDay}$day${Words.at}${Words.durationSpoken(peak.ms)}.",
        )
    }

    // 5. Longest session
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

    // 6. Runs and limits
    fun runs(runOfDays: Long, limits: Limits): Runs? {
        val run = runOfDays >= 2
        val hits = limits.total
        if (!run && hits <= 0) return null
        val bits = mutableListOf<Bit>()
        if (run) {
            bits += plain(Words.onA); bits += strong(Words.dayRun(runOfDays))
            if (hits > 0) { bits += plain(Words.andHitALimit); bits += strong(Words.times(hits)) }
        } else {
            bits += plain(Words.youHitALimit); bits += strong(Words.times(hits))
        }
        bits += plain(".")
        if (hits <= 0) return Runs(Paragraph(Line(bits), Line(bits).text), null, emptyList())
        val rows = listOf(
            Words.shortWindow to limits.shortWindow,
            Words.weeklyWindow to limits.weeklyWindow,
            Words.modelWindow to limits.modelWindow,
        ).filter { it.second > 0 }.map { (label, n) -> Row(label, Words.times(n)) }
        return Runs(Paragraph(Line(bits), Line(bits).text), Words.whichLimits, rows)
    }

    // 8. What happened
    fun happened(r: ActivityReport): Paragraph? {
        val sentences = mutableListOf<List<Bit>>()
        val a = r.asked
        if (a.all > 0) {
            val s = mutableListOf(plain(Words.youAsked), strong(Words.count(a.all)), plain(Words.askedTimes(a.all)))
            if (a.viaApp > 0) { s += plain(", "); s += strong(Words.count(a.viaApp)); s += plain(Words.fromYourPhone) }
            if (a.dictated > 0) { s += plain(", "); s += strong(Words.count(a.dictated)); s += plain(Words.ofThemSpoken) }
            s += plain(".")
            sentences += s
        }
        val clauses = mutableListOf<MutableList<Bit>>()
        var firstHasComma = false
        val tools = r.toolRuns
        if (tools.all > 0) {
            val c = mutableListOf(plain(Words.itRan), strong(Words.count(tools.all)), plain(Words.toolsWord(tools.all)))
            val top = topTool(tools)
            if (top != null && tools.all > 1) {
                c += plain(if (top.runs >= tools.all) Words.allOfThem else Words.mostly); c += strong(top.tool)
                firstHasComma = true
            }
            clauses += c
        }
        if (r.distinctFilesChanged > 0) {
            val n = r.distinctFilesChanged
            clauses += mutableListOf(plain(Words.edited), strong(Words.count(n)), plain(Words.filesWord(n)))
        }
        if (clauses.isNotEmpty()) clauses[0].add(0, plain(Words.subject))
        val d = r.decisions
        if (d.all > 0) {
            val c = mutableListOf(plain(Words.youApproved), strong(Words.count(d.all)), plain(Words.requestsWord(d.all)))
            if (d.onPhone > 0) { c += plain(", "); c += strong(Words.count(d.onPhone)); c += plain(Words.onYourPhone) }
            if (clauses.isEmpty()) c[0] = plain(c[0].text.replaceFirstChar { it.uppercase() })
            clauses += c
        }
        if (clauses.isNotEmpty()) {
            val s = mutableListOf<Bit>()
            when (clauses.size) {
                1 -> s += clauses[0]
                2 -> { s += clauses[0]; s += plain(if (firstHasComma) ", and " else " and "); s += clauses[1] }
                else -> {
                    clauses.forEachIndexed { i, c ->
                        if (i > 0) s += plain(if (i == clauses.lastIndex) ", and " else ", ")
                        s += c
                    }
                }
            }
            s += plain(".")
            sentences += s
        }
        if (sentences.isEmpty()) return null
        val bits = sentences.flatMapIndexed { i, s -> if (i == 0) s else listOf(plain(" ")) + s }
        return Paragraph(Line(bits), Line(bits).text)
    }

    /** The busiest named tool, avoiding "Other" and "MCP" when another is available. */
    fun topTool(t: ToolRuns): ToolCount? {
        val named = t.top.filter { it.runs > 0 }.sortedByDescending { it.runs }
        return named.firstOrNull { it.tool != Combiner.OTHER && it.tool != Words.mcp } ?: named.firstOrNull()
    }

    // 9. Details
    fun details(r: ActivityReport): Details? {
        val u = r.usage
        if (r.effort.summedMs <= 0 && r.effort.elapsedMs <= 0 && u.total <= 0 && r.toolRuns.all <= 0 &&
            r.newSessions <= 0 && r.helpersStarted <= 0
        ) return null
        val time = buildList {
            add(Row(Words.hoursWorked, Words.exact(r.effort.summedMs), "${Words.hoursWorked}, ${Words.exactSpoken(r.effort.summedMs)}"))
            add(Row(Words.onTheClock, Words.exact(r.effort.elapsedMs), "${Words.onTheClock}, ${Words.exactSpoken(r.effort.elapsedMs)}"))
            if (r.effort.helperMs > 0) add(Row(Words.helpers, Words.exact(r.effort.helperMs), "${Words.helpers}, ${Words.exactSpoken(r.effort.helperMs)}"))
        }
        val tokens = if (u.total <= 0) emptyList() else listOf(
            Row(Words.fresh, Words.count(u.fresh)),
            Row(Words.written, Words.count(u.written)),
            Row(Words.cacheRead, Words.count(u.cacheRead)),
            Row(Words.cacheStored, Words.count(u.cacheStored)),
        )
        val tools = if (r.toolRuns.all <= 0) emptyList() else
            listOf(Row(Words.allTools, Words.count(r.toolRuns.all))) +
                r.toolRuns.top.filter { it.runs > 0 }.map { Row(it.tool, Words.count(it.runs)) }
        val started = listOf(
            Row(Words.sessionsStarted, Words.count(r.newSessions)),
            Row(Words.helpersStarted, Words.count(r.helpersStarted)),
        )
        return Details(
            time = time,
            tokenSplit = if (u.total <= 0) emptyList() else listOf(u.fresh, u.written, u.cacheRead, u.cacheStored),
            tokenSplitSpoken = Words.tokenSplitSpoken(u.fresh, u.written, u.cacheRead, u.cacheStored),
            tokens = tokens,
            cacheNote = if (u.total > 0 && u.cache * 10 > u.total * 9) Words.mostlyCache else null,
            tools = tools,
            started = started,
        )
    }

    // 10. Notes
    fun notes(r: ActivityReport, period: Period, combined: Boolean, server: String, zone: ZoneId, today: LocalDate): List<Paragraph> =
        buildList {
            if (r.periodStart < r.localCountsSince) {
                val d = Instant.ofEpochMilli(r.localCountsSince).atZone(zone).toLocalDate()
                add(para(plain(Words.countedFrom(Words.dayMonth(d, today)))))
            }
            val o = r.older
            if (period == Period.Lifetime && o != null) {
                fun day(s: String) = Words.parseDate(s)?.let { Words.dayMonth(it, today) } ?: s
                add(para(plain(Words.olderTotals(day(o.firstCountedDay), o.sessions, o.toolRuns, day(o.from)))))
            }
            add(para(plain(if (combined) Words.countedOnAll else Words.countedOn(server))))
        }
}
