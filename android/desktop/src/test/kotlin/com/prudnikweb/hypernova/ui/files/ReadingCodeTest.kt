package com.prudnikweb.hypernova.ui.files

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.prudnikweb.hypernova.data.files.FetchResult
import com.prudnikweb.hypernova.data.files.FileTransfer
import com.prudnikweb.hypernova.data.files.OpenedFile
import org.junit.Rule
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Change 4: colours, pinching the text's size, and the choice between wrapping long lines and keeping them whole. */
class ReadingCodeTest {
    @get:Rule
    val rule = createComposeRule()

    private val folder = Files.createTempDirectory("readingcode").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private lateinit var state: FileViewState

    // The host: it keeps the zoom and the wrap choice, and passes them straight back.
    private var look by mutableStateOf(testLook)
    private var zoom by mutableStateOf(1f)
    private var wrap by mutableStateOf(true)
    private val zoomCalls = mutableListOf<Float>()
    private val wrapCalls = mutableListOf<Boolean>()
    private var colourCalls = 0

    private val red = Color(0xFFCC0000)
    private val colourVal: (String) -> AnnotatedString = { line ->
        colourCalls++
        buildAnnotatedString {
            append(line)
            val i = line.indexOf("val")
            if (i >= 0) addStyle(SpanStyle(color = red), i, i + 3)
        }
    }

    private val readingRows: (String) -> (LazyListScope.() -> Unit) = { { items(100) { i -> BasicText("Reading item $i") } } }

    private fun show(
        path: String,
        read: Result<OpenedFile>?,
        colourLine: ((String) -> AnnotatedString)? = null,
        pinch: Boolean = true,
        switch: Boolean = true,
        width: Dp = 400.dp,
        decode: suspend (ByteArray) -> ImageBitmap? = { null },
        onOpenAsPage: (() -> Unit)? = null,
        wait: Boolean = true,
    ) {
        val transfer = FileTransfer(scope, path.substringAfterLast('/'), null, folder, { target, _, _, onProgress ->
            target.writeText("copy"); onProgress(4, 4); Result.success(FetchResult(4, null))
        })
        val gate = kotlinx.coroutines.CompletableDeferred<Result<OpenedFile>>()
        if (read != null) gate.complete(read)
        rule.setContent {
            state = rememberFileViewState(path, { gate.await() }, decode, readingRows, transfer)
            FileView(
                state, transfer, look, TroubleSteps(), null,
                onHandOff = { _, _ -> }, onOpenSaved = {}, onClearNote = {},
                onOpenAsPage = onOpenAsPage, onOpenOther = null,
                modifier = Modifier.size(width, 600.dp),
                colourLine = colourLine,
                textZoom = zoom,
                onTextZoom = if (pinch) { z -> zoomCalls += z; zoom = z } else null,
                wrap = wrap,
                onWrap = if (switch) { w -> wrapCalls += w; wrap = w } else null,
            )
        }
        if (wait) rule.waitUntil(5_000) { state.content !is FileContent.Opening }
        rule.waitForIdle()
    }

    private fun text(s: String, viewOnly: Boolean = false) = Result.success(OpenedFile(s.toByteArray(), "text/plain", viewOnly))

    private fun node(text: String) = rule.onNodeWithText(text, useUnmergedTree = true)
    private fun SemanticsNodeInteraction.bounds() = getBoundsInRoot()
    private fun SemanticsNodeInteraction.height() = bounds().let { it.bottom - it.top }
    private fun SemanticsNodeInteraction.width() = bounds().let { it.right - it.left }

    /** The node's real place and size, not clipped by its parents, in dp. */
    private fun SemanticsNodeInteraction.unclipped(): Rect {
        val n = fetchSemanticsNode()
        val d = rule.density.density
        val x = n.positionInRoot.x / d
        val y = n.positionInRoot.y / d
        return Rect(x, y, x + n.size.width / d, y + n.size.height / d)
    }

    private fun near(expected: Float, actual: Float, tolerance: Float, what: String) =
        assertTrue(abs(expected - actual) <= tolerance, "$what: expected about $expected, was $actual")

    private fun overlap(a: DpRect, b: DpRect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    private fun list() = rule.onNodeWithTag(SourceListTag)

    // Colours

    @Test
    fun aColouredLineCarriesTheHostsSpansAndThePlainPartsRemain() {
        show("/p/a.kt", text("val x = 1\nprintln(x)"), colourLine = colourVal)
        val line = node("val x = 1").fetchSemanticsNode().config[SemanticsProperties.Text].single()
        assertEquals("val x = 1", line.text)
        assertEquals(1, line.spanStyles.size)
        val span = line.spanStyles.single()
        assertEquals(red, span.item.color)
        assertEquals(0, span.start)
        assertEquals(3, span.end)
        val plain = node("println(x)").fetchSemanticsNode().config[SemanticsProperties.Text].single()
        assertTrue(plain.spanStyles.isEmpty())
        // The numbers aren't coloured.
        for (n in listOf("1", "2")) {
            assertTrue(node(n).fetchSemanticsNode().config[SemanticsProperties.Text].single().spanStyles.isEmpty())
        }
    }

    @Test
    fun colourIsAskedOnlyForLinesBeingDrawn() {
        val body = (1..5_000).joinToString("\n") { "val line$it = $it" }
        show("/p/big.kt", text(body), colourLine = colourVal)
        assertTrue(colourCalls in 1..200, "colourLine was called $colourCalls times for 5,000 lines")
    }

    @Test
    fun colourIsTheTabbedLine() {
        val seen = mutableListOf<String>()
        show("/p/a.kt", text("\tval y"), colourLine = { seen += it; AnnotatedString(it) })
        assertEquals("    val y", seen.first())
        node("    val y").assertExists()
    }

    @Test
    fun colourIsNeverAskedForReading() {
        show("/p/notes.md", text("# val\nval it"), colourLine = colourVal)
        rule.onNodeWithText("Reading").performClick()
        rule.waitForIdle()
        colourCalls = 0
        rule.onNodeWithTag(ReadingListTag).performScrollToIndex(60)
        rule.waitForIdle()
        node("Reading item 60").assertExists()
        assertEquals(0, colourCalls)
        assertTrue(node("Reading item 60").fetchSemanticsNode().config[SemanticsProperties.Text].single().spanStyles.isEmpty())
    }

    @Test
    fun withoutColourLinesArePlain() {
        show("/p/a.kt", text("val x = 1"))
        assertTrue(node("val x = 1").fetchSemanticsNode().config[SemanticsProperties.Text].single().spanStyles.isEmpty())
    }

    // Zoom

    @Test
    fun zoomScalesTheTextAndNothingElse() {
        show("/p/notes.md", text("hello\nworld"), onOpenAsPage = {})
        val line1 = node("hello").height()
        val number1 = node("1").width()
        val source1 = rule.onNodeWithText("Source").bounds()
        val switch1 = rule.onNodeWithText("Wrap lines: on").bounds()
        val page1 = rule.onNodeWithText("View as a web page").bounds()
        zoom = 1.5f
        rule.waitForIdle()
        near(1.5f, node("hello").height() / line1, 0.1f, "source line's height")
        near(1.5f, node("1").width() / number1, 0.15f, "number's width")
        assertEquals(source1, rule.onNodeWithText("Source").bounds())
        assertEquals(switch1, rule.onNodeWithText("Wrap lines: on").bounds())
        assertEquals(page1, rule.onNodeWithText("View as a web page").bounds())
        // The numbers still start at the side margin; dp spaces don't scale.
        near(16f, node("1").bounds().left.value, 0.6f, "number's start")

        rule.onNodeWithText("Reading").performClick()
        rule.waitForIdle()
        val row15 = node("Reading item 0").height()
        zoom = 1f
        rule.waitForIdle()
        near(1.5f, row15 / node("Reading item 0").height(), 0.1f, "reading row's height")
        assertEquals(source1, rule.onNodeWithText("Source").bounds())
    }

    @Test
    fun anIncomingZoomIsClamped() {
        show("/p/a.txt", text("hello"))
        val at1 = node("hello").height()
        zoom = 0.2f
        rule.waitForIdle()
        near(0.7f, node("hello").height() / at1, 0.08f, "0.2 shows as 0.7")
        zoom = 5f
        rule.waitForIdle()
        near(2f, node("hello").height() / at1, 0.1f, "5 shows as 2")
        zoom = Float.NaN
        rule.waitForIdle()
        near(1f, node("hello").height() / at1, 0.02f, "NaN shows as 1")
    }

    @Test
    fun theFirstLineInViewStaysFirstAsTheSizeChanges() {
        show("/p/a.txt", text((1..300).joinToString("\n") { "Line $it" }))
        list().performScrollToIndex(80)
        rule.waitForIdle()
        zoom = 1.8f
        rule.waitForIdle()
        assertEquals(80, state.sourceList.firstVisibleItemIndex)
        zoom = 0.7f
        rule.waitForIdle()
        assertEquals(80, state.sourceList.firstVisibleItemIndex)
    }

    // Pinch

    @Test
    fun pinchOutGrowsTheTextLiveAndReportsOnceAfterLifting() {
        show("/p/a.txt", text((1..50).joinToString("\n") { "Line $it" }))
        val before = node("Line 1").height()
        list().performTouchInput {
            down(0, center - Offset(40f, 0f))
            down(1, center + Offset(40f, 0f))
            updatePointerTo(0, center - Offset(60f, 0f))
            updatePointerTo(1, center + Offset(60f, 0f))
            move()
        }
        rule.waitForIdle()
        assertTrue(node("Line 1").height() > before * 1.3f, "bigger while the fingers are down")
        assertTrue(zoomCalls.isEmpty(), "not reported while the fingers are down")
        assertEquals(0, state.sourceList.firstVisibleItemIndex, "two fingers don't scroll")
        list().performTouchInput { up(0); up(1) }
        rule.waitForIdle()
        assertEquals(1, zoomCalls.size)
        val reported = zoomCalls.single()
        assertTrue(reported > 1f && reported <= 2f, "reported $reported")
        assertEquals(reported, Math.round(reported * 100f) / 100f, "rounded to two places")
        near(1.5f, reported, 0.05f, "follows the fingers' distance")
        near(reported, node("Line 1").height() / before, 0.1f, "the host's value shows afterwards")
    }

    @Test
    fun aPinchStopsAtEitherEnd() {
        show("/p/a.txt", text("hello"))
        list().performTouchInput {
            pinch(center - Offset(10f, 0f), center - Offset(180f, 0f), center + Offset(10f, 0f), center + Offset(180f, 0f))
        }
        rule.waitForIdle()
        assertEquals(listOf(2f), zoomCalls)
        list().performTouchInput {
            pinch(center - Offset(180f, 0f), center - Offset(5f, 0f), center + Offset(180f, 0f), center + Offset(5f, 0f))
        }
        rule.waitForIdle()
        assertEquals(listOf(2f, 0.7f), zoomCalls)
    }

    @Test
    fun oneFingerScrollsAndNeverZooms() {
        show("/p/a.txt", text((1..300).joinToString("\n") { "Line $it" }))
        list().performTouchInput { swipeUp() }
        rule.waitForIdle()
        assertTrue(state.sourceList.firstVisibleItemIndex > 0)
        assertTrue(zoomCalls.isEmpty())
    }

    private fun twoFingerTap(holdMs: Long = 50) {
        list().performTouchInput {
            down(0, center - Offset(40f, 0f))
            down(1, center + Offset(40f, 0f))
            advanceEventTime(holdMs)
            up(0)
            up(1)
        }
    }

    @Test
    fun aTwoFingerDoubleTapResetsTheZoom() {
        zoom = 1.6f
        show("/p/a.txt", text("hello"))
        twoFingerTap()
        list().performTouchInput { advanceEventTime(100) }
        twoFingerTap()
        rule.waitForIdle()
        assertEquals(listOf(1f), zoomCalls)
        assertEquals(1f, zoom)
    }

    @Test
    fun aSingleTwoFingerTapDoesNothing() {
        zoom = 1.6f
        show("/p/a.txt", text("hello"))
        twoFingerTap()
        rule.waitForIdle()
        assertTrue(zoomCalls.isEmpty())
        // Two slow taps aren't a double tap either.
        twoFingerTap(holdMs = 400)
        list().performTouchInput { advanceEventTime(100) }
        twoFingerTap(holdMs = 400)
        rule.waitForIdle()
        assertTrue(zoomCalls.isEmpty())
    }

    @Test
    fun withoutOnTextZoomAPinchChangesNothing() {
        show("/p/a.txt", text("hello"), pinch = false)
        val before = node("hello").height()
        list().performTouchInput {
            pinch(center - Offset(10f, 0f), center - Offset(150f, 0f), center + Offset(10f, 0f), center + Offset(150f, 0f))
        }
        rule.waitForIdle()
        assertEquals(before, node("hello").height())
        assertTrue(zoomCalls.isEmpty())
    }

    @Test
    fun aPicturesPinchIsUnchanged() {
        show("/p/photo.png", Result.success(OpenedFile(byteArrayOf(1), "image/png", false)), decode = { ImageBitmap(40, 40) })
        rule.onNodeWithTag(PictureTag, useUnmergedTree = true).performTouchInput {
            pinch(center - Offset(10f, 0f), center - Offset(150f, 0f), center + Offset(10f, 0f), center + Offset(150f, 0f))
        }
        rule.waitForIdle()
        assertTrue(state.zoom > 1.5f)
        assertTrue(zoomCalls.isEmpty())
    }

    // The Wrap switch

    private val isSwitch = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
    private fun toggled(s: ToggleableState) = SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, s)

    @Test
    fun theSwitchShowsItsStateAndATapAsksForTheOpposite() {
        show("/p/a.txt", text("hello"))
        rule.onNodeWithText("Wrap lines: on").assert(isSwitch).assert(toggled(ToggleableState.On))
        assertTrue(rule.onNodeWithText("Wrap lines: on").height() >= 48.dp)
        rule.onNodeWithText("Wrap lines: on").performClick()
        rule.waitForIdle()
        assertEquals(listOf(false), wrapCalls)
        rule.onNodeWithText("Wrap lines: off").assert(isSwitch).assert(toggled(ToggleableState.Off))
        rule.onNodeWithText("Wrap lines: on").assertDoesNotExist()
        rule.onNodeWithText("Wrap lines: off").performClick()
        rule.waitForIdle()
        assertEquals(listOf(false, true), wrapCalls)
    }

    @Test
    fun noSwitchWithoutOnWrap() {
        show("/p/a.txt", text("hello"), switch = false)
        rule.onNodeWithText("Wrap lines: on").assertDoesNotExist()
        rule.onNodeWithTag(ControlsRowTag).assertDoesNotExist()
    }

    @Test
    fun forMarkdownTheSwitchSitsBesideTheTabsAndGoesOnReading() {
        show("/p/notes.md", text("# Hi"))
        val reading = rule.onNodeWithText("Reading").bounds()
        val switch = rule.onNodeWithText("Wrap lines: on").bounds()
        assertTrue(switch.left >= reading.right, "the switch is after the tabs")
        assertTrue(switch.top < reading.bottom && reading.top < switch.bottom, "on the same line")
        near(400f - 16f, node("Wrap lines: on").bounds().right.value, 0.6f, "at the end")
        rule.onNodeWithText("Reading").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Wrap lines: on").assertDoesNotExist()
        rule.onNodeWithText("Source").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Wrap lines: on").assertExists()
    }

    @Test
    fun noSwitchForAPictureNoPreviewAProblemOrWhileOpening() {
        show("/p/photo.png", Result.success(OpenedFile(byteArrayOf(1), "image/png", false)), decode = { ImageBitmap(4, 4) })
        rule.onNodeWithText("Wrap lines: on").assertDoesNotExist()
    }

    @Test
    fun noSwitchForNoPreview() {
        show("/p/blob", Result.success(OpenedFile(byteArrayOf(1, 0), null, false)))
        rule.onNodeWithText("No preview for this file").assertExists()
        rule.onNodeWithText("Wrap lines: on").assertDoesNotExist()
    }

    @Test
    fun noSwitchForAProblem() {
        show("/p/a.txt", Result.failure(refused("nothing_there", 404)))
        rule.onNodeWithText("This file is no longer there").assertExists()
        rule.onNodeWithText("Wrap lines: on").assertDoesNotExist()
    }

    @Test
    fun noSwitchWhileOpening() {
        show("/p/a.txt", null, wait = false)
        rule.onNodeWithText("Opening…").assertExists()
        rule.onNodeWithText("Wrap lines: on").assertDoesNotExist()
    }

    @Test
    fun atANarrowWidthTheSwitchTakesItsOwnLine() {
        show("/p/notes.md", text("# Hi"), width = 200.dp)
        val source = rule.onNodeWithText("Source").bounds()
        val reading = rule.onNodeWithText("Reading").bounds()
        val switch = rule.onNodeWithText("Wrap lines: on").bounds()
        assertTrue(switch.top >= reading.bottom, "the switch is on a line below the tabs")
        for (tab in listOf(source, reading)) {
            assertFalse(overlap(DpRect(tab.left, tab.top, tab.right, tab.bottom), DpRect(switch.left, switch.top, switch.right, switch.bottom)))
        }
        near(200f - 16f, node("Wrap lines: on").bounds().right.value, 0.6f, "still at the end")
        assertTrue(node("1").bounds().top >= switch.bottom, "the source starts below it")
    }

    @Test
    fun theSwitchsWordsEndAtTheSide() {
        show("/p/a.txt", text("hello"))
        for (side in listOf(12.dp, 24.dp)) {
            look = testLook.copy(side = side)
            rule.waitForIdle()
            near(400f - side.value, node("Wrap lines: on").bounds().right.value, 0.6f, "switch's words at $side")
        }
    }

    // Wrapping off

    private val long = "word ".repeat(80).trim()

    @Test
    fun withWrappingOffALongLineIsOneLineTall() {
        show("/p/a.txt", text("first\n$long"))
        val one = node("first").height()
        assertTrue(node(long).height() > one * 2, "wraps while wrapping is on")
        wrap = false
        rule.waitForIdle()
        assertEquals(one, node(long).height())
    }

    @Test
    fun anEmptyLineKeepsItsHeightWithWrappingOff() {
        wrap = false
        show("/p/a.txt", text("first\n\nthird"))
        assertTrue(node("2").height() > 0.dp)
        val gap = node("3").bounds().top - node("1").bounds().top
        assertTrue(gap >= node("first").height() * 2 - 1.dp)
    }

    @Test
    fun aSidewaysSwipeMovesTheCodeAndNotTheNumbers() {
        wrap = false
        show("/p/a.txt", text("first\n$long"))
        list().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange))
        val number = node("2").bounds()
        val codeBefore = node(long).unclipped().left
        list().performTouchInput { swipeLeft(startX = right - 20f, endX = right - 220f) }
        rule.waitForIdle()
        assertTrue(state.codeShift > 0f)
        assertEquals(number, node("2").bounds())
        assertTrue(node(long).unclipped().left < codeBefore - 50f, "the code moved")
        near(node(long).unclipped().left, node("first").unclipped().left, 0.6f, "all lines move together")
        assertTrue(zoomCalls.isEmpty())
    }

    @Test
    fun scrolledFullyTheLongestLineEndsAtTheSide() {
        wrap = false
        show("/p/a.txt", text("first\n$long\nshort"))
        repeat(12) { list().performTouchInput { swipeLeft() } }
        rule.waitForIdle()
        near(400f - 16f, node(long).unclipped().right, 1.5f, "the longest line's end")
        // The code never draws over the numbers: its window starts after the gap.
        val codeWindow = node(long).bounds()
        assertTrue(codeWindow.left >= node("2").bounds().right + 12.dp - 0.6.dp)
    }

    @Test
    fun aFileWhoseLinesAllFitDoesntScrollSideways() {
        wrap = false
        show("/p/a.txt", text("short\nlines"))
        list().assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.HorizontalScrollAxisRange))
        val before = node("short").unclipped().left
        list().performTouchInput { swipeLeft() }
        rule.waitForIdle()
        assertEquals(0f, state.codeShift)
        assertEquals(before, node("short").unclipped().left)
    }

    @Test
    fun thePlaceIsKeptAcrossReadingAndBack() {
        wrap = false
        show("/p/notes.md", text("# Title\n$long"))
        list().performTouchInput { swipeLeft(startX = right - 20f, endX = right - 220f) }
        rule.waitForIdle()
        val shift = state.codeShift
        val left = node(long).unclipped().left
        assertTrue(shift > 0f)
        rule.onNodeWithText("Reading").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Source").performClick()
        rule.waitForIdle()
        assertEquals(shift, state.codeShift)
        assertEquals(left, node(long).unclipped().left)
    }

    @Test
    fun aVerticalSwipeStillScrollsTheLines() {
        wrap = false
        show("/p/a.txt", text((1..300).joinToString("\n") { "Line $it $long" }))
        list().performTouchInput { swipeUp() }
        rule.waitForIdle()
        assertTrue(state.sourceList.firstVisibleItemIndex > 0)
        assertEquals(0f, state.codeShift)
    }

    @Test
    fun turningWrapOnAndOffAgainStartsAtZeroAndZoomClampsThePlace() {
        wrap = false
        show("/p/a.txt", text("first\n$long"))
        repeat(12) { list().performTouchInput { swipeLeft() } }
        rule.waitForIdle()
        val full = state.codeShift
        assertTrue(full > 0f)
        // Smaller text needs less room, so the place is clamped into the new range.
        zoom = 0.7f
        rule.waitForIdle()
        assertTrue(state.codeShift < full)
        near(400f - 16f, node(long).unclipped().right, 1.5f, "still at the end after zooming out")
        wrap = true
        rule.waitForIdle()
        wrap = false
        rule.waitForIdle()
        assertEquals(0f, state.codeShift)
    }
}
