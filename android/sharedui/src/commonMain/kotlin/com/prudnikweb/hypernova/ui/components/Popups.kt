package com.prudnikweb.hypernova.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.console.strong
import com.prudnikweb.hypernova.ui.console.title
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.theme.Easing
import com.prudnikweb.hypernova.ui.theme.PopupGround
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.theme.popupConsoleLook
import com.prudnikweb.hypernova.ui.platform.stringResource

/** One of a dialog's buttons: its [label], what a tap does ([onPress]), its [look] of [Capsule], and whether it's [active]. */
class SheetButton(val label: String, val onPress: () -> Unit, val look: CapsuleKind = CapsuleKind.Neutral, val active: Boolean = true)

/**
 * The app's message of the moment, for a pop-up to draw on its own card (its window covers the app's): [text] gives the
 * words now, or null when there are none; [dismiss] puts the message away.
 */
class ToastNow(val text: () -> String?, val dismiss: () -> Unit)

/** The [ToastNow] the app provides to its pop-ups; null where nothing provides one, and then no toast is drawn. */
val LocalToastNow: ProvidableCompositionLocal<ToastNow?> = staticCompositionLocalOf { null }

/**
 * A choice put to the owner, on the system's pop-up window: [eyebrow] (in [tint], else quiet), [title] (a heading),
 * [line], [body], then, with [more], a [ExtraToggle] named [moreLabel] (else the app's "More") that shows and hides more's
 * content, and last the buttons in one row, [secondary] then [primary], sharing the width. The window is named [eyebrow]
 * (else [title]); its scrim is warmed with [tint] only when [warm]; [tint] also colours the card's outline. [modifier]
 * applies to the card. Dismissing the window, or pulling the card down, calls [onDismiss].
 */
@Composable
fun FrostedDialog(
    onDismiss: () -> Unit, title: String, primary: SheetButton, modifier: Modifier = Modifier,
    eyebrow: String? = null, line: String? = null, secondary: SheetButton? = null, tint: Color? = null, warm: Boolean = false,
    moreLabel: String? = null, more: (@Composable ColumnScope.() -> Unit)? = null, body: (@Composable ColumnScope.() -> Unit)? = null,
) {
    SharedUi.platform.overlays.Window(onDismiss, eyebrow ?: title, if (warm) tint else null) { shown ->
        CompositionLocalProvider(LocalConsole provides popupConsoleLook()) {
            PopupCard(
                shown = shown, onDismiss = onDismiss, edge = tint, modifier = modifier, height = null, scroll = true,
                most = DialogMost,
                room = PaddingValues(start = CardSides, end = CardSides, top = 24.dp, bottom = 20.dp),
            ) {
                DialogWords(title, eyebrow, line, tint)
                if (body != null) {
                    Spacer(Modifier.height(14.dp))
                    body()
                }
                if (more != null) {
                    MoreSection(moreLabel ?: stringResource(Str.extra), more)
                }
                Spacer(Modifier.height(if (more != null) 12.dp else 20.dp))
                DialogButtons(primary, secondary)
            }
        }
    }
}

/** The dialog's eyebrow, title and line. */
@Composable
private fun DialogWords(title: String, eyebrow: String?, line: String?, tint: Color?) {
    val look = kitLook()
    if (eyebrow != null) {
        BasicText(AnnotatedString(eyebrow), style = look.strong.copy(color = tint ?: look.muted), softWrap = true)
        Spacer(Modifier.height(6.dp))
    }
    BasicText(
        AnnotatedString(title),
        Modifier.fillMaxWidth().semantics { heading() },
        style = look.title.copy(color = look.ink),
        softWrap = true,
    )
    if (line != null) {
        Spacer(Modifier.height(6.dp))
        BasicText(AnnotatedString(line), Modifier.fillMaxWidth(), style = look.body.copy(color = look.muted), softWrap = true)
    }
}

/** The toggle and, while open, more's content, expanding and fading in. Closed at first; kept across a configuration change. */
@Composable
private fun ColumnScope.MoreSection(label: String, more: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val reduced = LocalMovement.current.subdued
    ExtraToggle(label, open) { open = !open }
    AnimatedVisibility(
        visible = open,
        enter = expandVertically(sizeSpec(reduced)) + fadeIn(fadeSpec(reduced)),
        exit = shrinkVertically(sizeSpec(reduced)) + fadeOut(fadeSpec(reduced)),
    ) {
        Column(Modifier.fillMaxWidth()) { more() }
    }
}

private fun fadeSpec(reduced: Boolean): FiniteAnimationSpec<Float> = if (reduced) snap() else tween(Easing.POPUP, easing = Easing.Swift)

private fun sizeSpec(reduced: Boolean): FiniteAnimationSpec<IntSize> =
    if (reduced) snap() else tween(Easing.POPUP, easing = Easing.Swift)

/** The buttons in one row: [secondary] then [primary], equal shares, as tall as the tallest, 12dp apart. */
@Composable
private fun DialogButtons(primary: SheetButton, secondary: SheetButton?) {
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        for (b in listOfNotNull(secondary, primary)) {
            Capsule(b.label, b.onPress, Modifier.weight(1f).fillMaxHeight(), kind = b.look, enabled = b.active)
        }
    }
}

/**
 * The switch for details kept out of the way: [label] small and bold in the accent's dim shade, then a small chevron
 * pointing down while [open] and to the end while closed, turning between them. One 48dp-tall button; a tap calls
 * [onClick]. No ripple.
 */
@Composable
fun ExtraToggle(label: String, open: Boolean, onClick: () -> Unit) {
    val look = kitLook()
    val reduced = LocalMovement.current.subdued
    val turn by animateFloatAsState(if (open) 90f else 0f, if (reduced) snap() else tween(Easing.POPUP, easing = Easing.Swift))
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Row(
        Modifier
            .padding(top = 4.dp)
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(AnnotatedString(label), Modifier.weight(1f, fill = false), style = look.strong.copy(color = Hue.highlightDim), softWrap = true)
        Spacer(Modifier.width(6.dp))
        Emblem(
            Mark.Caret,
            Modifier.graphicsLayer { rotationZ = if (rtl) 180f - turn else turn },
            size = 10.dp,
            color = Hue.highlightDim,
        )
    }
}

/**
 * A picker, a menu or a small form on the same card as a dialog, untinted: a small handle centred at the top, then
 * [content] in a column. The window is named [title] (the content brings its own heading). With [height] the card is
 * exactly that tall (the window's room permitting), else it fits its content up to the full height the window offers,
 * held to a comfortable most on a tall window. With [scroll] the card's column scrolls; without
 * it the content scrolls itself (a lazy list) and the card's foot has no extra room. Pulling it down calls [onDismiss].
 */
@Composable
fun FrostedSheet(
    title: String, onDismiss: () -> Unit, height: Dp? = null, scroll: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    SharedUi.platform.overlays.Window(onDismiss, title, null) { shown ->
        CompositionLocalProvider(LocalConsole provides popupConsoleLook()) {
            PopupCard(
                shown = shown, onDismiss = onDismiss, edge = null, modifier = Modifier, height = height, scroll = scroll,
                most = SheetMost,
                room = PaddingValues(start = CardSides, end = CardSides, top = 0.dp, bottom = if (scroll) 20.dp else 0.dp),
                top = { SheetHandle() },
                content = content,
            )
        }
    }
}

/** The card's room inside at its sides. */
private val CardSides = 16.dp

/** The most a sheet's card is ever as tall as, on a tall window; past it the content scrolls. */
private val SheetMost = 640.dp

/** The most a dialog's card is ever as tall as, on a tall window; past it the content scrolls. */
private val DialogMost = 720.dp

/** The sheet's handle: a short square bar in ink at a fifth, centred. */
@Composable
private fun ColumnScope.SheetHandle() {
    val look = kitLook()
    Box(
        Modifier
            .align(Alignment.CenterHorizontally)
            .padding(top = 10.dp, bottom = 12.dp)
            .size(width = 36.dp, height = 4.dp)
            .background(look.ink.copy(alpha = look.ink.alpha * 0.2f)),
    )
}

/**
 * The card every pop-up stands on, inside the window: on the side margin, at most a reading width and centred, as tall
 * as its content up to the full height the window offers it and never past [most] (or exactly [height]), solid, with a 1dp outline ([edge] at 55% when given). It arrives when [shown], follows
 * a pull down and goes ([onDismiss]) or springs back on release, and carries the toast above its top edge.
 */
@Composable
private fun PopupCard(
    shown: Boolean, onDismiss: () -> Unit, edge: Color?, modifier: Modifier, height: Dp?, scroll: Boolean,
    most: Dp, room: PaddingValues, top: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val look = kitLook()
    val reduced = LocalMovement.current.subdued
    val density = LocalDensity.current
    val dismissNow = rememberUpdatedState(onDismiss)
    val pull = remember { CardPull() }
    pull.reduced = reduced
    pull.distance = with(density) { 96.dp.toPx() }
    pull.flick = with(density) { 1000.dp.toPx() }
    pull.dismiss = { dismissNow.value() }
    val arrival by animateFloatAsState(if (shown) 1f else 0f, if (reduced) snap() else tween(Easing.UNVEIL, easing = Easing.Swift))
    val fade by animateFloatAsState(if (shown) 1f else 0f, if (reduced) snap() else tween(Easing.POPUP, easing = Easing.Swift))
    val rise = with(density) { 24.dp.toPx() }
    val outline = if (edge != null) edge.copy(alpha = edge.alpha * 0.55f) else look.line
    val dragState = rememberDraggableState { delta -> pull.drag(delta) }

    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val tallest = if (constraints.hasBoundedHeight) minOf(maxHeight, most) else most
        CardWithToast(
            modifier = Modifier
                .screenSides()
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    alpha = fade
                    translationY = (1f - arrival) * rise + pull.offset
                    val s = 0.97f + 0.03f * arrival
                    scaleX = s
                    scaleY = s
                    transformOrigin = TransformOrigin(0.5f, 0f)
                },
            card = {
                Column(
                    Modifier
                        .keepTaps()
                        .then(modifier)
                        .fillMaxWidth()
                        .then(
                            when {
                                height != null -> Modifier.height(height)
                                else -> Modifier.heightIn(max = tallest)
                            },
                        )
                        .background(PopupGround)
                        .border(1.dp, outline)
                        .onSizeChanged { pull.cardHeight = it.height }
                        .nestedScroll(pull.connection)
                        .draggable(
                            state = dragState,
                            orientation = Orientation.Vertical,
                            onDragStopped = { velocity -> pull.release(velocity) },
                        ),
                ) {
                    top?.invoke(this)
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .then(if (height != null) Modifier.weight(1f) else Modifier)
                            .then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                            .padding(room),
                        content = content,
                    )
                }
            },
            toast = { CardToast(reduced) },
        )
    }
}

/** The card at its place and the toast just above its top edge, overlapping it by 6dp; the toast takes no room. */
@Composable
private fun CardWithToast(modifier: Modifier, card: @Composable () -> Unit, toast: @Composable () -> Unit) {
    Layout(modifier = modifier, content = { card(); Box { toast() } }) { ms, constraints ->
        val cardP = ms[0].measure(constraints.copy(minHeight = 0))
        val toastP = ms[1].measure(Constraints(maxWidth = cardP.width))
        val overlap = 6.dp.roundToPx()
        layout(cardP.width, cardP.height) {
            cardP.placeRelative(0, 0)
            if (toastP.height > 0) toastP.placeRelative(0, overlap - toastP.height)
        }
    }
}

/** The app's message of the moment on a small dark box; a tap dismisses it. It fades, keeping its words as it goes. */
@Composable
private fun CardToast(reduced: Boolean) {
    val toast = LocalToastNow.current ?: return
    val look = kitLook()
    val words = toast.text()
    val last = remember { arrayOfNulls<String>(1) }
    if (words != null) last[0] = words
    AnimatedVisibility(visible = words != null, enter = fadeIn(fadeSpec(reduced)), exit = fadeOut(fadeSpec(reduced))) {
        Box(
            Modifier
                .heightIn(min = 48.dp)
                .background(Hue.ground900)
                .border(1.dp, look.line)
                .clickable(remember { MutableInteractionSource() }, indication = null) { toast.dismiss() }
                .semantics { liveRegion = LiveRegionMode.Polite }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicText(AnnotatedString(words ?: last[0] ?: ""), style = look.body.copy(color = look.ink), softWrap = true)
        }
    }
}

/**
 * A tap on the card itself stops there: lifts the card's own parts haven't used are used up here, so they never reach
 * the scrim behind and close the window.
 */
private fun Modifier.keepTaps(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        do {
            val event = awaitPointerEvent()
            event.changes.forEach { if (it.changedToUp()) it.consume() }
        } while (event.changes.any { it.pressed })
    }
}

/** How far the card is pulled down, and what a release does: past [distance] or faster than [flick] it goes. */
private class CardPull {
    var offset by mutableFloatStateOf(0f)
    var cardHeight = 0
    var reduced = false
    var distance = 0f
    var flick = 0f
    var dismiss: () -> Unit = {}
    private var settling = false

    /** Moves the card by [delta] (never above its place); returns how much of it was used. */
    fun drag(delta: Float): Float {
        if (settling) return 0f
        val before = offset
        offset = (offset + delta).coerceAtLeast(0f)
        return offset - before
    }

    /** The finger let go at [velocity] (downward positive). */
    suspend fun release(velocity: Float) {
        if (settling || offset <= 0f) return
        settling = true
        try {
            if (offset >= distance || velocity >= flick) {
                if (!reduced) {
                    animate(offset, offset + maxOf(cardHeight.toFloat(), distance) * 1.2f, animationSpec = tween(Easing.QUICK)) { v, _ ->
                        offset = v
                    }
                }
                dismiss()
                offset = 0f
            } else if (reduced) {
                offset = 0f
            } else {
                animate(offset, 0f, animationSpec = tween(Easing.POPUP, easing = Easing.Swift)) { v, _ -> offset = v }
            }
        } finally {
            settling = false
        }
    }

    /** Takes a list's overscroll downward as the pull, and gives the pull back first when dragged up again. */
    val connection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
            if (available.y < 0f && offset > 0f && source == NestedScrollSource.UserInput) Offset(0f, drag(available.y)) else Offset.Zero

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
            if (available.y > 0f && source == NestedScrollSource.UserInput) Offset(0f, drag(available.y)) else Offset.Zero

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (offset <= 0f) return Velocity.Zero
            release(available.y)
            return available
        }
    }
}

/**
 * A desktop pane's floating card outside the pop-up windows: drawn behind what it's on, a square solid fill of the page's
 * colour and a 1dp outline halfway between the hairline and the strong line, or in [tint] at half strength when given.
 * It doesn't change the size of what it's on. [radius] has no effect (the card is square).
 */
internal fun Modifier.popupFrost(tint: Color?, radius: Dp = 28.dp): Modifier = drawBehind {
    drawRect(Hue.ground)
    val stroke = 1.dp.toPx()
    val edge = if (tint != null) tint.copy(alpha = tint.alpha * 0.5f) else lerp(Hue.rule, Hue.ruleStrong, 0.5f)
    drawRect(
        edge,
        topLeft = Offset(stroke / 2f, stroke / 2f),
        size = Size((size.width - stroke).coerceAtLeast(0f), (size.height - stroke).coerceAtLeast(0f)),
        style = Stroke(stroke),
    )
}
