package com.prudnikweb.hypernova.ui.chat

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import com.prudnikweb.hypernova.ui.theme.Easing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SlideTest {

    /** A display that shows a frame every [periodNs] on the test's virtual clock. */
    private class Display(val scope: TestScope, val periodNs: Long = 8_333_333L) {
        var frames = 0
        var lastFrameNs = 0L
        suspend fun frame(): Long {
            val nowNs = scope.testScheduler.currentTime * 1_000_000L
            val next = (nowNs / periodNs + 1) * periodNs
            val waitMs = (next - nowNs + 999_999L) / 1_000_000L
            delay(waitMs)
            frames++
            lastFrameNs = next
            return next
        }
    }

    private class Move(val asked: Float, val atNs: Long)

    private suspend fun TestScope.run(
        dist: Float,
        fps: Int,
        scale: Float,
        display: Display = Display(this),
        answer: (Int, Float) -> Float = { _, d -> d },
    ): List<Move> {
        val moves = mutableListOf<Move>()
        glide(dist, fps, scale, { d -> moves += Move(d, display.lastFrameNs); answer(moves.size - 1, d) }, { display.frame() })
        return moves
    }

    @Test fun scaleZeroMovesOnceWholeWayWithoutFrames() = runTest {
        val display = Display(this)
        val moves = run(420f, 30, 0f, display)
        assertEquals(1, moves.size)
        assertEquals(420f, moves[0].asked)
        assertEquals(0, display.frames)
        val negative = run(300f, 30, -1f, display)
        assertEquals(listOf(300f), negative.map { it.asked })
        assertEquals(0, display.frames)
    }

    @Test fun at120HzAnd30FpsMovesAddUpAndAreSpaced() = runTest {
        val display = Display(this)
        val moves = run(600f, 30, 1f, display)
        assertEquals(600f, moves.sumOf { it.asked.toDouble() }.toFloat(), 0.01f)
        assertTrue("moves: ${moves.size}", moves.size in 9..13)
        val step = 1_000_000_000L / 30
        moves.zipWithNext().forEach { (a, b) ->
            assertTrue("gap ${b.atNs - a.atNs}", b.atNs - a.atNs >= step - 2_000_000L)
        }
        // Far fewer frames than a 120 Hz glide would ask for: it sleeps between moves.
        assertTrue("frames: ${display.frames}", display.frames < 360 / 8)
        // Eases out: the first move is the largest.
        assertTrue(moves.first().asked >= moves.drop(1).maxOf { it.asked })
    }

    @Test fun lastsAbout360msTimesScale() = runTest {
        val one = Display(this)
        val m1 = run(500f, 30, 1f, one)
        val start1 = m1.first().atNs - 1_000_000_000L / 30 // the first move comes a step after the first frame
        val d1 = m1.last().atNs - start1
        val two = Display(this)
        val begin = testScheduler.currentTime * 1_000_000L
        val m2 = run(500f, 30, 2f, two)
        val d2 = m2.last().atNs - begin
        assertTrue("d1 = $d1", d1 in 360_000_000L..410_000_000L)
        assertTrue("d2 = $d2", d2 in 720_000_000L..770_000_000L)
        assertEquals(500f, m2.sumOf { it.asked.toDouble() }.toFloat(), 0.01f)
        assertTrue(m2.size in 2 * 9..2 * 13)
    }

    @Test fun fpsZeroBehavesAsOne() = runTest {
        val zero = run(200f, 0, 1f)
        val one = run(200f, 1, 1f)
        assertEquals(one.map { it.asked }, zero.map { it.asked })
        // A move a second: the 360 ms glide makes its single move at the end, to the whole distance.
        assertEquals(listOf(200f), zero.map { it.asked })
        val gapsOk = run(200f, 0, 4f).zipWithNext().all { (a, b) -> b.atNs - a.atNs >= 998_000_000L }
        assertTrue(gapsOk)
    }

    @Test fun aShortMoveIsCaughtUpByTheNext() = runTest {
        val display = Display(this)
        var startNs = -1L
        val moves = mutableListOf<Move>()
        var real = 0f
        glide(
            1000f, 30, 1f,
            { d ->
                moves += Move(d, display.lastFrameNs)
                val got = if (moves.size == 1) d / 2 else d
                real += got
                got
            },
            { display.frame().also { if (startNs < 0) startNs = it } },
        )
        assertEquals(1000f, real, 0.01f)
        val t2 = (moves[1].atNs - startNs) / 360_000_000f
        val target2 = 1000f * Easing.Swift.transform(t2.coerceAtMost(1f))
        val expected = target2 - moves[0].asked / 2
        assertTrue("asked ${moves[1].asked}, expected $expected", abs(moves[1].asked - expected) < 0.01f)
    }

    @Test fun negativeDistanceGlidesBackward() = runTest {
        val moves = run(-300f, 60, 1f)
        assertEquals(-300f, moves.sumOf { it.asked.toDouble() }.toFloat(), 0.01f)
        assertTrue(moves.size > 1)
        assertTrue(moves.all { it.asked <= 0f })
    }
}
