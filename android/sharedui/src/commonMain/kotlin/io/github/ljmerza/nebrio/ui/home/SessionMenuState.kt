package io.github.ljmerza.nebrio.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.data.Servers
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.components.MenuAnchor
import io.github.ljmerza.nebrio.ui.platform.SharedUi
import io.github.ljmerza.nebrio.ui.platform.rememberHaptics
import io.github.ljmerza.nebrio.ui.platform.stringResource

/** Where a session menu opens where a menu is a box ([MenuAnchor]): [anchor], and [from], the row or the name it was opened from, where Rename's field stands. */
internal class MenuPlace(val anchor: MenuAnchor, val from: Rect?)

/**
 * A screen's session menu ([SessionMenu]), whatever opens it: when it's offered, which session it's open on and at which
 * page. A screen keeps one ([rememberSessionMenu]) and shows it once ([SessionMenuHost]); a row takes [onRow], a name
 * [onName], and a button or a key calls [open]. It's the screen's and not the row's, so a row that changes group or scrolls
 * away leaves its menu open.
 */
@Stable
internal class SessionMenuState(
    val hub: Station, private val offerOf: (Chat) -> MenuOffer, at: MutableState<String?>, page: MutableState<MenuPage>, private val endNow: (Chat) -> Unit,
) {
    private var at by at
    internal var page by page
        private set

    /** Where it opens where a menu is a box, not a sheet: nothing to say, nothing set. Not kept over a screen's making again. */
    internal var place by mutableStateOf<MenuPlace?>(null)
        private set
    private val rows = HashMap<String, Rect>()
    private val names = HashMap<String, Rect>()

    /** What [s]'s menu has now. Null when that's nothing, or while the server's list isn't current enough to act on ([Servers.fresh]). */
    fun offer(s: Chat): MenuOffer? = offerOf(s).takeIf { it.any && Servers.fresh(hub.reach.condition) }

    /**
     * Opens it on [s], at [page]. False, and nothing opens, where it isn't offered. As a box, it opens at [at] (the pointer's place in the window) or,
     * with none, under [from] (the name it was opened from), else under its row or its name: where the keys are.
     */
    fun open(s: Chat, page: MenuPage = MenuPage.Actions, at: Offset? = null, from: Rect? = null): Boolean {
        if (offer(s) == null) return false
        this.page = page
        val stands = from ?: rows[s.ref] ?: names[s.ref]
        place = when {
            at != null -> MenuPlace(MenuAnchor.Point(at), stands)
            stands != null -> MenuPlace(MenuAnchor.Under(stands), stands)
            else -> null
        }
        this.at = s.ref
        return true
    }

    fun close() {
        at = null
        place = null
    }

    /** End session, which has no page: it goes at once, as from the menu. */
    fun end(s: Chat) = endNow(s)

    /** The session it's open on, while it's offered there: one that goes off the link takes its menu with it. */
    val shown: Chat? get() = at?.let(hub::chat)?.takeIf { offer(it) != null }

    /** What opens it on a row: a long press on the phone, the other mouse button on a computer. */
    @Composable
    fun onRow(s: Chat): Modifier {
        if (offer(s) == null) return Modifier
        val label = stringResource(Str.session_menu)
        val haptics by rememberUpdatedState(rememberHaptics())
        val now by rememberUpdatedState(s)
        return remember(this, s.ref, label) {
            val input = SharedUi.platform.input
            // Where a box would open: under this row for the keys, at the pointer for the mouse.
            val track = if (input.menusAtPointer) Modifier.onGloballyPositioned { rows[s.ref] = it.boundsInWindow() } else Modifier
            input.menuAt(track, label, pressed = { haptics.longPress() }, open = { at -> open(now, at = at) })
        }
    }

    /** What opens it on a session's name: a plain press. */
    @Composable
    fun onName(s: Chat): Modifier {
        if (offer(s) == null) return Modifier
        val press = remember { MutableInteractionSource() }
        val input = SharedUi.platform.input
        val track = if (input.menusAtPointer) Modifier.onGloballyPositioned { names[s.ref] = it.boundsInWindow() } else Modifier
        return input.pillPointer(Modifier, press, true)
            .then(track)
            .clickable(press, indication = null, onClickLabel = stringResource(Str.session_menu), role = Role.Button) { open(s, from = names[s.ref]) }
    }
}

/** [offerOf]: what a session's menu offers on this system, [MenuOffer.of] unless it has a rule of its own. */
@Composable
internal fun rememberSessionMenu(hub: Station, offerOf: (Chat) -> MenuOffer = MenuOffer::of): SessionMenuState {
    val at = rememberSaveable(hub) { mutableStateOf<String?>(null) }
    val page = rememberSaveable(hub) { mutableStateOf(MenuPage.Actions) }
    val end by rememberUpdatedState(rememberEndSession(hub))
    return remember(hub, at, page) { SessionMenuState(hub, offerOf, at, page) { end(it) } }
}

/** Shows [menu] while it's open. */
@Composable
internal fun SessionMenuHost(menu: SessionMenuState) {
    val s = menu.shown ?: return
    SessionMenu(menu.hub, s, onDismiss = menu::close, start = menu.page, offer = menu.offer(s) ?: return, place = menu.place)
}
