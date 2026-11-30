package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatWireUsageTest {
    /** `rest-session-usage.json` in the new names (as in `wire2/fixtures-new/`), built inline. */
    private val fixtureJson = """{"spend":{"llm":null,"modelCaption":null,"windowTokens":null,
        "units":{"promptUnits":12,"replyUnits":88,"reusedUnits":20000,"storedUnits":0},
        "workerUnits":20100,"dollars":0.0029,"preciseCost":false,
        "shortWindow":{"percentUsed":100,"refillTime":1800000000000},
        "weeklyWindow":{"percentUsed":62,"refillTime":1800000000000},
        "allowanceFrom":"from_anthropic","revisedTime":1800000000000}}"""

    private fun usage(json: String) = ChatCalls.readSpend(JSONObject(json))

    private fun pct(context: String) = usage("""{"windowTokens": $context}""").windowPercent

    @Test fun fixtureReadsEveryValue() {
        val u = ChatCalls.readSpend(JSONObject(fixtureJson).getJSONObject("spend"))
        assertNull(u.llm)
        assertNull(u.modelCaption)
        assertNull(u.windowUsed)
        assertNull(u.windowSize)
        assertNull(u.windowPercent)
        assertFalse(u.windowExact)
        assertEquals(12L, u.promptUnits)
        assertEquals(88L, u.replyUnits)
        assertEquals(20000L, u.cacheHits)
        assertEquals(0L, u.cacheFills)
        assertEquals(20100L, u.workerUnits)
        assertEquals(0.0029, u.dollars!!, 0.0)
        assertFalse(u.preciseCost)
        assertEquals(20100L, u.units)
    }

    @Test fun fullObject() {
        val u = usage(
            """{"llm":"claude-opus-5-5","modelCaption":"Opus 5.5",
               "windowTokens":{"consumed":50000,"bucket":200000,"percentUsed":25,"precise":true},
               "units":{"promptUnits":1,"replyUnits":2,"reusedUnits":3,"storedUnits":4},
               "workerUnits":100,"dollars":1.25,"preciseCost":true}""",
        )
        assertEquals(
            ChatSpend("claude-opus-5-5", "Opus 5.5", 50000L, 200000L, 25, true, 1L, 2L, 3L, 4L, 100L, 1.25, true),
            u,
        )
        assertEquals(10L, u.units)
    }

    @Test fun pctWhole() = assertEquals(42, pct("""{"percentUsed": 42}"""))

    @Test fun pctFractionCutTowardZero() {
        assertEquals(42, pct("""{"percentUsed": 42.9}"""))
        assertEquals(-3, pct("""{"percentUsed": -3.7}"""))
    }

    @Test fun pctPlainNumberText() {
        assertEquals(17, pct("""{"percentUsed": "17"}"""))
        assertEquals(42, pct("""{"percentUsed": "42.9"}"""))
    }

    @Test fun pctNullAndMissing() {
        assertNull(pct("""{"percentUsed": null}"""))
        assertNull(pct("""{"consumed": 10}"""))
    }

    @Test fun pctNotClampedNorWorkedOut() {
        assertEquals(150, pct("""{"percentUsed": 150}"""))
        assertNull(pct("""{"consumed": 50, "bucket": 100}"""))
    }

    @Test fun pctIsTheHostIntHelper() {
        val ctx = JSONObject("""{"percentUsed": 4294967297}""")
        assertEquals(ctx.wholeNumber("percentUsed"), pct(ctx.toString()))
        assertEquals(1, pct(ctx.toString()))
    }

    @Test fun contextNotAnObjectCountsAsNone() {
        for (c in listOf("42", "\"x\"", "[1,2]", "true", "null")) {
            val u = usage("""{"windowTokens": $c}""")
            assertNull(u.windowUsed)
            assertNull(u.windowSize)
            assertNull(u.windowPercent)
            assertFalse(u.windowExact)
        }
        assertNull(usage("{}").windowUsed)
    }

    @Test fun contextExactWithoutKeyIsFalse() {
        val u = usage("""{"windowTokens": {"consumed": 5, "bucket": 10}}""")
        assertEquals(5L, u.windowUsed)
        assertEquals(10L, u.windowSize)
        assertFalse(u.windowExact)
    }

    @Test fun missingTokens() {
        val u = usage("""{"workerUnits": 9}""")
        assertEquals(listOf(0L, 0L, 0L, 0L), listOf(u.promptUnits, u.replyUnits, u.cacheHits, u.cacheFills))
        assertEquals(0L, u.units)
        assertEquals(9L, u.workerUnits)
    }

    @Test fun emptyTokens() {
        val u = usage("""{"units": {}}""")
        assertEquals(listOf(0L, 0L, 0L, 0L), listOf(u.promptUnits, u.replyUnits, u.cacheHits, u.cacheFills))
    }

    @Test fun partlyFilledTokens() {
        val u = usage("""{"units": {"promptUnits": 7, "replyUnits": null, "storedUnits": "3"}}""")
        assertEquals(listOf(7L, 0L, 0L, 3L), listOf(u.promptUnits, u.replyUnits, u.cacheHits, u.cacheFills))
        assertEquals(10L, u.units)
    }

    @Test fun tokensNotAnObject() {
        assertEquals(0L, usage("""{"units": 55}""").units)
    }

    @Test fun agentTokensMissingOrNull() {
        assertEquals(0L, usage("{}").workerUnits)
        assertEquals(0L, usage("""{"workerUnits": null}""").workerUnits)
    }

    @Test fun costNullAndFraction() {
        assertNull(usage("""{"dollars": null}""").dollars)
        assertNull(usage("{}").dollars)
        assertEquals(0.125, usage("""{"dollars": 0.125}""").dollars!!, 0.0)
        assertEquals(2.5, usage("""{"dollars": "2.5"}""").dollars!!, 0.0)
    }

    @Test fun costExactAndModelReadings() {
        assertTrue(usage("""{"preciseCost": "TRUE"}""").preciseCost)
        assertFalse(usage("""{"preciseCost": 1}""").preciseCost)
        assertEquals("5", usage("""{"llm": 5}""").llm)
    }

    @Test fun tokensAddsFourCountsWithoutAgentTokens() {
        val u = usage("""{"units":{"promptUnits":1000,"replyUnits":200,"reusedUnits":30,"storedUnits":4},"workerUnits":99999}""")
        assertEquals(1234L, u.units)
    }

    @Test fun unknownKeysIgnored() {
        val plain = usage("""{"llm":"m","units":{"promptUnits":1}}""")
        val noisy = usage(
            """{"llm":"m","units":{"promptUnits":1,"extra":5},"shortWindow":{"percentUsed":100},"weeklyWindow":{"percentUsed":3},
               "allowanceFrom":"from_anthropic","revisedTime":1800000000000,"whatever":[1]}""",
        )
        assertEquals(plain, noisy)
    }

    @Test fun oldNamesNoLongerRead() {
        val u = usage(
            """{"model":"claude-opus-5-5","modelName":"Opus 5.5",
               "context":{"used":50000,"window":200000,"pct":25,"exact":true},
               "tokens":{"input":1,"output":2,"cacheRead":3,"cacheWrite":4},
               "agentTokens":100,"costUsd":1.25,"costExact":true}""",
        )
        assertEquals(ChatSpend(null, null, null, null, null, false, 0L, 0L, 0L, 0L, 0L, null, false), u)
        // The inner keys alone, under the new object names, aren't read either.
        val inner = usage("""{"windowTokens":{"used":5,"window":10,"pct":50,"exact":true},"units":{"input":1,"output":2}}""")
        assertNull(inner.windowUsed)
        assertNull(inner.windowSize)
        assertNull(inner.windowPercent)
        assertFalse(inner.windowExact)
        assertEquals(0L, inner.units)
    }
}
