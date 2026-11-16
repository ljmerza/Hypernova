package com.prudnikweb.hypernova.ui.fx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaceBudgetTest {
    private val levels = listOf(Heat.COOL, Heat.WARM, Heat.HOT, Heat.CRITICAL)

    @Test
    fun contractConstantsAndPaceOrder() {
        assertEquals(0, Heat.COOL)
        assertEquals(1, Heat.WARM)
        assertEquals(2, Heat.HOT)
        assertEquals(3, Heat.CRITICAL)
        assertEquals(0, HeatPolicy.STATUS_NONE)
        assertEquals(1, HeatPolicy.STATUS_LIGHT)
        assertEquals(2, HeatPolicy.STATUS_MODERATE)
        assertEquals(3, HeatPolicy.STATUS_SEVERE)
        assertEquals(listOf("Live", "Calm", "Slow"), Pace.entries.map { it.name })
        assertEquals(0, Pace.Live.ordinal)
        assertEquals(1, Pace.Calm.ordinal)
        assertEquals(2, Pace.Slow.ordinal)
    }

    @Test
    fun liveTable() {
        assertEquals(30, FrameBudget.fps(Pace.Live, Heat.COOL, false))
        assertEquals(20, FrameBudget.fps(Pace.Live, Heat.WARM, false))
        assertEquals(15, FrameBudget.fps(Pace.Live, Heat.HOT, false))
        assertEquals(10, FrameBudget.fps(Pace.Live, Heat.CRITICAL, false))
        assertEquals(10, FrameBudget.fps(Pace.Live, 4, false))
        assertEquals(10, FrameBudget.fps(Pace.Live, 99, false))
    }

    @Test
    fun calmTable() {
        assertEquals(30, FrameBudget.fps(Pace.Calm, Heat.COOL, false))
        assertEquals(20, FrameBudget.fps(Pace.Calm, Heat.WARM, false))
        assertEquals(15, FrameBudget.fps(Pace.Calm, Heat.HOT, false))
        assertEquals(10, FrameBudget.fps(Pace.Calm, Heat.CRITICAL, false))
        assertEquals(10, FrameBudget.fps(Pace.Calm, 7, false))
    }

    @Test
    fun slowTable() {
        assertEquals(5, FrameBudget.fps(Pace.Slow, Heat.COOL, false))
        assertEquals(4, FrameBudget.fps(Pace.Slow, Heat.WARM, false))
        assertEquals(0, FrameBudget.fps(Pace.Slow, Heat.HOT, false))
        assertEquals(0, FrameBudget.fps(Pace.Slow, Heat.CRITICAL, false))
        assertEquals(0, FrameBudget.fps(Pace.Slow, 12, false))
    }

    @Test
    fun heatBelowCoolIsCool() {
        for (pace in Pace.entries) {
            assertEquals(FrameBudget.fps(pace, Heat.COOL, false), FrameBudget.fps(pace, -1, false))
            assertEquals(FrameBudget.fps(pace, Heat.COOL, false), FrameBudget.fps(pace, Int.MIN_VALUE, false))
            assertEquals(FrameBudget.fps(pace, Heat.WARM, false), FrameBudget.fps(pace, -5, true))
        }
        assertEquals(12, FrameBudget.grainFps(-3, false))
        assertTrue(FrameBudget.liveBlur(-3))
    }

    @Test
    fun batterySaverCountsAsWarmButNeverCoolsAHotterPhone() {
        for (pace in Pace.entries) {
            assertEquals(FrameBudget.fps(pace, Heat.WARM, false), FrameBudget.fps(pace, Heat.COOL, true))
            assertEquals(FrameBudget.fps(pace, Heat.WARM, false), FrameBudget.fps(pace, Heat.WARM, true))
            assertEquals(FrameBudget.fps(pace, Heat.HOT, false), FrameBudget.fps(pace, Heat.HOT, true))
            assertEquals(FrameBudget.fps(pace, Heat.CRITICAL, false), FrameBudget.fps(pace, Heat.CRITICAL, true))
        }
        assertEquals(20, FrameBudget.fps(Pace.Live, Heat.COOL, true))
        assertEquals(15, FrameBudget.fps(Pace.Calm, Heat.HOT, true))
    }

    @Test
    fun noPaceSpeedsUpAsHeatRises() {
        for (pace in Pace.entries) for (save in listOf(false, true)) {
            for (h in -2..8) {
                assertTrue(
                    "$pace $h $save",
                    FrameBudget.fps(pace, h + 1, save) <= FrameBudget.fps(pace, h, save),
                )
            }
        }
    }

    @Test
    fun liveAndCalmNeverStillSlowStillFromHot() {
        for (h in -2..8) for (save in listOf(false, true)) {
            assertTrue(FrameBudget.fps(Pace.Live, h, save) >= 10)
            assertTrue(FrameBudget.fps(Pace.Calm, h, save) >= 10)
            if (h >= Heat.HOT) assertEquals(0, FrameBudget.fps(Pace.Slow, h, save))
            else assertTrue(FrameBudget.fps(Pace.Slow, h, save) > 0)
        }
    }

    @Test
    fun grainRates() {
        assertEquals(12, FrameBudget.grainFps(Heat.COOL, false))
        assertEquals(8, FrameBudget.grainFps(Heat.WARM, false))
        assertEquals(0, FrameBudget.grainFps(Heat.HOT, false))
        assertEquals(0, FrameBudget.grainFps(Heat.CRITICAL, false))
        assertEquals(0, FrameBudget.grainFps(9, false))
    }

    @Test
    fun batterySaverStillsTheGrain() {
        for (h in -2..8) assertEquals(0, FrameBudget.grainFps(h, true))
        for (h in levels) assertFalse(FrameBudget.grainMoves(h, true))
    }

    @Test
    fun grainNeverAboveCalm() {
        for (h in -2..8) for (save in listOf(false, true)) {
            assertTrue(FrameBudget.grainFps(h, save) <= FrameBudget.fps(Pace.Calm, h, save))
        }
    }

    @Test
    fun grainMovesAgreesWithGrainFps() {
        for (h in -2..8) for (save in listOf(false, true)) {
            assertEquals(FrameBudget.grainFps(h, save) > 0, FrameBudget.grainMoves(h, save))
        }
        assertTrue(FrameBudget.grainMoves(Heat.COOL, false))
        assertTrue(FrameBudget.grainMoves(Heat.WARM, false))
        assertFalse(FrameBudget.grainMoves(Heat.HOT, false))
    }

    @Test
    fun liveBlurOnlyBelowCritical() {
        assertTrue(FrameBudget.liveBlur(Heat.COOL))
        assertTrue(FrameBudget.liveBlur(Heat.WARM))
        assertTrue(FrameBudget.liveBlur(Heat.HOT))
        assertFalse(FrameBudget.liveBlur(Heat.CRITICAL))
        assertFalse(FrameBudget.liveBlur(4))
        assertFalse(FrameBudget.liveBlur(Int.MAX_VALUE))
    }
}
