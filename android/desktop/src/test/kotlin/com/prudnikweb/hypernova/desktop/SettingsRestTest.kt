package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.AgentsInList
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.refusal
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.desktop.ui.TextSized
import com.prudnikweb.hypernova.ui.theme.Faces
import com.prudnikweb.hypernova.ui.theme.FontChoice
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val MCP_LIST = """{"engine":"claude","condition":"fine","directories":[{"ref":"home","handle":"~"},{"ref":"f1","handle":"parser"}],"notShown":0,"foldersNotRead":0,"connectors":[
 {"handle":"github","reach":"user","connectVia":"stdio","gist":"npx"},
 {"handle":"docs","reach":"project","directory":"f1","workspace":"parser","connectVia":"http","gist":"docs.example.com"}]}"""
private const val MCP_LIVE = """{"engine":"claude","directory":"home","connectors":[{"handle":"github","standing":"linked","comesFrom":"user","serverName":"github-mcp","release":"2.1.0","functions":[]}]}"""
private const val MCP_PAGE = """{"engine":"claude","handle":"github","reach":"user","place":"~/.claude.json","connectVia":"stdio","launcher":"npx","arguments":["-y","@acme/mcp"],"envNames":["GITHUB_TOKEN"],"headerNames":[],"notShown":0,"digest":"h1","editable":true}"""
private const val MCP_TOOLS = """{"engine":"claude","handle":"github","serverName":"github-mcp","moreTools":0,"functions":[{"handle":"create_issue","about":"Opens an issue.","inputs":[]}],"drafts":[],"resources":[]}"""
private const val PLUGINS = """{"engine":"claude","scopes":["user","project","local"],"directories":[{"ref":"home","handle":"~"}],
 "extensions":[{"ref":"hello@testmp","handle":"hello","marketplace":"testmp","release":"1.0.0","reach":"user","isOn":true,"hasConfig":false,"mcpServers":[]}],
 "marketplaces":[{"handle":"testmp","variety":"directory","place":"/srv/mp"}]}"""
private const val DETAIL = """{"engine":"claude","ref":"hello@testmp","about":"A test plugin","abilities":["greet"],"workers":[],"scriptCount":[],"mcpServers":[],"lspServers":[],"shortcuts":[],"alwaysOnTokens":17,"alternatives":[]}"""
private const val AVAILABLE = """{"engine":"claude","count":1,"extensions":[{"ref":"other@testmp","about":"Another one","marketplace":"testmp","release":"2.0.0"}]}"""

/**
 * The rest of Settings on a computer: an agent's MCP servers and plugins, the server's switches, Forget this server,
 * this app's display choices and what an older server lacks, all through the real Settings over mutual TLS.
 */
@OptIn(ExperimentalTestApi::class)
class SettingsRestTest {
    private lateinit var d: FakeDaemon
    private var second: FakeDaemon? = null

    @Before fun fresh() {
        DesktopRig.reset()
        DesktopRig.allowSlowCpu()
        shell.settings = false
        d = FakeDaemon("vega", lan = true)
        plain()
    }

    @After fun tearDown() {
        plain()
        DesktopRig.reset()
        shell.settings = false
        d.close()
        second?.close()
    }

    /** The display choices as a new install has them. */
    private fun plain() {
        DesktopRig.main {
            Kernel.platform.storage.prefs("hypernova_display").edit().clear().apply()
            Kernel.platform.storage.prefs("hypernova.agents_list").edit().clear().apply()
            AgentsInList.forgetKept()
            Faces.choice = FontChoice.Console
            Display.reload(Kernel.platform.storage)
        }
    }

    /**
     * These pages' answers come after a moment, as a real server's do. Even so, a phone's page in this harness now and then
     * keeps its list's first drawing though the reply is in (seen 2026-12-22 with the MCP and plugin pages: the fetch had
     * answered, nothing was in flight, and on a plugin's page another change the list reads drew it). Why isn't known, nor
     * whether the real window does it (docs/PLATFORMS.md). [arrive] opens such a page again.
     */
    private fun slowly(body: String) = json(200, JSONObject(body)).setBodyDelay(300, java.util.concurrent.TimeUnit.MILLISECONDS)

    private fun servePlugins() {
        d.on("GET", "/api/engines/extensions") { slowly(PLUGINS) }
        d.on("GET", "/api/engines/extensions/one") { slowly(DETAIL) }
        d.on("GET", "/api/engines/extensions/catalogue") { slowly(AVAILABLE) }
    }

    private fun serveMcp() {
        d.on("GET", "/api/engines/tool-servers") { slowly(MCP_LIST) }
        d.on("GET", "/api/engines/tool-servers/health") { slowly(MCP_LIVE) }
        d.on("GET", "/api/engines/tool-servers/one") { slowly(MCP_PAGE) }
        d.on("GET", "/api/engines/tool-servers/tool-list") { slowly(MCP_TOOLS) }
    }

    /** [open]s a page and waits for [text] on it; one left undrawn is left and opened again, three times at most. */
    private fun ComposeUiTest.arrive(text: String, open: () -> Unit) {
        repeat(3) {
            open()
            if (runCatching { until("\"$text\" on screen", 8_000) { shows(text) } }.isSuccess) return
            escape()
        }
        open()
        see(text)
    }

    private fun current(name: String = "vega", more: JSONObject.() -> Unit = {}) = snapshot(name) {
        put("claude", JSONObject().put("present", true))
        getJSONObject("computer")
            .put("upgrade", JSONObject().put("automatic", true).put("present", true).put("previous", JSONObject().put("startPoint", "v0.9.0").put("toward", "v1.0.0").put("moment", System.currentTimeMillis() - 3 * 3_600_000L)))
            .put("tracing", JSONObject().put("engaged", false))
            .put("browsing", JSONObject().put("openBeyondWorkspaces", false))
        more()
    }

    private fun ComposeUiTest.up(snapshot: JSONObject = current()) {
        d.snapshot = snapshot
        setContent { TextSized { RootScreen(shell, reduced = true) } }
        pairedWith(d)
        onAllNodes(hasText(Ui.desk_settings.text())).onFirst().performClick()
        waitForIdle()
    }

    private fun str(key: Str, vararg args: Any): String = if (args.isEmpty()) Kernel.platform.strings.getString(key) else Kernel.platform.strings.getString(key, *args)
    private fun ComposeUiTest.shows(text: String) = onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.see(text: String) = until("\"$text\" on screen") { shows(text) }

    private fun ComposeUiTest.click(node: SemanticsNodeInteraction) {
        runCatching { node.performScrollTo() }
        node.performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.tap(text: String) {
        see(text)
        click(onAllNodes(hasText(text)).onFirst())
    }

    private fun ComposeUiTest.answer(text: String) {
        onAllNodes(hasText(text)).onLast().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.escape() {
        onAllNodes(isRoot()).onLast().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
    }

    /** How tall the words are drawn, wherever the page is scrolled. */
    private fun ComposeUiTest.tall(text: String) = onAllNodes(hasText(text)).onFirst().fetchSemanticsNode().size.height

    private fun ComposeUiTest.bounds(text: String) = onAllNodes(hasText(text)).onFirst().getBoundsInRoot()

    private fun posted(path: String): JSONObject = JSONObject(d.calls("POST", path).last().body)

    // ─── 1. MCP servers and plugins ─────────────────────────────────────────

    @Test fun mcpServersStandBesideTheChosenOneAndBackIsOneStep() = runDesktopComposeUiTest(1600, 900) {
        serveMcp()
        up()
        tap(Ui.desk_agent_claude_row.text())
        arrive("docs.example.com") { tap(str(Str.as_mcp_manage)) }
        see(Ui.desk_mcp_pick.text())
        arrive("GITHUB_TOKEN") { tap("github") }
        assertTrue("the list stays", shows("docs.example.com"))
        assertTrue("beside each other", bounds("GITHUB_TOKEN").left > bounds("docs").right)
        escape()
        see(Ui.desk_mcp_pick.text())
        escape()
        see(str(Str.as_mcp_manage))
        escape()
        see(Ui.desk_agent_claude_row.text())
    }

    @Test fun aNarrowWindowPutsAServerInTheListsPlace() = runDesktopComposeUiTest(600, 700) {
        serveMcp()
        up()
        tap(Ui.desk_agent_claude_row.text())
        arrive("docs.example.com") { tap(str(Str.as_mcp_manage)) }
        arrive("GITHUB_TOKEN") { tap("github") }
        assertFalse(shows("docs.example.com"))
        arrive("docs.example.com") { if (shows(str(Str.as_mcp_manage))) tap(str(Str.as_mcp_manage)) else tap(Ui.go_previous.text()) }
        tap(str(Str.mcp_add))
        see(str(Str.mcp_add_title))
        assertFalse(shows("docs.example.com"))
        escape()
        see("docs.example.com")
    }

    @Test fun pluginsStandBesideOneAndBesideTheBrowsing() = runDesktopComposeUiTest(1600, 900) {
        servePlugins()
        up()
        tap(Ui.desk_agent_claude_row.text())
        arrive("testmp · 1.0.0") { tap(str(Str.as_plugins_manage)) }
        see(Ui.desk_plugin_pick.text())
        arrive("A test plugin") { tap("hello") }
        assertTrue("beside each other", bounds("A test plugin").left > bounds("hello").right)
        arrive("Another one") { tap(str(Str.pl_browse)) }
        escape()
        see(Ui.desk_plugin_pick.text())
        escape()
        see(str(Str.as_plugins_manage))
    }

    // ─── 2. The server's switches ───────────────────────────────────────────

    @Test fun theServersSwitchesAskTheServerAndBrowsingAsksFirst() = runDesktopComposeUiTest(1200, 800) {
        d.ok("POST", "/api/computer/upgrade", JSONObject().put("upgrade", JSONObject().put("automatic", false).put("present", true)))
        d.ok("POST", "/api/computer/tracing", JSONObject().put("tracing", JSONObject().put("engaged", true).put("endTime", System.currentTimeMillis() + 86_400_000L)))
        d.ok("POST", "/api/computer/browsing", JSONObject().put("browsing", JSONObject().put("openBeyondWorkspaces", true)))
        up()
        see("Updated itself to v1.0.0 (from v0.9.0), 3")
        tap(str(Str.su_title))
        until("the upgrade setting") { d.count("POST", "/api/computer/upgrade") == 1 }
        assertFalse(posted("/api/computer/upgrade").getBoolean("selfUpgrade"))
        tap(str(Str.sd_title))
        until("the debug log") { d.count("POST", "/api/computer/tracing") == 1 }
        assertTrue(posted("/api/computer/tracing").getBoolean("engaged"))
        see(str(Str.sd_on, "").substringBefore(" ,").take(8))
        tap(str(Str.prefs_explore_heading))
        see(str(Str.prefs_explore_verify_heading))
        answer(Ui.abort.text())
        assertEquals(0, d.count("POST", "/api/computer/browsing"))
        tap(str(Str.prefs_explore_heading))
        see(str(Str.st_browse_check_action))
        answer(str(Str.st_browse_check_action))
        until("browsing opened") { d.count("POST", "/api/computer/browsing") == 1 }
        assertTrue(posted("/api/computer/browsing").getBoolean("openBeyondWorkspaces"))
        tap(str(Str.reason_it_counts))
        see(str(Str.prefs_explore_reason))
    }

    @Test fun aRefusedSwitchSaysTheServersWords() = runDesktopComposeUiTest(900, 900) {
        d.on("POST", "/api/computer/upgrade") { refusal(409, "nope", "Not from here.") }
        up()
        tap(str(Str.su_title))
        see("Not from here.")
    }

    // ─── 3. Forget this server ──────────────────────────────────────────────

    @Test fun forgettingAsksThenShowsPairingWithNoServerLeft() = runDesktopComposeUiTest(1200, 800) {
        d.ok("DELETE", "/api/phones/self")
        up()
        tap(str(Str.unlist_computer))
        see(str(Str.unlist_q, "vega"))
        see(Ui.desk_unlist_detail.text())
        answer(Ui.abort.text())
        assertEquals(1, Kernel.servers.size)
        tap(str(Str.unlist_computer))
        answer(str(Str.unlist))
        until("forgotten") { Kernel.servers.isEmpty() && !shell.settings }
        assertEquals(1, d.count("DELETE", "/api/phones/self"))
        see(Ui.desk_pair_field.text().uppercase())
        assertFalse(shell.settings)
    }

    @Test fun forgettingWithAnotherServerPutsItOnScreen() = runDesktopComposeUiTest(1200, 800) {
        val other = FakeDaemon("altair", lan = true).also { second = it }
        other.snapshot = current("altair")
        d.ok("DELETE", "/api/phones/self")
        d.snapshot = current()
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(other)
        pairedWith(d)
        onAllNodes(hasText(Ui.desk_settings.text())).onFirst().performClick()
        waitForIdle()
        tap(str(Str.unlist_computer))
        see(str(Str.unlist_q, "vega"))
        answer(str(Str.unlist))
        until("the other") { Kernel.servers.size == 1 && Kernel.running?.computer?.name == "altair" && !shell.settings }
        assertFalse(shell.settings)
    }

    @Test fun aServerThatCantBeReachedIsForgottenAndSaid() = runDesktopComposeUiTest(1200, 800) {
        d.on("DELETE", "/api/phones/self") { refusal(500, "broke", "no") }
        up()
        tap(str(Str.unlist_computer))
        answer(str(Str.unlist))
        see(Ui.desk_unlisted_disconnected.text())
        assertTrue(Kernel.servers.isEmpty())
    }

    // ─── 4. This app's ──────────────────────────────────────────────────────

    @Test fun theTextSizeGrowsTheWordsAndIsKept() = runDesktopComposeUiTest(1200, 800) {
        up()
        see(str(Str.st_text_size))
        val before = tall(str(Str.st_text_size))
        tap(str(Str.st_text_large))
        assertTrue("bigger", tall(str(Str.st_text_size)) > before)
        DesktopRig.main { Display.reload(Kernel.platform.storage) }
        assertEquals(1.15f, Display.textScale, 0.001f)
        tap(str(Str.st_text_small))
        assertTrue("smaller", tall(str(Str.st_text_size)) < before)
    }

    @Test fun theFontIsChosenAndKept() = runDesktopComposeUiTest(1200, 800) {
        up()
        tap(str(Str.st_font_noto))
        assertEquals(FontChoice.Noto, Faces.choice)
        DesktopRig.main {
            Faces.choice = FontChoice.Console
            Display.reload(Kernel.platform.storage)
        }
        assertEquals(FontChoice.Noto, Faces.choice)
    }

    @Test fun showingAgentsInTheListOpensEveryRowAndAClickStillShutsOne() = runDesktopComposeUiTest(1200, 800) {
        val rows = listOf(session("s2", state = "busy", title = "Main work") { put("busyWorkerCount", 1) })
        d.ok("GET", "/api/chats/s2/workers", JSONObject().put("workers", JSONArray().put(
            JSONObject().put("ref", "a1").put("chatRef", "s2").put("caption", "Reads the parser").put("variety", "general-purpose").put("progress", "in_flight")
                .put("launchTime", System.currentTimeMillis() - 9_000L).put("recentTime", System.currentTimeMillis()),
        )))
        up(current { put("chats", JSONArray(rows)) })
        assertFalse("off on a computer until turned on", AgentsInList.of(Kernel.platform.storage, false).on)
        tap(str(Str.st_agents_in_list))
        assertTrue(AgentsInList.of(Kernel.platform.storage, false).on)
        tap(Ui.go_previous.text())
        see("Reads the parser")
        onAllNodes(androidx.compose.ui.test.hasContentDescription("1 agent, hide")).onFirst().performClick()
        waitForIdle()
        assertFalse(shows("Reads the parser"))
    }

    // ─── Pictures ───────────────────────────────────────────────────────────

    /** Settings a window at a time from its top, then the MCP and plugin pages with one chosen, in build/renders. */
    private fun ComposeUiTest.pictures(size: String) {
        see(str(Str.unlist_computer))
        render("settingsrest-settings-$size-1")
        var n = 2
        for (words in listOf(str(Str.st_display), str(Str.st_font), Ui.desk_agent_pages.text(), str(Str.unlist_computer))) {
            onAllNodes(hasText(words)).onFirst().performScrollTo()
            waitForIdle()
            render("settingsrest-settings-$size-${n++}")
        }
        tap(Ui.desk_agent_claude_row.text())
        see(str(Str.as_mcp_manage))
        render("settingsrest-agent-$size")
        arrive("docs.example.com") { tap(str(Str.as_mcp_manage)) }
        render("settingsrest-mcp-list-$size")
        arrive("GITHUB_TOKEN") { tap("github") }
        render("settingsrest-mcp-server-$size")
        escape()
        tap(str(Str.mcp_add))
        see(str(Str.mcp_add_title))
        render("settingsrest-mcp-add-$size")
        escape()
        escape()
        arrive("testmp · 1.0.0") { tap(str(Str.as_plugins_manage)) }
        render("settingsrest-plugins-list-$size")
        arrive("A test plugin") { tap("hello") }
        render("settingsrest-plugin-$size")
        escape()
        arrive("Another one") { tap(str(Str.pl_browse)) }
        render("settingsrest-plugin-browse-$size")
    }

    private fun picturesAt(width: Int, height: Int) = runDesktopComposeUiTest(width, height) {
        serveMcp()
        servePlugins()
        up()
        pictures("${width}x$height")
    }

    @Test fun picturesWide() = picturesAt(1600, 900)
    @Test fun picturesOrdinary() = picturesAt(1200, 800)
    @Test fun picturesNarrow() = picturesAt(600, 700)

    // ─── 5. An older server ─────────────────────────────────────────────────

    @Test fun anOlderServerHasNoSwitchesItDoesNotKnow() = runDesktopComposeUiTest(1200, 800) {
        up(snapshot("vega") { put("claude", JSONObject().put("present", true)) })
        see(str(Str.unlist_computer))
        assertFalse(shows(str(Str.su_title)))
        assertFalse(shows(str(Str.sd_title)))
        assertFalse(shows(str(Str.prefs_explore_heading)))
    }
}
