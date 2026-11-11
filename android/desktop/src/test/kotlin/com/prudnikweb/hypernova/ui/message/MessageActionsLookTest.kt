package com.prudnikweb.hypernova.ui.message

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Rule
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Change 1: `box`, `line`, `square` and `gap` on [MessageLook]. */
class MessageActionsLookTest {
    @get:Rule
    val rule = createComposeRule()

    private val host = Color.White
    private val boxColour = Color(0xFF2040A0)
    private val lineColour = Color(0xFF20A040)
    private val pressedColour = Color(0xFFA02040)

    private val base = MessageLook(
        ink = Color(0xFF111111), muted = Color(0xFF666666), faint = Color(0xFF999999),
        caution = Color(0xFFD02020), rule = Color(0xFFDDDDDD), pressed = pressedColour,
        title = TextStyle(fontSize = 16.sp), body = TextStyle(fontSize = 14.sp), small = TextStyle(fontSize = 12.sp),
    )

    private fun action(id: String, label: String = id) =
        MessageAction(id, label, icon = { tint: Color -> Box(Modifier.size(24.dp).background(tint)) })

    private val long = "A very long action label that needs many more than two lines to show in full"

    private fun show(actions: List<MessageAction>, look: MessageLook, width: Dp = 400.dp) {
        rule.setContent {
            Box(Modifier.width(width).background(host)) {
                MessageActionsBody("anna", null, "", actions, look, onAction = {})
            }
        }
    }

    private fun bounds(id: String): Rect = rule.onNodeWithTag(MessageActionsTags.action(id)).getBoundsInRoot().let {
        Rect(it.left.value, it.top.value, it.right.value, it.bottom.value)
    }

    private fun pixels(id: String) = rule.onNodeWithTag(MessageActionsTags.action(id)).captureToImage().toPixelMap()

    private fun assertClose(expected: Float, actual: Float, msg: String = "") =
        assertTrue(abs(expected - actual) < 0.6f, "$msg expected $expected but was $actual")

    private fun assertColour(expected: Color, actual: Color, msg: String) {
        val close = abs(expected.red - actual.red) < 0.02f && abs(expected.green - actual.green) < 0.02f &&
            abs(expected.blue - actual.blue) < 0.02f
        assertTrue(close, "$msg expected $expected but was $actual")
    }

    @Test
    fun boxAndLineShowAtRest() {
        show(listOf(action("reply"), action("copy")), base.copy(box = boxColour, line = lineColour))
        val p = pixels("reply")
        val midY = p.height / 2
        // Outline along the left edge (mid-height, clear of any corner rounding) and the top edge.
        assertColour(lineColour, p[0, midY], "outline left")
        assertColour(lineColour, p[p.width / 2, 0], "outline top")
        assertColour(lineColour, p[p.width - 1, midY], "outline right")
        // Fill just inside the outline, away from the icon and label.
        assertColour(boxColour, p[3, midY], "fill")
        assertColour(boxColour, p[p.width / 2, 3], "fill top")
    }

    @Test
    fun pressedReplacesBoxWhileHeld() {
        show(listOf(action("reply")), base.copy(box = boxColour))
        rule.onNodeWithTag(MessageActionsTags.action("reply")).performTouchInput { down(center) }
        rule.waitForIdle()
        val p = pixels("reply")
        assertColour(pressedColour, p[3, p.height / 2], "pressed fill")
        rule.onNodeWithTag(MessageActionsTags.action("reply")).performTouchInput { up() }
        rule.waitForIdle()
        val q = pixels("reply")
        assertColour(boxColour, q[3, q.height / 2], "back to box")
    }

    @Test
    fun squareHasNoRoundedCorners() {
        show(listOf(action("reply")), base.copy(box = boxColour, square = true))
        val p = pixels("reply")
        listOf(0 to 0, p.width - 1 to 0, 0 to p.height - 1, p.width - 1 to p.height - 1).forEach { (x, y) ->
            assertColour(boxColour, p[x, y], "corner ($x,$y)")
        }
        // Outline corners are square too.
        show(listOf(action("reply")), base.copy(line = lineColour, square = true))
        val q = pixels("reply")
        listOf(0 to 0, q.width - 1 to 0, 0 to q.height - 1, q.width - 1 to q.height - 1).forEach { (x, y) ->
            assertColour(lineColour, q[x, y], "outline corner ($x,$y)")
        }
    }

    @Test
    fun roundedByDefaultForContrast() {
        // Without `square` the corner pixel is outside the rounded fill.
        show(listOf(action("reply")), base.copy(box = boxColour))
        val p = pixels("reply")
        assertColour(host, p[0, 0], "rounded corner")
        assertColour(boxColour, p[3, p.height / 2], "fill")
    }

    @Test
    fun squareLetsLongLabelsWrapAndKeepsRowHeightsEqual() {
        val row = listOf(action("a", "Ok"), action("b", long), action("c", "Mid"), action("d", "Copy"))
        show(row, base)
        val clamped = bounds("b").height
        show(row, base.copy(square = true))
        val b = row.map { bounds(it.id) }
        // 12sp text: two lines plus icon and padding fit well under this; the full label needs more.
        assertTrue(b[1].height > clamped + 10f, "long label grows past 2 lines: ${b[1].height} vs $clamped")
        b.forEach { assertClose(b[0].height, it.height, "row height") }
        b.forEach { assertClose(b[0].top, it.top, "row top") }
    }

    @Test
    fun gapWithFourActionsAt320() {
        val four = listOf(action("a"), action("b"), action("c"), action("d"))
        show(four, base.copy(gap = 8.dp), width = 320.dp)
        val b = four.map { bounds(it.id) }
        b.forEach { assertClose((320f - 3 * 8f) / 4f, it.width, "width") }
        b.zipWithNext().forEach { (l, r) -> assertClose(8f, r.left - l.right, "gap") }
        assertClose(0f, b[0].left)
        assertClose(320f, b[3].right)
    }

    @Test
    fun gapWithFiveActionsAt320() {
        val five = listOf(action("a"), action("b"), action("c"), action("d"), action("e"))
        show(five, base.copy(gap = 8.dp), width = 320.dp)
        val b = five.map { bounds(it.id) }
        b.forEach { assertClose(74f, it.width, "width") }
        b.take(4).zipWithNext().forEach { (l, r) -> assertClose(8f, r.left - l.right, "gap") }
        assertClose(8f, b[4].top - b[0].bottom, "row gap")
        assertClose(0f, b[4].left, "last row at start")
    }

    @Test
    fun noneGivenKeepsTodaysLook() {
        val explicit = base.copy(box = null, line = null, square = false, gap = 0.dp)
        assertEquals(base, explicit)
        val row = listOf(action("a", long), action("b"), action("c"), action("d"), action("e"))
        show(row, base)
        val b = row.map { bounds(it.id) }
        b.forEach { assertClose(100f, it.width, "width") }
        b.take(4).zipWithNext().forEach { (l, r) -> assertClose(l.right, r.left, "adjacent") }
        assertClose(b[0].bottom, b[4].top, "rows touch")
        // No fill and no outline at rest.
        val p = pixels("b")
        listOf(0 to 0, 0 to p.height / 2, 3 to p.height / 2, p.width / 2 to 0, p.width - 1 to p.height - 1)
            .forEach { (x, y) -> assertColour(host, p[x, y], "rest ($x,$y)") }
        // Long labels still stop at 2 lines: at 12sp a 2-line label keeps the box near the 76dp floor.
        assertTrue(b[0].height < 100f, "label clamped, height ${b[0].height}")
    }
}
