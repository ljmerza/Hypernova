package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * The contract fixtures of Codex, Read aloud and Files (docs/FEATURES.md, sections 11, 13 and 14;
 * daemon/test/contract.test.ts, "Codex, read aloud, files"), each run
 * through the parser the app's own code calls for it. [ContractTest] adds these to its own checks.
 */
object FeatureContracts {
    private const val T = 1_800_000_000_000L
    private const val MAIN = "c0ffee00-0000-4000-8000-00000000c0de"

    private fun ws(o: JSONObject, t: String): JSONObject = o.also { assertEquals(t, it.str("t")) }

    val checks: Map<String, (JSONObject) -> Unit> = mapOf(
        "ws-note" to { o ->
            val n = ServerNote.of(ws(o, "note").obj("note"))!!
            assertEquals(ServerNote("no_0000000001", "Waiting message", "A waiting message couldn’t be sent. Open it to see why.", "phone"), n)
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
            assertEquals("gpt-other", o.str("model"))
            assertEquals("now", o.str("applies"))
            val s = Wire.session(o.obj("session")!!)
            assertEquals(AgentKind.CODEX, s.agent)
            assertEquals("gpt-other", s.model)
        },
        "rest-switch-preview" to { o ->
            assertEquals(SwitchPreview("User: [Hypernova test] make notes.txt\nCodex: Made notes.txt", 2, 59, 96 * 1024), CodexWire.preview(o))
        },
        // switchAgent's SwitchRefused: the code, and the most it takes.
        "rest-switch-too-large" to { o ->
            val e = o.obj("error")!!
            assertEquals("context_too_large", e.str("code"))
            assertEquals(96 * 1024, e.int("maxBytes"))
        },
        // …and where it went on.
        "rest-switch-switched" to { o ->
            val e = o.obj("error")!!
            assertEquals("switched", e.str("code"))
            assertEquals("00000000-0000-4000-8000-000000000001", e.str("to"))
        },
        "rest-switch" to { o ->
            val s = Wire.session(o.obj("session")!!)
            assertEquals(AgentKind.CLAUDE, s.agent)
            assertEquals("00000000-0000-4000-8000-000000000002", s.switchedFrom)
            assertEquals("idle", s.state)
        },
        // ── Read aloud (PhoneSpeech, data/SpeechLink.kt; Speaker, data/SpeechPlayer.kt) ──
        "rest-speech-settings" to { o -> assertEquals(SpeechOut(null, 1.15f), SpeechOut.parse(o.obj("speech"))) },
        "ws-speech" to { o -> assertEquals(SpeechOut(null, 1.15f), SpeechOut.parse(ws(o, "speech").obj("speech"))) },
        // A Linux server has none of the Mac's voices.
        "rest-speech-voices" to { o -> assertEquals(emptyList<SpeechVoice>(), SpeechVoice.list(o)) },
        "rest-speech-play" to { o -> assertEquals(PlayInfo("play-0123456789", MAIN, "phone", "mac", 24_000, 23), PlayInfo.parse(o.obj("play"))) },
        "ws-speech-stop" to { o -> assertEquals("play-0123456789", ws(o, "speech.stop").str("id")) },
        // From the phone: the very message progressMessage writes.
        "ws-speech-progress" to { o ->
            val mine = JSONObject(progressMessage("play-0123456789", PlayState.Started, 0, 0.42f))
            assertEquals(o.keys().asSequence().toSortedSet(), mine.keys().asSequence().toSortedSet())
            for (k in o.keys()) assertEquals(k, o.get(k).toString(), mine.get(k).toString())
        },
        // ── Files (LiveHub.files) ──
        "rest-files" to { o ->
            val e = o.arr("entries").mapObjects(Wire::entry)
            assertEquals("/home/me/Projects/files-demo", o.str("path"))
            assertEquals(listOf("src", ".env", "notes.txt", "README.md"), e.map { it.name })
            assertEquals(listOf(true, false, false, false), e.map { it.isDir })
            assertEquals(FileEntry.LOCKED_SECRET, e[1].locked)
            assertNull(e[2].locked)
            assertEquals(8L, e[2].size)
            assertEquals(T, e[2].mtime)
            assertEquals("text/plain; charset=utf-8", e[2].mime)
            assertFalse(o.optBoolean("truncated"))
            assertEquals(4, o.int("total"))
        },
    )
}
