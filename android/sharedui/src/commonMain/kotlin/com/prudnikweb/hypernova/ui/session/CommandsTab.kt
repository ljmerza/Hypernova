package com.prudnikweb.hypernova.ui.session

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.data.ClaudeEffort
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.platform.Haptics
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.home.MenuPage
import com.prudnikweb.hypernova.ui.components.MultiLineInput
import com.prudnikweb.hypernova.ui.Launcher
import com.prudnikweb.hypernova.ui.home.FindBox
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.ui.home.SessionMenu
import com.prudnikweb.hypernova.data.Shortcut
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.data.SwitchAsked
import com.prudnikweb.hypernova.ui.components.TextInput
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.components.choiceShape
import com.prudnikweb.hypernova.ui.home.claudeEffortTitle
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.ui.components.frostChoice
import com.prudnikweb.hypernova.ui.platform.rememberHaptics
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow

// The session sheet's Commands tab: the project's "/" commands in groups, a search, and a way to send each.

// ─── State ──────────────────────────────────────────────────────────────────

/** The tab's groups, in the order they're drawn; [heading] null for a search's matches. */
private enum class CtGroup(val heading: Str?) {
    Recent(Str.commands_recent),
    Pinned(Str.commands_pinned),
    Yours(Str.shortcuts_yours),
    Builtin(Str.shortcuts_builtin),
    Terminal(Str.commands_terminal),
    Matches(null),
}

/** Which row has its field (or helper) open: rows are their own per group, so the group is part of it. */
private data class CtOpenRow(val group: CtGroup, val name: String)

/** Claude Code's question before an effort change: the [level] asked for, its [title] and [warning]. */
private class CtEffortQuestion(val level: String, val title: String?, val warning: List<String>)

/** What one session's tab keeps while the app runs: what's searched, the open row, what's typed in it. */
private class CtSessionMemo {
    var query by mutableStateOf("")
    var open by mutableStateOf<CtOpenRow?>(null)
    var typed by mutableStateOf("")
    var question by mutableStateOf<CtEffortQuestion?>(null)

    fun closeRow() {
        open = null
        typed = ""
        question = null
    }
}

/** The tab's memory for each session id while it's shown: it goes when the tab (the sheet) leaves the screen. */
private class CtSessionMemos {
    private val byId = mutableMapOf<String, CtSessionMemo>()
    fun of(sessionId: String): CtSessionMemo = byId.getOrPut(sessionId) { CtSessionMemo() }
}

/** A sign-out waiting for the owner's word. */
private class CtPendingSignOut(val command: Shortcut, val typed: String)

/** What the tab's actions reach for, as it was when they were drawn. */
private class CtSurroundings(
    val hub: Station,
    val session: Chat,
    val memo: CtSessionMemo,
    val onDismiss: () -> Unit,
    val onModel: (() -> Unit)?,
    val scope: CoroutineScope,
    val toast: (String) -> Unit,
    val opener: Launcher,
    val tick: Haptics,
    val words: Strings,
    val effortTitles: Map<String, String>,
)

/** The tab's own state across sessions (the picks, the one send under way, the sheets over it) and what it does. */
private class CtTabActions(initialPicks: CommandPicks) {
    var picks by mutableStateOf(initialPicks)
    var sending by mutableStateOf(false)
    var compactFor by mutableStateOf<Shortcut?>(null)
    var compactKeep by mutableStateOf("")
    var renaming by mutableStateOf(false)
    var signOut by mutableStateOf<CtPendingSignOut?>(null)

    fun markUsed(name: String) {
        picks = picks.used(name)
        CommandPicksStore.save(picks)
    }

    fun togglePin(env: CtSurroundings, command: Shortcut) {
        picks = picks.pinToggled(command.name)
        CommandPicksStore.save(picks)
        env.tick.longPress()
        val said = if (picks.isPinned(command.name)) Str.commands_pinned_toast else Str.commands_unpinned_toast
        env.toast(env.words.getString(said, "/" + command.name))
    }

    fun tap(env: CtSurroundings, command: Shortcut, group: CtGroup, helper: ArgHelper) {
        val memo = env.memo
        val here = CtOpenRow(group, command.name)
        when {
            helper == ArgHelper.Model -> {
                memo.closeRow()
                markUsed(command.name)
                env.onModel?.invoke()
            }
            helper == ArgHelper.Rename -> {
                memo.closeRow()
                markUsed(command.name)
                renaming = true
            }
            helper == ArgHelper.Compact -> {
                memo.closeRow()
                compactFor = command
            }
            helper == ArgHelper.Field && sendsOnTap(command) -> send(env, command, "")
            memo.open == here -> memo.closeRow()
            else -> {
                memo.closeRow()
                memo.open = here
            }
        }
    }

    /**
     * Sends [command] with [typed] (or the Compact sheet's [line]), by the rules: one at a time, sign-in and sign-out
     * by the app, terminal screens only where the terminal can open.
     */
    fun send(
        env: CtSurroundings,
        command: Shortcut,
        typed: String,
        confirmed: Boolean = false,
        line: String = shortcutLine(command, typed),
        compact: Boolean = false,
    ) {
        if (sending) return
        if (!compact && !canSendCommand(command, typed)) return
        val session = env.session
        if (!session.codex && isSignInCommand("/" + command.name)) {
            markUsed(command.name)
            env.onDismiss()
            env.opener.signIn()
            return
        }
        if (!session.codex && !confirmed && isSignOutCommand(line)) {
            signOut = CtPendingSignOut(command, typed)
            return
        }
        if (command.terminal && !terminalReach(session)) {
            env.toast(env.words.getString(Str.commands_no_terminal))
            return
        }
        sending = true
        env.scope.launch {
            val answer = try {
                env.hub.deliver(session.ref, line)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                sending = false
            }
            answer.fold(
                onSuccess = { landed ->
                    markUsed(command.name)
                    env.memo.closeRow()
                    compactFor = null
                    compactKeep = ""
                    env.toast(env.words.getString(Str.commands_sent, line))
                    if (command.terminal) {
                        env.onDismiss()
                        env.opener.tty(session.ref)
                    } else if (landed.isNotEmpty() && landed != session.ref) {
                        env.onDismiss()
                        env.opener.moveChat(landed)
                    }
                },
                onFailure = { env.toast(it.message ?: "") },
            )
        }
    }

    fun setEffort(env: CtSurroundings, command: Shortcut, level: String, confirmed: Boolean) {
        if (sending) return
        val session = env.session
        val memo = env.memo
        memo.question = null
        sending = true
        env.scope.launch {
            val answer = try {
                env.hub.setEffort(session.ref, level, confirmed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                sending = false
            }
            answer.fold(
                onSuccess = { nextTurn ->
                    markUsed(command.name)
                    memo.closeRow()
                    env.toast(
                        if (nextTurn) env.words.getString(Str.effort_next_turn)
                        else env.words.getString(Str.commands_effort_set, env.effortTitles[level] ?: level),
                    )
                },
                onFailure = { e ->
                    if (e is SwitchAsked && !confirmed) memo.question = CtEffortQuestion(level, e.title, e.warning)
                    else env.toast(e.message ?: "")
                },
            )
        }
    }
}

// ─── The tab ────────────────────────────────────────────────────────────────

@Composable internal fun CommandsTab(hub: Station, session: Chat, onDismiss: () -> Unit, onModel: (() -> Unit)? = null) {
    val actions = remember { CtTabActions(CommandPicksStore.load()) }
    val memos = remember { CtSessionMemos() }
    val memo = remember(memos, session.ref) { memos.of(session.ref) }
    val env = CtSurroundings(
        hub = hub,
        session = session,
        memo = memo,
        onDismiss = onDismiss,
        onModel = onModel,
        scope = LocalLifeScope.current,
        toast = LocalFlash.current,
        opener = LocalLauncher.current,
        tick = rememberHaptics(),
        words = wordsNow(),
        effortTitles = ClaudeEffort.LEVELS.associateWith { claudeEffortTitle(it) },
    )
    // A plain column sized to its parts, drawn into the sheet's own scrolling column (which sets the side margins).
    Column(Modifier.fillMaxWidth()) {
        Ribbon(stringResource(Str.commands_seam), Modifier.padding(top = 16.dp, bottom = 12.dp))
        if (!commandReach(session)) {
            Prose(stringResource(Str.commands_unreachable), style = Lettering.fine, color = Hue.textDim)
        } else {
            val state = rememberShortcuts(hub, session.workFolder, wanted = true)
            val list = state.entries
            val error = state.issue
            when {
                list != null -> CtCommandList(env, actions, list)
                error != null -> Prose(error, style = Lettering.fine, color = Hue.alarm)
                else -> BusyLine(stringResource(Str.shortcuts_pulling))
            }
        }
        Spacer(Modifier.height(24.dp))
    }
    // The overlays are their own sheets and pop-ups, outside the tab's column.
    CtOverSheets(env, actions)
}

/** What opens over the tab: the Compact sheet, the session's menu on Rename, the sign-out question. */
@Composable
private fun CtOverSheets(env: CtSurroundings, actions: CtTabActions) {
    val compact = actions.compactFor
    if (compact != null) CtCompactSheet(env, actions, compact)
    if (actions.renaming) {
        SessionMenu(env.hub, env.session, onDismiss = { actions.renaming = false }, start = MenuPage.Rename)
    }
    val pending = actions.signOut
    if (pending != null) {
        LogoutConfirm(
            env.hub.computer.name,
            onSignOut = {
                actions.signOut = null
                actions.send(env, pending.command, pending.typed, confirmed = true)
            },
            onCancel = { actions.signOut = null },
        )
    }
}

@Composable
private fun CtCommandList(env: CtSurroundings, actions: CtTabActions, list: List<Shortcut>) {
    val memo = env.memo
    FindBox(
        value = memo.query,
        onChange = { memo.query = it },
        placeholder = stringResource(Str.commands_search),
        modifier = Modifier.fillMaxWidth(),
    )
    Prose(
        stringResource(Str.commands_hint),
        Modifier.padding(top = 6.dp, bottom = 8.dp),
        style = Lettering.fine,
        color = Hue.textDim,
    )
    val sections = commandSections(list, actions.picks, memo.query)
    if (sections.isEmpty) {
        Prose(stringResource(Str.shortcuts_none), Modifier.padding(vertical = 12.dp), style = Lettering.fine, color = Hue.textDim)
        return
    }
    val groups: List<Pair<CtGroup, List<Shortcut>>> = if (memo.query.isNotBlank()) {
        listOf(CtGroup.Recent to sections.recent, CtGroup.Pinned to sections.pinned, CtGroup.Matches to sections.all)
    } else {
        listOf(
            CtGroup.Recent to sections.recent,
            CtGroup.Pinned to sections.pinned,
            CtGroup.Yours to sections.all.filter { !it.stock && !it.terminal },
            CtGroup.Builtin to sections.all.filter { it.stock && !it.terminal },
            CtGroup.Terminal to sections.all.filter { it.terminal },
        )
    }
    val reach = HelperReach.of(env.session, canChangeModel(env.session)).let { if (env.onModel == null) it.copy(model = false) else it }
    for ((group, commands) in groups) {
        if (commands.isEmpty()) continue
        val heading = group.heading
        if (heading != null) {
            Prose(
                consoleCase(stringResource(heading)),
                Modifier.padding(top = 14.dp, bottom = 6.dp).semantics { heading() },
                style = Lettering.caption,
                color = Hue.textDim,
            )
        } else {
            Spacer(Modifier.height(8.dp))
        }
        for (command in commands) {
            val helper = argHelper(command, reach)
            val open = memo.open == CtOpenRow(group, command.name)
            CtCommandRow(
                command = command,
                open = open,
                faded = command.terminal && !terminalReach(env.session),
                pinned = actions.picks.isPinned(command.name),
                onTap = { actions.tap(env, command, group, helper) },
                onLongPress = { actions.togglePin(env, command) },
            )
            if (open) {
                if (helper == ArgHelper.Effort) CtEffortPart(env, actions, command) else CtArgsField(env, actions, command)
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CtCommandRow(
    command: Shortcut,
    open: Boolean,
    faded: Boolean,
    pinned: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val hint = command.argsHint.trim()
    val line = buildAnnotatedString {
        withStyle(SpanStyle(color = Hue.highlight)) { append("/") }
        withStyle(SpanStyle(color = Hue.text)) { append(command.name) }
        if (hint.isNotEmpty()) withStyle(SpanStyle(color = Hue.textDim)) { append("  $hint") }
    }
    // The touch target: the long press and the tap, drawing nothing of its own.
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .combinedClickable(
                interactionSource = interactions,
                indication = null,
                role = Role.Button,
                onLongClickLabel = stringResource(if (pinned) Str.commands_unpin else Str.commands_pin),
                onLongClick = onLongPress,
                onClick = onTap,
            ),
    ) {
        // The row's look inside it, lit while its field is open; no touch handling here.
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .choiceShape(null)
                .frostChoice(on = open)
                .alpha(if (faded) 0.4f else 1f)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Prose(line, Modifier.weight(1f), style = Lettering.code, maxLines = 1)
                if (command.terminal) {
                    Spacer(Modifier.width(8.dp))
                    Prose(stringResource(Str.commands_terminal_mark), style = Lettering.fine, color = Hue.textDim, maxLines = 1)
                }
            }
            if (command.about.isNotBlank()) {
                Prose(command.about, Modifier.padding(top = 2.dp), style = Lettering.fine, color = Hue.textDim)
            }
        }
    }
}

/** The open row's box for what follows the command, with Cancel and Send under it. */
@Composable
private fun CtArgsField(env: CtSurroundings, actions: CtTabActions, command: Shortcut) {
    val memo = env.memo
    val canSend = !actions.sending && canSendCommand(command, memo.typed)
    val submit = { actions.send(env, command, memo.typed) }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp)) {
        MultiLineInput(
            value = memo.typed,
            onValueChange = { memo.typed = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = command.argsHint,
            minLines = 2,
            maxLines = 6,
            code = true,
            onSend = submit,
            canSend = canSend,
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Send),
            said = shortcutLine(command),
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(stringResource(Str.abort), onClick = { memo.closeRow() }, kind = ButtonKind.Quiet)
            Button(stringResource(Str.deliver), onClick = submit, kind = ButtonKind.Main, enabled = canSend, glyph = Mark.Deliver)
        }
    }
}

/** Claude Code's effort levels as choices under the row, its question when it asks, and Cancel. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CtEffortPart(env: CtSurroundings, actions: CtTabActions, command: Shortcut) {
    val memo = env.memo
    val busy = actions.sending
    Column(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp)) {
        FlowRow(
            Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (level in ClaudeEffort.LEVELS) {
                val lit = level == env.session.effort
                // The 48dp target: what a tap does and what a screen reader hears, drawing nothing itself.
                Box(
                    Modifier
                        .heightIn(min = 48.dp)
                        .widthIn(min = 48.dp)
                        .selectable(
                            selected = lit,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = !busy,
                            role = Role.RadioButton,
                            onClick = { actions.setEffort(env, command, level, confirmed = false) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    // The level's chip inside it, lit for the session's level; no touch handling.
                    Box(
                        Modifier
                            .heightIn(min = 48.dp)
                            .widthIn(min = 48.dp)
                            .choiceShape(null)
                            .frostChoice(on = lit)
                            .alpha(if (busy) 0.4f else 1f)
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Prose(env.effortTitles[level] ?: level, style = Lettering.fine, color = if (lit) Hue.highlight else Hue.text, maxLines = 1)
                    }
                }
            }
        }
        val question = memo.question
        if (question != null) {
            Spacer(Modifier.height(8.dp))
            ChangeAskedPart(
                asked = question.title to question.warning,
                going = null,
                refused = null,
                onSwitch = { actions.setEffort(env, command, question.level, confirmed = true) },
                onKeep = { memo.closeRow() },
            )
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            Button(stringResource(Str.abort), onClick = { memo.closeRow() }, kind = ButtonKind.Quiet)
        }
    }
}

/** The Compact sheet: what the summary should keep, then Cancel and Compact. */
@Composable
private fun CtCompactSheet(env: CtSurroundings, actions: CtTabActions, command: Shortcut) {
    val title = stringResource(Str.thread_condense)
    val close = { actions.compactFor = null }
    val compactNow = {
        actions.send(env, command, actions.compactKeep, line = compactLine(actions.compactKeep), compact = true)
    }
    ChatDrawer(title = title, onDismiss = close) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Prose(title, Modifier.semantics { heading() }, style = Lettering.banner)
            Prose(
                stringResource(Str.commands_compact_intro),
                Modifier.padding(top = 6.dp, bottom = 12.dp),
                style = Lettering.fine,
                color = Hue.textDim,
            )
            TextInput(
                value = actions.compactKeep,
                onValueChange = { actions.compactKeep = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = stringResource(Str.commands_compact_keep),
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                onDone = { if (!actions.sending) compactNow() },
                said = compactLine(""),
            )
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(stringResource(Str.abort), onClick = close, kind = ButtonKind.Quiet)
                Button(title, onClick = compactNow, kind = ButtonKind.Main, enabled = !actions.sending, glyph = Mark.Deliver)
            }
        }
    }
}
