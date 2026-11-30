package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.EngineKind.CLAUDE
import com.prudnikweb.hypernova.data.EngineKind.CODEX
import com.prudnikweb.hypernova.data.EngineKind.READ_ONLY
import com.prudnikweb.hypernova.data.EngineKind.WORKSPACE_WRITE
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
        LastChoices(null, null, emptyMap()),
        LastChoices(null, null, emptyMap(), codexSandbox = WORKSPACE_WRITE),
        LastChoices(null, null, emptyMap(), codexSandbox = "danger-full-access"),
        LastChoices(null, null, emptyMap(), codexSandbox = "bypassPermissions"),
    )

    private val agents = listOf(CLAUDE, CODEX, "gemini", "", "CODEX")

    private class H(override val claude: ClaudeFacts?, override val codex: CodexFacts?) : LinkSmallHub()

    private fun own(agent: String) = if (agent == CODEX) EngineKind.CODEX_SANDBOXES else ChatDefaults.START_MODES

    @Test fun startsInOnlyOwnModes() {
        for (agent in agents) for (v in values) for (m in memories) {
            val r = ChatDefaults.startsIn(agent, v, m)
            assertTrue("$agent/$v -> $r", r in own(agent))
            assertFalse("$agent/$v -> $r", r in forbidden)
        }
    }

    @Test fun startsInHubOnlyOwnModes() {
        for (agent in agents) for (a in values) for (b in values) for (m in memories) {
            val hubs = listOf(
                H(ClaudeFacts(present = true, release = null, startMode = a), CodexFacts(present = true, isOn = true, linked = true, startMode = b)),
                H(ClaudeFacts(present = false, release = null, startMode = a), null),
                H(null, CodexFacts(present = true, isOn = true, linked = true, startMode = b)),
                H(null, null),
            )
            for (h in hubs) {
                val r = ChatDefaults.startsIn(agent, h, m)
                assertTrue("$agent/$a/$b -> $r", r in own(agent))
                assertFalse(r in forbidden)
            }
        }
    }

    @Test fun startModeAndCodexModeNeverWide() {
        for (v in values) {
            assertTrue(ChatDefaults.startMode(v) in ChatDefaults.START_MODES)
            assertTrue(ChatDefaults.keptSandbox(v) in listOf(READ_ONLY, WORKSPACE_WRITE))
        }
        for (f in forbidden) assertFalse(f in ChatDefaults.START_MODES)
    }

    private fun assertNothingForbidden(s: SessionPickMemoryTest.FakeStorage) {
        for ((k, v) in s.of().map) {
            val text = (v as? String)?.trim()?.lowercase() ?: continue
            for (f in forbidden) assertFalse("$k=$v", text == f.lowercase())
            assertFalse("$k", k.lowercase().endsWith(".startmode"))
        }
        val r = ChatDefaults.recall(s)
        assertTrue(r.codexSandbox in EngineKind.CODEX_SANDBOXES)
    }

    @Test fun saveNeverWritesForbidden() {
        for (v in values) {
            val s = SessionPickMemoryTest.FakeStorage()
            ChatDefaults.store(s, v, v, v, v)
            assertNothingForbidden(s)
            ChatDefaults.store(s, "/p", "prov", v, v)
            assertNothingForbidden(s)
        }
    }

    @Test fun saveCodexNeverWritesForbidden() {
        for (v in values) {
            val s = SessionPickMemoryTest.FakeStorage()
            ChatDefaults.storeCodex(s, v, v, v, v ?: "")
            assertNothingForbidden(s)
            ChatDefaults.storeCodex(s, "/p", v, v, v ?: "danger-full-access")
            assertNothingForbidden(s)
        }
    }

    @Test fun loadNeverYieldsForbidden() {
        val s = SessionPickMemoryTest.FakeStorage()
        for (f in forbidden) {
            s.of().map["newSession.codex.mode"] = f
            s.of().map["newSession.effort"] = f
            val r = ChatDefaults.recall(s)
            assertTrue(r.codexSandbox in EngineKind.CODEX_SANDBOXES)
            assertFalse(r.effort in forbidden)
        }
    }
}
