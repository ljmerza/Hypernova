package com.prudnikweb.hypernova.ui.reply

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Reaches [side] past the row's start and end edges, so a fill runs to the screen's edges. */
internal fun Modifier.bleed(side: Dp): Modifier = layout { measurable, constraints ->
    val extra = side.roundToPx()
    val wide = if (constraints.hasBoundedWidth) {
        Constraints(
            minWidth = constraints.minWidth + 2 * extra,
            maxWidth = constraints.maxWidth + 2 * extra,
            minHeight = constraints.minHeight,
            maxHeight = constraints.maxHeight,
        )
    } else constraints
    val p = measurable.measure(wide)
    val width = (p.width - 2 * extra).coerceIn(constraints.minWidth, constraints.maxWidth)
    layout(width, p.height) { p.placeRelative(-extra, 0) }
}

/** An invisible copy of a mark's column, so what sits under a row's words lines up with them. */
@Composable
private fun MarkRoom(text: String, style: TextStyle) {
    Mark(text, style, Color.Unspecified, blink = false, modifier = Modifier.clearAndSetSemantics { }, visible = false)
}

/** The user's own message, on its band. */
@Composable
fun OwnerLine(
    text: String,
    look: ChatLook,
    calls: ChatCalls,
    who: String,
    modifier: Modifier = Modifier,
    mark: String = ">",
    lead: String? = null,
    links: Boolean = true,
    command: Boolean = false,
    pending: Boolean = false,
    status: String? = null,
    note: String? = null,
    spoken: String? = null,
    selectable: Boolean = true,
    files: (@Composable () -> Unit)? = null,
    below: (@Composable () -> Unit)? = null,
) {
    val markStyle = look.text.copy(color = look.ownerMark, fontWeight = FontWeight.Bold)
    val hasWords = lead != null || text.isNotBlank()
    val words: AnnotatedString = remember(text, lead, links, command, pending, look, calls) {
        buildAnnotatedString {
            if (lead != null) {
                withStyle(codeFace(look).merge(SpanStyle(color = look.accent, fontWeight = FontWeight.Bold))) { append(lead) }
                if (text.isNotBlank()) append(" ")
            }
            if (text.isNotBlank()) {
                // A command or shell line is code: code's face, at text's size.
                if (command) pushStyle(codeFace(look))
                if (links) append(ownerText(text, look, calls)) else append(text)
                if (command) pop()
            }
        }
    }
    Column(modifier.fillMaxWidth()) {
        Box(
            Modifier
                .bleed(look.side)
                .fillMaxWidth()
                .background(look.ownerBand, RectangleShape)
                .padding(horizontal = look.side, vertical = 8.dp)
        ) {
            Row(Modifier.fillMaxWidth()) {
                Mark(mark, markStyle, look.ownerMark, blink = false, modifier = Modifier.clearAndSetSemantics { contentDescription = who })
                Spacer(Modifier.width(MarkGap))
                Column(Modifier.weight(1f)) {
                    if (files != null) {
                        files()
                        if (hasWords) Spacer(Modifier.height(8.dp))
                    }
                    val said = if (spoken != null) Modifier.clearAndSetSemantics { contentDescription = spoken } else Modifier
                    if (hasWords || status != null || note != null || spoken != null) {
                        Column(said.fillMaxWidth()) {
                            if (hasWords) {
                                val style = look.text.copy(color = if (pending) look.muted else look.ink)
                                if (selectable) {
                                    SelectionContainer { BasicText(words, Modifier.fillMaxWidth(), style = style) }
                                } else {
                                    BasicText(words, Modifier.fillMaxWidth(), style = style)
                                }
                            }
                            if (status != null) {
                                Spacer(Modifier.height(4.dp))
                                BasicText(status, style = look.small.copy(color = look.faint))
                            }
                            if (note != null) {
                                Spacer(Modifier.height(2.dp))
                                BasicText(note, style = look.small.copy(color = look.faint))
                            }
                        }
                    }
                }
            }
        }
        if (below != null) {
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth()) {
                MarkRoom(mark, markStyle)
                Spacer(Modifier.width(MarkGap))
                Box(Modifier.weight(1f)) { below() }
            }
        }
    }
}

/** One tool row: "● Read(src/parser.ts)". */
@Composable
fun ToolLine(
    name: String,
    detail: String?,
    look: ChatLook,
    modifier: Modifier = Modifier,
    state: ToolState = ToolState.Done,
    call: Boolean = true,
    stateWords: String? = null,
    onClick: (() -> Unit)? = null,
    clickLabel: String? = null,
    note: String? = null,
    noteTone: NoteTone = NoteTone.Quiet,
    below: (@Composable () -> Unit)? = null,
    children: (@Composable () -> Unit)? = null,
) {
    val failed = state == ToolState.Failed
    val words = remember(name, detail, call, failed, onClick != null, look) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = if (failed) look.danger else look.ink, fontWeight = FontWeight.Bold)) { append(name) }
            if (!detail.isNullOrBlank()) {
                withStyle(SpanStyle(color = if (onClick != null) look.ink else look.muted)) {
                    append(if (call) "($detail)" else " $detail")
                }
            }
        }
    }
    val markColor = if (failed) look.danger else look.accent
    val spokenState = Modifier.semantics(mergeDescendants = true) {
        if (stateWords != null) stateDescription = stateWords
    }
    val rowModifier = if (onClick != null) {
        Modifier
            .clickable(onClickLabel = clickLabel, role = Role.Button, onClick = onClick)
            .then(spokenState)
    } else spokenState
    Column(modifier.fillMaxWidth()) {
        // Every row's line is at least 32 dp tall, tappable or not, so a tappable
        // neighbour's enlarged (48 dp) touch area reaches at most 8 dp into it.
        Box(rowModifier.heightIn(min = 32.dp).fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
            Row(Modifier.fillMaxWidth()) {
                Mark(
                    "●", look.small, markColor,
                    blink = state == ToolState.Running && !look.still,
                    modifier = Modifier.alignByBaseline().clearAndSetSemantics { },
                )
                Spacer(Modifier.width(MarkGap))
                BasicText(words, Modifier.weight(1f).alignByBaseline(), style = look.code)
            }
        }
        if (note != null || children != null || below != null) {
            Row(Modifier.fillMaxWidth()) {
                MarkRoom("●", look.small)
                Spacer(Modifier.width(MarkGap))
                Column(Modifier.weight(1f)) {
                    if (note != null) {
                        Spacer(Modifier.height(2.dp))
                        BasicText(
                            note,
                            style = look.small.copy(color = if (noteTone == NoteTone.Danger) look.danger else look.faint),
                        )
                    }
                    if (children != null) {
                        Spacer(Modifier.height(6.dp))
                        children()
                    }
                    if (below != null) {
                        Spacer(Modifier.height(8.dp))
                        below()
                    }
                }
            }
        }
    }
}
