package com.prudnikweb.hypernova.ui.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MessageActionsHeaderTest {
    @get:Rule
    val rule = createComposeRule()

    private val look = MessageLook(
        ink = Color(0xFF111111), muted = Color(0xFF555555), faint = Color(0xFF999999),
        caution = Color(0xFFCC2200), rule = Color(0xFFDDDDDD), pressed = Color(0xFFEEEEEE),
        title = TextStyle(fontSize = 16.sp), body = TextStyle(fontSize = 14.sp), small = TextStyle(fontSize = 12.sp),
    )

    private fun show(author: String, time: String?, preview: String, width: Dp = 360.dp) {
        rule.setContent {
            Box(Modifier.width(width)) {
                MessageActionsBody(author, time, preview, emptyList(), look, onAction = {})
            }
        }
    }

    private fun headerWords(): List<String> =
        rule.onNodeWithTag(MessageActionsTags.Header).fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private fun layoutOf(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val node = rule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        node.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }

    private fun SemanticsNodeInteraction.bounds() = getBoundsInRoot()

    @Test
    fun headerWithTimeAndPreviewHoldsAllThree() {
        show("Ada Builder", "10:42", "Ran the tests and they pass.")
        assertEquals(listOf("Ada Builder", "10:42", "Ran the tests and they pass."), headerWords())
    }

    @Test
    fun headerWithoutTimeOrPreviewHoldsOnlyTheAuthor() {
        show("Ada Builder", null, "")
        assertEquals(listOf("Ada Builder"), headerWords())
    }

    @Test
    fun blankTimeAndBlankPreviewAreLeftOut() {
        show("Ada Builder", "   ", "  \n ")
        assertEquals(listOf("Ada Builder"), headerWords())
        rule.onAllNodesWithText("   ", useUnmergedTree = true).assertCountEquals0()
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.assertCountEquals0() {
        assertEquals(0, fetchSemanticsNodes().size)
    }

    @Test
    fun previewWithoutTimeIsShownUnderTheAuthor() {
        show("Ada", null, "Short preview")
        assertEquals(listOf("Ada", "Short preview"), headerWords())
        val a = rule.onNodeWithText("Ada", useUnmergedTree = true).bounds()
        val p = rule.onNodeWithText("Short preview", useUnmergedTree = true).bounds()
        assertTrue("preview below the author", p.top >= a.bottom)
    }

    @Test
    fun authorIsNeverUpperCased() {
        show("ada lowercase", "now", "")
        rule.onNodeWithText("ada lowercase", useUnmergedTree = true).assertExists()
        assertEquals(0, rule.onAllNodesWithText("ADA LOWERCASE", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertFalse(layoutOf("ada lowercase").layoutInput.text.text.any { it.isUpperCase() })
    }

    @Test
    fun timeSitsAtTheEndOfTheHeader() {
        show("Ada", "10:42", "")
        val header = rule.onNodeWithTag(MessageActionsTags.Header).bounds()
        val time = rule.onNodeWithText("10:42", useUnmergedTree = true).bounds()
        val author = rule.onNodeWithText("Ada", useUnmergedTree = true).bounds()
        assertEquals(header.right.value, time.right.value, 0.5f)
        assertEquals(header.left.value, author.left.value, 0.5f)
        assertEquals(360f, (header.right - header.left).value, 0.5f)
    }

    @Test
    fun longAuthorIsCutWhileTimeStaysWhole() {
        val long = "A very long author name that will never fit in the narrow header at all, not even close"
        show(long, "yesterday 23:59", "", width = 220.dp)
        val author = layoutOf(long)
        assertTrue("author is cut", author.hasVisualOverflow)
        assertEquals(1, author.lineCount)
        val time = layoutOf("yesterday 23:59")
        assertEquals(1, time.lineCount)
        assertTrue("time is not cut", time.getLineRight(0) <= time.size.width + 0.5f && !time.didOverflowHeight)
        val header = rule.onNodeWithTag(MessageActionsTags.Header).bounds()
        val t = rule.onNodeWithText("yesterday 23:59", useUnmergedTree = true).bounds()
        val a = rule.onNodeWithText(long, useUnmergedTree = true).bounds()
        assertEquals(header.right.value, t.right.value, 0.5f)
        assertTrue("a gap between author and time", t.left > a.right)
        assertTrue((header.right - header.left).value <= 220.5f)
    }

    @Test
    fun previewIsHeldToThreeLines() {
        val preview = (1..60).joinToString(" ") { "word$it" }
        show("Ada", "now", preview, width = 200.dp)
        val p = layoutOf(preview)
        assertEquals(3, p.lineCount)
        assertTrue(p.hasVisualOverflow)
    }

    @Test
    fun headerIsOneElementHoldingEachWordOnce() {
        show("Grace", "09:00", "Merged the branch")
        val words = headerWords()
        assertEquals(1, words.count { it == "Grace" })
        assertEquals(1, words.count { it == "09:00" })
        assertEquals(1, words.count { it == "Merged the branch" })
        // Each word reaches TalkBack only through the header.
        for (w in listOf("Grace", "09:00", "Merged the branch")) {
            val nodes = rule.onAllNodesWithText(w).fetchSemanticsNodes()
            assertEquals(1, nodes.size)
            assertEquals(MessageActionsTags.Header, nodes.single().config.getOrNull(SemanticsProperties.TestTag))
        }
        assertTrue(rule.onNodeWithTag(MessageActionsTags.Header).fetchSemanticsNode().config.isMergingSemanticsOfDescendants)
    }
}
