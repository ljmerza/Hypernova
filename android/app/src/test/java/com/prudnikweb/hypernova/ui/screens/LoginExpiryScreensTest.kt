package com.prudnikweb.hypernova.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Account
import com.prudnikweb.hypernova.data.AgentKind
import com.prudnikweb.hypernova.data.AgentSettingsReply
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.SlashCommand
import com.prudnikweb.hypernova.data.TermLink
import com.prudnikweb.hypernova.ui.components.AttentionStore
import com.prudnikweb.hypernova.ui.home.Everywhere
import com.prudnikweb.hypernova.ui.home.HomeScreen
import com.prudnikweb.hypernova.ui.home.LoginExpiryClock
import com.prudnikweb.hypernova.ui.home.loginExpiryCard
import com.prudnikweb.hypernova.ui.home.phoneDate
import com.prudnikweb.hypernova.ui.home.phoneDay
import com.prudnikweb.hypernova.ui.session.CommandPicks
import com.prudnikweb.hypernova.ui.session.CommandPicksStore
import com.prudnikweb.hypernova.ui.session.CommandsTab
import com.prudnikweb.hypernova.ui.session.SessionScreen
import com.prudnikweb.hypernova.ui.settings.AgentSettingsScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.TimeZone

/**
 * When the Claude sign-in ends (docs/DECISIONS.md, "When the Claude sign-in ends"): Settings' line, Home's notice
 * within 10 days (amber in the last 2, swiped away until the next day, each server's own with All servers), and
 * /logout asking first because it signs out every session on the computer. At the owner's width (about 378dp) and
 * small text size (0.85), on a fixed clock in UTC.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h840dp")
class LoginExpiryScreensTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val zone = TimeZone.getDefault()

    private companion object {
        const val NOW = 1_794_000_000_000L   // 2026-11-06T21:20:00Z
        /** What Claude Code reports for a sign-in whose earliest end (what the phone shows, owner "1") is [shown]. */
        fun reported(shown: Long) = shown + com.prudnikweb.hypernova.data.LoginExpiry.EARLY_MS
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
        const val SMALL = 0.85f
    }

    @Before fun setUp() {
        resetPrefs()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        LoginExpiryClock.now = { NOW }
        AttentionStore.undo(loginExpiryCard(FakeHub()))
    }

    @After fun tearDown() {
        TimeZone.setDefault(zone)
        LoginExpiryClock.now = { System.currentTimeMillis() }
    }

    private fun ending(at: Long?, base: FakeHub = FakeHub(sessions = emptyList(), approvals = emptyMap(), transcripts = emptyMap()), state: String = Account.OK) =
        Ending(base, Account(state = state, plan = "max", loginExpiresAt = at?.let(::reported)))

    /** A hub whose account a test can change, so the screen reads it, and the clock, again. */
    private class Ending(base: FakeHub, first: Account) : Hub by base {
        var acc by androidx.compose.runtime.mutableStateOf(first)
        override val account get() = acc
    }

    private fun small(content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, SMALL)) { content() }
            }
        }
        rule.waitForIdle()
    }

    private fun home(hub: Hub, everywhere: Everywhere? = null) =
        small { HomeScreen(hub, project = null, onClearProject = {}, onOpen = {}, onNewSession = {}, settings = {}, everywhere = everywhere) }

    private fun title(server: String, at: Long) = str(R.string.login_expiry_title_on, server, phoneDate(context, at))
    private fun hoursTitle(server: String, n: Int) = context.resources.getQuantityString(R.plurals.login_expiry_title_hours, n, n, server)

    // ─── Settings › Claude Code › Account details ───

    private fun settings(hub: Hub) = small { AgentSettingsScreen(hub, AgentSettingsReply.CLAUDE, onBack = {}) }

    @Test fun settingsSaysSignedInUntilTheDateInThePhonesFormat() {
        settings(ending(NOW + 20 * DAY))
        rule.onNodeWithText(str(R.string.login_expiry_until, phoneDate(context, NOW + 20 * DAY))).assertIsDisplayed()
        assertEquals("Nov 26, 2026", phoneDate(context, NOW + 20 * DAY))
        rule.snap("login_expiry_settings")
    }

    @Test fun settingsCountsHoursInTheLast48() {
        settings(ending(NOW + 30 * HOUR))
        rule.onNodeWithText(context.resources.getQuantityString(R.plurals.login_expiry_until_hours, 30, 30)).assertIsDisplayed()
    }

    @Test fun settingsSaysNothingWhenTheEndIsntKnown() {
        settings(ending(null))
        rule.onNodeWithText(str(R.string.as_account)).assertExists()
        rule.onNodeWithText("Signed in until", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Sign-in ends", substring = true).assertDoesNotExist()
    }

    // ─── Home's notice ───

    @Test fun homeShowsAQuietNoticeWithin10Days() {
        home(ending(NOW + 6 * DAY))
        rule.onNodeWithText(title("z2", NOW + 6 * DAY)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.login_expiry_body)).assertIsDisplayed()
        rule.snap("login_expiry_home")
    }

    @Test fun homesNoticeIsAmberInTheLast2Days() {
        home(ending(NOW + 30 * HOUR))
        rule.onNodeWithText(hoursTitle("z2", 30)).assertIsDisplayed()
        rule.snap("login_expiry_home_amber")
    }

    @Test fun homeShowsNothingFurtherOffPastTheEndOrUnknown() {
        val hub = ending(NOW + 10 * DAY + HOUR)
        home(hub)
        rule.onNodeWithText(str(R.string.login_expiry_body)).assertDoesNotExist()
        // Exactly 10 days: it's there.
        hub.acc = hub.acc.copy(loginExpiresAt = reported(NOW + 10 * DAY))
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.login_expiry_body)).assertIsDisplayed()
        for (at in listOf(NOW - HOUR, NOW, null)) {
            hub.acc = hub.acc.copy(loginExpiresAt = at?.let(::reported))
            rule.waitForIdle()
            rule.onNodeWithText(str(R.string.login_expiry_body)).assertDoesNotExist()
        }
    }

    @Test fun pastTheEndItsTheSignedOutCardNotThis() {
        home(ending(NOW + 6 * DAY, state = Account.LOGGED_OUT))
        rule.onNodeWithText(str(R.string.login_expiry_body)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.account_signed_out_title, "z2")).assertIsDisplayed()
    }

    @Test fun swipedAwayItStaysAwayUntilTheNextDay() {
        val hub = ending(NOW + 6 * DAY)
        val state = com.prudnikweb.hypernova.data.LoginExpiry.attention(NOW + 6 * DAY, com.prudnikweb.hypernova.data.LoginExpiry.Tone.Calm, phoneDay(NOW))
        AttentionStore.dismiss(loginExpiryCard(hub), state)
        AttentionStore.settle(loginExpiryCard(hub))
        home(hub)
        rule.onNodeWithText(title("z2", NOW + 6 * DAY)).assertDoesNotExist()
        // Later the same day it stays away (the screen reads the account and the clock again).
        LoginExpiryClock.now = { NOW + 2 * HOUR }
        hub.acc = hub.acc.copy(plan = "pro")
        rule.waitForIdle()
        rule.onNodeWithText(title("z2", NOW + 6 * DAY)).assertDoesNotExist()
        // The next day it's back.
        LoginExpiryClock.now = { NOW + DAY }
        hub.acc = hub.acc.copy(plan = "max")
        rule.waitForIdle()
        rule.onNodeWithText(title("z2", NOW + 6 * DAY)).assertIsDisplayed()
        AttentionStore.undo(loginExpiryCard(hub))
    }

    @Test fun signInAgainOpensTheSignInForThatServer() {
        home(ending(NOW + 6 * DAY))
        rule.onNodeWithText(str(R.string.account_sign_in_again)).performClick()
        rule.waitForIdle()
        // The sign-in sheet: subscription or API first, as everywhere (SignInPanel).
        rule.onNodeWithText(str(R.string.signin_subscription)).assertExists()
    }

    @Test fun withAllServersEachServersOwnDate() {
        val z2 = ending(NOW + 6 * DAY)
        val mini = ending(NOW + 3 * DAY, FakeHub(sessions = emptyList(), mac = Samples.mac().copy(name = "mini"), approvals = emptyMap(), transcripts = emptyMap()))
        val calm = ending(NOW + 40 * DAY, FakeHub(sessions = emptyList(), mac = Samples.mac().copy(name = "far"), approvals = emptyMap(), transcripts = emptyMap()))
        val e = Everywhere(
            listOf(
                ServerStatus("z2", "z2", LinkState.Connected, needsYou = 0, active = true) to z2,
                ServerStatus("mini", "mini", LinkState.Connected, needsYou = 0, active = false) to mini,
                ServerStatus("far", "far", LinkState.Connected, needsYou = 0, active = false) to calm,
            ),
            pickedName = "z2", onOpen = { _, _ -> }, onNewSession = {},
        )
        home(z2, e)
        rule.onNodeWithText(title("z2", NOW + 6 * DAY)).assertIsDisplayed()
        rule.onNodeWithText(title("mini", NOW + 3 * DAY)).assertIsDisplayed()
        rule.onNodeWithText("far", substring = true).assertDoesNotExist()
    }

    // ─── /logout asks first ───

    private val id = "s-logout"
    private fun session(codex: Boolean = false) =
        Samples.session(id, "Sign-out", SessionState.Idle, 1).copy(term = TermLink("t-logout", mac = 0, phone = 0), agent = if (codex) AgentKind.CODEX else AgentKind.CLAUDE)

    private fun chat(s: Session): FakeHub {
        val hub = FakeHub(sessions = listOf(s), approvals = emptyMap(), transcripts = emptyMap())
        small { SessionScreen(hub, id, onBack = {}) }
        return hub
    }

    private fun type(text: String) {
        rule.onNode(hasSetTextAction()).performTextInput(text)
        rule.waitForIdle()
        rule.onNode(hasContentDescription(str(R.string.send))).performClick()
        rule.waitForIdle()
    }

    private val confirmTitle get() = str(R.string.logout_confirm_title, "z2")
    private fun sent(hub: FakeHub) = hub.calls.filter { it.startsWith("send") }

    @Test fun logoutFromTheBoxAsksFirstAndCancelSendsNothing() {
        val hub = chat(session())
        type("/logout")
        rule.onNodeWithText(confirmTitle).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.logout_confirm_line, "z2")).assertIsDisplayed()
        assertEquals("nothing sent before the confirm", emptyList<String>(), sent(hub))
        // The pop-up's arrival over, as the other dialogs' pictures wait for it: a hand-advanced clock with no
        // idle after it caught the dialog's own window mid-rise in some runs (narrower by a few dp).
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        rule.snap("logout_confirm")
        rule.onNodeWithText(str(R.string.cancel)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(confirmTitle).assertDoesNotExist()
        assertEquals("nothing sent on Cancel", emptyList<String>(), sent(hub))
    }

    @Test fun logoutFromTheBoxGoesOnSignOut() {
        val hub = chat(session())
        type("/logout")
        rule.onNodeWithText(str(R.string.logout_confirm_yes)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(confirmTitle).assertDoesNotExist()
        assertEquals(listOf("send($id, /logout)"), sent(hub))
    }

    @Test fun codexsOwnLogoutIsLeftAlone() {
        val hub = chat(session(codex = true))
        type("/logout")
        rule.onNodeWithText(confirmTitle).assertDoesNotExist()
        assertEquals(listOf("send($id, /logout)"), sent(hub))
    }

    /**
     * The Commands tab still doesn't list /logout, pinned or not (DECISIONS, "Commands in the session sheet", 6), so it
     * has no one-tap way to it; its send asks first all the same, should it ever be listed.
     */
    @Test fun theCommandsTabStillDoesntListLogoutEvenPinned() {
        CommandPicksStore.save(CommandPicks(pinned = listOf("logout")))
        val hub = FakeHub(sessions = listOf(session()), approvals = emptyMap(), transcripts = emptyMap())
        hub.slashCommands = listOf(
            SlashCommand("logout", "Sign out from your Anthropic account", "", emptyList(), builtin = true),
            SlashCommand("status", "Show status", "", emptyList(), builtin = true),
        )
        small { CommandsTab(hub, session(), onDismiss = {}) }
        rule.waitUntil(3_000) { rule.onAllNodes(hasText("/status")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("/logout").assertDoesNotExist()
        assertTrue(hub.calls.toString(), sent(hub).isEmpty())
    }
}
