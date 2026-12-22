package com.prudnikweb.hypernova.ui.providers

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import com.prudnikweb.hypernova.data.providers.Backend
import com.prudnikweb.hypernova.data.providers.BackendKind
import com.prudnikweb.hypernova.data.providers.BackendTrouble
import com.prudnikweb.hypernova.data.providers.BackendTroubleKind
import com.prudnikweb.hypernova.data.providers.BackendWords
import com.prudnikweb.hypernova.data.providers.ClaudeAccountState
import com.prudnikweb.hypernova.data.providers.CodexSignIn
import com.prudnikweb.hypernova.data.providers.ModelPicks
import com.prudnikweb.hypernova.data.providers.OverviewFacts
import com.prudnikweb.hypernova.data.providers.Reply
import com.prudnikweb.hypernova.data.providers.Spend
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OverviewRecorder {
    val refreshed = mutableListOf<String>()
    val said = mutableListOf<String>()
    val opened = mutableListOf<String>()
    var browserWorks = true
    val copied = mutableListOf<String>()
    val editors = mutableListOf<Pair<String?, BackendKind>>()
    val settings = mutableListOf<AgentId>()
    val backgroundAsks = mutableListOf<Boolean>()
    var backgroundReply = CompletableDeferred<Reply<Unit>>()
    val codexAsks = mutableListOf<Boolean>()
    var codexReply = CompletableDeferred<Reply<Unit>>()
    val updates = mutableListOf<AgentId>()

    fun host() = OverviewHost(
        refreshSpend = { refreshed += it; if (it == "boom") error("no") },
        setBackgroundSessions = { backgroundAsks += it; backgroundReply.await() },
        setCodexInUse = { codexAsks += it; codexReply.await() },
        openAgentSettings = { settings += it },
        openEditor = { id, kind -> editors += id to kind },
        openPage = { opened += it; browserWorks },
        copy = { copied += it },
        say = { said += it },
        shortModelName = { it.substringAfterLast('/') },
        clockWords = { "14:05" },
        updateAgent = { updates += it },
    )
}

class OverviewTest {
    @get:Rule
    val rule = createComposeRule()

    private val now = 1_000_000L

    private fun show(f: OverviewFacts, rec: OverviewRecorder = OverviewRecorder()): OverviewRecorder {
        rule.setContent {
            AgentsAndBackendsPage(f, TestLook, rec.host(), nowMs = now, modifier = Tall)
        }
        rule.waitForIdle()
        return rec
    }

    private fun ComposeContentTestRule.button(text: String) =
        onNode(hasText(text) and hasClickAction() and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))

    private fun assertInOrder(vararg words: String) {
        val all = rule.texts()
        var at = -1
        words.forEach { w ->
            val i = all.withIndex().indexOfFirst { (idx, t) -> idx > at && t == w }
            assertTrue(i > at, "\"$w\" out of order in $all")
            at = i
        }
    }

    @Test
    fun sectionsAndBlocksInOrder() {
        show(facts(claude = claude(background = true), backends = listOf(included, openRouter())))
        assertFalse("Coding agents" in rule.texts(), "the bands say what each block is")
        assertInOrder(
            "Claude Code", "Anthropic, 2.1.0", "Using Claude Max.", "Account on the web", "claude.ai", "Agent settings",
            BackendWords.claudeSettingsDescription, "Run sessions under claude agents",
            "Codex", "OpenAI, 0.170.0", "Using ChatGPT Plus.", "Account on the web", "chatgpt.com", "Agent settings",
            BackendWords.codexSettingsDescription, "Use Codex here",
            "Providers for Claude Code", BackendWords.providersIntro, "Claude subscription", "My OpenRouter",
            "Connect OpenRouter", "Connect another service",
        )
        rule.assertPlainText()
    }

    @Test
    fun claudeNotInstalled() {
        val rec = show(facts(claude = claude(installed = false, version = "2.1.0", background = true)))
        val all = rule.texts()
        assertTrue("Anthropic" in all)
        assertFalse(all.any { it.startsWith("Anthropic, ") }, "no version when not installed")
        assertEquals("muted", rule.colourOf("Claude Code"))
        assertEquals("faint", rule.colourOf("Not on studio."))
        assertEquals(1, rule.onAllNodesWithText("Account on the web").fetchSemanticsNodes().size, "only Codex's")
        assertFalse("Run sessions under claude agents" in all)
        assertTrue(BackendWords.withoutClaudeCode("studio") in all)
        assertEquals("faint", rule.colourOf(BackendWords.withoutClaudeCode("studio")))
        assertFalse("Connect OpenRouter" in all)
        assertFalse("Claude subscription" in all)
        assertFalse(BackendWords.providersIntro in all)
        assertEquals("Start Codex sessions from this app, and see Codex usage on Home.", all.first { it.startsWith("Start Codex") })
        assertTrue(rec.refreshed.isEmpty())
    }

    @Test
    fun claudeAccountLinesAndColours() {
        val cases = listOf(
            Triple(ClaudeAccountState.Fine, "Using Claude Max.", "muted"),
            Triple(ClaudeAccountState.Unknown, "Using Claude Max.", "muted"),
            Triple(ClaudeAccountState.Resting, "Waiting at a usage limit until it resets.", "muted"),
            Triple(ClaudeAccountState.SignedOut, "Not signed in on studio. Home has a card for signing back in.", "warning"),
            Triple(ClaudeAccountState.PlanEnded, "Claude plan ended. Renew it at claude.ai and sign in again.", "warning"),
            Triple(ClaudeAccountState.OnHold, "This account has been put on hold.", "warning"),
            Triple(ClaudeAccountState.OutOfCredit, "No usage credits left.", "warning"),
        )
        var current by mutableStateOf(cases.first().first)
        rule.setContent {
            AgentsAndBackendsPage(
                facts(claude = claude(account = current)),
                TestLook,
                OverviewRecorder().host(),
                now,
                Tall,
            )
        }
        cases.forEach { (state, words, colour) ->
            current = state
            rule.waitForIdle()
            assertEquals(colour, rule.colourOf(words), state.name)
        }
    }

    @Test
    fun claudeSwitchFollowsTapThenServer() {
        val rec = show(facts(claude = claude(background = false)))
        val switch = rule.onNode(isToggleable() and hasText("Run sessions under claude agents"))
        switch.assertIsOff().assertIsEnabled()
        switch.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        switch.tap()
        rule.waitForIdle()
        switch.assertIsOn().assertIsNotEnabled()
        // A second tap while waiting does nothing.
        switch.tap()
        rule.waitForIdle()
        assertEquals(listOf(true), rec.backgroundAsks)
        rec.backgroundReply.complete(Reply.Declined("nope", ""))
        rule.waitForIdle()
        switch.assertIsOff().assertIsEnabled()
        assertEquals(listOf("That change didn't go through."), rec.said)

        rec.backgroundReply = CompletableDeferred()
        switch.tap()
        rec.backgroundReply.complete(Reply.Declined(null, "The server is busy."))
        rule.waitForIdle()
        assertEquals("The server is busy.", rec.said.last())
    }

    @Test
    fun claudeSwitchSettlesOnTheServersValue() {
        val rec = OverviewRecorder()
        var f by mutableStateOf(facts(claude = claude(background = false)))
        rule.setContent { AgentsAndBackendsPage(f, TestLook, rec.host(), now, Tall) }
        val switch = rule.onNode(isToggleable() and hasText("Run sessions under claude agents"))
        switch.tap()
        rule.waitForIdle()
        f = facts(claude = claude(background = true))
        rec.backgroundReply.complete(Reply.Done(Unit))
        rule.waitForIdle()
        switch.assertIsOn().assertIsEnabled()
        assertTrue(rec.said.isEmpty())
    }

    @Test
    fun claudeSwitchHiddenWhenServerDoesNotSay() {
        show(facts(claude = claude(background = null)))
        assertFalse("Run sessions under claude agents" in rule.texts())
    }

    @Test
    fun codexNotOnServer() {
        val rec = show(facts(codex = null))
        assertEquals("muted", rule.colourOf("Codex"))
        assertInOrder("Codex", "OpenAI", "Not on studio.", "To install", "npm i -g @openai/codex", "Copy", "Providers for Claude Code")
        assertFalse("chatgpt.com" in rule.texts())
        assertFalse("Use Codex here" in rule.texts())
        rule.button("Copy").tap()
        assertEquals(listOf("npm i -g @openai/codex"), rec.copied)
        assertEquals(listOf("Copied."), rec.said)
    }

    @Test
    fun codexTooOldWithNumbers() {
        val rec = show(facts(codex = codexFacts(usable = false, version = "0.90.0", oldest = "0.100.0", problem = "Too old.")))
        val words = "This is version 0.90.0. It needs 0.100.0 or newer to work here."
        assertEquals("warning", rule.colourOf(words))
        assertInOrder(words, "To update", "codex update", "Copy")
        assertFalse("Too old." in rule.texts(), "problem hidden after case 1")
        assertTrue("Use Codex here" in rule.texts())
        rule.button("Copy").tap()
        assertEquals(listOf("codex update"), rec.copied)
    }

    @Test
    fun codexTooOldWithoutNumbers() {
        show(facts(codex = codexFacts(usable = false, inUse = false, version = "0.90.0", oldest = null)))
        assertEquals("warning", rule.colourOf("This version is too old to work here."))
        assertFalse("Turned off here." in rule.texts())
        assertFalse("Use Codex here" in rule.texts(), "neither usable nor in use")
    }

    @Test
    fun codexOff() {
        show(facts(codex = codexFacts(inUse = false, signIn = CodexSignIn(false, false, null))))
        assertEquals("faint", rule.colourOf("Turned off here."))
        assertFalse(rule.texts().any { it.startsWith("Not signed in.") })
        assertTrue("Use Codex here" in rule.texts())
    }

    @Test
    fun codexSignedOut() {
        val rec = show(facts(codex = codexFacts(signIn = CodexSignIn(false, false, null), problem = "Login needed.")))
        assertEquals("warning", rule.colourOf("Not signed in. Run codex login on studio."))
        assertInOrder("Not signed in. Run codex login on studio.", "To sign in", "codex login")
        assertFalse("Login needed." in rule.texts())
        rule.button("Copy").tap()
        assertEquals(listOf("codex login"), rec.copied)
    }

    @Test
    fun codexSignedInEachWay() {
        var signIn by mutableStateOf<CodexSignIn?>(CodexSignIn(true, true, "plus"))
        rule.setContent {
            AgentsAndBackendsPage(facts(codex = codexFacts(signIn = signIn)), TestLook, OverviewRecorder().host(), now, Tall)
        }
        assertEquals("muted", rule.colourOf("Signed in with an API key, so each session is billed."))
        signIn = CodexSignIn(true, false, "pro")
        rule.waitForIdle()
        assertEquals("muted", rule.colourOf("Using ChatGPT Pro."))
        signIn = CodexSignIn(true, false, null)
        rule.waitForIdle()
        assertEquals("muted", rule.colourOf("Signed in to ChatGPT."))
        signIn = null
        rule.waitForIdle()
        val all = rule.texts()
        assertFalse(all.any { it.startsWith("Signed in") || it.startsWith("Using ChatGPT") })
    }

    @Test
    fun codexProblemShownWhenInUseOrUnusable() {
        var c by mutableStateOf(codexFacts(problem = "The app server crashed."))
        rule.setContent {
            AgentsAndBackendsPage(facts(codex = c), TestLook, OverviewRecorder().host(), now, Tall)
        }
        assertEquals("warning", rule.colourOf("The app server crashed."))
        // Not in use but usable: hidden.
        c = codexFacts(inUse = false, problem = "The app server crashed.")
        rule.waitForIdle()
        assertFalse("The app server crashed." in rule.texts())
        // Not usable and not outdated (no version): shown.
        c = codexFacts(usable = false, inUse = false, version = null, problem = "Not found on PATH.")
        rule.waitForIdle()
        assertEquals("warning", rule.colourOf("Not found on PATH."))
        // Blank: hidden, and reaching shown instead when in use, usable and not reached.
        c = codexFacts(reached = false, problem = "  ")
        rule.waitForIdle()
        assertEquals("faint", rule.colourOf("Connecting to Codex on studio…"))
        // A problem wins over reaching.
        c = codexFacts(reached = false, problem = "Broken.")
        rule.waitForIdle()
        assertFalse("Connecting to Codex on studio…" in rule.texts())
        assertTrue("Broken." in rule.texts())
        // Reached: no reaching words.
        c = codexFacts(reached = true)
        rule.waitForIdle()
        assertFalse("Connecting to Codex on studio…" in rule.texts())
    }

    @Test
    fun codexSwitchDescriptionsAndFailures() {
        val rec = show(facts(codex = codexFacts(inUse = false)))
        assertTrue(BackendWords.codexSwitchDescription(true) in rule.texts())
        val switch = rule.onNode(isToggleable() and hasText("Use Codex here"))
        switch.assertIsOff()
        switch.tap()
        rule.waitForIdle()
        switch.assertIsOn().assertIsNotEnabled()
        switch.tap()
        rec.codexReply.complete(Reply.Declined(null, " "))
        rule.waitForIdle()
        assertEquals(listOf(true), rec.codexAsks)
        assertEquals(listOf("Couldn't start using Codex."), rec.said)
        switch.assertIsOff()
    }

    @Test
    fun codexSwitchOffFailure() {
        val rec = show(facts(codex = codexFacts(inUse = true)))
        val switch = rule.onNode(isToggleable() and hasText("Use Codex here"))
        switch.assertIsOn()
        switch.tap()
        rec.codexReply.complete(Reply.Declined(null, ""))
        rule.waitForIdle()
        assertEquals(listOf(false), rec.codexAsks)
        assertEquals(listOf("Couldn't stop using Codex."), rec.said)
        switch.assertIsOn()
    }

    @Test
    fun webLinksAndSettings() {
        val rec = show(facts())
        val rows = rule.onAllNodes(hasText("Account on the web") and hasClickAction())
        rows[0].tap()
        rows[1].tap()
        assertEquals(listOf("https://claude.ai/settings/usage", "https://chatgpt.com/#settings"), rec.opened)
        assertTrue(rec.said.isEmpty())
        rec.browserWorks = false
        rows[0].tap()
        assertEquals(listOf("No browser here could open that."), rec.said)
        val settings = rule.onAllNodes(hasText("Agent settings") and hasClickAction())
        settings[0].tap()
        settings[1].tap()
        assertEquals(listOf(AgentId.Claude, AgentId.Codex), rec.settings)
    }

    @Test
    fun providerRows() {
        val withModels = openRouter(picks = ModelPicks(main = " anthropic/claude-sonnet-4 ", opus = "anthropic/claude-opus-4", sonnet = "anthropic/claude-sonnet-4", haiku = ""))
        val noKey = compatible(keyStored = false)
        val rec = show(facts(backends = listOf(included, withModels, noKey)))
        // Included: not tappable.
        rule.onNode(hasText("Claude subscription"), useUnmergedTree = false).assertHasNoClickAction()
        assertEquals("muted", rule.colourOf(BackendWords.includedDescription))
        assertEquals("accent", rule.colourOf("Included"))
        // The others open the editor, labelled Change.
        val row = rule.onNode(hasText("My OpenRouter") and hasClickAction())
        row.assert(SemanticsMatcher("click label Change") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Change" })
        row.tap()
        rule.onNode(hasText("LiteLLM box") and hasClickAction()).tap()
        assertEquals(listOf<Pair<String?, BackendKind>>("or" to BackendKind.OpenRouter, "lite" to BackendKind.Compatible), rec.editors)
        // Kind and address.
        assertTrue("OpenRouter, openrouter.ai/api" in rule.texts())
        assertTrue("Compatible endpoint, http://192.168.1.4:4000" in rule.texts())
        // Models, by short names, described with full ids.
        assertEquals("muted", rule.colourOf("Models: claude-sonnet-4, claude-opus-4"))
        rule.onNode(hasContentDescription("Models: anthropic/claude-sonnet-4, anthropic/claude-opus-4"), useUnmergedTree = true).assertExists()
        // Key states.
        assertEquals("accent", rule.colourOf("Key stored"))
        assertEquals("warning", rule.colourOf("No key yet"))
        assertFalse(rule.texts().any { it.startsWith("Models:") && it.contains("LiteLLM") })
        // Add buttons.
        rule.button("Connect OpenRouter").tap()
        rule.button("Connect another service").tap()
        assertEquals(null to BackendKind.OpenRouter, rec.editors[2])
        assertEquals(null to BackendKind.Compatible, rec.editors[3])
        assertFalse("Top up" in rule.texts())
        assertFalse("Replace the key" in rule.texts())
    }

    @Test
    fun troubleAndSpendOnRows() {
        val outOfCredit = openRouter("a").copy(
            name = "Broke",
            trouble = BackendTrouble(BackendTroubleKind.OutOfCredit, detail = "Add credits to continue."),
            spend = Spend(3.0, 0.25, null, null),
        )
        val rejected = compatible("b").copy(name = "Turned", trouble = BackendTrouble(BackendTroubleKind.KeyRejected))
        val throttled = openRouter("c").copy(
            name = "Busy",
            trouble = BackendTrouble(BackendTroubleKind.Throttled, freesAtMs = now + 60_000),
            spend = Spend(4.2, null, null, null),
        )
        val compatOut = compatible("d").copy(name = "Compat broke", trouble = BackendTrouble(BackendTroubleKind.OutOfCredit, capReached = true))
        val rec = show(facts(claude = claude(account = ClaudeAccountState.Resting), backends = listOf(included, outOfCredit, rejected, throttled, compatOut)))
        assertEquals("muted", rule.colourOf("Add credits to continue."))
        assertEquals("warning", rule.colourOf("No credit left"))
        assertEquals("warning", rule.colourOf("$0.25 spent today"))
        assertEquals("warning", rule.colourOf("Key turned down"))
        assertEquals("warning", rule.colourOf("Throttled until 14:05"))
        assertEquals("muted", rule.colourOf("$4.20 remaining"))
        assertEquals("warning", rule.colourOf("At its spending cap"))
        // The included one takes the account's state, muted when the owner needn't act.
        assertEquals("muted", rule.colourOf("Waiting for a reset"))
        // Top up only for an OpenRouter out of credit; Replace the key for a tappable rejected one.
        assertEquals(1, rule.onAllNodes(hasText("Top up") and hasClickAction()).fetchSemanticsNodes().size)
        assertEquals(1, rule.onAllNodes(hasText("Replace the key") and hasClickAction()).fetchSemanticsNodes().size)
        rule.button("Top up").tap()
        assertEquals(listOf("https://openrouter.ai/settings/credits"), rec.opened)
        rec.browserWorks = false
        rule.button("Top up").tap()
        assertEquals(listOf("No browser here could open that."), rec.said)
        rule.button("Replace the key").tap()
        assertEquals(listOf<Pair<String?, BackendKind>>("b" to BackendKind.Compatible), rec.editors)
        rule.assertPlainText()
    }

    @Test
    fun includedTroubleWarnsWhenOwnerMustAct() {
        val ownTrouble = included.copy(trouble = BackendTrouble(BackendTroubleKind.KeyRejected))
        show(facts(claude = claude(account = ClaudeAccountState.SignedOut), backends = listOf(ownTrouble)))
        assertEquals("warning", rule.colourOf("Key turned down"))
        assertFalse("Replace the key" in rule.texts(), "the included row isn't tappable")
    }

    @Test
    fun includedTroubleMutedForOwnTroubleWhenAccountFine() {
        val throttled = included.copy(trouble = BackendTrouble(BackendTroubleKind.Throttled, freesAtMs = now - 1))
        show(facts(backends = listOf(throttled)))
        assertEquals("muted", rule.colourOf("Throttled"))
    }

    @Test
    fun refreshSpendOnceForOpenRoutersWithKeys() {
        val f = facts(backends = listOf(included, openRouter("or1"), openRouter("or2", keyStored = false), compatible("c"), openRouter("boom")))
        val rec = OverviewRecorder()
        var tick by mutableStateOf(0L)
        rule.setContent { AgentsAndBackendsPage(f, TestLook, rec.host(), now + tick, Tall) }
        rule.waitForIdle()
        tick = 5
        rule.waitForIdle()
        assertEquals(listOf("or1", "boom"), rec.refreshed)
    }
}
