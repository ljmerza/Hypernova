package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.AgentKind.CAN_EDIT
import com.prudnikweb.hypernova.data.AgentKind.CLAUDE
import com.prudnikweb.hypernova.data.AgentKind.CODEX
import com.prudnikweb.hypernova.data.AgentKind.READ_ONLY
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionPickSecurityTest {
    private val forbidden = listOf("bypassPermissions", "dontAsk", "danger-full-access", "never")

    private val values: List<String?> = listOf(
        "default", "acceptEdits", "plan", "auto", "bypassPermissions", "dontAsk",
        "read-only", "workspace-write", "danger-full-access", "never", "", null,
        "BYPASSPERMISSIONS", " default", "plan ", "Read-Only", "workspace-write ", "untrusted", "on-request",
        "claude", "codex", "\u0000", "bypassPermissions\n",
    )

    private val memories = listOf(
        Remembered(null, null, emptyMap()),
        Remembered(null, null, emptyMap(), codexMode = CAN_EDIT),
        Remembered(null, null, emptyMap(), codexMode = "danger-full-access"),
        Remembered(null, null, emptyMap(), codexMode = "bypassPermissions"),
    )

    private val agents = listOf(CLAUDE, CODEX, "gemini", "", "CODEX")

    private class H(override val claude: ClaudeState?, override val codex: CodexState?) : LinkSmallHub()

    private fun own(agent: String) = if (agent == CODEX) AgentKind.CODEX_MODES else NewSessionMemory.START_MODES

    @Test fun startsInOnlyOwnModes() {
        for (agent in agents) for (v in values) for (m in memories) {
            val r = NewSessionMemory.startsIn(agent, v, m)
            assertTrue("$agent/$v -> $r", r in own(agent))
            assertFalse("$agent/$v -> $r", r in forbidden)
        }
    }

    @Test fun startsInHubOnlyOwnModes() {
        for (agent in agents) for (a in values) for (b in values) for (m in memories) {
            val hubs = listOf(
                H(ClaudeState(available = true, version = null, startMode = a), CodexState(available = true, enabled = true, connected = true, startMode = b)),
                H(ClaudeState(available = false, version = null, startMode = a), null),
                H(null, CodexState(available = true, enabled = true, connected = true, startMode = b)),
                H(null, null),
            )
            for (h in hubs) {
                val r = NewSessionMemory.startsIn(agent, h, m)
                assertTrue("$agent/$a/$b -> $r", r in own(agent))
                assertFalse(r in forbidden)
            }
        }
    }

    @Test fun startModeAndCodexModeNeverWide() {
        for (v in values) {
            assertTrue(NewSessionMemory.startMode(v) in NewSessionMemory.START_MODES)
            assertTrue(NewSessionMemory.keptCodexMode(v) in listOf(READ_ONLY, CAN_EDIT))
        }
        for (f in forbidden) assertFalse(f in NewSessionMemory.START_MODES)
    }

    private fun assertNothingForbidden(s: SessionPickMemoryTest.FakeStorage) {
        for ((k, v) in s.of().map) {
            val text = (v as? String)?.trim()?.lowercase() ?: continue
            for (f in forbidden) assertFalse("$k=$v", text == f.lowercase())
            assertFalse("$k", k.lowercase().endsWith(".startmode"))
        }
        val r = NewSessionMemory.load(s)
        assertTrue(r.codexMode in AgentKind.CODEX_MODES)
    }

    @Test fun saveNeverWritesForbidden() {
        for (v in values) {
            val s = SessionPickMemoryTest.FakeStorage()
            NewSessionMemory.save(s, v, v, v, v)
            assertNothingForbidden(s)
            NewSessionMemory.save(s, "/p", "prov", v, v)
            assertNothingForbidden(s)
        }
    }

    @Test fun saveCodexNeverWritesForbidden() {
        for (v in values) {
            val s = SessionPickMemoryTest.FakeStorage()
            NewSessionMemory.saveCodex(s, v, v, v, v ?: "")
            assertNothingForbidden(s)
            NewSessionMemory.saveCodex(s, "/p", v, v, v ?: "danger-full-access")
            assertNothingForbidden(s)
        }
    }

    @Test fun loadNeverYieldsForbidden() {
        val s = SessionPickMemoryTest.FakeStorage()
        for (f in forbidden) {
            s.of().map["newSession.codex.mode"] = f
            s.of().map["newSession.effort"] = f
            val r = NewSessionMemory.load(s)
            assertTrue(r.codexMode in AgentKind.CODEX_MODES)
            assertFalse(r.effort in forbidden)
        }
    }
}
