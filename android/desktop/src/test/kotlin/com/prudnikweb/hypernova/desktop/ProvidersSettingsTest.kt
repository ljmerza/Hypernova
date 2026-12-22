package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.refusal
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.providers.BackendWords
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.platform
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.top
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.ChatKeys
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.desktop.ui.withProviderPages
import com.prudnikweb.hypernova.ui.Launcher
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** The server's side of the providers: what it has, every call that changed something, answered as the real one does. */
private class ProvidersServer(private val d: FakeDaemon) {
    val list = mutableListOf(
        provider("anthropic", "Claude (your subscription)", "anthropic") { put("shipped", true) },
        provider("prov-or", "OpenRouter", "openrouter") {
            put("endpoint", "https://openrouter.ai/api").put("secretStored", true)
            put("credit", JSONObject().put("leftOver", 4.2).put("spentToday", 0.31).put("verifiedTime", 1L))
            put("llms", JSONObject().put("main", "anthropic/claude-sonnet-5"))
        },
        provider("prov-gw", "Gateway", "self_hosted") {
            put("endpoint", "https://gateway.example.com").put("secretStored", true)
            put("llms", JSONObject().put("main", "gateway-large").put("haiku", "gateway-small"))
        },
    )
    /** A refusal the next save gets instead: its code and words. */
    var refuseSave: Pair<String, String>? = null

    fun install() {
        d.on("POST", "/api/backends/try") {
            json(200, JSONObject().put("trial", JSONObject().put("condition", "fine").put("content", "That key works.").put("llms", JSONArray().put("m-large")).put("verifiedTime", 1L)))
        }
        d.on("POST", "/api/backends") { r -> store("prov-new", r) }
        for (id in listOf("prov-or", "prov-gw", "prov-new")) {
            d.on("PUT", "/api/backends/$id") { r -> store(id, r) }
            d.on("POST", "/api/backends/$id/try") { json(200, JSONObject().put("backend", list.first { it.getString("ref") == id })) }
            d.on("DELETE", "/api/backends/$id") {
                list.removeAll { it.getString("ref") == id }
                json(200, JSONObject().put("success", true))
            }
        }
        d.ok("GET", "/api/llms", JSONObject().put("backends", JSONArray()))
    }

    private fun store(id: String, r: FakeDaemon.Req): okhttp3.mockwebserver.MockResponse {
        refuseSave?.let { (code, words) -> return refusal(400, code, words) }
        val body = r.json
        val made = provider(id, body.getString("handle"), body.getString("category")) {
            put("endpoint", body.optString("endpoint")).put("secretStored", true)
        }
        list.removeAll { it.getString("ref") == id }
        list += made
        return json(200, JSONObject().put("backend", made).put("keyLost", false))
    }

    companion object {
        fun provider(ref: String, name: String, category: String, more: JSONObject.() -> Unit = {}): JSONObject =
            JSONObject().put("ref", ref).put("handle", name).put("category", category).apply(more)
    }
}

/**
 * Settings' providers and account on the desktop: the row, the overview, a provider's editor beside it where there's room, Claude Code's
 * sign-in, and the session's way to it and back. The pages are the phone's (`ui.providers`), fed by the same shared code, through the real
 * screen and hub over real mutual TLS against a [FakeDaemon].
 */
@OptIn(ExperimentalTestApi::class)
class ProvidersSettingsTest {
    private lateinit var d: FakeDaemon
    private lateinit var server: ProvidersServer
    private val desk = StandDesk()
    private lateinit var before: DeskActions
    private val name = "Stream invoice exports"
    private val secret = "sk-test-very-secret-4711"

    private class StandDesk : DeskActions {
        val browsed = java.util.concurrent.CopyOnWriteArrayList<String>()
        val copied = java.util.concurrent.CopyOnWriteArrayList<String>()
        override fun openFolder(folder: File) = true
        override fun copy(text: String) { copied += text }
        override fun browse(url: String): Boolean { browsed += url; return true }
    }

    private fun word(s: Str, vararg args: Any) = DesktopStrings.getString(s, *args)

    @Before fun fresh() {
        DesktopRig.allowSlowCpu()
        DesktopRig.reset()
        shell.settings = false
        shell.settingsPage = null
        before = shell.desk
        shell.desk = desk
        d = FakeDaemon("vega", lan = true)
        server = ProvidersServer(d)
        server.install()
        start()
    }

    @After fun tearDown() {
        DesktopRig.reset()
        shell.settings = false
        shell.settingsPage = null
        shell.desk = before
        d.close()
    }

    private fun start(identity: String = "fine", codexSignedIn: Boolean = true) {
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = name))) {
            put("backends", JSONArray(server.list))
            put("identity", JSONObject().put("condition", identity).put("tier", "max"))
            put("claude", JSONObject().put("present", true).put("release", "2.1.314").put("asJobs", true))
            put(
                "codex",
                JSONObject().put("present", true).put("isOn", true).put("linked", true).put("release", "0.164.0")
                    .put("identity", JSONObject().put("loggedIn", codexSignedIn)),
            )
        }
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.isNotEmpty() == true }
        waitForIdle()
    }

    private fun ComposeUiTest.there(text: String) = onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    /** On the screen, the list of providers scrolled down to it where it has to be: what's below the fold isn't drawn until then. */
    private fun ComposeUiTest.shows(text: String) = until("“$text” is on the screen") {
        there(text) || (onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes().isNotEmpty() && runCatching { onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(text)) }.isSuccess)
    }

    private fun ComposeUiTest.click(text: String) {
        shows(text)
        val node = onAllNodes(hasText(text) and hasClickAction()).onFirst()
        runCatching { node.performScrollTo() }
        node.performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.gatewayRow() = onNode(hasText("Gateway") and hasText(BackendWords.keyStored))

    private fun ComposeUiTest.field(label: String) = onNode(hasSetTextAction() and hasContentDescription(label))

    private fun ComposeUiTest.fields(label: String) = onAllNodes(hasSetTextAction() and hasContentDescription(label)).fetchSemanticsNodes().size

    private fun ComposeUiTest.escape() {
        top().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
    }

    private fun ComposeUiTest.openPage() {
        up()
        onNode(hasText(Ui.desk_settings.text()) and hasClickAction()).performClick()
        waitForIdle()
        click(word(Str.backends))
        shows(BackendWords.providersForClaudeCode)
    }

    // ─── The overview ───

    @Test fun theRowOpensTheOverviewWithTheAgentsAndEveryProvider() = runDesktopComposeUiTest(1200, 1000) {
        start(codexSignedIn = false)
        openPage()
        shows("Gateway")
        shows("OpenRouter")
        shows(BackendWords.claudeCode)
        // Codex is signed out: the command that signs it in, as the phone has it.
        shows(BackendWords.signInCodexCommand)
        click(BackendWords.copy)
        assertEquals(listOf(BackendWords.signInCodexCommand), desk.copied.toList())
        // OpenRouter's balance is read again as the page opens.
        until("the balance is asked for") { d.calls("POST", "/api/backends/prov-or/try").isNotEmpty() }
        // The agent's own settings, and back to the overview.
        click(BackendWords.claudeSettingsDescription)
        shows(word(Str.sf_title_claude))
        escape()
        shows(BackendWords.claudeSettingsDescription)
        click(Ui.go_previous.text())
        shows(Ui.desk_settings.text())
        assertEquals(null, shell.settingsPage)
    }

    // ─── Adding, checking, changing, removing ───

    @Test fun aProviderIsAddedCheckedAndSavedAndItsKeyIsNotKeptHere() = runDesktopComposeUiTest(1200, 1000) {
        openPage()
        click(BackendWords.connectAnotherService)
        field(BackendWords.nameLabel).performTextReplacement("Home box")
        field(BackendWords.addressLabel).performTextReplacement("https://box.example.com")
        field(BackendWords.keyLabel).performTextReplacement(secret)
        click(BackendWords.testKey)
        shows("That key works.")
        assertEquals(secret, d.calls("POST", "/api/backends/try").single().json.getString("secretKey"))
        click(BackendWords.save)
        until("saved") { d.calls("POST", "/api/backends").isNotEmpty() }
        until("the editor goes") { fields(BackendWords.nameLabel) == 0 }
        shows("Home box")
        assertEquals(secret, d.calls("POST", "/api/backends").single().json.getString("secretKey"))
        assertFalse("nothing typed is said", shell.toast.orEmpty().contains(secret))
        main { platform.folder.flush() }
        val kept = DesktopRig.home.toFile().walkTopDown().filter { it.isFile && it.length() < 2_000_000 }.filter { secret in it.readText(Charsets.ISO_8859_1) }.toList()
        assertEquals("the key is in no file on this computer", emptyList<File>(), kept)
    }

    @Test fun aKeptKeyIsNeverShownAndAChangeIsSaved() = runDesktopComposeUiTest(1200, 1000) {
        openPage()
        click("Gateway")
        shows(BackendWords.keyPlaceholderKeep)
        field(BackendWords.nameLabel).performTextReplacement("Gateway two")
        click(BackendWords.save)
        until("saved") { d.calls("PUT", "/api/backends/prov-gw").isNotEmpty() }
        assertFalse(d.calls("PUT", "/api/backends/prov-gw").single().json.has("secretKey"))
        shows("Gateway two")
    }

    @Test fun aRefusalShowsInTheEditor() = runDesktopComposeUiTest(1200, 1000) {
        server.refuseSave = "address_not_safe" to "That address isn't safe to send a key to."
        openPage()
        click("Gateway")
        click(BackendWords.save)
        shows("That address isn't safe to send a key to.")
        assertEquals(1, fields(BackendWords.nameLabel))
    }

    @Test fun aProviderIsRemovedOnlyAfterItsConfirm() = runDesktopComposeUiTest(1200, 1000) {
        openPage()
        click("Gateway")
        click(BackendWords.deleteProvider)
        shows(BackendWords.removeQuestion("Gateway"))
        click(BackendWords.keepIt)
        assertTrue(d.calls("DELETE", "/api/backends/prov-gw").isEmpty())
        click(BackendWords.deleteProvider)
        click(BackendWords.remove)
        until("removed") { d.calls("DELETE", "/api/backends/prov-gw").isNotEmpty() }
        until("gone") { !there("Gateway") }
    }

    // ─── Escape, and the two shapes ───

    @Test fun escapeGoesBackAStepAndAsksBeforeLosingWhatWasTyped() = runDesktopComposeUiTest(1200, 1000) {
        openPage()
        // Nothing typed: straight back.
        click("Gateway")
        escape()
        assertEquals(0, fields(BackendWords.nameLabel))
        click("Gateway")
        field(BackendWords.nameLabel).performTextReplacement("Half typed")
        escape()
        shows(word(Str.raw_discard_title))
        click(Ui.abort.text())
        assertEquals(1, fields(BackendWords.nameLabel))
        // Another provider would lose it too.
        click("OpenRouter")
        shows(word(Str.raw_discard_title))
        click(Ui.abort.text())
        click(Ui.go_previous.text())
        shows(word(Str.raw_discard_title))
        click(word(Str.raw_discard_action))
        assertEquals(0, fields(BackendWords.nameLabel))
        escape()
        assertEquals(null, shell.settingsPage)
        assertTrue("Settings is still up", shell.settings)
        assertTrue(d.calls("PUT", "/api/backends/prov-gw").isEmpty())
    }

    @Test fun aWideWindowHasTheEditorBesideTheList() = runDesktopComposeUiTest(1600, 900) {
        openPage()
        shows(Ui.desk_providers_pick.text())
        render("providers-overview-1600x900")
        click("Gateway")
        val list = gatewayRow().getBoundsInRoot()
        val form = field(BackendWords.nameLabel).getBoundsInRoot()
        assertTrue("the form stands beside the list: $list and $form", form.left > list.right)
        render("providers-editor-1600x900")
    }

    @Test fun anOrdinaryWindowHasThemBesideEachOtherToo() = runDesktopComposeUiTest(1200, 800) {
        openPage()
        render("providers-overview-1200x800")
        click("Gateway")
        assertTrue(field(BackendWords.nameLabel).getBoundsInRoot().left > gatewayRow().getBoundsInRoot().right)
        render("providers-editor-1200x800")
    }

    @Test fun aNarrowWindowHasOneAtATime() = runDesktopComposeUiTest(600, 700) {
        up()
        main {
            shell.settings = true
            shell.settingsPage = "providers"
        }
        shows(BackendWords.providersForClaudeCode)
        render("providers-overview-600x700")
        click("Gateway")
        assertEquals(1, fields(BackendWords.nameLabel))
        assertFalse(there(BackendWords.providersForClaudeCode))
        render("providers-editor-600x700")
    }

    // ─── Signing in ───

    private fun identity(condition: String, flow: JSONObject? = null) = JSONObject().put("condition", condition).apply { if (flow != null) put("signinFlow", flow) }

    private fun flow(condition: String, link: String? = null) = JSONObject().put("condition", condition).put("place", "handset").put("signinWay", "plan_signin").apply { if (link != null) put("link", link) }

    private fun signInRoutes() {
        d.ok("POST", "/api/identity/signin", JSONObject().put("identity", identity("signed_out", flow("code_awaited", "https://claude.ai/oauth/x"))))
        d.ok("POST", "/api/identity/signin/passcode", JSONObject().put("success", true))
        d.ok("DELETE", "/api/identity/signin", JSONObject().put("success", true))
    }

    @Test fun theSignInIsBegunAndFinishedWithATypedCode() = runDesktopComposeUiTest(1200, 1000) {
        signInRoutes()
        start(identity = "signed_out")
        openPage()
        click(word(Str.signin_sheet_title))
        click(word(Str.signin_subscription))
        click(word(Str.logon_view_page))
        until("the browser") { desk.browsed.isNotEmpty() }
        assertEquals("https://claude.ai/oauth/x", desk.browsed.single())
        onNode(hasSetTextAction() and hasContentDescription(word(Str.logon_passcode_cue))).performTextReplacement("code-123")
        click(word(Str.deliver))
        until("the code went") { d.calls("POST", "/api/identity/signin/passcode").isNotEmpty() }
        assertEquals("code-123", d.calls("POST", "/api/identity/signin/passcode").single().json.getString("passcode"))
        d.push(FakeDaemon.msg("identity.changed") { put("identity", identity("fine")) })
        until("said") { shell.toast == word(Str.signin_done) }
        until("the panel goes") { !there(word(Str.logon_view_page)) }
        assertEquals("providers", shell.settingsPage)
    }

    @Test fun theSignInIsCancelled() = runDesktopComposeUiTest(1200, 1000) {
        signInRoutes()
        openPage()
        click(word(Str.signin_sheet_title))
        shows(word(Str.signin_replaces, "vega"))
        click(word(Str.signin_subscription))
        shows(word(Str.logon_view_page))
        click(word(Str.abort))
        until("cancelled") { d.calls("DELETE", "/api/identity/signin").isNotEmpty() }
        until("the panel goes") { !there(word(Str.logon_view_page)) }
    }

    // ─── From a session, and back ───

    @Test fun aSessionsLoginOpensTheSignInAndComesBack() = runDesktopComposeUiTest(1700, 1100) {
        d.ok("GET", "/api/shortcuts", JSONObject().put("shortcuts", JSONArray().put(JSONObject().put("handle", "login").put("about", "Sign in").put("stock", true))))
        up()
        choose(name)
        // Ctrl+I's own way to the session sheet.
        until("the pane") { ChatKeys.sheet != null }
        main { ChatKeys.sheet?.invoke() }
        waitForIdle()
        click(word(Str.session_sheet_tab_commands))
        click("/login")
        // The choice of account, with the list beside it.
        shows(word(Str.signin_subscription))
        assertTrue(shell.settings)
        assertEquals(null, shell.toast)
        click(word(Str.abort))
        until("back at the session") { !shell.settings }
        assertEquals("s1", shell.chosen(Kernel.activeId!!))
        assertEquals(null, shell.settingsPage)
    }

    @Test fun aSessionsWayToAProviderComesBackToTheSession() = runDesktopComposeUiTest(1200, 800) {
        up()
        choose(name)
        val window = Launcher(chat = {}, moveChat = {}, documents = { _, _ -> }, document = {}, peek = { _, _, _ -> }, browse = { _, _ -> })
        main { window.withProviderPages(shell).provider("prov-gw", "self_hosted") }
        waitForIdle()
        until("the editor") { fields(BackendWords.nameLabel) == 1 }
        click(Ui.go_previous.text())
        until("back at the session") { !shell.settings }
        assertEquals("s1", shell.chosen(Kernel.activeId!!))
        // Saved: back at the session too.
        main { window.withProviderPages(shell).provider("prov-gw", "self_hosted") }
        click(BackendWords.save)
        until("saved and back") { d.calls("PUT", "/api/backends/prov-gw").isNotEmpty() && !shell.settings }
        // The list: one step, and back.
        main { window.withProviderPages(shell).providers() }
        shows(BackendWords.claudeCode)
        escape()
        until("back again") { !shell.settings }
    }

    private fun main(block: () -> Unit) = DesktopRig.main(block)
}
