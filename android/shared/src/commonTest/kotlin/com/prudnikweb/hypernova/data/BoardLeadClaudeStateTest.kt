package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// The server's answers and live messages about Claude Code, inline in the protocol-2 names (the same content as
// the contract fixtures rest-claude.json, rest-claude-login-continue.json, ws-claude.json, ws-claude-update.json).
private const val REST_CLAUDE = """{"claude":{"present":true,"release":"2.1.314","hasAgentKit":true,"asJobs":true,"loginContinue":true,"startMode":"default","upgrade":null}}"""
private const val REST_CLAUDE_LOGIN_CONTINUE = """{"claude":{"present":true,"release":"2.1.314","hasAgentKit":true,"asJobs":true,"loginContinue":false,"startMode":"default","upgrade":null}}"""
private const val WS_CLAUDE = """{"topic":"claude.changed","claude":{"present":true,"release":"2.1.314","hasAgentKit":true,"asJobs":true,"loginContinue":true,"startMode":"default","upgrade":null}}"""
private const val WS_CLAUDE_UPDATE = """{"topic":"claude.changed","claude":{"present":true,"release":"2.1.314","hasAgentKit":true,"asJobs":true,"loginContinue":true,"startMode":"acceptEdits","upgrade":{"latest":"2.1.320","canUpgrade":true,"invocation":null,"updating":false}}}"""

class BoardLeadClaudeStateTest {
    private fun fixture(json: String) = JSONObject(json).getJSONObject("claude")

    private fun parse(json: String) = ClaudeState.parse(JSONObject(json))!!

    @Test fun nullIsNull() {
        assertNull(ClaudeState.parse(null))
    }

    @Test fun restFixture() {
        assertEquals(
            ClaudeState(available = true, version = "2.1.314", agents = true, loginContinue = true, startMode = "default", update = null),
            ClaudeState.parse(fixture(REST_CLAUDE)),
        )
    }

    @Test fun restLoginContinueFixture() {
        assertEquals(
            ClaudeState(available = true, version = "2.1.314", agents = true, loginContinue = false, startMode = "default", update = null),
            ClaudeState.parse(fixture(REST_CLAUDE_LOGIN_CONTINUE)),
        )
    }

    @Test fun wsFixture() {
        assertEquals(
            ClaudeState(available = true, version = "2.1.314", agents = true, loginContinue = true, startMode = "default", update = null),
            ClaudeState.parse(fixture(WS_CLAUDE)),
        )
    }

    @Test fun wsUpdateFixture() {
        val o = fixture(WS_CLAUDE_UPDATE)
        val s = ClaudeState.parse(o)!!
        assertEquals("acceptEdits", s.startMode)
        // The notice inside is read by the host's AgentUpdateNotice.wire, whatever names it reads.
        assertEquals(AgentUpdateNotice.wire(o.getJSONObject("upgrade")), s.update)
        assertEquals("2.1.320", s.update!!.latest)
        assertFalse(s.update!!.updating)
        assertTrue(s.available)
        assertEquals("2.1.314", s.version)
    }

    @Test fun emptyObjectGivesDefaults() {
        assertEquals(ClaudeState(available = true, version = null), parse("{}"))
    }

    @Test fun positionalOrder() {
        val s = ClaudeState(false, "1", true, false, "plan", null)
        assertFalse(s.available)
        assertEquals("1", s.version)
        assertEquals(true, s.agents)
        assertEquals(false, s.loginContinue)
        assertEquals("plan", s.startMode)
    }

    @Test fun availableReadings() {
        assertTrue(parse("{}").available)
        assertTrue(parse("""{"present":null}""").available)
        assertTrue(parse("""{"present":true}""").available)
        assertFalse(parse("""{"present":false}""").available)
        assertFalse(parse("""{"present":"false"}""").available)
        assertFalse(parse("""{"present":"FaLsE"}""").available)
        assertTrue(parse("""{"present":"TRUE"}""").available)
        assertTrue(parse("""{"present":"no"}""").available)
        assertTrue(parse("""{"present":0}""").available)
        assertTrue(parse("""{"present":{}}""").available)
    }

    @Test fun versionReadings() {
        assertNull(parse("{}").version)
        assertNull(parse("""{"release":null}""").version)
        assertNull(parse("""{"release":""}""").version)
        assertNull(parse("""{"release":"   "}""").version)
        assertEquals("2.0", parse("""{"release":"2.0"}""").version)
        assertEquals("3", parse("""{"release":3}""").version)
    }

    @Test fun agentsReadings() {
        assertNull(parse("{}").agents)
        assertEquals(false, parse("""{"asJobs":null}""").agents)
        assertEquals(true, parse("""{"asJobs":true}""").agents)
        assertEquals(false, parse("""{"asJobs":false}""").agents)
        assertEquals(true, parse("""{"asJobs":"True"}""").agents)
        assertEquals(false, parse("""{"asJobs":"yes"}""").agents)
        assertEquals(false, parse("""{"asJobs":1}""").agents)
    }

    @Test fun loginContinueReadings() {
        assertNull(parse("{}").loginContinue)
        assertEquals(false, parse("""{"loginContinue":null}""").loginContinue)
        assertEquals(true, parse("""{"loginContinue":true}""").loginContinue)
        assertEquals(false, parse("""{"loginContinue":false}""").loginContinue)
        assertEquals(true, parse("""{"loginContinue":"true"}""").loginContinue)
        assertEquals(false, parse("""{"loginContinue":"nope"}""").loginContinue)
    }

    @Test fun startModeReadings() {
        assertNull(parse("{}").startMode)
        assertNull(parse("""{"startMode":null}""").startMode)
        assertEquals("", parse("""{"startMode":""}""").startMode)
        assertEquals("  ", parse("""{"startMode":"  "}""").startMode)
        assertEquals("plan", parse("""{"startMode":"plan"}""").startMode)
    }

    @Test fun updateReadings() {
        assertNull(parse("{}").update)
        assertNull(parse("""{"upgrade":null}""").update)
        assertNull(parse("""{"upgrade":"2.0"}""").update)
        assertNull(parse("""{"upgrade":{"latest":""}}""").update)
        // The notice's own fields are the host's AgentUpdateNotice.wire to read; this checks it is handed `upgrade`.
        val notice = """{"latest":"9.9","invocation":"npm i -g x","updating":true}"""
        val u = parse("""{"upgrade":$notice}""").update!!
        assertEquals(AgentUpdateNotice.wire(JSONObject(notice)), u)
        assertEquals("9.9", u.latest)
        assertTrue(u.updating)
    }

    @Test fun otherKeysIgnoredAndComparedByValue() {
        val a = parse("""{"release":"1","hasAgentKit":false,"extra":[1,2]}""")
        val b = parse("""{"release":"1"}""")
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, parse("""{"release":"2"}"""))
    }

    @Test fun oldNamesAreNoLongerRead() {
        val s = parse(
            """{"available":false,"version":"2.1.314","agents":true,"update":{"latest":"9.9","canUpdate":true,"updating":false}}""",
        )
        assertEquals(ClaudeState(available = true, version = null), s)
    }
}
