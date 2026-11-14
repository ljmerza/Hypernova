// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.fx

import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import kotlin.concurrent.Volatile
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * The one clock every small looping animation reads: a working mark's turn, a pulsing point, a blinking cursor, the
 * film grain.
 *
 * It holds the seconds of animation so far (starting at [initial]) and is advanced by [run] while the app is visible
 * and something on screen reads it. Readers read it only while drawing; each read says which [Pace] the reader moves
 * at, and the reader is drawn again on that pace's next frame, no sooner. While nothing reads it the clock asks for no
 * frames at all, and the time pauses, carrying on from the same value when a reader comes back.
 */
@Stable
class AmbientClock(initial: Float = 0f) {
    /** The seconds of animation so far; the same for every pace. */
    @Volatile
    private var time: Float = initial

    /** One snapshot counter per pace, bumped on each of that pace's frames, so its readers draw again. */
    private val paceFrames: Array<MutableIntState> = Array(Pace.entries.size) { mutableIntStateOf(0) }

    /** The grain's pattern number as snapshot state. */
    private val grainNumber: MutableIntState = mutableIntStateOf(0)

    /** Which lanes are wanted, their rates, and when each last had a frame. */
    private val lanes = Lanes()

    /** Counts the grain's patterns. */
    private val steps = GrainSteps()

    /** The loop's wait for a reader, when it is waiting; null otherwise. */
    private var waiter: CancellableContinuation<Unit>? = null

    /** The time for a reader at [Pace.Live], in seconds; the same as `seconds(Pace.Live)`. Read it only while drawing. */
    val seconds: Float
        get() = seconds(Pace.Live)

    /**
     * The time in seconds, for a reader that moves at [pace]. Read it only while drawing: the read makes the reader draw
     * again on that pace's next frame, and wakes the clock if it was waiting for a reader.
     */
    fun seconds(pace: Pace): Float {
        paceFrames[pace.ordinal].intValue
        wantLane(pace.ordinal)
        return time
    }

    /**
     * The film grain's pattern number: it goes up by one on each of the grain's frames while the grain moves. Read it
     * only while drawing: the read asks for the grain's next frame.
     */
    val grain: Int
        get() {
            val n = grainNumber.intValue
            wantLane(Lanes.GRAIN)
            return n
        }

    /**
     * A triangle wave going 0 → 1 → 0 once every [period] seconds, shifted by [phase] (a fraction of a period), for a
     * reader at [pace].
     */
    fun tri(period: Float, phase: Float = 0f, pace: Pace = Pace.Live): Float {
        val v = seconds(pace) / period + phase
        var x = v - floor(v)
        if (x >= 1f || x < 0f) x = 0f
        return 1f - abs(2f * x - 1f)
    }

    /**
     * A smooth pulse between 0 and 1 (a raised cosine) once every [period] seconds, shifted by [phase] (a fraction of a
     * period), for a reader at [pace]. It is 0 at the start of each period and 1 halfway through.
     */
    fun pulse(period: Float, phase: Float = 0f, pace: Pace = Pace.Live): Float =
        0.5f - 0.5f * cos(2f * PI.toFloat() * (seconds(pace) / period + phase))

    /**
     * A hard on/off blink like a terminal cursor, at [Pace.Calm]: true for the first half of each [period] seconds, false
     * for the second half.
     */
    fun blink(period: Float): Boolean {
        val t = seconds(Pace.Calm)
        return ((t / (period / 2f)).toInt() and 1) == 0
    }

    /**
     * Drives the clock until cancelled; the host calls it in a coroutine (with a frame clock) while the app is visible.
     * [fps] gives each pace's frames a second and [grainFps] the grain's (0 holds it still); both are taken once, now.
     * While no reader wants a frame it waits without asking for frames; otherwise it advances the time from each frame's
     * timestamp, tells the paces (and grain) that are due, and sleeps through the refreshes it would only skip.
     */
    internal suspend fun run(fps: (Pace) -> Int, grainFps: Int) {
        val rates = IntArray(Lanes.COUNT)
        for (p in Pace.entries) rates[p.ordinal] = fps(p)
        rates[Lanes.GRAIN] = grainFps
        lanes.rates = rates
        var origin = 0L
        var based = false
        try {
            while (true) {
                // Idleness is checked only here, at the top of a round: readers draw after the tick, in the same
                // frame, and want their lanes again before this point.
                val top = lanes.topFps()
                if (top <= 0) {
                    awaitReader()
                    based = false
                    continue
                }
                val now = withFrameNanos { it }
                if (!based) {
                    origin = now - (time * 1e9f).toLong()
                    based = true
                }
                time = (now - origin) / 1e9f
                val due = lanes.tick(time)
                for (p in Pace.entries) {
                    if (due and (1 shl p.ordinal) != 0) paceFrames[p.ordinal].intValue += 1
                }
                if (due and (1 shl Lanes.GRAIN) != 0 && steps.step(laneDue = true, moves = grainFps > 0)) {
                    grainNumber.intValue = steps.index
                }
                // The sleep uses this round's top, whatever the tick left wanted.
                val sleepMs = (now + 1_000_000_000L / top - 4_000_000L - System.nanoTime()) / 1_000_000L
                if (sleepMs > 0) delay(sleepMs)
            }
        } finally {
            waiter = null
        }
    }

    /** Suspends until a reader wants a lane that gives the clock something to tick for. */
    private suspend fun awaitReader() {
        suspendCancellableCoroutine<Unit> { c ->
            if (lanes.topFps() > 0) {
                c.resume(Unit)
            } else {
                waiter = c
                c.invokeOnCancellation { if (waiter === c) waiter = null }
            }
        }
    }

    /** Wants lane [i] and, when that wakes the clock, resumes the loop's wait. */
    private fun wantLane(i: Int) {
        if (!lanes.want(i)) return
        val w = waiter ?: return
        waiter = null
        if (w.isActive) w.resume(Unit)
    }
}

/** Decides when the film grain shows a new pattern: the pattern number goes up on each grain frame while it moves. */
internal class GrainSteps {
    /** The current pattern number, starting at 0. */
    var index: Int = 0
        private set

    /**
     * One chance to move: when the grain's lane is due ([laneDue]) and the grain moves ([moves]), [index] goes up by one
     * and the answer is true; otherwise nothing changes and the answer is false.
     */
    fun step(laneDue: Boolean, moves: Boolean): Boolean {
        if (!(laneDue && moves)) return false
        index += 1
        return true
    }
}

/**
 * The rule-keeper for which readers get a frame when: one lane per [Pace] (lane i is `Pace.entries[i]`) and one for the
 * grain ([GRAIN]). Each lane has a rate, whether it is wanted, and when it last had a frame. Pure; no Compose.
 */
internal class Lanes(n: Int = COUNT) {
    companion object {
        /** The grain's lane, after the paces' lanes. */
        val GRAIN: Int = Pace.entries.size

        /** How many lanes the clock has: one per pace and the grain's. */
        val COUNT: Int = Pace.entries.size + 1
    }

    /** Each lane's frames a second; 0 holds the lane still (it never gets a frame). Starts as zeros. */
    var rates: IntArray = IntArray(n)

    /** Whether each lane was read since its last frame. */
    private val wanted = BooleanArray(n)

    /** Whether each lane has had a frame yet. */
    private val framed = BooleanArray(n)

    /** When each lane's last frame was, in seconds. */
    private val last = FloatArray(n)

    /** The rate of lane [i], 0 when there is none. */
    private fun rate(i: Int): Int = if (i < rates.size) rates[i] else 0

    /**
     * Marks lane [i] wanted. True exactly when this wakes an idle clock: the lane wasn't wanted, its rate is above 0, and
     * no other wanted lane has a rate above 0. Wanting an already wanted lane does nothing and answers false.
     */
    fun want(i: Int): Boolean {
        if (wanted[i]) return false
        val others = topFps(except = i)
        wanted[i] = true
        return rate(i) > 0 && others <= 0
    }

    /** The highest rate among the wanted lanes, leaving out lane [except] (−1 leaves none out); 0 when there is none. */
    fun topFps(except: Int = -1): Int {
        var top = 0
        for (i in wanted.indices) {
            if (i != except && wanted[i] && rate(i) > top) top = rate(i)
        }
        return top
    }

    /**
     * A frame at [time] seconds. Each wanted lane with a rate that is due (no frame yet, a frame period less half a tick
     * since its last, or the time went back) gets the frame: it stops being wanted and its bit (`1 shl i`) is set in the
     * answer. Returns 0 and changes nothing when no wanted lane has a rate.
     */
    fun tick(time: Float): Int {
        val top = topFps()
        if (top <= 0) return 0
        var bits = 0
        for (i in wanted.indices) {
            val r = rate(i)
            if (!wanted[i] || r <= 0) continue
            val due = !framed[i] || time - last[i] >= 1f / r - 0.5f / top || time < last[i]
            if (due) {
                wanted[i] = false
                framed[i] = true
                last[i] = time
                bits = bits or (1 shl i)
            }
        }
        return bits
    }
}

/** Provides the [AmbientClock] to the drawing. Its default is a fresh clock that never runs: its time stays at 0. */
val LocalAmbient: ProvidableCompositionLocal<AmbientClock> = staticCompositionLocalOf { AmbientClock() }
