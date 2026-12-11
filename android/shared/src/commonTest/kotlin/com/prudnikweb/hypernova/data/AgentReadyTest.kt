package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Only an agent that's set up can be picked for a new session (data/AgentReady.kt; owner, 2026-11-10): what
 * counts as set up for each agent, which one the sheet is on, and the lines it says.
 */
class AgentReadyTest {
    private val now = 1_000_000_000L
    private val claude = ClaudeFacts(true, "2.1.330")
    private val subscription = BackendInfo("anthropic", "Claude subscription", "anthropic", null, secretStored = false, llms = BackendLlms(), shipped = true)
    private val openRouter = BackendInfo("or", "OpenRouter", "openrouter", null, secretStored = true, llms = BackendLlms(), shipped = false)
    private fun codex(available: Boolean = true, enabled: Boolean = true, signedIn: Boolean? = true, problem: String? = null) =
        CodexFacts(present = available, isOn = enabled, linked = true, issue = problem, identity = signedIn?.let { CodexIdentity(it, "chatgpt", "plus") })
    private fun of(claude: ClaudeFacts? = this.claude, codex: CodexFacts? = codex(), account: Identity = Identity.Fine, providers: List<BackendInfo> = listOf(subscription)) =
        AgentReady.of(claude, codex, account, providers, now)

    @Test fun bothSetUp() {
        val r = of()
        assertTrue(r.claudeReady && r.codexReady && r.any && r.choice)
        assertEquals(EngineKind.CODEX, r.on(EngineKind.CODEX))
        assertEquals(EngineKind.CLAUDE, r.on(EngineKind.CLAUDE))
        assertTrue(r.reasons(subscriptionSays = false).isEmpty())
    }

    @Test fun claudeCodeSignedOutOrWithoutAPlanIsntSetUpUnlessAnotherProviderCanRunIt() {
        val out = of(account = Identity(condition = Identity.SIGNED_OUT))
        assertEquals(NotReady.ClaudeSignedOut, out.claude)
        assertTrue(out.codexReady)
        // A remembered Claude Code falls back to Codex, which is ready.
        assertEquals(EngineKind.CODEX, out.on(EngineKind.CLAUDE))
        assertEquals(listOf(NotReady.ClaudeSignedOut), out.reasons(subscriptionSays = false))
        assertEquals(NotReady.ClaudeNoPlan, of(account = Identity(condition = Identity.PLAN_ABSENT)).claude)
        // OpenRouter with its key can run it: set up.
        assertNull(of(account = Identity(condition = Identity.SIGNED_OUT), providers = listOf(subscription, openRouter)).claude)
        // One in trouble itself can't.
        val broke = openRouter.copy(standing = BackendStatus("bad_key", "Key rejected", null))
        assertEquals(NotReady.ClaudeSignedOut, of(account = Identity(condition = Identity.SIGNED_OUT), providers = listOf(subscription, broke)).claude)
    }

    @Test fun aLimitOrAHoldIsntNotSetUp() {
        assertNull(of(account = Identity(condition = Identity.PAUSED_NOW)).claude)
        assertNull(of(account = Identity(condition = Identity.CREDIT_OUT)).claude)
        assertNull(of(account = Identity(condition = Identity.CAPPED)).claude)
    }

    @Test fun codexSignedOutTooOldOrWithAProblemIsntSetUp() {
        val out = of(codex = codex(signedIn = false))
        assertEquals(NotReady.CodexSignedOut, out.codex)
        // A remembered Codex falls back to Claude Code.
        assertEquals(EngineKind.CLAUDE, out.on(EngineKind.CODEX))
        assertEquals(listOf(NotReady.CodexSignedOut), out.reasons(subscriptionSays = false))
        val old = of(codex = codex(available = false, enabled = false, signedIn = null, problem = "Hypernova needs Codex 0.163.0 or later (this one is 0.150.0)."))
        assertEquals(NotReady.CodexTooOld, old.codex)
        assertEquals("Hypernova needs Codex 0.163.0 or later (this one is 0.150.0).", old.codexProblem)
        assertTrue("an old Codex is installed: the choice shows, greyed", old.choice)
        val trouble = of(codex = codex(problem = "Can't reach Codex's app-server."))
        assertEquals(NotReady.CodexProblem, trouble.codex)
        assertEquals("Can't reach Codex's app-server.", trouble.codexProblem)
    }

    @Test fun codexOffForHypernovaStillCountsAsSetUp() {
        // Off: the server reads no account and no problem. Its first session turns it on.
        assertNull(of(codex = codex(enabled = false, signedIn = null)).codex)
        // On, its account not read yet: nothing says it isn't.
        assertNull(of(codex = codex(signedIn = null)).codex)
    }

    @Test fun neitherReady() {
        val r = of(account = Identity(condition = Identity.SIGNED_OUT), codex = codex(signedIn = false))
        assertFalse(r.any)
        assertEquals(EngineKind.CLAUDE, r.on(EngineKind.CLAUDE))
        assertEquals(EngineKind.CODEX, r.on(EngineKind.CODEX))
        // The subscription's own line says Claude Code's part while the sheet is on it.
        assertEquals(listOf(NotReady.CodexSignedOut), r.reasons(subscriptionSays = true))
        assertEquals(listOf(NotReady.ClaudeSignedOut, NotReady.CodexSignedOut), r.reasons(subscriptionSays = false))
    }

    @Test fun oneAgentAloneLooksAsBefore() {
        // Claude Code alone (no Codex, or an older server that doesn't say): no choice, nothing said.
        val alone = of(codex = null)
        assertFalse(alone.choice)
        assertTrue(alone.any)
        assertTrue(alone.reasons(subscriptionSays = false).isEmpty())
        assertEquals(EngineKind.CLAUDE, alone.on(EngineKind.CODEX))
        // Codex alone: on Codex; signed out, it says so and nothing can start.
        val codexAlone = of(claude = ClaudeFacts(false, null), codex = codex(signedIn = false))
        assertFalse(codexAlone.choice)
        assertFalse(codexAlone.any)
        assertEquals(EngineKind.CODEX, codexAlone.on(EngineKind.CLAUDE))
        assertEquals(listOf(NotReady.CodexSignedOut), codexAlone.reasons(subscriptionSays = false))
        // Neither installed: that Claude Code isn't.
        val none = of(claude = ClaudeFacts(false, null), codex = null)
        assertFalse(none.any)
        assertEquals(listOf(NotReady.ClaudeMissing), none.reasons(subscriptionSays = false))
    }

    @Test fun eachLineInTheAppsOrTheServersWords() {
        val words = object : Strings {
            override fun text(key: Str) = when (key) {
                Str.reason_logged_out -> "Claude Code is signed out on %1\$s"
                Str.shade_codex_logged_out -> "Codex is signed out on %1\$s"
                Str.ns_codex_not_ready -> "Codex can't be used on %1\$s yet"
                else -> key.name
            }
            override fun quantityText(key: Plural, quantity: Int) = key.name
            override val locale: java.util.Locale = java.util.Locale.ROOT
            override fun timePattern(withDay: Boolean) = "HH:mm"
        }
        val r = of(account = Identity(condition = Identity.SIGNED_OUT), codex = codex(signedIn = false))
        assertEquals("Claude Code is signed out on juniper", r.words(words, NotReady.ClaudeSignedOut, "juniper"))
        assertEquals("Codex is signed out on juniper", r.words(words, NotReady.CodexSignedOut, "juniper"))
        assertEquals("Codex can't be used on juniper yet", AgentReady(null, NotReady.CodexProblem).words(words, NotReady.CodexProblem, "juniper"))
        assertEquals("It broke.", AgentReady(null, NotReady.CodexProblem, "It broke.").words(words, NotReady.CodexProblem, "juniper"))
    }
}
