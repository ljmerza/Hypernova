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
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasClickAction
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
import com.prudnikweb.hypernova.data.DraftDocument
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.data.Enclosure
import com.prudnikweb.hypernova.data.IsolatedCalls
import com.prudnikweb.hypernova.data.IsolatedFolder
import com.prudnikweb.hypernova.data.Isolation
import com.prudnikweb.hypernova.data.SetupField
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.StationException
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.home.NewChatSheet
import com.prudnikweb.hypernova.ui.home.Pane
import com.prudnikweb.hypernova.ui.home.StartScreen
import com.prudnikweb.hypernova.ui.home.UNSENT_TEXT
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
                path == IsolatedCalls.SETUP && !sure && body?.optString("field") == SetupField.LOCAL_NETWORK -> refused("rest-isolated-setup-local-network-confirm")
                // The real server asks only before turning it on.
                path == IsolatedCalls.SETUP && !sure && body?.optString("field") == SetupField.COMMAND && body.optBoolean("setTo") -> refused("rest-isolated-setup-command-confirm")
                path == IsolatedCalls.SETUP && !sure && body?.optString("field") == SetupField.NOTE && body.optBoolean("setTo") -> refused("rest-isolated-setup-note-confirm")
                path == IsolatedCalls.SETUP && !sure && body?.optString("field") !in setOf(SetupField.COMMAND, SetupField.NOTE) -> refused("rest-isolated-setup-confirm")
                path == IsolatedCalls.SETUP -> Result.success(setup.also { s -> fieldOf(s, body!!.getString("field")).put("setTo", body.get("setTo")) })
                path.endsWith("/restore") && !sure -> refused("rest-isolated-restore-confirm")
                path.endsWith("/restore") -> Result.success(ScreenFixtures.json("rest-isolated-restore").also { checks = it })
                path.endsWith("/isolated-checks") -> Result.success(checks)
                else -> Result.failure(UnsupportedOperationException(path))
            }
        }

        /** Turns the server's "Allow local network" on in what it answers. */
        fun allowLocalNetwork(): IsoHub = apply { fieldOf(setup, SetupField.LOCAL_NETWORK).put("setTo", true) }

        fun fieldOf(s: JSONObject, name: String): JSONObject {
            val a = s.getJSONArray("fields")
            return (0 until a.length()).map { a.getJSONObject(it) }.first { it.getString("field") == name }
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
        // The server's "Allow local network" is off: the network is a line, the internet only, with no choice to make.
        rule.onNodeWithText(str(R.string.iso_net_internet_short), useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.iso_net_internet_does), substring = true).assertExists()
        rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).assertCountEquals(0)
        rule.onNodeWithText(str(R.string.iso_folders_none)).assertExists()
        rule.snap("iso_new_session_switch")
        tap(str(R.string.iso_folder_add))
        // The project picker, opened for an extra folder.
        pickProject("notes")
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
        assertEquals(Isolation.INTERNET, ask.network)
        assertEquals(listOf(IsolatedFolder("/home/owner/projects/notes", true)), ask.folders)
        assertEquals(folder, hub.orders.single().workspacePath)
        assertEquals(listOf("new-session"), started)
    }

    @Test fun withTheLocalNetworkAllowedTheLineSaysSoAndTheStartAsksForIt() {
        val hub = IsoHub().allowLocalNetwork()
        sheet(hub)
        rule.waitUntil(3_000) { hub.calls.contains("GET ${IsolatedCalls.SETUP}") }
        switchOn()
        rule.onNodeWithText(str(R.string.iso_net_lan_short), useUnmergedTree = true).near().assertExists()
        rule.onNodeWithText(str(R.string.iso_net_lan_does), substring = true).near().assertExists()
        rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).assertCountEquals(0)
        rule.snap("iso_new_session_local_network")
        tap(str(R.string.begin))
        rule.onNodeWithText(context.getString(R.string.iso_confirm_net, str(R.string.iso_net_lan_short))).assertExists()
        tap(str(R.string.iso_confirm_yes))
        rule.waitUntil(3_000) { hub.orders.isNotEmpty() }
        assertEquals(Isolation.LAN, hub.orders.single().isolated!!.network)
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
        // Not ready for another reason than the token: no command to copy.
        rule.onAllNodesWithText(str(R.string.iso_copy)).assertCountEquals(0)
        rule.snap("iso_new_session_not_ready")
        // Its way to the server's Isolated sessions page, for this hub's server (owner, 2026-12-09).
        tap(str(R.string.iso_open_settings))
        assertEquals(listOf("isolatedSettings:${hub.computer.name}"), spy.opened)
    }

    @Test fun readyOrOlderTheNoteHasNoWayToTheSettings() {
        val hub = IsoHub()
        sheet(hub)
        rule.waitUntil(3_000) { hub.calls.contains("GET ${IsolatedCalls.SETUP}") }
        rule.waitForIdle()
        rule.onAllNodesWithText(str(R.string.iso_open_settings)).assertCountEquals(0)
    }

    @Test fun theClaudeCodePartNoLongerCarriesThem() {
        com.prudnikweb.hypernova.data.ClaudeStatusBook.forget()
        val hub = IsoHub(ready = false)
        rule.setContent {
            Harness(spy) {
                KitScreen {
                    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 16.dp)) {
                        com.prudnikweb.hypernova.ui.settings.ClaudeCodeSection(hub)
                    }
                }
            }
        }
        rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
        rule.waitForIdle()
        assertTrue(hub.calls.toString(), hub.calls.none { it.endsWith(IsolatedCalls.SETUP) })
        rule.onAllNodesWithText("Allow local network").assertCountEquals(0)
        rule.onAllNodesWithText("hypernova isolated token", substring = true).assertCountEquals(0)
    }

    private fun clipboardText(): String? =
        context.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

    @Test fun aNewSessionWithoutATokenShowsTheCommandAndCopyPutsExactlyItOnTheClipboard() {
        val said = ScreenFixtures.json("rest-sessions-isolated-token-missing").getJSONObject("refusal").getString("sentence")
        val hub = IsoHub(ready = false).apply { setup.put("obstacle", "isolated_token_missing").put("guidance", said) }
        sheet(hub)
        rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.iso_token_does)).near().assertExists()
        rule.onNodeWithText("hypernova isolated token --setup").near().assertExists()
        rule.snap("iso_new_session_token_missing")
        rule.onNodeWithText(str(R.string.iso_copy)).near().performClick()
        rule.waitForIdle()
        assertEquals("hypernova isolated token --setup", clipboardText())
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
        rule.onNodeWithText("Local network · notes ro", substring = true, useUnmergedTree = true).assertExists()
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

    // ─── What the server refuses with an isolated start isn't offered (owner, 2026-12-08) ───

    private val attachKeys = listOf(R.string.enclose_images, R.string.enclose_lens, R.string.enclose_documents)

    /** How many of the sheet's three attach keys are on screen. */
    private fun attachKeysShown(): Int = attachKeys.sumOf { id ->
        rule.onAllNodes((hasText(str(id)) or hasContentDescription(str(id))) and isPlaced()).fetchSemanticsNodes().size
    }

    /** How many "Create project" rows the open picker shows. */
    private fun newProjectRows(): Int = rule.onAllNodes(hasText(str(R.string.fresh_workspace)), useUnmergedTree = true).fetchSemanticsNodes().size

    private fun openProjectPicker() {
        rule.onNode(hasContentDescription(str(R.string.starter_workspace_spoken, "\u0000", "").substringBefore("\u0000"), substring = true) and isPlaced())
            .near().performClick()
        rule.waitForIdle()
    }

    /** Picks a listed project by its name: a tap opens its folder, Choose picks it and closes the picker. */
    private fun pickProject(name: String) {
        rule.onAllNodes(hasText(name) or hasContentDescription(name, substring = true)).onFirst().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.ns_use_folder, name)).performClick()
        rule.waitForIdle()
    }

    @Test fun whileIsolatedTheAttachKeysAndNewProjectAreHiddenAndComeBackWhenOff() {
        val hub = IsoHub()
        sheet(hub)
        rule.waitUntil(3_000) { hub.calls.contains("GET ${IsolatedCalls.SETUP}") }
        assertEquals("the three attach keys while off", 3, attachKeysShown())
        openProjectPicker()
        assertEquals("Create project while off", 1, newProjectRows())
        pickProject("infra")

        switchOn()
        assertEquals("no attach keys while isolated", 0, attachKeysShown())
        openProjectPicker()
        assertEquals("no Create project while isolated", 0, newProjectRows())
        pickProject("hypernova")
        // The extra folders' picker offers none either.
        tap(str(R.string.iso_folder_add))
        assertEquals("no Create project for an extra folder", 0, newProjectRows())
        pickProject("notes")

        switchOn()
        assertEquals("the attach keys back when off", 3, attachKeysShown())
        openProjectPicker()
        assertEquals("Create project back when off", 1, newProjectRows())
    }

    @Test fun filesAlreadyInTheBoxStayAndStartWaitsUntilTheyreGone() {
        val file = DraftDocument(EncloseDrafts.freshId(), "notes.pdf", false).also {
            it.upload = Enclosure("/srv/attachments/notes.pdf", "notes.pdf", "application/pdf", 12)
        }
        EncloseDrafts.put(UNSENT_TEXT, file)
        try {
            val hub = IsoHub()
            sheet(hub)
            rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
            switchOn()
            rule.onNodeWithText(str(R.string.iso_left_files)).near().assertExists()
            rule.onAllNodes(hasText("notes.pdf", substring = true) or hasContentDescription("notes.pdf", substring = true)).onFirst().assertExists()
            rule.onNodeWithText(str(R.string.begin)).assertIsNotEnabled()
            rule.snap("iso_new_session_files_kept")
            // Off again: it starts as before, with the file.
            switchOn()
            rule.onAllNodesWithText(str(R.string.iso_left_files)).assertCountEquals(0)
            tap(str(R.string.begin))
            rule.waitUntil(3_000) { hub.orders.isNotEmpty() }
            assertNull(hub.orders.single().isolated)
            assertEquals(listOf("/srv/attachments/notes.pdf"), hub.orders.single().documents.map { it.location })
        } finally {
            EncloseDrafts.claim(UNSENT_TEXT)
        }
    }

    @Test fun aNewProjectAlreadyNamedStaysAndStartWaitsForAFolderThatsThere() {
        val hub = IsoHub()
        sheet(hub)
        rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
        openProjectPicker()
        // Its Create project row, then the name form.
        rule.onNode(hasContentDescription(str(R.string.fresh_workspace), substring = true) and hasClickAction()).performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction() and hasContentDescription(str(R.string.fresh_workspace), substring = true)).performTextInput("fresh-thing")
        rule.waitForIdle()
        tap(str(R.string.starter_employ_naming))
        // The chip now names the new project.
        rule.onNode(hasContentDescription("fresh-thing", substring = true) and isPlaced()).assertExists()
        switchOn()
        rule.onNodeWithText(str(R.string.iso_left_new)).near().assertExists()
        rule.onAllNodes(hasText("fresh-thing", substring = true) or hasContentDescription("fresh-thing", substring = true)).onFirst().assertExists()
        rule.onNodeWithText(str(R.string.begin)).assertIsNotEnabled()
        // A folder that's there: Start lights, and goes through the confirm. The chip now names the new project.
        rule.onNode(hasContentDescription("fresh-thing", substring = true) and isPlaced()).near().performClick()
        rule.waitForIdle()
        assertEquals("no Create project while isolated", 0, newProjectRows())
        pickProject("infra")
        rule.onAllNodesWithText(str(R.string.iso_left_new)).assertCountEquals(0)
        tap(str(R.string.begin))
        rule.onNode(isDialog()).assertExists()
        assertTrue(hub.orders.isEmpty())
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
        // One switch for the network, off; no port list to type.
        rule.onNode(hasText("Allow local network") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).near().assertExists()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        rule.onAllNodesWithText("port", substring = true, ignoreCase = true, useUnmergedTree = true).assertCountEquals(0)
        rule.snap("iso_settings")
        rule.onNode(hasText("Isolated sessions") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Turn them on?", substring = true).assertExists()
        rule.onNodeWithText(str(R.string.iso_settings_confirm_yes)).performClick()
        rule.waitUntil(3_000) { hub.bodies.lastOrNull()?.optBoolean("sure") == true }
        assertEquals("isolated", hub.bodies.last()!!.getString("field"))
        assertEquals(true, hub.bodies.last()!!.getBoolean("setTo"))
    }

    @Test fun allowingTheLocalNetworkAsksTheServersConfirmFirst() {
        val hub = IsoHub()
        settings(hub)
        val theSwitch = hasText("Allow local network") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
        rule.onNode(theSwitch).near().performClick()
        rule.waitForIdle()
        val words = ScreenFixtures.json("rest-isolated-setup-local-network-confirm").getJSONObject("refusal").getString("sentence")
        assertTrue(words, words.contains("this server included"))
        rule.onNodeWithText(words).assertExists()
        assertEquals(false, hub.bodies.last()!!.getBoolean("sure"))
        rule.snap("iso_settings_local_network_confirm")
        rule.onNodeWithText(str(R.string.iso_settings_confirm_yes)).performClick()
        rule.waitUntil(3_000) { hub.bodies.lastOrNull()?.optBoolean("sure") == true }
        val b = hub.bodies.last()!!
        assertEquals(SetupField.LOCAL_NETWORK, b.getString("field"))
        assertEquals(true, b.getBoolean("setTo"))
        rule.waitForIdle()
        rule.onNode(theSwitch).assertIsOn()
    }

    private val commandSwitch = hasText("Allow starting from the server") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)

    @Test fun startingFromTheServerAsksTheServersConfirmAndOnlyAYesSendsSure() {
        val hub = IsoHub()
        settings(hub)
        rule.onNode(commandSwitch).near().assertIsEnabled().assertIsOff().performClick()
        rule.waitForIdle()
        val words = ScreenFixtures.json("rest-isolated-setup-command-confirm").getJSONObject("refusal").getString("sentence")
        assertTrue(words, words.startsWith("Any program running as you on this server"))
        rule.onNodeWithText(words).assertExists()
        assertEquals(SetupField.COMMAND, hub.bodies.last()!!.getString("field"))
        assertEquals(false, hub.bodies.last()!!.getBoolean("sure"))
        // No: nothing more is sent, and it stays off.
        val sent = hub.bodies.size
        rule.onNodeWithText(str(R.string.iso_confirm_no)).performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText(words).assertCountEquals(0)
        assertEquals(sent, hub.bodies.size)
        rule.onNode(commandSwitch).assertIsOff().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.iso_settings_confirm_yes)).performClick()
        rule.waitUntil(3_000) { hub.bodies.lastOrNull()?.optBoolean("sure") == true }
        assertEquals(1, hub.bodies.count { it?.optBoolean("sure") == true })
        assertEquals(SetupField.COMMAND, hub.bodies.last()!!.getString("field"))
        assertEquals(true, hub.bodies.last()!!.getBoolean("setTo"))
        rule.waitForIdle()
        rule.onNode(commandSwitch).assertIsOn()
    }

    @Test fun startingFromTheServerTurnsOffWithoutAsking() {
        val hub = IsoHub().apply { fieldOf(setup, SetupField.COMMAND).put("setTo", true) }
        settings(hub)
        rule.onNode(commandSwitch).near().assertIsEnabled().assertIsOn().performClick()
        rule.waitForIdle()
        rule.onAllNodes(isDialog()).assertCountEquals(0)
        val b = hub.bodies.last()!!
        assertEquals(SetupField.COMMAND, b.getString("field"))
        assertEquals(false, b.getBoolean("setTo"))
        assertEquals(false, b.getBoolean("sure"))
        rule.onNode(commandSwitch).assertIsOff()
    }

    private val noteSwitch = hasText("Tell agents about it") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)

    /** A server from before the three choices has the switch alone. */
    private fun IsoHub.withoutTheChoices() {
        val fields = setup.getJSONArray("fields")
        for (i in fields.length() - 1 downTo 0) if (fields.getJSONObject(i).getString("field") == SetupField.NOTE_MODE) fields.remove(i)
    }

    @Test fun tellingAgentsAsksTheServersConfirmAndOnlyAYesSendsSure() {
        val hub = IsoHub().apply { withoutTheChoices() }
        settings(hub)
        rule.onNode(noteSwitch).near().assertIsEnabled().assertIsOff().performClick()
        rule.waitForIdle()
        val words = ScreenFixtures.json("rest-isolated-setup-note-confirm").getJSONObject("refusal").getString("sentence")
        assertTrue(words, words.startsWith("A short note then goes into the context"))
        rule.onNodeWithText(words).assertExists()
        assertEquals(SetupField.NOTE, hub.bodies.last()!!.getString("field"))
        assertEquals(false, hub.bodies.last()!!.getBoolean("sure"))
        // No: nothing more is sent, and it stays off.
        val sent = hub.bodies.size
        rule.onNodeWithText(str(R.string.iso_confirm_no)).performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText(words).assertCountEquals(0)
        assertEquals(sent, hub.bodies.size)
        rule.onNode(noteSwitch).assertIsOff().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.iso_settings_confirm_yes)).performClick()
        rule.waitUntil(3_000) { hub.bodies.lastOrNull()?.optBoolean("sure") == true }
        assertEquals(1, hub.bodies.count { it?.optBoolean("sure") == true })
        assertEquals(SetupField.NOTE, hub.bodies.last()!!.getString("field"))
        assertEquals(true, hub.bodies.last()!!.getBoolean("setTo"))
        rule.waitForIdle()
        rule.onNode(noteSwitch).assertIsOn()
    }

    @Test fun tellingAgentsTurnsOffWithoutAsking() {
        val hub = IsoHub().apply { withoutTheChoices(); fieldOf(setup, SetupField.NOTE).put("setTo", true) }
        settings(hub)
        rule.onNode(noteSwitch).near().assertIsEnabled().assertIsOn().performClick()
        rule.waitForIdle()
        rule.onAllNodes(isDialog()).assertCountEquals(0)
        val b = hub.bodies.last()!!
        assertEquals(SetupField.NOTE, b.getString("field"))
        assertEquals(false, b.getBoolean("setTo"))
        assertEquals(false, b.getBoolean("sure"))
        rule.onNode(noteSwitch).assertIsOff()
    }

    @Test fun aToggleThisAppDoesntKnowIsStillShownButCantBeSwitched() {
        val hub = IsoHub().apply { fieldOf(setup, SetupField.COMMAND).put("field", "isolatedSomethingNewer") }
        settings(hub)
        rule.onNode(commandSwitch).near().assertIsNotEnabled()
    }

    private fun settings(hub: IsoHub) {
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
    }

    @Test fun whileNoTokenIsStoredTheSettingsShowTheCommandAndCopyPutsExactlyItOnTheClipboard() {
        settings(IsoHub(ready = false))
        rule.onNodeWithText(str(R.string.iso_token_does)).near().assertExists()
        rule.onNodeWithText("hypernova isolated token --setup").near().assertExists()
        rule.onNodeWithText(str(R.string.iso_copy)).near().performClick()
        rule.waitForIdle()
        assertEquals("hypernova isolated token --setup", clipboardText())
    }

    @Test fun onceTheTokenIsStoredTheSettingsShowNoCommand() {
        val hub = IsoHub(ready = false).apply { setup.getJSONArray("fields").getJSONObject(1).put("condition", "stored") }
        settings(hub)
        rule.onNodeWithText(str(R.string.iso_cond_stored), useUnmergedTree = true).near().assertExists()
        rule.onAllNodesWithText("hypernova isolated token", substring = true, useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText(str(R.string.iso_copy)).assertCountEquals(0)
        rule.onAllNodesWithText(str(R.string.iso_token_does)).assertCountEquals(0)
    }
}
