package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.console.ConsoleCard
import com.prudnikweb.hypernova.ui.console.ConsoleEmpty
import com.prudnikweb.hypernova.ui.console.ConsoleHeading
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.console.ConsoleNote
import com.prudnikweb.hypernova.ui.console.ConsoleSection
import com.prudnikweb.hypernova.ui.platform.rememberHaptics
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import com.prudnikweb.hypernova.ui.theme.atlasConsoleLook

/*
 * The kit (docs/DESIGN.md, "The kit"; owner, 2026-11-10: "a full kit, enforced, moved over batch by batch"): the one way a
 * screen draws a button, an input or a container. Each piece has one look, the Console look's, drawn by the sealed pieces
 * in ui/console with every colour and face from a ConsoleLook ([kitLook]), so the Font setting and a theme reach it. They
 * fill the width they're given: a screen's list takes the side margin once (screenPadding() or screenSides(),
 * ScreenEdges.kt), and the pieces sit inside it. scripts/arch-check.py's `kit-only` keeps screens from building their own.
 * This file: the look, the containers, notes and the empty state.
 */

/** The kit's look where it's drawn: a pop-up's or a screen's ([KitScreen]), else the Console look over the star chart. */
@Composable
fun kitLook(): ConsoleLook = LocalConsole.current ?: atlasConsoleLook()

/**
 * A screen in the kit's look: the kit's pieces draw in it, and so does what's still the older kit inside (`Prose`, `Ribbon`,
 * `Capsule`, `FrostedCard`, the rows and fields), wrapping rather than cutting. Over the star chart unless a pop-up already gave one.
 */
@Composable
fun KitScreen(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalConsole provides kitLook(), content = content)
}

/**
 * A box that's one thing: a square panel with a 1dp outline ([edge] at 55% for one that needs a look), 12 by 10dp inside.
 * With [onClick] the whole card is one target (role Button), with [onLongClick] a long press too, with a haptic tick.
 */
@Composable
fun Card(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    edge: Color? = null,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val haptics = rememberHaptics()
    ConsoleCard(
        kitLook(), modifier, edge = edge,
        onClick = onClick, onClickLabel = onClickLabel,
        onLongClick = onLongClick?.let { long -> { haptics.longPress(); long() } }, onLongClickLabel = onLongClickLabel,
        interactionSource = interactionSource, content = content,
    )
}

/** A box holding a form's parts (a choice and its words, facts, buttons), not a target: the card's box, 8dp between its parts. */
@Composable
fun Panel(modifier: Modifier = Modifier, edge: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    ConsoleCard(kitLook(), modifier, edge = edge) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

/**
 * A section: [heading] (14sp bold, a heading to TalkBack), [end] quiet at its end (a count, a state), [note] under it, then
 * its parts 8dp apart. No rule and no box: its parts bring their own.
 */
@Composable
fun Section(heading: String, modifier: Modifier = Modifier, note: String? = null, end: String? = null, content: @Composable ColumnScope.() -> Unit) {
    ConsoleSection(heading, kitLook(), modifier, note = note, end = end, content = content)
}

/**
 * A group's name over its items (Home's groups, History's days): 17sp bold, its [count] quiet after it, 20dp above and 8dp
 * below. It sits in the screen's list, already on the margin, so it adds none. TalkBack hears [said], else the name and count.
 */
@Composable
fun Heading(name: String, modifier: Modifier = Modifier, count: Int? = null, tone: Color? = null, said: String? = null) {
    val look = kitLook()
    ConsoleHeading(name, count, look.copy(side = 0.dp), modifier, tone = tone ?: look.ink, said = said)
}

/** What a note is about: news, something to watch, or something that went wrong. Its tag's word and colour say which. */
enum class BannerKind { Info, Warning, Error }

/**
 * A note across a screen: a bar and a tag of its kind's colour, [title], [body] under it, an [action] button, and a cross to
 * put it away when [onDismiss] is given ([dismissLabel] for TalkBack, Close unless said).
 */
@Composable
fun Banner(
    kind: BannerKind,
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    action: String? = null,
    onAction: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    dismissLabel: String? = null,
) {
    val look = kitLook()
    val (word, tone) = when (kind) {
        BannerKind.Info -> stringResource(Str.kit_note_info) to look.ink
        BannerKind.Warning -> stringResource(Str.kit_note_warning) to look.ask
        BannerKind.Error -> stringResource(Str.console_tag_err) to look.stop
    }
    ConsoleNote(
        word, tone, title, look, modifier, body = body, action = action, onAction = onAction,
        onDismiss = onDismiss, dismissLabel = dismissLabel ?: stringResource(Str.dismiss),
        dismissMark = { tint -> Emblem(Mark.Close, size = 12.dp, color = tint) },
    )
}

/** What a list shows when it has nothing: [glyph], [title], [body] and an [action], in a quiet box. */
@Composable
fun EmptyState(title: String, modifier: Modifier = Modifier, body: String? = null, glyph: Mark? = null, action: String? = null, onAction: (() -> Unit)? = null) {
    ConsoleEmpty(
        title, kitLook(), modifier, body = body,
        mark = glyph?.let { g -> { tint -> Emblem(g, size = 22.dp, color = tint) } },
        action = action, onAction = onAction,
    )
}

/**
 * A sheet: the pop-ups' window rising from the bottom, square and solid, on the side margin, with a handle; [content] brings
 * its title and draws in the kit's look. [height]: a height of its own; [scroll] false: [content] scrolls by itself.
 */
@Composable
fun PopupSheet(title: String, onDismiss: () -> Unit, height: Dp? = null, scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    FrostedSheet(title, onDismiss, height, scroll, content)
}

/**
 * A choice, as the pop-ups' window near the bottom: [eyebrow], [title], [line], [body], [more] behind More, then
 * [secondary] and [primary] side by side. [tint] colours its outline (Auto, Bypass, a destructive choice). For a plain yes or
 * no, [AffirmDialog].
 */
@Composable
fun PopupDialog(
    onDismiss: () -> Unit,
    title: String,
    primary: SheetButton,
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    line: String? = null,
    secondary: SheetButton? = null,
    tint: Color? = null,
    warm: Boolean = false,
    moreLabel: String? = null,
    more: (@Composable ColumnScope.() -> Unit)? = null,
    body: (@Composable ColumnScope.() -> Unit)? = null,
) {
    FrostedDialog(onDismiss, title, primary, modifier, eyebrow, line, secondary, tint, warm, moreLabel, more, body)
}
