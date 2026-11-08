package com.prudnikweb.hypernova.ui.activity

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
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

@Composable
private fun Report(v: ActivityView.Ready, look: ActivityLook, wide: Boolean) {
    val story = v.story
    val period = v.report.period
    var tapped by remember(story) { mutableStateOf<Int?>(null) }
    var hovered by remember(story) { mutableStateOf<Int?>(null) }
    var projectsOpen by remember(period) { mutableStateOf(false) }
    var limitsOpen by remember(period) { mutableStateOf(false) }
    var detailsOpen by remember(period) { mutableStateOf(false) }
    val shownDay = hovered ?: tapped

    val notices: @Composable () -> Unit = {
        if (v.warnings.isNotEmpty() || v.stale != null) {
            Column(Modifier.widthIn(max = TextMax).fillMaxWidth().padding(bottom = PARA_GAP.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (w in v.warnings) BasicText(w, Modifier.fillMaxWidth(), style = look.body.copy(color = look.warning))
                if (v.stale != null) BasicText(v.stale, Modifier.fillMaxWidth(), style = look.small.copy(color = look.muted))
            }
        }
    }
    val strip: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth()) {
            StripView(
                story.strip, look, shownDay,
                onTap = { i ->
                    // Tapping the day already shown hides its line, even under a pointer.
                    if (tapped == i) { tapped = null; hovered = null } else tapped = i
                },
                onHover = { i, inside -> hovered = if (inside) i else if (hovered == i) null else hovered },
            )
            Spacer(Modifier.height(8.dp))
            StripLine(story.strip, look, shownDay)
        }
    }
    val lead = look.lead
    val left: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(PARA_GAP.dp)) {
            HeadlineView(story.headline, look)
            if (!wide) strip()
            story.where?.let { w ->
                Column {
                    Para(w.sentence, lead, look.ink, look.muted)
                    if (w.toggle != null) {
                        Spacer(Modifier.height(4.dp))
                        Toggle(w.toggle, projectsOpen, look) { projectsOpen = !projectsOpen }
                        Reveal(projectsOpen, look) { ProjectList(w.rows, look) }
                    }
                }
            }
            story.biggestDay?.let { Para(it, lead, look.ink, look.muted) }
            story.longest?.let { Para(it, lead, look.ink, look.muted) }
            story.runs?.let { r ->
                Column {
                    Para(r.sentence, lead, look.ink, look.muted)
                    if (r.toggle != null) {
                        Spacer(Modifier.height(4.dp))
                        Toggle(r.toggle, limitsOpen, look) { limitsOpen = !limitsOpen }
                        Reveal(limitsOpen, look) { InfoRows(r.rows, look, Modifier.testTag(ActivityTags.LimitList)) }
                    }
                }
            }
        }
    }
    val right: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(PARA_GAP.dp)) {
            if (wide) strip()
            Rule(look)
            story.happened?.let { Para(it, look.body, look.ink, look.muted) }
            story.details?.let { d ->
                Column {
                    Toggle(Words.showDetails, detailsOpen, look) { detailsOpen = !detailsOpen }
                    Reveal(detailsOpen, look) { DetailsView(d, look) }
                }
            }
            if (story.notes.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (n in story.notes) Para(n, look.small, look.faint, look.faint)
                }
            }
        }
    }

    Column(Modifier.fillMaxWidth()) {
        notices()
        if (wide) {
            Row(Modifier.fillMaxWidth().testTag(ActivityTags.TwoColumns)) {
                Box(Modifier.weight(1f).testTag(ActivityTags.Left)) {
                    Box(Modifier.widthIn(max = TextMax).fillMaxWidth()) { left() }
                }
                Spacer(Modifier.width(ColumnGap))
                Box(Modifier.weight(1f).testTag(ActivityTags.Right)) {
                    Box(Modifier.widthIn(max = TextMax).fillMaxWidth()) { right() }
                }
            }
        } else {
            Column(Modifier.widthIn(max = TextMax).fillMaxWidth().testTag(ActivityTags.OneColumn)) {
                left()
                Spacer(Modifier.height(PARA_GAP.dp))
                right()
            }
        }
    }
}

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
        BasicText(h.who.orEmpty(), style = look.lead.copy(color = look.muted))
        BasicText(
            Words.duration(ms),
            Modifier.testTag(ActivityTags.Hours),
            style = look.lead.sizedOr(default = 22f, times = 2.4f).copy(color = look.ink),
        )
        h.across?.let { BasicText(it.annotated(look.ink, look.muted), style = look.lead) }
        h.split?.let {
            Spacer(Modifier.height(6.dp))
            BasicText(it.annotated(look.ink, look.muted), style = look.small)
        }
    }
}
