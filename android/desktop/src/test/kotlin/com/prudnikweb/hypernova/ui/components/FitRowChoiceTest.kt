package com.prudnikweb.hypernova.ui.components

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class FitRowChoiceTest {
    private fun w(vararg v: Int) = v
    private fun pick(widths: List<IntArray>, gap: Int, room: Int, vararg giveWay: Int) =
        RowFit.choose(widths, gap, room, giveWay)

    // three parts: 50|30, 40|20, 60 ; gap 10 -> widest 50+40+60+20 = 170
    private val three = listOf(w(50, 30), w(40, 20), w(60))

    @Test
    fun everythingFitsAtItsWidest() {
        assertArrayEquals(intArrayOf(0, 0, 0), pick(three, 10, 500, 0, 1, 2))
        assertArrayEquals(intArrayOf(0, 0, 0), pick(three, 10, 170, 0, 1, 2))
    }

    @Test
    fun onePixelOverStepsDown() {
        assertArrayEquals(intArrayOf(1, 0, 0), pick(three, 10, 169, 0, 1, 2))
    }

    @Test
    fun stepsInGiveWayOrder() {
        // 170 -> part 1 to 20 (150) -> part 0 to 30 (130)
        assertArrayEquals(intArrayOf(0, 1, 0), pick(three, 10, 150, 1, 0, 2))
        assertArrayEquals(intArrayOf(1, 1, 0), pick(three, 10, 149, 1, 0, 2))
        assertArrayEquals(intArrayOf(1, 1, 0), pick(three, 10, 130, 1, 0, 2))
        // then part 2 goes out: 30+20+gap = 60
        assertArrayEquals(intArrayOf(1, 1, -1), pick(three, 10, 129, 1, 0, 2))
    }

    @Test
    fun aPartStepsThroughItsVariantsThenGoesOut() {
        val parts = listOf(w(100, 60, 30), w(20))
        // 100+20+5 = 125
        assertArrayEquals(intArrayOf(1, 0), pick(parts, 5, 124, 0, 0, 0))
        assertArrayEquals(intArrayOf(2, 0), pick(parts, 5, 84, 0, 0, 0))
        assertArrayEquals(intArrayOf(-1, 0), pick(parts, 5, 54, 0, 0, 0))
        // out leaves just part 1, no gap: 20 fits in 20
        assertArrayEquals(intArrayOf(-1, 0), pick(parts, 5, 20, 0, 0, 0))
    }

    @Test
    fun anEmptyPartTakesNoRoomAndNoGap() {
        val parts = listOf(w(40), w(), w(30))
        // 40 + 10 + 30 = 80: the empty one adds no gap
        assertArrayEquals(intArrayOf(0, -1, 0), pick(parts, 10, 80))
        assertArrayEquals(intArrayOf(-1, -1, 0), pick(parts, 10, 79, 0))
        val allEmpty = listOf(w(), w())
        assertArrayEquals(intArrayOf(-1, -1), pick(allEmpty, 10, 0))
    }

    @Test
    fun stepsOnPartsAlreadyOutOrNoPartChangeNothingButAreUsedUp() {
        val parts = listOf(w(50), w(50, 20))
        // 110 wide, room 80: step 0 -> out (50); fits.
        assertArrayEquals(intArrayOf(-1, 0), pick(parts, 10, 80, 0, 1))
        // room 40: step on 0 (out), again on 0 (nothing), -1 and 7 (nothing), then 1 -> 20
        assertArrayEquals(intArrayOf(-1, 1), pick(parts, 10, 40, 0, 0, -1, 7, 1))
        // the junk uses the list up before part 1 gets its turn
        assertArrayEquals(intArrayOf(-1, 0), pick(parts, 10, 40, 0, 0, 9))
        // an empty part named in giveWay changes nothing
        assertArrayEquals(intArrayOf(-1, 0), pick(listOf(w(), w(90)), 10, 50, 0))
    }

    @Test
    fun giveWayUsedUpWithRowStillTooWide() {
        assertArrayEquals(intArrayOf(1, 0, 0), pick(three, 10, 10, 0))
        assertArrayEquals(intArrayOf(0, 0, 0), pick(three, 10, 10))
        // a part never comes back, even after leaving makes room
        assertArrayEquals(intArrayOf(-1, -1, -1), pick(three, 10, 0, 0, 0, 0, 1, 1, 2))
    }

    @Test
    fun oneAndNoParts() {
        assertArrayEquals(intArrayOf(0), pick(listOf(w(70, 40)), 100, 70, 0))
        assertArrayEquals(intArrayOf(1), pick(listOf(w(70, 40)), 100, 69, 0))
        assertArrayEquals(intArrayOf(), pick(emptyList(), 10, 0, 0, 1))
    }

    @Test
    fun hugeWidthsDoNotOverflow() {
        val parts = listOf(w(Int.MAX_VALUE, 10), w(Int.MAX_VALUE))
        assertArrayEquals(intArrayOf(1, -1), pick(parts, 5, Int.MAX_VALUE - 1, 0, 1))
        assertArrayEquals(intArrayOf(0, -1), pick(listOf(w(Int.MAX_VALUE), w(1)), 0, Int.MAX_VALUE, 1))
    }
}
