package com.prudnikweb.hypernova.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AgentSettingRefused
import com.prudnikweb.hypernova.data.AgentSettingsTooOld
import com.prudnikweb.hypernova.ui.session.SessionSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val GET = "GET /api/chats/${Samples.ZETA}/tool-servers/connected"
private const val POST = "POST /api/chats/${Samples.ZETA}/tool-servers/connected"
private const val TOOLS = "GET /api/chats/${Samples.ZETA}/tool-servers/connected/tool-list"

private fun row(name: String, status: String, actions: String, more: String = "") =
    """{"handle":"$name","standing":"$status","comesFrom":"local","toolCount":${if (status == "linked") 2 else "null"},"actions":[$actions],"signIn":false$more}"""
private val CONNECTED = row("many", "linked", "\"reconnect\",\"switch_off\"", ""","connectVia":"stdio","launcher":"uvx"""")
private val BROKEN = row("broken", "broke", "\"reconnect\",\"switch_off\"")
private fun reply(kind: String, vararg rows: String, live: Boolean = true, agent: String = "claude", more: String = "") =
    """{"engine":"$agent","category":"$kind","fromRunning":$live,"directory":"f1","connections":[${rows.joinToString(",")}]$more}"""
private fun acted(action: String, name: String, outcome: String, said: String?, after: String) =
    """{"success":true,"intent":"$action","handle":"$name","ending":"$outcome",${if (said != null) "\"spokenText\":\"$said\"," else ""}"connector":null,"response":$after}"""

/** The session sheet's MCP tab (ui/session/McpTab.kt): that it says what the server read back, each kind's words, and nothing that didn't happen. */
@RunWith(RobolectricTestRunner::class)
class McpTabTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val hub = ExtHub()
    private val session = Samples.sessions().first { it.ref == Samples.ZETA }

    @Before fun setUp() = resetPrefs()

    private fun open(textScale: Float? = null) {
        rule.setContent {
            Harness(spy) {
                if (textScale == null) SessionSheet(hub, session, usage = null, onModel = {}, onSwitchAgent = {}, onRetried = {}, onDismiss = {})
                else CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, textScale)) {
                    SessionSheet(hub, session, usage = null, onModel = {}, onSwitchAgent = {}, onRetried = {}, onDismiss = {})
                }
            }
        }
        rule.waitForIdle()
        rule.onNode(hasText(str(R.string.session_sheet_tab_mcp)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performClick()
        rule.waitForIdle()
    }
    private fun seen(text: String) = rule.onNodeWithText(text, substring = true, useUnmergedTree = true).performScrollTo().assertExists()
    /** A word that's also inside longer words on the tab. */
    private fun word(text: String) = rule.onNodeWithText(text, useUnmergedTree = true).performScrollTo().assertExists()
    private fun gone(text: String) = rule.onNodeWithText(text, substring = true, useUnmergedTree = true).assertDoesNotExist()
    private fun tap(text: String) {
        rule.onNodeWithText(text, useUnmergedTree = true).performScrollTo().performClick()
        rule.waitForIdle()
    }
    private fun asked(prefix: String) = hub.calls.filter { "${it.first} ${it.second}".startsWith(prefix) }
    /** What was asked of the session: the list, the action, the tools. */
    private val posts get() = asked(POST).map { it.third!!.getString("intent") to it.third!!.getString("handle") }

    @Config(qualifiers = "+h1800dp")
    @Test fun aTerminalSessionShowsEachServerWithItsStatusAndAsksOnce() {
        hub.on(GET, reply("tty", CONNECTED, BROKEN, row("off", "disabled", "\"switch_on\""), row("auth", "needs-auth", "\"reconnect\",\"switch_off\"", ""","signIn":true""").replace(""""signIn":false,"signIn":true""", """"signIn":true""")))
        open()
        seen(str(R.string.smt_note_terminal))
        word("many"); word(str(R.string.mcp_s_connected)); seen("uvx"); word(str(R.string.smt_tools_count, 2))
        word("broken"); word(str(R.string.mcp_s_failed))
        word("off"); word(str(R.string.mcp_s_disabled)); word(str(R.string.mcp_enable))
        word("auth"); word(str(R.string.mcp_s_needs_auth)); word(str(R.string.mcp_sign_in))
        seen(str(R.string.open_terminal)); seen(str(R.string.smt_settings))
        assertEquals("the tab opens /mcp there once", 1, asked(GET).size)
        assertEquals("opening it changes nothing", 0, asked(POST).size)
        seen(str(R.string.smt_note_terminal))
        rule.snap("mcp_tab_terminal")
    }

    @Test fun reconnectSaysWhatWasReadBack() {
        hub.on(GET, reply("tty", CONNECTED))
        hub.on(POST, acted("reconnect", "many", "finished", "Successfully reconnected to many", reply("tty", CONNECTED)))
        open()
        gone(str(R.string.smt_did_reconnect))
        tap(str(R.string.mcp_reconnect))
        assertEquals(listOf("reconnect" to "many"), posts)
        seen(str(R.string.smt_did_reconnect))
    }

    @Test fun aFailedReconnectSaysSoWithClaudeCodesWordsAndKeepsTheRowsItReadBack() {
        hub.on(GET, reply("tty", CONNECTED))
        hub.on(POST, acted("reconnect", "many", "broke", "Failed to reconnect to many: CONNECTION_CLOSED", reply("tty", row("many", "broke", "\"reconnect\",\"switch_off\""))))
        open()
        tap(str(R.string.mcp_reconnect))
        seen(str(R.string.smt_failed_reconnect)); seen("CONNECTION_CLOSED")
        word(str(R.string.mcp_s_failed))
        gone(str(R.string.smt_did_reconnect))
    }

    @Test fun disableAndEnableFollowTheStateReadBack() {
        hub.on(GET, reply("tty", CONNECTED))
        hub.handler = { m, _, body ->
            if (m != "POST") null
            else if (body!!.getString("intent") == "switch_off") Result.success(org.json.JSONObject(acted("switch_off", "many", "finished", null, reply("tty", row("many", "disabled", "\"switch_on\"")))))
            else Result.success(org.json.JSONObject(acted("switch_on", "many", "finished", null, reply("tty", CONNECTED))))
        }
        open()
        tap(str(R.string.mcp_disable))
        seen(str(R.string.smt_did_disable))
        word(str(R.string.mcp_s_disabled))
        gone(str(R.string.mcp_reconnect))
        tap(str(R.string.mcp_enable))
        seen(str(R.string.smt_did_enable))
        assertEquals(listOf("switch_off" to "many", "switch_on" to "many"), posts)
    }

    @Test fun whatIsntKnownToHaveHappenedIsntSaidToHave() {
        hub.on(GET, reply("tty", CONNECTED))
        hub.on(POST, acted("reconnect", "many", "unconfirmed", null, reply("tty", CONNECTED)))
        open()
        tap(str(R.string.mcp_reconnect))
        seen(str(R.string.smt_unconfirmed))
        gone(str(R.string.smt_did_reconnect))
    }

    @Test fun claudeCodesOwnWordsForAnotherSessionsOffAreSaid() {
        val words = "many is still available in this session, but another session disabled it"
        hub.on(GET, reply("tty", row("many", "disabled", "\"switch_on\"")))
        hub.on(POST, acted("switch_on", "many", "no_change", words, reply("tty", CONNECTED)))
        open()
        tap(str(R.string.mcp_enable))
        seen(words)
        gone(str(R.string.smt_did_enable))
    }

    @Test fun offForNewSessionsIsSaidAndKeepOnOnlySaysThat() {
        val off = row("many", "linked", "\"switch_on\",\"switch_off\"", ""","offForNew":true""")
        hub.on(GET, reply("tty", off))
        hub.on(POST, acted("switch_on", "many", "new_chats", null, reply("tty", CONNECTED)))
        open()
        seen(str(R.string.smt_off_for_new))
        tap(str(R.string.smt_keep_on))
        seen(str(R.string.smt_new_sessions))
    }

    @Test fun aRefusalIsTheServersWords() {
        val words = "Claude is showing something in the terminal (a question or a menu). Open the terminal to answer it, then try again."
        hub.on(GET, reply("tty", CONNECTED))
        hub.fails(POST, AgentSettingRefused("dialog_open", words))
        open()
        tap(str(R.string.mcp_reconnect))
        seen(words)
        // The button itself, whole: the server's words may say the same thing inside a sentence.
        rule.onNodeWithText(str(R.string.open_terminal), useUnmergedTree = true).performScrollTo().assertExists()
    }

    @Test fun aTerminalThatCantBeReadSaysWhyWithNoRowsAndTheTerminalLink() {
        val words = "There’s unsent text in this session’s terminal on the server. Send or clear it there first."
        hub.on(GET, reply("tty", more = ""","missedNote":{"cause":"unsent_text","phrase":"$words"}"""))
        open()
        seen(words)
        gone(str(R.string.smt_empty))
        tap(str(R.string.open_terminal))
        assertEquals("terminal:${Samples.ZETA}", spy.opened.last())
    }

    @Test fun aJobIsTheSameAsATerminal() {
        hub.on(GET, reply("backgrounded", CONNECTED))
        open()
        seen(str(R.string.smt_note_terminal))
        seen(str(R.string.mcp_reconnect))
        seen(str(R.string.open_terminal))
    }

    @Test fun inATurnItsThatTurnsConnections() {
        hub.on(GET, reply("round", CONNECTED))
        open()
        seen(str(R.string.smt_note_turn))
        seen(str(R.string.mcp_reconnect))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun atRestItSaysNothingIsConnectedOffersNoReconnectAndCountsFromItsNextTurn() {
        val still = row("many", "linked", "\"switch_off\"")
        hub.on(GET, reply("remainder", still, row("waits", "queued_up", ""), live = false))
        hub.on(POST, acted("switch_off", "many", "following_round", null, reply("remainder", row("many", "disabled", "\"switch_on\""), live = false)))
        open()
        seen(str(R.string.smt_note_rest))
        gone(str(R.string.mcp_reconnect))
        seen(str(R.string.smt_held_rest))
        seen(str(R.string.smt_note_rest))
        rule.snap("mcp_tab_rest")
        tap(str(R.string.mcp_disable))
        seen(str(R.string.smt_next_turn_disable))
        gone(str(R.string.smt_did_disable))
    }

    @Test fun aTerminalNotSharedHasNoActionsAndSaysWhatTheListIs() {
        hub.on(GET, reply("watched", row("many", "linked", ""), live = false))
        open()
        seen(str(R.string.smt_note_watched))
        gone(str(R.string.mcp_reconnect)); gone(str(R.string.mcp_disable))
        seen(str(R.string.smt_settings))
    }

    @Test fun anEndedSessionHasNoActionsEither() {
        hub.on(GET, reply("over", row("many", "linked", ""), live = false))
        open()
        seen(str(R.string.smt_note_ended))
        gone(str(R.string.mcp_reconnect)); gone(str(R.string.mcp_disable))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun codexSaysWhatsDifferent() {
        hub.on(GET, reply("codex", row("fetch", "linked", "\"switch_off\""), row("down", "broke", "\"reconnect\""), agent = "codex"))
        hub.on(POST, acted("switch_off", "fetch", "finished", null, reply("codex", row("fetch", "disabled", "\"switch_on\""), agent = "codex")))
        open()
        seen(str(R.string.smt_note_codex))
        rule.snap("mcp_tab_codex")
        tap(str(R.string.mcp_disable))
        seen(str(R.string.smt_did_disable_codex))
        tap(str(R.string.smt_settings))
        assertEquals("mcpServers:codex", spy.opened.last())
    }

    @Test fun aCodexThreadNotLoadedSaysSo() {
        hub.on(GET, reply("codex", row("fetch", "linked", "\"switch_off\""), live = false, agent = "codex"))
        hub.on(POST, acted("switch_off", "fetch", "following_round", null, reply("codex", row("fetch", "disabled", "\"switch_on\""), live = false, agent = "codex")))
        open()
        seen(str(R.string.smt_note_codex_idle))
        tap(str(R.string.mcp_disable))
        seen(str(R.string.smt_next_turn_disable_codex))
    }

    @Test fun aNameTheTerminalCutGoesToTheTerminalInstead() {
        hub.on(GET, reply("tty", row("srv-00-long…", "linked", "", ""","trimmed":true""")))
        open()
        seen(str(R.string.smt_cut))
        gone(str(R.string.mcp_reconnect)); gone(str(R.string.mcp_disable))
    }

    @Test fun aServerNotInTheSessionGoesToSettings() {
        hub.on(GET, reply("tty", row("no", "turned_down", "")))
        open()
        seen(str(R.string.smt_held))
        gone(str(R.string.mcp_reconnect))
        tap(str(R.string.smt_settings))
        assertEquals("mcpServers:claude", spy.opened.last())
    }

    @Test fun signingInThenReconnectingInTheSessionIsTheActionReadBack() {
        val auth = """{"handle":"web","standing":"needs-auth","comesFrom":"local","toolCount":null,"actions":["reconnect","switch_off"],"signIn":true}"""
        hub.on(GET, reply("tty", auth))
        hub.on("POST /api/engines/tool-servers/signin/complete", """{"success":true}""")
        hub.on("POST /api/engines/tool-servers/signin", """{"finished":false,"signinFlow":"l1","link":"http://127.0.0.1/authorize"}""")
        hub.on(POST, acted("reconnect", "web", "finished", null, reply("tty", row("web", "linked", "\"reconnect\",\"switch_off\""))))
        open()
        tap(str(R.string.mcp_sign_in))
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("http://localhost:1234/callback?code=x")
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.mcp_login_finish), useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals("the login was for this folder", "f1", asked("POST /api/engines/tool-servers/signin").first().third!!.getString("directory"))
        assertEquals("signing in doesn't reach the session by itself", listOf("reconnect" to "web"), posts)
        seen(str(R.string.smt_did_reconnect))
    }

    @Test fun signingInAtRestSaysItsNextTurnAndAsksNoSessionToReconnect() {
        val auth = """{"handle":"web","standing":"needs-auth","comesFrom":"local","toolCount":null,"actions":["switch_off"],"signIn":true}"""
        hub.on(GET, reply("remainder", auth, live = false))
        hub.on("POST /api/engines/tool-servers/signin/complete", """{"success":true}""")
        hub.on("POST /api/engines/tool-servers/signin", """{"finished":false,"signinFlow":"l1","link":"http://127.0.0.1/authorize"}""")
        open()
        tap(str(R.string.mcp_sign_in))
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("http://localhost:1234/callback?code=x")
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.mcp_login_finish), useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertTrue(posts.isEmpty())
        assertEquals("it looks again", 2, asked(GET).filter { !it.second.contains("/tool-list") }.size)
    }

    @Test fun itsToolsOpenFromItsCountAndAskOnlyThen() {
        hub.on(TOOLS, """{"handle":"many","fromRunning":true,"functions":[{"handle":"echo","sideEffectFree":true},{"handle":"wipe","destructive":true}]}""")
        hub.on(GET, reply("tty", CONNECTED))
        open()
        assertEquals("reading them opens screens in the terminal", 0, asked(TOOLS).size)
        tap(str(R.string.smt_tools_count, 2))
        assertEquals(1, asked(TOOLS).size)
        assertTrue(asked(TOOLS).first().second.endsWith("?handle=many"))
        seen("echo"); seen(str(R.string.mcp_a_read_only))
        seen("wipe"); seen(str(R.string.mcp_a_destructive))
        tap("wipe")
        seen(str(R.string.smt_tool_names))
    }

    @Test fun toolsThatCameWithTheAnswerNeedNoAsking() {
        hub.on(GET, reply("round", """{"handle":"many","standing":"linked","comesFrom":"user","toolCount":1,"functions":[{"handle":"echo"}],"actions":["reconnect","switch_off"],"signIn":false}"""))
        open()
        tap(str(R.string.smt_one_tool))
        seen("echo")
        assertEquals(0, asked(TOOLS).size)
    }

    @Test fun anOlderServerSaysItNeedsUpdatingAndOffersNoRetry() {
        hub.fails(GET, AgentSettingsTooOld(str(R.string.as_edit_too_old)))
        open()
        seen(str(R.string.as_edit_too_old))
        gone(str(R.string.try_again))
        gone(str(R.string.smt_settings))
    }

    @Test fun anotherFailureCanBeTriedAgain() {
        hub.fails(GET, AgentSettingRefused("chat_missing", "That session no longer exists."))
        open()
        seen("That session no longer exists.")
        hub.on(GET, reply("tty", CONNECTED))
        tap(str(R.string.try_again))
        word("many")
    }

    @Test fun checkAgainReadsAfresh() {
        hub.on(GET, reply("watched", row("many", "linked", ""), live = false))
        open()
        assertFalse(asked(GET).last().second.contains("recheck"))
        tap(str(R.string.smt_check))
        assertTrue(asked(GET).last().second.contains("recheck=1"))
    }

    @Test fun noServersIsSaid() {
        hub.on(GET, reply("tty"))
        open()
        seen(str(R.string.smt_empty))
    }

    @Config(qualifiers = "w320dp-h800dp")
    @Test fun theTabRowScrollsToItOnANarrowPhone() {
        hub.on(GET, reply("tty", CONNECTED))
        open()
        seen(str(R.string.smt_seam))
        rule.snap("mcp_tab_narrow")
    }

    /** Lines [text]'s own node is drawn on, and whether any of it was cut. */
    private fun drawn(text: String): Pair<Int, Boolean> {
        val n = rule.onNodeWithText(text, useUnmergedTree = true).performScrollTo().fetchSemanticsNode()
        val result = mutableListOf<TextLayoutResult>()
        n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(result)
        return result.first().let { it.lineCount to it.hasVisualOverflow }
    }

    // Claude Code 2.1.329's "Server message": what a remote server said as it refused the connection, under its status.
    @Config(qualifiers = "w378dp-h1800dp")
    @Test fun aRefusedServersMessageShowsUnderItsStatusWholeAndWrappingAtTheSmallTextSize() {
        hub.on(GET, reply("tty", row("gate403", "needs-auth", "\"reconnect\",\"switch_off\"", ""","serverMessage":"$REFUSAL""""), row("plain", "needs-auth", "\"reconnect\",\"switch_off\""), CONNECTED))
        open(textScale = 0.85f)
        word("gate403"); word("plain")
        val (lines, cut) = drawn(REFUSAL)
        assertTrue("it wraps: $lines", lines > 2)
        assertFalse("never cut", cut)
        gone("…")
        // Only that server has one: the label shows once.
        assertEquals(1, rule.onAllNodesWithText(str(R.string.smt_server_message), useUnmergedTree = true).fetchSemanticsNodes().size)
        rule.snap("mcp_tab_server_message")
    }

    @Test fun aServerWithoutAMessageShowsNoneAndAnActionsReplyCarriesIt() {
        hub.on(GET, reply("tty", row("gate403", "needs-auth", "\"reconnect\",\"switch_off\"")))
        hub.on(POST, acted("reconnect", "gate403", "broke", null, reply("tty", row("gate403", "needs-auth", "\"reconnect\",\"switch_off\"", ""","serverMessage":"Access denied for this client""""))))
        open()
        word("gate403")
        gone(str(R.string.smt_server_message))
        tap(str(R.string.mcp_reconnect))
        word(str(R.string.smt_server_message))
        word("Access denied for this client")
    }

    private companion object {
        const val REFUSAL = "This server only accepts connections from approved clients. Your client was refused because its token expired on 2026-11-01; " +
            "sign in again at https://auth.example.test/login?api_key [redacted] and then reconnect. Token presented: --token •••"
    }
}
