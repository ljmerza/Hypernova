package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.ChatDefaults
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.later.LaterWords
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.platform
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.top
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.PANE_TAG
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
 * New session's model and effort controls, through the real screen and hub: Claude Code's Model and (on the subscription) Effort,
 * Codex's model control, what a pick changes, what the start carries and the next form opens on, and Escape with the focus going back.
 * The pickers are the phone's sheets, shown in the middle of the window for now (docs/PLATFORMS.md). It also draws them, in
 * desktop/build/renders as `pickers-*`, at 1600x900, 1200x800 and 600x700.
 */
@OptIn(ExperimentalTestApi::class)
class NewSessionPickersTest {
    private lateinit var d: FakeDaemon
    private val path = "/home/dev/invoices"

    private fun word(key: Str) = DesktopStrings.text(key)
    private val model get() = word(Str.llm)
    private val effort get() = word(Str.effort)

    private fun subscription() = JSONObject().put("ref", "anthropic").put("handle", "Anthropic").put("category", "subscription").put("shipped", true)
    private fun openRouter() = JSONObject().put("ref", "or").put("handle", "OpenRouter").put("category", "openrouter").put("secretStored", true)
    private fun both() = JSONObject().put("present", true).put("isOn", true).put("linked", true)

    private fun world(more: JSONObject.() -> Unit = {}) = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = "An old one"))) {
        put("workspaces", JSONArray().put(JSONObject().put("location", path).put("handle", "invoices").put("recentTime", 2_000).put("chatCount", 1)))
        put("workspacesBase", "/home/dev")
        put("backends", JSONArray().put(subscription()))
        more()
    }

    /** The server's list for the subscription: a default row that runs Opus, and three the person can name. */
    private fun llms() = JSONObject().put(
        "backends",
        JSONArray().put(
            JSONObject().put("backendRef", "anthropic").put("comesFrom", "server").put(
                "llms",
                JSONArray()
                    .put(JSONObject().put("handle", "Default").put("llm", "claude-opus-5-5"))
                    .put(JSONObject().put("handle", "Opus 5.5").put("setTo", "opus").put("llm", "claude-opus-5-5").put("about", "For complex work"))
                    .put(JSONObject().put("handle", "Sonnet 5.5").put("setTo", "sonnet").put("llm", "claude-sonnet-5-5").put("about", "Most efficient"))
                    .put(JSONObject().put("handle", "Haiku 5.5").put("setTo", "haiku").put("llm", "claude-haiku-5-5").put("about", "Fastest")),
            ),
        ),
    )

    /** Codex's list: invented names. The first is the usual one; the second has one level only. */
    private fun codexLlms() = JSONObject().put(
        "llms",
        JSONArray()
            .put(JSONObject().put("setTo", "orbit-2").put("handle", "Orbit 2").put("about", "For everyday work").put("isUsual", true).put("usualEffort", "medium").put("thinkingLevels", JSONArray(listOf("low", "medium", "high"))))
            .put(JSONObject().put("setTo", "orbit-2-mini").put("handle", "Orbit 2 mini").put("about", "Quick and light").put("thinkingLevels", JSONArray(listOf("low")))),
    )

    @Before fun fresh() {
        DesktopRig.reset()
        ChatDefaults.typed = ""
        platform.storage.prefs("hypernova").edit().clear().apply()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = world()
        d.ok("GET", "/api/llms", llms())
        d.ok("POST", "/api/chats", JSONObject().put("chat", session("n1", state = "busy", title = "New one") { put("workspaceName", "invoices") }))
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.isNotEmpty() == true }
        waitForIdle()
    }

    private fun ComposeUiTest.open() {
        onNodeWithText(Ui.fresh_chat.text()).performClick()
        waitForIdle()
        until("the box") { runCatching { box().assertIsFocused() }.isSuccess }
    }

    private fun ComposeUiTest.box() = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(PANE_TAG)) and !hasTestTag(com.prudnikweb.hypernova.desktop.ui.BOX_TAG))

    private fun ComposeUiTest.write(text: String) {
        box().performTextInput(text)
        waitForIdle()
    }

    private fun ComposeUiTest.press(word: String) {
        onNode(hasText(word) and hasAnyAncestor(hasTestTag(PANE_TAG))).performClick()
        waitForIdle()
    }

    /** The control for [heading] in the form, as a reader hears it: the heading, then what it holds. */
    private fun ComposeUiTest.opener(heading: String, value: String): SemanticsNodeInteraction =
        onNode(hasContentDescription("$heading, $value") and hasAnyAncestor(hasTestTag(PANE_TAG)))

    private fun ComposeUiTest.openerNamed(heading: String): SemanticsNodeInteraction =
        onNode(startsWithDescription("$heading, ") and hasAnyAncestor(hasTestTag(PANE_TAG)))

    private fun startsWithDescription(start: String) = SemanticsMatcher("description starts with \"$start\"") { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.startsWith(start) } == true
    }

    /** A picker's row, read out as its name and a full stop first. */
    private fun ComposeUiTest.pickRow(name: String): SemanticsNodeInteraction = onNode(startsWithDescription("$name."))

    private fun ComposeUiTest.pickerIsAway(name: String) = until("the picker is put away") { onAllNodes(startsWithDescription("$name.")).fetchSemanticsNodes().isEmpty() }

    private fun sent(): JSONObject = d.calls("POST", "/api/chats").last().json

    private fun remember(model: String?, effort: String?) {
        ChatDefaults.store(platform.storage, path, "anthropic", model, effort)
    }

    private fun ComposeUiTest.onCodex() {
        d.snapshot = world { put("codex", both()) }
        d.ok("GET", "/api/codex-engine/llms", codexLlms())
    }

    private fun ComposeUiTest.start() {
        write("Fix the export")
        press(Ui.begin.text())
        until("it started") { d.count("POST", "/api/chats") >= 1 }
        until("the form gone") { !shell.newSession }
        waitForIdle()
    }

    // ─── Claude Code ───

    @Test fun claudeCodeShowsTheDefaultModelAndTheRememberedEffort() = runDesktopComposeUiTest(1200, 900) {
        remember("sonnet", "high")
        up()
        open()
        until("the server's list") { d.count("GET", "/api/llms") >= 1 }
        opener(model, "Opus 5.5").assertExists()
        opener(effort, DesktopStrings.text(Str.engine_reasoning_high)).assertExists()
    }

    @Test fun withNothingRememberedItShowsTheDefaultsAndStartSendsNeitherModelNorEffort() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        // The default row runs Opus, and says so.
        opener(model, "Opus 5.5").assertExists()
        opener(effort, word(Str.effort_default)).assertExists()
        start()
        val b = sent()
        assertFalse(b.has("llm"))
        assertFalse(b.has("depth"))
    }

    @Test fun eachOpensItsPickerOnTheChosenRow() = runDesktopComposeUiTest(1200, 900) {
        remember("sonnet", "high")
        up()
        open()
        opener(model, "Opus 5.5").performClick()
        waitForIdle()
        until("the model picker") { runCatching { pickRow("Haiku 5.5").assertExists() }.isSuccess }
        // The model isn't remembered (the owner, 2026-12-20): the server's default row is the chosen one.
        pickRow("Default").assertIsSelected()
        pickRow("Sonnet 5.5").assertIsNotSelected()
        top().performKeyInput { pressKey(Key.Escape) }
        pickerIsAway("Haiku 5.5")
        opener(effort, DesktopStrings.text(Str.engine_reasoning_high)).performClick()
        waitForIdle()
        until("the effort picker") { runCatching { pickRow(DesktopStrings.text(Str.engine_reasoning_low)).assertExists() }.isSuccess }
        pickRow(DesktopStrings.text(Str.engine_reasoning_high)).assertIsSelected()
        pickRow(DesktopStrings.text(Str.engine_reasoning_medium)).assertExists()
    }

    @Test fun aPickChangesTheButtonAndPutsThePickerAway() = runDesktopComposeUiTest(1200, 900) {
        remember("sonnet", "high")
        up()
        open()
        opener(model, "Opus 5.5").performClick()
        until("the model picker") { runCatching { pickRow("Haiku 5.5").assertExists() }.isSuccess }
        pickRow("Haiku 5.5").performClick()
        waitForIdle()
        pickerIsAway("Haiku 5.5")
        opener(model, "Haiku 5.5").assertExists()
        opener(model, "Opus 5.5").assertDoesNotExist()
        val low = DesktopStrings.text(Str.engine_reasoning_low)
        opener(effort, DesktopStrings.text(Str.engine_reasoning_high)).performClick()
        until("the effort picker") { runCatching { pickRow(low).assertExists() }.isSuccess }
        pickRow(low).performClick()
        waitForIdle()
        pickerIsAway(low)
        opener(effort, low).assertExists()
    }

    @Test fun theStartCarriesTheModelAndTheEffortPicked() = runDesktopComposeUiTest(1200, 900) {
        remember("sonnet", "high")
        up()
        open()
        opener(model, "Opus 5.5").performClick()
        until("the model picker") { runCatching { pickRow("Haiku 5.5").assertExists() }.isSuccess }
        pickRow("Haiku 5.5").performClick()
        waitForIdle()
        val low = DesktopStrings.text(Str.engine_reasoning_low)
        opener(effort, DesktopStrings.text(Str.engine_reasoning_high)).performClick()
        until("the effort picker") { runCatching { pickRow(low).assertExists() }.isSuccess }
        pickRow(low).performClick()
        waitForIdle()
        start()
        val b = sent()
        assertEquals("haiku", b.getString("llm"))
        assertEquals("low", b.getString("depth"))
        assertEquals("anthropic", b.getString("backendRef"))
    }

    @Test fun theNextFormOpensOnTheDefaultModelAndTheLastEffort() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        opener(model, "Opus 5.5").performClick()
        until("the model picker") { runCatching { pickRow("Haiku 5.5").assertExists() }.isSuccess }
        pickRow("Haiku 5.5").performClick()
        waitForIdle()
        val medium = DesktopStrings.text(Str.engine_reasoning_medium)
        opener(effort, word(Str.effort_default)).performClick()
        until("the effort picker") { runCatching { pickRow(medium).assertExists() }.isSuccess }
        pickRow(medium).performClick()
        waitForIdle()
        start()
        open()
        // The model goes back to the server's default (the owner, 2026-12-20); Claude Code's effort is remembered.
        opener(model, "Opus 5.5").assertExists()
        opener(effort, medium).assertExists()
    }

    @Test fun effortIsNotOfferedOnAProviderWithoutItAndIsNotSent() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = world { put("backends", JSONArray().put(openRouter())) }
        d.ok("GET", "/api/llms", JSONObject().put("backends", JSONArray()))
        // An effort kept from the subscription, on another provider this time.
        platform.storage.prefs("hypernova").edit().putString("newSession.provider", "or").putString("newSession.effort", "high").apply()
        up()
        open()
        openerNamed(model).assertExists()
        onAllNodes(startsWithDescription("$effort, ") and hasAnyAncestor(hasTestTag(PANE_TAG))).assertCountEquals(0)
        start()
        assertFalse(sent().has("depth"))
        assertEquals("or", sent().getString("backendRef"))
    }

    @Test fun startLaterSendsNeitherModelNorEffort() = runDesktopComposeUiTest(1200, 900) {
        d.ok("POST", "/api/later", JSONObject().put("planned", JSONObject().put("ref", "d1")))
        d.on("GET", "/api/later") { json(200, JSONObject().put("scheduled", JSONArray())) }
        remember("sonnet", "high")
        up()
        open()
        write("Fix the export")
        onNodeWithText(Ui.begin.text()).performMouseInput { rightClick(center) }
        waitForIdle()
        onNodeWithText(LaterWords.startLater()).performClick()
        waitForIdle()
        onNodeWithText(LaterWords.whenMyLimitResets()).performClick()
        until("it's kept") { d.count("POST", "/api/later") == 1 }
        val b = d.calls("POST", "/api/later").last().json.getJSONObject("startChat")
        assertFalse(b.has("llm"))
        assertFalse(b.has("depth"))
        assertEquals(0, d.count("POST", "/api/chats"))
    }

    // ─── Codex ───

    @Test fun codexShowsItsModelControlAndNoEffortAndSendsItsModelAndEffort() = runDesktopComposeUiTest(1200, 900) {
        onCodex()
        up()
        open()
        press(Ui.engine_worker_codex.text())
        // None chosen: Codex's usual model by its name, as the phone's codexLlmName says it.
        until("the model control") { runCatching { opener(model, "Orbit 2").assertExists() }.isSuccess }
        onAllNodes(startsWithDescription("$effort, ") and hasAnyAncestor(hasTestTag(PANE_TAG))).assertCountEquals(0)
        openerNamed(model).performClick()
        until("Codex's models") { runCatching { pickRow("Orbit 2 mini").assertExists() }.isSuccess }
        pickRow("Orbit 2").assertIsSelected()
        pickRow("Orbit 2 mini").assertExists()
        pickRow("Orbit 2").performClick()
        onNodeWithText(DesktopStrings.text(Str.engine_reasoning_high)).performClick()
        onNodeWithText(DesktopStrings.text(Str.engine_complete)).performClick()
        waitForIdle()
        pickerIsAway("Orbit 2 mini")
        // What the control says now is the model and its effort.
        onAllNodes(startsWithDescription("$model, ") and hasText(DesktopStrings.text(Str.engine_reasoning_high), substring = true) and hasAnyAncestor(hasTestTag(PANE_TAG))).assertCountEquals(1)
        start()
        val b = sent()
        assertEquals("codex", b.getString("engine"))
        assertEquals("orbit-2", b.getString("llm"))
        assertEquals("high", b.getString("depth"))
        assertFalse(b.has("backendRef"))
    }

    @Test fun afterACodexStartTheNextFormOpensOnTheDefaultModel() = runDesktopComposeUiTest(1200, 900) {
        onCodex()
        up()
        open()
        press(Ui.engine_worker_codex.text())
        until("the model control") { runCatching { openerNamed(model).assertExists() }.isSuccess }
        openerNamed(model).performClick()
        until("Codex's models") { runCatching { pickRow("Orbit 2 mini").assertExists() }.isSuccess }
        pickRow("Orbit 2 mini").performClick()
        onNodeWithText(DesktopStrings.text(Str.engine_complete)).performClick()
        waitForIdle()
        start()
        assertEquals("orbit-2-mini", sent().getString("llm"))
        open()
        until("the model control") { runCatching { openerNamed(model).assertExists() }.isSuccess }
        openerNamed(model).performClick()
        until("Codex's models") { runCatching { pickRow("Orbit 2 mini").assertExists() }.isSuccess }
        // The model goes back to the server's default (the owner, 2026-12-20).
        pickRow("Orbit 2 mini").assertIsNotSelected()
    }

    // ─── Escape and the focus ───

    @Test fun escapePutsEachPickerAwayAndTheFocusGoesBackToItsButton() = runDesktopComposeUiTest(1200, 900) {
        remember("sonnet", "high")
        up()
        open()
        opener(model, "Opus 5.5").performClick()
        until("the model picker") { runCatching { pickRow("Haiku 5.5").assertExists() }.isSuccess }
        top().performKeyInput { pressKey(Key.Escape) }
        pickerIsAway("Haiku 5.5")
        until("the focus is back on Model") { runCatching { opener(model, "Opus 5.5").assertIsFocused() }.isSuccess }
        val high = DesktopStrings.text(Str.engine_reasoning_high)
        opener(effort, high).performClick()
        until("the effort picker") { runCatching { pickRow(DesktopStrings.text(Str.engine_reasoning_low)).assertExists() }.isSuccess }
        top().performKeyInput { pressKey(Key.Escape) }
        pickerIsAway(DesktopStrings.text(Str.engine_reasoning_low))
        until("the focus is back on Effort") { runCatching { opener(effort, high).assertIsFocused() }.isSuccess }
        // Nothing was changed by looking.
        opener(model, "Opus 5.5").assertExists()
    }

    @Test fun escapePutsCodexsPickerAwayAndTheFocusGoesBack() = runDesktopComposeUiTest(1200, 900) {
        onCodex()
        up()
        open()
        press(Ui.engine_worker_codex.text())
        until("the model control") { runCatching { openerNamed(model).assertExists() }.isSuccess }
        openerNamed(model).performClick()
        until("Codex's models") { runCatching { pickRow("Orbit 2 mini").assertExists() }.isSuccess }
        top().performKeyInput { pressKey(Key.Escape) }
        pickerIsAway("Orbit 2 mini")
        until("the focus is back on Model") { runCatching { opener(model, "Orbit 2").assertIsFocused() }.isSuccess }
    }

    // ─── Pictures ───

    /** One picture at each of the three sizes: [make] brings what's to be seen on screen. */
    private fun atEverySize(name: String, make: ComposeUiTest.() -> Unit) {
        for ((w, h, label) in listOf(Triple(1600, 900, "wide"), Triple(1200, 800, "ordinary"), Triple(600, 700, "narrow"))) {
            DesktopRig.reset()
            ChatDefaults.typed = ""
            runDesktopComposeUiTest(w, h) {
                make()
                val file = render("pickers-$name-$label")
                assertTrue("$file", file.exists() && file.length() > 0)
            }
        }
    }

    @Test fun drawsTheControls() = atEverySize("controls") {
        remember("sonnet", "high")
        up()
        open()
        until("the server's list") { d.count("GET", "/api/llms") >= 1 }
    }

    @Test fun drawsTheModelPicker() = atEverySize("model-picker") {
        remember("sonnet", "high")
        up()
        open()
        opener(model, "Opus 5.5").performClick()
        until("the model picker") { runCatching { pickRow("Haiku 5.5").assertExists() }.isSuccess }
    }

    @Test fun drawsTheEffortPicker() = atEverySize("effort-picker") {
        remember("sonnet", "high")
        up()
        open()
        opener(effort, DesktopStrings.text(Str.engine_reasoning_high)).performClick()
        until("the effort picker") { runCatching { pickRow(DesktopStrings.text(Str.engine_reasoning_low)).assertExists() }.isSuccess }
    }

    @Test fun drawsCodex() = atEverySize("codex") {
        onCodex()
        up()
        open()
        press(Ui.engine_worker_codex.text())
        until("the model control") { runCatching { openerNamed(model).assertExists() }.isSuccess }
    }

    @Test fun drawsCodexAfterAPick() = atEverySize("codex-picked") {
        onCodex()
        up()
        open()
        press(Ui.engine_worker_codex.text())
        until("the model control") { runCatching { openerNamed(model).assertExists() }.isSuccess }
        openerNamed(model).performClick()
        until("Codex's models") { runCatching { pickRow("Orbit 2 mini").assertExists() }.isSuccess }
        pickRow("Orbit 2 mini").performClick()
        onNodeWithText(DesktopStrings.text(Str.engine_complete)).performClick()
        waitForIdle()
        pickerIsAway("Orbit 2 mini")
    }

    @Test fun drawsCodexsPicker() = atEverySize("codex-picker") {
        onCodex()
        up()
        open()
        press(Ui.engine_worker_codex.text())
        until("the model control") { runCatching { openerNamed(model).assertExists() }.isSuccess }
        openerNamed(model).performClick()
        until("Codex's models") { runCatching { pickRow("Orbit 2 mini").assertExists() }.isSuccess }
    }
}
