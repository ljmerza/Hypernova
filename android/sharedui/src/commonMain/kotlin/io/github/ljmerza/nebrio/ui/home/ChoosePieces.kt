package io.github.ljmerza.nebrio.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.ui.console.ConsoleLook
import io.github.ljmerza.nebrio.ui.session.ChatDrawer
import io.github.ljmerza.nebrio.ui.components.DoubleCheckCard
import io.github.ljmerza.nebrio.ui.components.Emblem
import io.github.ljmerza.nebrio.data.Fault
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.theme.LocalConsole
import io.github.ljmerza.nebrio.ui.components.Mark
import io.github.ljmerza.nebrio.ui.theme.Prose
import io.github.ljmerza.nebrio.ui.components.SelectRow
import io.github.ljmerza.nebrio.ui.platform.SharedUi
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.components.modeMark
import io.github.ljmerza.nebrio.ui.components.needsDoubleCheck
import io.github.ljmerza.nebrio.ui.theme.popupConsoleLook
import io.github.ljmerza.nebrio.ui.platform.rememberHaptics
import io.github.ljmerza.nebrio.ui.platform.stringResource

// The choosing parts every system draws: the chip, its words and the permission-mode picker. Nothing here is the
// phone's own: the words are the shared ones, the tick is the shared haptics', the think-twice cases the shared list.

// ─── Shared with NewChatPickers.kt ───────────────────────────────────────────

/** The look the pop-up provides; a pop-up's own when drawn outside one. */
@Composable
internal fun nspLook(): ConsoleLook = LocalConsole.current ?: popupConsoleLook()

/** A small square badge holding [glyph] in [color]. */
@Composable
internal fun NspBadge(glyph: Mark, color: Color) {
    Box(
        Modifier.size(30.dp).border(1.dp, color.copy(alpha = color.alpha * 0.6f)),
        contentAlignment = Alignment.Center,
    ) { Emblem(glyph, size = 14.dp, color = color) }
}

// ─── The chips ───────────────────────────────────────────────────────────────

/** A choice on a sheet, as a chip that opens a list: one stop to a screen reader, saying [said]. */
@Composable
internal fun ChooseTag(said: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color? = null, content: @Composable RowScope.() -> Unit) {
    val look = nspLook()
    val haptics = rememberHaptics()
    val change = stringResource(Str.starter_alter)
    val source = remember { MutableInteractionSource() }
    val held by source.collectIsPressedAsState()
    val tap = {
        haptics.tick()
        onClick()
    }
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clearAndSetSemantics {
                contentDescription = said
                role = Role.Button
                onClick(label = change) { tap(); true }
            }
            .clickable(interactionSource = source, indication = null, onClick = tap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .background(if (held) look.pressed else look.panel)
                .border(1.dp, tint?.let { it.copy(alpha = it.alpha * 0.67f) } ?: look.line)
                .heightIn(min = 36.dp)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            content()
            Emblem(Mark.Caret, Modifier.rotate(90f), size = 10.dp, color = Hue.textDim)
        }
    }
}

/** A chip's words: small, semi-bold, wrapping whole. */
@Composable
internal fun TagText(text: String, color: Color = Hue.text, modifier: Modifier = Modifier) {
    Prose(text, modifier, style = Lettering.fine.copy(fontWeight = FontWeight.SemiBold), color = color)
}

// ─── Part 4: the mode picker ─────────────────────────────────────────────────

private const val TAP_NOW = 0
private const val TAP_ASK = 1
private const val TAP_NOTHING = 2

/** What a tap on [mode] does while [current] is chosen, [case] the think-twice case found (null: none could be read). */
private fun nspModeTap(mode: String, current: String, case: Fault?): Int = when {
    mode == current || !needsDoubleCheck(mode) -> TAP_NOW
    case != null -> TAP_ASK
    nspBypass(mode) -> TAP_NOTHING
    else -> TAP_NOW
}

/** Bypass: the mode drawn with the struck shield. */
private fun nspBypass(mode: String): Boolean = modeMark(mode) == Mark.GuardOff

/** The permission-mode picker: a row for each of [modes], [mode] chosen; Auto and Bypass ask to think twice first. */
@Composable
internal fun ModeDrawer(mode: String, onPick: (String) -> Unit, onDismiss: () -> Unit, modes: List<String> = CHOOSABLE) {
    val incidents = SharedUi.platform.device.incidents()
    var askId by rememberSaveable { mutableStateOf<String?>(null) }
    var askMode by rememberSaveable { mutableStateOf<String?>(null) }
    val title = stringResource(Str.level)
    ChatDrawer(title = title, onDismiss = onDismiss) {
        val asked = askMode
        val case = askId?.let { incidents.byId(it) }
        if (asked != null && case != null) {
            DoubleCheckCard(
                mode = asked,
                incident = case,
                onKeep = { askId = null; askMode = null },
                onGoOn = { askId = null; askMode = null; onPick(asked) },
            )
            return@ChatDrawer
        }
        Prose(title, Modifier.padding(bottom = 10.dp), style = Lettering.banner, color = Hue.text)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (m in modes) NspModeRow(m, m == mode) {
                val found = if (m != mode && needsDoubleCheck(m)) incidents.next() else null
                when (nspModeTap(m, mode, found)) {
                    TAP_NOW -> onPick(m)
                    TAP_ASK -> { askId = found?.ref; askMode = m }
                    else -> {}
                }
            }
        }
    }
}

/** A mode row: a badge with the mode's glyph, its name and line, the chosen mark. */
@Composable
private fun NspModeRow(mode: String, chosen: Boolean, onClick: () -> Unit) {
    val tone = modeColour(mode)
    val title = modeName(mode)
    val line = modeRow(mode)
    SelectRow(onClick = onClick, chosen = chosen, radio = true, said = title + DOT + line) {
        Spacer(Modifier.width(10.dp))
        Box(Modifier.clearAndSetSemantics {}) { NspBadge(modeMark(mode), tone ?: if (chosen) Hue.highlight else Hue.textMuted) }
        Column(Modifier.weight(1f).padding(start = 10.dp, top = 8.dp, bottom = 8.dp).clearAndSetSemantics {}) {
            Prose(title, style = Lettering.main, color = tone ?: Hue.text)
            Prose(line, style = Lettering.fine, color = Hue.textDim)
        }
        Spacer(Modifier.width(8.dp))
        PickedMark(chosen)
        Spacer(Modifier.width(12.dp))
    }
}

private const val DOT = ". "
