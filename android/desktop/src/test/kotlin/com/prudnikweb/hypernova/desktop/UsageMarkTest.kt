package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.usage
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.top
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.LIST_TAG
import com.prudnikweb.hypernova.desktop.ui.PANE_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.desktop.ui.TOP_BAR_ONE_LINE
import com.prudnikweb.hypernova.desktop.ui.USAGE_TAG
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The phone's usage on the desktop (owner, 2026-12-16): one quiet mark in the top bar, by the server's name, with how full the
 * fullest window is, and under it the box with the phone's own sections. Through the real screen and hub over real mutual TLS.
 */
@OptIn(ExperimentalTestApi::class)
class UsageMarkTest {
    private lateinit var d: FakeDaemon
    private val now = System.currentTimeMillis()
    private val inHours = now + 3 * 3_600_000L
    private val inDays = now + 4 * 86_400_000L

    /** What a screen reader and a tooltip call it: the phone's own word for its usage button (`allowance`). */
    private val label = "Limits"

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = world(usage(31.0, 62.0, inHours, inDays))
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun world(usage: JSONObject?, more: JSONObject.() -> Unit = {}) = snapshot(
        "vega", usage = usage,
        sessions = listOf(session("s1", state = "resting", title = "A session"), session("s2", state = "busy", title = "Another")),
        more = more,
    )

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 2 }
        waitForIdle()
    }

    private fun ComposeUiTest.mark() = onNode(hasContentDescription(label, substring = true))

    private fun ComposeUiTest.box() = onNode(hasTestTag(USAGE_TAG))

    /** The first of what the box says with these words: a window's name is on its row and again under Resets. */
    private fun ComposeUiTest.inBox(text: String) = onAllNodes(hasText(text) and hasAnyAncestor(hasTestTag(USAGE_TAG))).onFirst()

    private fun ComposeUiTest.open() {
        mark().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.inBoxPart(text: String) = onAllNodes(hasText(text, substring = true) and hasAnyAncestor(hasTestTag(USAGE_TAG))).onFirst()

    private val DpRect.w get() = right - left
    private val DpRect.cy get() = (top + bottom) / 2

    // ─── 4. The mark ───

    @Test fun theMarkIsBesideTheServersNameWithHowFullTheFullestWindowIs() = runDesktopComposeUiTest(1200, 900) {
        up()
        mark().assertIsDisplayed()
        // The fullest of 31% and 62%, as the phone's panel says it.
        onNode(hasText("62%"), useUnmergedTree = true).assertIsDisplayed()
        val name = onNodeWithText("vega").getBoundsInRoot()
        val key = mark().getBoundsInRoot()
        assertTrue("after the name: $name, $key", key.left >= name.right - 0.5f.dp)
        assertEquals("on its line", name.cy.value, key.cy.value, 8f)
        // Quiet: a small mark, not a button of the bar's.
        assertTrue("small: $key", key.w <= 96.dp)
        onAllNodes(hasText("Claude Code")).assertCountEquals(0)
    }

    @Test fun theFullestWindowIsTheMarksWhicheverItIs() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = world(usage(88.0, 40.0, inHours, inDays))
        up()
        onNode(hasText("88%"), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun noMarkWhileTheServerHasSaidNothingAboutUsage() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = world(usage = null)
        up()
        onAllNodes(hasContentDescription(label, substring = true)).assertCountEquals(0)
        onAllNodes(hasTestTag(USAGE_TAG)).assertCountEquals(0)
    }

    @Test fun theMarkSaysWhatItIsOnHoverAndToAScreenReader() = runDesktopComposeUiTest(1200, 900) {
        up()
        val said = mark().fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].joinToString(" ")
        assertTrue(said, said.contains(label) && said.contains("62"))
        onAllNodesWithText(label).assertCountEquals(0)
        mark().performMouseInput { moveTo(center) }
        until("its words") { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    // ─── 4. The box ───

    @Test fun aClickOpensTheBoxUnderTheMarkWithThePhonesSections() = runDesktopComposeUiTest(1200, 900) {
        up()
        box().assertDoesNotExist()
        open()
        box().assertIsDisplayed()
        val key = mark().getBoundsInRoot()
        val b = box().getBoundsInRoot()
        assertTrue("under it: $key, $b", b.top >= key.bottom - 1.dp)
        assertTrue("under the mark, not off to one side: $key, $b", b.left <= key.right && b.right >= key.left)
        assertTrue("in the window: $b", b.left.value >= 0f && b.right.value <= 1200f && b.bottom.value <= 900f)
        // The phone's own sections: Claude, its windows, when each starts again.
        inBox("Claude Code").assertIsDisplayed()
        inBox("5 hours").assertIsDisplayed()
        inBox("7 days").assertIsDisplayed()
        inBox("62%").assertIsDisplayed()
        inBox("31%").assertIsDisplayed()
        inBox("Resets").assertExists()
        // Codex isn't in use here: no section for it.
        onAllNodes(hasText("Codex") and hasAnyAncestor(hasTestTag(USAGE_TAG))).assertCountEquals(0)
    }

    @Test fun codexShowsWhereItIsInUseByThePhonesRule() = runDesktopComposeUiTest(1200, 900) {
        val codex = JSONObject().put("present", true).put("isOn", true).put("linked", true)
            .put("identity", JSONObject().put("loggedIn", true).put("tier", "plus"))
            .put("allowance", JSONObject().put("capped", false).put("seenTime", now).put("shortWindow", JSONObject().put("percentUsed", 12.0).put("refillTime", inHours)))
        d.snapshot = world(usage(31.0, 62.0, inHours, inDays)) { put("codex", codex) }
        up()
        open()
        inBox("Claude Code").assertIsDisplayed()
        inBox("Codex").assertIsDisplayed()
        inBox("12%").assertIsDisplayed()
    }

    @Test fun aClickOutsideEscapeAndAnotherClickOnTheMarkAllPutItAway() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        box().assertExists()
        top().performMouseInput { click(Offset(40f, 700f)) }
        waitForIdle()
        box().assertDoesNotExist()
        open()
        box().assertExists()
        top().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        box().assertDoesNotExist()
        open()
        mark().performClick()
        waitForIdle()
        box().assertDoesNotExist()
    }

    @Test fun theKeyboardOpensItAndEscapeClosesIt() = runDesktopComposeUiTest(1200, 900) {
        up()
        mark().performSemanticsAction(SemanticsActions.RequestFocus)
        waitForIdle()
        top().performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        box().assertExists()
        top().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        box().assertDoesNotExist()
    }

    // ─── 5. The same at every width ───

    @Test fun inAWideWindowTheSectionsTakeNoRoomFromTheListOrTheChat() = runDesktopComposeUiTest(1700, 900) {
        up()
        val list = onNode(hasTestTag(LIST_TAG)).getBoundsInRoot()
        val pane = onNode(hasTestTag(PANE_TAG)).getBoundsInRoot()
        val key = mark().getBoundsInRoot()
        onAllNodes(hasText("Claude Code")).assertCountEquals(0)
        open()
        assertEquals("the list", list, onNode(hasTestTag(LIST_TAG)).getBoundsInRoot())
        assertEquals("the chat", pane, onNode(hasTestTag(PANE_TAG)).getBoundsInRoot())
        assertEquals("the mark", key, mark().getBoundsInRoot())
    }

    @Test fun theBoxIsTheSameWidthAtEveryWidthThatHasRoomForIt() {
        val widths = mutableListOf<Float>()
        for (w in listOf(1200, 1700)) {
            runDesktopComposeUiTest(w, 900) {
                up()
                open()
                widths += box().getBoundsInRoot().w.value
            }
            DesktopRig.reset()
        }
        assertEquals(widths.toString(), widths[0], widths[1], 0.5f)
    }

    @Test fun inANarrowWindowTheMarkAndItsBoxFitAndNothingIsCut() = runDesktopComposeUiTest(600, 700) {
        up()
        mark().assertIsDisplayed()
        open()
        val b = box().getBoundsInRoot()
        assertTrue("in the window: $b", b.left.value >= 0f && b.right.value <= 600f && b.bottom.value <= 700f)
        inBox("7 days").assertIsDisplayed()
    }

    // ─── The top bar at an ordinary width: the usage mark takes no line of its own ───

    /** A name of 12 letters. */
    private val twelve = "studio-atlas"

    /** Where the bar's parts and the list's top are, in dp. */
    private class Bar(val wordCut: Boolean, val figureCut: Boolean, val listTop: Float, val newSession: DpRect, val pairAnother: DpRect, val name: DpRect, val word: DpRect, val mark: DpRect?)

    /** The words are cut short with an ellipsis (or clipped): the text's own layout says so, whatever its box measures. */
    private fun SemanticsNodeInteraction.cut(): Boolean {
        val out = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.isEmpty() || out.any { r -> (0 until r.lineCount).any { r.isLineEllipsized(it) } }
    }

    private fun ComposeUiTest.bar(word: String): Bar = Bar(
        onNodeWithText(word).cut(),
        onAllNodesWithText("100%", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty().let { here -> here && onNodeWithText("100%", useUnmergedTree = true).cut() },
        onNode(hasTestTag(LIST_TAG)).getBoundsInRoot().top.value,
        onNodeWithText(Ui.fresh_chat.text()).getBoundsInRoot(),
        onNodeWithText(Ui.desk_pair_another.text()).getBoundsInRoot(),
        onNodeWithText(twelve).getBoundsInRoot(),
        onNodeWithText(word).getBoundsInRoot(),
        onAllNodes(hasContentDescription(label, substring = true)).fetchSemanticsNodes().firstOrNull()
            ?.let { onNode(hasContentDescription(label, substring = true)).getBoundsInRoot() },
    )

    private fun checkBar(b: Bar, at: Int) {
        assertEquals("$at: the buttons stand on one line", b.newSession.cy.value, b.pairAnother.cy.value, 1f)
        assertTrue("$at: the buttons are in the first row, as without usage", b.newSession.top.value < 20f)
        val mark = checkNotNull(b.mark) { "$at: the mark" }
        assertFalse("$at: the link's word is whole, not cut short", b.wordCut)
        assertFalse("$at: the usage figure is whole, not cut short", b.figureCut)
        assertTrue("$at: the name gives way, ahead of the mark: ${b.name} ${mark}", b.name.right <= mark.left + 0.5f.dp)
        assertTrue("$at: the name still shows something, cut with an ellipsis: ${b.name}", b.name.w.value >= 24f)
        assertTrue("$at: the mark is whole, before the link's word: $mark ${b.word}", mark.right <= b.word.left + 0.5f.dp)
        assertTrue("$at: the link's word is whole, before the buttons: ${b.word} ${b.newSession}", b.word.right <= b.newSession.left)
    }

    private fun twelveLetters(usage: JSONObject?) {
        d.close()
        d = FakeDaemon(twelve, lan = true)
        d.snapshot = snapshot(twelve, usage = usage, sessions = listOf(session("s1", state = "resting", title = "A session")))
    }

    @Test fun atTwelveHundredTheButtonsStandOnOneLineAndTheListStartsAsHighAsWithoutUsage() {
        val without = mutableListOf<Float>()
        val with = mutableListOf<Bar>()
        // The bar has 16dp each side: the bar is one line from this window width on.
        for (w in listOf(1200, TOP_BAR_ONE_LINE.value.toInt() + 32)) {
            for (usageOn in listOf(false, true)) {
                twelveLetters(if (usageOn) usage(100.0, 100.0, inHours, inDays) else null)
                runDesktopComposeUiTest(w, 800) {
                    setContent { RootScreen(shell, reduced = true) }
                    pairedWith(d)
                    until("the session") { (Kernel.running?.chats?.size ?: 0) >= 1 }
                    waitForIdle()
                    val b = bar(Ui.desk_link_linked.text().uppercase())
                    if (usageOn) {
                        checkBar(b, w)
                        onNodeWithText("100%", useUnmergedTree = true).assertIsDisplayed()
                        with += b
                        render("usage-bar-$w")
                    } else {
                        without += b.listTop
                    }
                }
                DesktopRig.reset()
            }
        }
        for (i in 0..1) assertEquals("the list starts as high with usage as without: ${with[i].listTop} and ${without[i]}", without[i], with[i].listTop, 0.5f)
    }

    /** The narrowest window the bar is one line in, with the longest word the link has. */
    @Test fun reconnectingStillShowsTheWordAndTheUsageWholeAtTheNarrowestOneLineBar() = runDesktopComposeUiTest(TOP_BAR_ONE_LINE.value.toInt() + 32, 800) {
        twelveLetters(usage(100.0, 100.0, inHours, inDays))
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the session") { (Kernel.running?.chats?.size ?: 0) >= 1 }
        d.down = true
        d.closeSocket()
        until("the link to say so", timeoutMs = 90_000) { Kernel.running?.reach?.condition == ReachState.Reopening }
        waitForIdle()
        checkBar(bar(Ui.desk_link_reconnecting.text().uppercase()), TOP_BAR_ONE_LINE.value.toInt() + 32)
        render("usage-bar-reconnecting-narrowest")
    }

    // ─── 6. Offline ───

    @Test fun offlineTheBoxSaysHowOldItsNumbersAre() = runDesktopComposeUiTest(1200, 900) {
        val seen = now - 2 * 3_600_000L
        val codex = JSONObject().put("present", true).put("isOn", true).put("linked", true)
            .put("identity", JSONObject().put("loggedIn", true).put("tier", "plus"))
            .put("allowance", JSONObject().put("capped", false).put("seenTime", seen).put("shortWindow", JSONObject().put("percentUsed", 12.0).put("refillTime", inHours)))
        d.snapshot = world(usage(31.0, 62.0, inHours, inDays)) { put("codex", codex) }
        up()
        d.down = true
        d.closeSocket()
        until("offline", timeoutMs = 90_000) { Kernel.running?.reach?.condition == ReachState.Cut }
        waitForIdle()
        // The numbers stay, and the box says whose they are and when they're from, as the phone's All servers does.
        mark().assertIsDisplayed()
        open()
        inBox("vega offline").assertExists()
        inBoxPart("These are from").assertExists()
        inBox("62%").assertExists()
        render("usage-offline-1200x900")
    }
}
