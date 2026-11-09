package com.prudnikweb.hypernova.ui.usage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable

/** The colour a text or bar is drawn in, exposed to semantics so tests can check it. */
val DrawnColor = SemanticsPropertyKey<Color>("DrawnColor")
var SemanticsPropertyReceiver.drawnColor by DrawnColor

/** Test tags used by the panel. */
object UsageTags {
    const val Panel = "usage-panel"
    const val Empty = "usage-empty"
    fun section(id: String) = "usage-section-$id"
    /** The header band holding a section's heading line. */
    fun band(id: String) = "usage-band-$id"
    fun row(sectionId: String, index: Int) = "usage-row-$sectionId-$index"
    fun bar(sectionId: String, index: Int) = "usage-bar-$sectionId-$index"
    /** The Resets part at the end of one section. */
    fun resets(sectionId: String) = "usage-resets-$sectionId"
    fun reset(sectionId: String, index: Int) = "usage-reset-$sectionId-$index"
}

private val SectionPadding = 20.dp
private val SectionGap = 28.dp
private val BandShape = RoundedCornerShape(10.dp)
private val BandMinHeight = 44.dp
private val BandPadding = 12.dp
private val RowGap = 18.dp

@Composable
fun UsagePanel(
    sections: List<UsageSection>,
    nowMs: Long,
    clock: UsageClock,
    look: UsageLook,
    modifier: Modifier = Modifier,
) {
    if (sections.isEmpty()) {
        Box(
            modifier.fillMaxWidth().padding(SectionPadding).semantics { testTagFix(UsageTags.Empty) },
            contentAlignment = Alignment.Center,
        ) {
            Label("No usage to show yet.", look.body, look.muted, align = TextAlign.Center)
        }
        return
    }
    Column(
        modifier
            .fillMaxWidth()
            .semantics { testTagFix(UsageTags.Panel) }
            .verticalScroll(rememberScrollState())
            .padding(bottom = SectionPadding),
    ) {
        sections.forEachIndexed { i, section ->
            if (i > 0) Spacer(Modifier.height(SectionGap))
            SectionBlock(section, nowMs, clock, look)
        }
    }
}

private fun SemanticsPropertyReceiver.testTagFix(tag: String) {
    testTag = tag
}

/** A section's heading line on a full-width rounded band; it grows taller if the heading wraps. */
@Composable
private fun Band(section: UsageSection, look: UsageLook) {
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = BandMinHeight)
            .clip(BandShape)
            .background(look.band)
            .semantics {
                drawnColor = look.band
                testTagFix(UsageTags.band(section.id))
            }
            .padding(BandPadding),
        contentAlignment = Alignment.CenterStart,
    ) {
        WrapLine(
            endCount = if (section.plan != null) 1 else 0,
            gap = 8.dp,
            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() },
        ) {
            Label(section.title, look.title, look.ink)
            if (section.place != null) Label(section.place, look.body, look.muted)
            if (section.plan != null) Label(section.plan, look.body, look.muted)
        }
    }
}

@Composable
private fun SectionBlock(section: UsageSection, nowMs: Long, clock: UsageClock, look: UsageLook) {
    Column(Modifier.fillMaxWidth().semantics { testTagFix(UsageTags.section(section.id)) }) {
        Band(section, look)
        Column(Modifier.fillMaxWidth().padding(horizontal = SectionPadding)) {
            SectionBody(section, nowMs, clock, look)
        }
    }
}

@Composable
private fun SectionBody(section: UsageSection, nowMs: Long, clock: UsageClock, look: UsageLook) {
    Column(Modifier.fillMaxWidth()) {
        if (section.note != null) {
            Spacer(Modifier.height(8.dp))
            Label(section.note, look.small, look.warn)
        }
        section.rows.forEachIndexed { idx, row ->
            Spacer(Modifier.height(RowGap))
            RowBlock(section.id, idx, row, nowMs, look)
        }
        val resets = section.rows.withIndex().filter { it.value.resetsAtMs != null }
        if (resets.isNotEmpty()) {
            Spacer(Modifier.height(RowGap))
            Column(
                Modifier.fillMaxWidth().semantics { testTagFix(UsageTags.resets(section.id)) },
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.semantics(mergeDescendants = true) { heading() }) {
                    Label("Resets", look.small, look.muted)
                }
                resets.forEach { (idx, r) -> ResetLine(section.id, idx, r, nowMs, clock, look) }
            }
        }
    }
}

@Composable
private fun RowBlock(
    sectionId: String,
    index: Int,
    row: UsageWindowRow,
    nowMs: Long,
    look: UsageLook,
) {
    val pace = forecast(row, nowMs)
    val percent = percentOf(row.used)
    val description = rowDescription(row, nowMs)
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            contentDescription = description
            testTagFix(UsageTags.row(sectionId, index))
        },
    ) {
        WrapLine(endCount = if (pace != null) 2 else 1, gap = 12.dp, modifier = Modifier.fillMaxWidth()) {
            Label(row.name, look.body, look.ink)
            if (pace != null) {
                Label("Day ${pace.dayOfWindow} of ${pace.daysInWindow}", look.small, look.muted)
            }
            Label("$percent%", look.figure, look.ink)
        }
        Spacer(Modifier.height(8.dp))
        val tone = when (barTone(row)) {
            BarTone.Normal -> look.bar
            BarTone.Warn -> look.warn
            BarTone.Danger -> look.danger
        }
        val shape = RoundedCornerShape(3.dp)
        Box(
            Modifier.fillMaxWidth().height(6.dp).clip(shape).background(look.barTrack),
        ) {
            Box(
                Modifier.fillMaxWidth(row.used.coerceIn(0f, 1f)).height(6.dp).clip(shape).background(tone)
                    .semantics {
                        drawnColor = tone
                        testTagFix(UsageTags.bar(sectionId, index))
                    },
            )
        }
        when {
            row.limited -> {
                Spacer(Modifier.height(8.dp))
                Label("At its limit", look.small, look.danger)
            }
            pace != null -> {
                Spacer(Modifier.height(8.dp))
                val paceColor = if (paceTone(pace.overPercent) == PaceTone.Over) look.warn else look.muted
                Label(paceWords(pace.overPercent), look.small, paceColor, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ResetLine(
    sectionId: String,
    index: Int,
    row: UsageWindowRow,
    nowMs: Long,
    clock: UsageClock,
    look: UsageLook,
) {
    val reset = row.resetsAtMs ?: return
    val left = row.name
    val delta = reset - nowMs
    val shown = durationWords(delta)
    val right = if (shown == null) "Resetting now" else "$shown, ${clock.resetWords(reset, nowMs)}"
    val spoken = durationSpoken(delta)
    val description = if (spoken == null) "$left, resetting now." else "$left resets $spoken, ${clock.resetWords(reset, nowMs)}."
    WrapLine(
        endCount = 1,
        gap = 12.dp,
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            contentDescription = description
            testTagFix(UsageTags.reset(sectionId, index))
        },
    ) {
        Label(left, look.body, look.ink)
        Label(right, look.body, look.muted)
    }
}

@Composable
private fun Label(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    align: TextAlign? = null,
) {
    val merged = if (align != null) style.copy(color = color, textAlign = align) else style.copy(color = color)
    BasicText(
        text = text,
        modifier = modifier.semantics { drawnColor = color },
        style = merged,
        softWrap = true,
    )
}

/**
 * One logical line of texts that never cuts anything off.
 *
 * The children are laid out in order. The last [endCount] children form the end group, which
 * sits at the right of the line when it fits there beside the start items. Anything that does
 * not fit moves, whole, to a line of its own below, left-aligned; a child wider than the full
 * width wraps onto several lines. The end group moves as a unit first, then flows item by item.
 * Items on one line share a first baseline, and stacked lines are [lineGap] apart.
 */
@Composable
private fun WrapLine(
    endCount: Int,
    gap: Dp,
    modifier: Modifier = Modifier,
    lineGap: Dp = 2.dp,
    content: @Composable () -> Unit,
) {
    Layout(content, modifier) { measurables, constraints ->
        val maxW = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
        val gapPx = gap.roundToPx()
        val lineGapPx = lineGap.roundToPx()
        val firstEnd = (measurables.size - endCount).coerceIn(0, measurables.size)
        val natural = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }

        class Line { val items = mutableListOf<Pair<Placeable, Boolean>>(); var used = 0 }
        val lines = mutableListOf(Line())
        fun fits(line: Line, w: Int) = line.items.isEmpty() || line.used + gapPx + w <= maxW

        val endNatural = (firstEnd until measurables.size).sumOf { natural[it] } +
            gapPx * (measurables.size - firstEnd - 1).coerceAtLeast(0)
        measurables.forEachIndexed { i, m ->
            var line = lines.last()
            val isEnd = i >= firstEnd
            // The end group starts a new line unless all of it fits beside what is already there.
            val needed = if (isEnd && i == firstEnd) endNatural else natural[i]
            if (!fits(line, needed)) { line = Line(); lines += line }
            val p = m.measure(Constraints(minWidth = 0, maxWidth = maxW))
            line.used += (if (line.items.isEmpty()) 0 else gapPx) + p.width
            line.items += p to isEnd
            // A wrapped item fills its lines; nothing goes beside it.
            if (natural[i] > maxW) lines += Line()
        }
        val filled = lines.filter { it.items.isNotEmpty() }
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth
        else (filled.maxOfOrNull { it.used } ?: 0).coerceAtLeast(constraints.minWidth)

        data class Metrics(val above: Int, val below: Int)
        val metrics = filled.map { line ->
            val above = line.items.maxOf { (p, _) -> baselineOf(p) }
            val below = line.items.maxOf { (p, _) -> p.height - baselineOf(p) }
            Metrics(above, below)
        }
        val height = (metrics.sumOf { it.above + it.below } + lineGapPx * (filled.size - 1).coerceAtLeast(0))
            .coerceIn(constraints.minHeight, constraints.maxHeight)

        layout(width, height) {
            var y = 0
            filled.forEachIndexed { li, line ->
                val m = metrics[li]
                val hasStart = line.items.any { !it.second }
                var x = 0
                line.items.forEach { (p, isEnd) ->
                    if (isEnd && hasStart) return@forEach
                    p.placeRelative(x, y + m.above - baselineOf(p))
                    x += p.width + gapPx
                }
                if (hasStart) {
                    // End items that share a line with start items sit at the right.
                    var right = width
                    line.items.asReversed().forEach { (p, isEnd) ->
                        if (!isEnd) return@forEach
                        right -= p.width
                        p.placeRelative(right, y + m.above - baselineOf(p))
                        right -= gapPx
                    }
                }
                y += m.above + m.below + lineGapPx
            }
        }
    }
}

private fun baselineOf(p: Placeable): Int {
    val b = p[FirstBaseline]
    return if (b == AlignmentLine.Unspecified) p.height else b
}
