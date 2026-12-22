package io.github.ljmerza.nebrio.ui.screens

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.data.AgentSettingsTooOld
import io.github.ljmerza.nebrio.data.ClaudeStatusBook
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.StationException
import io.github.ljmerza.nebrio.ui.components.KitScreen
import io.github.ljmerza.nebrio.ui.settings.ClaudeCodeSection
import io.github.ljmerza.nebrio.ui.settings.ClaudeStatusClock
import io.github.ljmerza.nebrio.ui.settings.readAgo
import io.github.ljmerza.nebrio.ui.settings.signInWords
import io.github.ljmerza.nebrio.data.StatusSignIn
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A hub whose server answers Claude Code's /status from the contract fixtures; every ask is written down. */
internal class StatusHub(val server: String = "vega", private val base: DemoStation = DemoStation()) : Station by base {
    val calls = mutableListOf<String>()
    /** Whether sessions on Default follow it (null: a server from before the setting), what was set, and a refusal of that. */
    var follow: Boolean? = null
    val puts = mutableListOf<Boolean>()
    var refuse: Exception? = null
    var look: Result<JSONObject> = Result.success(ScreenFixtures.json("rest-agent-status"))
    var again: Result<JSONObject> = Result.success(ScreenFixtures.json("rest-agent-status-none"))
    override val computer get() = base.computer.copy(name = server)
    override suspend fun agentExt(method: String, path: String, body: JSONObject?, slow: Boolean): Result<JSONObject> {
        // A server from before isolated sessions (their page is IsolatedSettingsPageTest's; Claude Code no longer asks).
        if (path.startsWith("/api/isolated/")) return Result.failure(AgentSettingsTooOld("Update this server."))
        // Likewise one from before saved accounts (their part is AccountsSectionTest's): the section draws nothing of them.
        if (path.startsWith("/api/accounts")) return Result.failure(AgentSettingsTooOld("Update this server."))
        if (path == FOLLOW) {
            val put = body?.optBoolean("isOn")
            if (follow != null && put != null) puts += put
            return (if (put != null && refuse != null) Result.failure(refuse!!) else follow?.let { f -> Result.success(JSONObject().put("isOn", put ?: f)) })
                ?: Result.failure(AgentSettingsTooOld("Update this server."))
        }
        calls += "$method $path"
        return when (path.substringBefore('?')) {
            "/api/engines/health-report" -> look
            "/api/engines/health-report/refresh" -> again
            else -> Result.failure(UnsupportedOperationException())
        }
    }
}

private const val FOLLOW = "/api/engines/claude/follow-default"

/** The contract fixtures' time ([ScreenFixtures]), so "Read 3 minutes ago" is the same in every run. */
private const val T = 1_800_000_000_000L

/**
 * A server's page › Claude Code (sharedui ui/settings/ClaudeCodeStatus.kt), at the owner's width (about 378dp) and small text
 * size (0.85): the problems first in amber with their files, none, an older Claude Code that doesn't list them, and errors.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h1400dp")
class ClaudeCodeSectionTest {
    @get:org.junit.Rule val rule = androidx.compose.ui.test.junit4.v2.createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() {
        ClaudeStatusBook.forget()
        ClaudeStatusBook.keyOf = { (it as? StatusHub)?.server ?: it.computer.name }
        ClaudeStatusClock.now = { T + 3 * 60_000L }
    }

    @After fun tearDown() {
        ClaudeStatusBook.forget()
        ClaudeStatusClock.now = { System.currentTimeMillis() }
    }

    private fun open(hub: Station) {
        rule.setContent {
            Harness(spy) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, 0.85f)) {
                    KitScreen {
                        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 16.dp)) {
                            ClaudeCodeSection(hub)
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun seen(text: String) = rule.onNodeWithText(text, substring = true).assertExists()
    private fun gone(text: String) = rule.onNodeWithText(text, substring = true).assertDoesNotExist()
    private fun top(text: String) = rule.onNodeWithText(text, substring = true).fetchSemanticsNode().boundsInRoot.top

    @Config(qualifiers = "w378dp-h1800dp")
    @Test fun problemsComeFirstInAmberWithTheirFilesAndWrap() {
        val hub = StatusHub()
        open(hub)
        assertEquals(listOf("GET /api/engines/health-report?engine=claude"), hub.calls)
        seen(str(R.string.ccs_problems))
        seen("/agents/no-description.md")
        seen("not loaded: Missing required \"description\" field in frontmatter")
        seen("/broken-command")
        seen("User settings: permissions.bogusKey isn't a permissions setting")
        seen("Keybindings: \"notakey\" is not a modifier")
        seen("Unknown action \"nonexistent:action\"")
        // Problems, then the facts.
        assertTrue(top("/agents/no-description.md") < top(str(R.string.ccs_version)))
        seen("2.1.327")
        seen("Auth token · ANTHROPIC_AUTH_TOKEN")
        seen("User settings, Command line arguments")
        seen(context.resources.getQuantityString(R.plurals.ccs_read_minutes, 3, 3))
        gone(str(R.string.ccs_no_problems))
        rule.snap("claude_status_problems")
    }

    @Test fun aLongPressCopiesAProblemsFile() {
        open(StatusHub())
        rule.onNodeWithText("/agents/a-list.md", substring = true).performScrollTo().performTouchInput { longClick() }
        rule.waitForIdle()
        val clip = context.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        assertTrue(clip, clip.startsWith("/tmp/hn-status-rec-") && clip.endsWith("/claude/agents/a-list.md"))
    }

    @Test fun noProblemsSaysSo() {
        val hub = StatusHub().apply { look = Result.success(ScreenFixtures.json("rest-agent-status-none")) }
        open(hub)
        seen(str(R.string.ccs_no_problems))
        gone(str(R.string.ccs_problems))
        rule.snap("claude_status_none")
    }

    @Test fun anOlderClaudeCodeSaysTheyArentShownNotThatThereAreNone() {
        val hub = StatusHub().apply { look = Result.success(ScreenFixtures.json("rest-agent-status-older")) }
        open(hub)
        seen(str(R.string.ccs_not_shown, "2.1.326"))
        gone(str(R.string.ccs_no_problems))
        rule.snap("claude_status_older")
    }

    @Test fun aFailedFirstReadSaysWhyAndOffersReadAgain() {
        val hub = StatusHub().apply { look = Result.failure(StationException("Couldn’t reach vega.")) }
        open(hub)
        seen(str(R.string.ccs_failed_title))
        seen("Couldn’t reach vega.")
        rule.snap("claude_status_error")
        rule.onNodeWithText(str(R.string.ccs_read_again)).performClick()
        rule.waitForIdle()
        assertEquals("POST /api/engines/health-report/refresh", hub.calls.last())
        seen(str(R.string.ccs_no_problems))
        gone(str(R.string.ccs_failed_title))
    }

    @Test fun aFailedReadAgainKeepsTheLastFactsAndSaysSo() {
        val hub = StatusHub().apply { look = Result.success(ScreenFixtures.json("rest-agent-status-failed")) }
        open(hub)
        seen(str(R.string.ccs_failed_again))
        seen("Claude Code didn’t open its prompt in time.")
        seen(str(R.string.ccs_not_shown, "2.1.326"))
    }

    @Test fun readAgainAsksAfreshAndShowsTheNewRead() {
        val hub = StatusHub()
        open(hub)
        rule.onNodeWithText(str(R.string.ccs_read_again)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf("GET /api/engines/health-report?engine=claude", "POST /api/engines/health-report/refresh"), hub.calls)
        seen(str(R.string.ccs_no_problems))
    }

    @Test fun anOlderServerSaysToUpdateIt() {
        val hub = StatusHub().apply { look = Result.failure(AgentSettingsTooOld("old")) }
        open(hub)
        seen(str(R.string.ccs_too_old))
    }

    @Test fun claudeCodeNotInstalledSaysSo() {
        val hub = StatusHub().apply { look = Result.success(JSONObject().put("engine", "claude").put("present", false)) }
        open(hub)
        seen(str(R.string.ccs_not_installed))
    }

    @Test fun howOldAndHowSignedInInWords() {
        val words = io.github.ljmerza.nebrio.data.AndroidStrings(context, context.resources)
        assertEquals("Read a moment ago", readAgo(words, T, T + 59_000))
        assertEquals("Read 1 minute ago", readAgo(words, T, T + 60_000))
        assertEquals("Read 2 hours ago", readAgo(words, T, T + 125 * 60_000L))
        assertEquals("Claude Max account", signInWords(words, StatusSignIn("plan_signin", "Login method", "Claude Max account")))
        assertEquals("API key · ANTHROPIC_API_KEY", signInWords(words, StatusSignIn("secret_key", "API key", "ANTHROPIC_API_KEY")))
        assertEquals("Not signed in", signInWords(words, StatusSignIn("nothing", null, null)))
    }

    /** The switch that moves a restarted session on Default to the newest default (docs/PROTOCOL.md, "Restarting on the newest default"). */
    @Test fun theDefaultFollowsSwitchIsReadAndSetOnThisServer() {
        val hub = StatusHub().apply { follow = false }
        open(hub)
        val row = { rule.onNodeWithText(str(R.string.ccs_follow), substring = true) }
        row().performScrollTo().assertIsOff()
        rule.snap("claude_code_follow_default")
        row().performClick()
        rule.waitForIdle()
        row().assertIsOn()
        assertEquals(listOf(true), hub.puts)
    }

    @Test fun aRefusedDefaultSwitchStaysAsItWasAndSaysWhy() {
        val hub = StatusHub().apply { follow = false; refuse = StationException("Couldn\u2019t reach vega.") }
        open(hub)
        rule.onNodeWithText(str(R.string.ccs_follow), substring = true).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.ccs_follow), substring = true).assertIsOff()
        assertEquals("Couldn\u2019t reach vega.", spy.toasts.last())
    }

    @Test fun aServerFromBeforeTheDefaultSwitchShowsNone() {
        open(StatusHub())
        rule.onNodeWithText(str(R.string.ccs_follow), substring = true).assertDoesNotExist()
    }
}
