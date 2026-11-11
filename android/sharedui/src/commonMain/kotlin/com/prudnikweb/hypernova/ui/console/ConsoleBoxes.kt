package com.prudnikweb.hypernova.ui.console

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** A session's box: a square panel with an outline, optionally one tap and long-press target. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConsoleCard(
    look: ConsoleLook,
    modifier: Modifier = Modifier,
    edge: Color? = null,
    onClick: (() -> Unit)? = null, onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null, onLongClickLabel: String? = null,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val held by source.collectIsPressedAsState()
    val touch = if (onClick != null || onLongClick != null) {
        Modifier.combinedClickable(
            interactionSource = source,
            indication = null,
            onClickLabel = onClickLabel,
            role = if (onClick != null) Role.Button else null,
            onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick,
            onClick = onClick ?: {},
        )
    } else Modifier
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(if (held) look.pressed else look.panel)
            .border(1.dp, edge?.copy(alpha = edge.alpha * 0.55f) ?: look.line)
            .then(touch)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        content = content,
    )
}

/** A rectangular button at least 48 dp tall, filled or outlined in [tone]; optionally a long press. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConsoleButton(
    word: String, onClick: () -> Unit, tone: Color, look: ConsoleLook,
    modifier: Modifier = Modifier, filled: Boolean = false, enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null, longClickLabel: String? = null,
    interactionSource: MutableInteractionSource? = null,
    mark: (@Composable (tint: Color) -> Unit)? = null,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val pressedNow by source.collectIsPressedAsState()
    // Change 10: while held (and enabled), an outlined button fills `pressed`, a filled one darkens.
    val held = pressedNow && enabled
    val tint = if (filled) look.ground else tone
    val box = if (filled) {
        Modifier.background(if (held) tone.copy(alpha = tone.alpha * 0.75f).compositeOver(look.ground) else tone)
    } else {
        (if (held) Modifier.background(look.pressed) else Modifier)
            .border(1.dp, tone.copy(alpha = tone.alpha * 0.75f))
    }
    Box(
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .then(box)
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        interactionSource = source,
                        indication = null,
                        enabled = enabled,
                        role = Role.Button,
                        onLongClickLabel = longClickLabel,
                        onLongClick = onLongClick,
                        onClick = onClick,
                    )
                } else {
                    Modifier.clickable(
                        interactionSource = source,
                        indication = null,
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onClick,
                    )
                },
            )
            .padding(horizontal = 12.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (mark != null) {
                Box(contentAlignment = Alignment.Center) { mark(tint) }
                Spacer(Modifier.width(8.dp))
            }
            BasicText(
                text = AnnotatedString(word),
                modifier = Modifier.weight(1f, fill = false),
                style = look.button.copy(color = tint, textAlign = TextAlign.Center),
                softWrap = true,
            )
        }
    }
}

/** Deny (outlined, stop) on the left and Allow (filled, live, 1.5 times as wide) on the right. */
@Composable
fun ConsoleAnswers(
    deny: String, allow: String, onDeny: () -> Unit, onAllow: () -> Unit, look: ConsoleLook,
    modifier: Modifier = Modifier, enabled: Boolean = true,
    denyMark: (@Composable (tint: Color) -> Unit)? = null, allowMark: (@Composable (tint: Color) -> Unit)? = null,
) {
    Row(modifier = modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        ConsoleButton(
            word = deny, onClick = onDeny, tone = look.stop, look = look,
            modifier = Modifier.weight(2f).fillMaxHeight(),
            filled = false, enabled = enabled, mark = denyMark,
        )
        Spacer(Modifier.width(28.dp))
        ConsoleButton(
            word = allow, onClick = onAllow, tone = look.live, look = look,
            modifier = Modifier.weight(3f).fillMaxHeight(),
            filled = true, enabled = enabled, mark = allowMark,
        )
    }
}
