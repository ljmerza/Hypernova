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

    // ── permit ──

    @Test fun requiredId() {
        assertFailsWith<JSONException> { Decode.permit(JSONObject()) }
        assertFailsWith<JSONException> { Decode.permit(j("""{"ref":1}""")) }
    }

    @Test fun defaults() {
        val before = System.currentTimeMillis()
        val a = Decode.permit(j("""{"ref":"a"}"""))
        val after = System.currentTimeMillis()
        assertTrue(a.madeTime in before..after)
        assertEquals(
            PermitRecord(
                ref = "a", chatRef = "", madeTime = a.madeTime, lapseTime = null, category = "call", function = "Tool", gist = "",
                toolArgs = emptyMap(), cause = null, canRemember = false, inquiries = emptyList(), proposal = null,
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
        val a = Decode.permit(o)
        assertEquals(
            PermitRecord(
                ref = "a", chatRef = "s", madeTime = 10, lapseTime = 20, category = "inquiry", function = "MultiEdit", gist = "Edit",
                toolArgs = mapOf("file_path" to "a.kt", "edits" to """{"old_string":"x","new_string":"y"}, bad, {"new_string":"z"}, {"old_string":"w"}"""), cause = "because", canRemember = true, canForChat = true,
                inquiries = listOf(
                    Inquiry("Which?", "H", true, listOf(Inquiry.Choice("A", "da"), Inquiry.Choice("", null))),
                    Inquiry("", "", false, emptyList()),
                ),
                proposal = "the plan", workerRef = "ag", workerCaption = "Explorer",
                changePairs = listOf("x" to "y", "" to "z", "w" to ""),
                autoDeny = true, alwaysRules = listOf("Bash(ls:*)", "Read"), alwaysScope = "project",
                why = Why.wire(j("""{"policy":"x"}""")),
            ),
            a,
        )
    }

    @Test fun blanksAndOddValues() {
        val a = Decode.permit(j("""{"ref":"a","cause":" ","workerRef":"","workerCaption":" ","alwaysScope":"","alwaysRules":"Read","edits":[{"old_string":"x"}],"because":"no"}"""))
        assertNull(a.cause)
        assertNull(a.workerRef)
        assertNull(a.workerCaption)
        assertNull(a.alwaysScope)
        assertEquals(emptyList(), a.alwaysRules)
        assertEquals(emptyList(), a.changePairs)
        assertNull(a.why)
    }

    // ── allowance ──

    @Test fun usageNull() {
        assertNull(Decode.allowance(null))
    }

    @Test fun usageDefaults() {
        assertEquals(AllowanceRecord(null, null, "nothing", null, emptyList(), null), Decode.allowance(JSONObject()))
    }

    @Test fun usageEveryField() {
        val o = j(
            """{"shortWindow":{"percentUsed":12.5,"refillTime":100},"weeklyWindow":{"percentUsed":62},"comesFrom":"from_anthropic","seenTime":5,
               "perLlm":[{"caption":"Sonnet","percentUsed":12}],"pace":{"shortWindow":0.5,"weeklyWindow":null,"isBusy":true},"estimate":{"x":1}}"""
        )
        assertEquals(
            AllowanceRecord(Bucket(12.5, 100), Bucket(62.0, 0), "from_anthropic", 5, LlmWeeks.decode(JSONArray("""[{"caption":"Sonnet","percentUsed":12}]""")), AllowancePace(0.5f, null)),
            Decode.allowance(o),
        )
    }

    @Test fun usageWindowsAndRate() {
        val u = Decode.allowance(j("""{"shortWindow":{"refillTime":100},"weeklyWindow":"x","pace":{"weeklyWindow":"0.25"}}"""))!!
        assertNull(u.shortWindow)
        assertNull(u.weeklyWindow)
        assertEquals(AllowancePace(null, 0.25f), u.pace)
        assertNull(Decode.allowance(j("""{"shortWindow":{"percentUsed":null}}"""))!!.shortWindow)
        assertNull(Decode.allowance(j("""{"pace":5}"""))!!.pace)
    }

    // ── Change 5: only the new wire names are read ──

    @Test fun approvalOldNamesNoLongerRead() {
        assertFailsWith<JSONException> { Decode.permit(j("""{"id":"a"}""")) }
        val before = System.currentTimeMillis()
        val a = Decode.permit(
            j(
                """{"ref":"a","sessionId":"s","createdAt":10,"expiresAt":20,"kind":"question","toolName":"MultiEdit","summary":"Edit",
                   "input":{"file_path":"a.kt","edits":[{"old_string":"x","new_string":"y"}]},"reason":"because","canAlways":true,"canSession":true,
                   "questions":[{"question":"Which?"}],"plan":"the plan","agentId":"ag","agentLabel":"Explorer","why":{"rule":"x"}}"""
            )
        )
        val after = System.currentTimeMillis()
        assertTrue(a.madeTime in before..after)
        assertEquals(
            PermitRecord(
                ref = "a", chatRef = "", madeTime = a.madeTime, lapseTime = null, category = "call", function = "Tool", gist = "",
                toolArgs = emptyMap(), cause = null, canRemember = false, inquiries = emptyList(), proposal = null,
            ),
            a,
        )
        // Old names inside a new question aren't read either.
        val q = Decode.permit(j("""{"ref":"a","inquiries":[{"question":"Which?","header":"H","multiSelect":true,"options":[{"label":"A"}]}]}""")).inquiries
        assertEquals(listOf(Inquiry("", "", false, emptyList())), q)
    }

    @Test fun usageOldNamesNoLongerRead() {
        val old = j(
            """{"fiveHour":{"pct":12.5,"resetsAt":100},"sevenDay":{"pct":62},"source":"official","observedAt":5,
               "models":[{"label":"Sonnet","pct":12}],"rate":{"fiveHour":0.5,"sevenDay":0.25}}"""
        )
        assertEquals(Decode.allowance(JSONObject()), Decode.allowance(old))
        val inner = Decode.allowance(j("""{"shortWindow":{"pct":12.5,"resetsAt":100},"weeklyWindow":{"percentUsed":62,"resetsAt":100},"pace":{"fiveHour":0.5}}"""))!!
        assertNull(inner.shortWindow)
        assertEquals(Bucket(62.0, 0), inner.weeklyWindow)
        assertEquals(AllowancePace(null, null), inner.pace)
    }
}
