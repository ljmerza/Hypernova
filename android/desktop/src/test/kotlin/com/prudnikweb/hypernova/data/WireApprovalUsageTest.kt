package com.prudnikweb.hypernova.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WireApprovalUsageTest {
    private fun j(s: String) = JSONObject(s)

    // ── approval ──

    @Test fun requiredId() {
        assertFailsWith<JSONException> { Wire.approval(JSONObject()) }
        assertFailsWith<JSONException> { Wire.approval(j("""{"id":1}""")) }
    }

    @Test fun defaults() {
        val before = System.currentTimeMillis()
        val a = Wire.approval(j("""{"id":"a"}"""))
        val after = System.currentTimeMillis()
        assertTrue(a.createdAt in before..after)
        assertEquals(
            WApproval(
                id = "a", sessionId = "", createdAt = a.createdAt, expiresAt = null, kind = "tool", toolName = "Tool", summary = "",
                input = emptyMap(), reason = null, canAlways = false, questions = emptyList(), plan = null,
            ),
            a,
        )
    }

    @Test fun everyField() {
        val o = j(
            """{"id":"a","sessionId":"s","createdAt":10,"expiresAt":20,"kind":"question","toolName":"MultiEdit","summary":"Edit",
               "input":{"file_path":"a.kt","edits":[{"old_string":"x","new_string":"y"},"bad",{"new_string":"z"},{"old_string":"w"}]},
               "reason":"because","canAlways":true,"canSession":true,
               "questions":[{"question":"Which?","header":"H","multiSelect":true,"options":[{"label":"A","description":"da"},{"description":" "},7]},5,{}],
               "plan":"the plan","agentId":"ag","agentLabel":"Explorer","autoDeny":true,
               "alwaysRules":["Bash(ls:*)"," ",3,null,"","Read"],"alwaysScope":"project","why":{"rule":"x"}}"""
        )
        val a = Wire.approval(o)
        assertEquals(
            WApproval(
                id = "a", sessionId = "s", createdAt = 10, expiresAt = 20, kind = "question", toolName = "MultiEdit", summary = "Edit",
                input = mapOf("file_path" to "a.kt", "edits" to """{"old_string":"x","new_string":"y"}, bad, {"new_string":"z"}, {"old_string":"w"}"""), reason = "because", canAlways = true, canSession = true,
                questions = listOf(
                    Question("Which?", "H", true, listOf(Question.Option("A", "da"), Question.Option("", null))),
                    Question("", "", false, emptyList()),
                ),
                plan = "the plan", agentId = "ag", agentLabel = "Explorer",
                edits = listOf("x" to "y", "" to "z", "w" to ""),
                autoDeny = true, alwaysRules = listOf("Bash(ls:*)", "Read"), alwaysScope = "project",
                why = Why.wire(j("""{"rule":"x"}""")),
            ),
            a,
        )
    }

    @Test fun blanksAndOddValues() {
        val a = Wire.approval(j("""{"id":"a","reason":" ","agentId":"","agentLabel":" ","alwaysScope":"","alwaysRules":"Read","edits":[{"old_string":"x"}],"why":"no"}"""))
        assertNull(a.reason)
        assertNull(a.agentId)
        assertNull(a.agentLabel)
        assertNull(a.alwaysScope)
        assertEquals(emptyList(), a.alwaysRules)
        assertEquals(emptyList(), a.edits)
        assertNull(a.why)
    }

    // ── usage ──

    @Test fun usageNull() {
        assertNull(Wire.usage(null))
    }

    @Test fun usageDefaults() {
        assertEquals(WUsage(null, null, "none", null, emptyList(), null), Wire.usage(JSONObject()))
    }

    @Test fun usageEveryField() {
        val o = j(
            """{"fiveHour":{"pct":12.5,"resetsAt":100},"sevenDay":{"pct":62},"source":"official","observedAt":5,
               "models":[{"label":"Sonnet","pct":12}],"rate":{"fiveHour":0.5,"sevenDay":null,"working":true},"estimate":{"x":1}}"""
        )
        assertEquals(
            WUsage(Window(12.5, 100), Window(62.0, 0), "official", 5, ModelWeeks.wire(JSONArray("""[{"label":"Sonnet","pct":12}]""")), UsageRate(0.5f, null)),
            Wire.usage(o),
        )
    }

    @Test fun usageWindowsAndRate() {
        val u = Wire.usage(j("""{"fiveHour":{"resetsAt":100},"sevenDay":"x","rate":{"sevenDay":"0.25"}}"""))!!
        assertNull(u.fiveHour)
        assertNull(u.sevenDay)
        assertEquals(UsageRate(null, 0.25f), u.rate)
        assertNull(Wire.usage(j("""{"fiveHour":{"pct":null}}"""))!!.fiveHour)
        assertNull(Wire.usage(j("""{"rate":5}"""))!!.rate)
    }
}
