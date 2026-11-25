package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** The words of the chart strings, as res/values has them, so the sentence reads as the phone says it. */
private class ChartStrings : Strings {
    override fun text(key: Str): String = when (key) {
        Str.chart_kind_line -> "Line chart"
        Str.chart_kind_columns -> "Column chart"
        Str.chart_kind_bars -> "Bar chart"
        Str.chart_kind_sparks -> "Sparklines"
        Str.chart_kind_share -> "Share bar"
        Str.chart_said_titled -> "%1\$s: %2\$s."
        Str.chart_said_kind -> "%1\$s."
        Str.chart_said_along -> "%1\$s from %2\$s to %3\$s."
        Str.chart_said_values -> "%1\$s: %2\$s."
        Str.chart_said_range -> "%1\$s: from %2\$s to %3\$s, low %4\$s, high %5\$s."
        Str.chart_rest -> "rest"
        else -> key.name
    }
    override fun quantityText(key: Plural, quantity: Int): String = if (key == Plural.chart_left_out) "%d more left out" else key.name
    override val locale: Locale get() = Locale.US
    override fun timePattern(withDay: Boolean): String = "HH:mm"
}

/** A chart on a tool event (data/Charts.kt): what's read, what's refused, and the words a screen reader hears. */
class ChartsTest {
    private val words = ChartStrings()
    private val bars = """{"shape":"bars","heading":"Fruit in the bowl","measure":null,"across":"fruit","captions":["pear","apple","plum"],"timestamps":null,
        "series":[{"handle":"count","readings":[5,3,2]}],"stacked":false,"ratioScale":false,"highlights":[],"remainder":null,"leftOut":1}"""

    private fun read(json: String) = WChart.read(JSONObject(json))

    @Test fun aChartReadsWhole() {
        val c = read(bars)!!
        assertEquals(ChartForm.Bars, c.form)
        assertEquals("Fruit in the bowl", c.title)
        assertNull(c.unit)
        assertEquals("fruit", c.x)
        assertEquals(listOf("pear", "apple", "plum"), c.labels)
        assertEquals(listOf(WChart.Series("count", listOf(5.0, 3.0, 2.0))), c.series)
        assertEquals(1, c.leftOut)
        assertNull(c.times)
    }

    @Test fun timesMarksAndGapsRead() {
        val c = read("""{"shape":"line","across":"day","captions":["a","b","c"],"timestamps":[1,2,3],"series":[{"handle":"ms","readings":[1,null,3]}],
            "highlights":[{"moment":1,"caption":"cache off"},{"moment":9,"caption":"past the end"},{"moment":0}],"ratioScale":true,"measure":"ms"}""")!!
        assertEquals(listOf(1L, 2L, 3L), c.times)
        assertEquals(listOf(1.0, null, 3.0), c.series.single().values)
        assertEquals(listOf(WChart.Mark(1, "cache off"), WChart.Mark(0, null)), c.marks)
        assertTrue(c.log)
        assertEquals("ms", c.unit)
    }

    @Test fun whatIsNotAChartReadsAsNone() {
        assertNull(WChart.read(null))
        assertNull(read("{}"))
        assertNull(read(bars.replace("\"bars\"", "\"pie\"")))
        assertNull(read("""{"shape":"bars","captions":[],"series":[{"handle":"n","readings":[]}]}"""))
        assertNull(read("""{"shape":"bars","captions":["a","b"],"series":[{"handle":"n","readings":[1]}]}"""))
        assertNull(read("""{"shape":"bars","captions":["a"],"series":[]}"""))
        assertNull(read("""{"shape":"bars","captions":["a"],"series":[{"handle":"n","readings":[null]}]}"""))
        assertNull(read("""{"shape":"line","captions":["a","b"],"timestamps":[1],"series":[{"handle":"n","readings":[1,2]}]}"""))
        assertNull(read("""{"shape":"bars","captions":[1,2],"series":[{"handle":"n","readings":[1,2]}]}"""))
        assertNull(read("""{"shape":"bars","captions":["a"],"series":"no"}"""))
    }

    @Test fun numbersAreWrittenAsAPersonWould() {
        assertEquals("5", ChartWords.number(5.0, null))
        assertEquals("1.5", ChartWords.number(1.5, null))
        assertEquals("0.333", ChartWords.number(1.0 / 3, null))
        assertEquals("412 ms", ChartWords.number(412.0, "ms"))
        assertEquals("45%", ChartWords.number(45.0, "%"))
        assertEquals("$4.5", ChartWords.number(4.5, "$"))
        assertEquals("-$2", ChartWords.number(-2.0, "$"))
    }

    @Test fun barsAreSaidOneByOneWithTheirNames() {
        assertEquals("Bar chart: Fruit in the bowl. count: pear 5, apple 3, plum 2. 1 more left out.", ChartWords.said(read(bars)!!, words))
    }

    @Test fun aShortLineIsSaidValueByValueAndALongOneByItsRange() {
        val short = read("""{"shape":"line","across":"day","captions":["Mon","Tue","Wed"],"series":[{"handle":"p95","readings":[412,1200,390]}],"measure":"ms"}""")!!
        assertEquals("Line chart. day from Mon to Wed. p95: 412 ms, 1200 ms, 390 ms.", ChartWords.said(short, words))
        val labels = (1..20).joinToString(",") { "\"d$it\"" }
        val values = (1..20).joinToString(",") { "${it * 2}" }
        val long = read("""{"shape":"columns","heading":"Runs","across":"day","captions":[$labels],"series":[{"handle":"runs","readings":[$values]}]}""")!!
        assertEquals("Column chart: Runs. day from d1 to d20. runs: from 2 to 40, low 2, high 40.", ChartWords.said(long, words))
    }

    @Test fun aShareSaysItsPartsAndTheRest() {
        val share = read("""{"shape":"share","heading":"Fruit","across":"fruit","captions":["pear","apple"],"series":[{"handle":"count","readings":[5,3]}],"remainder":3,"leftOut":2}""")!!
        assertEquals("Share bar: Fruit. count: pear 5, apple 3, rest 3. 2 more left out.", ChartWords.said(share, words))
        assertEquals(listOf("pear" to 5.0, "apple" to 3.0, "rest" to 3.0), ChartWords.parts(share, words))
    }

    @Test fun theNumbersAsATable() {
        val two = read("""{"shape":"columns","across":"week","captions":["W44","W45"],"series":[{"handle":"north","readings":[12,15]},{"handle":"south | east","readings":[7,null]}]}""")!!
        assertEquals("| week | north | south \\| east |\n|---|---|---|\n| W44 | 12 | 7 |\n| W45 | 15 |  |\n", ChartWords.table(two, words))
        val share = read("""{"shape":"share","across":"fruit","captions":["pear"],"series":[{"handle":"count","readings":[5]}],"remainder":1}""")!!
        assertEquals("| fruit | count |\n|---|---|\n| pear | 5 |\n| rest | 1 |\n", ChartWords.table(share, words))
    }

    @Test fun aSparkSeriesWithNothingIsLeftOutOfTheSentence() {
        val c = read("""{"shape":"sparks","across":"t","captions":["a","b"],"series":[{"handle":"x","readings":[1,2]},{"handle":"y","readings":[null,null]}]}""")!!
        val said = ChartWords.said(c, words)
        assertTrue(said, said.contains("x: 1, 2."))
        assertFalse(said, said.contains("y:"))
    }
}
