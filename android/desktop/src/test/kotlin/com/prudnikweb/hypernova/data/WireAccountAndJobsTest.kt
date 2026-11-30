package com.prudnikweb.hypernova.data

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WireAccountAndJobsTest {
    private fun j(s: String) = JSONObject(s)

    // ── identity ──

    @Test fun accountDefaults() {
        // The default state is the new wire word for "ok" (the host stand-in's Identity.FINE still holds the old one).
        assertEquals(Identity(condition = "fine"), Decode.identity(JSONObject()))
        assertEquals(Identity(condition = "fine"), Decode.identity(j("""{"condition":null,"cap":"x","signinFlow":[1],"content":" ","chatRef":""}""")))
    }

    @Test fun accountEveryField() {
        val a = Decode.identity(
            j(
                """{"condition":"capped","backendRef":"other","tier":"max","cap":{"bucket":"weekly_window","caption":"Weekly","refillTime":5,"wakeTime":6,"onCredits":true},
                   "cause":"r","content":"t","beganTime":7,"chatRef":"s","verifiedTime":8,
                   "signinFlow":{"condition":"code_awaited","link":"https://x.test/login","place":"computer","trouble":"e","signinWay":"console"},"accessLapseTime":9}"""
            )
        )
        assertEquals(
            Identity(
                condition = "capped", backendRef = "other", tier = "max",
                cap = Identity.Cap("weekly_window", "Weekly", 5, 6, true),
                cause = "r", content = "t", beganTime = 7, chatRef = "s", verifiedTime = 8,
                signinFlow = Identity.Signin("code_awaited", "https://x.test/login", true, "e", true),
                loginExpiresAt = 9,
            ),
            a,
        )
    }

    @Test fun accountLimitDefaults() {
        assertEquals(Identity.Cap("short_window", null, null, null, false), Decode.identity(j("""{"cap":{}}""")).cap)
        assertEquals(
            Identity.Cap("short_window", null, null, null, false),
            Decode.identity(j("""{"cap":{"caption":" ","refillTime":0,"wakeTime":-1,"onCredits":"no"}}""")).cap,
        )
    }

    @Test fun accountLogin() {
        assertEquals(Identity.Signin("launching", null, false, null, false), Decode.identity(j("""{"signinFlow":{}}""")).signinFlow)
        fun url(u: String) = Decode.identity(JSONObject().put("signinFlow", JSONObject().put("link", u))).signinFlow!!.link
        assertEquals("https://a.test", url("https://a.test"))
        assertEquals("http://a.test", url("http://a.test"))
        assertNull(url("ftp://a.test"))
        assertNull(url("javascript:alert(1)"))
        assertNull(url("HTTPS://a.test"))
        assertNull(url(" https://a.test"))
        val l = Decode.identity(j("""{"signinFlow":{"place":"Computer","signinWay":"Console","trouble":" "}}""")).signinFlow!!
        assertFalse(l.onComputer)
        assertFalse(l.console)
        assertNull(l.trouble)
    }

    @Test fun accountLoginExpiresPositive() {
        assertNull(Decode.identity(j("""{"accessLapseTime":0}""")).loginExpiresAt)
        assertEquals(Long.MIN_VALUE, Decode.identity(j("""{"beganTime":-1e30}""")).beganTime)
    }

    // ── worker ──

    @Test fun agentNeedsId() {
        assertNull(Decode.worker(JSONObject()))
        assertNull(Decode.worker(j("""{"ref":" "}""")))
        assertNull(Decode.worker(j("""{"ref":null}""")))
    }

    @Test fun agentDefaults() {
        val a = Decode.worker(j("""{"ref":"a"}"""))!!
        assertEquals(WorkerRecord("a", "", null, null, null, null, "agent", "agent", null, false, "in_flight", null, 0, null, 0, null, null, null), a)
        assertTrue(a.inFlight)
    }

    @Test fun agentEveryField() {
        val a = Decode.worker(
            j(
                """{"ref":"a","chatRef":"s","callRef":"tu","parentWorkerRef":"p","pipelineRef":"w","stage":"ph","caption":"L","variety":"Explore",
                   "llm":"m","detached":true,"progress":"finished","busyWith":"act","launchTime":1,"closeTime":2,"recentTime":3,
                   "units":4,"callCount":5,"finalWords":"res"}"""
            )
        )!!
        assertEquals(WorkerRecord("a", "s", "tu", "p", "w", "ph", "L", "Explore", "m", true, "finished", "act", 1, 2, 3, 4, 5, "res"), a)
        assertFalse(a.inFlight)
    }

    @Test fun agentLabelFallbacks() {
        assertEquals("Explore", Decode.worker(j("""{"ref":"a","variety":"Explore"}"""))!!.caption)
        assertEquals("Explore", Decode.worker(j("""{"ref":"a","caption":" ","variety":"Explore"}"""))!!.caption)
        val blankType = Decode.worker(j("""{"ref":"a","variety":" "}"""))!!
        assertEquals(" ", blankType.caption)
        assertEquals("agent", blankType.variety)
        assertEquals("agent", Decode.worker(j("""{"ref":"a","caption":""}"""))!!.caption)
    }

    @Test fun agentLastActivityFallsBackToStart() {
        assertEquals(42, Decode.worker(j("""{"ref":"a","launchTime":42}"""))!!.recentTime)
        val a = Decode.worker(j("""{"ref":"a","stage":" ","busyWith":"","finalWords":" "}"""))!!
        assertNull(a.stage)
        assertNull(a.busyWith)
        assertNull(a.finalWords)
    }

    // ── shell ──

    @Test fun shellNeedsId() {
        assertNull(Decode.shell(j("""{"ref":""}""")))
        assertNull(Decode.shell(JSONObject()))
    }

    @Test fun shellDefaults() {
        val s = Decode.shell(j("""{"ref":"b"}"""))!!
        assertEquals(WShell("b", "", false, null, null, "unclear", 0, null, null), s)
        assertTrue(s.unknown)
        assertFalse(s.running)
    }

    @Test fun shellEveryField() {
        val s = Decode.shell(
            j("""{"ref":"b","chatRef":"s","category":"monitor","invocation":"tail -f","about":"logs","progress":"in_flight","launchTime":1,"closeTime":2,"exitStatus":3}""")
        )!!
        assertEquals(WShell("b", "s", true, "tail -f", "logs", "in_flight", 1, 2, 3), s)
        assertTrue(s.running)
        assertFalse(s.unknown)
        assertFalse(Decode.shell(j("""{"ref":"b","category":"Monitor"}"""))!!.monitor)
        val blank = Decode.shell(j("""{"ref":"b","invocation":" ","about":""}"""))!!
        assertNull(blank.command)
        assertNull(blank.description)
    }

    // ── pipeline ──

    @Test fun workflowNeedsId() {
        assertNull(Decode.pipeline(j("""{"ref":"  "}""")))
    }

    @Test fun workflowDefaults() {
        val w = Decode.pipeline(j("""{"ref":"w"}"""))!!
        assertEquals(PipelineRecord("w", "", null, "workflow", null, "in_flight", emptyList(), 0, 0, 0, 0, null, null, null), w)
        assertTrue(w.inFlight)
        assertEquals("workflow", Decode.pipeline(j("""{"ref":"w","handle":" "}"""))!!.name)
    }

    @Test fun workflowEveryField() {
        val w = Decode.pipeline(
            j(
                """{"ref":"w","chatRef":"s","callRef":"tu","handle":"review","gist":"sum","progress":"finished",
                   "stages":[{"heading":"Find","subline":"grep"},{"heading":" "},{"subline":"no title"},"x",{"heading":"Verify","subline":" "}],
                   "workerCount":4,"finishedCount":3,"brokeCount":1,"launchTime":1,"closeTime":2,"units":5,"callCount":6}"""
            )
        )!!
        assertEquals(
            PipelineRecord("w", "s", "tu", "review", "sum", "finished", listOf(StageRecord("Find", "grep"), StageRecord("Verify", null)), 4, 3, 1, 1, 2, 5, 6),
            w,
        )
        assertFalse(w.inFlight)
    }
}
