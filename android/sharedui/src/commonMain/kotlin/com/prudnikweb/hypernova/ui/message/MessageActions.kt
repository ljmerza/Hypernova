package com.prudnikweb.hypernova.ui.message

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp

data class MessageAction(
    val id: String,
    val label: String,
    val icon: @Composable (tint: Color) -> Unit,
    val caution: Boolean = false,
)

data class MessageLook(
    val ink: Color,
    val muted: Color,
    val faint: Color,
    val caution: Color,
    val rule: Color,
    val pressed: Color,
    val title: TextStyle,
    val body: TextStyle,
    val small: TextStyle,
    /** When given, every action is filled with it at rest; [pressed] replaces it while held. */
    val box: Color? = null,
    /** When given, every action has a 1 dp outline in it. */
    val line: Color? = null,
    /** Square corners on the fill, pressed fill and outline; labels wrap without a line limit. */
    val square: Boolean = false,
    /** Clear room between neighbouring actions in a row and between rows. */
    val gap: Dp = 0.dp,
)

/** Maximum number of actions in one row; further actions wrap to following rows. */
internal const val ActionsPerRow = 4

internal object MessageActionsTags {
    const val Header = "message-actions-header"
    const val Rule = "message-actions-rule"
    const val Actions = "message-actions-actions"
    fun action(id: String) = "message-action-$id"
}

@Composable
fun MessageActionsBody(
    author: String,
    time: String?,
    preview: String,
    actions: List<MessageAction>,
    look: MessageLook,
    onAction: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        Header(author, time, preview, look)
        if (actions.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Box(
                Modifier
                    .testTag(MessageActionsTags.Rule)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(look.rule)
            )
            Spacer(Modifier.height(14.dp))
            ActionGrid(actions, look, onAction)
        }
    }
}

@Composable
private fun Header(author: String, time: String?, preview: String, look: MessageLook) {
    Column(
        Modifier
            .testTag(MessageActionsTags.Header)
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                text = author,
                style = look.title.merge(TextStyle(color = look.ink)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!time.isNullOrBlank()) {
                BasicText(
                    text = time,
                    style = look.small.merge(TextStyle(color = look.faint)),
                    maxLines = 1,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
        }
        if (preview.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            BasicText(
                text = preview,
                style = look.body.merge(TextStyle(color = look.muted)),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ActionGrid(actions: List<MessageAction>, look: MessageLook, onAction: (String) -> Unit) {
    Layout(
        modifier = Modifier.testTag(MessageActionsTags.Actions).fillMaxWidth(),
        content = {
            actions.forEach { action ->
                ActionButton(action = action, look = look, onClick = { onAction(action.id) })
            }
        },
    ) { measurables, constraints ->
        // Every row has as many equal slots as the first row, so a shorter trailing row
        // keeps the first row's widths and sits at the left. Integer slot width keeps all
        // cells pixel-identical; any remainder (< columns px) is left at the right edge.
        // The gaps are taken out of the width first; the rest is shared equally.
        val columns = measurables.size.coerceIn(1, ActionsPerRow)
        val gap = look.gap.roundToPx().coerceAtLeast(0)
        val gaps = gap * (columns - 1)
        val total = if (constraints.hasBoundedWidth) constraints.maxWidth
        else measurables.maxOf { it.maxIntrinsicWidth(Constraints.Infinity) } * columns + gaps
        val minCell = 48.dp.roundToPx()
        val cell = maxOf((total - gaps) / columns, minCell)
        val step = cell + gap
        val rows = measurables.chunked(columns)
        // All cells in a row share the tallest cell's height so press fills line up.
        val placeables = rows.map { row ->
            val height = row.maxOf { it.maxIntrinsicHeight(cell) }
            row.map { it.measure(Constraints.fixed(cell, height)) }
        }
        val width = constraints.constrainWidth(cell * columns + gaps)
        val height = constraints.constrainHeight(
            placeables.sumOf { row -> row.maxOf { it.height } } + gap * (placeables.size - 1)
        )
        layout(width, height) {
            var y = 0
            placeables.forEach { row ->
                row.forEachIndexed { i, p -> p.placeRelative(i * step, y) }
                y += row.maxOf { it.height } + gap
            }
        }
    }
}

@Composable
private fun ActionButton(
    action: MessageAction,
    look: MessageLook,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint = if (action.caution) look.caution else look.ink
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val shape = if (look.square) RectangleShape else RoundedCornerShape(12.dp)
    val fill = if (pressed) look.pressed else look.box ?: Color.Transparent
    val outline = look.line?.let { Modifier.border(1.dp, it, shape) } ?: Modifier
    Column(
        modifier = modifier
            .testTag(MessageActionsTags.action(action.id))
            .widthIn(min = 48.dp)
            .heightIn(min = 76.dp)
            .background(fill, shape)
            .then(outline)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        // The icon is decorative: the label already names the action.
        Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            action.icon(tint)
        }
        Spacer(Modifier.height(6.dp))
        BasicText(
            text = action.label,
            style = look.small.merge(TextStyle(color = tint, textAlign = TextAlign.Center)),
            maxLines = if (look.square) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
