package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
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

    private fun word(s: Str) = DesktopStrings.text(s)

    /** protocol/fixtures/[name].json: what the server really sends. */
    private fun fixture(name: String): JSONObject = JSONObject(File("../../protocol/fixtures/$name.json").readText())

    @Before fun fresh() {
        DesktopRig.reset()
        ChatDefaults.typed = ""
        platform.storage.prefs("hypernova").edit().clear().apply()
        d = FakeDaemon("z2", lan = true)
        val isolation = JSONObject().put("network", "lan").put(
            "directories",
            JSONArray().put(JSONObject().put("location", "/home/dev/app").put("isWritable", true))
                .put(JSONObject().put("location", "/home/dev/notes").put("isWritable", false)),
        )
        d.snapshot = snapshot(
            "z2",
            sessions = listOf(
                session("s1", state = "resting", title = "An old one"),
                session("s2", state = "resting", title = "Boxed in") { put("isolation", isolation) },
            ),
        ) {
            put("workspaces", JSONArray().put(JSONObject().put("location", path).put("handle", "invoices").put("recentTime", 2_000).put("chatCount", 1)))
            put("workspacesBase", "/home/dev")
        }
        val ready = fixture("rest-isolated-setup").put("isReady", true)
        ready.remove("obstacle")
        ready.remove("guidance")
        d.on("GET", IsolatedCalls.SETUP) { json(200, ready) }
        d.on("GET", IsolatedCalls.checksPath("s2")) { json(200, fixture("rest-isolated-checks")) }
        d.on("POST", "/api/chats") { req ->
            starts += req.json
            refuse?.let { FakeDaemon.refusal(409, "isolated_token_missing", it) }
                ?: json(200, JSONObject().put("chat", session("n1", state = "busy", title = "Isolated one") { put("workspaceName", "invoices") }))
        }
    }

    @After fun tearDown() {
        DesktopRig.reset()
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
        inPane(word(Str.iso_net_lan)).performClick()
        waitForIdle()
        picture("70-isolated-new-session")
        inPane(Ui.begin.text()).performClick()
        until("the confirm") { runCatching { onNodeWithText(words).assertExists() }.isSuccess }
        assertEquals(0, d.count("POST", "/api/chats"))
        picture("71-isolated-confirm")
        onNodeWithText(word(Str.iso_confirm_yes)).performClick()
        until("it started") { d.count("POST", "/api/chats") == 1 }
        val b = starts.single()
        assertTrue(b.getBoolean("isIsolated"))
        assertTrue(b.getBoolean("confirmIsolated"))
        assertEquals("lan", b.getString("isolatedNetwork"))
        assertEquals(0, b.getJSONArray("isolatedFolders").length())
        assertEquals(path, b.getString("workspacePath"))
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
