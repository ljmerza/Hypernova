package com.prudnikweb.hypernova.ui.activity

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.activity.BarList
import com.prudnikweb.hypernova.data.activity.ChartDay
import com.prudnikweb.hypernova.data.activity.DayChart
import com.prudnikweb.hypernova.data.activity.Line
import com.prudnikweb.hypernova.data.activity.Paragraph
import com.prudnikweb.hypernova.data.activity.Split
import com.prudnikweb.hypernova.data.activity.Words
import com.prudnikweb.hypernova.data.activity.YouRow

internal val HoursChartHeight: Dp = 120.dp
internal val TokensChartHeight: Dp = 72.dp
private val Stub: Dp = 3.dp
private val Track: Dp = 2.dp
private val BarThickness: Dp = 6.dp
private val SplitThickness: Dp = 8.dp

internal fun Line.annotated(strong: Color, quiet: Color): AnnotatedString = buildAnnotatedString {
    for (b in bits) withStyle(SpanStyle(color = if (b.strong) strong else quiet)) { append(b.text) }
}

/** One paragraph, read as one unit in full words. */
@Composable
internal fun Para(p: Paragraph, style: TextStyle, strong: Color, quiet: Color, modifier: Modifier = Modifier) {
    BasicText(
        p.line.annotated(strong, quiet),
        modifier.fillMaxWidth().semantics { contentDescription = p.spoken },
        style = style,
    )
}

/** A part's heading: small, muted, sentence case. */
@Composable
internal fun Heading(text: String, look: ActivityLook) {
    BasicText(text, Modifier.padding(bottom = 10.dp), style = look.small.copy(color = look.muted))
}

/** Colours for the parts of a split bar: the first in accent, the rest in shades of second. */
internal fun splitColors(look: ActivityLook): List<Color> =
    listOf(look.accent, look.second, look.second.copy(alpha = 0.6f), look.second.copy(alpha = 0.35f))

// ----- Day charts -----

/** A bar chart of the thirty days. Selection is shared between the two charts by index. */
@Composable
internal fun DayChartView(
    days: List<ChartDay>,
    chart: DayChart,
    height: Dp,
    look: ActivityLook,
    selected: Int?,
    chartTag: String,
    barTag: String,
    onTap: (Int) -> Unit,
    onHover: (Int, Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(height).testTag(chartTag).semantics { contentDescription = chart.summary },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        days.forEachIndexed { i, day ->
            val fraction = chart.fractions.getOrElse(i) { 0f }
            val color = when {
                selected == i -> look.ink
                day.isToday -> look.accent
                else -> look.second
            }
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .testTag(barTag)
                    .pointerInput(i) {
                        awaitPointerEventScope {
                            while (true) {
                                val e = awaitPointerEvent()
                                when (e.type) {
                                    PointerEventType.Enter -> onHover(i, true)
                                    PointerEventType.Exit -> onHover(i, false)
                                }
                            }
                        }
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                    ) { onTap(i) }
                    .semantics {
                        contentDescription = day.spoken
                        this.selected = selected == i
                    },
                contentAlignment = Alignment.BottomCenter,
            ) {
                if (fraction > 0f) {
                    Box(
                        Modifier.fillMaxWidth().height(maxOf(height * fraction, Stub))
                            .background(color, RoundedCornerShape(topStart = 1.dp, topEnd = 1.dp)),
                    )
                } else {
                    Box(Modifier.fillMaxWidth().height(Track).background(if (selected == i) look.ink else look.rule))
                }
            }
        }
    }
}

/** "30 days ago" at the left and "Today" at the right. */
@Composable
internal fun AxisLabels(look: ActivityLook) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        BasicText(Words.thirtyDaysAgo, Modifier.weight(1f), style = look.small.copy(color = look.faint))
        BasicText(Words.todayLabel, style = look.small.copy(color = look.faint))
    }
}

/** The chosen day's line. Its space is kept when nothing's chosen, so nothing moves. */
@Composable
internal fun DayLine(days: List<ChartDay>, look: ActivityLook, shown: Int?, tag: String) {
    Box(Modifier.fillMaxWidth().heightIn(min = 20.dp).padding(top = 4.dp)) {
        BasicText("Mon 1 Jan", Modifier.alpha(0f).clearAndSetSemantics { }, style = look.small)
        val day = shown?.let { days.getOrNull(it) }
        if (day != null) {
            BasicText(
                day.line,
                Modifier.testTag(tag).semantics {
                    contentDescription = day.spoken
                    liveRegion = LiveRegionMode.Polite
                },
                style = look.small.copy(color = look.ink),
            )
        }
    }
}

// ----- Bar lists -----

@Composable
private fun HBar(fraction: Float, color: Color, look: ActivityLook, modifier: Modifier = Modifier) {
    Box(modifier.height(BarThickness).testTag(ActivityTags.BarTrack).background(look.rule, RoundedCornerShape(3.dp))) {
        if (fraction > 0f) {
            Box(
                Modifier.fillMaxWidth(fraction.coerceIn(0.01f, 1f)).height(BarThickness)
                    .testTag(ActivityTags.BarFill)
                    .background(color, RoundedCornerShape(3.dp)),
            )
        }
    }
}

/** A heading, then one row each: label (and detail), a bar, the exact value at the right. */
@Composable
internal fun BarListView(list: BarList, look: ActivityLook, tag: String, below: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().testTag(tag)) {
        Heading(list.title, look)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (r in list.rows) {
                Row(
                    Modifier.fillMaxWidth().testTag(ActivityTags.BarRow)
                        .semantics(mergeDescendants = true) { contentDescription = r.spoken },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(0.42f).padding(end = 12.dp)) {
                        BasicText(r.label, style = look.body.copy(color = look.ink))
                        if (r.detail != null) BasicText(r.detail, style = look.small.copy(color = look.muted))
                    }
                    HBar(r.fraction, if (r.emphasised) look.accent else look.second, look, Modifier.weight(0.58f))
                    BasicText(r.value, Modifier.padding(start = 12.dp), style = look.figure.copy(color = look.ink))
                }
            }
        }
        if (below != null) {
            Spacer(Modifier.height(8.dp))
            below()
        }
    }
}

// ----- Split bars -----

/** A split bar and its legend, read as one unit with its amounts in words. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SplitView(split: Split, look: ActivityLook, modifier: Modifier = Modifier, ownUnit: Boolean = true) {
    val colors = splitColors(look)
    val unit = if (ownUnit) Modifier.semantics(mergeDescendants = true) { contentDescription = split.spoken } else Modifier
    Column(modifier.fillMaxWidth().testTag(ActivityTags.Split).then(unit)) {
        Row(
            Modifier.fillMaxWidth().height(SplitThickness).background(look.rule, RoundedCornerShape(2.dp)),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            split.segments.forEachIndexed { i, s ->
                if (s.amount > 0) Box(Modifier.weight(s.amount.toFloat()).fillMaxHeight().background(colors[i % colors.size]))
            }
        }
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            split.segments.forEachIndexed { i, s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(colors[i % colors.size], RoundedCornerShape(2.dp)))
                    Spacer(Modifier.width(5.dp))
                    BasicText(s.label, style = look.small.copy(color = look.muted))
                    Spacer(Modifier.width(4.dp))
                    BasicText(s.value, style = look.figure.copy(color = look.ink))
                }
            }
        }
    }
}

/** "Asked 45", then its split. */
@Composable
internal fun YouRowView(row: YouRow, look: ActivityLook) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = row.spoken }) {
        Row(verticalAlignment = Alignment.Bottom) {
            BasicText(row.label, style = look.body.copy(color = look.muted))
            Spacer(Modifier.width(6.dp))
            BasicText(row.total, style = look.figure.copy(color = look.ink))
        }
        Spacer(Modifier.height(6.dp))
        if (row.split.segments.isNotEmpty()) SplitView(row.split, look, ownUnit = false)
    }
}
