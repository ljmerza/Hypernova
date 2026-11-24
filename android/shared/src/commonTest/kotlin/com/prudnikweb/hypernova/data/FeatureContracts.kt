package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * The contract fixtures of Codex and Files (docs/FEATURES.md, sections 11 and 14;
 * daemon/test/contract.test.ts, "Codex, files"), each run
 * through the parser the app's own code calls for it. [ContractTest] adds these to its own checks.
 */
object FeatureContracts {
    private const val T = 1_800_000_000_000L
    private const val MAIN = "c0ffee00-0000-4000-8000-00000000c0de"

    private fun ws(o: JSONObject, t: String): JSONObject = o.also { assertEquals(t, it.str("topic")) }

    val checks: Map<String, (JSONObject) -> Unit> = mapOf(
        "ws-note" to { o ->
            val n = ServerNote.of(ws(o, "notice.raised").obj("notice"))!!
            assertEquals(ServerNote("no_0000000001", "Waiting message", "A waiting message couldn’t be sent. Open it to see why.", "handset"), n)
        },
        // ── Codex (LiveHub.setCodexEnabled, codexModels, setCodexModel, switchPreview, switchAgent) ──
        "rest-codex" to { o ->
            val c = CodexWire.state(o.obj("codex"))!!
            assertTrue(c.available)
            assertTrue(c.enabled)
            assertTrue(c.canSwitchTo)
            assertEquals("0.163.0", c.version)
            assertEquals("0.163.0", c.min)
            assertNull(c.problem)
        },
        "rest-codex-models" to { o ->
            val m = CodexWire.models(o)
            assertEquals(listOf(CodexModel("gpt-test", "GPT-Test", "The default", listOf("low", "high"), "low", true), CodexModel("gpt-other", "GPT-Other", null, listOf("medium"), "medium", false)), m)
            assertEquals("gpt-test", m.pick(null)?.value)
        },
        "rest-codex-session-model" to { o ->
            assertEquals("gpt-other", o.str("llm"))
            assertEquals("immediately", o.str("takesEffect"))
            val s = Wire.session(o.obj("chat")!!)
            assertEquals(AgentKind.CODEX, s.agent)
            assertEquals("gpt-other", s.model)
        },
        "rest-switch-preview" to { o ->
            assertEquals(SwitchPreview("User: [Hypernova test] make notes.txt\nCodex: Made notes.txt", 2, 59, 96 * 1024), CodexWire.preview(o))
        },
        // switchAgent's SwitchRefused: the code, and the most it takes.
        "rest-switch-too-large" to { o ->
            val e = o.obj("refusal")!!
            assertEquals("window_overflow", e.str("cause"))
            assertEquals(96 * 1024, e.int("byteCap"))
        },
        // …and where it went on.
        "rest-switch-switched" to { o ->
            val e = o.obj("refusal")!!
            assertEquals("moved_on", e.str("cause"))
            assertEquals("00000000-0000-4000-8000-000000000001", e.str("nowIn"))
        },
        "rest-switch" to { o ->
            val s = Wire.session(o.obj("chat")!!)
            assertEquals(AgentKind.CLAUDE, s.agent)
            assertEquals("00000000-0000-4000-8000-000000000002", s.switchedFrom)
            assertEquals("resting", s.state)
        },
        // ── Files (LiveHub.files) ──
        "rest-files" to { o ->
            val page = com.prudnikweb.hypernova.data.files.parseFolderPage(o, "/asked")
            val e = page.rows
            assertEquals("/home/me/Projects/files-demo", page.path)
            assertEquals(listOf("src", ".env", "notes.txt", "README.md"), e.map { it.name })
            assertEquals(listOf(true, false, false, false), e.map { it.isFolder })
            assertEquals(com.prudnikweb.hypernova.data.files.RowLock.Secret, e[1].lock)
            assertNull(e[2].lock)
            assertEquals(8L, e[2].size)
            assertEquals(T, e[2].changedAt)
            assertEquals("text/plain; charset=utf-8", e[2].type)
            assertFalse(page.cutShort)
            assertEquals(4, page.total)
        },
    )
}
