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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.AgentSettingsReply
import com.prudnikweb.hypernova.data.AvailablePlugin
import com.prudnikweb.hypernova.data.AvailableReply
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
import com.prudnikweb.hypernova.ui.components.LoadingLine
import com.prudnikweb.hypernova.ui.LocalConfirm
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.data.Marketplace
import com.prudnikweb.hypernova.data.Mcp
import com.prudnikweb.hypernova.data.McpFolder
import com.prudnikweb.hypernova.data.PluginChange
import com.prudnikweb.hypernova.data.PluginDetail
import com.prudnikweb.hypernova.data.PluginOption
import com.prudnikweb.hypernova.data.PluginRow
import com.prudnikweb.hypernova.data.PluginsReply
import com.prudnikweb.hypernova.ui.components.PopupSheet
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.ScreenScaffold
import com.prudnikweb.hypernova.ui.components.Seam
import com.prudnikweb.hypernova.ui.components.TextInput
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.data.id
import com.prudnikweb.hypernova.data.marketplaceAdd
import com.prudnikweb.hypernova.data.marketplaceRemove
import com.prudnikweb.hypernova.data.marketplaceUpdate
import com.prudnikweb.hypernova.ui.mcp.mcpScopeWord
import com.prudnikweb.hypernova.data.pluginConfigure
import com.prudnikweb.hypernova.data.pluginDetail
import com.prudnikweb.hypernova.data.pluginInstall
import com.prudnikweb.hypernova.data.pluginToggle
import com.prudnikweb.hypernova.data.pluginUninstall
import com.prudnikweb.hypernova.data.pluginUpdate
import com.prudnikweb.hypernova.data.plugins
import com.prudnikweb.hypernova.data.pluginsAvailable
import com.prudnikweb.hypernova.ui.components.screenBottom
import com.prudnikweb.hypernova.ui.components.screenPadding
import androidx.compose.ui.res.stringResource

// ─── Shared ─────────────────────────────────────────────────────────────────

internal fun codeCheck(context: Context, confirm: (Confirm) -> Unit, toast: (String) -> Unit, server: String, what: String, body: String, go: () -> Unit) {
    confirm(
        Confirm(
            title = context.getString(R.string.pl_run_title, server),
            body = body,
            action = context.getString(R.string.pl_run_action),
            danger = true,
            onConfirm = go,
        ),
    )
}

@Composable
internal fun FolderCard(name: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HText(stringResource(R.string.mcp_folder), Modifier.weight(1f), style = Type.body, color = HN.ink)
            HText(name, style = Type.monoSmall, color = HN.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(8.dp))
            Icon(Glyph.Chevron, size = 12.dp, color = HN.inkDim)
        }
    }
}

@Composable
internal fun FolderSheet(folders: List<McpFolder>, chosen: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    PopupSheet(stringResource(R.string.mcp_folder_pick), onDismiss) {
        HText(stringResource(R.string.mcp_folder_pick), style = Type.title, color = HN.ink)
        Spacer(Modifier.height(8.dp))
        for (f in folders) {
            val picked = f.id == chosen
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(
                        selected = picked,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.RadioButton,
                    ) { onPick(f.id) }
                    .padding(vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HText(
                    mcpFolderName(f),
                    Modifier.weight(1f),
                    style = Type.body,
                    color = if (picked) HN.ink else HN.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (picked) Icon(Glyph.Check, size = 14.dp, color = HN.accent)
            }
        }
    }
}

private fun plainName(id: String): String = id.substringBefore('@')

private fun marketOf(id: String): String? = if ('@' in id) id.substringAfter('@').ifEmpty { null } else null

private fun messageOr(e: Throwable?, fallback: String): String = e?.message?.takeIf { it.isNotBlank() } ?: fallback

private fun dotJoin(vararg parts: String?): String = parts.filterNot { it.isNullOrBlank() }.joinToString(" · ")

@Composable
private fun PluginFrame(sourceKey: String, title: String, server: String, onBack: () -> Unit, items: LazyListScope.() -> Unit) {
    KitScreen {
        ScreenScaffold(sourceKey = sourceKey, title = title, subtitle = server, onBack = onBack) { top, source ->
            LazyColumn(
                Modifier.fillMaxSize().then(source),
                contentPadding = screenPadding(top = top, bottom = screenBottom() + 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = items,
            )
        }
    }
}

private fun LazyListScope.seam(key: String, words: Int) {
    item(key) { Seam(stringResource(words), modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)) }
}

private fun LazyListScope.trouble(trouble: String?) {
    if (trouble != null) item("trouble") { HText(trouble, style = Type.small, color = HN.amber) }
}

private fun LazyListScope.busy(busy: Boolean) {
    if (busy) item("busy") { LoadingLine(stringResource(R.string.as_saving)) }
}

private fun LazyListScope.loading() {
    item("loading") { LoadingLine(stringResource(R.string.loading), Modifier.padding(vertical = 8.dp)) }
}

private fun LazyListScope.failure(e: Throwable?, retry: () -> Unit) {
    item("failure") { McpFailure(e, R.string.pl_err, retry) }
}

private fun LazyListScope.note() {
    item("note") { Dim(stringResource(R.string.pl_note)) }
}

@Composable
private fun Dim(words: String, modifier: Modifier = Modifier) {
    HText(words, modifier, style = Type.small, color = HN.inkDim)
}

/**
 * Runs a change: busy, trouble cleared, then [done] or the trouble, then not busy.
 * An answer that came back is never a failure, whatever its `ok` says; only a failed call is.
 */
private class Doer(
    val scope: CoroutineScope,
    val context: Context,
    val setBusy: (Boolean) -> Unit,
    val setTrouble: (String?) -> Unit,
) {
    fun run(work: suspend () -> Result<PluginChange>, done: (PluginChange) -> Unit) {
        setBusy(true)
        setTrouble(null)
        scope.launch {
            try {
                work().fold(
                    { done(it) },
                    { setTrouble(messageOr(it, context.getString(R.string.as_edit_err))) },
                )
            } finally {
                setBusy(false)
            }
        }
    }
}

// ─── The list ───────────────────────────────────────────────────────────────

@Composable
fun PluginsScreen(hub: Hub, agent: String, onBack: () -> Unit, onOpen: (id: String, scope: String, folder: String?, enabled: Boolean) -> Unit, onBrowse: (folder: String?) -> Unit) {
    val codex = agent == AgentSettingsReply.CODEX
    val context = LocalContext.current
    val toast = LocalToast.current
    val confirm = LocalConfirm.current
    val scope = rememberCoroutineScope()
    val server = hub.mac.name

    var folder by remember { mutableStateOf(Mcp.HOME) }
    var picker by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<Result<PluginsReply>?>(null) }

    val readFolder = if (codex) null else folder
    val version = hub.agentSettingsVersion
    LaunchedEffect(attempt, readFolder, version) {
        if (data?.isFailure == true) data = null
        data = hub.plugins(agent, readFolder)
    }

    val doer = remember(scope, context) { Doer(scope, context, { busy = it }, { trouble = it }) }
    fun work(w: suspend () -> Result<PluginChange>) = doer.run(w) { c ->
        toast(c.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.pl_done))
        attempt++
    }

    fun updateMarket(name: String?) {
        if (!codex) {
            work { hub.marketplaceUpdate(agent, name, readFolder) }
        } else {
            val what = name ?: context.getString(R.string.pl_market_every)
            codeCheck(context, confirm, toast, server, what, context.getString(R.string.pl_run_market_update, what)) {
                work { hub.marketplaceUpdate(agent, name, null) }
            }
        }
    }

    val title = stringResource(if (codex) R.string.pl_title_codex else R.string.pl_title_claude)
    PluginFrame("plugins:$agent", title, server, onBack) {
        val d = data
        when {
            d == null -> loading()
            d.isFailure -> failure(d.exceptionOrNull()) { attempt++ }
            else -> {
                val reply = d.getOrThrow()
                if (!codex) item("folder") {
                    val f = reply.folders.firstOrNull { it.id == folder }
                    FolderCard(if (f != null) mcpFolderName(f) else stringResource(R.string.mcp_home)) { picker = true }
                }
                item("actions") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(stringResource(R.string.pl_browse), { onBrowse(readFolder) }, glyph = Glyph.Plus)
                        Button(stringResource(R.string.pl_market_add), { adding = true }, kind = ButtonKind.Quiet)
                    }
                }
                trouble(trouble)
                busy(busy)
                seam("installed-seam", R.string.pl_seam_installed)
                item("installed") {
                    Card(Modifier.fillMaxWidth()) {
                        Column {
                            if (reply.plugins.isEmpty()) {
                                Dim(stringResource(R.string.pl_none), Modifier.padding(vertical = 10.dp))
                            } else {
                                reply.plugins.forEachIndexed { i, p ->
                                    if (i > 0) Hairline(Modifier.fillMaxWidth())
                                    PluginRowView(p) { onOpen(p.id, p.scope, readFolder, p.enabled) }
                                }
                            }
                        }
                    }
                }
                seam("markets-seam", R.string.pl_seam_markets)
                item("markets") {
                    Card(Modifier.fillMaxWidth()) {
                        Column {
                            if (reply.marketplaces.isEmpty()) {
                                Dim(stringResource(R.string.pl_no_markets), Modifier.padding(vertical = 10.dp))
                            } else {
                                reply.marketplaces.forEachIndexed { i, m ->
                                    if (i > 0) Hairline(Modifier.fillMaxWidth())
                                    MarketRow(
                                        m,
                                        onUpdate = { updateMarket(m.name) },
                                        onRemove = {
                                            confirm(
                                                Confirm(
                                                    context.getString(R.string.pl_market_remove_title, m.name),
                                                    context.getString(R.string.pl_market_remove_body),
                                                    context.getString(R.string.pl_market_remove),
                                                    danger = true,
                                                ) { work { hub.marketplaceRemove(agent, m.name, readFolder) } },
                                            )
                                        },
                                    )
                                }
                                if (reply.marketplaces.size > 1) {
                                    Button(
                                        stringResource(R.string.pl_market_update_all),
                                        { updateMarket(null) },
                                        Modifier.padding(vertical = 8.dp),
                                        kind = ButtonKind.Quiet,
                                    )
                                }
                            }
                        }
                    }
                }
                note()
            }
        }
    }

    if (picker) {
        FolderSheet(data?.getOrNull()?.folders ?: emptyList(), folder, { picker = false }) {
            folder = it
            picker = false
        }
    }
    if (adding) {
        PopupSheet(stringResource(R.string.pl_market_add), { adding = false }) {
            HText(stringResource(R.string.pl_market_add), style = Type.title, color = HN.ink)
            Spacer(Modifier.height(4.dp))
            HText(stringResource(R.string.pl_market_add_body), style = Type.small, color = HN.inkMuted)
            Spacer(Modifier.height(10.dp))
            TextInput(source, { source = it }, placeholder = "owner/repo", code = true, said = stringResource(R.string.pl_market_source))
            Spacer(Modifier.height(10.dp))
            Button(
                stringResource(R.string.pl_market_add),
                {
                    val what = source.trim()
                    adding = false
                    codeCheck(context, confirm, toast, server, what, context.getString(R.string.pl_run_market, what)) {
                        source = ""
                        work { hub.marketplaceAdd(agent, what, Mcp.USER, null) }
                    }
                },
                kind = ButtonKind.Main,
                enabled = source.isNotBlank(),
            )
        }
    }
}

@Composable
private fun PluginRowView(p: PluginRow, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            HText(p.name, style = Type.body, color = HN.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            HText(
                dotJoin(stringResource(mcpScopeWord(p.scope).id), p.marketplace, p.version),
                style = Type.monoSmall,
                color = HN.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            p.problem?.takeIf { it.isNotBlank() }?.let { HText(it, style = Type.small, color = HN.amber) }
        }
        Spacer(Modifier.width(12.dp))
        HText(
            stringResource(if (p.enabled) R.string.pl_on else R.string.pl_off),
            style = Type.monoSmall,
            color = if (p.enabled) HN.accent else HN.inkDim,
            maxLines = 1,
        )
        Spacer(Modifier.width(8.dp))
        Icon(Glyph.Chevron, size = 12.dp, color = HN.inkDim)
    }
}

@Composable
private fun MarketRow(m: Marketplace, onUpdate: () -> Unit, onRemove: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        HText(m.name, style = Type.body, color = HN.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        m.where?.takeIf { it.isNotBlank() }?.let { HText(it, style = Type.monoSmall, color = HN.inkMuted) }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(stringResource(R.string.pl_market_update), onUpdate, kind = ButtonKind.Quiet)
            Button(stringResource(R.string.pl_market_remove), onRemove, kind = ButtonKind.Quiet)
        }
    }
}

// ─── One plugin ─────────────────────────────────────────────────────────────

@Composable
fun PluginScreen(hub: Hub, agent: String, id: String, scopeWord: String, folder: String?, enabled: Boolean, onBack: () -> Unit) {
    val codex = agent == AgentSettingsReply.CODEX
    val context = LocalContext.current
    val toast = LocalToast.current
    val confirm = LocalConfirm.current
    val scope = rememberCoroutineScope()
    val server = hub.mac.name

    var on by remember { mutableStateOf(enabled) }
    var busy by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    val typed = remember { mutableStateMapOf<String, String>() }
    var attempt by remember { mutableIntStateOf(0) }
    var detail by remember { mutableStateOf<Result<PluginDetail>?>(null) }

    LaunchedEffect(attempt) {
        if (detail?.isFailure == true) detail = null
        detail = hub.pluginDetail(agent, id, folder)
    }

    val doer = remember(scope, context) { Doer(scope, context, { busy = it }, { trouble = it }) }
    fun work(w: suspend () -> Result<PluginChange>, after: () -> Unit) {
        doer.run(w) { c ->
            val accept = c.acceptCommand
            if (accept != null) {
                codeCheck(context, confirm, toast, server, id, context.getString(R.string.pl_run_command, c.command ?: "")) {
                    work({ hub.pluginUpdate(agent, id, scopeWord, folder, accept) }, after)
                }
            } else {
                toast(c.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.pl_done))
                attempt++
                after()
            }
        }
    }

    val name = plainName(id)
    PluginFrame("plugin:$agent:$scopeWord:$folder:$id", name, server, onBack) {
        item("where") {
            HText(dotJoin(marketOf(id), stringResource(mcpScopeWord(scopeWord).id)), style = Type.monoSmall, color = HN.inkMuted)
        }
        item("actions") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (on) {
                    Button(stringResource(R.string.pl_disable), {
                        work({ hub.pluginToggle(agent, id, scopeWord, folder, false) }) { on = false }
                    }, enabled = !busy)
                } else {
                    Button(stringResource(R.string.pl_enable), {
                        work({ hub.pluginToggle(agent, id, scopeWord, folder, true) }) { on = true }
                    }, kind = ButtonKind.Main, enabled = !busy)
                }
                if (!codex) {
                    Button(stringResource(R.string.pl_update), {
                        codeCheck(context, confirm, toast, server, id, context.getString(R.string.pl_run_update, id)) {
                            work({ hub.pluginUpdate(agent, id, scopeWord, folder) }) {}
                        }
                    }, enabled = !busy)
                }
                Button(stringResource(R.string.pl_uninstall), {
                    confirm(
                        Confirm(
                            context.getString(R.string.pl_uninstall_title, name),
                            context.getString(R.string.pl_uninstall_body),
                            context.getString(R.string.pl_uninstall),
                            danger = true,
                        ) { work({ hub.pluginUninstall(agent, id, scopeWord, folder) }) { onBack() } },
                    )
                }, kind = ButtonKind.Danger, enabled = !busy)
            }
        }
        busy(busy)
        trouble(trouble)
        val d = detail
        when {
            d == null -> loading()
            d.isFailure -> failure(d.exceptionOrNull()) { attempt++ }
            else -> {
                val pd = d.getOrThrow()
                pd.description?.takeIf { it.isNotBlank() }?.let { desc ->
                    item("description") { HText(desc, style = Type.body, color = HN.inkMuted) }
                }
                seam("brings-seam", R.string.pl_seam_brings)
                item("brings") { Brings(pd) }
                if (pd.options.isNotEmpty()) {
                    seam("options-seam", R.string.pl_seam_options)
                    item("options") {
                        Options(pd.options, typed, busy) {
                            val values = typed.filterValues { it.isNotEmpty() }
                            work({ hub.pluginConfigure(agent, id, folder, values) }) { typed.clear() }
                        }
                    }
                }
                note()
            }
        }
    }
}

@Composable
private fun Brings(d: PluginDetail) {
    val kinds = listOf(
        R.string.pl_skills to d.skills,
        R.string.pl_agents to d.agents,
        R.string.pl_hooks to d.hooks,
        R.string.as_mcp to d.mcpServers,
        R.string.pl_commands to d.commands,
        R.string.pl_lsp to d.lspServers,
        R.string.pl_apps to d.apps,
    ).filter { it.second.isNotEmpty() }
    Card(Modifier.fillMaxWidth()) {
        Column {
            if (kinds.isEmpty()) {
                Dim(stringResource(R.string.pl_brings_nothing), Modifier.padding(vertical = 6.dp))
            } else {
                kinds.forEachIndexed { i, (words, names) ->
                    if (i > 0) Hairline(Modifier.fillMaxWidth())
                    Column(Modifier.padding(vertical = 8.dp)) {
                        Dim(stringResource(words))
                        Spacer(Modifier.height(2.dp))
                        HText(names.joinToString("\n"), style = Type.monoSmall, color = HN.ink)
                    }
                }
            }
            d.alwaysOnTokens?.let { tokens ->
                Hairline(Modifier.fillMaxWidth())
                HText(stringResource(R.string.pl_tokens, tokens), Modifier.padding(vertical = 8.dp), style = Type.small, color = HN.inkMuted)
            }
        }
    }
}

@Composable
private fun Options(options: List<PluginOption>, typed: MutableMap<String, String>, busy: Boolean, onSave: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column {
            options.forEachIndexed { i, o ->
                if (i > 0) Hairline(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                HText(o.title?.takeIf { it.isNotBlank() } ?: o.key, style = Type.body, color = HN.ink)
                o.description?.takeIf { it.isNotBlank() }?.let { HText(it, style = Type.small, color = HN.inkMuted) }
                val valueLine = when {
                    o.sensitive && o.set -> stringResource(R.string.pl_option_set)
                    o.value != null -> o.value
                    o.set -> stringResource(R.string.pl_option_set)
                    else -> stringResource(R.string.pl_option_unset)
                }
                HText(valueLine, Modifier.padding(top = 2.dp), style = Type.monoSmall, color = HN.inkDim)
                Spacer(Modifier.height(4.dp))
                TextInput(
                    typed[o.key] ?: "",
                    { typed[o.key] = it },
                    placeholder = stringResource(R.string.pl_option_new),
                    secret = o.sensitive,
                    said = o.key,
                )
            }
            Spacer(Modifier.height(10.dp))
            Button(stringResource(R.string.pl_options_save), onSave, enabled = !busy && typed.values.any { it.isNotEmpty() })
        }
    }
}

// ─── Browsing ───────────────────────────────────────────────────────────────

private class LastAsked(var query: String)

@Composable
fun PluginBrowseScreen(hub: Hub, agent: String, folder: String?, onBack: () -> Unit) {
    val codex = agent == AgentSettingsReply.CODEX
    val context = LocalContext.current
    val toast = LocalToast.current
    val confirm = LocalConfirm.current
    val scope = rememberCoroutineScope()
    val server = hub.mac.name

    var query by remember { mutableStateOf("") }
    var target by remember { mutableStateOf(Mcp.USER) }
    var busy by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var answer by remember { mutableStateOf<Result<AvailableReply>?>(null) }
    val last = remember { LastAsked("") }

    LaunchedEffect(attempt, query) {
        if (query != last.query && query.isNotEmpty()) delay(300)
        last.query = query
        answer = hub.pluginsAvailable(agent, folder, query)
    }

    val doer = remember(scope, context) { Doer(scope, context, { busy = it }, { trouble = it }) }
    fun install(p: AvailablePlugin, accept: String?) {
        val installFolder = if (target == Mcp.USER) null else folder
        val into = target
        doer.run({ hub.pluginInstall(agent, p.id, into, installFolder, accept) }) { c ->
            val again = c.acceptCommand
            if (again != null) {
                codeCheck(context, confirm, toast, server, p.id, context.getString(R.string.pl_run_command, c.command ?: "")) {
                    install(p, again)
                }
            } else {
                toast(c.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.pl_installed, server))
                onBack()
            }
        }
    }

    val inFolder = folder != null && folder != Mcp.HOME
    PluginFrame("plugin-browse:$agent:$folder", stringResource(R.string.pl_browse_title), server, onBack) {
        item("search") {
            TextInput(query, { query = it }, placeholder = stringResource(R.string.pl_search), said = stringResource(R.string.pl_search))
        }
        if (!codex) item("target") {
            Column {
                FieldLabel(stringResource(R.string.pl_install_for))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((s, words) in listOf(Mcp.USER to R.string.mcp_f_global, Mcp.PROJECT to R.string.mcp_f_project, Mcp.LOCAL to R.string.mcp_f_local)) {
                        Button(
                            stringResource(words),
                            { target = s },
                            kind = if (target == s) ButtonKind.Main else ButtonKind.Quiet,
                            enabled = s == Mcp.USER || inFolder,
                        )
                    }
                }
            }
        }
        trouble(trouble)
        busy(busy)
        val a = answer
        when {
            a == null -> loading()
            a.isFailure -> failure(a.exceptionOrNull()) { attempt++ }
            else -> {
                val reply = a.getOrThrow()
                if (reply.plugins.isEmpty()) item("none") {
                    HText(stringResource(R.string.pl_no_found), style = Type.body, color = HN.inkMuted)
                }
                for (p in reply.plugins) item("plugin-" + p.id) {
                    Card(Modifier.fillMaxWidth(), onClick = {
                        if (!busy) {
                            val from = dotJoin(p.marketplace, p.marketplaceSource, p.source).ifBlank { context.getString(R.string.pl_run_unknown) }
                            codeCheck(context, confirm, toast, server, p.id, context.getString(R.string.pl_run_install, p.id, from)) {
                                install(p, null)
                            }
                        }
                    }) {
                        Column {
                            HText(plainName(p.id), style = Type.body, color = HN.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            HText(dotJoin(p.marketplace, p.version), style = Type.monoSmall, color = HN.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            p.description?.takeIf { it.isNotBlank() }?.let {
                                HText(it, Modifier.padding(top = 2.dp), style = Type.small, color = HN.inkDim, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                if (reply.total > reply.plugins.size) item("more") {
                    Dim(stringResource(R.string.pl_more, reply.total - reply.plugins.size))
                }
            }
        }
    }
}
