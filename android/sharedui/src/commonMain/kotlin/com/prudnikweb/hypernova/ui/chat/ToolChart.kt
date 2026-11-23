package com.prudnikweb.hypernova.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.ChartForm
import com.prudnikweb.hypernova.data.ChartWords
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.WChart
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.Heading
import com.prudnikweb.hypernova.ui.components.PopupSheet
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.ui.theme.HN
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/*
 * Claude Code's own charts, drawn under the call's tool row (docs/DECISIONS.md, "Claude Code's charts, drawn in the chat").
 * The numbers are the server's (data/Charts.kt); this draws each of the five forms in Compose, in the Console look: a square
 * box, monospaced figures, the kit's state colours for the series, quiet axes (a faint rule at the top and the bottom, the
 * low and the high written at the side, the first and last labels under it). Labels wrap; none is cut. A screen reader hears
 * the chart as one sentence, and a tap shows its numbers as a table in a sheet. New in Hypernova.
 */

/** How tall a plot of lines or columns is. */
private val PLOT = 120.dp

/** The series' colours, in order: the kit's state colours. A fifth series and on are dashed. */
private fun seriesColour(i: Int): Color = when (i % 4) {
    0 -> HN.accent
    1 -> HN.amber
    2 -> HN.chartLight
    else -> HN.inkMuted
}

private fun dashed(i: Int): Boolean = i >= 4

/** A tool call's chart: its plot, its legend and what was left out; a tap shows its numbers. */
@Composable
fun ToolChart(chart: WChart, modifier: Modifier = Modifier) {
    val words = wordsNow()
    val said = remember(chart, words) { ChartWords.said(chart, words) }
    var open by rememberSaveable { mutableStateOf(false) }
    val look = chatLook()
    val figures = look.code.copy(color = look.muted)
    Card(
        modifier = modifier.padding(top = 4.dp).testTag("toolChart").semantics { contentDescription = said },
        onClick = { open = true },
        onClickLabel = stringResource(Str.chart_open_numbers),
    ) {
        Column(Modifier.fillMaxWidth().clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (chart.form) {
                ChartForm.Line, ChartForm.Columns -> OverTime(chart, figures)
                ChartForm.Bars -> Bars(chart, figures)
                ChartForm.Sparks -> Sparks(chart, figures)
                ChartForm.Share -> Share(chart, figures)
            }
            if (chart.series.size > 1 && chart.form != ChartForm.Sparks && chart.form != ChartForm.Share) Legend(chart, figures)
            if (chart.leftOut > 0) BasicText(pluralStringResource(Plural.chart_left_out, chart.leftOut, chart.leftOut), style = figures)
        }
    }
    if (open) {
        val title = chart.title ?: stringResource(Str.chart_numbers)
        PopupSheet(title, onDismiss = { open = false }) {
            Heading(title)
            Markdown(ChartWords.table(chart, words), color = HN.ink)
        }
    }
}

private fun fmt(chart: WChart, v: Double): String = ChartWords.number(v, chart.unit)

// ─── Lines and columns over times ──────────────────────────────────────────────────────────────

@Composable
private fun OverTime(chart: WChart, figures: TextStyle) {
    val values = chart.series.flatMap { s -> s.values.filterNotNull() }
    val columns = chart.form == ChartForm.Columns
    val (low, high) = remember(chart) { rangeOf(chart) }
    val line = chart.line()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        BasicText(fmt(chart, high), style = figures)
        if (chart.log) BasicText("log", style = figures)
    }
    Canvas(Modifier.fillMaxWidth().height(PLOT).testTag("chartPlot")) {
        val rule = line.copy(alpha = 0.6f)
        drawLine(rule, Offset(0f, 0f), Offset(size.width, 0f), 1f)
        drawLine(rule, Offset(0f, size.height), Offset(size.width, size.height), 1f)
        val y = { v: Double -> yOf(v, low, high, chart.log, size.height) }
        if (low < 0 && high > 0) drawLine(rule, Offset(0f, y(0.0)), Offset(size.width, y(0.0)), 1f)
        val n = chart.labels.size
        for (m in chart.marks) {
            val x = xOf(chart, m.at, size.width)
            drawLine(HN.amber.copy(alpha = 0.7f), Offset(x, 0f), Offset(x, size.height), 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        }
        if (values.isEmpty()) return@Canvas
        if (columns) drawColumns(chart, low, high, n) else drawLines(chart, low, high)
    }
    BasicText(fmt(chart, low), style = figures)
    Along(chart, figures)
    for (m in chart.marks) {
        val what = listOfNotNull(m.label, chart.labels[m.at]).joinToString(" · ")
        BasicText("| $what", style = figures.copy(color = HN.amber))
    }
}

private fun WChart.line(): Color = HN.lineStrong

private fun rangeOf(chart: WChart): Pair<Double, Double> {
    val vs = chart.series.flatMap { it.values.filterNotNull() }
    if (vs.isEmpty()) return 0.0 to 1.0
    var low: Double
    var high: Double
    if (chart.form == ChartForm.Columns) {
        if (chart.stacked) {
            val sums = chart.labels.indices.map { i -> chart.series.sumOf { s -> max(0.0, s.values[i] ?: 0.0) } }
            val negs = chart.labels.indices.map { i -> chart.series.sumOf { s -> min(0.0, s.values[i] ?: 0.0) } }
            high = max(0.0, sums.max())
            low = min(0.0, negs.min())
        } else {
            high = max(0.0, vs.max())
            low = min(0.0, vs.min())
        }
    } else {
        high = vs.max()
        low = vs.min()
    }
    if (high == low) {
        if (chart.log || low > 0) low = if (chart.log) low / 2 else 0.0 else high = low + 1.0
    }
    return low to high
}

private fun yOf(v: Double, low: Double, high: Double, log: Boolean, height: Float): Float {
    val f = if (log && low > 0) (log10(v) - log10(low)) / (log10(high) - log10(low)) else (v - low) / (high - low)
    return (height - f * height).toFloat().coerceIn(0f, height)
}

/** Where label [i] sits along a plot [width] wide: by its time when the chart has times, else evenly. */
private fun xOf(chart: WChart, i: Int, width: Float): Float {
    val n = chart.labels.size
    if (n <= 1) return width / 2
    val times = chart.times
    if (chart.form == ChartForm.Columns) return (i + 0.5f) * width / n
    if (times != null && times.last() > times.first()) return ((times[i] - times.first()).toDouble() / (times.last() - times.first()) * width).toFloat()
    return i * width / (n - 1)
}

private fun DrawScope.drawLines(chart: WChart, low: Double, high: Double) {
    chart.series.forEachIndexed { si, s ->
        val colour = seriesColour(si)
        val effect = if (dashed(si)) PathEffect.dashPathEffect(floatArrayOf(10f, 6f)) else null
        val path = Path()
        var pen = false
        var lonely: Offset? = null
        var drawn = 0
        s.values.forEachIndexed { i, v ->
            if (v == null) {
                pen = false
                return@forEachIndexed
            }
            val p = Offset(xOf(chart, i, size.width), yOf(v, low, high, chart.log, size.height))
            if (pen) path.lineTo(p.x, p.y) else path.moveTo(p.x, p.y)
            lonely = if (pen) null else p
            pen = true
            drawn++
        }
        drawPath(path, colour, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = effect))
        if (drawn == 1) lonely?.let { drawCircle(colour, 3.dp.toPx(), it) }
    }
}

private fun DrawScope.drawColumns(chart: WChart, low: Double, high: Double, n: Int) {
    val slot = size.width / n
    val body = slot * 0.72f
    val y = { v: Double -> yOf(v, low, high, false, size.height) }
    val zero = y(0.0)
    for (i in 0 until n) {
        val left = i * slot + (slot - body) / 2
        if (chart.stacked) {
            var up = 0.0
            var down = 0.0
            chart.series.forEachIndexed { si, s ->
                val v = s.values[i] ?: return@forEachIndexed
                val from = if (v >= 0) up else down
                val to = from + v
                if (v >= 0) up = to else down = to
                val top = min(y(from), y(to))
                drawRect(seriesColour(si), Offset(left, top), Size(body, abs(y(to) - y(from))))
            }
        } else {
            val k = chart.series.size
            val each = body / k
            chart.series.forEachIndexed { si, s ->
                val v = s.values[i] ?: return@forEachIndexed
                val top = min(zero, y(v))
                drawRect(seriesColour(si), Offset(left + si * each, top), Size(max(1f, each - 1f), abs(y(v) - zero)))
            }
        }
    }
}

/** The labels under a plot: the first, the middle one and the last, each wrapping in its third. */
@Composable
private fun Along(chart: WChart, figures: TextStyle) {
    val n = chart.labels.size
    val picks = when {
        n == 1 -> listOf(0)
        n == 2 -> listOf(0, 1)
        else -> listOf(0, n / 2, n - 1)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        picks.forEachIndexed { k, i ->
            val align = when {
                picks.size == 1 -> TextAlign.Center
                k == 0 -> TextAlign.Start
                k == picks.lastIndex -> TextAlign.End
                else -> TextAlign.Center
            }
            BasicText(chart.labels[i], Modifier.weight(1f), style = figures.copy(textAlign = align))
        }
    }
}

// ─── Bars, one per name ────────────────────────────────────────────────────────────────────────

@Composable
private fun Bars(chart: WChart, figures: TextStyle) {
    val most = chart.series.flatMap { it.values.filterNotNull() }.maxOfOrNull { abs(it) }?.takeIf { it > 0 } ?: 1.0
    val ink = figures.copy(color = HN.ink)
    chart.labels.forEachIndexed { i, label ->
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(label, style = ink)
            chart.series.forEachIndexed { si, s ->
                val v = s.values[i]
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BoxWithConstraints(Modifier.weight(1f)) {
                        val f = if (v == null) 0f else (abs(v) / most).toFloat()
                        Box(Modifier.width(maxWidth * f).height(10.dp).background(seriesColour(si)))
                    }
                    BasicText(if (v == null) "–" else fmt(chart, v), style = figures)
                }
            }
        }
    }
}

// ─── Sparklines, a small line for each series on one scale ─────────────────────────────────────

@Composable
private fun Sparks(chart: WChart, figures: TextStyle) {
    val (low, high) = remember(chart) { rangeOf(chart) }
    val ink = figures.copy(color = HN.ink)
    chart.series.forEach { s ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicText(s.name, Modifier.weight(0.34f), style = ink)
            Canvas(Modifier.weight(0.42f).height(22.dp)) {
                val path = Path()
                var pen = false
                s.values.forEachIndexed { i, v ->
                    if (v == null) {
                        pen = false
                        return@forEachIndexed
                    }
                    val x = xOf(chart.copy(form = ChartForm.Line), i, size.width)
                    val y = yOf(v, low, high, false, size.height)
                    if (pen) path.lineTo(x, y) else path.moveTo(x, y)
                    pen = true
                }
                drawPath(path, HN.accent, style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            val last = s.values.lastOrNull { it != null }
            BasicText(if (last == null) "–" else fmt(chart, last), Modifier.weight(0.24f), style = figures.copy(textAlign = TextAlign.End))
        }
    }
    if (chart.labels.size > 1) BasicText("${chart.labels.first()} → ${chart.labels.last()}", style = figures)
}

// ─── A share: the parts of a whole as one bar ──────────────────────────────────────────────────

@Composable
private fun Share(chart: WChart, figures: TextStyle) {
    val words = wordsNow()
    val parts = remember(chart, words) { ChartWords.parts(chart, words) }
    val total = parts.sumOf { it.second }.takeIf { it > 0 } ?: 1.0
    Canvas(Modifier.fillMaxWidth().height(16.dp).testTag("chartPlot")) {
        var x = 0f
        val gap = 2.dp.toPx()
        parts.forEachIndexed { i, (_, v) ->
            val w = (v / total * size.width).toFloat()
            drawRect(shareColour(i, parts.size), Offset(x, 0f), Size(max(0f, w - gap), size.height))
            x += w
        }
    }
    val ink = figures.copy(color = HN.ink)
    parts.forEachIndexed { i, (name, v) ->
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.padding(top = 3.dp).size(10.dp).background(shareColour(i, parts.size)))
            BasicText(name, Modifier.weight(1f), style = ink)
            BasicText("${fmt(chart, v)} · ${percent(v / total)}", style = figures)
        }
    }
}

/** A share's part [i] of [n]: the series' colours, then the same again fainter; the rest always the quietest. */
private fun shareColour(i: Int, n: Int): Color {
    val c = seriesColour(i)
    return if (i >= 4) c.copy(alpha = 0.5f) else c
}

private fun percent(f: Double): String {
    val p = f * 100
    return if (p >= 10 || p == 0.0) "${p.toInt()}%" else ChartWords.number(p, "%").let { if (it.length > 5) "${"%.1f".format(p)}%" else it }
}

// ─── The legend ────────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(chart: WChart, figures: TextStyle) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        chart.series.forEachIndexed { si, s ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Canvas(Modifier.size(width = 16.dp, height = 10.dp)) {
                    if (dashed(si)) {
                        drawLine(seriesColour(si), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 3f)))
                    } else {
                        drawRect(seriesColour(si))
                    }
                }
                BasicText(s.name, style = figures.copy(color = HN.ink))
            }
        }
    }
}
