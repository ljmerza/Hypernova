package com.prudnikweb.hypernova.ui.components

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ShrinkRowPickTest {
    private fun w(vararg x: Int) = x
    private fun steps(vararg x: Int) = x

    // Three parts: 50/30/10, 40/20 and 70/35, widest first.
    private val three = listOf(w(50, 30, 10), w(40, 20), w(70, 35))

    @Test
    fun everythingFitsAtItsWidest() {
        // 50 + 40 + 70 + 2 gaps of 6 = 172.
        assertArrayEquals(intArrayOf(0, 0, 0), LineFit.pick(three, 6, 1_000, steps(0, 1, 2)))
    }

    @Test
    fun exactlyFitting() {
        assertArrayEquals(intArrayOf(0, 0, 0), LineFit.pick(three, 6, 172, steps(0, 1, 2)))
    }

    @Test
    fun onePxOver() {
        // 171: the first step (part 2 → 35) applies, then 137 fits.
        assertArrayEquals(intArrayOf(0, 0, 1), LineFit.pick(three, 6, 171, steps(2, 0, 1)))
    }

    @Test
    fun stepsInGiveWayOrder() {
        // 172 → part 1 to 20 (152) → part 0 to 30 (132) → part 2 to 35 (97).
        val give = steps(1, 0, 2, 0, 1)
        assertArrayEquals(intArrayOf(0, 1, 0), LineFit.pick(three, 6, 152, give))
        assertArrayEquals(intArrayOf(1, 1, 0), LineFit.pick(three, 6, 151, give))
        assertArrayEquals(intArrayOf(1, 1, 0), LineFit.pick(three, 6, 132, give))
        assertArrayEquals(intArrayOf(1, 1, 1), LineFit.pick(three, 6, 131, give))
        assertArrayEquals(intArrayOf(1, 1, 1), LineFit.pick(three, 6, 97, give))
        // Part 0 to 10 (77).
        assertArrayEquals(intArrayOf(2, 1, 1), LineFit.pick(three, 6, 96, give))
        // Part 1 out: 10 + 35 + 6 = 51.
        assertArrayEquals(intArrayOf(2, -1, 1), LineFit.pick(three, 6, 76, give))
    }

    @Test
    fun aPartGoesThroughItsVariantsThenOut() {
        val give = steps(0, 0, 0, 0, 0)
        val parts = listOf(w(50, 30, 10), w(20))
        assertArrayEquals(intArrayOf(1, 0), LineFit.pick(parts, 0, 50, give))
        assertArrayEquals(intArrayOf(2, 0), LineFit.pick(parts, 0, 49, give))
        assertArrayEquals(intArrayOf(-1, 0), LineFit.pick(parts, 0, 29, give))
        // Out stays out, the rest of giveWay is used up: still too wide.
        assertArrayEquals(intArrayOf(-1, 0), LineFit.pick(parts, 0, 19, give))
    }

    @Test
    fun anOutPartFreesItsGap() {
        // 30 + 4 + 30 = 64; with part 0 out, 30 alone.
        val parts = listOf(w(30), w(30))
        assertArrayEquals(intArrayOf(-1, 0), LineFit.pick(parts, 4, 63, steps(0)))
        assertArrayEquals(intArrayOf(-1, 0), LineFit.pick(parts, 4, 30, steps(0)))
    }

    @Test
    fun anEmptyPartTakesNoRoomAndNoGap() {
        val parts = listOf(w(30), IntArray(0), w(40), IntArray(0))
        // 30 + 10 + 40 = 80: one gap only.
        assertArrayEquals(intArrayOf(0, -1, 0, -1), LineFit.pick(parts, 10, 80, steps(0)))
        assertArrayEquals(intArrayOf(-1, -1, 0, -1), LineFit.pick(parts, 10, 79, steps(0)))
        assertArrayEquals(intArrayOf(-1), LineFit.pick(listOf(IntArray(0)), 10, 0, steps()))
    }

    @Test
    fun stepsNamingAnOutPartOrNoPartAreUsedUp() {
        val parts = listOf(w(30), w(20, 10))
        // 30 + 5 + 20 = 55; room 40. Steps: 0 (out → 20 fits? 20 ≤ 40 yes).
        assertArrayEquals(intArrayOf(-1, 0), LineFit.pick(parts, 5, 40, steps(0, 1)))
        // Room 15: 0 out (20), then 0 again (nothing), then 7, -1 (nothing): giveWay used up, too wide.
        assertArrayEquals(intArrayOf(-1, 0), LineFit.pick(parts, 5, 15, steps(0, 0, 7, -1)))
        // Same, but a step for part 1 after them: 10 fits.
        assertArrayEquals(intArrayOf(-1, 1), LineFit.pick(parts, 5, 15, steps(0, 0, 7, -1, 1)))
        // A step naming a part with no variants: nothing.
        val withEmpty = listOf(w(30), IntArray(0))
        assertArrayEquals(intArrayOf(0, -1), LineFit.pick(withEmpty, 5, 10, steps(1, 2, Int.MIN_VALUE)))
    }

    @Test
    fun giveWayUsedUpStillTooWide() {
        assertArrayEquals(intArrayOf(1, 0, 0), LineFit.pick(three, 6, 10, steps(0)))
        assertArrayEquals(intArrayOf(0, 0, 0), LineFit.pick(three, 6, 10, steps()))
    }

    @Test
    fun stopsAsSoonAsItFits() {
        val parts = listOf(w(50, 10), w(50, 10))
        assertArrayEquals(intArrayOf(1, 0), LineFit.pick(parts, 0, 60, steps(0, 1, 0, 1)))
    }

    @Test
    fun onePartHasNoGap() {
        assertArrayEquals(intArrayOf(0), LineFit.pick(listOf(w(40, 20)), 100, 40, steps(0)))
        assertArrayEquals(intArrayOf(1), LineFit.pick(listOf(w(40, 20)), 100, 39, steps(0)))
    }

    @Test
    fun noParts() {
        assertArrayEquals(IntArray(0), LineFit.pick(emptyList(), 10, 0, steps(0, 1)))
        assertArrayEquals(IntArray(0), LineFit.pick(emptyList(), 10, -5, steps()))
    }

    @Test
    fun widthsNearIntMaxDoNotOverflow() {
        val big = Int.MAX_VALUE - 10
        val parts = listOf(w(big, 5), w(big, 5))
        // 5 + 5 + (MAX − 10) = MAX exactly: fits after one step. In 32 bits the first sum would wrap negative.
        assertArrayEquals(intArrayOf(1, 0), LineFit.pick(parts, 5, Int.MAX_VALUE, steps(0, 1)))
        // One more px of gap: over by one, so the second step too.
        assertArrayEquals(intArrayOf(1, 1), LineFit.pick(parts, 6, Int.MAX_VALUE, steps(0, 1)))
        assertArrayEquals(intArrayOf(1, 1), LineFit.pick(parts, 20, 30, steps(0, 1)))
        assertArrayEquals(intArrayOf(0), LineFit.pick(listOf(w(Int.MAX_VALUE)), 0, Int.MAX_VALUE, steps(0)))
        val gapsOnly = List(4) { w(Int.MAX_VALUE / 4, 1) }
        assertArrayEquals(intArrayOf(1, 0, 0, 0), LineFit.pick(gapsOnly, Int.MAX_VALUE, Int.MAX_VALUE, steps(0)))
    }

    @Test
    fun inputsAreNotChanged() {
        val widths = listOf(w(50, 30), w(40, 20))
        val give = steps(0, 1, 0, 1)
        LineFit.pick(widths, 5, 1, give)
        assertArrayEquals(intArrayOf(50, 30), widths[0])
        assertArrayEquals(intArrayOf(40, 20), widths[1])
        assertArrayEquals(intArrayOf(0, 1, 0, 1), give)
        assertEquals(2, widths.size)
    }
}
