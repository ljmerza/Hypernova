package com.prudnikweb.hypernova.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Identity
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.home.AuthPanel
import com.prudnikweb.hypernova.ui.home.SignInSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** A hub whose account a test sets, and whose sign-in calls land in [calls]. */
private class AccountHub(private val base: DemoStation = DemoStation()) : Station by base {
    var acct by mutableStateOf(Identity(condition = Identity.SIGNED_OUT, cause = "signed_out"))
    val calls = mutableListOf<String>()
    override val identity: Identity get() = acct
    override suspend fun checkIdentity(): Result<Unit> { calls += "checkAccount"; return Result.success(Unit) }
    override val computer get() = base.computer.copy(missingFeatures = unavailable)
    var unavailable by mutableStateOf<Map<String, String>>(emptyMap())
    override suspend fun logIn(onMac: Boolean, console: Boolean, again: Boolean): Result<Unit> { calls += "signIn(onMac=$onMac, console=$console, again=$again)"; return Result.success(Unit) }
    var codeAnswer: Result<Unit> = Result.success(Unit)
    override suspend fun sendLogInCode(code: String): Result<Unit> { calls += "sendSignInCode($code)"; return codeAnswer }
    override suspend fun abandonLogIn(): Result<Unit> { calls += "cancelSignIn"; return Result.success(Unit) }
}

/**
 * Signing Claude Code in again from the phone (ui/home/StartScreen.kt, SignInPanel: the account card's
 * and the chat's): Sign in here or on the server, then each step of the sign-in as the server says
 * it (starting, its page and the code, finishing, failed, on the server), Cancel throughout.
 */
@RunWith(RobolectricTestRunner::class)
class SignInPanelTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val hub = AccountHub()
    private val page = "https://claude.ai/oauth/authorize?code=true&state=FakeState1x0123"

    @Before fun setUp() = resetPrefs()

    private fun show() {
        rule.setContent { Harness(spy) { AuthPanel(hub, "vega", Modifier.padding(16.dp)) } }
        rule.waitForIdle()
    }

    private fun login(state: String, url: String? = null, onMac: Boolean = false, error: String? = null) {
        hub.acct = hub.acct.copy(signinFlow = Identity.Signin(state, url, onMac, error))
        rule.waitForIdle()
    }

    private fun click(text: String) {
        rule.onNodeWithText(text).performClick()
        rule.waitForIdle()
    }

    private val codeField get() = rule.onNode(hasSetTextAction() and hasContentDescription(str(R.string.logon_passcode_cue)))

    @Test fun signInAsksSubscriptionOrApiAndStartsTheOneChosen() {
        show()
        // Nothing starts on Sign in: it asks.
        click(str(R.string.identity_log_in))
        assertEquals(emptyList<String>(), hub.calls)
        rule.onNodeWithText(str(R.string.signin_choice_title)).assertExists()
        rule.snap("signin_choice")
        click(str(R.string.signin_console))
        rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
        assertEquals(listOf("signIn(onMac=false, console=true, again=false)"), hub.calls)
    }

    @Test fun onAMacItsWindowAsksTooAndCancelGoesBack() {
        var cancelled = 0
        rule.setContent { Harness(spy) { AuthPanel(hub, "vega", Modifier.padding(16.dp), onCancel = { cancelled++ }) } }
        rule.waitForIdle()
        click(str(R.string.identity_log_in_computer))
        rule.onNodeWithText(str(R.string.signin_choice_title)).assertExists()
        click(str(R.string.abort))
        assertEquals(1, cancelled)
        rule.onNodeWithText(str(R.string.signin_choice_title)).assertDoesNotExist()
        click(str(R.string.identity_log_in_computer))
        click(str(R.string.signin_subscription))
        rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
        assertEquals(listOf("signIn(onMac=true, console=false, again=false)"), hub.calls)
    }

    @Test fun aLinuxServerHasNoWindowToSignInIn() {
        hub.unavailable = mapOf(com.prudnikweb.hypernova.data.Computer.FEATURE_RAISE_WINDOW to "This server has no screen.")
        show()
        rule.onNodeWithText(str(R.string.identity_log_in)).assertExists()
        rule.onNodeWithText(str(R.string.identity_log_in_computer)).assertDoesNotExist()
    }

    @Test fun signedInAlreadySigningInAgainSaysSoToTheServer() {
        hub.acct = Identity(condition = Identity.FINE)
        rule.setContent { Harness(spy) { AuthPanel(hub, "vega", Modifier.padding(16.dp), choosing = true) } }
        rule.waitForIdle()
        click(str(R.string.signin_console))
        rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
        assertEquals(listOf("signIn(onMac=false, console=true, again=true)"), hub.calls)
    }

    @Test fun theSheetAsksThenShowsTheAddressAndTheCodeBoxThenClosesAndSaysSo() {
        var closed = 0
        rule.setContent { Harness(spy) { SignInSheet(hub, onDismiss = { closed++ }) } }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.signin_replaces, hub.computer.name)).assertDoesNotExist()
        click(str(R.string.signin_console))
        rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
        assertEquals(listOf("signIn(onMac=false, console=true, again=false)"), hub.calls)
        login("code_awaited", url = page)
        rule.onNodeWithText(str(R.string.logon_view_page)).assertExists()
        codeField.assertExists()
        rule.onNodeWithText(str(R.string.signin_choice_title)).assertDoesNotExist()
        assertEquals(0, closed)
        hub.acct = hub.acct.copy(condition = Identity.FINE, signinFlow = null)
        rule.waitForIdle()
        assertEquals(1, closed)
        assertEquals(listOf(str(R.string.signin_done)), spy.toasts)
    }

    @Test fun theSheetSaysWhatSigningInAgainDoesAndCancelClosesItQuietly() {
        hub.acct = Identity(condition = Identity.FINE)
        var closed = 0
        rule.setContent { Harness(spy) { SignInSheet(hub, onDismiss = { closed++ }) } }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.signin_replaces, hub.computer.name)).assertExists()
        click(str(R.string.abort))
        assertEquals(1, closed)
        assertTrue(spy.toasts.isEmpty())
    }

    @Test fun whatTheServerSaysOfACodeIsInTheSheetNotInAToastBehindIt() {
        hub.codeAnswer = Result.failure(RuntimeException("That isn't the whole code. Copy it again from the sign-in page."))
        rule.setContent { Harness(spy) { SignInSheet(hub, onDismiss = {}) } }
        rule.waitForIdle()
        login("code_awaited", url = page)
        codeField.performTextReplacement("half")
        rule.waitForIdle()
        click(str(R.string.deliver))
        rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
        rule.onNodeWithText("That isn't the whole code. Copy it again from the sign-in page.").assertExists()
        assertTrue(spy.toasts.isEmpty())
    }

    @Test fun aSignInCancelledFromTheSheetClosesItWithoutSayingItWorked() {
        var closed = 0
        rule.setContent { Harness(spy) { SignInSheet(hub, onDismiss = { closed++ }) } }
        rule.waitForIdle()
        login("code_awaited", url = page)
        click(str(R.string.abort))
        rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
        hub.acct = hub.acct.copy(signinFlow = null)
        rule.waitForIdle()
        assertEquals(1, closed)
        assertTrue(spy.toasts.isEmpty())
    }

    @Test fun eachStepOfASignInAsTheServerSaysIt() {
        show()
        login("launching")
        rule.onNodeWithText(str(R.string.logon_booting, "vega")).assertExists()
        rule.onNodeWithText(str(R.string.identity_log_in)).assertDoesNotExist()
        login("wrapping_up")
        rule.onNodeWithText(str(R.string.logon_finishing)).assertExists()
        // On the server: one line and Cancel, no page and no code here.
        login("code_awaited", onMac = true)
        rule.onNodeWithText(str(R.string.logon_on_computer)).assertExists()
        rule.onNodeWithText(str(R.string.logon_view_page)).assertDoesNotExist()
        click(str(R.string.abort))
        assertEquals(listOf("cancelSignIn"), hub.calls)
    }

    @Test fun thePageOpensAndItsCodeIsPastedAndSent() {
        show()
        login("code_awaited", url = page)
        rule.onNodeWithText(str(R.string.logon_steps)).assertExists()
        rule.snap("signin_waiting_code")
        // The page opens in the browser.
        click(str(R.string.logon_view_page))
        val opened = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened.action)
        assertEquals(page, opened.dataString)
        // Paste with nothing copied says so; with the code copied it fills the field, and Send sends it.
        click(str(R.string.logon_insert))
        assertEquals(listOf(str(R.string.logon_nothing_to_insert)), spy.toasts)
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("code", "  AuthCode0123#FakeState1x0123 "))
        click(str(R.string.logon_insert))
        codeField.assertExists()
        rule.onNodeWithText("AuthCode0123#FakeState1x0123").assertExists()
        click(str(R.string.deliver))
        rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
        assertEquals(listOf("sendSignInCode(AuthCode0123#FakeState1x0123)"), hub.calls)
        // Sent: the field is empty again, ready for the next one.
        rule.onNodeWithText("AuthCode0123#FakeState1x0123").assertDoesNotExist()
    }

    @Test fun aRefusedCodeSaysSoOverTheField() {
        show()
        login("code_awaited", url = page, error = "That code was turned down. The sign-in started over.")
        rule.onNodeWithText("That code was turned down. The sign-in started over.").assertExists()
        rule.onNodeWithText(str(R.string.logon_steps)).assertDoesNotExist()
        codeField.assertExists()
    }

    @Test fun aFailedSignInOffersTryAgainTheSameWay() {
        show()
        login("broke", onMac = true)
        rule.onNodeWithText(str(R.string.logon_broke)).assertExists()
        click(str(R.string.redo_attempt))
        hub.acct = hub.acct.copy(signinFlow = Identity.Signin("broke", null, false, "Signing in timed out.", console = true))
        rule.waitForIdle()
        rule.onNodeWithText("Signing in timed out.").assertExists()
        click(str(R.string.redo_attempt))
        click(str(R.string.abort))
        assertEquals(listOf("signIn(onMac=true, console=false, again=false)", "signIn(onMac=false, console=true, again=false)", "cancelSignIn"), hub.calls)
        assertTrue(spy.toasts.isEmpty())
    }
}
