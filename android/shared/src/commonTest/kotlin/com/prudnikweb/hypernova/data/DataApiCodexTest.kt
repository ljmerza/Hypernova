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
        assertEquals("claude", EngineKind.CLAUDE)
        assertEquals("codex", EngineKind.CODEX)
        assertEquals("codex", EngineKind.CODEX_BACKEND)
        assertEquals(listOf("read-only", "workspace-write"), EngineKind.CODEX_SANDBOXES)
        assertTrue(EngineKind.isCodexSandbox("read-only"))
        assertTrue(EngineKind.isCodexSandbox("workspace-write"))
        assertFalse(EngineKind.isCodexSandbox(null))
        assertFalse(EngineKind.isCodexSandbox("Read-only"))
        assertFalse(EngineKind.isCodexSandbox("danger-full-access"))
    }

    @Test fun stateNullAndEmpty() {
        assertNull(CodexDecode.facts(null))
        assertEquals(CodexFacts(false, false, false), CodexDecode.facts(JSONObject()))
    }

    @Test fun stateFull() {
        val o = JSONObject(
            """{"present":true,"isOn":"true","linked":true,"release":"0.50.0","issue":"Not signed in","lower":"0.40.0","location":"/usr/bin/codex",
               "startMode":"read-only","identity":{"loggedIn":true,"variety":"secretKey","tier":" "},
               "allowance":{"shortWindow":{"percentUsed":12.5,"refillTime":99},"weeklyWindow":{"percentUsed":"40"},"capped":true,"seenTime":7},
               "upgrade":{"latest":"0.51.0","canUpgrade":true}}""",
        )
        val s = CodexDecode.facts(o)!!
        assertEquals(
            CodexFacts(
                present = true, isOn = true, linked = true, release = "0.50.0", issue = "Not signed in",
                identity = CodexIdentity(true, "secretKey", null),
                allowance = CodexAllowance(Bucket(12.5, 99), Bucket(40.0, 0), true, 7),
                lower = "0.40.0", location = "/usr/bin/codex", startMode = "read-only",
                // Read by the host's own reader, whatever it reads inside the object.
                update = AgentUpdateNotice.wire(o.getJSONObject("upgrade")),
            ),
            s,
        )
        assertEquals("0.51.0", s.update!!.latest)
        assertTrue(s.canMoveTo)
        assertTrue(s.identity!!.onKey)
    }

    @Test fun stateBlanksAndMalformedParts() {
        val o = JSONObject(
            """{"present":true,"release":" ","issue":" ","lower":"","location":" ","startMode":"",
               "identity":"x","allowance":{"shortWindow":{"refillTime":5},"weeklyWindow":"x"},"upgrade":{"latest":""}}""",
        )
        val s = CodexDecode.facts(o)!!
        assertEquals(" ", s.release)
        assertNull(s.issue); assertNull(s.lower); assertNull(s.location)
        assertEquals("", s.startMode)
        assertNull(s.identity)
        assertEquals(CodexAllowance(null, null, false, null), s.allowance)
        assertNull(s.update)
        assertFalse(s.canMoveTo)
        assertNull(CodexDecode.facts(JSONObject("""{"identity":{}}"""))!!.identity!!.variety)
        assertEquals(CodexIdentity(false, null, null), CodexDecode.facts(JSONObject("""{"identity":{}}"""))!!.identity)
    }

    @Test fun getters() {
        assertTrue(CodexFacts(true, true, false).canMoveTo)
        assertFalse(CodexFacts(true, false, true).canMoveTo)
        assertFalse(CodexFacts(false, true, true).canMoveTo)
        assertTrue(CodexIdentity(true, "secretKey", null).onKey)
        assertFalse(CodexIdentity(true, "chatgpt", "plus").onKey)
        assertFalse(CodexIdentity(true, "secretkey", null).onKey)
        assertFalse(CodexIdentity(false, null, null).onKey)
    }

    @Test fun models() {
        assertEquals(emptyList<CodexLlm>(), CodexDecode.llms(JSONObject()))
        assertEquals(emptyList<CodexLlm>(), CodexDecode.llms(JSONObject("""{"llms":{}}""")))
        val list = CodexDecode.llms(
            JSONObject(
                """{"llms":[{"setTo":"gpt-5","handle":"GPT-5","about":"Big","thinkingLevels":["low"," ","high",null],"usualEffort":"high","isUsual":true},
                   {"setTo":" ","handle":"Blank"}, 4, {"handle":"No value"},
                   {"setTo":"mini","handle":" ","about":"","usualEffort":" ","thinkingLevels":"x"}]}""",
            ),
        )
        assertEquals(
            listOf(
                CodexLlm("gpt-5", "GPT-5", "Big", listOf("low", "high"), "high", true),
                CodexLlm("mini", "mini", null, emptyList(), null, false),
            ),
            list,
        )
    }

    @Test fun preview() {
        assertEquals(MoveDryRun("", 0, 0, 98_304), CodexDecode.dryRun(JSONObject()))
        assertEquals(98_304, CodexDecode.MOVE_MAX_BYTES)
        assertEquals(MoveDryRun("Hello", 3, 120, 2048), CodexDecode.dryRun(JSONObject("""{"content":"Hello","turnCount":3,"length":"120","byteCap":2048}""")))
        assertEquals(98_304, CodexDecode.dryRun(JSONObject("""{"byteCap":0}""")).byteCap)
        assertEquals(98_304, CodexDecode.dryRun(JSONObject("""{"byteCap":-1}""")).byteCap)
        assertEquals(98_304, CodexDecode.dryRun(JSONObject("""{"byteCap":"lots"}""")).byteCap)
    }

    @Test fun pick() {
        val a = CodexLlm("a", "A", null, emptyList(), null, false)
        val b = CodexLlm("b", "B", null, emptyList(), null, true)
        val c = CodexLlm("c", "C", null, emptyList(), null, true)
        assertSame(b, listOf(a, b, c).byValue(null))
        assertSame(a, listOf(a).byValue(null))
        assertNull(emptyList<CodexLlm>().byValue(null))
        assertSame(c, listOf(a, b, c).byValue("c"))
        assertNull(listOf(a, b).byValue("z"))
    }

    @Test fun exceptions() {
        val r = MoveRefused("Too big", "window_overflow", byteCap = 1000)
        assertEquals("Too big", r.message); assertEquals("window_overflow", r.causeWord); assertNull(r.toward); assertEquals(1000, r.byteCap)
        val s = MoveRefused("Moved", "moved_on", "s2")
        assertEquals("s2", s.toward); assertNull(s.byteCap)
        val w = ChatMoved("Went on", "s3")
        assertEquals("s3", w.toward); assertEquals("Went on", w.message)
        assertTrue(w is StationException && r is StationException)
    }
}
