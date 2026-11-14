package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.AgentKind.CAN_EDIT
import com.prudnikweb.hypernova.data.AgentKind.CLAUDE
import com.prudnikweb.hypernova.data.AgentKind.CODEX
import com.prudnikweb.hypernova.data.AgentKind.READ_ONLY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionPickModesTest {
    private val mem = Remembered(null, null, emptyMap())
    private val memCanEdit = Remembered(null, null, emptyMap(), codexMode = CAN_EDIT)

    private class H(override val claude: ClaudeState? = null, override val codex: CodexState? = null) : LinkSmallHub()

    @Test fun startModesExactly() {
        assertEquals(listOf("default", "acceptEdits", "plan", "auto"), NewSessionMemory.START_MODES)
    }

    @Test fun startMode() {
        for (m in listOf("default", "acceptEdits", "plan", "auto")) assertEquals(m, NewSessionMemory.startMode(m))
        for (m in listOf("bypassPermissions", "workspace-write", "", null, "dontAsk", "Plan", " default")) {
            assertEquals("$m", "default", NewSessionMemory.startMode(m))
        }
    }

    @Test fun keptCodexMode() {
        assertEquals(CAN_EDIT, NewSessionMemory.keptCodexMode("workspace-write"))
        assertEquals(READ_ONLY, NewSessionMemory.keptCodexMode("read-only"))
        for (m in listOf("danger-full-access", "never", null, "", "WORKSPACE-WRITE", " workspace-write", "bypassPermissions")) {
            assertEquals("$m", READ_ONLY, NewSessionMemory.keptCodexMode(m))
        }
    }

    @Test fun startsInClaudeTable() {
        for (m in listOf("default", "acceptEdits", "plan", "auto")) assertEquals(m, NewSessionMemory.startsIn(CLAUDE, m, mem))
        for (m in listOf("bypassPermissions", "dontAsk", "workspace-write", "read-only", "danger-full-access", "never", "", null)) {
            assertEquals("$m", "default", NewSessionMemory.startsIn(CLAUDE, m, mem))
        }
    }

    @Test fun startsInUnknownAgentIsClaudeRule() {
        assertEquals("plan", NewSessionMemory.startsIn("gemini", "plan", memCanEdit))
        assertEquals("default", NewSessionMemory.startsIn("gemini", "workspace-write", memCanEdit))
        assertEquals("default", NewSessionMemory.startsIn("gemini", null, memCanEdit))
    }

    @Test fun startsInCodexTable() {
        assertEquals(READ_ONLY, NewSessionMemory.startsIn(CODEX, "read-only", memCanEdit))
        assertEquals(CAN_EDIT, NewSessionMemory.startsIn(CODEX, "workspace-write", mem))
        for (m in listOf("danger-full-access", "never", "bypassPermissions", "plan", "auto", "default", "")) {
            assertEquals(m, READ_ONLY, NewSessionMemory.startsIn(CODEX, m, memCanEdit))
        }
    }

    @Test fun startsInCodexNullServedIsMemory() {
        assertEquals(CAN_EDIT, NewSessionMemory.startsIn(CODEX, null as String?, memCanEdit))
        assertEquals(READ_ONLY, NewSessionMemory.startsIn(CODEX, null as String?, mem))
        // A Remembered built by hand with an unsafe mode still opens on the safe one.
        val odd = Remembered(null, null, emptyMap(), codexMode = "danger-full-access")
        assertEquals(READ_ONLY, NewSessionMemory.startsIn(CODEX, null as String?, odd))
    }

    @Test fun startsInHub() {
        assertEquals("default", NewSessionMemory.startsIn(CLAUDE, H(), mem))
        assertEquals(CAN_EDIT, NewSessionMemory.startsIn(CODEX, H(), memCanEdit))
        assertEquals(READ_ONLY, NewSessionMemory.startsIn(CODEX, H(), mem))

        val hub = H(ClaudeState(available = true, version = null, startMode = "plan"), CodexState(available = true, enabled = true, connected = true, startMode = "workspace-write"))
        assertEquals("plan", NewSessionMemory.startsIn(CLAUDE, hub, mem))
        assertEquals(CAN_EDIT, NewSessionMemory.startsIn(CODEX, hub, mem))

        // Each agent reads only its own state.
        val crossed = H(ClaudeState(available = true, version = null, startMode = "workspace-write"), CodexState(available = true, enabled = true, connected = true, startMode = "plan"))
        assertEquals("default", NewSessionMemory.startsIn(CLAUDE, crossed, memCanEdit))
        assertEquals(READ_ONLY, NewSessionMemory.startsIn(CODEX, crossed, memCanEdit))

        // State known, mode not said.
        val old = H(ClaudeState(available = true, version = null, startMode = null), CodexState(available = true, enabled = true, connected = true, startMode = null))
        assertEquals("default", NewSessionMemory.startsIn(CLAUDE, old, memCanEdit))
        assertEquals(CAN_EDIT, NewSessionMemory.startsIn(CODEX, old, memCanEdit))

        // Only one agent's state.
        assertEquals("auto", NewSessionMemory.startsIn(CLAUDE, H(claude = ClaudeState(available = true, version = null, startMode = "auto")), mem))
        assertEquals(CAN_EDIT, NewSessionMemory.startsIn(CODEX, H(claude = ClaudeState(available = true, version = null, startMode = "auto")), memCanEdit))
        assertEquals(READ_ONLY, NewSessionMemory.startsIn(CODEX, H(codex = CodexState(available = false, enabled = false, connected = false, startMode = "read-only")), memCanEdit))
        assertEquals("default", NewSessionMemory.startsIn(CLAUDE, H(codex = CodexState(available = true, enabled = true, connected = true, startMode = "acceptEdits")), mem))

        val unsafe = H(ClaudeState(available = true, version = null, startMode = "bypassPermissions"), CodexState(available = true, enabled = true, connected = true, startMode = "danger-full-access"))
        assertEquals("default", NewSessionMemory.startsIn(CLAUDE, unsafe, mem))
        assertEquals(READ_ONLY, NewSessionMemory.startsIn(CODEX, unsafe, memCanEdit))
    }

    @Test fun keptAgentRows() {
        // Row 1: Claude not available, Codex is.
        for (saved in listOf(null, CLAUDE, CODEX, "x")) for (lead in listOf(CLAUDE, CODEX)) {
            assertEquals(CODEX, NewSessionMemory.keptAgent(saved, lead, false, true))
        }
        // Row 2.
        assertEquals(CODEX, NewSessionMemory.keptAgent(CODEX, CLAUDE, true, true))
        // Row 3.
        assertEquals(CLAUDE, NewSessionMemory.keptAgent(CLAUDE, CODEX, true, true))
        // Row 4.
        assertEquals(CODEX, NewSessionMemory.keptAgent(null, CODEX, true, true))
        assertEquals(CODEX, NewSessionMemory.keptAgent("other", CODEX, true, true))
        // Otherwise.
        assertEquals(CLAUDE, NewSessionMemory.keptAgent(null, CLAUDE, true, true))
        assertEquals(CLAUDE, NewSessionMemory.keptAgent(CODEX, CODEX, true, false))
        assertEquals(CLAUDE, NewSessionMemory.keptAgent(null, CODEX, false, false))
        assertEquals(CLAUDE, NewSessionMemory.keptAgent(CODEX, CODEX, false, false))
        assertEquals(CLAUDE, NewSessionMemory.keptAgent(CLAUDE, CLAUDE, false, false))
        assertEquals(CLAUDE, NewSessionMemory.keptAgent(CLAUDE, CODEX, false, false))
    }

    @Test fun rememberedAgent() {
        val unsaved = Remembered(null, null, emptyMap(), agent = CODEX, agentSaved = false)
        assertEquals(CLAUDE, unsaved.agent(CLAUDE, true, true))
        assertEquals(CODEX, unsaved.agent(CODEX, true, true))
        val savedCodex = Remembered(null, null, emptyMap(), agent = CODEX, agentSaved = true)
        assertEquals(CODEX, savedCodex.agent(CLAUDE, true, true))
        assertEquals(CLAUDE, savedCodex.agent(CODEX, true, false))
        val savedClaude = Remembered(null, null, emptyMap(), agent = CLAUDE, agentSaved = true)
        assertEquals(CLAUDE, savedClaude.agent(CODEX, true, true))
        assertEquals(CODEX, savedClaude.agent(CLAUDE, false, true))
    }

    @Test fun rememberedModel() {
        val r = Remembered(null, "anthropic", mapOf("anthropic" to "opus", "other" to null))
        assertEquals("opus", r.model("anthropic"))
        assertNull(r.model("other"))
        assertNull(r.model("missing"))
        assertNull(r.model(null))
    }

    @Test fun rememberedDefaults() {
        val r = Remembered("/p", "x", emptyMap())
        assertEquals(CLAUDE, r.agent)
        assertNull(r.codexModel)
        assertNull(r.codexEffort)
        assertEquals(READ_ONLY, r.codexMode)
        assertEquals(false, r.agentSaved)
        assertNull(r.effort)
    }
}
