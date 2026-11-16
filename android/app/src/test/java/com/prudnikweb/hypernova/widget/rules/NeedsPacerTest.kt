package com.prudnikweb.hypernova.widget.rules

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NeedsPacerTest {
    /** A pacer over plain strings, drawing into [pictures] as (time, model). */
    private class Rig(scope: CoroutineScope, private val ts: TestScope, var paintMs: Long = 100) : PacerHooks<String> {
        val pictures = mutableListOf<Pair<Long, String>>()
        var current = "A"
        var screen = true
        var stale = false
        var failing = false
        var inPaint = 0
        var maxInPaint = 0
        val pacer = PicturePacer(scope, { ts.testScheduler.currentTime }, this)

        override fun fresh() = current
        override fun screenOn() = screen
        override fun same(a: String, b: String) = a == b
        override fun staleOnWake() = stale
        override suspend fun paint(m: String) {
            inPaint++
            maxInPaint = maxOf(maxInPaint, inPaint)
            pictures += ts.testScheduler.currentTime to m
            try {
                delay(paintMs)
                if (failing) error("refused")
            } finally {
                inPaint--
            }
        }

        fun offer(m: String) {
            current = m
            pacer.offer(m)
        }
    }

    private fun TestScope.rig(paintMs: Long = 100) = Rig(backgroundScope, this, paintMs)

    /** Runs to virtual time [t] (absolute). */
    private fun TestScope.until(t: Long) {
        advanceTimeBy(t - testScheduler.currentTime)
        runCurrent()
    }

    @Test fun theFirstChangeIsDrawnAtOnce() = runTest {
        val r = rig()
        r.offer("A")
        runCurrent()
        assertEquals(listOf(0L to "A"), r.pictures)
    }

    @Test fun aChangeRightAfterAPictureWaitsForTheGap() = runTest {
        val r = rig()
        r.offer("A")
        until(500)
        r.offer("B")
        until(1499)
        assertEquals(1, r.pictures.size)
        until(1500)
        assertEquals(listOf(0L to "A", 1500L to "B"), r.pictures)
    }

    @Test fun aBurstIsDrawnOnceWithTheNewest() = runTest {
        val r = rig()
        r.offer("A")
        until(200); r.offer("B")
        until(400); r.offer("C")
        until(1000); r.offer("D")
        until(10_000)
        assertEquals(listOf(0L to "A", 1500L to "D"), r.pictures)
    }

    @Test fun aChangeDuringADrawingGetsItsOwnPictureAfterTheGap() = runTest {
        val r = rig(paintMs = 100)
        r.offer("A")
        until(50); r.offer("B")
        until(10_000)
        assertEquals(listOf(0L to "A", 1500L to "B"), r.pictures)
    }

    @Test fun aSlowDrawingIsFinishedBeforeTheNextBegins() = runTest {
        val r = rig(paintMs = 2000)
        r.offer("A")
        until(500); r.offer("B")
        until(10_000)
        assertEquals(listOf(0L to "A", 2000L to "B"), r.pictures)
        assertEquals(1, r.maxInPaint)
    }

    @Test fun theGapCountsFromTheStartOfThePicture() = runTest {
        val r = rig(paintMs = 1000)
        r.offer("A")
        until(1200); r.offer("B")
        until(10_000)
        assertEquals(listOf(0L to "A", 1500L to "B"), r.pictures)
    }

    @Test fun theSameContentDrawsNothingAndDropsWhatWaits() = runTest {
        val r = rig()
        r.offer("A")
        until(300); r.offer("B") // the link lost for a second...
        until(800); r.offer("A") // ...and regained
        until(10_000)
        assertEquals(listOf(0L to "A"), r.pictures)
        r.offer("A")
        until(20_000)
        assertEquals(1, r.pictures.size)
    }

    @Test fun noTimerOfItsOwn() = runTest {
        val r = rig()
        r.offer("A")
        until(6 * 60 * 60 * 1000L)
        assertEquals(1, r.pictures.size)
    }

    @Test fun nothingIsDrawnWhileTheScreenIsOff() = runTest {
        val r = rig()
        r.offer("A")
        until(100)
        r.screen = false
        until(500); r.offer("B")
        until(60_000); r.offer("C")
        until(120_000)
        assertEquals(1, r.pictures.size)
        r.screen = true
        r.pacer.wake()
        runCurrent()
        assertEquals(listOf(0L to "A", 120_000L to "C"), r.pictures)
    }

    @Test fun theScreenComingOnDrawsAtOncePastTheGap() = runTest {
        val r = rig()
        r.screen = false
        r.offer("A")
        until(10)
        assertEquals(0, r.pictures.size)
        r.screen = true
        r.pacer.wake()
        runCurrent()
        until(500)
        r.screen = false
        r.offer("B")
        until(600)
        r.screen = true
        r.pacer.wake()
        runCurrent()
        assertEquals(listOf(10L to "A", 600L to "B"), r.pictures)
    }

    @Test fun theScreenComingOnWithNothingWaitingDrawsOnlyWhenTheAlarmHasPassed() = runTest {
        val r = rig()
        r.offer("A")
        until(5000)
        r.pacer.wake()
        until(6000)
        assertEquals(1, r.pictures.size)
        r.stale = true
        r.pacer.wake()
        runCurrent()
        assertEquals(listOf(0L to "A", 6000L to "A"), r.pictures)
    }

    @Test fun askedByThePlatformDrawsNowWithTheScreenOffAndThenFinishes() = runTest {
        val r = rig()
        r.offer("A")
        until(200)
        r.offer("B") // waits for the gap
        r.screen = false
        r.current = "C"
        var finished = 0
        r.pacer.now { finished++ }
        runCurrent()
        assertEquals(listOf(0L to "A", 200L to "C"), r.pictures)
        assertEquals(0, finished)
        until(300)
        assertEquals(1, finished)
        until(10_000)
        // What waited was dropped.
        assertEquals(2, r.pictures.size)
    }

    @Test fun askedDuringADrawingDrawsRightAfterIt() = runTest {
        val r = rig(paintMs = 400)
        r.offer("A")
        until(100)
        r.current = "B"
        var finished = false
        r.pacer.now { finished = true }
        until(400)
        assertEquals(listOf(0L to "A", 400L to "B"), r.pictures)
        until(800)
        assertTrue(finished)
        assertEquals(1, r.maxInPaint)
    }

    @Test fun aChangeOfferedWhileAnAskedPictureWaitsIsPartOfIt() = runTest {
        val r = rig(paintMs = 400)
        r.offer("A")
        until(100)
        r.current = "B"
        r.pacer.now()
        until(200)
        r.offer("C") // during A's drawing, after the ask: the asked picture takes the newest
        until(10_000)
        assertEquals(listOf(0L to "A", 400L to "C"), r.pictures)
    }

    @Test fun finishedRunsAlsoWhenDrawingFails() = runTest {
        val r = rig()
        r.failing = true
        var finished = 0
        r.pacer.now { finished++ }
        until(1000)
        assertEquals(1, finished)
        // And drawing goes on afterwards.
        r.failing = false
        r.offer("B")
        until(5000)
        assertEquals(listOf(0L to "A", 1500L to "B"), r.pictures)
    }

    @Test fun requestsTogetherShareOnePicture() = runTest {
        val r = rig(paintMs = 300)
        r.offer("A")
        until(10)
        var a = 0
        var b = 0
        r.pacer.now { a++ }
        r.pacer.now { b++ }
        until(5000)
        assertEquals(listOf(0L to "A", 300L to "A"), r.pictures)
        assertEquals(1, a)
        assertEquals(1, b)
    }
}
