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
    private val bars = """{"form":"bars","title":"Fruit in the bowl","unit":null,"x":"fruit","labels":["pear","apple","plum"],"times":null,
        "series":[{"name":"count","values":[5,3,2]}],"stacked":false,"log":false,"marks":[],"rest":null,"leftOut":1}"""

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
        val c = read("""{"form":"line","x":"day","labels":["a","b","c"],"times":[1,2,3],"series":[{"name":"ms","values":[1,null,3]}],
            "marks":[{"at":1,"label":"cache off"},{"at":9,"label":"past the end"},{"at":0}],"log":true,"unit":"ms"}""")!!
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
        assertNull(read("""{"form":"bars","labels":[],"series":[{"name":"n","values":[]}]}"""))
        assertNull(read("""{"form":"bars","labels":["a","b"],"series":[{"name":"n","values":[1]}]}"""))
        assertNull(read("""{"form":"bars","labels":["a"],"series":[]}"""))
        assertNull(read("""{"form":"bars","labels":["a"],"series":[{"name":"n","values":[null]}]}"""))
        assertNull(read("""{"form":"line","labels":["a","b"],"times":[1],"series":[{"name":"n","values":[1,2]}]}"""))
        assertNull(read("""{"form":"bars","labels":[1,2],"series":[{"name":"n","values":[1,2]}]}"""))
        assertNull(read("""{"form":"bars","labels":["a"],"series":"no"}"""))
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
        val short = read("""{"form":"line","x":"day","labels":["Mon","Tue","Wed"],"series":[{"name":"p95","values":[412,1200,390]}],"unit":"ms"}""")!!
        assertEquals("Line chart. day from Mon to Wed. p95: 412 ms, 1200 ms, 390 ms.", ChartWords.said(short, words))
        val labels = (1..20).joinToString(",") { "\"d$it\"" }
        val values = (1..20).joinToString(",") { "${it * 2}" }
        val long = read("""{"form":"columns","title":"Runs","x":"day","labels":[$labels],"series":[{"name":"runs","values":[$values]}]}""")!!
        assertEquals("Column chart: Runs. day from d1 to d20. runs: from 2 to 40, low 2, high 40.", ChartWords.said(long, words))
    }

    @Test fun aShareSaysItsPartsAndTheRest() {
        val share = read("""{"form":"share","title":"Fruit","x":"fruit","labels":["pear","apple"],"series":[{"name":"count","values":[5,3]}],"rest":3,"leftOut":2}""")!!
        assertEquals("Share bar: Fruit. count: pear 5, apple 3, rest 3. 2 more left out.", ChartWords.said(share, words))
        assertEquals(listOf("pear" to 5.0, "apple" to 3.0, "rest" to 3.0), ChartWords.parts(share, words))
    }

    @Test fun theNumbersAsATable() {
        val two = read("""{"form":"columns","x":"week","labels":["W44","W45"],"series":[{"name":"north","values":[12,15]},{"name":"south | east","values":[7,null]}]}""")!!
        assertEquals("| week | north | south \\| east |\n|---|---|---|\n| W44 | 12 | 7 |\n| W45 | 15 |  |\n", ChartWords.table(two, words))
        val share = read("""{"form":"share","x":"fruit","labels":["pear"],"series":[{"name":"count","values":[5]}],"rest":1}""")!!
        assertEquals("| fruit | count |\n|---|---|\n| pear | 5 |\n| rest | 1 |\n", ChartWords.table(share, words))
    }

    @Test fun aSparkSeriesWithNothingIsLeftOutOfTheSentence() {
        val c = read("""{"form":"sparks","x":"t","labels":["a","b"],"series":[{"name":"x","values":[1,2]},{"name":"y","values":[null,null]}]}""")!!
        val said = ChartWords.said(c, words)
        assertTrue(said, said.contains("x: 1, 2."))
        assertFalse(said, said.contains("y:"))
    }
}
