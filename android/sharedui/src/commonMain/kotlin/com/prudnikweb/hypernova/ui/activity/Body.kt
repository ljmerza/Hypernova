package com.prudnikweb.hypernova.ui.activity

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.activity.ActivityState
import com.prudnikweb.hypernova.data.activity.ActivityView
import com.prudnikweb.hypernova.data.activity.Headline
import com.prudnikweb.hypernova.data.activity.Words

internal val WideFrom = 720.dp
internal val TextMax = 560.dp
internal val PageMax = 1200.dp
private val ColumnGap = 48.dp
private const val PARA_GAP = 28

/** The report itself. Scrolls by itself, fills the width it's given, draws no background. */
@Composable
fun ActivityReportBody(
    state: ActivityState,
    look: ActivityLook,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val wide = maxWidth >= WideFrom
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(contentPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.widthIn(max = PageMax).fillMaxWidth()) {
                when (val v = state.view) {
                    ActivityView.Loading -> Narrow {
                        BasicText(Words.loading, style = look.lead.copy(color = look.muted))
                    }
                    is ActivityView.Failed -> Narrow { Failure(v.why, look) { state.retry() } }
                    is ActivityView.Unavailable -> Narrow {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            for (l in v.lines) BasicText(l, Modifier.fillMaxWidth(), style = look.lead.copy(color = look.ink))
                        }
                    }
                    is ActivityView.Ready -> Report(v, look, wide)
                }
            }
        }
    }
}

@Composable
private fun Narrow(content: @Composable () -> Unit) {
    Box(Modifier.widthIn(max = TextMax).fillMaxWidth()) { content() }
}

@Composable
private fun Failure(why: String, look: ActivityLook, retry: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        BasicText(Words.couldNotGet, style = look.lead.copy(color = look.ink))
        Spacer(Modifier.height(8.dp))
        BasicText(why, style = look.body.copy(color = look.muted))
        Spacer(Modifier.height(16.dp))
        Box(
            Modifier.testTag(ActivityTags.Retry).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = retry),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicText(Words.tryAgain, style = look.body.copy(color = look.accent))
        }
    }
}

/** A day chosen in one of the charts: [chart] 0 is hours, 1 is tokens. */
private data class Chosen(val day: Int, val chart: Int)

@Composable
private fun Report(v: ActivityView.Ready, look: ActivityLook, wide: Boolean) {
    val story = v.story
    var tapped by remember(story) { mutableStateOf<Chosen?>(null) }
    var hovered by remember(story) { mutableStateOf<Chosen?>(null) }
    val shown = hovered ?: tapped
    fun tap(c: Chosen) {
        // Tapping the day already chosen in that chart lets it go, even under a pointer.
        if (tapped == c) { tapped = null; hovered = null } else tapped = c
    }
    fun hover(c: Chosen, inside: Boolean) {
        hovered = if (inside) c else if (hovered == c) null else hovered
    }

    val notices: @Composable () -> Unit = {
        if (v.warnings.isNotEmpty() || v.stale != null) {
            Column(Modifier.widthIn(max = TextMax).fillMaxWidth().padding(bottom = PARA_GAP.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (w in v.warnings) BasicText(w, Modifier.fillMaxWidth(), style = look.body.copy(color = look.warning))
                if (v.stale != null) BasicText(v.stale, Modifier.fillMaxWidth(), style = look.small.copy(color = look.muted))
            }
        }
    }
    val days = story.days
    val left: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(PARA_GAP.dp)) {
            HeadlineView(story.headline, look)
            Column(Modifier.fillMaxWidth()) {
                Heading(days.hours.title, look)
                DayChartView(
                    days.days, days.hours, HoursChartHeight, look, shown?.day, ActivityTags.HoursChart, ActivityTags.HoursBar,
                    onTap = { tap(Chosen(it, 0)) }, onHover = { i, inside -> hover(Chosen(i, 0), inside) },
                )
                AxisLabels(look)
                DayLine(days.days, look, shown?.day?.takeIf { shown.chart == 0 }, ActivityTags.HoursLine)
                story.peak?.let { Para(it, look.small, look.ink, look.muted, Modifier.testTag(ActivityTags.Peak)) }
            }
            days.tokens?.let { chart ->
                Column(Modifier.fillMaxWidth()) {
                    Heading(chart.title, look)
                    DayChartView(
                        days.days, chart, TokensChartHeight, look, shown?.day, ActivityTags.TokensChart, ActivityTags.TokensBar,
                        onTap = { tap(Chosen(it, 1)) }, onHover = { i, inside -> hover(Chosen(i, 1), inside) },
                    )
                    AxisLabels(look)
                    DayLine(days.days, look, shown?.day?.takeIf { shown.chart == 1 }, ActivityTags.TokensLine)
                }
            }
        }
    }
    val right: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(PARA_GAP.dp)) {
            story.projects?.let { BarListView(it, look, ActivityTags.Projects) }
            story.tokenMix?.let { m ->
                Column(Modifier.fillMaxWidth().testTag(ActivityTags.TokenMix)) {
                    Heading(Words.tokenMix, look)
                    SplitView(m.split, look)
                    m.cacheNote?.let {
                        Spacer(Modifier.height(6.dp))
                        BasicText(it, style = look.small.copy(color = look.muted))
                    }
                }
            }
            story.tools?.let { BarListView(it, look, ActivityTags.Tools) }
            story.time?.let { t ->
                BarListView(t.bars, look, ActivityTags.Time, below = t.helpersNote?.let { note ->
                    { BasicText(note, style = look.small.copy(color = look.muted)) }
                })
            }
            story.agents?.let { a ->
                Column(Modifier.fillMaxWidth().testTag(ActivityTags.Agents)) {
                    Heading(Words.agents, look)
                    SplitView(a, look)
                }
            }
            story.you?.let { y ->
                Column(Modifier.fillMaxWidth().testTag(ActivityTags.You), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Heading(Words.you, look)
                    for (r in y.rows) YouRowView(r, look)
                    y.edited?.let { BasicText(it, style = look.small.copy(color = look.muted)) }
                }
            }
            if (story.sentences.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().testTag(ActivityTags.Sentences), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (p in story.sentences) Para(p, look.body, look.ink, look.muted)
                }
            }
        }
    }
    val notes: @Composable () -> Unit = {
        if (story.notes.isNotEmpty()) {
            Column(
                Modifier.widthIn(max = TextMax).fillMaxWidth().testTag(ActivityTags.Notes),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (n in story.notes) Para(n, look.small, look.faint, look.faint)
            }
        }
    }

    Column(Modifier.fillMaxWidth()) {
        notices()
        if (wide) {
            Column(Modifier.fillMaxWidth().testTag(ActivityTags.TwoColumns)) {
                Row(Modifier.fillMaxWidth()) {
                    Box(Modifier.weight(1f).testTag(ActivityTags.Left)) {
                        Box(Modifier.widthIn(max = TextMax).fillMaxWidth()) { left() }
                    }
                    Spacer(Modifier.width(ColumnGap))
                    Box(Modifier.weight(1f).testTag(ActivityTags.Right)) {
                        Box(Modifier.widthIn(max = TextMax).fillMaxWidth()) { right() }
                    }
                }
                Spacer(Modifier.height(PARA_GAP.dp * 1.5f))
                notes()
            }
        } else {
            Column(Modifier.widthIn(max = TextMax).fillMaxWidth().testTag(ActivityTags.OneColumn)) {
                left()
                Spacer(Modifier.height(PARA_GAP.dp))
                right()
                Spacer(Modifier.height(PARA_GAP.dp * 1.5f))
                notes()
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeadlineView(h: Headline, look: ActivityLook) {
    val unit = Modifier.fillMaxWidth().testTag(ActivityTags.Headline)
        .semantics(mergeDescendants = true) { contentDescription = h.spoken }
    if (h.nothing != null) {
        BasicText(h.nothing, unit, style = look.lead.copy(color = look.ink))
        return
    }
    val target = h.durationMs.toFloat()
    val eased by animateFloatAsState(
        targetValue = target,
        animationSpec = if (look.reducedMotion) snap() else tween(durationMillis = 700),
        label = "hours",
    )
    val ms = if (eased == target) h.durationMs else eased.toLong()
    Column(unit) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            BasicText(
                Words.exact(ms),
                Modifier.testTag(ActivityTags.Hours).alignByBaseline(),
                style = look.lead.sizedOr(default = 22f, times = 2.4f).copy(color = look.ink),
            )
            for (f in h.figures) {
                BasicText(f, Modifier.alignByBaseline(), style = look.lead.copy(color = look.muted))
            }
        }
        h.split?.let {
            Spacer(Modifier.height(6.dp))
            BasicText(it, style = look.small.copy(color = look.muted))
        }
    }
}
