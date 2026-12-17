package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * "Allow … for this session" on the desktop's own ask (the card in the session pane), through the real screen, the real
 * hub and real mutual TLS against [FakeDaemon]: where the phone's card offers it (`canForChat`, ApprovalCard.kt), with its
 * words, sending what it sends, and the row saying what the phone's row says. docs/PLATFORMS.md, "A session".
 */
@OptIn(ExperimentalTestApi::class)
class AllowForSessionTest {
    private lateinit var d: FakeDaemon
    private val name = "Stream invoice exports"

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("atlas", lan = true)
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun word(key: Str, vararg args: Any) = DesktopStrings.getString(key, *args)

    /** The phone's button for [tool], by its own words: "Allow page fetches for this session". */
    private fun button(tool: String) = word(Str.let_chat, word(sessionWord(tool)))

    private fun sessionWord(tool: String) = when (tool) {
        "WebFetch" -> Str.chat_action_fetch
        "WebSearch" -> Str.chat_action_find
        else -> Str.chat_action_look
    }

    private fun ask(tool: String, args: JSONObject, forChat: Boolean, more: JSONObject.() -> Unit = {}) = approval("a1", "s1", summary = "$tool: …") {
        put("function", tool).put("toolArgs", args).put("canForChat", forChat).put("canRemember", false)
        more()
    }

    private fun only(ask: JSONObject) {
        d.snapshot = snapshot("atlas", sessions = listOf(session("s1", state = "your_turn", title = name) { put("workspaceName", "invoices") }), approvals = listOf(ask))
    }

    private fun fetch(forChat: Boolean = true) = ask("WebFetch", JSONObject().put("url", "https://docs.example.org/guide"), forChat)

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose(name)
        waitForIdle()
    }

    private fun lastAnswer() = d.calls("POST", "/api/permits/a1").last()

    // 1. Where the phone's card offers it, the pane's does, in the phone's words, and sends what the phone's sends.

    @Test fun aWebPageAskOffersItInThePhonesWordsAndSendsWhatThePhoneSends() = runDesktopComposeUiTest(1200, 800) {
        only(fetch())
        d.ok("POST", "/api/permits/a1")
        up()
        assertEquals("Allow page fetches for this session", button("WebFetch"))
        onNodeWithText(button("WebFetch")).performClick()
        until("the answer") { d.count("POST", "/api/permits/a1") == 1 }
        assertEquals("chat", lastAnswer().json.getString("verdict"))
        until("the hub to have it") { Kernel.running?.approval("s1") == null }
    }

    @Test fun aSearchAndAFileReadHaveTheirOwnWords() {
        for ((tool, args) in listOf("WebSearch" to JSONObject().put("query", "compose desktop focus"), "Read" to JSONObject().put("file_path", "/home/dev/invoices/README.md"))) {
            DesktopRig.reset()
            runDesktopComposeUiTest(1200, 800) {
                only(ask(tool, args, forChat = true))
                up()
                onNodeWithText(button(tool)).assertExists()
            }
        }
        assertEquals("Allow online searches for this session", button("WebSearch"))
        assertEquals("Allow file views for this session", button("Read"))
    }

    // 2. Where it can't, nothing changes.

    @Test fun noButtonWhereTheServerDoesntOfferItForThisAsk() = runDesktopComposeUiTest(1200, 800) {
        only(fetch(forChat = false))
        up()
        onNodeWithText(Ui.let.text()).assertExists()
        onNodeWithText(button("WebFetch")).assertDoesNotExist()
    }

    @Test fun noButtonBesideACommandThatCantBeReadWholeThoughTheServerOffersIt() = runDesktopComposeUiTest(1200, 800) {
        // Allow isn't offered beside it, so the broader allow isn't either; Deny stays.
        only(ask("WebFetch", JSONObject().put("url", "https://docs.example.org/" + "a".repeat(600)), forChat = true))
        up()
        onNodeWithText(Ui.desk_not_whole.text()).assertExists()
        onNodeWithText(Ui.let.text()).assertDoesNotExist()
        onNodeWithText(button("WebFetch")).assertDoesNotExist()
        onNodeWithText(Ui.refuse.text()).assertExists()
    }

    @Test fun noButtonOnAQuestionOrAPlan() = runDesktopComposeUiTest(1200, 800) {
        only(approval("a1", "s1", kind = "inquiry") { put("function", "AskUserQuestion").put("canForChat", true) })
        up()
        inPane(Ui.desk_ask_question.text()).assertExists()
        onNodeWithText(button("AskUserQuestion")).assertDoesNotExist()
    }

    // 3. Once answered, it says what the phone's row says. The phone's chat doesn't keep a tool's granted ask (ChatList.kt, leavesTheChat), so
    // the words are the card's own from the tap until the hub drops the ask, in place of "Allowing…".

    @Test fun onceAnsweredItSaysWhatThePhonesRowSaysInPlaceOfAllowing() = runDesktopComposeUiTest(1200, 800) {
        only(fetch())
        val release = java.util.concurrent.CountDownLatch(1)
        d.on("POST", "/api/permits/a1") {
            release.await()
            FakeDaemon.json(200, JSONObject())
        }
        up()
        onNodeWithText(button("WebFetch")).performClick()
        val said = word(Str.chat_permitted, word(Str.chat_action_fetch))
        assertEquals("This session now allows all page fetches", said)
        until("the words") { runCatching { onNodeWithText(said).assertExists() }.isSuccess }
        // Not "Allowing…", and no buttons to press a second time.
        onNodeWithText(Ui.tile_letting.text()).assertDoesNotExist()
        onNodeWithText(button("WebFetch")).assertDoesNotExist()
        release.countDown()
        until("the hub to have it") { Kernel.running?.approval("s1") == null }
    }

    @Test fun anAnswerThatDidntGetThroughBringsTheButtonsBackWithoutTheWords() = runDesktopComposeUiTest(1200, 800) {
        only(fetch())
        d.on("POST", "/api/permits/a1") { FakeDaemon.refusal(500, "boom", "The hook is gone") }
        up()
        onNodeWithText(button("WebFetch")).performClick()
        until("the refusal") { shell.toast != null }
        waitForIdle()
        onNodeWithText(Ui.desk_answer_failed.text()).assertExists()
        onNodeWithText(button("WebFetch")).assertExists()
        onNodeWithText(word(Str.chat_permitted, word(Str.chat_action_fetch))).assertDoesNotExist()
    }

    // 4. The keys reach it as they reach Allow, and nothing is answered by a key nobody aimed at it.

    private fun ComposeUiTest.tabTo(text: String) {
        repeat(20) {
            val at = runCatching { onNodeWithText(text).assertIsFocused() }.isSuccess
            if (at) return
            onRoot().performKeyInput { pressKey(Key.Tab) }
        }
        onNodeWithText(text).assertIsFocused()
    }

    @Test fun tabReachesItAfterAllowAndEnterSendsItAlone() = runDesktopComposeUiTest(1200, 800) {
        only(fetch())
        d.ok("POST", "/api/permits/a1")
        up()
        tabTo(Ui.refuse.text())
        onRoot().performKeyInput { pressKey(Key.Tab) }
        onNodeWithText(Ui.let.text()).assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.Tab) }
        onNodeWithText(button("WebFetch")).assertIsFocused()
        onNodeWithText(button("WebFetch")).performKeyInput { pressKey(Key.Enter) }
        until("the answer") { d.count("POST", "/api/permits/a1") == 1 }
        assertEquals("chat", lastAnswer().json.getString("verdict"))
    }

    @Test fun enterOnAllowSendsOnlyAllowAndEnterNowhereSendsNothing() = runDesktopComposeUiTest(1200, 800) {
        only(fetch())
        d.ok("POST", "/api/permits/a1")
        up()
        // A key at the window with nothing aimed at the buttons answers nothing.
        onRoot().performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(0, d.count("POST", "/api/permits/a1"))
        onNodeWithText(Ui.let.text()).requestFocus()
        onNodeWithText(Ui.let.text()).performKeyInput { pressKey(Key.Enter) }
        until("the answer") { d.count("POST", "/api/permits/a1") == 1 }
        assertEquals("grant", lastAnswer().json.getString("verdict"))
    }

    @Test fun twoPressesSendOneAnswer() = runDesktopComposeUiTest(1200, 800) {
        only(fetch())
        d.ok("POST", "/api/permits/a1")
        up()
        onNodeWithText(button("WebFetch")).performClick()
        until("the answer") { d.count("POST", "/api/permits/a1") >= 1 }
        waitForIdle()
        assertEquals(1, d.count("POST", "/api/permits/a1"))
    }

    // Pictures, in build/renders: a wide window, an ordinary one and a narrow one.

    @Test fun pictures() {
        for ((w, h, label) in listOf(Triple(1600, 900, "wide"), Triple(1200, 800, "ordinary"), Triple(600, 700, "narrow"))) {
            for ((variant, ask) in listOf(
                "fetch" to fetch(),
                "always" to ask("WebSearch", JSONObject().put("query", "compose desktop focus"), true) { put("canRemember", true).put("alwaysRules", JSONArray(listOf("WebSearch"))).put("alwaysScope", "project") },
            )) {
                DesktopRig.reset()
                runDesktopComposeUiTest(w, h) {
                    only(ask)
                    up()
                    val file = render("allow-session-$variant-$label")
                    assertTrue("$file", file.exists() && file.length() > 0)
                }
            }
        }
    }
}
