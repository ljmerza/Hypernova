package com.prudnikweb.hypernova.ui.console

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.prudnikweb.hypernova.ui.TestFonts

/** Change 14: a row's end value never squeezes its title. */
@OptIn(ExperimentalTestApi::class)
class ConsoleEndTest {
    private val back = Color(0xFF151413)
    private val look = ConsoleLook(
        ground = Color(0xFF101010),
        panel = Color(0xFF202020),
        pressed = Color(0xFF404040),
        line = Color(0xFF606060),
        ink = Color(0xFFEEEEEE),
        muted = Color(0xFFAAAAAA),
        dim = Color(0xFF777777),
        ask = Color(0xFFFFB000),
        live = Color(0xFF70E080),
        stop = Color(0xFFE05050),
        idle = Color(0xFF888070),
        mono = TestFonts.code,
        textScale = 1f,
        side = 16.dp,
    )
    // About 50 characters.
    private val sentence = "Opus 5.5 with extended thinking at a high budget!!"
    private val word = "W".repeat(80)

    // ---- helpers ----

    private fun ComposeUiTest.show(width: Dp, rtl: Boolean = false, content: @Composable () -> Unit) {
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                Box(Modifier.width(width).background(back)) { content() }
            }
        }
    }

    private fun near(expected: Dp, actual: Dp, tolerance: Dp = 1.dp, what: String = "") =
        assertTrue(abs(expected.value - actual.value) <= tolerance.value, "$what: expected $expected got $actual")

    private fun SemanticsNodeInteraction.box(): DpRect = getUnclippedBoundsInRoot()

    private fun ComposeUiTest.text(t: String): DpRect = onNodeWithText(t, useUnmergedTree = true).box()

    private fun ComposeUiTest.allNodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) { out += n; n.children.forEach(::walk) }
        walk(onNode(SemanticsMatcher("root") { it.parent == null }, useUnmergedTree = true).fetchSemanticsNode())
        return out
    }

    private fun layoutOfNode(node: SemanticsNode): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }

    private fun ComposeUiTest.layoutOf(t: String): TextLayoutResult =
        layoutOfNode(onNodeWithText(t, useUnmergedTree = true).fetchSemanticsNode())

    private fun ComposeUiTest.colourOf(t: String): Color = layoutOf(t).layoutInput.style.color

    private fun ComposeUiTest.assertNoTextOverflow() {
        val texts = allNodes().filter { SemanticsActions.GetTextLayoutResult in it.config }
        assertTrue(texts.isNotEmpty())
        texts.forEach { node ->
            assertFalse(layoutOfNode(node).hasVisualOverflow, "overflow in ${node.config.getOrNull(SemanticsProperties.Text)}")
        }
    }

    private fun ComposeUiTest.row(rtl: Boolean = false, title: String = "Model", end: String = sentence) =
        show(360.dp, rtl) {
            ConsoleRow(title, look, Modifier.testTag("row"), end = end, onClick = {})
        }

    // The space after lead and trail: the row's 360 dp less 12 dp padding at each side.
    private val space = 336.dp

    private fun ComposeUiTest.assertTitleWhole(title: String = "Model") {
        val t = layoutOf(title)
        assertEquals(1, t.lineCount, "the title's word is on one line")
        assertTrue(text(title).width.value + 0.5f >= t.multiParagraph.width.coerceAtMost(t.size.width.toFloat()) / density.density)
    }

    @Test
    fun aLongValueWrapsAndLeavesTheTitleWhole() = runComposeUiTest {
        assertEquals(50, sentence.length)
        row()
        val row = onNodeWithTag("row").box()
        assertTitleWhole()
        val title = text("Model")
        val end = text(sentence)
        assertTrue(layoutOf(sentence).lineCount > 1, "the value wraps")
        assertTrue(end.width.value <= space.value * 0.55f + 0.5f, "value within 55%: ${end.width}")
        assertTrue(end.left >= title.right, "the value is clear of the title")
        assertTrue(end.right <= row.right - 12.dp + 0.5.dp && end.left >= row.left, "inside the row")
        assertTrue(end.bottom <= row.bottom - 8.dp + 0.5.dp, "the row grows to hold the value")
        near(row.right - 12.dp, end.right, what = "value at the end")
        assertTrue(layoutOf(sentence).layoutInput.style.textAlign == androidx.compose.ui.text.style.TextAlign.End)
        assertNoTextOverflow()
        // What screen readers read is unchanged: the title then the value, as one element.
        val merged = onNodeWithTag("row").fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
        assertEquals(listOf("Model", sentence), merged)
    }

    @Test
    fun aOneWordValueMovesNothing() = runComposeUiTest {
        row(end = "Opus")
        val row = onNodeWithTag("row").box()
        assertEquals(1, layoutOf("Opus").lineCount)
        val end = text("Opus")
        val title = text("Model")
        // As before Change 14: 48 dp tall, the title 12 dp in, the value against the end, both
        // level, the value at its own width.
        near(48.dp, row.height, what = "row height")
        near(row.left + 12.dp, title.left, what = "title start")
        near(row.right - 12.dp, end.right, what = "value end")
        near(title.top, end.top, what = "level")
        near(row.top + (48.dp - 17.dp) / 2, title.top, what = "centred")
        near(layoutOf("Opus").size.width / density.density, end.width.value.let { it } , what = "value width")
    }

    private fun near(expected: Float, actual: Float, what: String) =
        assertTrue(abs(expected - actual) <= 1f, "$what: expected $expected got $actual")

    @Test
    fun aLongTitleWrapsAndAShortValueStaysOnOneLine() = runComposeUiTest {
        val title = "A rather long title for a row that has to wrap onto several lines here"
        row(title = title, end = "12 min")
        assertTrue(layoutOf(title).lineCount > 1, "the title wraps")
        assertEquals(1, layoutOf("12 min").lineCount)
        val row = onNodeWithTag("row").box()
        near(row.right - 12.dp, text("12 min").right, what = "value at the end")
        assertTrue(text("12 min").left >= text(title).right)
        assertNoTextOverflow()
    }

    @Test
    fun aLongWordInTheValueBreaksWithinItsWidth() = runComposeUiTest {
        row(end = word)
        val row = onNodeWithTag("row").box()
        val end = text(word)
        assertTitleWhole()
        assertTrue(layoutOf(word).lineCount > 1)
        assertTrue(end.width.value <= space.value * 0.55f + 0.5f)
        assertTrue(end.right <= row.right + 0.5.dp && end.left >= text("Model").right)
        assertTrue(end.bottom <= row.bottom)
        assertNoTextOverflow()
    }

    @Test
    fun rightToLeftMirrorsIt() = runComposeUiTest {
        row(rtl = true)
        val row = onNodeWithTag("row").box()
        assertTitleWhole()
        val title = text("Model")
        val end = text(sentence)
        near(row.left + 12.dp, end.left, what = "value at the end (left)")
        near(row.right - 12.dp, title.right, what = "title at the start (right)")
        assertTrue(end.right <= title.left)
        assertTrue(end.width.value <= space.value * 0.55f + 0.5f)
        assertNoTextOverflow()
    }

    @Test
    fun theTitleKeepsThirtyPercent() = runComposeUiTest {
        val title = "a b c d e f g h i j k l m n o p q r s t u v w x y z"
        row(title = title)
        // The title's column gets at least 30% of the space.
        val t = layoutOf(title)
        assertTrue(t.size.width / density.density >= space.value * 0.30f - 1f, "title width ${t.size.width}")
        assertNoTextOverflow()
    }

    @Test
    fun theStateLineAndTitleLineAndSectionDoTheSame() = runComposeUiTest {
        show(360.dp) {
            Column {
                ConsoleStateLine("RUN", look.live, "Model", look, Modifier.testTag("state"), end = sentence)
                ConsoleTitleLine("RUN", look.live, "Name", look, Modifier.testTag("tl"), end = sentence + " ")
                ConsoleSection("Head", look, Modifier.testTag("sec"), end = sentence + "  ") {}
            }
        }
        assertTitleWhole("Model")
        assertTitleWhole("Name")
        assertTitleWhole("Head")
        listOf("state" to sentence, "tl" to "$sentence ", "sec" to "$sentence  ").forEach { (tag, e) ->
            val box = onNodeWithTag(tag).box()
            val end = text(e)
            assertTrue(layoutOf(e).lineCount > 1, "$tag wraps its end")
            assertTrue(end.right <= box.right + 0.5.dp && end.bottom <= box.bottom + 0.5.dp, "$tag inside")
            assertTrue(end.width.value <= 360f * 0.55f, "$tag within 55%")
        }
        assertNoTextOverflow()
    }

    @Test
    fun theStateLineIsUnchangedWhenItFits() = runComposeUiTest {
        show(360.dp) { ConsoleStateLine("RUN", look.live, "Working", look, Modifier.testTag("state"), end = "2m") }
        val box = onNodeWithTag("state").box()
        near(box.right, text("2m").right, what = "end at the end")
        // The tag is its 40 dp minimum for "RUN", then 8 dp.
        near(box.left + 48.dp, text("Working").left, what = "words 8 dp after the tag")
        near(box.right - 8.dp - text("2m").width, text("Working").right, what = "words fill the rest")
    }
}
