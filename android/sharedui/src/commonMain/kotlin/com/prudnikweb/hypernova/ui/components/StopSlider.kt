package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.console.strong
import com.prudnikweb.hypernova.ui.platform.pillFocusRing
import com.prudnikweb.hypernova.ui.platform.pillPointer
import kotlin.math.roundToInt

/** How far the first and the last stop stand in from the track's two ends, so the widest label under them isn't cut. */
private val INSET = 34.dp

/** The width each label under a stop is given, centred on the stop. */
private val LABEL_WIDTH = 72.dp

/**
 * A setting with a few stops (owner, 2026-12-20; docs/DESIGN.md, "The kit"): [title] with its value [value] said beside it,
 * [detail] under them in the kit's row frame, and under that a slider with one stop for each of [stops], their words under
 * it. The slider has no position between two stops: a tap or a click on the track or on a label goes to the nearest stop, a
 * drag shows the nearest stop while it goes and ends on it, and Left and Down, Right and Up, Home and End move it once it has
 * the keys. [selected] is the stop in force and every change is [onSelect] with the stop's index; the row shows only what its
 * host gives, so a change that fails is undone by the host giving the old one back. A reader hears a slider named [title]
 * whose value is [said] (else [value]), which it can step. [enabled] false dims it and takes no input.
 */
@Composable
fun StopSliderRow(
    title: String,
    stops: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    value: String = stops.getOrElse(selected) { "" },
    said: String = value,
    enabled: Boolean = true,
) {
    // Nothing to choose among: nothing to draw.
    if (stops.isEmpty()) return
    val look = kitLook()
    Column(
        modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.4f)
            .background(look.panel)
            .border(1.dp, look.line)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                BasicText(AnnotatedString(title), style = look.strong.copy(color = look.ink), softWrap = true)
                if (detail != null) {
                    BasicText(AnnotatedString(detail), Modifier.padding(top = 2.dp), style = look.body.copy(color = look.muted), softWrap = true)
                }
            }
            BasicText(AnnotatedString(value), style = look.strong.copy(color = look.live, textAlign = TextAlign.End), softWrap = false)
        }
        StopTrack(title, stops, selected, onSelect, said, enabled)
    }
}

/** The slider itself: the track with a mark at each stop, the thumb on the one in force, and the stops' words under it. */
@Composable
private fun StopTrack(title: String, stops: List<String>, selected: Int, onSelect: (Int) -> Unit, said: String, enabled: Boolean) {
    val look = kitLook()
    val last = (stops.size - 1).coerceAtLeast(1)
    val source = remember { MutableInteractionSource() }
    var width by remember { mutableIntStateOf(0) }
    // The stop under a drag, shown while it goes; nothing is asked of the host until it ends.
    var dragged by remember { mutableStateOf<Int?>(null) }
    val now by rememberUpdatedState(selected)
    val choose by rememberUpdatedState(onSelect)
    val shown = (dragged ?: selected).coerceIn(0, stops.lastIndex.coerceAtLeast(0))
    val density = androidx.compose.ui.platform.LocalDensity.current
    val inset = with(density) { INSET.toPx() }
    /** The x of stop [i]. */
    fun at(i: Int): Float = inset + i * (width - 2 * inset).coerceAtLeast(0f) / last
    /** The nearest stop to [x]: never a place between two. */
    fun nearest(x: Float): Int {
        val step = (width - 2 * inset).coerceAtLeast(1f) / last
        return ((x - inset) / step).roundToInt().coerceIn(0, stops.lastIndex.coerceAtLeast(0))
    }
    fun move(to: Int) {
        val i = to.coerceIn(0, stops.lastIndex)
        if (enabled && i != now) choose(i)
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(54.dp)
            .onSizeChanged { width = it.width }
            .pillPointer(source, enabled)
            .then(pillFocusRing(source, RectangleShape))
            .semantics {
                contentDescription = title
                stateDescription = said
                progressBarRangeInfo = ProgressBarRangeInfo(selected.toFloat(), 0f..stops.lastIndex.toFloat(), (stops.size - 2).coerceAtLeast(0))
                if (enabled) setProgress { v -> move(v.roundToInt()); true }
            }
            .focusable(enabled, source)
            .onKeyEvent { e ->
                if (!enabled || e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionLeft, Key.DirectionDown -> move(now - 1)
                    Key.DirectionRight, Key.DirectionUp -> move(now + 1)
                    Key.MoveHome -> move(0)
                    Key.MoveEnd -> move(stops.lastIndex)
                    else -> return@onKeyEvent false
                }
                true
            }
            .pointerInput(enabled, stops.size, width) {
                if (enabled) detectTapGestures { p -> move(nearest(p.x)) }
            }
            .pointerInput(enabled, stops.size, width) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { p -> dragged = nearest(p.x) },
                    onDragEnd = { dragged?.let { move(it) }; dragged = null },
                    onDragCancel = { dragged = null },
                    onHorizontalDrag = { change, _ -> dragged = nearest(change.position.x) },
                )
            },
    ) {
        Canvas(Modifier.fillMaxWidth().height(30.dp)) {
            val y = size.height / 2
            val rail = 2.dp.toPx()
            if (stops.size > 1) {
                drawRect(look.line, Offset(at(0), y - rail / 2), Size(at(last) - at(0), rail))
                drawRect(look.live, Offset(at(0), y - rail / 2), Size(at(shown) - at(0), rail))
            }
            val mark = 6.dp.toPx()
            for (i in stops.indices) {
                drawRect(if (i <= shown) look.live else look.dim, Offset(at(i) - mark / 2, y - mark / 2), Size(mark, mark))
            }
            val thumb = 16.dp.toPx()
            drawRect(look.ground, Offset(at(shown) - thumb / 2 - 2.dp.toPx(), y - thumb / 2 - 2.dp.toPx()), Size(thumb + 4.dp.toPx(), thumb + 4.dp.toPx()))
            drawRect(look.live, Offset(at(shown) - thumb / 2, y - thumb / 2), Size(thumb, thumb))
        }
        // The words are what the slider's value says: a reader hears them once, from it.
        for ((i, name) in stops.withIndex()) {
            val x = at(i)
            Box(
                Modifier
                    .width(LABEL_WIDTH)
                    .offset { IntOffset((x - LABEL_WIDTH.toPx() / 2).roundToInt(), 34.dp.roundToPx()) }
                    .clearAndSetSemantics {},
                contentAlignment = Alignment.TopCenter,
            ) {
                BasicText(
                    AnnotatedString(name),
                    style = (if (i == shown) look.strong else look.body).copy(color = if (i == shown) look.ink else look.dim, textAlign = TextAlign.Center),
                    softWrap = false,
                )
            }
        }
    }
}
