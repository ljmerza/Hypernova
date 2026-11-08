package com.prudnikweb.hypernova.data.activity

import com.prudnikweb.hypernova.data.activity.Samples.H
import com.prudnikweb.hypernova.data.activity.Samples.M
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoryTest {
    private val zone = ZoneId.systemDefault()

    private fun story(o: JSONObject, period: Period = ReportParser.periodOf(o.getString("period"))!!, combined: Boolean = false) =
        StoryWriter.write(Samples.parse(o), period, combined, "k1", zone, Samples.today)

    private fun full() = Samples.full()

    @Test fun headlineForClaude() {
        val h = story(full()).headline
        assertEquals("Claude put in", h.who)
        assertEquals("12 hours", Words.duration(h.durationMs))
        assertEquals("across 3 sessions, using 2M tokens.", h.across?.text)
        assertNull(h.split)
        assertEquals("Claude put in 12 hours across 3 sessions, using 2 million tokens.", h.spoken)
        assertTrue(h.across!!.bits.filter { it.strong }.map { it.text } == listOf("3 sessions", "2M tokens"))
    }

    @Test fun headlineForCodexAndBoth() {
        val codexOnly = full().put("perAgent", JSONObject().put("claude", Samples.agent(0)).put("codex", Samples.agent(H)))
        assertEquals("Codex put in", story(codexOnly).headline.who)
        val both = full().put("perAgent", JSONObject().put("claude", Samples.agent(5 * H + 10 * M)).put("codex", Samples.agent(H + 20 * M)))
        val h = story(both).headline
        assertEquals("Your agents put in", h.who)
        assertEquals("Claude 5h 10m and Codex 1h 20m.", h.split?.text)
        assertTrue(h.spoken.endsWith("Claude 5 hours 10 minutes and Codex 1 hour 20 minutes."))
    }

    @Test fun headlineSingularsAndMissingParts() {
        val one = full().put("newSessions", 1)
            .put("usage", JSONObject().put("fresh", 1).put("written", 0).put("cacheRead", 0).put("cacheStored", 0))
        assertEquals("across 1 session, using 1 token.", story(one).headline.across?.text)
        val noSessions = full().put("newSessions", 0)
        assertEquals("using 2M tokens.", story(noSessions).headline.across?.text)
        val neither = noSessions.put("usage", JSONObject().put("fresh", 0).put("written", 0).put("cacheRead", 0).put("cacheStored", 0))
        assertNull(story(neither).headline.across)
    }

    @Test fun nothingRan() {
        val expected = mapOf(
            "day" to "Nothing ran today.", "week" to "Nothing ran this week.", "month" to "Nothing ran in the last 30 days.",
            "year" to "Nothing ran this year.", "lifetime" to "Nothing ran yet.",
        )
        for ((p, words) in expected) {
            val s = story(Samples.empty(p))
            assertEquals(words, s.headline.nothing)
            assertNull(s.headline.who)
            assertNull(s.where); assertNull(s.biggestDay); assertNull(s.longest); assertNull(s.runs)
            assertNull(s.happened); assertNull(s.details)
            assertEquals(listOf("Counted from the history on k1."), s.notes.map { it.text })
            assertEquals(30, s.strip.days.size)
        }
    }

    @Test fun whereItWent() {
        val w = story(full()).where!!
        assertEquals("Most of it went to nebrio (5h 26m), then site (2h).", w.sentence.text)
        assertEquals("Most of it went to nebrio, 5 hours 26 minutes, then site, 2 hours.", w.sentence.spoken)
        assertEquals("See all 3 projects", w.toggle)
        assertEquals(listOf("nebrio", "site", "tools"), w.rows.map { it.name })
        assertEquals("6 sessions and 2.9M tokens", w.rows[0].detail)
        assertEquals(1f, w.rows[0].fraction)
        assertTrue(w.rows[2].fraction < 0.1f)

        val two = full().put("projects", JSONArray().put(Samples.project("a", 2 * H)).put(Samples.project("b", H, tokens = 0, sessions = 1)))
        val w2 = story(two).where!!
        assertEquals("Most of it went to a (2h), then b (1h).", w2.sentence.text)
        assertNull(w2.toggle)

        val one = full().put("projects", JSONArray().put(Samples.project("solo", 2 * H)))
        assertEquals("It all went to solo.", story(one).where!!.sentence.text)
        assertNull(story(full().put("projects", JSONArray())).where)

        val many = JSONArray().put(Samples.project("a", 3 * H)).put(Samples.project("b", 2 * H, sessions = 1, tokens = 1))
            .put(Samples.project("c", H, sessions = 0, tokens = 0))
        val rows = story(full().put("projects", many)).where!!.rows
        assertEquals("1 session and 1 token", rows[1].detail)
        assertEquals("", rows[2].detail)
    }

    @Test fun biggestDay() {
        assertEquals("Your biggest day was Saturday 24 October, at 5½ hours.", story(full()).biggestDay?.text)
        assertEquals("Your biggest day was Saturday 24 October, at 5 and a half hours.", story(full()).biggestDay?.spoken)
        assertNull(story(full("day")).biggestDay)
        assertNull(story(full().put("peakDay", JSONObject.NULL)).biggestDay)
        val lastYear = full().put("peakDay", JSONObject().put("date", "2025-10-10").put("ms", 11 * H).put("tokens", 0))
        assertEquals("Your biggest day was Friday 10 October 2025, at 11 hours.", story(lastYear, Period.Lifetime).biggestDay?.text)
    }

    private fun full(p: String) = Samples.full(p)

    @Test fun longestSession() {
        assertEquals("The longest session was Fix the login, 3 hours in nebrio.", story(full()).longest?.text)
        val noTitle = full().put("longestRun", JSONObject().put("id", "x").put("title", "").put("project", "").put("ms", 40 * M).put("startedAt", 0))
        assertEquals("The longest session was 40 minutes.", story(noTitle).longest?.text)
        assertNull(story(full().apply { remove("longestRun") }).longest)
    }

    @Test fun runsAndLimits() {
        val r = story(full()).runs!!
        assertEquals("You're on a 4-day run and hit a limit 3 times.", r.sentence.text)
        assertEquals("Which limits", r.toggle)
        assertEquals(listOf(Row("The 5-hour window", "2 times"), Row("The weekly window", "once")), r.rows)

        fun limits(s: Long, w: Long, m: Long) = JSONObject().put("shortWindow", s).put("weeklyWindow", w).put("modelWindow", m)
        assertEquals("You're on a 4-day run and hit a limit once.", story(full().put("limitsReached", limits(0, 0, 1))).runs?.sentence?.text)
        assertEquals("A model's limit", story(full().put("limitsReached", limits(0, 0, 1))).runs?.rows?.single()?.label)
        val noLimits = story(full().put("limitsReached", limits(0, 0, 0))).runs!!
        assertEquals("You're on a 4-day run.", noLimits.sentence.text)
        assertNull(noLimits.toggle)
        assertEquals("You hit a limit once.", story(full().put("runOfDays", 1).put("limitsReached", limits(1, 0, 0))).runs?.sentence?.text)
        assertEquals("You hit a limit 3 times.", story(full().put("runOfDays", 0)).runs?.sentence?.text)
        assertNull(story(full().put("runOfDays", 1).put("limitsReached", limits(0, 0, 0))).runs)
        assertEquals("You're on a 2-day run.", story(full().put("runOfDays", 2).put("limitsReached", limits(0, 0, 0))).runs?.sentence?.text)
    }

    private fun happened(asked: Triple<Long, Long, Long>, tools: Long, files: Long, decisions: Pair<Long, Long>, top: JSONArray? = null): String? {
        val o = full()
            .put("asked", JSONObject().put("all", asked.first).put("viaApp", asked.second).put("dictated", asked.third))
            .put("toolRuns", JSONObject().put("all", tools).put("top", top ?: JSONArray().put(Samples.tool("Bash", tools / 2)).put(Samples.tool("Read", tools / 4))))
            .put("distinctFilesChanged", files)
            .put("decisions", JSONObject().put("all", decisions.first).put("onPhone", decisions.second).put("onServer", 0))
        return story(o).happened?.text
    }

    @Test fun whatHappened() {
        assertEquals(
            "You asked 45 times, 12 from your phone, 3 of them spoken. It ran 420 tools, mostly Bash, edited 64 files, and you approved 40 requests, 25 on your phone.",
            story(full()).happened?.text,
        )
        assertEquals("You asked 1 time.", happened(Triple(1, 0, 0), 0, 0, 0L to 0L))
        assertEquals("You asked 2,040 times, 1 from your phone.", happened(Triple(2040, 1, 0), 0, 0, 0L to 0L))
        assertEquals("It ran 420 tools, mostly Bash.", happened(Triple(0, 0, 0), 420, 0, 0L to 0L))
        assertEquals("It ran 1 tool.", happened(Triple(0, 0, 0), 1, 0, 0L to 0L, JSONArray().put(Samples.tool("Bash", 1))))
        assertEquals("It edited 1 file.", happened(Triple(0, 0, 0), 0, 1, 0L to 0L))
        assertEquals("You approved 1 request.", happened(Triple(0, 0, 0), 0, 0, 1L to 0L))
        assertEquals("You approved 5 requests, 5 on your phone.", happened(Triple(0, 0, 0), 0, 0, 5L to 5L))
        assertEquals("It ran 8 tools, mostly Bash, and edited 2 files.", happened(Triple(0, 0, 0), 8, 2, 0L to 0L))
        assertEquals("It edited 2 files and you approved 3 requests.", happened(Triple(0, 0, 0), 0, 2, 3L to 0L))
        assertEquals("It ran 8 tools, mostly Bash, and you approved 3 requests.", happened(Triple(0, 0, 0), 8, 0, 3L to 0L))
        assertEquals("It ran 8 tools and edited 2 files.", happened(Triple(0, 0, 0), 8, 2, 0L to 0L, JSONArray()))
        assertNull(happened(Triple(0, 0, 0), 0, 0, 0L to 0L))
    }

    @Test fun topToolAvoidsOtherAndMcp() {
        val top = JSONArray().put(Samples.tool("Other", 50)).put(Samples.tool("MCP", 30)).put(Samples.tool("Edit", 10))
        assertEquals("It ran 90 tools, mostly Edit.", happened(Triple(0, 0, 0), 90, 0, 0L to 0L, top))
        val onlyOther = JSONArray().put(Samples.tool("Other", 50)).put(Samples.tool("MCP", 30))
        assertEquals("It ran 90 tools, mostly Other.", happened(Triple(0, 0, 0), 90, 0, 0L to 0L, onlyOther))
        val all = JSONArray().put(Samples.tool("Bash", 9))
        assertEquals("It ran 9 tools, all Bash.", happened(Triple(0, 0, 0), 9, 0, 0L to 0L, all))
    }

    @Test fun details() {
        val d = story(full()).details!!
        assertEquals(listOf(Row("Hours worked", "12h 3m", "Hours worked, 12 hours 3 minutes"), Row("On the clock", "9h", "On the clock, 9 hours"), Row("Helpers", "2h", "Helpers, 2 hours")), d.time)
        assertEquals(listOf(100_000L, 200_000L, 1_500_000L, 200_000L), d.tokenSplit)
        assertEquals(listOf("New" to "100,000", "Written" to "200,000", "Cache read" to "1,500,000", "Cache stored" to "200,000"), d.tokens.map { it.label to it.value })
        assertNull(d.cacheNote) // 85% cache
        assertEquals(listOf("All tools" to "420", "Bash" to "200", "Edit" to "120", "Other" to "100"), d.tools.map { it.label to it.value })
        assertEquals(listOf("Sessions" to "3", "Helpers" to "4"), d.started.map { it.label to it.value })

        val cachey = full().put("usage", JSONObject().put("fresh", 5).put("written", 4).put("cacheRead", 90).put("cacheStored", 1))
        assertEquals("Almost all of this is cache.", story(cachey).details?.cacheNote)
        val exactly90 = full().put("usage", JSONObject().put("fresh", 5).put("written", 5).put("cacheRead", 90).put("cacheStored", 0))
        assertNull(story(exactly90).details?.cacheNote)
        val noHelpers = full().put("effort", JSONObject().put("summedMs", H).put("elapsedMs", H).put("helperMs", 0))
        assertEquals(2, story(noHelpers).details?.time?.size)
    }

    @Test fun notes() {
        assertEquals(listOf("Counted from the history on k1."), story(full()).notes.map { it.text })
        assertEquals(listOf("Counted from the history on all your servers."), story(full(), combined = true).notes.map { it.text })

        val since = Samples.noon(Samples.today.minusDays(3))
        val late = full().put("localCountsSince", since)
        assertEquals("Prompts and approvals from the app are counted from 24 October.", story(late).notes.first().text)

        val older = full("lifetime")
            .put("older", JSONObject().put("from", "2024-01-05").put("firstCountedDay", "2025-03-01").put("sessions", 1).put("toolRuns", 1))
        val notes = story(older).notes.map { it.text }
        assertEquals("Before 1 March 2025, only totals survive: 1 session and 1 tool run, back to 5 January 2024.", notes[0])
        val olderMany = full("lifetime")
            .put("older", JSONObject().put("from", "2024-01-05").put("firstCountedDay", "2026-03-01").put("sessions", 1200).put("toolRuns", 30))
        assertEquals("Before 1 March, only totals survive: 1,200 sessions and 30 tool runs, back to 5 January 2024.", story(olderMany).notes[0].text)
        // Only on All time; never added to the figures above.
        assertEquals(1, story(older.put("period", "week")).notes.size)
        assertEquals("across 3 sessions, using 2M tokens.", story(olderMany).headline.across?.text)
    }

    @Test fun strip() {
        val s = story(full()).strip
        assertEquals(30, s.days.size)
        assertTrue(s.days.last().isToday)
        assertEquals(1, s.days.count { it.isToday })
        assertEquals("Tue 27 Oct: 2h and 2M tokens.", s.days.last().line)
        assertEquals("Tuesday 27 October: 2 hours and 2 million tokens.", s.days.last().spoken)
        assertEquals("Sun 25 Oct: 5h 26m and 2M tokens.", s.days[27].line)
        assertEquals(1f, s.days[27].fraction)
        assertEquals("Mon 28 Sep: nothing ran.", s.days.first().line)
        assertEquals(0f, s.days.first().fraction)
        assertEquals("The last 30 days, one bar a day. The busiest was Sunday 25 October, at 5 hours 26 minutes.", s.summary)
    }

    @Test fun stripEmptyAndShort() {
        val s = story(Samples.empty()).strip
        assertEquals(30, s.days.size)
        assertTrue(s.days.all { it.ms == 0L && it.fraction == 0f })
        assertEquals("The last 30 days, one bar a day: nothing ran.", s.summary)
        val none = story(full().put("trailing30", JSONArray())).strip
        assertEquals(30, none.days.size)
        assertEquals(Samples.today, none.days.last().date)
        val short = story(full().put("trailing30", JSONArray().put(Samples.days(mapOf(0 to H)).getJSONObject(29)))).strip
        assertEquals(30, short.days.size)
        assertEquals(Samples.today.minusDays(29), short.days.first().date)
        assertEquals(H, short.days.last().ms)
    }

    @Test fun noStrongFiguresInMutedWords() {
        val bits = story(full()).happened!!.line.bits
        assertEquals(listOf("45", "12", "3", "420", "Bash", "64", "40", "25"), bits.filter { it.strong }.map { it.text })
        assertNotNull(bits.firstOrNull { !it.strong && it.text.contains("times") })
    }
}
