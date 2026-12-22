package io.github.ljmerza.nebrio.ui.home

import io.github.ljmerza.nebrio.data.ReadState
import io.github.ljmerza.nebrio.data.HomeFolds
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.AgentFoldState
import androidx.compose.ui.platform.LocalDensity
import io.github.ljmerza.nebrio.ui.components.MenuAnchor
import io.github.ljmerza.nebrio.ui.components.MenuBox
import io.github.ljmerza.nebrio.ui.components.MenuWidth
import io.github.ljmerza.nebrio.ui.platform.SharedUi
import io.github.ljmerza.nebrio.ui.components.PopupDialog
import io.github.ljmerza.nebrio.ui.components.PopupSheet
import io.github.ljmerza.nebrio.ui.components.TextInput
import io.github.ljmerza.nebrio.ui.components.Button
import io.github.ljmerza.nebrio.ui.components.ButtonKind
import io.github.ljmerza.nebrio.ui.components.consoleCase
import io.github.ljmerza.nebrio.ui.platform.wordsNow

import io.github.ljmerza.nebrio.data.Str
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.ljmerza.nebrio.ui.platform.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.SESSION_NAME_MAX
import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.data.ChatState
import io.github.ljmerza.nebrio.ui.LocalLifeScope
import io.github.ljmerza.nebrio.ui.LocalFlash
import io.github.ljmerza.nebrio.ui.components.AffirmDialog
import io.github.ljmerza.nebrio.ui.components.SheetButton
import io.github.ljmerza.nebrio.ui.components.CapsuleKind
import io.github.ljmerza.nebrio.data.ClaudeEffort
import io.github.ljmerza.nebrio.data.LlmNames
import io.github.ljmerza.nebrio.ui.components.Mark
import io.github.ljmerza.nebrio.ui.components.Emblem
import io.github.ljmerza.nebrio.ui.components.ListRow
import io.github.ljmerza.nebrio.ui.components.Section
import io.github.ljmerza.nebrio.ui.components.kitLook
import io.github.ljmerza.nebrio.ui.components.modeMark
import io.github.ljmerza.nebrio.ui.session.ChatMark
import io.github.ljmerza.nebrio.ui.session.EffortPicker
import io.github.ljmerza.nebrio.ui.session.ModeChangePart
import io.github.ljmerza.nebrio.ui.session.ModelPickerHost
import io.github.ljmerza.nebrio.ui.session.WaitingNameLine
import io.github.ljmerza.nebrio.ui.session.DrawerAction
import io.github.ljmerza.nebrio.ui.session.canChangeMode
import io.github.ljmerza.nebrio.ui.session.canChangeModel
import io.github.ljmerza.nebrio.ui.session.modeFixedWhy
import io.github.ljmerza.nebrio.ui.session.modeWords
import io.github.ljmerza.nebrio.ui.session.modelSwitchWaits
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Prose
import io.github.ljmerza.nebrio.ui.theme.Lettering
import kotlinx.coroutines.launch

// What the menu offers is plain Kotlin, in `:shared` so the desktop offers the same (data/SessionMenu.kt).
typealias DeleteKind = io.github.ljmerza.nebrio.data.DeleteKind
typealias RestartKind = io.github.ljmerza.nebrio.data.RestartKind
typealias MenuOffer = io.github.ljmerza.nebrio.data.MenuOffer

/**
 * A Home card's long-press menu: Rename (Claude Code's /rename, so claude agents shows it too),
 * Stop a `claude agents` job or a Codex session, and Remove from list ([DeleteKind]), which asks first,
 * saying what it will close and that the conversation stays in History. The Mac's own words come back when it can't (Claude Code keeps a worktree with
 * unpushed work). [start]: the page it opens on (the chat's session sheet lists the actions itself,
 * then opens Rename or Delete here). [offer]: what it has. A screen opens it through [SessionMenuState].
 */
@Composable
internal fun SessionMenu(
    hub: Station, s: Chat, onDismiss: () -> Unit, start: MenuPage = MenuPage.Actions, offer: MenuOffer = MenuOffer.of(s), place: MenuPlace? = null,
) {
    val res = wordsNow()
    val toast = LocalFlash.current
    val appScope = LocalLifeScope.current
    var page by rememberSaveable(s.ref) { mutableStateOf(start) }
    // Where menus are boxes and this one was opened at a place: its list, the second lists from it and Rename's field are a box (SessionMenuBox.kt).
    val boxed = place != null && SharedUi.platform.input.menusAtPointer
    if (boxed && place != null && page.inBox() && (page != MenuPage.Rename || offer.rename)) {
        if (page == MenuPage.Rename) RenameSheet(hub, s, onDismiss, place) else SessionMenuBox(hub, s, place, page, offer, { page = it }, onDismiss)
        return
    }
    when (page) {
        MenuPage.Actions -> PopupSheet(s.name, onDismiss) {
            Prose(consoleCase(s.workspace), style = Lettering.caption, color = Hue.textDim)
            Spacer(Modifier.height(6.dp))
            Prose(s.name, style = Lettering.fine, color = Hue.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(12.dp))
            MenuActions(hub, s, { page = it }, onDismiss, mcp = true, change = true, offer = offer)
        }
        // Gone with the offer: where an ended session isn't renamed, one that ends under the form takes it away.
        MenuPage.Rename -> if (offer.rename) RenameSheet(hub, s, onDismiss) else LaunchedEffect(Unit) { onDismiss() }
        // The session sheet's own pickers (owner, 2026-11-13), on the card's own server's hub.
        MenuPage.Mode -> PopupSheet(stringResource(Str.level), onDismiss) {
            // Its name over the picker, and the session's under it, as the menu has them.
            Section(stringResource(Str.level), note = s.name) {
                ModeChangePart(hub, s, canChangeMode(s), onChanged = onDismiss)
            }
        }
        MenuPage.Model -> ModelPage(hub, s, onDismiss)
        MenuPage.Effort -> {
            var shown by remember(s.ref, s.effort) { mutableStateOf(s.effort) }
            EffortPicker(hub, s, shown, onShown = { shown = it }, onClose = onDismiss)
        }
        MenuPage.Delete -> when (val kind = DeleteKind.of(s)) {
            // There's nothing to ask: it says why, and what would let it go.
            DeleteKind.OpenElsewhere -> PopupDialog(
                onDismiss = onDismiss,
                title = stringResource(Str.session_delete_cant_q, s.name),
                line = stringResource(Str.session_delete_cant_body),
                primary = SheetButton(stringResource(Str.documents_ok), onDismiss, CapsuleKind.Main),
            )
            else -> AffirmDialog(
                visible = true,
                title = stringResource(Str.session_delete_q, s.name),
                body = stringResource(deleteBody(kind)),
                confirm = stringResource(Str.session_remove_short),
                danger = true,
                onConfirm = {
                    onDismiss()
                    appScope.launch { hub.deleteSession(s.ref).onFailure { toast(it.message ?: res.getString(Str.err_delete_session)) } }
                },
                onDismiss = onDismiss,
            )
        }
        MenuPage.Restart -> RestartConfirm(hub, s, onDismiss)
        MenuPage.Mcp -> SessionMcpSheet(hub, s, onDismiss)
    }
}

internal enum class MenuPage { Actions, Rename, Delete, Restart, Mcp, Mode, Model, Effort }

/**
 * The model picker from Home's menu: the session sheet's own ([ModelPickerHost]), with its "This costs money" card and
 * Claude Code's "Switch model?". Its host stays while anything of the switch is left to ask or say, as the chat keeps
 * it, then the menu goes ([onDismiss]).
 */
@Composable
private fun ModelPage(hub: Station, s: Chat, onDismiss: () -> Unit) {
    var open by remember(s.ref) { mutableStateOf(true) }
    ModelPickerHost(hub, s, open, onDismiss = { open = false })
    val over = (!open || !canChangeModel(s)) && !modelSwitchWaits(s.ref)
    LaunchedEffect(over) { if (over) onDismiss() }
}

/** What Delete's confirm says it will do. */
private fun deleteBody(kind: DeleteKind): Str = when (kind) {
    DeleteKind.Codex -> Str.session_delete_body_codex
    DeleteKind.RunningJob -> Str.session_delete_body_running
    DeleteKind.Terminal -> Str.session_delete_body_terminal
    DeleteKind.Forget -> Str.session_delete_body_plain
    DeleteKind.LeaveOpen -> Str.session_delete_body_leave_open
    DeleteKind.Job, DeleteKind.None, DeleteKind.OpenElsewhere -> Str.session_delete_body
}

/**
 * Restart session ([RestartKind]): `claude respawn` for a job, a new shared terminal otherwise. It
 * asks first where something would stop ([RestartKind.asksFirst]), else goes at once with a toast; what
 * it can't restart says why. The Mac's words come back when it can't.
 */
@Composable
private fun RestartConfirm(hub: Station, s: Chat, onDismiss: () -> Unit) {
    val res = wordsNow()
    val toast = LocalFlash.current
    val appScope = LocalLifeScope.current
    val kind = RestartKind.of(s)
    val go = {
        onDismiss()
        appScope.launch {
            (if (kind == RestartKind.Job) hub.respawnSession(s.ref) else hub.restartSession(s.ref))
                .onSuccess { toast(res.getString(Str.session_restarting, s.name)) }
                .onFailure { toast(it.message ?: res.getString(Str.err_restart_session)) }
        }
        Unit
    }
    when {
        kind == RestartKind.OpenElsewhere -> PopupDialog(
            onDismiss = onDismiss,
            title = stringResource(Str.session_restart_cant_q, s.name),
            line = stringResource(Str.session_restart_cant_body),
            primary = SheetButton(stringResource(Str.documents_ok), onDismiss, CapsuleKind.Main),
        )
        RestartKind.asksFirst(s) -> AffirmDialog(
            visible = true,
            title = stringResource(Str.session_restart_q, s.name),
            body = stringResource(if (s.condition != ChatState.Resting || s.goesOn) Str.session_restart_body_work else Str.session_restart_body_watched),
            confirm = stringResource(Str.session_restart),
            onConfirm = go,
            onDismiss = onDismiss,
        )
        else -> LaunchedEffect(s.ref) { go() }
    }
}

/**
 * The menu's actions as [MenuOffer] has them, in a sheet: Rename and Delete go to their page
 * ([onPage]), Stop goes at once and closes the sheet ([onDismiss]). [mcp]: MCP servers too, which the
 * Home card's menu has and the chat's session sheet doesn't. [change]: Mode, Model and Effort after Rename ([ChangeRows]),
 * which the Home card's menu has and the session sheet has on its own tabs.
 */
@Composable
internal fun MenuActions(
    hub: Station, s: Chat, onPage: (MenuPage) -> Unit, onDismiss: () -> Unit, mcp: Boolean = false, change: Boolean = false, offer: MenuOffer = MenuOffer.of(s),
) {
    val end = rememberEndSession(hub)
    val restart: @Composable () -> Unit = {
        DrawerAction(ChatMark.Restart, stringResource(Str.session_restart_full), { onPage(MenuPage.Restart) })
        // Under its words: the row's own padding and icon, then its gap.
        Prose(stringResource(Str.session_restart_line), style = Lettering.fine, color = Hue.textDim, modifier = Modifier.padding(start = 38.dp, end = 6.dp, bottom = 6.dp))
    }
    // First on a job that runs an old Claude Code, as the sheet's notice above says so.
    if (offer.restart && s.agentOutdated != null) restart()
    if (offer.rename) DrawerAction(ChatMark.Amend, stringResource(Str.session_rename), { onPage(MenuPage.Rename) })
    // A rename waiting for the session's prompt: the new name under Rename, as Restart's line sits under it.
    if (offer.rename) s.pendingName?.let { WaitingNameLine(it, Modifier.padding(start = 38.dp, end = 6.dp, bottom = 6.dp)) }
    if (change) ChangeRows(s, onPage)
    if (mcp && offer.mcp) DrawerAction(ChatMark.Servers, stringResource(Str.as_mcp), { onPage(MenuPage.Mcp) })
    // Its agents shown or hidden in the list, the other way from the setting for this session alone (the owner, 2026-12-20).
    if (mcp) {
        val folds = AgentFoldState.of(Kernel.platform.storage, ReadState.server(hub) ?: HomeFolds.ONE)
        val shown = s.ref in folds.open
        DrawerAction(ChatMark.Pick, stringResource(if (shown) Str.session_agents_hide else Str.session_agents_show), {
            folds.flip(s.ref)
            onDismiss()
        })
    }
    if (offer.stop) {
        DrawerAction(ChatMark.Halt, stringResource(Str.session_stop), {
            onDismiss()
            end(s)
        })
    }
    if (offer.restart && s.agentOutdated == null) restart()
    if (offer.delete) DrawerAction(ChatMark.Delete, stringResource(Str.session_remove), { onPage(MenuPage.Delete) }, color = Hue.alarm)
}

/** End session, which goes at once. The server's words come back when it can't. */
@Composable
internal fun rememberEndSession(hub: Station): (Chat) -> Unit {
    val res = wordsNow()
    val toast = LocalFlash.current
    val appScope = LocalLifeScope.current
    return { s -> appScope.launch { hub.stopSession(s.ref).onFailure { toast(it.message ?: res.getString(Str.err_stop_session)) } } }
}

/**
 * Mode, Model and Effort in Home's long-press menu (owner, 2026-11-13: "allow me to change the mode model and effort level
 * here as well"), each the kit's [ListRow] with the session's value at its end, opening the session sheet's own picker
 * ([onPage]). They change where the sheet changes them ([canChangeMode], [canChangeModel], [ClaudeEffort.changeable]), the
 * same rule for all three; where they can't, they're dimmed and one line under them says why, in the sheet's words.
 * Effort is where the sheet has it: a Claude Code session on the subscription (Codex's goes with its model).
 */
@Composable
private fun ChangeRows(s: Chat, onPage: (MenuPage) -> Unit) {
    val look = kitLook()
    val mode = canChangeMode(s)
    val model = canChangeModel(s)
    val effort = ClaudeEffort.changeable(s, mode)
    val icon: (Mark) -> @Composable (androidx.compose.ui.graphics.Color) -> Unit = { g -> { _ -> Emblem(g, size = 16.dp, color = look.live) } }
    val row = Modifier.padding(bottom = 8.dp)
    ListRow(
        stringResource(Str.session_menu_mode), row, value = modeWords(s.permissionLevel), lead = icon(modeMark(s.permissionLevel)), enabled = mode,
        chevron = mode, onClick = { onPage(MenuPage.Mode) }, onClickLabel = stringResource(Str.level_alter),
    )
    ListRow(
        stringResource(Str.llm), row, value = LlmNames.short(s.llm), lead = icon(Mark.Coin), enabled = model,
        chevron = model, onClick = { onPage(MenuPage.Model) }, onClickLabel = stringResource(Str.llm_alter),
    )
    val effortShown = ClaudeEffort.shown(s)
    if (effortShown) ListRow(
        stringResource(Str.effort), row, value = claudeEffortTitle(s.effort), lead = icon(Mark.Usage), enabled = effort,
        chevron = effort, onClick = { onPage(MenuPage.Effort) }, onClickLabel = stringResource(Str.starter_alter),
    )
    // Why, once for the rows it dims: the same rule holds them all.
    if (!mode || !model || (effortShown && !effort)) {
        Prose(stringResource(modeFixedWhy(s)), style = Lettering.fine, color = Hue.textDim, modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp))
    }
}

/**
 * The new name, prefilled with the old one. It stays open while the Mac renames it, and says why when it can't. While
 * Claude Code waits on an approval, a question or a menu the server takes it at once and types it after the answer: it
 * closes as for any rename, and the name shows as waiting ([WaitingNameLine]).
 */
@Composable
private fun RenameSheet(hub: Station, s: Chat, onDismiss: () -> Unit, place: MenuPlace? = null) {
    val res = wordsNow()
    val appScope = LocalLifeScope.current
    // A rename still waiting is what it would be called: that's the name to change.
    val current = s.pendingName ?: s.name
    var value by rememberSaveable(s.ref) { mutableStateOf(current) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val canSave = value.isNotBlank() && value.trim() != current && !saving
    val save = {
        saving = true
        error = null
        appScope.launch {
            hub.renameSession(s.ref, value)
                .onSuccess { onDismiss() }
                .onFailure {
                    error = it.message ?: res.getString(Str.err_rename)
                    saving = false
                }
        }
        Unit
    }
    val form: @Composable ColumnScope.() -> Unit = {
        TextInput(
            value, { value = it.take(NAME_CAP); error = null },
            said = stringResource(Str.session_name),
            error = error,
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            onDone = { if (canSave) save() },
        )
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            Button(stringResource(Str.abort), onDismiss, kind = ButtonKind.Quiet)
            Button(stringResource(Str.store), save, kind = ButtonKind.Main, enabled = canSave)
        }
    }
    if (place == null) {
        PopupSheet(stringResource(Str.session_rename), onDismiss, content = form)
    } else {
        // As a field in a box, where the name stands: as wide as it is, within reason.
        val room = place.from?.let { with(LocalDensity.current) { it.width.toDp() } } ?: MenuWidth
        MenuBox(place.from?.let { MenuAnchor.On(it) } ?: place.anchor, onDismiss, pane = s.name, width = room.coerceIn(300.dp, 440.dp)) {
            Column(Modifier.padding(12.dp), content = form)
        }
    }
}

private const val NAME_CAP = SESSION_NAME_MAX
