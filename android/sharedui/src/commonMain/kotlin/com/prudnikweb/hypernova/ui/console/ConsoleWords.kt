package com.prudnikweb.hypernova.ui.console

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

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
    Row(modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        ConsoleTag(tag, tone, look, Modifier.alignByBaseline(), filled = filled)
        Spacer(Modifier.width(8.dp))
        BasicText(
            text = AnnotatedString(words),
            modifier = Modifier.weight(1f).alignByBaseline(),
            style = look.strong.copy(color = tone),
            softWrap = true,
        )
        if (end != null) {
            Spacer(Modifier.width(8.dp))
            BasicText(
                text = AnnotatedString(end),
                modifier = Modifier.alignByBaseline(),
                style = look.body.copy(color = look.dim),
                softWrap = true,
            )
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
    BasicText(text = words, modifier = modifier, style = look.body.copy(color = tone), softWrap = true)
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
    val words = buildAnnotatedString {
        withStyle(SpanStyle(color = look.dim)) { append(pair.key) }
        append(" ")
        append(pair.value)
    }
    BasicText(text = words, modifier = modifier, style = look.body.copy(color = pair.tone ?: look.ink), softWrap = true)
}

/** Facts in a row, wrapping between pairs. */
@Composable
fun ConsolePairs(pairs: List<ConsolePair>, look: ConsoleLook, modifier: Modifier = Modifier) {
    if (pairs.isEmpty()) return
    ConsoleFlow(gap = 12, lineGap = 2, modifier = modifier) {
        pairs.forEach { ConsoleValue(it, look) }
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
) {
    val words = buildAnnotatedString {
        append(name)
        if (count != null) {
            withStyle(SpanStyle(color = look.dim, fontWeight = FontWeight.Normal)) { append(" "); append(count.toString()) }
        }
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
 * A plain wrapping row: children left to right, [gap] dp between them, wrapping onto lines
 * [lineGap] dp apart. Each child is measured against the full line width, so a child wider
 * than a line wraps its own words. Children are top-aligned within a line.
 */
@Composable
internal fun ConsoleFlow(gap: Int, lineGap: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val gapPx = gap.dp.roundToPx()
        val lineGapPx = lineGap.dp.roundToPx()
        val maxW = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
        val placeables = measurables.map { it.measure(Constraints(maxWidth = maxW)) }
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
