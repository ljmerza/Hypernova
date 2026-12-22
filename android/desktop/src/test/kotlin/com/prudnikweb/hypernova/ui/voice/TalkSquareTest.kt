@file:Suppress("DEPRECATION")

package com.prudnikweb.hypernova.ui.voice

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.voice.BoxVoice
import com.prudnikweb.hypernova.data.voice.FakeDelays
import com.prudnikweb.hypernova.data.voice.FakeHearing
import com.prudnikweb.hypernova.data.voice.FakeMemory
import com.prudnikweb.hypernova.data.voice.HearingPhase
import com.prudnikweb.hypernova.data.voice.KeyInput
import com.prudnikweb.hypernova.data.voice.TalkNote
import org.junit.Rule
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Change 7: with `TalkLook.square`, the panel, its buttons, the note, its button and its dot are drawn
 * with square corners; without it, rounded as before. Drawn at 4 px per dp, on a magenta stage, so a
 * corner's pixels are clearly inside or outside a rounded shape.
 */
class TalkSquareTest {
    @get:Rule val rule = createComposeRule()

    private val behind = Color(0xFFFF00FF)
    private val scale = 4f

    private val delays = FakeDelays()
    private val hearings = mutableListOf<FakeHearing>()
    private var box = "Hi"
    private val sends = mutableListOf<String>()
    private val voice = BoxVoice(FakeMemory(firstTipShown = true), delays) { rule.mainClock.currentTime }.apply {
        boxText = { box }
        setBoxText = { box = it }
        sendBox = { sends += box }
        micAllowed = { true }
        speechAvailable = true
        startHearing = { FakeHearing(rule.mainClock.currentTime).also { hearings += it } }
    }
    private val keyboard = object : SoftwareKeyboardController {
        override fun show() {}
        override fun hide() {}
    }

    private var square by mutableStateOf(false)
    private var note by mutableStateOf<TalkNote?>(null)

    private fun openMic() = voice.input(KeyInput.ReaderStart(adding = false, micAllowed = true))

    private fun stage(content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(scale),
                LocalSoftwareKeyboardController provides keyboard,
            ) {
                Box(Modifier.testTag("stage").background(behind).padding(8.dp).width(360.dp)) { content() }
            }
        }
    }

    private fun showPanel() = stage { TalkPanel(voice, testLook().copy(square = square), Modifier.testTag("panel")) }
    private fun showNote() = stage { TalkNoteSlot(note, testLook().copy(square = square), {}, {}, {}) }

    private fun image(): PixelMap {
        rule.waitForIdle()
        return rule.onNodeWithTag("stage").captureToImage().toPixelMap()
    }

    private fun stageOrigin(): Offset = rule.onNodeWithTag("stage").fetchSemanticsNode().boundsInRoot.topLeft

    /** [node]'s bounds in the stage's pixels. */
    private fun pixels(r: Rect): Rect = r.translate(-stageOrigin())

    private fun panelBounds() = pixels(rule.onNodeWithTag("panel", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot)

    private fun SemanticsNode.allText(): String =
        config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text } +
            children.joinToString("") { it.allText() }

    private fun buttons(): List<Pair<String, Rect>> =
        rule.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag("panel")), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.allText() to pixels(it.boundsInRoot) }
            .sortedBy { it.second.left }

    /** Whole pixels just inside each corner of [r], [inset] pixels in from both edges. */
    private fun corners(r: Rect, inset: Int): List<Pair<Int, Int>> {
        val l = ceil(r.left).toInt() + inset
        val t = ceil(r.top).toInt() + inset
        val rt = floor(r.right).toInt() - 1 - inset
        val b = floor(r.bottom).toInt() - 1 - inset
        return listOf(l to t, rt to t, l to b, rt to b)
    }

    private fun PixelMap.at(p: Pair<Int, Int>) = this[p.first, p.second]

    // The panel.

    @Test fun aSquarePanelHasSquareCorners() {
        square = true
        openMic()
        showPanel()
        val img = image()
        val panel = panelBounds()
        // A pixel just inside each corner, within the 1 dp (4 px) outline, is the outline's colour.
        for (c in corners(panel, inset = 1)) assertEquals(Line, img.at(c), "outline at $c")
        // Just inside the outline, at each corner, is the panel's fill, not what's behind.
        for (c in corners(panel, inset = 6)) assertEquals(PanelFill, img.at(c), "fill at $c")
    }

    @Test fun aRoundedPanelStillHasRoundedCorners() {
        openMic()
        showPanel()
        val img = image()
        val panel = panelBounds()
        for (c in corners(panel, inset = 1)) assertEquals(behind, img.at(c), "behind at $c")
        for (c in corners(panel, inset = 6)) assertEquals(behind, img.at(c), "behind at $c")
        // The middle of the top edge is still outline.
        assertEquals(Line, img[panel.center.x.toInt(), ceil(panel.top).toInt() + 1])
    }

    // The panel's buttons.

    private fun assertButtonCorners(squareCorners: Boolean) {
        val img = image()
        val row = buttons()
        assertEquals(listOf("Discard", "Edit", "Send it"), row.map { it.first })
        for ((label, r) in row) {
            val outline = if (label == "Send it") Accent else Line
            val midTop = img[r.center.x.toInt(), ceil(r.top).toInt() + 1]
            assertEquals(outline, midTop, "$label outline at the middle of its top")
            for (c in corners(r, inset = 1)) {
                if (squareCorners) assertEquals(outline, img.at(c), "$label outline at $c")
                else assertEquals(PanelFill, img.at(c), "$label panel showing at $c")
            }
            if (label == "Send it") {
                val inside = img[r.center.x.toInt(), ceil(r.top).toInt() + 6]
                assertNotEquals(PanelFill, inside, "Send it is filled")
                for (c in corners(r, inset = 6)) {
                    if (squareCorners) assertEquals(inside, img.at(c), "Send it filled at $c")
                    else assertEquals(PanelFill, img.at(c), "Send it unfilled at $c")
                }
            }
        }
    }

    @Test fun squareButtonsHaveSquareCorners() {
        square = true
        openMic()
        showPanel()
        assertButtonCorners(squareCorners = true)
    }

    @Test fun roundedButtonsStillHaveRoundedCorners() {
        openMic()
        showPanel()
        assertButtonCorners(squareCorners = false)
    }

    @Test fun theButtonsAreTheSameSizeEitherWay() {
        openMic()
        showPanel()
        rule.waitForIdle()
        val rounded = buttons()
        val roundedPanel = panelBounds()
        square = true
        rule.waitForIdle()
        assertEquals(rounded, buttons())
        assertEquals(roundedPanel, panelBounds())
        assertTrue(rounded.all { it.second.height >= 48 * scale - 0.5f }, "48 dp targets: $rounded")
    }

    private fun wobblyTap(label: String) {
        rule.onNodeWithText(label, useUnmergedTree = true).performTouchInput {
            down(center)
            advanceEventTime(30)
            moveBy(Offset(2f, 1f))
            advanceEventTime(30)
            moveBy(Offset(-3f, 2f))
            advanceEventTime(30)
            up()
        }
        rule.waitForIdle()
    }

    @Test fun squareButtonsTakeTapsAsBefore() {
        square = true
        openMic()
        showPanel()
        wobblyTap("Send it")
        rule.runOnIdle { hearings.last().emit(HearingPhase.Finished("there")) }
        rule.waitForIdle()
        assertEquals(listOf("Hi there"), sends)

        openMic()
        rule.waitForIdle()
        wobblyTap("Discard")
        assertTrue(voice.discarded)

        var edits = 0
        voice.editBox = { edits++ }
        openMic()
        rule.waitForIdle()
        wobblyTap("Edit")
        rule.runOnIdle { hearings.last().emit(HearingPhase.Finished("")) }
        rule.waitForIdle()
        assertEquals(1, edits)
        assertEquals(1, sends.size)
    }

    // The note.

    private fun pill(words: String) =
        pixels(rule.onNodeWithText(words).fetchSemanticsNode().boundsInRoot)

    @Test fun aSquareNoteHasSquareCornersAndASquareDot() {
        square = true
        note = TalkNote.FirstTip
        showNote()
        val img = image()
        val r = pill("Hold to speak, or tap once to keep the mic open.")
        for (c in corners(r, inset = 1)) assertEquals(NoteFill, img.at(c), "note fill at $c")
        val dot = dotBounds(r)
        for (c in corners(dot, inset = 0)) assertEquals(Accent, img.at(c), "square dot at $c")
    }

    @Test fun aRoundedNoteStillHasRoundedCornersAndARoundDot() {
        note = TalkNote.FirstTip
        showNote()
        val img = image()
        val r = pill("Hold to speak, or tap once to keep the mic open.")
        for (c in corners(r, inset = 1)) assertEquals(behind, img.at(c), "behind at $c")
        val dot = dotBounds(r)
        assertEquals(Accent, img[dot.center.x.toInt(), dot.center.y.toInt()])
        for (c in corners(dot, inset = 0)) assertEquals(NoteFill, img.at(c), "round dot at $c")
    }

    /** The dot: 6 dp, 14 dp in from the pill's start, centred down it. */
    private fun dotBounds(pill: Rect): Rect {
        val size = 6 * scale
        val left = pill.left + 14 * scale
        val top = pill.center.y - size / 2
        return Rect(left, top, left + size, top + size)
    }

    private fun noteButtonCorners(squareCorners: Boolean) {
        note = TalkNote.MicNeeded(permanentlyOff = false)
        square = squareCorners
        showNote()
        val img = image()
        val r = pixels(rule.onNodeWithText("Turn on").fetchSemanticsNode().boundsInRoot)
        val inside = img[r.center.x.toInt(), ceil(r.top).toInt() + 2]
        assertNotEquals(NoteFill, inside)
        for (c in corners(r, inset = 1)) {
            if (squareCorners) assertEquals(inside, img.at(c), "button fill at $c")
            else assertEquals(NoteFill, img.at(c), "note showing at $c")
        }
        assertTrue(r.height >= 32 * scale - 0.5f)
    }

    @Test fun aSquareNoteButtonHasSquareCorners() = noteButtonCorners(squareCorners = true)

    @Test fun aRoundedNoteButtonStillHasRoundedCorners() = noteButtonCorners(squareCorners = false)

    @Test fun theNoteIsTheSameSizeEitherWay() {
        note = TalkNote.MicNeeded(permanentlyOff = false)
        showNote()
        rule.waitForIdle()
        val words = "Voice typing needs the microphone."
        val before = pill(words) to pixels(rule.onNodeWithText("Turn on").fetchSemanticsNode().boundsInRoot)
        square = true
        rule.waitForIdle()
        assertEquals(before, pill(words) to pixels(rule.onNodeWithText("Turn on").fetchSemanticsNode().boundsInRoot))
    }

    @Test fun squareIsOffUnlessAsked() {
        assertEquals(false, testLook().square)
    }
}
