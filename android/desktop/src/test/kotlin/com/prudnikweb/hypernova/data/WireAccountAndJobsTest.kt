package com.prudnikweb.hypernova.data

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WireAccountAndJobsTest {
    private fun j(s: String) = JSONObject(s)

    // ── account ──

    @Test fun accountDefaults() {
        assertEquals(Account(), Wire.account(JSONObject()))
        assertEquals(Account(), Wire.account(j("""{"state":null,"limit":"x","login":[1],"text":" ","sessionId":""}""")))
    }

    @Test fun accountEveryField() {
        val a = Wire.account(
            j(
                """{"state":"limited","providerId":"other","plan":"max","limit":{"window":"seven_day","label":"Weekly","resetsAt":5,"autoResumeAt":6,"usingCredits":true},
                   "reason":"r","text":"t","since":7,"sessionId":"s","checkedAt":8,
                   "login":{"state":"waiting","url":"https://x.test/login","where":"mac","error":"e","method":"console"},"loginExpiresAt":9}"""
            )
        )
        assertEquals(
            Account(
                state = "limited", providerId = "other", plan = "max",
                limit = Account.Limit("seven_day", "Weekly", 5, 6, true),
                reason = "r", text = "t", since = 7, sessionId = "s", checkedAt = 8,
                login = Account.Login("waiting", "https://x.test/login", true, "e", true),
                loginExpiresAt = 9,
            ),
            a,
        )
    }

    @Test fun accountLimitDefaults() {
        assertEquals(Account.Limit("five_hour", null, null, null, false), Wire.account(j("""{"limit":{}}""")).limit)
        assertEquals(
            Account.Limit("five_hour", null, null, null, false),
            Wire.account(j("""{"limit":{"label":" ","resetsAt":0,"autoResumeAt":-1,"usingCredits":"no"}}""")).limit,
        )
    }

    @Test fun accountLogin() {
        assertEquals(Account.Login("starting", null, false, null, false), Wire.account(j("""{"login":{}}""")).login)
        fun url(u: String) = Wire.account(JSONObject().put("login", JSONObject().put("url", u))).login!!.url
        assertEquals("https://a.test", url("https://a.test"))
        assertEquals("http://a.test", url("http://a.test"))
        assertNull(url("ftp://a.test"))
        assertNull(url("javascript:alert(1)"))
        assertNull(url("HTTPS://a.test"))
        assertNull(url(" https://a.test"))
        val l = Wire.account(j("""{"login":{"where":"Mac","method":"Console","error":" "}}""")).login!!
        assertFalse(l.onMac)
        assertFalse(l.console)
        assertNull(l.error)
    }

    @Test fun accountLoginExpiresPositive() {
        assertNull(Wire.account(j("""{"loginExpiresAt":0}""")).loginExpiresAt)
        assertEquals(Long.MIN_VALUE, Wire.account(j("""{"since":-1e30}""")).since)
    }

    // ── agent ──

    @Test fun agentNeedsId() {
        assertNull(Wire.agent(JSONObject()))
        assertNull(Wire.agent(j("""{"id":" "}""")))
        assertNull(Wire.agent(j("""{"id":null}""")))
    }

    @Test fun agentDefaults() {
        val a = Wire.agent(j("""{"id":"a"}"""))!!
        assertEquals(WAgent("a", "", null, null, null, null, "agent", "agent", null, false, "running", null, 0, null, 0, null, null, null), a)
        assertTrue(a.running)
    }

    @Test fun agentEveryField() {
        val a = Wire.agent(
            j(
                """{"id":"a","sessionId":"s","toolUseId":"tu","parentAgentId":"p","workflowId":"w","phase":"ph","label":"L","type":"Explore",
                   "model":"m","background":true,"status":"done","activity":"act","startedAt":1,"endedAt":2,"lastActivityAt":3,
                   "tokens":4,"toolUses":5,"result":"res"}"""
            )
        )!!
        assertEquals(WAgent("a", "s", "tu", "p", "w", "ph", "L", "Explore", "m", true, "done", "act", 1, 2, 3, 4, 5, "res"), a)
        assertFalse(a.running)
    }

    @Test fun agentLabelFallbacks() {
        assertEquals("Explore", Wire.agent(j("""{"id":"a","type":"Explore"}"""))!!.label)
        assertEquals("Explore", Wire.agent(j("""{"id":"a","label":" ","type":"Explore"}"""))!!.label)
        val blankType = Wire.agent(j("""{"id":"a","type":" "}"""))!!
        assertEquals(" ", blankType.label)
        assertEquals("agent", blankType.type)
        assertEquals("agent", Wire.agent(j("""{"id":"a","label":""}"""))!!.label)
    }

    @Test fun agentLastActivityFallsBackToStart() {
        assertEquals(42, Wire.agent(j("""{"id":"a","startedAt":42}"""))!!.lastActivityAt)
        val a = Wire.agent(j("""{"id":"a","phase":" ","activity":"","result":" "}"""))!!
        assertNull(a.phase)
        assertNull(a.activity)
        assertNull(a.result)
    }

    // ── shell ──

    @Test fun shellNeedsId() {
        assertNull(Wire.shell(j("""{"id":""}""")))
        assertNull(Wire.shell(JSONObject()))
    }

    @Test fun shellDefaults() {
        val s = Wire.shell(j("""{"id":"b"}"""))!!
        assertEquals(WShell("b", "", false, null, null, "unknown", 0, null, null), s)
        assertTrue(s.unknown)
        assertFalse(s.running)
    }

    @Test fun shellEveryField() {
        val s = Wire.shell(
            j("""{"id":"b","sessionId":"s","kind":"monitor","command":"tail -f","description":"logs","status":"running","startedAt":1,"endedAt":2,"exitCode":3}""")
        )!!
        assertEquals(WShell("b", "s", true, "tail -f", "logs", "running", 1, 2, 3), s)
        assertTrue(s.running)
        assertFalse(s.unknown)
        assertFalse(Wire.shell(j("""{"id":"b","kind":"Monitor"}"""))!!.monitor)
        val blank = Wire.shell(j("""{"id":"b","command":" ","description":""}"""))!!
        assertNull(blank.command)
        assertNull(blank.description)
    }

    // ── workflow ──

    @Test fun workflowNeedsId() {
        assertNull(Wire.workflow(j("""{"id":"  "}""")))
    }

    @Test fun workflowDefaults() {
        val w = Wire.workflow(j("""{"id":"w"}"""))!!
        assertEquals(WWorkflow("w", "", null, "workflow", null, "running", emptyList(), 0, 0, 0, 0, null, null, null), w)
        assertTrue(w.running)
        assertEquals("workflow", Wire.workflow(j("""{"id":"w","name":" "}"""))!!.name)
    }

    @Test fun workflowEveryField() {
        val w = Wire.workflow(
            j(
                """{"id":"w","sessionId":"s","toolUseId":"tu","name":"review","summary":"sum","status":"done",
                   "phases":[{"title":"Find","detail":"grep"},{"title":" "},{"detail":"no title"},"x",{"title":"Verify","detail":" "}],
                   "agentCount":4,"done":3,"failed":1,"startedAt":1,"endedAt":2,"tokens":5,"toolUses":6}"""
            )
        )!!
        assertEquals(
            WWorkflow("w", "s", "tu", "review", "sum", "done", listOf(WPhase("Find", "grep"), WPhase("Verify", null)), 4, 3, 1, 1, 2, 5, 6),
            w,
        )
        assertFalse(w.running)
    }
}
