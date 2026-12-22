package io.github.ljmerza.nebrio.ui.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.toLowerCase
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.DialResult
import io.github.ljmerza.nebrio.ui.components.Emblem
import io.github.ljmerza.nebrio.ui.onboarding.HomeNetIcon
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.data.LaneKind
import io.github.ljmerza.nebrio.data.LaneReport
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.components.Mark
import io.github.ljmerza.nebrio.ui.theme.Prose
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.components.kitLook
import io.github.ljmerza.nebrio.ui.platform.stringResource

// Route tags, drawn by the phone's log and by the desktop alike, so every word here is a shared one.

// ─── Spacing ────────────────────────────────────────────────────────────────

// The wrapping rows' gaps; the log's line header uses the same ones.
internal val ChipGapH = 6.dp
internal val ChipGapV = 4.dp

private val TagPadH = 6.dp
private val TagPadV = 3.dp
private val TagGap = 4.dp
private val TagOutline = 1.dp

// ─── Words and colours ──────────────────────────────────────────────────────

internal val LaneKind.wordKey: Str
    get() = when (this) {
        LaneKind.Near -> Str.diallog_lane_nearby
        LaneKind.Far -> Str.diallog_lane_base
    }

/** Null for [DialResult.Note], which carries no verdict. */
internal val DialResult.wordKey: Str?
    get() = when (this) {
        DialResult.Fine -> Str.diallog_outcome_ok
        DialResult.Rejected -> Str.diallog_outcome_declined
        DialResult.TooSlow -> Str.diallog_outcome_expiry
        DialResult.NoRoute -> Str.diallog_outcome_silent
        DialResult.NoDns -> Str.diallog_outcome_no_naming
        DialResult.AnchorWrong -> Str.diallog_outcome_anchor_wrong
        DialResult.AnchorStale -> Str.diallog_outcome_anchor_lapsed
        DialResult.BadTls -> Str.diallog_outcome_tls
        DialResult.BadHttp -> Str.diallog_outcome_http
        DialResult.Shut -> Str.diallog_outcome_shut
        DialResult.Broke -> Str.diallog_outcome_broke
        DialResult.Passed -> Str.diallog_outcome_skipped
        DialResult.Note -> null
    }

internal val DialResult.hue: Color
    get() = when (this) {
        DialResult.Fine -> Hue.highlight
        DialResult.Shut -> Hue.caution
        DialResult.Passed, DialResult.Note -> Hue.textDim
        DialResult.Rejected, DialResult.TooSlow, DialResult.NoRoute, DialResult.NoDns, DialResult.AnchorWrong,
        DialResult.AnchorStale, DialResult.BadTls, DialResult.BadHttp, DialResult.Broke -> Hue.alarm
    }

@Composable
internal fun answerWord(result: DialResult): String? = result.wordKey?.let { stringResource(it) }

// ─── Tags ───────────────────────────────────────────────────────────────────

@Composable
fun LaneTag(route: LaneKind, modifier: Modifier = Modifier, trail: String? = null, trailColor: Color = Hue.textDim) {
    val outline = when (route) {
        LaneKind.Near -> Hue.highlight
        LaneKind.Far -> kitLook().line
    }
    Row(
        modifier = modifier.border(TagOutline, outline, RectangleShape).padding(horizontal = TagPadH, vertical = TagPadV),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TagGap),
    ) {
        Box(Modifier.testTag("lane-mark-${route.name}")) {
            when (route) {
                LaneKind.Near -> HomeNetIcon(Hue.highlight)
                LaneKind.Far -> Emblem(Mark.World, color = Hue.textDim)
            }
        }
        // A Row hands each unweighted child only the width still free, so the words wrap inside the outline.
        Prose(stringResource(route.wordKey), style = Lettering.caption, color = Hue.textMuted)
        if (trail != null) Prose(trail, style = Lettering.caption, color = trailColor)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LaneTriedRow(report: LaneReport, showBase: Boolean, modifier: Modifier = Modifier) {
    val tries = listOfNotNull(
        report.forLane(LaneKind.Near),
        if (showBase) report.forLane(LaneKind.Far) else null,
    )
    if (tries.isEmpty()) return

    val shown = tries.map { t -> Triple(t, stringResource(t.lane.wordKey), answerWord(t.outcome)) }
    val sentence = shown.joinToString(", ") { (_, route, answer) ->
        if (answer == null) route else "$route ${answer.toLowerCase(Locale.current)}"
    }
    val said = stringResource(Str.lane_tried_spoken, sentence)

    FlowRow(
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = said },
        horizontalArrangement = Arrangement.spacedBy(ChipGapH),
        verticalArrangement = Arrangement.spacedBy(ChipGapV),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        for ((t, _, answer) in shown) LaneTag(t.lane, trail = answer, trailColor = t.outcome.hue)
    }
}
