package io.github.ljmerza.nebrio.ui.message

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.ui.components.LocalInMenuBox
import io.github.ljmerza.nebrio.ui.components.MenuRow
import io.github.ljmerza.nebrio.ui.components.MenuSideMargin

/**
 * One thing that can be done to a message from its long-press sheet.
 *
 * [id] is handed back to `onAction` when the action is tapped; [label] is shown under the [icon], which draws itself
 * in the colour it is given. A [caution] action (one that destroys or can't be undone) is drawn in the caution colour.
 */
data class MessageAction(
    val id: String,
    val label: String,
    val icon: @Composable (tint: Color) -> Unit,
    val caution: Boolean = false,
)

/**
 * The host's colours and text styles for the message actions body.
 *
 * [ink], [muted] and [faint] are the text colours from strongest to weakest; [caution] tints caution actions; [rule]
 * is the line above the actions; [pressed] fills an action's box while it is held. [title], [body] and [small] style
 * the author, the preview, and the time and labels. [box] and [line] optionally fill and outline every action's box;
 * [square] gives the boxes square corners and lets labels wrap freely; [gap] is the room between boxes and rows.
 */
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
    val box: Color? = null,
    val line: Color? = null,
    val square: Boolean = false,
    val gap: Dp = 0.dp,
)

/** The most actions placed side by side in one row of the grid; more wrap onto further rows. */
internal const val ActionsPerRow = 4

/** Test tags that the app's tests use to find the parts of the message actions body. */
internal object MessageActionsTags {
    /** The header: author, time and preview, heard as one element. */
    const val Header = "message-actions-header"

    /** The thin line between the header and the actions. */
    const val Rule = "message-actions-rule"

    /** The grid holding every action's box. */
    const val Actions = "message-actions-actions"

    /** The box of the action whose id is [id]. */
    fun action(id: String): String = "message-action-$id"
}

private val HeaderGap = 12.dp
private val PreviewGap = 4.dp
private val RuleRoom = 14.dp
private val RuleThickness = 1.dp
private val MinBoxWidth = 48.dp
private val MinBoxHeight = 72.dp
private val BoxSidePadding = 6.dp
private val BoxEndPadding = 12.dp
private val IconLabelGap = 6.dp
private val BoxCorner = 12.dp
private val OutlineWidth = 1.dp
private val BoxHeadTopRoom = 8.dp
private val MenuLeadSize = 16.dp
private const val PreviewLines = 3
private const val LabelLines = 2

/**
 * What appears when someone long-presses a message: who wrote it ([author]) and when ([time], left out when null or
 * blank), a short [preview] of it, and below a rule a grid of [actions]. A tap on an action calls [onAction] with its
 * id. The body takes the full width it is given, draws no background and doesn't scroll: the host's sheet does that.
 *
 * Inside a menu box ([LocalInMenuBox] true, the desktop's box at the pointer) the head keeps [MenuSideMargin] at its
 * sides and the actions are the box's own [MenuRow]s, one under another, instead of a grid of tiles.
 */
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
    if (LocalInMenuBox.current) {
        InMenuBoxBody(author, time, preview, actions, look, onAction, modifier)
        return
    }
    Column(modifier.fillMaxWidth()) {
        Header(author, time, preview, look)
        if (actions.isNotEmpty()) {
            Spacer(Modifier.height(RuleRoom))
            Box(
                Modifier.fillMaxWidth().height(RuleThickness).background(look.rule).testTag(MessageActionsTags.Rule),
            )
            Spacer(Modifier.height(RuleRoom))
            ActionGrid(actions, look, onAction)
        }
    }
}

/**
 * The body as a menu box draws it: the head inset by [MenuSideMargin] with a little room above, the rule across the
 * box, then one [MenuRow] per action in the grid's order.
 */
@Composable
private fun InMenuBoxBody(
    author: String,
    time: String?,
    preview: String,
    actions: List<MessageAction>,
    look: MessageLook,
    onAction: (String) -> Unit,
    modifier: Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        Spacer(Modifier.height(BoxHeadTopRoom))
        Box(Modifier.fillMaxWidth().padding(horizontal = MenuSideMargin)) {
            Header(author, time, preview, look)
        }
        if (actions.isNotEmpty()) {
            Spacer(Modifier.height(RuleRoom))
            Box(
                Modifier.fillMaxWidth().height(RuleThickness).background(look.rule).testTag(MessageActionsTags.Rule),
            )
            Spacer(Modifier.height(RuleRoom))
            Column(Modifier.fillMaxWidth().testTag(MessageActionsTags.Actions)) {
                actions.forEach { action ->
                    val tint = if (action.caution) look.caution else look.ink
                    MenuRow(
                        label = action.label,
                        onClick = { onAction(action.id) },
                        modifier = Modifier.fillMaxWidth(),
                        lead = {
                            Box(
                                Modifier.size(MenuLeadSize).clearAndSetSemantics {},
                                contentAlignment = Alignment.Center,
                            ) { action.icon(tint) }
                        },
                        danger = action.caution,
                    )
                }
            }
        }
    }
}

@Composable
private fun Header(author: String, time: String?, preview: String, look: MessageLook) {
    Column(
        Modifier.fillMaxWidth().testTag(MessageActionsTags.Header).semantics(mergeDescendants = true) {},
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                author,
                Modifier.weight(1f),
                style = look.title.copy(color = look.ink),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!time.isNullOrBlank()) {
                Spacer(Modifier.width(HeaderGap))
                BasicText(time, style = look.small.copy(color = look.faint), maxLines = 1, softWrap = false)
            }
        }
        if (preview.isNotBlank()) {
            Spacer(Modifier.height(PreviewGap))
            BasicText(
                preview,
                style = look.body.copy(color = look.muted),
                maxLines = PreviewLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Lays the boxes out in rows of at most [ActionsPerRow] equal columns, `look.gap` apart. Each row is as tall as its
 * tallest box (and at least the floor height); leftover px of the width division stay at the end.
 */
@Composable
private fun ActionGrid(actions: List<MessageAction>, look: MessageLook, onAction: (String) -> Unit) {
    Layout(
        content = { actions.forEach { ActionBox(it, look, onAction) } },
        modifier = Modifier.fillMaxWidth().testTag(MessageActionsTags.Actions),
    ) { measurables, constraints ->
        val columns = minOf(measurables.size, ActionsPerRow)
        val gap = look.gap.roundToPx()
        val minWidth = MinBoxWidth.roundToPx()
        val floor = MinBoxHeight.roundToPx()
        val boxWidth = if (constraints.hasBoundedWidth) {
            ((constraints.maxWidth - gap * (columns - 1)) / columns).coerceAtLeast(minWidth)
        } else {
            measurables.maxOf { it.maxIntrinsicWidth(Constraints.Infinity) }.coerceAtLeast(minWidth)
        }
        val rows = measurables.chunked(columns)
        val placeableRows = rows.map { row ->
            val height = row.maxOf { it.maxIntrinsicHeight(boxWidth) }.coerceAtLeast(floor)
            row.map { it.measure(Constraints.fixed(boxWidth, height)) }
        }
        val contentWidth = boxWidth * columns + gap * (columns - 1)
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else contentWidth
        val height = placeableRows.sumOf { it.first().height } + gap * (placeableRows.size - 1)
        layout(width, constraints.constrainHeight(height)) {
            var y = 0
            placeableRows.forEach { row ->
                row.forEachIndexed { i, p -> p.placeRelative(i * (boxWidth + gap), y) }
                y += row.first().height + gap
            }
        }
    }
}

@Composable
private fun ActionBox(action: MessageAction, look: MessageLook, onAction: (String) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val shape = if (look.square) RectangleShape else RoundedCornerShape(BoxCorner)
    val tint = if (action.caution) look.caution else look.ink
    val fill = if (pressed) look.pressed else look.box
    val line = look.line
    Box(
        Modifier
            .testTag(MessageActionsTags.action(action.id))
            .heightIn(min = MinBoxHeight)
            .then(if (line != null) Modifier.border(OutlineWidth, line, shape) else Modifier)
            .then(if (fill != null) Modifier.background(fill, shape) else Modifier)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = { onAction(action.id) },
            )
            .padding(horizontal = BoxSidePadding, vertical = BoxEndPadding),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(Modifier.clearAndSetSemantics {}) { action.icon(tint) }
            Spacer(Modifier.height(IconLabelGap))
            BasicText(
                action.label,
                style = look.small.copy(color = tint, textAlign = TextAlign.Center),
                maxLines = if (look.square) Int.MAX_VALUE else LabelLines,
                overflow = if (look.square) TextOverflow.Clip else TextOverflow.Ellipsis,
            )
        }
    }
}
