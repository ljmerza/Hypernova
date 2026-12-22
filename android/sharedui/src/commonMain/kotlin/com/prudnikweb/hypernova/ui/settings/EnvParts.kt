@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.prudnikweb.hypernova.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.AgentSettingRefused
import com.prudnikweb.hypernova.data.AgentSettingsReply
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.data.EnvReply
import com.prudnikweb.hypernova.data.EnvUndo
import com.prudnikweb.hypernova.data.EnvVar
import com.prudnikweb.hypernova.data.Mcp
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.data.agentEnv
import com.prudnikweb.hypernova.data.envFlip
import com.prudnikweb.hypernova.data.envRemove
import com.prudnikweb.hypernova.data.envSet
import com.prudnikweb.hypernova.data.envUndo
import com.prudnikweb.hypernova.ui.LocalAffirm
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.FlipSwitch
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.TextInput
import com.prudnikweb.hypernova.ui.components.ThinRule
import com.prudnikweb.hypernova.ui.mcp.mcpScopeWord
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** A name that says its value is secret: the field hides what's typed. The server decides what leaves. */
private val SECRET_NAME = Regex("(^|_)(TOKEN|SECRET|PASSWORD|PASSWD|PASS|KEY|APIKEY|AUTH|CREDENTIALS?)(_|$)", RegexOption.IGNORE_CASE)

/**
 * An agent's environment variables on [hub]'s server, for the page each app lays out its own way. The server keeps the list of
 * what needs a confirm: when it asks, its message is the exact change, shown on a confirm, then the same request says so.
 */
@Stable
class EnvState internal constructor(private val hub: Station, val agent: String, private val scope: CoroutineScope) {
    val codex = agent == AgentSettingsReply.CODEX
    internal var attempt by mutableIntStateOf(0)
    var folder by mutableStateOf(Mcp.HOME)
    var reply by mutableStateOf<Result<EnvReply>?>(null)
        internal set
    var busy by mutableStateOf(false)
        private set
    var trouble by mutableStateOf<String?>(null)
    var addName by mutableStateOf("")
    var addValue by mutableStateOf("")
    var addScope by mutableStateOf(Mcp.USER)
    internal lateinit var words: Strings
    internal lateinit var toast: (String) -> Unit
    internal lateinit var confirm: (AreYouSure) -> Unit

    private val atFolder get() = if (codex) null else folder
    private val data get() = reply?.getOrNull()

    fun again() {
        attempt++
    }

    private fun why(e: Throwable): String = e.message?.takeIf { it.isNotBlank() } ?: words.getString(Str.as_edit_err)

    /** Sends [send]; if the server wants the check, the confirm with its words, and [send] again saying so. */
    private fun act(done: () -> Unit = {}, send: suspend (confirmRun: Boolean) -> Result<*>) {
        busy = true
        trouble = null
        scope.launch {
            val first = send(false)
            first.onSuccess { done(); attempt++ }
            first.onFailure { e ->
                if (e is AgentSettingRefused && e.code == EnvReply.CONFIRM_RUN) {
                    val what = e.message.orEmpty()
                    confirm(
                        AreYouSure(words.getString(Str.env_check_title, hub.computer.name), what, words.getString(Str.env_check_action), risky = true) {
                            busy = true
                            scope.launch {
                                send(true).onSuccess { done() }.onFailure { x -> trouble = why(x) }
                                attempt++
                                busy = false
                            }
                        },
                    )
                } else {
                    trouble = why(e)
                    attempt++
                }
            }
            busy = false
        }
    }

    fun undo(u: EnvUndo) {
        if (!busy) act({ toast(words.getString(Str.as_undone, hub.computer.name)) }) { hub.envUndo(agent, it) }
    }

    fun flip(v: EnvVar) {
        val hash = data?.fileOf(v.scope)?.hash
        val at = atFolder
        act { hub.envFlip(agent, v.scope, at, v.name, hash, it) }
    }

    /** Deletes [v], after a confirm naming the file. */
    fun delete(v: EnvVar) {
        val hash = data?.fileOf(v.scope)?.hash
        val at = atFolder
        val where = data?.fileOf(v.scope)?.where.orEmpty()
        confirm(
            AreYouSure(words.getString(Str.env_delete_title, v.name), words.getString(Str.env_delete_body, where), words.getString(Str.env_delete_action), risky = true) {
                act { hub.envRemove(agent, v.scope, at, v.name, hash, it) }
            },
        )
    }

    fun save(v: EnvVar, value: String) {
        val hash = data?.fileOf(v.scope)?.hash
        val at = atFolder
        act { hub.envSet(agent, v.scope, at, v.name, value, hash, it) }
    }

    fun add() {
        val name = addName
        val value = addValue.ifEmpty { "1" }
        val target = if (codex) Mcp.USER else addScope
        val hash = data?.fileOf(target)?.hash
        val at = atFolder
        act({ addName = ""; addValue = "" }) { hub.envSet(agent, target, at, name, value, hash, it) }
    }
}

@Composable
fun rememberEnvState(hub: Station, agent: String): EnvState {
    val scope = rememberCoroutineScope()
    val state = remember(agent) { EnvState(hub, agent, scope) }
    state.words = wordsNow()
    state.toast = LocalFlash.current
    state.confirm = LocalAffirm.current
    LaunchedEffect(state.attempt, state.folder, hub.agentSettingsVersion) {
        if (state.reply?.isSuccess != true) state.reply = null
        state.reply = hub.agentEnv(agent, if (state.codex) null else state.folder)
    }
    return state
}

/** The way back from the last change. */
@Composable
fun EnvUndoRow(state: EnvState, undo: EnvUndo) {
    ListRow(stringResource(Str.as_undo_row), detail = undo.change, onClick = { state.undo(undo) })
}

/** A file that can't be changed says so. */
@Composable
fun EnvFileTrouble(where: String) {
    Prose(stringResource(Str.env_file_trouble, where), style = Lettering.fine, color = Hue.caution)
}

/** The variables, each with its switch and its delete, and how many aren't shown: the rows of a card. */
@Composable
fun ColumnScope.EnvVars(state: EnvState, data: EnvReply, mark: SaidMark = PlainMark, onEdit: (EnvVar) -> Unit) {
    if (data.vars.isEmpty()) Prose(stringResource(Str.env_none), style = Lettering.fine, color = Hue.textDim, modifier = Modifier.padding(vertical = 12.dp))
    data.vars.forEachIndexed { i, v ->
        if (i > 0) ThinRule(Modifier.fillMaxWidth())
        val canChange = data.fileOf(v.scope)?.changeable == true && !state.busy
        EnvRow(
            v, state.codex, canChange, mark,
            onFlip = { state.flip(v) },
            onEdit = { if (!v.refused) { state.trouble = null; onEdit(v) } },
            onDelete = { state.delete(v) },
        )
    }
    if (data.hidden > 0) {
        ThinRule(Modifier.fillMaxWidth())
        Prose(pluralStringResource(Plural.as_hidden, data.hidden, data.hidden), style = Lettering.fine, color = Hue.textDim, modifier = Modifier.padding(vertical = 10.dp))
    }
}

/** A new variable: its name, its value and, for Claude Code, which file. */
@Composable
fun EnvAdd(state: EnvState, data: EnvReply) {
    Column(Modifier.padding(vertical = 10.dp)) {
        TextInput(state.addName, { state.addName = it.trim() }, placeholder = stringResource(Str.env_add_name), code = true, said = stringResource(Str.env_add_name))
        Spacer(Modifier.height(6.dp))
        TextInput(state.addValue, { state.addValue = it }, placeholder = stringResource(Str.env_add_value), secret = SECRET_NAME.containsMatchIn(state.addName), said = stringResource(Str.env_add_value))
        if (!state.codex) {
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                data.files.filter { it.changeable }.forEach { f ->
                    Button(stringResource(mcpScopeWord(f.scope)), { state.addScope = f.scope }, kind = if (f.scope == state.addScope) ButtonKind.Main else ButtonKind.Quiet)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Prose(stringResource(Str.env_add_hint), style = Lettering.fine, color = Hue.textDim)
        Spacer(Modifier.height(8.dp))
        Button(stringResource(Str.env_add), { state.add() }, glyph = Mark.Add, enabled = state.addName.isNotBlank() && !state.busy)
    }
}

@Composable
private fun EnvRow(v: EnvVar, codex: Boolean, canChange: Boolean, mark: SaidMark, onFlip: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    val switchWords = stringResource(Str.env_switch, v.name)
    val deleteWords = stringResource(Str.env_delete, v.name)
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier
                .weight(1f)
                .clickable(remember { MutableInteractionSource() }, indication = null, enabled = canChange, role = Role.Button, onClick = onEdit)
                .padding(vertical = 4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (v.guarded) {
                    Emblem(Mark.Guard, size = 12.dp, color = Hue.caution)
                    Spacer(Modifier.width(4.dp))
                }
                Prose(v.name, style = Lettering.codeSmall, color = if (v.effective) Hue.text else Hue.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (v.flag == null) {
                Spacer(Modifier.height(2.dp))
                Prose(v.value ?: stringResource(Str.env_hidden_value), style = Lettering.codeSmall, color = if (v.masked) Hue.textDim else Hue.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(2.dp))
            val where = buildList {
                if (!codex) add(stringResource(mcpScopeWord(v.scope)))
                v.overriddenBy?.let { add(stringResource(Str.env_overridden, if (it == "process_env") stringResource(Str.env_scope_system) else stringResource(mcpScopeWord(it)))) }
                if (v.guarded) add(stringResource(Str.env_guarded))
                if (v.refused) add(stringResource(Str.env_refused))
            }.joinToString(" · ")
            if (where.isNotEmpty()) Prose(where, style = Lettering.fine, color = Hue.textDim)
        }
        if (v.flag != null && !v.refused) {
            mark(switchWords) {
                Box(
                    Modifier
                        .size(56.dp, 48.dp)
                        .semantics { contentDescription = switchWords }
                        .clickable(remember { MutableInteractionSource() }, indication = null, enabled = canChange, role = Role.Switch, onClick = onFlip),
                    contentAlignment = Alignment.Center,
                ) { FlipSwitch(v.flag == true) }
            }
        }
        mark(deleteWords) {
            Box(
                Modifier
                    .size(44.dp)
                    .semantics { contentDescription = deleteWords }
                    .clickable(remember { MutableInteractionSource() }, indication = null, enabled = canChange, role = Role.Button, onClick = onDelete),
                contentAlignment = Alignment.Center,
            ) { Emblem(Mark.Close, size = 14.dp, color = Hue.textDim) }
        }
    }
}

/** A value to change: what's there if it may be seen, and a new one that goes one way. [beside] goes next to Save. */
@Composable
fun ColumnScope.EnvEdit(v: EnvVar, beside: @Composable () -> Unit = {}, onSave: (String) -> Unit) {
    var text by remember(v) { mutableStateOf(if (v.masked) "" else v.value.orEmpty()) }
    Prose(v.name, style = Lettering.banner, color = Hue.text)
    Spacer(Modifier.height(6.dp))
    if (v.masked) {
        Prose(v.value ?: stringResource(Str.env_hidden_value), style = Lettering.codeSmall, color = Hue.textDim)
        Spacer(Modifier.height(2.dp))
        Prose(stringResource(Str.env_new_value_body), style = Lettering.fine, color = Hue.textDim)
        Spacer(Modifier.height(8.dp))
    }
    TextInput(text, { text = it }, placeholder = stringResource(Str.env_new_value), code = true, secret = v.masked, said = stringResource(Str.env_new_value))
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(stringResource(Str.env_save), { onSave(text) }, kind = ButtonKind.Main, enabled = !v.masked || text.isNotEmpty())
        beside()
    }
}
