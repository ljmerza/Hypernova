package com.prudnikweb.hypernova.ui.fx

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The clock's waves read at chosen times, using clocks started with `initial`. */
class AmbientWavesTest {
    private val eps = 1e-4f

    private fun at(t: Float) = SceneClock(t)

    @Test
    fun startsAtInitialAndSecondsIsLive() {
        assertEquals(0f, SceneClock().elapsed)
        val c = at(12.5f)
        assertEquals(12.5f, c.elapsed)
        assertEquals(c.elapsed(Tempo.Brisk), c.elapsed)
        for (p in Tempo.entries) assertEquals(12.5f, c.elapsed(p), "every pace sees the same time")
    }

    @Test
    fun grainStartsAtZero() {
        assertEquals(0, SceneClock().noise)
        assertEquals(0, SceneClock(5f).noise)
    }

    @Test
    fun triAtEdgesMiddleAndQuarters() {
        assertEquals(0f, at(0f).zigzag(1f), eps)
        assertEquals(0.5f, at(0.25f).zigzag(1f), eps)
        assertEquals(1f, at(0.5f).zigzag(1f), eps)
        assertEquals(0.5f, at(0.75f).zigzag(1f), eps)
        assertEquals(0f, at(1f).zigzag(1f), eps)
        assertEquals(0f, at(2f).zigzag(2f), eps)
        assertEquals(1f, at(3f).zigzag(2f), eps)
        assertEquals(0.25f, at(0.25f).zigzag(2f), eps)
        // Rises evenly: equal steps give equal changes.
        assertEquals(at(0.2f).zigzag(1f) - at(0.1f).zigzag(1f), at(0.3f).zigzag(1f) - at(0.2f).zigzag(1f), eps)
    }

    @Test
    fun triPhaseShiftsByAFractionOfAPeriod() {
        assertEquals(1f, at(0f).zigzag(1f, phase = 0.5f), eps)
        assertEquals(0.5f, at(0f).zigzag(1f, phase = 0.25f), eps)
        assertEquals(0.5f, at(0f).zigzag(1f, phase = -0.25f), eps)
        assertEquals(1f, at(0f).zigzag(2f, phase = -1.5f), eps)
        assertEquals(0f, at(0.25f).zigzag(1f, phase = -0.25f), eps)
        for (ph in listOf(-7.3f, -1f, -0.01f, 0.37f, 3.9f)) {
            for (t in listOf(0f, 0.3f, 1.7f, 99.1f)) {
                val v = at(t).zigzag(1.3f, ph)
                assertTrue(v in 0f..1f, "tri($t, $ph) = $v is outside 0..1")
            }
        }
    }

    @Test
    fun triAtAnyPace() {
        for (p in Tempo.entries) assertEquals(1f, at(0.5f).zigzag(1f, 0f, p), eps)
    }

    @Test
    fun pulseIsAnEasedCosine() {
        assertEquals(0f, at(0f).throb(1f), eps)
        assertEquals(0.5f, at(0.25f).throb(1f), eps)
        assertEquals(1f, at(0.5f).throb(1f), eps)
        assertEquals(0.5f, at(0.75f).throb(1f), eps)
        assertEquals(0f, at(1f).throb(1f), eps)
        assertEquals(1f, at(2f).throb(4f), eps)
        // Eased at the ends: near the start it moves slower than a straight line would.
        assertTrue(at(0.05f).throb(1f) < at(0.05f).zigzag(1f))
    }

    @Test
    fun pulsePhase() {
        assertEquals(1f, at(0f).throb(1f, phase = 0.5f), eps)
        assertEquals(0.5f, at(0f).throb(1f, phase = -0.25f), eps)
        assertEquals(1f, at(0f).throb(2f, phase = -0.5f), eps)
        assertEquals(0f, at(0.3f).throb(1f, phase = -0.3f), eps)
        for (p in Tempo.entries) assertEquals(1f, at(0.5f).throb(1f, 0f, p), eps)
        for (ph in listOf(-5.5f, -0.2f, 0.9f)) {
            val v = at(1.234f).throb(0.7f, ph)
            assertTrue(v in 0f..1f)
        }
    }

    @Test
    fun blinkIsOnForTheFirstHalf() {
        assertTrue(at(0f).flicker(1f))
        assertTrue(at(0.25f).flicker(1f))
        assertTrue(at(0.49f).flicker(1f))
        assertFalse(at(0.5f).flicker(1f))
        assertFalse(at(0.75f).flicker(1f))
        assertFalse(at(0.99f).flicker(1f))
        assertTrue(at(1f).flicker(1f))
        assertTrue(at(2.1f).flicker(0.4f))
        assertFalse(at(2.3f).flicker(0.4f))
    }
}
