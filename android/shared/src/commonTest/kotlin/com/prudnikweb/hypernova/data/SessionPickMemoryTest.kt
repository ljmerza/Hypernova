package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import com.prudnikweb.hypernova.data.EngineKind.WORKSPACE_WRITE
import com.prudnikweb.hypernova.data.EngineKind.CLAUDE
import com.prudnikweb.hypernova.data.EngineKind.CODEX
import com.prudnikweb.hypernova.data.EngineKind.READ_ONLY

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
        assertEquals("", ChatDefaults.typed)
        ChatDefaults.typed = "fix the tests"
        assertEquals("fix the tests", ChatDefaults.typed)
        ChatDefaults.typed = ""
    }

    // ---- forgetOldStartMode

    @Test fun forgetNeither() {
        val s = FakeStorage()
        s.of().map["newSession.project"] = "/p"
        ChatDefaults.forgetOldStartMode(s)
        assertEquals(0, s.of().applied)
        assertEquals(mapOf("newSession.project" to "/p"), s.of().map)
    }

    @Test fun forgetStartModeAlone() {
        val s = FakeStorage()
        s.of().map["newSession.startMode"] = "bypassPermissions"
        s.of().map["newSession.project"] = "/p"
        ChatDefaults.forgetOldStartMode(s)
        assertEquals(1, s.of().applied)
        assertEquals(mapOf("newSession.project" to "/p"), s.of().map)
    }

    @Test fun forgetOwedAlone() {
        val s = FakeStorage()
        s.of().map["newSession.startModeOwed"] = "hubA,hubB"
        s.of().map["newSession.agent"] = "codex"
        ChatDefaults.forgetOldStartMode(s)
        assertEquals(1, s.of().applied)
        assertEquals(mapOf("newSession.agent" to "codex"), s.of().map)
    }

    @Test fun forgetBothThenTwice() {
        val s = FakeStorage()
        s.of().map["newSession.startMode"] = "acceptEdits"
        s.of().map["newSession.startModeOwed"] = "x"
        s.of().map["newSession.model.p"] = "m"
        s.of().map["other"] = 3
        ChatDefaults.forgetOldStartMode(s)
        assertEquals(1, s.of().applied)
        assertEquals(mapOf("newSession.model.p" to "m", "other" to 3), s.of().map)
        ChatDefaults.forgetOldStartMode(s)
        assertEquals(1, s.of().applied)
        assertEquals(mapOf("newSession.model.p" to "m", "other" to 3), s.of().map)
    }

    @Test fun forgetTouchesOnlyHypernova() {
        val s = FakeStorage()
        s.of("elsewhere").map["newSession.startMode"] = "plan"
        ChatDefaults.forgetOldStartMode(s)
        assertEquals("plan", s.of("elsewhere").map["newSession.startMode"])
        assertEquals(0, s.of().applied)
    }

    // ---- load

    @Test fun loadEmpty() {
        val s = FakeStorage()
        val r = ChatDefaults.recall(s)
        assertEquals(LastChoices(null, null, emptyMap()), r)
        assertEquals(CLAUDE, r.engine)
        assertFalse(r.engineSaved)
        assertEquals(READ_ONLY, r.codexSandbox)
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
        val r = ChatDefaults.recall(s)
        assertEquals("/Users/me/x", r.workspace)
        assertEquals("anthropic", r.backend)
        // Models an earlier version kept are not read (the owner, 2026-12-20).
        assertEquals(emptyMap<String, String?>(), r.llms)
        assertNull(r.llm("anthropic"))
        assertEquals(CODEX, r.engine)
        assertTrue(r.engineSaved)
        assertNull(r.codexLlm)
        assertNull(r.codexDepth)
        assertEquals(WORKSPACE_WRITE, r.codexSandbox)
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
        val r = ChatDefaults.recall(s)
        assertEquals(CLAUDE, r.engine)
        assertTrue(r.engineSaved)
        assertNull(r.codexLlm)
        assertNull(r.codexDepth)
        assertEquals(READ_ONLY, r.codexSandbox)
        assertNull(r.effort)
        assertEquals("", r.workspace)
        s.of().map["newSession.effort"] = ""
        assertNull(ChatDefaults.recall(s).effort)
    }

    // ---- save / storeCodex

    @Test fun saveThenLoad() {
        val s = FakeStorage()
        ChatDefaults.store(s, "/Users/me/app", "anthropic", "opus", "high")
        assertEquals(1, s.of().applied)
        assertEquals(
            mapOf(
                "newSession.project" to "/Users/me/app",
                "newSession.provider" to "anthropic",
                "newSession.effort" to "high",
                "newSession.agent" to "claude",
            ),
            s.of().map,
        )
        val r = ChatDefaults.recall(s)
        assertEquals("/Users/me/app", r.workspace)
        assertEquals("anthropic", r.backend)
        assertNull(r.llm("anthropic"))
        assertEquals("high", r.effort)
        assertEquals(CLAUDE, r.engine)
        assertTrue(r.engineSaved)
    }

    @Test fun saveDefaultsAndUnknownEffort() {
        val s = FakeStorage()
        ChatDefaults.store(s, "/p", "anthropic", null, "turbo")
        assertNull(s.of().map["newSession.model.anthropic"])
        assertEquals("", s.of().map["newSession.effort"])
        val r = ChatDefaults.recall(s)
        assertNull(r.llm("anthropic"))
        assertNull(r.effort)
        ChatDefaults.store(s, "/p", "anthropic", "", null)
        assertNull(ChatDefaults.recall(s).llm("anthropic"))
        assertEquals(2, s.of().applied)
    }

    @Test fun saveNullProjectKeepsStored() {
        val s = FakeStorage()
        ChatDefaults.store(s, "/old", "a", "m", null)
        ChatDefaults.store(s, null, "a", "m2", null)
        assertEquals("/old", ChatDefaults.recall(s).workspace)
        ChatDefaults.storeCodex(s, null, null, null, READ_ONLY)
        assertEquals("/old", ChatDefaults.recall(s).workspace)
        assertEquals(3, s.of().applied)
    }

    @Test fun saveNullProviderKeepsProvider() {
        val s = FakeStorage()
        ChatDefaults.store(s, "/p", "a", "m", "low")
        ChatDefaults.store(s, "/q", null, "ignored", "max")
        val r = ChatDefaults.recall(s)
        assertEquals("a", r.backend)
        assertEquals(emptyMap<String, String?>(), r.llms)
        assertEquals("max", r.effort)
        assertEquals("/q", r.workspace)
    }

    @Test fun modelsPerProviderNotRemembered() {
        val s = FakeStorage()
        ChatDefaults.store(s, "/p", "a", "m1", null)
        ChatDefaults.store(s, "/p", "b", "m2", null)
        val r = ChatDefaults.recall(s)
        assertEquals("b", r.backend)
        assertNull(r.llm("a"))
        assertNull(r.llm("b"))
    }

    @Test fun modelsAnEarlierVersionKeptAreRemovedByTheNextStart() {
        val s = FakeStorage()
        s.of().map.putAll(mapOf("newSession.model.anthropic" to "opus", "newSession.codex.model" to "gpt", "newSession.codex.effort" to "high"))
        ChatDefaults.store(s, "/p", "anthropic", "sonnet", null)
        assertFalse(s.of().map.keys.any { it.startsWith("newSession.model.") || it == "newSession.codex.model" || it == "newSession.codex.effort" })
    }

    @Test fun saveCodexThenLoad() {
        val s = FakeStorage()
        ChatDefaults.storeCodex(s, "/Users/me/app", "gpt-5", "medium", WORKSPACE_WRITE)
        assertEquals(1, s.of().applied)
        assertEquals(
            mapOf(
                "newSession.project" to "/Users/me/app",
                "newSession.agent" to "codex",
                "newSession.codex.mode" to "workspace-write",
            ),
            s.of().map,
        )
        val r = ChatDefaults.recall(s)
        assertEquals("/Users/me/app", r.workspace)
        assertEquals(CODEX, r.engine)
        assertTrue(r.engineSaved)
        assertNull(r.codexLlm)
        assertNull(r.codexDepth)
        assertEquals(WORKSPACE_WRITE, r.codexSandbox)
        assertEquals(CODEX, r.engine(CLAUDE, true, true))
    }

    @Test fun saveCodexDefaults() {
        val s = FakeStorage()
        ChatDefaults.storeCodex(s, "/p", null, null, "danger-full-access")
        assertNull(s.of().map["newSession.codex.model"])
        assertNull(s.of().map["newSession.codex.effort"])
        assertEquals(READ_ONLY, s.of().map["newSession.codex.mode"])
        val r = ChatDefaults.recall(s)
        assertNull(r.codexLlm)
        assertNull(r.codexDepth)
        assertEquals(READ_ONLY, r.codexSandbox)
    }

    @Test fun saveLeavesCodexMode() {
        val s = FakeStorage()
        ChatDefaults.storeCodex(s, "/p", "gpt", "high", WORKSPACE_WRITE)
        ChatDefaults.store(s, "/q", "a", "m", "low")
        val r = ChatDefaults.recall(s)
        assertNull(r.codexLlm)
        assertNull(r.codexDepth)
        assertEquals(WORKSPACE_WRITE, r.codexSandbox)
        assertEquals(CLAUDE, r.engine)
        assertEquals("/q", r.workspace)
    }

    @Test fun saveCodexLeavesClaudeKeys() {
        val s = FakeStorage()
        ChatDefaults.store(s, "/p", "a", "m", "low")
        ChatDefaults.storeCodex(s, "/q", "gpt", "high", READ_ONLY)
        val r = ChatDefaults.recall(s)
        assertEquals("a", r.backend)
        assertNull(r.llm("a"))
        assertEquals("low", r.effort)
        assertEquals(CODEX, r.engine)
        assertEquals("/q", r.workspace)
    }

    @Test fun saveTouchesNoOtherKey() {
        val s = FakeStorage()
        s.of().map["newSession.startMode"] = "plan"
        s.of().map["unrelated"] = true
        ChatDefaults.store(s, "/p", "a", "m", "low")
        ChatDefaults.storeCodex(s, "/p", "g", "e", READ_ONLY)
        assertEquals("plan", s.of().map["newSession.startMode"])
        assertEquals(true, s.of().map["unrelated"])
        assertEquals(2, s.of().applied)
        assertEquals(setOf("hypernova"), s.files.keys)
    }

    // ---- Change 5: typedIn, picks, notePick

    private val dev = "srv-dev"
    private val picksKeyDev = "newSession.picks.srv-dev"

    @Test fun change5TypedInStartsNullAndKeeps() {
        // No other test sets it, and it puts it back, so this sees the initial value.
        assertNull(ChatDefaults.typedIn)
        ChatDefaults.typedIn = "/srv/dev/app"
        assertEquals("/srv/dev/app", ChatDefaults.typedIn)
        ChatDefaults.typedIn = null
        assertNull(ChatDefaults.typedIn)
    }

    @Test fun change5TypedInIsNeverStored() {
        val s = FakeStorage()
        ChatDefaults.typedIn = "/srv/dev/app"
        try {
            ChatDefaults.store(s, "/srv/dev/other", "a", "m", "low")
            ChatDefaults.notePick(s, dev, "/srv/dev/other", 1L)
            assertFalse(s.of().map.values.any { (it as? String)?.contains("/srv/dev/app") == true })
            assertFalse(s.of().map.keys.any { it.contains("typed", ignoreCase = true) })
        } finally {
            ChatDefaults.typedIn = null
        }
    }

    @Test fun change5NothingKept() {
        val s = FakeStorage()
        assertEquals(emptyMap<String, Long>(), ChatDefaults.picks(s, dev))
        assertEquals(emptyMap<String, Long>(), ChatDefaults.picks(s, Servers.LEGACY_ID))
        assertEquals(0, s.of().applied)
        assertTrue(s.of().map.isEmpty())
    }

    @Test fun change5SeveralPickedNewestFirstAtMostTheLimit() {
        val s = FakeStorage()
        for (i in 1..7) ChatDefaults.notePick(s, dev, "/srv/dev/app$i", 1000L * i)
        assertEquals(7, s.of().applied)
        val got = ChatDefaults.picks(s, dev)
        assertEquals(WorkspacePick.LATEST, got.size)
        assertEquals(listOf("/srv/dev/app7", "/srv/dev/app6", "/srv/dev/app5", "/srv/dev/app4", "/srv/dev/app3"), got.keys.toList())
        assertEquals(listOf(7000L, 6000L, 5000L, 4000L, 3000L), got.values.toList())
        assertFalse("/srv/dev/app1" in got)
        assertFalse("/srv/dev/app2" in got)
        assertEquals(7, s.of().applied) // picks writes nothing
    }

    @Test fun change5PickedOutOfTimeOrderStillNewestFirst() {
        val s = FakeStorage()
        ChatDefaults.notePick(s, dev, "/srv/dev/b", 2000L)
        ChatDefaults.notePick(s, dev, "/srv/dev/c", 3000L)
        ChatDefaults.notePick(s, dev, "/srv/dev/a", 1000L)
        assertEquals(listOf("/srv/dev/c", "/srv/dev/b", "/srv/dev/a"), ChatDefaults.picks(s, dev).keys.toList())
    }

    @Test fun change5PickedAgainOnceWithNewTimeFirst() {
        val s = FakeStorage()
        ChatDefaults.notePick(s, dev, "/srv/dev/app", 1000L)
        ChatDefaults.notePick(s, dev, "/srv/dev/api", 2000L)
        ChatDefaults.notePick(s, dev, "/srv/dev/web", 3000L)
        val got = ChatDefaults.notePick(s, dev, "/srv/dev/app", 4000L)
        assertEquals(listOf("/srv/dev/app", "/srv/dev/web", "/srv/dev/api"), got.keys.toList())
        assertEquals(4000L, got["/srv/dev/app"])
        assertEquals(got, ChatDefaults.picks(s, dev))
    }

    @Test fun change5PickedAgainKeepsTheOthersAtTheLimit() {
        val s = FakeStorage()
        for (i in 1..5) ChatDefaults.notePick(s, dev, "/srv/dev/app$i", 1000L * i)
        val got = ChatDefaults.notePick(s, dev, "/srv/dev/app1", 9000L)
        assertEquals(listOf("/srv/dev/app1", "/srv/dev/app5", "/srv/dev/app4", "/srv/dev/app3", "/srv/dev/app2"), got.keys.toList())
    }

    @Test fun change5NotePickAnswersWhatPicksGivesAndIsOneEdit() {
        val s = FakeStorage()
        for (i in 1..7) {
            val before = s.of().applied
            val answer = ChatDefaults.notePick(s, dev, "/srv/dev/app$i", 1000L * i)
            assertEquals(before + 1, s.of().applied)
            assertEquals(answer, ChatDefaults.picks(s, dev))
            assertEquals(answer.keys.toList(), ChatDefaults.picks(s, dev).keys.toList())
        }
    }

    @Test fun change5StoredAsOneJsonStringUnderTheScopedKey() {
        val s = FakeStorage()
        ChatDefaults.notePick(s, dev, "/srv/dev/app", 1234L)
        assertEquals(setOf("hypernova"), s.files.keys)
        assertEquals(setOf(picksKeyDev), s.of().map.keys)
        val stored = s.of().map[picksKeyDev] as String
        val o = org.json.JSONObject(stored)
        assertEquals(1, o.length())
        assertEquals(1234L, o.getLong("/srv/dev/app"))
    }

    @Test fun change5TwoServersKeepTheirOwn() {
        val s = FakeStorage()
        ChatDefaults.notePick(s, dev, "/srv/dev/app", 1000L)
        ChatDefaults.notePick(s, "srv-prod", "/srv/prod/app", 2000L)
        assertEquals(mapOf("/srv/dev/app" to 1000L), ChatDefaults.picks(s, dev))
        assertEquals(mapOf("/srv/prod/app" to 2000L), ChatDefaults.picks(s, "srv-prod"))
        assertEquals(emptyMap<String, Long>(), ChatDefaults.picks(s, Servers.LEGACY_ID))
        assertEquals(setOf(picksKeyDev, "newSession.picks.srv-prod"), s.of().map.keys)
    }

    @Test fun change5LegacyServerKeyHasNoSuffix() {
        val s = FakeStorage()
        ChatDefaults.notePick(s, Servers.LEGACY_ID, "/srv/dev/app", 1000L)
        assertEquals(setOf("newSession.picks"), s.of().map.keys)
        assertEquals(mapOf("/srv/dev/app" to 1000L), ChatDefaults.picks(s, Servers.LEGACY_ID))
        assertEquals(emptyMap<String, Long>(), ChatDefaults.picks(s, dev))
    }

    @Test fun change5StoredValueNotJson() {
        for (bad in listOf<Any>("not json", "", "[1,2]", "{\"/srv/dev/app\":", "null", 42, 7L, true)) {
            val s = FakeStorage()
            s.of().map[picksKeyDev] = bad
            assertEquals("for $bad", emptyMap<String, Long>(), ChatDefaults.picks(s, dev))
            // And a pick after it starts afresh, in one edit.
            val got = ChatDefaults.notePick(s, dev, "/srv/dev/app", 1000L)
            assertEquals("for $bad", mapOf("/srv/dev/app" to 1000L), got)
            assertEquals(1, s.of().applied)
        }
    }

    @Test fun change5EntryNotANumberIsLeftOut() {
        val s = FakeStorage()
        s.of().map[picksKeyDev] =
            """{"/srv/dev/app":1000,"/srv/dev/api":"soon","/srv/dev/web":null,"/srv/dev/x":{"a":1},"/srv/dev/y":[3],"/srv/dev/z":true,"/srv/dev/ok":2000}"""
        val got = ChatDefaults.picks(s, dev)
        assertEquals(listOf("/srv/dev/ok", "/srv/dev/app"), got.keys.toList())
        assertEquals(listOf(2000L, 1000L), got.values.toList())
        assertEquals(0, s.of().applied)
    }

    @Test fun change5StoredMoreThanTheLimitAnswersAtMostTheLimit() {
        val s = FakeStorage()
        s.of().map[picksKeyDev] = (1..8).joinToString(",", "{", "}") { "\"/srv/dev/app$it\":${it * 1000}" }
        val got = ChatDefaults.picks(s, dev)
        assertEquals(listOf("/srv/dev/app8", "/srv/dev/app7", "/srv/dev/app6", "/srv/dev/app5", "/srv/dev/app4"), got.keys.toList())
    }

    @Test fun change5NotePickTouchesNoOtherKey() {
        val s = FakeStorage()
        ChatDefaults.store(s, "/srv/dev/p", "a", "m", "low")
        val before = HashMap(s.of().map)
        ChatDefaults.notePick(s, dev, "/srv/dev/app", 1000L)
        val after = HashMap(s.of().map)
        after.remove(picksKeyDev)
        assertEquals(before, after)
        assertEquals(setOf("hypernova"), s.files.keys)
    }

    @Test fun change5RecallAfterPicksAnswersAsBefore() {
        val s = FakeStorage()
        ChatDefaults.store(s, "/srv/dev/p", "a", "m", "low")
        ChatDefaults.storeCodex(s, "/srv/dev/q", "g", "e", WORKSPACE_WRITE)
        val before = ChatDefaults.recall(s)
        ChatDefaults.notePick(s, dev, "/srv/dev/app", 1000L)
        ChatDefaults.notePick(s, Servers.LEGACY_ID, "/srv/dev/web", 2000L)
        assertEquals(before, ChatDefaults.recall(s))
        assertEquals("/srv/dev/q", ChatDefaults.recall(s).workspace)

        val empty = FakeStorage()
        ChatDefaults.notePick(empty, dev, "/srv/dev/app", 1000L)
        assertEquals(LastChoices(null, null, emptyMap()), ChatDefaults.recall(empty))
    }
}
