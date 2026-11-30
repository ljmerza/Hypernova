// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject

/** One session the server found by its conversation's text: an excerpt ([snippet]) and where the words are in it ([marks]). */
data class TextHit(val id: String, val snippet: String, val marks: List<IntRange>, val fromClaude: Boolean, val matches: Int)

/** The server's answer to a full-text search; [partial] when it stopped before looking through every conversation. */
data class TextHits(val hits: List<TextHit>, val partial: Boolean) {
    /** The first hit for the session [id], or null. */
    fun of(id: String): TextHit? = hits.firstOrNull { it.id == id }
}

/** One row of the ended-sessions list; [rowId] is the session's id. A plain class, not a data class. */
class PastEntry(val rowId: String, val chat: Chat)

/** The rules for narrowing the list of ended sessions: by typed words, by project, and by the server's full-text answer. */
object PastSearch {
    /** The most project chips shown. */
    const val MAX_WORKSPACES = 8

    /** The fewest characters (of the trimmed query) before the server is asked. */
    const val FULL_TEXT_MIN = 3

    /** How long the caller waits after the last keystroke before asking the server. */
    const val FULL_TEXT_DEBOUNCE_MS = 300L

    // ── Finding ────────────────────────────────────────────────────────────────────────────────────

    /** The sessions of [ended] that match [query] (and are in [project] when given), newest first. */
    fun seek(
        ended: List<Chat>,
        query: String,
        project: String? = null,
        by: (Chat) -> String = ::searched,
    ): List<Chat> {
        val newest = newestFirst(inProject(ended, project))
        val words = Loose.split(query)
        if (words.isEmpty()) return newest
        val scored = ArrayList<Pair<Chat, Int>>()
        for (s in newest) {
            val text = by(s)
            var lowest = Int.MAX_VALUE
            var all = true
            for (w in words) {
                val score = Loose.termHit(w, text)
                if (score == null) { all = false; break }
                if (score < lowest) lowest = score
            }
            if (all) scored.add(s to lowest)
        }
        return Loose.sureOnly(scored)
    }

    /** Whether the query is long enough to ask the server. */
    fun wantsFullText(query: String): Boolean = query.trim().length >= FULL_TEXT_MIN

    // ── Merging ────────────────────────────────────────────────────────────────────────────────────

    /** [local] with the sessions of [ended] the server found added, each once, newest first. */
    fun merge(ended: List<Chat>, local: List<Chat>, hits: TextHits?, project: String? = null): List<Chat> {
        if (hits == null || hits.hits.isEmpty()) return local
        val hitIds = hits.hits.mapTo(HashSet()) { it.id }
        val seen = local.mapTo(HashSet()) { it.ref }
        val added = ArrayList<Chat>()
        for (s in ended) {
            if (s.ref !in hitIds) continue
            if (project != null && s.workspace != project) continue
            if (!seen.add(s.ref)) continue
            added.add(s)
        }
        if (added.isEmpty()) return local
        return newestFirst(local + added)
    }

    /** The rows to show: [seek] then [merge], each session keyed by its id. */
    fun rows(ended: List<Chat>, query: String = "", project: String? = null, hits: TextHits? = null): List<PastEntry> =
        merge(ended, seek(ended, query, project), hits, project).map { PastEntry(it.ref, it) }

    // ── The server's answer ────────────────────────────────────────────────────────────────────────

    /** Reads the server's answer leniently. */
    fun wire(o: JSONObject): TextHits {
        val hits = o.list("hits").eachChild { h ->
            val id = h.text("ref") ?: return@eachChild null
            val snippet = h.text("snippet") ?: ""
            val raw = h.list("highlights").eachChild { m ->
                val start = clampedInt(m.bigNumber("begin")) ?: return@eachChild null
                val end = clampedInt(m.bigNumber("finish")) ?: return@eachChild null
                start to end
            }
            TextHit(
                id = id,
                snippet = snippet,
                marks = marks(snippet, raw),
                fromClaude = h.text("speaker") == "assistant",
                matches = h.wholeNumber("hitCount") ?: 0,
            )
        }
        return TextHits(hits, o.flag("incomplete"))
    }

    /** The [raw] (start, end-exclusive) pairs that can be drawn on [snippet], as ranges in order of their start. */
    fun marks(snippet: String, raw: List<Pair<Int, Int>>): List<IntRange> {
        val n = snippet.length
        val clamped = raw.map { (a, b) -> a.coerceIn(0, n) to b.coerceIn(0, n) }
            .sortedBy { it.first } // stable: equal starts keep their order
        val kept = ArrayList<IntRange>()
        var lastEnd = -1
        for ((a, b) in clamped) {
            if (b <= a) continue
            if (kept.isNotEmpty() && a < lastEnd) continue
            kept.add(a until b)
            lastEnd = b
        }
        return kept
    }

    // ── Project chips ──────────────────────────────────────────────────────────────────────────────

    /** The projects as chips: none for fewer than two; else most sessions first, then by name, at most [max]. */
    fun workspaces(ended: List<Chat>, max: Int = MAX_WORKSPACES): List<String> {
        val counts = LinkedHashMap<String, Int>()
        for (s in ended) counts[s.workspace] = (counts[s.workspace] ?: 0) + 1
        if (counts.size < 2) return emptyList()
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(max.coerceAtLeast(0))
            .map { it.key }
    }

    // ── Days ───────────────────────────────────────────────────────────────────────────────────────

    /** The calendar date of the moment [t] (epoch ms) in [zone]. */
    fun dateOf(t: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()

    /** The heading of one day's group: [today], [yesterday], or `Fri 5 Jun` (with ` 2025` when not [now]'s year). */
    fun dayCaption(day: LocalDate, now: LocalDate, today: String, yesterday: String, locale: Locale): String {
        if (day == now) return today
        if (day == now.minusDays(1)) return yesterday
        val text = DateTimeFormatter.ofPattern("EEE d MMM", locale).format(day)
        return if (day.year == now.year) text else "$text ${day.year}"
    }

    // ── Helpers ────────────────────────────────────────────────────────────────────────────────────

    /** The default searched text: title, project and last line, joined by single spaces. */
    private fun searched(s: Chat): String = s.name + " " + s.workspace + " " + s.busyWith

    private fun inProject(list: List<Chat>, project: String?): List<Chat> =
        if (project == null) list else list.filter { it.workspace == project }

    /** By updatedAt, larger first; a stable sort, so equal times keep their order. */
    private fun newestFirst(list: List<Chat>): List<Chat> = list.sortedByDescending { it.touchedTime }

    /** A long kept within Int's range, so a huge mark position is cut to the snippet rather than wrapping around. */
    private fun clampedInt(v: Long?): Int? = v?.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())?.toInt()
}
