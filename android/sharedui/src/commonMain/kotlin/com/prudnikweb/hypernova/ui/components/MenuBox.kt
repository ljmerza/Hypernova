package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose
import kotlin.math.roundToInt

/*
 * The desktop's menu: a small box at the pointer or under a button, the one way every box of the desktop opens (the filter, the sort, the usage,
 * the session menu). Where a menu is a sheet (the phone, `UiInput.menusAtPointer` false) nothing here is used. docs/DESIGN.md, "Menu box".
 */

/** Marks the card of a menu box ([MenuBox]), for tests and tools that look for one. A screen reader never reads it. */
val IsMenuBox = SemanticsPropertyKey<Unit>("IsMenuBox")
var SemanticsPropertyReceiver.isMenuBox: Unit by IsMenuBox

/** Where a box opens, in the window's pixels. */
sealed interface MenuAnchor {
    /** At a point: the pointer. It turns to the other side of it where there's no room. */
    data class Point(val at: Offset) : MenuAnchor
    /** Under [rect], starting where it does (ending where it does, with [end]); above it where there's no room under. */
    data class Under(val rect: Rect, val end: Boolean = false) : MenuAnchor
    /** On [rect]: the box starts where it does, so what stands there is where the box is. */
    data class On(val rect: Rect) : MenuAnchor
    /** Beside [rect], on its right, or its left where there's no room: a second list from a row. */
    data class Beside(val rect: Rect) : MenuAnchor
}

/** A second list beside the box's, from the row at [row] (in the window), [width] wide. [onBack] is Escape and the Left key in it. */
class MenuSide(val row: Rect, val width: Dp, val onBack: () -> Unit, val content: @Composable ColumnScope.(inPlace: Boolean) -> Unit)

/** The width of a box that says nothing else. */
val MenuWidth = 260.dp
private val EDGE = 8.dp
private val GAP = 4.dp
private val ROW_HEIGHT = 32.dp

/** Where a box [size] goes in a window [win] for [anchor], at least [margin] from every edge. */
internal fun menuSpot(anchor: MenuAnchor, size: IntSize, win: IntSize, margin: Int, gap: Int): IntOffset {
    val w = size.width
    val h = size.height
    var x: Int
    var y: Int
    when (anchor) {
        is MenuAnchor.Point -> {
            x = anchor.at.x.roundToInt()
            y = anchor.at.y.roundToInt()
            if (x + w > win.width - margin) x -= w
            if (y + h > win.height - margin) y -= h
        }
        is MenuAnchor.Under -> {
            val r = anchor.rect
            x = (if (anchor.end) r.right - w else r.left).roundToInt()
            y = r.bottom.roundToInt() + gap
            if (y + h > win.height - margin && r.top - gap - h >= margin) y = r.top.roundToInt() - gap - h
        }
        is MenuAnchor.On -> {
            x = anchor.rect.left.roundToInt()
            y = anchor.rect.top.roundToInt()
        }
        is MenuAnchor.Beside -> {
            val r = anchor.rect
            x = r.right.roundToInt() + gap
            if (x + w > win.width - margin) x = r.left.roundToInt() - gap - w
            y = r.top.roundToInt()
        }
    }
    return IntOffset(x.coerceIn(margin, (win.width - w - margin).coerceAtLeast(margin)), y.coerceIn(margin, (win.height - h - margin).coerceAtLeast(margin)))
}

/** The most a card may be tall at [anchor] in a window [win]: under a button, the room that's under it or above it, whichever is more; else the window less its margins. */
internal fun menuRoom(anchor: MenuAnchor, win: IntSize, margin: Int, gap: Int): Int {
    val whole = (win.height - 2 * margin).coerceAtLeast(0)
    if (anchor !is MenuAnchor.Under) return whole
    val below = win.height - anchor.rect.bottom.roundToInt() - gap - margin
    val above = anchor.rect.top.roundToInt() - gap - margin
    return maxOf(below, above).coerceIn(minOf(whole, 120), whole)
}

/** The height a box has at its anchor, for what's in it that sizes itself by it (the filter's list of projects). */
val LocalMenuRoom = compositionLocalOf { 600.dp }

/** True inside a menu box: what draws its own head or list can lay itself out as the box's (side margins, rows), not as a sheet's. */
val LocalInMenuBox = compositionLocalOf { false }

/** The side margin of what isn't a row inside a menu box (a head, a note): a [MenuRow]'s own, so its edges line up with the rows'. */
val MenuSideMargin = 10.dp

private object Scrim

/**
 * A box over the window at [anchor]: the card is the app's own square, quiet one, as tall as its [content] and no taller than the window (past that it scrolls),
 * [width] wide. A click outside puts it away ([onDismiss]) unless [onOutside] takes it (true), and Escape calls [onEscape]. Up and Down walk it; Enter or Space
 * picks (what's in it is focusable and clickable); with [sideways] Left and Right walk it too. With [focusIn] the focus goes into the box and comes back to
 * where it was; without it (a mouse opened it) nothing takes the focus. [pane] names it to assistive tech. [modifier] is the card's (a test tag).
 * [side] is a second list from one of its rows: beside the box where the window has room, else in the box's place ([MenuSide.content] is told). With [scroll] false
 * what's in it scrolls by itself.
 */
@Composable
fun MenuBox(
    anchor: MenuAnchor,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    pane: String? = null,
    width: Dp = MenuWidth,
    focusIn: Boolean = true,
    sideways: Boolean = false,
    onOutside: (Offset) -> Boolean = { false },
    onEscape: () -> Unit = onDismiss,
    side: MenuSide? = null,
    scroll: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    SharedUi.platform.overlays.MenuLayer(focusable = focusIn, onEscape = { (side?.onBack ?: onEscape)() }) {
        BoxWithConstraints(Modifier.fillMaxSize().then(if (pane != null) Modifier.semantics { paneTitle = pane } else Modifier)) {
            val win = IntSize(constraints.maxWidth, constraints.maxHeight)
            val margin = with(density) { EDGE.roundToPx() }
            val gap = with(density) { GAP.roundToPx() }
            val first = with(density) { width.roundToPx() }.coerceAtMost(win.width - 2 * margin)
            val across = side?.let { with(density) { it.width.roundToPx() }.coerceAtMost(win.width - 2 * margin) }
            val x = menuSpot(anchor, IntSize(first, 0), win, margin, gap).x
            // Room beside the box for the second list, on either side of it.
            val beside = across != null && (win.width - (x + first) - margin >= across + gap || x - margin >= across + gap)
            val inPlace = side != null && !beside
            val room = with(density) { menuRoom(anchor, win, margin, gap).toDp() }
            CompositionLocalProvider(LocalMenuRoom provides room, LocalInMenuBox provides true) {
            Layout(
                content = {
                    Box(Modifier.layoutId(Scrim).pointerInput(onOutside, onDismiss) { detectTapGestures { at -> if (!onOutside(at)) onDismiss() } })
                    if (!inPlace) MenuCard(anchor, modifier, width, focusIn, sideways, onEscape, scroll = scroll, refocus = side == null, content = content)
                    if (side != null) {
                        val at = if (inPlace) anchor else MenuAnchor.Beside(side.row)
                        MenuCard(at, Modifier, side.width, focusIn, sideways, side.onBack, isSide = true) { side.content(this, inPlace) }
                    }
                },
            ) { measurables, _ ->
                val scrim = measurables.first { it.layoutId === Scrim }.measure(Constraints.fixed(win.width, win.height))
                val cards = measurables.filter { it.layoutId is MenuAnchor }.map { m ->
                    val at = m.layoutId as MenuAnchor
                    m to m.measure(Constraints(maxWidth = (win.width - 2 * margin).coerceAtLeast(0), maxHeight = menuRoom(at, win, margin, gap)))
                }
                layout(win.width, win.height) {
                    scrim.place(0, 0)
                    for ((m, p) in cards) p.place(menuSpot(m.layoutId as MenuAnchor, IntSize(p.width, p.height), win, margin, gap))
                }
            }
            }
        }
    }
}

@Composable
private fun MenuCard(
    anchor: MenuAnchor, modifier: Modifier, width: Dp, focusIn: Boolean, sideways: Boolean, escape: () -> Unit,
    isSide: Boolean = false, scroll: Boolean = true, refocus: Boolean = true, content: @Composable ColumnScope.() -> Unit,
) {
    val focus = LocalFocusManager.current
    val entry = remember { FocusRequester() }
    var inside by remember { mutableStateOf(false) }
    // A frame or two after it's composed, what isn't laid out can't be found: asked again, the focus goes in once it can.
    LaunchedEffect(refocus) {
        if (focusIn && refocus) repeat(3) {
            withFrameNanos { }
            if (!inside) runCatching { entry.requestFocus() }
        }
    }
    Column(
        modifier
            .layoutId(anchor)
            .width(width)
            .semantics { isMenuBox = Unit }
            .background(Hue.ground800)
            .border(1.dp, Hue.text.copy(alpha = 0.25f))
            .focusRequester(entry)
            .onFocusChanged { inside = it.hasFocus }
            .focusGroup()
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.Escape -> escape().let { true }
                    Key.DirectionDown -> focus.moveFocus(FocusDirection.Next).let { true }
                    Key.DirectionUp -> focus.moveFocus(FocusDirection.Previous).let { true }
                    Key.DirectionRight -> sideways && focus.moveFocus(FocusDirection.Next)
                    Key.DirectionLeft -> when {
                        sideways -> focus.moveFocus(FocusDirection.Previous)
                        isSide -> escape().let { true }
                        else -> false
                    }
                    else -> false
                }
            }
            .then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier),
        content = content,
    )
}

/**
 * One line of a menu, 32dp: its [lead] mark (16dp) or, with [ticked] (a choice, today's one true), a tick, then [label], [value] and a [caret] where it
 * opens a second list. [danger]: in red, for what ends or removes something. [enabled] false is dimmed and does nothing. It lights under the pointer and
 * has a ring for the keyboard; [canFocus] false keeps the Tab key off it.
 */
@Composable
fun MenuRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    lead: (@Composable () -> Unit)? = null,
    value: String? = null,
    caret: Boolean = false,
    ticked: Boolean? = null,
    enabled: Boolean = true,
    danger: Boolean = false,
    clickLabel: String? = null,
    canFocus: Boolean = true,
) {
    val source = remember { MutableInteractionSource() }
    val input = SharedUi.platform.input
    val hovered = input.hovered(source)
    val ground = when {
        hovered && enabled -> Hue.text.copy(alpha = 0.06f)
        ticked == true -> Hue.highlight.copy(alpha = 0.06f)
        else -> Color.Transparent
    }
    val ink = when {
        !enabled -> Hue.textDim
        danger -> Hue.alarm
        ticked == false -> Hue.textMuted
        else -> Hue.text
    }
    val press = if (ticked != null) {
        Modifier.selectable(selected = ticked, enabled = enabled, interactionSource = source, indication = null, role = Role.RadioButton, onClick = onClick)
    } else {
        Modifier.clickable(source, indication = null, enabled = enabled, onClickLabel = clickLabel, role = Role.Button, onClick = onClick)
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = ROW_HEIGHT)
            .background(ground)
            .then(input.pillPointer(Modifier, source, enabled))
            .focusProperties { this.canFocus = canFocus }
            .then(input.focusRing(source, RectangleShape))
            .then(press)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            if (ticked != null) {
                if (ticked) Emblem(Mark.Tick, size = 14.dp, color = Hue.highlight, stroke = 1.8.dp)
            } else lead?.invoke()
        }
        Spacer(Modifier.width(10.dp))
        Prose(label, Modifier.weight(1f), style = Lettering.fine, color = ink, maxLines = 1)
        if (value != null) {
            Spacer(Modifier.width(10.dp))
            Prose(value, style = Lettering.fine, color = Hue.textDim, maxLines = 1)
        }
        if (caret) {
            Spacer(Modifier.width(8.dp))
            Emblem(Mark.Caret, size = 12.dp, color = if (enabled) Hue.textMuted else Hue.textDim)
        }
    }
}

/** A line across the box that sets what's under it apart. */
@Composable
fun MenuRule() {
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).heightIn(min = 1.dp).background(Hue.text.copy(alpha = 0.14f)))
}

/** A few small words under a row or at the foot of a box. */
@Composable
fun MenuNote(words: String, modifier: Modifier = Modifier) {
    Prose(words, modifier.padding(start = 38.dp, end = 10.dp, top = 2.dp, bottom = 4.dp), style = Lettering.fine, color = Hue.textDim)
}
