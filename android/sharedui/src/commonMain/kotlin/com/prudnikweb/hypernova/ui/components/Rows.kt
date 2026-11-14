package com.prudnikweb.hypernova.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.console.ConsoleChoices
import com.prudnikweb.hypernova.ui.console.ConsoleRow
import com.prudnikweb.hypernova.ui.console.ConsoleSwitch
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.platform.stringResource

/**
 * A label above a field: its words in tracked capitals (as given in the Console look), with an optional [trail] (a
 * count, a limit) after them in figures.
 */
@Composable
fun FieldLabel(text: String, modifier: Modifier = Modifier, trail: String? = null) {
    val console = LocalConsole.current
    Row(modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        HText(if (console != null) text else text.uppercase(), style = Type.label, color = HN.inkDim)
        if (trail != null) {
            Spacer(Modifier.width(8.dp))
            HText(trail, style = Type.monoSmall, color = HN.inkDim, maxLines = 1)
        }
    }
}

/** An on or off switch, drawn only: a glass track that washes in the accent when [checked], and a knob. */
@Composable
fun Toggle(checked: Boolean, modifier: Modifier = Modifier) {
    val look = LocalConsole.current
    if (look != null) {
        ConsoleSwitch(checked, look, modifier)
        return
    }
    val knob by animateDpAsState(if (checked) 18.dp else 0.dp, tween(Motion.DIALOG, easing = Motion.Expo))
    Box(
        modifier
            .size(width = 42.dp, height = 24.dp)
            .clip(CircleShape)
            .glassChoice(checked)
            .padding(3.dp),
    ) {
        Box(
            Modifier
                .offset { IntOffset(knob.roundToPx(), 0) }
                .size(18.dp)
                .clip(CircleShape)
                .background(if (checked) HN.accent else HN.inkMuted),
        )
    }
}

/** A settings row with a [title], an optional [body] and a switch: a tap anywhere on it calls [onChange] with the other state. */
@Composable
fun ToggleRow(title: String, body: String?, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(interactionSource = source, indication = null, role = Role.Switch) { onChange(!checked) }
            .semantics { toggleableState = ToggleableState(checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            HText(title, style = Type.body, color = HN.ink)
            if (body != null) {
                Spacer(Modifier.height(2.dp))
                HText(body, style = Type.small, color = HN.inkDim)
            }
        }
        Spacer(Modifier.width(16.dp))
        Toggle(checked)
    }
}

/**
 * A row that opens something: [title] in [color], an optional [body], then an optional [trailing] value and [end]
 * piece, and a chevron. A tap calls [onClick].
 */
@Composable
fun NavRow(
    title: String,
    body: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = HN.ink,
    trailing: String? = null,
    end: (@Composable () -> Unit)? = null,
) {
    val look = LocalConsole.current
    if (look != null) {
        ConsoleRow(
            title, look, modifier.fillMaxWidth(),
            detail = body,
            tone = if (color == HN.ink) look.ink else color,
            end = trailing,
            trail = { tint ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (end != null) {
                        end()
                        Spacer(Modifier.width(8.dp))
                    }
                    Icon(Glyph.Chevron, size = 12.dp, color = tint)
                }
            },
            onClick = onClick,
        )
        return
    }
    val source = remember { MutableInteractionSource() }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            HText(title, style = Type.body, color = color)
            if (body != null) {
                Spacer(Modifier.height(2.dp))
                HText(body, style = Type.small, color = HN.inkDim)
            }
        }
        Spacer(Modifier.width(12.dp))
        if (trailing != null) {
            HText(trailing, style = Type.monoSmall, color = HN.inkDim, maxLines = 1)
            Spacer(Modifier.width(8.dp))
        }
        if (end != null) {
            end()
            Spacer(Modifier.width(8.dp))
        }
        Icon(Glyph.Chevron, size = 12.dp, color = HN.inkDim)
    }
}

/** A [key] and its [value] on one line, the value in [valueColor]. */
@Composable
fun InfoRow(key: String, value: String, modifier: Modifier = Modifier, valueColor: Color = HN.inkMuted) {
    val look = LocalConsole.current
    if (look != null) {
        Row(modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            HText(key, style = look.body, color = look.dim)
            Spacer(Modifier.width(16.dp))
            HText(
                value, style = look.body, color = if (valueColor == HN.inkMuted) look.ink else valueColor,
                modifier = Modifier.weight(1f),
            )
        }
        return
    }
    Row(modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        HText(key, style = Type.small, color = HN.inkDim)
        Spacer(Modifier.width(16.dp))
        Spacer(Modifier.weight(1f))
        HText(value, style = Type.monoSmall, color = valueColor, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
    }
}

/**
 * A confirmation as the app's pop-up, shown while [visible]: [title], [body], a [confirm] button calling [onConfirm]
 * (red when [danger]) and a [dismiss] button (Cancel by default) calling [onDismiss].
 */
@Composable
fun ConfirmDialog(
    visible: Boolean,
    title: String,
    body: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = false,
    dismiss: String? = null,
) {
    if (!visible) return
    GlassDialog(
        onDismiss = onDismiss,
        title = title,
        line = body,
        tint = if (danger) HN.danger else null,
        secondary = DialogButton(dismiss ?: stringResource(Str.cancel), onDismiss, PillKind.Ghost),
        primary = DialogButton(confirm, onConfirm, if (danger) PillKind.Danger else PillKind.Primary),
    )
}

/**
 * Segments, one chosen: each option is its value and its words; [value] is the chosen one, [onChange] gets a tapped
 * one's value, and [enabled] false dims one that can't be chosen now.
 */
@Composable
fun <T> Segmented(
    options: List<Pair<T, String>>,
    value: T,
    onChange: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: (T) -> Boolean = { true },
) {
    val look = LocalConsole.current
    if (look != null) {
        ConsoleChoices(
            options.map { it.second },
            options.indexOfFirst { it.first == value },
            { i -> onChange(options[i].first) },
            look,
            modifier.fillMaxWidth(),
            enabled = { i -> enabled(options[i].first) },
        )
        return
    }
    Row(
        modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .frostedGlass(null, glowX = 0.dp)
            .padding(4.dp),
    ) {
        for ((option, words) in options) {
            val chosen = option == value
            val can = enabled(option)
            val source = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp)
                    .clip(CircleShape)
                    .glassChoice(chosen)
                    .graphicsLayer { alpha = if (can) 1f else 0.35f }
                    .selectable(chosen, enabled = can, interactionSource = source, indication = null, role = Role.RadioButton) {
                        onChange(option)
                    }
                    .padding(vertical = 9.dp, horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                HText(words, style = Type.small, color = if (chosen) HN.accent else HN.inkMuted, maxLines = 1)
            }
        }
    }
}
