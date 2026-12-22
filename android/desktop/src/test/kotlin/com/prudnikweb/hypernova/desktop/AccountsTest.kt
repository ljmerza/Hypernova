package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.AccountsBook
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.platform
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.top
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Accounts under Claude Code and Codex in the desktop's Settings (owner, 2026-12-20), through the real screen, the real hub and a [FakeDaemon] that
 * answers as the server does (protocol/fixtures): the saved accounts with Main and Live, Save current as… under its button, a switch the server asks
 * about first (its words, with how many sessions run), Rename, Make main and Remove from the row's menu, and nothing at all for an older server.
 * The part is the shared drawing (`ui.settings.AccountsSection`), which the phone draws too.
 */
/** The server's side of the accounts' tests: its accounts per agent, which is live and main, and every call it took, answered as the real one does (protocol/fixtures). */
class AccountsServer {
    class Book(var live: String?, var liveEmail: String?, val accounts: MutableList<JSONObject> = mutableListOf(), var running: Int = 2, var available: Boolean = true, var why: String? = null) {
        fun view(agent: String): JSONObject {
            val liveId = accounts.firstOrNull { it.getString("email") == live }?.getString("id")
            val state = when {
                live == null -> "none"
                liveId != null -> "saved"
                else -> "unsaved"
            }
            return JSONObject().put("engine", agent).put("available", available).put("why", why ?: JSONObject.NULL).put("running", running)
                .put("live", JSONObject().put("state", state).put("id", liveId ?: JSONObject.NULL).put("email", liveEmail ?: JSONObject.NULL))
                .put("accounts", JSONArray(accounts.map { JSONObject(it.toString()).put("live", it.getString("email") == live) }))
        }
    }

    var claude = Book("work@example.com", "work@example.com", mutableListOf(account("a1", "Home", "home@example.com", true), account("a2", "Work", "work@example.com", false)))
    var codex = Book("codex-one@example.com", "codex-one@example.com", mutableListOf())
    var codexOn = true
    val calls = mutableListOf<Pair<String, JSONObject>>()

    private fun account(id: String, name: String, email: String, main: Boolean) =
        JSONObject().put("id", id).put("name", name).put("email", email).put("main", main).put("savedAt", 1_800_000_000_000L)

    private fun whole(did: String? = null): JSONObject {
        val engines = JSONArray().put(claude.view("claude"))
        if (codexOn) engines.put(codex.view("codex"))
        return JSONObject().put("engines", engines).also { if (did != null) it.put("did", did) }
    }

    private fun bookOf(agent: String) = if (agent == "codex") codex else claude

    fun install(d: FakeDaemon) {
        d.on("GET", "/api/accounts") { json(200, whole()) }
        for (agent in listOf("claude", "codex")) {
            d.on("POST", "/api/accounts/$agent/switch") { r ->
                calls += "switch" to r.json
                val b = bookOf(agent)
                val to = b.accounts.first { it.getString("id") == r.json.getString("account") }
                if (!r.json.optBoolean("sure")) {
                    FakeDaemon.refusal(403, "confirm_needed", "Switches Claude Code on this server from “Work” to “${to.getString("name")}”. ${b.running} Claude Code sessions are running. They change account the next time they renew their sign-in or start again; none is stopped or restarted.")
                } else {
                    b.live = to.getString("email")
                    b.liveEmail = b.live
                    json(200, whole("switched"))
                }
            }
            d.on("POST", "/api/accounts/$agent/save") { r ->
                calls += "save" to r.json
                val b = bookOf(agent)
                b.accounts += account("n${b.accounts.size + 1}", r.json.getString("name"), b.liveEmail!!, b.accounts.isEmpty())
                json(200, whole("saved"))
            }
            d.on("POST", "/api/accounts/$agent/rename") { r ->
                calls += "rename" to r.json
                bookOf(agent).accounts.first { it.getString("id") == r.json.getString("account") }.put("name", r.json.getString("name"))
                json(200, whole("renamed"))
            }
            d.on("POST", "/api/accounts/$agent/main") { r ->
                calls += "main" to r.json
                bookOf(agent).accounts.forEach { it.put("main", it.getString("id") == r.json.getString("account")) }
                json(200, whole("main"))
            }
            d.on("POST", "/api/accounts/$agent/remove") { r ->
                calls += "remove" to r.json
                bookOf(agent).accounts.removeAll { it.getString("id") == r.json.getString("account") }
                json(200, whole("removed"))
            }
        }
    }
}

@OptIn(ExperimentalTestApi::class)
class AccountsTest {
    private lateinit var d: FakeDaemon

    private val server = AccountsServer()
    private val claude get() = server.claude
    private val codex get() = server.codex
    private val calls get() = server.calls

    private fun word(s: Str) = DesktopStrings.text(s)

    @Before fun fresh() {
        DesktopRig.reset()
        shell.settings = false
        DesktopRig.allowSlowCpu()
        platform.storage.prefs("hypernova").edit().clear().apply()
        AccountsBook.forget()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = "An old one")))
        server.install(d)
    }

    @After fun tearDown() {
        DesktopRig.reset()
        shell.settings = false
        AccountsBook.forget()
        d.close()
    }

    private fun ComposeUiTest.openSettings() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.isNotEmpty() == true }
        waitForIdle()
        onNode(hasText(Ui.desk_settings.text()) and hasClickAction()).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.shows(text: String, substring: Boolean = false) =
        until("“$text” is on the screen") { onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().isNotEmpty() }

    /** An action's answer is in: until then the rows' buttons are off, and a click on one does nothing. */
    private fun ComposeUiTest.settled() {
        until("the answer is in") { onAllNodes(hasText(word(Str.acc_checking))).fetchSemanticsNodes().isEmpty() }
        waitForIdle()
    }

    private fun ComposeUiTest.button(text: String, index: Int = 0) =
        onAllNodes(hasText(text) and hasClickAction()).let { if (index == 0) it.onFirst() else it[index] }

    @Test fun theSavedAccountsAreListedWithMainAndLiveAndTheEmailEachOne() = runDesktopComposeUiTest(1200, 1000) {
        openSettings()
        shows(word(Str.acc_title_claude))
        shows("Home")
        shows("Work")
        shows("home@example.com")
        shows("work@example.com")
        shows(word(Str.acc_tag_main), substring = true)
        shows(word(Str.acc_tag_live), substring = true)
        // Codex has none saved yet, and its live sign-in isn't one of any.
        shows(word(Str.acc_title_codex))
        assertTrue(onAllNodes(hasText(word(Str.acc_none))).fetchSemanticsNodes().isEmpty())
        shows(DesktopStrings.getString(Str.acc_live_unsaved, "codex-one@example.com"))
        // The live one has no Switch of its own: Home has one, Work doesn't. Save current as… is only for a sign-in that isn't saved.
        assertEquals(1, onAllNodes(hasText(word(Str.acc_switch)) and hasClickAction()).fetchSemanticsNodes().size)
        assertEquals(1, onAllNodes(hasText(word(Str.acc_save)) and hasClickAction()).fetchSemanticsNodes().size)
        assertTrue(calls.isEmpty())
    }

    @Test fun aSwitchAsksInTheServersWordsAndChangesNothingUntilYes() = runDesktopComposeUiTest(1200, 1000) {
        openSettings()
        shows("Home")
        button(word(Str.acc_switch)).performScrollTo().performClick()
        shows("2 Claude Code sessions are running", substring = true)
        shows("none is stopped or restarted", substring = true)
        assertEquals(listOf(false), calls.map { it.second.getBoolean("sure") })
        assertEquals("work@example.com", claude.live)
        // No: nothing is sent again.
        button(word(Str.acc_cancel)).performClick()
        waitForIdle()
        assertEquals(1, calls.size)
        // Yes: the same account, with sure, and the list moves Live to Home.
        button(word(Str.acc_switch)).performScrollTo().performClick()
        shows("none is stopped or restarted", substring = true)
        onAllNodes(hasText(word(Str.acc_switch_yes)) and hasClickAction()).onFirst().performClick()
        until("the switch went") { calls.size == 3 }
        assertEquals(listOf(false, false, true), calls.map { it.second.getBoolean("sure") })
        assertEquals("a1", calls.last().second.getString("account"))
        assertEquals("home@example.com", claude.live)
        until("Live moved") { onAllNodes(hasText(word(Str.acc_switch)) and hasClickAction()).fetchSemanticsNodes().size == 1 && claude.live == "home@example.com" }
    }

    @Test fun saveCurrentAsOpensItsNameUnderTheButtonAndEscapeLeavesIt() = runDesktopComposeUiTest(1200, 1000) {
        openSettings()
        shows(word(Str.acc_save))
        button(word(Str.acc_save)).performScrollTo().performClick()
        shows(word(Str.acc_name_title), substring = true)
        // Enter nothing: nothing to keep. Escape leaves it with nothing sent.
        top().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertTrue(onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty())
        assertTrue(calls.isEmpty())
        button(word(Str.acc_save)).performScrollTo().performClick()
        until("the name box") { onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        onAllNodes(hasSetTextAction()).onFirst().performTextInput("  Lab  ")
        onAllNodes(hasText(word(Str.acc_name_ok)) and hasClickAction()).onFirst().performClick()
        until("the save went") { calls.size == 1 }
        assertEquals("save", calls.single().first)
        assertEquals("Lab", calls.single().second.getString("name").trim())
        shows("Lab")
        // Its live sign-in is saved now, so there's no Save current as… any more.
        until("no more Save") { onAllNodes(hasText(word(Str.acc_save)) and hasClickAction()).fetchSemanticsNodes().isEmpty() }
    }

    @Test fun theRowsMenuHasRenameMakeMainAndRemoveAndTheLiveOneCantBeRemoved() = runDesktopComposeUiTest(1200, 1000) {
        openSettings()
        shows("Work")
        // Work's: it's live, so Remove is dimmed; Home is main, so Make main is dimmed.
        onAllNodes(hasContentDescription(DesktopStrings.getString(Str.acc_actions_spoken, "Work"))).onFirst().performScrollTo().performClick()
        shows(word(Str.acc_rename))
        onNode(hasText(word(Str.acc_remove))).assertIsNotEnabled()
        onNode(hasText(word(Str.acc_make_main))).assertIsEnabled()
        onNode(hasText(word(Str.acc_make_main))).performClick()
        until("main went") { calls.any { it.first == "main" } }
        assertEquals("a2", calls.last().second.getString("account"))
        until("Work is main") { claude.accounts.first { it.getString("id") == "a2" }.getBoolean("main") }
        settled()
        // Rename, with the old name there to change.
        onAllNodes(hasContentDescription(DesktopStrings.getString(Str.acc_actions_spoken, "Work"))).onFirst().performScrollTo().performClick()
        shows(word(Str.acc_rename))
        onNode(hasText(word(Str.acc_rename))).performClick()
        until("the name box") { onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        onAllNodes(hasSetTextAction()).onFirst().performTextInput("Office")
        onAllNodes(hasText(word(Str.acc_rename_ok)) and hasClickAction()).onFirst().performClick()
        until("the rename went") { calls.any { it.first == "rename" } }
        assertEquals("a2", calls.last().second.getString("account"))
        assertTrue(calls.last().second.getString("name").endsWith("Office"))
        // Remove asks first, naming the account, and only on yes sends.
        settled()
        onAllNodes(hasContentDescription(DesktopStrings.getString(Str.acc_actions_spoken, "Home"))).onFirst().performScrollTo().performClick()
        shows(word(Str.acc_remove))
        onNode(hasText(word(Str.acc_remove))).performClick()
        shows(DesktopStrings.getString(Str.acc_remove_title, "Home"))
        assertTrue(calls.none { it.first == "remove" })
        onAllNodes(hasText(word(Str.acc_remove_yes)) and hasClickAction()).onFirst().performClick()
        until("the remove went") { calls.any { it.first == "remove" } }
        assertEquals("a1", calls.last().second.getString("account"))
        until("Home is gone") { onAllNodes(hasText("home@example.com")).fetchSemanticsNodes().isEmpty() }
    }

    @Test fun aServerThatCantSwapSaysWhyAndOffersNoSwitch() = runDesktopComposeUiTest(1200, 1000) {
        claude.available = false
        claude.why = "On a Mac, Claude Code keeps its sign-in in the keychain, which Hypernova doesn’t swap."
        openSettings()
        shows("keychain", substring = true)
        assertTrue(onAllNodes(hasText(word(Str.acc_switch)) and hasClickAction()).fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodes(hasText(word(Str.acc_save)) and hasClickAction()).fetchSemanticsNodes().size <= 1)
        // Its saved accounts are still listed, to rename or remove.
        shows("Home")
    }

    @Test fun anOlderServerHasNoAccountsAndTheScreenDrawsNone() = runDesktopComposeUiTest(1200, 1000) {
        d.on("GET", "/api/accounts") { FakeDaemon.refusal(404, "nothing_there", "Nothing here.") }
        openSettings()
        until("the server was asked") { d.count("GET", "/api/accounts") > 0 }
        waitForIdle()
        assertFalse(AccountsBook.of(Kernel.running!!)?.view != null)
        assertTrue(onAllNodes(hasText(word(Str.acc_title_claude))).fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodes(hasText(word(Str.acc_title_codex))).fetchSemanticsNodes().isEmpty())
    }

    @Test fun aServerWithoutCodexListsOnlyClaudeCode() = runDesktopComposeUiTest(1200, 1000) {
        server.codexOn = false
        openSettings()
        shows(word(Str.acc_title_claude))
        assertTrue(onAllNodes(hasText(word(Str.acc_title_codex))).fetchSemanticsNodes().isEmpty())
    }

    @Test fun signedOutWithNoneSavedSaysSoAndOffersNothingToSave() = runDesktopComposeUiTest(1200, 1000) {
        codex.live = null
        codex.liveEmail = null
        openSettings()
        shows(word(Str.acc_title_codex))
        shows(word(Str.acc_none))
        shows(word(Str.acc_live_none))
        // Codex has nothing live to save, and Claude Code has none unsaved: no Save current as… anywhere.
        assertTrue(onAllNodes(hasText(word(Str.acc_save)) and hasClickAction()).fetchSemanticsNodes().isEmpty())
    }
}
