package com.prudnikweb.hypernova.data

import org.json.JSONException
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WireEventTest {
    private fun j(s: String) = JSONObject(s)
    private fun ev(kind: String, fields: String = "") = Wire.event(j("""{"id":"e","ts":100,"kind":"$kind"$fields}"""))

    @Test fun requiredId() {
        assertFailsWith<JSONException> { Wire.event(j("""{"kind":"user","ts":1}""")) }
        assertFailsWith<JSONException> { Wire.event(j("""{"id":3,"kind":"user","ts":1}""")) }
        assertFailsWith<JSONException> { Wire.event(j("""{"id":null}""")) }
    }

    @Test fun tsPresent() {
        val e = ev("assistant")
        assertEquals(100, e.ts)
        assertFalse(e.tsGuessed)
        assertEquals(100, Wire.event(j("""{"id":"e","ts":"100","kind":"thinking"}""")).ts)
    }

    @Test fun tsMissingIsGuessed() {
        for (input in listOf("""{"id":"e","kind":"assistant"}""", """{"id":"e","ts":null}""", """{"id":"e","ts":"soon","kind":"tool"}""")) {
            val before = System.currentTimeMillis()
            val e = Wire.event(j(input))
            val after = System.currentTimeMillis()
            assertTrue(e.ts in before..after, input)
            assertTrue(e.tsGuessed, input)
        }
    }

    @Test fun user() {
        val e = ev(
            "user",
            ""","text":"hi","files":[{"path":"/x/y.txt"},{"name":"no path"}],"command":{"name":"review","args":"  12  ","kind":"skill"},"clientId":"c"""",
        )
        assertEquals(WEvent.User("e", 100, "hi", listOf(Attachment("/x/y.txt", "y.txt", null, 0)), CommandRun("review", "12", "skill"), "c"), e)
    }

    @Test fun userDefaults() {
        assertEquals(WEvent.User("e", 100, ""), ev("user"))
        assertEquals(WEvent.User("e", 100, ""), ev("user", ""","clientId":" ","command":"review""""))
    }

    @Test fun userCommand() {
        assertNull((ev("user", ""","command":{"name":" ","args":"x"}""") as WEvent.User).command)
        assertEquals(CommandRun("compact", "", "local"), (ev("user", ""","command":{"name":"compact"}""") as WEvent.User).command)
        assertEquals(CommandRun("x", "a b", "brand-new"), (ev("user", ""","command":{"name":"x","args":"\ta b\n","kind":"brand-new"}""") as WEvent.User).command)
    }

    @Test fun assistant() {
        assertEquals(WEvent.Assistant("e", 100, "hello", true), ev("assistant", ""","text":"hello","streaming":true"""))
        assertEquals(WEvent.Assistant("e", 100, "", false), ev("assistant"))
    }

    @Test fun thinking() {
        assertEquals(WEvent.Thinking("e", 100, 42), ev("thinking", ""","chars":42"""))
        assertEquals(WEvent.Thinking("e", 100, 0), ev("thinking"))
    }

    @Test fun tool() {
        val e = ev(
            "tool",
            ""","toolUseId":"tu","name":"Edit","summary":"Edit a.kt","input":{"file_path":"a.kt","n":1},"status":"error","output":"out",
               "exitCode":2,"durationMs":300,"path":"/p/a.kt",
               "diff":{"path":"a.kt","added":3,"removed":1,"hunks":[{"oldStart":1,"oldLines":2,"newStart":1,"newLines":4,"lines":[" a","-b","+c",null]},"x",{}]}""",
        )
        assertEquals(
            WEvent.Tool(
                "e", 100, "tu", "Edit", "Edit a.kt", mapOf("file_path" to "a.kt", "n" to "1"), "error", "out", 2, 300,
                WDiff("a.kt", 3, 1, listOf(WHunk(1, 2, 1, 4, listOf(" a", "-b", "+c")), WHunk(0, 0, 0, 0, emptyList()))),
                "/p/a.kt",
            ),
            e,
        )
    }

    @Test fun toolDefaults() {
        assertEquals(WEvent.Tool("e", 100, null, "Tool", null, emptyMap(), "done", null, null, null, null, null), ev("tool"))
        assertNull((ev("tool", ""","diff":"x"""") as WEvent.Tool).diff)
        assertEquals(WDiff("", 0, 0, emptyList()), (ev("tool", ""","diff":{}""") as WEvent.Tool).diff)
    }

    @Test fun approval() {
        assertEquals(WEvent.Approval("e", 100, "a1", "Run ls", "allowed"), ev("approval", ""","approvalId":"a1","summary":"Run ls","resolution":"allowed""""))
        assertEquals(WEvent.Approval("e", 100, "", null, null), ev("approval"))
    }

    @Test fun result() {
        assertEquals(WEvent.Result("e", 100, false, 10, 0.5, 3, "boom"), ev("result", ""","ok":false,"durationMs":10,"costUsd":0.5,"turns":3,"error":"boom""""))
        assertEquals(WEvent.Result("e", 100, true, null, null, null, null), ev("result"))
        assertTrue((ev("result", ""","ok":"no"""") as WEvent.Result).ok)
        assertFalse((ev("result", ""","ok":"False"""") as WEvent.Result).ok)
    }

    @Test fun notice() {
        val e = ev(
            "notice",
            ""","text":"Restarted","tone":"warn","command":"u1","blocker":"limit","unsent":{"reason":"returned","prompts":[{"text":"p1","clientId":"c1"},{"clientId":" "},3]}""",
        )
        assertEquals(
            WEvent.Notice("e", 100, "Restarted", "warn", "u1", Unsent(true, listOf(Unsent.Prompt("p1", "c1"), Unsent.Prompt("", null))), "limit"),
            e,
        )
    }

    @Test fun noticeDefaults() {
        assertEquals(WEvent.Notice("e", 100, "", "info"), ev("notice"))
        assertNull((ev("notice", ""","command":12""") as WEvent.Notice).command)
        assertNull((ev("notice", ""","command":" """") as WEvent.Notice).command)
        assertNull((ev("notice", ""","blocker":"","unsent":"x"""") as WEvent.Notice).blocker)
        assertEquals(Unsent(false, emptyList()), (ev("notice", ""","unsent":{"reason":"dropped"}""") as WEvent.Notice).unsent)
        assertEquals(Unsent(false, emptyList()), (ev("notice", ""","unsent":{"reason":"Returned"}""") as WEvent.Notice).unsent)
        assertNull((ev("notice", ""","unsent":null""") as WEvent.Notice).unsent)
    }

    @Test fun unknown() {
        assertEquals(WEvent.Unknown("e", 100, "compaction", "Compacted"), ev("compaction", ""","text":"Compacted","summary":"s""""))
        assertEquals(WEvent.Unknown("e", 100, "compaction", "s"), ev("compaction", ""","summary":"s""""))
        assertEquals(WEvent.Unknown("e", 100, "?", null), Wire.event(j("""{"id":"e","ts":100}""")))
        assertEquals(WEvent.Unknown("e", 100, "?", "t"), Wire.event(j("""{"id":"e","ts":100,"kind":null,"text":"t"}""")))
        assertEquals(WEvent.Unknown("e", 100, "User", null), ev("User"))
    }

    // ── Change 3: a chart on a tool event ──

    private val fullTool =
        ""","toolUseId":"tu","name":"Chart","summary":"Draw","input":{"a":1},"status":"error","output":"out",
           "exitCode":2,"durationMs":300,"path":"/p/a.kt","diff":{"path":"a.kt","added":3,"removed":1,"hunks":[]}"""

    @Test fun toolChartAbsentOrNotObject() {
        assertNull((ev("tool") as WEvent.Tool).chart)
        assertNull((ev("tool", fullTool) as WEvent.Tool).chart)
        for (v in listOf("null", "\"bars\"", "\"\"", "5", "1.5", "true", "false", "[]", "[{\"x\":1}]")) {
            val e = ev("tool", "$fullTool,\"chart\":$v") as WEvent.Tool
            assertNull(e.chart, "chart: $v")
            assertEquals(ev("tool", fullTool), e, "chart: $v")
        }
    }

    // Change 4: a chart the host's real WChart.read can draw (the shape the server sends).
    private val drawableChart =
        """{"form":"bars","title":"Fruit","unit":null,"x":"fruit","labels":["pear","apple"],"times":null,"series":[{"name":"count","values":[5,3]}],"stacked":false,"log":false,"marks":[],"rest":null,"leftOut":0}"""

    @Test fun toolChartObject() {
        val chart = drawableChart
        val with = ev("tool", "$fullTool,\"chart\":$chart") as WEvent.Tool
        val expected = WChart.read(JSONObject(chart))
        assertEquals(expected, with.chart)
        assertTrue(with.chart != null)
        assertEquals(ev("tool", fullTool), with.copy(chart = null))
        // Field order in the event doesn't matter, nor does an empty object.
        val first = Wire.event(j("""{"chart":$chart,"id":"e","ts":100,"kind":"tool"}""")) as WEvent.Tool
        assertEquals(expected, first.chart)
        assertEquals(WChart.read(JSONObject("{}")), (ev("tool", ""","chart":{}""") as WEvent.Tool).chart)
        // A tool event without ts still reads its chart.
        val noTs = Wire.event(j("""{"id":"e","kind":"tool","chart":$chart}""")) as WEvent.Tool
        assertEquals(expected, noTs.chart)
        assertTrue(noTs.tsGuessed)
    }

    @Test fun otherKindsIgnoreChart() {
        val notice = ""","text":"Restarted","tone":"warn","command":"u1","blocker":"limit","unsent":{"reason":"returned","prompts":[{"text":"p1"}]}"""
        assertEquals(ev("notice", notice), ev("notice", """$notice,"chart":$drawableChart"""))
        assertEquals(ev("notice"), ev("notice", ""","chart":$drawableChart"""))
        assertEquals(ev("user", ""","text":"hi""""), ev("user", ""","text":"hi","chart":$drawableChart"""))
        assertEquals(ev("compaction", ""","text":"c""""), ev("compaction", ""","text":"c","chart":$drawableChart"""))
    }

    @Test fun toolBuiltWithoutChart() {
        assertNull(WEvent.Tool("e", 100, null, "Tool", null, emptyMap(), "done", null, null, null, null, null).chart)
        assertNull(WEvent.Tool("e", 100, null, "Tool", null, emptyMap(), "done", null, null, null, null, null, tsGuessed = true).chart)
    }
}
