package com.prudnikweb.hypernova.ui.screens

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AgentSettingRefused
import com.prudnikweb.hypernova.data.AgentSettingsTooOld
import com.prudnikweb.hypernova.ui.settings.AgentFormScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val PLACEHOLDER = "<hidden on the server>"
private val ROWS = """[
 {"field":"permissions.defaultMode","group":"perms","groupTitle":"Permissions and safety","heading":"Default mode","about":"The schema's words.","widget":"choose_one","condition":"applied","setTo":"bypassPermissions","removable":true,"wantsConfirm":null,"takesEffect":"new_chats","choicesList":[{"setTo":"plan","wantsConfirm":null},{"setTo":"default","wantsConfirm":null},{"setTo":"auto","wantsConfirm":"loosens"}]},
 {"field":"permissions.allow","group":"perms","groupTitle":"Permissions and safety","heading":"Allow","about":"","widget":"jump","condition":"unset","wantsConfirm":null,"removable":false,"page":"policy_lists"},
 {"field":"hooks","group":"commands","groupTitle":"Commands that run","heading":"Hooks","about":"Lifecycle hooks.","widget":"freeform","condition":"applied","setTo":{"Stop":[]},"content":"{\n  \"Stop\": [],\n  \"Start\": {\n    \"a\": \"$PLACEHOLDER\"\n  }\n}","notShown":1,"wantsConfirm":"executes","removable":true},
 {"field":"apiKeyHelper","group":"auth","groupTitle":"Sign-in and credentials","heading":"Api key helper","about":"A script.","widget":"typed","condition":"applied","setTo":"$PLACEHOLDER","notShown":1,"wantsConfirm":"executes","removable":true,"policies":{"minLength":1}},
 {"field":"model","group":"models","groupTitle":"Models","heading":"Model","about":"Which one.","widget":"typed","condition":"unset","wantsConfirm":null,"removable":false},
 {"field":"availableModels","group":"models","groupTitle":"Models","heading":"Available models","about":"Which may be chosen.","widget":"multi","condition":"applied","setTo":["opus"],"wantsConfirm":null,"removable":true,"policies":{"maxItems":2,"noRepeats":true,"itemMinLength":1}},
 {"field":"cleanupPeriodDays","group":"sessions","groupTitle":"Sessions and context","heading":"Cleanup period days","about":"Keeps transcripts.","widget":"number","condition":"unset","fallback":30,"wantsConfirm":null,"removable":false,"policies":{"integer":true,"lower":1}},
 {"field":"verbose","group":"look","groupTitle":"Look and feel","heading":"Verbose","about":"Full output.","widget":"toggle","condition":"unset","fallback":true,"wantsConfirm":null,"removable":false},
 {"field":"showThinkingSummaries","group":"look","groupTitle":"Look and feel","heading":"Show thinking summaries","about":"The schema's own line.","widget":"toggle","condition":"applied","setTo":true,"fallback":false,"wantsConfirm":null,"removable":true,"takesEffect":"maybe_new_chat"},
 {"field":"diffTool","group":"look","groupTitle":"Look and feel","heading":"Diff tool","about":"Where diffs go.","widget":"choose_one","condition":"unset","fallback":"auto","wantsConfirm":null,"removable":false,"notRead":true,"choicesList":[{"setTo":"auto","wantsConfirm":null},{"setTo":"terminal","wantsConfirm":null}]},
 {"field":"allowManagedHooksOnly","group":"managed","groupTitle":"For managed installs","heading":"Allow managed hooks only","about":"Managed.","widget":"readonly","condition":"applied","setTo":true,"content":"true","fixed":"org_policy","wantsConfirm":"unclear","removable":false},
 {"field":"skipDangerousModePermissionPrompt","group":"perms","groupTitle":"Permissions and safety","heading":"Skip dangerous mode permission prompt","about":"Off for good.","widget":"readonly","condition":"applied","setTo":true,"content":"true","fixed":"not_offered","wantsConfirm":"loosens","removable":true},
 {"field":"laterKey","group":"other","groupTitle":"Other","heading":"Later key","about":"","widget":"freeform","condition":"applied","setTo":1,"content":"1","wantsConfirm":"unclear","removable":true,"notInSchema":true}
]"""
private fun reply(rows: String = ROWS, more: String = "") = """{"engine":"claude","reach":"user","comesFrom":{"startPoint":"SchemaStore","licence":"Apache-2.0","fetched":"2026-11-04","checkedAgainst":"Claude Code 2.1.318"},"maskText":"$PLACEHOLDER","condition":"fine","digest":"h1","whyNot":null,"undo":null,"fields":$rows,"hiddenKeys":0$more}"""
private const val SAVED = """{"success":true,"engine":"claude","field":"k","altered":true,"digest":"h2","undo":null}"""

/** Agents & providers › an agent's settings › All settings: each kind of control, through what the server sends. */
@RunWith(RobolectricTestRunner::class)
class AgentFormScreenTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val hub = ExtHub()
    private val screens = mutableListOf<String>()
    private var backs = 0

    @Before fun setUp() = resetPrefs()

    private fun open(json: String = reply()) {
        hub.on("GET /api/engines/preferences/all-fields", json)
        hub.on("PUT /api/engines/preferences/all-fields", SAVED)
        rule.setContent { Harness(spy) { AgentFormScreen(hub, "claude", onBack = { backs++ }, onScreen = { screens += it }) } }
        rule.waitForIdle()
    }
    private fun scrollTo(text: String) {
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(text))
        rule.waitForIdle()
    }
    private fun tap(text: String) {
        scrollTo(text)
        rule.onNodeWithText(text).performClick()
        rule.waitForIdle()
    }
    private fun seen(text: String) { org.junit.Assert.assertTrue("not on screen: $text", rule.onAllNodes(androidx.compose.ui.test.hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()) }
    private fun puts() = hub.calls.filter { it.first == "PUT" }
    private fun lastPut() = puts().last().third!!
    private fun field(label: String) = rule.onNode(hasContentDescription(label))

    @Test fun whatsInTheFileComesFirstAndGroupsStayTheServers() {
        open()
        seen("Search names")
        seen(str(R.string.as_k_mode))
        seen("permissions.defaultMode")
        // The whole label: the row's own words say "Bypass" too.
        rule.onNodeWithText(str(R.string.level_heading_bypass)).assertExists()
        scrollTo("showThinkingSummaries")
    }

    @Config(qualifiers = "+h1600dp")
    @Test fun aKeyTheAppWordsKeepsItsWordsAndOthersUseTheSchemas() {
        open()
        seen(str(R.string.as_k_mode))
        seen(str(R.string.as_k_thinking))
        assertEquals("the schema's title gives way to the row's words", 0, rule.onAllNodesWithText("Show thinking summaries").fetchSemanticsNodes().size)
        seen("Available models")
        rule.onRoot().snap("settings_form_list")
    }

    @Test fun aSearchFindsNamesAndDescriptionsAndSaysWhenNothingMatches() {
        open()
        field(str(R.string.sf_search)).performTextInput("transcripts")
        rule.waitForIdle()
        seen("cleanupPeriodDays")
        assertEquals(0, rule.onAllNodesWithText("permissions.defaultMode").fetchSemanticsNodes().size)
        field(str(R.string.sf_search)).performTextReplacement("nothing like this")
        rule.waitForIdle()
        seen(str(R.string.sf_none))
    }

    @Test fun anUnsetKeyReadsAsUnsetWithItsDefault() {
        open()
        scrollTo("verbose")
        seen(str(R.string.sf_not_set_default, str(R.string.sf_on)))
        scrollTo("cleanupPeriodDays")
        seen(str(R.string.sf_not_set_default, "30"))
    }

    @Test fun aSwitchSavesAtOnceAndAsksNothingWhenPlain() {
        open()
        scrollTo("verbose")
        rule.onNode(hasContentDescription("Verbose")).assertIsOn().performClick()
        rule.waitUntil { puts().isNotEmpty() }
        assertEquals("verbose", lastPut().getString("field"))
        assertEquals("flips what it's drawn as, its default", false, lastPut().getBoolean("setTo"))
        assertEquals("h1", lastPut().getString("expected"))
        assertFalse(lastPut().has("sure"))
        assertTrue(spy.confirms.isEmpty())
        rule.waitUntil { spy.toasts.isNotEmpty() }
        assertEquals(str(R.string.as_saved, hub.computer.name), spy.toasts.last())
    }

    @Test fun aPickerOffersOnlyTheServersChoicesAndAFileHoldingBypassShowsIt() {
        open()
        tap(str(R.string.as_k_mode))
        seen(str(R.string.as_l_plan))
        seen(str(R.string.level_heading_bypass))
        seen(str(R.string.as_when_new_sessions))
        rule.onNodeWithText(str(R.string.level_heading_plan)).performClick()
        rule.waitUntil { puts().isNotEmpty() }
        assertEquals("permissions.defaultMode", lastPut().getString("field"))
        assertEquals("plan", lastPut().getString("setTo"))
    }

    @Test fun whatRunsCodeAsksOneTapInTheServersWordsAndOnlyThenSaysSo() {
        hub.handler = { m, p, body ->
            if (m == "PUT" && p.endsWith("/all-fields") && !body!!.optBoolean("sure")) Result.failure(AgentSettingRefused("confirm_needed", "apiKeyHelper\n\nThis can run a command on the server."))
            else null
        }
        open()
        tap("Api key helper")
        seen(str(R.string.sf_asks_runs))
        field("Api key helper").performTextInput("/opt/new")
        rule.waitForIdle()
        tap(str(R.string.raw_save))
        rule.waitUntil { spy.confirms.isNotEmpty() }
        assertEquals(1, puts().size)
        val c = spy.confirms.single()
        assertTrue(c.mainText.contains("can run a command"))
        assertEquals(str(R.string.sf_change_action), c.intent)
        c.onYes()
        rule.waitUntil { puts().size == 2 }
        assertEquals(true, lastPut().getBoolean("sure"))
        assertEquals("/opt/new", lastPut().getString("setTo"))
    }

    @Test fun aHiddenValueIsNeverPutInTheBoxAndSaveWaitsForANewOne() {
        open()
        tap("Api key helper")
        seen(str(R.string.sf_hidden))
        assertEquals("the mask isn't typed text", 0, rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, androidx.compose.ui.text.AnnotatedString(PLACEHOLDER))).fetchSemanticsNodes().size)
        seen(str(R.string.sf_set_hidden))
        assertTrue(puts().isEmpty())
    }

    @Test fun aNumberIsCheckedAsTypedAndGoesAsANumber() {
        open()
        tap("Cleanup period days")
        field("Cleanup period days").performTextInput("0")
        rule.waitForIdle()
        seen(str(R.string.sf_p_below, "1"))
        field("Cleanup period days").performTextReplacement("1.5")
        rule.waitForIdle()
        seen(str(R.string.sf_p_whole))
        field("Cleanup period days").performTextReplacement("60")
        rule.waitForIdle()
        tap(str(R.string.raw_save))
        rule.waitUntil { puts().isNotEmpty() }
        assertEquals(60, lastPut().getInt("setTo"))
    }

    @Test fun aListAddsAndRemovesAndGoesWhole() {
        open()
        tap("Available models")
        scrollTo("opus")
        field(str(R.string.sf_item_hint)).performTextInput("sonnet")
        rule.waitForIdle()
        tap(str(R.string.sf_add))
        seen("sonnet")
        field(str(R.string.sf_item_hint)).performTextInput("sonnet")
        rule.waitForIdle()
        tap(str(R.string.sf_add))
        seen(str(R.string.sf_p_many, 2))
        rule.onNode(hasContentDescription(str(R.string.sf_item_remove, "sonnet"))).let { }
        rule.onAllNodes(hasContentDescription(str(R.string.sf_item_remove, "sonnet"))).onFirst().performClick()
        rule.waitForIdle()
        tap(str(R.string.raw_save))
        rule.waitUntil { puts().isNotEmpty() }
        val sent = lastPut().get("setTo") as JSONArray
        assertEquals(listOf("opus", "sonnet"), (0 until sent.length()).map { sent.getString(it) })
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.onFirst() = this[0]

    @Config(qualifiers = "+h1400dp")
    @Test fun aJsonRowEditsOnlyThatKeyFoldsAndKeepsThePlaceholderWhereItIs() {
        open()
        tap("Hooks")
        seen(str(R.string.sf_hidden_json, PLACEHOLDER))
        rule.onNode(hasContentDescription(str(R.string.raw_fold, "Start"))).assertExists()
        rule.onRoot().snap("settings_form_json")
        rule.onNode(hasContentDescription(str(R.string.raw_fold, "Start"))).performClick()
        rule.waitForIdle()
        rule.onNode(hasContentDescription(str(R.string.raw_unfold, "Start"))).assertExists()
        // The first row is the text before the first thing that folds: its first two lines.
        val line1 = rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("line 1")))
        line1.performTextReplacement("{\n  \"Stop\": [1],")
        rule.waitForIdle()
        tap(str(R.string.raw_save))
        rule.waitUntil { puts().isNotEmpty() }
        val text = lastPut().getString("valueJson")
        assertTrue("folded parts go too, the mask where it was: $text", text.contains(PLACEHOLDER))
        assertTrue(text.contains("[1]"))
        assertFalse(lastPut().has("setTo"))
    }

    @Test fun aJsonRowThatIsntJsonSaysWhereAndWontSave() {
        open()
        tap("Later key")
        seen(str(R.string.sf_not_in_schema))
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("line 1"))).performTextReplacement("{oops")
        rule.waitForIdle()
        seen("isn't valid JSON")
        scrollTo(str(R.string.raw_save))
        rule.onNodeWithText(str(R.string.raw_save)).performClick()
        rule.waitForIdle()
        assertTrue(puts().isEmpty())
    }

    @Test fun whatHasItsOwnScreenGoesThereAndHasNoControl() {
        open()
        tap("Allow")
        assertEquals(listOf("policy_lists"), screens)
        assertTrue(puts().isEmpty())
    }

    @Test fun anEnterpriseKeyIsReadOnlyAndCantBeRemoved() {
        open()
        tap("Allow managed hooks only")
        seen(str(R.string.sf_ro_managed))
        assertEquals(0, rule.onAllNodesWithText(str(R.string.sf_remove)).fetchSemanticsNodes().size)
    }

    @Test fun aPermissiveKeyHasNoControlAndCanOnlyGo() {
        open()
        tap("Skip dangerous mode permission prompt")
        seen(str(R.string.sf_ro_not_offered))
        tap(str(R.string.sf_remove))
        rule.waitUntil { puts().isNotEmpty() }
        assertEquals("skipDangerousModePermissionPrompt", lastPut().getString("field"))
        assertTrue(lastPut().isNull("setTo"))
    }

    @Test fun whenItAppliesIsSaidOrSaidToBeUnknown() {
        open()
        tap(str(R.string.as_k_thinking))
        seen(str(R.string.as_when_maybe_new_session))
        tap("Verbose")
        seen(str(R.string.sf_when_unknown))
    }

    @Test fun aKeyTheInstalledAgentDoesntCheckSaysItMayDoNothing() {
        open()
        tap("Diff tool")
        seen(str(R.string.sf_not_read, "Claude Code 2.1.318"))
    }

    @Test fun aRefusalStaysUnderItsRowAndWhatsTypedStays() {
        open()
        tap("Model")
        field("Model").performTextInput("opus")
        rule.waitForIdle()
        hub.fails("PUT /api/engines/preferences/all-fields", AgentSettingRefused("file_changed", "That file changed on the server."))
        tap(str(R.string.raw_save))
        rule.waitUntil { rule.onAllNodesWithText("That file changed on the server.").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, androidx.compose.ui.text.AnnotatedString("opus"))).fetchSemanticsNodes().size)
    }

    @Test fun anUndoSaysWhatItPutsBackAndAsksWhenTheServerWants() {
        open(reply(more = ""","x":1""").replace("\"undo\":null", """"undo":{"field":"hooks","wantsConfirm":true}"""))
        hub.handler = { m, p, body ->
            if (m == "POST" && p.endsWith("/revert") && !body!!.optBoolean("sure")) Result.failure(AgentSettingRefused("confirm_needed", "hooks\n\nThis can run a command on the server."))
            else if (m == "POST") Result.success(JSONObject("""{"success":true,"engine":"claude","field":"hooks","digest":"h3"}"""))
            else null
        }
        tap(str(R.string.as_undo_row))
        rule.waitUntil { spy.confirms.isNotEmpty() }
        spy.confirms.single().onYes()
        rule.waitUntil { spy.toasts.isNotEmpty() }
        assertEquals(str(R.string.as_undone, hub.computer.name), spy.toasts.last())
        val sent = hub.calls.last { it.first == "POST" }.third!!
        assertEquals("h1", sent.getString("expected"))
        assertEquals(true, sent.getBoolean("sure"))
    }

    @Test fun aLinkedFileSaysSoAndOffersNoControl() {
        open(reply().replace("\"whyNot\":null", "\"whyNot\":\"jump\""))
        seen(str(R.string.as_why_link, hub.computer.name))
        scrollTo("verbose")
        assertEquals(0, rule.onAllNodes(hasContentDescription("Verbose")).fetchSemanticsNodes().size)
        tap("Model")
        assertEquals(0, rule.onAllNodesWithText(str(R.string.raw_save)).fetchSemanticsNodes().size)
    }

    @Test fun aFileThatIsntValidSaysSoWithNoRows() {
        open(reply(rows = "[]").replace("\"condition\":\"fine\"", "\"condition\":\"malformed\""))
        seen(str(R.string.sf_state_malformed))
    }

    @Test fun anOlderServerSaysSoAndDoesntOfferToTryAgain() {
        hub.fails("GET /api/engines/preferences/all-fields", AgentSettingsTooOld("This server is older than this."))
        rule.setContent { Harness(spy) { AgentFormScreen(hub, "claude", onBack = {}, onScreen = {}) } }
        rule.waitForIdle()
        seen("older than this")
        assertEquals(0, rule.onAllNodesWithText(str(R.string.redo_attempt)).fetchSemanticsNodes().size)
    }

    /** All 142 of a real catalog's size: only what's on screen is composed, and a search reaches the last one. */
    @Test fun aLongListIsLazyAndSearchStillFindsTheEnd() {
        val many = JSONArray((0 until 142).map { i -> JSONObject("""{"field":"key$i","group":"g${i / 12}","groupTitle":"Group ${i / 12}","heading":"Setting number $i","about":"Line $i.","widget":"toggle","condition":"unset","wantsConfirm":null,"removable":false}""") })
        open(reply(rows = many.toString()))
        seen("Setting number 0")
        assertEquals("the last row isn't composed", 0, rule.onAllNodesWithText("Setting number 141").fetchSemanticsNodes().size)
        field(str(R.string.sf_search)).performTextInput("number 141")
        rule.waitForIdle()
        seen("Setting number 141")
    }

    @Test fun leavingWithSomethingTypedAsksFirst() {
        open()
        tap("Model")
        field("Model").performTextInput("opus")
        rule.waitForIdle()
        spy.confirms.clear()
        // The scaffold's back control: a tap on it goes through `leaving`.
        rule.onNode(hasClickLabelOrBack()).performClick()
        rule.waitForIdle()
        assertEquals(0, backs)
        assertEquals(str(R.string.raw_discard_action), spy.confirms.single().intent)
        spy.confirms.single().onYes()
        assertEquals(1, backs)
    }

    private fun hasClickLabelOrBack() = hasContentDescription(str(R.string.go_previous))
}
