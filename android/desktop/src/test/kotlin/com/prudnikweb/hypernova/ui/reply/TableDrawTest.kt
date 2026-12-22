package com.prudnikweb.hypernova.ui.reply

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TableDrawTest {
    private val grid = SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionInfo)
    private val rowElement = SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionItemInfo)

    private fun androidx.compose.ui.test.ComposeUiTest.gridBounds(): Rect =
        onNode(grid, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun androidx.compose.ui.test.ComposeUiTest.rows(): List<SemanticsNode> =
        onAllNodes(rowElement, useUnmergedTree = true).fetchSemanticsNodes().sortedBy { it.boundsInRoot.top }

    /** Where a cell's words end, in the root. */
    private fun SemanticsNode.wordsRight(): Float = boundsInRoot.left + layout()!!.getLineRight(0)
    private fun SemanticsNode.wordsLeft(): Float = boundsInRoot.left + layout()!!.getLineLeft(0)

    @Test
    fun `a table that fits on one line spans the width with its numbers at the end`() = runComposeUiTest {
        setContent { Page(width = 400.dp) { ReplyBody("| Name | Size |\n|---|---|\n| parser | 3.2k |\n| lexer | 12k |", testLook(), Recorder().calls()) } }
        val g = gridBounds()
        assertEquals(px(400.dp) - px(2.dp), g.width, 1f)
        for (cell in listOf("3.2k", "12k", "Size")) assertEquals(g.right - px(14.dp), textNode(cell).wordsRight(), 1f)
        for (cell in listOf("parser", "lexer", "Name")) assertEquals(g.left + px(14.dp), textNode(cell).wordsLeft(), 1f)
        for (cell in listOf("parser", "3.2k", "Name", "Size")) assertEquals(1, textNode(cell).layout()!!.lineCount)
    }

    @Test
    fun `a table that fits once wrapped does not scroll`() = runComposeUiTest {
        val long = "a long sentence that will need to wrap over several lines in this narrow table"
        setContent { Page(width = 320.dp) { ReplyBody("| File | Note |\n|---|---|\n| a.kt | $long |", testLook(), Recorder().calls()) } }
        val g = gridBounds()
        val note = textNode(long)
        assertTrue(note.layout()!!.lineCount > 1)
        assertTrue(note.boundsInRoot.right <= g.right + 0.5f)
        val before = note.positionInRoot
        onNode(grid, useUnmergedTree = true).performTouchInput { swipeLeft() }
        waitForIdle()
        assertEquals(before, textNode(long).positionInRoot)
    }

    @Test
    fun `a table too wide even wrapped scrolls sideways and fades where there is more`() = runComposeUiTest {
        val words = "several words in every cell here"
        val head = (1..6).joinToString(" | ", "| ", " |") { "Column $it" }
        val sep = (1..6).joinToString("|", "|", "|") { "---" }
        val row = (1..6).joinToString(" | ", "| ", " |") { "$words $it" }
        setContent { Page(width = 320.dp) { ReplyBody("$head\n$sep\n$row", testLook(), Recorder().calls()) } }
        val g = gridBounds()
        val last = textNode("$words 6")
        assertTrue(last.positionInRoot.x > g.right, "the last column is past the edge")
        val first = textNode("$words 1").positionInRoot.x
        // At the start: the end fades, the start doesn't.
        val img = onNodeWithTag("page").captureToImage().toPixelMap()
        val y = (textNode("Column 1").boundsInRoot.center.y).roundToInt()
        assertTrue(near(img[(g.left + 1).roundToInt(), y], Paint.headerFill), "no fade at the start")
        assertTrue(near(img[(g.right - 2).roundToInt(), y], Paint.codeFill) || !near(img[(g.right - 2).roundToInt(), y], Paint.headerFill),
            "faded at the end")
        onNode(grid, useUnmergedTree = true).performTouchInput { swipeLeft() }
        waitForIdle()
        assertTrue(textNode("$words 1").positionInRoot.x < first, "scrolled")
        assertEquals(g, gridBounds())
    }

    @Test
    fun `a number is never broken across lines`() = runComposeUiTest {
        val long = "a cell of many words that must wrap because the table is narrow"
        setContent {
            Page(width = 260.dp) {
                ReplyBody("| What | Used |\n|---|---|\n| $long | 647.8k tokens (64.8%) |", testLook(), Recorder().calls())
            }
        }
        assertEquals(1, textNode("647.8k tokens (64.8%)").layout()!!.lineCount)
        assertTrue(textNode(long).layout()!!.lineCount > 1)
    }

    @Test
    fun `divider rows draw nothing and take no height`() = runComposeUiTest {
        setContent {
            Page { ReplyBody("| a | b |\n|---|---|\n| 1 | 2 |\n|---|---|\n| 3 | 4 |", testLook(), Recorder().calls()) }
        }
        assertTrue(texts().none { it.shownText().contains("---") })
        assertEquals(3, rows().size)
        val info = onNode(grid, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.CollectionInfo]
        assertEquals(CollectionInfo(3, 2), info)
        val two = textNode("2").boundsInRoot
        val four = textNode("4").boundsInRoot
        assertEquals(two.height + px(16.dp), four.top - two.top, 1.5f)
        // The row after a divider draws a firm line on its top.
        val img = onNodeWithTag("page").captureToImage().toPixelMap()
        val x = textNode("3").boundsInRoot.center.x.roundToInt()
        val firm = (two.bottom.roundToInt()..four.top.roundToInt()).any { near(img[x, it], Paint.rule) }
        assertTrue(firm)
    }

    @Test
    fun `rows say their cells to screen readers, the header as a heading`() = runComposeUiTest {
        setContent {
            Page {
                ReplyBody(
                    "| Name | Size | Note |  |\n|---|---|---|---|\n| parser | 3.2k | **fast** | x |\n| lexer |  | `ok` |  |\n|  |  |  |  |",
                    testLook(), Recorder().calls(),
                )
            }
        }
        val r = rows()
        assertEquals(
            listOf("Name, Size, Note", "parser. Size: 3.2k. Note: fast. x", "lexer. Note: ok"),
            r.map { it.config[SemanticsProperties.ContentDescription].single() },
        )
        assertTrue(r[0].config.contains(SemanticsProperties.Heading))
        assertTrue(!r[1].config.contains(SemanticsProperties.Heading))
        assertEquals(CollectionInfo(4, 4), onNode(grid, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.CollectionInfo])
        assertEquals(listOf(0, 1, 2), r.map { it.config[SemanticsProperties.CollectionItemInfo].rowIndex })
        // The cells themselves are hidden from screen readers.
        assertTrue(textNode("parser").config.contains(SemanticsProperties.HideFromAccessibility))
    }

    @Test
    fun `every row offers Copy table, which copies the source`() = runComposeUiTest {
        val rec = Recorder()
        val src = "| a | b |\n|---|---|\n| 1 | 2 |"
        setContent { Page { ReplyBody("  $src\n\nafter", testLook(), rec.calls()) } }
        val r = rows()
        assertEquals(2, r.size)
        runOnIdle {
            for (row in r) row.config[SemanticsActions.CustomActions].single { it.label == "Copy table" }.action()
        }
        assertEquals(listOf(src to "Copy table", src to "Copy table"), rec.copies)
    }

    @Test
    fun `headers are bold as written, the first column in ink and the rest in the tone`() = runComposeUiTest {
        setContent { Page { ReplyBody("| Name | Size |\n|---|---|\n| parser | 3.2k |", testLook(), Recorder().calls(), tone = Paint.muted) } }
        assertTrue(texts().none { it.shownText() == "NAME" || it.shownText() == "SIZE" })
        val name = textNode("Name").layout()!!.layoutInput.style
        assertEquals(FontWeight.Bold, name.fontWeight)
        assertEquals(Paint.ink, name.color)
        assertEquals(testLook().small.fontSize, name.fontSize)
        assertEquals(Paint.ink, textNode("parser").layout()!!.layoutInput.style.color)
        assertEquals(Paint.muted, textNode("3.2k").layout()!!.layoutInput.style.color)
    }

    @Test
    fun `cells in a row share their first baseline`() = runComposeUiTest {
        setContent {
            Page(width = 300.dp) {
                ReplyBody("| What | Note |\n|---|---|\n| short | a much longer note that wraps onto more lines than one |", testLook(), Recorder().calls())
            }
        }
        val a = textNode("short")
        val b = textNodeContaining("a much longer")
        assertEquals(a.boundsInRoot.top + a.layout()!!.firstBaseline, b.boundsInRoot.top + b.layout()!!.firstBaseline, 0.5f)
    }

    @Test
    fun `a table is a square box with a rule border and a header fill`() = runComposeUiTest {
        setContent { Page(width = 300.dp) { ReplyBody("| a | b |\n|---|---|\n| 1 | 2 |", testLook(), Recorder().calls()) } }
        val img = onNodeWithTag("page").captureToImage().toPixelMap()
        val g = gridBounds()
        val l = (g.left - 1).roundToInt()
        val t = (g.top - 1).roundToInt()
        val r = g.right.roundToInt()
        val b = g.bottom.roundToInt()
        for ((x, y) in listOf(l to t, r to t, l to b, r to b)) assertTrue(near(img[x, y], Paint.rule), "corner $x,$y ${img[x, y]}")
        assertTrue(near(img[(g.center.x).roundToInt(), (textNode("a").boundsInRoot.top - 2).roundToInt()], Paint.headerFill))
        assertTrue(near(img[(g.center.x).roundToInt(), (textNode("1").boundsInRoot.bottom + 2).roundToInt()], Paint.codeFill))
        assertEquals(px(2.dp), t.toFloat(), 1.5f)
    }

    @Test
    fun `a streaming table's header shows without its unfinished marks`() = runComposeUiTest {
        setContent { Page { ReplyBody("| **Name** | `Si", testLook(), Recorder().calls(), streaming = true) } }
        textNode("Name")
        textNode("Si")
        assertTrue(texts().none { it.shownText().contains("`") || it.shownText().contains("*") })
    }

    @Test
    fun `a numeric column stays at the end while a table streams`() = runComposeUiTest {
        var text by androidx.compose.runtime.mutableStateOf("| Name | Size |\n|---|---|\n| parser | 3.2k |\n")
        setContent { Page(width = 400.dp) { ReplyBody(text, testLook(still = true), Recorder().calls(), streaming = true) } }
        val g = gridBounds()
        assertEquals(g.right - px(14.dp), textNode("3.2k").wordsRight(), 1f)
        text += "| lexer | soon"
        waitForIdle()
        assertEquals(g.right - px(14.dp), textNode("3.2k").wordsRight(), 1f)
        assertEquals(g.right - px(14.dp), textNode("soon").wordsRight(), 1f)
    }

    private fun glide(still: Boolean): List<Float> {
        val out = mutableListOf<Float>()
        runComposeUiTest {
            mainClock.autoAdvance = false
            var text by androidx.compose.runtime.mutableStateOf("| a | b |\n|---|---|\n| x | 1 |")
            setContent { Page(width = 400.dp) { ReplyBody(text, testLook(still = still), Recorder().calls(), streaming = true) } }
            mainClock.advanceTimeBy(100)
            out += textNode("1").boundsInRoot.left
            text = "| a | b |\n|---|---|\n| x | 1 |\n| y | 1234567890 |"
            mainClock.advanceTimeByFrame()
            mainClock.advanceTimeBy(120)
            out += textNode("1").boundsInRoot.left
            mainClock.advanceTimeBy(1500)
            out += textNode("1").boundsInRoot.left
        }
        return out
    }

    @Test
    fun `changing widths glide to the new ones, and snap when the look is still`() {
        val (first, middle, last) = glide(still = false)
        assertTrue(last < first - 20f, "the number column widened: $first -> $last")
        assertTrue(middle < first - 0.5f && middle > last + 0.5f, "mid-glide: $first, $middle, $last")
        val (a, b, c) = glide(still = true)
        assertEquals(c, b, 0.5f)
        assertTrue(c < a - 20f)
    }

    @Test
    fun `a finished table's first widths are drawn as they are`() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent { Page(width = 400.dp) { ReplyBody("| Name | Size |\n|---|---|\n| parser | 3.2k |", testLook(still = false), Recorder().calls()) } }
        mainClock.advanceTimeByFrame()
        val at = textNode("3.2k").wordsRight()
        mainClock.advanceTimeBy(1000)
        assertEquals(at, textNode("3.2k").wordsRight(), 0.5f)
        assertEquals(gridBounds().right - px(14.dp), at, 1f)
    }
}
