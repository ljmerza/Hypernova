package com.prudnikweb.hypernova.data

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val HOUR = 60L * 60 * 1000
private const val WEEK = 7 * 24 * HOUR
private const val NOW = 1_800_000_000_000L

class ModelWordsWeeksTest {
    private fun held(window: String, label: String?, resetsAt: Long?, credits: Boolean = false, state: String = Account.LIMITED) =
        Account(state = state, limit = Account.Limit(window, label, resetsAt, null, credits), since = NOW - HOUR)

    private val free = Account(state = Account.OK)

    // ── wire ──

    @Test fun wireSpecExample() {
        val a = JSONArray("""[{"caption":"Haiku","percentUsed":7.25,"refillTime":2000000000000},{"caption":"Opus 4.1","percentUsed":"60"},{"caption":" ","percentUsed":3},{"caption":"X"},"oops"]""")
        assertEquals(
            listOf(WModelWeek("Haiku", 7.25, 2_000_000_000_000L), WModelWeek("Opus 4.1", 60.0, null)),
            ModelWeeks.wire(a),
        )
    }

    @Test fun wireMissingList() {
        assertEquals(emptyList<WModelWeek>(), ModelWeeks.wire(null))
        assertEquals(emptyList<WModelWeek>(), ModelWeeks.wire(JSONArray()))
    }

    @Test fun wireSkipsNonObjects() {
        val a = JSONArray("""[1, "x", null, [], true, {"caption":"Haiku","percentUsed":1}]""")
        assertEquals(listOf(WModelWeek("Haiku", 1.0, null)), ModelWeeks.wire(a))
    }

    @Test fun wireResets() {
        val a = JSONArray(
            """[{"caption":"A","percentUsed":1,"refillTime":0},{"caption":"B","percentUsed":2,"refillTime":-5},{"caption":"C","percentUsed":3},
               {"caption":"D","percentUsed":4,"refillTime":"soon"},{"caption":"E","percentUsed":5,"refillTime":null},{"caption":"F","percentUsed":6,"refillTime":"1900000000000"}]""",
        )
        assertEquals(
            listOf(null, null, null, null, null, 1_900_000_000_000L),
            ModelWeeks.wire(a).map { it.resetsAt },
        )
        assertEquals(listOf("A", "B", "C", "D", "E", "F"), ModelWeeks.wire(a).map { it.label })
    }

    @Test fun wirePct() {
        val a = JSONArray(
            """[{"caption":"A","percentUsed":"12.5"},{"caption":"B","percentUsed":"many"},{"caption":"C","percentUsed":null},{"caption":"D","percentUsed":0},
               {"caption":"E","percentUsed":" 4"},{"caption":7,"percentUsed":150}]""",
        )
        assertEquals(
            listOf(WModelWeek("A", 12.5, null), WModelWeek("D", 0.0, null), WModelWeek("7", 150.0, null)),
            ModelWeeks.wire(a),
        )
    }

    @Test fun wireNoLongerReadsOldNames() {
        val a = JSONArray("""[{"label":"Haiku","pct":7.25,"resetsAt":2000000000000},{"caption":"Opus","pct":5},{"label":"Sonnet","percentUsed":5},{"caption":"Fable","percentUsed":5,"resetsAt":2000000000000}]""")
        assertEquals(listOf(WModelWeek("Fable", 5.0, null)), ModelWeeks.wire(a))
    }

    @Test fun wireMissingLabel() {
        val a = JSONArray("""[{"percentUsed":3},{"caption":null,"percentUsed":3},{"caption":"","percentUsed":3},{"caption":"Sonnet","percentUsed":3}]""")
        assertEquals(listOf("Sonnet"), ModelWeeks.wire(a).map { it.label })
    }

    // ── of ──

    @Test fun beforeReset() {
        val r = NOW + 3 * HOUR
        assertEquals(listOf(ModelWeek("Haiku", 0.4f, r)), ModelWeeks.of(listOf(WModelWeek("Haiku", 40.0, r)), free, NOW))
    }

    @Test fun noReset() {
        assertEquals(listOf(ModelWeek("Haiku", 0.4f, null)), ModelWeeks.of(listOf(WModelWeek("Haiku", 40.0, null)), free, NOW))
    }

    @Test fun exactlyAtReset() {
        assertEquals(listOf(ModelWeek("Haiku", 0f, NOW + WEEK)), ModelWeeks.of(listOf(WModelWeek("Haiku", 90.0, NOW)), free, NOW))
    }

    @Test fun justAfterReset() {
        assertEquals(ModelWeek("Haiku", 0f, NOW - 1 + WEEK), ModelWeeks.of(listOf(WModelWeek("Haiku", 90.0, NOW - 1)), free, NOW)[0])
    }

    @Test fun longAfterResetMovesOnWholeWeeks() {
        val r = NOW - (5 * WEEK) / 2
        assertEquals(ModelWeek("Haiku", 0f, r + 3 * WEEK), ModelWeeks.of(listOf(WModelWeek("Haiku", 90.0, r)), free, NOW)[0])
        val exact = NOW - 4 * WEEK
        assertEquals(ModelWeek("Haiku", 0f, NOW + WEEK), ModelWeeks.of(listOf(WModelWeek("Haiku", 90.0, exact)), free, NOW)[0])
        val long = NOW - 52 * WEEK - HOUR
        val got = ModelWeeks.of(listOf(WModelWeek("Haiku", 90.0, long)), free, NOW)[0].resetsAt!!
        assertEquals(NOW + WEEK - HOUR, got)
    }

    @Test fun clamped() {
        val got = ModelWeeks.of(listOf(WModelWeek("A", -5.0, null), WModelWeek("B", 250.0, null), WModelWeek("C", 100.0, null), WModelWeek("D", 0.0, null)), free, NOW)
        assertEquals(listOf(0f, 1f, 1f, 0f), got.map { it.pct })
        assertEquals(listOf("A", "B", "C", "D"), got.map { it.label })
        assertTrue(got[1].full)
        assertFalse(got[3].full)
    }

    @Test fun keepsOrderAndLabels() {
        val wire = listOf(WModelWeek("Opus", 10.0, null), WModelWeek(" Haiku 4.5 ", 20.0, null), WModelWeek("Sonnet", 30.0, null))
        assertEquals(listOf("Opus", " Haiku 4.5 ", "Sonnet"), ModelWeeks.of(wire, free, NOW).map { it.label })
        assertEquals(emptyList<ModelWeek>(), ModelWeeks.of(emptyList(), held("model", "Haiku limit", null), NOW))
    }

    @Test fun modelLimitFillsTheSameFamily() {
        val lifts = NOW + 5 * HOUR
        val weekReset = NOW + 3 * 24 * HOUR
        val wire = listOf(
            WModelWeek("Haiku", 10.0, weekReset),
            WModelWeek("haiku 4.5", 20.0, weekReset),
            WModelWeek("Opus", 30.0, weekReset),
            WModelWeek("HAIKU", 40.0, null),
        )
        val got = ModelWeeks.of(wire, held("model", "Haiku limit", lifts), NOW)
        assertEquals(
            listOf(
                ModelWeek("Haiku", 1f, lifts),
                ModelWeek("haiku 4.5", 1f, lifts),
                ModelWeek("Opus", 0.3f, weekReset),
                ModelWeek("HAIKU", 1f, lifts),
            ),
            got,
        )
        assertTrue(got[0].full)
    }

    @Test fun modelLimitWithoutResetKeepsTheWeeks() {
        val weekReset = NOW + 3 * 24 * HOUR
        val rolled = NOW - HOUR
        val wire = listOf(WModelWeek("Haiku", 10.0, weekReset), WModelWeek("Haiku 4.5", 10.0, rolled), WModelWeek("Haiku", 10.0, null))
        val got = ModelWeeks.of(wire, held("model", "  haiku limit", null), NOW)
        assertEquals(
            listOf(ModelWeek("Haiku", 1f, weekReset), ModelWeek("Haiku 4.5", 1f, rolled + WEEK), ModelWeek("Haiku", 1f, null)),
            got,
        )
    }

    @Test fun noCreditStateAlsoHolds() {
        val got = ModelWeeks.of(listOf(WModelWeek("Haiku", 10.0, null)), held("model", "Haiku limit", null, state = Account.NO_CREDIT), NOW)
        assertEquals(1f, got[0].pct)
    }

    @Test fun limitsThatFillNothing() {
        val r = NOW + 2 * 24 * HOUR
        val wire = listOf(WModelWeek("Haiku", 10.0, r))
        val plain = listOf(ModelWeek("Haiku", 0.1f, r))
        // usage credits paying past it
        assertEquals(plain, ModelWeeks.of(wire, held("model", "Haiku limit", NOW + HOUR, credits = true), NOW))
        // another model's limit
        assertEquals(plain, ModelWeeks.of(wire, held("model", "Opus limit", NOW + HOUR), NOW))
        // a five-hour limit, a weekly one, a credits one
        assertEquals(plain, ModelWeeks.of(wire, held("short_window", "Haiku limit", NOW + HOUR), NOW))
        assertEquals(plain, ModelWeeks.of(wire, held("weekly_window", "Haiku limit", NOW + HOUR), NOW))
        assertEquals(plain, ModelWeeks.of(wire, held("prepaid", "Haiku limit", NOW + HOUR), NOW))
        // an account that isn't held
        assertEquals(plain, ModelWeeks.of(wire, held("model", "Haiku limit", NOW + HOUR, state = Account.OK), NOW))
        assertEquals(plain, ModelWeeks.of(wire, held("model", "Haiku limit", NOW + HOUR, state = Account.LOGGED_OUT), NOW))
        assertEquals(plain, ModelWeeks.of(wire, free, NOW))
        // a limit whose reset has passed, or is exactly now
        assertEquals(plain, ModelWeeks.of(wire, held("model", "Haiku limit", NOW - HOUR), NOW))
        assertEquals(plain, ModelWeeks.of(wire, held("model", "Haiku limit", NOW), NOW))
        // a limit with no words, or none at all
        assertEquals(plain, ModelWeeks.of(wire, held("model", "   ", NOW + HOUR), NOW))
        assertEquals(plain, ModelWeeks.of(wire, held("model", null, NOW + HOUR), NOW))
        // a label that only starts with the same letters
        assertEquals(plain, ModelWeeks.of(wire, held("model", "Haikus limit", NOW + HOUR), NOW))
    }

    @Test fun emptyWeekLabelIsNeverFilled() {
        val wire = listOf(WModelWeek(" ", 10.0, null))
        assertEquals(0.1f, ModelWeeks.of(wire, held("model", " ", null), NOW)[0].pct)
    }

    // ── full and trail ──

    @Test fun full() {
        assertTrue(ModelWeek("A", 0.999f, null).full)
        assertTrue(ModelWeek("A", 1f, null).full)
        assertFalse(ModelWeek("A", 0.998f, null).full)
    }

    @Test fun trailRows() {
        assertEquals(ModelWeeks.Trail.None, ModelWeeks.trail(ModelWeek("A", 0.5f, null), NOW))
        assertEquals(ModelWeeks.Trail.Limit(0), ModelWeeks.trail(ModelWeek("A", 1f, null), NOW))
        assertEquals(ModelWeeks.Trail.Limit(3 * HOUR), ModelWeeks.trail(ModelWeek("A", 1f, NOW + 3 * HOUR), NOW))
        assertEquals(ModelWeeks.Trail.Limit(50 * HOUR), ModelWeeks.trail(ModelWeek("A", 1f, NOW + 50 * HOUR), NOW))
        assertEquals(ModelWeeks.Trail.Limit(0), ModelWeeks.trail(ModelWeek("A", 1f, NOW - HOUR), NOW))
        assertEquals(ModelWeeks.Trail.On(NOW + 50 * HOUR), ModelWeeks.trail(ModelWeek("A", 0.2f, NOW + 50 * HOUR), NOW))
        assertEquals(ModelWeeks.Trail.In(3 * HOUR), ModelWeeks.trail(ModelWeek("A", 0.2f, NOW + 3 * HOUR), NOW))
    }

    @Test fun trailAroundTwentyHours() {
        val at20 = NOW + 20 * HOUR
        assertEquals(ModelWeeks.Trail.In(20 * HOUR), ModelWeeks.trail(ModelWeek("A", 0.2f, at20), NOW))
        assertEquals(ModelWeeks.Trail.On(at20 + 1), ModelWeeks.trail(ModelWeek("A", 0.2f, at20 + 1), NOW))
        assertEquals(ModelWeeks.Trail.In(0), ModelWeeks.trail(ModelWeek("A", 0.2f, NOW - 5 * HOUR), NOW))
        assertEquals(ModelWeeks.Trail.In(0), ModelWeeks.trail(ModelWeek("A", 0.2f, NOW), NOW))
    }

    @Test fun trailFullThreshold() {
        val r = NOW + 50 * HOUR
        assertEquals(ModelWeeks.Trail.Limit(50 * HOUR), ModelWeeks.trail(ModelWeek("A", 0.999f, r), NOW))
        assertEquals(ModelWeeks.Trail.On(r), ModelWeeks.trail(ModelWeek("A", 0.998f, r), NOW))
        assertEquals(ModelWeeks.Trail.None, ModelWeeks.trail(ModelWeek("A", 0.998f, null), NOW))
        assertEquals(ModelWeeks.Trail.Limit(0), ModelWeeks.trail(ModelWeek("A", 0.999f, null), NOW))
    }

    @Test fun ofThenTrail() {
        val lifts = NOW + 2 * HOUR
        val weeks = ModelWeeks.of(listOf(WModelWeek("Haiku", 5.0, NOW + 4 * 24 * HOUR)), held("model", "Haiku limit", lifts), NOW)
        assertEquals(ModelWeeks.Trail.Limit(2 * HOUR), ModelWeeks.trail(weeks[0], NOW))
    }
}
