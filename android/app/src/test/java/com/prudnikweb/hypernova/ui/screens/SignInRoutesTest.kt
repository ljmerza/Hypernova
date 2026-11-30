package com.prudnikweb.hypernova.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.EngineKind
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.Shortcut
import com.prudnikweb.hypernova.data.TtyLine
import com.prudnikweb.hypernova.data.Dialog
import com.prudnikweb.hypernova.ui.session.CommandsTab
import com.prudnikweb.hypernova.ui.session.SessionScreen
import com.prudnikweb.hypernova.ui.session.isSignInCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The ways into a sign-in from a session (the owner's "I was able to select the subscription or the
 * API ... after that I didn't show me the long URL"): a /login goes to the app's own, and Claude
 * Code's own, on the terminal's screen, gets a card that says where to go instead of a dead end.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "+h900dp")
class SignInRoutesTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val id = "s-login"

    @Before fun setUp() = resetPrefs()

    /** /login's first screen as the daemon reads it (daemon/test/fixtures/login-screens/login-method.txt). */
    private val method = Dialog(
        ref = "m-login", heading = "Login", mainText = listOf("Select login method:"),
        alternatives = listOf(Dialog.Choice("Claude account with subscription", null, false), Dialog.Choice("Anthropic Console account", null, false)),
        caret = 0, beyondShown = false, backOut = true, alternate = null,
    )

    private fun session(codex: Boolean = false, build: Chat.() -> Chat = { this }) =
        Samples.session(id, "Sign-in", ChatState.Resting, 1).copy(tty = TtyLine("t-login", computerCols = 0, handsetCols = 0), engine = if (codex) EngineKind.CODEX else EngineKind.CLAUDE).build()

    private fun chat(s: Chat): DemoStation {
        val hub = DemoStation(sessions = listOf(s), approvals = emptyMap(), transcripts = emptyMap())
        rule.setContent { Harness(spy) { SessionScreen(hub, id, onBack = {}) } }
        rule.waitForIdle()
        return hub
    }

    private fun send(text: String) {
        rule.onNode(hasSetTextAction()).performTextInput(text)
        rule.waitForIdle()
        rule.onNode(hasContentDescription(str(R.string.send))).performClick()
        rule.waitForIdle()
    }

    @Test fun onlyTheCommandItselfIsASignIn() {
        assertTrue(isSignInCommand("/login"))
        assertTrue(isSignInCommand("  /login "))
        assertFalse(isSignInCommand("/logout"))
        assertFalse(isSignInCommand("/login please"))
        assertFalse(isSignInCommand("login"))
    }

    @Test fun aLoginFromTheBoxGoesToTheSignInNotIntoTheTerminal() {
        val hub = chat(session())
        send("/login ")
        assertEquals(listOf("signIn"), spy.opened)
        assertTrue("nothing typed: ${hub.calls}", hub.calls.none { it.startsWith("send") })
        rule.onNodeWithText("/login", substring = true).assertDoesNotExist()
    }

    @Test fun anythingElseFromTheBoxStillGoes() {
        val hub = chat(session())
        // Not /logout: that one asks first now (LoginExpiryScreensTest).
        send("/status")
        assertEquals(emptyList<String>(), spy.opened)
        assertTrue(hub.calls.toString(), hub.calls.any { it.startsWith("send") })
    }

    @Test fun codexKeepsItsOwnSlashes() {
        val hub = chat(session(codex = true))
        send("/login")
        assertEquals(emptyList<String>(), spy.opened)
        assertTrue(hub.calls.toString(), hub.calls.any { it.startsWith("send") })
    }

    @Test fun claudeCodesOwnSignInInTheTerminalGetsOneCardWithTheWaysOut() {
        // The code prompt: no menu, the session needs you. It used to be "Claude is waiting in the terminal".
        val hub = chat(session { copy(condition = ChatState.YourTurn, loginScreen = true) })
        rule.onNodeWithText(str(R.string.signin_terminal_title)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.waiting_terminal_title, "Claude")).assertDoesNotExist()
        rule.snap("signin_terminal_card")
        rule.onNodeWithText(str(R.string.open_terminal)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("terminal:$id"), spy.opened)
        rule.onNodeWithText(str(R.string.signin_here)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("terminal:$id", "signIn"), spy.opened)
        assertTrue("Esc closes /login's screens: ${hub.calls}", hub.calls.any { it.startsWith("interrupt") })
    }

    @Test fun itsMenuIsThatCardTooNotButtonsLeadingNowhere() {
        chat(session { copy(condition = ChatState.YourTurn, loginScreen = true, dialog = method) })
        rule.onNodeWithText(str(R.string.signin_terminal_title)).assertIsDisplayed()
        rule.onNodeWithText("Claude account with subscription").assertDoesNotExist()
    }

    @Test fun aMenuThatIsntASignInStaysAMenu() {
        chat(session { copy(condition = ChatState.YourTurn, dialog = method) })
        rule.onNodeWithText("Claude account with subscription").assertIsDisplayed()
        rule.onNodeWithText(str(R.string.signin_terminal_title)).assertDoesNotExist()
    }

    @Test fun anotherWaitInTheTerminalStillSaysSo() {
        chat(session { copy(condition = ChatState.YourTurn) })
        rule.onNodeWithText(str(R.string.waiting_terminal_title, "Claude")).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.signin_terminal_title)).assertDoesNotExist()
    }

    @Test fun theCommandsTabsLoginGoesToTheSignInToo() {
        val hub = DemoStation(sessions = listOf(session()), approvals = emptyMap(), transcripts = emptyMap())
        hub.slashCommands = listOf(Shortcut("login", "Sign in", "", emptyList(), stock = true))
        var dismissed = 0
        rule.setContent { Harness(spy) { CommandsTab(hub, session(), onDismiss = { dismissed++ }) } }
        rule.waitUntil(3_000) { rule.onAllNodes(androidx.compose.ui.test.hasText("/login")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("/login").performClick()
        rule.waitForIdle()
        assertEquals(listOf("signIn"), spy.opened)
        assertEquals(1, dismissed)
        assertTrue(hub.calls.toString(), hub.calls.none { it.startsWith("send") })
    }
}
