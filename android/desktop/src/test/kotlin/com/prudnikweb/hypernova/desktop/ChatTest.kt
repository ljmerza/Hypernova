package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.DebugHead
import com.prudnikweb.hypernova.data.DebugLog
import com.prudnikweb.hypernova.data.DebugLogger
import com.prudnikweb.hypernova.data.EnterKey
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.msg
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.refusal
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.App
import com.prudnikweb.hypernova.desktop.ui.BOX_TAG
import com.prudnikweb.hypernova.desktop.ui.ChatDrafts
import com.prudnikweb.hypernova.desktop.ui.CHAT_TAG
import com.prudnikweb.hypernova.desktop.ui.PANE_TAG
import com.prudnikweb.hypernova.desktop.ui.Scaled
import com.prudnikweb.hypernova.desktop.EnterKeyPref
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files

/** The chat in the pane, through the real screen, over [FakeDaemon] on real mutual TLS: docs/DECISIONS.md, "The chat on the desktop". */
@OptIn(ExperimentalTestApi::class)
class ConversationTest {
    private val shell get() = DesktopRig.shell
    private lateinit var d: FakeDaemon
    private val name = "Stream invoice exports"

    private fun user(id: String, text: String, ts: Long = System.currentTimeMillis()) = JSONObject().put("ref", id).put("category", "user").put("stamp", ts).put("content", text)
    private fun reply(id: String, text: String, ts: Long = System.currentTimeMillis()) = JSONObject().put("ref", id).put("category", "assistant").put("stamp", ts).put("content", text)
    private fun tool(id: String, name: String, summary: String) = JSONObject().put("ref", id).put("category", "call").put("stamp", System.currentTimeMillis()).put("callRef", id).put("handle", name)
        .put("gist", summary).put("toolArgs", JSONObject().put("file_path", summary)).put("status", "finished")

    private fun history(vararg e: JSONObject) = history(e.toList())
    private fun history(e: List<JSONObject>) = d.ok("GET", "/api/chats/s1/posts", JSONObject().put("posts", JSONArray(e)))

    private val prompt = "/api/chats/s1/say"

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("z2", lan = true)
        d.snapshot = snapshot("z2", sessions = listOf(session("s1", state = "resting", title = name) { put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices") }))
        EnterKeyPrefReset.toDefault()
        // What the last test left in the box: they're one process.
        DesktopRig.main {
            ChatDrafts.set("s1", "")
            EncloseDrafts.reclaim("s1")
            shell.settings = false
        }
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private object EnterKeyPrefReset {
        fun toDefault() = DesktopRig.main { DesktopRig.shell; EnterKeyPref.set(EnterKey.DEFAULT) }
    }

    private fun ComposeUiTest.up(scale: Float? = null) {
        setContent { if (scale != null) Scaled(scale) { App(shell, reduced = true) } else App(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 1 }
        waitForIdle()
        choose(name)
        until("its history") { Kernel.running?.fetchingPosts("s1") == false && d.count("GET", "/api/chats/s1/posts") > 0 }
        waitForIdle()
    }

    private fun ComposeUiTest.box() = onNode(hasTestTag(BOX_TAG))
    private fun ComposeUiTest.inChat(text: String, substring: Boolean = false) = onNode(hasText(text, substring = substring) and hasAnyAncestor(hasTestTag(CHAT_TAG)))
    private fun ComposeUiTest.type(text: String) {
        box().performClick()
        box().performTextInput(text)
        waitForIdle()
    }
    private fun ComposeUiTest.press(k: Key) {
        box().performKeyInput { pressKey(k) }
        waitForIdle()
    }

    // ─── Reading ───

    @Test fun aConversationIsDrawnAsOnThePhone() = runDesktopComposeUiTest(1200, 1000) {
        history(
            user("u1", "Stream the CSV instead of building it"),
            JSONObject().put("ref", "th1").put("category", "reasoning").put("stamp", System.currentTimeMillis()).put("letterCount", 2140),
            tool("t1", "Read", "src/a.ts"), tool("t2", "Read", "src/b.ts"), tool("t3", "Read", "src/c.ts"),
            reply("r1", "**The cause** is `buildCsv()`.\n\n```\nconst rows = all()\n```\n\n| Rows | Time |\n|---|---|\n| 50000 | 2s |\n\nSee https://example.com/doc for it."),
            JSONObject().put("ref", "n1").put("category", "heads_up").put("stamp", System.currentTimeMillis()).put("content", "Compacted the conversation").put("mood", "plain"),
        )
        up()
        inChat("Stream the CSV instead of building it").assertIsDisplayed()
        // The marks before them say whose they are: `>` the owner's, `●` Claude's.
        onNode(hasContentDescription(DesktopStrings.text(com.prudnikweb.hypernova.data.Str.you)) and hasAnyAncestor(hasTestTag(CHAT_TAG)), useUnmergedTree = true).assertIsDisplayed()
        onNode(hasContentDescription(Ui.claude.text()) and hasAnyAncestor(hasTestTag(CHAT_TAG)), useUnmergedTree = true).assertIsDisplayed()
        // Markdown, as blocks: the code in its block, the cells in their table.
        inChat("const rows = all()").assertIsDisplayed()
        onNode(hasContentDescription("50000", substring = true) and hasAnyAncestor(hasTestTag(CHAT_TAG))).assertIsDisplayed()
        inChat("buildCsv()", substring = true).assertIsDisplayed()
        // Three reads fold into one line.
        inChat("Used 3 tools", substring = true).assertIsDisplayed()
        inChat("Read(src/a.ts)").assertDoesNotExist()
        inChat("Compacted the conversation").assertIsDisplayed()
        render("chat-conversation")
    }

    @Test fun aFoldedRunOpensWithAMouseClickOnItsWords() = runDesktopComposeUiTest(1200, 1000) {
        history(user("u1", "Look"), tool("t1", "Read", "src/a.ts"), tool("t2", "Read", "src/b.ts"), tool("t3", "Read", "src/c.ts"), reply("r1", "Done"))
        up()
        inChat("Used 3 tools", substring = true).performMouseInput { click() }
        waitForIdle()
        inChat("Read(src/a.ts)").assertIsDisplayed()
        inChat("Used 3 tools", substring = true).performMouseInput { click() }
        waitForIdle()
        inChat("Read(src/a.ts)").assertDoesNotExist()
    }

    @Test fun aCodeBlockWraps() = runDesktopComposeUiTest(1000, 900) {
        val long = "x".repeat(10) + " " + (1..60).joinToString(" ") { "word$it" }
        history(reply("r1", "```\n$long\n```"))
        up()
        val b = inChat(long).getBoundsInRoot()
        val pane = onNode(hasTestTag(CHAT_TAG)).getBoundsInRoot()
        assertTrue("it stays inside the chat", b.right <= pane.right)
        assertTrue("and is several lines", b.bottom - b.top > androidx.compose.ui.unit.Dp(40f))
    }

    @Test fun aDiagramSaysWhatItIsRatherThanBreaking() = runDesktopComposeUiTest(1200, 900) {
        history(reply("r1", "```mermaid\nflowchart LR\n  A --> B\n```"))
        up()
        inChat(Ui.desk_diagram_note.text()).assertIsDisplayed()
        inChat("flowchart LR", substring = true).assertIsDisplayed()
    }

    @Test fun anEmptySessionAndOneThatWontLoadSaySo() = runDesktopComposeUiTest(1200, 900) {
        d.on("GET", "/api/chats/s1/posts") { refusal(500, "boom", "No history") }
        up()
        until("the error") { Kernel.running?.postsTrouble("s1") != null }
        waitForIdle()
        inChat(Ui.try_again.text()).assertIsDisplayed()
        history()
        inChat(Ui.try_again.text()).performClick()
        until("loaded") { Kernel.running?.postsTrouble("s1") == null && Kernel.running?.fetchingPosts("s1") == false }
        waitForIdle()
        inChat(Ui.empty_conversation.text()).assertIsDisplayed()
    }

    // ─── Replying ───

    @Test fun enterSendsTheBoxAndItEmpties() = runDesktopComposeUiTest(1200, 900) {
        history(user("u1", "Hello"))
        d.ok("POST", prompt, JSONObject().put("chat", session("s1", state = "busy", title = name)))
        up()
        type("Now the tests")
        press(Key.Enter)
        until("the prompt") { d.count("POST", prompt) == 1 }
        assertEquals("Now the tests", d.calls("POST", prompt).last().json.getString("content"))
        waitForIdle()
        // In the chat at once, as on the phone: on its way, until the server logs it.
        inChat("Now the tests").assertIsDisplayed()
        onNode(hasTestTag(BOX_TAG) and hasText("Now the tests")).assertDoesNotExist()
    }

    @Test fun sendSaysSendingThenTheQueueSaysQueued() = runDesktopComposeUiTest(1200, 900) {
        history(user("u1", "Hello"))
        val hold = java.util.concurrent.CountDownLatch(1)
        d.on("POST", prompt) {
            hold.await(10, java.util.concurrent.TimeUnit.SECONDS)
            json(200, JSONObject().put("chat", session("s1", state = "busy", title = name)).put("addedToUpcoming", true))
        }
        up()
        type("One more thing")
        inPane(Ui.send.text()).performClick()
        until("on its way") { Kernel.running?.delivering("s1") == true }
        waitForIdle()
        inChat(DesktopStrings.text(com.prudnikweb.hypernova.data.Str.sending), substring = true).assertIsDisplayed()
        hold.countDown()
        until("queued") { Kernel.running?.posts("s1")?.any { it is Post.Mine && it.linedUp } == true }
        waitForIdle()
        inChat(Ui.queued_label.text(), substring = true).assertIsDisplayed()
        render("chat-queued")
    }

    @Test fun aRightClickOnAQueuedMessageEditsOrRemovesIt() = runDesktopComposeUiTest(1200, 900) {
        history(user("u1", "Hello"))
        val q = JSONArray().put(JSONObject().put("ref", "q:1").put("content", "And the docs").put("moment", 1L).put("sendRef", JSONObject.NULL))
        val term = JSONObject().put("ref", "t").put("computerCols", 0).put("handsetCols", 0)
        d.snapshot = snapshot("z2", sessions = listOf(session("s1", state = "busy", title = name) { put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices"); put("upcoming", q); put("waitingCount", 1); put("upcomingEdit", true); put("tty", term) }))
        up()
        until("queued") { Kernel.running?.posts("s1")?.any { it is Post.Mine && it.queueId == "q:1" } == true }
        waitForIdle()
        val heldNow = JSONArray().put(JSONObject().put("ref", "h1").put("content", "And the docs").put("moment", 1L).put("openForChange", true))
        d.ok("POST", "/api/chats/s1/upcoming/q:1/reopen", JSONObject().put("chat", session("s1", state = "busy", title = name) { put("parked", heldNow); put("upcomingEdit", true) }).put("parkedRef", "h1").put("content", "And the docs"))
        inChat("And the docs").performMouseInput { rightClick() }
        waitForIdle()
        onNode(hasText(Ui.waiting_remove.text())).assertIsDisplayed()
        onNode(hasText(Ui.waiting_edit.text())).performMouseInput { click() }
        waitForIdle()
        until("taken out") { d.count("POST", "/api/chats/s1/upcoming/q:1/reopen") == 1 }
        until("it says it's being edited") { Kernel.running?.posts("s1")?.any { it is Post.Mine && it.editing } == true }
        waitForIdle()
        inChat(Ui.waiting_editing_label.text(), substring = true).assertIsDisplayed()
        d.ok("PUT", "/api/chats/s1/parked/h1", JSONObject().put("chat", session("s1", state = "busy", title = name) { put("upcomingEdit", true) }))
        onNode(hasText(Ui.waiting_save.text())).performClick()
        until("saved") { d.count("PUT", "/api/chats/s1/parked/h1") == 1 }
        assertEquals("And the docs", d.calls("PUT", "/api/chats/s1/parked/h1").last().json.getString("content"))
    }

    @Test fun shiftEnterIsANewLineAndNewLineModeNeverSends() = runDesktopComposeUiTest(1200, 900) {
        history()
        d.ok("POST", prompt, JSONObject().put("chat", session("s1", state = "busy", title = name)))
        up()
        type("first")
        box().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        waitForIdle()
        assertEquals(0, d.count("POST", prompt))
        DesktopRig.main { EnterKeyPref.set(EnterKey.NewLine) }
        waitForIdle()
        press(Key.Enter)
        assertEquals(0, d.count("POST", prompt))
        inPane(Ui.send.text()).performClick()
        until("sent by the button") { d.count("POST", prompt) == 1 }
    }

    @Test fun anEmptyBoxSendsNothing() = runDesktopComposeUiTest(1200, 900) {
        history()
        d.ok("POST", prompt, JSONObject())
        up()
        box().performClick()
        press(Key.Enter)
        assertEquals(0, d.count("POST", prompt))
    }

    @Test fun aRefusedSendPutsTheWordsBackAndSaysWhy() = runDesktopComposeUiTest(1200, 900) {
        history()
        d.on("POST", prompt) { refusal(400, "nope", "That didn't go") }
        up()
        type("Keep these words")
        press(Key.Enter)
        until("refused") { d.count("POST", prompt) == 1 && Kernel.running?.delivering("s1") == false }
        until("given back") { runCatching { onNode(hasTestTag(BOX_TAG) and hasText("Keep these words")).assertExists() }.isSuccess }
        assertEquals("That didn't go", shell.toast)
    }

    @Test fun textWaitingInTheTerminalAsksBeforeTypingOverIt() = runDesktopComposeUiTest(1200, 900) {
        history()
        d.on("POST", prompt) { refusal(409, "unsent_text", "Unsent text") { put("unsentText", "half a command") } }
        up()
        type("Replace it")
        press(Key.Enter)
        until("the card") { runCatching { inPane(Ui.busy_replace.text()).assertExists() }.isSuccess }
        inPane("half a command").assertIsDisplayed()
        d.ok("POST", prompt, JSONObject().put("chat", session("s1", state = "busy", title = name)))
        inPane(Ui.busy_replace.text()).performClick()
        until("sent again") { d.count("POST", prompt) == 2 }
        assertTrue(d.calls("POST", prompt).last().json.optBoolean("overwrite"))
    }

    @Test fun whatsTypedWaitsWhileAnotherSessionIsRead() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = snapshot("z2", sessions = listOf(session("s1", state = "resting", title = name), session("s2", state = "resting", title = "Another one")))
        history()
        d.ok("GET", "/api/chats/s2/posts", JSONObject().put("posts", JSONArray()))
        up()
        type("half a thought")
        choose("Another one")
        onNode(hasTestTag(BOX_TAG) and hasText("half a thought")).assertDoesNotExist()
        choose(name)
        onNode(hasTestTag(BOX_TAG) and hasText("half a thought")).assertExists()
    }

    @Test fun anArrowInTheBoxDoesntChooseAnotherSession() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = snapshot("z2", sessions = listOf(session("s1", state = "resting", title = name), session("s2", state = "resting", title = "Zed")))
        history()
        up()
        type("words")
        press(Key.DirectionDown)
        press(Key.DirectionUp)
        assertEquals("s1", shell.chosen(Kernel.activeId.orEmpty()))
        inPane(name).assertIsDisplayed()
    }

    // ─── What it asks ───

    private fun bash(id: String, command: String) = approval(id, "s1", summary = "Bash: run") { put("function", "Bash").put("toolArgs", JSONObject().put("command", command)) }

    @Test fun aToolsAskHasItsAllowOnlyBesideTheWholeCommand() = runDesktopComposeUiTest(1200, 900) {
        val command = "npm run db:migrate -- --env staging"
        d.snapshot = snapshot("z2", sessions = listOf(session("s1", state = "your_turn", title = name)), approvals = listOf(bash("a1", command)))
        d.ok("POST", "/api/permits/a1")
        history(user("u1", "Migrate"))
        up()
        inPane("$ $command").assertIsDisplayed()
        // One Allow in the whole pane, the card's: the chat's own approval card, with its cut command, isn't drawn here.
        assertEquals(1, onAllNodes(hasText(Ui.allow.text()) and hasAnyAncestor(hasTestTag(PANE_TAG))).fetchSemanticsNodes().size)
        onNode(hasText(Ui.allow.text()) and hasAnyAncestor(hasTestTag(CHAT_TAG))).assertDoesNotExist()
        onNode(hasText("Always", substring = true) and hasAnyAncestor(hasTestTag(PANE_TAG))).assertDoesNotExist()
        inPane(Ui.allow.text()).performClick()
        until("the answer") { d.count("POST", "/api/permits/a1") == 1 }
        assertEquals("grant", d.calls("POST", "/api/permits/a1").last().json.getString("verdict"))
    }

    private fun question(id: String) = approval(id, "s1", kind = "inquiry") {
        put("function", "AskUserQuestion")
        put("inquiries", JSONArray().put(
            JSONObject().put("inquiry", "Which format?").put("chip", "Format").put("pickMany", false)
                .put("alternatives", JSONArray().put(JSONObject().put("caption", "CSV").put("about", "As it is")).put(JSONObject().put("caption", "Parquet"))),
        ))
    }

    @Test fun aQuestionIsAnsweredInTheChatWithAMouse() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = snapshot("z2", sessions = listOf(session("s1", state = "your_turn", title = name)), approvals = listOf(question("q1")))
        d.ok("POST", "/api/permits/q1")
        history(user("u1", "Export it"))
        up()
        inPane(Ui.desk_ask_question.text()).assertIsDisplayed()
        inChat("Which format?").assertIsDisplayed()
        // On an option's own words, where a selection would start.
        inChat("Parquet").performMouseInput { click() }
        waitForIdle()
        render("chat-question")
        inChat(DesktopStrings.text(Str.send_answer)).performClick()
        until("the answer") { d.count("POST", "/api/permits/q1") == 1 }
        val body = d.calls("POST", "/api/permits/q1").last().json
        assertEquals("grant", body.getString("verdict"))
        assertEquals("Parquet", body.getJSONObject("responses").getString("Which format?"))
    }

    @Test fun aPlanIsReadAndApprovedInTheChat() = runDesktopComposeUiTest(1200, 1000) {
        d.snapshot = snapshot("z2", sessions = listOf(session("s1", state = "your_turn", title = name)), approvals = listOf(
            approval("p1", "s1", kind = "proposal") { put("function", "ExitPlanMode").put("proposal", "# The plan\n\n1. Stream it\n2. Test it") },
        ))
        d.ok("POST", "/api/permits/p1")
        history(user("u1", "Plan it"))
        up()
        inPane(Ui.desk_ask_plan.text()).assertIsDisplayed()
        inChat("Stream it").assertIsDisplayed()
        inChat(DesktopStrings.text(Str.approve_plan)).performClick()
        until("the answer") { d.count("POST", "/api/permits/p1") == 1 }
        assertEquals("grant", d.calls("POST", "/api/permits/p1").last().json.getString("verdict"))
    }

    /**
     * A question arriving while the chat follows its end is followed to its buttons, and following goes on (owner,
     * 2026-11-25: "even when an accept card is given it jumped to somewhere random instead of to the latest"; 2026-11-26:
     * every ask goes to its buttons). Its row is keyed `approval-q9`, its approval's id is `q9`: looking its row up by the
     * id found none, and the chat went to its top.
     */
    @Test fun aQuestionArrivingAtTheEndIsFollowedToItsButtonsAndFollowingGoesOn() = runDesktopComposeUiTest(1200, 800) {
        history(long(120))
        d.ok("POST", "/api/permits/q9")
        up()
        inChat("Reply number 120", substring = true).assertIsDisplayed()
        d.push(msg("permit.opened") { put("permit", question("q9")) })
        until("it arrived") { Kernel.running?.posts("s1")?.any { it is Post.Permit && it.permitId == "q9" } == true }
        waitUntil("at its buttons", 10_000) { runCatching { inChat(DesktopStrings.text(Str.send_answer)).assertIsDisplayed() }.isSuccess }
        inChat("Prompt number 1").assertDoesNotExist()
        inChat(Ui.jump_latest.text()).assertDoesNotExist()
        d.push(msg("permit.settled") { put("ref", "q9").put("chatRef", "s1").put("verdict", "grant").put("actor", "handset") })
        d.push(msg("post.added") { put("chatRef", "s1").put("post", reply("r121", "The newest words")) })
        until("it arrived") { Kernel.running?.posts("s1")?.any { it.rowId == "r121" } == true }
        waitUntil("followed", 10_000) { runCatching { inChat("The newest words").assertIsDisplayed() }.isSuccess }
        inChat(Ui.jump_latest.text()).assertDoesNotExist()
    }

    @Test fun aQuestionInWordsIsRepliedToInTheBox() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = snapshot("z2", sessions = listOf(session("s1", state = "your_turn", title = name) { put("inquiry", "Which branch?") }))
        d.ok("POST", prompt, JSONObject().put("chat", session("s1", state = "busy", title = name)))
        history()
        up()
        inPane("Which branch?").assertIsDisplayed()
        inPane(Ui.desk_reply_below.text()).assertIsDisplayed()
        type("main")
        press(Key.Enter)
        until("the reply") { d.count("POST", prompt) == 1 }
    }

    // ─── A session going ───

    @Test fun aSessionVanishingWhileReadSaysSoAndChoosesNothingElse() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = snapshot("z2", sessions = listOf(session("s1", state = "resting", title = name), session("s2", state = "resting", title = "Other")))
        history(user("u1", "Gone soon"))
        up()
        inChat("Gone soon").assertIsDisplayed()
        d.push(msg("chat.gone") { put("ref", "s1") })
        until("it gone") { Kernel.running?.chat("s1") == null }
        waitForIdle()
        inPane(Ui.desk_pane_gone.text()).assertIsDisplayed()
        onNode(hasTestTag(CHAT_TAG)).assertDoesNotExist()
        onNode(hasTestTag(BOX_TAG)).assertDoesNotExist()
    }

    @Test fun theSamePanesFactsAreAtTheStartOfTheChat() = runDesktopComposeUiTest(1200, 900) {
        history(user("u1", "Short"))
        up()
        inChat("/home/dev/invoices").assertIsDisplayed()
        inChat(Ui.desk_pane_phone_only.text()).assertIsDisplayed()
    }

    // ─── What has ended ───

    private fun ended(id: String, title: String) = session(id, state = "over", title = title)

    @Test fun anEndedSessionOnlyReadsUntilItsWrittenIn() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = snapshot("z2", sessions = listOf(session("s2", state = "resting", title = "Still here"), ended("s1", name)))
        history(user("u1", "What was said"), reply("r1", "And its answer"))
        d.ok("POST", prompt, JSONObject().put("chat", session("s1", state = "busy", title = name)))
        setContent { App(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 2 }
        waitForIdle()
        onNode(hasText(Ui.history.text())).performClick()
        waitForIdle()
        choose(name)
        until("its history") { Kernel.running?.fetchingPosts("s1") == false && d.count("GET", "/api/chats/s1/posts") > 0 }
        waitForIdle()
        inChat("What was said").assertIsDisplayed()
        inChat("And its answer").assertIsDisplayed()
        inChat(Ui.desk_pane_in_history.text()).assertIsDisplayed()
        onNode(hasTestTag(BOX_TAG) and hasText(Ui.prompt_hint_ended.text())).assertExists()
        // Reading started nothing.
        assertEquals(0, d.count("POST", "/api/chats/s1/pick-up"))
        assertEquals(0, d.count("POST", prompt))
        inPane(Ui.session_rename.text()).assertDoesNotExist()
        render("chat-history")
        type("Carry on from there")
        press(Key.Enter)
        until("it went") { d.count("POST", prompt) == 1 }
        assertEquals("Carry on from there", d.calls("POST", prompt).last().json.getString("content"))
    }

    @Test fun aSessionThatEndsWhileReadKeepsItsChatAndWhatsTyped() = runDesktopComposeUiTest(1200, 900) {
        history(user("u1", "Still reading this"))
        up()
        type("half a thought")
        inPane(Ui.desk_pane_phone_only.text()).assertExists()
        d.push(msg("chat.changed") { put("chat", ended("s1", name)) })
        until("it ended") { Kernel.running?.chat("s1")?.stage == com.prudnikweb.hypernova.data.ChatStage.Over }
        waitForIdle()
        inChat("Still reading this").assertIsDisplayed()
        onNode(hasTestTag(BOX_TAG) and hasText("half a thought")).assertExists()
        inChat(Ui.desk_pane_in_history.text()).assertExists()
    }

    // ─── Links ───

    private val browsed = java.util.concurrent.CopyOnWriteArrayList<String>()
    private inner class StandDesk : DeskActions {
        val copied = java.util.concurrent.CopyOnWriteArrayList<String>()
        override fun openFolder(folder: File) = true
        override fun copy(text: String) { copied += text }
        override fun browse(url: String): Boolean { browsed += url; return true }
    }

    private fun ComposeUiTest.clickLink(text: String) {
        val node = inChat(text, substring = true)
        val layout = node.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!
        val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        layout(results)
        val r = results.first()
        val at = r.layoutInput.text.text.indexOf("https://")
        val box = r.getBoundingBox(at + 2)
        node.performMouseInput { click(Offset(box.center.x, box.center.y)) }
        waitForIdle()
    }

    @Test fun aLinkAsksFirstAndOpensInTheBrowser() = runDesktopComposeUiTest(1200, 900) {
        val desk = StandDesk()
        history(reply("r1", "See https://example.com/doc for it."))
        up()
        val before = shell.desk
        shell.desk = desk
        try {
            clickLink("See https://example.com/doc")
            onNodeWithText(Ui.link_open_title.text()).assertIsDisplayed()
            assertTrue("nothing yet", browsed.isEmpty())
            onNodeWithText(Ui.link_open.text()).performClick()
            until("the browser") { browsed.isNotEmpty() }
            assertEquals("https://example.com/doc", browsed.single())
        } finally {
            shell.desk = before
        }
    }

    @Test fun aLinkCanBeCancelledOrCopiedInstead() = runDesktopComposeUiTest(1200, 900) {
        val desk = StandDesk()
        history(reply("r1", "See https://example.com/doc for it."))
        up()
        val before = shell.desk
        shell.desk = desk
        try {
            clickLink("See https://example.com/doc")
            onNodeWithText(Ui.cancel.text()).performClick()
            waitForIdle()
            onNodeWithText(Ui.link_open_title.text()).assertDoesNotExist()
            clickLink("See https://example.com/doc")
            onNodeWithText(Ui.link_copy.text()).performClick()
            waitForIdle()
            assertEquals("https://example.com/doc", desk.copied.single())
            assertTrue(browsed.isEmpty())
        } finally {
            shell.desk = before
        }
    }

    @Test fun aLinkToADevServerSaysThePreviewIsOnThePhone() = runDesktopComposeUiTest(1200, 900) {
        val desk = StandDesk()
        history(reply("r1", "Running at https://localhost:5173/ now."))
        up()
        val before = shell.desk
        shell.desk = desk
        try {
            clickLink("Running at")
            assertEquals(Ui.desk_preview_on_phone.text(), shell.toast)
            assertTrue("this computer's localhost is another program", browsed.isEmpty())
        } finally {
            shell.desk = before
        }
    }

    // ─── A long session ───

    private fun long(n: Int) = (1..n).map { if (it % 2 == 1) user("u$it", "Prompt number $it", ts = 1_000_000L + it) else reply("r$it", "Reply number $it\n\nWith **more** than one line.", ts = 1_000_000L + it) }

    @Test fun itOpensAtTheEndAndFollowsNewOutput() = runDesktopComposeUiTest(1200, 800) {
        history(long(120))
        up()
        inChat("Reply number 120", substring = true).assertIsDisplayed()
        d.push(msg("post.added") { put("chatRef", "s1").put("post", reply("r121", "The newest words")) })
        until("it arrived") { Kernel.running?.posts("s1")?.any { it.rowId == "r121" } == true }
        waitUntil("followed", 10_000) { runCatching { inChat("The newest words").assertIsDisplayed() }.isSuccess }
    }

    @Test fun scrollingUpStopsFollowingAndJumpGoesBack() = runDesktopComposeUiTest(1200, 800) {
        history(long(120))
        up()
        onNode(hasTestTag(CHAT_TAG)).performMouseInput { moveTo(center); scroll(-30f) }
        waitForIdle()
        inChat("Reply number 120", substring = true).assertDoesNotExist()
        d.push(msg("post.added") { put("chatRef", "s1").put("post", reply("r121", "The newest words")) })
        until("it arrived") { Kernel.running?.posts("s1")?.any { it.rowId == "r121" } == true }
        waitForIdle()
        inChat("The newest words").assertDoesNotExist()
        inChat(Ui.jump_latest.text()).assertIsDisplayed()
        inChat(Ui.jump_latest.text()).performClick()
        waitUntil("back at the end", 10_000) { runCatching { inChat("The newest words").assertIsDisplayed() }.isSuccess }
    }

    /** The first reply in view: its words and where it is. */
    private fun ComposeUiTest.firstInView(): Pair<String, androidx.compose.ui.unit.Dp> {
        val node = onAllNodes(hasText("Reply number", substring = true) and hasAnyAncestor(hasTestTag(CHAT_TAG))).onFirst()
        val words = node.fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text }
        return words to node.getUnclippedBoundsInRoot().top
    }

    /** The owner: "allow me to be able to send messages but it'll stay where I'm at". docs/DECISIONS.md, "Sending never moves the chat". */
    @Test fun sendingWhileScrolledBackLeavesTheChatWhereItIs() = runDesktopComposeUiTest(1200, 800) {
        history(long(120))
        d.ok("POST", prompt, JSONObject().put("chat", session("s1", state = "busy", title = name)))
        up()
        onNode(hasTestTag(CHAT_TAG)).performMouseInput { moveTo(center); scroll(-30f) }
        waitForIdle()
        inChat(Ui.jump_latest.text()).assertIsDisplayed()
        val (words, top) = firstInView()
        box().performTextInput("carry on")
        press(Key.Enter)
        until("the prompt") { d.count("POST", prompt) == 1 }
        until("it's in the chat") { Kernel.running?.posts("s1")?.any { it is Post.Mine && it.content == "carry on" } == true }
        waitForIdle()
        assertEquals(top, inChat(words).getUnclippedBoundsInRoot().top)
        inChat(Ui.jump_latest.text()).assertIsDisplayed()
    }

    @Test fun sendingAtTheEndKeepsFollowing() = runDesktopComposeUiTest(1200, 800) {
        history(long(120))
        d.ok("POST", prompt, JSONObject().put("chat", session("s1", state = "busy", title = name)))
        up()
        box().performTextInput("carry on")
        press(Key.Enter)
        waitUntil("followed", 10_000) { runCatching { inChat("carry on").assertIsDisplayed() }.isSuccess }
    }

    @Test fun pageUpFromTheScreensKeysMovesTheChat() = runDesktopComposeUiTest(1200, 800) {
        history(long(120))
        up()
        inChat("Reply number 120", substring = true).assertIsDisplayed()
        onRoot().performKeyInput { pressKey(Key.PageUp); pressKey(Key.PageUp); pressKey(Key.PageUp) }
        waitForIdle()
        inChat("Reply number 120", substring = true).assertDoesNotExist()
        inChat(Ui.jump_latest.text()).assertIsDisplayed()
    }

    @Test fun whileScrollingTheTimeShowsOverTheChat() = runDesktopComposeUiTest(1200, 800) {
        val at = System.currentTimeMillis() - 60_000
        history((1..80).map { if (it % 2 == 1) user("u$it", "Prompt number $it", ts = at) else reply("r$it", "Reply number $it", ts = at) })
        up()
        mainClock.autoAdvance = false
        onNode(hasTestTag(CHAT_TAG)).performMouseInput { moveTo(center); scroll(-20f) }
        mainClock.advanceTimeBy(100)
        onNode(hasText("Today ·", substring = true)).assertExists()
        mainClock.autoAdvance = true
    }

    // ─── Sizes ───

    @Test fun aNarrowWindowHasTheChatAndTheBoxWithAWayBack() = runDesktopComposeUiTest(600, 500) {
        history(user("u1", "Narrow"))
        d.ok("POST", prompt, JSONObject().put("chat", session("s1", state = "busy", title = name)))
        up()
        inChat("Narrow").assertExists()
        inPane(Ui.back.text()).assertIsDisplayed()
        box().assertIsDisplayed()
        type("From a small window")
        press(Key.Enter)
        until("sent") { d.count("POST", prompt) == 1 }
    }

    @Test fun theSmallestWindowStillHasAllowAndTheBoxUnderALongCommand() = runDesktopComposeUiTest(520, 420) {
        val long = "echo " + (1..50).joinToString(" ") { "word$it" }
        d.snapshot = snapshot("z2", sessions = listOf(session("s1", state = "your_turn", title = name)), approvals = listOf(bash("a1", long)))
        history(user("u1", "Echo"))
        up()
        inPane(Ui.allow.text()).assertIsDisplayed()
        box().assertIsDisplayed()
        render("chat-smallest")
    }

    @Test fun a4kWindowAt2xDrawsItAndAClickLands() = runDesktopComposeUiTest(3840, 2160) {
        history(user("u1", "Big"), tool("t1", "Read", "src/a.ts"), tool("t2", "Read", "src/b.ts"), tool("t3", "Read", "src/c.ts"), reply("r1", "**Done** at scale."))
        d.ok("POST", prompt, JSONObject().put("chat", session("s1", state = "busy", title = name)))
        up(scale = 2f)
        inChat("Big").assertIsDisplayed()
        inChat("Used 3 tools", substring = true).performMouseInput { click() }
        waitForIdle()
        inChat("Read(src/a.ts)").assertIsDisplayed()
        type("At 4K")
        press(Key.Enter)
        until("sent") { d.count("POST", prompt) == 1 }
        render("chat-4k")
    }

    // ─── The keys ───

    @Test fun tabGoesFromThePillsToTheBoxNotThroughEveryMessage() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = snapshot("z2", sessions = listOf(session("s1", state = "your_turn", title = name)), approvals = listOf(bash("a1", "ls")))
        history(user("u1", "One"), reply("r1", "Two"), user("u2", "Three"), reply("r2", "Four"))
        up()
        // The top bar's New session, Sessions, History, Statistics, Scheduled, Settings and Pair another, then Deny and Allow.
        repeat(9) {
            onRoot().performKeyInput { pressKey(Key.Tab) }
            waitForIdle()
        }
        inPane(Ui.allow.text()).assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        box().assertIsFocused()
    }

    @Test fun escapeInTheBoxLeavesTheBoxAndTheNextLetsGoOfTheSession() = runDesktopComposeUiTest(1200, 900) {
        history()
        up()
        type("keep me")
        press(Key.Escape)
        assertEquals("s1", shell.chosen(Kernel.activeId.orEmpty()))
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals(null, shell.chosen(Kernel.activeId.orEmpty()))
    }

    // ─── Settings ───

    @Test fun settingsSaysWhatEnterDoesAndKeepsIt() = runDesktopComposeUiTest(1200, 900) {
        history()
        up()
        onNode(hasText(Ui.desk_settings.text())).performClick()
        waitForIdle()
        onNode(hasText(Ui.st_enter_newline.text())).performScrollTo().performClick()
        waitForIdle()
        assertEquals(EnterKey.NewLine, EnterKeyPref.state().value)
        assertEquals(EnterKey.NewLine.name, DesktopRig.platform.storage.prefs("hypernova_typing").getString("enter_key", null))
    }

    // ─── Earlier ───

    @Test fun showEarlierBringsTheStartAndKeepsThePlace() = runDesktopComposeUiTest(1200, 800) {
        val all = long(600)
        d.on("GET", "/api/chats/s1/posts") { r ->
            val limit = r.query.orEmpty().substringAfter("most=").substringBefore('&').toInt()
            json(200, JSONObject().put("posts", JSONArray(all.takeLast(limit))))
        }
        up()
        until("more to load") { Kernel.running?.hasOlder("s1") == true }
        waitForIdle()
        repeat(40) {
            onNode(hasTestTag(CHAT_TAG)).performMouseInput { moveTo(center); scroll(-30f) }
            waitForIdle()
        }
        inChat(DesktopStrings.text(Str.earlier_show)).assertIsDisplayed()
        inChat("Prompt number 401", substring = true).assertExists()
        inChat(DesktopStrings.text(Str.earlier_show)).performClick()
        until("the earlier ones") { (Kernel.running?.posts("s1")?.size ?: 0) > 200 }
        waitForIdle()
        inChat("Prompt number 401", substring = true).assertExists()
    }

    /** Not a benchmark: a JVM with no GPU. It catches a pass over the whole history, which would show at this length. */
    @Test fun aLongSessionScrollsWithNoPassOverTheWholeOfIt() = runDesktopComposeUiTest(1200, 800) {
        history(long(200))
        up()
        val chat = onNode(hasTestTag(CHAT_TAG))
        val started = System.nanoTime()
        repeat(40) {
            chat.performMouseInput { moveTo(center); scroll(-3f) }
            waitForIdle()
        }
        val perStepMs = (System.nanoTime() - started) / 1_000_000 / 40
        println("chat scroll: $perStepMs ms a step, in the test scene")
        assertTrue("$perStepMs ms a step", perStepMs < 2_000)
    }

    // ─── Secrets ───

    @Test fun whatsSaidAndSentStaysOutOfTheLogs() = runDesktopComposeUiTest(1200, 900) {
        val secret = "sk-ant-api03-PLANTEDabcdefghijklmnopqrstuvwxyz0123456789"
        val root = Files.createTempDirectory("chat-log").toFile()
        val logger = DebugLogger(File(root, "logs"), DesktopRig.platform.storage.prefs("chat-test-log"), DebugHead("1.2.3", "test", "Test OS", "Test Model"))
        logger.turnOn()
        DebugLog.use(logger)
        val err = ByteArrayOutputStream()
        val before = System.err
        System.setErr(PrintStream(err, true))
        try {
            history(user("u1", "My key is $secret"), reply("r1", "I won't repeat $secret here"))
            d.ok("POST", prompt, JSONObject().put("chat", session("s1", state = "busy", title = name)))
            up()
            type("Use $secret please")
            press(Key.Enter)
            until("sent") { d.count("POST", prompt) == 1 }
            d.push(msg("post.added") { put("chatRef", "s1").put("post", reply("r2", "PLANTEDREPLY $secret")) })
            until("it arrived") { Kernel.running?.posts("s1")?.any { it.rowId == "r2" } == true }
            waitForIdle()
            logger.flush()
            val log = root.walkTopDown().filter { it.isFile }.joinToString("\n") { it.readText() }
            assertTrue("it is logging: $log", log.contains("POST /api/chats/s1/say"))
            assertFalse(log, log.contains("PLANTED"))
            assertFalse(err.toString(), err.toString().contains("PLANTED"))
        } finally {
            System.setErr(before)
            DebugLog.use(null)
        }
    }
}
