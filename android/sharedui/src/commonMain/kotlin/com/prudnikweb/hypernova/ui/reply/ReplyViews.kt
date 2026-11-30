package com.prudnikweb.hypernova.ui.reply

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.reply.DiffKind
import com.prudnikweb.hypernova.data.reply.PatchLine
import com.prudnikweb.hypernova.data.reply.ReplyBlock
import com.prudnikweb.hypernova.data.reply.diffLines
import com.prudnikweb.hypernova.data.reply.ReplyDoc
import com.prudnikweb.hypernova.data.reply.parseBlocks

/** The gap between a mark's column and the words' column. */
internal val MarkGap = 10.dp

/** The marks rows use; a mark's column is as wide as the widest of them, so every row's words line up. */
internal val RowMarks = listOf("●", ">", "!")

/**
 * A row's mark ("●", ">") in a column of its own: on, or blinking about once a second unless still.
 * In a monospaced font every mark is one cell, so the column is the mark's own width; when a font draws one
 * of them from a fallback, the column takes the widest so the words of every row still start in one place.
 */
@Composable
internal fun Mark(
    text: String,
    style: TextStyle,
    color: Color,
    blink: Boolean,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
) {
    Box(modifier) {
        for (m in RowMarks) if (m != text) {
            BasicText(m, Modifier.graphicsLayer { alpha = 0f }.clearAndSetSemantics { }, style = style)
        }
        if (!visible) {
            BasicText(text, Modifier.graphicsLayer { alpha = 0f }.clearAndSetSemantics { }, style = style)
            return@Box
        }
        val alpha = if (blink) {
            val transition = rememberInfiniteTransition(label = "mark")
            transition.animateFloat(
                initialValue = 1f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    keyframes {
                        durationMillis = 1000
                        1f at 0 using LinearEasing
                        1f at 499 using LinearEasing
                        0f at 500 using LinearEasing
                        0f at 999 using LinearEasing
                    },
                    RepeatMode.Restart,
                ),
                label = "blink",
            )
        } else null
        BasicText(
            text,
            Modifier.graphicsLayer { if (alpha != null) this.alpha = alpha.value },
            style = style.copy(color = color),
        )
    }
}

/** The agent's reply: its dot, then its blocks. who: said to screen readers for the dot. */
@Composable
fun ReplyLine(
    text: String,
    look: ChatLook,
    calls: ChatCalls,
    who: String,
    modifier: Modifier = Modifier,
    streaming: Boolean = false,
    selectable: Boolean = true,
    below: (@Composable () -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth()) {
        Mark(
            "●", look.text, if (streaming) look.accent else look.ink, blink = streaming && !look.still,
            Modifier.alignByBaseline().clearAndSetSemantics { contentDescription = who },
        )
        Spacer(Modifier.width(MarkGap))
        Column(Modifier.weight(1f).alignByBaseline()) {
            if (selectable) {
                SelectionContainer {
                    ReplyBody(text, look, calls, Modifier.fillMaxWidth(), streaming, look.ink)
                }
            } else {
                ReplyBody(text, look, calls, Modifier.fillMaxWidth(), streaming, look.ink)
            }
            if (below != null) {
                Spacer(Modifier.height(8.dp))
                below()
            }
        }
    }
}

/** A reply's blocks alone, with no dot. tone: a paragraph's colour. */
@Composable
fun ReplyBody(
    text: String,
    look: ChatLook,
    calls: ChatCalls,
    modifier: Modifier = Modifier,
    streaming: Boolean = false,
    tone: Color = look.ink,
) {
    val blocks = remember(text, streaming) { parseBlocks(text, streaming) }
    Column(modifier) {
        blocks.forEachIndexed { i, block ->
            if (i > 0) {
                val tight = block is ReplyBlock.Bullet && blocks[i - 1] is ReplyBlock.Bullet
                Spacer(Modifier.height(if (tight) 2.dp else 8.dp))
            }
            BlockView(block, look, calls, tone, Modifier.fillMaxWidth(), first = i == 0)
        }
    }
}

/** A read document as a lazy list's rows, one block to a row. */
fun LazyListScope.replyRows(
    doc: ReplyDoc,
    look: ChatLook,
    calls: ChatCalls,
    rowModifier: Modifier = Modifier,
    tone: Color = look.ink,
) {
    items(doc.blocks.size) { i ->
        BlockView(doc.blocks[i], look, calls, tone, rowModifier.fillMaxWidth(), first = true)
    }
}

@Composable
internal fun BlockView(block: ReplyBlock, look: ChatLook, calls: ChatCalls, tone: Color, modifier: Modifier, first: Boolean) {
    when (block) {
        is ReplyBlock.Para -> {
            val s = remember(block.text, look, calls) { replyInline(block.text, look, calls) }
            BasicText(s, modifier, style = look.text.copy(color = tone))
        }
        is ReplyBlock.Heading -> {
            val s = remember(block.text, look, calls) { replyInline(block.text, look, calls) }
            val style = (if (block.level <= 2) look.heading else look.text).copy(color = look.ink, fontWeight = FontWeight.Bold)
            BasicText(
                s,
                modifier.padding(top = if (first) 0.dp else 4.dp).semantics { heading() },
                style = style,
            )
        }
        is ReplyBlock.Bullet -> {
            val s = remember(block.text, look, calls) { replyInline(block.text, look, calls) }
            Row(modifier.padding(start = 14.dp * block.indent)) {
                BasicText(if (block.mark == "•") "-" else block.mark, style = look.text.copy(color = look.faint))
                Spacer(Modifier.width(8.dp))
                BasicText(s, Modifier.weight(1f), style = look.text.copy(color = tone))
            }
        }
        is ReplyBlock.Code -> CodeBox(block.text, look, calls, modifier, paths = block.paths && !block.diff, diff = block.diff)
        is ReplyBlock.Mermaid -> {
            val diagram = calls.diagram
            if (diagram != null) Box(modifier) { diagram(block.source) } else CodeBox(block.source, look, calls, modifier)
        }
        is ReplyBlock.Table -> TableBox(block.table, look, calls, tone, modifier)
        ReplyBlock.Rule -> Box(modifier.padding(vertical = 6.dp).fillMaxWidth().height(1.dp).background(look.rule))
    }
}

/**
 * A code box. endRoom: extra room kept at its end for a control the host lays over its corner. paths: its pictures' paths are links.
 * diff: a diff block; each line is coloured by its kind (diffLines), additions and removals on a band the box's inside width.
 */
@Composable
fun CodeBox(
    text: String,
    look: ChatLook,
    calls: ChatCalls,
    modifier: Modifier = Modifier,
    endRoom: Dp = 0.dp,
    paths: Boolean = false,
    diff: Boolean = false,
) {
    val copy = remember(text, calls) { { calls.copy(text, ReplyWords.copyCode) } }
    val lines = remember(text, diff) { if (diff) diffLines(text) else emptyList() }
    val shown: AnnotatedString = remember(text, paths, diff, look, calls) {
        when {
            diff -> diffText(text, lines, look)
            paths -> ownerText(text, look, calls)
            else -> AnnotatedString(text)
        }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val accent = look.accent.copy(alpha = look.accent.alpha * 0.6f)
    val boxed = calls.longPressCopies(
        modifier
            .fillMaxWidth()
            .semantics { customActions = listOf(CustomAccessibilityAction(ReplyWords.copyCode) { copy(); true }) },
        text,
        copy,
    )
    Box(
        boxed
            .background(look.codeFill, RectangleShape)
            .drawBehind { if (diff) layout?.let { drawBands(it, lines, look) } }
            .drawWithContent {
                drawContent()
                val bar = 3.dp.toPx()
                val x = if (layoutDirection == LayoutDirection.Rtl) size.width - bar else 0f
                drawRect(accent, Offset(x, 0f), Size(bar, size.height))
            }
            .border(1.dp, look.rule, RectangleShape)
            .padding(start = 3.dp + 10.dp, end = 10.dp + endRoom, top = 8.dp, bottom = 8.dp)
    ) {
        // The words take only the width their lines need, wrapping at the inside edge.
        BasicText(shown, style = look.code.copy(color = look.ink), onTextLayout = { layout = it })
    }
}

/** A diff's line colours: addition accent, removal danger at 90%, header muted, context ink (the text's own colour). */
private fun diffText(text: String, lines: List<PatchLine>, look: ChatLook): AnnotatedString {
    val b = AnnotatedString.Builder(text)
    for (line in lines) {
        val color = when (line.category) {
            DiffKind.Addition -> look.accent
            DiffKind.Removal -> look.danger.copy(alpha = look.danger.alpha * 0.9f)
            DiffKind.Header -> look.muted
            DiffKind.Context -> null
        } ?: continue
        if (line.end > line.start) b.addStyle(SpanStyle(color = color), line.start, line.end)
    }
    return b.toAnnotatedString()
}

/**
 * Behind each addition and removal, a band from the inside of the start bar to the inside of the end border, from the top of
 * its first wrapped line to the top of the next line (or its last's bottom), so two lines next to each other leave no gap.
 * The words sit 8 dp down.
 */
private fun DrawScope.drawBands(layout: TextLayoutResult, lines: List<PatchLine>, look: ChatLook) {
    val bar = 3.dp.toPx()
    val border = 1.dp.toPx()
    val top = 8.dp.toPx()
    val rtl = layoutDirection == LayoutDirection.Rtl
    val left = if (rtl) border else bar
    val right = size.width - (if (rtl) bar else border)
    if (right <= left) return
    val textLength = layout.layoutInput.text.length
    for (line in lines) {
        val band = when (line.category) {
            DiffKind.Addition -> look.accent
            DiffKind.Removal -> look.danger
            else -> null
        } ?: continue
        if (line.start > textLength) continue
        val first = layout.getLineForOffset(line.start)
        val last = layout.getLineForOffset(minOf(line.end, textLength))
        val y0 = top + layout.getLineTop(first)
        // The layout may leave a pixel between one line's bottom and the next one's top: run down to the next line's top.
        val y1 = top + if (last + 1 < layout.lineCount) layout.getLineTop(last + 1) else layout.getLineBottom(last)
        drawRect(band.copy(alpha = band.alpha * 0.07f), Offset(left, y0), Size(right - left, y1 - y0))
    }
}
