package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DataApiCodexTest {

    @Test fun agentKind() {
        assertEquals("claude", AgentKind.CLAUDE)
        assertEquals("codex", AgentKind.CODEX)
        assertEquals("codex", AgentKind.CODEX_PROVIDER)
        assertEquals(listOf("read-only", "workspace-write"), AgentKind.CODEX_MODES)
        assertTrue(AgentKind.codexMode("read-only"))
        assertTrue(AgentKind.codexMode("workspace-write"))
        assertFalse(AgentKind.codexMode(null))
        assertFalse(AgentKind.codexMode("Read-only"))
        assertFalse(AgentKind.codexMode("danger-full-access"))
    }

    @Test fun stateNullAndEmpty() {
        assertNull(CodexWire.state(null))
        assertEquals(CodexState(false, false, false), CodexWire.state(JSONObject()))
    }

    @Test fun stateFull() {
        val o = JSONObject(
            """{"present":true,"isOn":"true","linked":true,"release":"0.50.0","issue":"Not signed in","lower":"0.40.0","location":"/usr/bin/codex",
               "startMode":"read-only","identity":{"loggedIn":true,"variety":"secretKey","tier":" "},
               "allowance":{"shortWindow":{"percentUsed":12.5,"refillTime":99},"weeklyWindow":{"percentUsed":"40"},"capped":true,"seenTime":7},
               "upgrade":{"latest":"0.51.0","canUpgrade":true}}""",
        )
        val s = CodexWire.state(o)!!
        assertEquals(
            CodexState(
                available = true, enabled = true, connected = true, version = "0.50.0", problem = "Not signed in",
                account = CodexAccount(true, "secretKey", null),
                usage = CodexUsage(Window(12.5, 99), Window(40.0, 0), true, 7),
                min = "0.40.0", path = "/usr/bin/codex", startMode = "read-only",
                // Read by the host's own reader, whatever it reads inside the object.
                update = AgentUpdateNotice.wire(o.getJSONObject("upgrade")),
            ),
            s,
        )
        assertEquals("0.51.0", s.update!!.latest)
        assertTrue(s.canSwitchTo)
        assertTrue(s.account!!.paid)
    }

    @Test fun stateBlanksAndMalformedParts() {
        val o = JSONObject(
            """{"present":true,"release":" ","issue":" ","lower":"","location":" ","startMode":"",
               "identity":"x","allowance":{"shortWindow":{"refillTime":5},"weeklyWindow":"x"},"upgrade":{"latest":""}}""",
        )
        val s = CodexWire.state(o)!!
        assertEquals(" ", s.version)
        assertNull(s.problem); assertNull(s.min); assertNull(s.path)
        assertEquals("", s.startMode)
        assertNull(s.account)
        assertEquals(CodexUsage(null, null, false, null), s.usage)
        assertNull(s.update)
        assertFalse(s.canSwitchTo)
        assertNull(CodexWire.state(JSONObject("""{"identity":{}}"""))!!.account!!.type)
        assertEquals(CodexAccount(false, null, null), CodexWire.state(JSONObject("""{"identity":{}}"""))!!.account)
    }

    @Test fun getters() {
        assertTrue(CodexState(true, true, false).canSwitchTo)
        assertFalse(CodexState(true, false, true).canSwitchTo)
        assertFalse(CodexState(false, true, true).canSwitchTo)
        assertTrue(CodexAccount(true, "secretKey", null).paid)
        assertFalse(CodexAccount(true, "chatgpt", "plus").paid)
        assertFalse(CodexAccount(true, "secretkey", null).paid)
        assertFalse(CodexAccount(false, null, null).paid)
    }

    @Test fun models() {
        assertEquals(emptyList<CodexModel>(), CodexWire.models(JSONObject()))
        assertEquals(emptyList<CodexModel>(), CodexWire.models(JSONObject("""{"llms":{}}""")))
        val list = CodexWire.models(
            JSONObject(
                """{"llms":[{"setTo":"gpt-5","handle":"GPT-5","about":"Big","thinkingLevels":["low"," ","high",null],"usualEffort":"high","isUsual":true},
                   {"setTo":" ","handle":"Blank"}, 4, {"handle":"No value"},
                   {"setTo":"mini","handle":" ","about":"","usualEffort":" ","thinkingLevels":"x"}]}""",
            ),
        )
        assertEquals(
            listOf(
                CodexModel("gpt-5", "GPT-5", "Big", listOf("low", "high"), "high", true),
                CodexModel("mini", "mini", null, emptyList(), null, false),
            ),
            list,
        )
    }

    @Test fun preview() {
        assertEquals(SwitchPreview("", 0, 0, 98_304), CodexWire.preview(JSONObject()))
        assertEquals(98_304, CodexWire.SWITCH_MAX_BYTES)
        assertEquals(SwitchPreview("Hello", 3, 120, 2048), CodexWire.preview(JSONObject("""{"content":"Hello","turnCount":3,"length":"120","byteCap":2048}""")))
        assertEquals(98_304, CodexWire.preview(JSONObject("""{"byteCap":0}""")).maxBytes)
        assertEquals(98_304, CodexWire.preview(JSONObject("""{"byteCap":-1}""")).maxBytes)
        assertEquals(98_304, CodexWire.preview(JSONObject("""{"byteCap":"lots"}""")).maxBytes)
    }

    @Test fun pick() {
        val a = CodexModel("a", "A", null, emptyList(), null, false)
        val b = CodexModel("b", "B", null, emptyList(), null, true)
        val c = CodexModel("c", "C", null, emptyList(), null, true)
        assertSame(b, listOf(a, b, c).pick(null))
        assertSame(a, listOf(a).pick(null))
        assertNull(emptyList<CodexModel>().pick(null))
        assertSame(c, listOf(a, b, c).pick("c"))
        assertNull(listOf(a, b).pick("z"))
    }

    @Test fun exceptions() {
        val r = SwitchRefused("Too big", "window_overflow", maxBytes = 1000)
        assertEquals("Too big", r.message); assertEquals("window_overflow", r.code); assertNull(r.to); assertEquals(1000, r.maxBytes)
        val s = SwitchRefused("Moved", "moved_on", "s2")
        assertEquals("s2", s.to); assertNull(s.maxBytes)
        val w = SessionSwitched("Went on", "s3")
        assertEquals("s3", w.to); assertEquals("Went on", w.message)
        assertTrue(w is HubException && r is HubException)
    }
}
