package com.prudnikweb.hypernova.ui.message

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Rule
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MessageActionsBodyTest {
    @get:Rule
    val rule = createComposeRule()

    private val look = MessageLook(
        ink = Color(0xFF111111), muted = Color(0xFF666666), faint = Color(0xFF999999),
        caution = Color(0xFFD02020), rule = Color(0xFFDDDDDD), pressed = Color(0xFFEEEEEE),
        title = TextStyle(fontSize = 16.sp), body = TextStyle(fontSize = 14.sp), small = TextStyle(fontSize = 12.sp),
    )

    private val tints = mutableMapOf<String, Color>()

    private fun action(id: String, label: String = id.replaceFirstChar { it.uppercase() }, caution: Boolean = false) =
        MessageAction(id, label, icon = { tint: Color -> TestIcon(id, tint) }, caution = caution)

    @Composable
    private fun TestIcon(id: String, tint: Color) {
        tints[id] = tint
        Box(Modifier.size(24.dp).background(tint))
    }

    private val clicks = mutableListOf<String>()

    private fun show(
        actions: List<MessageAction>,
        author: String = "anna lee",
        time: String? = "12:04",
        preview: String = "See you at the station",
        width: Dp = 400.dp,
    ) {
        rule.setContent {
            Box(Modifier.width(width)) {
                MessageActionsBody(author, time, preview, actions, look, onAction = { clicks += it })
            }
        }
    }

    private fun bounds(id: String): Rect = rule.onNodeWithTag(MessageActionsTags.action(id)).getBoundsInRoot().let {
        Rect(it.left.value, it.top.value, it.right.value, it.bottom.value)
    }

    private fun assertClose(expected: Float, actual: Float, msg: String = "") =
        assertTrue(abs(expected - actual) < 0.6f, "$msg expected $expected but was $actual")

    private val headerText: List<String>
        get() = rule.onNodeWithTag(MessageActionsTags.Header).fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private val four = listOf(action("reply"), action("copy"), action("forward"), action("delete", caution = true))

    @Test
    fun headerWithTimeAndPreview() {
        show(four)
        assertEquals(listOf("anna lee", "12:04", "See you at the station"), headerText)
    }

    @Test
    fun headerWithoutTime() {
        show(four, time = null)
        assertEquals(listOf("anna lee", "See you at the station"), headerText)
    }

    @Test
    fun headerWithoutPreview() {
        show(four, preview = "   ")
        assertEquals(listOf("anna lee", "12:04"), headerText)
    }

    @Test
    fun headerAuthorOnly() {
        show(four, time = null, preview = "")
        assertEquals(listOf("anna lee"), headerText)
    }

    @Test
    fun authorIsNeverUpperCased() {
        show(four, author = "maría de la cruz")
        rule.onNodeWithText("maría de la cruz").assertExists()
        rule.onAllNodesWithText("MARÍA DE LA CRUZ").assertCountEquals(0)
        assertEquals("maría de la cruz", headerText.first())
    }

    @Test
    fun actionLabelsAreNotUpperCased() {
        show(listOf(action("pin", label = "pin to top")))
        rule.onNodeWithText("pin to top").assertExists()
        rule.onAllNodesWithText("PIN TO TOP").assertCountEquals(0)
    }

    @Test
    fun eachActionTapReportsItsId() {
        val six = four + action("pin") + action("report", caution = true)
        show(six)
        six.forEach { rule.onNodeWithTag(MessageActionsTags.action(it.id)).performClick() }
        rule.waitForIdle()
        assertEquals(six.map { it.id }, clicks)
    }

    @Test
    fun equalWidthsWithShortAndLongLabels() {
        show(listOf(
            action("a", label = "Ok"),
            action("b", label = "A considerably longer label that wraps over lines"),
            action("c", label = "Mid label"),
        ))
        val widths = listOf("a", "b", "c").map { bounds(it).width }
        widths.forEach { assertClose(widths[0], it, "width") }
        assertClose(133f, widths[0])
        val heights = listOf("a", "b", "c").map { bounds(it).height }
        heights.forEach { assertClose(heights[0], it, "height") }
    }

    @Test
    fun oneToFourActionsShareOneRow() {
        for (n in 1..4) {
            val list = four.take(n)
            tints.clear()
            rule.setContent {
                Box(Modifier.width(400.dp)) {
                    MessageActionsBody("a", null, "", list, look, onAction = {})
                }
            }
            val b = list.map { bounds(it.id) }
            b.forEach {
                assertClose((400 / n).toFloat(), it.width, "n=$n width")
                assertClose(b[0].top, it.top, "n=$n top")
            }
            b.zipWithNext().forEach { (l, r) -> assertClose(l.right, r.left, "n=$n adjacency") }
            assertClose(0f, b[0].left)
            assertTrue(400f - b.last().right < n)
        }
    }

    @Test
    fun fiveActionsWrapLeftAligned() {
        val five = four + action("pin")
        show(five)
        val b = five.map { bounds(it.id) }
        b.forEach { assertClose(100f, it.width, "width") }
        b.take(4).forEach { assertClose(b[0].top, it.top) }
        assertTrue(b[4].top >= b[0].bottom - 0.6f, "fifth wraps below first row")
        assertClose(0f, b[4].left, "left aligned")
    }

    @Test
    fun sixActionsWrapKeepingFirstRowWidths() {
        val six = four + action("pin") + action("report", caution = true)
        show(six)
        val b = six.map { bounds(it.id) }
        b.forEach { assertClose(100f, it.width, "width") }
        assertClose(b[4].top, b[5].top)
        assertClose(0f, b[4].left)
        assertClose(b[0].left, b[4].left)
        assertClose(b[1].left, b[5].left)
        assertTrue(b[4].top >= b[0].bottom - 0.6f)
    }

    @Test
    fun cautionColoursIconTint() {
        show(four)
        rule.waitForIdle()
        assertEquals(look.ink, tints["reply"])
        assertEquals(look.ink, tints["copy"])
        assertEquals(look.ink, tints["forward"])
        assertEquals(look.caution, tints["delete"])
    }

    @Test
    fun emptyActionsOmitRuleAndRow() {
        show(emptyList())
        rule.onNodeWithTag(MessageActionsTags.Header).assertExists()
        rule.onAllNodesWithTag(MessageActionsTags.Rule, useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithTag(MessageActionsTags.Actions, useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).assertCountEquals(0)
    }

    @Test
    fun ruleIsFullWidthWithSpacing() {
        show(four)
        val header = rule.onNodeWithTag(MessageActionsTags.Header).getBoundsInRoot()
        val line = rule.onNodeWithTag(MessageActionsTags.Rule, useUnmergedTree = true).getBoundsInRoot()
        val first = bounds("reply")
        assertClose(400f, (line.right - line.left).value)
        assertClose(14f, (line.top - header.bottom).value, "above")
        assertClose(14f, first.top - line.bottom.value, "below")
    }

    @Test
    fun touchTargetsAreLargeEnough() {
        // Even squeezed into a narrow host, every target stays at least 48dp each way.
        show(four + action("pin"), width = 200.dp)
        (four + action("pin")).forEach {
            val b = bounds(it.id)
            assertTrue(b.width >= 48f - 0.6f, "${it.id} width ${b.width}")
            assertTrue(b.height >= 76f - 0.6f, "${it.id} height ${b.height}")
        }
    }

    @Test
    fun actionSemantics() {
        show(four)
        four.forEach {
            rule.onNodeWithTag(MessageActionsTags.action(it.id))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Text.let { k -> k }, listOf(androidx.compose.ui.text.AnnotatedString(it.label))))
                .assertHasClickAction()
        }
        rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).assertCountEquals(4)
        // Each label belongs to exactly one merged element.
        rule.onAllNodesWithText("Reply").assertCountEquals(1)
    }

    @Test
    fun headerIsOneElement() {
        show(four)
        rule.onAllNodesWithText("anna lee").assertCountEquals(1)
        rule.onAllNodesWithText("See you at the station").assertCountEquals(1)
        val n = rule.onNodeWithText("12:04").fetchSemanticsNode()
        assertEquals(rule.onNodeWithTag(MessageActionsTags.Header).fetchSemanticsNode().id, n.id)
    }
}
