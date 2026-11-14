package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.AgentKind.CAN_EDIT
import com.prudnikweb.hypernova.data.AgentKind.CLAUDE
import com.prudnikweb.hypernova.data.AgentKind.CODEX
import com.prudnikweb.hypernova.data.AgentKind.READ_ONLY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SessionPickMemoryTest {
    /** An in-memory [Storage]: one map per settings file, counting applied edits. */
    class FakeStorage : Storage {
        val files = HashMap<String, FakePrefs>()
        override fun prefs(name: String): Prefs = files.getOrPut(name) { FakePrefs() }
        override val filesDir: File get() = File("/nonexistent")
        fun of(name: String = "hypernova") = files.getOrPut(name) { FakePrefs() }
    }

    class FakePrefs : Prefs {
        val map = LinkedHashMap<String, Any?>()
        var applied = 0
        override fun getString(key: String, default: String?) = if (key in map) map[key] as String? else default
        override fun getInt(key: String, default: Int) = (map[key] as Int?) ?: default
        override fun getLong(key: String, default: Long) = (map[key] as Long?) ?: default
        override fun getBoolean(key: String, default: Boolean) = (map[key] as Boolean?) ?: default
        override fun contains(key: String) = key in map
        override val all: Map<String, *> get() = HashMap(map)
        override fun edit(): PrefsEditor = Ed()

        private inner class Ed : PrefsEditor {
            val puts = LinkedHashMap<String, Any?>()
            val removes = HashSet<String>()
            var clear = false
            override fun putString(key: String, value: String?) = apply { puts[key] = value }
            override fun putInt(key: String, value: Int) = apply { puts[key] = value }
            override fun putLong(key: String, value: Long) = apply { puts[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { puts[key] = value }
            override fun remove(key: String) = apply { removes.add(key) }
            override fun clear() = apply { clear = true }
            override fun apply() {
                if (clear) map.clear()
                removes.forEach { map.remove(it) }
                for ((k, v) in puts) if (v == null) map.remove(k) else map[k] = v
                applied++
            }
        }
    }

    // ---- draft

    @Test fun draftStartsEmptyAndKeeps() {
        // No other test sets the draft, and it puts it back, so this sees the initial value.
        assertEquals("", NewSessionMemory.draft)
        NewSessionMemory.draft = "fix the tests"
        assertEquals("fix the tests", NewSessionMemory.draft)
        NewSessionMemory.draft = ""
    }

    // ---- forgetOldStartMode

    @Test fun forgetNeither() {
        val s = FakeStorage()
        s.of().map["newSession.project"] = "/p"
        NewSessionMemory.forgetOldStartMode(s)
        assertEquals(0, s.of().applied)
        assertEquals(mapOf("newSession.project" to "/p"), s.of().map)
    }

    @Test fun forgetStartModeAlone() {
        val s = FakeStorage()
        s.of().map["newSession.startMode"] = "bypassPermissions"
        s.of().map["newSession.project"] = "/p"
        NewSessionMemory.forgetOldStartMode(s)
        assertEquals(1, s.of().applied)
        assertEquals(mapOf("newSession.project" to "/p"), s.of().map)
    }

    @Test fun forgetOwedAlone() {
        val s = FakeStorage()
        s.of().map["newSession.startModeOwed"] = "hubA,hubB"
        s.of().map["newSession.agent"] = "codex"
        NewSessionMemory.forgetOldStartMode(s)
        assertEquals(1, s.of().applied)
        assertEquals(mapOf("newSession.agent" to "codex"), s.of().map)
    }

    @Test fun forgetBothThenTwice() {
        val s = FakeStorage()
        s.of().map["newSession.startMode"] = "acceptEdits"
        s.of().map["newSession.startModeOwed"] = "x"
        s.of().map["newSession.model.p"] = "m"
        s.of().map["other"] = 3
        NewSessionMemory.forgetOldStartMode(s)
        assertEquals(1, s.of().applied)
        assertEquals(mapOf("newSession.model.p" to "m", "other" to 3), s.of().map)
        NewSessionMemory.forgetOldStartMode(s)
        assertEquals(1, s.of().applied)
        assertEquals(mapOf("newSession.model.p" to "m", "other" to 3), s.of().map)
    }

    @Test fun forgetTouchesOnlyHypernova() {
        val s = FakeStorage()
        s.of("elsewhere").map["newSession.startMode"] = "plan"
        NewSessionMemory.forgetOldStartMode(s)
        assertEquals("plan", s.of("elsewhere").map["newSession.startMode"])
        assertEquals(0, s.of().applied)
    }

    // ---- load

    @Test fun loadEmpty() {
        val s = FakeStorage()
        val r = NewSessionMemory.load(s)
        assertEquals(Remembered(null, null, emptyMap()), r)
        assertEquals(CLAUDE, r.agent)
        assertFalse(r.agentSaved)
        assertEquals(READ_ONLY, r.codexMode)
        assertEquals(0, s.of().applied)
    }

    @Test fun loadReadsEveryKey() {
        val s = FakeStorage()
        s.of().map.putAll(
            mapOf(
                "newSession.project" to "/Users/me/x",
                "newSession.provider" to "anthropic",
                "newSession.model.anthropic" to "opus",
                "newSession.model.bedrock" to "",
                "newSession.model.weird" to 5,
                "newSession.models" to "not a model key",
                "newSession.agent" to "codex",
                "newSession.codex.model" to "gpt",
                "newSession.codex.effort" to "high",
                "newSession.codex.mode" to "workspace-write",
                "newSession.effort" to "xhigh",
            ),
        )
        val r = NewSessionMemory.load(s)
        assertEquals("/Users/me/x", r.project)
        assertEquals("anthropic", r.provider)
        assertEquals(mapOf("anthropic" to "opus", "bedrock" to null), r.models)
        assertEquals("opus", r.model("anthropic"))
        assertNull(r.model("bedrock"))
        assertEquals(CODEX, r.agent)
        assertTrue(r.agentSaved)
        assertEquals("gpt", r.codexModel)
        assertEquals("high", r.codexEffort)
        assertEquals(CAN_EDIT, r.codexMode)
        assertEquals("xhigh", r.effort)
        assertEquals(0, s.of().applied)
    }

    @Test fun loadOddValues() {
        val s = FakeStorage()
        s.of().map.putAll(
            mapOf(
                "newSession.agent" to "gemini",
                "newSession.codex.model" to "",
                "newSession.codex.effort" to "",
                "newSession.codex.mode" to "danger-full-access",
                "newSession.effort" to "turbo",
                "newSession.project" to "",
            ),
        )
        val r = NewSessionMemory.load(s)
        assertEquals(CLAUDE, r.agent)
        assertTrue(r.agentSaved)
        assertNull(r.codexModel)
        assertNull(r.codexEffort)
        assertEquals(READ_ONLY, r.codexMode)
        assertNull(r.effort)
        assertEquals("", r.project)
        s.of().map["newSession.effort"] = ""
        assertNull(NewSessionMemory.load(s).effort)
    }

    // ---- save / saveCodex

    @Test fun saveThenLoad() {
        val s = FakeStorage()
        NewSessionMemory.save(s, "/Users/me/app", "anthropic", "opus", "high")
        assertEquals(1, s.of().applied)
        assertEquals(
            mapOf(
                "newSession.project" to "/Users/me/app",
                "newSession.provider" to "anthropic",
                "newSession.model.anthropic" to "opus",
                "newSession.effort" to "high",
                "newSession.agent" to "claude",
            ),
            s.of().map,
        )
        val r = NewSessionMemory.load(s)
        assertEquals("/Users/me/app", r.project)
        assertEquals("anthropic", r.provider)
        assertEquals("opus", r.model("anthropic"))
        assertEquals("high", r.effort)
        assertEquals(CLAUDE, r.agent)
        assertTrue(r.agentSaved)
    }

    @Test fun saveDefaultsAndUnknownEffort() {
        val s = FakeStorage()
        NewSessionMemory.save(s, "/p", "anthropic", null, "turbo")
        assertEquals("", s.of().map["newSession.model.anthropic"])
        assertEquals("", s.of().map["newSession.effort"])
        val r = NewSessionMemory.load(s)
        assertNull(r.model("anthropic"))
        assertTrue(r.models.containsKey("anthropic"))
        assertNull(r.effort)
        NewSessionMemory.save(s, "/p", "anthropic", "", null)
        assertNull(NewSessionMemory.load(s).model("anthropic"))
        assertEquals(2, s.of().applied)
    }

    @Test fun saveNullProjectKeepsStored() {
        val s = FakeStorage()
        NewSessionMemory.save(s, "/old", "a", "m", null)
        NewSessionMemory.save(s, null, "a", "m2", null)
        assertEquals("/old", NewSessionMemory.load(s).project)
        NewSessionMemory.saveCodex(s, null, null, null, READ_ONLY)
        assertEquals("/old", NewSessionMemory.load(s).project)
        assertEquals(3, s.of().applied)
    }

    @Test fun saveNullProviderKeepsProviderAndModels() {
        val s = FakeStorage()
        NewSessionMemory.save(s, "/p", "a", "m", "low")
        NewSessionMemory.save(s, "/q", null, "ignored", "max")
        val r = NewSessionMemory.load(s)
        assertEquals("a", r.provider)
        assertEquals(mapOf("a" to "m"), r.models)
        assertEquals("max", r.effort)
        assertEquals("/q", r.project)
    }

    @Test fun modelsPerProvider() {
        val s = FakeStorage()
        NewSessionMemory.save(s, "/p", "a", "m1", null)
        NewSessionMemory.save(s, "/p", "b", "m2", null)
        val r = NewSessionMemory.load(s)
        assertEquals("b", r.provider)
        assertEquals("m1", r.model("a"))
        assertEquals("m2", r.model("b"))
    }

    @Test fun saveCodexThenLoad() {
        val s = FakeStorage()
        NewSessionMemory.saveCodex(s, "/Users/me/app", "gpt-5", "medium", CAN_EDIT)
        assertEquals(1, s.of().applied)
        assertEquals(
            mapOf(
                "newSession.project" to "/Users/me/app",
                "newSession.agent" to "codex",
                "newSession.codex.model" to "gpt-5",
                "newSession.codex.effort" to "medium",
                "newSession.codex.mode" to "workspace-write",
            ),
            s.of().map,
        )
        val r = NewSessionMemory.load(s)
        assertEquals("/Users/me/app", r.project)
        assertEquals(CODEX, r.agent)
        assertTrue(r.agentSaved)
        assertEquals("gpt-5", r.codexModel)
        assertEquals("medium", r.codexEffort)
        assertEquals(CAN_EDIT, r.codexMode)
        assertEquals(CODEX, r.agent(CLAUDE, true, true))
    }

    @Test fun saveCodexDefaults() {
        val s = FakeStorage()
        NewSessionMemory.saveCodex(s, "/p", null, null, "danger-full-access")
        assertEquals("", s.of().map["newSession.codex.model"])
        assertEquals("", s.of().map["newSession.codex.effort"])
        assertEquals(READ_ONLY, s.of().map["newSession.codex.mode"])
        val r = NewSessionMemory.load(s)
        assertNull(r.codexModel)
        assertNull(r.codexEffort)
        assertEquals(READ_ONLY, r.codexMode)
    }

    @Test fun saveLeavesCodexKeys() {
        val s = FakeStorage()
        NewSessionMemory.saveCodex(s, "/p", "gpt", "high", CAN_EDIT)
        NewSessionMemory.save(s, "/q", "a", "m", "low")
        val r = NewSessionMemory.load(s)
        assertEquals("gpt", r.codexModel)
        assertEquals("high", r.codexEffort)
        assertEquals(CAN_EDIT, r.codexMode)
        assertEquals(CLAUDE, r.agent)
        assertEquals("/q", r.project)
    }

    @Test fun saveCodexLeavesClaudeKeys() {
        val s = FakeStorage()
        NewSessionMemory.save(s, "/p", "a", "m", "low")
        NewSessionMemory.saveCodex(s, "/q", "gpt", "high", READ_ONLY)
        val r = NewSessionMemory.load(s)
        assertEquals("a", r.provider)
        assertEquals("m", r.model("a"))
        assertEquals("low", r.effort)
        assertEquals(CODEX, r.agent)
        assertEquals("/q", r.project)
    }

    @Test fun saveTouchesNoOtherKey() {
        val s = FakeStorage()
        s.of().map["newSession.startMode"] = "plan"
        s.of().map["unrelated"] = true
        NewSessionMemory.save(s, "/p", "a", "m", "low")
        NewSessionMemory.saveCodex(s, "/p", "g", "e", READ_ONLY)
        assertEquals("plan", s.of().map["newSession.startMode"])
        assertEquals(true, s.of().map["unrelated"])
        assertEquals(2, s.of().applied)
        assertEquals(setOf("hypernova"), s.files.keys)
    }
}
