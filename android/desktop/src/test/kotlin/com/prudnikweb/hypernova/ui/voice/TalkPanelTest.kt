@file:Suppress("DEPRECATION")

package com.prudnikweb.hypernova.ui.voice

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.sp
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.voice.BoxVoice
import com.prudnikweb.hypernova.data.voice.FakeDelays
import com.prudnikweb.hypernova.data.voice.FakeHearing
import com.prudnikweb.hypernova.data.voice.FakeMemory
import com.prudnikweb.hypernova.data.voice.HearingPhase
import com.prudnikweb.hypernova.data.voice.KeyInput
import com.prudnikweb.hypernova.data.voice.KeyPhase
import com.prudnikweb.hypernova.data.voice.TalkLimits
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TalkPanelTest {
    @get:Rule val rule = createComposeRule()

    private val delays = FakeDelays()
    private val hearings = mutableListOf<FakeHearing>()
    private var box = ""
    private val sends = mutableListOf<String>()
    /** Where the next hearing says it started, relative to now. */
    private var startedAgoMs = 0L
    private val voice = BoxVoice(FakeMemory(firstTipShown = true), delays) { rule.mainClock.currentTime }.apply {
        boxText = { box }
        setBoxText = { box = it }
        sendBox = { sends += box }
        micAllowed = { true }
        speechAvailable = true
        startHearing = { FakeHearing(rule.mainClock.currentTime - startedAgoMs).also { hearings += it } }
    }
    private val hearing get() = hearings.last()

    private fun text(t: String, substring: Boolean = false) = rule.onNodeWithText(t, substring = substring, useUnmergedTree = true)

    /** Records, in order, keyboard hides and sends. */
    private val events = mutableListOf<String>()
    private var keyboardShown = true
    private val keyboard = object : SoftwareKeyboardController {
        override fun show() { keyboardShown = true; events += "show" }
        override fun hide() { keyboardShown = false; events += "hide:${hearings.lastOrNull()?.wrapUps}" }
    }

    private fun holding() = voice.input(KeyInput.Touch(rule.mainClock.currentTime, false, true, true, true))
    private fun openMic() = voice.input(KeyInput.ReaderStart(adding = false, micAllowed = true))

    private fun showPanel(tight: Boolean = false, solid: Boolean = false, rtl: Boolean = false, reduced: Boolean = false) {
        rule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                LocalSoftwareKeyboardController provides keyboard,
            ) {
                Box(Modifier.width(360.dp)) {
                    TalkPanel(voice, testLook(reduced), Modifier.testTag("panel"), tight = tight, solid = solid)
                }
            }
        }
    }

    @Test fun statusWords() {
        holding()
        showPanel()
        text("Hearing you").assertExists()
        rule.runOnIdle { voice.input(KeyInput.Slide(100f)) }
        text("Release to discard").assertExists()
        rule.runOnIdle {
            voice.input(KeyInput.Slide(10f))
            voice.input(KeyInput.Lift(rule.mainClock.currentTime))
        }
        assertTrue(voice.openMic)
        text("Mic open").assertExists()
    }

    @Test fun placeholderThenFirmAndTentativeWords() {
        holding()
        showPanel()
        text("Go ahead…").assertExists()
        rule.runOnIdle { hearing.emit(HearingPhase.Capturing("", "")) }
        text("Go ahead…").assertExists()
        rule.runOnIdle { hearing.emit(HearingPhase.Capturing("Hello there.", "How are")) }
        text("Go ahead…").assertDoesNotExist()
        val node = text("Hello there. How are").fetchSemanticsNode()
        val shown = node.config[SemanticsProperties.Text].first()
        val colors = shown.spanStyles.associate { shown.text.substring(it.start, it.end) to it.item.color }
        assertEquals(Ink, colors["Hello there."])
        assertEquals(Soft, colors["How are"])
        rule.runOnIdle { hearing.emit(HearingPhase.Capturing("", "Only tentative")) }
        text("Only tentative").assertExists()
    }

    @Test fun wordsFadeAStepWhenAboutToDrop() {
        holding()
        showPanel()
        rule.runOnIdle {
            hearing.emit(HearingPhase.Capturing("Firm", "maybe"))
            voice.input(KeyInput.Slide(100f))
        }
        val shown = text("Firm maybe").fetchSemanticsNode().config[SemanticsProperties.Text].first()
        val colors = shown.spanStyles.associate { shown.text.substring(it.start, it.end) to it.item.color }
        assertEquals(Soft, colors["Firm"])
        assertEquals(Faint, colors["maybe"])
        text("Drag off to discard").assertDoesNotExist()
    }

    @Test fun wordsFreezeWhenThePhaseMovesOn() {
        holding()
        showPanel()
        rule.runOnIdle { hearing.emit(HearingPhase.Capturing("Frozen", "words")) }
        rule.runOnIdle { hearing.emit(HearingPhase.WrappingUp("Frozen words and more", 21)) }
        text("Frozen words").assertExists()
    }

    @Test fun manyLinesKeepTheNewest() {
        holding()
        showPanel()
        val long = (1..80).joinToString(" ") { "word$it" }
        rule.runOnIdle { hearing.emit(HearingPhase.Capturing(long, "")) }
        text(long).assertExists()
    }

    @Test fun timerCountsUp() {
        startedAgoMs = 65_000
        holding()
        showPanel()
        text("1:05").assertExists()
        rule.mainClock.advanceTimeBy(1_000)
        text("1:06").assertExists()
        rule.mainClock.advanceTimeBy(3_000)
        text("1:09").assertExists()
    }

    @Test fun timerCountsDownNearTheLimit() {
        startedAgoMs = 104_000
        holding()
        showPanel()
        text("1:44").assertExists()
        rule.mainClock.advanceTimeBy(1_000)
        text("0:15 to go").assertExists()
        rule.mainClock.advanceTimeBy(1_000)
        text("0:14 to go").assertExists()
    }

    @Test fun timerStopsAtZero() {
        startedAgoMs = 130_000
        holding()
        showPanel()
        text("0:00 to go").assertExists()
        rule.mainClock.advanceTimeBy(5_000)
        text("0:00 to go").assertExists()
    }

    @Test fun buttonsWhileOpenMic() {
        box = "Hi"
        openMic()
        showPanel()
        text("Drag off to discard").assertDoesNotExist()
        assertEquals(listOf("Discard", "Edit", "Send it"), buttonsInOrder())
        rule.runOnIdle { voice.boxSends = false }
        assertEquals(listOf("Discard", "Edit"), buttonsInOrder())
        text("Send it").assertDoesNotExist()
        text("Finish").assertDoesNotExist()
    }

    @Test fun sendItHidesTheKeyboardFirst() {
        box = "Hi"
        voice.sendBox = { events += "send"; sends += box }
        openMic()
        showPanel()
        text("Send it").performClick()
        rule.waitForIdle()
        assertFalse(keyboardShown)
        // The keyboard went before the hearing was told to wrap up.
        assertEquals(listOf("hide:0"), events)
        assertEquals(1, hearing.wrapUps)
        rule.runOnIdle { hearing.emit(HearingPhase.Finished("there")) }
        assertEquals(listOf("Hi there"), sends)
        assertEquals(listOf("hide:0", "send"), events)
        assertEquals(0, edits.size)
    }

    // Change 6: Edit stops, keeps the words, sends nothing, and hands the box over once.

    private val edits = mutableListOf<String>()
    init {
        voice.editBox = { edits += box }
    }

    private fun editKeepsTheWords(boxSends: Boolean) {
        box = "Hi"
        voice.boxSends = boxSends
        openMic()
        showPanel()
        rule.runOnIdle { hearing.emit(HearingPhase.Capturing("there", "")) }
        text("Edit").performClick()
        rule.waitForIdle()
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearing.wrapUps)
        assertTrue(edits.isEmpty(), "not before the words land")
        rule.runOnIdle { hearing.emit(HearingPhase.WrappingUp("there", 5)) }
        assertTrue(edits.isEmpty(), "not while they're landing")
        rule.runOnIdle { hearing.emit(HearingPhase.Finished("there")) }
        assertEquals("Hi there", box)
        assertEquals(listOf("Hi there"), edits)
        rule.runOnIdle { delays.advance(TalkLimits.BOX_WAIT_MS * 2) }
        assertEquals(1, edits.size, "not again later")
        assertTrue(sends.isEmpty())
        // Edit never touches the keyboard itself: that's the host's job, inside editBox.
        assertTrue(keyboardShown)
        assertTrue(events.isEmpty())
    }

    @Test fun editKeepsTheWordsInABoxThatSends() = editKeepsTheWords(boxSends = true)

    @Test fun editKeepsTheWordsInABoxThatDoesNotSend() = editKeepsTheWords(boxSends = false)

    @Test fun editAfterTheWaitWhenTheWordsNeverCome() {
        openMic()
        showPanel()
        text("Edit").performClick()
        rule.waitForIdle()
        rule.runOnIdle { delays.advance(TalkLimits.BOX_WAIT_MS - 1) }
        assertEquals(0, edits.size)
        rule.runOnIdle { delays.advance(1) }
        assertEquals(1, edits.size)
        assertTrue(sends.isEmpty())
    }

    @Test fun editWhenNothingWasHeard() {
        openMic()
        showPanel()
        text("Edit").performClick()
        rule.runOnIdle { hearing.emit(HearingPhase.Finished("")) }
        assertEquals(listOf(""), edits)
        assertTrue(sends.isEmpty())
    }

    @Test fun noEditWhenTheBoxLeavesFirst() {
        openMic()
        showPanel()
        text("Edit").performClick()
        rule.runOnIdle {
            voice.boxGone()
            delays.advance(TalkLimits.BOX_WAIT_MS * 2)
        }
        assertTrue(edits.isEmpty())
    }

    @Test fun editIgnoresAPressThatSlidesOff() {
        openMic()
        showPanel()
        slideOff("Edit")
        assertEquals(0, hearing.wrapUps)
        assertTrue(voice.micOpen)
        assertTrue(edits.isEmpty())
    }

    @Test fun discardButton() {
        openMic()
        showPanel()
        text("Discard").performClick()
        rule.waitForIdle()
        assertTrue(voice.discarded)
        assertEquals(1, hearing.discards)
    }

    @Test fun hintWhileAFingerHolds() {
        holding()
        showPanel()
        text("Drag off to discard").assertExists()
        text("Discard").assertDoesNotExist()
    }

    @Test fun tightHasNoHint() {
        holding()
        showPanel(tight = true)
        text("Drag off to discard").assertDoesNotExist()
        text("Hearing you").assertExists()
    }

    @Test fun invisibleToAccessibility() {
        holding()
        showPanel()
        rule.runOnIdle { hearing.emit(HearingPhase.Capturing("Secret", "words")) }
        assertEquals(0, rule.onAllNodesWithText("Hearing you").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("Secret", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("Drag off to discard").fetchSemanticsNodes().size)
    }

    private fun fillAtTop(): Color {
        val image = rule.onNodeWithTag("panel", useUnmergedTree = true).captureToImage().toPixelMap()
        return image[image.width / 2, 4]
    }

    @Test fun fillAndSolidFill() {
        holding()
        showPanel()
        assertEquals(PanelFill, fillAtTop())
    }

    @Test fun solidFill() {
        holding()
        showPanel(solid = true)
        assertEquals(PanelSolid, fillAtTop())
    }

    @Test fun rightToLeftAndReducedMotionStillDraw() {
        holding()
        showPanel(rtl = true, reduced = true)
        rule.runOnIdle {
            hearing.level = 0.7f
            hearing.emit(HearingPhase.Capturing("Shalom", ""))
        }
        rule.mainClock.advanceTimeBy(1_000)
        text("Shalom").assertExists()
        text("Hearing you").assertExists()
    }

    @Test fun levelReadingsDoNotRecompose() {
        holding()
        showPanel()
        rule.runOnIdle { hearing.level = 1f }
        rule.mainClock.advanceTimeBy(3_000)
        rule.runOnIdle { hearing.level = 0f }
        rule.mainClock.advanceTimeBy(500)
        text("Hearing you").assertExists()
    }

    // Change 3: real pointer sequences, with the small movement a finger makes during a tap.

    /** Press at the middle of [label]'s button, wander a few pixels inside it, release. */
    private fun wobblyTap(label: String) {
        text(label).performTouchInput {
            down(center)
            advanceEventTime(30)
            moveBy(Offset(2f, 1f))
            advanceEventTime(30)
            moveBy(Offset(-3f, 2f))
            advanceEventTime(30)
            moveBy(Offset(1f, -2f))
            advanceEventTime(30)
            up()
        }
        rule.waitForIdle()
    }

    @Test fun discardWorksWithAWobblyTap() {
        openMic()
        showPanel()
        wobblyTap("Discard")
        assertTrue(voice.discarded)
        assertEquals(1, hearing.discards)
    }

    @Test fun sendItWorksWithAWobblyTap() {
        box = "Hi"
        openMic()
        showPanel()
        wobblyTap("Send it")
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearing.wrapUps)
        assertFalse(keyboardShown)
        rule.runOnIdle { hearing.emit(HearingPhase.Finished("there")) }
        assertEquals(listOf("Hi there"), sends)
    }

    @Test fun editWorksWithAWobblyTap() {
        box = "Hi"
        openMic()
        showPanel()
        wobblyTap("Edit")
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearing.wrapUps)
        rule.runOnIdle { hearing.emit(HearingPhase.Finished("there")) }
        assertEquals(listOf("Hi there"), edits)
        assertTrue(sends.isEmpty())
    }

    @Test fun editIsLastAndWorksWithAWobblyTapInABoxThatDoesNotSend() {
        openMic()
        voice.boxSends = false
        showPanel()
        wobblyTap("Edit")
        assertEquals(1, hearing.wrapUps)
    }

    private fun slideOff(label: String) {
        text(label).performTouchInput {
            down(center)
            advanceEventTime(30)
            moveBy(Offset(2f, 1f))
            advanceEventTime(30)
            moveBy(Offset(0f, -300f))
            advanceEventTime(30)
            moveBy(Offset(0f, -50f))
            advanceEventTime(30)
            up()
        }
        rule.waitForIdle()
    }

    @Test fun discardIgnoresAPressThatSlidesOff() {
        openMic()
        showPanel()
        slideOff("Discard")
        assertFalse(voice.discarded)
        assertEquals(0, hearing.discards)
        assertTrue(voice.micOpen)
    }

    @Test fun sendItIgnoresAPressThatSlidesOff() {
        box = "Hi"
        openMic()
        showPanel()
        slideOff("Send it")
        assertEquals(0, hearing.wrapUps)
        assertTrue(keyboardShown)
        assertTrue(voice.micOpen)
    }

    @Test fun backgroundTouchesDoNotReachWhatIsBehind() {
        openMic()
        var behind = 0
        rule.setContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
                Box(Modifier.width(360.dp).height(400.dp)) {
                    Box(Modifier.fillMaxSize().testTag("behind").clickable { behind++ })
                    TalkPanel(voice, testLook(), Modifier.testTag("panel"))
                }
            }
        }
        val panel = rule.onNodeWithTag("panel", useUnmergedTree = true)
        // A still tap, then a wobbly one, on the panel's background (beside the loudness mark).
        panel.performTouchInput { click(Offset(30.dp.toPx(), 30.dp.toPx())) }
        panel.performTouchInput {
            val at = Offset(30.dp.toPx(), 30.dp.toPx())
            down(at)
            advanceEventTime(30)
            moveBy(Offset(2f, 2f))
            advanceEventTime(30)
            moveBy(Offset(-1f, 1f))
            advanceEventTime(30)
            up()
        }
        rule.waitForIdle()
        assertEquals(0, behind)
        assertTrue(voice.micOpen)
        // The clickable behind does work where the panel isn't: the check above means something.
        rule.onNodeWithTag("behind", useUnmergedTree = true).performTouchInput {
            click(Offset(width / 2f, height - 1f))
        }
        rule.waitForIdle()
        assertEquals(1, behind)
    }

    // Change 6: how the row is laid out.

    private fun SemanticsNode.allText(): String =
        config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text } +
            children.joinToString("") { it.allText() }

    /** The panel's buttons (its clickable nodes), by label, left to right. */
    private fun buttons(): List<Pair<String, DpRect>> =
        rule.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag("panel")), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { node ->
                node.allText() to node.boundsInRoot.let { r ->
                    with(rule.density) { DpRect(r.left.toDp(), r.top.toDp(), r.right.toDp(), r.bottom.toDp()) }
                }
            }
            .sortedBy { it.second.left }

    private fun buttonsInOrder(): List<String> {
        rule.waitForIdle()
        return buttons().map { it.first }
    }

    private fun assertRowLaidOut(panelWidth: Dp, expected: List<String>) {
        val row = buttons()
        assertEquals(expected, row.map { it.first })
        val panel = rule.onNodeWithTag("panel", useUnmergedTree = true).getBoundsInRoot()
        val words = rule.onNodeWithText("Go ahead", substring = true, useUnmergedTree = true).getBoundsInRoot()
        val mark = 0.5f // a rounding allowance, in dp
        // From the start padding to the end padding: under the loudness mark too.
        assertEquals((panel.left + 10.dp).value, row.first().second.left.value, mark)
        assertEquals((panel.left + panelWidth - 16.dp).value, row.last().second.right.value, mark)
        // At least 12 dp under the words.
        assertTrue(row.all { it.second.top >= words.bottom + 12.dp - 0.01.dp }, "under the words: $row, $words")
        // At least 48 dp tall, all as tall as the tallest, equal widths, 12 dp apart.
        val tallest = row.maxOf { it.second.bottom - it.second.top }
        assertTrue(tallest >= 48.dp - 0.01.dp, "tall enough: $row")
        for ((label, r) in row) {
            assertEquals(tallest.value, (r.bottom - r.top).value, mark, "$label as tall as the tallest")
            assertEquals((row.first().second.right - row.first().second.left).value, (r.right - r.left).value, 1f, "$label width")
        }
        row.zipWithNext { (_, a), (_, b) -> assertTrue(b.left - a.right >= 12.dp - 0.01.dp, "gap $a $b") }
    }

    @Test fun theRowSpansThePanelInABoxThatSends() {
        openMic()
        showPanel()
        rule.waitForIdle()
        assertRowLaidOut(360.dp, listOf("Discard", "Edit", "Send it"))
    }

    @Test fun theRowSpansThePanelInABoxThatDoesNotSend() {
        openMic()
        voice.boxSends = false
        showPanel()
        rule.waitForIdle()
        assertRowLaidOut(360.dp, listOf("Discard", "Edit"))
    }

    private fun showPanelAt(width: Dp, look: TalkLook) {
        rule.setContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
                Box(Modifier.width(width)) {
                    TalkPanel(voice, look, Modifier.testTag("panel"))
                }
            }
        }
    }

    /** Every label shown whole: laid out with nothing cut, on [atLeastLines] lines or more for [wrapped]. */
    private fun assertLabelsWhole(wrapped: String, atLeastLines: Int) {
        for (label in listOf("Discard", "Edit", "Send it")) {
            val results = mutableListOf<TextLayoutResult>()
            text(label).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val laid = results.single()
            assertFalse(laid.didOverflowHeight, "$label cut short")
            for (line in 0 until laid.lineCount) {
                assertTrue(laid.getLineRight(line) <= laid.size.width + 0.5f, "$label line $line wider than its button")
            }
            assertFalse(laid.isLineEllipsized(laid.lineCount - 1), "$label ellipsized")
            assertEquals(label, laid.layoutInput.text.text)
            assertEquals(label.length, laid.getLineEnd(laid.lineCount - 1), "$label all of it laid out")
            val textBounds = text(label).getBoundsInRoot()
            val button = buttons().first { it.first == label }.second
            assertTrue(textBounds.top >= button.top - 0.5.dp && textBounds.bottom <= button.bottom + 0.5.dp, "$label inside its button")
            if (label == wrapped) assertTrue(laid.lineCount >= atLeastLines, "$label on ${laid.lineCount} lines")
        }
    }

    @Test fun aVeryNarrowPanelWrapsTheLabelsAndGrowsTheButtons() {
        openMic()
        showPanelAt(150.dp, testLook())
        rule.waitForIdle()
        assertLabelsWhole(wrapped = "Send it", atLeastLines = 2)
        val row = buttons()
        assertTrue(row.first { it.first == "Send it" }.second.let { it.bottom - it.top } > 48.dp, "grew: $row")
        assertRowLaidOut(150.dp, listOf("Discard", "Edit", "Send it"))
    }

    @Test fun aLargeLabelStyleWrapsAndGrows() {
        openMic()
        showPanelAt(360.dp, testLook().copy(label = TextStyle(fontSize = 40.sp)))
        rule.waitForIdle()
        assertLabelsWhole(wrapped = "Send it", atLeastLines = 2)
        val row = buttons()
        assertTrue(row.all { it.second.bottom - it.second.top > 48.dp }, "grew: $row")
        assertRowLaidOut(360.dp, listOf("Discard", "Edit", "Send it"))
    }

    @Test fun theLastButtonIsAccentedAndTheOthersQuiet() {
        openMic()
        showPanel()
        assertEquals(Accent, labelColor("Send it"))
        assertEquals(Ink, labelColor("Edit"))
        assertEquals(Soft, labelColor("Discard"))
        rule.runOnIdle { voice.boxSends = false }
        assertEquals(Accent, labelColor("Edit"))
        assertEquals(Soft, labelColor("Discard"))
    }

    private fun labelColor(label: String): Color {
        val results = mutableListOf<TextLayoutResult>()
        text(label).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single().layoutInput.style.color
    }
}
