package com.prudnikweb.hypernova.ui.console

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.LineHeightStyle

/** A state as a short word in reversed type. */
@Composable
fun ConsoleTag(word: String, tone: Color, look: ConsoleLook, modifier: Modifier = Modifier, filled: Boolean = true) {
    val box = if (filled) Modifier.background(tone) else Modifier.border(1.dp, tone)
    Box(
        modifier = modifier
            .then(box)
            .widthIn(min = 40.dp)
            .padding(horizontal = 6.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
        propagateMinConstraints = false,
    ) {
        BasicText(
            text = AnnotatedString(word),
            style = look.tag.copy(color = if (filled) look.ground else tone, textAlign = TextAlign.Center),
            softWrap = true,
        )
    }
}

/** A card's first line: tag, words, and an optional end such as an age. */
@Composable
fun ConsoleStateLine(
    tag: String,
    tone: Color,
    words: String,
    look: ConsoleLook,
    modifier: Modifier = Modifier,
    filled: Boolean = true,
    end: String? = null,
) {
    // Change 14: laid out by hand so a long `end` can't squeeze the words: the words keep their
    // room (see `consoleEndRoom`) and `end` wraps, aligned to the end, in what's left.
    Layout(
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        content = {
            ConsoleTag(tag, tone, look, filled = filled)
            BasicText(text = AnnotatedString(words), style = look.strong.copy(color = tone), softWrap = true)
            if (end != null) {
                BasicText(
                    text = AnnotatedString(end),
                    style = look.body.copy(color = look.dim, textAlign = TextAlign.End),
                    softWrap = true,
                )
            }
        },
    ) { ms, constraints ->
        val gap = 8.dp.roundToPx()
        val w = constraints.maxWidth
        val tagP = ms[0].measure(Constraints(maxWidth = w))
        val space = (w - tagP.width - gap).coerceAtLeast(0)
        val endP = ms.getOrNull(2)?.let { m -> m.measure(Constraints(maxWidth = consoleEndRoom(space, gap, ms[1], m))) }
        val wordsW = (space - (if (endP != null) endP.width + gap else 0)).coerceAtLeast(0)
        val wordsP = ms[1].measure(Constraints(minWidth = wordsW, maxWidth = wordsW))
        fun base(p: androidx.compose.ui.layout.Placeable): Int =
            p[FirstBaseline].takeIf { it != AlignmentLine.Unspecified } ?: p.height
        val b = maxOf(base(tagP), base(wordsP), endP?.let(::base) ?: 0)
        val tagY = b - base(tagP)
        val wordsY = b - base(wordsP)
        val endY = if (endP != null) b - base(endP) else 0
        val h = maxOf(
            tagY + tagP.height, wordsY + wordsP.height,
            if (endP != null) endY + endP.height else 0, constraints.minHeight,
        )
        layout(w, h) {
            tagP.placeRelative(0, tagY)
            wordsP.placeRelative(tagP.width + gap, wordsY)
            endP?.placeRelative(w - endP.width, endY)
        }
    }
}

/**
 * A card's first line carrying the session's name: the tag, 8 dp, an optional [point] square, the
 * name with `@place` after it (one run that wraps beside the tag), then [end] at the end edge.
 * The tag's word, the name's first line and [end] share the first baseline.
 */
@Composable
fun ConsoleTitleLine(
    tag: String,
    tone: Color,
    title: String,
    look: ConsoleLook,
    modifier: Modifier = Modifier,
    filled: Boolean = true,
    place: String? = null,
    end: String? = null,
    point: Color? = null,
    maxLines: Int = Int.MAX_VALUE,
) {
    // Change 9: only when the host asks is the name and place held to a few lines, ending in "…".
    // BasicText's semantics keep the whole text, so screen readers still hear all of it.
    val held = maxLines != Int.MAX_VALUE
    val words = buildAnnotatedString {
        append(title)
        if (place != null) {
            withStyle(SpanStyle(color = look.dim, fontWeight = FontWeight.Normal)) { append("@"); append(place) }
        }
    }
    // Change 18: the name's lines keep the leading under their last line. With the default trim
    // (top and bottom), a name on one line (held, or short) is laid out shorter than a title line
    // and its first baseline sits higher than a wrapping name's, so the tag and `end`, lined up on
    // it, moved when the host held the name to one line. Trimming only the first line's top keeps
    // the first line exactly where a wrapping name has it, and a one-line name one title line tall.
    val titleStyle = look.title.copy(
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Proportional, LineHeightStyle.Trim.FirstLineTop),
    )
    Layout(
        modifier = modifier.semantics(mergeDescendants = true) {},
        content = {
            ConsoleTag(tag, tone, look, filled = filled)
            if (point != null) Box(Modifier.size(6.dp).background(point))
            BasicText(
                text = words,
                style = titleStyle.copy(color = look.ink),
                softWrap = true,
                overflow = if (held) TextOverflow.Ellipsis else TextOverflow.Clip,
                maxLines = if (held) maxLines.coerceAtLeast(1) else Int.MAX_VALUE,
            )
            if (end != null) {
                BasicText(text = AnnotatedString(end), style = look.body.copy(color = look.dim, textAlign = TextAlign.End), softWrap = true)
            }
        },
    ) { measurables, constraints ->
        val gap = 8.dp.roundToPx()
        val pointSize = 6.dp.roundToPx()
        val pointGap = 6.dp.roundToPx()
        val bounded = constraints.hasBoundedWidth
        val maxW = if (bounded) constraints.maxWidth else Int.MAX_VALUE
        var i = 0
        val tagM = measurables[i++]
        val pointM = if (point != null) measurables[i++] else null
        val textM = measurables[i++]
        val endM = if (end != null) measurables[i] else null

        val tagP = tagM.measure(Constraints(maxWidth = maxW))
        val pointP = pointM?.measure(Constraints.fixed(pointSize, pointSize))
        val lead = tagP.width + gap + (if (pointP != null) pointSize + pointGap else 0)
        val left = (maxW - lead).coerceAtLeast(0)
        // Change 14: the name keeps its room and `end` gets what's left, at most 55% of the space
        // beside the tag; a longer `end` wraps its words, aligned to the end.
        val endP = endM?.let { m ->
            val cap = if (bounded) consoleEndRoom(left, gap, textM, m) else Int.MAX_VALUE
            m.measure(Constraints(maxWidth = minOf(m.maxIntrinsicWidth(Constraints.Infinity), cap)))
        }
        val endRoom = if (endP != null) gap + endP.width else 0
        val textMax = if (bounded) (left - endRoom).coerceAtLeast(0) else Int.MAX_VALUE
        val textP = textM.measure(Constraints(maxWidth = textMax))

        val w = if (bounded) constraints.maxWidth
        else maxOf(lead + textP.width + endRoom, constraints.minWidth)
        fun base(p: androidx.compose.ui.layout.Placeable): Int =
            p[FirstBaseline].takeIf { it != AlignmentLine.Unspecified } ?: p.height
        val tagB = base(tagP)
        val textB = base(textP)
        val endB = endP?.let(::base) ?: 0
        val b = maxOf(tagB, textB, endB)
        val tagY = b - tagB
        val textY = b - textB
        val endY = if (endP != null) b - endB else 0
        val lineMiddle = textY + titleStyle.lineHeight.roundToPx() / 2
        val pointY = lineMiddle - pointSize / 2
        val h = maxOf(
            tagY + tagP.height,
            textY + textP.height,
            if (endP != null) endY + endP.height else 0,
            if (pointP != null) pointY + pointSize else 0,
            constraints.minHeight,
        )
        layout(w, h) {
            tagP.placeRelative(0, tagY)
            var x = tagP.width + gap
            if (pointP != null) {
                pointP.placeRelative(x, pointY)
                x += pointSize + pointGap
            }
            textP.placeRelative(x, textY)
            endP?.placeRelative(w - endP.width, endY)
        }
    }
}

/** A session's name. */
@Composable
fun ConsoleTitle(text: String, look: ConsoleLook, modifier: Modifier = Modifier, tone: Color = look.ink) {
    BasicText(text = AnnotatedString(text), modifier = modifier, style = look.title.copy(color = tone), softWrap = true)
}

/** Where a session runs: `project@place after`. */
@Composable
fun ConsoleWhere(
    project: String,
    look: ConsoleLook,
    modifier: Modifier = Modifier,
    place: String? = null,
    after: String? = null,
) {
    val words = buildAnnotatedString {
        append(project)
        withStyle(SpanStyle(color = look.dim)) {
            if (place != null) { append("@"); append(place) }
            if (after != null) { append(" "); append(after) }
        }
    }
    BasicText(text = words, modifier = modifier, style = look.body.copy(color = look.muted), softWrap = true)
}

/** A line of a card, with an optional mark before and dim words after. */
@Composable
fun ConsoleLine(
    text: String,
    look: ConsoleLook,
    modifier: Modifier = Modifier,
    tone: Color = look.muted,
    mark: String? = null,
    markTone: Color = look.live,
    after: String? = null,
    maxLines: Int = Int.MAX_VALUE,
) {
    val words = buildAnnotatedString {
        if (mark != null) {
            withStyle(SpanStyle(color = markTone, fontWeight = FontWeight.Bold)) { append(mark) }
            append(" ")
        }
        append(text)
        if (after != null) {
            withStyle(SpanStyle(color = look.dim)) { append(" "); append(after) }
        }
    }
    // Change 6: only when the host holds the line to a few lines is it cut, and then with "…".
    // BasicText's semantics keep the whole text, so screen readers still hear all of it.
    val held = maxLines != Int.MAX_VALUE
    BasicText(
        text = words,
        modifier = modifier,
        style = look.body.copy(color = tone),
        softWrap = true,
        overflow = if (held) TextOverflow.Ellipsis else TextOverflow.Clip,
        maxLines = if (held) maxLines.coerceAtLeast(1) else Int.MAX_VALUE,
    )
}

/** The exact command something asks to run, in full, in a dark box. */
@Composable
fun ConsoleCommand(
    text: String,
    look: ConsoleLook,
    modifier: Modifier = Modifier,
    mark: String = "$",
    markTone: Color = look.ask,
) {
    val words = buildAnnotatedString {
        withStyle(SpanStyle(color = markTone, fontWeight = FontWeight.Bold)) { append(mark) }
        append(" ")
        append(text)
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(look.ground)
            .border(1.dp, look.line)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        BasicText(text = words, style = look.body.copy(color = look.ink), softWrap = true)
    }
}

/** A fact as a key and its value. */
data class ConsolePair(val key: String, val value: String, val tone: Color? = null)

/** One key and value: the key dim, the value in its tone or ink. */
@Composable
fun ConsoleValue(pair: ConsolePair, look: ConsoleLook, modifier: Modifier = Modifier) {
    BasicText(text = consolePairWords(pair, look), modifier = modifier, style = look.body.copy(color = pair.tone ?: look.ink), softWrap = true)
}

private fun consolePairWords(pair: ConsolePair, look: ConsoleLook): AnnotatedString = buildAnnotatedString {
    if (pair.key.isNotEmpty()) {
        withStyle(SpanStyle(color = look.dim)) { append(pair.key) }
        append(" ")
    }
    append(pair.value)
}

/**
 * Change 9: a pair that keeps to one line. Drawn exactly as [ConsoleValue] when it has its natural
 * width; given less, it's cut at its end with "…" (and clipped to its box, so at nothing it shows
 * nothing). Its semantics text stays the whole pair.
 */
@Composable
private fun ConsoleOneLineValue(pair: ConsolePair, look: ConsoleLook) {
    BasicText(
        text = consolePairWords(pair, look),
        modifier = Modifier.clipToBounds(),
        style = look.body.copy(color = pair.tone ?: look.ink),
        softWrap = false,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * Facts in a row, wrapping between pairs. [end], when given, sits against the end edge: on the last
 * line when it fits there 12 dp clear of the other pairs, else on a line of its own under them.
 */
@Composable
fun ConsolePairs(
    pairs: List<ConsolePair>,
    look: ConsoleLook,
    modifier: Modifier = Modifier,
    end: ConsolePair? = null,
    oneLine: Boolean = false,
) {
    if (pairs.isEmpty() && end == null) return
    if (oneLine) {
        ConsoleOneLinePairs(pairs, look, modifier, end)
        return
    }
    ConsoleFlow(gap = 12, lineGap = 2, modifier = modifier, lastAtEnd = end != null) {
        pairs.forEach { ConsoleValue(it, look) }
        if (end != null) ConsoleValue(end, look)
    }
}

/**
 * Change 9: [ConsolePairs] on one line that never wraps. [end] keeps its whole width against the end
 * edge, at least 12 dp clear of the pairs; the pairs follow from the start 12 dp apart and, when they
 * don't all fit, the first gives way (cut with "…", down to nothing if it must), then the next.
 */
@Composable
private fun ConsoleOneLinePairs(pairs: List<ConsolePair>, look: ConsoleLook, modifier: Modifier, end: ConsolePair?) {
    Layout(
        modifier = modifier,
        content = {
            pairs.forEach { ConsoleOneLineValue(it, look) }
            if (end != null) ConsoleOneLineValue(end, look)
        },
    ) { measurables, constraints ->
        val gap = 12.dp.roundToPx()
        val bounded = constraints.hasBoundedWidth
        val maxW = if (bounded) constraints.maxWidth else Int.MAX_VALUE
        val pairMs = if (end != null) measurables.dropLast(1) else measurables
        val endM = if (end != null) measurables.last() else null
        val natural = pairMs.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        // `end` keeps its whole width; only wider than the whole room is it cut to the room.
        val endP = endM?.let { m -> m.measure(Constraints(maxWidth = minOf(m.maxIntrinsicWidth(Constraints.Infinity), maxW))) }
        val n = pairMs.size
        val room = if (endP != null && n > 0) maxW - endP.width - gap else maxW
        // How wide each pair is drawn: whole, unless the line is short; then the first gives way,
        // down to nothing, then the next. A pair at nothing takes its gap with it.
        val widths = natural.toIntArray()
        if (bounded) {
            fun need(from: Int): Long {
                var t = 0L
                for (i in from until n) t += widths[i]
                return t + gap.toLong() * (n - from - 1).coerceAtLeast(0)
            }
            var k = 0
            while (k < n && need(k) > room) {
                val rest = need(k + 1) + (if (k + 1 < n) gap else 0)
                val give = (room - rest).coerceAtLeast(0L).toInt()
                if (give > 0) { widths[k] = minOf(widths[k], give); break }
                widths[k] = 0
                k++
            }
        }
        val pairPs = pairMs.mapIndexed { i, m -> m.measure(Constraints(minWidth = widths[i], maxWidth = widths[i])) }
        val xs = IntArray(n)
        var x = 0
        var any = false
        for (i in 0 until n) {
            if (widths[i] == 0) { xs[i] = x; continue }
            if (any) x += gap
            xs[i] = x
            x += widths[i]
            any = true
        }
        val w = when {
            endP != null && bounded -> constraints.maxWidth
            endP != null -> maxOf(x + (if (any) gap else 0) + endP.width, constraints.minWidth)
            else -> x.coerceIn(constraints.minWidth, maxW)
        }
        val h = maxOf(pairPs.maxOfOrNull { it.height } ?: 0, endP?.height ?: 0, constraints.minHeight)
        layout(w, h) {
            pairPs.forEachIndexed { i, p -> p.placeRelative(xs[i], 0) }
            endP?.placeRelative(w - endP.width, 0)
        }
    }
}

/** A group's name over its cards, with an optional count. */
@Composable
fun ConsoleHeading(
    name: String,
    count: Int?,
    look: ConsoleLook,
    modifier: Modifier = Modifier,
    tone: Color = look.ink,
    said: String? = null,
    folded: Boolean? = null,
    onToggle: (() -> Unit)? = null,
    foldedWords: String? = null,
    openWords: String? = null,
) {
    val words = buildAnnotatedString {
        append(name)
        if (count != null) {
            withStyle(SpanStyle(color = look.dim, fontWeight = FontWeight.Normal)) { append(" "); append(count.toString()) }
        }
    }
    if (folded != null) {
        ConsoleFoldingHeading(words, name, count, look, modifier, tone, said, folded, onToggle, foldedWords, openWords)
        return
    }
    BasicText(
        text = words,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = look.side, end = look.side, top = 20.dp, bottom = 8.dp)
            .semantics {
                heading()
                if (said != null) contentDescription = said
            },
        style = look.heading.copy(color = tone),
        softWrap = true,
    )
}

/**
 * Change 8 and 11: the heading of a group that folds. The name sits where the plain heading's words
 * sit (`side` at both ends, 20 dp above, 8 dp below). The count (`dim`, normal weight) and a drawn
 * triangle in `dim`, 8 dp after it, sit together at the row's end against the end `side`, level with
 * the middle of the name's first line; the room between the name and them grows to fill the row.
 * With [onToggle] the whole row is one Button target (at least 48 dp tall) that is still a heading
 * and says its state. Screen readers hear the row's words as before ("name count"), from the row.
 */
@Composable
private fun ConsoleFoldingHeading(
    words: AnnotatedString,
    name: String,
    count: Int?,
    look: ConsoleLook,
    modifier: Modifier,
    tone: Color,
    said: String?,
    folded: Boolean,
    onToggle: (() -> Unit)?,
    foldedWords: String?,
    openWords: String?,
) {
    val row = if (onToggle != null) {
        val state = if (folded) foldedWords else openWords
        Modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = said ?: name,
                role = Role.Button,
                onClick = onToggle,
            )
            .semantics {
                if (state != null) stateDescription = state
            }
    } else {
        Modifier
    }
    // What a screen reader hears is the same as before Change 11: one heading whose words are the
    // name and the count ("working 5"), or `said`. The drawn parts are hidden from it.
    val spoken = Modifier.semantics {
        heading()
        text = words
        if (said != null) contentDescription = said
    }
    val markTone = look.dim
    val lineHeight = look.heading.lineHeight
    Layout(
        modifier = modifier
            .fillMaxWidth()
            .then(row)
            .then(spoken)
            .heightIn(min = 48.dp)
            .padding(start = look.side, end = look.side, top = 20.dp, bottom = 8.dp),
        content = {
            BasicText(
                text = name,
                modifier = Modifier.testTag(ConsoleHeadingNameTag).clearAndSetSemantics {},
                style = look.heading.copy(color = tone),
                softWrap = true,
            )
            if (count != null) {
                BasicText(
                    text = count.toString(),
                    modifier = Modifier.testTag(ConsoleHeadingCountTag).clearAndSetSemantics {},
                    style = look.heading.copy(color = look.dim, fontWeight = FontWeight.Normal),
                    softWrap = true,
                )
            }
            Canvas(Modifier.size(8.dp).testTag(ConsoleHeadingMarkTag).clearAndSetSemantics {}) {
                val w = size.width
                val h = size.height
                val path = Path()
                if (folded) {
                    // Pointing to the end: right in left-to-right, left in right-to-left.
                    if (layoutDirection == LayoutDirection.Ltr) {
                        path.moveTo(0f, 0f); path.lineTo(w, h / 2f); path.lineTo(0f, h)
                    } else {
                        path.moveTo(w, 0f); path.lineTo(0f, h / 2f); path.lineTo(w, h)
                    }
                } else {
                    path.moveTo(0f, h * 0.125f); path.lineTo(w, h * 0.125f); path.lineTo(w / 2f, h * 0.875f)
                }
                path.close()
                drawPath(path, markTone)
            }
        },
    ) { measurables, constraints ->
        val gap = 8.dp.roundToPx()
        val between = 12.dp.roundToPx()
        val markSize = 8.dp.roundToPx()
        val bounded = constraints.hasBoundedWidth
        val maxW = if (bounded) constraints.maxWidth else Int.MAX_VALUE
        val nameM = measurables[0]
        val countM = if (count != null) measurables[1] else null
        val markM = measurables.last()
        val markP = markM.measure(Constraints.fixed(markSize, markSize))
        // The count keeps its natural width, but never more than half the row, so it can't starve
        // the name (a count is a few digits; this only matters on absurdly narrow rows).
        val countMax = if (bounded) ((maxW - markSize - gap) / 2).coerceAtLeast(0) else Int.MAX_VALUE
        val countP = countM?.measure(Constraints(maxWidth = countMax))
        val endW = markSize + (if (countP != null) countP.width + gap else 0)
        val nameMax = if (bounded) (maxW - endW - between).coerceAtLeast(0) else Int.MAX_VALUE
        val nameP = nameM.measure(Constraints(maxWidth = nameMax))
        val w = if (bounded) maxW else maxOf(nameP.width + between + endW, constraints.minWidth)
        val lineH = lineHeight.roundToPx()
        val markY = (lineH / 2 - markSize / 2).coerceAtLeast(0)
        val markX = w - markSize
        val countX = markX - gap - (countP?.width ?: 0)
        val h = maxOf(nameP.height, countP?.height ?: 0, markY + markSize, constraints.minHeight)
        layout(w, h) {
            nameP.placeRelative(0, 0)
            countP?.placeRelative(countX, 0)
            markP.placeRelative(markX, markY)
        }
    }
}

/** The test tags of [ConsoleHeading]'s name and count while it folds (Change 11). */
const val ConsoleHeadingNameTag = "ConsoleHeadingName"
const val ConsoleHeadingCountTag = "ConsoleHeadingCount"

/** The test tag of [ConsoleHeading]'s fold mark, for the host's tests and the kit's. */
const val ConsoleHeadingMarkTag = "ConsoleHeadingMark"

/**
 * A plain wrapping row: children left to right, [gap] dp between them, wrapping onto lines
 * [lineGap] dp apart. Each child is measured against the full line width, so a child wider
 * than a line wraps its own words. Children are top-aligned within a line.
 */
@Composable
internal fun ConsoleFlow(
    gap: Int,
    lineGap: Int,
    modifier: Modifier = Modifier,
    lastAtEnd: Boolean = false,
    content: @Composable () -> Unit,
) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val gapPx = gap.dp.roundToPx()
        val lineGapPx = lineGap.dp.roundToPx()
        val maxW = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
        val all = measurables.map { it.measure(Constraints(maxWidth = maxW)) }
        if (lastAtEnd && all.isNotEmpty()) {
            return@Layout consoleFlowWithEnd(all, gapPx, lineGapPx, maxW, constraints)
        }
        val placeables = all
        val xs = IntArray(placeables.size)
        val ys = IntArray(placeables.size)
        var x = 0
        var y = 0
        var lineH = 0
        var widest = 0
        var lineHasItem = false
        placeables.forEachIndexed { i, p ->
            if (lineHasItem && x + gapPx + p.width > maxW) {
                y += lineH + lineGapPx
                x = 0
                lineH = 0
                lineHasItem = false
            }
            if (lineHasItem) x += gapPx
            xs[i] = x
            ys[i] = y
            x += p.width
            widest = maxOf(widest, x)
            lineH = maxOf(lineH, p.height)
            lineHasItem = true
        }
        val w = if (constraints.hasBoundedWidth && constraints.hasFixedWidth) constraints.maxWidth
        else widest.coerceIn(constraints.minWidth, maxW)
        val h = (y + lineH).coerceAtLeast(constraints.minHeight)
        layout(w, h) { placeables.forEachIndexed { i, p -> p.placeRelative(xs[i], ys[i]) } }
    }
}

/** [ConsoleFlow] with its last child held against the end edge (see [ConsolePairs]). */
private fun androidx.compose.ui.layout.MeasureScope.consoleFlowWithEnd(
    all: List<androidx.compose.ui.layout.Placeable>,
    gapPx: Int,
    lineGapPx: Int,
    maxW: Int,
    constraints: Constraints,
): androidx.compose.ui.layout.MeasureResult {
    val placeables = all.dropLast(1)
    val endP = all.last()
    val xs = IntArray(placeables.size)
    val ys = IntArray(placeables.size)
    var x = 0
    var y = 0
    var lineH = 0
    var widest = 0
    var lineHasItem = false
    placeables.forEachIndexed { i, p ->
        if (lineHasItem && x + gapPx + p.width > maxW) {
            y += lineH + lineGapPx
            x = 0
            lineH = 0
            lineHasItem = false
        }
        if (lineHasItem) x += gapPx
        xs[i] = x
        ys[i] = y
        x += p.width
        widest = maxOf(widest, x)
        lineH = maxOf(lineH, p.height)
        lineHasItem = true
    }
    val clear = 12.dp.roundToPx()
    // The room's width: all of a bounded width, else just what the parts need.
    val w = if (constraints.hasBoundedWidth) constraints.maxWidth
    else maxOf(widest + if (lineHasItem) clear + endP.width else endP.width, constraints.minWidth)
    val endY: Int
    if (!lineHasItem) {
        endY = 0
        lineH = endP.height
    } else if (x + clear + endP.width <= w) {
        endY = y
        lineH = maxOf(lineH, endP.height)
    } else {
        y += lineH + lineGapPx
        endY = y
        lineH = endP.height
    }
    val h = (y + lineH).coerceAtLeast(constraints.minHeight)
    return layout(w, h) {
        placeables.forEachIndexed { i, p -> p.placeRelative(xs[i], ys[i]) }
        endP.placeRelative(w - endP.width, endY)
    }
}
