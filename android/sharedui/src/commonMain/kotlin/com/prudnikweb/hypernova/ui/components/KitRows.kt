package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.console.ConsoleCard
import com.prudnikweb.hypernova.ui.console.ConsoleChoices
import com.prudnikweb.hypernova.ui.console.ConsoleFact
import com.prudnikweb.hypernova.ui.console.ConsoleFacts
import com.prudnikweb.hypernova.ui.console.ConsoleFactsScope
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
    glyph: Mark? = null,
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
        lead = lead ?: glyph?.let { g -> { tint -> Emblem(g, size = 16.dp, color = tint) } },
        end = value,
        trail = if (chevron || trailing != null) {
            { tint ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    trailing?.invoke()
                    if (trailing != null && chevron) Spacer(Modifier.width(8.dp))
                    if (chevron) Emblem(Mark.Caret, size = 12.dp, color = tint)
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
    glyph: Mark? = null,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
) {
    ConsoleRow(
        title, kitLook(), modifier, detail = detail, enabled = enabled, onClick = onClick, chosen = chosen,
        lead = glyph?.let { g -> { tint -> Emblem(g, size = 16.dp, color = tint) } },
        interactionSource = interactionSource,
    )
}

/**
 * A row holding content of its own (a picker's model with its chips, a server with its link, a folder with its path): the
 * card's square box ([Card]), at least [min] tall with its content centred, rows 8dp apart; the whole row one target with a
 * haptic tick. [chosen]: washed and outlined in the accent as [RadioRow]'s chosen one, and selected to TalkBack. [radio]: it's
 * one of several (role RadioButton), else a button. [said]: what TalkBack hears for the whole row. Not [enabled]: at 40%, and a
 * tap does nothing.
 */
@Composable
fun SelectRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    chosen: Boolean = false,
    radio: Boolean = false,
    said: String? = null,
    onClickLabel: String? = null,
    enabled: Boolean = true,
    min: Dp = 48.dp,
    content: @Composable RowScope.() -> Unit,
) {
    val look = kitLook()
    val haptics = rememberHaptics()
    // The chosen one's wash is the card's own fill, as ConsoleRow's: the accent at 10% over the panel.
    val box = if (chosen) look.copy(panel = look.live.copy(alpha = look.live.alpha * 0.1f).compositeOver(look.panel)) else look
    ConsoleCard(
        box,
        modifier
            .padding(bottom = 8.dp)
            .heightIn(min = min)
            .alpha(if (enabled) 1f else 0.4f)
            .semantics(mergeDescendants = true) {
                role = if (radio) Role.RadioButton else Role.Button
                selected = chosen
                if (said != null) contentDescription = said
                // Disabled, it still says what a tap would do, as a disabled button does, and the tap does nothing.
                if (!enabled) {
                    disabled()
                    this.onClick(label = onClickLabel, action = null)
                }
            },
        edge = if (chosen) look.live else null,
        onClick = if (enabled) ({ haptics.tick(); onClick() }) else null,
        onClickLabel = onClickLabel,
    ) {
        // The card's 10dp above and below are inside [min]: the row takes the rest, so its content sits in the middle.
        Row(Modifier.fillMaxWidth().heightIn(min = (min - 20.dp).coerceAtLeast(0.dp)), verticalAlignment = Alignment.CenterVertically, content = content)
    }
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
 * Facts shown together whose values all start at one place (owner, 2026-11-12: "align the versioning"):
 * each `fact(key, value)` inside as [FactRow] draws it, the keys in one column as wide as the widest
 * (console-kit Change 13). [code] draws them all monospaced, as [FactRow]'s `code` does.
 */
@Composable
fun FactRows(modifier: Modifier = Modifier, code: Boolean = false, content: @Composable ConsoleFactsScope.() -> Unit) {
    val look = kitLook()
    ConsoleFacts(if (code) consoleCodeLook(look) else look, modifier, content)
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
