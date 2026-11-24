package com.prudnikweb.hypernova.data

import org.json.JSONArray
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WireHelpersTest {
    private fun j(s: String) = JSONObject(s)

    private val all = j(
        """{"n":null,"s":"hi","e":"","num":5,"frac":1.5,"neg":-1.9,"pos":1.9,"t":true,"f":false,
           "o":{"a":1},"a":[1,"x"],"ns":"12","nneg":"-4","nexp":"1.5e3","nfrac":"-2.7","sp":" 12","word":"abc",
           "T":"TRUE","yes":"yes","one":1,"huge":1e30,"nhuge":-1e30,"hugeText":"99999999999999999999","bigInt":12345678901234567890123}"""
    )

    // ── str ──
    @Test fun strMissingAndNull() {
        assertNull(all.str("absent"))
        assertNull(all.str("n"))
    }

    @Test fun strText() {
        assertEquals("hi", all.str("s"))
        assertEquals("", all.str("e"))
    }

    @Test fun strNumbersAndBooleans() {
        assertEquals("5", all.str("num"))
        assertEquals("1.5", all.str("frac"))
        assertEquals("true", all.str("t"))
        assertEquals("false", all.str("f"))
    }

    @Test fun strObjectAndList() {
        assertEquals(JSONObject("""{"a":1}""").similar(JSONObject(all.str("o")!!)), true)
        assertEquals("""{"a":1}""", all.str("o"))
        assertEquals("""[1,"x"]""", all.str("a"))
    }

    // ── long ──
    @Test fun longMissingNullAndNonNumbers() {
        assertNull(all.long("absent"))
        assertNull(all.long("n"))
        assertNull(all.long("t"))
        assertNull(all.long("f"))
        assertNull(all.long("word"))
        assertNull(all.long("e"))
        assertNull(all.long("o"))
        assertNull(all.long("a"))
        assertNull(all.long("sp"))
    }

    @Test fun longNumbers() {
        assertEquals(5L, all.long("num"))
        assertEquals(1L, all.long("frac"))
        assertEquals(1L, all.long("pos"))
        assertEquals(-1L, all.long("neg"))
    }

    @Test fun longNumericText() {
        assertEquals(12L, all.long("ns"))
        assertEquals(-4L, all.long("nneg"))
        assertEquals(1500L, all.long("nexp"))
        assertEquals(-2L, all.long("nfrac"))
    }

    @Test fun longClamps() {
        assertEquals(Long.MAX_VALUE, all.long("huge"))
        assertEquals(Long.MIN_VALUE, all.long("nhuge"))
        assertEquals(Long.MAX_VALUE, all.long("hugeText"))
        assertEquals(Long.MAX_VALUE, all.long("bigInt"))
        assertEquals(Long.MAX_VALUE, j("""{"x":"1e999"}""").long("x"))
    }

    @Test fun longExactLong() {
        assertEquals(1800000000000L, j("""{"x":1800000000000}""").long("x"))
        assertEquals(Long.MAX_VALUE - 1, j("""{"x":${Long.MAX_VALUE - 1}}""").long("x"))
    }

    @Test fun longRejectsOddText() {
        for (s in listOf("NaN", "Infinity", "0x10", "1d", "1f", "12 ", "1,000", "--1", "e5")) {
            assertNull(JSONObject().put("x", s).long("x"), s)
        }
    }

    // ── int ──
    @Test fun intNarrows() {
        assertNull(all.int("absent"))
        assertNull(all.int("n"))
        assertNull(all.int("word"))
        assertEquals(5, all.int("num"))
        assertEquals(-1, all.int("neg"))
        assertEquals(12, all.int("ns"))
        assertEquals(4294967296L.toInt(), j("""{"x":4294967296}""").int("x"))
        assertEquals(4294967297L.toInt(), j("""{"x":"4294967297"}""").int("x"))
        assertEquals(Long.MAX_VALUE.toInt(), all.int("huge"))
    }

    // ── dbl ──
    @Test fun dblValues() {
        assertNull(all.dbl("absent"))
        assertNull(all.dbl("n"))
        assertNull(all.dbl("t"))
        assertNull(all.dbl("word"))
        assertNull(all.dbl("e"))
        assertNull(all.dbl("o"))
        assertNull(all.dbl("a"))
        assertNull(all.dbl("sp"))
        assertEquals(5.0, all.dbl("num"))
        assertEquals(1.5, all.dbl("frac"))
        assertEquals(-1.9, all.dbl("neg"))
        assertEquals(12.0, all.dbl("ns"))
        assertEquals(-2.7, all.dbl("nfrac"))
        assertEquals(1500.0, all.dbl("nexp"))
        assertEquals(1e30, all.dbl("huge"))
    }

    @Test fun dblNeverNaN() {
        assertNull(JSONObject().put("x", "NaN").dbl("x"))
        val inf = j("""{"x":"1e999"}""").dbl("x")!!
        assertFalse(inf.isNaN())
        assertEquals(Double.MAX_VALUE, inf)
    }

    // ── bool ──
    @Test fun boolValues() {
        assertTrue(all.bool("t"))
        assertTrue(all.bool("T"))
        assertTrue(JSONObject().put("x", "true").bool("x"))
        assertFalse(all.bool("f"))
        assertFalse(all.bool("absent"))
        assertFalse(all.bool("n"))
        assertFalse(all.bool("one"))
        assertFalse(all.bool("yes"))
        assertFalse(all.bool("o"))
        assertFalse(all.bool("a"))
        assertFalse(all.bool("e"))
    }

    // ── obj / arr ──
    @Test fun objAndArr() {
        assertEquals(1, all.obj("o")!!.getInt("a"))
        assertNull(all.obj("a"))
        assertNull(all.obj("s"))
        assertNull(all.obj("n"))
        assertNull(all.obj("absent"))
        assertEquals(2, all.arr("a")!!.length())
        assertNull(all.arr("o"))
        assertNull(all.arr("s"))
        assertNull(all.arr("n"))
        assertNull(all.arr("absent"))
    }

    // ── mapObjects ──
    @Test fun mapObjectsNullList() {
        val a: JSONArray? = null
        assertEquals(emptyList(), a.mapObjects { it.str("x") })
    }

    @Test fun mapObjectsSkipsDropsAndContinues() {
        val a = JSONArray("""[{"x":"a"}, 3, "s", null, [1], {"x":null}, {"x":"boom"}, {"x":"b"}]""")
        val r = a.mapObjects { o ->
            if (o.str("x") == "boom") throw IllegalStateException("bad entry")
            o.str("x")
        }
        assertEquals(listOf("a", "b"), r)
    }

    @Test fun mapObjectsLabelReturn() {
        val a = JSONArray("""[{"x":1},{"x":2},{"x":3}]""")
        val r = a.mapObjects { o ->
            val x = o.int("x") ?: return@mapObjects null
            if (x == 2) return@mapObjects null
            x * 10
        }
        assertEquals(listOf(10, 30), r)
    }

    @Test fun mapObjectsWithReader() {
        val a = JSONArray("""[{"ref":"s1"},{"heading":"no id"},{"ref":"s2"}]""")
        assertEquals(listOf("s1", "s2"), a.mapObjects(Wire::session).map { it.id })
    }

    // ── strings ──
    @Test fun stringsValues() {
        val n: JSONArray? = null
        assertEquals(emptyList(), n.strings())
        assertEquals(
            listOf("a", "", "3", "1.5", "true", """{"k":1}""", "[2]"),
            JSONArray("""["a", null, "", 3, 1.5, true, {"k":1}, [2], null]""").strings(),
        )
    }

    // ── numbers as Android's org.json holds them: Integer, Long, Double ──
    private val boxed = JSONObject()
        .put("i", 5)
        .put("ineg", -7)
        .put("l", 9_007_199_254_740_993L)
        .put("lbig", Long.MAX_VALUE)
        .put("d", 1.5)
        .put("dneg", -1.9)
        .put("dwhole", 5.0)
        .put("dhuge", 1e30)

    @Test fun androidIntegerValues() {
        assertTrue(boxed.opt("i") is Int)
        assertEquals("5", boxed.str("i"))
        assertEquals(5L, boxed.long("i"))
        assertEquals(5, boxed.int("i"))
        assertEquals(5.0, boxed.dbl("i"))
        assertEquals("-7", boxed.str("ineg"))
        assertEquals(-7L, boxed.long("ineg"))
        assertEquals(-7, boxed.int("ineg"))
        assertEquals(-7.0, boxed.dbl("ineg"))
    }

    @Test fun androidLongValues() {
        assertTrue(boxed.opt("l") is Long)
        assertEquals("9007199254740993", boxed.str("l"))
        assertEquals(9_007_199_254_740_993L, boxed.long("l"))
        assertEquals(9_007_199_254_740_993L.toInt(), boxed.int("l"))
        assertEquals(9_007_199_254_740_993L.toDouble(), boxed.dbl("l"))
        assertEquals(Long.MAX_VALUE.toString(), boxed.str("lbig"))
        assertEquals(Long.MAX_VALUE, boxed.long("lbig"))
        assertEquals(Long.MAX_VALUE.toInt(), boxed.int("lbig"))
    }

    @Test fun androidDoubleValues() {
        assertTrue(boxed.opt("d") is Double)
        assertEquals("1.5", boxed.str("d"))
        assertEquals(1L, boxed.long("d"))
        assertEquals(1, boxed.int("d"))
        assertEquals(1.5, boxed.dbl("d"))
        assertEquals("-1.9", boxed.str("dneg"))
        assertEquals(-1L, boxed.long("dneg"))
        assertEquals(-1, boxed.int("dneg"))
        assertEquals(-1.9, boxed.dbl("dneg"))
        assertEquals("5.0", boxed.str("dwhole"))
        assertEquals(5L, boxed.long("dwhole"))
        assertEquals(5, boxed.int("dwhole"))
        assertEquals(Long.MAX_VALUE, boxed.long("dhuge"))
        assertEquals(Long.MAX_VALUE.toInt(), boxed.int("dhuge"))
        assertEquals(1e30, boxed.dbl("dhuge"))
    }

    @Test fun androidNumbersInStrings() {
        assertEquals(listOf("5", "9007199254740993", "1.5"), JSONArray().put(5).put(9_007_199_254_740_993L).put(1.5).strings())
    }

    @Test fun androidNumbersInFlattenedInput() {
        val input = JSONObject().put("i", 3).put("l", 4_000_000_000L).put("d", 2.5)
            .put("list", JSONArray().put(1).put(2L).put(0.5))
        val e = Wire.event(JSONObject().put("ref", "e").put("stamp", 1).put("category", "call").put("toolArgs", input)) as WEvent.Tool
        val expected = mapOf("i" to "3", "l" to "4000000000", "d" to "2.5", "list" to "1, 2, 0.5")
        assertEquals(expected, e.input)
        assertEquals(1L, e.ts)
        assertEquals(expected, Wire.approval(JSONObject().put("ref", "a").put("toolArgs", input)).input)
    }

    @Test fun androidNumbersInReaders() {
        val s = Wire.session(
            JSONObject().put("ref", "s").put("madeTime", 10).put("recentTime", 20L)
                .put("contextUsedPercent", 42).put("dollars", 0.25).put("waitingCount", 2L)
        )
        assertEquals(10L, s.createdAt)
        assertEquals(20L, s.lastActivityAt)
        assertEquals(42.0, s.contextPct)
        assertEquals(0.25, s.costUsd)
        assertEquals(2, s.queued)
        val b = Wire.battery(JSONObject().put("charge", 84.5).put("runtimeLeft", 30L))!!
        assertEquals(85, b.percent)
        assertEquals(30, b.minutesLeft)
        assertEquals(84, Wire.battery(JSONObject().put("charge", 84))!!.percent)
    }

    // ── flattened input ──
    private fun toolInput(input: String): Map<String, String> =
        (Wire.event(j("""{"ref":"e","stamp":1,"category":"call","toolArgs":$input}""")) as WEvent.Tool).input

    @Test fun flattenedValueTypes() {
        val m = toolInput(
            """{"s":"text","e":"","i":3,"d":2.5,"t":true,"f":false,"n":null,"o":{"a":1},
               "l":["a",1,null,{"b":2},true],"empty":[]}"""
        )
        assertEquals(
            mapOf(
                "s" to "text", "e" to "", "i" to "3", "d" to "2.5", "t" to "true", "f" to "false",
                "l" to """a, 1, null, {"b":2}, true""", "empty" to "",
            ),
            m,
        )
    }

    @Test fun flattenedListLimits() {
        val m = toolInput("""{"eight":[1,2,3,4,5,6,7,8],"nine":[1,2,3,4,5,6,7,8,9]}""")
        assertEquals(mapOf("eight" to "1, 2, 3, 4, 5, 6, 7, 8"), m)
    }

    @Test fun flattenedNotAnObject() {
        assertEquals(emptyMap(), toolInput("\"cmd\""))
        assertEquals(emptyMap(), toolInput("[1,2]"))
        assertEquals(emptyMap(), toolInput("null"))
        val a = Wire.approval(j("""{"ref":"a","toolArgs":{"command":"ls","n":2,"x":{"y":1}}}"""))
        assertEquals(mapOf("command" to "ls", "n" to "2"), a.input)
    }

    // ── toJson (what the app sends: a provider's `Provider`/`Provider.models` names, see NOTES.md "Change 5") ──
    @Test fun providerModelsToJson() {
        assertTrue(ProviderModels().toJson().similar(JSONObject()))
        assertEquals(0, ProviderModels(" ", "", null, "\t").toJson().length())
        val o = ProviderModels(default = "  big  ", opus = "o", sonnet = " ", haiku = null).toJson()
        assertTrue(o.similar(j("""{"main":"big","opus":"o"}""")), o.toString())
    }

    @Test fun providerInputToJson() {
        val o = ProviderInput(" My provider ", " self_hosted ", "  https://x.test/v1 ", " ", ProviderModels()).toJson()
        assertTrue(o.similar(j("""{"handle":"My provider","category":" self_hosted ","endpoint":"https://x.test/v1","llms":{}}""")), o.toString())
        val p = ProviderInput("n", "anthropic", null, " key ", ProviderModels(haiku = " h ")).toJson()
        assertTrue(p.similar(j("""{"handle":"n","category":"anthropic","secretKey":"key","llms":{"haiku":"h"}}""")), p.toString())
        assertFalse(p.has("endpoint"))
        // None of the old names is written any more.
        val all = ProviderInput("n", "k", "u", "key", ProviderModels("d", "o", "s", "h")).toJson()
        for (old in listOf("name", "kind", "baseUrl", "apiKey", "models")) assertFalse(all.has(old), old)
        assertFalse(all.getJSONObject("llms").has("default"))
    }
}
