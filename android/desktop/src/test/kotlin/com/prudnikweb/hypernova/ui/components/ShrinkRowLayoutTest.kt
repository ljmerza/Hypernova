package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ShrinkRowLayoutTest {
    @get:Rule
    val rule = createComposeRule()

    /** A variant: a box of a fixed size in px (the density is 1), tagged. */
    private fun box(tag: String, w: Int, h: Int): @Composable () -> Unit =
        { Box(Modifier.size(w.dp, h.dp).testTag(tag)) }

    // Part 0: a0 100×20, a1 40×20. Part 1: b0 60×30, b1 30×10. Part 2: c0 50×40.
    private val parts = listOf(
        shrinkVariants(box("a0", 100, 20), box("a1", 40, 20)),
        shrinkVariants(box("b0", 60, 30), box("b1", 30, 10)),
        shrinkVariants(box("c0", 50, 40)),
    )

    private val allTags = listOf("a0", "a1", "b0", "b1", "c0")

    private fun show(
        width: Int?,
        giveWay: IntArray = intArrayOf(0, 1, 0),
        end: Boolean = false,
        rtl: Boolean = false,
        rowParts: List<List<@Composable () -> Unit>> = parts,
        rowModifier: Modifier = Modifier,
    ) {
        rule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f),
                LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
            ) {
                // Unbounded: the row is given no width limit inside a parent wide enough to see it whole.
                val outer = if (width == null) Modifier.width(400.dp) else Modifier.width(width.dp)
                Box(outer) {
                    val m = if (width == null) Modifier.wrapContentWidth(Alignment.Start, unbounded = true) else Modifier
                    ShrinkRow(rowParts, giveWay, m.then(rowModifier).testTag("row"), gap = 10.dp, end = end)
                }
            }
        }
        rule.waitForIdle()
    }

    private fun bounds(tag: String): Rect = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    /** Left edge of [tag] relative to the row's left edge. */
    private fun x(tag: String) = (bounds(tag).left - bounds("row").left).toInt()
    private fun y(tag: String) = (bounds(tag).top - bounds("row").top).toInt()

    private fun assertShown(vararg tags: String) {
        for (t in allTags) {
            if (t in tags) rule.onNodeWithTag(t).assertIsDisplayed()
            else rule.onNodeWithTag(t).assertExists().assertIsNotDisplayed()
        }
    }

    private fun assertRowSize(w: Int, h: Int) {
        val r = bounds("row")
        assertEquals("row width", w, r.width.toInt())
        assertEquals("row height", h, r.height.toInt())
    }

    @Test
    fun wideShowsEveryFirstVariant() {
        show(300)
        assertShown("a0", "b0", "c0")
        assertEquals(0, x("a0"))
        assertEquals(110, x("b0"))
        assertEquals(180, x("c0"))
        assertRowSize(230, 40)
    }

    @Test
    fun exactlyWideEnough() {
        show(230)
        assertShown("a0", "b0", "c0")
        assertRowSize(230, 40)
    }

    @Test
    fun narrowerShowsAShorterVariant() {
        show(229)
        assertShown("a1", "b0", "c0")
        assertEquals(0, x("a1"))
        assertEquals(50, x("b0"))
        assertEquals(120, x("c0"))
        assertRowSize(170, 40)
    }

    @Test
    fun narrowerStillStepsTheNextPart() {
        show(150)
        assertShown("a1", "b1", "c0")
        assertEquals(50, x("b1"))
        assertEquals(90, x("c0"))
        assertRowSize(140, 40)
    }

    @Test
    fun narrowestDropsAPartWhole() {
        show(130)
        assertShown("b1", "c0")
        // The gone part leaves no gap: b1 starts the row.
        assertEquals(0, x("b1"))
        assertEquals(40, x("c0"))
        assertRowSize(90, 40)
    }

    @Test
    fun gapBetweenPlacedParts() {
        show(300)
        assertEquals(10, (bounds("b0").left - bounds("a0").right).toInt())
        assertEquals(10, (bounds("c0").left - bounds("b0").right).toInt())
    }

    @Test
    fun centredOnTheRowsHeight() {
        show(300)
        assertEquals(10, y("a0"))
        assertEquals(5, y("b0"))
        assertEquals(0, y("c0"))
    }

    @Test
    fun heightFromTheTallestChosenOnly() {
        // Without c0: parts a and b only; b1 (10 tall) shown, a1 (20 tall): the row is 20 tall.
        show(100, rowParts = parts.take(2))
        rule.onNodeWithTag("a1").assertIsDisplayed()
        rule.onNodeWithTag("b1").assertIsDisplayed()
        rule.onNodeWithTag("a0").assertIsNotDisplayed()
        rule.onNodeWithTag("b0").assertIsNotDisplayed()
        assertRowSize(80, 20)
        assertEquals(0, y("a1"))
        assertEquals(5, y("b1"))
    }

    @Test
    fun centredInATallerRow() {
        show(300, rowModifier = Modifier.height(60.dp))
        assertRowSize(230, 60)
        assertEquals(20, y("a0"))
        assertEquals(15, y("b0"))
        assertEquals(10, y("c0"))
    }

    @Test
    fun endSitsAgainstTheEndEdge() {
        show(300, end = true)
        assertRowSize(300, 40)
        assertEquals(70, x("a0"))
        assertEquals(180, x("b0"))
        assertEquals(250, x("c0"))
    }

    @Test
    fun endStillTooWideStartsAtTheStart() {
        show(150, giveWay = intArrayOf(), end = true)
        assertRowSize(150, 40)
        assertEquals(0, x("a0"))
        assertEquals(110, x("b0"))
    }

    @Test
    fun rightToLeftMirrors() {
        show(300, rtl = true)
        assertRowSize(230, 40)
        // The row sits at the start (right) of its 300-wide parent.
        assertEquals(70, bounds("row").left.toInt())
        assertEquals(130, x("a0"))
        assertEquals(60, x("b0"))
        assertEquals(0, x("c0"))
    }

    @Test
    fun rightToLeftMirrorsWithEnd() {
        show(300, rtl = true, end = true)
        assertRowSize(300, 40)
        assertEquals(130, x("a0"))
        assertEquals(60, x("b0"))
        assertEquals(0, x("c0"))
    }

    @Test
    fun rightToLeftWithEndStillTooWideKeepsTheStartInView() {
        show(150, giveWay = intArrayOf(), end = true, rtl = true)
        assertRowSize(150, 40)
        assertEquals(50, x("a0"))
        assertEquals(150, bounds("a0").right.toInt() - bounds("row").left.toInt())
    }

    @Test
    fun rightToLeftNarrowerGivesWayTheSame() {
        show(130, rtl = true)
        assertShown("b1", "c0")
        assertRowSize(90, 40)
        assertEquals(60, x("b1"))
        assertEquals(0, x("c0"))
    }

    @Test
    fun unboundedWidthGivesWayToNothing() {
        show(null, giveWay = intArrayOf(0, 1, 2, 0, 1, 2), end = true)
        assertShown("a0", "b0", "c0")
        assertRowSize(230, 40)
        assertEquals(0, x("a0"))
        assertEquals(180, x("c0"))
    }

    @Test
    fun emptyPartsTakeNoRoomAndNoGap() {
        show(300, rowParts = listOf(EmptyParts, parts[0], EmptyParts, parts[2], EmptyParts))
        rule.onNodeWithTag("a0").assertIsDisplayed()
        rule.onNodeWithTag("c0").assertIsDisplayed()
        assertEquals(0, x("a0"))
        assertEquals(110, x("c0"))
        assertRowSize(160, 40)
    }

    @Test
    fun aVariantEmittingSeveralNodesIsOneChild() {
        val two: @Composable () -> Unit = {
            Box(Modifier.size(20.dp, 10.dp).testTag("t1"))
            Box(Modifier.size(30.dp, 10.dp).testTag("t2"))
        }
        show(300, rowParts = listOf(shrinkVariants(two), parts[2]))
        assertEquals(0, x("t1"))
        assertEquals(0, x("t2"))
        assertEquals(40, x("c0"))
        assertRowSize(90, 40)
    }

    @Test
    fun changesWithTheRoom() {
        var w by mutableStateOf(300)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Box(Modifier.width(w.dp)) { ShrinkRow(parts, intArrayOf(0, 1, 0), Modifier.testTag("row"), gap = 10.dp) }
            }
        }
        rule.waitForIdle()
        assertShown("a0", "b0", "c0")
        w = 130
        rule.waitForIdle()
        assertShown("b1", "c0")
        w = 300
        rule.waitForIdle()
        assertShown("a0", "b0", "c0")
    }
}
