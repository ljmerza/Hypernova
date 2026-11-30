package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.ui.home.chipVariants
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Claude Code's reasoning effort (data/Effort.kt; docs/PROTOCOL.md, "A session's effort"): the
 * levels the phone offers, what's remembered, which sessions can change theirs, what the Mac sends,
 * and the new-session sheet's chips with the Effort chip among them.
 */
class EffortTest {
    private fun session(phase: ChatStage = ChatStage.Resting, agent: String = EngineKind.CLAUDE) =
        Chat("00", "s", "s", "p", ChatState.Resting, "claude-opus-5-5", "default", "", 0L, stage = phase, engine = agent)

    @Test fun theLevelsAreClaudeCodesLowestFirst() {
        assertEquals(listOf("low", "medium", "high", "xhigh", "max"), ClaudeEffort.LEVELS)
    }

    /** A remembered level this build doesn't know (or none) starts on Claude Code's default: nothing is sent. */
    @Test fun onlyAKnownLevelIsKept() {
        assertEquals("xhigh", ClaudeEffort.known("xhigh"))
        assertEquals("max", ClaudeEffort.known("max"))
        assertNull(ClaudeEffort.known("ultracode"))
        assertNull(ClaudeEffort.known(""))
        assertNull(ClaudeEffort.known(null))
        // Before any session from here: the default.
        assertNull(LastChoices(null, null, emptyMap()).effort)
    }

    /** As the mode: an open Claude Code session the Mac can type into; never Codex's, never an ended one. */
    @Test fun theEffortChangesWhereTheModeDoesButNotForCodexOrEnded() {
        assertTrue(ClaudeEffort.changeable(session(), modeChangeable = true))
        assertFalse(ClaudeEffort.changeable(session(), modeChangeable = false))
        assertFalse(ClaudeEffort.changeable(session(agent = EngineKind.CODEX), modeChangeable = true))
        assertFalse(ClaudeEffort.changeable(session(phase = ChatStage.Over), modeChangeable = true))
    }

    /** The owner (2026-10-30): an effort is offered on the Claude subscription only, never on OpenRouter or a custom provider. */
    @Test fun theEffortIsOfferedOnTheSubscriptionOnly() {
        fun provider(id: String, kind: String, builtIn: Boolean) = BackendInfo(id, id, kind, null, false, BackendLlms(), builtIn)
        assertTrue(ClaudeEffort.offered(null))
        assertTrue(ClaudeEffort.offered(provider("anthropic", "anthropic", builtIn = true)))
        assertFalse(ClaudeEffort.offered(provider("or1", "openrouter", builtIn = false)))
        assertFalse(ClaudeEffort.offered(provider("gw1", "custom", builtIn = false)))
        // The session sheet's Effort part: the same, and never Codex's.
        assertTrue(ClaudeEffort.shown(session()))
        assertTrue(ClaudeEffort.shown(session().copy(backendRef = "anthropic")))
        assertFalse(ClaudeEffort.shown(session().copy(backendRef = "or1")))
        assertFalse(ClaudeEffort.shown(session(agent = EngineKind.CODEX)))
    }

    @Test fun theSessionsEffortIsReadAndAnOlderMacSaysNone() {
        val base = """{"ref":"s1","heading":"t","workFolder":"/p/alpha","condition":"resting""""
        assertEquals("high", Decode.chat(JSONObject("$base,\"depth\":\"high\"}")).effort)
        assertNull(Decode.chat(JSONObject("$base,\"depth\":null}")).effort)
        assertNull(Decode.chat(JSONObject("$base}")).effort)
    }

    /** The model gives way first (its provider's name), then the effort (its label), then the mode (its glyph). */
    @Test fun theChipsGiveWayModelThenEffortThenMode() {
        val model = listOf(160, 100)
        val effort = listOf(110, 60)
        val mode = listOf(120, 40)
        assertEquals(Triple(0, 0, 0), chipVariants(model, effort, mode, 390))
        assertEquals(Triple(1, 0, 0), chipVariants(model, effort, mode, 330))
        assertEquals(Triple(1, 1, 0), chipVariants(model, effort, mode, 280))
        assertEquals(Triple(1, 1, 1), chipVariants(model, effort, mode, 200))
        // Nothing fits: the narrowest of all, the project's name is cut.
        assertEquals(Triple(1, 1, 1), chipVariants(model, effort, mode, 50))
        // No effort chip (Codex): as before, the model then the mode.
        assertEquals(Triple(1, 0, 0), chipVariants(model, emptyList(), mode, 220))
        assertEquals(Triple(1, 0, 1), chipVariants(model, emptyList(), mode, 140))
    }
}
