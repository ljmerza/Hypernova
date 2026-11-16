package com.prudnikweb.hypernova.ui.fx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaceHeatTest {
    private val nan = Float.NaN

    @Test
    fun eachStatusOnItsOwn() {
        assertEquals(Heat.COOL, HeatPolicy.level(0, nan, Heat.COOL))
        assertEquals(Heat.COOL, HeatPolicy.level(1, nan, Heat.COOL))
        assertEquals(Heat.WARM, HeatPolicy.level(2, nan, Heat.COOL))
        assertEquals(Heat.HOT, HeatPolicy.level(3, nan, Heat.COOL))
        assertEquals(Heat.CRITICAL, HeatPolicy.level(4, nan, Heat.COOL))
        assertEquals(Heat.CRITICAL, HeatPolicy.level(5, nan, Heat.COOL))
        assertEquals(Heat.CRITICAL, HeatPolicy.level(6, nan, Heat.COOL))
        assertEquals(Heat.CRITICAL, HeatPolicy.level(40, nan, Heat.COOL))
        assertEquals(Heat.COOL, HeatPolicy.level(-1, nan, Heat.COOL))
    }

    @Test
    fun statusHasNoMemory() {
        // A negative headroom leaves the status alone, so a falling status brings the level down at once.
        assertEquals(Heat.COOL, HeatPolicy.level(HeatPolicy.STATUS_NONE, -1f, Heat.CRITICAL))
        assertEquals(Heat.WARM, HeatPolicy.level(HeatPolicy.STATUS_MODERATE, -1f, Heat.CRITICAL))
    }

    @Test
    fun nanHeadroomKeepsPrevious() {
        for (prev in Heat.COOL..Heat.CRITICAL) {
            assertEquals(prev, HeatPolicy.level(HeatPolicy.STATUS_NONE, nan, prev))
        }
        // ...but the status still wins when it is warmer
        assertEquals(Heat.HOT, HeatPolicy.level(HeatPolicy.STATUS_SEVERE, nan, Heat.WARM))
    }

    @Test
    fun negativeHeadroomGivesWayToStatus() {
        assertEquals(Heat.COOL, HeatPolicy.level(HeatPolicy.STATUS_LIGHT, -1f, Heat.HOT))
        assertEquals(Heat.WARM, HeatPolicy.level(HeatPolicy.STATUS_MODERATE, -0.5f, Heat.HOT))
        assertEquals(Heat.HOT, HeatPolicy.level(HeatPolicy.STATUS_SEVERE, -1f, Heat.COOL))
    }

    @Test
    fun risingThresholdsReachedFromTheLevelUnder() {
        // WARM at 0.85
        assertEquals(Heat.WARM, HeatPolicy.level(0, 0.85f, Heat.COOL))
        assertEquals(Heat.COOL, HeatPolicy.level(0, 0.849f, Heat.COOL))
        // HOT at 0.95
        assertEquals(Heat.HOT, HeatPolicy.level(0, 0.95f, Heat.WARM))
        assertEquals(Heat.WARM, HeatPolicy.level(0, 0.949f, Heat.WARM))
        // CRITICAL at 1.0
        assertEquals(Heat.CRITICAL, HeatPolicy.level(0, 1.0f, Heat.HOT))
        assertEquals(Heat.HOT, HeatPolicy.level(0, 0.999f, Heat.HOT))
    }

    @Test
    fun risingSeveralLevelsAtOnce() {
        assertEquals(Heat.CRITICAL, HeatPolicy.level(0, 1.2f, Heat.COOL))
        assertEquals(Heat.HOT, HeatPolicy.level(0, 0.97f, Heat.COOL))
    }

    @Test
    fun fallingALittleUnderARisingThresholdKeepsTheLevel() {
        assertEquals(Heat.WARM, HeatPolicy.level(0, 0.80f, Heat.WARM))
        assertEquals(Heat.WARM, HeatPolicy.level(0, 0.78f, Heat.WARM))
        assertEquals(Heat.HOT, HeatPolicy.level(0, 0.90f, Heat.HOT))
        assertEquals(Heat.HOT, HeatPolicy.level(0, 0.88f, Heat.HOT))
        assertEquals(Heat.CRITICAL, HeatPolicy.level(0, 0.95f, Heat.CRITICAL))
        assertEquals(Heat.CRITICAL, HeatPolicy.level(0, 0.93f, Heat.CRITICAL))
    }

    @Test
    fun fallingUnderTheFallingThresholdLetsGo() {
        // by one level
        assertEquals(Heat.COOL, HeatPolicy.level(0, 0.779f, Heat.WARM))
        assertEquals(Heat.WARM, HeatPolicy.level(0, 0.879f, Heat.HOT))
        assertEquals(Heat.HOT, HeatPolicy.level(0, 0.929f, Heat.CRITICAL))
        // by several
        assertEquals(Heat.WARM, HeatPolicy.level(0, 0.80f, Heat.CRITICAL))
        assertEquals(Heat.COOL, HeatPolicy.level(0, 0.5f, Heat.CRITICAL))
        assertEquals(Heat.COOL, HeatPolicy.level(0, 0f, Heat.HOT))
    }

    @Test
    fun warmerOfStatusAndHeadroomWins() {
        // headroom warmer
        assertEquals(Heat.CRITICAL, HeatPolicy.level(HeatPolicy.STATUS_MODERATE, 1.1f, Heat.COOL))
        assertEquals(Heat.HOT, HeatPolicy.level(HeatPolicy.STATUS_LIGHT, 0.9f, Heat.HOT))
        // status warmer
        assertEquals(Heat.HOT, HeatPolicy.level(HeatPolicy.STATUS_SEVERE, 0.86f, Heat.COOL))
        assertEquals(Heat.CRITICAL, HeatPolicy.level(4, 0.1f, Heat.WARM))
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
            val l = HeatPolicy.level(s, h, p)
            assertTrue("$s $h $p -> $l", l in Heat.COOL..Heat.CRITICAL)
        }
    }
}
