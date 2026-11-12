package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.ui.components.choiceShape
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.ui.platform.rememberHaptics
import com.prudnikweb.hypernova.ui.platform.wordsNow

import com.prudnikweb.hypernova.data.Str
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.ClaudeEffort
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SlashCommand
import com.prudnikweb.hypernova.ui.LocalAppScope
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.components.LoadingLine
import com.prudnikweb.hypernova.ui.components.MultiLineInput
import com.prudnikweb.hypernova.ui.components.TextInput
import com.prudnikweb.hypernova.ui.components.Seam
import com.prudnikweb.hypernova.ui.components.glassChoice
import com.prudnikweb.hypernova.ui.home.MenuPage
import com.prudnikweb.hypernova.ui.home.SearchField
import com.prudnikweb.hypernova.ui.home.SessionMenu
import com.prudnikweb.hypernova.ui.home.claudeEffortTitle
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.Type
import kotlinx.coroutines.launch

/**
 * The session sheet's Commands tab (owner, 2026-10-30; docs/DECISIONS.md, "Commands in the session
 * sheet"): Claude Code's commands and the owner's skills for the project, as the "/" list has them
 * (the side question, /btw, has its own tab since 2026-11-12, BtwTab.kt): Recent and Pinned (kept on the
 * phone, CommandsTabModel.kt), then all of them, with a search. A tap sends a command that takes
 * nothing; one that takes something opens its field under it first. Long-press pins or unpins.
 * The ones that open a screen of their own in the terminal come last, and send then open the
 * live terminal. Some open a helper instead of a bare field (2026-10-31, [argHelper]): /effort its
 * five levels as chips, /model the model picker ([onModel], the sheet's own, over it), /rename the
 * rename sheet with the name filled, /compact the Compact sheet with an optional "Keep…" line.
 * The session's own screen is untouched: its "/" list and the usage strip's Compact stay as they were.
 */
@Composable
internal fun CommandsTab(hub: Hub, session: Session, onDismiss: () -> Unit, onModel: (() -> Unit)? = null) {
    SheetPartSeam(stringResource(Str.commands_seam))
    CommandsPart(hub, session, onDismiss, onModel)
}

@Composable
private fun SheetPartSeam(label: String) {
    Seam(label, Modifier.padding(top = 18.dp, bottom = 10.dp))
}

/** The project's commands and skills: Recent, Pinned, then all, with a search. */
@Composable
private fun CommandsPart(hub: Hub, s: Session, onDismiss: () -> Unit, onModel: (() -> Unit)?) {
    val toast = LocalToast.current
    val appScope = LocalAppScope.current
    val opener = LocalOpener.current
    val haptics = rememberHaptics()
    if (!commandReach(s)) {
        HText(stringResource(Str.commands_unreachable), style = Type.small, color = HN.inkDim, modifier = Modifier.padding(horizontal = 4.dp))
        return
    }
    val state = rememberCommands(hub, s.cwd, wanted = true)
    var picks by remember { mutableStateOf(CommandPicksStore.load()) }
    var query by remember(s.id) { mutableStateOf("") }
    // The command whose field is open, and what's typed in it.
    var picked by remember(s.id) { mutableStateOf<SlashCommand?>(null) }
    // The group it was opened in (Recent, Pinned or the list below): its field opens under that row only.
    var openIn by remember(s.id) { mutableStateOf("") }
    var args by remember(s.id) { mutableStateOf("") }
    var sending by remember(s.id) { mutableStateOf(false) }
    // The Compact sheet (open with /compact's entry from the list) and the rename sheet.
    var compacting by remember(s.id) { mutableStateOf<SlashCommand?>(null) }
    var renaming by remember(s.id) { mutableStateOf(false) }
    // /logout waiting on its confirm (LogoutConfirm.kt): the command and what was typed with it.
    var signingOut by remember(s.id) { mutableStateOf<Pair<SlashCommand, String>?>(null) }
    val res = wordsNow()
    val canTerminal = terminalReach(s)
    val reach = HelperReach.of(s, canChangeModel(s)).let { if (onModel == null) it.copy(model = false) else it }

    fun used(c: SlashCommand) {
        picks = picks.used(c.name).also { CommandPicksStore.save(it) }
    }
    fun send(c: SlashCommand, typed: String, line: String = commandLine(c, typed), confirmed: Boolean = false) {
        if (sending || !canSendCommand(c, typed)) return
        if (!s.codex && isSignInCommand("/${c.name}")) {
            used(c)
            onDismiss()
            opener.signIn()
            return
        }
        if (!s.codex && !confirmed && isSignOutCommand(line)) {
            signingOut = c to typed
            return
        }
        if (c.terminal && !canTerminal) {
            toast(res.getString(Str.commands_no_terminal))
            return
        }
        sending = true
        appScope.launch {
            try {
                hub.send(s.id, line)
                    .onSuccess { id ->
                        used(c)
                        picked = null
                        args = ""
                        compacting = null
                        toast(res.getString(Str.commands_sent, line))
                        // Its screen is in the terminal: open it there. A session that went on as another: that one.
                        if (c.terminal && canTerminal) { onDismiss(); opener.terminal(s.id) }
                        else if (id != s.id) { onDismiss(); opener.switchSession(id) }
                    }
                        .onFailure { toast(it.message.orEmpty()) }
            } finally {
                sending = false
            }
        }
    }
    // /effort through the effort route (as the Overview's Effort part), not typed.
    val nextTurn = stringResource(Str.effort_next_turn)
    val levelNames = ClaudeEffort.LEVELS.associateWith { claudeEffortTitle(it) }
    // Claude Code asked "Change effort level?" about this level: its words under the levels, with Switch and Keep.
    var effortAsked by remember { mutableStateOf<Pair<String, com.prudnikweb.hypernova.data.SwitchAsked>?>(null) }
    fun setEffort(c: SlashCommand, level: String, confirm: Boolean = false) {
        if (sending) return
        sending = true
        effortAsked = null
        appScope.launch {
            try {
                hub.setEffort(s.id, level, confirmSwitch = confirm)
                    .onSuccess { later ->
                        used(c)
                        picked = null
                        toast(if (later) nextTurn else res.getString(Str.commands_effort_set, levelNames[level] ?: level))
                    }
                    .onFailure { e ->
                        if (e is com.prudnikweb.hypernova.data.SwitchAsked && !confirm) effortAsked = level to e
                        else toast(e.message.orEmpty())
                    }
            } finally {
                sending = false
            }
        }
    }
    fun pin(c: SlashCommand) {
        haptics.longPress()
        val on = !picks.isPinned(c.name)
        picks = picks.pinToggled(c.name).also { CommandPicksStore.save(it) }
        toast(res.getString(if (on) Str.commands_pinned_toast else Str.commands_unpinned_toast, "/${c.name}"))
    }

    val list = state.list
    when {
        list == null && state.error != null -> HText(state.error, style = Type.small, color = HN.danger, modifier = Modifier.padding(horizontal = 4.dp))
        list == null -> LoadingLine(stringResource(Str.commands_loading), Modifier.padding(start = 4.dp))
        else -> {
            SearchField(query, { query = it }, stringResource(Str.commands_search))
            Spacer(Modifier.height(6.dp))
            HText(stringResource(Str.commands_hint), style = Type.small, color = HN.inkDim, modifier = Modifier.padding(horizontal = 4.dp))
            val parts = commandSections(list, picks, query)
            if (parts.isEmpty) {
                Spacer(Modifier.height(10.dp))
                HText(stringResource(Str.commands_none), style = Type.small, color = HN.inkDim, modifier = Modifier.padding(horizontal = 4.dp))
            }
            // Each group under its heading (none over a search's matches), keyed by group: a command
            // both recent and listed below is two rows.
            val groups = buildList {
                add(Triple("recent", stringResource(Str.commands_recent), parts.recent))
                add(Triple("pinned", stringResource(Str.commands_pinned), parts.pinned))
                if (query.isNotBlank()) add(Triple("found", null, parts.all))
                else {
                    add(Triple("yours", stringResource(Str.commands_yours), parts.all.filter { !it.builtin }))
                    add(Triple("builtin", stringResource(Str.commands_builtin), parts.all.filter { it.builtin && !it.terminal }))
                    add(Triple("terminal", stringResource(Str.commands_terminal), parts.all.filter { it.terminal }))
                }
            }
            for ((group, heading, cs) in groups) {
                if (cs.isEmpty()) continue
                if (heading != null) CommandsHeading(heading)
                for (c in cs) key(group, c.name) {
                    val open = picked == c && openIn == group
                    val helper = argHelper(c, reach)
                    CommandLine(
                        c, pinned = picks.isPinned(c.name), dim = c.terminal && !canTerminal,
                        onClick = {
                            when {
                                // The picker and the rename sheet finish on their own: used once opened.
                                helper == ArgHelper.Model -> { picked = null; used(c); onModel?.invoke() }
                                helper == ArgHelper.Rename -> { picked = null; used(c); renaming = true }
                                helper == ArgHelper.Compact -> { picked = null; compacting = c }
                                helper == ArgHelper.Field && sendsOnTap(c) -> send(c, "")
                                open -> picked = null
                                else -> { picked = c; openIn = group; args = "" }
                            }
                        },
                        onLongClick = { pin(c) },
                    )
                    if (open) {
                        if (helper == ArgHelper.Effort) {
                            EffortLine(s.effort, levelNames, enabled = !sending, onPick = { setEffort(c, it) }, onCancel = { picked = null; effortAsked = null })
                            effortAsked?.let { (level, e) ->
                                ChangeAskedPart(e.title to e.warning, going = null, refused = null, onSwitch = { setEffort(c, level, confirm = true) }, onKeep = { effortAsked = null; picked = null })
                                Spacer(Modifier.height(10.dp))
                            }
                        }
                        else ArgsLine(c, args, { args = it }, enabled = !sending && canSendCommand(c, args), onSend = { send(c, args) }, onCancel = { picked = null })
                    }
                }
            }
        }
    }
    compacting?.let { c -> CompactSheet(sending, onCompact = { focus -> send(c, focus, compactLine(focus)) }, onDismiss = { compacting = null }) }
    if (renaming) SessionMenu(hub, s, { renaming = false }, start = MenuPage.Rename)
    // /logout signs out every session on the computer: asked first, and nothing goes on Cancel.
    signingOut?.let { (c, typed) ->
        LogoutConfirm(
            hub.mac.name,
            onSignOut = { signingOut = null; send(c, typed, confirmed = true) },
            onCancel = { signingOut = null },
        )
    }
}

@Composable
private fun CommandsHeading(text: String) {
    HText(consoleCase(text), style = Type.label, color = HN.inkDim, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 14.dp, bottom = 4.dp))
}

/** A command as the "/" list draws it ("/name  hint", its description under it); a mark for a terminal one. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CommandLine(c: SlashCommand, pinned: Boolean, dim: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val pinLabel = stringResource(if (pinned) Str.commands_unpin else Str.commands_pin)
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .choiceShape(10.dp)
            .combinedClickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onLongClickLabel = pinLabel, onLongClick = onLongClick, onClick = onClick)
            .alpha(if (dim) 0.45f else 1f)
            .padding(horizontal = 4.dp, vertical = 7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HText(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = HN.accent)) { append("/") }
                    withStyle(SpanStyle(color = HN.ink)) { append(c.name) }
                    if (c.argumentHint.isNotBlank()) withStyle(SpanStyle(color = HN.inkDim)) { append("  " + c.argumentHint) }
                },
                style = Type.mono, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (c.terminal) {
                Spacer(Modifier.width(8.dp))
                HText(stringResource(Str.commands_terminal_mark), style = Type.monoSmall, color = HN.inkDim, maxLines = 1)
            }
        }
        if (c.description.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            HText(c.description, style = Type.small, color = HN.inkDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** What goes after a command that takes something: its hint as the field's, then Cancel and Send. */
@Composable
private fun ArgsLine(c: SlashCommand, value: String, onChange: (String) -> Unit, enabled: Boolean, onSend: () -> Unit, onCancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 10.dp)) {
        MultiLineInput(
            value, onChange,
            placeholder = c.argumentHint, code = true, minLines = 1, maxLines = 4,
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
            said = commandLine(c),
            onSend = onSend, canSend = enabled,
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            Button(stringResource(Str.cancel), onCancel, kind = ButtonKind.Quiet)
            Button(stringResource(Str.send), onSend, kind = ButtonKind.Main, glyph = Glyph.Send, enabled = enabled)
        }
    }
}

/**
 * /effort's helper, under its row: Claude Code's five levels as chips ([ClaudeEffort.LEVELS], named
 * as the effort picker names them), the one the session runs at lit; a tap is the choice.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EffortLine(current: String?, names: Map<String, String>, enabled: Boolean, onPick: (String) -> Unit, onCancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 10.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (level in ClaudeEffort.LEVELS) {
                val on = level == current
                Box(
                    Modifier
                        .heightIn(min = 48.dp)
                        .selectable(on, enabled = enabled, interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.RadioButton) { onPick(level) }
                        .alpha(if (enabled) 1f else 0.45f),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.choiceShape(null).glassChoice(on).padding(horizontal = 14.dp, vertical = 8.dp)) {
                        HText(names[level] ?: level, style = Type.small, color = if (on) HN.accent else HN.inkMuted, maxLines = 1)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(stringResource(Str.cancel), onCancel, kind = ButtonKind.Quiet)
        }
    }
}

/**
 * /compact's sheet (IDEAS SC8): what it does, an optional "Keep…" line for what the summary should
 * keep, and Compact, which sends `/compact` or `/compact <focus>` ([compactLine]). It closes once sent.
 */
@Composable
private fun CompactSheet(sending: Boolean, onCompact: (String) -> Unit, onDismiss: () -> Unit) {
    var focus by remember { mutableStateOf("") }
    val title = stringResource(Str.chat_compact)
    ChatSheet(title, onDismiss) {
        HText(title, style = Type.title, color = HN.ink)
        Spacer(Modifier.height(6.dp))
        HText(stringResource(Str.commands_compact_intro), style = Type.small, color = HN.inkDim)
        Spacer(Modifier.height(14.dp))
        TextInput(
            focus, { focus = it },
            placeholder = stringResource(Str.commands_compact_keep),
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            said = compactLine(""),
            onDone = { if (!sending) onCompact(focus) },
        )
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            Button(stringResource(Str.cancel), onDismiss, kind = ButtonKind.Quiet)
            Button(title, { onCompact(focus) }, kind = ButtonKind.Main, glyph = Glyph.Send, enabled = !sending)
        }
    }
}
