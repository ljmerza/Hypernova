package com.prudnikweb.hypernova.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.ui.theme.PopupGround
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.theme.popupConsoleLook
import com.prudnikweb.hypernova.ui.platform.stringResource

/**
 * One of a [GlassDialog]'s buttons: its words [text], what a press does ([onClick]), how it's drawn ([kind]) and whether
 * it can be pressed now ([enabled]).
 */
class DialogButton(val text: String, val onClick: () -> Unit, val kind: PillKind = PillKind.Outline, val enabled: Boolean = true)

/**
 * A choice put to the user, as the floating card near the bottom of the screen, in reach of the thumb: an optional
 * [eyebrow] over the [title], an optional [line] of explanation, an optional [body], details kept behind a More toggle
 * ([more], named [moreLabel]), then the [secondary] and [primary] buttons side by side. [tint] colours the eyebrow and
 * the card's outline; [warm] also warms the window's scrim with it. Tapping outside, Back, or pulling the card down calls
 * [onDismiss].
 */
@Composable
fun GlassDialog(
    onDismiss: () -> Unit,
    title: String,
    primary: DialogButton,
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    line: String? = null,
    secondary: DialogButton? = null,
    tint: Color? = null,
    warm: Boolean = false,
    moreLabel: String? = null,
    more: (@Composable ColumnScope.() -> Unit)? = null,
    body: (@Composable ColumnScope.() -> Unit)? = null,
) {
    PopFloating(onDismiss, eyebrow ?: title, if (warm) tint else null) { pull ->
        Column(
            modifier
                .screenSides()
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .heightIn(max = 720.dp)
                .then(pull)
                .background(PopupGround)
                .border(1.dp, popOutline(tint))
                .pointerInput(Unit) { detectTapGestures { } }
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 16.dp),
        ) {
            if (eyebrow != null) {
                HText(eyebrow, style = Type.label, color = tint ?: HN.inkMuted)
                Spacer(Modifier.height(10.dp))
            }
            HText(title, style = Type.title, color = HN.ink, modifier = Modifier.semantics { heading() })
            if (line != null) {
                Spacer(Modifier.height(8.dp))
                HText(line, style = Type.body, color = HN.inkMuted)
            }
            if (body != null) {
                Spacer(Modifier.height(16.dp))
                body()
            }
            if (more != null) {
                var open by rememberSaveable { mutableStateOf(false) }
                MoreToggle(moreLabel ?: stringResource(Str.more), open) { open = !open }
                AnimatedVisibility(
                    open,
                    enter = fadeIn(tween(Motion.DIALOG)) + expandVertically(tween(Motion.DIALOG)),
                    exit = fadeOut(tween(Motion.FAST)) + shrinkVertically(tween(Motion.DIALOG)),
                ) {
                    Column(Modifier.padding(top = 2.dp, bottom = 4.dp)) { more() }
                }
            }
            Spacer(Modifier.height(if (more != null) 14.dp else 22.dp))
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                for (button in listOfNotNull(secondary, primary)) {
                    Pill(
                        button.text, button.onClick, Modifier.weight(1f).fillMaxHeight(),
                        kind = button.kind, height = 48.dp, enabled = button.enabled,
                    )
                }
            }
        }
    }
}

/**
 * "More" (or [label]) with a chevron that turns down while [open]: the switch for details a card keeps out of the way.
 * [onClick] toggles it.
 */
@Composable
fun MoreToggle(label: String, open: Boolean, onClick: () -> Unit) {
    val turn by animateFloatAsState(if (open) 90f else 0f, tween(Motion.DIALOG))
    Row(
        Modifier
            .padding(top = 6.dp)
            .heightIn(min = 44.dp)
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HText(label, style = Type.small.copy(fontWeight = FontWeight(600)), color = HN.accentDim)
        Spacer(Modifier.width(6.dp))
        Icon(Glyph.Chevron, Modifier.rotate(turn), size = 11.dp, color = HN.accentDim)
    }
}

/**
 * A sheet (a picker, a menu, a small form) as the same floating card as a dialog, with a handle on top. [content] brings
 * its own title; [title] only names the window to a screen reader. [height] fixes the card's height (else it fits its
 * content, up to a limit); with [scroll] false the content scrolls by itself (a lazy list). Tapping outside, Back, or
 * pulling the card down calls [onDismiss].
 */
@Composable
fun GlassSheet(
    title: String,
    onDismiss: () -> Unit,
    height: Dp? = null,
    scroll: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    PopFloating(onDismiss, title, null) { pull ->
        Column(
            Modifier
                .screenSides()
                .widthIn(max = 600.dp)
                .fillMaxWidth()
                .then(if (height != null) Modifier.height(height) else Modifier.heightIn(max = 640.dp))
                .then(pull)
                .background(PopupGround)
                .border(1.dp, popOutline(null))
                .pointerInput(Unit) { detectTapGestures { } }
                .then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = if (scroll) 16.dp else 0.dp),
        ) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp, 4.dp).background(HN.ink.copy(alpha = 0.22f)))
            }
            Spacer(Modifier.height(14.dp))
            content()
        }
    }
}

/**
 * The app's own message of the moment, for a pop-up to draw again on its card (the window covers the app's own):
 * [text] gives the message now, or null when there is none; [dismiss] puts it away.
 */
class ToastNow(val text: () -> String?, val dismiss: () -> Unit)

/** The app's message for pop-ups to show on their cards; null (no toast) where nothing provides it. */
val LocalToastNow: ProvidableCompositionLocal<ToastNow?> = staticCompositionLocalOf { null }

/**
 * The older look's glass behind a pop-up (still used by a few phone parts): rounded by [radius], a dark body, a wash of
 * [tint] from the top where there is one, and a lit edge.
 */
internal fun Modifier.popupGlass(tint: Color?, radius: Dp = 28.dp): Modifier =
    clip(RoundedCornerShape(radius)).drawWithCache {
        val r = radius.toPx()
        val sw = 1.dp.toPx()
        val body = Brush.verticalGradient(
            listOf(lerp(HN.bg800, HN.ink, 0.06f).copy(alpha = 0.93f), HN.bg900.copy(alpha = 0.95f)),
        )
        val wash = tint?.let { Brush.verticalGradient(0f to it.copy(alpha = 0.07f), 0.45f to it.copy(alpha = 0f)) }
        val e = tint ?: HN.ink
        val edge = Brush.verticalGradient(
            0f to e.copy(alpha = if (tint != null) 0.5f else 0.24f),
            0.35f to e.copy(alpha = 0f),
            1f to HN.ink.copy(alpha = 0.06f),
        )
        val inset = Offset(sw / 2f, sw / 2f)
        val inner = Size(size.width - sw, size.height - sw)
        val innerRadius = CornerRadius(r - sw / 2f)
        onDrawBehind {
            drawRoundRect(body, cornerRadius = CornerRadius(r))
            if (wash != null) drawRoundRect(wash, cornerRadius = CornerRadius(r))
            drawRoundRect(HN.ink.copy(alpha = 0.07f), topLeft = inset, size = inner, cornerRadius = innerRadius, style = Stroke(sw))
            drawRoundRect(edge, topLeft = inset, size = inner, cornerRadius = innerRadius, style = Stroke(sw))
        }
    }

// ---- What every card shares: the window, the Console look, the arrival, the toast, and the pull down to put away.

/** The card's outline: the tint at 55%, else the Console look's line, else the strong line. */
@Composable
private fun popOutline(tint: Color?): Color = tint?.copy(alpha = 0.55f) ?: LocalConsole.current?.line ?: HN.lineStrong

/** The card in its system's window, with the Console look, its arrival and the toast over it. [card] gets the pull's modifiers. */
@Composable
private fun PopFloating(onDismiss: () -> Unit, pane: String, tint: Color?, card: @Composable (pull: Modifier) -> Unit) {
    SharedUi.platform.overlays.Window(onDismiss, pane, tint) { shown ->
        CompositionLocalProvider(LocalConsole provides popupConsoleLook()) {
            val reduced = LocalMotion.current.reduced
            val pull = popPullModifier(onDismiss)
            Box(contentAlignment = Alignment.TopCenter) {
                AnimatedVisibility(
                    shown,
                    enter = if (reduced) EnterTransition.None else
                        fadeIn(tween(Motion.DIALOG)) +
                            slideInVertically(tween(Motion.REVEAL, easing = Motion.Expo)) { it / 4 } +
                            scaleIn(tween(Motion.REVEAL, easing = Motion.Expo), initialScale = 0.96f),
                ) {
                    card(pull)
                }
                PopToast()
            }
        }
    }
}

/** The toast on a card's top edge, while [LocalToastNow] has a message; it keeps its last words to fade out with. */
@Composable
private fun PopToast() {
    val toast = LocalToastNow.current ?: return
    val reduced = LocalMotion.current.reduced
    val now = toast.text()
    val kept = remember { arrayOf("") }
    if (now != null) kept[0] = now
    val words = kept[0]
    val line = LocalConsole.current?.line ?: HN.lineStrong
    AnimatedVisibility(
        now != null,
        enter = if (reduced) EnterTransition.None else fadeIn(tween(Motion.DIALOG)),
        exit = if (reduced) ExitTransition.None else fadeOut(tween(Motion.DIALOG)),
    ) {
        Box(
            Modifier
                .screenSides()
                .offset(y = (-24).dp)
                .background(HN.bg900)
                .border(1.dp, line)
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = toast.dismiss)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            HText(words, style = Type.small, color = HN.ink)
        }
    }
}

/** How far a card is pulled down (px, never below 0), how fast, and letting go. */
private class PopPull(
    private val scope: CoroutineScope,
    private val away: Float,
    private val flick: Float,
    private val reduced: () -> Boolean,
    private val dismiss: () -> Unit,
) {
    val pull = Animatable(0f)
    var speed = 0f

    /** Sets the pull at once (never below 0). */
    fun set(to: Float) {
        val v = max(0f, to)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { pull.snapTo(v) }
    }

    /** Lets go at [velocity] px a second: goes past away or on a flick, else springs back. */
    fun letGo(velocity: Float) {
        if (pull.value == 0f) return
        scope.launch {
            if (pull.value > away || velocity > flick) {
                if (!reduced()) pull.animateTo(pull.value + 2 * away, tween(Motion.FAST))
                dismiss()
                pull.snapTo(0f)
            } else if (reduced()) {
                pull.snapTo(0f)
            } else {
                pull.animateTo(0f, tween(Motion.DIALOG))
            }
        }
    }

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput || available.y >= 0f) return Offset.Zero
            val now = pull.value
            if (now <= 0f) return Offset.Zero
            val take = min(-available.y, now)
            set(now - take)
            return Offset(0f, -take)
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
            set(pull.value + available.y)
            return Offset(0f, available.y)
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (pull.value <= 0f) return Velocity.Zero
            letGo(available.y)
            return available
        }
    }
}

/** The pull's modifiers, in order: the offset, the nested scroll, the drag on the card itself. */
@Composable
private fun popPullModifier(onDismiss: () -> Unit): Modifier {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val reduced = rememberUpdatedState(LocalMotion.current.reduced)
    val latest = rememberUpdatedState(onDismiss)
    val state = remember(scope, density) {
        with(density) {
            PopPull(scope, 96.dp.toPx(), 900.dp.toPx(), { reduced.value }, { latest.value() })
        }
    }
    return Modifier
        .offset { IntOffset(0, state.pull.value.roundToInt()) }
        .nestedScroll(state.connection)
        .pointerInput(state) {
            detectVerticalDragGestures(
                onDragStart = { state.speed = 0f },
                onDragEnd = { state.letGo(state.speed) },
                onDragCancel = { state.letGo(0f) },
            ) { change, amount ->
                change.consume()
                val ms = max(1L, change.uptimeMillis - change.previousUptimeMillis)
                state.speed = amount / ms * 1000f
                state.set(state.pull.value + amount)
            }
        }
}
