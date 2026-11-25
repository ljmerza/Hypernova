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
    private fun ev(kind: String, fields: String = "") = Wire.event(j("""{"ref":"e","stamp":100,"category":"$kind"$fields}"""))

    @Test fun requiredId() {
        assertFailsWith<JSONException> { Wire.event(j("""{"category":"user","stamp":1}""")) }
        assertFailsWith<JSONException> { Wire.event(j("""{"ref":3,"category":"user","stamp":1}""")) }
        assertFailsWith<JSONException> { Wire.event(j("""{"ref":null}""")) }
    }

    @Test fun tsPresent() {
        val e = ev("assistant")
        assertEquals(100, e.ts)
        assertFalse(e.tsGuessed)
        assertEquals(100, Wire.event(j("""{"ref":"e","stamp":"100","category":"reasoning"}""")).ts)
    }

    @Test fun tsMissingIsGuessed() {
        for (input in listOf("""{"ref":"e","category":"assistant"}""", """{"ref":"e","stamp":null}""", """{"ref":"e","stamp":"soon","category":"call"}""")) {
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
            ""","content":"hi","documents":[{"location":"/x/y.txt"},{"handle":"no path"}],"slashCall":{"handle":"review","arguments":"  12  ","category":"ability"},"sendRef":"c"""",
        )
        assertEquals(WEvent.User("e", 100, "hi", listOf(Attachment("/x/y.txt", "y.txt", null, 0)), CommandRun("review", "12", "ability"), "c"), e)
    }

    @Test fun userDefaults() {
        assertEquals(WEvent.User("e", 100, ""), ev("user"))
        assertEquals(WEvent.User("e", 100, ""), ev("user", ""","sendRef":" ","slashCall":"review""""))
    }

    @Test fun userCommand() {
        assertNull((ev("user", ""","slashCall":{"handle":" ","arguments":"x"}""") as WEvent.User).command)
        assertEquals(CommandRun("compact", "", "local"), (ev("user", ""","slashCall":{"handle":"compact"}""") as WEvent.User).command)
        assertEquals(CommandRun("x", "a b", "brand-new"), (ev("user", ""","slashCall":{"handle":"x","arguments":"\ta b\n","category":"brand-new"}""") as WEvent.User).command)
    }

    @Test fun assistant() {
        assertEquals(WEvent.Assistant("e", 100, "hello", true), ev("assistant", ""","content":"hello","stillComing":true"""))
        assertEquals(WEvent.Assistant("e", 100, "", false), ev("assistant"))
    }

    @Test fun thinking() {
        assertEquals(WEvent.Thinking("e", 100, 42), ev("reasoning", ""","letterCount":42"""))
        assertEquals(WEvent.Thinking("e", 100, 0), ev("reasoning"))
    }

    @Test fun tool() {
        val e = ev(
            "call",
            ""","callRef":"tu","handle":"Edit","gist":"Edit a.kt","toolArgs":{"file_path":"a.kt","n":1},"progress":"error","printout":"out",
               "exitStatus":2,"tookMs":300,"location":"/p/a.kt",
               "patch":{"location":"a.kt","linesIn":3,"linesOut":1,"chunks":[{"beforeFrom":1,"beforeLength":2,"afterFrom":1,"afterLength":4,"textRows":[" a","-b","+c",null]},"x",{}]}""",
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
        assertEquals(WEvent.Tool("e", 100, null, "Tool", null, emptyMap(), "finished", null, null, null, null, null), ev("call"))
        assertNull((ev("call", ""","patch":"x"""") as WEvent.Tool).diff)
        assertEquals(WDiff("", 0, 0, emptyList()), (ev("call", ""","patch":{}""") as WEvent.Tool).diff)
    }

    @Test fun approval() {
        assertEquals(WEvent.Approval("e", 100, "a1", "Run ls", "grant"), ev("permit", ""","permitRef":"a1","gist":"Run ls","settledAs":"grant""""))
        assertEquals(WEvent.Approval("e", 100, "", null, null), ev("permit"))
    }

    @Test fun result() {
        assertEquals(WEvent.Result("e", 100, false, 10, 0.5, 3, "boom"), ev("outcome_text", ""","success":false,"tookMs":10,"dollars":0.5,"rounds":3,"trouble":"boom""""))
        assertEquals(WEvent.Result("e", 100, true, null, null, null, null), ev("outcome_text"))
        assertTrue((ev("outcome_text", ""","success":"no"""") as WEvent.Result).ok)
        assertFalse((ev("outcome_text", ""","success":"False"""") as WEvent.Result).ok)
    }

    @Test fun notice() {
        val e = ev(
            "heads_up",
            ""","content":"Restarted","mood":"alert","slashCall":"u1","holdup":"cap_hit","notDelivered":{"cause":"handed_back","drafts":[{"content":"p1","sendRef":"c1"},{"sendRef":" "},3]}""",
        )
        assertEquals(
            WEvent.Notice("e", 100, "Restarted", "alert", "u1", Unsent(true, listOf(Unsent.Prompt("p1", "c1"), Unsent.Prompt("", null))), "cap_hit"),
            e,
        )
    }

    @Test fun noticeDefaults() {
        assertEquals(WEvent.Notice("e", 100, "", "plain"), ev("heads_up"))
        assertNull((ev("heads_up", ""","slashCall":12""") as WEvent.Notice).command)
        assertNull((ev("heads_up", ""","slashCall":" """") as WEvent.Notice).command)
        assertNull((ev("heads_up", ""","holdup":"","notDelivered":"x"""") as WEvent.Notice).blocker)
        assertEquals(Unsent(false, emptyList()), (ev("heads_up", ""","notDelivered":{"cause":"discarded"}""") as WEvent.Notice).unsent)
        assertEquals(Unsent(false, emptyList()), (ev("heads_up", ""","notDelivered":{"cause":"Handed_back"}""") as WEvent.Notice).unsent)
        assertNull((ev("heads_up", ""","notDelivered":null""") as WEvent.Notice).unsent)
    }

    @Test fun unknown() {
        assertEquals(WEvent.Unknown("e", 100, "compaction", "Compacted"), ev("compaction", ""","content":"Compacted","gist":"s""""))
        assertEquals(WEvent.Unknown("e", 100, "compaction", "s"), ev("compaction", ""","gist":"s""""))
        assertEquals(WEvent.Unknown("e", 100, "?", null), Wire.event(j("""{"ref":"e","stamp":100}""")))
        assertEquals(WEvent.Unknown("e", 100, "?", "t"), Wire.event(j("""{"ref":"e","stamp":100,"category":null,"content":"t"}""")))
        assertEquals(WEvent.Unknown("e", 100, "User", null), ev("User"))
    }

    // ── Change 3: a chart on a tool event ──

    private val fullTool =
        ""","callRef":"tu","handle":"Chart","gist":"Draw","toolArgs":{"a":1},"progress":"error","printout":"out",
           "exitStatus":2,"tookMs":300,"location":"/p/a.kt","patch":{"location":"a.kt","linesIn":3,"linesOut":1,"chunks":[]}"""

    @Test fun toolChartAbsentOrNotObject() {
        assertNull((ev("call") as WEvent.Tool).chart)
        assertNull((ev("call", fullTool) as WEvent.Tool).chart)
        for (v in listOf("null", "\"bars\"", "\"\"", "5", "1.5", "true", "false", "[]", "[{\"x\":1}]")) {
            val e = ev("call", "$fullTool,\"graph\":$v") as WEvent.Tool
            assertNull(e.chart, "chart: $v")
            assertEquals(ev("call", fullTool), e, "chart: $v")
        }
    }

    // Change 4: a chart the host's real WChart.read can draw (the shape the server sends),
    // in the server's new names since Change 5 (wire contexts `Chart`, `Chart.series`).
    private val drawableChart =
        """{"shape":"bars","heading":"Fruit","measure":null,"across":"fruit","captions":["pear","apple"],"timestamps":null,"series":[{"handle":"count","readings":[5,3]}],"stacked":false,"ratioScale":false,"highlights":[],"remainder":null,"leftOut":0}"""

    @Test fun toolChartObject() {
        val chart = drawableChart
        val with = ev("call", "$fullTool,\"graph\":$chart") as WEvent.Tool
        val expected = WChart.read(JSONObject(chart))
        assertEquals(expected, with.chart)
        assertTrue(with.chart != null)
        assertEquals(ev("call", fullTool), with.copy(chart = null))
        // Field order in the event doesn't matter, nor does an empty object.
        val first = Wire.event(j("""{"graph":$chart,"ref":"e","stamp":100,"category":"call"}""")) as WEvent.Tool
        assertEquals(expected, first.chart)
        assertEquals(WChart.read(JSONObject("{}")), (ev("call", ""","graph":{}""") as WEvent.Tool).chart)
        // A tool event without ts still reads its chart.
        val noTs = Wire.event(j("""{"ref":"e","category":"call","graph":$chart}""")) as WEvent.Tool
        assertEquals(expected, noTs.chart)
        assertTrue(noTs.tsGuessed)
    }

    @Test fun otherKindsIgnoreChart() {
        val notice = ""","content":"Restarted","mood":"alert","slashCall":"u1","holdup":"cap_hit","notDelivered":{"cause":"handed_back","drafts":[{"content":"p1"}]}"""
        assertEquals(ev("heads_up", notice), ev("heads_up", """$notice,"graph":$drawableChart"""))
        assertEquals(ev("heads_up"), ev("heads_up", ""","graph":$drawableChart"""))
        assertEquals(ev("user", ""","content":"hi""""), ev("user", ""","content":"hi","graph":$drawableChart"""))
        assertEquals(ev("compaction", ""","content":"c""""), ev("compaction", ""","content":"c","graph":$drawableChart"""))
    }

    @Test fun toolBuiltWithoutChart() {
        assertNull(WEvent.Tool("e", 100, null, "Tool", null, emptyMap(), "finished", null, null, null, null, null).chart)
        assertNull(WEvent.Tool("e", 100, null, "Tool", null, emptyMap(), "finished", null, null, null, null, null, tsGuessed = true).chart)
    }

    // ── Change 5: only the new wire names are read ──

    @Test fun oldNamesNoLongerRead() {
        // The old id key alone is no longer an id.
        assertFailsWith<JSONException> { Wire.event(j("""{"id":"e","ts":100,"kind":"user","text":"hi"}""")) }
        // Old kind words read as unknown kinds now, and old field names aren't read.
        assertEquals(WEvent.Unknown("e", 100, "tool", null), ev("tool", ""","name":"Edit","text":"t","summary":"s""""))
        assertEquals(WEvent.Unknown("e", 100, "notice", null), ev("notice", ""","text":"Restarted""""))
        assertEquals(WEvent.Unknown("e", 100, "thinking", null), ev("thinking", ""","chars":42"""))
        // Old keys under the new kind words give the defaults.
        val before = System.currentTimeMillis()
        val user = Wire.event(j("""{"ref":"e","ts":100,"kind":"user","category":"user","text":"hi","files":[{"location":"/a"}],"command":{"handle":"x"},"clientId":"c"}"""))
        assertTrue(user.tsGuessed)
        assertTrue(user.ts >= before)
        assertEquals(WEvent.User("e", user.ts, "", tsGuessed = true), user)
        assertEquals(
            ev("call"),
            ev("call", ""","toolUseId":"tu","name":"Edit","summary":"s","input":{"a":1},"status":"error","output":"o","exitCode":2,"durationMs":3,"diff":{},"path":"/p","chart":$drawableChart"""),
        )
        assertEquals(ev("outcome_text"), ev("outcome_text", ""","ok":false,"durationMs":10,"costUsd":0.5,"turns":3,"error":"boom""""))
        assertEquals(ev("heads_up"), ev("heads_up", ""","text":"t","tone":"warn","command":"u1","blocker":"limit","unsent":{"reason":"returned"}"""))
        assertEquals(Unsent(false, emptyList()), (ev("heads_up", ""","notDelivered":{"reason":"returned","prompts":[{"text":"p"}]}""") as WEvent.Notice).unsent)
    }
}
