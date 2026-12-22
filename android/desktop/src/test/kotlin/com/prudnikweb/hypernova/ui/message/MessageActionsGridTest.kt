package com.prudnikweb.hypernova.ui.message

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs

class MessageActionsGridTest {
    @get:Rule
    val rule = createComposeRule()

    private val baseLook = MessageLook(
        ink = Color(0xFF111111), muted = Color(0xFF555555), faint = Color(0xFF999999),
        caution = Color(0xFFCC2200), rule = Color(0xFFDDDDDD), pressed = Color(0xFFEEEEEE),
        title = TextStyle(fontSize = 16.sp), body = TextStyle(fontSize = 14.sp), small = TextStyle(fontSize = 12.sp),
    )

    private fun act(id: String, label: String = id.replaceFirstChar { it.uppercase() }) =
        MessageAction(id, label, icon = { tint -> Box(Modifier.size(20.dp)) })

    private fun acts(n: Int) = (1..n).map { act("a$it", "Act $it") }

    private var actions by mutableStateOf(listOf<MessageAction>())
    private var width by mutableStateOf(360.dp)
    private var look by mutableStateOf(baseLook)

    private fun show(list: List<MessageAction>, w: Dp = 360.dp, l: MessageLook = baseLook) {
        actions = list; width = w; look = l
        rule.setContent {
            Box(Modifier.width(width)) {
                MessageActionsBody("Ada", "now", "A preview", actions, look, onAction = {})
            }
        }
    }

    private fun px(dp: Dp) = with(rule.density) { dp.toPx() }
    private fun bounds(tag: String): Rect = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
    private fun box(id: String) = bounds(MessageActionsTags.action(id))
    private fun near(expected: Float, actual: Float, what: String = "") =
        assertTrue("$what expected $expected, was $actual", abs(expected - actual) <= 0.5f)

    @Test
    fun oneToFourActionsShareOneRowInEqualWidthsWithNoGap() {
        show(acts(1))
        for (n in 1..4) {
            actions = acts(n)
            rule.waitForIdle()
            val grid = bounds(MessageActionsTags.Actions)
            val w = px(360.dp).toInt() / n
            val boxes = (1..n).map { box("a$it") }
            boxes.forEachIndexed { i, b ->
                near(grid.left + i * w, b.left, "n=$n left of $i")
                near(w.toFloat(), b.width, "n=$n width of $i")
                near(boxes[0].top, b.top, "n=$n top of $i")
            }
            for (i in 0 until n - 1) near(boxes[i].right, boxes[i + 1].left, "adjacent")
        }
    }

    @Test
    fun fiveAndSixWrapWithTheSecondRowAtTheStart() {
        show(acts(5))
        for (n in 5..6) {
            actions = acts(n)
            rule.waitForIdle()
            val w = px(360.dp).toInt() / 4
            val first = (1..4).map { box("a$it") }
            val second = (5..n).map { box("a$it") }
            second.forEachIndexed { i, b ->
                near(first[i].left, b.left, "second row column $i")
                near(w.toFloat(), b.width)
                near(first[0].bottom, b.top, "second row right under the first")
            }
            val grid = bounds(MessageActionsTags.Actions)
            near(second[0].bottom, grid.bottom, "grid as tall as its rows")
        }
    }

    @Test
    fun shortAndLongLabelsGetEqualWidths() {
        show(listOf(act("x", "Go"), act("y", "Copy the whole message"), act("z", "Pin")))
        val ws = listOf("x", "y", "z").map { box(it).width }
        ws.forEach { near(ws[0], it) }
        near((px(360.dp).toInt() / 3).toFloat(), ws[0])
    }

    private fun checkGap(n: Int, w: Dp) {
        val g = px(8.dp).toInt()
        val total = px(w).toInt()
        val boxW = (total - g * 3) / 4
        val boxes = (1..n).map { box("a$it") }
        val grid = bounds(MessageActionsTags.Actions)
        boxes.forEachIndexed { i, b ->
            near(boxW.toFloat(), b.width, "n=$n w=$w width")
            near(grid.left + (i % 4) * (boxW + g), b.left, "n=$n w=$w left of $i")
        }
        for (i in 0 until minOf(n, 4) - 1) near(g.toFloat(), boxes[i + 1].left - boxes[i].right, "gap in row")
        near(0f, boxes[0].left - grid.left, "row reaches the start")
        val leftover = grid.right - boxes[3].right
        assertTrue("row reaches the end (leftover $leftover)", leftover >= -0.5f && leftover < 4f)
        if (n > 4) near(g.toFloat(), boxes[4].top - boxes[0].bottom, "gap between rows")
        near(boxes.last().bottom, grid.bottom)
    }

    @Test
    fun gapSeparatesBoxesAndRowsAtTwoWidths() {
        show(acts(4), 320.dp, baseLook.copy(gap = 8.dp))
        for (w in listOf(320.dp, 403.dp)) for (n in listOf(4, 5)) {
            width = w; actions = acts(n)
            rule.waitForIdle()
            checkGap(n, w)
        }
    }

    @Test
    fun narrowWidthKeepsBoxesAtLeast48WideAndAtTheFloorHeight() {
        show(acts(4), 120.dp)
        (1..4).map { box("a$it") }.forEach {
            assertTrue("width ${it.width}", it.width >= px(48.dp) - 0.5f)
            assertTrue("floor height ${it.height}", it.height >= px(64.dp) - 0.5f && it.height <= px(84.dp) + 0.5f)
        }
        val heights = (1..4).map { box("a$it").height }
        heights.forEach { near(heights[0], it) }
    }

    @Test
    fun ruleTakesTheFullWidthWithEqualRoomAboveAndBelow() {
        show(acts(3))
        val header = bounds(MessageActionsTags.Header)
        val line = bounds(MessageActionsTags.Rule)
        val grid = bounds(MessageActionsTags.Actions)
        near(px(360.dp), line.width, "rule width")
        near(px(1.dp), line.height, "rule thickness")
        val above = line.top - header.bottom
        val below = grid.top - line.bottom
        near(above, below, "room above and below")
        assertTrue(above >= px(10.dp) - 0.5f && above <= px(18.dp) + 0.5f)
        near(px(360.dp), grid.width, "grid width")
    }

    @Test
    fun noActionsMeansNoRuleNoGridAndNoButtons() {
        show(emptyList())
        rule.onNodeWithTag(MessageActionsTags.Rule).assertDoesNotExist()
        rule.onNodeWithTag(MessageActionsTags.Actions).assertDoesNotExist()
        val buttons = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        assertEquals(0, buttons.fetchSemanticsNodes().size)
        rule.onNodeWithTag(MessageActionsTags.Header).assertExists()
    }

    @Test
    fun boxesInARowAreAllAsTallAsTheTallest() {
        val long = "A label long enough to wrap onto several lines in a narrow box"
        show(listOf(act("a1", "Go"), act("a2", long), act("a3", "Pin"), act("a4", "Hi"), act("a5", "Low")), 300.dp,
            baseLook.copy(square = true))
        val row = (1..4).map { box("a$it") }
        row.forEach { near(row[0].height, it.height, "row height") }
        assertTrue("the tall label grew the row", row[0].height > px(84.dp))
        near(row[0].bottom, box("a5").top)
        assertTrue("second row at its own height", box("a5").height < row[0].height)
    }

    @Test
    fun unboundedWidthMakesBoxesAsWideAsTheWidestNeeds() {
        actions = listOf(act("a1", "Go"), act("a2", "Forward to everyone"))
        rule.setContent {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                MessageActionsBody("Ada", null, "", actions, baseLook, onAction = {})
            }
        }
        val a = box("a1"); val b = box("a2")
        near(a.width, b.width)
        assertTrue(a.width >= px(48.dp))
        near(a.right, b.left)
    }
}
