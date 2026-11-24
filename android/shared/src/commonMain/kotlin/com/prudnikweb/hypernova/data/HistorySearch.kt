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

/** One row of the ended-sessions list; [key] is the session's id. A plain class, not a data class. */
class HistoryEntry(val key: String, val session: Session)

/** The rules for narrowing the list of ended sessions: by typed words, by project, and by the server's full-text answer. */
object HistorySearch {
    /** The most project chips shown. */
    const val MAX_PROJECTS = 8

    /** The fewest characters (of the trimmed query) before the server is asked. */
    const val FULL_TEXT_MIN = 3

    /** How long the caller waits after the last keystroke before asking the server. */
    const val FULL_TEXT_DEBOUNCE_MS = 300L

    // ── Finding ────────────────────────────────────────────────────────────────────────────────────

    /** The sessions of [ended] that match [query] (and are in [project] when given), newest first. */
    fun find(
        ended: List<Session>,
        query: String,
        project: String? = null,
        by: (Session) -> String = ::searched,
    ): List<Session> {
        val newest = newestFirst(inProject(ended, project))
        val words = Fuzzy.words(query)
        if (words.isEmpty()) return newest
        val scored = ArrayList<Pair<Session, Int>>()
        for (s in newest) {
            val text = by(s)
            var lowest = Int.MAX_VALUE
            var all = true
            for (w in words) {
                val score = Fuzzy.word(w, text)
                if (score == null) { all = false; break }
                if (score < lowest) lowest = score
            }
            if (all) scored.add(s to lowest)
        }
        return Fuzzy.keepStrong(scored)
    }

    /** Whether the query is long enough to ask the server. */
    fun wantsFullText(query: String): Boolean = query.trim().length >= FULL_TEXT_MIN

    // ── Merging ────────────────────────────────────────────────────────────────────────────────────

    /** [local] with the sessions of [ended] the server found added, each once, newest first. */
    fun merge(ended: List<Session>, local: List<Session>, hits: TextHits?, project: String? = null): List<Session> {
        if (hits == null || hits.hits.isEmpty()) return local
        val hitIds = hits.hits.mapTo(HashSet()) { it.id }
        val seen = local.mapTo(HashSet()) { it.id }
        val added = ArrayList<Session>()
        for (s in ended) {
            if (s.id !in hitIds) continue
            if (project != null && s.project != project) continue
            if (!seen.add(s.id)) continue
            added.add(s)
        }
        if (added.isEmpty()) return local
        return newestFirst(local + added)
    }

    /** The rows to show: [find] then [merge], each session keyed by its id. */
    fun rows(ended: List<Session>, query: String = "", project: String? = null, hits: TextHits? = null): List<HistoryEntry> =
        merge(ended, find(ended, query, project), hits, project).map { HistoryEntry(it.id, it) }

    // ── The server's answer ────────────────────────────────────────────────────────────────────────

    /** Reads the server's answer leniently. */
    fun wire(o: JSONObject): TextHits {
        val hits = o.arr("hits").mapObjects { h ->
            val id = h.str("ref") ?: return@mapObjects null
            val snippet = h.str("snippet") ?: ""
            val raw = h.arr("highlights").mapObjects { m ->
                val start = clampedInt(m.long("begin")) ?: return@mapObjects null
                val end = clampedInt(m.long("finish")) ?: return@mapObjects null
                start to end
            }
            TextHit(
                id = id,
                snippet = snippet,
                marks = marks(snippet, raw),
                fromClaude = h.str("speaker") == "assistant",
                matches = h.int("hitCount") ?: 0,
            )
        }
        return TextHits(hits, o.bool("incomplete"))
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
    fun projects(ended: List<Session>, max: Int = MAX_PROJECTS): List<String> {
        val counts = LinkedHashMap<String, Int>()
        for (s in ended) counts[s.project] = (counts[s.project] ?: 0) + 1
        if (counts.size < 2) return emptyList()
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(max.coerceAtLeast(0))
            .map { it.key }
    }

    // ── Days ───────────────────────────────────────────────────────────────────────────────────────

    /** The calendar date of the moment [t] (epoch ms) in [zone]. */
    fun day(t: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()

    /** The heading of one day's group: [today], [yesterday], or `Fri 5 Jun` (with ` 2025` when not [now]'s year). */
    fun label(day: LocalDate, now: LocalDate, today: String, yesterday: String, locale: Locale): String {
        if (day == now) return today
        if (day == now.minusDays(1)) return yesterday
        val text = DateTimeFormatter.ofPattern("EEE d MMM", locale).format(day)
        return if (day.year == now.year) text else "$text ${day.year}"
    }

    // ── Helpers ────────────────────────────────────────────────────────────────────────────────────

    /** The default searched text: title, project and last line, joined by single spaces. */
    private fun searched(s: Session): String = s.name + " " + s.project + " " + s.activity

    private fun inProject(list: List<Session>, project: String?): List<Session> =
        if (project == null) list else list.filter { it.project == project }

    /** By updatedAt, larger first; a stable sort, so equal times keep their order. */
    private fun newestFirst(list: List<Session>): List<Session> = list.sortedByDescending { it.updatedAt }

    /** A long kept within Int's range, so a huge mark position is cut to the snippet rather than wrapping around. */
    private fun clampedInt(v: Long?): Int? = v?.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())?.toInt()
}
