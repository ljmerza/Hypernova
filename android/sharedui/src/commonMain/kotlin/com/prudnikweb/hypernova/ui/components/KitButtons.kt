package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.console.ConsoleAnswers
import com.prudnikweb.hypernova.ui.console.ConsoleButton
import com.prudnikweb.hypernova.ui.console.ConsoleKey
import com.prudnikweb.hypernova.ui.platform.rememberHaptics

/* The kit's buttons (docs/DESIGN.md, "The kit"): KitBoxes.kt has what the kit is. */

/**
 * What a button does, by look: [Main] the one thing a screen or a pop-up is for (filled in the accent), [Outline] anything
 * else, [Danger] what can't be undone or loosens permissions (an outline in red), [Quiet] a way out (Cancel, Not now; muted).
 */
enum class ButtonKind { Main, Outline, Danger, Quiet }

/**
 * A square button at least 48dp tall, its words whole and wrapping, a [glyph] before them. A tap gives a haptic tick;
 * [onLongClick] is a long press where one does something else, [longClickLabel] what TalkBack calls it. Not [enabled]: at
 * 40%, and TalkBack says it's disabled; say why next to it where the reason isn't plain.
 */
@Composable
fun Button(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Outline,
    enabled: Boolean = true,
    glyph: Mark? = null,
    onLongClick: (() -> Unit)? = null,
    longClickLabel: String? = null,
    interactionSource: MutableInteractionSource? = null,
) {
    val look = kitLook()
    val haptics = rememberHaptics()
    val (tone, filled) = when (kind) {
        ButtonKind.Main -> look.live to true
        ButtonKind.Outline -> look.ink to false
        ButtonKind.Danger -> look.stop to false
        ButtonKind.Quiet -> look.muted to false
    }
    ConsoleButton(
        text, { haptics.tick(); onClick() }, tone, look, modifier, filled = filled, enabled = enabled,
        onLongClick = onLongClick?.let { long -> { haptics.tick(); long() } }, longClickLabel = longClickLabel,
        interactionSource = interactionSource,
        mark = glyph?.let { g -> { tint -> Emblem(g, size = 13.dp, color = tint) } },
    )
}

/**
 * A key with a glyph and no words: a 36dp square in a 48dp target ([small]: 32dp in 44dp, only in a bar short of room), [label]
 * for TalkBack ([clickLabel] for what a tap does, when [label] says a state). [lit]: the key on, in that colour; [dot]: a
 * point on its corner (news, a filter on); [tint]: the glyph's own colour (the accent for New session).
 */
@Composable
fun IconKey(
    glyph: Mark,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    lit: Color? = null,
    dot: Color? = null,
    tint: Color? = null,
    small: Boolean = false,
    enabled: Boolean = true,
    clickLabel: String? = null,
    /** The glyph turned, in degrees: the up arrow turned 180 is down. */
    turn: Float = 0f,
    interactionSource: MutableInteractionSource? = null,
) {
    ConsoleKey(
        label, onClick, kitLook(), modifier, lit = lit, dot = dot, enabled = enabled, clickLabel = clickLabel, small = small,
        interactionSource = interactionSource,
    ) { t -> Emblem(glyph, if (turn != 0f) Modifier.rotate(turn) else Modifier, size = 16.dp, color = tint ?: t) }
}

/** Deny and Allow, beside the whole of what's asked ("Rules that stand"): Deny an outline in red, Allow filled, 1.5 times as wide. */
@Composable
fun AnswerButtons(deny: String, allow: String, onDeny: () -> Unit, onAllow: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val haptics = rememberHaptics()
    ConsoleAnswers(deny, allow, { haptics.tick(); onDeny() }, { haptics.tick(); onAllow() }, kitLook(), modifier, enabled = enabled)
}
