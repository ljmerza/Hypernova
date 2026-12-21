package com.prudnikweb.hypernova.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.AccountCalls
import com.prudnikweb.hypernova.data.AccountSwitchAsked
import com.prudnikweb.hypernova.data.AccountsBook
import com.prudnikweb.hypernova.data.AccountsView
import com.prudnikweb.hypernova.data.AgentAccounts
import com.prudnikweb.hypernova.data.AgentSettingsReply
import com.prudnikweb.hypernova.data.LiveSignIn
import com.prudnikweb.hypernova.data.SavedAccount
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.components.Banner
import com.prudnikweb.hypernova.ui.components.BannerKind
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.components.MenuAnchor
import com.prudnikweb.hypernova.ui.components.MenuBox
import com.prudnikweb.hypernova.ui.components.MenuRow
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.Panel
import com.prudnikweb.hypernova.ui.components.PopupDialog
import com.prudnikweb.hypernova.ui.components.PopupSheet
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.Section
import com.prudnikweb.hypernova.ui.components.SheetButton
import com.prudnikweb.hypernova.ui.components.TextInput
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.session.ChatDrawer
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose
import kotlinx.coroutines.launch

/** The name being asked for: a new account's ([Save]) or an existing one's new name ([Rename]), under the button it came from. */
private sealed interface Naming {
    val agent: String
    val under: MenuAnchor?

    class Save(override val agent: String, override val under: MenuAnchor?) : Naming
    class Rename(override val agent: String, val account: SavedAccount, override val under: MenuAnchor?) : Naming
}

/** An account's menu, open under its More button. */
private class MenuFor(val agent: String, val account: SavedAccount, val under: MenuAnchor?)

/** A switch waiting for the person's yes, with the server's own words for it. */
private class SwitchAsk(val agent: String, val account: SavedAccount, val words: String)

/**
 * Saved accounts, under a server's Claude Code section in Settings (owner, 2026-12-20; docs/PROTOCOL.md, "Saved accounts"): for Claude Code and then for
 * Codex where the server has it, the accounts the owner saved, which is main and which is live, and the live sign-in when it isn't saved yet. Save current as…,
 * Switch (the server asks first, naming how many sessions run), Rename, Make main and Remove. A server that has no accounts (an older one) draws nothing.
 * On the desktop the name and the row's menu open under their button; on the phone they are sheets.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AccountsSections(hub: Station, modifier: Modifier = Modifier, only: String? = null) {
    val scope = LocalLifeScope.current
    LaunchedEffect(hub) { AccountsBook.look(hub) }
    val entry = AccountsBook.of(hub)
    var naming by remember(hub) { mutableStateOf<Naming?>(null) }
    var menu by remember(hub) { mutableStateOf<MenuFor?>(null) }
    var asked by remember(hub) { mutableStateOf<SwitchAsk?>(null) }
    var removing by remember(hub) { mutableStateOf<Pair<String, SavedAccount>?>(null) }
    var failure by remember(hub) { mutableStateOf<String?>(null) }

    fun run(call: suspend (AccountCalls) -> Result<AccountsView>) {
        scope.launch {
            failure = null
            val e = AccountsBook.act(hub, call).exceptionOrNull()
            if (e != null) failure = e.message
        }
    }

    fun switch(agent: String, account: SavedAccount) {
        scope.launch {
            failure = null
            val e = AccountsBook.act(hub) { it.switchTo(agent, account.id, main = false, sure = false) }.exceptionOrNull()
            when (e) {
                null -> Unit
                is AccountSwitchAsked -> asked = SwitchAsk(agent, account, e.words)
                else -> failure = e.message
            }
        }
    }

    // A server that has none (an older one), or whose list couldn't be read, draws nothing: the section is as it was without them.
    val view = entry?.view
    if (entry == null || entry.tooOld || view == null) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (a in view.agents) {
            if (a.agent != AgentSettingsReply.CLAUDE && a.agent != AgentSettingsReply.CODEX) continue
            if (only != null && a.agent != only) continue
            AgentAccountsPart(
                a, busy = entry.busy,
                onSave = { under -> naming = Naming.Save(a.agent, under) },
                onSwitch = { switch(a.agent, it) },
                onMore = { account, under -> menu = MenuFor(a.agent, account, under) },
            )
        }
        failure?.let { Banner(BannerKind.Error, stringResource(Str.acc_action_failed), body = it, onDismiss = { failure = null }) }
    }

    menu?.let { m ->
        AccountMenu(
            m, onDismiss = { menu = null },
            onRename = { menu = null; naming = Naming.Rename(m.agent, m.account, m.under) },
            onMain = { menu = null; run { it.makeMain(m.agent, m.account.id) } },
            onRemove = { menu = null; removing = m.agent to m.account },
        )
    }
    naming?.let { n ->
        NameBox(
            n, onDismiss = { naming = null },
            onDone = { name ->
                naming = null
                when (n) {
                    is Naming.Save -> run { it.save(n.agent, name) }
                    is Naming.Rename -> run { it.rename(n.agent, n.account.id, name) }
                }
            },
        )
    }
    asked?.let { s ->
        PopupDialog(
            onDismiss = { asked = null },
            title = stringResource(Str.acc_switch_title),
            primary = SheetButton(stringResource(Str.acc_switch_yes), { asked = null; run { it.switchTo(s.agent, s.account.id, main = false, sure = true) } }, CapsuleKind.Risky),
            secondary = SheetButton(stringResource(Str.acc_cancel), { asked = null }),
            tint = Hue.caution,
        ) {
            BasicText(AnnotatedString(s.words), Modifier.fillMaxWidth(), style = kitLook().body.copy(color = kitLook().ink), softWrap = true)
        }
    }
    removing?.let { (agent, account) ->
        PopupDialog(
            onDismiss = { removing = null },
            title = stringResource(Str.acc_remove_title, account.name),
            primary = SheetButton(stringResource(Str.acc_remove_yes), { removing = null; run { it.remove(agent, account.id) } }, CapsuleKind.Risky),
            secondary = SheetButton(stringResource(Str.acc_cancel), { removing = null }),
        ) {
            BasicText(AnnotatedString(stringResource(Str.acc_remove_body)), Modifier.fillMaxWidth(), style = kitLook().body.copy(color = kitLook().ink), softWrap = true)
        }
    }
}

/**
 * One agent's accounts alone ([agent]: `claude` or `codex`), for a page that has a section of its own for that agent. Settings draws both under Claude
 * Code's section ([AccountsSections]) because the agents' own pages (the phone's `AgentSettings.kt`, the desktop's `AgentFormPane.kt`) are sealed files.
 */
@Composable
fun AccountsSection(hub: Station, agent: String, modifier: Modifier = Modifier) = AccountsSections(hub, modifier, only = agent)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentAccountsPart(
    a: AgentAccounts,
    busy: Boolean,
    onSave: (MenuAnchor?) -> Unit,
    onSwitch: (SavedAccount) -> Unit,
    onMore: (SavedAccount, MenuAnchor?) -> Unit,
) {
    val heading = stringResource(if (a.agent == AgentSettingsReply.CODEX) Str.acc_title_codex else Str.acc_title_claude)
    Section(heading) {
        if (!a.isAvailable) Banner(BannerKind.Info, stringResource(Str.acc_unavailable), body = a.why)
        LiveLine(a)
        // With none saved, a live sign-in that isn't saved says all there is to say (and offers Save current as…).
        if (a.accounts.isEmpty() && !a.live.isUnsaved) Prose(stringResource(Str.acc_none), style = Lettering.fine, color = Hue.textMuted)
        for (account in a.accounts) {
            val tags = listOfNotNull(
                if (account.isMain) stringResource(Str.acc_tag_main) else null,
                if (account.isLive) stringResource(Str.acc_tag_live) else null,
            ).joinToString(" · ")
            val spoken = stringResource(Str.acc_row_spoken, account.name, tags.ifEmpty { account.email ?: "" })
            Panel(Modifier.semantics { contentDescription = spoken }) {
                FlowRow(
                    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).widthIn(min = 180.dp)) {
                        Prose(account.name, style = Lettering.main)
                        if (tags.isNotEmpty()) Prose(tags, style = Lettering.fine, color = Hue.highlight)
                        account.email?.let { Prose(it, style = Lettering.fine, color = Hue.textMuted) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (a.isAvailable && !account.isLive) Button(stringResource(Str.acc_switch), onClick = { onSwitch(account) }, enabled = !busy, kind = ButtonKind.Main)
                        var spot by remember { mutableStateOf<MenuAnchor?>(null) }
                        val more = stringResource(Str.acc_actions_spoken, account.name)
                        Button(
                            stringResource(Str.acc_more), onClick = { onMore(account, spot) }, enabled = !busy,
                            modifier = Modifier.onGloballyPositioned { spot = MenuAnchor.Under(it.boundsInWindow(), end = true) }.semantics { contentDescription = more },
                        )
                    }
                }
            }
        }
        if (a.isAvailable && a.live.isUnsaved) {
            var spot by remember { mutableStateOf<MenuAnchor?>(null) }
            Button(
                stringResource(Str.acc_save), onClick = { onSave(spot) }, enabled = !busy, glyph = Mark.Add,
                modifier = Modifier.onGloballyPositioned { spot = MenuAnchor.Under(it.boundsInWindow()) },
            )
        }
        if (busy) BusyLine(stringResource(Str.acc_checking))
    }
}

/** What is live, in a sentence: not signed in, signed in but not saved yet (with its email), or not told apart. A saved one is marked on its row. */
@Composable
private fun LiveLine(a: AgentAccounts) {
    if (!a.isAvailable) return
    val words = when (a.live.state) {
        LiveSignIn.UNSAVED -> a.live.email?.let { stringResource(Str.acc_live_unsaved, it) } ?: stringResource(Str.acc_live_unsaved_plain)
        LiveSignIn.NONE -> stringResource(Str.acc_live_none)
        LiveSignIn.UNKNOWN -> stringResource(Str.acc_live_unknown)
        LiveSignIn.UNREADABLE -> stringResource(Str.acc_live_unreadable)
        else -> return
    }
    Prose(words, style = Lettering.fine, color = Hue.textMuted)
}

/** An account's menu: Rename, Make main, Remove. A box under its button where menus are boxes (the desktop); a sheet on the phone. */
@Composable
private fun AccountMenu(m: MenuFor, onDismiss: () -> Unit, onRename: () -> Unit, onMain: () -> Unit, onRemove: () -> Unit) {
    val rename = stringResource(Str.acc_rename)
    val main = stringResource(Str.acc_make_main)
    val remove = stringResource(Str.acc_remove)
    val under = m.under
    if (under != null && SharedUi.platform.input.menusAtPointer) {
        MenuBox(under, onDismiss, pane = m.account.name) {
            MenuRow(rename, onRename)
            MenuRow(main, onMain, enabled = !m.account.isMain)
            MenuRow(remove, onRemove, danger = true, enabled = !m.account.isLive)
        }
        return
    }
    PopupSheet(m.account.name, onDismiss) {
        ListRow(rename, onClick = onRename, chevron = false)
        ListRow(main, onClick = onMain, chevron = false, enabled = !m.account.isMain)
        ListRow(remove, onClick = onRemove, chevron = false, enabled = !m.account.isLive, tone = Hue.alarm)
    }
}

/** The name of an account, asked under its button on the desktop and in a sheet on the phone: Enter keeps it, Escape or a click outside leaves it. */
@Composable
private fun NameBox(n: Naming, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember(n) { mutableStateOf((n as? Naming.Rename)?.account?.name.orEmpty()) }
    val title = stringResource(if (n is Naming.Rename) Str.acc_rename_title else Str.acc_name_title)
    val ok = text.isNotBlank()
    ChatDrawer(title = title, onDismiss = onDismiss, under = n.under) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Prose(title, style = Lettering.banner)
            TextInput(text, { text = it }, Modifier.fillMaxWidth(), placeholder = stringResource(Str.acc_name_hint), onDone = { if (ok) onDone(text.trim()) })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(stringResource(Str.acc_cancel), onClick = onDismiss)
                Button(stringResource(if (n is Naming.Rename) Str.acc_rename_ok else Str.acc_name_ok), onClick = { onDone(text.trim()) }, enabled = ok, kind = ButtonKind.Main)
            }
        }
    }
}
