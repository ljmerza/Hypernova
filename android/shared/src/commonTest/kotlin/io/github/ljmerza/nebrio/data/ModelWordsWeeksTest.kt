package io.github.ljmerza.nebrio.data

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val HOUR = 60L * 60 * 1000
private const val WEEK = 7 * 24 * HOUR
private const val NOW = 1_800_000_000_000L

class ModelWordsWeeksTest {
    private fun held(window: String, label: String?, resetsAt: Long?, credits: Boolean = false, state: String = Identity.CAPPED) =
        Identity(condition = state, cap = Identity.Cap(window, label, resetsAt, null, credits), beganTime = NOW - HOUR)

    private val free = Identity(condition = Identity.FINE)

    // ── decode ──

    @Test fun wireSpecExample() {
        val a = JSONArray("""[{"caption":"Haiku","percentUsed":7.25,"refillTime":2000000000000},{"caption":"Opus 4.1","percentUsed":"60"},{"caption":" ","percentUsed":3},{"caption":"X"},"oops"]""")
        assertEquals(
            listOf(LlmWeekRecord("Haiku", 7.25, 2_000_000_000_000L), LlmWeekRecord("Opus 4.1", 60.0, null)),
            LlmWeeks.decode(a),
        )
    }

    @Test fun wireMissingList() {
        assertEquals(emptyList<LlmWeekRecord>(), LlmWeeks.decode(null))
        assertEquals(emptyList<LlmWeekRecord>(), LlmWeeks.decode(JSONArray()))
    }

    @Test fun wireSkipsNonObjects() {
        val a = JSONArray("""[1, "x", null, [], true, {"caption":"Haiku","percentUsed":1}]""")
        assertEquals(listOf(LlmWeekRecord("Haiku", 1.0, null)), LlmWeeks.decode(a))
    }

    @Test fun wireResets() {
        val a = JSONArray(
            """[{"caption":"A","percentUsed":1,"refillTime":0},{"caption":"B","percentUsed":2,"refillTime":-5},{"caption":"C","percentUsed":3},
               {"caption":"D","percentUsed":4,"refillTime":"soon"},{"caption":"E","percentUsed":5,"refillTime":null},{"caption":"F","percentUsed":6,"refillTime":"1900000000000"}]""",
        )
        assertEquals(
            listOf(null, null, null, null, null, 1_900_000_000_000L),
            LlmWeeks.decode(a).map { it.refillTime },
        )
        assertEquals(listOf("A", "B", "C", "D", "E", "F"), LlmWeeks.decode(a).map { it.caption })
    }

    @Test fun wirePct() {
        val a = JSONArray(
            """[{"caption":"A","percentUsed":"12.5"},{"caption":"B","percentUsed":"many"},{"caption":"C","percentUsed":null},{"caption":"D","percentUsed":0},
               {"caption":"E","percentUsed":" 4"},{"caption":7,"percentUsed":150}]""",
        )
        assertEquals(
            listOf(LlmWeekRecord("A", 12.5, null), LlmWeekRecord("D", 0.0, null), LlmWeekRecord("7", 150.0, null)),
            LlmWeeks.decode(a),
        )
    }

    @Test fun wireNoLongerReadsOldNames() {
        val a = JSONArray("""[{"label":"Haiku","pct":7.25,"resetsAt":2000000000000},{"caption":"Opus","pct":5},{"label":"Sonnet","percentUsed":5},{"caption":"Fable","percentUsed":5,"resetsAt":2000000000000}]""")
        assertEquals(listOf(LlmWeekRecord("Fable", 5.0, null)), LlmWeeks.decode(a))
    }

    @Test fun wireMissingLabel() {
        val a = JSONArray("""[{"percentUsed":3},{"caption":null,"percentUsed":3},{"caption":"","percentUsed":3},{"caption":"Sonnet","percentUsed":3}]""")
        assertEquals(listOf("Sonnet"), LlmWeeks.decode(a).map { it.caption })
    }

    // ── build ──

    @Test fun beforeReset() {
        val r = NOW + 3 * HOUR
        assertEquals(listOf(LlmWeek("Haiku", 0.4f, r)), LlmWeeks.build(listOf(LlmWeekRecord("Haiku", 40.0, r)), free, NOW))
    }

    @Test fun noReset() {
        assertEquals(listOf(LlmWeek("Haiku", 0.4f, null)), LlmWeeks.build(listOf(LlmWeekRecord("Haiku", 40.0, null)), free, NOW))
    }

    @Test fun exactlyAtReset() {
        assertEquals(listOf(LlmWeek("Haiku", 0f, NOW + WEEK)), LlmWeeks.build(listOf(LlmWeekRecord("Haiku", 90.0, NOW)), free, NOW))
    }

    @Test fun justAfterReset() {
        assertEquals(LlmWeek("Haiku", 0f, NOW - 1 + WEEK), LlmWeeks.build(listOf(LlmWeekRecord("Haiku", 90.0, NOW - 1)), free, NOW)[0])
    }

    @Test fun longAfterResetMovesOnWholeWeeks() {
        val r = NOW - (5 * WEEK) / 2
        assertEquals(LlmWeek("Haiku", 0f, r + 3 * WEEK), LlmWeeks.build(listOf(LlmWeekRecord("Haiku", 90.0, r)), free, NOW)[0])
        val exact = NOW - 4 * WEEK
        assertEquals(LlmWeek("Haiku", 0f, NOW + WEEK), LlmWeeks.build(listOf(LlmWeekRecord("Haiku", 90.0, exact)), free, NOW)[0])
        val long = NOW - 52 * WEEK - HOUR
        val got = LlmWeeks.build(listOf(LlmWeekRecord("Haiku", 90.0, long)), free, NOW)[0].refillTime!!
        assertEquals(NOW + WEEK - HOUR, got)
    }

    @Test fun clamped() {
        val got = LlmWeeks.build(listOf(LlmWeekRecord("A", -5.0, null), LlmWeekRecord("B", 250.0, null), LlmWeekRecord("C", 100.0, null), LlmWeekRecord("D", 0.0, null)), free, NOW)
        assertEquals(listOf(0f, 1f, 1f, 0f), got.map { it.percentUsed })
        assertEquals(listOf("A", "B", "C", "D"), got.map { it.caption })
        assertTrue(got[1].whole)
        assertFalse(got[3].whole)
    }

    @Test fun keepsOrderAndLabels() {
        val wire = listOf(LlmWeekRecord("Opus", 10.0, null), LlmWeekRecord(" Haiku 4.5 ", 20.0, null), LlmWeekRecord("Sonnet", 30.0, null))
        assertEquals(listOf("Opus", " Haiku 4.5 ", "Sonnet"), LlmWeeks.build(wire, free, NOW).map { it.caption })
        assertEquals(emptyList<LlmWeek>(), LlmWeeks.build(emptyList(), held("llm_window", "Haiku limit", null), NOW))
    }

    @Test fun modelLimitFillsTheSameFamily() {
        val lifts = NOW + 5 * HOUR
        val weekReset = NOW + 3 * 24 * HOUR
        val wire = listOf(
            LlmWeekRecord("Haiku", 10.0, weekReset),
            LlmWeekRecord("haiku 4.5", 20.0, weekReset),
            LlmWeekRecord("Opus", 30.0, weekReset),
            LlmWeekRecord("HAIKU", 40.0, null),
        )
        val got = LlmWeeks.build(wire, held("llm_window", "Haiku limit", lifts), NOW)
        assertEquals(
            listOf(
                LlmWeek("Haiku", 1f, lifts),
                LlmWeek("haiku 4.5", 1f, lifts),
                LlmWeek("Opus", 0.3f, weekReset),
                LlmWeek("HAIKU", 1f, lifts),
            ),
            got,
        )
        assertTrue(got[0].whole)
    }

    @Test fun modelLimitWithoutResetKeepsTheWeeks() {
        val weekReset = NOW + 3 * 24 * HOUR
        val rolled = NOW - HOUR
        val wire = listOf(LlmWeekRecord("Haiku", 10.0, weekReset), LlmWeekRecord("Haiku 4.5", 10.0, rolled), LlmWeekRecord("Haiku", 10.0, null))
        val got = LlmWeeks.build(wire, held("llm_window", "  haiku limit", null), NOW)
        assertEquals(
            listOf(LlmWeek("Haiku", 1f, weekReset), LlmWeek("Haiku 4.5", 1f, rolled + WEEK), LlmWeek("Haiku", 1f, null)),
            got,
        )
    }

    @Test fun noCreditStateAlsoHolds() {
        val got = LlmWeeks.build(listOf(LlmWeekRecord("Haiku", 10.0, null)), held("llm_window", "Haiku limit", null, state = Identity.CREDIT_OUT), NOW)
        assertEquals(1f, got[0].percentUsed)
    }

    @Test fun limitsThatFillNothing() {
        val r = NOW + 2 * 24 * HOUR
        val wire = listOf(LlmWeekRecord("Haiku", 10.0, r))
        val plain = listOf(LlmWeek("Haiku", 0.1f, r))
        // usage credits paying past it
        assertEquals(plain, LlmWeeks.build(wire, held("llm_window", "Haiku limit", NOW + HOUR, credits = true), NOW))
        // another model's limit
        assertEquals(plain, LlmWeeks.build(wire, held("llm_window", "Opus limit", NOW + HOUR), NOW))
        // a five-hour limit, a weekly one, a credits one
        assertEquals(plain, LlmWeeks.build(wire, held("short_window", "Haiku limit", NOW + HOUR), NOW))
        assertEquals(plain, LlmWeeks.build(wire, held("weekly_window", "Haiku limit", NOW + HOUR), NOW))
        assertEquals(plain, LlmWeeks.build(wire, held("prepaid", "Haiku limit", NOW + HOUR), NOW))
        // an account that isn't held
        assertEquals(plain, LlmWeeks.build(wire, held("llm_window", "Haiku limit", NOW + HOUR, state = Identity.FINE), NOW))
        assertEquals(plain, LlmWeeks.build(wire, held("llm_window", "Haiku limit", NOW + HOUR, state = Identity.SIGNED_OUT), NOW))
        assertEquals(plain, LlmWeeks.build(wire, free, NOW))
        // a limit whose reset has passed, or is exactly now
        assertEquals(plain, LlmWeeks.build(wire, held("llm_window", "Haiku limit", NOW - HOUR), NOW))
        assertEquals(plain, LlmWeeks.build(wire, held("llm_window", "Haiku limit", NOW), NOW))
        // a limit with no words, or none at all
        assertEquals(plain, LlmWeeks.build(wire, held("llm_window", "   ", NOW + HOUR), NOW))
        assertEquals(plain, LlmWeeks.build(wire, held("llm_window", null, NOW + HOUR), NOW))
        // a label that only starts with the same letters
        assertEquals(plain, LlmWeeks.build(wire, held("llm_window", "Haikus limit", NOW + HOUR), NOW))
    }

    @Test fun onlyLlmWindowIsOneModelsLimit() {
        val r = NOW + 2 * 24 * HOUR
        val wire = listOf(LlmWeekRecord("Haiku", 10.0, r), LlmWeekRecord("haiku 4.5", 20.0, null))
        val plain = listOf(LlmWeek("Haiku", 0.1f, r), LlmWeek("haiku 4.5", 0.2f, null))
        val words = listOf("model", "short_window", "weekly_window", "prepaid", "", " ", "llm", "LLM_WINDOW", "llm_window ", "five_hour", "seven_day", "credits")
        for (word in words) {
            assertEquals("bucket \"$word\"", plain, LlmWeeks.build(wire, held(word, "Haiku limit", NOW + HOUR), NOW))
            assertEquals("bucket \"$word\", no reset", plain, LlmWeeks.build(wire, held(word, "Haiku", null), NOW))
            assertEquals("bucket \"$word\", no credits state", plain, LlmWeeks.build(wire, held(word, "haiku limit", null, state = Identity.CREDIT_OUT), NOW))
        }
        // the same limit under the server's word fills both weeks
        val lifts = NOW + HOUR
        assertEquals(
            listOf(LlmWeek("Haiku", 1f, lifts), LlmWeek("haiku 4.5", 1f, lifts)),
            LlmWeeks.build(wire, held("llm_window", "Haiku limit", lifts), NOW),
        )
    }

    @Test fun emptyWeekLabelIsNeverFilled() {
        val wire = listOf(LlmWeekRecord(" ", 10.0, null))
        assertEquals(0.1f, LlmWeeks.build(wire, held("llm_window", " ", null), NOW)[0].percentUsed)
    }

    // ── whole and tail ──

    @Test fun full() {
        assertTrue(LlmWeek("A", 0.999f, null).whole)
        assertTrue(LlmWeek("A", 1f, null).whole)
        assertFalse(LlmWeek("A", 0.998f, null).whole)
    }

    @Test fun trailRows() {
        assertEquals(LlmWeeks.Tail.Blank, LlmWeeks.tail(LlmWeek("A", 0.5f, null), NOW))
        assertEquals(LlmWeeks.Tail.Capped(0), LlmWeeks.tail(LlmWeek("A", 1f, null), NOW))
        assertEquals(LlmWeeks.Tail.Capped(3 * HOUR), LlmWeeks.tail(LlmWeek("A", 1f, NOW + 3 * HOUR), NOW))
        assertEquals(LlmWeeks.Tail.Capped(50 * HOUR), LlmWeeks.tail(LlmWeek("A", 1f, NOW + 50 * HOUR), NOW))
        assertEquals(LlmWeeks.Tail.Capped(0), LlmWeeks.tail(LlmWeek("A", 1f, NOW - HOUR), NOW))
        assertEquals(LlmWeeks.Tail.At(NOW + 50 * HOUR), LlmWeeks.tail(LlmWeek("A", 0.2f, NOW + 50 * HOUR), NOW))
        assertEquals(LlmWeeks.Tail.After(3 * HOUR), LlmWeeks.tail(LlmWeek("A", 0.2f, NOW + 3 * HOUR), NOW))
    }

    @Test fun trailAroundTwentyHours() {
        val at20 = NOW + 20 * HOUR
        assertEquals(LlmWeeks.Tail.After(20 * HOUR), LlmWeeks.tail(LlmWeek("A", 0.2f, at20), NOW))
        assertEquals(LlmWeeks.Tail.At(at20 + 1), LlmWeeks.tail(LlmWeek("A", 0.2f, at20 + 1), NOW))
        assertEquals(LlmWeeks.Tail.After(0), LlmWeeks.tail(LlmWeek("A", 0.2f, NOW - 5 * HOUR), NOW))
        assertEquals(LlmWeeks.Tail.After(0), LlmWeeks.tail(LlmWeek("A", 0.2f, NOW), NOW))
    }

    @Test fun trailFullThreshold() {
        val r = NOW + 50 * HOUR
        assertEquals(LlmWeeks.Tail.Capped(50 * HOUR), LlmWeeks.tail(LlmWeek("A", 0.999f, r), NOW))
        assertEquals(LlmWeeks.Tail.At(r), LlmWeeks.tail(LlmWeek("A", 0.998f, r), NOW))
        assertEquals(LlmWeeks.Tail.Blank, LlmWeeks.tail(LlmWeek("A", 0.998f, null), NOW))
        assertEquals(LlmWeeks.Tail.Capped(0), LlmWeeks.tail(LlmWeek("A", 0.999f, null), NOW))
    }

    @Test fun ofThenTrail() {
        val lifts = NOW + 2 * HOUR
        val weeks = LlmWeeks.build(listOf(LlmWeekRecord("Haiku", 5.0, NOW + 4 * 24 * HOUR)), held("llm_window", "Haiku limit", lifts), NOW)
        assertEquals(LlmWeeks.Tail.Capped(2 * HOUR), LlmWeeks.tail(weeks[0], NOW))
    }
}
