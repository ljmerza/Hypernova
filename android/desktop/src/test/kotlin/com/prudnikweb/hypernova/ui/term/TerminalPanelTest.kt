package com.prudnikweb.hypernova.ui.term

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onRoot
import androidx.compose.foundation.layout.size
import com.prudnikweb.hypernova.data.term.TermKey
import com.prudnikweb.hypernova.data.term.TermWords
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TerminalPanelTest {
    private val look = TermLook(
        background = Color.Black, keyFill = Color.DarkGray, keyFillAccent = Color.Gray, ink = Color.White,
        inkMuted = Color.LightGray, inkDisabled = Color.Gray, accent = Color.Cyan, scrim = Color(0x99000000),
        body = TextStyle(fontSize = 14.sp), keyLabel = TextStyle(fontSize = 13.sp),
        side = 16.dp,
    )

    private val keys = ArrayList<TermKey>()
    private var pastes = 0
    private var keyboards = 0
    private var latests = 0
    private var backs = 0
    private var connects = 0
    private val state = TerminalState({ connects++; Result.success(Unit) }, { true }, { 0L }, {})

    private fun ComposeUiTest.show(words: TermWords = TermWords.default) {
        setContent {
            TerminalPanel(
                state, look,
                surface = { m -> Box(m.testTag("surface")) },
                onKey = { keys.add(it) }, onPaste = { pastes++ }, onKeyboard = { keyboards++ },
                onLatest = { latests++ }, onBack = { backs++ },
                words = words,
            )
        }
    }

    private fun live() = state.pageState(80, 24, 0)

    @Test fun connectingLineUntilInfoKnown() = runComposeUiTest {
        show()
        onNodeWithTag("surface").assertExists()
        onNodeWithText("Connecting…").assertIsDisplayed()
        live()
        state.socketClosed()
        waitForIdle()
        assertEquals(TerminalStatus.Connecting, state.status)
        onNodeWithText("Connecting…").assertDoesNotExist()
    }

    @Test fun lostShowsProblemOrWordsAndReconnects() = runComposeUiTest {
        show()
        live()
        repeat(4) { state.socketClosed() }
        waitForIdle()
        assertEquals(TerminalStatus.Lost, state.status)
        onNodeWithText("The connection to this terminal dropped.").assertIsDisplayed()
        val key = state.connectKey
        onNodeWithText("Connect again").performClick()
        assertTrue(key != state.connectKey)
        assertEquals(TerminalStatus.Connecting, state.status)
    }

    @Test fun lostShowsTheProblem() = runComposeUiTest {
        val failing = TerminalState({ Result.failure(RuntimeException("Server unreachable")) }, { true }, { 0L }, {})
        setContent {
            TerminalPanel(failing, look, { m -> Box(m) }, {}, {}, {}, {}, {})
        }
        failing.pageReady()
        kotlinx.coroutines.runBlocking { failing.connectNow() }
        waitForIdle()
        onNodeWithText("Server unreachable").assertIsDisplayed()
        onNodeWithText("Connect again").assertIsDisplayed()
    }

    @Test fun endedShowsBack() = runComposeUiTest {
        show()
        state.sessionEnded()
        waitForIdle()
        onNodeWithText("The session is over.").assertIsDisplayed()
        onNodeWithText("Back").performClick()
        assertEquals(1, backs)
        onNodeWithText("Connect again").assertDoesNotExist()
    }

    @Test fun backToLatestOnlyWhileLiveAndAway() = runComposeUiTest {
        show()
        state.onScrolled(true)
        waitForIdle()
        onNodeWithText("Back to latest").assertDoesNotExist()
        live()
        waitForIdle()
        onNodeWithText("Back to latest").assertIsDisplayed().performClick()
        assertEquals(1, latests)
        state.onScrolled(false)
        waitForIdle()
        onNodeWithText("Back to latest").assertDoesNotExist()
    }

    @Test fun keyRowCallsEverything() = runComposeUiTest {
        show()
        live()
        waitForIdle()
        onNodeWithText("Esc").performClick()
        onNodeWithText("Tab").performClick()
        onNodeWithText("⇧Tab").performClick()
        onNodeWithContentDescription("Up arrow").performClick()
        onNodeWithContentDescription("Down arrow").performClick()
        onNodeWithContentDescription("Left arrow").performClick()
        onNodeWithContentDescription("Right arrow").performClick()
        onNodeWithText("^C").performClick()
        onNodeWithText("/").performClick()
        onNodeWithText("↵").performClick()
        assertEquals(
            listOf(
                TermKey.Esc, TermKey.Tab, TermKey.ShiftTab, TermKey.Up, TermKey.Down, TermKey.Left, TermKey.Right,
                TermKey.CtrlC, TermKey.Slash, TermKey.Enter,
            ),
            keys,
        )
        onNodeWithText("Paste").performClick()
        assertEquals(1, pastes)
        onNodeWithContentDescription("Keyboard").performClick()
        assertEquals(1, keyboards)
        onNodeWithContentDescription("Tap so the next key uses Ctrl").performClick()
        assertTrue(state.ctrlArmed)
        onNodeWithContentDescription("Ctrl is on for the next key you press").assertExists().performClick()
        assertTrue(!state.ctrlArmed)
    }

    @Test fun disabledKeysIgnoreTapsButKeyboardDoesNot() = runComposeUiTest {
        show()
        onNodeWithText("Esc").assertIsNotEnabled().performClick()
        onNodeWithText("↵").assertIsNotEnabled().performClick()
        onNodeWithText("Paste").performClick()
        onNodeWithContentDescription("Tap so the next key uses Ctrl").performClick()
        assertTrue(keys.isEmpty())
        assertEquals(0, pastes)
        assertTrue(!state.ctrlArmed)
        onNodeWithContentDescription("Keyboard").assertIsEnabled().performClick()
        assertEquals(1, keyboards)
        onNodeWithText("⌨").assertExists()
    }

    @Test fun keysCarryDescriptions() = runComposeUiTest {
        show()
        for (d in listOf("Up arrow", "Down arrow", "Left arrow", "Right arrow", "Tap so the next key uses Ctrl", "Keyboard")) {
            onNodeWithContentDescription(d).assertExists()
        }
    }

    @Test fun customWords() = runComposeUiTest {
        val words = object : TermWords() {
            override val connecting = "Verbinden…"
            override val keyEsc = "Ausw"
            override val keyboard = "Tastatur"
            override val up = "Pfeil hoch"
            override val ended = "Sitzung beendet."
            override val back = "Zurück"
        }
        show(words)
        onNodeWithText("Verbinden…").assertIsDisplayed()
        onNodeWithText("Ausw").assertExists()
        onNodeWithContentDescription("Tastatur").assertExists()
        onNodeWithContentDescription("Pfeil hoch").assertExists()
        state.sessionEnded()
        waitForIdle()
        onNodeWithText("Sitzung beendet.").assertIsDisplayed()
        onNodeWithText("Zurück").performClick()
        assertEquals(1, backs)
    }

    // Change 1: the side margin comes from the host.

    private fun ComposeUiTest.showSized(side: Dp) {
        setContent {
            TerminalPanel(
                state, look.copy(side = side),
                surface = { m -> Box(m.testTag("surface")) },
                onKey = { keys.add(it) }, onPaste = { pastes++ }, onKeyboard = { keyboards++ },
                onLatest = { latests++ }, onBack = { backs++ },
                modifier = Modifier.size(400.dp, 600.dp),
            )
        }
    }

    private val sides = listOf(0.dp, 12.dp, 24.dp)

    private fun near(expected: Dp, actual: Dp) =
        assertTrue(kotlin.math.abs(expected.value - actual.value) < 0.5f, "expected $expected, was $actual")

    @Test fun connectingWordsStartSideFromTheStart() {
        for (side in sides) runComposeUiTest {
            showSized(side)
            val b = onNodeWithText("Connecting…").getBoundsInRoot()
            near(side, b.left)
            near(20.dp, b.top)
        }
    }

    @Test fun backToLatestEndsSideFromTheEnd() {
        for (side in sides) runComposeUiTest {
            showSized(side)
            live()
            state.onScrolled(true)
            waitForIdle()
            val surface = onNodeWithTag("surface").getBoundsInRoot()
            val b = onNodeWithText("Back to latest").getBoundsInRoot()
            near(surface.right - side, b.right)
            near(surface.bottom - 16.dp, b.bottom)
        }
    }

    @Test fun keyRowEdgesAreSideFromTheRowsEnds() {
        for (side in sides) runComposeUiTest {
            showSized(side)
            val root = onRoot().getBoundsInRoot()
            val esc = onNodeWithTag(KeyTagPrefix + "Esc", useUnmergedTree = true).getBoundsInRoot()
            val keyboard = onNodeWithTag(KeyTagPrefix + "⌨", useUnmergedTree = true).getBoundsInRoot()
            val enter = onNodeWithTag(KeyTagPrefix + "↵", useUnmergedTree = true).getBoundsInRoot()
            val tab = onNodeWithTag(KeyTagPrefix + "Tab", useUnmergedTree = true).getBoundsInRoot()
            near(root.left + side, esc.left)
            near(root.right - side, keyboard.right)
            near(6.dp, keyboard.left - enter.right)
            near(6.dp, tab.left - esc.right)
            near(36.dp, esc.bottom - esc.top)
            // The touch target still takes half of the gap after the key and the whole row height.
            val escTarget = onNodeWithText("Esc").getBoundsInRoot()
            near(esc.right + 3.dp, escTarget.right)
            near(48.dp, escTarget.bottom - escTarget.top)
        }
    }

    @Test fun messagePanelKeepsSideFromEachEdge() {
        for (side in sides) runComposeUiTest {
            setContent {
                TerminalPanel(
                    state, look.copy(side = side), { m -> Box(m) }, {}, {}, {}, {}, {},
                    words = object : TermWords() {
                        override val ended = "The session is over, and this sentence is long enough to need the panel's whole width."
                    },
                    modifier = Modifier.size(300.dp, 600.dp),
                )
            }
            state.sessionEnded()
            waitForIdle()
            val text = onNodeWithText("The session is over", substring = true).getBoundsInRoot()
            // The panel's 20dp inner space stays; the panel is side in from each edge.
            assertTrue(text.left >= side + 20.dp - 0.5.dp, "left ${text.left}")
            assertTrue(text.right <= 300.dp - side - 20.dp + 0.5.dp, "right ${text.right}")
        }
    }
}
