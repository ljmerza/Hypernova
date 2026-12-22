package io.github.ljmerza.nebrio.ui.reply

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.reply.readReply
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class BlocksDrawTest {
    private val everyKind = """
        ## Title here

        A paragraph with **bold** and `code`.

        ### Smaller

        - item one
        - item two
        1. numbered

        | Name | Size |
        |---|---|
        | parser | 3.2k |

        ```kotlin
        val x = 1
        ```

        ---

        After the rule.
    """.trimIndent()

    private val copyCode = SemanticsMatcher("offers Copy code") { n ->
        n.config.getOrNull(SemanticsActions.CustomActions)?.any { it.label == "Copy code" } == true
    }

    @Test
    fun `each block kind appears without its markdown marks`() = runComposeUiTest {
        setContent { Page { ReplyBody(everyKind, testLook(), Recorder().calls()) } }
        val shown = texts().map { it.shownText() }
        for (t in listOf("Title here", "A paragraph with bold and code.", "Smaller", "item one", "item two", "numbered",
            "Name", "Size", "parser", "3.2k", "val x = 1", "After the rule.")) {
            assertTrue(t in shown, "$t in $shown")
        }
        for (mark in listOf("##", "|---|", "`", "**", "```")) assertTrue(shown.none { it.contains(mark) }, mark)
        assertTrue("-" in shown && "1." in shown, "list marks drawn as - and 1.: $shown")
    }

    @Test
    fun `headings are bold, headings to screen readers, and the larger style for levels one and two`() = runComposeUiTest {
        setContent { Page { ReplyBody("# Big\n\n### Small", testLook(), Recorder().calls()) } }
        val big = textNode("Big")
        val small = textNode("Small")
        assertTrue(big.config.contains(SemanticsProperties.Heading))
        assertTrue(small.config.contains(SemanticsProperties.Heading))
        assertEquals(FontWeight.Bold, big.layout()!!.layoutInput.style.fontWeight)
        assertEquals(testLook().heading.fontSize, big.layout()!!.layoutInput.style.fontSize)
        assertEquals(testLook().text.fontSize, small.layout()!!.layoutInput.style.fontSize)
        assertEquals(Paint.ink, small.layout()!!.layoutInput.style.color)
    }

    @Test
    fun `a paragraph takes the tone and list marks are faint`() = runComposeUiTest {
        setContent { Page { ReplyBody("words\n\n- item", testLook(), Recorder().calls(), tone = Paint.muted) } }
        assertEquals(Paint.muted, textNode("words").layout()!!.layoutInput.style.color)
        assertEquals(Paint.faint, textNode("-").layout()!!.layoutInput.style.color)
    }

    @Test
    fun `a list item is indented 14 dp a step and wraps under its first word`() = runComposeUiTest {
        setContent {
            Page(width = 240.dp) {
                ReplyBody("- top\n  - nested item whose words go on long enough to wrap", testLook(), Recorder().calls())
            }
        }
        val top = textNode("top").boundsInRoot
        val nested = textNodeContaining("nested item")
        assertTrue(abs(nested.boundsInRoot.left - top.left - px(14.dp)) < 1.5f)
        val l = nested.layout()!!
        assertTrue(l.lineCount > 1)
        assertEquals(0f, l.getLineLeft(1), 0.5f)
    }

    @Test
    fun `a code box's long line wraps inside the width over several lines`() = runComposeUiTest {
        val line = "export const parse = (s: string) => s.split(/\\r?\\n/).map((l) => l.trimEnd()).filter(Boolean).join()"
        setContent { Page(width = 320.dp) { CodeBox(line, testLook(), Recorder().calls(), Modifier.testTag("box")) } }
        val node = textNode(line)
        val l = node.layout()!!
        assertTrue(l.lineCount > 1, "lines: ${l.lineCount}")
        assertTrue(!l.didOverflowHeight)
        for (i in 0 until l.lineCount) assertTrue(l.getLineRight(i) <= l.size.width + 0.5f)
        val box = onNodeWithTag("box").bounds()
        assertTrue(node.boundsInRoot.right <= box.right - px(10.dp) + 0.5f)
        assertTrue(box.right <= px(320.dp) + 0.5f)
        assertEquals(Paint.ink, l.layoutInput.style.color)
        assertEquals(testLook().small.fontSize, l.layoutInput.style.fontSize)
    }

    @Test
    fun `a code box's action and its long press both copy the whole text`() = runComposeUiTest {
        val rec = Recorder()
        val code = "a long line that the box will wrap because it is wider than the box can hold here\n  next"
        setContent { Page(width = 300.dp) { ReplyBody("```\n$code\n```", testLook(), rec.calls()) } }
        val box = onNode(copyCode, useUnmergedTree = true)
        runOnIdle {
            box.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == "Copy code" }.action()
        }
        assertEquals(listOf(code to "Copy code"), rec.copies)
        box.performTouchInput { longClick() }
        waitForIdle()
        assertEquals(listOf(code to "Copy code", code to "Copy code"), rec.copies)
    }

    @Test
    fun `a code box of paths opens the viewer when its picture's path is tapped`() = runComposeUiTest {
        val rec = Recorder()
        setContent { Page { ReplyBody("/home/me/notes.md\n/home/me/shot.png", testLook(), rec.calls()) } }
        val node = textNode("/home/me/notes.md\n/home/me/shot.png")
        val l = node.layout()!!
        val at = l.getBoundingBox(node.shownText().indexOf("shot.png")).center
        onNode(SemanticsMatcher("the paths") { it.id == node.id }, useUnmergedTree = true)
            .performTouchInput { click(Offset(at.x, at.y)) }
        waitForIdle()
        assertEquals(listOf("/home/me/shot.png"), rec.files)
        assertEquals(emptyList(), rec.opened)
    }

    @Test
    fun `a tap at the centre of a lone picture path's words opens it once`() = runComposeUiTest {
        val rec = Recorder()
        setContent { Page { ReplyBody("/home/me/shot.png", testLook(), rec.calls()) } }
        val node = textNode("/home/me/shot.png")
        assertEquals(1, node.layout()!!.lineCount)
        onNode(SemanticsMatcher("the path") { it.id == node.id }, useUnmergedTree = true)
            .performTouchInput { click(center) }
        waitForIdle()
        assertEquals(listOf("/home/me/shot.png"), rec.files)
        assertEquals(emptyList(), rec.opened)
    }

    @Test
    fun `a code box's words take only their own width and still wrap inside it`() = runComposeUiTest {
        val long = "export const parse = (s: string) => s.split(/\\r?\\n/).map((l) => l.trimEnd()).filter(Boolean).join()"
        setContent {
            Page(width = 320.dp) {
                Column {
                    CodeBox("x = 1", testLook(), Recorder().calls(), Modifier.testTag("short"))
                    CodeBox(long, testLook(), Recorder().calls(), Modifier.testTag("long"))
                }
            }
        }
        val shortBox = onNodeWithTag("short").bounds()
        val longBox = onNodeWithTag("long").bounds()
        assertEquals(px(320.dp), shortBox.width, 1f)
        assertEquals(px(320.dp), longBox.width, 1f)
        val short = textNode("x = 1").boundsInRoot
        assertEquals(shortBox.left + px(13.dp), short.left, 1f)
        assertTrue(short.width < shortBox.width / 4, "short text ${short.width} in ${shortBox.width}")
        val longNode = textNode(long)
        val l = longNode.layout()!!
        assertTrue(l.lineCount > 1, "lines: ${l.lineCount}")
        assertTrue(longNode.boundsInRoot.right <= longBox.right - px(10.dp) + 0.5f)
        for (i in 0 until l.lineCount) assertTrue(l.getLineRight(i) <= l.size.width + 0.5f)
    }

    @Test
    fun `an ordinary code box has no links`() = runComposeUiTest {
        setContent { Page { CodeBox("see https://a.org/x and /tmp/a.png", testLook(), Recorder().calls()) } }
        val text = textNodeContaining("https").layout()!!.layoutInput.text
        assertEquals(emptyList(), text.links())
    }

    @Test
    fun `a closed mermaid block calls diagram`() = runComposeUiTest {
        val rec = Recorder()
        setContent { Page { ReplyBody("```mermaid\ngraph TD\n```", testLook(), rec.calls(diagram = true)) } }
        onNodeWithTag("diagram").assertExists()
        assertEquals(listOf("graph TD"), rec.diagrams.distinct())
        assertTrue(texts().none { it.shownText() == "graph TD" })
    }

    @Test
    fun `a mermaid block is a code box when there is no diagram`() = runComposeUiTest {
        setContent { Page { ReplyBody("```mermaid\ngraph TD\n```", testLook(), Recorder().calls()) } }
        textNode("graph TD")
        onNode(copyCode, useUnmergedTree = true).assertExists()
    }

    @Test
    fun `end room leaves room at the box's end`() = runComposeUiTest {
        val text = "word ".repeat(40).trim()
        setContent {
            Page(width = 320.dp) {
                Column {
                    CodeBox(text, testLook(), Recorder().calls(), Modifier.testTag("plain"))
                    CodeBox(text + " ", testLook(), Recorder().calls(), Modifier.testTag("room"), endRoom = 40.dp)
                }
            }
        }
        val plainBox = onNodeWithTag("plain").bounds()
        val roomBox = onNodeWithTag("room").bounds()
        val plain = textNode(text).boundsInRoot
        val room = textNode("$text ").boundsInRoot
        assertEquals(plainBox.right - px(10.dp), plain.right, 1f)
        assertEquals(roomBox.right - px(50.dp), room.right, 1f)
        assertEquals(plainBox.left + px(13.dp), plain.left, 1f)
    }

    @Test
    fun `a code box is square with a border in rule and a bar in accent`() = runComposeUiTest {
        setContent { Page(width = 200.dp) { CodeBox("x", testLook(), Recorder().calls(), Modifier.testTag("box")) } }
        val img = onNodeWithTag("box").captureToImage().toPixelMap()
        val w = img.width
        val h = img.height
        assertTrue(near(img[w - 1, 0], Paint.rule), "top end corner ${img[w - 1, 0]}")
        assertTrue(near(img[w - 1, h - 1], Paint.rule), "bottom end corner")
        assertTrue(near(img[w / 2, 0], Paint.rule))
        assertTrue(near(img[w / 2, h / 2], Paint.codeFill))
        // The bar: accent at 60% over the fill, at the start edge, corner included.
        val bar = img[1, h / 2]
        assertTrue(!near(bar, Paint.codeFill) && bar.green > bar.red, "bar $bar")
        assertTrue(!near(img[0, 0], Paint.page))
    }

    @Test
    fun `a rule is a full width line in rule`() = runComposeUiTest {
        setContent { Page(width = 200.dp) { ReplyBody("a\n\n---\n\nb", testLook(), Recorder().calls()) } }
        val img = onNodeWithTag("page").captureToImage().toPixelMap()
        val rows = (0 until img.height).filter { y -> (0 until img.width).all { x -> near(img[x, y], Paint.rule) } }
        assertTrue(rows.isNotEmpty(), "a full-width row of rule")
        val a = textNode("a").boundsInRoot
        val b = textNode("b").boundsInRoot
        assertTrue(rows.first() >= a.bottom + px(8.dp) + px(6.dp) - 1.5f)
        assertTrue(rows.last() <= b.top - px(8.dp) - px(6.dp) + 1.5f)
    }

    @Test
    fun `blocks are 8 dp apart and list items 2 dp`() = runComposeUiTest {
        setContent { Page { ReplyBody("one\n\ntwo\n- a\n- b", testLook(), Recorder().calls()) } }
        assertEquals(px(8.dp), textNode("two").boundsInRoot.top - textNode("one").boundsInRoot.bottom, 1f)
        assertEquals(px(2.dp), textNode("b").boundsInRoot.top - textNode("a").boundsInRoot.bottom, 1f)
    }

    @Test
    fun `a read document draws as lazy rows, one block to a row`() = runComposeUiTest {
        val doc = readReply("# Head\n\npara\n\n- item")
        setContent {
            Page {
                LazyColumn(Modifier.fillMaxWidth().height(400.dp)) {
                    replyRows(doc, testLook(), Recorder().calls(), Modifier.testTag("row"))
                }
            }
        }
        assertEquals(3, onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "row")).fetchSemanticsNodes().size)
        onNodeWithText("Head").assertExists()
        onNodeWithText("para").assertExists()
        onNodeWithText("item").assertExists()
    }
}
