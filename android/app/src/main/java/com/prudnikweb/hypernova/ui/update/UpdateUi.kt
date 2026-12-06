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
import com.prudnikweb.hypernova.data.AppOffer
import com.prudnikweb.hypernova.data.AppUpgrader
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import android.content.Context
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.theme.Easing
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.data.UpgradeTrouble
import com.prudnikweb.hypernova.data.UpgradeState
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
fun upgradeBreakdownText(f: UpgradeTrouble): String = stringResource(
    when (f) {
        UpgradeTrouble.Offline -> R.string.upgrade_snag_signal
        UpgradeTrouble.Absent -> R.string.upgrade_snag_absent
        UpgradeTrouble.Corrupt -> R.string.upgrade_snag_corrupt
        UpgradeTrouble.ForeignApp -> R.string.upgrade_snag_misc_app
        UpgradeTrouble.NotLater -> R.string.upgrade_snag_not_later
        UpgradeTrouble.NoRoom -> R.string.upgrade_snag_space
        UpgradeTrouble.ForeignKey -> R.string.upgrade_snag_misc_secret
        UpgradeTrouble.Forbidden -> R.string.upgrade_snag_stalled
        UpgradeTrouble.SetupBroke -> R.string.upgrade_snag_setup
    },
)

/** The banner's step line, or null while idle. */
@Composable
private fun updUiStepLine(s: UpgradeState): String? = when (s) {
    UpgradeState.Quiet -> null
    is UpgradeState.Fetching -> stringResource(R.string.upgrade_fetching)
    is UpgradeState.Verifying -> stringResource(R.string.upgrade_verifying)
    is UpgradeState.AwaitingLeave -> stringResource(R.string.upgrade_permission)
    is UpgradeState.AskingOwner ->
        stringResource(if (s.onScreen) R.string.upgrade_confirming else R.string.upgrade_primed)
    is UpgradeState.Broke -> upgradeBreakdownText(s.trouble)
}

/**
 * The whole percentage, rounded down. A hair of slack keeps a fraction that is a round percentage in Float (0.29f is
 * 28.999998… as a double) from dropping a point.
 */
private fun updUiPercent(f: Float): Int = floor(f * 100f + 1e-3f).toInt().coerceIn(0, 100)

@Composable
private fun updUiPercentText(f: Float): String = stringResource(R.string.upgrade_percent, updUiPercent(f))

// ── The progress bar ──

/** A thin square-ended bar across the width it's given: the track, and [fraction] of it done from the left in [color]. */
@Composable
fun UpgradeBar(fraction: Float?, modifier: Modifier = Modifier, color: Color = Hue.highlight) {
    val done = fraction?.takeIf { it > 0f }?.coerceAtMost(1f) ?: 0f
    Box(
        modifier
            .fillMaxWidth()
            .height(UpdUiBarHeight)
            .drawBehind {
                drawRect(Hue.text.copy(alpha = UpdUiTrackAlpha))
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

private val UpgradeState.updUiKind: UpdUiStepKind
    get() = when (this) {
        UpgradeState.Quiet -> UpdUiStepKind.Idle
        is UpgradeState.Fetching -> UpdUiStepKind.Downloading
        is UpgradeState.Verifying -> UpdUiStepKind.Checking
        is UpgradeState.AwaitingLeave -> UpdUiStepKind.NeedsPermission
        is UpgradeState.AskingOwner -> UpdUiStepKind.Confirming
        is UpgradeState.Broke -> UpdUiStepKind.Failed
    }

/** What the banner last showed, so it keeps showing it while it goes. Plain fields: only read while composing. */
private class UpdUiBannerMemory {
    var state: UpgradeState? = null
    var target: AppOffer? = null
}

/** The update's banner at the top centre of the screen it fills, while an update is under way and not put away. */
@Composable
fun UpgradeBannerHost(covered: Boolean, modifier: Modifier = Modifier) {
    val state = AppUpgrader.step
    val target = AppUpgrader.offer
    val kind = state.updUiKind
    // Put away for this kind only: the next kind of state starts with a fresh flag.
    var putAway by remember(kind) { mutableStateOf(false) }
    val memory = remember { UpdUiBannerMemory() }
    if (state !is UpgradeState.Quiet) memory.state = state
    if (target != null) memory.target = target
    val shownState = memory.state
    val shownTarget = memory.target
    val visible = state !is UpgradeState.Quiet && target != null && !covered && !putAway

    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
            enter = fadeIn(tween(Easing.POPUP)) +
                slideInVertically(tween(Easing.UNVEIL, easing = Easing.Swift)) { -it },
            exit = fadeOut(tween(Easing.POPUP)) + slideOutVertically(tween(Easing.POPUP)) { -it / 2 },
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
private fun UpdUiBannerBox(state: UpgradeState, target: AppOffer, onPutAway: (UpdUiStepKind) -> Unit) {
    val context = LocalContext.current
    val color = if (state is UpgradeState.Broke) Hue.caution else Hue.highlight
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
                        if (step is UpgradeState.Broke) AppUpgrader.setAside(context)
                    }
                    animate(lift, 0f, animationSpec = spring()) { v, _ -> lift = v }
                },
            )
            .background(Hue.ground900.copy(alpha = 0.97f))
            .border(1.dp, color.copy(alpha = 0.5f))
            .padding(UpdUiInnerRoom),
    ) {
        UpdUiBannerInside(state, target, color, context)
    }
}

@Composable
private fun UpdUiBannerInside(state: UpgradeState, target: AppOffer, color: Color, context: Context) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UpdUiGap),
        ) {
            Box(Modifier.size(UpdUiMarkSize).background(color))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Prose(
                        stringResource(if (state is UpgradeState.Broke) R.string.upgrade_broke else R.string.upgrade_heading),
                        style = Lettering.caption,
                        color = color,
                        overflow = TextOverflow.Visible,
                    )
                    if (target.release.isNotBlank()) {
                        Prose(target.release, style = Lettering.codeSmall, color = Hue.textDim, overflow = TextOverflow.Visible)
                    }
                }
                // Whole, as many lines as it takes: no line limit, nothing cut.
                updUiStepLine(state)?.let {
                    Prose(it, style = Lettering.fine, color = Hue.text, overflow = TextOverflow.Visible)
                }
            }
            UpdUiBannerEnd(state, target, context)
        }
        when (state) {
            is UpgradeState.Fetching -> UpdUiBannerBar(state.share, state.share ?: 0f)
            is UpgradeState.Verifying -> UpdUiBannerBar(1f, 1f)
            else -> {}
        }
    }
}

@Composable
private fun UpdUiBannerBar(fraction: Float?, heard: Float) {
    Spacer(Modifier.height(UpdUiGap))
    UpgradeBar(fraction, Modifier.fillMaxWidth().updUiHeardProgress(heard))
}

@Composable
private fun UpdUiBannerEnd(state: UpgradeState, target: AppOffer, context: Context) {
    when (state) {
        is UpgradeState.Fetching -> state.share?.let {
            Prose(updUiPercentText(it), style = Lettering.codeSmall, color = Hue.highlight, maxLines = 1, overflow = TextOverflow.Visible)
        }
        is UpgradeState.AwaitingLeave ->
            Button(stringResource(R.string.upgrade_let), { AppUpgrader.allowSideload(context) }, kind = ButtonKind.Main)
        is UpgradeState.AskingOwner ->
            Button(stringResource(R.string.upgrade_setup), { AppUpgrader.begin(context, target) }, kind = ButtonKind.Main)
        is UpgradeState.Broke ->
            Button(stringResource(R.string.redo_attempt), { AppUpgrader.begin(context, target) })
        is UpgradeState.Verifying, UpgradeState.Quiet -> {}
    }
}

// ── The row in Settings → About ──

/** The offer of a newer app in Settings → About: its name, where it is, its button, and its bar while it works. */
@Composable
fun AboutUpdateRow(row: AboutUpdate, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val failed = row.step == AboutUpdate.Step.Failed
    val color = if (failed) Hue.caution else Hue.highlight
    val name = row.versionName ?: stringResource(R.string.about_update_build, row.update.build)
    val line: String? = when (row.step) {
        AboutUpdate.Step.Offered -> null
        AboutUpdate.Step.NeedsPermission -> stringResource(R.string.upgrade_permission)
        AboutUpdate.Step.Downloading -> stringResource(R.string.upgrade_fetching)
        AboutUpdate.Step.Checking -> stringResource(R.string.upgrade_verifying)
        AboutUpdate.Step.Confirming -> stringResource(R.string.upgrade_primed)
        AboutUpdate.Step.Failed -> row.failure?.let { upgradeBreakdownText(it) }
    }
    val working = row.step == AboutUpdate.Step.Downloading || row.step == AboutUpdate.Step.Checking

    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UpdUiInnerRoom),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Prose(
                    stringResource(R.string.about_update_available, name),
                    style = Lettering.fine,
                    color = color,
                    overflow = TextOverflow.Visible,
                )
                line?.let {
                    Prose(it, style = Lettering.fine, color = if (failed) Hue.caution else Hue.textMuted, overflow = TextOverflow.Visible)
                }
            }
            when (row.action) {
                AboutUpdate.Action.Update -> Button(
                    stringResource(R.string.about_update_button), { AppUpgrader.begin(context, row.update) }, kind = ButtonKind.Main,
                )
                AboutUpdate.Action.Allow -> Button(
                    stringResource(R.string.upgrade_let), { AppUpgrader.allowSideload(context) }, kind = ButtonKind.Main,
                )
                AboutUpdate.Action.Install -> Button(
                    stringResource(R.string.upgrade_setup), { AppUpgrader.begin(context, row.update) }, kind = ButtonKind.Main,
                )
                AboutUpdate.Action.TryAgain -> Button(
                    stringResource(R.string.redo_attempt), { AppUpgrader.begin(context, row.update) },
                )
                null -> if (row.step == AboutUpdate.Step.Downloading) row.fraction?.let {
                    Prose(updUiPercentText(it), style = Lettering.codeSmall, color = Hue.highlight, maxLines = 1, overflow = TextOverflow.Visible)
                }
            }
        }
        if (working) {
            Spacer(Modifier.height(UpdUiGap))
            UpgradeBar(row.fraction, Modifier.fillMaxWidth().updUiHeardProgress(row.fraction ?: 0f))
        }
    }
}
