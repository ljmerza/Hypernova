package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.EngineKind.CLAUDE
import com.prudnikweb.hypernova.data.EngineKind.CODEX
import com.prudnikweb.hypernova.data.EngineKind.READ_ONLY
import com.prudnikweb.hypernova.data.EngineKind.WORKSPACE_WRITE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionPickModesTest {
    private val mem = LastChoices(null, null, emptyMap())
    private val memCanEdit = LastChoices(null, null, emptyMap(), codexSandbox = WORKSPACE_WRITE)

    private class H(override val claude: ClaudeFacts? = null, override val codex: CodexFacts? = null) : LinkSmallHub()

    @Test fun startModesExactly() {
        assertEquals(listOf("default", "acceptEdits", "plan", "auto"), ChatDefaults.START_MODES)
    }

    @Test fun startMode() {
        for (m in listOf("default", "acceptEdits", "plan", "auto")) assertEquals(m, ChatDefaults.startMode(m))
        for (m in listOf("bypassPermissions", "workspace-write", "", null, "dontAsk", "Plan", " default")) {
            assertEquals("$m", "default", ChatDefaults.startMode(m))
        }
    }

    @Test fun keptSandbox() {
        assertEquals(WORKSPACE_WRITE, ChatDefaults.keptSandbox("workspace-write"))
        assertEquals(READ_ONLY, ChatDefaults.keptSandbox("read-only"))
        for (m in listOf("danger-full-access", "never", null, "", "WORKSPACE-WRITE", " workspace-write", "bypassPermissions")) {
            assertEquals("$m", READ_ONLY, ChatDefaults.keptSandbox(m))
        }
    }

    @Test fun startsInClaudeTable() {
        for (m in listOf("default", "acceptEdits", "plan", "auto")) assertEquals(m, ChatDefaults.startsIn(CLAUDE, m, mem))
        for (m in listOf("bypassPermissions", "dontAsk", "workspace-write", "read-only", "danger-full-access", "never", "", null)) {
            assertEquals("$m", "default", ChatDefaults.startsIn(CLAUDE, m, mem))
        }
    }

    @Test fun startsInUnknownAgentIsClaudeRule() {
        assertEquals("plan", ChatDefaults.startsIn("gemini", "plan", memCanEdit))
        assertEquals("default", ChatDefaults.startsIn("gemini", "workspace-write", memCanEdit))
        assertEquals("default", ChatDefaults.startsIn("gemini", null, memCanEdit))
    }

    @Test fun startsInCodexTable() {
        assertEquals(READ_ONLY, ChatDefaults.startsIn(CODEX, "read-only", memCanEdit))
        assertEquals(WORKSPACE_WRITE, ChatDefaults.startsIn(CODEX, "workspace-write", mem))
        for (m in listOf("danger-full-access", "never", "bypassPermissions", "plan", "auto", "default", "")) {
            assertEquals(m, READ_ONLY, ChatDefaults.startsIn(CODEX, m, memCanEdit))
        }
    }

    @Test fun startsInCodexNullServedIsMemory() {
        assertEquals(WORKSPACE_WRITE, ChatDefaults.startsIn(CODEX, null as String?, memCanEdit))
        assertEquals(READ_ONLY, ChatDefaults.startsIn(CODEX, null as String?, mem))
        // A LastChoices built by hand with an unsafe mode still opens on the safe one.
        val odd = LastChoices(null, null, emptyMap(), codexSandbox = "danger-full-access")
        assertEquals(READ_ONLY, ChatDefaults.startsIn(CODEX, null as String?, odd))
    }

    @Test fun startsInHub() {
        assertEquals("default", ChatDefaults.startsIn(CLAUDE, H(), mem))
        assertEquals(WORKSPACE_WRITE, ChatDefaults.startsIn(CODEX, H(), memCanEdit))
        assertEquals(READ_ONLY, ChatDefaults.startsIn(CODEX, H(), mem))

        val hub = H(ClaudeFacts(present = true, release = null, startMode = "plan"), CodexFacts(present = true, isOn = true, linked = true, startMode = "workspace-write"))
        assertEquals("plan", ChatDefaults.startsIn(CLAUDE, hub, mem))
        assertEquals(WORKSPACE_WRITE, ChatDefaults.startsIn(CODEX, hub, mem))

        // Each agent reads only its own state.
        val crossed = H(ClaudeFacts(present = true, release = null, startMode = "workspace-write"), CodexFacts(present = true, isOn = true, linked = true, startMode = "plan"))
        assertEquals("default", ChatDefaults.startsIn(CLAUDE, crossed, memCanEdit))
        assertEquals(READ_ONLY, ChatDefaults.startsIn(CODEX, crossed, memCanEdit))

        // State known, mode not said.
        val old = H(ClaudeFacts(present = true, release = null, startMode = null), CodexFacts(present = true, isOn = true, linked = true, startMode = null))
        assertEquals("default", ChatDefaults.startsIn(CLAUDE, old, memCanEdit))
        assertEquals(WORKSPACE_WRITE, ChatDefaults.startsIn(CODEX, old, memCanEdit))

        // Only one agent's state.
        assertEquals("auto", ChatDefaults.startsIn(CLAUDE, H(claude = ClaudeFacts(present = true, release = null, startMode = "auto")), mem))
        assertEquals(WORKSPACE_WRITE, ChatDefaults.startsIn(CODEX, H(claude = ClaudeFacts(present = true, release = null, startMode = "auto")), memCanEdit))
        assertEquals(READ_ONLY, ChatDefaults.startsIn(CODEX, H(codex = CodexFacts(present = false, isOn = false, linked = false, startMode = "read-only")), memCanEdit))
        assertEquals("default", ChatDefaults.startsIn(CLAUDE, H(codex = CodexFacts(present = true, isOn = true, linked = true, startMode = "acceptEdits")), mem))

        val unsafe = H(ClaudeFacts(present = true, release = null, startMode = "bypassPermissions"), CodexFacts(present = true, isOn = true, linked = true, startMode = "danger-full-access"))
        assertEquals("default", ChatDefaults.startsIn(CLAUDE, unsafe, mem))
        assertEquals(READ_ONLY, ChatDefaults.startsIn(CODEX, unsafe, memCanEdit))
    }

    @Test fun keptAgentRows() {
        // Row 1: Claude not available, Codex is.
        for (saved in listOf(null, CLAUDE, CODEX, "x")) for (lead in listOf(CLAUDE, CODEX)) {
            assertEquals(CODEX, ChatDefaults.keptEngine(saved, lead, false, true))
        }
        // Row 2.
        assertEquals(CODEX, ChatDefaults.keptEngine(CODEX, CLAUDE, true, true))
        // Row 3.
        assertEquals(CLAUDE, ChatDefaults.keptEngine(CLAUDE, CODEX, true, true))
        // Row 4.
        assertEquals(CODEX, ChatDefaults.keptEngine(null, CODEX, true, true))
        assertEquals(CODEX, ChatDefaults.keptEngine("other", CODEX, true, true))
        // Otherwise.
        assertEquals(CLAUDE, ChatDefaults.keptEngine(null, CLAUDE, true, true))
        assertEquals(CLAUDE, ChatDefaults.keptEngine(CODEX, CODEX, true, false))
        assertEquals(CLAUDE, ChatDefaults.keptEngine(null, CODEX, false, false))
        assertEquals(CLAUDE, ChatDefaults.keptEngine(CODEX, CODEX, false, false))
        assertEquals(CLAUDE, ChatDefaults.keptEngine(CLAUDE, CLAUDE, false, false))
        assertEquals(CLAUDE, ChatDefaults.keptEngine(CLAUDE, CODEX, false, false))
    }

    @Test fun rememberedAgent() {
        val unsaved = LastChoices(null, null, emptyMap(), engine = CODEX, engineSaved = false)
        assertEquals(CLAUDE, unsaved.engine(CLAUDE, true, true))
        assertEquals(CODEX, unsaved.engine(CODEX, true, true))
        val savedCodex = LastChoices(null, null, emptyMap(), engine = CODEX, engineSaved = true)
        assertEquals(CODEX, savedCodex.engine(CLAUDE, true, true))
        assertEquals(CLAUDE, savedCodex.engine(CODEX, true, false))
        val savedClaude = LastChoices(null, null, emptyMap(), engine = CLAUDE, engineSaved = true)
        assertEquals(CLAUDE, savedClaude.engine(CODEX, true, true))
        assertEquals(CODEX, savedClaude.engine(CLAUDE, false, true))
    }

    @Test fun rememberedModel() {
        val r = LastChoices(null, "anthropic", mapOf("anthropic" to "opus", "other" to null))
        assertEquals("opus", r.llm("anthropic"))
        assertNull(r.llm("other"))
        assertNull(r.llm("missing"))
        assertNull(r.llm(null))
    }

    @Test fun rememberedDefaults() {
        val r = LastChoices("/p", "x", emptyMap())
        assertEquals(CLAUDE, r.engine)
        assertNull(r.codexLlm)
        assertNull(r.codexDepth)
        assertEquals(READ_ONLY, r.codexSandbox)
        assertEquals(false, r.engineSaved)
        assertNull(r.effort)
    }
}
