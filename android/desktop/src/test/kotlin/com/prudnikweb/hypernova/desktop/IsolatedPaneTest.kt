package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.ChatDefaults
import com.prudnikweb.hypernova.data.IsolatedCalls
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.platform
import com.prudnikweb.hypernova.desktop.DesktopRig.row
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.PANE_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * Isolated sessions on the desktop, through the real hub (owner, 2026-12-08): the new-session pane's Isolated switch and
 * network, the one-tap confirm in the owner's words before the start (the server requires `confirmIsolated`), a refusal
 * in the server's words with the words kept, and the isolated mark on a row and in the pane's facts.
 */
@OptIn(ExperimentalTestApi::class)
class IsolatedPaneTest {
    private lateinit var d: FakeDaemon
    private val path = "/home/dev/invoices"
    private val starts = mutableListOf<JSONObject>()
    private var refuse: String? = null
    private lateinit var ready: JSONObject

    private fun fieldOf(name: String): JSONObject {
        val a = ready.getJSONArray("fields")
        return (0 until a.length()).map { a.getJSONObject(it) }.first { it.getString("field") == name }
    }

    private fun word(s: Str) = DesktopStrings.text(s)

    /** protocol/fixtures/[name].json: what the server really sends. */
    private fun fixture(name: String): JSONObject = JSONObject(File("../../protocol/fixtures/$name.json").readText())

    @Before fun fresh() {
        DesktopRig.reset()
        shell.settings = false
        ChatDefaults.typed = ""
        platform.storage.prefs("hypernova").edit().clear().apply()
        d = FakeDaemon("vega", lan = true)
        val isolation = JSONObject().put("network", "lan").put(
            "directories",
            JSONArray().put(JSONObject().put("location", "/home/dev/app").put("isWritable", true))
                .put(JSONObject().put("location", "/home/dev/notes").put("isWritable", false)),
        )
        d.snapshot = snapshot(
            "vega",
            sessions = listOf(
                session("s1", state = "resting", title = "An old one"),
                session("s2", state = "resting", title = "Boxed in") { put("isolation", isolation) },
            ),
        ) {
            put("workspaces", JSONArray().put(JSONObject().put("location", path).put("handle", "invoices").put("recentTime", 2_000).put("chatCount", 1)))
            put("workspacesBase", "/home/dev")
        }
        ready = fixture("rest-isolated-setup").put("isReady", true)
        ready.remove("obstacle")
        ready.remove("guidance")
        d.on("GET", IsolatedCalls.SETUP) { json(200, ready) }
        // A change: the server's own confirm first, as the fixture has it; with sure, the field as asked.
        d.on("PUT", IsolatedCalls.SETUP) { req ->
            val b = req.json
            val own = mapOf("isolatedCommand" to "rest-isolated-setup-command-confirm", "isolatedNote" to "rest-isolated-setup-note-confirm")[b.getString("field")]
            if (b.getString("field") == "isolatedNoteMode") {
                // As the server: the third asks unless it's chosen already, the second only from off.
                val f = fieldOf("isolatedNoteMode")
                val to = b.getString("setTo")
                val ask = when {
                    b.optBoolean("sure") || to == f.getString("setTo") -> null
                    to == "always" -> "rest-isolated-setup-note-always-confirm"
                    to == "tell" && f.getString("setTo") == "off" -> "rest-isolated-setup-note-confirm"
                    else -> null
                }
                if (ask != null) {
                    val r = fixture(ask).getJSONObject("refusal")
                    FakeDaemon.refusal(403, r.getString("cause"), r.getString("sentence"))
                } else {
                    f.put("setTo", to)
                    json(200, ready)
                }
            } else if (!b.optBoolean("sure") && !(own != null && !b.getBoolean("setTo"))) {
                val r = fixture(own ?: "rest-isolated-setup-local-network-confirm").getJSONObject("refusal")
                FakeDaemon.refusal(403, r.getString("cause"), r.getString("sentence"))
            } else {
                fieldOf(b.getString("field")).put("setTo", b.get("setTo"))
                json(200, ready)
            }
        }
        d.on("GET", IsolatedCalls.checksPath("s2")) { json(200, fixture("rest-isolated-checks")) }
        d.on("POST", "/api/chats") { req ->
            starts += req.json
            refuse?.let { FakeDaemon.refusal(409, "isolated_token_missing", it) }
                ?: json(200, JSONObject().put("chat", session("n1", state = "busy", title = "Isolated one") { put("workspaceName", "invoices") }))
        }
    }

    @After fun tearDown() {
        DesktopRig.reset()
        shell.settings = false
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.isNotEmpty() == true }
        waitForIdle()
    }

    private fun ComposeUiTest.newSession() {
        onNodeWithText(Ui.fresh_chat.text()).performClick()
        waitForIdle()
        until("the box") { runCatching { box().assertIsFocused() }.isSuccess }
        until("the server's readiness") { d.count("GET", IsolatedCalls.SETUP) > 0 }
        waitForIdle()
        box().performTextInput("[Hypernova test] Fix the export")
        waitForIdle()
    }

    private fun ComposeUiTest.box() = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(PANE_TAG)) and !hasTestTag(com.prudnikweb.hypernova.desktop.ui.BOX_TAG))

    private fun ComposeUiTest.switchOn() {
        onNode(hasText(word(Str.iso_switch)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.picture(name: String) {
        waitForIdle()
        val dir = File(System.getProperty("hypernova.renders") ?: "build/renders").apply { mkdirs() }
        ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", File(dir, "$name.png"))
    }

    private val words get() = DesktopStrings.text(Str.iso_confirm_words).format(path)

    @Test fun theSwitchAndItsConfirmStartAnIsolatedSession() = runDesktopComposeUiTest(1200, 1000) {
        up()
        newSession()
        switchOn()
        // Isolated runs in Bypass in its container and nothing else: the level's pills go.
        onAllNodes(hasText(Ui.level.text())).fetchSemanticsNodes().let { assertTrue("no level while isolated: $it", it.isEmpty()) }
        // "Allow local network" off on the server: a line, the internet only, and nothing to choose.
        inPane(word(Str.iso_net_internet_short)).assertExists()
        assertEquals(0, onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).fetchSemanticsNodes().size)
        picture("70-isolated-new-session")
        inPane(Ui.begin.text()).performClick()
        until("the confirm") { runCatching { onNodeWithText(words).assertExists() }.isSuccess }
        assertEquals(0, d.count("POST", "/api/chats"))
        picture("71-isolated-confirm")
        onNodeWithText(word(Str.iso_confirm_yes)).performClick()
        // The fake counts a call before its handler records the body: wait for the body.
        until("it started") { d.count("POST", "/api/chats") == 1 && starts.size == 1 }
        val b = starts.single()
        assertTrue(b.getBoolean("isIsolated"))
        assertTrue(b.getBoolean("confirmIsolated"))
        assertEquals("internet", b.getString("isolatedNetwork"))
        assertEquals(0, b.getJSONArray("isolatedFolders").length())
        assertEquals(path, b.getString("workspacePath"))
    }

    @Test fun withTheLocalNetworkAllowedTheLineSaysSoAndTheStartAsksForIt() = runDesktopComposeUiTest(1200, 1000) {
        fieldOf("isolatedLocalNetwork").put("setTo", true)
        up()
        newSession()
        switchOn()
        inPane(word(Str.iso_net_lan_short)).assertExists()
        inPane(word(Str.iso_net_lan_does), substring = true).assertExists()
        picture("75-isolated-local-network")
        inPane(Ui.begin.text()).performClick()
        until("the confirm") { runCatching { onNodeWithText(words).assertExists() }.isSuccess }
        onNodeWithText(word(Str.iso_confirm_yes)).performClick()
        until("it started") { d.count("POST", "/api/chats") == 1 && starts.size == 1 }
        assertEquals("lan", starts.single().getString("isolatedNetwork"))
    }

    // ─── Their own page in Settings (owner, 2026-12-09) ───

    private val title get() = word(Str.iso_settings_title)

    /** Settings' row for the page: its title with a click (the page's own switch has the same words, with role Switch). */
    private fun ComposeUiTest.row() =
        onNode(hasText(title) and hasClickAction() and !SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))

    private fun ComposeUiTest.settings() {
        onNodeWithText(Ui.desk_settings.text()).performClick()
        waitForIdle()
        until("the server was asked") { d.count("GET", IsolatedCalls.SETUP) > 0 }
        waitForIdle()
    }

    private fun ComposeUiTest.openPage() {
        until("the row") { onAllNodes(hasText(title) and hasClickAction() and !SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).fetchSemanticsNodes().isNotEmpty() }
        row().performScrollTo().performClick()
        waitForIdle()
    }

    @Test fun settingsListIsolatedSessionsWithTheirStateAndOpenTheirPage() = runDesktopComposeUiTest(1200, 1000) {
        fieldOf("isolated").put("setTo", true)
        up()
        settings()
        val on = word(Str.iso_sum_on).format(word(Str.iso_net_internet_short))
        until("the row's state") { onAllNodes(hasText(title) and hasText(on)).fetchSemanticsNodes().isNotEmpty() }
        // The settings themselves aren't on Settings' own page any more.
        assertEquals(0, onAllNodes(hasText("Allow local network")).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodes(hasText(title) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).fetchSemanticsNodes().size)
        row().performScrollTo()
        waitForIdle()
        picture("77-isolated-settings-row")
        openPage()
        until("the page") { onAllNodes(hasText("Allow local network") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).fetchSemanticsNodes().isNotEmpty() }
        onNode(hasText(title) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).assertExists()
        // The token and the image are both "not set".
        assertEquals(2, onAllNodes(hasText(word(Str.iso_cond_absent)), useUnmergedTree = true).fetchSemanticsNodes().size)
        picture("78-isolated-settings-page")
        onNodeWithText(Ui.go_previous.text()).performClick()
        waitForIdle()
        assertTrue(shell.settings)
        until("the row again") { onAllNodes(hasText(title) and hasText(on)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun theRowSaysOffAndNeedsSetUp() = runDesktopComposeUiTest(1200, 1000) {
        val off = fixture("rest-isolated-setup")
        d.on("GET", IsolatedCalls.SETUP) { json(200, off) }
        up()
        settings()
        until("off") { onAllNodes(hasText(title) and hasText(word(Str.iso_sum_off))).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun anOlderServerHasNoIsolatedSessionsRow() = runDesktopComposeUiTest(1200, 1000) {
        d.on("GET", IsolatedCalls.SETUP) { FakeDaemon.refusal(404, "nothing_there", "No such route") }
        up()
        settings()
        assertEquals(0, onAllNodes(hasText(title)).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodes(hasText("Allow local network")).fetchSemanticsNodes().size)
    }

    @Test fun theNewSessionsNotReadyNoteOpensTheIsolatedSessionsPage() = runDesktopComposeUiTest(1200, 1000) {
        d.on("GET", IsolatedCalls.SETUP) { json(200, fixture("rest-isolated-setup")) }
        up()
        newSession()
        val link = word(Str.iso_open_settings)
        until("the link") { runCatching { inPane(link).assertExists() }.isSuccess }
        inPane(link).performClick()
        waitForIdle()
        assertTrue(shell.settings)
        until("the page") { onAllNodes(hasText("Allow local network") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun settingsHaveOneLocalNetworkSwitchWithTheServersConfirmAndNoPorts() = runDesktopComposeUiTest(1200, 1000) {
        up()
        settings()
        openPage()
        val theSwitch = hasText("Allow local network") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
        until("the switch") { onAllNodes(theSwitch).fetchSemanticsNodes().isNotEmpty() }
        onNode(theSwitch).performScrollTo().assertIsOff()
        // No port list: no word "port" anywhere on the settings ("Support" and the like aside).
        val portWord = SemanticsMatcher("says port") { n ->
            n.config.getOrElseNullable(SemanticsProperties.Text) { null }.orEmpty().any { Regex("\\bports?\\b", RegexOption.IGNORE_CASE).containsMatchIn(it.text) }
        }
        assertEquals("no port list", 0, onAllNodes(portWord).fetchSemanticsNodes().size)
        onNode(theSwitch).performClick()
        val said = fixture("rest-isolated-setup-local-network-confirm").getJSONObject("refusal").getString("sentence")
        until("the server's confirm") { runCatching { onNodeWithText(said).assertExists() }.isSuccess }
        picture("76-isolated-local-network-confirm")
        onNodeWithText(word(Str.iso_settings_confirm_yes)).performClick()
        until("sent with sure") { d.calls("PUT", IsolatedCalls.SETUP).any { JSONObject(it.body).optBoolean("sure") } }
        val b = JSONObject(d.calls("PUT", IsolatedCalls.SETUP).last().body)
        assertEquals("isolatedLocalNetwork", b.getString("field"))
        assertEquals(true, b.getBoolean("setTo"))
        until("the switch on") { runCatching { onNode(theSwitch).assertIsOn() }.isSuccess }
    }

    @Test fun startingFromTheServerAsksTheServersConfirmAndTurnsOffWithoutAsking() = runDesktopComposeUiTest(1200, 1000) {
        fun sent() = d.calls("PUT", IsolatedCalls.SETUP).map { JSONObject(it.body) }
        up()
        settings()
        openPage()
        val theSwitch = hasText("Allow starting from the server") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
        until("the switch") { onAllNodes(theSwitch).fetchSemanticsNodes().isNotEmpty() }
        onNode(theSwitch).performScrollTo().assertIsEnabled().assertIsOff().performClick()
        val said = fixture("rest-isolated-setup-command-confirm").getJSONObject("refusal").getString("sentence")
        until("the server's confirm") { runCatching { onNodeWithText(said).assertExists() }.isSuccess }
        assertEquals(listOf(false), sent().map { it.getBoolean("sure") })
        onNodeWithText(word(Str.iso_settings_confirm_yes)).performClick()
        until("the switch on") { runCatching { onNode(theSwitch).assertIsOn() }.isSuccess }
        assertEquals(listOf(false, true), sent().map { it.getBoolean("sure") })
        assertTrue(sent().all { it.getString("field") == "isolatedCommand" && it.getBoolean("setTo") })
        // Off: one call, with nothing asked.
        onNode(theSwitch).performClick()
        until("the switch off") { runCatching { onNode(theSwitch).assertIsOff() }.isSuccess }
        assertEquals(3, sent().size)
        assertFalse(sent().last().getBoolean("setTo"))
        assertFalse(sent().last().getBoolean("sure"))
    }

    /** A server from before the three choices has the switch alone, and it works as it did. */
    @Test fun tellingAgentsAsksTheServersConfirmAndTurnsOffWithoutAsking() = runDesktopComposeUiTest(1200, 1000) {
        without("isolatedNoteMode")
        fun sent() = d.calls("PUT", IsolatedCalls.SETUP).map { JSONObject(it.body) }
        up()
        settings()
        openPage()
        val theSwitch = hasText("Tell agents about it") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
        until("the switch") { onAllNodes(theSwitch).fetchSemanticsNodes().isNotEmpty() }
        onNode(theSwitch).performScrollTo().assertIsEnabled().assertIsOff().performClick()
        val said = fixture("rest-isolated-setup-note-confirm").getJSONObject("refusal").getString("sentence")
        until("the server's confirm") { runCatching { onNodeWithText(said).assertExists() }.isSuccess }
        assertEquals(listOf(false), sent().map { it.getBoolean("sure") })
        onNodeWithText(word(Str.iso_settings_confirm_yes)).performClick()
        until("the switch on") { runCatching { onNode(theSwitch).assertIsOn() }.isSuccess }
        assertEquals(listOf(false, true), sent().map { it.getBoolean("sure") })
        assertTrue(sent().all { it.getString("field") == "isolatedNote" && it.getBoolean("setTo") })
        // Off: one call, with nothing asked.
        onNode(theSwitch).performClick()
        until("the switch off") { runCatching { onNode(theSwitch).assertIsOff() }.isSuccess }
        assertEquals(3, sent().size)
        assertFalse(sent().last().getBoolean("setTo"))
        assertFalse(sent().last().getBoolean("sure"))
    }

    // ─── What agents are told: three choices (the owner, 2026-12-22) ───

    private fun without(name: String) {
        val a = ready.getJSONArray("fields")
        ready.put("fields", JSONArray((0 until a.length()).map { a.getJSONObject(it) }.filter { it.getString("field") != name }))
    }

    private val rowsSaid = listOf("Off", "Tell them they can", "Always use isolated agents")

    private fun choiceRow(word: String) = hasText(word) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

    private fun ComposeUiTest.choice(word: String) = onNode(choiceRow(word))

    /** Which of the three is selected. */
    private fun ComposeUiTest.chosen(): List<String> =
        rowsSaid.filter { onAllNodes(choiceRow(it) and SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)).fetchSemanticsNodes().isNotEmpty() }

    /** The third choice as a server with everything on has it: nothing to turn on first. */
    private fun allowAlways() {
        fieldOf("isolatedNoteMode").getJSONArray("choices").getJSONObject(2).remove("needs")
    }

    private fun ComposeUiTest.notePage() {
        up()
        settings()
        openPage()
        until("the three rows") { onAllNodes(choiceRow(rowsSaid[2])).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun modesSent() = d.calls("PUT", IsolatedCalls.SETUP).map { JSONObject(it.body) }

    private fun said(name: String) = fixture(name).getJSONObject("refusal").getString("sentence")

    @Test fun whatAgentsAreToldIsThreeRowsWithOneChosenAndALineEach() = runDesktopComposeUiTest(1200, 1000) {
        allowAlways()
        notePage()
        assertEquals(listOf("Off"), chosen())
        for (about in listOf("Nothing is added to a new session.", "only when you ask for it or agree.", "Claude’s own sub-agents are sent to isolated sessions")) {
            onNode(hasText(about, substring = true) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).assertExists()
        }
        onNodeWithText("The note is for new sessions.", substring = true).assertExists()
        // One thing, not two: the old switch isn't beside its own three rows.
        assertEquals(0, onAllNodes(hasText("Tell agents about it") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).fetchSemanticsNodes().size)
    }

    @Test fun theSecondAndThirdChoiceAskTheServersConfirmAndGoingBackAsksNothing() = runDesktopComposeUiTest(1200, 1000) {
        allowAlways()
        notePage()
        choice("Always use isolated agents").performScrollTo().performClick()
        val words = said("rest-isolated-setup-note-always-confirm")
        until("the server's confirm") { runCatching { onNodeWithText(words).assertExists() }.isSuccess }
        assertEquals(listOf("Off"), chosen())
        assertEquals(listOf(false), modesSent().map { it.getBoolean("sure") })
        picture("isonote-confirm")
        onNodeWithText(word(Str.iso_settings_confirm_yes)).performClick()
        until("the third chosen") { chosen() == listOf("Always use isolated agents") }
        assertEquals(listOf(false, true), modesSent().map { it.getBoolean("sure") })
        assertTrue(modesSent().all { it.getString("field") == "isolatedNoteMode" && it.getString("setTo") == "always" })
        choice("Tell them they can").performClick()
        until("the second chosen") { chosen() == listOf("Tell them they can") }
        choice("Off").performClick()
        until("off chosen") { chosen() == listOf("Off") }
        assertEquals(listOf("always", "always", "tell", "off"), modesSent().map { it.getString("setTo") })
        // From off, the second asks too, in the switch's own words.
        choice("Tell them they can").performClick()
        val tell = said("rest-isolated-setup-note-confirm")
        until("its confirm") { runCatching { onNodeWithText(tell).assertExists() }.isSuccess }
        onAllNodes(hasText(word(Str.iso_confirm_no))).onLast().performClick()
        waitForIdle()
        assertEquals(listOf("Off"), chosen())
        assertEquals("a no sends nothing more", 5, modesSent().size)
    }

    @Test fun theThirdSaysWhatToTurnOnFirstAndSendsNothing() = runDesktopComposeUiTest(1200, 1000) {
        notePage()
        val third = choice("Always use isolated agents")
        third.performScrollTo().assertIsNotEnabled()
        third.assert(hasText("Turn on “Isolated sessions” first.", substring = true))
        third.performClick()
        waitForIdle()
        assertEquals(0, modesSent().size)
    }

    @Test fun aChoiceIsMadeFromTheKeyboard() = runDesktopComposeUiTest(1200, 1000) {
        fieldOf("isolatedNoteMode").put("setTo", "always")
        allowAlways()
        notePage()
        choice("Off").performScrollTo().performSemanticsAction(SemanticsActions.RequestFocus)
        waitForIdle()
        choice("Off").assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.Enter) }
        until("off chosen") { chosen() == listOf("Off") }
    }

    @Test fun theThreeRowsAsPicturesWide() = picturesAt("wide", 1600, 900)
    @Test fun theThreeRowsAsPicturesOrdinary() = picturesAt("ordinary", 1200, 800)
    @Test fun theThreeRowsAsPicturesNarrow() = picturesAt("narrow", 600, 700)

    private fun picturesAt(name: String, width: Int, height: Int) = runDesktopComposeUiTest(width, height) {
        fieldOf("isolatedNoteMode").put("setTo", "tell")
        notePage()
        // The rows and what is under them.
        onNodeWithText("Isolated sessions at once").performScrollTo()
        waitForIdle()
        picture("isonote-$name")
    }

    @Test fun cancelSendsNothingAndARefusalKeepsTheWords() = runDesktopComposeUiTest(1200, 1000) {
        up()
        newSession()
        switchOn()
        inPane(Ui.begin.text()).performClick()
        until("the confirm") { runCatching { onNodeWithText(words).assertExists() }.isSuccess }
        // The pane has its own Cancel; the confirm's is the last drawn.
        onAllNodes(hasText(word(Str.iso_confirm_no))).onLast().performClick()
        waitForIdle()
        assertEquals(0, d.count("POST", "/api/chats"))
        refuse = "Isolated sessions have no sign-in yet. Run hypernova isolated token on the server."
        inPane(Ui.begin.text()).performClick()
        until("the confirm again") { runCatching { onNodeWithText(words).assertExists() }.isSuccess }
        onNodeWithText(word(Str.iso_confirm_yes)).performClick()
        until("the refusal") { runCatching { inPane(refuse!!).assertExists() }.isSuccess }
        box().assert(hasText("[Hypernova test] Fix the export"))
        assertFalse(Kernel.running?.chat("n1") != null)
    }

    @Test fun withoutATokenThePaneShowsTheCommandToCopy() = runDesktopComposeUiTest(1200, 1000) {
        val said = fixture("rest-sessions-isolated-token-missing").getJSONObject("refusal").getString("sentence")
        val missing = fixture("rest-isolated-setup").put("obstacle", "isolated_token_missing").put("guidance", said)
        d.on("GET", IsolatedCalls.SETUP) { json(200, missing) }
        up()
        newSession()
        until("the command") { runCatching { inPane("hypernova isolated token --setup").assertExists() }.isSuccess }
        inPane(word(Str.iso_token_does)).assertExists()
        inPane(word(Str.iso_copy)).assertExists()
        onNode(hasText(word(Str.iso_switch)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).assertIsNotEnabled()
        picture("74-isolated-token-missing")
    }

    // ─── What the server refuses with an isolated start isn't offered (owner, 2026-12-08) ───
    // The pane has no attach keys; its folder page's "Create project" is what an isolated start can't take.

    private fun ComposeUiTest.press(word: String) {
        inPane(word).performClick()
        waitForIdle()
    }

    /** How many "Create project" rows the folder page shows. */
    private fun ComposeUiTest.newProjectRows(): Int =
        onAllNodes(hasText(Ui.fresh_workspace.text()) and hasAnyAncestor(hasTestTag(PANE_TAG))).fetchSemanticsNodes().size

    @Test fun whileIsolatedNewProjectIsHiddenAndComesBackWhenOff() = runDesktopComposeUiTest(1200, 1000) {
        up()
        newSession()
        press(Ui.starter_alter.text())
        assertEquals("Create project while off", 1, newProjectRows())
        press(Ui.go_previous.text())

        switchOn()
        press(Ui.starter_alter.text())
        assertEquals("no Create project while isolated", 0, newProjectRows())
        press(Ui.go_previous.text())
        // The extra folders' page offers none either.
        press(word(Str.iso_folder_add))
        assertEquals("no Create project for an extra folder", 0, newProjectRows())
        press(Ui.go_previous.text())

        switchOn()
        press(Ui.starter_alter.text())
        assertEquals("Create project back when off", 1, newProjectRows())
    }

    @Test fun aNewProjectAlreadyNamedStaysAndStartWaitsForAFolderThatsThere() = runDesktopComposeUiTest(1200, 1000) {
        up()
        newSession()
        press(Ui.starter_alter.text())
        press(Ui.fresh_workspace.text())
        box().performTextInput("ledger")
        waitForIdle()
        press(Ui.starter_employ_naming.text())
        switchOn()
        inPane(word(Str.iso_left_new)).assertExists()
        inPane(Ui.fresh_workspace_creates.format("~/ledger").substringBefore("~"), substring = true).assertExists()
        inPane(Ui.begin.text()).assertIsNotEnabled()
        picture("73-isolated-new-project-kept")
        // A folder that's there: Start lights, and goes through the confirm.
        press(Ui.starter_alter.text())
        press("invoices")
        assertEquals(0, onAllNodes(hasText(word(Str.iso_left_new))).fetchSemanticsNodes().size)
        inPane(Ui.begin.text()).performClick()
        until("the confirm") { runCatching { onNodeWithText(words).assertExists() }.isSuccess }
        assertEquals(0, d.count("POST", "/api/chats"))
    }

    @Test fun aRowAndThePaneMarkAnIsolatedSession() = runDesktopComposeUiTest(1200, 900) {
        up()
        onAllNodes(hasText(word(Str.iso_tag)) and hasAnyAncestor(hasTestTag(com.prudnikweb.hypernova.desktop.ui.LIST_TAG))).fetchSemanticsNodes()
            .let { assertEquals("one row says isolated", 1, it.size) }
        row("Boxed in").performClick()
        waitForIdle()
        until("the pane's facts") { runCatching { inPane(word(Str.iso_runs_container)).assertExists() }.isSuccess }
        inPane("/home/dev/notes", substring = true).assertExists()
        picture("72-isolated-row-and-facts")
    }
}
