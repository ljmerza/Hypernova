package com.prudnikweb.hypernova.data.activity

import com.prudnikweb.hypernova.data.activity.Samples.H
import com.prudnikweb.hypernova.data.activity.Samples.M
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoryTest {
    private val zone = ZoneId.systemDefault()

    private fun story(o: JSONObject, period: Period = ReportParser.periodOf(o.getString("span"))!!, combined: Boolean = false) =
        StoryWriter.write(Samples.parse(o), period, combined, "juniper", zone, Samples.today)

    private fun full(p: String = "last7") = Samples.full(p)

    private fun limits(s: Long, w: Long, m: Long) = JSONObject().put("shortWindow", s).put("weeklyWindow", w).put("modelWindow", m)

    // 1. Headline

    @Test fun headline() {
        val h = story(full()).headline
        assertEquals(12 * H + 3 * M, h.durationMs)
        assertEquals(listOf("3 sessions", "2M tokens"), h.figures)
        assertNull(h.split)
        assertNull(h.nothing)
        assertEquals("12 hours 3 minutes worked, 3 sessions, 2 million tokens.", h.spoken)
    }

    @Test fun headlineWithBothAgents() {
        val both = full().put("perEngine", JSONObject().put("claude", Samples.agent(5 * H + 10 * M)).put("codex", Samples.agent(H + 20 * M)))
        val h = story(both).headline
        assertEquals("Claude 5h 10m and Codex 1h 20m.", h.split)
        assertTrue(h.spoken.endsWith("Claude 5 hours 10 minutes and Codex 1 hour 20 minutes."))
        val codexOnly = full().put("perEngine", JSONObject().put("claude", Samples.agent(0)).put("codex", Samples.agent(H)))
        assertNull(story(codexOnly).headline.split)
    }

    @Test fun headlineSingularsAndMissingFigures() {
        val one = full().put("newChats", 1)
            .put("unitTotals", JSONObject().put("newUnits", 1).put("outUnits", 0).put("reusedUnits", 0).put("cacheStored", 0))
        assertEquals(listOf("1 session", "1 token"), story(one).headline.figures)
        val noSessions = full().put("newChats", 0)
        assertEquals(listOf("2M tokens"), story(noSessions).headline.figures)
        val neither = noSessions.put("unitTotals", JSONObject().put("newUnits", 0).put("outUnits", 0).put("reusedUnits", 0).put("cacheStored", 0))
        assertEquals(emptyList(), story(neither).headline.figures)
        assertEquals("12 hours 3 minutes worked.", story(neither).headline.spoken)
    }

    @Test fun nothingRanLeavesOnlyTheSentenceAndTheFirstChart() {
        val expected = mapOf(
            "today" to "Nothing ran today.", "last7" to "Nothing ran this week.", "last30" to "Nothing ran in the last 30 days.",
            "sinceJanuary" to "Nothing ran this year.", "lifetime" to "Nothing ran yet.",
        )
        for ((p, words) in expected) {
            // Even with work earlier in the 30 days and leftovers elsewhere, nothing else is shown.
            val o = Samples.empty(p).put("trailing30", Samples.days(mapOf(5 to H)))
                .put("workspaces", JSONArray().put(Samples.project("x", 0)))
            val s = story(o)
            assertEquals(words, s.headline.nothing)
            assertEquals(words, s.headline.spoken)
            assertEquals(30, s.days.days.size)
            assertNull(s.days.tokens)
            assertNull(s.peak); assertNull(s.projects); assertNull(s.tokenMix); assertNull(s.tools)
            assertNull(s.time); assertNull(s.agents); assertNull(s.you)
            assertEquals(emptyList(), s.sentences)
            assertEquals(listOf("Counted from the history on juniper."), s.notes.map { it.text })
        }
    }

    // 2–4. Day charts

    @Test fun hoursChart() {
        val d = story(full()).days
        assertEquals("Hours, last 30 days", d.hours.title)
        assertEquals(30, d.days.size)
        assertTrue(d.days.last().isToday)
        assertEquals(1, d.days.count { it.isToday })
        assertEquals(1f, d.hours.fractions[27])
        assertEquals(0f, d.hours.fractions[0])
        assertEquals((2.0 * 60 / 326).toFloat(), d.hours.fractions[29], 0.001f)
        assertEquals("Tue 27 Oct: 2h and 2M tokens.", d.days.last().line)
        assertEquals("Tuesday 27 October: 2 hours and 2 million tokens.", d.days.last().spoken)
        assertEquals("Sun 25 Oct: 5h 26m and 2M tokens.", d.days[27].line)
        assertEquals("Mon 28 Sep: nothing ran.", d.days.first().line)
        assertEquals("Hours, last 30 days, one bar a day. The busiest was Sunday 25 October, at 5 hours 26 minutes.", d.hours.summary)
    }

    @Test fun tokensChart() {
        val t30 = Samples.days(mapOf(0 to H, 1 to H)).apply { getJSONObject(28).put("units", 4_000_000) }
        val d = story(full().put("trailing30", t30)).days
        val t = d.tokens!!
        assertEquals("Tokens, last 30 days", t.title)
        assertEquals(1f, t.fractions[28])
        assertEquals(0.5f, t.fractions[29])
        assertEquals(0f, t.fractions[0])
        assertEquals("Tokens, last 30 days, one bar a day. The most was Monday 26 October, with 4 million tokens.", t.summary)
        // With work this period but no tokens in the 30 days, the tokens chart is left out.
        assertNull(story(full().put("trailing30", Samples.days(mapOf(0 to H), tokens = 0))).days.tokens)
    }

    @Test fun chartsEmptyAndShort() {
        val s = story(Samples.empty()).days
        assertEquals(30, s.days.size)
        assertTrue(s.hours.fractions.all { it == 0f })
        assertEquals("Hours, last 30 days, one bar a day: nothing ran.", s.hours.summary)
        val none = story(full().put("trailing30", JSONArray())).days
        assertEquals(30, none.days.size)
        assertEquals(Samples.today, none.days.last().date)
        assertNull(none.tokens)
        val short = story(full().put("trailing30", JSONArray().put(Samples.days(mapOf(0 to H)).getJSONObject(29)))).days
        assertEquals(30, short.days.size)
        assertEquals(Samples.today.minusDays(29), short.days.first().date)
        assertEquals(H, short.days.last().ms)
        assertEquals(1f, short.hours.fractions.last())
    }

    @Test fun busiestLine() {
        assertEquals("Busiest: Sat 24 Oct, 5h 26m", story(full()).peak?.text)
        assertEquals("Busiest day: Saturday 24 October, 5 hours 26 minutes.", story(full()).peak?.spoken)
        assertNull(story(full("today")).peak)
        assertNull(story(full().put("peakDay", JSONObject.NULL)).peak)
        val lastYear = full().put("peakDay", JSONObject().put("date", "2025-10-10").put("timeSpent", 11 * H).put("units", 0))
        assertEquals("Busiest: Fri 10 Oct 2025, 11h", story(lastYear, Period.Lifetime).peak?.text)
    }

    // 5. Projects

    @Test fun projects() {
        val p = story(full()).projects!!
        assertEquals("Projects", p.title)
        assertEquals(listOf("nebrio", "site", "tools"), p.rows.map { it.label })
        assertEquals(listOf("5h 26m", "2h", "30m"), p.rows.map { it.value })
        assertEquals("6 sessions and 2.9M tokens", p.rows[0].detail)
        assertEquals(listOf(1f, 120f / 326, 30f / 326), p.rows.map { it.fraction })
        assertEquals(listOf(true, false, false), p.rows.map { it.emphasised })
        assertEquals("nebrio, 5 hours 26 minutes, 6 sessions and 2.9 million tokens", p.rows[0].spoken)

        val one = story(full().put("workspaces", JSONArray().put(Samples.project("solo", 2 * H, tokens = 1, sessions = 1)))).projects!!
        assertEquals(1, one.rows.size)
        assertEquals("1 session and 1 token", one.rows[0].detail)
        assertEquals(1f, one.rows[0].fraction)
        assertNull(story(full().put("workspaces", JSONArray())).projects)

        val nine = JSONArray().apply { for (i in 1..9) put(Samples.project("p$i", i * H, sessions = 0, tokens = 0)) }
        val many = story(full().put("workspaces", nine)).projects!!
        assertEquals((9 downTo 2).map { "p$it" }, many.rows.map { it.label })
        assertNull(many.rows[0].detail)
        assertEquals(2f / 9, many.rows.last().fraction, 0.0001f)
    }

    // 6. Token mix

    @Test fun tokenMix() {
        val m = story(full()).tokenMix!!
        assertEquals(listOf("New", "Written", "Cache read", "Cache stored"), m.split.segments.map { it.label })
        assertEquals(listOf(100_000L, 200_000L, 1_500_000L, 200_000L), m.split.segments.map { it.amount })
        assertEquals(listOf("100k", "200k", "1.5M", "200k"), m.split.segments.map { it.value })
        assertEquals(
            "Token mix: 100 thousand new, 200 thousand written, 1.5 million cache read, 200 thousand cache stored.",
            m.split.spoken,
        )
        assertNull(m.cacheNote) // 85% cache
        val cachey = full().put("unitTotals", JSONObject().put("newUnits", 5).put("outUnits", 4).put("reusedUnits", 90).put("cacheStored", 1))
        assertEquals("Almost all of this is cache.", story(cachey).tokenMix?.cacheNote)
        val exactly90 = full().put("unitTotals", JSONObject().put("newUnits", 5).put("outUnits", 5).put("reusedUnits", 90).put("cacheStored", 0))
        assertNull(story(exactly90).tokenMix?.cacheNote)
        val none = full().put("unitTotals", JSONObject().put("newUnits", 0).put("outUnits", 0).put("reusedUnits", 0).put("cacheStored", 0))
        assertNull(story(none).tokenMix)
    }

    // 7. Tools

    private fun tools(all: Long, vararg top: Pair<String, Long>) =
        story(full().put("toolRuns", JSONObject().put("overall", all).put("leaders", JSONArray().apply { for ((t, n) in top) put(Samples.tool(t, n)) }))).tools

    @Test fun tools() {
        val t = story(full()).tools!!
        assertEquals("Tools, 420 runs", t.title)
        assertEquals(listOf("Bash", "Edit", "Other"), t.rows.map { it.label })
        assertEquals(listOf("200", "120", "100"), t.rows.map { it.value })
        assertEquals(listOf(1f, 0.6f, 0.5f), t.rows.map { it.fraction })
        assertEquals("Bash, 200 runs", t.rows[0].spoken)
        assertTrue(t.rows[0].emphasised)

        // Other goes last even when the server sent it first; scaling is to the largest entry.
        val o = tools(2_040, "Other" to 1_000, "Read" to 500, "Bash" to 540)!!
        assertEquals("Tools, 2,040 runs", o.title)
        assertEquals(listOf("Read", "Bash", "Other"), o.rows.map { it.label })
        assertEquals(listOf(0.5f, 0.54f, 1f), o.rows.map { it.fraction })
        assertEquals("1,000", o.rows.last().value)

        val one = tools(1, "Bash" to 1)!!
        assertEquals("Tools, 1 run", one.title)
        assertEquals("Bash, 1 run", one.rows.single().spoken)
        assertNull(tools(0))
    }

    // 8. Time

    @Test fun time() {
        val t = story(full()).time!!
        assertEquals("Time", t.bars.title)
        assertEquals(listOf("Worked", "On the clock", "Helpers"), t.bars.rows.map { it.label })
        assertEquals(listOf("12h 3m", "9h", "2h"), t.bars.rows.map { it.value })
        assertEquals(1f, t.bars.rows[0].fraction)
        assertEquals(540f / 723, t.bars.rows[1].fraction, 0.0001f)
        assertEquals("Worked, 12 hours 3 minutes", t.bars.rows[0].spoken)
        assertEquals("4 helper agents started", t.helpersNote)

        // Scaled to the largest, whichever it is; helpers left out at zero.
        val clock = story(full().put("timeUse", JSONObject().put("summedMs", H).put("elapsedMs", 4 * H).put("helperMs", 0)).put("helpersStarted", 1)).time!!
        assertEquals(listOf("Worked", "On the clock"), clock.bars.rows.map { it.label })
        assertEquals(listOf(0.25f, 1f), clock.bars.rows.map { it.fraction })
        assertEquals("1 helper agent started", clock.helpersNote)
        assertNull(story(full().put("helpersStarted", 0)).time?.helpersNote)
    }

    // 9. Agents

    @Test fun agents() {
        assertNull(story(full()).agents)
        val both = full().put("perEngine", JSONObject().put("claude", Samples.agent(5 * H + 10 * M)).put("codex", Samples.agent(H + 20 * M)))
        val a = story(both).agents!!
        assertEquals(listOf("Claude" to "5h 10m", "Codex" to "1h 20m"), a.segments.map { it.label to it.value })
        assertEquals("Agents: Claude 5 hours 10 minutes, Codex 1 hour 20 minutes.", a.spoken)
        val codexOnly = full().put("perEngine", JSONObject().put("claude", Samples.agent(0)).put("codex", Samples.agent(H)))
        assertNull(story(codexOnly).agents)
    }

    // 10. You

    private fun you(asked: Triple<Long, Long, Long>, decisions: Triple<Long, Long, Long>, files: Long) = story(
        full()
            .put("prompted", JSONObject().put("overall", asked.first).put("viaApp", asked.second).put("spoken", asked.third))
            .put("decisions", JSONObject().put("overall", decisions.first).put("onPhone", decisions.second).put("onServer", decisions.third))
            .put("distinctFilesChanged", files),
    ).you

    @Test fun you() {
        val y = story(full()).you!!
        val (asked, approved) = y.rows
        assertEquals("Asked" to "45", asked.label to asked.total)
        assertEquals(
            listOf("On your phone by voice" to 3L, "On your phone otherwise" to 9L, "Elsewhere" to 33L),
            asked.split.segments.map { it.label to it.amount },
        )
        assertEquals("Asked 45: On your phone by voice 3, On your phone otherwise 9, Elsewhere 33.", asked.spoken)
        assertEquals("Approved" to "40", approved.label to approved.total)
        assertEquals(listOf("On your phone" to 25L, "On the server" to 15L), approved.split.segments.map { it.label to it.amount })
        assertEquals("Edited 64 files.", y.edited)

        // Each part left out at zero, and zero segments left out of the split.
        val onlyEdited = you(Triple(0, 0, 0), Triple(0, 0, 0), 1)!!
        assertEquals(emptyList(), onlyEdited.rows)
        assertEquals("Edited 1 file.", onlyEdited.edited)
        val onlyAsked = you(Triple(2_040, 0, 0), Triple(0, 0, 0), 0)!!
        assertEquals(listOf("Asked"), onlyAsked.rows.map { it.label })
        assertEquals("2,040", onlyAsked.rows[0].total)
        assertEquals(listOf("Elsewhere" to "2,040"), onlyAsked.rows[0].split.segments.map { it.label to it.value })
        assertNull(onlyAsked.edited)
        val allPhone = you(Triple(1, 1, 1), Triple(1, 1, 0), 0)!!
        assertEquals(listOf("On your phone by voice"), allPhone.rows[0].split.segments.map { it.label })
        assertEquals(listOf("On your phone"), allPhone.rows[1].split.segments.map { it.label })
        assertNull(you(Triple(0, 0, 0), Triple(0, 0, 0), 0))
    }

    // 11. Sentences

    @Test fun longestSession() {
        assertEquals("The longest session was Fix the login, 3 hours in nebrio.", story(full()).sentences[0].text)
        val noTitle = full().put("longestRun", JSONObject().put("ref", "x").put("heading", "").put("workspace", "").put("timeSpent", 40 * M).put("launchTime", 0))
        assertEquals("The longest session was 40 minutes.", story(noTitle).sentences[0].text)
        val none = story(full().apply { remove("longestRun") }).sentences.map { it.text }
        assertEquals(listOf("You're on a 4-day run and hit limits 3 times: 2 five-hour, 1 weekly."), none)
    }

    private fun runs(run: Long, s: Long, w: Long, m: Long) =
        StoryWriter.runs(run, Samples.parse(full().put("limitsReached", limits(s, w, m))).limitsReached)?.text

    @Test fun runsAndLimits() {
        assertEquals("You're on a 4-day run and hit limits 3 times: 2 five-hour, 1 weekly.", story(full()).sentences[1].text)
        assertEquals("You're on a 4-day run and hit the 5-hour limit once.", runs(4, 1, 0, 0))
        assertEquals("You're on a 2-day run and hit the weekly limit twice.", runs(2, 0, 2, 0))
        assertEquals("You're on a 3-day run and hit a model's limit 5 times.", runs(3, 0, 0, 5))
        assertEquals("You hit the weekly limit twice.", runs(1, 0, 2, 0))
        assertEquals("You hit the 5-hour limit once.", runs(0, 1, 0, 0))
        assertEquals("You hit limits twice: 1 five-hour, 1 model.", runs(0, 1, 0, 1))
        assertEquals("You're on a 9-day run and hit limits 6 times: 3 five-hour, 2 weekly, 1 model.", runs(9, 3, 2, 1))
        assertEquals("You're on a 2-day run.", runs(2, 0, 0, 0))
        assertNull(runs(1, 0, 0, 0))
        assertEquals(
            listOf("The longest session was Fix the login, 3 hours in nebrio."),
            story(full().put("runOfDays", 0).put("limitsReached", limits(0, 0, 0))).sentences.map { it.text },
        )
    }

    // 12. Notes

    @Test fun notes() {
        assertEquals(listOf("Counted from the history on juniper."), story(full()).notes.map { it.text })
        assertEquals(listOf("Counted from the history on all your servers."), story(full(), combined = true).notes.map { it.text })

        val since = Samples.noon(Samples.today.minusDays(3))
        val late = full().put("localCountsSince", since)
        assertEquals("Prompts and approvals from the app are counted from 24 October.", story(late).notes.first().text)

        val older = full("lifetime")
            .put("earlierVersions", JSONObject().put("startDay", "2024-01-05").put("firstCountedDay", "2025-03-01").put("chats", 1).put("toolRuns", 1))
        val notes = story(older).notes.map { it.text }
        assertEquals("Before 1 March 2025, only totals survive: 1 session and 1 tool run, back to 5 January 2024.", notes[0])
        val olderMany = full("lifetime")
            .put("earlierVersions", JSONObject().put("startDay", "2024-01-05").put("firstCountedDay", "2026-03-01").put("chats", 1200).put("toolRuns", 30))
        assertEquals("Before 1 March, only totals survive: 1,200 sessions and 30 tool runs, back to 5 January 2024.", story(olderMany).notes[0].text)
        // Only on All time; never added to the figures above.
        assertEquals(1, story(older.put("span", "last7")).notes.size)
        assertEquals(listOf("3 sessions", "2M tokens"), story(olderMany).headline.figures)
    }

    @Test fun noSeparatorsAnywhere() {
        val s = story(full().put("perEngine", JSONObject().put("claude", Samples.agent(H)).put("codex", Samples.agent(H))))
        val words = listOfNotNull(s.headline.split, s.peak?.text) + s.headline.figures + s.sentences.map { it.text } +
            s.notes.map { it.text } + s.days.days.map { it.line }
        assertTrue(words.none { "·" in it })
    }
}
