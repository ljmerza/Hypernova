package io.github.ljmerza.nebrio.ui.reply

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RowsTest {
    private val long = "The parser drops blank lines at the end of a file. Can you fix it and add a test for it please?"

    private fun PixelMap.count(area: Rect, color: Color): Int {
        var n = 0
        for (x in area.left.roundToInt() until area.right.roundToInt().coerceAtMost(width))
            for (y in area.top.roundToInt() until area.bottom.roundToInt().coerceAtMost(height))
                if (near(this[x, y], color, 0.08f)) n++
        return n
    }

    @Test
    fun `the user's band reaches side past both edges while its words start where a reply's do`() = runComposeUiTest {
        setContent {
            Page(width = 360.dp) {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    OwnerLine("hello there", testLook(side = 16.dp), Recorder().calls(), who = "You")
                    ReplyLine("reply words", testLook(), Recorder().calls(), who = "Claude")
                }
            }
        }
        val words = textNode("hello there").boundsInRoot
        val reply = textNode("reply words").boundsInRoot
        assertEquals(reply.left, words.left, 0.5f)
        val img = onNodeWithTag("page").captureToImage().toPixelMap()
        val y = words.center.y.roundToInt()
        assertTrue(near(img[0, y], Paint.ownerBand), "band at the start edge")
        assertTrue(near(img[img.width - 1, y], Paint.ownerBand), "band at the end edge")
        // 8 dp of band above and below the words.
        assertTrue(near(img[2, (words.top - px(7.dp)).roundToInt()], Paint.ownerBand))
        assertTrue(near(img[2, (words.bottom + px(7.dp)).roundToInt()], Paint.ownerBand))
        assertTrue(near(img[2, (words.bottom + px(9.dp)).roundToInt()], Paint.page))
        assertTrue(near(img[2, reply.center.y.roundToInt()], Paint.page))
    }

    @Test
    fun `wrapped lines sit under the first word, not under the mark`() = runComposeUiTest {
        setContent {
            Page(width = 300.dp) {
                Column {
                    OwnerLine(long, testLook(), Recorder().calls(), who = "You")
                    ReplyLine("Found it: $long", testLook(), Recorder().calls(), who = "Claude")
                }
            }
        }
        for ((text, who) in listOf(long to "You", "Found it: $long" to "Claude")) {
            val node = textNode(text)
            val mark = withDescription(who).boundsInRoot
            val l = node.layout()!!
            assertTrue(l.lineCount > 1)
            assertEquals(mark.right + px(10.dp), node.boundsInRoot.left, 1f)
            for (i in 0 until l.lineCount) assertEquals(0f, l.getLineLeft(i), 0.5f)
        }
    }

    @Test
    fun `the user's message is in ink, and muted while pending`() = runComposeUiTest {
        setContent {
            Page {
                Column {
                    OwnerLine("sent", testLook(), Recorder().calls(), who = "You")
                    OwnerLine("waiting", testLook(), Recorder().calls(), who = "You", pending = true)
                }
            }
        }
        assertEquals(Paint.ink, textNode("sent").layout()!!.layoutInput.style.color)
        assertEquals(Paint.muted, textNode("waiting").layout()!!.layoutInput.style.color)
    }

    @Test
    fun `files, words, status, note and below are in their places`() = runComposeUiTest {
        setContent {
            Page(width = 360.dp) {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    OwnerLine(
                        "high", testLook(), Recorder().calls(), who = "You", lead = "/effort",
                        status = "Queued", note = "Taken next turn",
                        files = { BasicText("picture.png", Modifier.testTag("files")) },
                        below = { BasicText("command output", Modifier.testTag("below")) },
                    )
                }
            }
        }
        val files = onNodeWithTag("files").bounds()
        val words = textNode("/effort high")
        val status = textNode("Queued").boundsInRoot
        val note = textNode("Taken next turn").boundsInRoot
        val below = onNodeWithTag("below").bounds()
        val w = words.boundsInRoot
        assertEquals(px(8.dp), w.top - files.bottom, 1f)
        assertEquals(px(4.dp), status.top - w.bottom, 1f)
        assertEquals(px(2.dp), note.top - status.bottom, 1f)
        assertEquals(px(8.dp + 4.dp), below.top - note.bottom, 1f)
        for (left in listOf(files.left, status.left, note.left, below.left)) assertEquals(w.left, left, 0.5f)
        assertEquals(Paint.faint, textNode("Queued").layout()!!.layoutInput.style.color)
        assertEquals(testLook().small.fontSize, textNode("Taken next turn").layout()!!.layoutInput.style.fontSize)
        val img = onNodeWithTag("page").captureToImage().toPixelMap()
        assertTrue(near(img[2, below.center.y.roundToInt()], Paint.page), "below sits outside the band")
        val text = words.layout()!!.layoutInput.text
        val lead = text.spanStyles.first { text.substring(it.start, it.end) == "/effort" }.item
        assertEquals(Paint.accent, lead.color)
        assertEquals(FontWeight.Bold, lead.fontWeight)
    }

    @Test
    fun `a lead alone has no space after it`() = runComposeUiTest {
        setContent { Page { OwnerLine("", testLook(), Recorder().calls(), who = "You", lead = "/compact") } }
        textNode("/compact")
    }

    @Test
    fun `links off draws the user's words as written`() = runComposeUiTest {
        setContent { Page { OwnerLine("see https://a.org/x", testLook(), Recorder().calls(), who = "You", links = false) } }
        assertEquals(emptyList(), textNode("see https://a.org/x").layout()!!.layoutInput.text.links())
    }

    @Test
    fun `the mark is drawn bold in ownerMark and the host can change it`() = runComposeUiTest {
        var mark by mutableStateOf(">")
        setContent {
            Page { OwnerLine("ls -la", testLook(), Recorder().calls(), who = "You", mark = mark) }
        }
        val area = withDescription("You").boundsInRoot
        val first = onNodeWithTag("page").captureToImage().toPixelMap()
        assertTrue(first.count(area, Paint.ownerMark) > 0)
        mark = "!"
        waitForIdle()
        val second = onNodeWithTag("page").captureToImage().toPixelMap()
        assertTrue(second.count(area, Paint.ownerMark) > 0)
        var differ = 0
        for (x in area.left.roundToInt() until area.right.roundToInt())
            for (y in area.top.roundToInt() until area.bottom.roundToInt())
                if (first[x, y] != second[x, y]) differ++
        assertTrue(differ > 0, "the mark changed")
        assertEquals(area.right, withDescription("You").boundsInRoot.right, 0.5f)
    }

    @Test
    fun `spoken replaces what the words, status and note say`() = runComposeUiTest {
        setContent {
            Page {
                OwnerLine(
                    "high", testLook(), Recorder().calls(), who = "You", lead = "/effort", status = "Queued",
                    spoken = "Effort set to high",
                    files = { BasicText("picture.png") },
                )
            }
        }
        withDescription("Effort set to high")
        assertTrue(saidTexts().none { it.shownText() == "/effort high" || it.shownText() == "Queued" })
        assertTrue(texts().any { it.shownText() == "/effort high" }, "still drawn")
        textNode("picture.png")
    }

    @Test
    fun `who is said for each row's mark`() = runComposeUiTest {
        setContent {
            Page {
                Column {
                    OwnerLine("hi", testLook(), Recorder().calls(), who = "You")
                    ReplyLine("hello", testLook(), Recorder().calls(), who = "Claude")
                    ToolLine("Read", "a.kt", testLook())
                }
            }
        }
        withDescription("You")
        withDescription("Claude")
        val described = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription), useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertEquals(2, described.size, "the tool row's mark says nothing")
    }

    @Test
    fun `the reply's mark is ink when whole and accent while streaming`() = runComposeUiTest {
        var streaming by mutableStateOf(false)
        setContent { Page { ReplyLine("hello", testLook(still = true), Recorder().calls(), who = "Claude", streaming = streaming) } }
        val area = withDescription("Claude").boundsInRoot
        assertTrue(onNodeWithTag("page").captureToImage().toPixelMap().count(area, Paint.ink) > 0)
        streaming = true
        waitForIdle()
        val img = onNodeWithTag("page").captureToImage().toPixelMap()
        assertTrue(img.count(area, Paint.accent) > 0)
        assertEquals(0, img.count(area, Paint.ink))
    }

    @Test
    fun `a streaming reply's mark blinks unless the look is still`() = runComposeUiTest {
        var still by mutableStateOf(false)
        mainClock.autoAdvance = false
        setContent { Page { ReplyLine("hello", testLook(still = still), Recorder().calls(), who = "Claude", streaming = true) } }
        mainClock.advanceTimeBy(100)
        val area = withDescription("Claude").boundsInRoot
        val on = onNodeWithTag("page").captureToImage().toPixelMap().count(area, Paint.accent)
        mainClock.advanceTimeBy(500)
        val off = onNodeWithTag("page").captureToImage().toPixelMap().count(area, Paint.accent)
        assertTrue(on > 0)
        assertEquals(0, off)
        still = true
        mainClock.advanceTimeBy(100)
        val a = onNodeWithTag("page").captureToImage().toPixelMap().count(area, Paint.accent)
        mainClock.advanceTimeBy(500)
        val b = onNodeWithTag("page").captureToImage().toPixelMap().count(area, Paint.accent)
        assertTrue(a > 0 && b > 0)
    }

    @Test
    fun `below sits under the reply's body, aligned with it, 8 dp above`() = runComposeUiTest {
        setContent {
            Page { ReplyLine("hello", testLook(), Recorder().calls(), who = "Claude", below = { BasicText("buttons", Modifier.testTag("b")) }) }
        }
        val body = textNode("hello").boundsInRoot
        val below = onNodeWithTag("b").bounds()
        assertEquals(body.left, below.left, 0.5f)
        assertEquals(px(8.dp), below.top - body.bottom, 1f)
    }

    private fun selectedPixels(selectable: Boolean): Int {
        var n = 0
        runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalTextSelectionColors provides TextSelectionColors(Color.Yellow, Color(0xFFFFFF00))) {
                    Page { ReplyLine("select these words please", testLook(), Recorder().calls(), who = "Claude", selectable = selectable) }
                }
            }
            val node = textNode("select these words please")
            onNode(SemanticsMatcher("words") { it.id == node.id }, useUnmergedTree = true).performMouseInput {
                moveTo(centerLeft.copy(x = 2f))
                press()
                moveTo(centerRight.copy(x = width - 2f))
                release()
            }
            waitForIdle()
            n = onNodeWithTag("page").captureToImage().toPixelMap().count(node.boundsInRoot, Color(0xFFFFFF00))
        }
        return n
    }

    @Test
    fun `a selectable reply selects its words with a drag and one that is not does not`() {
        assertTrue(selectedPixels(true) > 0)
        assertEquals(0, selectedPixels(false))
    }

    @Test
    fun `a tool row with a detail reads as a call`() = runComposeUiTest {
        setContent { Page { ToolLine("Read", "src/parser.ts", testLook()) } }
        val node = textNode("Read(src/parser.ts)")
        val text = node.layout()!!.layoutInput.text
        val name = text.spanStyles.first { text.substring(it.start, it.end) == "Read" }.item
        assertEquals(FontWeight.Bold, name.fontWeight)
        assertEquals(Paint.ink, name.color)
        val detail = text.spanStyles.first { text.substring(it.start, it.end) == "(src/parser.ts)" }.item
        assertEquals(Paint.muted, detail.color)
        assertEquals(testLook().small.fontSize, node.layout()!!.layoutInput.style.fontSize)
        assertTrue(onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `a tool row with no detail is its name alone`() = runComposeUiTest {
        setContent {
            Page {
                Column {
                    ToolLine("Plan", null, testLook())
                    ToolLine("Think", "  ", testLook())
                }
            }
        }
        textNode("Plan")
        textNode("Think")
    }

    @Test
    fun `a tool row that isn't a call has its detail after a space`() = runComposeUiTest {
        setContent { Page { ToolLine("Used 3 tools", "Read ×3 · Bash ×2", testLook(), call = false) } }
        textNode("Used 3 tools Read ×3 · Bash ×2")
    }

    @Test
    fun `a failed tool row is in danger and says its state`() = runComposeUiTest {
        setContent { Page { ToolLine("Bash", "make test", testLook(), state = ToolState.Failed, stateWords = "Failed") } }
        val node = textNode("Bash(make test)")
        val text = node.layout()!!.layoutInput.text
        assertEquals(Paint.danger, text.spanStyles.first { text.substring(it.start, it.end) == "Bash" }.item.color)
        val row = onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Failed"))
        row.assertExists()
        val area = node.boundsInRoot.copy(left = 0f, right = node.boundsInRoot.left)
        val img = onNodeWithTag("page").captureToImage().toPixelMap()
        assertTrue(img.count(area, Paint.danger) > 0, "a danger mark")
        assertEquals(0, img.count(area, Paint.accent))
    }

    @Test
    fun `a running tool row's mark blinks in accent unless still`() = runComposeUiTest {
        var still by mutableStateOf(false)
        mainClock.autoAdvance = false
        setContent { Page { ToolLine("Bash", "sleep 5", testLook(still = still), state = ToolState.Running, stateWords = "Running") } }
        mainClock.advanceTimeBy(100)
        val node = textNode("Bash(sleep 5)")
        val area = node.boundsInRoot.copy(left = 0f, right = node.boundsInRoot.left)
        val on = onNodeWithTag("page").captureToImage().toPixelMap().count(area, Paint.accent)
        mainClock.advanceTimeBy(500)
        val off = onNodeWithTag("page").captureToImage().toPixelMap().count(area, Paint.accent)
        assertTrue(on > 0)
        assertEquals(0, off)
        still = true
        mainClock.advanceTimeBy(600)
        assertTrue(onNodeWithTag("page").captureToImage().toPixelMap().count(area, Paint.accent) > 0)
        onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Running")).assertExists()
    }

    @Test
    fun `a tappable tool row is one button with its label, at least 32 dp, called once a tap`() = runComposeUiTest {
        var taps = 0
        setContent {
            Page { ToolLine("Read", "src/parser.ts", testLook(), onClick = { taps++ }, clickLabel = "Open file") }
        }
        val button = onNode(hasClickAction())
        val node = button.fetchSemanticsNode()
        assertEquals(Role.Button, node.config.getOrNull(SemanticsProperties.Role))
        assertEquals("Open file", node.config[SemanticsActions.OnClick].label)
        assertTrue(node.boundsInRoot.height >= px(32.dp) - 0.5f)
        assertEquals("Read(src/parser.ts)", node.config[SemanticsProperties.Text].joinToString { it.text })
        button.performClick()
        waitForIdle()
        assertEquals(1, taps)
        val text = textNode("Read(src/parser.ts)").layout()!!.layoutInput.text
        assertEquals(Paint.ink, text.spanStyles.first { text.substring(it.start, it.end) == "(src/parser.ts)" }.item.color)
        val words = textNode("Read(src/parser.ts)").boundsInRoot
        assertEquals(node.boundsInRoot.center.y, words.center.y, 1f)
    }

    @Test
    fun `a tool row that can't be tapped is at least 32 dp and a tap on its words is its own`() = runComposeUiTest {
        var taps = 0
        setContent {
            Page {
                Column {
                    ToolLine("Read", "a.kt", testLook(), onClick = { taps++ }, clickLabel = "Open file")
                    ToolLine("Plan", null, testLook())
                }
            }
        }
        val first = onNode(hasClickAction()).bounds()
        val second = onNode(androidx.compose.ui.test.hasText("Plan")).bounds()
        assertTrue(first.height >= px(32.dp) - 0.5f)
        assertTrue(second.height >= px(32.dp) - 0.5f, "the second row is ${second.height} px tall")
        // Its words are centred in its line, as a tappable row's are.
        val words = textNode("Plan").boundsInRoot
        assertEquals(second.center.y, words.center.y, 1f)
        val page = onNodeWithTag("page").bounds().topLeft
        onNodeWithTag("page").performTouchInput { click(words.center - page) }
        waitForIdle()
        assertEquals(0, taps)
        // A tap on the first row still opens it, once.
        onNodeWithTag("page").performTouchInput { click(first.center - page) }
        waitForIdle()
        assertEquals(1, taps)
    }

    @Test
    fun `a tool row's notes in each tone and its children sit under its words`() = runComposeUiTest {
        setContent {
            Page {
                Column {
                    ToolLine("Bash", "make", testLook(), note = "compiling 3 of 9")
                    ToolLine(
                        "Bash", "make test", testLook(), state = ToolState.Failed, note = "error: no rule to make target",
                        noteTone = NoteTone.Danger,
                        children = { BasicText("child", Modifier.testTag("child")) },
                        below = { BasicText("below", Modifier.testTag("below")) },
                    )
                }
            }
        }
        val quiet = textNode("compiling 3 of 9")
        val danger = textNode("error: no rule to make target")
        assertEquals(Paint.faint, quiet.layout()!!.layoutInput.style.color)
        assertEquals(Paint.danger, danger.layout()!!.layoutInput.style.color)
        val words = textNode("Bash(make test)").boundsInRoot
        // The note sits 2 dp under the row's line (mark and words, at least 32 dp tall).
        val line = onNode(androidx.compose.ui.test.hasText("Bash(make test)")).bounds()
        assertTrue(line.height >= px(32.dp) - 0.5f)
        assertEquals(words.left, danger.boundsInRoot.left, 0.5f)
        assertEquals(px(2.dp), danger.boundsInRoot.top - line.bottom, 1f)
        val child = onNodeWithTag("child").bounds()
        assertEquals(words.left, child.left, 0.5f)
        assertEquals(px(6.dp), child.top - danger.boundsInRoot.bottom, 1f)
        val below = onNodeWithTag("below").bounds()
        assertEquals(words.left, below.left, 0.5f)
        assertEquals(px(8.dp), below.top - child.bottom, 1f)
    }

    @Test
    fun `a tool row's long path and error wrap and are never cut off`() = runComposeUiTest {
        val path = "/home/me/projects/nebrio/app/src/main/kotlin/nebrio/reply/ui/SomeVeryLongFileNameThatGoesOn.kt"
        setContent { Page(width = 260.dp) { ToolLine("Read", path, testLook(), note = "error: $path could not be read, permission denied") } }
        val node = textNode("Read($path)")
        assertTrue(node.layout()!!.lineCount > 1)
        assertFalse(node.layout()!!.didOverflowHeight)
        assertTrue(node.layout()!!.getLineRight(0) <= node.layout()!!.size.width + 0.5f)
        assertNull(node.layout()!!.layoutInput.overflow.takeIf { it != androidx.compose.ui.text.style.TextOverflow.Clip })
    }

    @Test
    fun `a link inside a selectable reply still opens on a tap`() = runComposeUiTest {
        val rec = Recorder()
        setContent { Page { ReplyLine("see https://a.org/x now", testLook(), rec.calls(), who = "Claude") } }
        val node = textNode("see https://a.org/x now")
        val at = node.layout()!!.getBoundingBox(6).center
        onNode(SemanticsMatcher("words") { it.id == node.id }, useUnmergedTree = true)
            .performTouchInput { click(at) }
        waitForIdle()
        assertEquals(listOf("https://a.org/x"), rec.opened)
        assertEquals(emptyList(), rec.files)
    }
}
