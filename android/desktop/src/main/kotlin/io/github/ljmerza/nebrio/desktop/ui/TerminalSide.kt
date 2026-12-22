package io.github.ljmerza.nebrio.desktop.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.AreYouSure
import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.term.TermWords
import io.github.ljmerza.nebrio.data.term.terminalSubtitle
import io.github.ljmerza.nebrio.desktop.LocalShell
import io.github.ljmerza.nebrio.desktop.Ui
import io.github.ljmerza.nebrio.ui.LocalAffirm
import io.github.ljmerza.nebrio.ui.components.Capsule
import io.github.ljmerza.nebrio.ui.components.CapsuleKind
import io.github.ljmerza.nebrio.ui.components.EntryBox
import io.github.ljmerza.nebrio.ui.term.LiveTerminal
import io.github.ljmerza.nebrio.ui.term.TerminalPanel
import io.github.ljmerza.nebrio.ui.term.VtActions
import io.github.ljmerza.nebrio.ui.term.VtView
import io.github.ljmerza.nebrio.ui.term.atlasTermLook
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.theme.Prose

/** The tag of the terminal's pane, for the tests. */
const val TERM_TAG = "session-terminal"
const val TERM_FIND_TAG = "term-find"

/** How tall the panel's key row is (TermKeyRow): what's cut off the bottom here. */
private val KEY_ROW = 48.dp
private val KEYS_ROW = 56.dp
/** The least the session's name keeps beside the pane's buttons, before they go under it. */
private val NAME_MIN = 180.dp

/**
 * A session's live terminal in this window: its name and what can be done with the pane, who gets the keys, the find
 * box, and the shared panel round the shared view. Closing it leaves the session running.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
internal fun ColumnScope.TerminalSide(hub: Station, s: Chat, live: LiveTerminal) {
    val shell = LocalShell.current ?: return
    val session = live.session
    val state = live.state
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    val links = LocalUriHandler.current
    val ask = LocalAffirm.current
    var focused by remember { mutableStateOf(false) }
    var finding by remember(live) { mutableStateOf(false) }
    val findBox = remember { FocusRequester() }
    fun toTerminal() {
        runCatching { focus.requestFocus() }
    }
    fun stopFinding() {
        finding = false
        session.find("")
        toTerminal()
    }
    fun paste() {
        val text = shell.desk.pasteText() ?: return
        if (session.pasteAsks(text)) {
            ask(
                AreYouSure(Ui.desk_term_paste_title.text(), Ui.desk_term_paste_body.text(), Ui.desk_term_paste_yes.text(), risky = false) {
                    session.paste(text)
                    toTerminal()
                },
            )
        } else session.paste(text)
    }
    LaunchedEffect(live) { toTerminal() }
    LaunchedEffect(finding) { if (finding) runCatching { findBox.requestFocus() } }
    // Escape from elsewhere in the window steps back out of the find box before it puts the pane away.
    DisposableEffect(live) {
        val step = {
            if (finding) {
                stopFinding()
                true
            } else false
        }
        SidePane.back = step
        onDispose {
            if (SidePane.back === step) SidePane.back = null
            ChatKeys.terminalHasKeys = false
        }
    }

    val info = state.info
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(Modifier.weight(1f).widthIn(min = NAME_MIN).align(Alignment.CenterVertically)) {
            Prose(s.name, style = Lettering.headline, color = Hue.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Prose(
                terminalSubtitle(TermWords.default, info?.cols, info?.rows, info?.windows ?: s.tty?.computerCols ?: 0, s.workspace),
                style = Lettering.fine, color = Hue.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Capsule(Ui.desk_term_find.text(), { if (finding) stopFinding() else finding = true }, kind = CapsuleKind.Faint, height = 32.dp)
        Capsule(
            if (SidePane.filled.value) Ui.desk_term_unfill.text() else Ui.desk_term_fill.text(),
            {
                SidePane.filled.value = !SidePane.filled.value
                toTerminal()
            },
            kind = CapsuleKind.Faint, height = 32.dp,
        )
        Capsule(Ui.desk_term_close.text(), { SidePane.close() }, kind = CapsuleKind.Faint, height = 32.dp)
    }
    // One height whoever has the keys: the terminal under it mustn't move as they change hands, mid-click.
    Row(Modifier.fillMaxWidth().height(KEYS_ROW), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Prose(
            if (focused) Ui.desk_term_keys_here.text() else Ui.desk_term_keys_window.text(),
            Modifier.weight(1f), style = Lettering.fine, color = if (focused) Hue.highlight else Hue.textDim, maxLines = 2,
        )
        Capsule(Ui.desk_term_release.text(), { manager.clearFocus() }, kind = CapsuleKind.Faint, height = 32.dp, enabled = focused)
    }
    if (finding) Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        EntryBox(
            session.query, { session.find(it) },
            Modifier.weight(1f).testTag(TERM_FIND_TAG).focusRequester(findBox).onPreviewKeyEvent { e ->
                if (e.key != Key.Enter && e.key != Key.NumPadEnter && e.key != Key.Escape) return@onPreviewKeyEvent false
                if (e.type == KeyEventType.KeyDown) {
                    if (e.key == Key.Escape) stopFinding() else session.findNext(newer = e.isShiftPressed)
                }
                true
            },
            placeholder = Ui.desk_term_find_hint.text(), label = Ui.desk_term_find.text(),
        )
        if (session.query.isNotEmpty()) Prose(
            if (session.found.isEmpty()) Ui.desk_term_none.text() else Ui.desk_term_count.text().format(session.foundAt + 1, session.found.size),
            style = Lettering.fine, color = Hue.textDim, maxLines = 1,
        )
        Capsule(Ui.desk_term_older.text(), { session.findNext() }, kind = CapsuleKind.Faint, height = 32.dp)
        Capsule(Ui.desk_term_newer.text(), { session.findNext(newer = true) }, kind = CapsuleKind.Faint, height = 32.dp)
    }
    val actions = VtActions(
        link = { links.openUri(it) },
        copy = { shell.desk.copy(it) },
        paste = ::paste,
        find = { finding = true },
        ready = { state.pageReady() },
    )
    Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = 12.dp).border(1.dp, if (focused) Hue.highlight.copy(alpha = 0.5f) else Hue.rule)) {
        // With a keyboard there's no key row: the panel is given that much more than shows, and it's cut off. Tab from
        // outside lands on the terminal, never on a key that isn't there to see.
        WithoutKeyRow(
            Modifier.padding(1.dp).focusProperties {
                onEnter = {
                    if (requestedFocusDirection == FocusDirection.Next || requestedFocusDirection == FocusDirection.Previous) toTerminal()
                }
            }.focusGroup(),
        ) {
            TerminalPanel(
                state = state,
                look = atlasTermLook(),
                surface = { modifier ->
                    // Clear of the frame, as the page keeps clear of the screen's edges.
                    VtView(session, actions, focus, modifier.padding(start = 8.dp, end = 6.dp)) {
                        focused = it
                        ChatKeys.terminalHasKeys = it
                    }
                },
                onKey = session::key,
                onPaste = ::paste,
                onKeyboard = ::toTerminal,
                onLatest = {
                    session.latest()
                    toTerminal()
                },
                onBack = { SidePane.close() },
            )
        }
    }
}

/** [content] measured [KEY_ROW] taller than its room and cut to the room, so what's at its foot isn't drawn. */
@Composable
private fun WithoutKeyRow(modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier.clipToBounds()) { measurables, constraints ->
        val more = constraints.maxHeight + KEY_ROW.roundToPx()
        val placed = measurables.map { it.measure(constraints.copy(minHeight = more, maxHeight = more)) }
        layout(constraints.maxWidth, constraints.maxHeight) { placed.forEach { it.place(0, 0) } }
    }
}
