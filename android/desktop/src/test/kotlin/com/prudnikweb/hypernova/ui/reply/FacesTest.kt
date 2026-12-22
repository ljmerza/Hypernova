package com.prudnikweb.hypernova.ui.reply

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Change 3: code is drawn in `code`'s face, the words in the words' faces. */
@OptIn(ExperimentalTestApi::class)
class FacesTest {
    private val serif = FontFamily.Serif
    private val mono = FontFamily.Monospace

    /** The text this node lays out, with its style. */
    private fun SemanticsNode.laid(): Pair<AnnotatedString, TextStyle> {
        val input = layout()!!.layoutInput
        return input.text to input.style
    }

    /** The span styles covering all of [shown] in this text. */
    private fun AnnotatedString.spansOver(shown: String): List<SpanStyle> {
        val at = text.indexOf(shown)
        assertTrue(at >= 0, "\"$shown\" in \"$text\"")
        return spanStyles.filter { it.start <= at && it.end >= at + shown.length }.map { it.item }
    }

    /** The family [shown] is laid out in: the innermost span that sets one, else the text's style. */
    private fun SemanticsNode.familyOf(shown: String): FontFamily? {
        val (s, style) = laid()
        return s.spansOver(shown).lastOrNull { it.fontFamily != null }?.fontFamily ?: style.fontFamily
    }

    private fun SemanticsNode.sizeOf(shown: String): TextUnit {
        val (s, style) = laid()
        val span = s.spansOver(shown).lastOrNull { it.fontSize != TextUnit.Unspecified }?.fontSize
        return span ?: style.fontSize
    }

    @Test
    fun `a paragraph's words are in the words' face and its inline code in code's face, at the paragraph's size`() = runComposeUiTest {
        val rec = Recorder()
        setContent {
            Page {
                ReplyBody("Run `make test` then open `http://localhost:5173` and `~/shots/a.png` now.", mixedLook(), rec.calls())
            }
        }
        val node = textNodeContaining("make test")
        assertEquals(serif, node.familyOf("Run "))
        assertEquals(serif, node.familyOf(" now."))
        assertEquals(14.sp, node.sizeOf("Run "))
        for (code in listOf("make test", "http://localhost:5173", "~/shots/a.png")) {
            assertEquals(mono, node.familyOf(code), code)
            assertEquals(14.sp, node.sizeOf(code), "$code at the paragraph's size")
            val (s, _) = node.laid()
            assertTrue(s.spansOver(code).any { it.color == Paint.accent }, "$code in accent")
            assertTrue(s.spansOver(code).none { it.fontSize != TextUnit.Unspecified || it.fontWeight != null })
        }
        val (s, _) = node.laid()
        assertEquals(
            listOf("http://localhost:5173" to "http://localhost:5173", "~/shots/a.png" to "~/shots/a.png"),
            s.links(),
        )
        s.tap("http://localhost:5173")
        s.tap("~/shots/a.png")
        assertEquals(listOf("http://localhost:5173"), rec.opened)
        assertEquals(listOf("~/shots/a.png"), rec.files)
    }

    @Test
    fun `inline code in a heading and a list item keeps their size and weight`() = runComposeUiTest {
        setContent { Page { ReplyBody("## Fix `split`\n\n- call `trim` first", mixedLook(), Recorder().calls()) } }
        val heading = textNodeContaining("Fix")
        assertEquals(serif, heading.familyOf("Fix "))
        assertEquals(mono, heading.familyOf("split"))
        assertEquals(17.sp, heading.sizeOf("split"))
        assertEquals(FontWeight.Bold, heading.laid().second.fontWeight)
        assertTrue(heading.laid().first.spansOver("split").none { it.fontWeight != null })
        val item = textNodeContaining("trim")
        assertEquals(serif, item.familyOf("call "))
        assertEquals(mono, item.familyOf("trim"))
        assertEquals(14.sp, item.sizeOf("trim"))
    }

    @Test
    fun `a code box's words and a tool row's words are in code's face and size`() = runComposeUiTest {
        setContent {
            Page {
                Column {
                    CodeBox("val x = 1", mixedLook(), Recorder().calls())
                    ReplyBody("```\n/home/me/a.png\n```\n\n```mermaid\ngraph TD\n```", mixedLook(), Recorder().calls())
                    ToolLine("Read", "src/Parser.ts", mixedLook(), note = "Read 20 lines")
                }
            }
        }
        for (t in listOf("val x = 1", "/home/me/a.png", "graph TD", "Read(src/Parser.ts)")) {
            val (_, style) = textNode(t).laid()
            assertEquals(mono, style.fontFamily, t)
            assertEquals(12.sp, style.fontSize, t)
            assertEquals(17.sp, style.lineHeight, t)
        }
        assertEquals(Paint.ink, textNode("val x = 1").laid().second.color)
        val tool = textNode("Read(src/Parser.ts)")
        assertTrue(tool.laid().first.spansOver("Read").any { it.fontWeight == FontWeight.Bold }, "the name is bold")
        // The mark and the note stay in small, the words' face.
        assertEquals(serif, textNode("Read 20 lines").laid().second.fontFamily)
        assertTrue(texts().filter { it.shownText() == "●" }.all { it.laid().second.fontFamily == serif })
    }

    @Test
    fun `an owner line's lead is in code's face, and its text only when it is a command`() = runComposeUiTest {
        setContent {
            Page {
                Column {
                    OwnerLine("high", mixedLook(), Recorder().calls(), who = "You", lead = "/effort")
                    OwnerLine("ls -la ~/shots/a.png", mixedLook(), Recorder().calls(), who = "You", mark = "!", command = true)
                    OwnerLine("please fix it", mixedLook(), Recorder().calls(), who = "You", status = "Queued")
                }
            }
        }
        val lead = textNode("/effort high")
        assertEquals(mono, lead.familyOf("/effort"))
        assertEquals(14.sp, lead.sizeOf("/effort"))
        assertTrue(lead.laid().first.spansOver("/effort").any { it.fontWeight == FontWeight.Bold && it.color == Paint.accent })
        assertEquals(serif, lead.familyOf("high"))
        val command = textNode("ls -la ~/shots/a.png")
        assertEquals(mono, command.familyOf("ls -la "))
        assertEquals(mono, command.familyOf("~/shots/a.png"))
        assertEquals(14.sp, command.sizeOf("ls -la "))
        assertEquals(listOf("~/shots/a.png" to "~/shots/a.png"), command.laid().first.links())
        val words = textNode("please fix it")
        assertEquals(serif, words.familyOf("please fix it"))
        assertEquals(serif, textNode("Queued").laid().second.fontFamily)
        assertEquals(serif, textNode("!").laid().second.fontFamily)
    }

    @Test
    fun `a table cell's inline code is in code's face`() = runComposeUiTest {
        setContent { Page { ReplyBody("| Name | Call |\n|---|---|\n| parser | `split()` here |", mixedLook(), Recorder().calls()) } }
        val cell = textNodeContaining("split()")
        assertEquals(mono, cell.familyOf("split()"))
        assertEquals(serif, cell.familyOf(" here"))
        assertEquals(12.sp, cell.sizeOf("split()"))
    }

    @Test
    fun `when code is small's face a code box and a tool row are as tall as before`() = runComposeUiTest {
        val look = testLook()
        val same = look.copy(code = look.small.copy())
        val code = "val parsed = source.split(Regex(\"\\\\r?\\\\n\")).map { line -> line.trimEnd() }.filter { it.isNotBlank() }"
        val path = "/home/me/projects/nebrio/app/src/main/kotlin/nebrio/reply/ui/AVeryLongFileNameWithNoBreaks.kt"
        lateinit var measurer: TextMeasurer
        lateinit var density: Density
        setContent {
            measurer = TextMeasurer(LocalFontFamilyResolver.current, LocalDensity.current, LayoutDirection.Ltr)
            density = LocalDensity.current
            Page(width = 320.dp) {
                Column {
                    CodeBox(code, same, Recorder().calls(), Modifier.testTag("box"))
                    ToolLine("Read", path, same, Modifier.testTag("tool"))
                }
            }
        }
        // As drawn before this change: the words in small.
        fun before(text: AnnotatedString, width: Float): Int =
            measurer.measure(text, look.small, constraints = Constraints(maxWidth = width.toInt())).size.height

        val boxText = textNode(code)
        val box = onNodeWithTag("box").bounds()
        val inside = box.width - with(density) { 23.dp.toPx() }
        val boxWords = before(AnnotatedString(code), inside)
        assertEquals(boxWords, boxText.layout()!!.size.height)
        assertTrue(boxText.layout()!!.lineCount > 1)
        assertEquals(boxWords + with(density) { 16.dp.toPx() }, box.height, 1f)

        val toolText = textNode("Read($path)")
        val toolWords = before(toolText.laid().first, toolText.boundsInRoot.width)
        assertEquals(toolWords, toolText.layout()!!.size.height)
        assertTrue(toolText.layout()!!.lineCount > 1)
        assertEquals(maxOf(toolWords.toFloat(), with(density) { 32.dp.toPx() }), onNodeWithTag("tool").bounds().height, 1f)
    }

    @Test
    fun `the default look's inline code adds only code's family`() {
        val look = testLook()
        val s = replyInline("a `b` c", look, Recorder().calls())
        val span = s.spanStyles.single { s.substring(it.start, it.end) == "b" }.item
        assertEquals(look.code.fontFamily, span.fontFamily)
        assertNull(span.fontSize.takeIf { it != TextUnit.Unspecified })
        assertNull(span.fontWeight)
    }
}
