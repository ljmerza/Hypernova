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
        assertFailsWith<JSONException> { Wire.approval(j("""{"ref":1}""")) }
    }

    @Test fun defaults() {
        val before = System.currentTimeMillis()
        val a = Wire.approval(j("""{"ref":"a"}"""))
        val after = System.currentTimeMillis()
        assertTrue(a.createdAt in before..after)
        assertEquals(
            WApproval(
                id = "a", sessionId = "", createdAt = a.createdAt, expiresAt = null, kind = "call", toolName = "Tool", summary = "",
                input = emptyMap(), reason = null, canAlways = false, questions = emptyList(), plan = null,
            ),
            a,
        )
    }

    @Test fun everyField() {
        val o = j(
            """{"ref":"a","chatRef":"s","madeTime":10,"lapseTime":20,"category":"inquiry","function":"MultiEdit","gist":"Edit",
               "toolArgs":{"file_path":"a.kt","edits":[{"old_string":"x","new_string":"y"},"bad",{"new_string":"z"},{"old_string":"w"}]},
               "cause":"because","canRemember":true,"canForChat":true,
               "inquiries":[{"inquiry":"Which?","chip":"H","pickMany":true,"alternatives":[{"caption":"A","about":"da"},{"about":" "},7]},5,{}],
               "proposal":"the plan","workerRef":"ag","workerCaption":"Explorer","autoDeny":true,
               "alwaysRules":["Bash(ls:*)"," ",3,null,"","Read"],"alwaysScope":"project","because":{"policy":"x"}}"""
        )
        val a = Wire.approval(o)
        assertEquals(
            WApproval(
                id = "a", sessionId = "s", createdAt = 10, expiresAt = 20, kind = "inquiry", toolName = "MultiEdit", summary = "Edit",
                input = mapOf("file_path" to "a.kt", "edits" to """{"old_string":"x","new_string":"y"}, bad, {"new_string":"z"}, {"old_string":"w"}"""), reason = "because", canAlways = true, canSession = true,
                questions = listOf(
                    Question("Which?", "H", true, listOf(Question.Option("A", "da"), Question.Option("", null))),
                    Question("", "", false, emptyList()),
                ),
                plan = "the plan", agentId = "ag", agentLabel = "Explorer",
                edits = listOf("x" to "y", "" to "z", "w" to ""),
                autoDeny = true, alwaysRules = listOf("Bash(ls:*)", "Read"), alwaysScope = "project",
                why = Why.wire(j("""{"policy":"x"}""")),
            ),
            a,
        )
    }

    @Test fun blanksAndOddValues() {
        val a = Wire.approval(j("""{"ref":"a","cause":" ","workerRef":"","workerCaption":" ","alwaysScope":"","alwaysRules":"Read","edits":[{"old_string":"x"}],"because":"no"}"""))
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
        assertEquals(WUsage(null, null, "nothing", null, emptyList(), null), Wire.usage(JSONObject()))
    }

    @Test fun usageEveryField() {
        val o = j(
            """{"shortWindow":{"percentUsed":12.5,"refillTime":100},"weeklyWindow":{"percentUsed":62},"comesFrom":"from_anthropic","seenTime":5,
               "perLlm":[{"caption":"Sonnet","percentUsed":12}],"pace":{"shortWindow":0.5,"weeklyWindow":null,"isBusy":true},"estimate":{"x":1}}"""
        )
        assertEquals(
            WUsage(Window(12.5, 100), Window(62.0, 0), "from_anthropic", 5, ModelWeeks.wire(JSONArray("""[{"caption":"Sonnet","percentUsed":12}]""")), UsageRate(0.5f, null)),
            Wire.usage(o),
        )
    }

    @Test fun usageWindowsAndRate() {
        val u = Wire.usage(j("""{"shortWindow":{"refillTime":100},"weeklyWindow":"x","pace":{"weeklyWindow":"0.25"}}"""))!!
        assertNull(u.fiveHour)
        assertNull(u.sevenDay)
        assertEquals(UsageRate(null, 0.25f), u.rate)
        assertNull(Wire.usage(j("""{"shortWindow":{"percentUsed":null}}"""))!!.fiveHour)
        assertNull(Wire.usage(j("""{"pace":5}"""))!!.rate)
    }

    // ── Change 5: only the new wire names are read ──

    @Test fun approvalOldNamesNoLongerRead() {
        assertFailsWith<JSONException> { Wire.approval(j("""{"id":"a"}""")) }
        val before = System.currentTimeMillis()
        val a = Wire.approval(
            j(
                """{"ref":"a","sessionId":"s","createdAt":10,"expiresAt":20,"kind":"question","toolName":"MultiEdit","summary":"Edit",
                   "input":{"file_path":"a.kt","edits":[{"old_string":"x","new_string":"y"}]},"reason":"because","canAlways":true,"canSession":true,
                   "questions":[{"question":"Which?"}],"plan":"the plan","agentId":"ag","agentLabel":"Explorer","why":{"rule":"x"}}"""
            )
        )
        val after = System.currentTimeMillis()
        assertTrue(a.createdAt in before..after)
        assertEquals(
            WApproval(
                id = "a", sessionId = "", createdAt = a.createdAt, expiresAt = null, kind = "call", toolName = "Tool", summary = "",
                input = emptyMap(), reason = null, canAlways = false, questions = emptyList(), plan = null,
            ),
            a,
        )
        // Old names inside a new question aren't read either.
        val q = Wire.approval(j("""{"ref":"a","inquiries":[{"question":"Which?","header":"H","multiSelect":true,"options":[{"label":"A"}]}]}""")).questions
        assertEquals(listOf(Question("", "", false, emptyList())), q)
    }

    @Test fun usageOldNamesNoLongerRead() {
        val old = j(
            """{"fiveHour":{"pct":12.5,"resetsAt":100},"sevenDay":{"pct":62},"source":"official","observedAt":5,
               "models":[{"label":"Sonnet","pct":12}],"rate":{"fiveHour":0.5,"sevenDay":0.25}}"""
        )
        assertEquals(Wire.usage(JSONObject()), Wire.usage(old))
        val inner = Wire.usage(j("""{"shortWindow":{"pct":12.5,"resetsAt":100},"weeklyWindow":{"percentUsed":62,"resetsAt":100},"pace":{"fiveHour":0.5}}"""))!!
        assertNull(inner.fiveHour)
        assertEquals(Window(62.0, 0), inner.sevenDay)
        assertEquals(UsageRate(null, null), inner.rate)
    }
}
