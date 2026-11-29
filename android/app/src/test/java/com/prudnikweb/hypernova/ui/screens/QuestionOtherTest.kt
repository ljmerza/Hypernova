@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.prudnikweb.hypernova.ui.screens

import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import org.robolectric.Shadows.shadowOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.Ruling
import com.prudnikweb.hypernova.data.PermitKind
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.Inquiry
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.ui.session.SessionScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The owner, 2026-11-15: "when there's a series of questions if I select other and try to type in my own custom response
 * then it won't let me". A question card of several steps in a session's chat, Other picked on one, and words typed there:
 * through semantics, hardware keys, and the input connection a soft keyboard uses, with the keyboard's insets. The cause
 * (docs/DECISIONS.md, "Other's box shows when it's ticked"): at the owner's size, long options fill the step's scrolling
 * column and ticking Other put its box below what the column shows, under the buttons.
 */
@RunWith(RobolectricTestRunner::class)
class QuestionOtherTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(RuntimeEnvironment.getApplication())
    }

    private fun opts(vararg l: String) = l.map { Inquiry.Choice(it, "about $it") }
    private val versioning = Inquiry("Which versioning scheme?", "Versioning", false, opts("Semver", "CalVer"))
    private val first = Inquiry("What's the first version?", "First version", false, opts("0.1.0", "1.0.0"))
    private val extras = Inquiry("Which extras?", "Extras", true, opts("Changelog", "Release notes"))

    private fun ask(key: String = "ap-q") = Post.Permit(
        key, function = "AskUserQuestion", subline = "Which versioning scheme?", cause = "", permitId = "ap-q",
        category = PermitKind.Question, canRemember = false, inquiries = listOf(versioning, first, extras),
    )

    private fun hub() = DemoStation(
        sessions = Samples.sessions().map { if (it.ref == Samples.ZETA) it.copy(condition = ChatState.NeedsYou) else it },
        transcripts = mapOf(Samples.ZETA to listOf(Post.Mine("u1", "Ship it"), ask())),
        approvals = emptyMap(),
    )

    private fun chat(hub: DemoStation) {
        rule.setContent { Harness(spy) { SessionScreen(hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> null }) } }
        rule.waitForIdle()
    }

    /** The box under Other (the chat's own message box is another). */
    private fun otherBox(): SemanticsNodeInteraction =
        rule.onNode(hasSetTextAction() and hasAnyDescendant(hasText(str(R.string.other_hint))), useUnmergedTree = true)

    private fun typedBox(words: String): SemanticsNodeInteraction =
        rule.onNode(hasSetTextAction() and hasText(words), useUnmergedTree = true)

    /** On to the second question with the first answered, and Other picked there. */
    private fun otherOnTheSecond() {
        rule.onNodeWithText("Semver").performClick()
        rule.onNodeWithText(str(R.string.ask_next)).performClick()
        rule.onNodeWithText("What's the first version?").assertExists()
        rule.onNodeWithText(str(R.string.other)).performClick()
        rule.waitForIdle()
    }

    @Config(qualifiers = "+h1400dp")
    @Test fun wordsTypedUnderOtherOnASecondStepShowAndGoAsTyped() {
        val hub = hub()
        chat(hub)
        otherOnTheSecond()
        otherBox().performTextInput("2.0.0-rc1")
        rule.waitForIdle()
        typedBox("2.0.0-rc1").assertExists()
        // Away and back: what was typed stays.
        rule.onNodeWithText(str(R.string.ask_next)).performClick()
        rule.onNodeWithText("Changelog").performClick()
        rule.onNodeWithText(str(R.string.back)).performClick()
        typedBox("2.0.0-rc1").assertExists()
        rule.onNodeWithText(str(R.string.ask_next)).performClick()
        rule.onNodeWithText(str(R.string.send_answers)).performClick()
        rule.waitForIdle()
        val answers = Ruling.Replies(mapOf("Which versioning scheme?" to "Semver", "What's the first version?" to "2.0.0-rc1", "Which extras?" to "Changelog"))
        assertEquals(listOf("answer(${Samples.ZETA}, ap-q, $answers)"), hub.calls)
    }

    /** As a finger does: a tap on the box, then keys, which go to whatever has the focus. */
    @Config(qualifiers = "+h1400dp")
    @Test fun aTapOnTheBoxUnderOtherTakesTheKeys() {
        chat(hub())
        otherOnTheSecond()
        otherBox().performClick()
        rule.waitForIdle()
        otherBox().assertIsFocused()
        otherBox().performKeyInput { pressKey(Key.A); pressKey(Key.B) }
        rule.waitForIdle()
        typedBox("ab").assertExists()
    }

    /** The phone's own height: the card is taller than what's left over the keyboard. */
    @Test fun typingOnAPhoneSizedScreen() {
        chat(hub())
        otherOnTheSecond()
        otherBox().performClick()
        rule.waitForIdle()
        otherBox().performTextInput("x")
        rule.waitForIdle()
        typedBox("x").assertExists()
        otherBox().assertDoesNotExist()
        typedBox("x").performTextInput("y")
        rule.waitForIdle()
        typedBox("xy").assertExists().assertTextContains("xy")
    }

    private lateinit var rootView: View

    /** The keyboard, [height] of it, as the system would report it to the window. */
    private fun keyboard(height: Dp) {
        rule.runOnUiThread {
            val px = (height.value * rootView.resources.displayMetrics.density).toInt()
            val ime = WindowInsetsCompat.Type.ime()
            val insets = WindowInsetsCompat.Builder().setInsets(ime, Insets.of(0, 0, 0, px)).setVisible(ime, true).build()
            rootView.dispatchApplyWindowInsets(insets.toWindowInsets())
        }
        rule.waitForIdle()
    }

    /** A Pixel 7's screen, the keyboard up once the box is tapped, as on a phone. */
    @Config(qualifiers = "w411dp-h914dp")
    @Test fun withTheKeyboardUpTheBoxStaysOnScreenAndTakesWords() {
        val hub = hub()
        rule.setContent {
            rootView = LocalView.current
            Harness(spy) { SessionScreen(hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> null }) }
        }
        rule.waitForIdle()
        otherOnTheSecond()
        otherBox().performClick()
        rule.waitForIdle()
        val imm = RuntimeEnvironment.getApplication().getSystemService(InputMethodManager::class.java)
        assertTrue("the tap asks for the keyboard", shadowOf(imm).isSoftInputVisible)
        keyboard(300.dp)
        // Past the card's own wait (300 ms) before it brings its buttons up above the keyboard.
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        val box = otherBox().getUnclippedBoundsInRoot()
        val screen = rule.onRoot().getUnclippedBoundsInRoot()
        assertTrue("the box ($box) is above the keyboard", box.bottom <= screen.bottom - 300.dp)
        otherBox().assertIsFocused()
        otherBox().performKeyInput { pressKey(Key.A) }
        rule.waitForIdle()
        typedBox("a").assertExists()
    }

    /** As a soft keyboard types: through the window's input connection, composing a word, then committing it. */
    @Config(qualifiers = "w411dp-h914dp")
    @Test fun aSoftKeyboardTypesThroughTheInputConnection() {
        val hub = hub()
        rule.setContent {
            rootView = LocalView.current
            Harness(spy) { SessionScreen(hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> null }) }
        }
        rule.waitForIdle()
        otherOnTheSecond()
        otherBox().performClick()
        rule.waitForIdle()
        // The connection the keyboard takes when the box is tapped, kept through the keyboard sliding in.
        var ic: InputConnection? = null
        rule.runOnUiThread { ic = rootView.onCreateInputConnection(EditorInfo()) }
        keyboard(300.dp)
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        var composing = false
        rule.runOnUiThread { composing = ic!!.setComposingText("2", 1) }
        rule.waitForIdle()
        var committed = false
        rule.runOnUiThread { committed = ic!!.setComposingText("2.0", 1) && ic!!.commitText("2.0", 1) }
        rule.waitForIdle()
        assertTrue("the connection took the words", composing && committed)
        typedBox("2.0").assertExists()
    }

    private fun long(vararg l: String) = l.map { Inquiry.Choice(it, "A longer description of $it, as Claude Code writes them: what it means and what it costs later.") }
    private val realAsk = Post.Permit(
        "ap-r", function = "AskUserQuestion", subline = "Delete rule", cause = "", permitId = "ap-r",
        category = PermitKind.Question, canRemember = false,
        inquiries = listOf(
            Inquiry("What should win when one device deletes a row another device edited offline?", "Delete rule", false, long("Keep the edit", "Keep the delete", "Ask each time")),
            Inquiry("Which version should the first release carry?", "First version", false, long("0.1.0", "1.0.0", "Keep current", "2.0.0")),
            Inquiry("Which extras should the release include?", "Extras", true, long("Changelog", "Release notes", "Signed tags")),
        ),
    )

    /** The screen's pixels inside [r] (dp, in the root). */
    private fun pixels(r: DpRect): IntArray {
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        val d = rootView.resources.displayMetrics.density
        val x = (r.left.value * d).toInt().coerceIn(0, bmp.width - 1)
        val y = (r.top.value * d).toInt().coerceIn(0, bmp.height - 1)
        val w = ((r.right.value * d).toInt() - x).coerceIn(1, bmp.width - x)
        val h = ((r.bottom.value * d).toInt() - y).coerceIn(1, bmp.height - y)
        return IntArray(w * h).also { bmp.getPixels(it, 0, w, x, y, w, h) }
    }

    /**
     * The owner's phone (about 378dp wide, small text) and questions as long as Claude Code's: each step's options fill the
     * part of the card that scrolls. Ticking Other shows its box there, whole, where a finger can reach it; a tap on it
     * takes the keyboard, and the words typed are drawn in it, on every step.
     */
    @Config(qualifiers = "w378dp-h830dp")
    @Test fun onTheOwnersPhoneOthersBoxShowsAndTakesWordsOnEveryStep() {
        val hub = DemoStation(
            sessions = Samples.sessions().map { if (it.ref == Samples.ZETA) it.copy(condition = ChatState.NeedsYou) else it },
            transcripts = mapOf(Samples.ZETA to listOf(Post.Mine("u1", "Ship it"), realAsk)),
            approvals = emptyMap(),
        )
        rule.setContent {
            rootView = LocalView.current
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, 0.85f)) {
                Harness(spy) { SessionScreen(hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> null }) }
            }
        }
        rule.waitForIdle()
        val typed = mutableMapOf<String, String>()
        for ((step, q) in realAsk.inquiries.withIndex()) {
            // A finger scrolls the step's options to Other and taps it.
            rule.onNodeWithText(str(R.string.other)).performScrollTo().performClick()
            rule.waitForIdle()
            val node = otherBox().fetchSemanticsNode()
            val whole = node.layoutInfo.coordinates.let { c -> with(rootView.resources.displayMetrics) { c.size.height / density } }
            val shown = node.boundsInRoot.height / rootView.resources.displayMetrics.density
            assertTrue("step ${step + 1}: Other's box shows whole ($shown of ${whole}dp)", shown >= whole - 1f)
            // The finger's tap, where the box is on the screen.
            val box = otherBox().getUnclippedBoundsInRoot()
            rule.onRoot().performTouchInput { click(Offset(((box.left + box.right) / 2).toPx(), ((box.top + box.bottom) / 2).toPx())) }
            rule.waitForIdle()
            otherBox().assertIsFocused()
            var ic: InputConnection? = null
            rule.runOnUiThread { ic = rootView.onCreateInputConnection(EditorInfo()) }
            assertTrue("step ${step + 1}: the keyboard has a box to type into", ic != null)
            keyboard(330.dp)
            rule.mainClock.advanceTimeBy(2_000)
            rule.waitForIdle()
            val words = "Words ${step + 1}"
            val field = otherBox().getUnclippedBoundsInRoot()
            val before = pixels(field)
            rule.runOnUiThread { ic!!.setComposingText(words, 1) }
            rule.waitForIdle()
            rule.runOnUiThread { ic!!.commitText(words, 1) }
            rule.mainClock.advanceTimeBy(1_000)
            rule.waitForIdle()
            val now = typedBox(words).assertExists().getUnclippedBoundsInRoot()
            assertTrue("step ${step + 1}: the words are drawn where the box is", !before.contentEquals(pixels(now)))
            typed[q.inquiry] = words
            keyboard(0.dp)
            rule.waitForIdle()
            rule.onNodeWithText(str(if (step < 2) R.string.ask_next else R.string.send_answers)).performScrollTo().performClick()
            rule.waitForIdle()
        }
        assertEquals(listOf("answer(${Samples.ZETA}, ap-r, ${Ruling.Replies(typed)})"), hub.calls)
    }

    /** The server says the same ask again while it's typed in (its event arriving, a reconnect). */
    @Config(qualifiers = "+h1400dp")
    @Test fun theAskSaidAgainKeepsTheWords() {
        val hub = hub()
        chat(hub)
        otherOnTheSecond()
        otherBox().performTextInput("2.0.0-rc1")
        rule.waitForIdle()
        hub.transcriptMap = mapOf(Samples.ZETA to listOf(Post.Mine("u1", "Ship it"), ask()))
        rule.waitForIdle()
        typedBox("2.0.0-rc1").assertExists()
    }
}
