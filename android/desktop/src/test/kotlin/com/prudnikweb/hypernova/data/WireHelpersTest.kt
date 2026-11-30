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

    // ── text ──
    @Test fun strMissingAndNull() {
        assertNull(all.text("absent"))
        assertNull(all.text("n"))
    }

    @Test fun strText() {
        assertEquals("hi", all.text("s"))
        assertEquals("", all.text("e"))
    }

    @Test fun strNumbersAndBooleans() {
        assertEquals("5", all.text("num"))
        assertEquals("1.5", all.text("frac"))
        assertEquals("true", all.text("t"))
        assertEquals("false", all.text("f"))
    }

    @Test fun strObjectAndList() {
        assertEquals(JSONObject("""{"a":1}""").similar(JSONObject(all.text("o")!!)), true)
        assertEquals("""{"a":1}""", all.text("o"))
        assertEquals("""[1,"x"]""", all.text("a"))
    }

    // ── bigNumber ──
    @Test fun longMissingNullAndNonNumbers() {
        assertNull(all.bigNumber("absent"))
        assertNull(all.bigNumber("n"))
        assertNull(all.bigNumber("t"))
        assertNull(all.bigNumber("f"))
        assertNull(all.bigNumber("word"))
        assertNull(all.bigNumber("e"))
        assertNull(all.bigNumber("o"))
        assertNull(all.bigNumber("a"))
        assertNull(all.bigNumber("sp"))
    }

    @Test fun longNumbers() {
        assertEquals(5L, all.bigNumber("num"))
        assertEquals(1L, all.bigNumber("frac"))
        assertEquals(1L, all.bigNumber("pos"))
        assertEquals(-1L, all.bigNumber("neg"))
    }

    @Test fun longNumericText() {
        assertEquals(12L, all.bigNumber("ns"))
        assertEquals(-4L, all.bigNumber("nneg"))
        assertEquals(1500L, all.bigNumber("nexp"))
        assertEquals(-2L, all.bigNumber("nfrac"))
    }

    @Test fun longClamps() {
        assertEquals(Long.MAX_VALUE, all.bigNumber("huge"))
        assertEquals(Long.MIN_VALUE, all.bigNumber("nhuge"))
        assertEquals(Long.MAX_VALUE, all.bigNumber("hugeText"))
        assertEquals(Long.MAX_VALUE, all.bigNumber("bigInt"))
        assertEquals(Long.MAX_VALUE, j("""{"x":"1e999"}""").bigNumber("x"))
    }

    @Test fun longExactLong() {
        assertEquals(1800000000000L, j("""{"x":1800000000000}""").bigNumber("x"))
        assertEquals(Long.MAX_VALUE - 1, j("""{"x":${Long.MAX_VALUE - 1}}""").bigNumber("x"))
    }

    @Test fun longRejectsOddText() {
        for (s in listOf("NaN", "Infinity", "0x10", "1d", "1f", "12 ", "1,000", "--1", "e5")) {
            assertNull(JSONObject().put("x", s).bigNumber("x"), s)
        }
    }

    // ── wholeNumber ──
    @Test fun intNarrows() {
        assertNull(all.wholeNumber("absent"))
        assertNull(all.wholeNumber("n"))
        assertNull(all.wholeNumber("word"))
        assertEquals(5, all.wholeNumber("num"))
        assertEquals(-1, all.wholeNumber("neg"))
        assertEquals(12, all.wholeNumber("ns"))
        assertEquals(4294967296L.toInt(), j("""{"x":4294967296}""").wholeNumber("x"))
        assertEquals(4294967297L.toInt(), j("""{"x":"4294967297"}""").wholeNumber("x"))
        assertEquals(Long.MAX_VALUE.toInt(), all.wholeNumber("huge"))
    }

    // ── real ──
    @Test fun dblValues() {
        assertNull(all.real("absent"))
        assertNull(all.real("n"))
        assertNull(all.real("t"))
        assertNull(all.real("word"))
        assertNull(all.real("e"))
        assertNull(all.real("o"))
        assertNull(all.real("a"))
        assertNull(all.real("sp"))
        assertEquals(5.0, all.real("num"))
        assertEquals(1.5, all.real("frac"))
        assertEquals(-1.9, all.real("neg"))
        assertEquals(12.0, all.real("ns"))
        assertEquals(-2.7, all.real("nfrac"))
        assertEquals(1500.0, all.real("nexp"))
        assertEquals(1e30, all.real("huge"))
    }

    @Test fun dblNeverNaN() {
        assertNull(JSONObject().put("x", "NaN").real("x"))
        val inf = j("""{"x":"1e999"}""").real("x")!!
        assertFalse(inf.isNaN())
        assertEquals(Double.MAX_VALUE, inf)
    }

    // ── flag ──
    @Test fun boolValues() {
        assertTrue(all.flag("t"))
        assertTrue(all.flag("T"))
        assertTrue(JSONObject().put("x", "true").flag("x"))
        assertFalse(all.flag("f"))
        assertFalse(all.flag("absent"))
        assertFalse(all.flag("n"))
        assertFalse(all.flag("one"))
        assertFalse(all.flag("yes"))
        assertFalse(all.flag("o"))
        assertFalse(all.flag("a"))
        assertFalse(all.flag("e"))
    }

    // ── child / list ──
    @Test fun objAndArr() {
        assertEquals(1, all.child("o")!!.getInt("a"))
        assertNull(all.child("a"))
        assertNull(all.child("s"))
        assertNull(all.child("n"))
        assertNull(all.child("absent"))
        assertEquals(2, all.list("a")!!.length())
        assertNull(all.list("o"))
        assertNull(all.list("s"))
        assertNull(all.list("n"))
        assertNull(all.list("absent"))
    }

    // ── eachChild ──
    @Test fun mapObjectsNullList() {
        val a: JSONArray? = null
        assertEquals(emptyList(), a.eachChild { it.text("x") })
    }

    @Test fun mapObjectsSkipsDropsAndContinues() {
        val a = JSONArray("""[{"x":"a"}, 3, "s", null, [1], {"x":null}, {"x":"boom"}, {"x":"b"}]""")
        val r = a.eachChild { o ->
            if (o.text("x") == "boom") throw IllegalStateException("bad entry")
            o.text("x")
        }
        assertEquals(listOf("a", "b"), r)
    }

    @Test fun mapObjectsLabelReturn() {
        val a = JSONArray("""[{"x":1},{"x":2},{"x":3}]""")
        val r = a.eachChild { o ->
            val x = o.wholeNumber("x") ?: return@eachChild null
            if (x == 2) return@eachChild null
            x * 10
        }
        assertEquals(listOf(10, 30), r)
    }

    @Test fun mapObjectsWithReader() {
        val a = JSONArray("""[{"ref":"s1"},{"heading":"no id"},{"ref":"s2"}]""")
        assertEquals(listOf("s1", "s2"), a.eachChild(Decode::chat).map { it.ref })
    }

    // ── texts ──
    @Test fun stringsValues() {
        val n: JSONArray? = null
        assertEquals(emptyList(), n.texts())
        assertEquals(
            listOf("a", "", "3", "1.5", "true", """{"k":1}""", "[2]"),
            JSONArray("""["a", null, "", 3, 1.5, true, {"k":1}, [2], null]""").texts(),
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
        assertEquals("5", boxed.text("i"))
        assertEquals(5L, boxed.bigNumber("i"))
        assertEquals(5, boxed.wholeNumber("i"))
        assertEquals(5.0, boxed.real("i"))
        assertEquals("-7", boxed.text("ineg"))
        assertEquals(-7L, boxed.bigNumber("ineg"))
        assertEquals(-7, boxed.wholeNumber("ineg"))
        assertEquals(-7.0, boxed.real("ineg"))
    }

    @Test fun androidLongValues() {
        assertTrue(boxed.opt("l") is Long)
        assertEquals("9007199254740993", boxed.text("l"))
        assertEquals(9_007_199_254_740_993L, boxed.bigNumber("l"))
        assertEquals(9_007_199_254_740_993L.toInt(), boxed.wholeNumber("l"))
        assertEquals(9_007_199_254_740_993L.toDouble(), boxed.real("l"))
        assertEquals(Long.MAX_VALUE.toString(), boxed.text("lbig"))
        assertEquals(Long.MAX_VALUE, boxed.bigNumber("lbig"))
        assertEquals(Long.MAX_VALUE.toInt(), boxed.wholeNumber("lbig"))
    }

    @Test fun androidDoubleValues() {
        assertTrue(boxed.opt("d") is Double)
        assertEquals("1.5", boxed.text("d"))
        assertEquals(1L, boxed.bigNumber("d"))
        assertEquals(1, boxed.wholeNumber("d"))
        assertEquals(1.5, boxed.real("d"))
        assertEquals("-1.9", boxed.text("dneg"))
        assertEquals(-1L, boxed.bigNumber("dneg"))
        assertEquals(-1, boxed.wholeNumber("dneg"))
        assertEquals(-1.9, boxed.real("dneg"))
        assertEquals("5.0", boxed.text("dwhole"))
        assertEquals(5L, boxed.bigNumber("dwhole"))
        assertEquals(5, boxed.wholeNumber("dwhole"))
        assertEquals(Long.MAX_VALUE, boxed.bigNumber("dhuge"))
        assertEquals(Long.MAX_VALUE.toInt(), boxed.wholeNumber("dhuge"))
        assertEquals(1e30, boxed.real("dhuge"))
    }

    @Test fun androidNumbersInStrings() {
        assertEquals(listOf("5", "9007199254740993", "1.5"), JSONArray().put(5).put(9_007_199_254_740_993L).put(1.5).texts())
    }

    @Test fun androidNumbersInFlattenedInput() {
        val input = JSONObject().put("i", 3).put("l", 4_000_000_000L).put("d", 2.5)
            .put("list", JSONArray().put(1).put(2L).put(0.5))
        val e = Decode.post(JSONObject().put("ref", "e").put("stamp", 1).put("category", "call").put("toolArgs", input)) as PostRecord.Call
        val expected = mapOf("i" to "3", "l" to "4000000000", "d" to "2.5", "list" to "1, 2, 0.5")
        assertEquals(expected, e.toolArgs)
        assertEquals(1L, e.stamp)
        assertEquals(expected, Decode.permit(JSONObject().put("ref", "a").put("toolArgs", input)).toolArgs)
    }

    @Test fun androidNumbersInReaders() {
        val s = Decode.chat(
            JSONObject().put("ref", "s").put("madeTime", 10).put("recentTime", 20L)
                .put("contextUsedPercent", 42).put("dollars", 0.25).put("waitingCount", 2L)
        )
        assertEquals(10L, s.madeTime)
        assertEquals(20L, s.recentTime)
        assertEquals(42.0, s.contextUsedPercent)
        assertEquals(0.25, s.dollars)
        assertEquals(2, s.waitingCount)
        val b = Decode.power(JSONObject().put("charge", 84.5).put("runtimeLeft", 30L))!!
        assertEquals(85, b.charge)
        assertEquals(30, b.runtimeLeft)
        assertEquals(84, Decode.power(JSONObject().put("charge", 84))!!.charge)
    }

    // ── flattened input ──
    private fun toolInput(input: String): Map<String, String> =
        (Decode.post(j("""{"ref":"e","stamp":1,"category":"call","toolArgs":$input}""")) as PostRecord.Call).toolArgs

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
        val a = Decode.permit(j("""{"ref":"a","toolArgs":{"command":"ls","n":2,"x":{"y":1}}}"""))
        assertEquals(mapOf("command" to "ls", "n" to "2"), a.toolArgs)
    }

    // ── asJson (what the app sends: a provider's `Provider`/`Provider.models` names, see NOTES.md "Change 5") ──
    @Test fun providerModelsToJson() {
        assertTrue(BackendLlms().asJson().similar(JSONObject()))
        assertEquals(0, BackendLlms(" ", "", null, "\t").asJson().length())
        val o = BackendLlms(main = "  big  ", opus = "o", sonnet = " ", haiku = null).asJson()
        assertTrue(o.similar(j("""{"main":"big","opus":"o"}""")), o.toString())
    }

    @Test fun providerInputToJson() {
        val o = BackendForm(" My provider ", " self_hosted ", "  https://x.test/v1 ", " ", BackendLlms()).asJson()
        assertTrue(o.similar(j("""{"handle":"My provider","category":" self_hosted ","endpoint":"https://x.test/v1","llms":{}}""")), o.toString())
        val p = BackendForm("n", "anthropic", null, " key ", BackendLlms(haiku = " h ")).asJson()
        assertTrue(p.similar(j("""{"handle":"n","category":"anthropic","secretKey":"key","llms":{"haiku":"h"}}""")), p.toString())
        assertFalse(p.has("endpoint"))
        // None of the old names is written any more.
        val all = BackendForm("n", "k", "u", "key", BackendLlms("d", "o", "s", "h")).asJson()
        for (old in listOf("name", "kind", "baseUrl", "apiKey", "models")) assertFalse(all.has(old), old)
        assertFalse(all.getJSONObject("llms").has("default"))
    }
}
