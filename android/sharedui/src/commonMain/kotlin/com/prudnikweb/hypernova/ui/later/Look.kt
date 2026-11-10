package com.prudnikweb.hypernova.ui.later

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.later.LaterTone

/** The host's colours and type, so these controls sit inside its own sheet. */
data class LaterLook(
    val ink: Color, val muted: Color, val faint: Color, val accent: Color,
    val warning: Color, val danger: Color, val rule: Color, val raised: Color,   // raised: the fill of a choice or chip
    val title: TextStyle, val body: TextStyle, val small: TextStyle, val figure: TextStyle,
    val reducedMotion: Boolean,
    val side: Dp,   // the screen's side margin, supplied by the host
)

internal fun LaterLook.toneColor(tone: LaterTone): Color = when (tone) {
    LaterTone.Muted -> muted
    LaterTone.Accent -> accent
    LaterTone.Warning -> warning
    LaterTone.Danger -> danger
    LaterTone.Faint -> faint
}

/** The fill of a chosen choice or toggle: a wash of accent over the raised fill. */
internal fun LaterLook.chosenFill(): Color = accent.copy(alpha = 0.22f).compositeOver(raised)

internal val ChoiceShape = RoundedCornerShape(12.dp)

@Composable
internal fun LText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = style.merge(TextStyle(color = color)),
        maxLines = maxLines,
        overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
    )
}

/** A quiet text button, at least 48 dp tall; [filled] gives it the raised fill. */
@Composable
internal fun LaterButton(
    text: String,
    look: LaterLook,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = look.ink,
    filled: Boolean = true,
) {
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(ChoiceShape)
            .then(if (filled) Modifier.background(look.raised) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        LText(text, look.body, if (enabled) color else look.faint)
    }
}

/** Swaps content; cross-fades unless the host asked for reduced motion, in which case it just swaps. */
@Composable
internal fun <T> LaterSwitch(target: T, look: LaterLook, content: @Composable (T) -> Unit) {
    if (look.reducedMotion) {
        content(target)
    } else {
        AnimatedContent(
            targetState = target,
            transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
            label = "later",
        ) { content(it) }
    }
}
