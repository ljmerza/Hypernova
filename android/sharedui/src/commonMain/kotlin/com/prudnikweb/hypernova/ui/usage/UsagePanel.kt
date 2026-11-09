package com.prudnikweb.hypernova.ui.usage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The colour a text or bar is drawn in, exposed to semantics so tests can check it. */
val DrawnColor = SemanticsPropertyKey<Color>("DrawnColor")
var SemanticsPropertyReceiver.drawnColor by DrawnColor

/** Test tags used by the panel. */
object UsageTags {
    const val Panel = "usage-panel"
    const val Empty = "usage-empty"
    const val Rule = "usage-rule"
    const val Resets = "usage-resets"
    fun section(id: String) = "usage-section-$id"
    fun row(sectionId: String, index: Int) = "usage-row-$sectionId-$index"
    fun bar(sectionId: String, index: Int) = "usage-bar-$sectionId-$index"
    fun reset(sectionId: String, index: Int) = "usage-reset-$sectionId-$index"
}

private val SectionPadding = 20.dp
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
            .verticalScroll(rememberScrollState()),
    ) {
        sections.forEachIndexed { i, section ->
            if (i > 0) Rule(look)
            SectionBlock(section, nowMs, clock, look)
        }
        val resets = sections.flatMap { s ->
            s.rows.mapIndexedNotNull { idx, r -> if (r.resetsAtMs != null) Triple(s, idx, r) else null }
        }
        if (resets.isNotEmpty()) {
            Rule(look)
            Column(
                Modifier.fillMaxWidth().padding(SectionPadding).semantics { testTagFix(UsageTags.Resets) },
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.semantics(mergeDescendants = true) { heading() }) {
                    Label("Resets", look.title, look.ink)
                }
                Spacer(Modifier.height(2.dp))
                val many = sections.size > 1
                resets.forEach { (s, idx, r) ->
                    ResetLine(s, idx, r, many, nowMs, clock, look)
                }
            }
        }
    }
}

private fun SemanticsPropertyReceiver.testTagFix(tag: String) {
    testTag = tag
}

@Composable
private fun Rule(look: UsageLook) {
    Box(
        Modifier.fillMaxWidth().height(1.dp).background(look.rule)
            .semantics { testTagFix(UsageTags.Rule) },
    )
}

@Composable
private fun SectionBlock(section: UsageSection, nowMs: Long, clock: UsageClock, look: UsageLook) {
    Column(
        Modifier.fillMaxWidth().padding(SectionPadding).semantics { testTagFix(UsageTags.section(section.id)) },
    ) {
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.Bottom,
        ) {
            Label(section.title, look.title, look.ink)
            if (section.place != null) {
                Spacer(Modifier.width(8.dp))
                Label(section.place, look.body, look.muted, Modifier.weight(1f, fill = false))
            }
            Spacer(Modifier.weight(1f))
            if (section.plan != null) {
                Spacer(Modifier.width(8.dp))
                Label(section.plan, look.body, look.muted)
            }
        }
        if (section.note != null) {
            Spacer(Modifier.height(4.dp))
            Label(section.note, look.small, look.warn)
        }
        section.rows.forEachIndexed { idx, row ->
            Spacer(Modifier.height(RowGap))
            RowBlock(section.id, idx, row, nowMs, clock, look)
        }
    }
}

@Composable
private fun RowBlock(
    sectionId: String,
    index: Int,
    row: UsageWindowRow,
    nowMs: Long,
    clock: UsageClock,
    look: UsageLook,
) {
    val pace = forecast(row, nowMs)
    val percent = percentOf(row.used)
    val description = rowDescription(row, nowMs, clock)
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            contentDescription = description
            testTagFix(UsageTags.row(sectionId, index))
        },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label(row.name, look.body, look.ink, Modifier.weight(1f))
            if (pace != null) {
                Label("Day ${pace.dayOfWindow} of ${pace.daysInWindow}", look.small, look.muted)
                Spacer(Modifier.width(12.dp))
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
                Row(Modifier.fillMaxWidth()) {
                    val paceColor = if (paceTone(pace.overPercent) == PaceTone.Over) look.warn else look.muted
                    Label(paceWords(pace.overPercent), look.small, paceColor, Modifier.weight(1f))
                    val runsOut = pace.runsOutAtMs
                    if (runsOut != null) {
                        Spacer(Modifier.width(12.dp))
                        Label(runsOutWords(runsOut, nowMs, clock), look.small, look.warn, align = TextAlign.End)
                    }
                }
            }
        }
    }
}

@Composable
private fun ResetLine(
    section: UsageSection,
    index: Int,
    row: UsageWindowRow,
    withTitle: Boolean,
    nowMs: Long,
    clock: UsageClock,
    look: UsageLook,
) {
    val reset = row.resetsAtMs ?: return
    val left = if (withTitle) "${section.title} ${row.name}" else row.name
    val delta = reset - nowMs
    val shown = durationWords(delta)
    val right = if (shown == null) "Resetting now" else "$shown, ${clock.resetWords(reset, nowMs)}"
    val spoken = durationSpoken(delta)
    val description = if (spoken == null) "$left, resetting now." else "$left resets $spoken, ${clock.resetWords(reset, nowMs)}."
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            contentDescription = description
            testTagFix(UsageTags.reset(section.id, index))
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label(left, look.body, look.ink, Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Label(right, look.body, look.muted, align = TextAlign.End)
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
        overflow = TextOverflow.Ellipsis,
        maxLines = if (align == TextAlign.Center) Int.MAX_VALUE else 2,
    )
}
