package com.prudnikweb.hypernova.ui.fx

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The clock's waves read at chosen times, using clocks started with `initial`. */
class AmbientWavesTest {
    private val eps = 1e-4f

    private fun at(t: Float) = AmbientClock(t)

    @Test
    fun startsAtInitialAndSecondsIsLive() {
        assertEquals(0f, AmbientClock().seconds)
        val c = at(12.5f)
        assertEquals(12.5f, c.seconds)
        assertEquals(c.seconds(Pace.Live), c.seconds)
        for (p in Pace.entries) assertEquals(12.5f, c.seconds(p), "every pace sees the same time")
    }

    @Test
    fun grainStartsAtZero() {
        assertEquals(0, AmbientClock().grain)
        assertEquals(0, AmbientClock(5f).grain)
    }

    @Test
    fun triAtEdgesMiddleAndQuarters() {
        assertEquals(0f, at(0f).tri(1f), eps)
        assertEquals(0.5f, at(0.25f).tri(1f), eps)
        assertEquals(1f, at(0.5f).tri(1f), eps)
        assertEquals(0.5f, at(0.75f).tri(1f), eps)
        assertEquals(0f, at(1f).tri(1f), eps)
        assertEquals(0f, at(2f).tri(2f), eps)
        assertEquals(1f, at(3f).tri(2f), eps)
        assertEquals(0.25f, at(0.25f).tri(2f), eps)
        // Rises evenly: equal steps give equal changes.
        assertEquals(at(0.2f).tri(1f) - at(0.1f).tri(1f), at(0.3f).tri(1f) - at(0.2f).tri(1f), eps)
    }

    @Test
    fun triPhaseShiftsByAFractionOfAPeriod() {
        assertEquals(1f, at(0f).tri(1f, phase = 0.5f), eps)
        assertEquals(0.5f, at(0f).tri(1f, phase = 0.25f), eps)
        assertEquals(0.5f, at(0f).tri(1f, phase = -0.25f), eps)
        assertEquals(1f, at(0f).tri(2f, phase = -1.5f), eps)
        assertEquals(0f, at(0.25f).tri(1f, phase = -0.25f), eps)
        for (ph in listOf(-7.3f, -1f, -0.01f, 0.37f, 3.9f)) {
            for (t in listOf(0f, 0.3f, 1.7f, 99.1f)) {
                val v = at(t).tri(1.3f, ph)
                assertTrue(v in 0f..1f, "tri($t, $ph) = $v is outside 0..1")
            }
        }
    }

    @Test
    fun triAtAnyPace() {
        for (p in Pace.entries) assertEquals(1f, at(0.5f).tri(1f, 0f, p), eps)
    }

    @Test
    fun pulseIsAnEasedCosine() {
        assertEquals(0f, at(0f).pulse(1f), eps)
        assertEquals(0.5f, at(0.25f).pulse(1f), eps)
        assertEquals(1f, at(0.5f).pulse(1f), eps)
        assertEquals(0.5f, at(0.75f).pulse(1f), eps)
        assertEquals(0f, at(1f).pulse(1f), eps)
        assertEquals(1f, at(2f).pulse(4f), eps)
        // Eased at the ends: near the start it moves slower than a straight line would.
        assertTrue(at(0.05f).pulse(1f) < at(0.05f).tri(1f))
    }

    @Test
    fun pulsePhase() {
        assertEquals(1f, at(0f).pulse(1f, phase = 0.5f), eps)
        assertEquals(0.5f, at(0f).pulse(1f, phase = -0.25f), eps)
        assertEquals(1f, at(0f).pulse(2f, phase = -0.5f), eps)
        assertEquals(0f, at(0.3f).pulse(1f, phase = -0.3f), eps)
        for (p in Pace.entries) assertEquals(1f, at(0.5f).pulse(1f, 0f, p), eps)
        for (ph in listOf(-5.5f, -0.2f, 0.9f)) {
            val v = at(1.234f).pulse(0.7f, ph)
            assertTrue(v in 0f..1f)
        }
    }

    @Test
    fun blinkIsOnForTheFirstHalf() {
        assertTrue(at(0f).blink(1f))
        assertTrue(at(0.25f).blink(1f))
        assertTrue(at(0.49f).blink(1f))
        assertFalse(at(0.5f).blink(1f))
        assertFalse(at(0.75f).blink(1f))
        assertFalse(at(0.99f).blink(1f))
        assertTrue(at(1f).blink(1f))
        assertTrue(at(2.1f).blink(0.4f))
        assertFalse(at(2.3f).blink(0.4f))
    }
}
