package com.prudnikweb.hypernova.ui.reply

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DiffDrawTest {
    private val addBand = over(Paint.accent, 0.07f, Paint.codeFill)
    private val removeBand = over(Paint.danger, 0.07f, Paint.codeFill)

    /** A colour at an alpha drawn over another, blended in sRGB as drawing does. */
    private fun over(top: Color, alpha: Float, under: Color) = Color(
        under.red + (top.red - under.red) * alpha,
        under.green + (top.green - under.green) * alpha,
        under.blue + (top.blue - under.blue) * alpha,
    )

    private val text = "@@ -1,2 +1,2 @@\n context line\n-removed line\n+added line\n plain"

    private fun near(a: Color, b: Color) = near(a, b, 0.012f)

    /** The box's picture, and where each of the text's lines' middles is in it. */
    private class Shot(val img: PixelMap, val layout: TextLayoutResult, val dx: Float, val dy: Float) {
        fun lineMiddle(line: Int): Int = (dy + (layout.getLineTop(line) + layout.getLineBottom(line)) / 2).roundToInt()
        fun lineTop(line: Int): Float = dy + layout.getLineTop(line)
        fun lineBottom(line: Int): Float = dy + layout.getLineBottom(line)
        /** A point in the box's empty room beyond the words, just inside the end border. */
        val emptyX get() = img.width - 4
        /** Just inside the start bar. */
        val startX get() = 4
        fun lineOf(offset: Int) = layout.getLineForOffset(offset)
    }

    private fun ComposeUiTest.shot(tag: String, node: SemanticsNode): Shot {
        val box = onNodeWithTag(tag)
        val b = box.bounds()
        val img = box.captureToImage().toPixelMap()
        return Shot(img, node.layout()!!, node.boundsInRoot.left - b.left, node.boundsInRoot.top - b.top)
    }

    /** The pixels of the words on a line: those well away from the band beneath them. */
    private fun Shot.ink(line: Int, under: Color): List<Color> {
        val y0 = lineTop(line).roundToInt() + 1
        val y1 = lineBottom(line).roundToInt() - 1
        val x0 = (dx + layout.getLineLeft(line)).roundToInt()
        val x1 = (dx + layout.getLineRight(line)).roundToInt()
        val out = ArrayList<Color>()
        for (y in y0 until y1) for (x in x0 until x1) {
            val c = img[x, y]
            if (kotlin.math.abs(c.red - under.red) + kotlin.math.abs(c.green - under.green) + kotlin.math.abs(c.blue - under.blue) > 0.6f) out += c
        }
        return out
    }

    @Test
    fun `each kind's words are in their colours`() = runComposeUiTest {
        setContent { Page(width = 320.dp) { CodeBox(text, testLook(), Recorder().calls(), Modifier.testTag("box"), diff = true) } }
        val node = textNode(text)
        val l = node.layout()!!
        val styled = l.layoutInput.text
        fun colourAt(word: String): Color {
            val at = text.indexOf(word)
            return styled.spanStyles.lastOrNull { it.start <= at && at < it.end }?.item?.color ?: l.layoutInput.style.color
        }
        assertEquals(Paint.muted, colourAt("@@"))
        assertEquals(Paint.ink, colourAt("context"))
        assertEquals(Paint.danger.copy(alpha = 0.9f), colourAt("-removed"))
        assertEquals(Paint.accent, colourAt("+added"))
        assertEquals(Paint.ink, colourAt("plain"))
        // The text is as written: its + and - are its first characters.
        assertEquals(text, styled.text)
        assertEquals(testLook().code.fontFamily, l.layoutInput.style.fontFamily)

        val s = shot("box", node)
        val add = s.ink(s.lineOf(text.indexOf("+added")), addBand)
        assertTrue(add.isNotEmpty())
        assertTrue(add.all { it.green > it.red + 0.15f && it.green > it.blue + 0.15f }, "addition in accent: ${add.take(5)}")
        val remove = s.ink(s.lineOf(text.indexOf("-removed")), removeBand)
        assertTrue(remove.isNotEmpty())
        assertTrue(remove.all { it.red > it.green + 0.15f && it.red > it.blue + 0.15f }, "removal in danger: ${remove.take(5)}")
        val header = s.ink(s.lineOf(0), Paint.codeFill)
        assertTrue(header.isNotEmpty())
        assertTrue(header.all { kotlin.math.abs(it.red - it.green) < 0.05f && it.red > 0.2f }, "header in muted: ${header.take(5)}")
        val ctx = s.ink(s.lineOf(text.indexOf("context")), Paint.codeFill)
        assertTrue(ctx.isNotEmpty())
        assertTrue(ctx.any { it.red < 0.15f && it.green < 0.15f && it.blue < 0.15f }, "context in ink")
        assertTrue(ctx.all { kotlin.math.abs(it.red - it.green) < 0.05f }, "context grey")
    }

    @Test
    fun `additions and removals have bands the inside width, headers and context none`() = runComposeUiTest {
        setContent { Page(width = 320.dp) { CodeBox(text, testLook(), Recorder().calls(), Modifier.testTag("box"), diff = true) } }
        val s = shot("box", textNode(text))
        val bar = px(3.dp).roundToInt()
        val border = px(1.dp).roundToInt()
        fun row(offset: Int) = s.lineMiddle(s.lineOf(offset))
        val added = row(text.indexOf("+added"))
        val removed = row(text.indexOf("-removed"))
        for (x in listOf(bar, bar + 1, s.startX, s.img.width / 2 + 40, s.emptyX, s.img.width - border - 1)) {
            assertTrue(near(s.img[x, added], addBand), "addition band at $x: ${s.img[x, added]}")
            assertTrue(near(s.img[x, removed], removeBand), "removal band at $x: ${s.img[x, removed]}")
        }
        // The border and the bar stay on top.
        assertTrue(near(s.img[s.img.width - 1, added], Paint.rule))
        assertTrue(!near(s.img[0, added], addBand))
        for (offset in listOf(0, text.indexOf("context"), text.indexOf("plain"))) {
            assertTrue(near(s.img[s.emptyX, row(offset)], Paint.codeFill), "no band at $offset")
            assertTrue(near(s.img[s.startX, row(offset)], Paint.codeFill), "no band at start for $offset")
        }
        // Above the first line and below the last, the padding, no band.
        assertTrue(near(s.img[s.emptyX, 3], Paint.codeFill))
        assertTrue(near(s.img[s.emptyX, s.img.height - 3], Paint.codeFill))
    }

    @Test
    fun `a long addition's band is behind all its wrapped lines`() = runComposeUiTest {
        val long = " a\n+" + "added words that go on ".repeat(8).trim() + "\n b"
        setContent { Page(width = 320.dp) { CodeBox(long, testLook(), Recorder().calls(), Modifier.testTag("box"), diff = true) } }
        val node = textNode(long)
        val s = shot("box", node)
        val first = s.lineOf(long.indexOf('+'))
        val last = s.lineOf(long.lastIndexOf('\n') - 1)
        assertTrue(last >= first + 2, "wraps over several lines: $first..$last")
        for (y in (s.lineTop(first).roundToInt() + 1) until s.lineBottom(last).roundToInt() - 1) {
            assertTrue(near(s.img[s.emptyX, y], addBand), "band at row $y: ${s.img[s.emptyX, y]}")
            assertTrue(near(s.img[s.startX, y], addBand), "band at start of row $y")
        }
        // Each wrapped line keeps the addition's colour.
        val styled = node.layout()!!.layoutInput.text
        val span = styled.spanStyles.single { it.item.color == Paint.accent }
        assertEquals(long.indexOf('+'), span.start)
        assertEquals(long.lastIndexOf('\n'), span.end)
        assertTrue(near(s.img[s.emptyX, s.lineMiddle(first - 1)], Paint.codeFill))
        assertTrue(near(s.img[s.emptyX, s.lineMiddle(last + 1)], Paint.codeFill))
    }

    @Test
    fun `two bands one above the other leave no gap`() = runComposeUiTest {
        val two = "-old line\n+new line\n-old again\n+new again"
        setContent { Page(width = 320.dp) { CodeBox(two, testLook(), Recorder().calls(), Modifier.testTag("box"), diff = true) } }
        val s = shot("box", textNode(two))
        val top = kotlin.math.ceil(s.lineTop(0)).toInt()
        val bottom = kotlin.math.floor(s.lineBottom(3)).toInt()
        for (y in top until bottom) {
            val c = s.img[s.emptyX, y]
            assertTrue(near(c, addBand) || near(c, removeBand), "row $y is banded: $c")
        }
        for (line in 0 until 3) {
            val boundary = s.lineTop(line + 1).roundToInt()
            val upper = if (line % 2 == 0) removeBand else addBand
            val lower = if (line % 2 == 0) addBand else removeBand
            assertTrue(near(s.img[s.emptyX, boundary - 1], upper), "above boundary $line")
            assertTrue(near(s.img[s.emptyX, boundary], lower), "below boundary $line")
        }
    }

    @Test
    fun `a block not marked as a diff has no band and is all ink`() = runComposeUiTest {
        setContent {
            Page(width = 320.dp) {
                Column {
                    CodeBox(text, testLook(), Recorder().calls(), Modifier.testTag("box"))
                    ReplyBody("```\n$text\n```\n\n```python\n$text\n```", testLook(), Recorder().calls(), Modifier.testTag("body"))
                }
            }
        }
        val nodes = texts().filter { it.shownText() == text }
        assertEquals(3, nodes.size)
        for (n in nodes) {
            val l = n.layout()!!
            assertEquals(Paint.ink, l.layoutInput.style.color)
            assertTrue(l.layoutInput.text.spanStyles.isEmpty())
        }
        val s = shot("box", nodes.first())
        for (line in 0 until s.layout.lineCount) {
            assertTrue(near(s.img[s.emptyX, s.lineMiddle(line)], Paint.codeFill), "no band on line $line")
        }
    }

    @Test
    fun `a diff fence in a reply is drawn as a diff, also while it streams`() = runComposeUiTest {
        setContent {
            Page(width = 320.dp) {
                Column {
                    ReplyBody("```diff\n$text\n```", testLook(), Recorder().calls())
                    ReplyBody("```Patch\n$text", testLook(), Recorder().calls(), streaming = true)
                }
            }
        }
        val nodes = texts().filter { it.shownText() == text }
        assertEquals(2, nodes.size)
        for (n in nodes) {
            val spans = n.layout()!!.layoutInput.text.spanStyles.map { it.item.color }
            assertTrue(Paint.accent in spans && Paint.muted in spans, "$spans")
            assertTrue(n.layout()!!.layoutInput.text.links().isEmpty())
        }
    }

    private val copyCode = SemanticsMatcher("offers Copy code") { n ->
        n.config.getOrNull(SemanticsActions.CustomActions)?.any { it.label == "Copy code" } == true
    }

    @Test
    fun `a diff block copies its text as written`() = runComposeUiTest {
        val rec = Recorder()
        val long = text + "\n+" + "a long added line that wraps inside the box ".repeat(4).trim()
        setContent { Page(width = 300.dp) { ReplyBody("```diff\n$long\n```", testLook(), rec.calls()) } }
        val box = onNode(copyCode, useUnmergedTree = true)
        runOnIdle {
            box.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == "Copy code" }.action()
        }
        assertEquals(listOf(long to "Copy code"), rec.copies)
        box.performTouchInput { longClick() }
        waitForIdle()
        assertEquals(listOf(long to "Copy code", long to "Copy code"), rec.copies)
        // Screen readers read the text as written.
        assertEquals(long, saidTexts().single { it.shownText().startsWith("@@") }.shownText())
    }
}
