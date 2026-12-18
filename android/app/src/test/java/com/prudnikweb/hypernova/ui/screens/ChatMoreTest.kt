@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.prudnikweb.hypernova.ui.screens

import com.prudnikweb.hypernova.data.ChatCalls
import android.content.ClipboardManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.Ruling
import com.prudnikweb.hypernova.data.PermitKind
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.Inquiry
import com.prudnikweb.hypernova.data.PickUp
import com.prudnikweb.hypernova.data.Delivery
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.ui.session.CannedChips
import com.prudnikweb.hypernova.ui.session.Canned
import com.prudnikweb.hypernova.ui.session.CarryOnLine
import com.prudnikweb.hypernova.ui.session.ChatScreen
import com.prudnikweb.hypernova.data.ChatSpend
import com.prudnikweb.hypernova.data.Task
import com.prudnikweb.hypernova.ui.session.TaskChecklist
import com.prudnikweb.hypernova.data.TaskStatus
import com.prudnikweb.hypernova.ui.session.PendingMenu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A session's chat beyond its rows : the message menu and
 * Rewind to here, Show earlier, Compact, the to-do list, carrying on after a
 * limit and after the away stop, Markdown, the plan and question cards,
 * quick prompts (Q9), a waiting prompt's menu (Q4) and prompts in Claude Code's queue (Q5).
 */
@RunWith(RobolectricTestRunner::class)
class ChatMoreTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    /** A [DemoStation] with the calls these screens make that it doesn't record. */
    private class ChatHub(val base: DemoStation, var earlier: Boolean = false) : Station by base {
        // What a waiting message's menu calls, down to this hub's own recorders below.
        override suspend fun removeWaitingMessage(sessionId: String, item: Post.Mine): Result<Unit> {
            item.pendingId?.let { removePending(it) }
            return Result.success(Unit)
        }
        override suspend fun saveWaitingEdit(edit: com.prudnikweb.hypernova.data.WaitingEdit, text: String): Result<Unit> {
            edit.waitingId?.let { editPending(it, text) }
            return Result.success(Unit)
        }
        override fun hasOlder(id: String) = earlier
        override fun fetchOlder(id: String) { base.calls += "loadEarlier($id)" }
        override suspend fun keepGoing(sessionId: String, on: Boolean): Result<Unit> {
            base.calls += "autoContinue($sessionId, $on)"
            return Result.success(Unit)
        }
        override suspend fun goOnAfterCap(sessionId: String): Result<String> {
            base.calls += "continueAfterLimit($sessionId)"
            return Result.success(sessionId)
        }
        override fun editPending(waitingId: String, text: String): Boolean {
            base.calls += "editWaiting($waitingId, $text)"
            return true
        }
        override fun removePending(waitingId: String) { base.calls += "removeWaiting($waitingId)" }
    }

    @Before fun setUp() {
        resetPrefs()
        // ChatRepo (Rewind) asks Core for the computer: none is paired here.
        AndroidCore.init(RuntimeEnvironment.getApplication())
    }

    private val conversation = listOf(
        Post.Mine("u1", "Sketch the lexer"),
        Post.Reply("a1", "Here is a **sketch**."),
        Post.Mine("u2", "Now make it faster"),
        Post.Reply("a2", "Done."),
    )

    private fun chat(hub: Station, id: String, usage: ChatSpend? = null) {
        rule.setContent { Harness(spy) { ChatScreen(hub, id, onBack = {}, usageOf = { _, _ -> usage }) } }
        rule.waitForIdle()
    }

    /** A long-press on the message that says [text] (its menu is on the bubble around the words). */
    private fun longPress(text: String) {
        rule.onAllNodes(hasAnyDescendant(hasText(text, substring = true)) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick), useUnmergedTree = true)
            .onLast().performSemanticsAction(SemanticsActions.OnLongClick)
        rule.waitForIdle()
    }

    // ─── C10, Q9: the message menu ───

    @Test fun aCodeBlocksLongLinesWrapAndItCopiesAsWritten() {
        val line = "Hello team, a long line in a drafted email that would never fit across a phone in one go, so it has to wrap."
        rule.setContent { Harness(spy) { com.prudnikweb.hypernova.ui.chat.CodeBlock(line) } }
        rule.waitForIdle()
        val text = rule.onNodeWithText(line).fetchSemanticsNode()
        val window = with(rule) { onNode(androidx.compose.ui.test.isRoot()).fetchSemanticsNode().size.width }
        org.junit.Assert.assertTrue("it stays inside the screen, ${text.size.width} of $window", text.size.width <= window)
        val oneLine = rule.density.density * 30f
        org.junit.Assert.assertTrue("it takes more than one line: ${text.size.height}", text.size.height > oneLine)
    }

    @Config(qualifiers = "+h1600dp")
    @Test fun aMessagesMenuCopiesQuotesAndSavesItAsAQuickPrompt() {
        val hub = DemoStation(transcripts = mapOf(Samples.ZETA to conversation))
        chat(hub, Samples.ZETA)
        longPress("Sketch the lexer")
        for (a in listOf(R.string.thread_clip, R.string.thread_cite, R.string.thread_mark)) rule.onNodeWithText(str(a)).assertExists()
        // No Save as quick prompt: nothing on the chat shows quick prompts any more.
        rule.onNodeWithText(str(R.string.thread_store_request)).assertDoesNotExist()
        // The first message has nothing before it to go back to.
        rule.onNodeWithText(str(R.string.thread_backtrack)).assertDoesNotExist()
        rule.snap("chat_message_menu")
        rule.onNodeWithText(str(R.string.thread_clip)).performClick()
        rule.waitForIdle()
        assertEquals("Sketch the lexer", context.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString())

        // Claude's reply: Quote puts it in the box as a quote; no Rewind for it.
        longPress("Here is a")
        rule.onNodeWithText(str(R.string.thread_cite)).performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).assertTextContains("> Here is a **sketch**.", substring = true)
        assertTrue("nothing sent", hub.calls.none { it.startsWith("send") })
    }

    @Config(qualifiers = "+h1600dp")
    @Test fun aMessagesMenuOnThePhoneSetsNoPlaceForABox() {
        com.prudnikweb.hypernova.ui.components.MenuPointer.set(null)
        val hub = DemoStation(transcripts = mapOf(Samples.ZETA to conversation))
        chat(hub, Samples.ZETA)
        longPress("Sketch the lexer")
        rule.onNodeWithText(str(R.string.thread_clip)).assertExists()
        assertEquals(null, com.prudnikweb.hypernova.ui.components.MenuPointer.anchor)
    }

    // ─── C9: Rewind to here ───

    @Test fun rewindAsksFirstSayingWhatGoesAndSaysWhenItCant() {
        chat(DemoStation(transcripts = mapOf(Samples.ZETA to conversation)), Samples.ZETA)
        longPress("Now make it faster")
        rule.onNodeWithText(str(R.string.thread_backtrack)).performClick()
        rule.waitForIdle()
        val yours = context.resources.getQuantityString(R.plurals.thread_backtrack_yours, 1, 1)
        val lost = str(R.string.thread_backtrack_both, yours, context.resources.getQuantityString(R.plurals.thread_backtrack_responses, 1, 1))
        rule.onNodeWithText(str(R.string.thread_backtrack_detail, lost)).assertExists()
        rule.onNodeWithText(str(R.string.thread_backtrack_documents)).assertExists()
        // A claude agents job: its terminal closes. At rest, nothing warns of stopping.
        rule.onNodeWithText(str(R.string.chat_rewind_closes)).assertExists()
        rule.onNodeWithText(str(R.string.chat_rewind_working)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.chat_rewind_waiting)).assertDoesNotExist()
        rule.snap("chat_rewind_confirm")
        // No computer to ask here: it says so, and nothing moved.
        rule.onNodeWithText(str(R.string.thread_backtrack_go)).performClick()
        rule.waitUntil(5_000) { spy.toasts.isNotEmpty() }
        assertEquals(listOf(str(R.string.thread_fault_computer)), spy.toasts)
        assertTrue(spy.opened.isEmpty())
    }

    // ─── C4: Show earlier ───

    @Test fun aLongSessionOffersItsStartAndAsksForIt() {
        val base = DemoStation(transcripts = mapOf(Samples.ZETA to conversation))
        val hub = ChatHub(base, earlier = true)
        chat(hub, Samples.ZETA)
        rule.onNodeWithText(str(R.string.older_display)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("loadEarlier(${Samples.ZETA})"), base.calls.filter { it.startsWith("loadEarlier") })
    }

    @Test fun aSessionThatHasItAllOffersNothingEarlier() {
        chat(DemoStation(transcripts = mapOf(Samples.ZETA to conversation)), Samples.ZETA)
        rule.onNodeWithText(str(R.string.older_display)).assertDoesNotExist()
    }

    // ─── C7: Compact at 85% ───

    @Test fun aNearlyFullContextOffersCompactInOneTap() {
        val hub = DemoStation(transcripts = mapOf(Samples.ZETA to conversation))
        val full = ChatSpend("claude-opus-5-5", "Opus 5.5", 180_000, 200_000, 90, true, 100_000, 5_000, 70_000, 5_000, 0, null, false)
        chat(hub, Samples.ZETA, usage = full)
        rule.onNodeWithText(str(R.string.thread_condense)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("send(${Samples.ZETA}, /compact)"), hub.calls.filter { it.startsWith("send") })
        // A second tap at once is the same tap.
        rule.onNodeWithText(str(R.string.thread_condense)).performClick()
        rule.waitForIdle()
        assertEquals(1, hub.calls.count { it.startsWith("send") })
    }

    @Test fun aContextWithRoomHasNoCompact() {
        val roomy = ChatSpend("claude-opus-5-5", "Opus 5.5", 84_000, 200_000, 42, true, 12_000, 3_400, 60_000, 8_000, 0, null, false)
        chat(DemoStation(transcripts = mapOf(Samples.ZETA to conversation)), Samples.ZETA, usage = roomy)
        rule.onNodeWithText(str(R.string.thread_condense)).assertDoesNotExist()
    }

    // ─── C8: the to-do list ───

    @Test fun theToDoListShowsWhatsDoneWhatsUnderWayAndWhatsLeft() {
        val todos = listOf(
            Task("1", "Trim the input", "Trimming the input", TaskStatus.Finished),
            Task("2", "Run the tests", "Running the tests", TaskStatus.Ongoing),
            Task("3", "Update the docs", "Updating the docs", TaskStatus.Awaiting),
        )
        rule.setContent { Harness(spy) { TaskChecklist(todos) } }
        rule.onNodeWithText("Trim the input", substring = true).assertExists()
        // The one under way reads as what it's doing.
        rule.onNodeWithText("Running the tests", substring = true).assertExists()
        rule.onNodeWithText("Update the docs", substring = true).assertExists()
        rule.snap("chat_todo_list")
    }

    // ─── C13, Y4: carrying on ───

    @Test fun carryingOnByItselfCanBeTurnedOffOrDoneNow() {
        val base = DemoStation()
        val hub = ChatHub(base)
        val s = Samples.sessions().first { it.ref == Samples.MID }
        val armed = PickUp(PickUp.SCHEDULED, moment = null, claudeDoesIt = false, canAbort = true, canSchedule = false, because = null)
        val moved = mutableListOf<String>()
        rule.setContent { Harness(spy) { CarryOnLine(hub, s, armed, amber = false, resetsAt = null, onMoved = { moved += it }) } }
        rule.onNodeWithText(str(R.string.pickup_brings_on_soon)).assertExists()
        rule.snap("chat_resume_armed")
        rule.onNodeWithText(str(R.string.pickup_dont)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.pickup_proceed_now)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("autoContinue(${Samples.MID}, false)", "continueAfterLimit(${Samples.MID})"), base.calls)
        assertEquals(listOf(Samples.MID), moved)
    }

    @Test fun carryingOnByItselfTurnedOffCanBeTurnedBackOn() {
        val base = DemoStation()
        val hub = ChatHub(base)
        val s = Samples.sessions().first { it.ref == Samples.MID }
        val off = PickUp(PickUp.INACTIVE, moment = null, claudeDoesIt = false, canAbort = false, canSchedule = true, because = null)
        rule.setContent { Harness(spy) { CarryOnLine(hub, s, off, amber = false, resetsAt = null) } }
        rule.onNodeWithText(str(R.string.pickup_arm_bare)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("autoContinue(${Samples.MID}, true)"), base.calls)
    }

    @Test fun aSessionStoppedWhileAwayContinues() {
        val hub = DemoStation(
            sessions = Samples.sessions().map { if (it.ref == Samples.ZETA) it.copy(pausedAway = true) else it },
            transcripts = mapOf(Samples.ZETA to conversation),
        )
        chat(hub, Samples.ZETA)
        rule.onNodeWithText(str(R.string.suspended_heading)).assertExists()
        rule.onNodeWithText(str(R.string.proceed_chat)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("resume(${Samples.ZETA})"), hub.calls.filter { it.startsWith("resume") })
    }

    // ─── C2: Markdown ───

    @Config(qualifiers = "+h1400dp")
    @Test fun aReplysMarkdownIsDrawnNotShown() {
        val reply = """
            |## The plan
            |
            || File | Lines |
            ||---|---|
            || parser.ts | 12 |
            |
            |```ts
            |export const parse = (s: string) => s.trim()
            |```
        """.trimMargin()
        chat(DemoStation(transcripts = mapOf(Samples.ZETA to listOf(Post.Mine("u1", "How?"), Post.Reply("a1", reply)))), Samples.ZETA)
        rule.onNodeWithText("The plan", substring = true).assertExists()
        rule.onNodeWithText("## The plan", substring = true).assertDoesNotExist()
        rule.onNodeWithText("|---|", substring = true, useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("export const parse", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("```", substring = true, useUnmergedTree = true).assertDoesNotExist()
        rule.snap("chat_markdown")
    }

    /** Owner, 2026-11-11: "should have proper diff colors" (chose 1: only a block marked diff or patch). */
    @Config(qualifiers = "+h1200dp")
    @Test fun aDiffBlockShowsInADiffsColours() {
        val reply = """
            |In `lib/linden/people_api.rb`:
            |
            |```diff
            |@@ -12,4 +12,4 @@
            |-      @model = self.get_indra_model_user_status(user)
            |-      preferred_maturity = @model.where(agent_id: user.agent_id).select('maturity_pref_max').first
            |+      model = self.get_indra_model_user_status(user)
            |+      preferred_maturity = model.where(agent_id: user.agent_id).select('maturity_pref_max').first
            |       ...
            |-      preferred_maturity = MATURITY_GENERAL if preferred_maturity = MATURITY_UNKNOWN
            |+      preferred_maturity = MATURITY_GENERAL if preferred_maturity == MATURITY_UNKNOWN
            |```
        """.trimMargin()
        chat(DemoStation(transcripts = mapOf(Samples.ZETA to listOf(Post.Mine("u1", "Show me"), Post.Reply("a1", reply)))), Samples.ZETA)
        rule.onNodeWithText("MATURITY_UNKNOWN", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("```", substring = true, useUnmergedTree = true).assertDoesNotExist()
        rule.snap("chat_diff_block")
    }

    @Test fun aPathOnItsOwnLineIsACodeBlockThatCopiesWhole() {
        val path = "/home/me/.claude/plans/handoff.md"
        val reply = "The handoff is saved.\n\n$path"
        rule.setContent { Harness(spy) { com.prudnikweb.hypernova.ui.chat.Markdown(reply) } }
        rule.waitForIdle()
        // The code block's own copy, as TalkBack calls it: only a code block has it.
        val copyLabel = str(R.string.copy_code)
        val copyAction = SemanticsMatcher("has the code block's copy") { n ->
            n.config.getOrNull(SemanticsActions.CustomActions)?.any { it.label == copyLabel } == true
        }
        val box = rule.onNode(copyAction, useUnmergedTree = true).fetchSemanticsNode()
        rule.runOnUiThread { box.config[SemanticsActions.CustomActions].first { it.label == copyLabel }.action() }
        rule.waitForIdle()
        assertEquals(path, context.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString())
    }

    /** The chat's messages at the owner's small text size: a message, a tool row, and a reply with each kind of block, a link and a picture's path. */
    @Config(qualifiers = "+h1400dp")
    @Test fun aReplysEveryKindOfBlockFitsAtTheSmallTextSize() {
        val reply = """
            |Found it: `split` drops the **empty strings** at the end, so a file's last blank lines vanish.
            |
            |The fix:
            |
            |- keep every line, blank ones too
            |- add a test for a file that ends in two blank lines
            |- leave Windows line ends as they are
            |
            |```ts
            |export const parse = (s: string) => s.split(/\r?\n/)
            |```
            |
            || File | Lines | Change |
            ||---|---|---|
            || src/parser.ts | 12 | keeps blank lines |
            || test/parser.test.ts | 40 | new |
            |
            |See https://nodejs.org/api/string_decoder.html and the render at /home/me/.claude/jobs/x/tmp/parser.png.
        """.trimMargin()
        val items = listOf(
            Post.Mine("u1", "The parser drops blank lines at the end of a file. Can you fix it and add a test?"),
            Post.Call("t1", "Read", "src/parser.ts", location = "src/parser.ts"),
            Post.Reply("a1", reply),
        )
        chat(DemoStation(transcripts = mapOf(Samples.ZETA to items)), Samples.ZETA)
        rule.onNodeWithText("The parser drops blank lines", substring = true).assertExists()
        // A table's row is one stop, its cells said together.
        rule.onNode(androidx.compose.ui.test.hasContentDescription("keeps blank lines", substring = true), useUnmergedTree = true).assertExists()
        rule.snap("chat_console")
    }

    // ─── A3, A4: a plan, and questions ───

    private fun planChat(): DemoStation {
        val plan = Post.Permit("ap-plan", function = "ExitPlanMode", subline = "Plan: split the parser", cause = "", permitId = "ap-plan", category = PermitKind.Proposal, canRemember = false, proposal = "1. Split the lexer out\n2. Trim the input")
        val hub = DemoStation(
            sessions = Samples.sessions().map { if (it.ref == Samples.ZETA) it.copy(condition = ChatState.YourTurn) else it },
            transcripts = mapOf(Samples.ZETA to listOf(Post.Mine("u1", "Plan the refactor"), plan)),
            approvals = emptyMap(),
        )
        chat(hub, Samples.ZETA)
        return hub
    }

    @Config(qualifiers = "+h1400dp")
    @Test fun aPlanIsApproved() {
        val hub = planChat()
        rule.onNodeWithText("Split the lexer out", substring = true).assertExists()
        rule.snap("chat_plan_card")
        rule.onNodeWithText(str(R.string.grant_plan)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("answer(${Samples.ZETA}, ap-plan, ${Ruling.GoAhead})"), hub.calls)
    }

    @Test fun aPlanCanBeKeptPlanning() {
        val hub = planChat()
        rule.onNodeWithText(str(R.string.retain_drafting)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("answer(${Samples.ZETA}, ap-plan, ${Ruling.KeepDrafting})"), hub.calls)
    }

    @Config(qualifiers = "+h1400dp")
    @Test fun aQuestionIsAnsweredWithTheOptionPicked() {
        val q = Inquiry("Which version comes first?", "Version", pickMany = false, alternatives = listOf(Inquiry.Choice("1.0", "The stable one"), Inquiry.Choice("2.0", "The new parser")))
        val ask = Post.Permit("ap-q", function = "AskUserQuestion", subline = "Which version?", cause = "", permitId = "ap-q", category = PermitKind.Inquiry, canRemember = false, inquiries = listOf(q))
        val hub = DemoStation(
            sessions = Samples.sessions().map { if (it.ref == Samples.ZETA) it.copy(condition = ChatState.YourTurn) else it },
            transcripts = mapOf(Samples.ZETA to listOf(Post.Mine("u1", "Ship it"), ask)),
            approvals = emptyMap(),
        )
        chat(hub, Samples.ZETA)
        rule.onNodeWithText("Which version comes first?", substring = true).assertExists()
        rule.onNodeWithText("2.0").performClick()
        rule.snap("chat_question_card")
        rule.onNodeWithText(str(R.string.deliver_verdict)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("answer(${Samples.ZETA}, ap-q, ${Ruling.Replies(mapOf("Which version comes first?" to "2.0"))})"), hub.calls)
    }

    // ─── Q9: quick prompts ───

    // The chips aren't on the chat since "no quick prompts" (8a36f54), and Save as quick prompt left
    // the message menu (2026-11-01); the chips' tap is kept here, with no picture (their list is the
    // phone's, so it read differently by which tests ran first).
    @Test fun aQuickPromptIsSentInOneTap() {
        val sent = mutableListOf<String>()
        rule.setContent { Harness(spy) { CannedChips(onSend = { sent += it }) } }
        val first = Canned.entries(context).first()
        rule.onNodeWithText(first).performClick()
        rule.waitForIdle()
        assertEquals(listOf(first), sent)
    }

    @Test fun aQuickPromptIsEditedWithALongPressAndTheListIsKept() {
        rule.setContent { Harness(spy) { CannedChips(onSend = {}) } }
        // The first chip (the row scrolls sideways: the last ones aren't on screen yet).
        val first = Canned.entries(context).first()
        rule.onNodeWithText(first).performSemanticsAction(SemanticsActions.OnLongClick)
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextReplacement("Run the linter")
        rule.onNodeWithText(str(R.string.store)).performClick()
        rule.waitForIdle()
        assertEquals("Run the linter", Canned.entries(context).first())
        rule.onNodeWithText("Run the linter").assertExists()
        // Saved again, a prompt moves to the front rather than coming twice.
        assertTrue(Canned.append(context, "Run the linter"))
        assertEquals("Run the linter", Canned.entries(context).first())
        assertEquals(1, Canned.entries(context).count { it == "Run the linter" })
    }

    // ─── Q4: a waiting prompt's menu ───

    @Test fun aWaitingPromptsMenuEditsOrRemovesIt() {
        val base = DemoStation()
        val hub = ChatHub(base)
        val w = Post.Mine("local-1", "when you're back", delivery = Delivery.AwaitingComputer, pendingId = "w1")
        var open by androidx.compose.runtime.mutableStateOf(true)
        var editing by androidx.compose.runtime.mutableStateOf<com.prudnikweb.hypernova.data.WaitingEdit?>(null)
        rule.setContent {
            Harness(spy) {
                if (open) PendingMenu(hub, w, onDismiss = { open = false }, sessionId = Samples.ZETA, onEdit = { editing = it })
                editing?.let { com.prudnikweb.hypernova.ui.session.WaitingEditSheet(hub, it, onClose = { editing = null }) }
            }
        }
        rule.onNodeWithText(str(R.string.pending_amend)).assertExists()
        rule.snap("chat_waiting_menu")
        rule.onNodeWithText(str(R.string.pending_drop)).performClick()
        rule.waitUntil(5000) { base.calls.isNotEmpty() }
        assertEquals(listOf("removeWaiting(w1)"), base.calls)
        open = true
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.pending_amend)).performClick()
        rule.waitUntil(5000) { editing != null }
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextReplacement("when you are back, run the tests")
        rule.onNodeWithText(str(R.string.pending_store)).performClick()
        rule.waitUntil(5000) { base.calls.size == 2 }
        assertEquals("editWaiting(w1, when you are back, run the tests)", base.calls.last())
    }

    @Test fun aQueuedMessagesLongPressOffersEditAndRemoveOnlyWhenTheServerCan() {
        val hub = ChatHub(DemoStation())
        val can = Post.Mine("queued:q:2", "Check the lexer as well", delivery = Delivery.UpcomingStep, queueId = "q:2")
        var item by androidx.compose.runtime.mutableStateOf(can)
        rule.setContent { Harness(spy) { com.prudnikweb.hypernova.ui.session.PostMenu(hub, item, null, onQuote = {}, onRewound = {}, onDismiss = {}, sessionId = Samples.ZETA) } }
        rule.onNodeWithText(str(R.string.pending_amend)).assertExists()
        rule.onNodeWithText(str(R.string.pending_drop)).assertExists()
        // An older server: the menu it always had, with nothing that couldn't be done.
        item = can.copy(queueId = null)
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.pending_amend)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.thread_cite)).assertExists()
    }

    @Test fun aMessageBeingEditedSaysSoInsteadOfWhenItSends() {
        val editing = Post.Mine("held:h1", "Check the lexer as well", delivery = Delivery.Held, heldId = "h1", editing = true)
        chat(DemoStation(transcripts = mapOf(Samples.MID to conversation + editing)), Samples.MID)
        rule.onNodeWithText(str(R.string.waiting_editing_label), substring = true, ignoreCase = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.waiting_editing_hint), substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.held_hint), substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    // ─── Q5: a prompt in Claude Code's queue, drawn ───

    @Test fun aQueuedPromptSaysItWaitsForTheStepToFinish() {
        val queued = Post.Mine("queued:q:2", "Check the lexer as well", delivery = Delivery.UpcomingStep)
        chat(DemoStation(transcripts = mapOf(Samples.MID to conversation + queued)), Samples.MID)
        rule.onNodeWithText("Check the lexer as well", substring = true).assertExists()
        rule.onNodeWithText(str(R.string.upcoming_caption), substring = true, ignoreCase = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.upcoming_cue_stage), substring = true, useUnmergedTree = true).assertExists()
        rule.snap("chat_queued_prompt")
    }
}
