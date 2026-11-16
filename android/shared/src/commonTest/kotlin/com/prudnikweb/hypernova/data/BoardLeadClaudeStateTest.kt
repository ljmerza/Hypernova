package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardLeadClaudeStateTest {
    private fun fixture(name: String) =
        JSONObject(javaClass.classLoader!!.getResource("fixtures/$name")!!.readText()).getJSONObject("claude")

    private fun parse(json: String) = ClaudeState.parse(JSONObject(json))!!

    @Test fun nullIsNull() {
        assertNull(ClaudeState.parse(null))
    }

    @Test fun restFixture() {
        assertEquals(
            ClaudeState(available = true, version = "2.1.314", agents = true, loginContinue = true, startMode = "default", update = null),
            ClaudeState.parse(fixture("rest-claude.json")),
        )
    }

    @Test fun restLoginContinueFixture() {
        assertEquals(
            ClaudeState(available = true, version = "2.1.314", agents = true, loginContinue = false, startMode = "default", update = null),
            ClaudeState.parse(fixture("rest-claude-login-continue.json")),
        )
    }

    @Test fun wsFixture() {
        assertEquals(
            ClaudeState(available = true, version = "2.1.314", agents = true, loginContinue = true, startMode = "default", update = null),
            ClaudeState.parse(fixture("ws-claude.json")),
        )
    }

    @Test fun wsUpdateFixture() {
        val s = ClaudeState.parse(fixture("ws-claude-update.json"))!!
        assertEquals("acceptEdits", s.startMode)
        assertEquals(AgentUpdateNotice(latest = "2.1.320", canUpdate = true, command = null, updating = false), s.update)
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
        assertTrue(parse("""{"available":null}""").available)
        assertTrue(parse("""{"available":true}""").available)
        assertFalse(parse("""{"available":false}""").available)
        assertFalse(parse("""{"available":"false"}""").available)
        assertFalse(parse("""{"available":"FaLsE"}""").available)
        assertTrue(parse("""{"available":"TRUE"}""").available)
        assertTrue(parse("""{"available":"no"}""").available)
        assertTrue(parse("""{"available":0}""").available)
        assertTrue(parse("""{"available":{}}""").available)
    }

    @Test fun versionReadings() {
        assertNull(parse("{}").version)
        assertNull(parse("""{"version":null}""").version)
        assertNull(parse("""{"version":""}""").version)
        assertNull(parse("""{"version":"   "}""").version)
        assertEquals("2.0", parse("""{"version":"2.0"}""").version)
        assertEquals("3", parse("""{"version":3}""").version)
    }

    @Test fun agentsReadings() {
        assertNull(parse("{}").agents)
        assertEquals(false, parse("""{"agents":null}""").agents)
        assertEquals(true, parse("""{"agents":true}""").agents)
        assertEquals(false, parse("""{"agents":false}""").agents)
        assertEquals(true, parse("""{"agents":"True"}""").agents)
        assertEquals(false, parse("""{"agents":"yes"}""").agents)
        assertEquals(false, parse("""{"agents":1}""").agents)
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
        assertNull(parse("""{"update":null}""").update)
        assertNull(parse("""{"update":"2.0"}""").update)
        assertNull(parse("""{"update":{"latest":""}}""").update)
        assertEquals(
            AgentUpdateNotice(latest = "9.9", canUpdate = false, command = "npm i -g x", updating = true),
            parse("""{"update":{"latest":"9.9","command":"npm i -g x","updating":true}}""").update,
        )
    }

    @Test fun otherKeysIgnoredAndComparedByValue() {
        val a = parse("""{"version":"1","sdk":false,"extra":[1,2]}""")
        val b = parse("""{"version":"1"}""")
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, parse("""{"version":"2"}"""))
    }
}
