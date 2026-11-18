// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.update

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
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
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.AboutUpdate
import com.prudnikweb.hypernova.data.AppUpdate
import com.prudnikweb.hypernova.data.AppUpdater
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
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

// ── Words ──

/** The sentence for [f]. */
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

/** The step's line for the banner; null only for [UpdateState.Idle]. */
@Composable
private fun stepLine(s: UpdateState): String? = when (s) {
    UpdateState.Idle -> null
    is UpdateState.Downloading -> stringResource(R.string.update_downloading)
    is UpdateState.Checking -> stringResource(R.string.update_checking)
    is UpdateState.NeedsPermission -> stringResource(R.string.update_permission)
    is UpdateState.Confirming ->
        stringResource(if (s.shown) R.string.update_confirming else R.string.update_ready)
    is UpdateState.Failed -> updateFailureText(s.failure)
}

/** The whole percentage, rounded down, kept within 0..100. */
private fun wholePercent(fraction: Float): Int =
    floor(fraction.coerceIn(0f, 1f) * 100f).toInt().coerceIn(0, 100)

@Composable
private fun percentText(fraction: Float): String = stringResource(R.string.update_percent, wholePercent(fraction))

/** A polite live region heard as a progress bar at [progress] in 0..1. */
private fun Modifier.progressSemantics(progress: Float): Modifier = semantics {
    liveRegion = LiveRegionMode.Polite
    progressBarRangeInfo = ProgressBarRangeInfo(progress.coerceIn(0f, 1f), 0f..1f)
}

// ── The progress bar ──

private val BarHeight = 2.dp
private const val TRACK_ALPHA = 0.09f

/** The download as a hairline bar. [fraction] null: the size isn't known, so only the track. */
@Composable
fun UpdateBar(fraction: Float?, modifier: Modifier = Modifier, color: Color = HN.accent) {
    Box(
        modifier
            .fillMaxWidth()
            .height(BarHeight)
            .drawBehind {
                val radius = CornerRadius(size.height / 2f, size.height / 2f)
                drawRoundRect(color = HN.ink.copy(alpha = TRACK_ALPHA), cornerRadius = radius)
                if (fraction != null && fraction > 0f) {
                    drawRoundRect(
                        color = color,
                        size = Size(size.width * fraction.coerceAtMost(1f), size.height),
                        cornerRadius = radius,
                    )
                }
            },
    )
}

// ── The banner ──

/** The kind of a state, whatever its fields: what a swipe puts away. */
private enum class StepKind { Idle, Downloading, Checking, NeedsPermission, Confirming, Failed }

private fun kindOf(s: UpdateState): StepKind = when (s) {
    UpdateState.Idle -> StepKind.Idle
    is UpdateState.Downloading -> StepKind.Downloading
    is UpdateState.Checking -> StepKind.Checking
    is UpdateState.NeedsPermission -> StepKind.NeedsPermission
    is UpdateState.Confirming -> StepKind.Confirming
    is UpdateState.Failed -> StepKind.Failed
}

private const val SWIPE_AWAY = 40f
private const val FILL_ALPHA = 0.97f
private const val BORDER_ALPHA = 0.35f
private val BannerShape = RoundedCornerShape(18.dp)

/** The banner over the app while an update is under way; [covered] while a notice's banner is showing in its place. */
@Composable
fun UpdateBannerHost(covered: Boolean, modifier: Modifier = Modifier) {
    val state = AppUpdater.state
    val target = AppUpdater.target
    val kind = kindOf(state)

    // Put away for this kind of state only; a new kind starts afresh.
    var putAway by remember(kind) { mutableStateOf(false) }

    // What the banner shows, kept while it goes.
    var shown by remember { mutableStateOf<Pair<UpdateState, AppUpdate>?>(null) }
    if (state != UpdateState.Idle && target != null && shown != (state to target)) shown = state to target

    val visible = state != UpdateState.Idle && target != null && !covered && !putAway

    val density = LocalDensity.current
    val statusBar = with(density) { WindowInsets.statusBars.getTop(density).toDp() }

    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.padding(top = statusBar + 8.dp).screenSides().fillMaxWidth(),
            enter = fadeIn(tween(Motion.DIALOG)) +
                slideInVertically(tween(Motion.REVEAL, easing = Motion.Expo)) { -it },
            exit = fadeOut(tween(Motion.DIALOG)) +
                slideOutVertically(tween(Motion.DIALOG)) { -it / 2 },
        ) {
            val (s, t) = shown ?: return@AnimatedVisibility
            UpdateBanner(
                state = s,
                target = t,
                onPutAway = { if (kindOf(s) == kind) putAway = true },
            )
        }
    }
}

@Composable
private fun UpdateBanner(state: UpdateState, target: AppUpdate, onPutAway: () -> Unit) {
    val context = LocalContext.current
    val failed = state is UpdateState.Failed
    val color = if (failed) HN.amber else HN.accent
    val kind = kindOf(state)

    val scope = rememberCoroutineScope()
    val drag = remember(kind) { Animatable(0f) }
    val latestPutAway by rememberUpdatedState(onPutAway)
    val latestContext by rememberUpdatedState(context)

    Column(
        Modifier
            .fillMaxWidth()
            .pointerInput(kind) {
                var total = 0f
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = {
                        if (total < -SWIPE_AWAY) {
                            latestPutAway()
                            if (failed) AppUpdater.dismiss(latestContext)
                        }
                        scope.launch { drag.animateTo(0f, spring()) }
                    },
                    onDragCancel = { scope.launch { drag.animateTo(0f, spring()) } },
                ) { change, amount ->
                    change.consume()
                    total += amount
                    val to = min(0f, total)
                    scope.launch { drag.snapTo(to) }
                }
            }
            .offset { IntOffset(0, drag.value.roundToInt()) }
            .clip(BannerShape)
            .background(HN.bg900.copy(alpha = FILL_ALPHA))
            .border(1.dp, color.copy(alpha = BORDER_ALPHA), BannerShape)
            .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HText(
                        stringResource(if (failed) R.string.update_failed else R.string.update_title).uppercase(),
                        style = Type.label,
                        color = color,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(8.dp))
                    HText(
                        target.versionName,
                        Modifier.weight(1f, fill = false),
                        style = Type.monoSmall,
                        color = HN.inkDim,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(3.dp))
                HText(
                    stepLine(state).orEmpty(),
                    style = Type.small,
                    color = HN.ink,
                    // CHANGE-1: words wrap whole, never cut: no line limit, no ellipsis.
                    maxLines = Int.MAX_VALUE,
                    overflow = TextOverflow.Visible,
                )
            }
            Spacer(Modifier.width(10.dp))
            when (state) {
                is UpdateState.Downloading -> state.fraction?.let {
                    HText(percentText(it), style = Type.monoSmall, color = HN.accent, maxLines = 1)
                }
                is UpdateState.NeedsPermission -> Button(
                    stringResource(R.string.update_allow),
                    onClick = { AppUpdater.allowInstalls(context) },
                    kind = ButtonKind.Main,
                )
                is UpdateState.Confirming -> Button(
                    stringResource(R.string.update_install),
                    onClick = { AppUpdater.start(context, target) },
                    kind = ButtonKind.Main,
                )
                is UpdateState.Failed -> Button(
                    stringResource(R.string.try_again),
                    onClick = { AppUpdater.start(context, target) },
                )
                is UpdateState.Checking, UpdateState.Idle -> Unit
            }
        }
        val bar: Pair<Float?, Float>? = when (state) {
            is UpdateState.Downloading -> state.fraction to (state.fraction ?: 0f)
            is UpdateState.Checking -> 1f to 1f
            else -> null
        }
        if (bar != null) {
            Spacer(Modifier.height(10.dp))
            UpdateBar(bar.first, Modifier.progressSemantics(bar.second))
        }
    }
}

// ── The row ──

/** Settings → About's row for an offered update. */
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

    Column(modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                HText(
                    stringResource(R.string.about_update_available, name),
                    style = Type.small,
                    color = color,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (line != null) {
                    Spacer(Modifier.height(2.dp))
                    HText(
                        line,
                        style = Type.small,
                        color = if (failed) HN.amber else HN.inkMuted,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            when (row.action) {
                AboutUpdate.Action.Update -> Button(
                    stringResource(R.string.about_update_button),
                    onClick = { AppUpdater.start(context, row.update) },
                    kind = ButtonKind.Main,
                )
                AboutUpdate.Action.Allow -> Button(
                    stringResource(R.string.update_allow),
                    onClick = { AppUpdater.allowInstalls(context) },
                    kind = ButtonKind.Main,
                )
                AboutUpdate.Action.Install -> Button(
                    stringResource(R.string.update_install),
                    onClick = { AppUpdater.start(context, row.update) },
                    kind = ButtonKind.Main,
                )
                AboutUpdate.Action.TryAgain -> Button(
                    stringResource(R.string.try_again),
                    onClick = { AppUpdater.start(context, row.update) },
                )
                null -> if (row.step == AboutUpdate.Step.Downloading) {
                    row.fraction?.let {
                        HText(percentText(it), style = Type.monoSmall, color = HN.accent, maxLines = 1)
                    }
                }
            }
        }
        if (working) {
            Spacer(Modifier.height(8.dp))
            UpdateBar(row.fraction, Modifier.progressSemantics(row.fraction ?: 0f))
        }
    }
}
