package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

/*
 * A chart Claude Code drew in the terminal, as the server read it (docs/PROTOCOL.md, "Charts"): Claude Code 2.1.330's own
 * chart tool, `mcp__easel__chart`. The server finds the numbers and sends them on the call's tool event; the chat draws them
 * under the tool row (ui/chat/ToolChart.kt). New in Hypernova.
 */

enum class ChartForm(val wire: String) {
    /** Lines over times. */
    Line("line"),
    /** Columns standing on zero, one per time; stacked when their values add. */
    Columns("columns"),
    /** Horizontal bars, one per name. */
    Bars("bars"),
    /** A small line for each series, on one scale. */
    Sparks("sparks"),
    /** The parts of a whole as one bar. */
    Share("share"),
}

/** A chart's numbers: [labels] along it, and each series' value at each label (null where it has none). */
@Immutable
data class WChart(
    val form: ChartForm,
    val title: String?,
    val unit: String?,
    /** The name of the column along the chart. */
    val x: String,
    val labels: List<String>,
    /** Each label's time in epoch milliseconds, when the chart runs over times. */
    val times: List<Long>?,
    val series: List<Series>,
    val stacked: Boolean = false,
    val log: Boolean = false,
    val marks: List<Mark> = emptyList(),
    /** A share's parts left out, summed: drawn as one more part. */
    val rest: Double? = null,
    /** How many series, bars or parts the server left out. */
    val leftOut: Int = 0,
) {
    @Immutable data class Series(val name: String, val values: List<Double?>)

    /** An event on a chart over time, at the label [at]. */
    @Immutable data class Mark(val at: Int, val label: String?)

    companion object {
        /** The most labels and series a chart may hold; anything bigger isn't one this app draws. */
        const val MOST_LABELS = 400
        const val MOST_SERIES = 40

        /**
         * The chart on a tool event, or null when there's none, its form is one this app doesn't know, or it doesn't hold
         * together (no labels, a series not one value per label): the chat then shows the plain tool row.
         */
        fun read(o: JSONObject?): WChart? {
            if (o == null) return null
            return try {
                readOrNull(o)
            } catch (_: Exception) {
                null
            }
        }

        private fun readOrNull(o: JSONObject): WChart? {
            val form = ChartForm.entries.firstOrNull { it.wire == o.opt("shape") } ?: return null
            val labels = texts(o.optJSONArray("captions")) ?: return null
            if (labels.isEmpty() || labels.size > MOST_LABELS) return null
            val seriesArr = o.optJSONArray("series") ?: return null
            val series = ArrayList<Series>(seriesArr.length())
            for (i in 0 until seriesArr.length()) {
                val s = seriesArr.optJSONObject(i) ?: return null
                val vals = s.optJSONArray("readings") ?: return null
                if (vals.length() != labels.size) return null
                val values = (0 until vals.length()).map { j -> number(vals.opt(j)) }
                series += Series(text(s.opt("handle")) ?: "", values)
            }
            if (series.isEmpty() || series.size > MOST_SERIES) return null
            if (series.all { s -> s.values.all { it == null } }) return null
            val times = o.optJSONArray("timestamps")?.let { arr ->
                if (arr.length() != labels.size) return null
                (0 until arr.length()).map { j -> number(arr.opt(j))?.toLong() ?: return null }
            }
            val marks = ArrayList<Mark>()
            o.optJSONArray("highlights")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val at = number(m.opt("moment"))?.toInt() ?: continue
                    if (at in labels.indices) marks += Mark(at, text(m.opt("caption")))
                }
            }
            return WChart(
                form = form,
                title = text(o.opt("heading"))?.takeIf { it.isNotBlank() },
                unit = text(o.opt("measure"))?.takeIf { it.isNotBlank() },
                x = text(o.opt("across")) ?: "",
                labels = labels,
                times = times,
                series = series,
                stacked = o.opt("stacked") == true,
                log = o.opt("ratioScale") == true,
                marks = marks,
                rest = number(o.opt("remainder"))?.takeIf { it > 0 },
                leftOut = number(o.opt("leftOut"))?.toInt()?.coerceAtLeast(0) ?: 0,
            )
        }

        private fun text(v: Any?): String? = v as? String

        private fun texts(arr: JSONArray?): List<String>? {
            if (arr == null) return null
            return (0 until arr.length()).map { arr.opt(it) as? String ?: return null }
        }

        private fun number(v: Any?): Double? = (v as? Number)?.toDouble()?.takeIf { it.isFinite() }
    }
}

/** What the chart says in words: to a screen reader, and as its numbers' table. */
object ChartWords {
    /** At most this many values are said one by one; longer series are said by their first, last, low and high. */
    const val SAID_ONE_BY_ONE = 12

    /** [v] as a person writes it: at most three decimals, none on whole numbers, with [unit] as it's written beside one. */
    fun number(v: Double, unit: String?, locale: Locale = Locale.ROOT): String {
        val rounded = round(v * 1000) / 1000
        val plain = if (rounded == rounded.toLong().toDouble() && abs(rounded) < 1e15) {
            rounded.toLong().toString()
        } else {
            String.format(locale, "%.3f", rounded).trimEnd('0').trimEnd('.', ',')
        }
        return when {
            unit == null -> plain
            unit == "$" -> if (plain.startsWith("-")) "-$" + plain.drop(1) else "$$plain"
            unit == "%" -> "$plain%"
            else -> "$plain $unit"
        }
    }

    fun kind(form: ChartForm, words: Strings): String = words.getString(
        when (form) {
            ChartForm.Line -> Str.chart_kind_line
            ChartForm.Columns -> Str.chart_kind_columns
            ChartForm.Bars -> Str.chart_kind_bars
            ChartForm.Sparks -> Str.chart_kind_sparks
            ChartForm.Share -> Str.chart_kind_share
        },
    )

    /** The share's part for what was left out, named. */
    fun parts(chart: WChart, words: Strings): List<Pair<String, Double>> {
        val s = chart.series.first()
        val kept = chart.labels.indices.map { chart.labels[it] to (s.values[it] ?: 0.0) }
        return if (chart.rest != null) kept + (words.getString(Str.chart_rest) to chart.rest) else kept
    }

    /**
     * The screen reader's sentence: the kind and the title, what runs along it, then each series' values (one by one when
     * there are few, else first to last with the low and the high), and what was left out.
     */
    fun said(chart: WChart, words: Strings): String {
        val out = StringBuilder()
        val kind = kind(chart.form, words)
        out.append(if (chart.title != null) words.getString(Str.chart_said_titled, kind, chart.title) else words.getString(Str.chart_said_kind, kind))
        val unit = chart.unit
        if (chart.form == ChartForm.Share) {
            val list = parts(chart, words).joinToString(", ") { (name, v) -> "$name ${number(v, unit, words.locale)}" }
            out.append(' ').append(words.getString(Str.chart_said_values, chart.series.first().name, list))
        } else {
            if (chart.form != ChartForm.Bars && chart.labels.size > 1) {
                out.append(' ').append(words.getString(Str.chart_said_along, chart.x, chart.labels.first(), chart.labels.last()))
            }
            for (s in chart.series) {
                val named = chart.labels.indices.mapNotNull { i -> s.values[i]?.let { chart.labels[i] to it } }
                if (named.isEmpty()) continue
                val line = if (chart.form == ChartForm.Bars || named.size <= SAID_ONE_BY_ONE) {
                    val withNames = chart.form == ChartForm.Bars
                    words.getString(
                        Str.chart_said_values, s.name,
                        named.joinToString(", ") { (label, v) -> if (withNames) "$label ${number(v, unit, words.locale)}" else number(v, unit, words.locale) },
                    )
                } else {
                    val vs = named.map { it.second }
                    words.getString(
                        Str.chart_said_range, s.name,
                        number(vs.first(), unit, words.locale), number(vs.last(), unit, words.locale),
                        number(vs.min(), unit, words.locale), number(vs.max(), unit, words.locale),
                    )
                }
                out.append(' ').append(line)
            }
        }
        if (chart.leftOut > 0) out.append(' ').append(words.getQuantityString(Plural.chart_left_out, chart.leftOut, chart.leftOut)).append('.')
        return out.toString()
    }

    /** The numbers as a Markdown table: a row per label (a part, for a share), a column per series. */
    fun table(chart: WChart, words: Strings): String {
        fun cell(s: String) = s.replace("|", "\\|")
        val unit = chart.unit
        val head: List<String>
        val rows: List<List<String>>
        if (chart.form == ChartForm.Share) {
            head = listOf(chart.x.ifBlank { " " }, chart.series.first().name)
            rows = parts(chart, words).map { (name, v) -> listOf(name, number(v, unit, words.locale)) }
        } else {
            head = listOf(chart.x.ifBlank { " " }) + chart.series.map { it.name }
            rows = chart.labels.indices.map { i -> listOf(chart.labels[i]) + chart.series.map { s -> s.values[i]?.let { number(it, unit, words.locale) } ?: "" } }
        }
        val sb = StringBuilder()
        sb.append("| ").append(head.joinToString(" | ") { cell(it) }).append(" |\n")
        sb.append("|").append(head.joinToString("|") { "---" }).append("|\n")
        for (r in rows) sb.append("| ").append(r.joinToString(" | ") { cell(it) }).append(" |\n")
        return sb.toString()
    }
}
