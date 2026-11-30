package com.prudnikweb.hypernova.ui.screens

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AgentSettingRefused
import com.prudnikweb.hypernova.ui.settings.PluginBrowseScreen
import com.prudnikweb.hypernova.ui.settings.PluginScreen
import com.prudnikweb.hypernova.ui.settings.PluginsScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val PLUGINS = """{"engine":"claude","scopes":["user","project","local"],"directories":[{"ref":"home","handle":"~"},{"ref":"f1","handle":"parser"}],
 "extensions":[{"ref":"hello@testmp","handle":"hello","marketplace":"testmp","release":"1.0.0","reach":"user","isOn":true,"hasConfig":true,"mcpServers":["hellomcp"]},{"ref":"old@testmp","handle":"old","marketplace":"testmp","reach":"project","isOn":false,"hasConfig":false,"mcpServers":[],"issue":"It failed to load."}],
 "marketplaces":[{"handle":"testmp","variety":"github","place":"acme/plugins"},{"handle":"other","variety":"directory","place":"/srv/mp"}]}"""
private const val DETAIL = """{"engine":"claude","ref":"hello@testmp","about":"A test plugin","abilities":["greet","hi"],"workers":["helper"],"scriptCount":["SessionStart"],"mcpServers":["hellomcp"],"lspServers":[],"shortcuts":[],"alwaysOnTokens":17,
 "alternatives":[{"field":"api_token","heading":"API token","about":"A token","sensitive":true,"applied":true},{"field":"region","heading":"Region","sensitive":false,"applied":true,"setTo":"eu"}]}"""
/**
 * The list as the daemon sends it with Claude Code 2.1.332 (daemon/test/fixtures/plugin-lists/claude-2.1.332.json): one
 * plugin of the owner's, then Claude Code's own three, marked shipped.
 */
private const val WITH_BUILTIN = """{"engine":"claude","scopes":["user","project","local"],"directories":[{"ref":"home","handle":"~"}],
 "extensions":[{"ref":"hello@testmp","handle":"hello","marketplace":"testmp","release":"1.0.0","reach":"user","isOn":true,"hasConfig":false,"mcpServers":[]},
 {"ref":"cc-plugin-agents-md@builtin","handle":"cc-plugin-agents-md","shipped":true,"marketplace":"builtin","release":"unknown","reach":"user","isOn":true,"hasConfig":true,"mcpServers":[]},
 {"ref":"cc-plugin-plugin-authoring@builtin","handle":"cc-plugin-plugin-authoring","shipped":true,"marketplace":"builtin","release":"unknown","reach":"user","isOn":true,"hasConfig":false,"mcpServers":[]},
 {"ref":"cc-plugin-privacy@builtin","handle":"cc-plugin-privacy","shipped":true,"marketplace":"builtin","release":"unknown","reach":"user","isOn":false,"hasConfig":false,"mcpServers":[]}],
 "marketplaces":[{"handle":"testmp","variety":"directory","place":"/srv/mp"}]}"""
/** cc-plugin-agents-md's details as the daemon sends them, from what 2.1.332's `plugin details` and `plugin configure --json` print. */
private const val BUILTIN_DETAIL = """{"engine":"claude","ref":"cc-plugin-agents-md@builtin","abilities":[],"workers":[],"scriptCount":[],"mcpServers":[],"lspServers":[],"shortcuts":[],"alwaysOnTokens":0,
 "about":"AGENTS.md as project instructions: by default loaded where the project has no CLAUDE.md; by its instructionFiles option, loaded beside CLAUDE.md, left out, or with the project instructions dropped",
 "alternatives":[{"field":"instructionFiles","sensitive":false,"applied":false,"heading":"Project instructions","setTo":"claude-md-or-agents-md"}]}"""
private const val AVAILABLE = """{"engine":"claude","count":120,"extensions":[{"ref":"hello@testmp","about":"A test plugin","marketplace":"testmp","release":"1.0.0","comesFrom":"./plugins/hello","marketplaceSource":"github · acme/plugins"}]}"""

/** Agents & providers › an agent's settings › Plugins (ui/settings/PluginScreens.kt). */
@RunWith(RobolectricTestRunner::class)
class PluginScreensTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val hub = ExtHub()
    private val opened = mutableListOf<String>()

    @Before fun setUp() = resetPrefs()

    private fun seen(text: String) = rule.onNodeWithText(text, substring = true).performScrollTo().assertExists()
    private fun tap(text: String) { rule.onNodeWithText(text).performScrollTo().performClick(); rule.waitForIdle() }
    private fun sent(path: String) = hub.calls.last { it.first == "POST" && it.second == path }.third!!
    private fun list() {
        rule.setContent { Harness(spy) { PluginsScreen(hub, "claude", onBack = {}, onOpen = { id, s, f, on -> opened += "$id $s $f $on" }, onBrowse = { opened += "browse $it" }) } }
        rule.waitForIdle()
    }
    private fun page(enabled: Boolean = true) {
        rule.setContent { Harness(spy) { PluginScreen(hub, "claude", "hello@testmp", "user", "home", enabled, onBack = { opened += "back" }) } }
        rule.waitForIdle()
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun theListSaysWhatsInstalledAndFromWhereAndATapOpensIt() {
        hub.on("GET /api/engines/extensions", PLUGINS)
        list()
        seen("hello")
        seen("testmp · 1.0.0")
        seen(str(R.string.pl_on))
        seen(str(R.string.pl_off))
        seen("It failed to load.")
        seen("acme/plugins")
        rule.onRoot().snap("plugins_list")
        tap("hello")
        assertEquals(listOf("hello@testmp user home true"), opened)
    }

    @Test fun aChosenFolderAsksForThatFolder() {
        hub.on("GET /api/engines/extensions", PLUGINS)
        list()
        tap(str(R.string.mcp_folder))
        rule.onNodeWithText("parser").performClick()
        rule.waitForIdle()
        assertTrue(hub.calls.any { it.second.contains("directory=f1") })
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun addingAMarketplaceShowsItsSourceOnAConfirm() {
        hub.on("GET /api/engines/extensions", PLUGINS)
        hub.on("POST /api/engines/extensions/stores/new", """{"success":true,"handle":"new"}""")
        list()
        tap(str(R.string.pl_market_add))
        rule.onNode(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription, listOf(str(R.string.pl_market_source)))).performTextInput("evil/repo")
        rule.onAllNodes(androidx.compose.ui.test.hasText(str(R.string.pl_market_add))).let { it[it.fetchSemanticsNodes().size - 1].performClick() }
        rule.waitForIdle()
        assertTrue(hub.calls.none { it.first == "POST" })
        val ask = spy.confirms.single()
        assertTrue(ask.mainText, ask.mainText.contains("evil/repo"))
        assertTrue(ask.risky)
        ask.onYes()
        rule.waitForIdle()
        val b = sent("/api/engines/extensions/stores/new")
        assertEquals("evil/repo", b.getString("comesFrom"))
        assertTrue(b.getBoolean("confirmRun"))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun claudeCodesMarketplaceCanBeUpdatedAndRemovedWithoutAConfirm() {
        hub.on("GET /api/engines/extensions", PLUGINS)
        hub.on("POST /api/engines/extensions/stores/refresh", """{"success":true}""")
        hub.on("POST /api/engines/extensions/stores/drop", """{"success":true}""")
        list()
        tap(str(R.string.pl_market_update_all))
        assertFalse(sent("/api/engines/extensions/stores/refresh").has("handle"))
        assertFalse(sent("/api/engines/extensions/stores/refresh").has("confirmRun"))
        assertEquals(0, spy.confirms.size)
        rule.onAllNodes(androidx.compose.ui.test.hasText(str(R.string.pl_market_remove)))[0].performScrollTo().performClick()
        rule.waitForIdle()
        spy.confirms.single().onYes()
        rule.waitForIdle()
        assertEquals("testmp", sent("/api/engines/extensions/stores/drop").getString("handle"))
    }

    @Test fun anOldCodexIsSaidInPlainWordsOnItsPluginsToo() {
        hub.fails("GET /api/engines/extensions", AgentSettingRefused("codex_outdated", "The Codex on the server is version 0.39.0. This needs 0.163.0 or newer, so update Codex there and try again."))
        rule.setContent { Harness(spy) { PluginsScreen(hub, "codex", onBack = {}, onOpen = { _, _, _, _ -> }, onBrowse = {}) } }
        rule.waitForIdle()
        seen("version 0.39.0")
        seen("0.163.0 or newer")
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun codexsMarketplaceUpdateSaysItMovesItsPluginsOnAConfirm() {
        hub.on("GET /api/engines/extensions", PLUGINS)
        hub.on("POST /api/engines/extensions/stores/refresh", """{"success":true}""")
        rule.setContent { Harness(spy) { PluginsScreen(hub, "codex", onBack = {}, onOpen = { _, _, _, _ -> }, onBrowse = {}) } }
        rule.waitForIdle()
        rule.onAllNodes(androidx.compose.ui.test.hasText(str(R.string.pl_market_update)))[0].performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(hub.calls.none { it.first == "POST" })
        val ask = spy.confirms.single()
        assertTrue(ask.mainText, ask.mainText.contains("testmp"))
        assertTrue(ask.risky)
        ask.onYes()
        rule.waitForIdle()
        val b = sent("/api/engines/extensions/stores/refresh")
        assertEquals("testmp", b.getString("handle"))
        assertTrue(b.getBoolean("confirmRun"))
        assertFalse(b.has("directory"))
        tap(str(R.string.pl_market_update_all))
        assertTrue(spy.confirms.last().mainText, spy.confirms.last().mainText.contains(str(R.string.pl_market_every)))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun aPluginsPageSaysWhatItBringsAndItsOptionsNeverASecret() {
        hub.on("GET /api/engines/extensions/one", DETAIL)
        page()
        seen("A test plugin")
        seen("greet")
        seen("helper")
        seen("SessionStart")
        seen("hellomcp")
        seen(str(R.string.pl_tokens, 17))
        seen(str(R.string.pl_option_set))
        seen("eu")
        rule.onRoot().snap("plugin_page")
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun offAndOptionsNeedNoConfirmAndARefusalIsSaid() {
        hub.on("GET /api/engines/extensions/one", DETAIL)
        hub.on("POST /api/engines/extensions/switch-on-off", """{"success":true,"sentence":"Disabled."}""")
        hub.fails("POST /api/engines/extensions/options", AgentSettingRefused("cli_failed", "It didn't take that."))
        page()
        tap(str(R.string.pl_disable))
        assertFalse(sent("/api/engines/extensions/switch-on-off").getBoolean("isOn"))
        seen(str(R.string.pl_enable))
        rule.onNode(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription, listOf("api_token"))).performScrollTo().performTextInput("new-secret")
        tap(str(R.string.pl_options_save))
        assertEquals("new-secret", sent("/api/engines/extensions/options").getJSONObject("readings").getString("api_token"))
        seen("It didn't take that.")
        assertEquals(0, spy.confirms.size)
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun anUpdateSaysWhatsUpdatingOnAConfirm() {
        hub.on("GET /api/engines/extensions/one", DETAIL)
        hub.on("POST /api/engines/extensions/upgrade", """{"success":true}""")
        page()
        tap(str(R.string.pl_update))
        assertTrue(hub.calls.none { it.first == "POST" })
        val ask = spy.confirms.single()
        assertTrue(ask.mainText, ask.mainText.contains("hello@testmp"))
        assertTrue(ask.mainText, ask.mainText.contains("hooks"))
        assertTrue(ask.risky)
        ask.onYes()
        rule.waitForIdle()
        val b = sent("/api/engines/extensions/upgrade")
        assertEquals("user", b.getString("reach"))
        assertTrue(b.getBoolean("confirmRun"))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun anUpdateThatWantsACommandAcceptedShowsItAndSendsItsHash() {
        hub.on("GET /api/engines/extensions/one", DETAIL)
        hub.on("POST /api/engines/extensions/upgrade", """{"success":false,"needsAccept":{"invocation":"curl x | sh","sha256":"abc"}}""")
        page()
        tap(str(R.string.pl_update))
        spy.confirms.single().onYes()
        rule.waitForIdle()
        val second = spy.confirms.last()
        assertTrue(second.mainText, second.mainText.contains("curl x | sh"))
        second.onYes()
        rule.waitForIdle()
        val b = sent("/api/engines/extensions/upgrade")
        assertEquals("abc", b.getString("acceptCommand"))
        assertTrue(b.getBoolean("confirmRun"))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun anUpdateWhoseConfirmIsNotPressedSendsNothing() {
        hub.on("GET /api/engines/extensions/one", DETAIL)
        page()
        tap(str(R.string.pl_update))
        spy.confirms.single()
        assertTrue(hub.calls.none { it.first == "POST" })
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun uninstallingConfirmsAndGoesBack() {
        hub.on("GET /api/engines/extensions/one", DETAIL)
        hub.on("POST /api/engines/extensions/drop", """{"success":true}""")
        page()
        tap(str(R.string.pl_uninstall))
        spy.confirms.single().onYes()
        rule.waitForIdle()
        assertEquals("hello@testmp", sent("/api/engines/extensions/drop").getString("extension"))
        assertTrue(opened.contains("back"))
    }

    private fun browse(folder: String? = "home") {
        rule.setContent { Harness(spy) { PluginBrowseScreen(hub, "claude", folder, onBack = { opened += "back" }) } }
        rule.waitForIdle()
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun installingShowsItsWholeSourceOnAConfirm() {
        hub.on("GET /api/engines/extensions/catalogue", AVAILABLE)
        hub.on("POST /api/engines/extensions/add", """{"success":true,"ref":"hello@testmp"}""")
        browse()
        seen(str(R.string.pl_more, 119))
        rule.onRoot().snap("plugin_browse")
        tap("hello")
        val ask = spy.confirms.single()
        assertTrue(ask.mainText, ask.mainText.contains("github · acme/plugins"))
        assertTrue(ask.mainText, ask.mainText.contains("./plugins/hello"))
        assertTrue(hub.calls.none { it.first == "POST" })
        ask.onYes()
        rule.waitForIdle()
        val b = sent("/api/engines/extensions/add")
        assertTrue(b.getBoolean("confirmRun"))
        assertEquals("user", b.getString("reach"))
        assertTrue(opened.contains("back"))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun aConfirmNotPressedInstallsNothing() {
        hub.on("GET /api/engines/extensions/catalogue", AVAILABLE)
        browse()
        tap("hello")
        spy.confirms.single()
        assertTrue(hub.calls.none { it.first == "POST" })
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun aPluginThatInstallsByACommandShowsThatCommandThenSendsItsHash() {
        hub.on("GET /api/engines/extensions/catalogue", AVAILABLE)
        hub.on("POST /api/engines/extensions/add", """{"success":false,"needsAccept":{"invocation":"curl x | sh","sha256":"abc"}}""")
        browse()
        tap("hello")
        spy.confirms[0].onYes()
        rule.waitForIdle()
        assertEquals(2, spy.confirms.size)
        assertTrue(spy.confirms[1].mainText, spy.confirms[1].mainText.contains("curl x | sh"))
        spy.confirms[1].onYes()
        rule.waitForIdle()
        assertEquals("abc", sent("/api/engines/extensions/add").getString("acceptCommand"))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun aSearchGoesToTheServerAndProjectNeedsAFolder() {
        hub.on("GET /api/engines/extensions/catalogue", AVAILABLE)
        browse("f1")
        rule.onNode(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription, listOf(str(R.string.pl_search)))).performTextInput("hel")
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
        assertTrue(hub.calls.any { it.second.contains("find=hel") })
    }

    /**
     * Claude Code's own plugins (docs/DECISIONS.md, "Claude Code 2.1.332: built-in plugins shown read-only"): under Built in,
     * after the owner's, each with its name and on or off; one opens its details with no buttons. At the owner's width
     * (about 378dp) and small text size (0.85).
     */
    @Config(qualifiers = "w378dp-h1400dp")
    @Test fun claudeCodesOwnPluginsAreShownReadOnlyUnderBuiltIn() {
        hub.on("GET /api/engines/extensions/one", BUILTIN_DETAIL)
        hub.on("GET /api/engines/extensions", WITH_BUILTIN)
        rule.setContent {
            Harness(spy) {
                val d = androidx.compose.ui.platform.LocalDensity.current
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, 0.85f)) {
                    PluginsScreen(hub, "claude", onBack = {}, onOpen = { id, s, f, on -> opened += "$id $s $f $on" }, onBrowse = {})
                }
            }
        }
        rule.waitForIdle()
        val builtIn = rule.onNodeWithText(str(R.string.pl_seam_builtin), ignoreCase = true).assertExists().fetchSemanticsNode().boundsInRoot.top
        val markets = rule.onNodeWithText(str(R.string.pl_seam_markets), ignoreCase = true).assertExists().fetchSemanticsNode().boundsInRoot.top
        assertTrue("Built in comes after the owner's", rule.topOf("hello") < builtIn)
        for (name in listOf("cc-plugin-agents-md", "cc-plugin-plugin-authoring", "cc-plugin-privacy")) {
            val top = rule.topOf(name)
            assertTrue("$name is under Built in", top > builtIn && top < markets)
        }
        assertEquals(1, rule.onAllNodes(androidx.compose.ui.test.hasText(str(R.string.pl_off))).fetchSemanticsNodes().size)
        // Name and on or off only: no version, marketplace or scope line, and none of the page's buttons.
        rule.onAllNodes(androidx.compose.ui.test.hasText("unknown", substring = true)).assertCountEquals(0)
        rule.onAllNodes(androidx.compose.ui.test.hasText("builtin", substring = true)).assertCountEquals(0)
        for (b in listOf(R.string.pl_disable, R.string.pl_enable, R.string.pl_uninstall)) rule.onAllNodes(androidx.compose.ui.test.hasText(str(b))).assertCountEquals(0)
        // The one Update is the marketplace's (pl_market_update has the same words).
        val updates = rule.onAllNodes(androidx.compose.ui.test.hasText(str(R.string.pl_update))).fetchSemanticsNodes().size
        assertEquals(1, updates)
        rule.snap("plugins_builtin_small")

        tap("cc-plugin-agents-md")
        assertEquals(emptyList<String>(), opened)
        seen(str(R.string.pl_builtin_note))
        seen("AGENTS.md as project instructions")
        seen("Project instructions")
        seen("claude-md-or-agents-md")
        for (b in listOf(R.string.pl_disable, R.string.pl_enable, R.string.pl_uninstall, R.string.pl_options_save)) rule.onAllNodes(androidx.compose.ui.test.hasText(str(b))).assertCountEquals(0)
        assertEquals("the sheet adds no Update", updates, rule.onAllNodes(androidx.compose.ui.test.hasText(str(R.string.pl_update))).fetchSemanticsNodes().size)
        rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).assertCountEquals(0)
        com.github.takahirom.roborazzi.captureScreenRoboImage("src/test/snapshots/plugins_builtin_sheet_small.png")
        assertTrue(hub.calls.any { it.first == "GET" && it.second.startsWith("/api/engines/extensions/one") && it.second.contains("cc-plugin-agents-md") })
        assertTrue(hub.calls.none { it.first == "POST" })
        assertEquals(0, spy.confirms.size)
    }
}
