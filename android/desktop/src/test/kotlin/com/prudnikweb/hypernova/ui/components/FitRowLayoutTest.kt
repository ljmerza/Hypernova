package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import kotlin.math.roundToInt

class FitRowLayoutTest {
    @get:Rule
    val rule = createComposeRule()

    /** A figure exactly [w]×[h] pixels, tagged [tag]. */
    @Composable
    private fun Px(tag: String, w: Int, h: Int) {
        val d = LocalDensity.current
        Box(Modifier.testTag(tag).size(with(d) { w.toDp() }, with(d) { h.toDp() }))
    }

    // Part A: 50 or 30 wide; part B: 40; part C: 60 or 20; gap 10. An empty part between B and C.
    // At their widest: 50 + 10 + 40 + 10 + 60 = 170.
    private val parts: List<List<@Composable () -> Unit>> = listOf(
        shrinkVariants({ Px("a0", 50, 20) }, { Px("a1", 30, 20) }),
        shrinkVariants({ Px("b0", 40, 10) }),
        EmptyParts,
        shrinkVariants({ Px("c0", 60, 30) }, { Px("c1", 20, 30) }),
    )
    private val giveWay = intArrayOf(3, 0, 3, 1)

    private var room by mutableIntStateOf(300)

    private fun show(end: Boolean = false, rtl: Boolean = false, unbounded: Boolean = false) {
        rule.setContent {
            val d = LocalDensity.current
            val dir = if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
            CompositionLocalProvider(LocalLayoutDirection provides dir) {
                Box(Modifier.width(with(d) { room.toDp() })) {
                    val m = (if (unbounded) Modifier.wrapContentWidth(Alignment.Start, unbounded = true) else Modifier)
                        .testTag("row")
                    ShrinkRow(parts, giveWay, m, gap = with(d) { 10.toDp() }, end = end)
                }
            }
        }
        rule.waitForIdle()
    }

    private fun left(tag: String): Int {
        val n = rule.onNodeWithTag(tag).fetchSemanticsNode()
        val row = rule.onNodeWithTag("row").fetchSemanticsNode()
        return (n.positionInRoot.x - row.positionInRoot.x).roundToInt()
    }

    private fun top(tag: String): Int {
        val n = rule.onNodeWithTag(tag).fetchSemanticsNode()
        val row = rule.onNodeWithTag("row").fetchSemanticsNode()
        return (n.positionInRoot.y - row.positionInRoot.y).roundToInt()
    }

    private fun rowWidth() = rule.onNodeWithTag("row").fetchSemanticsNode().size.width
    private fun rowHeight() = rule.onNodeWithTag("row").fetchSemanticsNode().size.height

    private fun displayed(vararg tags: String) = tags.forEach { rule.onNodeWithTag(it).assertIsDisplayed() }
    private fun hidden(vararg tags: String) = tags.forEach { rule.onNodeWithTag(it).assertIsNotDisplayed() }

    @Test
    fun wideShowsEveryFirstVariant() {
        room = 300
        show()
        displayed("a0", "b0", "c0")
        hidden("a1", "c1")
        assertEquals(170, rowWidth())
    }

    @Test
    fun narrowerShowsShorterVariantsThenDropsAPart() {
        room = 150 // 170 too wide: C steps to 20 -> 130
        show()
        displayed("a0", "b0", "c1")
        hidden("a1", "c0")
        assertEquals(130, rowWidth())

        room = 110 // 130 too wide: A steps to 30 -> 110
        rule.waitForIdle()
        displayed("a1", "b0", "c1")
        hidden("a0", "c0")
        assertEquals(110, rowWidth())

        room = 90 // 110 too wide: C goes, whole -> 30 + 10 + 40 = 80
        rule.waitForIdle()
        displayed("a1", "b0")
        hidden("a0", "c0", "c1")
        assertEquals(80, rowWidth())
        assertEquals(20, rowHeight())
    }

    @Test
    fun gapBetweenPlacedParts() {
        room = 300
        show()
        assertEquals(0, left("a0"))
        assertEquals(60, left("b0"))
        assertEquals(110, left("c0")) // the empty part adds no gap
    }

    @Test
    fun centredOnTheRowsHeight() {
        room = 300
        show()
        assertEquals(30, rowHeight())
        assertEquals(5, top("a0"))
        assertEquals(10, top("b0"))
        assertEquals(0, top("c0"))
    }

    @Test
    fun endPutsThePartsAgainstTheEndEdge() {
        room = 300
        show(end = true)
        assertEquals(300, rowWidth())
        assertEquals(130, left("a0"))
        assertEquals(190, left("b0"))
        assertEquals(240, left("c0"))
    }

    @Test
    fun rightToLeftMirrors() {
        room = 300
        show(rtl = true)
        assertEquals(170, rowWidth())
        assertEquals(120, left("a0"))
        assertEquals(70, left("b0"))
        assertEquals(0, left("c0"))
    }

    @Test
    fun rightToLeftWithEndSitsAgainstTheLeft() {
        room = 300
        show(end = true, rtl = true)
        assertEquals(300, rowWidth())
        assertEquals(120, left("a0"))
        assertEquals(70, left("b0"))
        assertEquals(0, left("c0"))
    }

    @Test
    fun unboundedWidthGivesWayToNothing() {
        room = 50
        show(unbounded = true)
        // Placed past the 50 px parent, so only their positions say they were all chosen at their widest.
        assertEquals(0, left("a0"))
        assertEquals(60, left("b0"))
        assertEquals(110, left("c0"))
        hidden("a1", "c1")
        assertEquals(170, rowWidth())
    }
}
