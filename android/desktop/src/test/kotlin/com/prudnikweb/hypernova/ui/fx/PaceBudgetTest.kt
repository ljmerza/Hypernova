package com.prudnikweb.hypernova.ui.fx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaceBudgetTest {
    private val levels = listOf(Load.EASY, Load.BUSY, Load.HEAVY, Load.MAXED)

    @Test
    fun contractConstantsAndPaceOrder() {
        assertEquals(0, Load.EASY)
        assertEquals(1, Load.BUSY)
        assertEquals(2, Load.HEAVY)
        assertEquals(3, Load.MAXED)
        assertEquals(0, LoadRules.THERMAL_CLEAR)
        assertEquals(1, LoadRules.THERMAL_MILD)
        assertEquals(2, LoadRules.THERMAL_MEDIUM)
        assertEquals(3, LoadRules.THERMAL_HIGH)
        assertEquals(listOf("Brisk", "Gentle", "Drowsy"), Tempo.entries.map { it.name })
        assertEquals(0, Tempo.Brisk.ordinal)
        assertEquals(1, Tempo.Gentle.ordinal)
        assertEquals(2, Tempo.Drowsy.ordinal)
    }

    @Test
    fun liveTable() {
        assertEquals(30, FrameAllowance.frameRate(Tempo.Brisk, Load.EASY, false))
        assertEquals(20, FrameAllowance.frameRate(Tempo.Brisk, Load.BUSY, false))
        assertEquals(15, FrameAllowance.frameRate(Tempo.Brisk, Load.HEAVY, false))
        assertEquals(10, FrameAllowance.frameRate(Tempo.Brisk, Load.MAXED, false))
        assertEquals(10, FrameAllowance.frameRate(Tempo.Brisk, 4, false))
        assertEquals(10, FrameAllowance.frameRate(Tempo.Brisk, 99, false))
    }

    @Test
    fun calmTable() {
        assertEquals(30, FrameAllowance.frameRate(Tempo.Gentle, Load.EASY, false))
        assertEquals(20, FrameAllowance.frameRate(Tempo.Gentle, Load.BUSY, false))
        assertEquals(15, FrameAllowance.frameRate(Tempo.Gentle, Load.HEAVY, false))
        assertEquals(10, FrameAllowance.frameRate(Tempo.Gentle, Load.MAXED, false))
        assertEquals(10, FrameAllowance.frameRate(Tempo.Gentle, 7, false))
    }

    @Test
    fun slowTable() {
        assertEquals(5, FrameAllowance.frameRate(Tempo.Drowsy, Load.EASY, false))
        assertEquals(4, FrameAllowance.frameRate(Tempo.Drowsy, Load.BUSY, false))
        assertEquals(0, FrameAllowance.frameRate(Tempo.Drowsy, Load.HEAVY, false))
        assertEquals(0, FrameAllowance.frameRate(Tempo.Drowsy, Load.MAXED, false))
        assertEquals(0, FrameAllowance.frameRate(Tempo.Drowsy, 12, false))
    }

    @Test
    fun heatBelowCoolIsCool() {
        for (pace in Tempo.entries) {
            assertEquals(FrameAllowance.frameRate(pace, Load.EASY, false), FrameAllowance.frameRate(pace, -1, false))
            assertEquals(FrameAllowance.frameRate(pace, Load.EASY, false), FrameAllowance.frameRate(pace, Int.MIN_VALUE, false))
            assertEquals(FrameAllowance.frameRate(pace, Load.BUSY, false), FrameAllowance.frameRate(pace, -5, true))
        }
        assertEquals(12, FrameAllowance.grainRate(-3, false))
        assertTrue(FrameAllowance.frostLive(-3))
    }

    @Test
    fun batterySaverCountsAsWarmButNeverCoolsAHotterPhone() {
        for (pace in Tempo.entries) {
            assertEquals(FrameAllowance.frameRate(pace, Load.BUSY, false), FrameAllowance.frameRate(pace, Load.EASY, true))
            assertEquals(FrameAllowance.frameRate(pace, Load.BUSY, false), FrameAllowance.frameRate(pace, Load.BUSY, true))
            assertEquals(FrameAllowance.frameRate(pace, Load.HEAVY, false), FrameAllowance.frameRate(pace, Load.HEAVY, true))
            assertEquals(FrameAllowance.frameRate(pace, Load.MAXED, false), FrameAllowance.frameRate(pace, Load.MAXED, true))
        }
        assertEquals(20, FrameAllowance.frameRate(Tempo.Brisk, Load.EASY, true))
        assertEquals(15, FrameAllowance.frameRate(Tempo.Gentle, Load.HEAVY, true))
    }

    @Test
    fun noPaceSpeedsUpAsHeatRises() {
        for (pace in Tempo.entries) for (save in listOf(false, true)) {
            for (h in -2..8) {
                assertTrue(
                    "$pace $h $save",
                    FrameAllowance.frameRate(pace, h + 1, save) <= FrameAllowance.frameRate(pace, h, save),
                )
            }
        }
    }

    @Test
    fun liveAndCalmNeverStillSlowStillFromHot() {
        for (h in -2..8) for (save in listOf(false, true)) {
            assertTrue(FrameAllowance.frameRate(Tempo.Brisk, h, save) >= 10)
            assertTrue(FrameAllowance.frameRate(Tempo.Gentle, h, save) >= 10)
            if (h >= Load.HEAVY) assertEquals(0, FrameAllowance.frameRate(Tempo.Drowsy, h, save))
            else assertTrue(FrameAllowance.frameRate(Tempo.Drowsy, h, save) > 0)
        }
    }

    @Test
    fun grainRates() {
        assertEquals(12, FrameAllowance.grainRate(Load.EASY, false))
        assertEquals(8, FrameAllowance.grainRate(Load.BUSY, false))
        assertEquals(0, FrameAllowance.grainRate(Load.HEAVY, false))
        assertEquals(0, FrameAllowance.grainRate(Load.MAXED, false))
        assertEquals(0, FrameAllowance.grainRate(9, false))
    }

    @Test
    fun batterySaverStillsTheGrain() {
        for (h in -2..8) assertEquals(0, FrameAllowance.grainRate(h, true))
        for (h in levels) assertFalse(FrameAllowance.grainShifts(h, true))
    }

    @Test
    fun grainNeverAboveCalm() {
        for (h in -2..8) for (save in listOf(false, true)) {
            assertTrue(FrameAllowance.grainRate(h, save) <= FrameAllowance.frameRate(Tempo.Gentle, h, save))
        }
    }

    @Test
    fun grainMovesAgreesWithGrainFps() {
        for (h in -2..8) for (save in listOf(false, true)) {
            assertEquals(FrameAllowance.grainRate(h, save) > 0, FrameAllowance.grainShifts(h, save))
        }
        assertTrue(FrameAllowance.grainShifts(Load.EASY, false))
        assertTrue(FrameAllowance.grainShifts(Load.BUSY, false))
        assertFalse(FrameAllowance.grainShifts(Load.HEAVY, false))
    }

    @Test
    fun liveBlurOnlyBelowCritical() {
        assertTrue(FrameAllowance.frostLive(Load.EASY))
        assertTrue(FrameAllowance.frostLive(Load.BUSY))
        assertTrue(FrameAllowance.frostLive(Load.HEAVY))
        assertFalse(FrameAllowance.frostLive(Load.MAXED))
        assertFalse(FrameAllowance.frostLive(4))
        assertFalse(FrameAllowance.frostLive(Int.MAX_VALUE))
    }
}
