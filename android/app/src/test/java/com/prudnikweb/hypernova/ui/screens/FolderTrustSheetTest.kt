package com.prudnikweb.hypernova.ui.screens

import com.prudnikweb.hypernova.data.storage
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.ChatDefaults
import com.prudnikweb.hypernova.data.ChatOrder
import com.prudnikweb.hypernova.data.FolderTrustAsked
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.home.NewChatSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The New session sheet asks Claude Code's trust question for a folder it hasn't trusted (owner, 2026-12-07: a new session
 * couldn't start): the server refuses the start with the question (409 folder_untrusted, read as FolderTrustAsked),
 * the sheet shows it as a card (FolderTrustCard, shared with the desktop), and Yes sends the same start trusting that
 * folder. No sends nothing and keeps the words.
 */
@RunWith(RobolectricTestRunner::class)
class FolderTrustSheetTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val started = mutableListOf<String>()

    private val folder = "/home/owner/projects/hypernova"
    private val sentence = "Claude Code hasn’t been told to trust this folder yet, so it won’t start a session in it in the background."
    private val words = listOf(
        "Quick safety check: Is this a project you created or one you trust? (Like your own code, a well-known open source project, or work from your team). If not, take a moment to review what's in this folder first.",
        "Claude Code'll be able to read, edit, and execute files here.",
    )

    /** A server whose Claude Code hasn't trusted [folder]: a start there is refused with the question until it's trusted. */
    private inner class UntrustedHub : Station by DemoStation() {
        val requests = mutableListOf<ChatOrder>()
        override suspend fun begin(req: ChatOrder): Result<String> {
            requests += req
            return if (req.trustWorkspace == null) Result.failure(FolderTrustAsked(sentence, folder, words)) else Result.success("new-session")
        }
    }

    @Before fun setUp() {
        resetPrefs()
        ChatDefaults.typed = ""
        ChatDefaults.typedIn = null
    }

    private fun startIn(hub: Station) {
        rule.setContent { Harness(spy) { NewChatSheet(hub, initialProject = folder, onStarted = { started += it }) } }
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("[Hypernova test] Fix it")
        rule.onNodeWithText(str(R.string.begin)).performClick()
        rule.waitForIdle()
    }

    @Test fun aRefusedStartAsksClaudeCodesQuestionAndYesStartsTrustingTheFolder() {
        val hub = UntrustedHub()
        startIn(hub)
        rule.waitUntil(3_000) { hub.requests.isNotEmpty() }
        rule.waitForIdle()
        // The card: the folder and Claude Code's words; no error line, and nothing started.
        rule.onNode(isDialog()).assertExists()
        rule.onNodeWithText(folder).assertExists()
        for (w in words) rule.onNodeWithText(w).assertExists()
        rule.onNodeWithText(str(R.string.trust_does)).assertExists()
        rule.onAllNodesWithText(sentence).assertCountEquals(0)
        assertEquals(1, hub.requests.size)
        assertNull(hub.requests[0].trustWorkspace)
        assertTrue(started.isEmpty())
        captureScreenRoboImage("src/test/snapshots/new_session_trust_card.png")

        rule.onNodeWithText(str(R.string.trust_yes)).performClick()
        rule.waitUntil(3_000) { hub.requests.size == 2 }
        rule.waitForIdle()
        val first = hub.requests[0]
        val yes = hub.requests[1]
        assertEquals(folder, yes.trustWorkspace)
        assertEquals(folder, yes.workspacePath)
        assertNull(yes.createWorkspace)
        assertEquals(first.copy(trustWorkspace = folder), yes)
        assertEquals(listOf("new-session"), started)
        rule.onAllNodesWithText(str(R.string.trust_yes)).assertCountEquals(0)
    }

    @Test fun noTrustsAndStartsNothingAndTheWordsStay() {
        val hub = UntrustedHub()
        startIn(hub)
        rule.waitUntil(3_000) { hub.requests.isNotEmpty() }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.trust_no)).performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText(str(R.string.trust_yes)).assertCountEquals(0)
        rule.onAllNodesWithText(sentence).assertCountEquals(0)
        Thread.sleep(300)
        rule.waitForIdle()
        assertEquals(1, hub.requests.size)
        assertTrue(started.isEmpty())
        rule.onNode(hasSetTextAction() and hasText("[Hypernova test] Fix it")).assertExists()
    }

    /** The owner, 2026-12-13: a start refused in hypernova, the sheet closed and opened again, and it started in another folder. */
    @Test fun afterNoAndClosingTheSheetTheWordsComeBackWithTheirFolder() {
        val hub = UntrustedHub()
        var open by mutableStateOf(true)
        var asked by mutableStateOf<String?>(folder)
        // Another project is the one last started in.
        ChatDefaults.store(context.storage, "/home/owner/projects/infra", null, null, null)
        rule.setContent { Harness(spy) { if (open) NewChatSheet(hub, initialProject = asked, onStarted = { started += it }) } }
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("[Hypernova test] Fix it")
        rule.onNodeWithText(str(R.string.begin)).performClick()
        rule.waitUntil(3_000) { hub.requests.isNotEmpty() }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.trust_no)).performClick()
        rule.waitForIdle()
        open = false
        rule.waitForIdle()
        asked = null
        open = true
        rule.waitForIdle()
        rule.onNode(hasSetTextAction() and hasText("[Hypernova test] Fix it")).assertExists()
        rule.onNodeWithText(str(R.string.begin)).performClick()
        rule.waitUntil(3_000) { hub.requests.size == 2 }
        assertEquals(folder, hub.requests[1].workspacePath)
    }
}
