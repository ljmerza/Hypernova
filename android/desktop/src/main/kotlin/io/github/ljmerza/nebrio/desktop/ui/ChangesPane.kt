package io.github.ljmerza.nebrio.desktop.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.desktop.DesktopStrings
import io.github.ljmerza.nebrio.desktop.Ui
import io.github.ljmerza.nebrio.ui.changes.agentAtWork
import io.github.ljmerza.nebrio.ui.changes.atlasChangesLook
import io.github.ljmerza.nebrio.ui.changes.changesFolder
import io.github.ljmerza.nebrio.ui.changes.ChangesPaneState
import io.github.ljmerza.nebrio.ui.changes.ChangesPaneView
import io.github.ljmerza.nebrio.ui.changes.rememberChangesCalls
import io.github.ljmerza.nebrio.ui.changes.rememberChangesPane
import io.github.ljmerza.nebrio.ui.components.Capsule
import io.github.ljmerza.nebrio.ui.components.CapsuleKind
import io.github.ljmerza.nebrio.ui.components.engineName
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.theme.Prose

/** The tag of the changes' panel, for the tests. */
const val CHANGES_TAG = "changes-pane"

/**
 * What changed in [s]'s project, in the side pane ([SidePane]): its title and where it is, a way out, and the phone's own
 * pages (`ui.changes`), the list with a file's lines beside it where the pane has the room. [inPlace]: the pane is in the
 * chat's place, so there's a way back to the chat as well.
 *
 * It's the session's own: another session brings another [rememberChangesPane], so nothing of the first is on screen while
 * the second loads. The arrows walk the files while the pane has the keys; Escape's step back is [SidePane.back].
 */
@Composable
internal fun ChangesSide(hub: Station, s: Chat, inPlace: Boolean) {
    val calls = rememberChangesCalls(hub, s) { SidePane.close() }
    val pane = rememberChangesPane(s.ref, changesFolder(s), agentAtWork(s), engineName(s.codex), calls)
    DisposableEffect(pane) {
        val step = { pane.back() }
        SidePane.back = step
        onDispose { if (SidePane.back === step) SidePane.back = null }
    }
    val keys = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (SidePane.takeKeys) {
            SidePane.takeKeys = false
            runCatching { keys.requestFocus() }
        }
    }
    // Choosing a file takes the row that had the focus out of the window: the pane has the keys again, for the arrows.
    LaunchedEffect(pane.openPath) { if (pane.openPath != null) runCatching { keys.requestFocus() } }
    Column(
        Modifier.fillMaxSize()
            .focusRequester(keys)
            // A press anywhere in the pane gives it the keys, and still goes on to what's under it.
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    runCatching { keys.requestFocus() }
                }
            }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown || e.isCtrlPressed || e.isAltPressed || e.isMetaPressed) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionDown -> pane.walk(1)
                    Key.DirectionUp -> pane.walk(-1)
                    else -> false
                }
            }
            .focusable(),
    ) {
        ChangesHeader(pane, inPlace)
        Spacer(Modifier.height(8.dp))
        ChangesPaneView(pane, atlasChangesLook(), Ui.desk_changes_pick.text(), Modifier.weight(1f).fillMaxWidth())
    }
}

/** The title and the branch in its folder, with Back (from a file, or where the pane is the chat's place) and Hide this. */
@Composable
private fun ChangesHeader(pane: ChangesPaneState, inPlace: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // Back is a step: from a file to the list, and from the list (where the pane is the chat's place) to the chat.
        if (inPlace || pane.openPath != null) Capsule(Ui.go_previous.text(), { if (!pane.back()) SidePane.close() }, kind = CapsuleKind.Faint, height = 32.dp)
        Column(Modifier.weight(1f)) {
            Prose(pane.title, Modifier.semantics { heading() }, style = Lettering.headline, maxLines = 1)
            pane.subtitle?.let { Prose(it, style = Lettering.fine, color = Hue.textDim, maxLines = 1) }
        }
        Capsule(DesktopStrings.getString(Str.thread_dismiss), { SidePane.close() }, kind = CapsuleKind.Faint, height = 32.dp)
    }
}
