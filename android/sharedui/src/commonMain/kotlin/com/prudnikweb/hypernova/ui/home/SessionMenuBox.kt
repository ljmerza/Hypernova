package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.ReadState
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.HomeFolds
import com.prudnikweb.hypernova.data.AgentFoldState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ClaudeEffort
import com.prudnikweb.hypernova.data.LlmNames
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.MenuBox
import com.prudnikweb.hypernova.ui.components.MenuNote
import com.prudnikweb.hypernova.ui.components.MenuRow
import com.prudnikweb.hypernova.ui.components.MenuRule
import com.prudnikweb.hypernova.ui.components.MenuSide
import com.prudnikweb.hypernova.ui.components.Section
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.components.modeMark
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.session.ChatEmblem
import com.prudnikweb.hypernova.ui.session.ChatMark
import com.prudnikweb.hypernova.ui.session.EffortPicker
import com.prudnikweb.hypernova.ui.session.ModeChangePart
import com.prudnikweb.hypernova.ui.session.WaitingNameLine
import com.prudnikweb.hypernova.ui.session.canChangeMode
import com.prudnikweb.hypernova.ui.session.canChangeModel
import com.prudnikweb.hypernova.ui.session.modeFixedWhy
import com.prudnikweb.hypernova.ui.session.modeWords
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose

/*
 * The session menu where a menu is a small box at the pointer (docs/DESIGN.md, "Menu box"): the same offers and the same pages as the sheet
 * ([SessionMenu]), drawn as one list, with Mode and Effort as a second list beside their row. What a pick does is the sheet's own code: Rename's form,
 * the mode's picker with its think-twice card, the effort's flow, the confirms of Remove and Restart.
 */

/** The pages that are drawn in the box: its list, the second lists from it, and Rename's field. The others (a confirm, the model's switch, MCP) are as they are. */
internal fun MenuPage.inBox(): Boolean = this == MenuPage.Actions || this == MenuPage.Mode || this == MenuPage.Effort || this == MenuPage.Rename

/** The width of the second list: the mode's five choices go in a row of their own, and wrap where it's narrow. */
private val SIDE_WIDTH = 340.dp

/** The list, and Mode's or Effort's choices beside it ([page]), at [place]. */
@Composable
internal fun SessionMenuBox(hub: Station, s: Chat, place: MenuPlace, page: MenuPage, offer: MenuOffer, onPage: (MenuPage) -> Unit, onDismiss: () -> Unit) {
    // Where the rows that open a second list stand, for it to open beside them.
    val rowAt = remember(s.ref) { HashMap<MenuPage, Rect>() }
    val back = { onPage(MenuPage.Actions) }
    val side = when (page) {
        MenuPage.Mode -> MenuSide(rowAt[page] ?: Rect.Zero, SIDE_WIDTH, back) { inPlace ->
            if (inPlace) WayBack(back)
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                Section(stringResource(Str.level), note = s.name) { ModeChangePart(hub, s, canChangeMode(s), onChanged = onDismiss) }
            }
        }
        MenuPage.Effort -> MenuSide(rowAt[page] ?: Rect.Zero, SIDE_WIDTH, back) { inPlace ->
            if (inPlace) WayBack(back)
            var shown by remember(s.ref, s.effort) { mutableStateOf(s.effort) }
            EffortPicker(
                hub, s, shown, onShown = { shown = it }, onClose = onDismiss,
                frame = { effort, onPick, _, top -> EffortChoices(effort, onPick, top) },
            )
        }
        else -> null
    }
    MenuBox(place.anchor, onDismiss, pane = s.name, side = side) {
        MenuList(hub, s, offer, onPage, onDismiss) { which, at -> rowAt[which] = at }
    }
}

/** The way back from a second list that stands in the list's place: the list has gone, and this is how it comes again. */
@Composable
private fun WayBack(back: () -> Unit) {
    MenuRow(stringResource(Str.go_previous), back, lead = { Emblem(Mark.Return, size = 14.dp, color = Hue.textMuted) })
}

/** Claude Code's effort levels, [chosen] ticked: the effort picker's rows ([EffortPicker]'s frame), each said as the sheet's are (its name, then what it does). */
@Composable
private fun EffortChoices(chosen: String?, onPick: (String?) -> Unit, top: (@Composable () -> Unit)?) {
    Prose(
        stringResource(Str.effort), Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 4.dp).semantics { heading() },
        style = Lettering.caption, color = Hue.textDim,
    )
    if (top != null) Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) { top() }
    for (level in ClaudeEffort.LEVELS) {
        val name = claudeEffortTitle(level)
        val line = claudeEffortLine(level)
        MenuRow(name, { onPick(level) }, Modifier.semantics { contentDescription = "$name. $line" }, ticked = level == chosen)
    }
}

/** What the sheet's menu offers, in the sheet's order but for the end of it: what ends a session or removes it comes last, apart and red. */
@Composable
private fun MenuList(hub: Station, s: Chat, offer: MenuOffer, onPage: (MenuPage) -> Unit, onDismiss: () -> Unit, standsAt: (MenuPage, Rect) -> Unit) {
    val end = rememberEndSession(hub)
    val look = kitLook()
    val mark = Hue.highlightDim
    val restart: @Composable () -> Unit = {
        MenuRow(stringResource(Str.session_restart_full), { onPage(MenuPage.Restart) }, lead = { ChatEmblem(ChatMark.Restart, size = 16.dp, color = mark) })
        MenuNote(stringResource(Str.session_restart_line))
    }
    // First on a job that runs an old Claude Code, as the sheet's notice above says so.
    if (offer.restart && s.agentOutdated != null) restart()
    if (offer.rename) {
        MenuRow(stringResource(Str.session_rename), { onPage(MenuPage.Rename) }, lead = { ChatEmblem(ChatMark.Amend, size = 16.dp, color = mark) })
        // A rename waiting for the session's prompt: the new name under Rename.
        s.pendingName?.let { WaitingNameLine(it, Modifier.padding(start = 38.dp, end = 6.dp, bottom = 6.dp)) }
    }
    // Mode, Model and Effort change where the session sheet changes them, the same rule for all three; where they can't, they're dimmed and one line says why.
    val mode = canChangeMode(s)
    val model = canChangeModel(s)
    val effort = ClaudeEffort.changeable(s, mode)
    val effortShown = ClaudeEffort.shown(s)
    fun live(g: Mark): @Composable () -> Unit = { Emblem(g, size = 16.dp, color = look.live) }
    MenuRow(
        stringResource(Str.session_menu_mode), { onPage(MenuPage.Mode) }, Modifier.onGloballyPositioned { standsAt(MenuPage.Mode, it.boundsInWindow()) },
        lead = live(modeMark(s.permissionLevel)), value = modeWords(s.permissionLevel), caret = mode, enabled = mode, clickLabel = stringResource(Str.level_alter),
    )
    MenuRow(
        stringResource(Str.llm), { onPage(MenuPage.Model) },
        lead = live(Mark.Coin), value = LlmNames.short(s.llm), caret = model, enabled = model, clickLabel = stringResource(Str.llm_alter),
    )
    if (effortShown) MenuRow(
        stringResource(Str.effort), { onPage(MenuPage.Effort) }, Modifier.onGloballyPositioned { standsAt(MenuPage.Effort, it.boundsInWindow()) },
        lead = live(Mark.Usage), value = claudeEffortTitle(s.effort), caret = effort, enabled = effort, clickLabel = stringResource(Str.starter_alter),
    )
    if (!mode || !model || (effortShown && !effort)) MenuNote(stringResource(modeFixedWhy(s)))
    if (offer.mcp) MenuRow(stringResource(Str.as_mcp), { onPage(MenuPage.Mcp) }, lead = { ChatEmblem(ChatMark.Servers, size = 16.dp, color = mark) })
    // Its agents shown or hidden in the list (the owner, 2026-12-20): on the desktop, its row opened or shut.
    val folds = AgentFoldState.of(Kernel.platform.storage, ReadState.server(hub) ?: HomeFolds.ONE)
    MenuRow(
        stringResource(if (s.ref in folds.open) Str.session_agents_hide else Str.session_agents_show), { folds.flip(s.ref); onDismiss() },
        lead = { ChatEmblem(ChatMark.Pick, size = 16.dp, color = mark) },
    )
    if (offer.restart && s.agentOutdated == null) restart()
    if (offer.stop || offer.delete) MenuRule()
    if (offer.stop) {
        MenuRow(
            stringResource(Str.session_stop),
            {
                onDismiss()
                end(s)
            },
            lead = { ChatEmblem(ChatMark.Halt, size = 16.dp, color = Hue.alarm) }, danger = true,
        )
    }
    if (offer.delete) MenuRow(stringResource(Str.session_remove), { onPage(MenuPage.Delete) }, lead = { ChatEmblem(ChatMark.Delete, size = 16.dp, color = Hue.alarm) }, danger = true)
}
