package com.prudnikweb.hypernova.ui.console

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

private fun consoleBase(p: Placeable): Int =
    p[FirstBaseline].takeIf { it != AlignmentLine.Unspecified } ?: p.height

/**
 * The frame of a text box: an optional [label] above, a square box holding the host's [field]
 * (with an optional [lead] glyph and [end] key), and [error] or [help] under it.
 */
@Composable
fun ConsoleField(
    look: ConsoleLook,
    field: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    help: String? = null,
    error: String? = null,
    enabled: Boolean = true,
    focused: Boolean = false,
    multiLine: Boolean = false,
    lead: (@Composable (tint: Color) -> Unit)? = null,
    end: (@Composable () -> Unit)? = null,
) {
    val outline = when {
        error != null -> look.stop
        focused -> look.live
        else -> look.line
    }
    val outlineWidth = if (error != null) 2.dp else 1.dp
    Column(modifier = modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f)) {
        if (label != null) {
            BasicText(
                AnnotatedString(label),
                style = look.strong.copy(color = if (error != null) look.stop else look.muted),
                softWrap = true,
            )
            Spacer(Modifier.height(6.dp))
        }
        val leadContent: @Composable () -> Unit = {
            if (lead != null) Box(Modifier.width(20.dp), contentAlignment = Alignment.Center) { lead(look.dim) }
        }
        val fieldContent: @Composable () -> Unit = { Box { field() } }
        val endContent: @Composable () -> Unit = {
            if (end != null) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { end() }
        }
        val lineMiddle = look.body.lineHeight
        Layout(
            contents = listOf(leadContent, fieldContent, endContent),
            modifier = Modifier
                .fillMaxWidth()
                .background(look.panel)
                .border(outlineWidth, outline)
                .then(if (error != null) Modifier.semantics { error(error) } else Modifier),
        ) { (leadMs, fieldMs, endMs), constraints ->
            val width = constraints.maxWidth
            val twelve = 12.dp.roundToPx()
            val eight = 8.dp.roundToPx()
            val min = 48.dp.roundToPx()
            val leadP = leadMs.firstOrNull()?.measure(Constraints(maxWidth = 20.dp.roundToPx(), maxHeight = constraints.maxHeight))
            val endP = endMs.firstOrNull()?.measure(Constraints.fixed(min, min))
            val fieldX = if (leadP != null) twelve + leadP.width + eight else twelve
            val fieldRight = if (endP != null) width - endP.width else width - twelve
            val fieldW = (fieldRight - fieldX).coerceAtLeast(0)
            val fieldP = fieldMs.first().measure(
                Constraints(minWidth = fieldW, maxWidth = fieldW, maxHeight = constraints.maxHeight),
            )
            val height: Int
            val fieldY: Int
            val middle: Int
            if (multiLine) {
                fieldY = twelve
                height = maxOf(min, twelve + fieldP.height + twelve)
                // Level with the field's first line (taken as one `body` line, the kit's type).
                middle = fieldY + minOf(fieldP.height, (lineMiddle.toPx()).toInt()) / 2
            } else {
                height = maxOf(min, fieldP.height)
                fieldY = (height - fieldP.height) / 2
                middle = height / 2
            }
            layout(width, height) {
                fieldP.placeRelative(fieldX, fieldY)
                leadP?.placeRelative(twelve, (middle - leadP.height / 2).coerceIn(0, (height - leadP.height).coerceAtLeast(0)))
                endP?.placeRelative(
                    width - endP.width,
                    (middle - endP.height / 2).coerceIn(0, (height - endP.height).coerceAtLeast(0)),
                )
            }
        }
        val under = error ?: help
        if (under != null) {
            Spacer(Modifier.height(4.dp))
            BasicText(
                AnnotatedString(under),
                style = look.body.copy(color = if (error != null) look.stop else look.dim),
                softWrap = true,
            )
        }
    }
}

/**
 * A note across a screen (info, a warning, an error): a panel with an outline and a solid bar in
 * [tone] down its start edge, the tag of [word] and [title], optional [body], an [action] button and
 * a dismiss key at the top end.
 */
@Composable
fun ConsoleNote(
    word: String, tone: Color, title: String, look: ConsoleLook,
    modifier: Modifier = Modifier,
    body: String? = null,
    action: String? = null, onAction: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null, dismissLabel: String? = null,
    dismissMark: (@Composable (tint: Color) -> Unit)? = null,
) {
    val hasAction = action != null && onAction != null
    val wordsContent: @Composable () -> Unit = {
        ConsoleNoteWords(word, tone, title, body, look, Modifier.semantics(mergeDescendants = true) {})
    }
    val barContent: @Composable () -> Unit = { Box(Modifier.background(tone)) }
    val actionContent: @Composable () -> Unit = {
        if (hasAction) ConsoleButton(action!!, onAction!!, tone, look, filled = false)
    }
    val dismissContent: @Composable () -> Unit = {
        if (onDismiss != null) {
            Box(
                Modifier
                    .size(48.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClickLabel = dismissLabel,
                        role = Role.Button,
                        onClick = onDismiss,
                    )
                    .then(if (dismissLabel != null) Modifier.semantics { contentDescription = dismissLabel } else Modifier),
                contentAlignment = Alignment.Center,
            ) { dismissMark?.invoke(look.dim) }
        }
    }
    Layout(
        contents = listOf(barContent, wordsContent, actionContent, dismissContent),
        modifier = modifier
            .fillMaxWidth()
            .background(look.panel)
            .border(1.dp, tone.copy(alpha = tone.alpha * 0.55f)),
    ) { (barMs, wordsMs, actionMs, dismissMs), constraints ->
        val width = constraints.maxWidth
        val one = 1.dp.roundToPx().coerceAtLeast(1)
        val bar = 3.dp.roundToPx()
        val start = one + bar + 12.dp.roundToPx()
        val endPad = 12.dp.roundToPx()
        val ten = 10.dp.roundToPx()
        val dismissP = dismissMs.firstOrNull()?.measure(Constraints.fixed(48.dp.roundToPx(), 48.dp.roundToPx()))
        // The words keep clear of the dismiss target, which sits in the box's top end corner.
        val right = if (dismissP != null) width - dismissP.width else width - endPad
        val inner = (right - start).coerceAtLeast(0)
        val wordsP = wordsMs.first().measure(Constraints(minWidth = inner, maxWidth = inner))
        val actionP = actionMs.firstOrNull()?.measure(Constraints(maxWidth = inner))
        val actionY = ten + wordsP.height + ten
        val contentBottom = if (actionP != null) actionY + actionP.height else ten + wordsP.height
        val height = maxOf(contentBottom + ten, dismissP?.height ?: 0, constraints.minHeight)
        val barP = barMs.first().measure(Constraints.fixed(bar, (height - 2 * one).coerceAtLeast(0)))
        layout(width, height) {
            barP.placeRelative(one, one)
            wordsP.placeRelative(start, ten)
            actionP?.placeRelative(start, actionY)
            dismissP?.placeRelative(width - dismissP.width, 0)
        }
    }
}

/** The note's words: the tag beside the title (level with its first line), the body under the title. */
@Composable
private fun ConsoleNoteWords(word: String, tone: Color, title: String, body: String?, look: ConsoleLook, modifier: Modifier) {
    Layout(
        modifier = modifier,
        content = {
            ConsoleTag(word, tone, look, filled = true)
            BasicText(AnnotatedString(title), style = look.strong.copy(color = look.ink), softWrap = true)
            if (body != null) BasicText(AnnotatedString(body), style = look.body.copy(color = look.muted), softWrap = true)
        },
    ) { ms, constraints ->
        val width = constraints.maxWidth
        val gap = 8.dp.roundToPx()
        val tagP = ms[0].measure(Constraints(maxWidth = width))
        val textX = (tagP.width + gap).coerceAtMost(width)
        val textW = (width - textX).coerceAtLeast(0)
        val titleP = ms[1].measure(Constraints(maxWidth = textW))
        val bodyP = ms.getOrNull(2)?.measure(Constraints(maxWidth = textW))
        val b = maxOf(consoleBase(tagP), consoleBase(titleP))
        val tagY = b - consoleBase(tagP)
        val titleY = b - consoleBase(titleP)
        val firstBottom = maxOf(tagY + tagP.height, titleY + titleP.height)
        val bodyY = firstBottom + 4.dp.roundToPx()
        val height = maxOf(if (bodyP != null) bodyY + bodyP.height else firstBottom, constraints.minHeight)
        layout(width, height) {
            tagP.placeRelative(0, tagY)
            titleP.placeRelative(textX, titleY)
            bodyP?.placeRelative(textX, bodyY)
        }
    }
}

/** What a list shows when it has nothing: a mark, a title, a body and an action, at the start. */
@Composable
fun ConsoleEmpty(
    title: String, look: ConsoleLook,
    modifier: Modifier = Modifier,
    body: String? = null,
    mark: (@Composable (tint: Color) -> Unit)? = null,
    action: String? = null, onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(look.panel)
            .border(1.dp, look.line)
            .padding(16.dp),
    ) {
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
            if (mark != null) {
                Box { mark(look.dim) }
                Spacer(Modifier.height(10.dp))
            }
            BasicText(AnnotatedString(title), style = look.title.copy(color = look.muted), softWrap = true)
            if (body != null) {
                Spacer(Modifier.height(4.dp))
                BasicText(AnnotatedString(body), style = look.body.copy(color = look.dim), softWrap = true)
            }
        }
        if (action != null && onAction != null) {
            Spacer(Modifier.height(14.dp))
            ConsoleButton(action, onAction, look.ink, look, filled = false)
        }
    }
}

/**
 * A key and its value as a row: the key at most 45% of the row, 16 dp, the value in the rest, both
 * wrapping. Optionally one touch target (tap and long press).
 */
@Composable
fun ConsoleFact(
    key: String, value: String, look: ConsoleLook,
    modifier: Modifier = Modifier,
    tone: Color? = null,
    onClick: (() -> Unit)? = null, onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null, onLongClickLabel: String? = null,
) {
    ConsoleFactRow(key, value, look, modifier, tone, onClick, onClickLabel, onLongClick, onLongClickLabel, column = null)
}

/**
 * The key column shared by every fact in one [ConsoleFacts]: its width in px, written by
 * [ConsoleFacts]' layout before it measures its facts, read by each fact's layout.
 */
internal class ConsoleFactsColumn {
    var px by mutableIntStateOf(0)
    var last = -1
}

/** Marks a child of [ConsoleFacts] as a fact and carries its key, so the column can be measured. */
private data class ConsoleFactsKey(val key: String)

/** What [ConsoleFacts]' content can draw: [fact]s (and ordinary composables between them). */
@Stable
class ConsoleFactsScope internal constructor(
    private val look: ConsoleLook,
    private val column: ConsoleFactsColumn,
) {
    /** A fact as [ConsoleFact] draws it, its value starting where every other fact's value starts. */
    @Composable
    fun fact(
        key: String, value: String,
        modifier: Modifier = Modifier,
        tone: Color? = null,
        onClick: (() -> Unit)? = null, onClickLabel: String? = null,
        onLongClick: (() -> Unit)? = null, onLongClickLabel: String? = null,
    ) {
        ConsoleFactRow(
            key, value, look, Modifier.layoutId(ConsoleFactsKey(key)).then(modifier), tone,
            onClick, onClickLabel, onLongClick, onLongClickLabel, column = column,
        )
    }
}

/**
 * Facts one under the other whose values all start at the same place: every key is drawn in one
 * column as wide as the widest key on one line (at most 45% of the width), every value 16 dp after it.
 * Other composables between the facts take the full width and don't change the column.
 */
@Composable
fun ConsoleFacts(look: ConsoleLook, modifier: Modifier = Modifier, content: @Composable ConsoleFactsScope.() -> Unit) {
    val column = remember { ConsoleFactsColumn() }
    val scope = remember(look, column) { ConsoleFactsScope(look, column) }
    val measurer = rememberTextMeasurer()
    val keyStyle = look.body
    Layout(modifier = modifier, content = { scope.content() }) { ms, constraints ->
        val bounded = constraints.hasBoundedWidth
        val keys = ms.mapNotNull { (it.layoutId as? ConsoleFactsKey)?.key }
        val widest = keys.maxOfOrNull { k ->
            if (k.isEmpty()) 0
            else measurer.measure(AnnotatedString(k), keyStyle, softWrap = false, maxLines = 1).size.width
        } ?: 0
        val cap = if (bounded) (constraints.maxWidth * 0.45f).toInt() else Int.MAX_VALUE
        val col = minOf(widest, cap)
        if (column.last != col) {
            column.last = col
            column.px = col
        }
        val childConstraints = if (bounded) {
            Constraints(minWidth = constraints.maxWidth, maxWidth = constraints.maxWidth)
        } else Constraints()
        val ps = ms.map { it.measure(childConstraints) }
        val width = if (bounded) constraints.maxWidth else maxOf(ps.maxOfOrNull { it.width } ?: 0, constraints.minWidth)
        val height = maxOf(ps.sumOf { it.height }, constraints.minHeight)
        layout(width, height) {
            var y = 0
            ps.forEach { p ->
                p.placeRelative(0, y)
                y += p.height
            }
        }
    }
}

/**
 * One fact's row. With [column] null it is [ConsoleFact] exactly; with [column] the key is drawn in
 * that shared column and the value starts 16 dp after the column.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConsoleFactRow(
    key: String, value: String, look: ConsoleLook,
    modifier: Modifier,
    tone: Color?,
    onClick: (() -> Unit)?, onClickLabel: String?,
    onLongClick: (() -> Unit)?, onLongClickLabel: String?,
    column: ConsoleFactsColumn?,
) {
    val target = onClick != null || onLongClick != null
    val touch = if (target) {
        Modifier.combinedClickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            role = Role.Button,
            onClickLabel = onClickLabel,
            onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick,
            onClick = onClick ?: {},
        )
    } else Modifier.semantics(mergeDescendants = true) {}
    val minH = if (target) 48.dp else 32.dp
    Layout(
        modifier = modifier.then(touch),
        content = {
            BasicText(AnnotatedString(key), style = look.body.copy(color = look.dim), softWrap = true)
            BasicText(AnnotatedString(value), style = look.body.copy(color = tone ?: look.ink), softWrap = true)
        },
    ) { (keyM, valueM), constraints ->
        val bounded = constraints.hasBoundedWidth
        val gap = 16.dp.roundToPx()
        val six = 6.dp.roundToPx()
        val keyP: Placeable
        val valueX: Int
        if (column == null) {
            val keyMax = if (bounded) (constraints.maxWidth * 0.45f).toInt() else Constraints.Infinity
            keyP = keyM.measure(Constraints(maxWidth = keyMax))
            valueX = keyP.width + gap
        } else {
            // The shared column (never wider than the row itself); the key wraps inside it.
            val col = if (bounded) column.px.coerceAtMost(constraints.maxWidth) else column.px
            keyP = keyM.measure(Constraints(maxWidth = col.coerceAtLeast(0)))
            valueX = col + gap
        }
        val valueMax = if (bounded) (constraints.maxWidth - valueX).coerceAtLeast(0) else Constraints.Infinity
        val valueP = valueM.measure(Constraints(maxWidth = valueMax))
        val width = if (bounded) constraints.maxWidth else maxOf(valueX + valueP.width, constraints.minWidth)
        val words = maxOf(keyP.height, valueP.height)
        val height = maxOf(words + 2 * six, minH.roundToPx(), constraints.minHeight)
        // The words stay put; any extra room (the 32 or 48 dp minimum) goes equally above and below.
        val y = (height - words) / 2
        layout(width, height) {
            keyP.placeRelative(0, y)
            valueP.placeRelative(valueX, y)
        }
    }
}

/**
 * A heading over a section's parts: [heading] (a heading for screen readers) with [end] at the end
 * edge, an optional [note], then 10 dp and the [content], 8 dp between each two children.
 */
@Composable
fun ConsoleSection(
    heading: String, look: ConsoleLook,
    modifier: Modifier = Modifier,
    note: String? = null,
    end: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Layout(
            modifier = Modifier.fillMaxWidth(),
            content = {
                BasicText(
                    AnnotatedString(heading),
                    modifier = Modifier.semantics { heading() },
                    style = look.title.copy(color = look.ink),
                    softWrap = true,
                )
                if (end != null) BasicText(AnnotatedString(end), style = look.body.copy(color = look.dim, textAlign = TextAlign.End), softWrap = true)
            },
        ) { ms, constraints ->
            val width = constraints.maxWidth
            val gap = 10.dp.roundToPx()
            // Change 14: the heading keeps its room; `end` gets what's left, at most 55% of the row.
            val endP = ms.getOrNull(1)?.let { m ->
                m.measure(Constraints(maxWidth = minOf(m.maxIntrinsicWidth(Constraints.Infinity), consoleEndRoom(width, gap, ms[0], m))))
            }
            val headW = (width - (if (endP != null) endP.width + gap else 0)).coerceAtLeast(0)
            val headP = ms[0].measure(Constraints(maxWidth = headW))
            val b = maxOf(consoleBase(headP), endP?.let(::consoleBase) ?: 0)
            val headY = b - consoleBase(headP)
            val endY = if (endP != null) b - consoleBase(endP) else 0
            val height = maxOf(headY + headP.height, if (endP != null) endY + endP.height else 0, constraints.minHeight)
            layout(width, height) {
                headP.placeRelative(0, headY)
                endP?.placeRelative(width - endP.width, endY)
            }
        }
        if (note != null) {
            Spacer(Modifier.height(2.dp))
            BasicText(AnnotatedString(note), style = look.body.copy(color = look.muted), softWrap = true)
        }
        Spacer(Modifier.height(10.dp))
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}
