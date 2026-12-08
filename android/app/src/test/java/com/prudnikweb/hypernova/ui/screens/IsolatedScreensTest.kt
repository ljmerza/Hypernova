package com.prudnikweb.hypernova.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AgentSettingRefused
import com.prudnikweb.hypernova.data.ChatDefaults
import com.prudnikweb.hypernova.data.ChatOrder
import com.prudnikweb.hypernova.data.IsolatedCalls
import com.prudnikweb.hypernova.data.IsolatedFolder
import com.prudnikweb.hypernova.data.Isolation
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.StationException
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.home.NewChatSheet
import com.prudnikweb.hypernova.ui.home.Pane
import com.prudnikweb.hypernova.ui.home.StartScreen
import com.prudnikweb.hypernova.ui.session.SessionSheet
import com.prudnikweb.hypernova.ui.settings.IsolatedSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Isolated sessions on the phone (owner, 2026-12-08): the new session's Isolated switch, its network and extra folders and
 * the one-tap confirm the server requires; a refusal keeps the draft; the mark on Home cards and in the session sheet with
 * the end checks and Restore; the settings as the server describes them. The server answers with the contract fixtures.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h1400dp")
class IsolatedScreensTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val started = mutableListOf<String>()
    private val folder = "/home/owner/projects/hypernova"
    private val isolated = Isolation(Isolation.LAN, listOf(IsolatedFolder(folder, true), IsolatedFolder("/home/owner/projects/notes", false)))

    /** A server with isolated sessions: its setup, a start (refused with [refusal] when set), end checks and Restore. */
    private inner class IsoHub(ready: Boolean = true, val refusal: String? = null) : Station by DemoStation(
        sessions = Samples.sessions().map { if (it.ref == Samples.ZETA) it.copy(isolation = isolated) else it },
    ) {
        val calls = mutableListOf<String>()
        val bodies = mutableListOf<JSONObject?>()
        val orders = mutableListOf<ChatOrder>()
        var setup: JSONObject = ScreenFixtures.json("rest-isolated-setup").apply { if (ready) put("isReady", true).remove("obstacle").also { remove("guidance") } }
        var checks: JSONObject = ScreenFixtures.json("rest-isolated-checks")

        override suspend fun begin(req: ChatOrder): Result<String> {
            orders += req
            return refusal?.let { Result.failure(StationException(it)) } ?: Result.success("new-session")
        }

        override suspend fun agentExt(method: String, path: String, body: JSONObject?, slow: Boolean): Result<JSONObject> {
            calls += "$method $path"
            bodies += body
            val sure = body?.optBoolean("sure") == true
            return when {
                path == IsolatedCalls.SETUP && method == "GET" -> Result.success(setup)
                path == IsolatedCalls.SETUP && !sure -> refused("rest-isolated-setup-confirm")
                path == IsolatedCalls.SETUP -> Result.success(setup.also { s -> s.getJSONArray("fields").getJSONObject(0).put("setTo", true) })
                path.endsWith("/restore") && !sure -> refused("rest-isolated-restore-confirm")
                path.endsWith("/restore") -> Result.success(ScreenFixtures.json("rest-isolated-restore").also { checks = it })
                path.endsWith("/isolated-checks") -> Result.success(checks)
                else -> Result.failure(UnsupportedOperationException(path))
            }
        }

        private fun refused(name: String): Result<JSONObject> {
            val r = ScreenFixtures.json(name).getJSONObject("refusal")
            return Result.failure(AgentSettingRefused(r.getString("cause"), r.getString("sentence")))
        }
    }

    @Before fun setUp() {
        resetPrefs()
        ChatDefaults.typed = ""
    }

    /** Scrolled into view where there's a scroll to do it; as it is where there isn't. */
    private fun SemanticsNodeInteraction.near(): SemanticsNodeInteraction = try {
        performScrollTo()
    } catch (_: AssertionError) {
        this
    }

    private fun sheet(hub: Station) {
        rule.setContent { Harness(spy) { NewChatSheet(hub, initialProject = folder, onStarted = { started += it }) } }
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("[Hypernova test] Tidy it")
        rule.waitForIdle()
    }

    private fun tap(text: String) {
        rule.onNodeWithText(text).near().performClick()
        rule.waitForIdle()
    }

    private fun switchOn() {
        rule.onNode(hasText(str(R.string.iso_switch)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch), useUnmergedTree = false)
            .near().performClick()
        rule.waitForIdle()
    }

    private fun confirmWords(f: String) = context.getString(R.string.iso_confirm_words, f)

    @Test fun theSwitchItsNetworkAndFoldersThenTheConfirmStartsIt() {
        val hub = IsoHub()
        sheet(hub)
        rule.waitUntil(3_000) { hub.calls.contains("GET ${IsolatedCalls.SETUP}") }
        switchOn()
        rule.onNodeWithText(str(R.string.iso_net_internet)).assertExists()
        rule.onNodeWithText(str(R.string.iso_folders_none)).assertExists()
        rule.snap("iso_new_session_switch")
        tap(str(R.string.iso_net_lan))
        tap(str(R.string.iso_folder_add))
        // The project picker, opened for an extra folder.
        rule.onAllNodes(hasText("notes") or hasContentDescription("notes", substring = true)).onFirst().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("/home/owner/projects/notes").assertExists()
        rule.onNodeWithText(str(R.string.iso_read_only)).assertExists()
        tap("/home/owner/projects/notes")
        rule.onNodeWithText(str(R.string.iso_writable)).assertExists()
        rule.snap("iso_new_session_folders")
        tap(str(R.string.begin))
        // The confirm, in the owner's exact words; nothing sent yet.
        rule.onNode(isDialog()).assertExists()
        rule.onNodeWithText(confirmWords(folder)).assertExists()
        assertEquals(
            "Runs in Bypass inside its own container: it can change anything in $folder and reach the internet without asking.",
            confirmWords(folder),
        )
        assertTrue(hub.orders.isEmpty())
        rule.snap("iso_new_session_confirm")
        tap(str(R.string.iso_confirm_yes))
        rule.waitUntil(3_000) { hub.orders.isNotEmpty() }
        rule.waitForIdle()
        val ask = hub.orders.single().isolated!!
        assertEquals(Isolation.LAN, ask.network)
        assertEquals(listOf(IsolatedFolder("/home/owner/projects/notes", true)), ask.folders)
        assertEquals(folder, hub.orders.single().workspacePath)
        assertEquals(listOf("new-session"), started)
    }

    @Test fun cancelSendsNothingAndOffSendsAPlainStart() {
        val hub = IsoHub()
        sheet(hub)
        rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
        switchOn()
        tap(str(R.string.begin))
        tap(str(R.string.iso_confirm_no))
        rule.onAllNodesWithText(confirmWords(folder)).assertCountEquals(0)
        Thread.sleep(200)
        rule.waitForIdle()
        assertTrue(hub.orders.isEmpty())
        rule.onNode(hasSetTextAction() and hasText("[Hypernova test] Tidy it")).assertExists()
        // Off again: a plain start, no confirm.
        switchOn()
        tap(str(R.string.begin))
        rule.waitUntil(3_000) { hub.orders.isNotEmpty() }
        assertNull(hub.orders.single().isolated)
    }

    @Test fun aRefusalIsTheServersWordsAndTheDraftStays() {
        val said = "Isolated sessions have no sign-in yet. Run hypernova isolated token on the server."
        val hub = IsoHub(refusal = said)
        sheet(hub)
        rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
        switchOn()
        tap(str(R.string.begin))
        tap(str(R.string.iso_confirm_yes))
        rule.waitUntil(3_000) { hub.orders.isNotEmpty() }
        rule.waitForIdle()
        rule.onNodeWithText(said).assertExists()
        rule.onNode(hasSetTextAction() and hasText("[Hypernova test] Tidy it")).assertExists()
        assertTrue(started.isEmpty())
    }

    @Test fun notReadyTheSwitchSaysWhyAndHowToFixIt() {
        val hub = IsoHub(ready = false)
        sheet(hub)
        rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
        rule.waitForIdle()
        val guidance = ScreenFixtures.json("rest-isolated-setup").getString("guidance")
        rule.onNodeWithText(guidance).near().assertExists()
        rule.onNode(hasText(str(R.string.iso_switch)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).assertIsNotEnabled()
        rule.snap("iso_new_session_not_ready")
    }

    @Test fun aHomeCardMarksItsNetworkAndFolders() {
        val hub = IsoHub()
        rule.setContent {
            Harness(spy) {
                StartScreen(
                    hub, project = null, onClearProject = {}, onOpen = {}, onNewSession = {},
                    settings = { LazyColumn {} }, tabState = mutableStateOf(Pane.Chats), toTop = mutableStateOf(false),
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("My network · notes ro", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.iso_tag), substring = true, useUnmergedTree = true).assertExists()
        rule.snap("iso_home_mark")
    }

    @Test fun theSessionSheetShowsTheMarkAndTheEndChecksWithRestore() {
        val hub = IsoHub()
        val s = hub.chat(Samples.ZETA)!!
        rule.setContent { Harness(spy) { SessionSheet(hub, s, usage = null, onModel = {}, onSwitchAgent = {}, onRetried = {}, onDismiss = {}) } }
        rule.waitForIdle()
        rule.onNode(hasText(str(R.string.session_sheet_title)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performClick()
        rule.waitUntil(3_000) { hub.calls.any { it.endsWith("/isolated-checks") } }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.iso_runs_container), useUnmergedTree = true).near().assertExists()
        rule.onNodeWithText(".claude/skills/tidy/SKILL.md", substring = true, useUnmergedTree = true).near().assertExists()
        rule.onNodeWithText(str(R.string.iso_claude_md), substring = true, useUnmergedTree = true).assertExists()
        rule.snap("iso_sheet_checks")
        rule.onAllNodesWithText(str(R.string.iso_restore))[1].near().performClick()
        rule.waitForIdle()
        // The server's confirm, then Restore with sure.
        rule.onNodeWithText("Your own tools may run code from it", substring = true).assertExists()
        rule.snap("iso_restore_confirm")
        rule.onNodeWithText(str(R.string.iso_restore_yes), useUnmergedTree = true).let { rule.onAllNodesWithText(str(R.string.iso_restore_yes)) }
            .let { it[it.fetchSemanticsNodes().size - 1] }.performClick()
        rule.waitUntil(3_000) { hub.bodies.lastOrNull()?.optBoolean("sure") == true }
        val b = hub.bodies.last()!!
        assertEquals(".claude/skills/tidy/SKILL.md", b.getString("location"))
        assertEquals("/home/me/Projects/app", b.getString("directory"))
    }

    @Test fun theSettingsAreDrawnFromTheServersDescriptionAndTurningOnAsksFirst() {
        val hub = IsoHub(ready = false)
        rule.setContent {
            Harness(spy) {
                KitScreen {
                    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 16.dp)) {
                        IsolatedSettings(hub)
                    }
                }
            }
        }
        rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
        rule.waitForIdle()
        rule.onNodeWithText("hypernova isolated token", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("8123", substring = true, useUnmergedTree = true).assertExists()
        rule.snap("iso_settings")
        rule.onNode(hasText("Isolated sessions") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Turn them on?", substring = true).assertExists()
        rule.onNodeWithText(str(R.string.iso_settings_confirm_yes)).performClick()
        rule.waitUntil(3_000) { hub.bodies.lastOrNull()?.optBoolean("sure") == true }
        assertEquals("isolated", hub.bodies.last()!!.getString("field"))
        assertEquals(true, hub.bodies.last()!!.getBoolean("setTo"))
    }
}
