package io.github.ljmerza.nebrio.ui.message

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs

class MessageActionsBoxTest {
    @get:Rule
    val rule = createComposeRule()

    private val page = Color(0xFFFFFFFF)
    private val ink = Color(0xFF102030)
    private val caution = Color(0xFFD02010)
    private val fill = Color(0xFF2060C0)
    private val outline = Color(0xFF00A040)
    private val held = Color(0xFFF0C000)

    private val baseLook = MessageLook(
        ink = ink, muted = Color(0xFF555555), faint = Color(0xFF999999),
        caution = caution, rule = Color(0xFFDDDDDD), pressed = held,
        title = TextStyle(fontSize = 16.sp), body = TextStyle(fontSize = 14.sp), small = TextStyle(fontSize = 12.sp),
    )

    private val tints = mutableMapOf<String, Color>()

    private fun act(id: String, label: String, caution: Boolean = false) =
        MessageAction(id, label, icon = { tint ->
            tints[id] = tint
            Box(Modifier.size(20.dp).background(tint))
        }, caution = caution)

    private val standard = listOf(act("copy", "Copy"), act("reply", "Reply"), act("delete", "Delete", caution = true))

    private fun show(list: List<MessageAction> = standard, look: MessageLook = baseLook, width: Dp = 360.dp,
                     onAction: (String) -> Unit = {}) {
        rule.setContent {
            Box(Modifier.width(width).background(page)) {
                MessageActionsBody("Ada", "now", "Preview", list, look, onAction)
            }
        }
    }

    private fun image(id: String): PixelMap =
        rule.onNodeWithTag(MessageActionsTags.action(id)).captureToImage().toPixelMap()

    private fun assertColor(expected: Color, actual: Color, what: String) {
        val close = abs(expected.red - actual.red) < 0.02f && abs(expected.green - actual.green) < 0.02f &&
            abs(expected.blue - actual.blue) < 0.02f && abs(expected.alpha - actual.alpha) < 0.02f
        assertTrue("$what: expected $expected, was $actual", close)
    }

    private fun px(dp: Dp) = with(rule.density) { dp.toPx() }.toInt()

    @Test
    fun eachTapReportsItsId() {
        val got = mutableListOf<String>()
        show(onAction = { got += it })
        for (id in listOf("reply", "copy", "delete")) rule.onNodeWithTag(MessageActionsTags.action(id)).performClick()
        assertEquals(listOf("reply", "copy", "delete"), got)
    }

    @Test
    fun eachBoxIsAButtonWithItsLabelAndAClick() {
        show()
        for (a in standard) {
            val node = rule.onNodeWithTag(MessageActionsTags.action(a.id)).fetchSemanticsNode()
            assertEquals(Role.Button, node.config.getOrNull(SemanticsProperties.Role))
            assertEquals(listOf(a.label), node.config.getOrNull(SemanticsProperties.Text)?.map { it.text })
            assertNotNull(node.config.getOrNull(SemanticsActions.OnClick))
            assertTrue(node.config.isMergingSemanticsOfDescendants)
            assertEquals(1, rule.onAllNodesWithText(a.label).fetchSemanticsNodes().size)
            assertEquals(null, node.config.getOrNull(SemanticsProperties.ContentDescription))
        }
        val buttons = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        assertEquals(3, buttons.fetchSemanticsNodes().size)
    }

    @Test
    fun labelsAreNotUpperCased() {
        show(listOf(act("m", "mark unread"), act("q", "quote")))
        rule.onNodeWithText("mark unread").assertExists()
        rule.onNodeWithText("quote").assertExists()
        assertEquals(0, rule.onAllNodesWithText("MARK UNREAD").fetchSemanticsNodes().size)
        val layout = layoutOf("mark unread")
        assertFalse(layout.layoutInput.text.text.any { it.isUpperCase() })
        assertEquals(ink, layout.layoutInput.style.color)
    }

    @Test
    fun tintReachesTheIconAndLabel() {
        show()
        assertEquals(ink, tints["copy"])
        assertEquals(ink, tints["reply"])
        assertEquals(caution, tints["delete"])
        assertEquals(caution, layoutOf("Delete").layoutInput.style.color)
        assertEquals(ink, layoutOf("Copy").layoutInput.style.color)
        // The icon's square is drawn in the tint: find it in the captured box.
        for ((id, c) in listOf("copy" to ink, "delete" to caution)) {
            val img = image(id)
            var found = false
            for (y in 0 until img.height) for (x in 0 until img.width) {
                val p = img[x, y]
                if (abs(p.red - c.red) < 0.01f && abs(p.green - c.green) < 0.01f && abs(p.blue - c.blue) < 0.01f) found = true
            }
            assertTrue("icon of $id drawn in its tint", found)
        }
    }

    private fun layoutOf(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val node = rule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }

    @Test
    fun noFillAndNoOutlineAtRestByDefault() {
        show()
        val img = image("copy")
        val h = img.height; val w = img.width
        for ((x, y) in listOf(0 to 0, 0 to h / 2, w / 2 to 0, w - 1 to h - 1, 3 to h / 2, w / 2 to 3, w / 2 to h - 1)) {
            assertColor(page, img[x, y], "at rest ($x,$y)")
        }
    }

    @Test
    fun boxFillAndLineAreDrawnAtRest() {
        show(look = baseLook.copy(box = fill, line = outline))
        val img = image("copy")
        val h = img.height; val w = img.width
        assertColor(outline, img[0, h / 2], "outline at the start edge")
        assertColor(outline, img[w / 2, 0], "outline at the top edge")
        assertColor(outline, img[w - 1, h / 2], "outline at the end edge")
        assertColor(fill, img[px(3.dp), h / 2], "fill inside")
        assertColor(fill, img[w / 2, px(3.dp)], "fill inside at the top")
    }

    @Test
    fun pressedReplacesTheFillWhileHeldAndGoesWhenReleased() {
        show(look = baseLook.copy(box = fill, line = outline))
        val node = rule.onNodeWithTag(MessageActionsTags.action("reply"))
        node.performTouchInput { down(center) }
        rule.waitForIdle()
        var img = image("reply")
        assertColor(held, img[px(3.dp), img.height / 2], "pressed fill")
        assertColor(outline, img[0, img.height / 2], "outline stays while held")
        node.performTouchInput { up() }
        rule.waitForIdle()
        img = image("reply")
        assertColor(fill, img[px(3.dp), img.height / 2], "fill back after release")
    }

    @Test
    fun pressedFillWithoutBoxGoesBackToNothing() {
        show()
        val node = rule.onNodeWithTag(MessageActionsTags.action("copy"))
        node.performTouchInput { down(center) }
        rule.waitForIdle()
        assertColor(held, image("copy").let { it[px(3.dp), it.height / 2] }, "pressed")
        node.performTouchInput { up() }
        rule.waitForIdle()
        assertColor(page, image("copy").let { it[px(3.dp), it.height / 2] }, "released")
    }

    @Test
    fun squareCornersWithSquareAndRoundedOnesWithout() {
        show(look = baseLook.copy(box = fill, square = true))
        var img = image("copy")
        assertColor(fill, img[0, 0], "square corner")
        assertColor(fill, img[img.width - 1, img.height - 1], "square corner")
        img = image("reply")
        assertColor(fill, img[img.width - 1, 0], "square corner")
    }

    @Test
    fun roundedCornersShowWhatIsBehind() {
        show(look = baseLook.copy(box = fill, line = outline))
        for (id in listOf("copy", "delete")) {
            val img = image(id)
            val w = img.width; val h = img.height
            for ((x, y) in listOf(0 to 0, w - 1 to 0, 0 to h - 1, w - 1 to h - 1)) assertColor(page, img[x, y], "corner ($x,$y)")
        }
    }

    @Test
    fun longLabelHeldToTwoLinesWithoutSquare() {
        val long = "Send this whole message again to every agent that is listening right now"
        show(listOf(act("a", "Go"), act("b", long), act("c", "Pin"), act("d", "Hi")), width = 300.dp)
        val layout = layoutOf(long)
        assertEquals(2, layout.lineCount)
        assertTrue(layout.hasVisualOverflow)
        assertEquals(androidx.compose.ui.text.style.TextAlign.Center, layout.layoutInput.style.textAlign)
        val hs = listOf("a", "b", "c", "d").map { rule.onNodeWithTag(MessageActionsTags.action(it)).fetchSemanticsNode().size.height }
        hs.forEach { assertEquals(hs[0], it) }
    }

    @Test
    fun longLabelGrowsPastTwoLinesWithSquare() {
        val long = "Send this whole message again to every agent that is listening right now"
        show(listOf(act("a", "Go"), act("b", long), act("c", "Pin"), act("d", "Hi")),
            look = baseLook.copy(square = true), width = 300.dp)
        val layout = layoutOf(long)
        assertTrue("more than two lines: ${layout.lineCount}", layout.lineCount > 2)
        assertFalse(layout.hasVisualOverflow)
        val hs = listOf("a", "b", "c", "d").map { rule.onNodeWithTag(MessageActionsTags.action(it)).fetchSemanticsNode().size.height }
        hs.forEach { assertEquals(hs[0], it) }
        val labelBounds = rule.onNodeWithText(long, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val boxBounds = rule.onNodeWithTag(MessageActionsTags.action("b")).fetchSemanticsNode().boundsInRoot
        assertTrue("the label fits inside its box", labelBounds.bottom <= boxBounds.bottom && labelBounds.top >= boxBounds.top)
    }
}
