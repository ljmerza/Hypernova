// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.fx

import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.time.Duration.Companion.nanoseconds

private const val NANOS_PER_SECOND = 1_000_000_000L

/** How long before the next frame is due the clock wakes from its sleep, so it never misses that frame. */
private const val WAKE_EARLY_NANOS = 4_000_000L

/** "No frame yet" for the frame timestamps below. */
private const val NO_FRAME = Long.MIN_VALUE

private val paceList = Pace.entries

/** The fraction of [x] above its floor, in 0 until 1, also for negative values. */
private fun fractionOf(x: Double): Double = x - floor(x)

/** One rate's interval between frames, in nanoseconds; only called for a rate above 0. */
private fun intervalNanos(rate: Int): Long = NANOS_PER_SECOND / rate

/**
 * The one animation clock every small looping animation reads. Read it only while drawing; each read says how fast
 * that reader moves (its [Pace]) and the reader is drawn again at that pace's rate and no faster. While nothing reads
 * it, [run] draws no frames. A clock made with [initial] starts its time there.
 */
@Stable
class AmbientClock(initial: Float = 0f) {
    private val startSeconds = initial.toDouble()

    /** Animation time since [startSeconds], kept in whole nanoseconds so it never drifts. */
    private var elapsedNanos = 0L

    /** One counter per pace, bumped on each of that pace's frames: the snapshot state its readers depend on. */
    private val paceTicks: Array<MutableIntState> = Array(paceList.size) { mutableIntStateOf(0) }
    private val grainNumber = mutableIntStateOf(0)

    private val paceWanted = BooleanArray(paceList.size)
    private var grainWanted = false

    /** The [elapsedNanos] at each pace's last frame, kept across runs. */
    private val paceLastFrame = LongArray(paceList.size) { NO_FRAME }
    private var grainLastFrame = NO_FRAME

    /** The rates of the run in progress; all 0 while not running, so a read never wakes anything. */
    private val runRates = IntArray(paceList.size)
    private var runGrainRate = 0

    /** The run, parked while nothing is wanted; null whenever it isn't waiting for a reader. */
    private var idleRun: CancellableContinuation<Unit>? = null

    private fun timeSeconds(): Double = startSeconds + elapsedNanos.toDouble() / NANOS_PER_SECOND

    /** Records the read of [pace] and returns the time, as a Double for the waves' precision. */
    private fun readPace(pace: Pace): Double {
        val i = pace.ordinal
        paceTicks[i].intValue
        paceWanted[i] = true
        if (runRates[i] > 0) wakeIdleRun()
        return timeSeconds()
    }

    private fun wakeIdleRun() {
        val waiting = idleRun ?: return
        idleRun = null
        if (waiting.isActive) waiting.resume(Unit)
    }

    /** The animation time in seconds, the same as `seconds(Pace.Live)`. */
    val seconds: Float get() = seconds(Pace.Live)

    /**
     * The animation time in seconds, the same for every pace. Reading it while drawing has the reader drawn again on
     * [pace]'s next frame, and wakes the clock if it was idle.
     */
    fun seconds(pace: Pace): Float = readPace(pace).toFloat()

    /** The film grain's pattern number: 0 at first, one more each time the grain moves on. */
    val grain: Int
        get() {
            val number = grainNumber.intValue
            grainWanted = true
            if (runGrainRate > 0) wakeIdleRun()
            return number
        }

    /**
     * A triangle wave: 0 at the start of each [period] seconds, 1 at its middle, 0 again at its end, moving evenly.
     * [phase] shifts it by that fraction of a period. Reads the clock at [pace].
     */
    fun tri(period: Float, phase: Float = 0f, pace: Pace = Pace.Live): Float {
        val t = readPace(pace)
        if (period <= 0f) return 0f
        val x = fractionOf(t / period + phase)
        return (1.0 - abs(2.0 * x - 1.0)).toFloat().coerceIn(0f, 1f)
    }

    /**
     * A cosine-shaped pulse: 0 at the start of each [period] seconds, 1 at its middle, 0 again at its end, eased at
     * both ends. [phase] shifts it by that fraction of a period. Reads the clock at [pace].
     */
    fun pulse(period: Float, phase: Float = 0f, pace: Pace = Pace.Live): Float {
        val t = readPace(pace)
        if (period <= 0f) return 0f
        val x = fractionOf(t / period + phase)
        return (0.5 - 0.5 * cos(2.0 * PI * x)).toFloat().coerceIn(0f, 1f)
    }

    /** A cursor's on/off at the Calm pace: true for the first half of each [period] seconds, false for the second. */
    fun blink(period: Float): Boolean {
        val t = readPace(Pace.Calm)
        if (period <= 0f) return true
        return fractionOf(t / period) < 0.5
    }

    private fun anythingWanted(): Boolean {
        for (i in paceList.indices) if (paceWanted[i] && runRates[i] > 0) return true
        return grainWanted && runGrainRate > 0
    }

    /** The fastest rate among what is wanted now, or 0 when nothing with a rate is. */
    private fun fastestWantedRate(): Int {
        var fastest = if (grainWanted) runGrainRate else 0
        for (i in paceList.indices) if (paceWanted[i] && runRates[i] > fastest) fastest = runRates[i]
        return fastest
    }

    private fun isDue(lastFrame: Long, rate: Int, slackNanos: Long): Boolean =
        lastFrame == NO_FRAME || elapsedNanos < lastFrame || elapsedNanos - lastFrame >= intervalNanos(rate) - slackNanos

    /** One frame's work, after the time has moved on: tells each due pace's readers, and moves the grain on. */
    private fun tellDueReaders() {
        val fastest = fastestWantedRate()
        if (fastest <= 0) return
        val slack = intervalNanos(fastest) / 2
        var dueMask = 0
        for (i in paceList.indices) {
            if (paceWanted[i] && runRates[i] > 0 && isDue(paceLastFrame[i], runRates[i], slack)) {
                paceWanted[i] = false
                paceLastFrame[i] = elapsedNanos
                dueMask = dueMask or (1 shl i)
            }
        }
        val grainDue = grainWanted && runGrainRate > 0 && isDue(grainLastFrame, runGrainRate, slack)
        if (grainDue) {
            grainWanted = false
            grainLastFrame = elapsedNanos
        }
        if (dueMask == 0 && !grainDue) return
        // Applied at once, so whatever read these is invalidated within this same frame.
        Snapshot.withMutableSnapshot {
            for (i in paceList.indices) if (dueMask and (1 shl i) != 0) paceTicks[i].intValue += 1
            if (grainDue) grainNumber.intValue += 1
        }
    }

    private suspend fun awaitReader() = suspendCancellableCoroutine { waiting ->
        idleRun = waiting
        waiting.invokeOnCancellation { if (idleRun === waiting) idleRun = null }
    }

    /**
     * Drives the clock while the app is visible, until cancelled. [fps] gives each pace's frames a second and
     * [grainFps] the grain's (0 holds it still); both are read once, at the start. Asks for no frames while
     * nothing reads it.
     */
    internal suspend fun run(fps: (Pace) -> Int, grainFps: Int) {
        for (i in paceList.indices) runRates[i] = fps(paceList[i]).coerceAtLeast(0)
        runGrainRate = grainFps.coerceAtLeast(0)
        // The timestamp of the previous frame; NO_FRAME after an idle wait, so the wait itself is not counted.
        var previousFrame = NO_FRAME
        try {
            while (true) {
                while (!anythingWanted()) {
                    previousFrame = NO_FRAME
                    awaitReader()
                }
                val roundRate = fastestWantedRate()
                val frameNanos = withFrameNanos { now ->
                    if (previousFrame != NO_FRAME && now > previousFrame) elapsedNanos += now - previousFrame
                    previousFrame = now
                    tellDueReaders()
                    now
                }
                // Sleep until shortly before the next frame at this round's fastest rate, counted from the frame.
                val gap = intervalNanos(roundRate) - WAKE_EARLY_NANOS
                if (gap > 0) {
                    val sleep = minOf(frameNanos + gap - System.nanoTime(), gap)
                    if (sleep > 0) delay(sleep.nanoseconds)
                }
            }
        } finally {
            runRates.fill(0)
            runGrainRate = 0
            idleRun = null
        }
    }
}

/** The clock the drawing reads. Its default is a clock that never runs: its time stays put and reading it is safe. */
val LocalAmbient: ProvidableCompositionLocal<AmbientClock> = staticCompositionLocalOf { AmbientClock() }
