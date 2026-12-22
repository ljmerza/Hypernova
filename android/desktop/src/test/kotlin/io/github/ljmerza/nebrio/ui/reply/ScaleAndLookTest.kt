package io.github.ljmerza.nebrio.ui.reply

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import io.github.ljmerza.nebrio.ui.TestFonts

@OptIn(ExperimentalTestApi::class)
class ScaleAndLookTest {
    private val path = "/home/me/projects/nebrio/app/src/main/kotlin/nebrio/reply/ui/AVeryLongFileNameWithNoBreaks.kt"

    private val reply = """
        ## A heading long enough that it has to wrap at a large font scale

        A paragraph with **bold words**, `inline code`, a link to https://example.com/a/long/address/that/goes/on and a path $path.

        - a list item with enough words that it wraps onto a second line
          - a nested item, also long enough to wrap onto another line
        12. a numbered item

        | Name | Size |
        |---|---|
        | parser | 3.2k |
        | a longer name | 12k |

        ```kotlin
        val parsed = source.split(Regex("\\r?\\n")).map { line -> line.trimEnd() }.filter { it.isNotBlank() }
        ```

        ---

        /home/me/shots/screen.png
    """.trimIndent()

    private val message = "The parser drops blank lines at the end of a file. Can you fix it and add a test? " +
        "It lives in $path and the screenshot is at ~/shots/before.png."

    private val commandLine = "grep -rn --include='*.kt' 'fun parseBlocks' $path ~/shots/before.png | sort -u | head -n 20"

    private fun overlap(a: Rect, b: Rect): Float =
        max(0f, min(a.right, b.right) - max(a.left, b.left)) * max(0f, min(a.bottom, b.bottom) - max(a.top, b.top))

    @androidx.compose.runtime.Composable
    private fun Everything(scale: Float, look: ChatLook) {
        Page(width = 320.dp, fontScale = scale) {
            Column {
                OwnerLine(message, look, Recorder().calls(), who = "You", status = "Sending…", note = "Taken next")
                OwnerLine(commandLine, look, Recorder().calls(), who = "You", mark = "!", command = true)
                ToolLine("Read", path, look, note = "error: $path: permission denied while reading", noteTone = NoteTone.Danger)
                ReplyLine(reply, look, Recorder().calls(), who = "Claude")
            }
        }
    }

    /**
     * Change 7: the mixed look's two system families differ from machine to machine, so it is used only to check
     * which family each piece is drawn in; the measuring is done in the app's own font (testLook, TestFonts.code).
     */
    private fun checkMixedAt(scale: Float) {
        runComposeUiTest {
            val look = mixedLook()
            setContent { Everything(scale, look) }
            val words = look.text.fontFamily
            val code = look.code.fontFamily
            fun family(n: SemanticsNode) = n.layout()!!.layoutInput.style.fontFamily
            assertEquals(words, family(textNode(message)), "the message in the words' family")
            assertEquals(code, family(textNode("Read($path)")), "the tool row in code's family")
            assertEquals(words, family(textNode("error: $path: permission denied while reading")), "the note in the words' family")
            val command = textNode(commandLine).layout()!!.layoutInput
            assertTrue(command.text.spanStyles.any { it.item.fontFamily == code && it.start == 0 && it.end == commandLine.length } ||
                command.style.fontFamily == code, "the command line in code's family")
        }
        checkAt(scale, testLook())
    }

    private fun checkAt(scale: Float, look: ChatLook = testLook()) = runComposeUiTest {
        setContent { Everything(scale, look) }
        val page = onNodeWithTag("page").bounds()
        val nodes: List<SemanticsNode> = texts()
        assertTrue(nodes.size > 15, "texts: ${nodes.size}")
        for (n in nodes) {
            val l = n.layout()!!
            val what = "\"${n.shownText().take(40)}\" at $scale"
            assertEquals(Int.MAX_VALUE, l.layoutInput.maxLines, "$what maxLines")
            assertEquals(TextOverflow.Clip, l.layoutInput.overflow, "$what overflow")
            assertTrue(l.layoutInput.softWrap, "$what softWrap")
            assertFalse(l.didOverflowHeight, "$what height ${l.size} ${l.multiParagraph.height}")
            for (i in 0 until l.lineCount) {
                assertFalse(l.isLineEllipsized(i), "$what ellipsis")
                assertTrue(l.getLineRight(i) <= l.size.width + 0.5f, "$what line $i: ${l.getLineRight(i)} > ${l.size.width}")
            }
            val b = n.boundsInRoot
            assertTrue(b.left >= page.left - 0.5f && b.right <= page.right + 0.5f, "$what inside the width: $b")
            assertTrue(b.height >= l.size.height - 0.5f, "$what not cut off: ${b.height} < ${l.size.height}")
        }
        // Every text drawn, the rows' marks included.
        val boxes = nodes.map { it.shownText() to it.boundsInRoot }
        assertTrue(boxes.any { it.first == ">" } && boxes.any { it.first == "!" } && boxes.count { it.first == "●" } == 2)
        for (i in boxes.indices) for (j in i + 1 until boxes.size) {
            assertTrue(overlap(boxes[i].second, boxes[j].second) < 1f,
                "\"${boxes[i].first.take(30)}\" overlaps \"${boxes[j].first.take(30)}\" at $scale")
        }
        // The long path wrapped rather than ran past the edge.
        assertTrue(textNode("Read($path)").layout()!!.lineCount > 1)
        assertTrue(textNode(commandLine).layout()!!.lineCount > 1)
    }

    @Test
    fun `nothing is cut off or overlaps at font scale 0_85 on a narrow screen`() = checkAt(0.85f)

    @Test
    fun `nothing is cut off or overlaps at font scale 1 on a narrow screen`() = checkAt(1f)

    @Test
    fun `nothing is cut off or overlaps at font scale 2 on a narrow screen`() = checkAt(2f)

    @Test
    fun `with words in a proportional face, nothing is cut off or overlaps at font scale 0_85`() = checkMixedAt(0.85f)

    @Test
    fun `with words in a proportional face, nothing is cut off or overlaps at font scale 1`() = checkMixedAt(1f)

    @Test
    fun `with words in a proportional face, nothing is cut off or overlaps at font scale 2`() = checkMixedAt(2f)

    @Test
    fun `no text anywhere is upper-cased`() = runComposeUiTest {
        setContent {
            Page {
                Column {
                    OwnerLine("Fix the parser", testLook(), Recorder().calls(), who = "You", lead = "/effort", status = "Queued")
                    ToolLine("Read", "src/Parser.ts", testLook(), note = "Done reading")
                    ReplyLine("## Heading\n\n| Name | Size |\n|---|---|\n| parser | 3k |\n\n- Item", testLook(), Recorder().calls(), who = "Claude")
                }
            }
        }
        val shown = texts().map { it.shownText() }.toSet()
        for (t in listOf("/effort Fix the parser", "Queued", "Read(src/Parser.ts)", "Done reading", "Heading", "Name", "Size", "Item")) {
            assertTrue(t in shown, "$t as written in $shown")
        }
        assertTrue(shown.none { it.any(Char::isLetter) && it == it.uppercase() && it.length > 1 }, "$shown")
    }

    @Test
    fun `no corner is rounded, on code boxes, tables or the user's band`() = runComposeUiTest {
        setContent {
            Page(width = 300.dp) {
                Column {
                    CodeBox("x", testLook(), Recorder().calls(), Modifier.testTag("code"))
                    ReplyBody("| a | b |\n|---|---|\n| 1 | 2 |", testLook(), Recorder().calls(), Modifier.testTag("table"))
                    OwnerLine("hi", testLook(side = 0.dp), Recorder().calls(), who = "You", modifier = Modifier.testTag("owner"))
                }
            }
        }
        val img = onNodeWithTag("page").captureToImage().toPixelMap()
        fun corners(r: Rect, inset: Int = 0) = listOf(
            r.left.toInt() + inset to r.top.toInt() + inset,
            r.right.toInt() - 1 - inset to r.top.toInt() + inset,
            r.left.toInt() + inset to r.bottom.toInt() - 1 - inset,
            r.right.toInt() - 1 - inset to r.bottom.toInt() - 1 - inset,
        )
        val code = onNodeWithTag("code").bounds()
        for ((x, y) in corners(code).filterIndexed { i, _ -> i == 1 || i == 3 }) assertTrue(near(img[x, y], Paint.rule), "code corner $x,$y")
        val table = onNodeWithTag("table").bounds()
        val inner = table.copy(top = table.top + px(2.dp), bottom = table.bottom - px(2.dp))
        for ((x, y) in corners(inner)) assertTrue(near(img[x, y], Paint.rule), "table corner $x,$y")
        val owner = onNodeWithTag("owner").bounds()
        for ((x, y) in corners(owner)) assertTrue(near(img[x, y], Paint.ownerBand), "band corner $x,$y")
    }
}
