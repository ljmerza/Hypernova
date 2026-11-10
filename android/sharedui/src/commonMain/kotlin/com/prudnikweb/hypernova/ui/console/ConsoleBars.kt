package com.prudnikweb.hypernova.ui.console

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/** A bar's button: a 36 dp drawn box centred in a touch target at least 48 dp each way. */
@Composable
fun ConsoleKey(
    label: String, onClick: () -> Unit, look: ConsoleLook,
    modifier: Modifier = Modifier, lit: Color? = null, dot: Color? = null, wide: Boolean = false, enabled: Boolean = true,
    clickLabel: String? = null,
    content: @Composable (tint: Color) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val held by source.collectIsPressedAsState()
    val base = if (held) look.pressed else look.panel
    val fill = if (lit != null) lit.copy(alpha = lit.alpha * 0.1f).compositeOver(base) else base
    val outline = if (lit != null) lit.copy(alpha = lit.alpha * 0.6f) else look.line
    val shape = if (wide) Modifier.heightIn(min = 36.dp).widthIn(min = 36.dp) else Modifier.size(36.dp)
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.4f)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                onClickLabel = clickLabel ?: label,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = label }
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = shape
                .background(fill)
                .border(1.dp, outline)
                .then(if (wide) Modifier.padding(horizontal = 10.dp) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            content(lit ?: look.ink)
            if (dot != null) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 3.dp + (if (wide) 10.dp else 0.dp), y = (-3).dp)
                        .size(6.dp)
                        .background(dot),
                )
            }
        }
    }
}

/**
 * A screen's top row: [lead] on the start margin, [keys] ending on the end margin, [middle]
 * between them. Keys first lose the gaps between their targets, then wrap onto further lines.
 */
@Composable
fun ConsoleBar(
    look: ConsoleLook,
    lead: @Composable () -> Unit,
    keys: List<@Composable () -> Unit>,
    modifier: Modifier = Modifier,
    leadIsKey: Boolean = false,
    middle: (@Composable () -> Unit)? = null,
) {
    val leadContent: @Composable () -> Unit = { Box { lead() } }
    val middleContent: @Composable () -> Unit = { if (middle != null) Box { middle() } }
    val keysContent: @Composable () -> Unit = { keys.forEach { key -> Box { key() } } }
    Layout(
        contents = listOf(leadContent, middleContent, keysContent),
        modifier = modifier.fillMaxWidth(),
    ) { (leadMs, middleMs, keyMs), constraints ->
        val width = constraints.maxWidth
        val side = look.side.roundToPx()
        val six = 6.dp.roundToPx()
        val eight = 8.dp.roundToPx()
        val four = 4.dp.roundToPx()
        val leadX = if (leadIsKey) side - six else side
        val right = width - side + six
        val lineLeft = side - six
        val leadP = leadMs.firstOrNull()?.measure(Constraints(maxWidth = (right - leadX).coerceAtLeast(0)))
        val leadEnd = leadX + (leadP?.width ?: 0)
        val keyPs = keyMs.map { it.measure(Constraints(maxWidth = (right - lineLeft).coerceAtLeast(0))) }

        val middleM = middleMs.firstOrNull()
        val middleMin = if (middleM == null) 0
        else minOf(middleM.maxIntrinsicWidth(Constraints.Infinity), 96.dp.roundToPx())
        val firstRoom = right - leadEnd - (if (middleM != null) 2 * eight + middleMin else 0)

        // Split keys into lines: as many as fit with no gap on each line, in order.
        val lines = mutableListOf<List<Int>>()
        var i = 0
        var room = firstRoom
        var first = true
        while (i < keyPs.size) {
            val line = mutableListOf<Int>()
            var used = 0
            while (i < keyPs.size && used + keyPs[i].width <= room) {
                used += keyPs[i].width; line += i; i++
            }
            if (line.isEmpty() && !first) { line += i; i++ }
            lines += line
            first = false
            room = right - lineLeft
        }
        if (lines.isEmpty()) lines += emptyList<Int>()

        fun lineRoom(index: Int) = if (index == 0) firstRoom else right - lineLeft
        val keyX = IntArray(keyPs.size)
        lines.forEachIndexed { li, line ->
            if (line.isEmpty()) return@forEachIndexed
            val sum = line.sumOf { keyPs[it].width }
            val gap = if (line.size > 1) ((lineRoom(li) - sum) / (line.size - 1)).coerceIn(0, six) else 0
            var x = right - sum - gap * (line.size - 1)
            line.forEach { k -> keyX[k] = x; x += keyPs[k].width + gap }
        }

        val firstKeysStart = lines[0].firstOrNull()?.let { keyX[it] } ?: (width - side)
        val middleX = leadEnd + eight
        val middleP = middleM?.measure(Constraints(maxWidth = (firstKeysStart - eight - middleX).coerceAtLeast(0)))

        val lineHeights = lines.mapIndexed { li, line ->
            val keysH = line.maxOfOrNull { keyPs[it].height } ?: 0
            if (li == 0) maxOf(keysH, leadP?.height ?: 0, middleP?.height ?: 0) else keysH
        }
        val lineTops = IntArray(lines.size)
        var y = 0
        lineHeights.forEachIndexed { li, h -> lineTops[li] = y; y += h + four }
        val height = (y - four).coerceAtLeast(0).coerceAtLeast(constraints.minHeight)

        layout(width, height) {
            val h0 = lineHeights[0]
            leadP?.placeRelative(leadX, (h0 - leadP.height) / 2)
            middleP?.placeRelative(middleX, (h0 - middleP.height) / 2)
            lines.forEachIndexed { li, line ->
                line.forEach { k ->
                    keyPs[k].placeRelative(keyX[k], lineTops[li] + (lineHeights[li] - keyPs[k].height) / 2)
                }
            }
        }
    }
}

/** The tabs at the bottom of the screen, in equal shares from side to side. */
@Composable
fun ConsoleTabs(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    look: ConsoleLook,
    modifier: Modifier = Modifier,
    marks: Map<Int, String> = emptyMap(),
) {
    if (labels.isEmpty()) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = look.side)
            .height(IntrinsicSize.Min)
            .selectableGroup(),
    ) {
        labels.forEachIndexed { index, label ->
            if (index > 0) Spacer(Modifier.width(8.dp))
            val on = index == selected
            val source = remember { MutableInteractionSource() }
            val held by source.collectIsPressedAsState()
            val mark = marks[index]
            val box = if (on) Modifier.background(look.ink)
            else Modifier.background(if (held) look.pressed else look.panel).border(1.dp, look.line)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = 48.dp)
                    .then(box)
                    .semantics { this.selected = on }
                    .clickable(
                        interactionSource = source,
                        indication = null,
                        onClickLabel = label,
                        role = Role.Tab,
                        onClick = { onSelect(index) },
                    )
                    .then(if (mark != null) Modifier.semantics { contentDescription = "$label, $mark" } else Modifier)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    BasicText(
                        text = AnnotatedString(label),
                        modifier = Modifier.weight(1f, fill = false),
                        style = look.button.copy(color = if (on) look.ground else look.muted, textAlign = TextAlign.Center),
                        softWrap = true,
                    )
                    if (mark != null) {
                        Spacer(Modifier.width(4.dp))
                        Box(Modifier.size(6.dp).background(look.live))
                    }
                }
            }
        }
    }
}

/** A session's status band: segments separated by thin rules, wrapping, over a full-width rule. */
@Composable
fun ConsoleStatus(
    look: ConsoleLook,
    segments: List<@Composable () -> Unit>,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null, onClickLabel: String? = null,
) {
    val source = remember { MutableInteractionSource() }
    val held by source.collectIsPressedAsState()
    val touch = if (onClick != null) {
        Modifier.clickable(
            interactionSource = source,
            indication = null,
            onClickLabel = onClickLabel,
            role = Role.Button,
            onClick = onClick,
        )
    } else Modifier
    Column(modifier = modifier.fillMaxWidth().then(touch)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (held) look.pressed else look.panel)
                .then(if (onClick != null) Modifier.heightIn(min = 47.dp) else Modifier)
                .padding(horizontal = look.side, vertical = 6.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (segments.isNotEmpty()) ConsoleRuledFlow(look, segments)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(look.line))
    }
}

@Composable
private fun ConsoleRuledFlow(look: ConsoleLook, segments: List<@Composable () -> Unit>) {
    val segmentContent: @Composable () -> Unit = { segments.forEach { s -> Box { s() } } }
    val ruleContent: @Composable () -> Unit = {
        repeat(segments.size - 1) { Box(Modifier.background(look.line)) }
    }
    Layout(contents = listOf(segmentContent, ruleContent), modifier = Modifier.fillMaxWidth()) { (segMs, ruleMs), constraints ->
        val width = constraints.maxWidth
        val eight = 8.dp.roundToPx()
        val one = 1.dp.roundToPx().coerceAtLeast(1)
        val four = 4.dp.roundToPx()
        val segPs = segMs.map { it.measure(Constraints(maxWidth = width)) }
        val segX = IntArray(segPs.size)
        val segLine = IntArray(segPs.size)
        var line = 0
        var x = 0
        segPs.forEachIndexed { i, p ->
            if (i > 0) {
                val next = x + eight + one + eight
                if (next + p.width <= width) {
                    x = next
                } else {
                    line++; x = 0
                }
            }
            segX[i] = x
            segLine[i] = line
            x += p.width
        }
        val lineCount = if (segPs.isEmpty()) 0 else line + 1
        val lineH = IntArray(lineCount)
        segPs.forEachIndexed { i, p -> lineH[segLine[i]] = maxOf(lineH[segLine[i]], p.height) }
        val lineTop = IntArray(lineCount)
        var y = 0
        for (l in 0 until lineCount) { lineTop[l] = y; y += lineH[l] + four }
        val height = if (lineCount == 0) 0 else y - four
        // A rule sits between segment i-1 and i only when both are on the same line.
        val rules = ruleMs.mapIndexed { r, m ->
            val i = r + 1
            if (segLine[i] == segLine[i - 1]) {
                val h = segPs[i - 1].height
                m.measure(Constraints.fixed(one, h)) to i
            } else null
        }
        layout(width, height) {
            segPs.forEachIndexed { i, p ->
                val l = segLine[i]
                p.placeRelative(segX[i], lineTop[l] + (lineH[l] - p.height) / 2)
            }
            rules.forEach { pair ->
                if (pair == null) return@forEach
                val (p, i) = pair
                val l = segLine[i - 1]
                val ruleX = segX[i - 1] + segPs[i - 1].width + eight
                p.placeRelative(ruleX, lineTop[l] + (lineH[l] - p.height) / 2)
            }
        }
    }
}

/** The frame of the box a message is typed in. */
@Composable
fun ConsoleMessageBox(
    look: ConsoleLook,
    field: @Composable () -> Unit,
    end: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    start: (@Composable () -> Unit)? = null,
    top: (@Composable () -> Unit)? = null,
    mark: String? = ">",
) {
    val topContent: @Composable () -> Unit = {
        if (top != null) Box(Modifier.fillMaxWidth().clipToBounds()) { top() }
    }
    val rowContent: @Composable () -> Unit = {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            if (start != null) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { start() }
                Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(width = 1.dp, height = 28.dp).background(look.line))
                }
            }
            Spacer(Modifier.width(12.dp))
            ConsoleMarkedField(look, mark, field, Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { end() }
        }
    }
    // `top` and the row share the height the box is given; the row keeps at least 48 dp,
    // so the box is never taller than its constraints and its bottom (start, end) stays inside.
    Layout(
        contents = listOf(topContent, rowContent),
        modifier = modifier
            .fillMaxWidth()
            .background(look.panel)
            .border(1.dp, look.line),
    ) { (topMs, rowMs), constraints ->
        val width = constraints.maxWidth
        val maxH = constraints.maxHeight
        val rowKeep = 48.dp.roundToPx()
        val topMax = if (maxH == Constraints.Infinity) Constraints.Infinity else (maxH - rowKeep).coerceAtLeast(0)
        val topP = topMs.firstOrNull()?.measure(Constraints(minWidth = width, maxWidth = width, minHeight = 0, maxHeight = topMax))
        val topH = topP?.height ?: 0
        val rowMax = if (maxH == Constraints.Infinity) Constraints.Infinity else (maxH - topH).coerceAtLeast(0)
        val rowP = rowMs.first().measure(Constraints(minWidth = width, maxWidth = width, minHeight = 0, maxHeight = rowMax))
        val height = (topH + rowP.height).coerceIn(constraints.minHeight, maxH)
        layout(width, height) {
            topP?.placeRelative(0, 0)
            rowP.placeRelative(0, topH)
        }
    }
}

/** The mark and the field: the mark level with the field's first line. */
@Composable
private fun ConsoleMarkedField(look: ConsoleLook, mark: String?, field: @Composable () -> Unit, modifier: Modifier) {
    val markContent: @Composable () -> Unit = {
        if (mark != null) BasicText(AnnotatedString(mark), style = look.strong.copy(color = look.ask), softWrap = true)
    }
    val fieldContent: @Composable () -> Unit = {
        Box(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clipToBounds().padding(vertical = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) { field() }
    }
    Layout(contents = listOf(markContent, fieldContent), modifier = modifier) { (markMs, fieldMs), constraints ->
        val width = constraints.maxWidth
        val eight = 8.dp.roundToPx()
        // The field gets at most the height that's left (its 12 dp above and below included), so a
        // field that can scroll scrolls and one that can't is clipped instead of growing the box.
        val maxH = constraints.maxHeight
        val markP = markMs.firstOrNull()?.measure(Constraints(maxWidth = (width / 3).coerceAtLeast(0), maxHeight = maxH))
        val fieldX = if (markP != null) markP.width + eight else 0
        val fieldP = fieldMs.first().measure(Constraints(minWidth = 0, maxWidth = (width - fieldX).coerceAtLeast(0), maxHeight = maxH))
        val height = maxOf(fieldP.height, markP?.height ?: 0).coerceIn(constraints.minHeight, maxH)
        layout(width, height) {
            fieldP.placeRelative(fieldX, 0)
            if (markP != null) {
                val fieldBase = fieldP[FirstBaseline]
                val markBase = markP[FirstBaseline]
                val y = if (fieldBase != AlignmentLine.Unspecified && markBase != AlignmentLine.Unspecified) {
                    fieldBase - markBase
                } else {
                    (48.dp.roundToPx() - markP.height) / 2
                }
                markP.placeRelative(0, y.coerceAtLeast(0))
            }
        }
    }
}
