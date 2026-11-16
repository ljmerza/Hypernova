package com.prudnikweb.hypernova.ui.fx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanesTest {
    private val live = Pace.Live.ordinal
    private val calm = Pace.Calm.ordinal
    private val slow = Pace.Slow.ordinal
    private val grain = Lanes.GRAIN

    private fun cool(): Lanes = Lanes().apply {
        rates = IntArray(Lanes.COUNT).also {
            it[live] = 30; it[calm] = 30; it[slow] = 5; it[grain] = 12
        }
    }

    @Test fun constants() {
        assertEquals(Pace.entries.size, Lanes.GRAIN)
        assertEquals(Pace.entries.size + 1, Lanes.COUNT)
        assertTrue(Lanes().rates.contentEquals(IntArray(Lanes.COUNT)))
        assertEquals(7, Lanes(7).rates.size)
    }

    @Test fun nothingWantedTopIsZeroAndTickIsZero() {
        val l = cool()
        assertEquals(0, l.topFps())
        assertEquals(0, l.tick(0f))
        assertEquals(0, l.tick(1f))
    }

    @Test fun firstWantWakesLaterOnesDoNotAndTwiceIsFalse() {
        val l = cool()
        assertTrue(l.want(slow))
        assertFalse(l.want(live))
        assertFalse(l.want(calm))
        assertFalse(l.want(live))
        assertFalse(l.want(slow))
        assertEquals(30, l.topFps())
    }

    @Test fun topFpsLeavesOutExcept() {
        val l = cool()
        l.want(slow); l.want(live)
        assertEquals(30, l.topFps())
        assertEquals(5, l.topFps(except = live))
        assertEquals(30, l.topFps(except = slow))
    }

    @Test fun twoSecondsOfTicksGiveLiveAndCalmAllAndSlowAboutTen() {
        val l = cool()
        val counts = IntArray(Lanes.COUNT)
        l.want(live); l.want(calm); l.want(slow)
        for (k in 0 until 60) {
            val bits = l.tick(k / 30f)
            for (i in 0 until Lanes.COUNT) if (bits and (1 shl i) != 0) { counts[i]++; l.want(i) }
        }
        assertEquals(60, counts[live])
        assertEquals(60, counts[calm])
        assertTrue("slow ${counts[slow]}", counts[slow] in 9..11)
        assertEquals(0, counts[grain])
    }

    @Test fun laneNotWantedAgainGoesIdle() {
        val l = cool()
        l.want(live)
        assertEquals(1 shl live, l.tick(0f))
        assertEquals(0, l.topFps())
        assertEquals(0, l.tick(1f / 30))
        assertTrue(l.want(live))
    }

    @Test fun slowNotDueBesideLiveStaysWanted() {
        val l = cool()
        l.want(slow)
        assertEquals(1 shl slow, l.tick(0f))
        l.want(slow); l.want(live)
        assertEquals(1 shl live, l.tick(0.033f))
        assertEquals(5, l.topFps())
        assertEquals(1 shl slow, l.tick(0.2f))
        assertEquals(0, l.topFps())
    }

    @Test fun timeGoingBackMakesALaneDue() {
        val l = cool()
        l.want(slow)
        l.tick(5f)
        l.want(slow)
        assertEquals(0, l.tick(5.01f))
        assertEquals(1 shl slow, l.tick(1f))
    }

    @Test fun rateZeroLaneNeverWakesAndLiveBesideItStillGetsFrames() {
        val l = cool()
        l.rates[calm] = 0
        assertFalse(l.want(calm))
        assertEquals(0, l.topFps())
        assertEquals(0, l.tick(0f))
        assertTrue(l.want(live))
        var liveFrames = 0
        for (k in 0 until 30) {
            val bits = l.tick(k / 30f)
            assertEquals(0, bits and (1 shl calm))
            if (bits and (1 shl live) != 0) { liveFrames++; l.want(live) }
        }
        assertEquals(30, liveFrames)
        assertEquals(30, l.topFps())
    }

    @Test fun grainAloneGetsEveryTick() {
        val l = cool()
        assertTrue(l.want(grain))
        for (k in 0 until 24) {
            assertEquals(1 shl grain, l.tick(k / 12f))
            l.want(grain)
        }
    }

    @Test fun grainBesideLiveGetsTwentyToThirtyFramesInTwoSeconds() {
        val l = cool()
        l.want(live); l.want(grain)
        var g = 0
        var lv = 0
        for (k in 0 until 60) {
            val bits = l.tick(k / 30f)
            if (bits and (1 shl grain) != 0) { g++; l.want(grain) }
            if (bits and (1 shl live) != 0) { lv++; l.want(live) }
        }
        assertTrue("grain $g", g in 20..30)
        assertEquals(60, lv)
    }

    @Test fun grainAtRateZeroNeverTicks() {
        val l = cool()
        l.rates[grain] = 0
        assertFalse(l.want(grain))
        assertEquals(0, l.topFps())
        assertEquals(0, l.tick(0f))
        assertEquals(0, l.tick(1f))
    }
}

class GrainStepsTest {
    @Test fun movesOnlyWhenDueAndMoving() {
        val s = GrainSteps()
        assertEquals(0, s.index)
        assertFalse(s.step(laneDue = false, moves = true))
        assertFalse(s.step(laneDue = true, moves = false))
        assertFalse(s.step(laneDue = false, moves = false))
        assertEquals(0, s.index)
        assertTrue(s.step(laneDue = true, moves = true))
        assertTrue(s.step(laneDue = true, moves = true))
        assertEquals(2, s.index)
    }
}
