package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.startedFrom
import com.prudnikweb.hypernova.desktop.DesktopStrings
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.components.Capsule
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.home.SessionMenuState
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.session.AgentsBoard
import com.prudnikweb.hypernova.ui.session.sheetAgents
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose

/**
 * The agents board of the session [s] in the side pane ([SidePane]): what the phone's session sheet has on its Agents tab, drawn by the
 * same part ([AgentsBoard]), live from the hub. A row opens that agent's page, or that isolated session. Up and Down walk the rows, Enter
 * opens one, and a started session has its menu at the other mouse button, the menu key or Shift+F10. [inPlace]: the pane is in the
 * chat's place, so there's a way back to the chat as well.
 */
@Composable
internal fun BoardSide(hub: Station, s: Chat, menu: SessionMenuState, inPlace: Boolean) {
    val opener = LocalLauncher.current
    // The rows as they're drawn, for the arrows: the workflows' agents, the others, then the started sessions.
    val agents = sheetAgents(hub.workers(s.ref))
    val order = agents.workflows.flatMap { w -> w.agents.map { it.ref } } + agents.loose.map { it.ref } + hub.startedFrom(s.ref).map { it.ref }
    val rows = remember(s.ref) { HashMap<String, FocusRequester>() }
    val places = remember(s.ref) { HashMap<String, Rect>() }
    var at by remember(s.ref) { mutableStateOf<String?>(null) }
    val keys = remember { FocusRequester() }
    // Opened by hand, it has the keys on its first row; with none yet, the pane itself does.
    LaunchedEffect(order.isEmpty()) {
        if (!SidePane.takeKeys && at != null) return@LaunchedEffect
        val first = order.firstOrNull()
        if (first != null) SidePane.takeKeys = false
        runCatching { (first?.let(rows::get) ?: keys).requestFocus() }
    }

    // The row the keys are on can finish and leave under them: they go back to the first one, not to the list beside. Asked as the
    // rows change, while the leaving one still has them.
    val orphaned = remember(order) { at != null && at !in order }
    LaunchedEffect(order) {
        if (orphaned) runCatching { (order.firstOrNull()?.let(rows::get) ?: keys).requestFocus() }
    }

    fun walk(step: Int) {
        val i = order.indexOf(at)
        val next = if (i < 0) order.firstOrNull() else order.getOrNull(i + step)
        next?.let(rows::get)?.let { runCatching { it.requestFocus() } }
    }

    fun menuHere(): Boolean {
        val here = at ?: return false
        val started = hub.startedFrom(s.ref).firstOrNull { it.ref == here } ?: return false
        return menu.open(started, from = places[here])
    }

    Column(
        Modifier.fillMaxSize().focusRequester(keys).onKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
            when (e.key) {
                // Taken here even at the ends, so the list beside doesn't move on to another session.
                Key.DirectionDown -> { walk(1); true }
                Key.DirectionUp -> { walk(-1); true }
                Key.Menu -> menuHere()
                Key.F10 -> e.isShiftPressed && menuHere()
                else -> false
            }
        }.focusable(),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (inPlace) Capsule(Ui.go_previous.text(), { SidePane.close() }, kind = CapsuleKind.Faint, height = 32.dp)
            Prose(s.name, Modifier.weight(1f).semantics { heading() }, style = Lettering.headline, maxLines = 2)
            Capsule(DesktopStrings.getString(Str.thread_dismiss), { SidePane.close() }, kind = CapsuleKind.Faint, height = 32.dp)
        }
        Spacer(Modifier.height(2.dp))
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            AgentsBoard(
                hub, s,
                onAgent = { opener.agent(s.ref, it) },
                onSession = { opener.chat(it) },
                row = { ref, started -> boardRow(ref, started, menu, rows.getOrPut(ref) { FocusRequester() }, { places[ref] = it }, { places[ref] }) { has -> if (has) at = ref else if (at == ref) at = null } },
            )
        }
    }
}

/** What a row of the board adds for a pointer and the keys: the list's ring under each, and a started session's menu. */
@Composable
private fun boardRow(ref: String, started: Chat?, menu: SessionMenuState, focus: FocusRequester, placed: (Rect) -> Unit, place: () -> Rect?, keyed: (Boolean) -> Unit): Modifier {
    val source = remember(ref) { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var focused by remember(ref) { mutableStateOf(false) }
    val ring = when {
        focused -> Hue.text
        hovered -> Hue.text.copy(alpha = 0.3f)
        else -> Color.Transparent
    }
    val base = Modifier
        .focusRequester(focus)
        .onFocusChanged {
            focused = it.hasFocus
            keyed(it.hasFocus)
        }
        .onGloballyPositioned { placed(it.boundsInWindow()) }
        .pointerHoverIcon(PointerIcon.Hand)
        .hoverable(source)
        .border(1.5.dp, ring)
    // An agent's line has no box of its own: the ring stands clear of its dot.
    if (started == null) return base.padding(horizontal = 6.dp)
    if (menu.offer(started) == null) return base
    return SharedUi.platform.input.menuAt(base, DesktopStrings.getString(Str.session_menu), pressed = {}, open = { menu.open(started, at = it, from = place()) })
}
