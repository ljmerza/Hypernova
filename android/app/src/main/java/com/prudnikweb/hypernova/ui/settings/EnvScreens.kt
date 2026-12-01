@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.prudnikweb.hypernova.ui.settings

import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.PopupSheet
import com.prudnikweb.hypernova.ui.components.TextInput
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.components.screenPadding
import com.prudnikweb.hypernova.data.id

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AgentSettingRefused
import com.prudnikweb.hypernova.data.AgentSettingsReply
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.data.EnvReply
import com.prudnikweb.hypernova.data.EnvVar
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Mcp
import com.prudnikweb.hypernova.data.agentEnv
import com.prudnikweb.hypernova.data.envFlip
import com.prudnikweb.hypernova.data.envRemove
import com.prudnikweb.hypernova.data.envSet
import com.prudnikweb.hypernova.data.envUndo
import com.prudnikweb.hypernova.ui.LocalAffirm
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.mcp.mcpScopeWord
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.ThinRule
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.components.NavigatorRow
import com.prudnikweb.hypernova.ui.components.ScreenFrame
import com.prudnikweb.hypernova.ui.components.screenBottom
import com.prudnikweb.hypernova.ui.components.FlipSwitch
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering
import kotlinx.coroutines.launch

/** A name that says its value is secret: the field hides what's typed. The server decides what leaves. */
private val SECRET_NAME = Regex("(^|_)(TOKEN|SECRET|PASSWORD|PASSWD|PASS|KEY|APIKEY|AUTH|CREDENTIALS?)(_|$)", RegexOption.IGNORE_CASE)

/**
 * Agents & providers › an agent's Settings › Environment variables: a list to tick and add to. The server keeps the
 * list of what needs a confirm: when it asks, its message
 * is the exact change, shown on a confirm, then the same request says so.
 */
@Composable
fun AgentEnvScreen(hub: Station, agent: String, onBack: () -> Unit) {
    val bottom = screenBottom()
    val server = hub.computer.name
    val context = LocalContext.current
    val toast = LocalFlash.current
    val confirm = LocalAffirm.current
    val scope = rememberCoroutineScope()
    val codex = agent == AgentSettingsReply.CODEX
    var attempt by remember { mutableIntStateOf(0) }
    var folder by remember { mutableStateOf(Mcp.HOME) }
    var reply by remember { mutableStateOf<Result<EnvReply>?>(null) }
    var picking by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<EnvVar?>(null) }
    var busy by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    var addName by remember { mutableStateOf("") }
    var addValue by remember { mutableStateOf("") }
    var addScope by remember { mutableStateOf(Mcp.USER) }
    LaunchedEffect(attempt, folder, hub.agentSettingsVersion) {
        if (reply?.isSuccess != true) reply = null
        reply = hub.agentEnv(agent, if (codex) null else folder)
    }
    val atFolder = if (codex) null else folder

    /** Sends [send]; if the server wants the check, the confirm with its words, and [send] again saying so. */
    fun act(done: () -> Unit = {}, send: suspend (confirmRun: Boolean) -> Result<*>) {
        busy = true
        trouble = null
        scope.launch {
            val first = send(false)
            first.onSuccess { done(); attempt++ }
            first.onFailure { e ->
                if (e is AgentSettingRefused && e.code == EnvReply.CONFIRM_RUN) {
                    val what = e.message.orEmpty()
                    confirm(
                        AreYouSure(context.getString(R.string.env_check_title, server), what, context.getString(R.string.env_check_action), risky = true) {
                            busy = true
                            scope.launch {
                                send(true).onSuccess { done() }.onFailure { x -> trouble = x.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.as_edit_err) }
                                attempt++
                                busy = false
                            }
                        },
                    )
                } else {
                    trouble = e.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.as_edit_err)
                    attempt++
                }
            }
            busy = false
        }
    }
    // In the kit's look (docs/DESIGN.md, "The kit"): its pieces and what's still the older kit inside draw in it.
    KitScreen {
    ScreenFrame(sourceKey = "agent-env:$agent", title = stringResource(R.string.env_title), subtitle = server, onBack = onBack) { top, source ->
        LazyColumn(
            Modifier.fillMaxSize().then(source),
            contentPadding = screenPadding(top = top, bottom = bottom + 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "when") { Prose(stringResource(if (codex) R.string.env_when_codex else R.string.env_when_claude), style = Lettering.fine, color = Hue.textMuted, modifier = Modifier.padding(vertical = 4.dp)) }
            val r = reply
            when {
                r == null -> item(key = "loading") { BusyLine(stringResource(R.string.loading), Modifier.padding(vertical = 8.dp)) }
                r.isFailure -> item(key = "failure") { McpFailure(r.exceptionOrNull(), R.string.env_err) { attempt++ } }
                else -> {
                    val data = r.getOrThrow()
                    if (!codex) item(key = "folder") { FolderCard(data.folders.firstOrNull { it.id == folder }?.let { mcpFolderName(it) } ?: stringResource(R.string.mcp_home)) { picking = true } }
                    data.undo?.let { u ->
                        item(key = "undo") {
                            ListRow(stringResource(R.string.as_undo_row), detail = u.change, onClick = { if (!busy) act({ toast(context.getString(R.string.as_undone, server)) }) { hub.envUndo(agent, it) } })
                        }
                    }
                    for (f in data.files) {
                        if (!f.changeable) item(key = "trouble-${f.scope}") { Prose(stringResource(R.string.env_file_trouble, f.where), style = Lettering.fine, color = Hue.caution) }
                    }
                    trouble?.let { t -> item(key = "trouble") { Prose(t, style = Lettering.fine, color = Hue.caution) } }
                    item(key = "list") {
                        Card(Modifier.fillMaxWidth()) {
                            Column {
                                if (data.vars.isEmpty()) Prose(stringResource(R.string.env_none), style = Lettering.fine, color = Hue.textDim, modifier = Modifier.padding(vertical = 12.dp))
                                data.vars.forEachIndexed { i, v ->
                                    if (i > 0) ThinRule(Modifier.fillMaxWidth())
                                    val hash = data.fileOf(v.scope)?.hash
                                    val canChange = data.fileOf(v.scope)?.changeable == true && !busy
                                    EnvRow(
                                        v, codex, canChange,
                                        onFlip = { act { hub.envFlip(agent, v.scope, atFolder, v.name, hash, it) } },
                                        onEdit = { if (!v.refused) { trouble = null; editing = v } },
                                        onDelete = {
                                            val where = data.fileOf(v.scope)?.where.orEmpty()
                                            confirm(AreYouSure(context.getString(R.string.env_delete_title, v.name), context.getString(R.string.env_delete_body, where), context.getString(R.string.env_delete_action), risky = true) {
                                                act { hub.envRemove(agent, v.scope, atFolder, v.name, hash, it) }
                                            })
                                        },
                                    )
                                }
                                if (data.hidden > 0) {
                                    ThinRule(Modifier.fillMaxWidth())
                                    Prose(androidx.compose.ui.res.pluralStringResource(R.plurals.as_hidden, data.hidden, data.hidden), style = Lettering.fine, color = Hue.textDim, modifier = Modifier.padding(vertical = 10.dp))
                                }
                                ThinRule(Modifier.fillMaxWidth())
                                Column(Modifier.padding(vertical = 10.dp)) {
                                    TextInput(addName, { addName = it.trim() }, placeholder = stringResource(R.string.env_add_name), code = true, said = stringResource(R.string.env_add_name))
                                    Spacer(Modifier.height(6.dp))
                                    TextInput(addValue, { addValue = it }, placeholder = stringResource(R.string.env_add_value), secret = SECRET_NAME.containsMatchIn(addName), said = stringResource(R.string.env_add_value))
                                    if (!codex) {
                                        Spacer(Modifier.height(6.dp))
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            data.files.filter { it.changeable }.forEach { f ->
                                                Button(stringResource(mcpScopeWord(f.scope).id), { addScope = f.scope }, kind = if (f.scope == addScope) ButtonKind.Main else ButtonKind.Quiet)
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Prose(stringResource(R.string.env_add_hint), style = Lettering.fine, color = Hue.textDim)
                                    Spacer(Modifier.height(8.dp))
                                    Button(stringResource(R.string.env_add), {
                                        val name = addName
                                        val value = addValue.ifEmpty { "1" }
                                        val target = if (codex) Mcp.USER else addScope
                                        val hash = data.fileOf(target)?.hash
                                        act({ addName = ""; addValue = "" }) { hub.envSet(agent, target, atFolder, name, value, hash, it) }
                                    }, glyph = Mark.Add, enabled = addName.isNotBlank() && !busy)
                                }
                            }
                        }
                    }
                    if (busy) item(key = "busy") { BusyLine(stringResource(R.string.as_saving), Modifier) }
                }
            }
        }
    }
    }
    if (picking) FolderSheet(reply?.getOrNull()?.folders.orEmpty(), folder, { picking = false }) { folder = it; picking = false }
    editing?.let { v ->
        val hash = reply?.getOrNull()?.fileOf(v.scope)?.hash
        EditSheet(v, onDismiss = { editing = null }) { value ->
            editing = null
            act { hub.envSet(agent, v.scope, atFolder, v.name, value, hash, it) }
        }
    }
}

@Composable
private fun EnvRow(v: EnvVar, codex: Boolean, canChange: Boolean, onFlip: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    val switchWords = stringResource(R.string.env_switch, v.name)
    val deleteWords = stringResource(R.string.env_delete, v.name)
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
                Prose(v.value ?: stringResource(R.string.env_hidden_value), style = Lettering.codeSmall, color = if (v.masked) Hue.textDim else Hue.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(2.dp))
            val where = buildList {
                if (!codex) add(stringResource(mcpScopeWord(v.scope).id))
                v.overriddenBy?.let { add(stringResource(R.string.env_overridden, if (it == "process_env") stringResource(R.string.env_scope_system) else stringResource(mcpScopeWord(it).id))) }
                if (v.guarded) add(stringResource(R.string.env_guarded))
                if (v.refused) add(stringResource(R.string.env_refused))
            }.joinToString(" · ")
            if (where.isNotEmpty()) Prose(where, style = Lettering.fine, color = Hue.textDim)
        }
        if (v.flag != null && !v.refused) {
            Box(
                Modifier
                    .size(56.dp, 48.dp)
                    .semantics { contentDescription = switchWords }
                    .clickable(remember { MutableInteractionSource() }, indication = null, enabled = canChange, role = Role.Switch, onClick = onFlip),
                contentAlignment = Alignment.Center,
            ) { FlipSwitch(v.flag == true) }
        }
        Box(
            Modifier
                .size(44.dp)
                .semantics { contentDescription = deleteWords }
                .clickable(remember { MutableInteractionSource() }, indication = null, enabled = canChange, role = Role.Button, onClick = onDelete),
            contentAlignment = Alignment.Center,
        ) { Emblem(Mark.Close, size = 14.dp, color = Hue.textDim) }
    }
}

/** A value to change: what's there if it may be seen, and a new one that goes one way. */
@Composable
private fun EditSheet(v: EnvVar, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(if (v.masked) "" else v.value.orEmpty()) }
    PopupSheet(v.name, onDismiss) {
        Prose(v.name, style = Lettering.banner, color = Hue.text)
        Spacer(Modifier.height(6.dp))
        if (v.masked) {
            Prose(v.value ?: stringResource(R.string.env_hidden_value), style = Lettering.codeSmall, color = Hue.textDim)
            Spacer(Modifier.height(2.dp))
            Prose(stringResource(R.string.env_new_value_body), style = Lettering.fine, color = Hue.textDim)
            Spacer(Modifier.height(8.dp))
        }
        TextInput(text, { text = it }, placeholder = stringResource(R.string.env_new_value), code = true, secret = v.masked, said = stringResource(R.string.env_new_value))
        Spacer(Modifier.height(10.dp))
        Button(stringResource(R.string.env_save), { onSave(text) }, kind = ButtonKind.Main, enabled = !v.masked || text.isNotEmpty())
    }
}

