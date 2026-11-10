package com.prudnikweb.hypernova.ui.term

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.term.TermKey
import com.prudnikweb.hypernova.data.term.TermWords

private val RowHeight = 48.dp
private val KeyHeight = 36.dp
private val KeyMinWidth = 38.dp
private val KeyGap = 6.dp
private val KeyShape = RoundedCornerShape(8.dp)

/** Test tag of a key's drawn shape: this prefix and the key's label. */
internal const val KeyTagPrefix = "termKey:"

/**
 * The row of keys a phone keyboard lacks: a left part that scrolls, and Enter and the keyboard key
 * that are always visible. Keys only take taps while the terminal is live, except the keyboard key.
 */
@Composable
fun TermKeyRow(
    state: TerminalState, look: TermLook,
    onKey: (TermKey) -> Unit, onPaste: () -> Unit, onKeyboard: () -> Unit,
    words: TermWords = TermWords.default, modifier: Modifier = Modifier,
) {
    val live = state.status == TerminalStatus.Live
    // The first key's drawn edge sits [TermLook.side] from the row's start and the keyboard key's from its end.
    // Half a gap of that is the key's own touch target (never more than [side]); the rest is plain space,
    // so no padding is ever negative. The space at the start scrolls with the keys.
    val half = KeyGap / 2
    val edgeTouch = minOf(half, look.side)
    val edgeSpace = (look.side - edgeTouch).coerceAtLeast(0.dp)
    Row(
        modifier.fillMaxWidth().height(RowHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState()).padding(start = edgeSpace),
        ) {
            TermKeyButton(words.keyEsc, null, look, live, start = edgeTouch) { onKey(TermKey.Esc) }
            TermKeyButton(words.keyTab, null, look, live) { onKey(TermKey.Tab) }
            TermKeyButton(words.keyShiftTab, null, look, live) { onKey(TermKey.ShiftTab) }
            TermKeyButton(
                words.keyCtrl, if (state.ctrlArmed) words.ctrlOn else words.ctrlOff, look, live,
                accent = state.ctrlArmed,
            ) { state.toggleCtrl() }
            TermKeyButton("↑", words.up, look, live) { onKey(TermKey.Up) }
            TermKeyButton("↓", words.down, look, live) { onKey(TermKey.Down) }
            TermKeyButton("←", words.left, look, live) { onKey(TermKey.Left) }
            TermKeyButton("→", words.right, look, live) { onKey(TermKey.Right) }
            TermKeyButton(words.keyCtrlC, null, look, live) { onKey(TermKey.CtrlC) }
            TermKeyButton(words.keySlash, null, look, live) { onKey(TermKey.Slash) }
            TermKeyButton(words.keyPaste, null, look, live) { onPaste() }
        }
        Row(Modifier.fillMaxHeight().padding(end = edgeSpace)) {
            TermKeyButton(words.keyEnter, null, look, live, accent = true) { onKey(TermKey.Enter) }
            TermKeyButton("⌨", words.keyboard, look, enabled = true, end = edgeTouch) { onKeyboard() }
        }
    }
}

/** One key: drawn 36dp tall, with the whole row height and half of each gap as its touch target. */
@Composable
private fun TermKeyButton(
    label: String, description: String?, look: TermLook, enabled: Boolean,
    accent: Boolean = false, start: Dp = KeyGap / 2, end: Dp = KeyGap / 2, onClick: () -> Unit,
) {
    val fill = if (accent) look.keyFillAccent else look.keyFill
    val ink = when {
        !enabled -> look.inkDisabled
        accent -> look.accent
        else -> look.ink
    }
    Box(
        Modifier
            .fillMaxHeight()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .padding(start = start, end = end),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .testTag(KeyTagPrefix + label)
                .height(KeyHeight)
                .defaultMinSize(minWidth = KeyMinWidth)
                .clip(KeyShape)
                .background(fill)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(label, style = look.keyLabel.copy(color = ink))
        }
    }
}
