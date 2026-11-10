package com.prudnikweb.hypernova.data.providers

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackendWordsTest {
    private val w = BackendWords
    private val clock: (Long) -> String = { "14:05" }

    @Test
    fun agentUpdateWords() {
        assertEquals("Version 2.2.0 is available.", w.versionAvailable("2.2.0"))
        assertEquals("Updating to 2.2.0…", w.updatingTo("2.2.0"))
        assertEquals("Update to 2.2.0", w.updateTo("2.2.0"))
        assertEquals("Version 0.200.0-beta.1 is available.", w.versionAvailable("0.200.0-beta.1"))
        assertEquals("This one can't be updated from here. Agent settings says why.", w.cantUpdateHere)
        assertEquals("To update", w.toUpdate)
    }

    @Test
    fun planNames() {
        assertNull(w.planName(null))
        assertNull(w.planName(""))
        assertNull(w.planName("   "))
        assertEquals("Pro Lite", w.planName("prolite"))
        assertEquals("Pro Lite", w.planName(" ProLite "))
        assertEquals("Pro", w.planName("PRO"))
        assertEquals("Plus", w.planName("plus"))
        assertEquals("Go", w.planName("go"))
        assertEquals("Free", w.planName("free"))
        assertEquals("Team", w.planName("team"))
        assertEquals("Business", w.planName("business"))
        assertEquals("Enterprise", w.planName("enterprise"))
        assertEquals("Edu", w.planName("edu"))
        assertEquals("Max", w.planName("Max"))
        assertEquals("Ultra", w.planName("ultra"))
        assertEquals("Max20x", w.planName("max20x"))
        assertEquals("Already", w.planName("Already"))
    }

    @Test
    fun claudeAccountLines() {
        val s = "studio"
        assertEquals(AccountSummary("Using Claude Max.", false), w.claudeAccountWords(ClaudeAccountState.Fine, "max", s))
        assertEquals(AccountSummary("Signed in to Claude.", false), w.claudeAccountWords(ClaudeAccountState.Fine, null, s))
        assertEquals(AccountSummary("Signed in to Claude.", false), w.claudeAccountWords(ClaudeAccountState.Fine, " ", s))
        assertEquals(AccountSummary("Using Claude Pro.", false), w.claudeAccountWords(ClaudeAccountState.Unknown, "pro", s))
        assertEquals(AccountSummary("Signed in to Claude.", false), w.claudeAccountWords(ClaudeAccountState.Unknown, null, s))
        assertEquals(
            AccountSummary("Waiting at a usage limit until it resets.", false),
            w.claudeAccountWords(ClaudeAccountState.Resting, "pro", s),
        )
        assertEquals(
            AccountSummary("Not signed in on studio. Home has a card for signing back in.", true),
            w.claudeAccountWords(ClaudeAccountState.SignedOut, null, s),
        )
        assertEquals(
            AccountSummary("Claude plan ended. Renew it at claude.ai and sign in again.", true),
            w.claudeAccountWords(ClaudeAccountState.PlanEnded, null, s),
        )
        assertEquals(
            AccountSummary("This account has been put on hold.", true),
            w.claudeAccountWords(ClaudeAccountState.OnHold, null, s),
        )
        assertEquals(AccountSummary("No usage credits left.", true), w.claudeAccountWords(ClaudeAccountState.OutOfCredit, null, s))
    }

    @Test
    fun codexWords() {
        assertEquals("This is version 0.1.0. It needs 0.2.0 or newer to work here.", w.codexTooOld("0.1.0", "0.2.0"))
        assertEquals("This version is too old to work here.", w.codexTooOld(null, "0.2.0"))
        assertEquals("This version is too old to work here.", w.codexTooOld("0.1.0", null))
        assertEquals("Turned off here.", w.codexOff)
        assertEquals("Not signed in. Run codex login on studio.", w.codexSignedOut("studio"))
        assertEquals(
            "Signed in with an API key, so each session is billed.",
            w.codexAccountWords(CodexSignIn(true, true, "plus")),
        )
        assertEquals("Using ChatGPT Plus.", w.codexAccountWords(CodexSignIn(true, false, "plus")))
        assertEquals("Using ChatGPT Pro Lite.", w.codexAccountWords(CodexSignIn(true, false, "prolite")))
        assertEquals("Signed in to ChatGPT.", w.codexAccountWords(CodexSignIn(true, false, null)))
        assertEquals("Connecting to Codex on studio…", w.codexReaching("studio"))
        assertEquals(
            "Start Codex sessions from this app alongside Claude Code's, and see Codex usage on Home.",
            w.codexSwitchDescription(true),
        )
        assertEquals("Start Codex sessions from this app, and see Codex usage on Home.", w.codexSwitchDescription(false))
    }

    @Test
    fun simpleWords() {
        assertEquals("Not on studio.", w.notOnServer("studio"))
        assertEquals("Anthropic", w.kindWord(BackendKind.Subscription))
        assertEquals("OpenRouter", w.kindWord(BackendKind.OpenRouter))
        assertEquals("Compatible endpoint", w.kindWord(BackendKind.Compatible))
        assertEquals(
            "Install Claude Code on studio to route its sessions through other providers from here.",
            w.withoutClaudeCode("studio"),
        )
        assertEquals(
            "New sessions start as Claude Code background sessions, so they also appear in claude agents on studio and " +
                "carry on there. Turned off, they run in this app's own terminals.",
            w.claudeAgentsSwitchDescription("studio"),
        )
        assertEquals("Anthropic, 2.1.0", w.makerLine("Anthropic", "2.1.0"))
        assertEquals("OpenAI", w.makerLine("OpenAI", null))
        assertEquals("OpenRouter, openrouter.ai/api", w.kindAndAddress(BackendKind.OpenRouter, "https://openrouter.ai/api"))
        assertEquals(
            "Compatible endpoint, http://10.0.0.2:4000",
            w.kindAndAddress(BackendKind.Compatible, "http://10.0.0.2:4000"),
        )
        assertEquals("Anthropic", w.kindAndAddress(BackendKind.Subscription, null))
        assertEquals("Models: a, b", w.modelsLine(listOf("a", "b")))
        assertEquals("Change Mine", w.editorTitle("Mine", BackendKind.Compatible))
        assertEquals("Connect OpenRouter", w.editorTitle(null, BackendKind.OpenRouter))
        assertEquals("Connect a service", w.editorTitle(null, BackendKind.Compatible))
        assertEquals("Choose Main model from the list", w.chooseDescription(w.roleLabel(ModelRole.Main)))
        assertEquals("Opus stand-in", w.roleLabel(ModelRole.Opus))
        assertEquals("Sonnet stand-in", w.roleLabel(ModelRole.Sonnet))
        assertEquals("Haiku stand-in", w.roleLabel(ModelRole.Haiku))
        assertEquals("vendor/model-name", w.rolePlaceholder(ModelRole.Main))
        assertEquals("Optional", w.rolePlaceholder(ModelRole.Haiku))
        assertEquals("Remove Mine?", w.removeQuestion("Mine"))
        assertEquals("1 session uses this. It will stop until you move it to another provider.", w.sessionsUsing(1))
        assertEquals("3 sessions use this. They will stop until you move them to another provider.", w.sessionsUsing(3))
        assertEquals("Running sessions keep using it until they end.", w.sessionsUsing(0))
        assertEquals("Mine's models", w.modelsOf("Mine"))
        assertEquals("Nothing matches \"zz\".", w.nothingMatches("zz"))
        assertEquals("Key check: Key accepted.", w.keyCheckDescription("Key accepted."))
        assertEquals("Done.", w.doneNote(null))
        assertEquals("Done. Key accepted.", w.doneNote("Key accepted."))
    }

    @Test
    fun troubleLabels() {
        fun t(kind: BackendTroubleKind, cap: Boolean = false, at: Long? = null) =
            w.troubleWords(BackendTrouble(kind, capReached = cap, freesAtMs = at), 1_000L, clock)
        assertEquals("No credit left", t(BackendTroubleKind.OutOfCredit))
        assertEquals("At its spending cap", t(BackendTroubleKind.OutOfCredit, cap = true))
        assertEquals("Key turned down", t(BackendTroubleKind.KeyRejected))
        assertEquals("Throttled until 14:05", t(BackendTroubleKind.Throttled, at = 2_000L))
        assertEquals("Throttled", t(BackendTroubleKind.Throttled, at = 500L))
        assertEquals("Throttled", t(BackendTroubleKind.Throttled, at = 1_000L))
        assertEquals("Throttled", t(BackendTroubleKind.Throttled))
        assertEquals("Not responding", t(BackendTroubleKind.Silent))
        assertEquals("Can't answer right now", t(BackendTroubleKind.Other))
    }

    @Test
    fun includedTroubleFromAccount() {
        val included = Backend("c", "Claude", BackendKind.Subscription, null, false, ModelPicks(), included = true)
        val other = included.copy(included = false)
        val expected = mapOf(
            ClaudeAccountState.SignedOut to "Not signed in",
            ClaudeAccountState.PlanEnded to "Plan ended",
            ClaudeAccountState.OnHold to "Account held",
            ClaudeAccountState.OutOfCredit to "No usage credit",
            ClaudeAccountState.Resting to "Waiting for a reset",
            ClaudeAccountState.Unknown to "Needs attention",
            ClaudeAccountState.Fine to null,
        )
        expected.forEach { (state, words) ->
            assertEquals(words, w.troubleLabel(included, state, 0L, clock), state.name)
            assertNull(w.troubleLabel(other, state, 0L, clock))
        }
        // Its own trouble comes first.
        val own = included.copy(trouble = BackendTrouble(BackendTroubleKind.Silent))
        assertEquals("Not responding", w.troubleLabel(own, ClaudeAccountState.SignedOut, 0L, clock))
        assertTrue(w.claudeAccountNeedsOwner(ClaudeAccountState.SignedOut))
        assertFalse(w.claudeAccountNeedsOwner(ClaudeAccountState.Resting))
    }

    @Test
    fun spendWordsRules() {
        val credit = BackendTrouble(BackendTroubleKind.OutOfCredit)
        val cap = BackendTrouble(BackendTroubleKind.OutOfCredit, capReached = true)
        assertNull(w.spendWords(null, null))
        assertEquals("$4.20 remaining", w.spendWords(Spend(4.2, 1.0, 3, 50), null))
        assertEquals("$0.00 remaining", w.spendWords(Spend(-3.0, null, null, null), null))
        assertEquals("$0.00 remaining", w.spendWords(Spend(0.0, null, null, null), cap), "a cap reached still says what's left")
        // Credit gone without a cap: the cap's balance isn't shown.
        assertEquals("$1.10 spent today", w.spendWords(Spend(4.2, 1.1, null, null), credit))
        assertNull(w.spendWords(Spend(4.2, null, null, null), credit))
        assertEquals("$1.10 spent today", w.spendWords(Spend(null, 1.1, 37, 50), null))
        assertEquals("37 of 50 free requests left today", w.spendWords(Spend(null, 0.0, 37, 50), null))
        assertEquals("37 of 50 free requests left today", w.spendWords(Spend(null, null, 37, 50), null))
        assertEquals("$0.00 spent today", w.spendWords(Spend(null, 0.0, 37, 0), null))
        assertEquals("$0.00 spent today", w.spendWords(Spend(null, 0.0, null, 50), null))
        assertEquals("$0.00 spent today", w.spendWords(Spend(null, -2.0, null, null), null))
        assertNull(w.spendWords(Spend(null, null, null, 50), null))
        assertNull(w.spendWords(Spend(null, null, null, null), null))
    }

    @Test
    fun dollarsInAnyLocale() {
        val old = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("$4.20", w.dollars(4.2))
            assertEquals("$1234.57", w.dollars(1234.567))
            assertEquals("$0.00", w.dollars(-0.0))
            assertEquals("$0.00", w.dollars(-0.001))
            assertEquals("$0.00", w.dollars(Double.NaN))
        } finally {
            Locale.setDefault(old)
        }
    }

    @Test
    fun verdictWordsByState() {
        fun v(state: KeyCheckState, words: String = "", spend: Spend? = null) = w.verdictWords(KeyCheck(state, words, spend = spend))
        assertEquals("Server says hi.", v(KeyCheckState.KeyRejected, "Server says hi."))
        assertEquals("Key accepted.", v(KeyCheckState.Works))
        assertEquals("Key accepted.", v(KeyCheckState.Works, " "))
        assertEquals("Key accepted, $4.20 remaining.", v(KeyCheckState.Works, spend = Spend(4.2, null, null, null)))
        assertEquals("That key was turned down.", v(KeyCheckState.KeyRejected))
        assertEquals("Key accepted, but there's no credit left.", v(KeyCheckState.NoCredit))
        assertEquals("Too many requests right now. Try again shortly.", v(KeyCheckState.Throttled))
        assertEquals("A server answers there, but it doesn't speak Anthropic's API.", v(KeyCheckState.WrongServer))
        assertEquals("No answer from that address.", v(KeyCheckState.NoAnswer))
    }

    @Test
    fun freshKeyWordsRules() {
        val b = Backend("b", "B", BackendKind.OpenRouter, "https://x", true, ModelPicks(), false)
        assertNull(w.freshKeyWords(b))
        assertEquals("That key was turned down.", w.freshKeyWords(b.copy(trouble = BackendTrouble(BackendTroubleKind.KeyRejected))))
        assertEquals(
            "That key was turned down.",
            w.freshKeyWords(b.copy(spend = Spend(null, null, null, null, SpendReadError.KeyRejected))),
        )
        assertEquals("Key accepted, $2.00 remaining.", w.freshKeyWords(b.copy(spend = Spend(2.0, null, null, null))))
        assertEquals("Key accepted.", w.freshKeyWords(b.copy(spend = Spend(null, null, null, null))))
        assertNull(w.freshKeyWords(b.copy(spend = Spend(2.0, null, null, null, SpendReadError.Unreachable))))
    }

    @Test
    fun noWordIsShoutedOrEllipsised() {
        val all = listOf(
            w.codingAgents, w.providersForClaudeCode, w.providersIntro, w.includedDescription, w.compatibleHelp,
            w.clearTextWarning, w.keyPlaceholderKeep, w.keyPlaceholderNew, w.removedKey, w.modelsHelp, w.copy, w.copied,
            w.connectOpenRouter, w.connectAnotherService, w.change, w.included, w.keyStored, w.noKeyYet, w.topUp,
            w.replaceTheKey, w.testKey, w.save, w.deleteProvider, w.remove, w.keepIt, w.removed, w.backToForm,
            w.notListed, w.filterPlaceholder, w.noBrowser, w.switchFailed, w.codexOnFailed, w.codexOffFailed,
        )
        all.forEach {
            assertFalse(it.length > 1 && it == it.uppercase(), it)
            assertFalse(it.endsWith("..."), it)
        }
    }
}
