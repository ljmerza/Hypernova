package com.prudnikweb.hypernova.data.activity

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Every word the page shows or speaks, and the number and date forms. Replace this object's
 * contents to reword or translate the page.
 */
object Words {
    private val locale: Locale = Locale.ENGLISH

    // ----- Period menu and title -----
    fun menuLabel(p: Period) = when (p) {
        Period.Day -> "Today"
        Period.Week -> "This week"
        Period.Month -> "Last 30 days"
        Period.Year -> "This year"
        Period.Lifetime -> "All time"
    }

    fun title(p: Period) = when (p) {
        Period.Day -> "Your day"
        Period.Week -> "Your week"
        Period.Month -> "Your month"
        Period.Year -> "Your year"
        Period.Lifetime -> "All time"
    }

    const val menuOpenHint = "Choose a period"
    const val selected = "Selected"
    const val expanded = "Expanded"
    const val collapsed = "Collapsed"
    const val menuOpenMark = " ▾"

    // ----- Page states -----
    const val loading = "Adding it up…"
    const val couldNotGet = "Couldn't get this report"
    const val tryAgain = "Try again"
    const val unreadable = "The server's answer couldn't be read."
    const val noAnswer = "The server didn't answer."
    const val noServers = "There are no servers to ask."

    fun stale(at: Long, zone: ZoneId, today: LocalDate): String {
        val t = Instant.ofEpochMilli(at).atZone(zone)
        val time = t.format(DateTimeFormatter.ofPattern("HH:mm", locale))
        val whenText = if (t.toLocalDate() == today) time else "${shortDay(t.toLocalDate())}, $time"
        return "Couldn't update this. Showing the numbers from $whenText."
    }

    fun notResponding(names: List<String>) =
        if (names.size == 1) "${names[0]} isn't responding, so it isn't counted."
        else "${list(names)} aren't responding, so they aren't counted."

    fun needsUpdate(names: List<String>) =
        if (names.size == 1) "${names[0]} needs an update to show this."
        else "${list(names)} need an update to show this."

    /**
     * Returns the given items written as a single English phrase, with a comma between each pair of items
     * except the last pair, which is joined by the word "and"; one item is returned unchanged, and an empty
     * list gives an empty string.
     */
    fun list(items: List<String>): String = when (items.size) {
        0 -> ""
        1 -> items[0]
        else -> items.dropLast(1).joinToString(", ") + " and " + items.last()
    }

    // ----- Headline -----
    fun nothingRan(p: Period) = when (p) {
        Period.Day -> "Nothing ran today."
        Period.Week -> "Nothing ran this week."
        Period.Month -> "Nothing ran in the last 30 days."
        Period.Year -> "Nothing ran this year."
        Period.Lifetime -> "Nothing ran yet."
    }

    const val claude = "Claude"
    const val codex = "Codex"
    fun agentSplit(claude: String, codex: String) = "${this.claude} $claude and ${this.codex} $codex."
    fun headlineSpoken(duration: String, figures: List<String>) =
        (listOf("$duration worked") + figures).joinToString(", ") + "."

    // ----- Day charts -----
    const val hoursChart = "Hours, last 30 days"
    const val tokensChart = "Tokens, last 30 days"
    const val thirtyDaysAgo = "30 days ago"
    const val todayLabel = "Today"
    fun hoursSummary(busiestDaySpoken: String?, msSpoken: String) =
        if (busiestDaySpoken == null) "$hoursChart, one bar a day: nothing ran."
        else "$hoursChart, one bar a day. The busiest was $busiestDaySpoken, at $msSpoken."
    fun tokensSummary(daySpoken: String?, tokensSpoken: String) =
        if (daySpoken == null) "$tokensChart, one bar a day: no tokens."
        else "$tokensChart, one bar a day. The most was $daySpoken, with $tokensSpoken."
    fun dayNothing(day: String) = "$day: nothing ran."
    fun dayLine(day: String, duration: String, tokens: String?) =
        if (tokens == null) "$day: $duration." else "$day: $duration and $tokens."
    const val busiest = "Busiest: "
    fun busiestSpoken(day: String, duration: String) = "Busiest day: $day, $duration."

    // ----- Projects -----
    const val projects = "Projects"
    const val unnamedProject = "an unnamed project"
    fun projectDetail(sessions: Long, tokens: Long): String = listOfNotNull(
        if (sessions > 0) sessions(sessions) else null,
        if (tokens > 0) tokens(tokens) else null,
    ).joinToString(" and ")
    fun projectDetailSpoken(sessions: Long, tokens: Long): String = listOfNotNull(
        if (sessions > 0) sessions(sessions) else null,
        if (tokens > 0) tokensSpoken(tokens) else null,
    ).joinToString(" and ")

    // ----- Token mix -----
    const val tokenMix = "Token mix"
    const val fresh = "New"
    const val written = "Written"
    const val cacheRead = "Cache read"
    const val cacheStored = "Cache stored"
    const val mostlyCache = "Almost all of this is cache."

    // ----- Tools -----
    fun toolsHeading(n: Long) = "Tools, ${plural(n, "run", "runs")}"
    fun runs(n: Long) = plural(n, "run", "runs")

    // ----- Time -----
    const val time = "Time"
    const val worked = "Worked"
    const val onTheClock = "On the clock"
    const val helpers = "Helpers"
    fun helpersStarted(n: Long) = "${plural(n, "helper agent", "helper agents")} started"

    // ----- Agents -----
    const val agents = "Agents"

    // ----- You -----
    const val you = "You"
    const val asked = "Asked"
    const val approved = "Approved"
    const val phoneVoice = "On your phone by voice"
    const val phoneOther = "On your phone otherwise"
    const val elsewhere = "Elsewhere"
    const val onYourPhone = "On your phone"
    const val onTheServer = "On the server"
    fun edited(n: Long) = "Edited ${plural(n, "file", "files")}."
    fun splitSpoken(title: String, parts: List<String>) = "$title: ${parts.joinToString(", ")}."
    fun partSpoken(label: String, amount: String) = "$label $amount"
    fun tokenPartSpoken(label: String, amount: String) = "$amount ${label.lowercase()}"

    // ----- Sentences -----
    const val longest = "The longest session was "
    const val inProject = " in "
    const val onA = "You're on a "
    fun dayRun(n: Long) = "${count(n)}-day run"
    const val andHit = " and hit "
    const val youHit = "You hit "
    const val limitsWord = "limits "
    fun times(n: Long) = when (n) {
        1L -> "once"
        2L -> "twice"
        else -> "${count(n)} times"
    }
    /** The name of one kind of limit, after "hit". */
    const val shortLimit = "the 5-hour limit"
    const val weeklyLimit = "the weekly limit"
    const val modelLimit = "a model's limit"
    /** The kinds in a breakdown: "2 five-hour, 1 weekly". */
    const val shortKind = "five-hour"
    const val weeklyKind = "weekly"
    const val modelKind = "model"

    // ----- Notes -----
    fun countedFrom(day: String) = "Prompts and approvals from the app are counted from $day."
    fun olderTotals(firstCounted: String, sessions: Long, toolRuns: Long, from: String) =
        "Before $firstCounted, only totals survive: ${sessions(sessions)} and ${plural(toolRuns, "tool run", "tool runs")}, back to $from."
    fun countedOn(server: String) = "Counted from the history on $server."
    const val countedOnAll = "Counted from the history on all your servers."

    // ===== Number forms =====

    fun count(n: Long): String = String.format(locale, "%,d", n)

    fun plural(n: Long, one: String, many: String) = "${count(n)} ${if (n == 1L) one else many}"

    fun sessions(n: Long) = plural(n, "session", "sessions")

    private const val MINUTE = 60_000L
    private const val HOUR = 3_600_000L

    /** Duration in a sentence: "under a minute", "26 minutes", "2½ hours", "14 hours". */
    fun duration(ms: Long): String = sentenceDuration(ms, spoken = false)

    /** The same as [duration], in full words for a screen reader. */
    fun durationSpoken(ms: Long): String = sentenceDuration(ms, spoken = true)

    private fun sentenceDuration(ms: Long, spoken: Boolean): String {
        if (ms < MINUTE) return "under a minute"
        if (ms < HOUR) {
            val m = (ms.toDouble() / MINUTE).roundToLong().coerceIn(1, 59)
            return plural(m, "minute", "minutes")
        }
        if (ms < 10 * HOUR) {
            val halves = Math.round(ms.toDouble() / (HOUR / 2))
            if (halves >= 20) return "10 hours"
            val h = halves / 2
            val half = halves % 2 == 1L
            return when {
                !half -> plural(h, "hour", "hours")
                spoken && h == 1L -> "an hour and a half"
                spoken -> "$h and a half hours"
                else -> "$h½ hours"
            }
        }
        return plural(Math.round(ms.toDouble() / HOUR), "hour", "hours")
    }

    /** Exact short form: "26m", "5h", "12h 3m", "152h". */
    fun exact(ms: Long): String {
        if (ms <= 0) return "0m"
        val totalMin = ms / MINUTE
        if (totalMin == 0L) return "<1m"
        val h = totalMin / 60
        val m = totalMin % 60
        return when {
            h >= 100 -> "${count(h)}h"
            h == 0L -> "${m}m"
            m == 0L -> "${h}h"
            else -> "${h}h ${m}m"
        }
    }

    /** [exact] in full words: "12 hours 3 minutes". */
    fun exactSpoken(ms: Long): String {
        if (ms <= 0) return "0 minutes"
        val totalMin = ms / MINUTE
        if (totalMin == 0L) return "under a minute"
        val h = totalMin / 60
        val m = totalMin % 60
        return when {
            h >= 100 -> plural(h, "hour", "hours")
            h == 0L -> plural(m, "minute", "minutes")
            m == 0L -> plural(h, "hour", "hours")
            else -> plural(h, "hour", "hours") + " " + plural(m, "minute", "minutes")
        }
    }

    private val units = listOf(1_000L to "k", 1_000_000L to "M", 1_000_000_000L to "B")
    private val unitWords = mapOf("k" to " thousand", "M" to " million", "B" to " billion")

    /** "640", "1.2k", "17M", "3.6B": one decimal only under 10, never ".0". */
    fun compact(n: Long): String = compactParts(n).let { (num, unit) -> num + unit }

    private fun compactParts(n: Long): Pair<String, String> {
        if (n < 1000) return count(n) to ""
        var i = 0
        while (true) {
            val (size, unit) = units[i]
            val v = n.toDouble() / size
            val tenths = Math.round(v * 10)
            val rounded = if (v < 10) tenths / 10.0 else Math.round(v).toDouble()
            if (rounded >= 1000 && i < units.lastIndex) { i++; continue }
            val text = if (rounded < 10 && tenths % 10 != 0L) String.format(locale, "%.1f", rounded) else count(rounded.toLong())
            return text to unit
        }
    }

    fun tokens(n: Long): String = compact(n) + if (n == 1L) " token" else " tokens"

    /** [compact] in words: "1.5 million". */
    fun compactSpoken(n: Long): String = compactParts(n).let { (num, unit) -> num + (unitWords[unit] ?: "") }

    fun tokensSpoken(n: Long): String {
        val (num, unit) = compactParts(n)
        return num + (unitWords[unit] ?: "") + if (n == 1L) " token" else " tokens"
    }

    // ===== Date forms =====

    private fun withYear(d: LocalDate, today: LocalDate, pattern: String) =
        d.format(DateTimeFormatter.ofPattern(if (d.year == today.year) pattern else "$pattern yyyy", locale))

    /** "Tue 27 Oct". */
    fun shortDay(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern("EEE d MMM", locale))

    /** "Sat 10 Oct", with the year when it isn't this year. */
    fun shortDayYear(d: LocalDate, today: LocalDate): String = withYear(d, today, "EEE d MMM")

    /** "Tuesday 27 October". */
    fun shortDaySpoken(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale))

    /** "Saturday 10 October", with the year when it isn't this year. */
    fun longDay(d: LocalDate, today: LocalDate): String = withYear(d, today, "EEEE d MMMM")

    /** "13 October", with the year when it isn't this year. */
    fun dayMonth(d: LocalDate, today: LocalDate): String = withYear(d, today, "d MMMM")

    fun parseDate(s: String): LocalDate? = try { LocalDate.parse(s) } catch (_: Exception) { null }
}
