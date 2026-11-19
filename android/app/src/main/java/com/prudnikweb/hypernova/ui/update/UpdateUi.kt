// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.update

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.floor
import kotlin.math.roundToInt
import com.prudnikweb.hypernova.data.AboutUpdate
import com.prudnikweb.hypernova.data.AppUpdate
import com.prudnikweb.hypernova.data.AppUpdater
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import android.content.Context
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.data.UpdateFailure
import com.prudnikweb.hypernova.data.UpdateState
import com.prudnikweb.hypernova.ui.components.screenSides
import androidx.compose.ui.res.stringResource

// ── Sizes: the Console look's, chosen here ──

private val UpdUiBarHeight = 3.dp
private val UpdUiMarkSize = 8.dp
private val UpdUiInnerRoom = 12.dp
private val UpdUiGap = 10.dp
private val UpdUiTopRoom = 8.dp

/** How far up a swipe must go to put a step away: about a finger's width. */
private val UpdUiPutAwayDistance = 48.dp

/** The track's strength over whatever is behind it. */
private const val UpdUiTrackAlpha = 0.16f

// ── Words ──

/** The sentence for why an update stopped. */
@Composable
fun updateFailureText(f: UpdateFailure): String = stringResource(
    when (f) {
        UpdateFailure.Network -> R.string.update_fail_network
        UpdateFailure.Missing -> R.string.update_fail_missing
        UpdateFailure.Damaged -> R.string.update_fail_damaged
        UpdateFailure.OtherApp -> R.string.update_fail_other_app
        UpdateFailure.NotNewer -> R.string.update_fail_not_newer
        UpdateFailure.Storage -> R.string.update_fail_storage
        UpdateFailure.OtherKey -> R.string.update_fail_other_key
        UpdateFailure.Blocked -> R.string.update_fail_blocked
        UpdateFailure.Install -> R.string.update_fail_install
    },
)

/** The banner's step line, or null while idle. */
@Composable
private fun updUiStepLine(s: UpdateState): String? = when (s) {
    UpdateState.Idle -> null
    is UpdateState.Downloading -> stringResource(R.string.update_downloading)
    is UpdateState.Checking -> stringResource(R.string.update_checking)
    is UpdateState.NeedsPermission -> stringResource(R.string.update_permission)
    is UpdateState.Confirming ->
        stringResource(if (s.shown) R.string.update_confirming else R.string.update_ready)
    is UpdateState.Failed -> updateFailureText(s.failure)
}

/**
 * The whole percentage, rounded down. A hair of slack keeps a fraction that is a round percentage in Float (0.29f is
 * 28.999998… as a double) from dropping a point.
 */
private fun updUiPercent(f: Float): Int = floor(f * 100f + 1e-3f).toInt().coerceIn(0, 100)

@Composable
private fun updUiPercentText(f: Float): String = stringResource(R.string.update_percent, updUiPercent(f))

// ── The progress bar ──

/** A thin square-ended bar across the width it's given: the track, and [fraction] of it done from the left in [color]. */
@Composable
fun UpdateBar(fraction: Float?, modifier: Modifier = Modifier, color: Color = HN.accent) {
    val done = fraction?.takeIf { it > 0f }?.coerceAtMost(1f) ?: 0f
    Box(
        modifier
            .fillMaxWidth()
            .height(UpdUiBarHeight)
            .drawBehind {
                drawRect(HN.ink.copy(alpha = UpdUiTrackAlpha))
                if (done > 0f) drawRect(color, size = Size(size.width * done, size.height))
            },
    )
}

/** Heard as a polite progress bar at [value] in 0..1. */
private fun Modifier.updUiHeardProgress(value: Float): Modifier = semantics {
    progressBarRangeInfo = ProgressBarRangeInfo(value.takeUnless { it.isNaN() }?.coerceIn(0f, 1f) ?: 0f, 0f..1f)
    liveRegion = LiveRegionMode.Polite
}

// ── The banner ──

/** The kinds of step a swipe puts away; a step's fields (progress, failure) don't change its kind. */
private enum class UpdUiStepKind { Idle, Downloading, Checking, NeedsPermission, Confirming, Failed }

private val UpdateState.updUiKind: UpdUiStepKind
    get() = when (this) {
        UpdateState.Idle -> UpdUiStepKind.Idle
        is UpdateState.Downloading -> UpdUiStepKind.Downloading
        is UpdateState.Checking -> UpdUiStepKind.Checking
        is UpdateState.NeedsPermission -> UpdUiStepKind.NeedsPermission
        is UpdateState.Confirming -> UpdUiStepKind.Confirming
        is UpdateState.Failed -> UpdUiStepKind.Failed
    }

/** What the banner last showed, so it keeps showing it while it goes. Plain fields: only read while composing. */
private class UpdUiBannerMemory {
    var state: UpdateState? = null
    var target: AppUpdate? = null
}

/** The update's banner at the top centre of the screen it fills, while an update is under way and not put away. */
@Composable
fun UpdateBannerHost(covered: Boolean, modifier: Modifier = Modifier) {
    val state = AppUpdater.state
    val target = AppUpdater.target
    val kind = state.updUiKind
    // Put away for this kind only: the next kind of state starts with a fresh flag.
    var putAway by remember(kind) { mutableStateOf(false) }
    val memory = remember { UpdUiBannerMemory() }
    if (state !is UpdateState.Idle) memory.state = state
    if (target != null) memory.target = target
    val shownState = memory.state
    val shownTarget = memory.target
    val visible = state !is UpdateState.Idle && target != null && !covered && !putAway

    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
            enter = fadeIn(tween(Motion.DIALOG)) +
                slideInVertically(tween(Motion.REVEAL, easing = Motion.Expo)) { -it },
            exit = fadeOut(tween(Motion.DIALOG)) + slideOutVertically(tween(Motion.DIALOG)) { -it / 2 },
        ) {
            if (shownState != null && shownTarget != null) {
                key(shownState.updUiKind) {
                    UpdUiBannerBox(shownState, shownTarget, onPutAway = { if (it == kind) putAway = true })
                }
            }
        }
    }
}

@Composable
private fun UpdUiBannerBox(state: UpdateState, target: AppUpdate, onPutAway: (UpdUiStepKind) -> Unit) {
    val context = LocalContext.current
    val color = if (state is UpdateState.Failed) HN.amber else HN.accent
    val threshold = with(LocalDensity.current) { UpdUiPutAwayDistance.toPx() }
    val putAway by rememberUpdatedState(onPutAway)
    val current by rememberUpdatedState(state)
    var lift by remember { mutableFloatStateOf(0f) }
    val drag = rememberDraggableState { delta -> lift = (lift + delta).coerceAtMost(0f) }

    Box(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(top = UpdUiTopRoom)
            .screenSides()
            .offset { IntOffset(0, lift.roundToInt()) }
            .draggable(
                state = drag,
                orientation = Orientation.Vertical,
                onDragStopped = {
                    if (-lift >= threshold) {
                        val step = current
                        putAway(step.updUiKind)
                        if (step is UpdateState.Failed) AppUpdater.dismiss(context)
                    }
                    animate(lift, 0f, animationSpec = spring()) { v, _ -> lift = v }
                },
            )
            .background(HN.bg900.copy(alpha = 0.97f))
            .border(1.dp, color.copy(alpha = 0.5f))
            .padding(UpdUiInnerRoom),
    ) {
        UpdUiBannerInside(state, target, color, context)
    }
}

@Composable
private fun UpdUiBannerInside(state: UpdateState, target: AppUpdate, color: Color, context: Context) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UpdUiGap),
        ) {
            Box(Modifier.size(UpdUiMarkSize).background(color))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HText(
                        stringResource(if (state is UpdateState.Failed) R.string.update_failed else R.string.update_title),
                        style = Type.label,
                        color = color,
                        overflow = TextOverflow.Visible,
                    )
                    if (target.versionName.isNotBlank()) {
                        HText(target.versionName, style = Type.monoSmall, color = HN.inkDim, overflow = TextOverflow.Visible)
                    }
                }
                // Whole, as many lines as it takes: no line limit, nothing cut.
                updUiStepLine(state)?.let {
                    HText(it, style = Type.small, color = HN.ink, overflow = TextOverflow.Visible)
                }
            }
            UpdUiBannerEnd(state, target, context)
        }
        when (state) {
            is UpdateState.Downloading -> UpdUiBannerBar(state.fraction, state.fraction ?: 0f)
            is UpdateState.Checking -> UpdUiBannerBar(1f, 1f)
            else -> {}
        }
    }
}

@Composable
private fun UpdUiBannerBar(fraction: Float?, heard: Float) {
    Spacer(Modifier.height(UpdUiGap))
    UpdateBar(fraction, Modifier.fillMaxWidth().updUiHeardProgress(heard))
}

@Composable
private fun UpdUiBannerEnd(state: UpdateState, target: AppUpdate, context: Context) {
    when (state) {
        is UpdateState.Downloading -> state.fraction?.let {
            HText(updUiPercentText(it), style = Type.monoSmall, color = HN.accent, maxLines = 1, overflow = TextOverflow.Visible)
        }
        is UpdateState.NeedsPermission ->
            Button(stringResource(R.string.update_allow), { AppUpdater.allowInstalls(context) }, kind = ButtonKind.Main)
        is UpdateState.Confirming ->
            Button(stringResource(R.string.update_install), { AppUpdater.start(context, target) }, kind = ButtonKind.Main)
        is UpdateState.Failed ->
            Button(stringResource(R.string.try_again), { AppUpdater.start(context, target) })
        is UpdateState.Checking, UpdateState.Idle -> {}
    }
}

// ── The row in Settings → About ──

/** The offer of a newer app in Settings → About: its name, where it is, its button, and its bar while it works. */
@Composable
fun AboutUpdateRow(row: AboutUpdate, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val failed = row.step == AboutUpdate.Step.Failed
    val color = if (failed) HN.amber else HN.accent
    val name = row.versionName ?: stringResource(R.string.about_update_build, row.update.versionCode)
    val line: String? = when (row.step) {
        AboutUpdate.Step.Offered -> null
        AboutUpdate.Step.NeedsPermission -> stringResource(R.string.update_permission)
        AboutUpdate.Step.Downloading -> stringResource(R.string.update_downloading)
        AboutUpdate.Step.Checking -> stringResource(R.string.update_checking)
        AboutUpdate.Step.Confirming -> stringResource(R.string.update_ready)
        AboutUpdate.Step.Failed -> row.failure?.let { updateFailureText(it) }
    }
    val working = row.step == AboutUpdate.Step.Downloading || row.step == AboutUpdate.Step.Checking

    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UpdUiInnerRoom),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                HText(
                    stringResource(R.string.about_update_available, name),
                    style = Type.small,
                    color = color,
                    overflow = TextOverflow.Visible,
                )
                line?.let {
                    HText(it, style = Type.small, color = if (failed) HN.amber else HN.inkMuted, overflow = TextOverflow.Visible)
                }
            }
            when (row.action) {
                AboutUpdate.Action.Update -> Button(
                    stringResource(R.string.about_update_button), { AppUpdater.start(context, row.update) }, kind = ButtonKind.Main,
                )
                AboutUpdate.Action.Allow -> Button(
                    stringResource(R.string.update_allow), { AppUpdater.allowInstalls(context) }, kind = ButtonKind.Main,
                )
                AboutUpdate.Action.Install -> Button(
                    stringResource(R.string.update_install), { AppUpdater.start(context, row.update) }, kind = ButtonKind.Main,
                )
                AboutUpdate.Action.TryAgain -> Button(
                    stringResource(R.string.try_again), { AppUpdater.start(context, row.update) },
                )
                null -> if (row.step == AboutUpdate.Step.Downloading) row.fraction?.let {
                    HText(updUiPercentText(it), style = Type.monoSmall, color = HN.accent, maxLines = 1, overflow = TextOverflow.Visible)
                }
            }
        }
        if (working) {
            Spacer(Modifier.height(UpdUiGap))
            UpdateBar(row.fraction, Modifier.fillMaxWidth().updUiHeardProgress(row.fraction ?: 0f))
        }
    }
}
