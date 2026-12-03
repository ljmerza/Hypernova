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
    private fun ev(kind: String, fields: String = "") = Decode.post(j("""{"ref":"e","stamp":100,"category":"$kind"$fields}"""))

    @Test fun requiredId() {
        assertFailsWith<JSONException> { Decode.post(j("""{"category":"user","stamp":1}""")) }
        assertFailsWith<JSONException> { Decode.post(j("""{"ref":3,"category":"user","stamp":1}""")) }
        assertFailsWith<JSONException> { Decode.post(j("""{"ref":null}""")) }
    }

    @Test fun tsPresent() {
        val e = ev("assistant")
        assertEquals(100, e.stamp)
        assertFalse(e.tsGuessed)
        assertEquals(100, Decode.post(j("""{"ref":"e","stamp":"100","category":"reasoning"}""")).stamp)
    }

    @Test fun tsMissingIsGuessed() {
        for (input in listOf("""{"ref":"e","category":"assistant"}""", """{"ref":"e","stamp":null}""", """{"ref":"e","stamp":"soon","category":"call"}""")) {
            val before = System.currentTimeMillis()
            val e = Decode.post(j(input))
            val after = System.currentTimeMillis()
            assertTrue(e.stamp in before..after, input)
            assertTrue(e.tsGuessed, input)
        }
    }

    @Test fun user() {
        val e = ev(
            "user",
            ""","content":"hi","documents":[{"location":"/x/y.txt"},{"handle":"no path"}],"slashCall":{"handle":"review","arguments":"  12  ","category":"ability"},"sendRef":"c"""",
        )
        assertEquals(PostRecord.Mine("e", 100, "hi", listOf(Enclosure("/x/y.txt", "y.txt", null, 0)), ShortcutCall("review", "12", "ability"), "c"), e)
    }

    @Test fun userDefaults() {
        assertEquals(PostRecord.Mine("e", 100, ""), ev("user"))
        assertEquals(PostRecord.Mine("e", 100, ""), ev("user", ""","sendRef":" ","slashCall":"review""""))
    }

    @Test fun userCommand() {
        assertNull((ev("user", ""","slashCall":{"handle":" ","arguments":"x"}""") as PostRecord.Mine).slashCall)
        assertEquals(ShortcutCall("compact", "", "local"), (ev("user", ""","slashCall":{"handle":"compact"}""") as PostRecord.Mine).slashCall)
        assertEquals(ShortcutCall("x", "a b", "brand-new"), (ev("user", ""","slashCall":{"handle":"x","arguments":"\ta b\n","category":"brand-new"}""") as PostRecord.Mine).slashCall)
    }

    @Test fun assistant() {
        assertEquals(PostRecord.Reply("e", 100, "hello", true), ev("assistant", ""","content":"hello","stillComing":true"""))
        assertEquals(PostRecord.Reply("e", 100, "", false), ev("assistant"))
    }

    @Test fun thinking() {
        assertEquals(PostRecord.Musing("e", 100, 42), ev("reasoning", ""","letterCount":42"""))
        assertEquals(PostRecord.Musing("e", 100, 0), ev("reasoning"))
    }

    @Test fun tool() {
        val e = ev(
            "call",
            ""","callRef":"tu","handle":"Edit","gist":"Edit a.kt","toolArgs":{"file_path":"a.kt","n":1},"progress":"error","printout":"out",
               "exitStatus":2,"tookMs":300,"location":"/p/a.kt",
               "patch":{"location":"a.kt","linesIn":3,"linesOut":1,"chunks":[{"beforeFrom":1,"beforeLength":2,"afterFrom":1,"afterLength":4,"textRows":[" a","-b","+c",null]},"x",{}]}""",
        )
        assertEquals(
            PostRecord.Call(
                "e", 100, "tu", "Edit", "Edit a.kt", mapOf("file_path" to "a.kt", "n" to "1"), "error", "out", 2, 300,
                PatchRecord("a.kt", 3, 1, listOf(ChunkRecord(1, 2, 1, 4, listOf(" a", "-b", "+c")), ChunkRecord(0, 0, 0, 0, emptyList()))),
                "/p/a.kt",
            ),
            e,
        )
    }

    @Test fun toolDefaults() {
        assertEquals(PostRecord.Call("e", 100, null, "Tool", null, emptyMap(), "finished", null, null, null, null, null), ev("call"))
        assertNull((ev("call", ""","patch":"x"""") as PostRecord.Call).patch)
        assertEquals(PatchRecord("", 0, 0, emptyList()), (ev("call", ""","patch":{}""") as PostRecord.Call).patch)
    }

    @Test fun approval() {
        assertEquals(PostRecord.Permit("e", 100, "a1", "Run ls", "grant"), ev("permit", ""","permitRef":"a1","gist":"Run ls","settledAs":"grant""""))
        assertEquals(PostRecord.Permit("e", 100, "", null, null), ev("permit"))
    }

    @Test fun result() {
        assertEquals(PostRecord.RoundEnd("e", 100, false, 10, 0.5, 3, "boom"), ev("outcome_text", ""","success":false,"tookMs":10,"dollars":0.5,"rounds":3,"trouble":"boom""""))
        assertEquals(PostRecord.RoundEnd("e", 100, true, null, null, null, null), ev("outcome_text"))
        assertTrue((ev("outcome_text", ""","success":"no"""") as PostRecord.RoundEnd).success)
        assertFalse((ev("outcome_text", ""","success":"False"""") as PostRecord.RoundEnd).success)
    }

    @Test fun notice() {
        val e = ev(
            "heads_up",
            ""","content":"Restarted","mood":"alert","slashCall":"u1","holdup":"cap_hit","notDelivered":{"cause":"handed_back","drafts":[{"content":"p1","sendRef":"c1"},{"sendRef":" "},3]}""",
        )
        assertEquals(
            PostRecord.Alert("e", 100, "Restarted", "alert", "u1", Returned(true, listOf(Returned.Draft("p1", "c1"), Returned.Draft("", null))), "cap_hit"),
            e,
        )
    }

    @Test fun noticeDefaults() {
        assertEquals(PostRecord.Alert("e", 100, "", "plain"), ev("heads_up"))
        assertNull((ev("heads_up", ""","slashCall":12""") as PostRecord.Alert).slashCall)
        assertNull((ev("heads_up", ""","slashCall":" """") as PostRecord.Alert).slashCall)
        assertNull((ev("heads_up", ""","holdup":"","notDelivered":"x"""") as PostRecord.Alert).holdup)
        assertEquals(Returned(false, emptyList()), (ev("heads_up", ""","notDelivered":{"cause":"discarded"}""") as PostRecord.Alert).notDelivered)
        assertEquals(Returned(false, emptyList()), (ev("heads_up", ""","notDelivered":{"cause":"Handed_back"}""") as PostRecord.Alert).notDelivered)
        assertNull((ev("heads_up", ""","notDelivered":null""") as PostRecord.Alert).notDelivered)
    }

    // ── Change 12: a notice's haltedBy ──

    /** `wire2/fixtures-new/ws-event-stopped.json`, verbatim. */
    private val stoppedMessage = """
        {
          "topic": "post.added",
          "chatRef": "sess-stopped",
          "post": {
            "ref": "halt:00000000-0000-4000-8000-000000000001",
            "category": "heads_up",
            "stamp": 1800000000000,
            "content": "Stopped.",
            "mood": "plain",
            "haltedBy": "person"
          }
        }
    """

    /** `wire2/fixtures-new/ws-event-notice.json`, verbatim. */
    private val noticeMessage = """
        {
          "topic": "post.added",
          "chatRef": "c0ffee00-0000-4000-8000-00000000c0de",
          "post": {
            "ref": "n:00000000-0000-4000-8000-000000000001",
            "category": "heads_up",
            "stamp": 1800000000000,
            "content": "Claude Code restarted",
            "mood": "alert"
          }
        }
    """

    /** A live message is unwrapped by the host: its `post` object goes to [Decode.post]. */
    private fun live(message: String) = Decode.post(j(message).getJSONObject("post"))

    private val stoppedRef = "halt:00000000-0000-4000-8000-000000000001"

    /** The stopped notice's post with `haltedBy` given as raw JSON, or without the key when null. */
    private fun stopped(haltedBy: String?) = Decode.post(
        j("""{"ref":"$stoppedRef","category":"heads_up","stamp":1800000000000,"content":"Stopped.","mood":"plain"""" +
            (if (haltedBy == null) "" else ""","haltedBy":$haltedBy""") + "}"),
    )

    @Test fun haltedByFixture() {
        val e = live(stoppedMessage)
        assertEquals(PostRecord.Alert(stoppedRef, 1800000000000, "Stopped.", "plain", haltedBy = "person"), e)
        e as PostRecord.Alert
        assertEquals("person", e.haltedBy)
        assertNull(e.slashCall)
        assertNull(e.notDelivered)
        assertNull(e.holdup)
        assertFalse(e.tsGuessed)
    }

    @Test fun haltedByWordsKeptAsSent() {
        for (word in listOf("person", "other_chat", "claude_code", "unclear", "someone_new", " person ", "Person")) {
            assertEquals(
                PostRecord.Alert(stoppedRef, 1800000000000, "Stopped.", "plain", haltedBy = word),
                stopped(JSONObject.quote(word)),
                word,
            )
        }
    }

    @Test fun haltedByAbsentOrNotText() {
        val plain = PostRecord.Alert(stoppedRef, 1800000000000, "Stopped.", "plain")
        assertEquals(plain, stopped(null))
        for (raw in listOf("null", "\"\"", "\"  \"", "3", "true", "{}", "[]", "\"\\t\"")) {
            val e = stopped(raw)
            assertEquals(plain, e, raw)
            assertNull((e as PostRecord.Alert).haltedBy, raw)
        }
    }

    @Test fun haltedByOtherNoticeIsNull() {
        val e = live(noticeMessage)
        assertEquals(PostRecord.Alert("n:00000000-0000-4000-8000-000000000001", 1800000000000, "Claude Code restarted", "alert"), e)
        assertNull((e as PostRecord.Alert).haltedBy)
        assertNull(PostRecord.Alert("e", 1, "", "plain").haltedBy)
    }

    @Test fun haltedByWithOtherNoticeFields() {
        assertEquals(
            PostRecord.Alert("e", 100, "Stopped.", "plain", holdup = "cap_hit", haltedBy = "claude_code"),
            ev("heads_up", ""","content":"Stopped.","holdup":"cap_hit","haltedBy":"claude_code""""),
        )
        val full = ""","content":"Restarted","mood":"alert","slashCall":"u1","holdup":"cap_hit","notDelivered":{"cause":"handed_back","drafts":[{"content":"p1","sendRef":"c1"}]}"""
        val without = ev("heads_up", full) as PostRecord.Alert
        val with = ev("heads_up", full + ""","haltedBy":"other_chat"""") as PostRecord.Alert
        assertEquals("other_chat", with.haltedBy)
        assertEquals(without, with.copy(haltedBy = null))
        assertEquals("u1", with.slashCall)
        assertEquals(Returned(true, listOf(Returned.Draft("p1", "c1"))), with.notDelivered)
        assertEquals("cap_hit", with.holdup)
        // A missing stamp is still guessed, and haltedBy is still read.
        val guessed = Decode.post(j("""{"ref":"e","category":"heads_up","haltedBy":"unclear"}""")) as PostRecord.Alert
        assertTrue(guessed.tsGuessed)
        assertEquals("unclear", guessed.haltedBy)
    }

    @Test fun haltedByIgnoredByOtherCategories() {
        val mine = ""","content":"hi","sendRef":"c1","slashCall":{"handle":"review","arguments":" x ","category":"local"}"""
        assertEquals(ev("user", mine), ev("user", mine + ""","haltedBy":"person""""))
        val call = ""","callRef":"t1","handle":"Bash","gist":"ls","progress":"finished","printout":"ok","exitStatus":0"""
        assertEquals(ev("call", call), ev("call", call + ""","haltedBy":"person""""))
        for (kind in listOf("assistant", "reasoning", "permit", "outcome_text", "compaction")) {
            assertEquals(ev(kind, ""","content":"x""""), ev(kind, ""","content":"x","haltedBy":"person""""), kind)
        }
    }

    @Test fun unknown() {
        assertEquals(PostRecord.Unrecognised("e", 100, "compaction", "Compacted"), ev("compaction", ""","content":"Compacted","gist":"s""""))
        assertEquals(PostRecord.Unrecognised("e", 100, "compaction", "s"), ev("compaction", ""","gist":"s""""))
        assertEquals(PostRecord.Unrecognised("e", 100, "?", null), Decode.post(j("""{"ref":"e","stamp":100}""")))
        assertEquals(PostRecord.Unrecognised("e", 100, "?", "t"), Decode.post(j("""{"ref":"e","stamp":100,"category":null,"content":"t"}""")))
        assertEquals(PostRecord.Unrecognised("e", 100, "User", null), ev("User"))
    }

    // ── Change 3: a chart on a tool event ──

    private val fullTool =
        ""","callRef":"tu","handle":"Chart","gist":"Draw","toolArgs":{"a":1},"progress":"error","printout":"out",
           "exitStatus":2,"tookMs":300,"location":"/p/a.kt","patch":{"location":"a.kt","linesIn":3,"linesOut":1,"chunks":[]}"""

    @Test fun toolChartAbsentOrNotObject() {
        assertNull((ev("call") as PostRecord.Call).chart)
        assertNull((ev("call", fullTool) as PostRecord.Call).chart)
        for (v in listOf("null", "\"bars\"", "\"\"", "5", "1.5", "true", "false", "[]", "[{\"x\":1}]")) {
            val e = ev("call", "$fullTool,\"graph\":$v") as PostRecord.Call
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
        val with = ev("call", "$fullTool,\"graph\":$chart") as PostRecord.Call
        val expected = WChart.read(JSONObject(chart))
        assertEquals(expected, with.chart)
        assertTrue(with.chart != null)
        assertEquals(ev("call", fullTool), with.copy(chart = null))
        // Field order in the event doesn't matter, nor does an empty object.
        val first = Decode.post(j("""{"graph":$chart,"ref":"e","stamp":100,"category":"call"}""")) as PostRecord.Call
        assertEquals(expected, first.chart)
        assertEquals(WChart.read(JSONObject("{}")), (ev("call", ""","graph":{}""") as PostRecord.Call).chart)
        // A tool event without ts still reads its chart.
        val noTs = Decode.post(j("""{"ref":"e","category":"call","graph":$chart}""")) as PostRecord.Call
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
        assertNull(PostRecord.Call("e", 100, null, "Tool", null, emptyMap(), "finished", null, null, null, null, null).chart)
        assertNull(PostRecord.Call("e", 100, null, "Tool", null, emptyMap(), "finished", null, null, null, null, null, tsGuessed = true).chart)
    }

    // ── Change 5: only the new wire names are read ──

    @Test fun oldNamesNoLongerRead() {
        // The old id key alone is no longer an id.
        assertFailsWith<JSONException> { Decode.post(j("""{"id":"e","ts":100,"kind":"user","text":"hi"}""")) }
        // Old kind words read as unknown kinds now, and old field names aren't read.
        assertEquals(PostRecord.Unrecognised("e", 100, "tool", null), ev("tool", ""","name":"Edit","text":"t","summary":"s""""))
        assertEquals(PostRecord.Unrecognised("e", 100, "notice", null), ev("notice", ""","text":"Restarted""""))
        assertEquals(PostRecord.Unrecognised("e", 100, "thinking", null), ev("thinking", ""","chars":42"""))
        // Old keys under the new kind words give the defaults.
        val before = System.currentTimeMillis()
        val user = Decode.post(j("""{"ref":"e","ts":100,"kind":"user","category":"user","text":"hi","files":[{"location":"/a"}],"command":{"handle":"x"},"clientId":"c"}"""))
        assertTrue(user.tsGuessed)
        assertTrue(user.stamp >= before)
        assertEquals(PostRecord.Mine("e", user.stamp, "", tsGuessed = true), user)
        assertEquals(
            ev("call"),
            ev("call", ""","toolUseId":"tu","name":"Edit","summary":"s","input":{"a":1},"status":"error","output":"o","exitCode":2,"durationMs":3,"diff":{},"path":"/p","chart":$drawableChart"""),
        )
        assertEquals(ev("outcome_text"), ev("outcome_text", ""","ok":false,"durationMs":10,"costUsd":0.5,"turns":3,"error":"boom""""))
        assertEquals(ev("heads_up"), ev("heads_up", ""","text":"t","tone":"warn","command":"u1","blocker":"limit","unsent":{"reason":"returned"}"""))
        assertEquals(Returned(false, emptyList()), (ev("heads_up", ""","notDelivered":{"reason":"returned","prompts":[{"text":"p"}]}""") as PostRecord.Alert).notDelivered)
    }
}
