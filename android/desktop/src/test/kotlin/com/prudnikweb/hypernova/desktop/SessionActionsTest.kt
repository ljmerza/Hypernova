package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.graphics.toAwtImage
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.DeleteKind
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.ui.ACTIONS_TAG
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.row
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.desktop.ui.Scaled
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/** The phone's session menu in the pane, through the real screen and hub. */
@OptIn(ExperimentalTestApi::class)
class SessionActionsTest {
    private lateinit var d: FakeDaemon

    private val resting = "Table of contents in PDFs"
    private val working = "Stream invoice exports"
    private val job = "A background job"
    private val held = "In a shared terminal"
    private val elsewhere = "In some other terminal"
    private val ended = "Long finished"

    private fun sessions() = listOf(
        session("s1", state = "resting", title = resting) { put("workspaceName", "quillpad") },
        session("s2", state = "busy", title = working) { put("workspaceName", "invoices") },
        session("s3", state = "busy", title = job) { put("runsAsJob", "job-3").put("engineBusy", true) },
        session("s4", state = "resting", title = held) { put("tty", JSONObject().put("ref", "t4")) },
        session("s5", state = "resting", title = elsewhere) { put("startedIn", "tty") },
        session("s6", state = "over", title = ended),
    )

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = sessions())
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up(scale: Float? = null) {
        setContent { if (scale != null) Scaled(scale) { RootScreen(shell, reduced = true) } else RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.isNotEmpty() == true }
        waitForIdle()
    }

    private fun ComposeUiTest.inActions(word: String) = onNode(hasText(word) and hasAnyAncestor(hasTestTag(ACTIONS_TAG)))

    private fun ComposeUiTest.press(word: String) {
        (if (word == Ui.session_stop.text()) inActions(word) else onNodeWithText(word)).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.pictureOfTheCard(name: String) {
        waitForIdle()
        val dir = File(System.getProperty("hypernova.renders") ?: "build/renders").apply { mkdirs() }
        ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", File(dir, "$name.png"))
    }

    // ─── What's offered ───

    @Test fun atRestItHasRenameAndRemoveAndNoStop() = runDesktopComposeUiTest(1200, 900) {
        up()
        choose(resting)
        inPane(Ui.session_rename.text()).assertIsDisplayed()
        inPane(Ui.session_remove.text()).assertIsDisplayed()
        inActions(Ui.session_stop.text()).assertDoesNotExist()
        render("50-actions")
    }

    @Test fun atWorkAndNoJobItHasOnlyRename() = runDesktopComposeUiTest(1200, 900) {
        up()
        choose(working)
        inPane(Ui.session_rename.text()).assertIsDisplayed()
        inPane(Ui.session_remove.text()).assertDoesNotExist()
        inActions(Ui.session_stop.text()).assertDoesNotExist()
    }

    /** A Codex session at work: no End session, which would only stop its turn as the status bar's Stop does (owner, 2026-12-07). */
    @Test fun atWorkCodexHasNoEndSession() = runDesktopComposeUiTest(1200, 900) {
        val codex = "A Codex session"
        d.snapshot = snapshot("vega", sessions = sessions() + session("s7", state = "busy", title = codex) { put("engine", "codex") })
        up()
        choose(codex)
        inPane(Ui.session_rename.text()).assertIsDisplayed()
        inActions(Ui.session_stop.text()).assertDoesNotExist()
    }

    @Test fun atWorkAJobHasEndSession() = runDesktopComposeUiTest(1200, 900) {
        up()
        choose(job)
        inActions(Ui.session_stop.text()).assertIsDisplayed()
    }

    /** Rename types /rename into the session (daemon/src/http.ts), which would resume it: History's pane starts nothing. */
    @Test fun inHistoryItHasNoneOfThem() = runDesktopComposeUiTest(1200, 900) {
        up()
        press(Ui.past.text())
        choose(ended)
        inPane(ended).assertIsDisplayed()
        inPane(Ui.session_rename.text()).assertDoesNotExist()
        inPane(Ui.session_remove.text()).assertDoesNotExist()
        inActions(Ui.session_stop.text()).assertDoesNotExist()
    }

    // ─── Resume with nothing sent ───

    private val resume get() = DesktopStrings.text(Str.reopen)

    @Test fun inHistoryResumeStartsItIdleWithNothingSent() = runDesktopComposeUiTest(1200, 900) {
        d.ok("POST", "/api/chats/s6/pick-up", JSONObject().put("chat", session("s6", state = "resting", title = ended)).put("branchedOff", false))
        up()
        press(Ui.past.text())
        choose(ended)
        inActions(resume).assertIsDisplayed()
        inActions(DesktopStrings.text(Str.reopen_line)).assertIsDisplayed()
        render("52-resume")
        assertEquals("choosing it starts nothing", 0, d.count("POST", "/api/chats/s6/pick-up"))
        inActions(resume).performClick()
        until("the resume") { d.count("POST", "/api/chats/s6/pick-up") == 1 }
        until("idle") { Kernel.running?.chat("s6")?.stage == ChatStage.Resting }
        until("the toast") { shell.toast != null }
        assertEquals(DesktopStrings.getString(Str.reopen_done, ended), shell.toast)
        assertEquals("nothing sent", 0, d.count("POST", "/api/chats/s6/say") + d.count("POST", "/api/chats/s6/proceed"))
        waitForIdle()
        inActions(resume).assertDoesNotExist()
    }

    @Test fun aRefusedResumeSaysTheServersWordsInThePane() = runDesktopComposeUiTest(1200, 900) {
        d.on("POST", "/api/chats/s6/pick-up") { FakeDaemon.refusal(409, "folder_gone", "The folder it ran in is gone from the server.") }
        up()
        press(Ui.past.text())
        choose(ended)
        inActions(resume).performClick()
        until("the resume") { d.count("POST", "/api/chats/s6/pick-up") == 1 }
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText("The folder it ran in is gone from the server.") and hasAnyAncestor(hasTestTag(ACTIONS_TAG))).fetchSemanticsNodes().isNotEmpty() }
        inActions(resume).assertIsDisplayed()
        assertEquals(ChatStage.Over, Kernel.running?.chat("s6")?.stage)
    }

    // ─── Stop ───

    @Test fun stopGoesAtOnceForAJobAndARefusalIsTheServersWords() = runDesktopComposeUiTest(1200, 900) {
        d.on("POST", "/api/chats/s3/end") { FakeDaemon.refusal(409, "nope", "It won't stop.") }
        up()
        choose(job)
        press(Ui.session_stop.text())
        until("the stop") { d.count("POST", "/api/chats/s3/end") == 1 }
        until("the refusal") { shell.toast != null }
        assertEquals("It won't stop.", shell.toast)
    }

    // ─── Remove from list ───

    @Test fun removeAsksFirstInThePhonesWordsAndCancelSendsNothing() = runDesktopComposeUiTest(1200, 900) {
        up()
        choose(resting)
        press(Ui.session_remove.text())
        onNode(hasText(Ui.session_delete_q.format(resting))).assertIsDisplayed()
        onNode(hasText(Ui.session_delete_body_plain.text())).assertIsDisplayed()
        // The way out has the focus, so a stray Enter removes nothing.
        onNodeWithText(Ui.abort.text()).assertIsFocused()
        pictureOfTheCard("51-remove-asks")
        press(Ui.abort.text())
        assertEquals(0, d.count("DELETE", "/api/chats/s1"))
        row(resting).assertExists()
    }

    @Test fun escapePutsTheQuestionAway() = runDesktopComposeUiTest(1200, 900) {
        up()
        choose(resting)
        press(Ui.session_remove.text())
        onNodeWithText(Ui.abort.text()).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNode(hasText(Ui.session_delete_q.format(resting))).assertDoesNotExist()
        assertEquals(0, d.count("DELETE", "/api/chats/s1"))
    }

    @Test fun removingMovesItToHistoryAndThePaneSaysWhereItWent() = runDesktopComposeUiTest(1200, 900) {
        d.ok("DELETE", "/api/chats/s1", JSONObject().put("chat", session("s1", state = "over", title = resting) { put("workspaceName", "quillpad") }))
        up()
        choose(resting)
        press(Ui.session_remove.text())
        press(Ui.session_remove_short.text())
        until("the remove") { d.count("DELETE", "/api/chats/s1") == 1 }
        until("ended") { Kernel.running?.chat("s1")?.stage == ChatStage.Over }
        waitForIdle()
        row(resting).assertDoesNotExist()
        inPane(resting).assertIsDisplayed()
        inPane(Ui.desk_pane_in_history.text()).assertIsDisplayed()
        press(Ui.past.text())
        row(resting).assertExists()
    }

    @Test fun aTerminalItHoldsSaysItCloses() = runDesktopComposeUiTest(1200, 900) {
        up()
        choose(held)
        press(Ui.session_remove.text())
        onNode(hasText(Ui.session_delete_body_terminal.text())).assertIsDisplayed()
    }

    @Test fun aRunningJobSaysItStops() = runDesktopComposeUiTest(1200, 900) {
        up()
        choose(job)
        press(Ui.session_remove.text())
        onNode(hasText(Ui.session_delete_body_running.text())).assertIsDisplayed()
    }

    @Test fun aTerminalItDoesntHoldSaysWhyAndSendsNothing() = runDesktopComposeUiTest(1200, 900) {
        up()
        choose(elsewhere)
        press(Ui.session_remove.text())
        onNode(hasText(Ui.session_delete_cant_q.format(elsewhere))).assertIsDisplayed()
        onNode(hasText(Ui.session_delete_cant_body.text())).assertIsDisplayed()
        onNodeWithText(Ui.session_remove_short.text()).assertDoesNotExist()
        press(Ui.documents_ok.text())
        assertEquals(0, d.count("DELETE", "/api/chats/s5"))
    }

    @Test fun aTerminalItDoesntHoldOnANewerServerGoesAndItsTerminalStaysOpen() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = snapshot("vega", sessions = sessions().map { if (it.getString("ref") == "s5") it.put("removeLeavesOpen", true) else it })
        d.ok("DELETE", "/api/chats/s5", JSONObject().put("chat", session("s5", state = "over", title = elsewhere) { put("startedIn", "tty") }))
        up()
        choose(elsewhere)
        press(Ui.session_remove.text())
        onNode(hasText(Ui.session_delete_q.format(elsewhere))).assertIsDisplayed()
        onNode(hasText(Ui.session_delete_body_leave_open.text())).assertIsDisplayed()
        press(Ui.session_remove_short.text())
        until("the remove") { d.count("DELETE", "/api/chats/s5") == 1 }
    }

    @Test fun aRefusalToRemoveIsTheServersWords() = runDesktopComposeUiTest(1200, 900) {
        d.on("DELETE", "/api/chats/s1") { FakeDaemon.refusal(409, "worktree", "Unpushed work in its worktree.") }
        up()
        choose(resting)
        press(Ui.session_remove.text())
        press(Ui.session_remove_short.text())
        until("the refusal") { shell.toast != null }
        assertEquals("Unpushed work in its worktree.", shell.toast)
        row(resting).assertExists()
    }

    /** Every kind's body, by the phone's own rule ([DeleteKind]), and the same word for word as ui/home/SessionMenu.kt's. */
    @Test fun eachKindHasThePhonesBody() {
        val words = mapOf(
            DeleteKind.Codex to Ui.session_delete_body_codex, DeleteKind.RunningJob to Ui.session_delete_body_running,
            DeleteKind.Terminal to Ui.session_delete_body_terminal, DeleteKind.Forget to Ui.session_delete_body_plain,
            DeleteKind.Job to Ui.session_delete_body, DeleteKind.LeaveOpen to Ui.session_delete_body_leave_open,
        )
        for ((kind, word) in words) assertEquals(kind.name, word.text(), removeBody(kind))
    }

    // ─── Rename ───

    @Test fun renameStartsFromTheOldNameAndSavesTheNew() = runDesktopComposeUiTest(1200, 900) {
        d.ok("POST", "/api/chats/s1/retitle", JSONObject().put("chat", session("s1", state = "resting", title = "Contents") { put("workspaceName", "quillpad") }))
        up()
        choose(resting)
        press(Ui.session_rename.text())
        onNodeWithText(Ui.store.text()).assertIsNotEnabled()
        render("52-rename")
        val field = onNode(hasSetTextAction() and hasContentDescription(Ui.session_name.text()))
        field.performTextClearance()
        field.performTextInput("  Contents ")
        waitForIdle()
        onNodeWithText(Ui.store.text()).assertIsEnabled().performClick()
        until("the rename") { d.count("POST", "/api/chats/s1/retitle") == 1 }
        assertEquals("Contents", d.calls("POST", "/api/chats/s1/retitle").last().json.getString("handle"))
        until("the new name") { Kernel.running?.chat("s1")?.name == "Contents" }
        waitForIdle()
        row("Contents").assertExists()
        onNode(hasSetTextAction() and hasContentDescription(Ui.session_name.text())).assertDoesNotExist()
    }

    @Test fun aRefusedRenameStaysOpenWithTheServersWords() = runDesktopComposeUiTest(1200, 900) {
        d.on("POST", "/api/chats/s1/retitle") { FakeDaemon.refusal(409, "unsent_text", "There's text in its box.") }
        up()
        choose(resting)
        press(Ui.session_rename.text())
        onNode(hasSetTextAction() and hasContentDescription(Ui.session_name.text())).performTextInput("x")
        waitForIdle()
        press(Ui.store.text())
        until("the refusal") { runCatching { inPane("There's text in its box.").assertExists() }.isSuccess }
        onNode(hasSetTextAction() and hasContentDescription(Ui.session_name.text())).assertExists()
    }

    @Test fun inAnEmptyNameEnterSavesNothingAndEscapeLeaves() = runDesktopComposeUiTest(1200, 900) {
        up()
        choose(resting)
        press(Ui.session_rename.text())
        val field = onNode(hasSetTextAction() and hasContentDescription(Ui.session_name.text()))
        field.performTextClearance()
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(0, d.count("POST", "/api/chats/s1/retitle"))
        field.performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNode(hasSetTextAction() and hasContentDescription(Ui.session_name.text())).assertDoesNotExist()
        inPane(resting).assertIsDisplayed()
    }

    /**
     * A rename while Claude Code asks (owner, 2026-12-08): Rename is offered beside the Allow/Deny, the server takes it
     * as pending, and the new name shows with "renames after you answer" in the list and over the ask until the session
     * says it's renamed. No refusal, no form left open.
     */
    @Test fun aRenameWhileItAsksIsPendingUntilTheSessionIsRenamed() = runDesktopComposeUiTest(1200, 900) {
        val asks = "It asks to run ls"
        val later = "Parser fix"
        fun asking(more: JSONObject.() -> Unit = {}) = session("s9", state = "your_turn", title = asks) { put("tty", JSONObject().put("ref", "t9")); more() }
        d.snapshot = snapshot("vega", sessions = sessions() + asking(), approvals = listOf(approval("a9", "s9")))
        // As the server: the session carries the waiting name from then on, in the answer and in the overview.
        d.on("POST", "/api/chats/s9/retitle") {
            val waiting = asking { put("pendingHeading", later) }
            d.snapshot = snapshot("vega", sessions = sessions() + waiting, approvals = listOf(approval("a9", "s9")))
            FakeDaemon.json(200, JSONObject().put("chat", waiting).put("pending", true))
        }
        up()
        choose(asks)
        inPane(Ui.session_rename.text()).assertIsDisplayed()
        onNode(hasText(DesktopStrings.text(Str.pending_name_note), substring = true)).assertDoesNotExist()
        press(Ui.session_rename.text())
        val field = onNode(hasSetTextAction() and hasContentDescription(Ui.session_name.text()))
        field.performTextClearance()
        field.performTextInput(later)
        waitForIdle()
        onNodeWithText(Ui.store.text()).assertIsEnabled().performClick()
        until("the rename") { d.count("POST", "/api/chats/s9/retitle") == 1 }
        until("pending") { Kernel.running?.chat("s9")?.pendingName == later }
        waitForIdle()
        onNode(hasSetTextAction() and hasContentDescription(Ui.session_name.text())).assertDoesNotExist()
        row(asks).assertExists()
        val said = DesktopStrings.getString(Str.pending_name_said, later)
        onNode(hasContentDescription(said) and hasAnyAncestor(hasTestTag(com.prudnikweb.hypernova.desktop.ui.LIST_TAG))).assertExists()
        inPane(Ui.refuse.text()).assertIsDisplayed()
        render("53-rename-pending")

        d.push(FakeDaemon.msg("chat.changed") { put("chat", session("s9", state = "busy", title = later) { put("tty", JSONObject().put("ref", "t9")) }) })
        until("renamed") { Kernel.running?.chat("s9")?.let { it.name == later && it.pendingName == null } == true }
        waitForIdle()
        row(later).assertExists()
        onAllNodes(hasContentDescription(said)).fetchSemanticsNodes().let { assertTrue("no waiting name left", it.isEmpty()) }
    }

    // ─── Rule 3 ───

    /** Nothing here reaches Allow: it stays beside the whole command. */
    @Test fun allowStaysOnlyBesideTheWholeCommand() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = snapshot(
            "vega", sessions = listOf(session("s9", state = "your_turn", title = "An edit")),
            approvals = listOf(approval("a1", "s9", summary = "Edit: /p/a.kt") { put("function", "Edit").put("toolArgs", JSONObject().put("file_path", "/p/a.kt").put("old_string", "a").put("new_string", "b")) }),
        )
        up()
        choose("An edit")
        inPane(Ui.refuse.text()).assertIsDisplayed()
        onNodeWithText(Ui.let.text()).assertDoesNotExist()
        inPane(Ui.session_rename.text()).assertIsDisplayed()
    }

    @Test fun narrowAnd4kHaveThemToo() = runDesktopComposeUiTest(3840, 2160) {
        up(scale = 2f)
        choose(resting)
        press(Ui.session_remove.text())
        pictureOfTheCard("53-remove-asks-4k")
        press(Ui.abort.text())
        assertTrue(d.count("DELETE", "/api/chats/s1") == 0)
    }

    @Test fun theSmallestWindowReachesThem() = runDesktopComposeUiTest(520, 420) {
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = resting)))
        up()
        choose(resting)
        inPane(Ui.session_remove.text()).assertExists()
    }
}
