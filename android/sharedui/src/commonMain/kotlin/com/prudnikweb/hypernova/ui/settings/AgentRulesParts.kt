package com.prudnikweb.hypernova.ui.settings

import com.prudnikweb.hypernova.ui.components.MultiLineInput
import com.prudnikweb.hypernova.ui.components.CheckRow
import com.prudnikweb.hypernova.ui.components.TextInput
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.KitScreen
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.AgentRulesReply
import com.prudnikweb.hypernova.data.AgentSettingRefused
import com.prudnikweb.hypernova.data.AgentSettingsFile
import com.prudnikweb.hypernova.data.AgentSettingsTooOld
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.RuleChange
import com.prudnikweb.hypernova.data.RuleDraft
import com.prudnikweb.hypernova.data.RuleKind
import com.prudnikweb.hypernova.data.RuleRow
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.data.agentRules
import com.prudnikweb.hypernova.data.changeRule
import com.prudnikweb.hypernova.data.rulesMatching
import com.prudnikweb.hypernova.data.undoRule
import com.prudnikweb.hypernova.ui.components.TickBox
import com.prudnikweb.hypernova.ui.components.EntryBox
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/*
 * Agents & providers › an agent's settings › Permission rules, drawn once for the phone and the desktop. Each shell puts
 * [agentRulesItems] in its own scrolling list and says how to ask and how to tell
 * ([RulesHost]). The server decides what's valid, what's hidden and what loosens; here is only what it said.
 */

/** What this asks of the app it's in. */
interface RulesHost {
    /** A plain question with one way on, in the words the server gave. */
    fun confirm(title: String, body: String, action: String, go: () -> Unit)
    fun toast(text: String)
}

internal data class RuleForm(val list: String, val index: Int?, val masked: Boolean, val kind: RuleKind, val main: String, val extra: String = "", val prefix: Boolean = true)

/** The screen's state: what the server said, what's open, and what's being typed. */
@Stable
class AgentRulesState internal constructor(private val hub: Station, private val agent: String, private val host: RulesHost, private val scope: CoroutineScope, private val words: Strings, private val server: String) {
    internal var attempt by mutableIntStateOf(0)
    internal var reply by mutableStateOf<Result<AgentRulesReply>?>(null)
    internal var query by mutableStateOf("")
    internal var tab by mutableStateOf(AgentRulesReply.ALLOW)
    internal var open by mutableStateOf<String?>(null)
    internal var form by mutableStateOf<RuleForm?>(null)
    internal var busy by mutableStateOf(false)
    internal var trouble by mutableStateOf<String?>(null)
    /** The last Save was refused as a rule Claude Code would skip, so Save as typed is on offer. */
    internal var canKeep by mutableStateOf(false)

    internal suspend fun load() {
        // A look again after a change keeps what's on screen until the new answer.
        if (reply?.isSuccess != true) reply = null
        reply = hub.agentRules(agent)
    }

    private fun refused(e: Throwable, again: (confirmed: Boolean) -> Unit) {
        val message = e.message?.takeIf { it.isNotBlank() } ?: words.getString(Str.as_edit_err)
        if (e is AgentSettingRefused && e.code == AgentRulesReply.CONFIRM_NEEDED) {
            host.confirm(words.getString(Str.pr_confirm_title, server), message, words.getString(Str.pr_confirm_action)) { again(true) }
            return
        }
        trouble = message
        canKeep = e is AgentSettingRefused && e.code == AgentRulesReply.BAD_RULE
        if (e is AgentSettingRefused && e.code == AgentSettingRefused.FILE_CHANGED) attempt++
    }

    internal fun send(change: RuleChange, asTyped: Boolean = false, confirmed: Boolean = false) {
        val hash = reply?.getOrNull()?.hash
        busy = true
        trouble = null
        scope.launch {
            hub.changeRule(agent, change, hash, confirmed, asTyped)
                .onSuccess {
                    if (it.changed) host.toast(words.getString(Str.as_saved, server))
                    form = null
                    open = null
                    canKeep = false
                    attempt++
                }
                .onFailure { e -> refused(e) { send(change, asTyped, confirmed = it) } }
            busy = false
        }
    }

    internal fun undo(confirmed: Boolean = false) {
        val hash = reply?.getOrNull()?.hash ?: return
        busy = true
        trouble = null
        scope.launch {
            hub.undoRule(agent, hash, confirmed)
                .onSuccess {
                    host.toast(words.getString(Str.as_undone, server))
                    attempt++
                }
                .onFailure { e -> refused(e) { undo(confirmed = it) } }
            busy = false
        }
    }

    internal fun save(asTyped: Boolean = false) {
        val f = form ?: return
        val text = RuleDraft.text(f.kind, f.main, f.extra, f.prefix)
        send(if (f.index != null) RuleChange.Edit(f.list, f.index, text) else RuleChange.Add(f.list, text), asTyped)
    }

    internal fun startAdd(list: String) {
        trouble = null
        canKeep = false
        open = null
        form = RuleForm(list, null, false, RuleKind.Command, "")
    }

    internal fun cancelForm() {
        trouble = null
        canKeep = false
        form = null
    }

    /** To another list. What's being added goes along with it, since which list is part of what's being decided. */
    internal fun showList(list: String) {
        tab = list
        open = null
        trouble = null
        canKeep = false
        form = form?.takeIf { it.index == null }?.copy(list = list)
    }

    internal fun startEdit(list: String, row: RuleRow) {
        trouble = null
        canKeep = false
        form = RuleForm(list, row.index, row.masked, RuleKind.Text, row.text)
    }
}

/** [server]: the name it's said to be on. */
@Composable
fun rememberAgentRulesState(hub: Station, agent: String, server: String, host: RulesHost): AgentRulesState {
    val scope = rememberCoroutineScope()
    val words = wordsNow()
    val state = remember(hub, agent) { AgentRulesState(hub, agent, host, scope, words, server) }
    LaunchedEffect(state.attempt, hub.agentSettingsVersion) { state.load() }
    return state
}

private val PAD = Modifier

/** The list's key in Claude Code's own settings file (`permissions.allow`, `ask`, `deny`), which a person sees there; the wire names it otherwise. */
private fun fileKey(list: String): String = when (list) {
    AgentRulesReply.ALLOW -> "allow"
    AgentRulesReply.ASK -> "ask"
    AgentRulesReply.DENY -> "deny"
    else -> list
}

@Composable
private fun listName(list: String) = stringResource(
    when (list) {
        AgentRulesReply.ALLOW -> Str.pr_list_allow
        AgentRulesReply.ASK -> Str.pr_list_ask
        else -> Str.pr_list_deny
    },
)

@Composable
private fun listBody(list: String) = stringResource(
    when (list) {
        AgentRulesReply.ALLOW -> Str.pr_allow_body
        AgentRulesReply.ASK -> Str.pr_ask_body
        else -> Str.pr_deny_body
    },
)

/** The whole screen, in a list the shell has made. */
fun LazyListScope.agentRulesItems(s: AgentRulesState, server: String) {
    val r = s.reply
    when {
        r == null -> item(key = "loading") { BusyLine(stringResource(Str.pulling), PAD.padding(vertical = 8.dp)) }
        r.isFailure -> item(key = "failure") {
            val e = r.exceptionOrNull()
            Column(PAD) {
                Prose(e?.message?.takeIf { it.isNotBlank() } ?: stringResource(Str.as_edit_err), style = Lettering.fine, color = Hue.caution)
                if (e !is AgentSettingsTooOld) {
                    Spacer(Modifier.height(10.dp))
                    Button(stringResource(Str.redo_attempt), { s.attempt++ })
                }
            }
        }
        else -> {
            val data = r.getOrThrow()
            if (!data.supported) item(key = "codex") { CodexWords(data, server) } else claudeItems(s, data, server)
        }
    }
}

@Composable
private fun CodexWords(data: AgentRulesReply, server: String) {
    KitScreen { Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Prose(stringResource(Str.pr_codex), style = Lettering.fine, color = Hue.textMuted)
            data.rulesFiles?.let { n -> Prose(pluralStringResource(Plural.pr_codex_files, n, n, server), style = Lettering.fine, color = Hue.textDim) }
        }
    } }
}

private fun LazyListScope.claudeItems(s: AgentRulesState, data: AgentRulesReply, server: String) {
    item(key = "intro") {
        Column(PAD, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Prose(stringResource(Str.pr_intro, server, data.where), style = Lettering.fine, color = Hue.textMuted)
            Prose(stringResource(Str.pr_when), style = Lettering.fine, color = Hue.textDim)
            Prose(stringResource(Str.pr_scope), style = Lettering.fine, color = Hue.textDim)
        }
    }
    data.whyNot?.let { why ->
        val words = when (why) {
            AgentSettingsFile.LINK -> Str.as_why_link
            AgentSettingsFile.READ_ONLY -> Str.as_why_read_only
            AgentSettingsFile.NO_FOLDER -> Str.as_why_no_folder
            else -> null
        }
        if (words != null) item(key = "why-not") { Prose(stringResource(words, server), PAD, style = Lettering.fine, color = Hue.caution) }
    }
    when (data.state) {
        AgentSettingsFile.MISSING -> if (data.whyNot == null) item(key = "missing") { Prose(stringResource(Str.pr_missing, server), PAD, style = Lettering.fine, color = Hue.textDim) }
        AgentSettingsFile.OK -> Unit
        AgentSettingsFile.MALFORMED -> item(key = "malformed") { Prose(stringResource(Str.pr_malformed), PAD, style = Lettering.fine, color = Hue.caution) }
        else -> item(key = "unreadable") { Prose(stringResource(Str.pr_unreadable), PAD, style = Lettering.fine, color = Hue.caution) }
    }
    if (data.lists == null) return
    val undo = data.undo
    if (undo != null && data.editable) item(key = "undo") {
        KitScreen { Card(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Prose(stringResource(Str.as_undo_row), Modifier.weight(1f), style = Lettering.main)
                Spacer(Modifier.width(12.dp))
                Button(stringResource(Str.pr_undo), { if (!s.busy) s.undo() }, kind = ButtonKind.Quiet, enabled = !s.busy)
            }
        } }
    }
    item(key = "search") { TextInput(s.query, { s.query = it }, Modifier.fillMaxWidth(), placeholder = stringResource(Str.pr_search), said = stringResource(Str.pr_search)) }
    val searching = s.query.isNotBlank()
    if (!searching) item(key = "tabs") { Tabs(s, data) }
    val shown = if (searching) AgentRulesReply.LISTS else listOf(s.tab)
    var found = 0
    for (list in shown) {
        val view = data.list(list)
        val rows = view.rules
        if (rows == null) {
            item(key = "not-list:$list") { Prose(stringResource(Str.pr_not_a_list, fileKey(list)), PAD, style = Lettering.fine, color = Hue.caution) }
            continue
        }
        val matches = rulesMatching(rows, s.query)
        found += matches.size
        if (searching && matches.isNotEmpty()) item(key = "seam:$list") { Prose("${listName(list)} ${matches.size}", PAD.padding(top = 6.dp), style = Lettering.fine, color = Hue.textMuted) }
        if (!searching) {
            item(key = "list-head:$list") {
                Column(PAD, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Prose(listBody(list), style = Lettering.fine, color = Hue.textDim)
                    if (data.editable && s.form?.takeIf { it.index == null } == null) Button(stringResource(Str.pr_add), { s.startAdd(list) }, glyph = Mark.Add)
                }
            }
            s.form?.takeIf { it.index == null && it.list == list }?.let { item(key = "add-form") { FormCard(s, it) } }
            if (rows.isEmpty()) item(key = "none:$list") { Prose(stringResource(Str.pr_none), PAD, style = Lettering.fine, color = Hue.textDim) }
        }
        items(matches.size, key = { "rule:$list:${matches[it].index}" }) { i -> RuleCard(s, data, list, matches[i]) }
        if (!searching && view.others > 0) item(key = "others:$list") { Prose(pluralStringResource(Plural.pr_others, view.others, view.others), PAD, style = Lettering.fine, color = Hue.caution) }
    }
    if (searching && found == 0) item(key = "none-found") { Prose(stringResource(Str.pr_none_found), PAD, style = Lettering.fine, color = Hue.textDim) }
    // A failure with nowhere else to go: a tap on Undo, say.
    s.trouble?.takeIf { s.form == null && s.open == null }?.let { t -> item(key = "trouble") { Prose(t, PAD, style = Lettering.fine, color = Hue.caution) } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Tabs(s: AgentRulesState, data: AgentRulesReply) {
    FlowRow(PAD, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (list in AgentRulesReply.LISTS) {
            val count = data.list(list).rules?.size?.toString() ?: "?"
            Button(stringResource(Str.pr_list_with, listName(list), count), { s.showList(list) }, kind = if (s.tab == list) ButtonKind.Main else ButtonKind.Quiet)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RuleCard(s: AgentRulesState, data: AgentRulesReply, list: String, row: RuleRow) {
    val key = "$list:${row.index}"
    val opened = s.open == key
    val editing = s.form?.takeIf { it.list == list && it.index == row.index }
    if (editing != null) {
        FormCard(s, editing)
        return
    }
    KitScreen { Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, enabled = data.editable) {
                    s.trouble = null
                    s.open = if (opened) null else key
                }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Prose(row.text, style = Lettering.codeSmall, color = if (row.problem != null) Hue.caution else Hue.text)
            row.problem?.let { Prose(stringResource(Str.pr_skipped, it), style = Lettering.fine, color = Hue.caution) }
            row.broad?.let { Prose(it, style = Lettering.fine, color = Hue.caution) }
            row.overriddenBy?.let { over -> Prose(stringResource(Str.pr_wins, listName(over), row.overrides.orEmpty()), style = Lettering.fine, color = Hue.textMuted) }
            row.warning?.let { Prose(it, style = Lettering.fine, color = Hue.textDim) }
            if (opened) {
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(stringResource(Str.pr_edit), { s.startEdit(list, row) }, enabled = !s.busy)
                    for (to in AgentRulesReply.LISTS.filter { it != list }) {
                        Button(stringResource(Str.pr_move_to, listName(to)), { s.send(RuleChange.Move(list, row.index, to)) }, kind = ButtonKind.Quiet, enabled = !s.busy)
                    }
                    Button(stringResource(Str.pr_delete), { s.send(RuleChange.Delete(list, row.index)) }, kind = ButtonKind.Danger, enabled = !s.busy)
                }
                s.trouble?.let { Prose(it, Modifier.padding(top = 4.dp), style = Lettering.fine, color = Hue.caution) }
            }
        }
    } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormCard(s: AgentRulesState, f: RuleForm) {
    val set = { next: RuleForm ->
        s.form = next
        s.trouble = null
        s.canKeep = false
    }
    KitScreen { Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Prose(listName(f.list), style = Lettering.fine, color = Hue.textMuted)
            // An edit is the rule as text, placeholders and all: the helper's fields couldn't hold them.
            if (f.index == null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((kind, words) in listOf(RuleKind.Command to Str.pr_kind_command, RuleKind.ReadFiles to Str.pr_kind_read, RuleKind.EditFiles to Str.pr_kind_edit, RuleKind.Site to Str.pr_kind_site, RuleKind.Mcp to Str.pr_kind_mcp, RuleKind.Text to Str.pr_kind_text)) {
                        Button(stringResource(words), { set(f.copy(kind = kind, main = "", extra = "")) }, kind = if (f.kind == kind) ButtonKind.Main else ButtonKind.Quiet)
                    }
                }
            }
            val mainHint = stringResource(
                when (f.kind) {
                    RuleKind.Command -> Str.pr_field_command
                    RuleKind.ReadFiles, RuleKind.EditFiles -> Str.pr_field_path
                    RuleKind.Site -> Str.pr_field_site
                    RuleKind.Mcp -> Str.pr_field_server
                    RuleKind.Text -> Str.pr_field_text
                },
            )
            if (f.kind != RuleKind.Text) TextInput(f.main, { set(f.copy(main = it)) }, Modifier.fillMaxWidth(), placeholder = mainHint, code = true, said = mainHint)
            else MultiLineInput(f.main, { set(f.copy(main = it)) }, Modifier.fillMaxWidth(), placeholder = mainHint, code = true, said = mainHint, minLines = 1)
            if (f.kind == RuleKind.Mcp) {
                val hint = stringResource(Str.pr_field_tool)
                TextInput(f.extra, { set(f.copy(extra = it)) }, Modifier.fillMaxWidth(), placeholder = hint, code = true, said = hint)
            }
            if (f.kind == RuleKind.Command) {
                CheckRow(stringResource(Str.pr_anything_after), f.prefix, { set(f.copy(prefix = it)) })
            }
            if (f.kind == RuleKind.Text) Prose(stringResource(Str.pr_text_note), style = Lettering.fine, color = Hue.textDim)
            if (f.masked) Prose(stringResource(Str.pr_hidden), style = Lettering.fine, color = Hue.textDim)
            val text = RuleDraft.text(f.kind, f.main, f.extra, f.prefix)
            if (f.kind != RuleKind.Text && text.isNotEmpty()) Prose(stringResource(Str.pr_will_be, text), style = Lettering.codeSmall, color = Hue.textMuted)
            s.trouble?.let { Prose(it, style = Lettering.fine, color = Hue.caution) }
            if (s.canKeep) Prose(stringResource(Str.pr_save_anyway_body), style = Lettering.fine, color = Hue.textDim)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(stringResource(Str.pr_save), { s.save() }, kind = ButtonKind.Main, enabled = text.isNotEmpty() && !s.busy)
                if (s.canKeep) Button(stringResource(Str.pr_save_anyway), { s.save(asTyped = true) }, enabled = !s.busy)
                Button(stringResource(Str.abort), { s.cancelForm() }, kind = ButtonKind.Quiet)
            }
            if (s.busy) BusyLine(stringResource(Str.as_saving))
        }
    } }
}
