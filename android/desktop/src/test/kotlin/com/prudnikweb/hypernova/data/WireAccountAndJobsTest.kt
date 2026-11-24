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
        // The default state is the new wire word for "ok" (the host stand-in's Account.OK still holds the old one).
        assertEquals(Account(state = "fine"), Wire.account(JSONObject()))
        assertEquals(Account(state = "fine"), Wire.account(j("""{"condition":null,"cap":"x","signinFlow":[1],"content":" ","chatRef":""}""")))
    }

    @Test fun accountEveryField() {
        val a = Wire.account(
            j(
                """{"condition":"capped","backendRef":"other","tier":"max","cap":{"bucket":"weekly_window","caption":"Weekly","refillTime":5,"wakeTime":6,"onCredits":true},
                   "cause":"r","content":"t","beganTime":7,"chatRef":"s","verifiedTime":8,
                   "signinFlow":{"condition":"code_awaited","link":"https://x.test/login","place":"computer","trouble":"e","signinWay":"console"},"accessLapseTime":9}"""
            )
        )
        assertEquals(
            Account(
                state = "capped", providerId = "other", plan = "max",
                limit = Account.Limit("weekly_window", "Weekly", 5, 6, true),
                reason = "r", text = "t", since = 7, sessionId = "s", checkedAt = 8,
                login = Account.Login("code_awaited", "https://x.test/login", true, "e", true),
                loginExpiresAt = 9,
            ),
            a,
        )
    }

    @Test fun accountLimitDefaults() {
        assertEquals(Account.Limit("short_window", null, null, null, false), Wire.account(j("""{"cap":{}}""")).limit)
        assertEquals(
            Account.Limit("short_window", null, null, null, false),
            Wire.account(j("""{"cap":{"caption":" ","refillTime":0,"wakeTime":-1,"onCredits":"no"}}""")).limit,
        )
    }

    @Test fun accountLogin() {
        assertEquals(Account.Login("launching", null, false, null, false), Wire.account(j("""{"signinFlow":{}}""")).login)
        fun url(u: String) = Wire.account(JSONObject().put("signinFlow", JSONObject().put("link", u))).login!!.url
        assertEquals("https://a.test", url("https://a.test"))
        assertEquals("http://a.test", url("http://a.test"))
        assertNull(url("ftp://a.test"))
        assertNull(url("javascript:alert(1)"))
        assertNull(url("HTTPS://a.test"))
        assertNull(url(" https://a.test"))
        val l = Wire.account(j("""{"signinFlow":{"place":"Computer","signinWay":"Console","trouble":" "}}""")).login!!
        assertFalse(l.onMac)
        assertFalse(l.console)
        assertNull(l.error)
    }

    @Test fun accountLoginExpiresPositive() {
        assertNull(Wire.account(j("""{"accessLapseTime":0}""")).loginExpiresAt)
        assertEquals(Long.MIN_VALUE, Wire.account(j("""{"beganTime":-1e30}""")).since)
    }

    // ── agent ──

    @Test fun agentNeedsId() {
        assertNull(Wire.agent(JSONObject()))
        assertNull(Wire.agent(j("""{"ref":" "}""")))
        assertNull(Wire.agent(j("""{"ref":null}""")))
    }

    @Test fun agentDefaults() {
        val a = Wire.agent(j("""{"ref":"a"}"""))!!
        assertEquals(WAgent("a", "", null, null, null, null, "agent", "agent", null, false, "in_flight", null, 0, null, 0, null, null, null), a)
        assertTrue(a.running)
    }

    @Test fun agentEveryField() {
        val a = Wire.agent(
            j(
                """{"ref":"a","chatRef":"s","callRef":"tu","parentWorkerRef":"p","pipelineRef":"w","stage":"ph","caption":"L","variety":"Explore",
                   "llm":"m","detached":true,"progress":"finished","busyWith":"act","launchTime":1,"closeTime":2,"recentTime":3,
                   "units":4,"callCount":5,"finalWords":"res"}"""
            )
        )!!
        assertEquals(WAgent("a", "s", "tu", "p", "w", "ph", "L", "Explore", "m", true, "finished", "act", 1, 2, 3, 4, 5, "res"), a)
        assertFalse(a.running)
    }

    @Test fun agentLabelFallbacks() {
        assertEquals("Explore", Wire.agent(j("""{"ref":"a","variety":"Explore"}"""))!!.label)
        assertEquals("Explore", Wire.agent(j("""{"ref":"a","caption":" ","variety":"Explore"}"""))!!.label)
        val blankType = Wire.agent(j("""{"ref":"a","variety":" "}"""))!!
        assertEquals(" ", blankType.label)
        assertEquals("agent", blankType.type)
        assertEquals("agent", Wire.agent(j("""{"ref":"a","caption":""}"""))!!.label)
    }

    @Test fun agentLastActivityFallsBackToStart() {
        assertEquals(42, Wire.agent(j("""{"ref":"a","launchTime":42}"""))!!.lastActivityAt)
        val a = Wire.agent(j("""{"ref":"a","stage":" ","busyWith":"","finalWords":" "}"""))!!
        assertNull(a.phase)
        assertNull(a.activity)
        assertNull(a.result)
    }

    // ── shell ──

    @Test fun shellNeedsId() {
        assertNull(Wire.shell(j("""{"ref":""}""")))
        assertNull(Wire.shell(JSONObject()))
    }

    @Test fun shellDefaults() {
        val s = Wire.shell(j("""{"ref":"b"}"""))!!
        assertEquals(WShell("b", "", false, null, null, "unclear", 0, null, null), s)
        assertTrue(s.unknown)
        assertFalse(s.running)
    }

    @Test fun shellEveryField() {
        val s = Wire.shell(
            j("""{"ref":"b","chatRef":"s","category":"monitor","invocation":"tail -f","about":"logs","progress":"in_flight","launchTime":1,"closeTime":2,"exitStatus":3}""")
        )!!
        assertEquals(WShell("b", "s", true, "tail -f", "logs", "in_flight", 1, 2, 3), s)
        assertTrue(s.running)
        assertFalse(s.unknown)
        assertFalse(Wire.shell(j("""{"ref":"b","category":"Monitor"}"""))!!.monitor)
        val blank = Wire.shell(j("""{"ref":"b","invocation":" ","about":""}"""))!!
        assertNull(blank.command)
        assertNull(blank.description)
    }

    // ── workflow ──

    @Test fun workflowNeedsId() {
        assertNull(Wire.workflow(j("""{"ref":"  "}""")))
    }

    @Test fun workflowDefaults() {
        val w = Wire.workflow(j("""{"ref":"w"}"""))!!
        assertEquals(WWorkflow("w", "", null, "workflow", null, "in_flight", emptyList(), 0, 0, 0, 0, null, null, null), w)
        assertTrue(w.running)
        assertEquals("workflow", Wire.workflow(j("""{"ref":"w","handle":" "}"""))!!.name)
    }

    @Test fun workflowEveryField() {
        val w = Wire.workflow(
            j(
                """{"ref":"w","chatRef":"s","callRef":"tu","handle":"review","gist":"sum","progress":"finished",
                   "stages":[{"heading":"Find","subline":"grep"},{"heading":" "},{"subline":"no title"},"x",{"heading":"Verify","subline":" "}],
                   "workerCount":4,"finishedCount":3,"brokeCount":1,"launchTime":1,"closeTime":2,"units":5,"callCount":6}"""
            )
        )!!
        assertEquals(
            WWorkflow("w", "s", "tu", "review", "sum", "finished", listOf(WPhase("Find", "grep"), WPhase("Verify", null)), 4, 3, 1, 1, 2, 5, 6),
            w,
        )
        assertFalse(w.running)
    }
}
