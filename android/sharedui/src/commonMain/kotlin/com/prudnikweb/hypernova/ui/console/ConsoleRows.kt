package com.prudnikweb.hypernova.ui.console

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * One line of a list or a menu: [lead], the title over its detail, [end], [trail] and, when
 * [chosen] isn't null, a tick (or its empty room) at the end.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConsoleRow(
    title: String, look: ConsoleLook,
    modifier: Modifier = Modifier,
    detail: String? = null,
    tone: Color = look.ink,
    lead: (@Composable (tint: Color) -> Unit)? = null,
    end: String? = null,
    trail: (@Composable (tint: Color) -> Unit)? = null,
    chosen: Boolean? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null, onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null, onLongClickLabel: String? = null,
    switched: Boolean? = null,
    ticked: Boolean? = null,
    interactionSource: MutableInteractionSource? = null,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val held by source.collectIsPressedAsState()
    // Change 10: `switched` wins over `ticked`, which wins over `chosen`; the others are ignored.
    val toggle: Boolean? = switched ?: ticked
    val chosen: Boolean? = if (toggle != null) null else chosen
    val on = chosen == true
    val base = if (held) look.pressed else look.panel
    val fill = if (on) look.live.copy(alpha = look.live.alpha * 0.1f).compositeOver(base) else base
    val outline = if (on) look.live.copy(alpha = look.live.alpha * 0.6f) else look.line
    val words = if (on) look.live else tone
    val target = onClick != null || onLongClick != null
    val state = when {
        toggle != null -> Modifier.semantics { toggleableState = ToggleableState(toggle) }
        chosen != null -> Modifier.semantics { selected = chosen }
        else -> Modifier
    }
    val role = when {
        switched != null -> Role.Switch
        ticked != null -> Role.Checkbox
        chosen != null -> Role.RadioButton
        else -> Role.Button
    }
    val touch = if (target) {
        Modifier.combinedClickable(
            interactionSource = source,
            indication = null,
            enabled = enabled,
            role = role,
            onClickLabel = onClickLabel,
            onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick,
            onClick = onClick ?: {},
        )
    } else Modifier.semantics(mergeDescendants = true) {}

    val leadContent: @Composable () -> Unit = {
        if (lead != null) Box(Modifier.width(20.dp), contentAlignment = Alignment.Center) { lead(words) }
    }
    val textContent: @Composable () -> Unit = {
        Column {
            BasicText(AnnotatedString(title), style = look.strong.copy(color = words), softWrap = true)
            if (detail != null) {
                Spacer(Modifier.height(2.dp))
                BasicText(AnnotatedString(detail), style = look.body.copy(color = look.muted), softWrap = true)
            }
        }
    }
    val endContent: @Composable () -> Unit = {
        if (end != null) BasicText(AnnotatedString(end), style = look.body.copy(color = look.dim, textAlign = TextAlign.End), softWrap = true)
    }
    val trailContent: @Composable () -> Unit = {
        if (trail != null) Box(contentAlignment = Alignment.Center) { trail(look.dim) }
    }
    val chosenContent: @Composable () -> Unit = {
        // The row's 40% already covers the mark when disabled, so it isn't faded twice.
        if (switched != null) {
            ConsoleSwitch(switched, look)
        } else if (ticked != null) {
            ConsoleCheck(ticked, look, one = false)
        } else if (chosen != null) {
            Box(Modifier.size(14.dp)) {
                if (chosen) ConsoleTick(look.live, 1.6.dp, Modifier.size(14.dp))
            }
        }
    }
    Layout(
        contents = listOf(leadContent, textContent, endContent, trailContent, chosenContent),
        modifier = modifier
            .fillMaxWidth()
            .sizeIn(minHeight = 48.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .background(fill)
            .border(1.dp, outline)
            .then(state)
            .then(touch)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) { (leadMs, textMs, endMs, trailMs, chosenMs), constraints ->
        val width = constraints.maxWidth
        val ten = 10.dp.roundToPx()
        val loose = Constraints(maxWidth = width)
        val leadP = leadMs.firstOrNull()?.measure(loose)
        val trailP = trailMs.firstOrNull()?.measure(loose)
        val chosenP = chosenMs.firstOrNull()?.measure(loose)
        val leadW = if (leadP != null) leadP.width + ten else 0
        val trailW = if (trailP != null) trailP.width + ten else 0
        val chosenW = if (chosenP != null) chosenP.width + ten else 0
        // Change 14: the title keeps its room; `end` gets what's left, at most 55% of the space.
        val space = (width - leadW - trailW - chosenW).coerceAtLeast(0)
        val endP = endMs.firstOrNull()?.let { m ->
            m.measure(Constraints(maxWidth = consoleEndRoom(space, ten, textMs.first(), m)))
        }
        val endW = if (endP != null) endP.width + ten else 0
        val textW = (width - leadW - endW - trailW - chosenW).coerceAtLeast(0)
        val textP = textMs.first().measure(Constraints(minWidth = textW, maxWidth = textW))

        // Lead and end sit level with the title's first line.
        val firstLine = look.strong.lineHeight.toPx().toInt()
        val titleBase = textP[FirstBaseline]
        val endBase = endP?.get(FirstBaseline) ?: AlignmentLine.Unspecified
        val endY = if (endP != null && titleBase != AlignmentLine.Unspecified && endBase != AlignmentLine.Unspecified) {
            titleBase - endBase
        } else 0
        val leadY = if (leadP != null) (firstLine - leadP.height) / 2 else 0
        val blockTop = minOf(0, endY, leadY)
        val blockBottom = maxOf(textP.height, (endP?.let { endY + it.height } ?: 0), (leadP?.let { leadY + it.height } ?: 0))
        val blockH = blockBottom - blockTop
        val height = maxOf(blockH, trailP?.height ?: 0, chosenP?.height ?: 0, constraints.minHeight)
        val shift = (height - blockH) / 2 - blockTop
        layout(width, height) {
            var x = 0
            if (leadP != null) { leadP.placeRelative(x, shift + leadY); x += leadW }
            textP.placeRelative(x, shift)
            x += textW
            if (endP != null) { endP.placeRelative(x + ten, shift + endY); x += endW }
            if (trailP != null) { trailP.placeRelative(x + ten, (height - trailP.height) / 2); x += trailW }
            if (chosenP != null) chosenP.placeRelative(x + ten, (height - chosenP.height) / 2)
        }
    }
}

/**
 * Change 14: the widest an `end` value may be measured with, beside a title, in [space] (what's left
 * after `lead` and `trail`) with [gap] between them. The title keeps at least its longest word and at
 * least 30% of [space] (or its whole width when it's shorter than that); `end` gets what's left, at
 * most its own width and never more than 55% of [space]. Only when the title's longest word alone
 * leaves `end` less than 15% of [space] (or its own width, when smaller) does `end` keep that much
 * and the over-long title word break.
 */
internal fun consoleEndRoom(space: Int, gap: Int, title: IntrinsicMeasurable, end: IntrinsicMeasurable): Int {
    if (space <= 0) return 0
    val endMax = end.maxIntrinsicWidth(Constraints.Infinity)
    val titleMin = title.minIntrinsicWidth(Constraints.Infinity)
    val titleMax = title.maxIntrinsicWidth(Constraints.Infinity)
    val cap = (space * 0.55f).toInt()
    val floor = maxOf(titleMin, minOf(titleMax, kotlin.math.ceil(space * 0.30f).toInt()))
    val least = minOf(endMax, (space * 0.15f).toInt())
    return minOf(endMax, cap, maxOf(space - gap - floor, least)).coerceAtLeast(0)
}

/** One of several, or the tabs inside a box: boxes that wrap onto lines, each line full width. */
@Composable
fun ConsoleChoices(
    labels: List<String>, selected: Int, onSelect: (Int) -> Unit, look: ConsoleLook,
    modifier: Modifier = Modifier,
    tabs: Boolean = false,
    enabled: (Int) -> Boolean = { true },
) {
    if (labels.isEmpty()) return
    val boxes: @Composable () -> Unit = {
        labels.forEachIndexed { index, label ->
            val on = index == selected
            val can = enabled(index)
            val source = remember { MutableInteractionSource() }
            val held by source.collectIsPressedAsState()
            val box = if (on) Modifier.background(look.ink)
            else Modifier.background(if (held) look.pressed else look.panel).border(1.dp, look.line)
            val touch = Modifier
                .alpha(if (can) 1f else 0.4f)
                .semantics { this.selected = on }
                .clickable(
                    interactionSource = source,
                    indication = null,
                    enabled = can,
                    onClickLabel = label,
                    role = if (tabs) Role.Tab else Role.RadioButton,
                    onClick = { onSelect(index) },
                )
            val word: @Composable () -> Unit = {
                BasicText(
                    text = AnnotatedString(label),
                    style = look.button.copy(color = if (on) look.ground else look.muted, textAlign = TextAlign.Center),
                    softWrap = true,
                )
            }
            if (tabs) {
                // Change 15: the drawn box is at least 40 dp tall; the touch target reaches
                // [consoleTabReach] above and below it, so it stays at least 48 dp tall.
                // Change 16: the drawn box fills its target (less the reach), so it is exactly as
                // wide as the target's share and as tall as its line's drawn height.
                Box(Modifier.sizeIn(minWidth = 48.dp).then(touch).padding(vertical = consoleTabReach)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .sizeIn(minWidth = 48.dp, minHeight = 40.dp)
                            .then(box)
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) { word() }
                }
            } else {
                Box(
                    modifier = Modifier
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .then(touch)
                        .then(box)
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) { word() }
            }
        }
    }
    Layout(content = boxes, modifier = modifier.fillMaxWidth().selectableGroup()) { measurables, constraints ->
        val width = constraints.maxWidth
        val gap = 8.dp.roundToPx()
        val natural = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity).coerceAtMost(width) }
        // As many on each line as fit, in order.
        val lines = mutableListOf<MutableList<Int>>()
        var used = 0
        natural.forEachIndexed { i, w ->
            val line = lines.lastOrNull()
            if (line != null && used + gap + w <= width) {
                line += i; used += gap + w
            } else {
                lines += mutableListOf(i); used = w
            }
        }
        // Each line's boxes share out what's left over equally, so the line runs the full width.
        val boxW = IntArray(natural.size)
        lines.forEach { line ->
            val spare = (width - line.sumOf { natural[it] } - gap * (line.size - 1)).coerceAtLeast(0)
            val each = spare / line.size
            var rest = spare - each * line.size
            line.forEach { i ->
                boxW[i] = natural[i] + each + (if (rest > 0) 1 else 0)
                if (rest > 0) rest--
            }
        }
        // A line's height is its tallest target's (at least 48 dp). With `tabs` the targets reach
        // into the 8 dp between drawn boxes, so neighbouring lines' targets meet.
        val step = gap - (if (tabs) 2 * consoleTabReach.roundToPx() else 0)
        val lineH = lines.map { line -> line.maxOf { maxOf(measurables[it].minIntrinsicHeight(boxW[it]), 48.dp.roundToPx()) } }
        val placeables = lines.mapIndexed { li, line -> line.map { measurables[it].measure(Constraints.fixed(boxW[it], lineH[li])) } }
        val height = lineH.sum() + step * (lines.size - 1)
        layout(width, height) {
            var y = 0
            placeables.forEachIndexed { li, ps ->
                var x = 0
                ps.forEach { p -> p.placeRelative(x, y); x += p.width + gap }
                y += lineH[li] + step
            }
        }
    }
}

/** Change 15: how far a tab's touch target reaches above and below its drawn box. */
private val consoleTabReach: Dp = 4.dp

/** The mark of an on or off setting: drawn only, the host's row is the toggle. */
@Composable
fun ConsoleSwitch(on: Boolean, look: ConsoleLook, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Box(
        modifier = modifier
            .size(40.dp, 22.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .then(if (on) Modifier.background(look.live.copy(alpha = look.live.alpha * 0.15f)) else Modifier)
            .border(1.dp, if (on) look.live else look.line)
            .padding(4.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.size(14.dp).background(if (on) look.live else look.dim))
    }
}

/** The mark of a ticked box ([one] false) or a picked one of several ([one] true): drawn only. */
@Composable
fun ConsoleCheck(checked: Boolean, look: ConsoleLook, modifier: Modifier = Modifier, one: Boolean = false, enabled: Boolean = true) {
    val outline = if (checked) look.live else look.muted
    Box(
        modifier = modifier
            .size(18.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .then(if (checked && !one) Modifier.background(look.live) else Modifier)
            .border(1.dp, outline),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            if (one) Box(Modifier.size(8.dp).background(look.live))
            else ConsoleTick(look.ground, 2.dp, Modifier.size(14.dp))
        }
    }
}

/** A tick of two straight strokes with square ends, inside its box. */
@Composable
private fun ConsoleTick(colour: Color, stroke: Dp, modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.14f, h * 0.52f)
            lineTo(w * 0.40f, h * 0.76f)
            lineTo(w * 0.86f, h * 0.26f)
        }
        drawPath(path, colour, style = Stroke(width = stroke.toPx(), cap = StrokeCap.Butt, join = StrokeJoin.Miter))
    }
}
