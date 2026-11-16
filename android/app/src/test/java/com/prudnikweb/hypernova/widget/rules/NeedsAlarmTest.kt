package com.prudnikweb.hypernova.widget.rules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class NeedsAlarmTest {
    private val zone = TimeZone.getTimeZone("UTC")
    private val min = 60_000L
    private val noon = Calendar.getInstance(zone).apply { clear(); set(2026, 5, 10, 12, 0) }.timeInMillis
    private val midnight = noon + 12 * 60 * min

    private fun plan(
        previous: AlarmMark = AlarmMark.Unknown,
        paired: Boolean = true,
        placed: Boolean = true,
        live: Boolean = false,
        updatedAt: Long = 0,
        expiries: List<Long> = emptyList(),
        now: Long = noon,
    ) = AlarmRule.plan(
        previous = previous, paired = paired, placed = placed, live = live, updatedAt = updatedAt,
        expiries = expiries, now = now, zone = zone,
    )

    @Test fun anExpiry() {
        assertEquals(AlarmStep.Set(AlarmMark.At(noon + 5 * min)), plan(expiries = listOf(0, noon + 5 * min, noon - 1)))
    }

    @Test fun anExpiryAlreadyPastDoesNotCount() {
        assertEquals(AlarmStep.Cancel, plan(expiries = listOf(noon, noon - 5)))
    }

    @Test fun theStampsNextChange() {
        assertEquals(AlarmStep.Set(AlarmMark.At(midnight)), plan(updatedAt = noon - 60 * min))
    }

    @Test fun bothTogetherTakeTheEarliest() {
        assertEquals(AlarmStep.Set(AlarmMark.At(noon + 7 * min)), plan(updatedAt = noon - 60 * min, expiries = listOf(midnight + 1, noon + 7 * min)))
        assertEquals(AlarmStep.Set(AlarmMark.At(midnight)), plan(updatedAt = noon - 60 * min, expiries = listOf(midnight + 5 * min)))
    }

    @Test fun noneCancels() {
        assertEquals(AlarmStep.Cancel, plan())
        // An old stamp never reads another way again.
        assertEquals(AlarmStep.Cancel, plan(updatedAt = noon - 30L * 24 * 60 * min))
    }

    @Test fun notPairedCancels() {
        assertEquals(AlarmStep.Cancel, plan(paired = false, updatedAt = noon - min, expiries = listOf(noon + min)))
    }

    @Test fun noWidgetPlacedCancels() {
        assertEquals(AlarmStep.Cancel, plan(placed = false, live = true, expiries = listOf(noon + min)))
    }

    @Test fun aLivePictureChecksInHalfAnHour() {
        assertEquals(AlarmStep.Set(AlarmMark.At(noon + 30 * min, check = true)), plan(live = true, updatedAt = noon, expiries = listOf(noon + min)))
    }

    @Test fun theLiveCheckStaysBetweenFifteenAndThirtyMinutesAway() {
        for (away in listOf(15 * min, 20 * min, 30 * min)) {
            assertEquals(AlarmStep.Keep, plan(previous = AlarmMark.At(noon + away, check = true), live = true))
        }
    }

    @Test fun theLiveCheckMovesOtherwise() {
        for (away in listOf(15 * min - 1, 0L, 30 * min + 1, -5 * min)) {
            assertEquals(AlarmStep.Set(AlarmMark.At(noon + 30 * min, check = true)), plan(previous = AlarmMark.At(noon + away, check = true), live = true))
        }
        // An alarm set for a picture that wasn't live isn't the check, even 20 minutes away.
        assertEquals(AlarmStep.Set(AlarmMark.At(noon + 30 * min, check = true)), plan(previous = AlarmMark.At(noon + 20 * min), live = true))
    }

    @Test fun setOnlyWhenItChanges() {
        val at = AlarmMark.At(noon + 5 * min)
        assertEquals(AlarmStep.Keep, plan(previous = at, expiries = listOf(noon + 5 * min)))
        assertEquals(AlarmStep.Keep, plan(previous = AlarmMark.Off))
        assertEquals(AlarmStep.Cancel, plan(previous = at))
        assertEquals(AlarmStep.Set(AlarmMark.At(noon + 6 * min)), plan(previous = at, expiries = listOf(noon + 6 * min)))
        // A new process doesn't know: it always sets or cancels.
        assertEquals(AlarmStep.Cancel, plan(previous = AlarmMark.Unknown))
    }

    @Test fun theWindowOpensJustAfterTheMomentForTenMinutes() {
        val s = AlarmStep.Set(AlarmMark.At(noon))
        assertTrue(s.windowStart > noon && s.windowStart <= noon + 5_000)
        assertEquals(10 * min, s.windowLength)
    }

    @Test fun passedWhenItsTimeHasCome() {
        assertTrue(AlarmRule.passed(AlarmMark.At(noon), noon))
        assertFalse(AlarmRule.passed(AlarmMark.At(noon + 1), noon))
        assertFalse(AlarmRule.passed(AlarmMark.Off, noon))
        assertFalse(AlarmRule.passed(AlarmMark.Unknown, noon))
    }

    @Test fun staleOnWakeOnlyForAPictureNotLiveWhoseAlarmPassed() {
        assertTrue(AlarmRule.staleOnWake(shownLive = false, mark = AlarmMark.At(noon - 1), now = noon))
        assertFalse(AlarmRule.staleOnWake(shownLive = true, mark = AlarmMark.At(noon - 1), now = noon))
        assertFalse(AlarmRule.staleOnWake(shownLive = false, mark = AlarmMark.At(noon + 1), now = noon))
        assertFalse(AlarmRule.staleOnWake(shownLive = null, mark = AlarmMark.At(noon - 1), now = noon))
    }

    @Test fun aTickOnlyChecksWhenBothAreLive() {
        assertTrue(AlarmRule.tickOnlyChecks(lastLive = true, currentLive = true))
        assertFalse(AlarmRule.tickOnlyChecks(lastLive = true, currentLive = false))
        assertFalse(AlarmRule.tickOnlyChecks(lastLive = false, currentLive = true))
        assertFalse(AlarmRule.tickOnlyChecks(lastLive = null, currentLive = true))
    }
}
