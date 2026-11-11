package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.console.ConsoleChoices
import com.prudnikweb.hypernova.ui.console.ConsoleFact
import com.prudnikweb.hypernova.ui.console.ConsoleRow
import com.prudnikweb.hypernova.ui.console.ConsoleStateLine
import com.prudnikweb.hypernova.ui.console.ConsoleTag
import com.prudnikweb.hypernova.ui.platform.rememberHaptics
import com.prudnikweb.hypernova.ui.theme.consoleCodeLook

/* The kit's rows and choices (docs/DESIGN.md, "The kit"; KitBoxes.kt has what the kit is). Rows stack 8dp apart. */

/**
 * A row of a list or a menu, its own square box at least 48dp tall: a [glyph] before [title], [detail] under it, a quiet
 * [value] and a chevron at the end (while it opens something: [chevron]), or [trailing] (a chip, a count). With [onClick]
 * the whole row is one target, with [onLongClick] a long press too. [tone]: the title's colour (red for Delete).
 * [lead]: something of its own before the title in place of a glyph (a menu's number, a point while it's on its way).
 */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    glyph: Glyph? = null,
    value: String? = null,
    tone: Color? = null,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    chevron: Boolean = onClick != null,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    interactionSource: MutableInteractionSource? = null,
    lead: (@Composable (tint: Color) -> Unit)? = null,
) {
    val look = kitLook()
    val haptics = rememberHaptics()
    ConsoleRow(
        title, look, modifier, detail = detail, tone = tone ?: look.ink,
        lead = lead ?: glyph?.let { g -> { tint -> Icon(g, size = 16.dp, color = tint) } },
        end = value,
        trail = if (chevron || trailing != null) {
            { tint ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    trailing?.invoke()
                    if (trailing != null && chevron) Spacer(Modifier.width(8.dp))
                    if (chevron) Icon(Glyph.Chevron, size = 12.dp, color = tint)
                }
            }
        } else null,
        enabled = enabled,
        onClick = onClick, onClickLabel = onClickLabel,
        onLongClick = onLongClick?.let { long -> { haptics.longPress(); long() } }, onLongClickLabel = onLongClickLabel,
        interactionSource = interactionSource,
    )
}

/** An on or off setting: [title], [detail] on what it does, and its switch at the end; the whole row flips it (role Switch). */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
) {
    ConsoleRow(
        title, kitLook(), modifier, detail = detail, enabled = enabled, onClick = { onChange(!checked) },
        switched = checked, interactionSource = interactionSource,
    )
}

/**
 * One of several that can each be ticked: its tick at the end; the whole row ticks it (role Checkbox). [lead]: something
 * before the title (a point while the tick is on its way).
 */
@Composable
fun CheckRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
    lead: (@Composable (tint: Color) -> Unit)? = null,
) {
    ConsoleRow(
        title, kitLook(), modifier, detail = detail, enabled = enabled, onClick = { onChange(!checked) },
        ticked = checked, interactionSource = interactionSource, lead = lead,
    )
}

/**
 * A card's first line: a state's [tag] (filled in [tone], or [filled] false an outline), its [words] in that colour, and a
 * quiet [end] (an age, a countdown). Everything wraps; TalkBack hears the line as one.
 */
@Composable
fun StateLine(tag: String, tone: Color, words: String, modifier: Modifier = Modifier, filled: Boolean = true, end: String? = null) {
    ConsoleStateLine(tag, tone, words, kitLook(), modifier, filled = filled, end = end)
}

/**
 * One of several, as a row (a choice with words on what it does): the chosen one washed and outlined in the accent with a
 * tick at the end (role RadioButton, selected). A tap picks it.
 */
@Composable
fun RadioRow(
    title: String,
    chosen: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    glyph: Glyph? = null,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
) {
    ConsoleRow(
        title, kitLook(), modifier, detail = detail, enabled = enabled, onClick = onClick, chosen = chosen,
        lead = glyph?.let { g -> { tint -> Icon(g, size = 16.dp, color = tint) } },
        interactionSource = interactionSource,
    )
}

/**
 * One of a few short choices side by side (Small, Medium, Large): boxes 48dp tall, the chosen one reversed, wrapping onto
 * another line rather than squeezing their words. [value] null chooses none (a filter that's off); one [enabled] says no to
 * is dimmed.
 */
@Composable
fun <T> Segments(options: List<Pair<T, String>>, value: T?, onChange: (T) -> Unit, modifier: Modifier = Modifier, enabled: (T) -> Boolean = { true }) {
    val haptics = rememberHaptics()
    ConsoleChoices(
        options.map { it.second }, options.indexOfFirst { it.first == value }, { i -> haptics.tick(); onChange(options[i].first) },
        kitLook(), modifier, enabled = { i -> enabled(options[i].first) },
    )
}

/** Tabs inside a screen or a pop-up (a sheet's parts): as [Segments], each a tab to TalkBack. */
@Composable
fun TabRow(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    ConsoleChoices(labels, selected, onSelect, kitLook(), modifier, tabs = true)
}

/** A short word in a box: a state (filled, in its colour) or a label ([filled] false: an outline). */
@Composable
fun Tag(word: String, modifier: Modifier = Modifier, tone: Color? = null, filled: Boolean = false) {
    val look = kitLook()
    ConsoleTag(word, tone ?: look.muted, look, modifier, filled = filled)
}

/**
 * A fact: [key] quiet at the start (at most 45% of the row), [value] in the rest, both wrapping, never cut. [code]: the value
 * is a path, an address or a version, in JetBrains Mono. With [onClick] or [onLongClick] (copy it) it's one 48dp target.
 */
@Composable
fun FactRow(
    key: String,
    value: String,
    modifier: Modifier = Modifier,
    tone: Color? = null,
    code: Boolean = false,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    val look = kitLook()
    ConsoleFact(
        key, value, if (code) consoleCodeLook(look) else look, modifier, tone = tone,
        onClick = onClick, onClickLabel = onClickLabel, onLongClick = onLongClick, onLongClickLabel = onLongClickLabel,
    )
}
