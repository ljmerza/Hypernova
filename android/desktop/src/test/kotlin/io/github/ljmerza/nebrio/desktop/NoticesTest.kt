package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.data.BackendStatus
import io.github.ljmerza.nebrio.data.Issue
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.ReachState
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.json
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.refusal
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.session
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.desktop.DesktopRig.main
import io.github.ljmerza.nebrio.desktop.DesktopRig.pairedWith
import io.github.ljmerza.nebrio.desktop.DesktopRig.shell
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The notices above Home's list on the desktop (the phone's `HomeNotices.kt`, drawn from `:sharedui`), through the real screen
 * and hub over real mutual TLS: each card shows on the phone's rule and not otherwise, in the phone's order, and its main
 * action does what the phone's does through the desktop's own ways (docs/PLATFORMS.md, "Notices above the list").
 */
@OptIn(ExperimentalTestApi::class)
class NoticesTest {
    private lateinit var d: FakeDaemon
    private fun word(key: Str, vararg args: Any) = DesktopStrings.getString(key, *args)

    private class StandDesk : DeskActions {
        val browsed = java.util.concurrent.CopyOnWriteArrayList<String>()
        override fun openFolder(folder: File) = true
        override fun copy(text: String) = Unit
        override fun browse(url: String): Boolean { browsed += url; return true }
    }

    private val rested = session("s1", state = "resting", title = "Tune the encoder")

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up(wait: String = "the sessions") {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until(wait) { Kernel.running?.chats != null }
        waitForIdle()
    }

    private fun ComposeUiTest.drop() {
        d.down = true
        d.closeSocket()
        until("offline", timeoutMs = 90_000) { Kernel.running?.reach?.condition == ReachState.Cut }
        waitForIdle()
    }

    private fun identity(condition: String, cause: String? = null, more: JSONObject.() -> Unit = {}) =
        JSONObject().put("condition", condition).apply { if (cause != null) put("cause", cause) }.apply(more)

    private fun provider(ref: String, name: String, category: String, condition: String? = null, spendCap: Boolean = false) =
        JSONObject().put("ref", ref).put("handle", name).put("category", category).put("secretStored", true)
            .apply { if (condition != null) put("standing", JSONObject().put("condition", condition).put("content", "").put("spendCap", spendCap)) }

    private fun ComposeUiTest.top(text: String) = onNodeWithText(text).getBoundsInRoot().top

    // ─── Can't reach the server ───

    @Test fun theOfflineCardIsThePhonesWithItsLogLinkSayingItsOnThePhone() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(rested))
        up()
        onNodeWithText(word(Str.unable_contact, "vega")).assertDoesNotExist()
        drop()
        onNodeWithText(word(Str.unable_contact, "vega")).assertIsDisplayed()
        // The phone's own link to its connection log; the desktop has no such screen yet, and says so.
        onNodeWithText(word(Str.diallog_view)).assertIsDisplayed().performClick()
        waitForIdle()
        assertEquals(Ui.desk_settings_on_phone.text(), shell.toast)
        // And Retry now finds the server again.
        d.down = false
        onNodeWithText(word(Str.redo_now)).performClick()
        until("linked again", timeoutMs = 30_000) { Kernel.running?.reach?.condition == ReachState.Open }
        waitForIdle()
        onNodeWithText(word(Str.unable_contact, "vega")).assertDoesNotExist()
    }

    @Test fun anAppBehindShowsTheDesktopsStepAndNoUpdateButton() = runDesktopComposeUiTest(1100, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(rested))
        up()
        d.latestApk = 2_000_000_000 to "9.9.9"
        d.wire = 3
        d.closeSocket()
        until("the gap", timeoutMs = 60_000) { Kernel.running?.reach?.issue == Issue.AppOutdated }
        waitForIdle()
        onNodeWithText(Ui.desk_gap_app_step.text(), substring = true).assertExists()
        onNodeWithText(word(Str.gap_app_get)).assertDoesNotExist()
        // The gap's note stands in place of "can't reach", and no blank card is drawn under it.
        onNodeWithText(word(Str.unable_contact, "vega")).assertDoesNotExist()
    }

    // ─── The account ───

    @Test fun theAccountCardShowsWhenSignedOutAndNotWhenFine() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(rested)) { put("identity", identity("fine")) }
        up()
        onNodeWithText(word(Str.identity_log_in)).assertDoesNotExist()
        d.push(FakeDaemon.msg("identity.changed") { put("identity", identity("signed_out", "lapsed")) })
        until("the account card") { Kernel.running?.identity?.condition == "signed_out" }
        waitForIdle()
        onNodeWithText(word(Str.identity_logged_out_heading, "vega")).assertIsDisplayed()
        onNodeWithText(word(Str.identity_logged_out_lapsed)).assertIsDisplayed()
        d.push(FakeDaemon.msg("identity.changed") { put("identity", identity("fine")) })
        until("fine again") { Kernel.running?.identity?.condition == "fine" }
        waitForIdle()
        onNodeWithText(word(Str.identity_logged_out_heading, "vega")).assertDoesNotExist()
    }

    @Test fun noAccountCardWhereTheServerHasNoClaudeCode() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(rested)) {
            put("identity", identity("signed_out", "lapsed")).put("claude", JSONObject().put("present", false))
        }
        up()
        onNodeWithText(word(Str.identity_logged_out_heading, "vega")).assertDoesNotExist()
    }

    @Test fun logInAsksHowAndTheChoiceStartsTheSignInOnTheServer() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(rested)) { put("identity", identity("signed_out", "lapsed")) }
        d.on("POST", "/api/identity/signin") { json(200, JSONObject().put("identity", identity("signed_out", "lapsed") { put("signinFlow", JSONObject().put("condition", "waiting").put("link", "https://claude.example/login")) })) }
        up()
        onNodeWithText(word(Str.identity_log_in)).performClick()
        waitForIdle()
        onNodeWithText(word(Str.signin_choice_title)).assertIsDisplayed()
        onNodeWithText(word(Str.signin_subscription)).performClick()
        until("the sign-in asked for") { d.calls("POST", "/api/identity/signin").isNotEmpty() }
        val asked = d.calls("POST", "/api/identity/signin").single()
        assertEquals("plan_signin", JSONObject(asked.body).getString("signinWay"))
        until("the link's page") { Kernel.running?.identity?.signinFlow?.link != null }
        waitForIdle()
        // The page opens in the desktop's own browser, and the code has its box and the clipboard's key.
        val desk = StandDesk()
        val before = shell.desk
        shell.desk = desk
        try {
            onNodeWithText(word(Str.logon_view_page)).assertIsDisplayed().performClick()
            until("the browser") { desk.browsed.isNotEmpty() }
            assertEquals("https://claude.example/login", desk.browsed.single())
        } finally {
            shell.desk = before
        }
        onNodeWithText(word(Str.logon_insert)).assertIsDisplayed()
        // Nothing on this clipboard: Paste says so, and the box stays empty.
        onNodeWithText(word(Str.logon_insert)).performClick()
        waitForIdle()
        assertEquals(word(Str.logon_nothing_to_insert), shell.toast)
        // Typing the code, Send takes it to the server.
        d.ok("POST", "/api/identity/signin/passcode")
        // The search box is the first box; the code's is the card's, under it.
        onAllNodes(hasSetTextAction()).onLast().performTextInput("ABCD-2345")
        waitForIdle()
        onNodeWithText(word(Str.deliver)).performClick()
        until("the code sent") { d.calls("POST", "/api/identity/signin/passcode").isNotEmpty() }
        assertEquals("ABCD-2345", JSONObject(d.calls("POST", "/api/identity/signin/passcode").single().body).getString("passcode"))
    }

    // ─── Providers ───

    @Test fun aProviderWithNoFundsShowsItsCardAndItsActionOpensTheBrowser() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(rested)) {
            put("backends", JSONArray().put(provider("or", "OpenRouter", "openrouter", BackendStatus.CREDIT_OUT)))
        }
        val desk = StandDesk()
        val before = shell.desk
        shell.desk = desk
        try {
            up()
            onNodeWithText(word(Str.backend_panel_no_funds, "OpenRouter")).assertIsDisplayed()
            onNodeWithText(word(Str.backend_put_funds)).performClick()
            until("the browser") { desk.browsed.isNotEmpty() }
            assertEquals("https://openrouter.ai/settings/credits", desk.browsed.single())
        } finally {
            shell.desk = before
        }
    }

    @Test fun aRefusedKeyRepairsOnThePhoneAndSaysSo() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(rested)) {
            put("backends", JSONArray().put(provider("my", "Home model", "self_hosted", BackendStatus.KEY_REFUSED)))
        }
        up()
        onNodeWithText(word(Str.backend_panel_invalid_secret, "Home model")).assertIsDisplayed()
        onNodeWithText(word(Str.backend_repair_secret)).performClick()
        waitForIdle()
        assertEquals(Ui.desk_settings_on_phone.text(), shell.toast)
    }

    @Test fun aProviderThatIsQuietAndHasNoSessionsShowsNoCard() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(rested)) {
            put("backends", JSONArray().put(provider("my", "Home model", "self_hosted", BackendStatus.UNREACHABLE_NOW)))
        }
        up()
        onNodeWithText(word(Str.backend_panel_unresponsive, "Home model")).assertDoesNotExist()
    }

    @Test fun aSessionOnARemovedProviderShowsTheDroppedCardAndItsActionOpensTheSession() = runDesktopComposeUiTest(1200, 800) {
        val held = session("s2", state = "resting", title = "Summarise the logs") {
            put("backendRef", "gone").put("heldUp", JSONObject().put("cause", "backend").put("content", ""))
        }
        d.snapshot = snapshot("vega", sessions = listOf(rested, held)) {
            put("backends", JSONArray().put(provider("or", "OpenRouter", "openrouter")))
        }
        up()
        onNodeWithText(word(Str.backend_dropped_heading)).assertIsDisplayed()
        onNodeWithText(word(Str.view_chat_brief)).performClick()
        waitForIdle()
        until("the session chosen") { shell.chosen(Kernel.activeId.orEmpty()) == "s2" }
    }

    @Test fun noDroppedCardWithoutAnyProviderListed() = runDesktopComposeUiTest(1200, 800) {
        val held = session("s2", state = "resting", title = "Summarise the logs") {
            put("backendRef", "gone").put("heldUp", JSONObject().put("cause", "backend").put("content", ""))
        }
        d.snapshot = snapshot("vega", sessions = listOf(rested, held))
        up()
        onNodeWithText(word(Str.backend_dropped_heading)).assertDoesNotExist()
    }

    // ─── A prompt whose session is gone ───

    @Test fun aLostPromptShowsItsCardAndBeginFreshStartsASessionFromIt() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = "Tune the encoder")))
        up()
        drop()
        val hub = Kernel.running!!
        main { kotlinx.coroutines.runBlocking { hub.deliver("s1", "still there?", emptyList(), false) } }
        d.on("POST", "/api/chats/s1/say") { refusal(404, "chat_missing", "No such session") }
        d.down = false
        main { hub.tryAgain() }
        until("the lost prompt", timeoutMs = 60_000) { hub.strayPrompts().isNotEmpty() }
        waitForIdle()
        onNodeWithText(word(Str.pending_stray_heading)).assertIsDisplayed()
        onNodeWithText("still there?").assertIsDisplayed()
        d.ok("POST", "/api/chats", JSONObject().put("chat", session("s9", state = "busy", title = "Fresh")))
        onNodeWithText(word(Str.pending_begin_fresh)).performClick()
        until("a session started") { d.calls("POST", "/api/chats").isNotEmpty() }
        assertEquals("still there?", JSONObject(d.calls("POST", "/api/chats").single().body).getString("prompt"))
    }

    // ─── Nothing on Home ───

    @Test fun theBlankCardShowsWithNoSessionsAndPointsToHistoryWhenSomeEnded() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega")
        up()
        onNodeWithText(word(Str.blank_heading)).assertIsDisplayed()
        d.push(FakeDaemon.msg("chat.changed") { put("chat", session("e1", state = "over", title = "Old work")) })
        until("an ended session") { Kernel.running?.chats?.any { it.ref == "e1" } == true }
        waitForIdle()
        onNodeWithText(word(Str.blank_calm_heading)).assertIsDisplayed()
        onNodeWithText(word(Str.blank_view_past)).performClick()
        waitForIdle()
        assertEquals(Page.History, shell.page)
    }

    @Test fun noBlankCardWhereThereAreSessions() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(rested))
        up()
        onNodeWithText(word(Str.blank_heading)).assertDoesNotExist()
        onNodeWithText(word(Str.blank_calm_heading)).assertDoesNotExist()
    }

    // ─── Order, search and a narrow window ───

    @Test fun theCardsComeInThePhonesOrderAboveTheSessions() = runDesktopComposeUiTest(1200, 900) {
        val held = session("s2", state = "resting", title = "Summarise the logs") {
            put("backendRef", "gone").put("heldUp", JSONObject().put("cause", "backend").put("content", ""))
        }
        d.snapshot = snapshot("vega", sessions = listOf(rested, held)) {
            put("identity", identity("signed_out", "lapsed"))
            put("backends", JSONArray().put(provider("or", "OpenRouter", "openrouter", BackendStatus.CREDIT_OUT)))
        }
        up()
        val account = top(word(Str.identity_logged_out_heading, "vega"))
        val dropped = top(word(Str.backend_dropped_heading))
        val provider = top(word(Str.backend_panel_no_funds, "OpenRouter"))
        val session = top("Tune the encoder")
        assertTrue("account $account above removed $dropped", account < dropped)
        assertTrue("removed $dropped above provider $provider", dropped < provider)
        assertTrue("provider $provider above the sessions $session", provider < session)
    }

    @Test fun searchPutsTheNoticesAwayButNotTheOfflineCard() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = snapshot("vega", sessions = listOf(rested)) { put("identity", identity("signed_out", "lapsed")) }
        up()
        onNodeWithText(word(Str.identity_logged_out_heading, "vega")).assertIsDisplayed()
        onNode(hasSetTextAction()).performTextInput("encoder")
        waitForIdle()
        onNodeWithText(word(Str.identity_logged_out_heading, "vega")).assertDoesNotExist()
        drop()
        onNodeWithText(word(Str.unable_contact, "vega")).assertIsDisplayed()
    }

    @Test fun aNarrowWindowKeepsEveryCardsButtonsInsideIt() = runDesktopComposeUiTest(420, 700) {
        d.snapshot = snapshot("vega", sessions = listOf(rested)) { put("identity", identity("signed_out", "lapsed")) }
        up()
        for (label in listOf(word(Str.identity_log_in))) {
            val box = onNodeWithText(label).assertIsDisplayed().getBoundsInRoot()
            assertTrue("$label inside 420dp: $box", box.left.value >= 0f && box.right.value <= 420f)
        }
    }
}
