package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.ReachState
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.approval
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.msg
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.refusal
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.session
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.desktop.DesktopRig.choose
import io.github.ljmerza.nebrio.desktop.DesktopRig.inPane
import io.github.ljmerza.nebrio.desktop.DesktopRig.pairedWith
import io.github.ljmerza.nebrio.desktop.DesktopRig.platform
import io.github.ljmerza.nebrio.desktop.DesktopRig.shell
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Allow and Deny through the real screen, the real hub and this platform, over real mutual TLS on loopback, against
 * [FakeDaemon]: the demo server is read-only, so answers can't go through it (it refuses them, which [DemoServerTest]
 * shows as well).
 */
@OptIn(ExperimentalTestApi::class)
class ApproveTest {
    private lateinit var d: FakeDaemon

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun tool(id: String, sessionId: String, tool: String, input: JSONObject, summary: String = "$tool: …") =
        approval(id, sessionId, summary = summary) { put("function", tool).put("toolArgs", input) }

    private fun onlySession(ask: JSONObject) {
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "your_turn", title = "Migrate the payments table")), approvals = listOf(ask))
    }

    private fun whole() = onlySession(tool("a1", "s1", "Bash", JSONObject().put("command", "npm run db:migrate")))

    private fun lastAnswer(id: String) = d.calls("POST", "/api/permits/$id").last()

    @Test fun allowSendsAllowOverMutualTls() = runDesktopComposeUiTest(900, 700) {
        whole()
        d.ok("POST", "/api/permits/a1")
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose("Migrate the payments table")
        onNodeWithText("$ npm run db:migrate").assertExists()
        onNodeWithText(Ui.let.text()).performClick()
        until("the answer") { d.count("POST", "/api/permits/a1") == 1 }
        val req = lastAnswer("a1")
        assertEquals("grant", req.json.getString("verdict"))
        assertTrue("on the listener", req.overLan)
        assertEquals("with this computer's certificate", d.issued.last().encoded.toList(), req.clientCert?.encoded?.toList())
        assertEquals("Bearer device-token-vega", req.auth)
        // And it says what's happening, not the pills: a second click can't send a second answer.
        until("the hub to have it") { Kernel.running?.approval("s1") == null }
    }

    private fun withRule() = onlySession(
        approval("a1", "s1", summary = "Bash: npm test") {
            put("function", "Bash").put("toolArgs", JSONObject().put("command", "npm test"))
            put("canRemember", true).put("alwaysRules", org.json.JSONArray(listOf("Bash(npm test *)"))).put("alwaysScope", "project")
        },
    )

    /** The phone's own sheet for Always (`AlwaysSheet`), which is the confirm: Claude Code's rule, where it goes, and what that means. */
    @Test fun alwaysOpensThePhonesRuleSheetSayingItsRuleAndWhereAndSendsThemOnlyWhenSaved() = runDesktopComposeUiTest(900, 700) {
        withRule()
        d.ok("POST", "/api/permits/a1")
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose("Migrate the payments table")
        onNodeWithText(Ui.forever.text()).performClick()
        waitForIdle()
        onNodeWithText(DesktopStrings.getString(Str.verify_forever_heading)).assertIsDisplayed()
        // The rule in a box to edit, where it goes, and the whole command.
        onNode(hasSetTextAction() and hasText("Bash(npm test *)")).assertIsDisplayed()
        onNodeWithText(Ui.always_scope_project_body.text()).assertIsDisplayed()
        // The whole command is on the card and in the sheet.
        assertEquals(2, onAllNodesWithText("$ npm test").fetchSemanticsNodes().size)
        // Cancel: nothing goes.
        onNodeWithText(Ui.abort.text()).performClick()
        waitForIdle()
        assertEquals(0, d.count("POST", "/api/permits/a1"))
        onNodeWithText(DesktopStrings.getString(Str.verify_forever_heading)).assertDoesNotExist()
        onNodeWithText(Ui.forever.text()).performClick()
        waitForIdle()
        onNodeWithText(Ui.always_save.text()).performClick()
        until("the answer") { d.count("POST", "/api/permits/a1") == 1 }
        val sent = lastAnswer("a1").json
        assertEquals("remember", sent.getString("verdict"))
        assertEquals("project", sent.getString("reach"))
        assertEquals("Bash(npm test *)", sent.getJSONArray("policies").getString(0))
    }

    @Test fun theRuleCanBeEditedAndWhereItGoesChosenInTheSheet() = runDesktopComposeUiTest(900, 700) {
        withRule()
        d.ok("POST", "/api/permits/a1")
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose("Migrate the payments table")
        onNodeWithText(Ui.forever.text()).performClick()
        waitForIdle()
        onNode(hasSetTextAction() and hasText("Bash(npm test *)")).performTextReplacement("Bash(npm *)")
        waitForIdle()
        onNodeWithText(DesktopStrings.getString(Str.always_scope_everywhere)).performClick()
        waitForIdle()
        onNodeWithText(Ui.always_scope_everywhere_body.text()).assertIsDisplayed()
        // A rule that isn't one can't be saved.
        onNode(hasSetTextAction() and hasText("Bash(npm *)")).performTextReplacement("bash npm")
        waitForIdle()
        onNodeWithText(DesktopStrings.getString(Str.always_bad_rule)).assertIsDisplayed()
        onNodeWithText(Ui.always_save.text()).assertIsNotEnabled()
        onNode(hasSetTextAction() and hasText("bash npm")).performTextReplacement("Bash(npm *)")
        waitForIdle()
        onNodeWithText(Ui.always_save.text()).performClick()
        until("the answer") { d.count("POST", "/api/permits/a1") == 1 }
        val sent = lastAnswer("a1").json
        assertEquals("remember", sent.getString("verdict"))
        assertEquals("everywhere", sent.getString("reach"))
        assertEquals(listOf("Bash(npm *)"), (0 until sent.getJSONArray("policies").length()).map { sent.getJSONArray("policies").getString(it) })
    }

    @Test fun alwaysWithNoRuleSaysWhatItMeansAndSendsPlainAlways() = runDesktopComposeUiTest(900, 700) {
        onlySession(approval("a1", "s1", summary = "Bash: npm test") { put("function", "Bash").put("toolArgs", JSONObject().put("command", "npm test")).put("canRemember", true) })
        d.ok("POST", "/api/permits/a1")
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose("Migrate the payments table")
        onNodeWithText(Ui.forever.text()).performClick()
        waitForIdle()
        onNodeWithText(Ui.forever_means.text(), substring = true).assertIsDisplayed()
        onNodeWithText(Ui.always_save.text()).performClick()
        until("the answer") { d.count("POST", "/api/permits/a1") == 1 }
        val sent = lastAnswer("a1").json
        assertEquals("remember", sent.getString("verdict"))
        assertFalse(sent.has("policies"))
    }

    @Test fun noAlwaysWhereTheServerDoesntOfferIt() = runDesktopComposeUiTest(900, 700) {
        onlySession(approval("a1", "s1", summary = "Bash: npm test") { put("function", "Bash").put("toolArgs", JSONObject().put("command", "npm test")).put("canRemember", false) })
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose("Migrate the payments table")
        onNodeWithText(Ui.let.text()).assertExists()
        onNodeWithText(Ui.forever.text()).assertDoesNotExist()
    }

    /** Was "noAlwaysWhereAllowIsntOffered": Allow is offered beside an edit now, Always still isn't. */
    @Test fun noAlwaysBesideWhatIsntWhole() = runDesktopComposeUiTest(900, 700) {
        onlySession(tool("a1", "s1", "Edit", JSONObject().put("file_path", "/p/a.kt").put("old_string", "a").put("new_string", "b"), summary = "Edit: /p/a.kt").put("canRemember", true))
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose("Migrate the payments table")
        onNodeWithText(Ui.let.text()).assertExists()
        onNodeWithText(Ui.forever.text()).assertDoesNotExist()
    }

    @Test fun denySendsDeny() = runDesktopComposeUiTest(900, 700) {
        whole()
        d.ok("POST", "/api/permits/a1")
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose("Migrate the payments table")
        onNodeWithText(Ui.refuse.text()).performClick()
        until("the answer") { d.count("POST", "/api/permits/a1") == 1 }
        assertEquals("refuse", lastAnswer("a1").json.getString("verdict"))
    }

    @Test fun whileAnAnswerGoesItSaysSo() = runDesktopComposeUiTest(900, 700) {
        whole()
        val release = java.util.concurrent.CountDownLatch(1)
        d.on("POST", "/api/permits/a1") {
            release.await()
            FakeDaemon.json(200, JSONObject())
        }
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose("Migrate the payments table")
        onNodeWithText(Ui.let.text()).performClick()
        until("the word") { runCatching { onNodeWithText(Ui.tile_letting.text()).assertExists() }.isSuccess }
        release.countDown()
        until("the hub to have it") { Kernel.running?.approval("s1") == null }
    }

    /** Was "whatCantBeReadWholeHasNoAllowAndDenyStillWorks": since 2026-12-18 every tool ask has Allow (AllowEveryAskTest); Deny works as before. */
    @Test fun anEditHasAllowAndDenyStillWorks() = runDesktopComposeUiTest(900, 700) {
        onlySession(tool("a1", "s1", "Edit", JSONObject().put("file_path", "/p/a.kt").put("old_string", "a").put("new_string", "b"), summary = "Edit: /p/a.kt"))
        d.ok("POST", "/api/permits/a1")
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose("Migrate the payments table")
        onNodeWithText(Ui.let.text()).assertExists()
        onNodeWithText(Ui.refuse.text()).performClick()
        until("the answer") { d.count("POST", "/api/permits/a1") == 1 }
        assertEquals("refuse", lastAnswer("a1").json.getString("verdict"))
    }

    /** Was "aMaskedCommandHasNoAllowAndShowsNoSecret": it has Allow now, and still shows no secret. */
    @Test fun aMaskedCommandHasAllowAndShowsNoSecret() = runDesktopComposeUiTest(900, 700) {
        val secret = "sk-ant-api03-abcdefghijklmnopqrstuvwxyz0123456789"
        onlySession(tool("a1", "s1", "Bash", JSONObject().put("command", "curl -H 'Authorization: Bearer $secret' https://x")))
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose("Migrate the payments table")
        onNodeWithText(Ui.let.text()).assertExists()
        onNodeWithText(secret, substring = true).assertDoesNotExist()
        // In the row and in the pane.
        assertEquals(2, onAllNodesWithText("•••", substring = true).fetchSemanticsNodes().size)
    }

    @Test fun aQuestionAndAPlanSayToAnswerInTheChatWithNoAllowOrDeny() = runDesktopComposeUiTest(900, 700) {
        d.snapshot = snapshot(
            "vega",
            sessions = listOf(session("s1", state = "your_turn", title = "Asks"), session("s2", state = "your_turn", title = "Plans")),
            approvals = listOf(
                approval("q1", "s1", kind = "inquiry") { put("function", "AskUserQuestion") },
                approval("p1", "s2", kind = "proposal") { put("function", "ExitPlanMode") },
            ),
        )
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        onNodeWithText(Ui.desk_ask_question.text()).assertExists()
        onNodeWithText(Ui.desk_ask_plan.text()).assertExists()
        for ((name, words) in listOf("Asks" to Ui.desk_ask_question, "Plans" to Ui.desk_ask_plan)) {
            choose(name)
            inPane(words.text()).assertExists()
            onNodeWithText(Ui.let.text()).assertDoesNotExist()
            onNodeWithText(Ui.refuse.text()).assertDoesNotExist()
        }
    }

    @Test fun aRefusalSaysSoOnScreenAndThePillsComeBack() = runDesktopComposeUiTest(900, 700) {
        whole()
        d.on("POST", "/api/permits/a1") { refusal(500, "boom", "The hook is gone") }
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose("Migrate the payments table")
        onNodeWithText(Ui.let.text()).performClick()
        until("the refusal") { shell.toast != null }
        waitForIdle()
        onNodeWithText("The hook is gone").assertExists()
        onNodeWithText(Ui.desk_answer_failed.text()).assertExists()
        onNodeWithText(Ui.let.text()).assertExists()
        assertNotNull("still waiting", Kernel.running?.approval("s1"))
    }

    @Test fun someoneElseAnsweringFirstSaysSo() = runDesktopComposeUiTest(900, 700) {
        whole()
        d.on("POST", "/api/permits/a1") { refusal(409, "already_resolved", "Already resolved") }
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose("Migrate the payments table")
        onNodeWithText(Ui.let.text()).performClick()
        until("the word") { shell.toast != null }
        waitForIdle()
        onNodeWithText(platform.strings.text(Str.fault_already_replied)).assertExists()
        assertTrue(Kernel.running?.approval("s1") == null)
    }

    @Test fun aLostLinkSaysSoOnTheCardAndTheChip() = runDesktopComposeUiTest(900, 700) {
        whole()
        d.ok("POST", "/api/permits/a1")
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose("Migrate the payments table")
        d.down = true
        d.closeSocket()
        onNodeWithText(Ui.let.text()).performClick()
        until("it not to get through", timeoutMs = 30_000) { runCatching { onNodeWithText(Ui.desk_answer_failed.text()).assertExists() }.isSuccess }
        assertNotNull("still waiting on this end", Kernel.running?.approval("s1"))
        onNodeWithText(Ui.let.text()).assertExists()
        // And the link says it's lost, then why.
        until("the chip", timeoutMs = 60_000) { Kernel.running?.reach?.condition == ReachState.Cut || Kernel.running?.reach?.condition == ReachState.Reopening }
        waitForIdle()
        val word = if (Kernel.running?.reach?.condition == ReachState.Cut) Ui.desk_link_offline else Ui.desk_link_reconnecting
        onNodeWithText(word.text().uppercase()).assertExists()
    }

    @Test fun offlineIsOnScreenHoweverFarTheListWasScrolledAndCanBeRetried() = runDesktopComposeUiTest(900, 500) {
        d.snapshot = snapshot("vega", sessions = (1..30).map { session("s$it", state = "busy", title = "Session number $it") })
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.size == 30 }
        waitForIdle()
        onNode(hasScrollToIndexAction()).performScrollToIndex(25)
        waitForIdle()
        d.down = true
        d.closeSocket()
        until("offline", timeoutMs = 90_000) { Kernel.running?.reach?.condition == ReachState.Cut }
        waitForIdle()
        onNodeWithText(Ui.unable_contact.format("vega")).assertIsDisplayed()
        onNodeWithText(Ui.desk_link_offline.text().uppercase()).assertIsDisplayed()
        onNodeWithText(Ui.desk_stale.text()).assertIsDisplayed()
        // Back up, and Retry now finds it.
        d.down = false
        onNodeWithText(Ui.redo_now.text()).performClick()
        until("linked again", timeoutMs = 30_000) { Kernel.running?.reach?.condition == ReachState.Open }
        waitForIdle()
        onNodeWithText(Ui.unable_contact.format("vega")).assertDoesNotExist()
    }

    @Test fun anAnswerComingBackFromElsewhereTakesTheCardsAskAway() = runDesktopComposeUiTest(900, 700) {
        whole()
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose("Migrate the payments table")
        onNodeWithText(Ui.let.text()).assertExists()
        d.push(msg("permit.settled") { put("ref", "a1").put("chatRef", "s1").put("verdict", "grant").put("actor", "handset") })
        until("the ask gone") { Kernel.running?.approval("s1") == null }
        waitForIdle()
        onNodeWithText(Ui.let.text()).assertDoesNotExist()
    }

    @Test fun theKeyboardReachesThePillsAndPressesThem() = runDesktopComposeUiTest(900, 700) {
        whole()
        d.ok("POST", "/api/permits/a1")
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose("Migrate the payments table")
        // Tab goes through what can take the focus, in order: New session, Sessions, History, Statistics, Settings, Pair another, then Deny, then Allow.
        onRoot().performKeyInput { pressKey(Key.Tab) }
        onNodeWithText(Ui.fresh_chat.text()).assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.Tab) }
        onNodeWithText(Ui.chats.text()).assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.Tab) }
        onNodeWithText(Ui.past.text()).assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.Tab) }
        onNodeWithText(Ui.tally_heading.text()).assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.Tab) }
        onNodeWithText(Ui.scheduled_title.text()).assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.Tab) }
        onNodeWithText(Ui.desk_settings.text()).assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.Tab) }
        onNodeWithText(Ui.desk_pair_another.text()).assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.Tab) }
        onNodeWithText(Ui.refuse.text()).assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.Tab) }
        onNodeWithText(Ui.let.text()).assertIsFocused()
        onNodeWithText(Ui.let.text()).requestFocus()
        onNodeWithText(Ui.let.text()).performKeyInput { pressKey(Key.Enter) }
        until("the answer") { d.count("POST", "/api/permits/a1") == 1 }
        assertEquals("grant", lastAnswer("a1").json.getString("verdict"))
    }

    @Test fun aServerThatForgetsThisComputerSaysSoAndPairAgainGoesBackToTheField() = runDesktopComposeUiTest(900, 700) {
        whole()
        d.on("POST", "/api/permits/a1") { refusal(401, "not_signed", "Not paired.") }
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose("Migrate the payments table")
        onNodeWithText(Ui.let.text()).performClick()
        until("unpaired") { Kernel.running?.reach?.condition == ReachState.Unenrolled }
        waitForIdle()
        onNodeWithText(Ui.desk_unpaired_title.format("vega")).assertExists()
        onNodeWithText(Ui.desk_link_unpaired.text().uppercase()).assertExists()
        onNodeWithText(Ui.desk_pair_again.text()).performClick()
        until("forgotten") { Kernel.servers.isEmpty() }
        waitForIdle()
        onNodeWithText(Ui.welcome_heading.text()).assertExists()
    }
}
