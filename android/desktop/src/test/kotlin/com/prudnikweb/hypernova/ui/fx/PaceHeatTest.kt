package com.prudnikweb.hypernova.ui.fx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaceHeatTest {
    private val nan = Float.NaN

    @Test
    fun eachStatusOnItsOwn() {
        assertEquals(Load.EASY, LoadRules.grade(0, nan, Load.EASY))
        assertEquals(Load.EASY, LoadRules.grade(1, nan, Load.EASY))
        assertEquals(Load.BUSY, LoadRules.grade(2, nan, Load.EASY))
        assertEquals(Load.HEAVY, LoadRules.grade(3, nan, Load.EASY))
        assertEquals(Load.MAXED, LoadRules.grade(4, nan, Load.EASY))
        assertEquals(Load.MAXED, LoadRules.grade(5, nan, Load.EASY))
        assertEquals(Load.MAXED, LoadRules.grade(6, nan, Load.EASY))
        assertEquals(Load.MAXED, LoadRules.grade(40, nan, Load.EASY))
        assertEquals(Load.EASY, LoadRules.grade(-1, nan, Load.EASY))
    }

    @Test
    fun statusHasNoMemory() {
        // A negative headroom leaves the status alone, so a falling status brings the level down at once.
        assertEquals(Load.EASY, LoadRules.grade(LoadRules.THERMAL_CLEAR, -1f, Load.MAXED))
        assertEquals(Load.BUSY, LoadRules.grade(LoadRules.THERMAL_MEDIUM, -1f, Load.MAXED))
    }

    @Test
    fun nanHeadroomKeepsPrevious() {
        for (prev in Load.EASY..Load.MAXED) {
            assertEquals(prev, LoadRules.grade(LoadRules.THERMAL_CLEAR, nan, prev))
        }
        // ...but the status still wins when it is warmer
        assertEquals(Load.HEAVY, LoadRules.grade(LoadRules.THERMAL_HIGH, nan, Load.BUSY))
    }

    @Test
    fun negativeHeadroomGivesWayToStatus() {
        assertEquals(Load.EASY, LoadRules.grade(LoadRules.THERMAL_MILD, -1f, Load.HEAVY))
        assertEquals(Load.BUSY, LoadRules.grade(LoadRules.THERMAL_MEDIUM, -0.5f, Load.HEAVY))
        assertEquals(Load.HEAVY, LoadRules.grade(LoadRules.THERMAL_HIGH, -1f, Load.EASY))
    }

    @Test
    fun risingThresholdsReachedFromTheLevelUnder() {
        // BUSY at 0.85
        assertEquals(Load.BUSY, LoadRules.grade(0, 0.85f, Load.EASY))
        assertEquals(Load.EASY, LoadRules.grade(0, 0.849f, Load.EASY))
        // HEAVY at 0.95
        assertEquals(Load.HEAVY, LoadRules.grade(0, 0.95f, Load.BUSY))
        assertEquals(Load.BUSY, LoadRules.grade(0, 0.949f, Load.BUSY))
        // MAXED at 1.0
        assertEquals(Load.MAXED, LoadRules.grade(0, 1.0f, Load.HEAVY))
        assertEquals(Load.HEAVY, LoadRules.grade(0, 0.999f, Load.HEAVY))
    }

    @Test
    fun risingSeveralLevelsAtOnce() {
        assertEquals(Load.MAXED, LoadRules.grade(0, 1.2f, Load.EASY))
        assertEquals(Load.HEAVY, LoadRules.grade(0, 0.97f, Load.EASY))
    }

    @Test
    fun fallingALittleUnderARisingThresholdKeepsTheLevel() {
        assertEquals(Load.BUSY, LoadRules.grade(0, 0.80f, Load.BUSY))
        assertEquals(Load.BUSY, LoadRules.grade(0, 0.78f, Load.BUSY))
        assertEquals(Load.HEAVY, LoadRules.grade(0, 0.90f, Load.HEAVY))
        assertEquals(Load.HEAVY, LoadRules.grade(0, 0.88f, Load.HEAVY))
        assertEquals(Load.MAXED, LoadRules.grade(0, 0.95f, Load.MAXED))
        assertEquals(Load.MAXED, LoadRules.grade(0, 0.93f, Load.MAXED))
    }

    @Test
    fun fallingUnderTheFallingThresholdLetsGo() {
        // by one level
        assertEquals(Load.EASY, LoadRules.grade(0, 0.779f, Load.BUSY))
        assertEquals(Load.BUSY, LoadRules.grade(0, 0.879f, Load.HEAVY))
        assertEquals(Load.HEAVY, LoadRules.grade(0, 0.929f, Load.MAXED))
        // by several
        assertEquals(Load.BUSY, LoadRules.grade(0, 0.80f, Load.MAXED))
        assertEquals(Load.EASY, LoadRules.grade(0, 0.5f, Load.MAXED))
        assertEquals(Load.EASY, LoadRules.grade(0, 0f, Load.HEAVY))
    }

    @Test
    fun warmerOfStatusAndHeadroomWins() {
        // headroom warmer
        assertEquals(Load.MAXED, LoadRules.grade(LoadRules.THERMAL_MEDIUM, 1.1f, Load.EASY))
        assertEquals(Load.HEAVY, LoadRules.grade(LoadRules.THERMAL_MILD, 0.9f, Load.HEAVY))
        // status warmer
        assertEquals(Load.HEAVY, LoadRules.grade(LoadRules.THERMAL_HIGH, 0.86f, Load.EASY))
        assertEquals(Load.MAXED, LoadRules.grade(4, 0.1f, Load.BUSY))
    }

    @Test
    fun alwaysWithinCoolToCritical() {
        val statuses = listOf(Int.MIN_VALUE, -3, 0, 1, 2, 3, 4, 5, 6, 100, Int.MAX_VALUE)
        val heads = listOf(
            Float.NaN, Float.NEGATIVE_INFINITY, -1f, -0f, 0f, 0.5f, 0.78f, 0.85f, 0.93f, 1f, 3f,
            Float.POSITIVE_INFINITY, Float.MAX_VALUE,
        )
        val prevs = listOf(Int.MIN_VALUE, -1, 0, 1, 2, 3, 4, 50, Int.MAX_VALUE)
        for (s in statuses) for (h in heads) for (p in prevs) {
            val l = LoadRules.grade(s, h, p)
            assertTrue("$s $h $p -> $l", l in Load.EASY..Load.MAXED)
        }
    }
}
