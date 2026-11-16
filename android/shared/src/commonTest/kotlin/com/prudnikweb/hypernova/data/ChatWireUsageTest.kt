package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatWireUsageTest {
    private fun fixture(name: String) = JSONObject(javaClass.classLoader!!.getResource("fixtures/$name")!!.readText())

    private fun usage(json: String) = ChatRepo.parseUsage(JSONObject(json))

    private fun pct(context: String) = usage("""{"context": $context}""").contextPct

    @Test fun fixtureReadsEveryValue() {
        val u = ChatRepo.parseUsage(fixture("rest-session-usage.json").getJSONObject("usage"))
        assertNull(u.model)
        assertNull(u.modelName)
        assertNull(u.contextUsed)
        assertNull(u.contextWindow)
        assertNull(u.contextPct)
        assertFalse(u.contextExact)
        assertEquals(12L, u.input)
        assertEquals(88L, u.output)
        assertEquals(20000L, u.cacheRead)
        assertEquals(0L, u.cacheWrite)
        assertEquals(20100L, u.agentTokens)
        assertEquals(0.0029, u.costUsd!!, 0.0)
        assertFalse(u.costExact)
        assertEquals(20100L, u.tokens)
    }

    @Test fun fullObject() {
        val u = usage(
            """{"model":"claude-opus-5-5","modelName":"Opus 5.5",
               "context":{"used":50000,"window":200000,"pct":25,"exact":true},
               "tokens":{"input":1,"output":2,"cacheRead":3,"cacheWrite":4},
               "agentTokens":100,"costUsd":1.25,"costExact":true}""",
        )
        assertEquals(
            SessionUsage("claude-opus-5-5", "Opus 5.5", 50000L, 200000L, 25, true, 1L, 2L, 3L, 4L, 100L, 1.25, true),
            u,
        )
        assertEquals(10L, u.tokens)
    }

    @Test fun pctWhole() = assertEquals(42, pct("""{"pct": 42}"""))

    @Test fun pctFractionCutTowardZero() {
        assertEquals(42, pct("""{"pct": 42.9}"""))
        assertEquals(-3, pct("""{"pct": -3.7}"""))
    }

    @Test fun pctPlainNumberText() {
        assertEquals(17, pct("""{"pct": "17"}"""))
        assertEquals(42, pct("""{"pct": "42.9"}"""))
    }

    @Test fun pctNullAndMissing() {
        assertNull(pct("""{"pct": null}"""))
        assertNull(pct("""{"used": 10}"""))
    }

    @Test fun pctNotClampedNorWorkedOut() {
        assertEquals(150, pct("""{"pct": 150}"""))
        assertNull(pct("""{"used": 50, "window": 100}"""))
    }

    @Test fun pctIsTheHostIntHelper() {
        val ctx = JSONObject("""{"pct": 4294967297}""")
        assertEquals(ctx.int("pct"), pct(ctx.toString()))
        assertEquals(1, pct(ctx.toString()))
    }

    @Test fun contextNotAnObjectCountsAsNone() {
        for (c in listOf("42", "\"x\"", "[1,2]", "true", "null")) {
            val u = usage("""{"context": $c}""")
            assertNull(u.contextUsed)
            assertNull(u.contextWindow)
            assertNull(u.contextPct)
            assertFalse(u.contextExact)
        }
        assertNull(usage("{}").contextUsed)
    }

    @Test fun contextExactWithoutKeyIsFalse() {
        val u = usage("""{"context": {"used": 5, "window": 10}}""")
        assertEquals(5L, u.contextUsed)
        assertEquals(10L, u.contextWindow)
        assertFalse(u.contextExact)
    }

    @Test fun missingTokens() {
        val u = usage("""{"agentTokens": 9}""")
        assertEquals(listOf(0L, 0L, 0L, 0L), listOf(u.input, u.output, u.cacheRead, u.cacheWrite))
        assertEquals(0L, u.tokens)
        assertEquals(9L, u.agentTokens)
    }

    @Test fun emptyTokens() {
        val u = usage("""{"tokens": {}}""")
        assertEquals(listOf(0L, 0L, 0L, 0L), listOf(u.input, u.output, u.cacheRead, u.cacheWrite))
    }

    @Test fun partlyFilledTokens() {
        val u = usage("""{"tokens": {"input": 7, "output": null, "cacheWrite": "3"}}""")
        assertEquals(listOf(7L, 0L, 0L, 3L), listOf(u.input, u.output, u.cacheRead, u.cacheWrite))
        assertEquals(10L, u.tokens)
    }

    @Test fun tokensNotAnObject() {
        assertEquals(0L, usage("""{"tokens": 55}""").tokens)
    }

    @Test fun agentTokensMissingOrNull() {
        assertEquals(0L, usage("{}").agentTokens)
        assertEquals(0L, usage("""{"agentTokens": null}""").agentTokens)
    }

    @Test fun costNullAndFraction() {
        assertNull(usage("""{"costUsd": null}""").costUsd)
        assertNull(usage("{}").costUsd)
        assertEquals(0.125, usage("""{"costUsd": 0.125}""").costUsd!!, 0.0)
        assertEquals(2.5, usage("""{"costUsd": "2.5"}""").costUsd!!, 0.0)
    }

    @Test fun costExactAndModelReadings() {
        assertTrue(usage("""{"costExact": "TRUE"}""").costExact)
        assertFalse(usage("""{"costExact": 1}""").costExact)
        assertEquals("5", usage("""{"model": 5}""").model)
    }

    @Test fun tokensAddsFourCountsWithoutAgentTokens() {
        val u = usage("""{"tokens":{"input":1000,"output":200,"cacheRead":30,"cacheWrite":4},"agentTokens":99999}""")
        assertEquals(1234L, u.tokens)
    }

    @Test fun unknownKeysIgnored() {
        val plain = usage("""{"model":"m","tokens":{"input":1}}""")
        val noisy = usage(
            """{"model":"m","tokens":{"input":1,"extra":5},"fiveHour":{"pct":100},"sevenDay":{"pct":3},
               "usageSource":"official","updatedAt":1800000000000,"whatever":[1]}""",
        )
        assertEquals(plain, noisy)
    }
}
