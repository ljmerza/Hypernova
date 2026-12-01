package com.prudnikweb.hypernova.ui.fx

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.resume
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A frame clock the test drives by hand: frames come only when the test sends one. */
private class HandFrames : MonotonicFrameClock {
    private var pending: ((Long) -> Unit)? = null
    var asked = 0
        private set
    val waiting: Boolean get() = pending != null

    /** Runs after the clock's own frame work, as drawing would within the same frame. */
    var drawPass: () -> Unit = {}

    override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R =
        suspendCancellableCoroutine { c ->
            asked++
            pending = { n -> c.resume(onFrame(n)) }
            c.invokeOnCancellation { pending = null }
        }

    fun send(nanos: Long) {
        val p = checkNotNull(pending) { "no frame was asked for" }
        pending = null
        p(nanos)
        drawPass()
    }
}

/** Something that reads the clock as a drawn thing would, and is "told" when what it read changes. */
private class Reader(var again: Boolean = true, val body: () -> Any) {
    var told = 0
    val values = mutableListOf<Any>()
    val toldValues = mutableListOf<Any>()
    var seen: Set<Any> = emptySet()
    var dirty = false

    fun read(): Any {
        val s = HashSet<Any>()
        val v = Snapshot.observe(readObserver = { s.add(it) }) { body() }
        seen = s
        values.add(v)
        return v
    }
}

private const val SEC = 1_000_000_000L

private fun at30(i: Int) = i * SEC / 30
private val coolPhone: (Tempo) -> Int = { p -> if (p == Tempo.Drowsy) 5 else 30 }

class AmbientRunTest {
    private val readers = mutableListOf<Reader>()
    private val observer = Snapshot.registerApplyObserver { changed, _ ->
        for (r in readers) if (changed.any { it in r.seen }) r.dirty = true
    }

    @AfterTest
    fun drop() = observer.dispose()

    private inner class Rig(
        val scope: TestScope,
        fps: (Tempo) -> Int = coolPhone,
        grainFps: Int = 12,
        initial: Float = 0f,
    ) {
        val clock = SceneClock(initial)
        val frames = HandFrames()
        val job: Job

        init {
            frames.drawPass = {
                for (r in readers.toList()) if (r.dirty) {
                    r.dirty = false
                    r.told++
                    if (r.again) r.toldValues.add(r.read())
                }
            }
            job = scope.backgroundScope.launch(frames) { clock.drive(fps, grainFps) }
            settle()
        }

        /** Lets the run do all it can now (and sleep through any short wait it chose). */
        fun settle() {
            scope.testScheduler.advanceTimeBy(40)
            scope.testScheduler.runCurrent()
        }

        fun reader(again: Boolean = true, body: (SceneClock) -> Any): Reader {
            val r = Reader(again) { body(clock) }
            readers += r
            r.read()
            return r
        }

        fun frame(nanos: Long) {
            frames.send(nanos)
            settle()
        }
    }

    @Test
    fun idleAsksForNoFrames() = runTest {
        val rig = Rig(this)
        rig.settle()
        assertEquals(0, rig.frames.asked)
        assertFalse(rig.frames.waiting)
        assertTrue(rig.job.isActive)
    }

    @Test
    fun aReadWakesIt() = runTest {
        val rig = Rig(this)
        assertEquals(0, rig.frames.asked)
        rig.reader { it.elapsed(Tempo.Gentle) }
        rig.settle()
        assertTrue(rig.frames.waiting)
        assertEquals(1, rig.frames.asked)
    }

    @Test
    fun readingSecondsWakesItLikeLive() = runTest {
        val rig = Rig(this, fps = { p -> if (p == Tempo.Brisk) 30 else 0 })
        val r = rig.reader { it.elapsed }
        rig.settle()
        assertTrue(rig.frames.waiting)
        for (i in 0 until 5) rig.frame(at30(i))
        assertEquals(5, r.told)
    }

    @Test
    fun grainReadWakesIt() = runTest {
        val rig = Rig(this)
        rig.reader { it.noise }
        rig.settle()
        assertTrue(rig.frames.waiting)
    }

    @Test
    fun timeFollowsTheFrameTimestamps() = runTest {
        val rig = Rig(this, initial = 3f)
        rig.reader { it.elapsed(Tempo.Brisk) }
        rig.settle()
        val stamps = longArrayOf(5 * SEC, 5 * SEC + 16_000_000, 5 * SEC + 50_000_000, 5 * SEC + 57_000_000, 6 * SEC + 1)
        for (n in stamps) {
            rig.frame(n)
            val expected = 3.0 + (n - stamps[0]) / 1e9
            assertEquals(expected.toFloat(), rig.clock.elapsed(Tempo.Drowsy), 1e-5f)
        }
    }

    @Test
    fun eachPaceIsToldOnlyOnItsOwnFrames() = runTest {
        val rig = Rig(this)
        val live = rig.reader { it.elapsed(Tempo.Brisk) }
        val calm = rig.reader { it.elapsed(Tempo.Gentle) }
        val slow = rig.reader { it.elapsed(Tempo.Drowsy) }
        rig.settle()
        val slowFrames = mutableListOf<Int>()
        for (i in 0 until 60) {
            val before = slow.told
            rig.frame(at30(i))
            if (slow.told != before) slowFrames += i
        }
        assertTrue(live.told in 59..61, "live told ${live.told}")
        assertTrue(calm.told in 59..61, "calm told ${calm.told}")
        assertTrue(slow.told in 9..11, "slow told ${slow.told}")
        // Drowsy lands every sixth tick of the 30-a-second frames.
        assertTrue(slowFrames.zipWithNext().all { (a, b) -> b - a in 5..7 }, "slow frames $slowFrames")
    }

    @Test
    fun aHalfRatePaceLandsOnEveryOtherTick() = runTest {
        val rig = Rig(this, fps = { p -> if (p == Tempo.Drowsy) 15 else 30 })
        rig.reader { it.elapsed(Tempo.Brisk) }
        val slow = rig.reader { it.elapsed(Tempo.Drowsy) }
        rig.settle()
        for (i in 0 until 60) rig.frame(at30(i))
        assertEquals(30, slow.told)
    }

    @Test
    fun aPaceReadAloneIsNeverToldFasterThanItsSlackAllows() = runTest {
        // Frames forced at 30 a second (the real clock would sleep instead): Drowsy alone, at 5 a second with a
        // slack of half its own interval, is told at most every 0.1 s, so never on two frames less than 3 apart.
        val rig = Rig(this)
        val slow = rig.reader { it.elapsed(Tempo.Drowsy) }
        rig.settle()
        val toldAt = mutableListOf<Int>()
        for (i in 0 until 60) {
            val before = slow.told
            rig.frame(at30(i))
            if (slow.told != before) toldAt += i
        }
        assertTrue(toldAt.zipWithNext().all { (a, b) -> b - a >= 3 }, "slow told at $toldAt")
        assertTrue(slow.told >= 10)
    }

    @Test
    fun itSleepsUntilShortlyBeforeTheNextFrameIsDue() = runTest {
        val rig = Rig(this)
        rig.reader { it.elapsed(Tempo.Drowsy) }
        rig.settle()
        // A frame stamped now: Drowsy (5 a second) is next due 200 ms later, so the clock sleeps most of that.
        rig.frames.send(System.nanoTime())
        testScheduler.runCurrent()
        assertFalse(rig.frames.waiting, "asked for a frame straight away instead of sleeping")
        testScheduler.advanceTimeBy(150)
        testScheduler.runCurrent()
        assertFalse(rig.frames.waiting)
        testScheduler.advanceTimeBy(60)
        testScheduler.runCurrent()
        assertTrue(rig.frames.waiting, "still asleep after the next frame was due")
    }

    @Test
    fun itSleepsAtTheFastestWantedRate() = runTest {
        val rig = Rig(this)
        rig.reader { it.elapsed(Tempo.Drowsy) }
        rig.reader { it.elapsed(Tempo.Brisk) }
        rig.settle()
        rig.frames.send(System.nanoTime())
        testScheduler.runCurrent()
        assertFalse(rig.frames.waiting)
        testScheduler.advanceTimeBy(34)
        testScheduler.runCurrent()
        assertTrue(rig.frames.waiting, "a 30-a-second reader must not wait for the slow one")
    }

    @Test
    fun itDoesNotSleepWhenTheNextFrameIsAlreadyDue() = runTest {
        val rig = Rig(this)
        rig.reader { it.elapsed(Tempo.Drowsy) }
        rig.settle()
        // Stamped a second ago: the moment to wake has passed, so it asks for the next frame at once.
        rig.frames.send(System.nanoTime() - SEC)
        testScheduler.runCurrent()
        assertTrue(rig.frames.waiting)
    }

    @Test
    fun aZeroRatePaceIsNeverToldAndNeverWakesIt() = runTest {
        val rig = Rig(this, fps = { p -> if (p == Tempo.Drowsy) 0 else 30 })
        val slow = rig.reader { it.elapsed(Tempo.Drowsy) }
        rig.settle()
        assertEquals(0, rig.frames.asked)
        assertFalse(rig.frames.waiting)
        val live = rig.reader { it.elapsed(Tempo.Brisk) }
        rig.settle()
        for (i in 0 until 30) rig.frame(at30(i))
        assertEquals(30, live.told)
        assertEquals(0, slow.told)
    }

    @Test
    fun blinkReadsTheCalmPace() = runTest {
        val rig = Rig(this, fps = { p -> if (p == Tempo.Gentle) 0 else 30 })
        val blinker = rig.reader { it.flicker(1f) }
        rig.settle()
        assertEquals(0, rig.frames.asked, "Calm at rate 0 must not wake the clock")
        val live = rig.reader { it.zigzag(1f) }
        rig.settle()
        for (i in 0 until 10) rig.frame(at30(i))
        assertEquals(10, live.told)
        assertEquals(0, blinker.told)
    }

    @Test
    fun wavesReadTheirPace() = runTest {
        val rig = Rig(this)
        val slowPulse = rig.reader { it.throb(1f, 0f, Tempo.Drowsy) }
        val liveTri = rig.reader { it.zigzag(1f, 0f, Tempo.Brisk) }
        rig.settle()
        for (i in 0 until 60) rig.frame(at30(i))
        assertTrue(slowPulse.told in 9..11)
        assertTrue(liveTri.told in 59..61)
    }

    @Test
    fun grainAloneMovesOnEveryFrameAtItsRate() = runTest {
        val rig = Rig(this)
        val g = rig.reader { it.noise }
        rig.settle()
        for (i in 0 until 24) rig.frame(i * SEC / 12)
        assertEquals(24, g.told)
        assertEquals<List<Any>>((1..24).toList(), g.toldValues)
        assertEquals(24, rig.clock.noise)
    }

    @Test
    fun grainBesideLive() = runTest {
        val rig = Rig(this)
        rig.reader { it.elapsed(Tempo.Brisk) }
        val g = rig.reader { it.noise }
        rig.settle()
        for (i in 0 until 60) rig.frame(at30(i))
        assertTrue(g.told in 20..30, "grain moved ${g.told}")
        assertEquals(g.told, rig.clock.noise)
    }

    @Test
    fun grainWithRateZeroNeverChanges() = runTest {
        val rig = Rig(this, grainFps = 0)
        val g = rig.reader { it.noise }
        rig.settle()
        assertEquals(0, rig.frames.asked, "a still grain must not wake the clock")
        rig.reader { it.elapsed(Tempo.Brisk) }
        rig.settle()
        for (i in 0 until 30) rig.frame(at30(i))
        assertEquals(0, g.told)
        assertEquals(0, rig.clock.noise)
    }

    @Test
    fun afterAPauseTheTimeCarriesOn() = runTest {
        // Gentle holds still here, so reading it peeks at the time without keeping the clock awake.
        val rig = Rig(this, fps = { p -> if (p == Tempo.Gentle) 0 else 30 })
        val r = rig.reader { it.elapsed(Tempo.Brisk) }
        rig.settle()
        for (i in 0..30) rig.frame(at30(i))
        assertEquals(1f, rig.clock.elapsed(Tempo.Gentle), 1e-5f)
        // Stop reading: after the next frame nothing wants the clock, and it goes idle.
        r.again = false
        rig.frame(at30(31))
        val stopped = rig.clock.elapsed(Tempo.Gentle)
        assertEquals(31f / 30f, stopped, 1e-5f)
        val asked = rig.frames.asked
        rig.settle()
        assertFalse(rig.frames.waiting)
        assertEquals(asked, rig.frames.asked)
        // Ten seconds later something reads again.
        r.again = true
        r.read()
        rig.settle()
        assertTrue(rig.frames.waiting)
        rig.frame(11 * SEC)
        assertEquals(stopped, rig.clock.elapsed(Tempo.Gentle), 1e-5f)
        rig.frame(11 * SEC + SEC / 30)
        assertEquals(stopped + 1f / 30f, rig.clock.elapsed(Tempo.Gentle), 1e-5f)
    }

    @Test
    fun aKeenReaderSeesTimeAdvanceOnEveryFrame() = runTest {
        val rig = Rig(this)
        val r = rig.reader { it.elapsed(Tempo.Brisk) }
        rig.settle()
        for (i in 0 until 60) rig.frame(at30(i))
        assertEquals(60, r.told)
        val seen = r.toldValues.map { it as Float }
        assertTrue(seen.zipWithNext().all { (a, b) -> b > a }, "time repeated or went back: $seen")
        assertTrue(rig.frames.waiting)
    }

    @Test
    fun aSlowReaderAloneSeesTimeAdvanceBetweenItsFrames() = runTest {
        val rig = Rig(this)
        val r = rig.reader { it.elapsed(Tempo.Drowsy) }
        rig.settle()
        for (i in 0 until 60) rig.frame(at30(i))
        val seen = r.toldValues.map { it as Float }
        assertTrue(seen.zipWithNext().all { (a, b) -> b > a }, "time repeated or went back: $seen")
    }

    @Test
    fun cancellingWhileIdleLeavesNothingBehind() = runTest {
        val rig = Rig(this)
        rig.settle()
        rig.job.cancel()
        rig.settle()
        assertTrue(rig.job.isCompleted)
        assertTrue(rig.job.isCancelled)
        // A read afterwards neither fails nor resumes anything.
        rig.clock.elapsed(Tempo.Brisk)
        rig.clock.noise
        rig.clock.flicker(1f)
        rig.settle()
        assertEquals(0, rig.frames.asked)
        assertFalse(rig.frames.waiting)
    }

    @Test
    fun cancellingWhileWaitingForAFrameEndsIt() = runTest {
        val rig = Rig(this)
        rig.reader { it.elapsed(Tempo.Brisk) }
        rig.settle()
        assertTrue(rig.frames.waiting)
        rig.job.cancel()
        rig.settle()
        assertTrue(rig.job.isCompleted)
        assertFalse(rig.frames.waiting)
        rig.clock.elapsed(Tempo.Brisk)
        rig.settle()
    }

    @Test
    fun aClockThatNeverRunsStaysPut() {
        val c = SceneClock(2f)
        repeat(3) {
            assertEquals(2f, c.elapsed)
            assertEquals(0, c.noise)
        }
    }

    @Test
    fun itCanRunAgainAfterBeingCancelled() = runTest {
        val rig = Rig(this)
        val r = rig.reader { it.elapsed(Tempo.Brisk) }
        rig.settle()
        for (i in 0..3) rig.frame(at30(i))
        val stopped = rig.clock.elapsed(Tempo.Drowsy)
        rig.job.cancel()
        rig.settle()
        val frames = HandFrames()
        frames.drawPass = {
            if (r.dirty) { r.dirty = false; r.told++; r.read() }
        }
        val job = backgroundScope.launch(frames) { rig.clock.drive(coolPhone, 12) }
        rig.settle()
        r.read()
        rig.settle()
        assertTrue(frames.waiting)
        frames.send(50 * SEC); rig.settle()
        assertEquals(stopped, rig.clock.elapsed(Tempo.Drowsy), 1e-5f)
        frames.send(50 * SEC + SEC / 30); rig.settle()
        assertEquals(stopped + 1f / 30f, rig.clock.elapsed(Tempo.Drowsy), 1e-5f)
        job.cancel()
    }
}
