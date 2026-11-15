@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.prudnikweb.hypernova.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.ui.mcp.AgentSettingsFailure
import com.prudnikweb.hypernova.data.AgentSettingsFile
import com.prudnikweb.hypernova.data.AgentSettingsReply
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.data.Confirm
import android.content.Context
import com.prudnikweb.hypernova.ui.components.FieldLabel
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.components.Hairline
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.LoadingLine
import com.prudnikweb.hypernova.ui.LocalConfirm
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.data.Mcp
import com.prudnikweb.hypernova.ui.mcp.McpAnnotationLines
import com.prudnikweb.hypernova.data.McpFacts
import com.prudnikweb.hypernova.data.McpFolder
import com.prudnikweb.hypernova.data.McpForm
import com.prudnikweb.hypernova.data.McpList
import com.prudnikweb.hypernova.data.McpLive
import com.prudnikweb.hypernova.data.McpLiveReply
import com.prudnikweb.hypernova.data.McpLiveTool
import com.prudnikweb.hypernova.ui.mcp.McpLiveToolSheet
import com.prudnikweb.hypernova.data.McpLogin
import com.prudnikweb.hypernova.ui.mcp.McpLoginSheet
import com.prudnikweb.hypernova.data.McpPair
import com.prudnikweb.hypernova.data.McpParam
import com.prudnikweb.hypernova.data.McpRow
import com.prudnikweb.hypernova.data.McpServer
import com.prudnikweb.hypernova.data.McpSetup
import com.prudnikweb.hypernova.data.McpThing
import com.prudnikweb.hypernova.data.McpTool
import com.prudnikweb.hypernova.ui.mcp.McpToolRow
import com.prudnikweb.hypernova.ui.components.MultiLineInput
import com.prudnikweb.hypernova.ui.components.PopupSheet
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.ScreenScaffold
import com.prudnikweb.hypernova.ui.components.Seam
import androidx.annotation.StringRes
import com.prudnikweb.hypernova.ui.components.TextInput
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.data.id
import com.prudnikweb.hypernova.data.mcpAdd
import com.prudnikweb.hypernova.data.mcpApproval
import com.prudnikweb.hypernova.data.mcpEdit
import com.prudnikweb.hypernova.data.mcpList
import com.prudnikweb.hypernova.data.mcpLive
import com.prudnikweb.hypernova.data.mcpLogin
import com.prudnikweb.hypernova.data.mcpLoginCancel
import com.prudnikweb.hypernova.data.mcpLoginFinish
import com.prudnikweb.hypernova.data.mcpLogout
import com.prudnikweb.hypernova.data.mcpReconnect
import com.prudnikweb.hypernova.data.mcpRemove
import com.prudnikweb.hypernova.data.mcpResetChoices
import com.prudnikweb.hypernova.ui.mcp.mcpScopeWord
import com.prudnikweb.hypernova.data.mcpServer
import com.prudnikweb.hypernova.ui.mcp.mcpStatusColor
import com.prudnikweb.hypernova.ui.mcp.mcpStatusWord
import com.prudnikweb.hypernova.data.mcpToggle
import com.prudnikweb.hypernova.ui.mcp.mcpToolMark
import com.prudnikweb.hypernova.data.mcpTools
import com.prudnikweb.hypernova.data.mcpUndo
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.ui.components.screenBottom
import com.prudnikweb.hypernova.ui.components.screenPadding
import com.prudnikweb.hypernova.ui.components.screenSides
import androidx.compose.ui.res.stringResource

// ─── Contract pieces shared with other files ────────────────────────────────

@Composable
internal fun mcpFolderName(f: McpFolder): String =
    if (f.id == Mcp.HOME) stringResource(R.string.mcp_home) else f.name

@Composable
internal fun McpFailure(e: Throwable?, @StringRes fallback: Int, onRetry: () -> Unit) {
    AgentSettingsFailure(e, stringResource(fallback), onRetry)
}

internal fun mcpRunCheck(
    context: Context,
    confirm: (Confirm) -> Unit,
    toast: (String) -> Unit,
    server: String,
    name: String,
    command: String?,
    go: () -> Unit,
) {
    val shown = command ?: context.getString(R.string.mcp_run_unknown)
    confirm(
        Confirm(
            title = context.getString(R.string.mcp_run_title, server),
            body = context.getString(R.string.mcp_run_body, name, shown),
            action = context.getString(R.string.mcp_run_action),
            danger = true,
            onConfirm = go,
        ),
    )
}

@Composable
internal fun SetupCard(setup: McpSetup) {
    val lines = { l: List<String> -> l.joinToString("\n") }
    val facts = listOf(
        stringResource(R.string.mcp_type) to (setup.transport?.takeIf { it.isNotBlank() } ?: stringResource(R.string.sm_other)),
        stringResource(R.string.mcp_command) to setup.command.orEmpty(),
        stringResource(R.string.mcp_args) to lines(setup.args),
        stringResource(R.string.mcp_url) to setup.url.orEmpty(),
        stringResource(R.string.mcp_env) to lines(setup.envNames),
        stringResource(R.string.mcp_headers) to lines(setup.headerNames),
        stringResource(R.string.mcp_helper) to setup.headersHelper.orEmpty(),
        stringResource(R.string.mcp_oauth_client) to setup.clientId.orEmpty(),
        stringResource(R.string.mcp_oauth_port) to (setup.callbackPort?.toString() ?: ""),
        stringResource(R.string.mcp_timeout) to (setup.timeout?.let { stringResource(R.string.mcp_timeout_ms, it) } ?: ""),
        stringResource(R.string.mcp_bearer) to setup.bearerEnv.orEmpty(),
        stringResource(R.string.mcp_cwd) to setup.cwd.orEmpty(),
        stringResource(R.string.mcp_tools_on) to lines(setup.toolsOn),
        stringResource(R.string.mcp_tools_off) to lines(setup.toolsOff),
        stringResource(R.string.mcp_startup) to (setup.startupTimeout?.let { stringResource(R.string.mcp_startup_s, it) } ?: ""),
    ).filter { it.second.isNotBlank() }
    Card(Modifier.fillMaxWidth()) {
        facts.forEachIndexed { i, (label, value) ->
            if (i > 0) Hairline(Modifier.fillMaxWidth())
            Fact(label, value)
        }
        if (setup.envNames.isNotEmpty() || setup.headerNames.isNotEmpty()) {
            SmallDim(stringResource(R.string.mcp_values_stay), Modifier.padding(bottom = 8.dp))
        }
        if (setup.hidden > 0) {
            SmallDim(pluralStringResource(R.plurals.as_hidden, setup.hidden, setup.hidden), Modifier.padding(bottom = 8.dp))
        }
    }
}

// ─── Small shared pieces ────────────────────────────────────────────────────

private fun messageOr(e: Throwable?, words: String): String = e?.message?.takeIf { it.isNotBlank() } ?: words

@Composable
private fun SmallDim(text: String, modifier: Modifier = Modifier) {
    HText(text, modifier, style = Type.small, color = HN.inkDim)
}

@Composable
private fun Trouble(text: String, modifier: Modifier = Modifier) {
    HText(text, modifier, style = Type.small, color = HN.amber)
}

@Composable
private fun McpHeading(words: String) {
    Seam(words, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
}

@Composable
private fun Loading(text: String) {
    LoadingLine(text, Modifier.padding(vertical = 8.dp))
}

@Composable
private fun <T> RowsBox(rows: List<T>, row: @Composable (T) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        rows.forEachIndexed { i, r ->
            if (i > 0) Hairline(Modifier.fillMaxWidth())
            row(r)
        }
    }
}

@Composable
private fun Fact(label: String, value: String, code: Boolean = true, color: Color = HN.ink) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 8.dp)) {
        HText(label, style = Type.small, color = HN.inkDim)
        Spacer(Modifier.height(2.dp))
        HText(value, style = if (code) Type.monoSmall else Type.body, color = color)
    }
}

@Composable
private fun McpServerRow(name: String, scope: String, how: String, status: String?, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth()
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            HText(name, style = Type.body, color = HN.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            val under = listOf(stringResource(mcpScopeWord(scope).id), how).filter { it.isNotBlank() }.joinToString(" · ")
            HText(under, style = Type.monoSmall, color = HN.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(12.dp))
        HText(stringResource(mcpStatusWord(status).id), style = Type.monoSmall, color = mcpStatusColor(status), maxLines = 1)
        Spacer(Modifier.width(8.dp))
        Icon(Glyph.Chevron, size = 12.dp, color = HN.inkDim)
    }
}

private fun LazyListScope.boxItems(key: String, heading: String, content: @Composable () -> Unit) {
    item(key = "$key-seam") { McpHeading(heading) }
    item(key = "$key-card") { content() }
}

// ─── The list ───────────────────────────────────────────────────────────────

private class LiveLink(val row: McpRow, val live: McpLive?)

@Composable
fun McpServersScreen(
    hub: Hub,
    agent: String,
    onBack: () -> Unit,
    onOpen: (name: String, scope: String, folder: String?) -> Unit,
    onAdd: () -> Unit = {},
) {
    val codex = agent == AgentSettingsReply.CODEX
    val context = LocalContext.current
    val toast = LocalToast.current
    val confirm = LocalConfirm.current
    val scope = rememberCoroutineScope()
    val version = hub.agentSettingsVersion

    var attempt by remember { mutableIntStateOf(0) }
    var list by remember { mutableStateOf<Result<McpList>?>(null) }
    var folder by remember { mutableStateOf(Mcp.HOME) }
    var live by remember { mutableStateOf<Result<McpLiveReply>?>(null) }
    var picker by remember { mutableStateOf(false) }
    var undoing by remember { mutableStateOf(false) }

    LaunchedEffect(agent, attempt, version) {
        if (list?.isFailure == true) list = null
        list = hub.mcpList(agent)
    }
    LaunchedEffect(agent, attempt, version, folder) {
        live = null
        live = hub.mcpLive(agent, folder)
    }

    fun undo(confirmed: Boolean) {
        undoing = true
        scope.launch {
            hub.mcpUndo(agent, confirmed)
                .onSuccess { toast(context.getString(R.string.as_undone, hub.mac.name)) }
                .onFailure { toast(messageOr(it, context.getString(R.string.as_edit_err))) }
            attempt++
            undoing = false
        }
    }

    val title = stringResource(if (codex) R.string.mcp_title_codex else R.string.mcp_title_claude)
    val intro = stringResource(R.string.mcp_intro, hub.mac.name)

    KitScreen {
        ScreenScaffold(sourceKey = "mcp:$agent", title = title, onBack = onBack, subtitle = hub.mac.name) { top, source ->
            LazyColumn(
                Modifier.fillMaxSize().then(source),
                contentPadding = screenPadding(top = top, bottom = screenBottom() + 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "intro") {
                    HText(intro, Modifier.padding(vertical = 4.dp), style = Type.small, color = HN.inkMuted)
                }
                val got = list
                when {
                    got == null -> item(key = "loading") { Loading(stringResource(R.string.loading)) }
                    got.isFailure -> item(key = "failure") { McpFailure(got.exceptionOrNull(), R.string.mcp_err) { attempt++ } }
                    else -> {
                        val l = got.getOrThrow()
                        item(key = "add") { Button(stringResource(R.string.mcp_add), onAdd, glyph = Glyph.Plus) }
                        l.undo?.let { u ->
                            item(key = "undo") {
                                val detail = when {
                                    undoing -> stringResource(R.string.as_saving)
                                    u.op == "add" -> stringResource(R.string.mcp_undo_add, u.name)
                                    u.op == "remove" -> stringResource(R.string.mcp_undo_remove, u.name)
                                    else -> stringResource(R.string.mcp_undo_edit, u.name)
                                }
                                ListRow(stringResource(R.string.as_undo_row), detail = detail, onClick = {
                                    if (!undoing) {
                                        if (u.needsCheck) {
                                            mcpRunCheck(context, confirm, toast, hub.mac.name, u.name, u.command) { undo(true) }
                                        } else {
                                            undo(false)
                                        }
                                    }
                                })
                            }
                        }
                        listRest(l, live, folder, codex, onOpen) { picker = true }
                    }
                }
            }
        }
        val l = list?.getOrNull()
        if (picker && l != null) {
            PopupSheet(stringResource(R.string.mcp_folder_pick), onDismiss = { picker = false }) {
                HText(stringResource(R.string.mcp_folder_pick), style = Type.title, color = HN.ink)
                Spacer(Modifier.height(8.dp))
                l.folders.forEach { f ->
                    val chosen = f.id == folder
                    val source = remember { MutableInteractionSource() }
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = chosen, interactionSource = source, indication = null, role = Role.RadioButton) {
                                folder = f.id
                                picker = false
                            }
                            .padding(vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HText(
                            mcpFolderName(f), Modifier.weight(1f), style = Type.body,
                            color = if (chosen) HN.ink else HN.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (chosen) Icon(Glyph.Check, size = 14.dp, color = HN.accent)
                    }
                }
            }
        }
    }
}

private fun LazyListScope.listRest(
    l: McpList,
    live: Result<McpLiveReply>?,
    folder: String,
    codex: Boolean,
    onOpen: (String, String, String?) -> Unit,
    openPicker: () -> Unit,
) {
    val checking = live == null
    val liveFailed = live?.isFailure == true
    val liveServers = live?.getOrNull()?.servers ?: emptyList()

    fun liveFor(r: McpRow): McpLive? =
        if (r.folder != null) {
            if (r.folder == folder) liveServers.firstOrNull { it.name == r.name && it.source == r.scope } else null
        } else {
            liveServers.firstOrNull { it.name == r.name && it.source == r.scope }
                ?: liveServers.firstOrNull { it.name == r.name && it.source == Mcp.USER }
        }

    val others = liveServers.filter { it.source != Mcp.USER && it.source != Mcp.LOCAL && it.source != Mcp.PROJECT }

    if (codex) {
        if (checking || liveFailed) {
            item(key = "checking") {
                if (checking) {
                    HText(stringResource(R.string.mcp_status_checking), style = Type.small, color = HN.inkDim)
                } else {
                    Trouble(messageOr(live?.exceptionOrNull(), stringResource(R.string.mcp_status_err)))
                }
            }
        }
    } else {
        item(key = "folder") {
            val chosenName = l.folders.firstOrNull { it.id == folder }?.let { mcpFolderName(it) } ?: stringResource(R.string.mcp_home)
            Card(Modifier.fillMaxWidth(), onClick = openPicker) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HText(stringResource(R.string.mcp_folder), Modifier.weight(1f), style = Type.body, color = HN.ink)
                        HText(
                            chosenName, Modifier.widthIn(max = 170.dp), style = Type.monoSmall, color = HN.ink,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(8.dp))
                        Icon(Glyph.Chevron, size = 12.dp, color = HN.inkDim)
                    }
                    Spacer(Modifier.height(2.dp))
                    when {
                        checking -> HText(stringResource(R.string.mcp_status_checking), style = Type.small, color = HN.inkDim)
                        liveFailed -> Trouble(messageOr(live?.exceptionOrNull(), stringResource(R.string.mcp_status_err)))
                        else -> HText(stringResource(R.string.mcp_folder_body), style = Type.small, color = HN.inkDim)
                    }
                }
            }
        }
    }

    if (l.state == AgentSettingsFile.MALFORMED || l.state == AgentSettingsFile.UNREADABLE) {
        item(key = "trouble") { Trouble(stringResource(R.string.as_mcp_trouble)) }
    }
    if (l.servers.isEmpty() && others.isEmpty() && !checking) {
        item(key = "none") {
            HText(stringResource(R.string.mcp_none), Modifier.padding(vertical = 8.dp), style = Type.body, color = HN.inkMuted)
        }
    }

    fun statusOf(r: McpRow, lv: McpLive?): String? = lv?.status ?: when {
        r.approval != null && r.approval != "approved" -> if (r.approval == "pending") Mcp.WAITING else Mcp.REJECTED
        else -> null
    }

    @Composable
    fun rowsCard(rows: List<LiveLink>) {
        RowsBox(rows) { link ->
            val r = link.row
            val how = listOfNotNull(r.transport, r.summary).filter { it.isNotBlank() }.joinToString(" · ")
            McpServerRow(r.name, r.scope, how, statusOf(r, link.live)) { onOpen(r.name, r.scope, r.folder ?: folder) }
        }
    }

    val common = l.servers.filter { it.folder == null }.map { LiveLink(it, liveFor(it)) }
    if (common.isNotEmpty()) {
        item(key = "common-seam") { McpHeading(stringResource(R.string.mcp_seam_user)) }
        item(key = "common-card") { rowsCard(common) }
    }
    val groups = l.servers.filter { it.folder != null }
        .groupBy { it.project ?: it.folder!! }
        .toList()
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.first })
    for ((groupName, rows) in groups) {
        if (rows.isEmpty()) continue
        val links = rows.map { LiveLink(it, liveFor(it)) }
        boxItems("folder-$groupName", groupName) { rowsCard(links) }
    }

    if (others.isNotEmpty()) {
        item(key = "others-seam") { McpHeading(stringResource(R.string.mcp_seam_plugin)) }
        item(key = "others") {
            RowsBox(others) { o ->
                val how = o.setup?.let { s ->
                    listOfNotNull(s.transport, s.command ?: s.url).filter { it.isNotBlank() }.joinToString(" · ")
                } ?: ""
                McpServerRow(o.name, o.source, how, o.status) { onOpen(o.name, o.source, folder) }
            }
        }
    }
    if (l.hidden > 0) {
        item(key = "hidden") { SmallDim(pluralStringResource(R.plurals.as_hidden, l.hidden, l.hidden)) }
    }
    if (l.foldersNotRead > 0) {
        item(key = "not-read") { SmallDim(pluralStringResource(R.plurals.as_mcp_not_read, l.foldersNotRead, l.foldersNotRead)) }
    }
}

// ─── One server ─────────────────────────────────────────────────────────────

@Composable
fun McpServerScreen(
    hub: Hub,
    agent: String,
    name: String,
    scope: String,
    folder: String?,
    onBack: () -> Unit,
    onEdit: () -> Unit = {},
) {
    val codex = agent == AgentSettingsReply.CODEX
    val context = LocalContext.current
    val toast = LocalToast.current
    val confirm = LocalConfirm.current
    val pageScope = rememberCoroutineScope()
    val version = hub.agentSettingsVersion

    var attempt by remember { mutableIntStateOf(0) }
    var server by remember { mutableStateOf<Result<McpServer>?>(null) }
    var live by remember { mutableStateOf<Result<McpLiveReply>?>(null) }
    var facts by remember { mutableStateOf<Result<McpFacts>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    var signIn by remember { mutableStateOf<McpLogin?>(null) }
    var openTool by remember { mutableStateOf<McpTool?>(null) }
    var openLive by remember { mutableStateOf<McpLiveTool?>(null) }

    LaunchedEffect(agent, name, scope, folder, attempt, version) {
        if (server?.isFailure == true) server = null
        live = null
        facts = null
        launch { server = hub.mcpServer(agent, name, scope, folder) }
        launch { live = hub.mcpLive(agent, folder) }
        launch { facts = hub.mcpTools(agent, name, scope, folder) }
    }

    val editErr = { context.getString(R.string.as_edit_err) }

    fun doIt(words: String?, after: () -> Unit = {}, call: suspend () -> Result<*>) {
        busy = true
        trouble = null
        pageScope.launch {
            call()
                .onSuccess {
                    if (words != null) toast(words)
                    attempt++
                    after()
                }
                .onFailure {
                    trouble = messageOr(it, editErr())
                    attempt++
                }
            busy = false
        }
    }

    fun signInNow() {
        busy = true
        trouble = null
        pageScope.launch {
            hub.mcpLogin(agent, name, folder)
                .onSuccess { l ->
                    if (l.done) {
                        l.words?.takeIf { it.isNotBlank() }?.let(toast)
                        attempt++
                    } else {
                        signIn = l
                    }
                }
                .onFailure { trouble = messageOr(it, editErr()) }
            busy = false
        }
    }

    val liveServer = live?.getOrNull()?.servers?.firstOrNull { it.name == name }

    KitScreen {
        ScreenScaffold(sourceKey = "mcp:$agent:$scope:$folder:$name", title = name, onBack = onBack, subtitle = hub.mac.name) { top, source ->
            LazyColumn(
                Modifier.fillMaxSize().then(source),
                contentPadding = screenPadding(top = top, bottom = screenBottom() + 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val got = server
                when {
                    got == null -> item(key = "loading") { Loading(stringResource(R.string.loading)) }
                    got.isFailure -> item(key = "failure") { McpFailure(got.exceptionOrNull(), R.string.mcp_err) { attempt++ } }
                    else -> {
                        val s = got.getOrThrow()
                        item(key = "where-seam") { McpHeading(stringResource(R.string.mcp_seam_where)) }
                        item(key = "where") { WhereBox(s) }
                        item(key = "status-seam") { McpHeading(stringResource(R.string.mcp_seam_status)) }
                        item(key = "status") { StatusCard(live, liveServer) }
                        item(key = "actions") {
                            Actions(
                                s = s, codex = codex, status = liveServer?.status, busy = busy, trouble = trouble,
                                onApprove = { approved ->
                                    if (approved) {
                                        mcpRunCheck(context, confirm, toast, hub.mac.name, name, commandLine(s.setup)) {
                                            doIt(context.getString(R.string.mcp_approved)) { hub.mcpApproval(agent, name, folder, true) }
                                        }
                                    } else {
                                        doIt(context.getString(R.string.mcp_rejected)) { hub.mcpApproval(agent, name, folder, false) }
                                    }
                                },
                                onToggle = { on ->
                                    doIt(context.getString(if (on) R.string.mcp_turned_on else R.string.mcp_turned_off)) {
                                        hub.mcpToggle(agent, name, folder, on)
                                    }
                                },
                                onReconnect = { doIt(context.getString(R.string.mcp_reconnected)) { hub.mcpReconnect(agent, name, folder) } },
                                onSignIn = { signInNow() },
                                onSignOut = { doIt(context.getString(R.string.mcp_signed_out)) { hub.mcpLogout(agent, name, folder) } },
                                onReset = {
                                    confirm(
                                        Confirm(
                                            context.getString(R.string.mcp_reset_title), context.getString(R.string.mcp_reset_body),
                                            context.getString(R.string.mcp_reset_action), danger = false,
                                        ) { doIt(null) { hub.mcpResetChoices(agent, folder) } },
                                    )
                                },
                                onEdit = onEdit,
                                onRemove = {
                                    confirm(
                                        Confirm(
                                            context.getString(R.string.mcp_remove_title, name), context.getString(R.string.mcp_remove_body),
                                            context.getString(R.string.mcp_remove_action), danger = true,
                                        ) { doIt(context.getString(R.string.mcp_removed, hub.mac.name), after = onBack) { hub.mcpRemove(s) } },
                                    )
                                },
                            )
                        }
                        item(key = "setup-seam") { McpHeading(stringResource(R.string.mcp_seam_setup)) }
                        item(key = "setup") { SetupCard(s.setup) }
                        item(key = "tools-seam") { McpHeading(stringResource(R.string.mcp_seam_tools)) }
                        item(key = "tools") { ToolsCard(facts, liveServer, { openTool = it }, { openLive = it }) }
                        facts?.getOrNull()?.let { f ->
                            f.instructions?.takeIf { it.isNotBlank() }?.let { words ->
                                item(key = "instructions-seam") { McpHeading(stringResource(R.string.mcp_seam_instructions)) }
                                item(key = "instructions") {
                                    Card(Modifier.fillMaxWidth()) { HText(words, style = Type.small, color = HN.inkMuted) }
                                }
                            }
                            if (f.prompts.isNotEmpty()) {
                                item(key = "prompts-seam") { McpHeading(stringResource(R.string.mcp_seam_prompts)) }
                                item(key = "prompts") { RowsBox(f.prompts) { Thing(it) } }
                            }
                            if (f.resources.isNotEmpty()) {
                                item(key = "resources-seam") { McpHeading(stringResource(R.string.mcp_seam_resources)) }
                                item(key = "resources") { RowsBox(f.resources) { Thing(it) } }
                            }
                        }
                    }
                }
            }
        }
        signIn?.let { l ->
            McpLoginSheet(
                l,
                onCancel = {
                    signIn = null
                    l.login?.let { id -> pageScope.launch { hub.mcpLoginCancel(agent, id) } }
                },
                onFinish = { address, done ->
                    pageScope.launch {
                        hub.mcpLoginFinish(agent, l.login ?: "", address)
                            .onSuccess {
                                signIn = null
                                toast(context.getString(R.string.mcp_signed_in))
                                attempt++
                                done(null)
                            }
                            .onFailure { done(messageOr(it, editErr())) }
                    }
                },
            )
        }
        openTool?.let { t -> ToolSheet(t) { openTool = null } }
        openLive?.let { t -> McpLiveToolSheet(t, stringResource(R.string.mcp_why_names)) { openLive = null } }
    }
}

private fun commandLine(setup: McpSetup): String? =
    setup.command?.takeIf { it.isNotBlank() }?.let { (listOf(it) + setup.args).joinToString(" ") } ?: setup.url

@Composable
private fun WhereBox(s: McpServer) {
    val place = s.project ?: stringResource(R.string.mcp_home)
    val words = when (s.scope) {
        Mcp.USER -> stringResource(R.string.mcp_scope_user_body)
        Mcp.LOCAL -> stringResource(R.string.mcp_scope_local_body, place)
        Mcp.PROJECT -> stringResource(R.string.mcp_scope_project_body, place)
        Mcp.SETTINGS -> stringResource(R.string.mcp_scope_settings_body)
        "managed", "enterprise" -> stringResource(R.string.mcp_scope_managed_body)
        "claudeai" -> stringResource(R.string.mcp_scope_claudeai_body)
        else -> stringResource(R.string.mcp_scope_plugin_body)
    }
    val facts = buildList {
        add(Triple(stringResource(R.string.mcp_scope), words, false))
        s.where?.takeIf { it.isNotBlank() }?.let { add(Triple(stringResource(R.string.mcp_file), it, true)) }
    }
    RowsBox(facts) { (label, value, code) -> Fact(label, value, code) }
}

@Composable
private fun StatusCard(live: Result<McpLiveReply>?, liveServer: McpLive?) {
    Card(Modifier.fillMaxWidth()) {
        Column {
            when {
                live == null -> LoadingLine(stringResource(R.string.mcp_status_checking))
                live.isFailure -> Trouble(messageOr(live.exceptionOrNull(), stringResource(R.string.mcp_status_err)))
                else -> {
                    val status = liveServer?.status
                    HText(stringResource(mcpStatusWord(status).id), style = Type.body, color = mcpStatusColor(status))
                    liveServer?.serverName?.let { sn ->
                        HText(
                            listOfNotNull(sn, liveServer.version).joinToString(" "), Modifier.padding(top = 2.dp),
                            style = Type.monoSmall, color = HN.inkMuted,
                        )
                    }
                    liveServer?.error?.let { Trouble(it, Modifier.padding(top = 4.dp)) }
                }
            }
        }
    }
}

@Composable
private fun Actions(
    s: McpServer,
    codex: Boolean,
    status: String?,
    busy: Boolean,
    trouble: String?,
    onApprove: (Boolean) -> Unit,
    onToggle: (Boolean) -> Unit,
    onReconnect: () -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onReset: () -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    val waiting = status == Mcp.WAITING || status == Mcp.REJECTED || s.approval == "pending" || s.approval == "rejected"
    val hasAddress = s.setup.transport == Mcp.HTTP || s.setup.transport == Mcp.SSE
    val canSignIn = hasAddress && if (s.agent == AgentSettingsReply.CODEX) {
        s.authStatus == Mcp.CODEX_OAUTH || s.authStatus == Mcp.CODEX_SIGNED_OUT || status == Mcp.NEEDS_AUTH
    } else {
        s.setup.headerNames.none { it.equals("Authorization", ignoreCase = true) }
    }
    val on = !busy
    Column {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (s.scope == Mcp.PROJECT && waiting) {
                Button(stringResource(R.string.mcp_approve), { onApprove(true) }, kind = ButtonKind.Main, enabled = on)
                if (s.approval != "rejected") Button(stringResource(R.string.mcp_reject), { onApprove(false) }, enabled = on)
            }
            if (!waiting && status != null) {
                if (status == Mcp.DISABLED) {
                    Button(stringResource(R.string.mcp_enable), { onToggle(true) }, kind = ButtonKind.Main, enabled = on)
                } else {
                    Button(stringResource(R.string.mcp_disable), { onToggle(false) }, enabled = on)
                    Button(stringResource(R.string.mcp_reconnect), onReconnect, enabled = on)
                }
            }
            if (canSignIn) {
                if (status == Mcp.NEEDS_AUTH) {
                    Button(stringResource(R.string.mcp_sign_in), onSignIn, kind = ButtonKind.Main, enabled = on)
                } else {
                    Button(stringResource(R.string.mcp_sign_in_again), onSignIn, kind = ButtonKind.Outline, enabled = on)
                    Button(stringResource(R.string.mcp_sign_out), onSignOut, kind = ButtonKind.Quiet, enabled = on)
                }
            }
            if (s.scope == Mcp.PROJECT) {
                Button(stringResource(R.string.mcp_reset), onReset, kind = ButtonKind.Quiet, enabled = on)
            }
            if (s.editable) {
                Button(stringResource(R.string.mcp_edit), onEdit, enabled = on, glyph = Glyph.Pencil)
                Button(stringResource(R.string.mcp_remove), onRemove, kind = ButtonKind.Danger, enabled = on)
            }
        }
        if (busy) LoadingLine(stringResource(R.string.as_saving), Modifier.padding(top = 8.dp))
        trouble?.let { Trouble(it, Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(6.dp))
        SmallDim(stringResource(if (codex) R.string.mcp_actions_note_codex else R.string.mcp_actions_note))
    }
}

@Composable
private fun ToolsCard(facts: Result<McpFacts>?, liveServer: McpLive?, onTool: (McpTool) -> Unit, onLive: (McpLiveTool) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column {
            val f = facts?.getOrNull()
            when {
                facts == null -> Loading(stringResource(R.string.mcp_tools_asking))
                f != null && f.tools.isNotEmpty() -> {
                    f.tools.forEachIndexed { i, t ->
                        if (i > 0) Hairline(Modifier.fillMaxWidth())
                        McpToolRow(t.name, t.description, mcpToolMark(t.readOnly, t.destructive)) { onTool(t) }
                    }
                    if (f.moreTools > 0) {
                        SmallDim(pluralStringResource(R.plurals.mcp_more_tools, f.moreTools, f.moreTools), Modifier.padding(vertical = 8.dp))
                    }
                }
                else -> {
                    val liveTools = liveServer?.tools.orEmpty()
                    liveTools.forEachIndexed { i, t ->
                        if (i > 0) Hairline(Modifier.fillMaxWidth())
                        McpToolRow(t.name, null, mcpToolMark(if (t.readOnly) true else null, if (t.destructive) true else null)) { onLive(t) }
                    }
                    val failed = facts.isFailure
                    val whyNot = f?.whyNot
                    val why = if (whyNot == "needs_auth" && liveServer?.status == Mcp.CONNECTED) "no_direct" else whyNot
                    if (why != null || failed) {
                        SmallDim(stringResource(whyWords(why)), Modifier.padding(vertical = 8.dp))
                    } else if (liveTools.isEmpty()) {
                        SmallDim(stringResource(R.string.mcp_no_tools), Modifier.padding(vertical = 8.dp))
                    }
                }
            }
        }
    }
}

private fun whyWords(why: String?): Int = when (why) {
    "approval" -> R.string.mcp_why_approval
    "disabled" -> R.string.mcp_why_disabled
    "needs_auth" -> R.string.mcp_why_auth
    "too_slow" -> R.string.mcp_why_slow
    "failed" -> R.string.mcp_why_failed
    else -> R.string.mcp_why_names
}

@Composable
private fun Thing(t: McpThing) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 8.dp)) {
        val head = if (t.args.isNotEmpty()) "${t.name} (${t.args.joinToString(", ")})" else t.name
        HText(head, style = Type.monoSmall, color = HN.ink)
        t.description?.let { HText(it, Modifier.padding(top = 2.dp), style = Type.small, color = HN.inkMuted) }
        t.uri?.let { HText(it, Modifier.padding(top = 2.dp), style = Type.monoSmall, color = HN.inkDim) }
    }
}

@Composable
private fun ToolSheet(t: McpTool, onClose: () -> Unit) {
    var schemaShown by remember(t) { mutableStateOf(false) }
    PopupSheet(t.name, onClose) {
        HText(t.name, style = Type.title, color = HN.ink)
        t.title?.takeIf { it.isNotBlank() && it != t.name }?.let { HText(it, style = Type.small, color = HN.inkMuted) }
        t.description?.let { HText(it, Modifier.padding(top = 8.dp), style = Type.body, color = HN.inkMuted) }
        McpAnnotationLines(t.readOnly, t.destructive, t.idempotent, t.openWorld)
        Spacer(Modifier.height(12.dp))
        HText(consoleCase(stringResource(R.string.mcp_params)), style = Type.label, color = HN.inkDim)
        if (t.params.isEmpty()) {
            SmallDim(stringResource(R.string.mcp_params_none), Modifier.padding(top = 4.dp))
        } else {
            t.params.forEachIndexed { i, p ->
                if (i > 0) Hairline(Modifier.fillMaxWidth())
                Param(p)
            }
        }
        t.schema?.let { schema ->
            Spacer(Modifier.height(8.dp))
            Button(
                stringResource(if (schemaShown) R.string.mcp_schema_hide else R.string.mcp_schema_show),
                { schemaShown = !schemaShown }, kind = ButtonKind.Quiet,
            )
            if (schemaShown) HText(schema, Modifier.padding(top = 6.dp), style = Type.monoSmall, color = HN.inkMuted)
        }
    }
}

@Composable
private fun Param(p: McpParam) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HText(p.name, Modifier.weight(1f), style = Type.monoSmall, color = HN.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(10.dp))
            val need = stringResource(if (p.required) R.string.mcp_param_required else R.string.mcp_param_optional)
            HText(
                listOf(p.type, need).filter { it.isNotBlank() }.joinToString(" · "),
                style = Type.small, color = if (p.required) HN.ink else HN.inkDim, maxLines = 1,
            )
        }
        p.description?.let { HText(it, Modifier.padding(top = 2.dp), style = Type.small, color = HN.inkMuted) }
        p.default?.let {
            HText(stringResource(R.string.mcp_param_default, it), Modifier.padding(top = 2.dp), style = Type.monoSmall, color = HN.inkDim)
        }
        if (p.choices.isNotEmpty()) {
            HText(p.choices.joinToString(" · "), Modifier.padding(top = 2.dp), style = Type.monoSmall, color = HN.inkDim)
        }
    }
}

// ─── The form ───────────────────────────────────────────────────────────────

private data class EditPair(val name: String, val value: String, val kept: Boolean)

@Composable
fun McpEditScreen(hub: Hub, agent: String, name: String?, scope: String?, folder: String?, onBack: () -> Unit) {
    val codex = agent == AgentSettingsReply.CODEX
    val changing = name != null
    val context = LocalContext.current
    val toast = LocalToast.current
    val confirm = LocalConfirm.current
    val formScope = rememberCoroutineScope()

    var serverName by remember { mutableStateOf(name ?: "") }
    var where by remember { mutableStateOf(scope ?: Mcp.USER) }
    var theFolder by remember { mutableStateOf(folder) }
    var transport by remember { mutableStateOf(Mcp.STDIO) }
    var command by remember { mutableStateOf("") }
    var argsText by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var env by remember { mutableStateOf<List<EditPair>>(emptyList()) }
    var headers by remember { mutableStateOf<List<EditPair>>(emptyList()) }
    var clientId by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var bearer by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }

    var folders by remember { mutableStateOf<List<McpFolder>>(emptyList()) }
    var loaded by remember { mutableStateOf<McpServer?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<Throwable?>(null) }

    LaunchedEffect(agent, name, scope, folder) {
        hub.mcpList(agent).onSuccess { folders = it.folders }
        if (name != null) {
            hub.mcpServer(agent, name, scope ?: Mcp.USER, folder)
                .onSuccess { s ->
                    val setup = s.setup
                    transport = setup.transport ?: Mcp.STDIO
                    command = setup.command.orEmpty()
                    argsText = setup.args.joinToString("\n")
                    url = setup.url.orEmpty()
                    env = setup.envNames.map { EditPair(it, "", true) }
                    headers = setup.headerNames.map { EditPair(it, "", true) }
                    clientId = setup.clientId.orEmpty()
                    port = setup.callbackPort?.toString() ?: ""
                    bearer = setup.bearerEnv.orEmpty()
                    loaded = s
                }
                .onFailure {
                    loadError = it
                    loadFailed = true
                }
        }
    }

    val stdio = transport == Mcp.STDIO
    val args = argsText.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val folderChosen = theFolder != null && theFolder != Mcp.HOME
    val ready = serverName.trim().isNotBlank() &&
        (if (stdio) command.isNotBlank() else url.isNotBlank()) &&
        (changing || where == Mcp.USER || folderChosen) &&
        !saving

    fun runsSomething(): Boolean {
        if (!stdio) return false
        val l = loaded ?: return true
        return (l.setup.transport ?: Mcp.STDIO) != Mcp.STDIO ||
            l.setup.command != command.trim() ||
            l.setup.args != args ||
            env.any { !it.kept } ||
            env.map { it.name } != l.setup.envNames
    }

    fun form(confirmed: Boolean) = McpForm(
        agent = agent,
        scope = where,
        folder = if (where == Mcp.USER) null else theFolder,
        name = serverName.trim(),
        transport = transport,
        command = command.trim(),
        args = args,
        url = url.trim(),
        env = env.map { McpPair(it.name.trim(), if (it.kept) null else it.value) },
        headers = headers.map { McpPair(it.name.trim(), if (it.kept) null else it.value) },
        clientId = clientId.trim().ifEmpty { null },
        callbackPort = port.trim().toIntOrNull(),
        clientSecret = secret.ifEmpty { null },
        confirmRun = confirmed,
        expected = loaded?.hash,
        bearerEnv = bearer.trim().ifEmpty { null },
    )

    fun send(confirmed: Boolean) {
        val f = form(confirmed)
        saving = true
        trouble = null
        formScope.launch {
            (if (changing) hub.mcpEdit(f) else hub.mcpAdd(f))
                .onSuccess {
                    toast(context.getString(R.string.as_saved, hub.mac.name))
                    onBack()
                }
                .onFailure { trouble = messageOr(it, context.getString(R.string.as_edit_err)) }
            saving = false
        }
    }

    fun save() {
        if (runsSomething()) {
            mcpRunCheck(context, confirm, toast, hub.mac.name, serverName.trim(), (listOf(command.trim()) + args).joinToString(" ")) { send(true) }
        } else {
            send(false)
        }
    }

    val title = stringResource(if (changing) R.string.mcp_edit_title else R.string.mcp_add_title)
    KitScreen {
        ScreenScaffold(
            sourceKey = "mcp-edit:$agent:$scope:$folder:$name", title = title, onBack = onBack, subtitle = hub.mac.name,
        ) { top, source ->
            Column(
                Modifier.fillMaxSize().then(source).verticalScroll(rememberScrollState())
                    .padding(top = top, bottom = screenBottom() + 32.dp).screenSides(),
            ) {
                if (loadFailed) {
                    McpFailure(loadError, R.string.mcp_err, onBack)
                    return@Column
                }
                FieldLabel(stringResource(R.string.mcp_f_name))
                if (changing) {
                    HText(serverName, Modifier.padding(vertical = 6.dp), style = Type.mono, color = HN.ink)
                } else {
                    TextInput(
                        serverName, { serverName = it }, Modifier.fillMaxWidth(),
                        placeholder = "my-server", code = true, said = stringResource(R.string.mcp_f_name),
                    )
                }
                if (!codex && !changing) {
                    McpFieldLabel(stringResource(R.string.mcp_f_where))
                    Choices(
                        listOf(
                            Mcp.USER to stringResource(R.string.mcp_f_global),
                            Mcp.PROJECT to stringResource(R.string.mcp_f_project),
                            Mcp.LOCAL to stringResource(R.string.mcp_f_local),
                        ),
                        where,
                    ) { where = it }
                    val body = when (where) {
                        Mcp.USER -> R.string.mcp_f_global_body
                        Mcp.PROJECT -> R.string.mcp_f_project_body
                        else -> R.string.mcp_f_local_body
                    }
                    SmallDim(stringResource(body), Modifier.padding(top = 4.dp))
                    if (where != Mcp.USER) {
                        McpFieldLabel(stringResource(R.string.mcp_f_folder))
                        val choosable = folders.filter { it.id != Mcp.HOME }
                        if (choosable.isEmpty()) {
                            Trouble(stringResource(R.string.mcp_f_no_folders))
                        } else {
                            Choices(choosable.map { it.id to it.name }, theFolder) { theFolder = it }
                        }
                    }
                }
                McpFieldLabel(stringResource(R.string.mcp_f_type))
                Choices(
                    buildList {
                        add(Mcp.STDIO to "stdio")
                        add(Mcp.HTTP to "HTTP")
                        if (!codex) add(Mcp.SSE to "SSE")
                    },
                    transport,
                ) { transport = it }
                if (stdio) {
                    McpFieldLabel(stringResource(R.string.mcp_command))
                    TextInput(
                        command, { command = it }, Modifier.fillMaxWidth(),
                        placeholder = "npx", code = true, said = stringResource(R.string.mcp_command),
                    )
                    McpFieldLabel(stringResource(R.string.mcp_f_args))
                    MultiLineInput(
                        argsText, { argsText = it }, Modifier.fillMaxWidth(),
                        placeholder = "-y\n@acme/mcp", code = true, minLines = 2, said = stringResource(R.string.mcp_args),
                    )
                    PairsEditor(stringResource(R.string.mcp_env), env) { env = it }
                } else {
                    McpFieldLabel(stringResource(R.string.mcp_url))
                    TextInput(
                        url, { url = it }, Modifier.fillMaxWidth(),
                        placeholder = "https://mcp.example.com/mcp", code = true, said = stringResource(R.string.mcp_url),
                    )
                    PairsEditor(stringResource(R.string.mcp_headers), headers) { headers = it }
                    if (codex) {
                        McpFieldLabel(stringResource(R.string.mcp_bearer))
                        TextInput(
                            bearer, { bearer = it }, Modifier.fillMaxWidth(),
                            placeholder = "MY_API_TOKEN", code = true, said = stringResource(R.string.mcp_bearer),
                        )
                        SmallDim(stringResource(R.string.mcp_f_codex_note), Modifier.padding(top = 4.dp))
                    } else {
                        McpFieldLabel(stringResource(R.string.mcp_f_oauth))
                        val clientWords = stringResource(R.string.mcp_oauth_client)
                        TextInput(clientId, { clientId = it }, Modifier.fillMaxWidth(), placeholder = clientWords, code = true, said = clientWords)
                        Spacer(Modifier.height(4.dp))
                        val portWords = stringResource(R.string.mcp_oauth_port)
                        TextInput(port, { port = it }, Modifier.fillMaxWidth(), placeholder = portWords, code = true, said = portWords)
                        Spacer(Modifier.height(4.dp))
                        val secretWords = stringResource(R.string.mcp_f_client_secret)
                        TextInput(secret, { secret = it }, Modifier.fillMaxWidth(), placeholder = secretWords, secret = true, said = secretWords)
                    }
                }
                SmallDim(stringResource(R.string.mcp_f_secrets_note, hub.mac.name), Modifier.padding(top = 10.dp))
                trouble?.let { Trouble(it, Modifier.padding(top = 8.dp)) }
                Spacer(Modifier.height(14.dp))
                Button(stringResource(R.string.mcp_f_save), { save() }, kind = ButtonKind.Main, enabled = ready)
            }
        }
    }
}

@Composable
private fun McpFieldLabel(words: String) {
    FieldLabel(words, Modifier.padding(top = 10.dp))
}

@Composable
private fun <T> Choices(options: List<Pair<T, String>>, chosen: T?, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (value, words) ->
            Button(words, { onPick(value) }, kind = if (value == chosen) ButtonKind.Main else ButtonKind.Quiet)
        }
    }
}

@Composable
private fun PairsEditor(title: String, pairs: List<EditPair>, onChange: (List<EditPair>) -> Unit) {
    fun set(i: Int, p: EditPair) = onChange(pairs.toMutableList().also { it[i] = p })
    fun drop(i: Int) = onChange(pairs.toMutableList().also { it.removeAt(i) })
    McpFieldLabel(title)
    val nameWords = stringResource(R.string.mcp_pair_name)
    val valueWords = stringResource(R.string.mcp_pair_value)
    pairs.forEachIndexed { i, p ->
        Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            if (p.kept) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HText(p.name, Modifier.weight(1f), style = Type.monoSmall, color = HN.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(8.dp))
                    HText(stringResource(R.string.mcp_value_kept), style = Type.small, color = HN.inkDim, maxLines = 1)
                }
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(stringResource(R.string.mcp_value_replace), { set(i, EditPair(p.name, "", false)) }, kind = ButtonKind.Quiet)
                    Button(stringResource(R.string.mcp_value_remove), { drop(i) }, kind = ButtonKind.Quiet)
                }
            } else {
                TextInput(
                    p.name, { set(i, p.copy(name = it, kept = false)) }, Modifier.fillMaxWidth(),
                    placeholder = nameWords, code = true, said = nameWords,
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextInput(
                        p.value, { set(i, p.copy(value = it, kept = false)) }, Modifier.weight(1f),
                        placeholder = valueWords, secret = true, said = valueWords,
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(stringResource(R.string.mcp_value_remove), { drop(i) }, kind = ButtonKind.Quiet)
                }
            }
        }
    }
    Button(
        stringResource(R.string.mcp_pair_add), { onChange(pairs + EditPair("", "", false)) }, Modifier.padding(top = 6.dp),
        kind = ButtonKind.Quiet, glyph = Glyph.Plus,
    )
}
