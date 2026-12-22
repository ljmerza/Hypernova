package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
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
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.graphics.toAwtImage
import com.prudnikweb.hypernova.data.ChatDefaults
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.refusal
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
 * A new session in a folder Claude Code hasn't trusted, in the pane, through the real hub (owner, 2026-12-07): the server
 * refuses the start with Claude Code's question (409 folder_untrusted), the pane asks it with the phone's card, Yes sends
 * the same start with trustWorkspace and confirmRun, and No sends nothing.
 */
@OptIn(ExperimentalTestApi::class)
class FolderTrustPaneTest {
    private lateinit var d: FakeDaemon
    private val path = "/home/dev/invoices"
    private val sentence = "Claude Code hasn’t been told to trust this folder yet, so it won’t start a session in it in the background."
    private val caution = listOf(
        "Quick safety check: Is this a project you created or one you trust? (Like your own code, a well-known open source project, or work from your team). If not, take a moment to review what's in this folder first.",
        "Claude Code'll be able to read, edit, and execute files here.",
    )

    private fun word(s: Str) = DesktopStrings.text(s)

    @Before fun fresh() {
        DesktopRig.reset()
        ChatDefaults.typed = ""
        platform.storage.prefs("hypernova").edit().clear().apply()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = "An old one"))) {
            put("workspaces", JSONArray().put(JSONObject().put("location", path).put("handle", "invoices").put("recentTime", 2_000).put("chatCount", 1)))
            put("workspacesBase", "/home/dev")
        }
        // Claude Code hasn't trusted the folder: a start there is refused with its question, unless it asks to trust it.
        d.on("POST", "/api/chats") { req ->
            if (req.json.optString("trustWorkspace") == path && req.json.optBoolean("confirmRun")) {
                json(200, JSONObject().put("chat", session("n1", state = "busy", title = "Trusted one") { put("workspaceName", "invoices") }))
            } else {
                refusal(409, "folder_untrusted", sentence) { put("directory", path).put("caution", JSONArray(caution)) }
            }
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
        onNodeWithText(Ui.fresh_chat.text()).performClick()
        waitForIdle()
        until("the box") { runCatching { box().assertIsFocused() }.isSuccess }
    }

    private fun ComposeUiTest.box() = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(PANE_TAG)) and !hasTestTag(com.prudnikweb.hypernova.desktop.ui.BOX_TAG))

    private fun ComposeUiTest.startRefused() {
        box().performTextInput("[Hypernova test] Fix the export")
        waitForIdle()
        inPane(Ui.begin.text()).performClick()
        until("the refused start") { d.count("POST", "/api/chats") == 1 }
        until("the card") { runCatching { onNodeWithText(word(Str.trust_yes)).assertExists() }.isSuccess }
        waitForIdle()
    }

    private fun ComposeUiTest.pictureOfTheCard(name: String) {
        waitForIdle()
        val dir = File(System.getProperty("hypernova.renders") ?: "build/renders").apply { mkdirs() }
        ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", File(dir, "$name.png"))
    }

    @Test fun aRefusedStartAsksClaudeCodesQuestionAndYesStartsTrustingTheFolder() = runDesktopComposeUiTest(1200, 900) {
        up()
        startRefused()
        onNodeWithText(path).assertIsDisplayed()
        for (w in caution) onNodeWithText(w).assertIsDisplayed()
        onNodeWithText(word(Str.trust_does)).assertIsDisplayed()
        onAllNodes(hasText(sentence)).fetchSemanticsNodes().let { assertTrue("no error line: $it", it.isEmpty()) }
        val first = d.calls("POST", "/api/chats").single().json
        assertFalse(first.has("trustWorkspace"))
        assertFalse(first.has("confirmRun"))
        pictureOfTheCard("62-trust-folder")

        onNodeWithText(word(Str.trust_yes)).performClick()
        until("it started") { d.count("POST", "/api/chats") == 2 }
        val yes = d.calls("POST", "/api/chats").last().json
        assertEquals(path, yes.getString("trustWorkspace"))
        assertTrue(yes.getBoolean("confirmRun"))
        assertEquals(path, yes.getString("workspacePath"))
        assertEquals("[Hypernova test] Fix the export", yes.getString("prompt"))
        assertEquals(first.getString("askMode"), yes.getString("askMode"))
        until("the session") { Kernel.running?.chat("n1") != null }
        waitForIdle()
        row("Trusted one").assertIsSelected()
    }

    @Test fun noTrustsAndStartsNothingAndTheWordsStay() = runDesktopComposeUiTest(1200, 900) {
        up()
        startRefused()
        onNodeWithText(word(Str.trust_no)).performClick()
        waitForIdle()
        assertTrue(onAllNodes(hasText(word(Str.trust_yes))).fetchSemanticsNodes().isEmpty())
        Thread.sleep(300)
        waitForIdle()
        assertEquals(1, d.count("POST", "/api/chats"))
        box().assert(hasText("[Hypernova test] Fix the export"))
        assertTrue(onAllNodes(hasText(sentence)).fetchSemanticsNodes().isEmpty())
    }
}
