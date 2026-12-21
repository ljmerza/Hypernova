package com.prudnikweb.hypernova.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AccountsBook
import com.prudnikweb.hypernova.data.AgentSettingRefused
import com.prudnikweb.hypernova.data.AgentSettingsTooOld
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.settings.AccountsSections
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A hub whose server keeps saved accounts as the real one does (protocol/fixtures): every call is written down. */
internal class AccountsHub(val server: String = "vega", private val base: DemoStation = DemoStation()) : Station by base {
    val calls = mutableListOf<Pair<String, JSONObject>>()
    var older = false
    var claudeLive: String? = "work@example.com"
    var running = 2
    val claudeAccounts = mutableListOf(account("a1", "Home", "home@example.com", true), account("a2", "Work", "work@example.com", false))
    var codexLive: String? = "codex-one@example.com"
    override val computer get() = base.computer.copy(name = server)

    private fun account(id: String, name: String, email: String, main: Boolean) =
        JSONObject().put("id", id).put("name", name).put("email", email).put("main", main).put("savedAt", 1_800_000_000_000L)

    private fun agent(name: String, live: String?, accounts: List<JSONObject>): JSONObject {
        val id = accounts.firstOrNull { it.getString("email") == live }?.getString("id")
        val state = if (live == null) "none" else if (id != null) "saved" else "unsaved"
        return JSONObject().put("engine", name).put("available", true).put("why", JSONObject.NULL).put("running", running)
            .put("live", JSONObject().put("state", state).put("id", id ?: JSONObject.NULL).put("email", live ?: JSONObject.NULL))
            .put("accounts", JSONArray(accounts.map { JSONObject(it.toString()).put("live", it.getString("email") == live) }))
    }

    private fun whole() = JSONObject().put("engines", JSONArray().put(agent("claude", claudeLive, claudeAccounts)).put(agent("codex", codexLive, emptyList())))

    override suspend fun agentExt(method: String, path: String, body: JSONObject?, slow: Boolean): Result<JSONObject> {
        if (path.startsWith("/api/isolated/")) return Result.failure(AgentSettingsTooOld("Update this server."))
        if (older) return Result.failure(AgentSettingsTooOld("Update this server."))
        if (path == "/api/accounts") return Result.success(whole())
        val action = path.substringAfterLast('/')
        val b = body ?: JSONObject()
        calls += action to b
        val to = claudeAccounts.firstOrNull { it.getString("id") == b.optString("account") }
        return when (action) {
            "switch" ->
                if (!b.optBoolean("sure")) Result.failure(AgentSettingRefused("confirm_needed", "Switches Claude Code on this server from “Work” to “${to!!.getString("name")}”. $running Claude Code sessions are running. They change account the next time they renew their sign-in or start again; none is stopped or restarted."))
                else { claudeLive = to!!.getString("email"); Result.success(whole()) }
            "rename" -> { to!!.put("name", b.getString("name")); Result.success(whole()) }
            "main" -> { claudeAccounts.forEach { it.put("main", it === to) }; Result.success(whole()) }
            "remove" -> if (to!!.getString("email") == claudeLive) Result.failure(AgentSettingRefused("live_account", "“Work” is the sign-in that is live now. Switch to another account first.")) else { claudeAccounts.remove(to); Result.success(whole()) }
            else -> Result.failure(UnsupportedOperationException())
        }
    }
}

/**
 * Saved accounts under Claude Code's section on the phone (sharedui ui/settings/AccountsSection.kt), at the owner's width (about 378dp) and small
 * text size (0.85): the accounts with Main and Live, a switch the server asks about first, and the row's menu as a sheet (the desktop's is a box).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h1400dp")
class AccountsSectionTest {
    @get:org.junit.Rule val rule = androidx.compose.ui.test.junit4.v2.createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() {
        AccountsBook.forget()
        AccountsBook.keyOf = { (it as? AccountsHub)?.server ?: it.computer.name }
    }

    @After fun tearDown() = AccountsBook.forget()

    private fun open(hub: Station) {
        rule.setContent {
            Harness(spy) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, 0.85f)) {
                    KitScreen {
                        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 16.dp)) {
                            AccountsSections(hub)
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun seen(text: String) = rule.onNodeWithText(text, substring = true).assertExists()
    private fun gone(text: String) = rule.onNodeWithText(text, substring = true).assertDoesNotExist()

    @Test fun theAccountsAreListedWithMainLiveAndEmailAndCodexsLiveSignInIsOfferedForSaving() {
        open(AccountsHub())
        seen(str(R.string.acc_title_claude))
        seen("Home")
        seen("home@example.com")
        seen("work@example.com")
        seen(str(R.string.acc_tag_main))
        seen(str(R.string.acc_tag_live))
        seen(str(R.string.acc_title_codex))
        gone(str(R.string.acc_none))
        seen(str(R.string.acc_live_unsaved, "codex-one@example.com"))
        assertEquals(1, rule.onAllNodes(hasText(str(R.string.acc_switch)) and hasClickAction()).fetchSemanticsNodes().size)
        assertEquals(1, rule.onAllNodes(hasText(str(R.string.acc_save)) and hasClickAction()).fetchSemanticsNodes().size)
        rule.snap("accounts_section")
    }

    @Test fun aSwitchAsksInTheServersWordsAndOnlyYesSwitches() {
        val hub = AccountsHub()
        open(hub)
        rule.onAllNodes(hasText(str(R.string.acc_switch)) and hasClickAction()).onFirst().performScrollTo().performClick()
        rule.waitForIdle()
        seen("2 Claude Code sessions are running")
        seen("none is stopped or restarted")
        assertEquals(listOf("switch"), hub.calls.map { it.first })
        rule.snap("accounts_switch_ask")
        rule.onNodeWithText(str(R.string.acc_cancel)).performClick()
        rule.waitForIdle()
        assertEquals(1, hub.calls.size)
        rule.onAllNodes(hasText(str(R.string.acc_switch)) and hasClickAction()).onFirst().performScrollTo().performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasText(str(R.string.acc_switch_yes)) and hasClickAction()).onFirst().performClick()
        rule.waitForIdle()
        assertEquals(listOf(false, false, true), hub.calls.map { it.second.getBoolean("sure") })
        assertEquals("home@example.com", hub.claudeLive)
    }

    @Test fun moreOpensASheetWithTheRowsActionsAndTheLiveOneCantBeRemoved() {
        val hub = AccountsHub()
        open(hub)
        rule.onAllNodes(hasContentDescription(str(R.string.acc_actions_spoken, "Work"))).onFirst().performScrollTo().performClick()
        rule.waitForIdle()
        seen(str(R.string.acc_rename))
        seen(str(R.string.acc_make_main))
        seen(str(R.string.acc_remove))
        rule.snap("accounts_row_sheet")
        rule.onNodeWithText(str(R.string.acc_make_main)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("main"), hub.calls.map { it.first })
        assertEquals("a2", hub.calls.single().second.getString("account"))
    }

    @Test fun anOlderServerDrawsNothingOfAccounts() {
        open(AccountsHub().apply { older = true })
        gone(str(R.string.acc_title_claude))
        gone(str(R.string.acc_title_codex))
        gone(str(R.string.acc_save))
    }
}
