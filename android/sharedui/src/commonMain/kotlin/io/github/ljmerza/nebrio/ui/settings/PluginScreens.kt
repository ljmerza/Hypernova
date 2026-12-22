@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.ljmerza.nebrio.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.ljmerza.nebrio.data.AgentSettingsReply
import io.github.ljmerza.nebrio.data.AvailablePlugin
import io.github.ljmerza.nebrio.data.AvailableReply
import io.github.ljmerza.nebrio.ui.components.Button
import io.github.ljmerza.nebrio.ui.components.ButtonKind
import io.github.ljmerza.nebrio.ui.components.Card
import io.github.ljmerza.nebrio.data.AreYouSure
import io.github.ljmerza.nebrio.data.Strings
import io.github.ljmerza.nebrio.ui.components.EntryCaption
import io.github.ljmerza.nebrio.ui.components.Mark
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Prose
import io.github.ljmerza.nebrio.ui.components.ThinRule
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.ui.components.Emblem
import io.github.ljmerza.nebrio.ui.components.KitScreen
import io.github.ljmerza.nebrio.ui.components.BusyLine
import io.github.ljmerza.nebrio.ui.LocalAffirm
import io.github.ljmerza.nebrio.ui.LocalFlash
import io.github.ljmerza.nebrio.data.Marketplace
import io.github.ljmerza.nebrio.data.Mcp
import io.github.ljmerza.nebrio.data.McpFolder
import io.github.ljmerza.nebrio.data.PluginChange
import io.github.ljmerza.nebrio.data.PluginDetail
import io.github.ljmerza.nebrio.data.PluginOption
import io.github.ljmerza.nebrio.data.PluginRow
import io.github.ljmerza.nebrio.data.PluginsReply
import io.github.ljmerza.nebrio.ui.components.PopupSheet
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.components.PageFrame
import io.github.ljmerza.nebrio.ui.components.Ribbon
import io.github.ljmerza.nebrio.ui.components.TextInput
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.data.marketplaceAdd
import io.github.ljmerza.nebrio.data.marketplaceRemove
import io.github.ljmerza.nebrio.data.marketplaceUpdate
import io.github.ljmerza.nebrio.ui.mcp.mcpScopeWord
import io.github.ljmerza.nebrio.data.pluginConfigure
import io.github.ljmerza.nebrio.data.pluginDetail
import io.github.ljmerza.nebrio.data.pluginInstall
import io.github.ljmerza.nebrio.data.pluginToggle
import io.github.ljmerza.nebrio.data.pluginUninstall
import io.github.ljmerza.nebrio.data.pluginUpdate
import io.github.ljmerza.nebrio.data.plugins
import io.github.ljmerza.nebrio.data.pluginsAvailable
import io.github.ljmerza.nebrio.ui.components.pageBottom
import io.github.ljmerza.nebrio.ui.components.screenPadding
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.platform.wordsNow

// ─── The contract's shared pieces ───────────────────────────────────────────

/** Asks before someone else's code goes on [server]; its yes calls [go]. ([what] and [toast] aren't used.) */
internal fun codeCheck(words: Strings, confirm: (AreYouSure) -> Unit, toast: (String) -> Unit, server: String, what: String, body: String, go: () -> Unit) {
    confirm(
        AreYouSure(
            heading = words.getString(Str.pl_run_title, server),
            mainText = body,
            intent = words.getString(Str.pl_run_action),
            risky = true,
            onYes = go,
        ),
    )
}

/** The folder a screen looks from, [name]; a tap anywhere on it calls [onClick]. */
@Composable
internal fun FolderCard(name: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Prose(stringResource(Str.mcp_folder), Modifier.weight(1f), style = Lettering.main, color = Hue.text)
            // At most the other half, so the label keeps room; the name wraps whole in it.
            Prose(name, Modifier.weight(1f, fill = false), style = Lettering.codeSmall.copy(textAlign = TextAlign.End), color = Hue.text)
            Emblem(Mark.Caret, color = Hue.textDim)
        }
    }
}

/** Picks the folder to look from among [folders]; [chosen] is ticked; a tap calls [onPick] with its id. */
@Composable
internal fun FolderSheet(folders: List<McpFolder>, chosen: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    PopupSheet(stringResource(Str.mcp_folder_pick), onDismiss) {
        Prose(stringResource(Str.mcp_folder_pick), style = Lettering.banner, color = Hue.text)
        for (f in folders) {
            val isChosen = f.id == chosen
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(
                        selected = isChosen,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.RadioButton,
                        onClick = { onPick(f.id) },
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Prose(
                    mcpFolderName(f),
                    Modifier.weight(1f),
                    style = Lettering.main,
                    color = if (isChosen) Hue.text else Hue.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isChosen) Emblem(Mark.Tick, color = Hue.highlight)
            }
        }
    }
}

// ─── The list ───────────────────────────────────────────────────────────────

/** The installed plugins and the marketplaces they come from. */
@Composable
fun PluginsScreen(hub: Station, agent: String, onBack: () -> Unit, onOpen: (id: String, scope: String, folder: String?, enabled: Boolean) -> Unit, onBrowse: (folder: String?) -> Unit) {
    val codex = agent == AgentSettingsReply.CODEX
    val strings = wordsNow()
    val toast = LocalFlash.current
    val confirm = LocalAffirm.current
    val scope = rememberCoroutineScope()
    val server = hub.computer.name

    var folder by remember { mutableStateOf(Mcp.HOME) }
    var picking by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<Result<PluginsReply>?>(null) }
    // The shipped plugin whose built-in sheet is open (its id), if any.
    var builtinOpen by remember { mutableStateOf<String?>(null) }

    // The folder sent: none for Codex.
    val sent: String? = if (codex) null else folder
    val version = hub.agentSettingsVersion
    LaunchedEffect(hub, agent, sent, attempt, version) {
        if (data?.isFailure == true) data = null
        data = hub.plugins(agent, sent)
    }

    fun work(call: suspend () -> Result<PluginChange>) {
        busy = true
        trouble = null
        scope.launch {
            call().fold(
                onSuccess = { c ->
                    toast(c.message.orWords(strings.getString(Str.pl_done)))
                    attempt++
                },
                onFailure = { trouble = it.message.orWords(strings.getString(Str.as_edit_err)) },
            )
            busy = false
        }
    }

    fun updateMarket(name: String?) {
        if (!codex) {
            work { hub.marketplaceUpdate(agent, name, folder) }
        } else {
            val what = name ?: strings.getString(Str.pl_market_every)
            codeCheck(strings, confirm, toast, server, what, strings.getString(Str.pl_run_market_update, what)) {
                work { hub.marketplaceUpdate(agent, name, null) }
            }
        }
    }

    fun removeMarket(name: String) {
        confirm(
            AreYouSure(
                strings.getString(Str.pl_market_remove_title, name),
                strings.getString(Str.pl_market_remove_body),
                strings.getString(Str.pl_market_remove),
                risky = true,
            ) { work { hub.marketplaceRemove(agent, name, sent) } },
        )
    }

    val title = stringResource(if (codex) Str.pl_title_codex else Str.pl_title_claude)
    PlgFrame(
        hub = hub,
        sourceKey = "plugins:$agent",
        title = title,
        onBack = onBack,
        after = {
            if (picking) {
                FolderSheet(data?.getOrNull()?.folders ?: emptyList(), folder, { picking = false }) {
                    folder = it
                    picking = false
                }
            }
            if (adding) {
                PopupSheet(stringResource(Str.pl_market_add), { adding = false }) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Prose(stringResource(Str.pl_market_add), style = Lettering.banner, color = Hue.text)
                        Prose(stringResource(Str.pl_market_add_body), style = Lettering.fine, color = Hue.textMuted)
                        TextInput(source, { source = it }, Modifier.fillMaxWidth(), placeholder = "owner/repo", code = true, said = stringResource(Str.pl_market_source))
                        Button(
                            stringResource(Str.pl_market_add),
                            {
                                val what = source.trim()
                                adding = false
                                codeCheck(strings, confirm, toast, server, what, strings.getString(Str.pl_run_market, what)) {
                                    source = ""
                                    work { hub.marketplaceAdd(agent, what, Mcp.USER, null) }
                                }
                            },
                            Modifier.fillMaxWidth(),
                            kind = ButtonKind.Main,
                            enabled = source.isNotBlank(),
                        )
                    }
                }
            }
            val shown = builtinOpen?.let { open -> data?.getOrNull()?.plugins?.firstOrNull { it.shipped && it.id == open } }
            if (shown != null) {
                // Keyed by the plugin, so another plugin's sheet starts with its own read and counter.
                key(shown.id) {
                    PlgBuiltinSheet(hub, agent, shown, sent) { builtinOpen = null }
                }
            }
        },
    ) {
        when (val read = data) {
            null -> plgLoading()
            else -> read.fold(
                onFailure = { e -> plgFailure(e) { attempt++ } },
                onSuccess = { d ->
                    if (!codex) {
                        item(key = "folder") {
                            val shown = d.folders.firstOrNull { it.id == folder }
                            FolderCard(shown?.let { mcpFolderName(it) } ?: stringResource(Str.mcp_home)) { picking = true }
                        }
                    }
                    item(key = "actions") {
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(stringResource(Str.pl_browse), { onBrowse(sent) }, glyph = Mark.Add)
                            Button(stringResource(Str.pl_market_add), { adding = true }, kind = ButtonKind.Quiet)
                        }
                    }
                    plgTrouble(trouble)
                    plgBusy(busy)
                    item(key = "installed-seam") { Ribbon(stringResource(Str.pl_seam_installed)) }
                    val (builtin, installed) = d.plugins.partition { it.shipped }
                    item(key = "installed") {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth()) {
                                if (installed.isEmpty()) {
                                    PlgSmallDim(stringResource(Str.pl_none))
                                } else {
                                    installed.forEachIndexed { i, p ->
                                        if (i > 0) ThinRule(Modifier.fillMaxWidth())
                                        PlgInstalledLine(p) { onOpen(p.id, p.scope, sent, p.enabled) }
                                    }
                                }
                            }
                        }
                    }
                    if (builtin.isNotEmpty()) {
                        item(key = "builtin-seam") { Ribbon(stringResource(Str.pl_seam_builtin)) }
                        item(key = "builtin") {
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth()) {
                                    builtin.forEachIndexed { i, p ->
                                        if (i > 0) ThinRule(Modifier.fillMaxWidth())
                                        PlgBuiltinLine(p) { builtinOpen = p.id }
                                    }
                                }
                            }
                        }
                    }
                    item(key = "markets-seam") { Ribbon(stringResource(Str.pl_seam_markets)) }
                    item(key = "markets") {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth()) {
                                    if (d.marketplaces.isEmpty()) {
                                        PlgSmallDim(stringResource(Str.pl_no_markets))
                                    } else {
                                        d.marketplaces.forEachIndexed { i, m ->
                                            if (i > 0) ThinRule(Modifier.fillMaxWidth())
                                            PlgMarketLine(m, onUpdate = { updateMarket(m.name) }, onRemove = { removeMarket(m.name) })
                                        }
                                    }
                                }
                            }
                            if (d.marketplaces.size > 1) {
                                Button(stringResource(Str.pl_market_update_all), { updateMarket(null) }, kind = ButtonKind.Quiet)
                            }
                        }
                    }
                    item(key = "note") { PlgSmallDim(stringResource(Str.pl_note)) }
                },
            )
        }
    }
}

/** One installed plugin: a row that taps as a whole. */
@Composable
private fun PlgInstalledLine(p: PluginRow, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Prose(p.name, style = Lettering.main, color = Hue.text)
            Prose(plgJoined(stringResource(mcpScopeWord(p.scope)), p.marketplace, p.version), style = Lettering.codeSmall, color = Hue.textMuted)
            p.problem?.takeIf { it.isNotBlank() }?.let { Prose(it, style = Lettering.fine, color = Hue.caution) }
        }
        PlgOnOff(p.enabled)
        Emblem(Mark.Caret, color = Hue.textDim)
    }
}

/** On or off, as a plugin row says it. */
@Composable
private fun PlgOnOff(enabled: Boolean) {
    if (enabled) {
        Prose(stringResource(Str.pl_on), style = Lettering.codeSmall, color = Hue.highlight)
    } else {
        Prose(stringResource(Str.pl_off), style = Lettering.codeSmall, color = Hue.textDim)
    }
}

/** One plugin that comes with the agent: its name, its problem, on or off; a tap opens its built-in sheet. */
@Composable
private fun PlgBuiltinLine(p: PluginRow, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Prose(p.name, style = Lettering.main, color = Hue.text)
            p.problem?.takeIf { it.isNotBlank() }?.let { Prose(it, style = Lettering.fine, color = Hue.caution) }
        }
        PlgOnOff(p.enabled)
        Emblem(Mark.Caret, color = Hue.textDim)
    }
}

/**
 * A plugin that comes with the agent, read only: its name, where it comes from, on or off, the note, and what it brings
 * with its options' values, read from [folder]. No buttons: the only tap is a failed read's retry.
 */
@Composable
private fun PlgBuiltinSheet(hub: Station, agent: String, p: PluginRow, folder: String?, onClose: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var detail by remember { mutableStateOf<Result<PluginDetail>?>(null) }
    LaunchedEffect(hub, agent, p.id, folder, attempt) {
        if (detail?.isFailure == true) detail = null
        detail = hub.pluginDetail(agent, p.id, folder)
    }
    PopupSheet(p.name, onClose) {
        // Closing from inside too, so a screen reader can close it from its words.
        Column(Modifier.fillMaxWidth().semantics { dismiss { onClose(); true } }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Prose(p.name, style = Lettering.banner, color = Hue.text)
            Prose(plgJoined(p.marketplace, stringResource(mcpScopeWord(p.scope))), style = Lettering.codeSmall, color = Hue.textMuted)
            PlgOnOff(p.enabled)
            Prose(stringResource(Str.pl_builtin_note), style = Lettering.fine, color = Hue.textMuted)
            when (val read = detail) {
                null -> BusyLine(stringResource(Str.pulling))
                else -> read.fold(
                    onFailure = { e -> McpFailure(e, Str.pl_err) { attempt++ } },
                    onSuccess = { d ->
                        d.description?.takeIf { it.isNotBlank() }?.let { Prose(it, style = Lettering.main, color = Hue.textMuted) }
                        Ribbon(stringResource(Str.pl_seam_brings))
                        PlgBrings(d)
                        if (d.options.isNotEmpty()) {
                            Ribbon(stringResource(Str.pl_seam_options))
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    d.options.forEachIndexed { i, o ->
                                        if (i > 0) ThinRule(Modifier.fillMaxWidth())
                                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            PlgOptionWords(o)
                                        }
                                    }
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

/** One marketplace: its name, where it is, Update and Remove. */
@Composable
private fun PlgMarketLine(m: Marketplace, onUpdate: () -> Unit, onRemove: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Prose(m.name, style = Lettering.main, color = Hue.text)
        m.where?.takeIf { it.isNotBlank() }?.let { Prose(it, style = Lettering.codeSmall, color = Hue.textMuted) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(stringResource(Str.pl_market_update), onUpdate, kind = ButtonKind.Quiet)
            Button(stringResource(Str.pl_market_remove), onRemove, kind = ButtonKind.Quiet)
        }
    }
}

// ─── One plugin ─────────────────────────────────────────────────────────────

/** One installed plugin's page: turn it on or off, update, uninstall, what it brings and its options. */
@Composable
fun PluginScreen(hub: Station, agent: String, id: String, scopeWord: String, folder: String?, enabled: Boolean, onBack: () -> Unit) {
    val codex = agent == AgentSettingsReply.CODEX
    val strings = wordsNow()
    val toast = LocalFlash.current
    val confirm = LocalAffirm.current
    val scope = rememberCoroutineScope()
    val server = hub.computer.name

    var on by remember { mutableStateOf(enabled) }
    var busy by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    val typed = remember { mutableStateMapOf<String, String>() }
    var attempt by remember { mutableIntStateOf(0) }
    var detail by remember { mutableStateOf<Result<PluginDetail>?>(null) }

    LaunchedEffect(hub, agent, id, folder, attempt) {
        if (detail?.isFailure == true) detail = null
        detail = hub.pluginDetail(agent, id, folder)
    }

    // Any answer that came back is an answer, whatever its `ok`: one with an acceptCommand asks to agree to it first.
    fun work(call: suspend () -> Result<PluginChange>, after: () -> Unit) {
        busy = true
        trouble = null
        scope.launch {
            call().fold(
                onSuccess = { c ->
                    val accept = c.acceptCommand
                    if (!accept.isNullOrBlank()) {
                        codeCheck(strings, confirm, toast, server, id, strings.getString(Str.pl_run_command, c.command ?: "")) {
                            work({ hub.pluginUpdate(agent, id, scopeWord, folder, accept) }, after)
                        }
                    } else {
                        toast(c.message.orWords(strings.getString(Str.pl_done)))
                        attempt++
                        after()
                    }
                },
                onFailure = { trouble = it.message.orWords(strings.getString(Str.as_edit_err)) },
            )
            busy = false
        }
    }

    PlgFrame(
        hub = hub,
        sourceKey = "plugin:$agent:$scopeWord:$folder:$id",
        title = plgPlainName(id),
        onBack = onBack,
    ) {
        item(key = "where") {
            Prose(plgJoined(plgMarketOf(id), stringResource(mcpScopeWord(scopeWord))), style = Lettering.codeSmall, color = Hue.textMuted)
        }
        item(key = "actions") {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (on) {
                    Button(stringResource(Str.pl_disable), { work({ hub.pluginToggle(agent, id, scopeWord, folder, false) }) { on = false } }, enabled = !busy)
                } else {
                    Button(stringResource(Str.pl_enable), { work({ hub.pluginToggle(agent, id, scopeWord, folder, true) }) { on = true } }, kind = ButtonKind.Main, enabled = !busy)
                }
                if (!codex) {
                    Button(
                        stringResource(Str.pl_update),
                        {
                            codeCheck(strings, confirm, toast, server, id, strings.getString(Str.pl_run_update, id)) {
                                work({ hub.pluginUpdate(agent, id, scopeWord, folder) }) {}
                            }
                        },
                        enabled = !busy,
                    )
                }
                Button(
                    stringResource(Str.pl_uninstall),
                    {
                        confirm(
                            AreYouSure(
                                strings.getString(Str.pl_uninstall_title, plgPlainName(id)),
                                strings.getString(Str.pl_uninstall_body),
                                strings.getString(Str.pl_uninstall),
                                risky = true,
                            ) { work({ hub.pluginUninstall(agent, id, scopeWord, folder) }) { onBack() } },
                        )
                    },
                    kind = ButtonKind.Danger,
                    enabled = !busy,
                )
            }
        }
        plgBusy(busy)
        plgTrouble(trouble)
        when (val read = detail) {
            null -> plgLoading()
            else -> read.fold(
                onFailure = { e -> plgFailure(e) { attempt++ } },
                onSuccess = { d ->
                    d.description?.takeIf { it.isNotBlank() }?.let { words ->
                        item(key = "description") { Prose(words, style = Lettering.main, color = Hue.textMuted) }
                    }
                    item(key = "brings-seam") { Ribbon(stringResource(Str.pl_seam_brings)) }
                    item(key = "brings") { PlgBrings(d) }
                    if (d.options.isNotEmpty()) {
                        item(key = "options-seam") { Ribbon(stringResource(Str.pl_seam_options)) }
                        item(key = "options") {
                            PlgOptions(
                                options = d.options,
                                typed = typed,
                                onType = { key, value -> typed[key] = value },
                                busy = busy,
                                onSave = {
                                    val values = typed.filterValues { it.isNotEmpty() }.toMap()
                                    work({ hub.pluginConfigure(agent, id, folder, values) }) { typed.clear() }
                                },
                            )
                        }
                    }
                    item(key = "note") { PlgSmallDim(stringResource(Str.pl_note)) }
                },
            )
        }
    }
}

/** What a plugin brings, kind by kind, and its always-on token cost. */
@Composable
private fun PlgBrings(d: PluginDetail) {
    val kinds = listOf(
        Str.pl_skills to d.skills,
        Str.pl_agents to d.agents,
        Str.pl_hooks to d.hooks,
        Str.as_mcp to d.mcpServers,
        Str.pl_commands to d.commands,
        Str.pl_lsp to d.lspServers,
        Str.pl_apps to d.apps,
    ).filter { it.second.isNotEmpty() }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (kinds.isEmpty()) {
                PlgSmallDim(stringResource(Str.pl_brings_nothing))
            } else {
                kinds.forEachIndexed { i, (words, names) ->
                    if (i > 0) ThinRule(Modifier.fillMaxWidth())
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        PlgSmallDim(stringResource(words))
                        for (n in names) Prose(n, style = Lettering.codeSmall, color = Hue.text)
                    }
                }
            }
            d.alwaysOnTokens?.let { tokens ->
                ThinRule(Modifier.fillMaxWidth())
                Prose(stringResource(Str.pl_tokens, tokens), style = Lettering.fine, color = Hue.textMuted)
            }
        }
    }
}

/** A plugin's options: each one's value line and an input for a new value; Save sends what's typed. */
@Composable
private fun PlgOptions(options: List<PluginOption>, typed: Map<String, String>, onType: (String, String) -> Unit, busy: Boolean, onSave: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed { i, o ->
                if (i > 0) ThinRule(Modifier.fillMaxWidth())
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PlgOptionWords(o)
                    TextInput(
                        typed[o.key] ?: "",
                        { onType(o.key, it) },
                        Modifier.fillMaxWidth(),
                        placeholder = stringResource(Str.pl_option_new),
                        secret = o.sensitive,
                        said = o.key,
                    )
                }
            }
            Button(
                stringResource(Str.pl_options_save),
                onSave,
                enabled = !busy && typed.values.any { it.isNotEmpty() },
            )
        }
    }
}

/** An option's title (else its key), its description, and its value line. */
@Composable
private fun PlgOptionWords(o: PluginOption) {
    Prose(o.title?.takeIf { it.isNotBlank() } ?: o.key, style = Lettering.main, color = Hue.text)
    o.description?.takeIf { it.isNotBlank() }?.let { Prose(it, style = Lettering.fine, color = Hue.textMuted) }
    val valueLine = when {
        o.sensitive && o.set -> stringResource(Str.pl_option_set)
        !o.value.isNullOrEmpty() -> o.value
        o.set -> stringResource(Str.pl_option_set)
        else -> stringResource(Str.pl_option_unset)
    }
    Prose(valueLine, style = Lettering.codeSmall, color = Hue.textDim)
}

// ─── Browsing ───────────────────────────────────────────────────────────────

/** What a search last asked for, kept across reads (not drawn). */
private class PlgAsked(var query: String? = null)

/** Finding plugins to install, and installing one. */
@Composable
fun PluginBrowseScreen(hub: Station, agent: String, folder: String?, onBack: () -> Unit) {
    val codex = agent == AgentSettingsReply.CODEX
    val strings = wordsNow()
    val toast = LocalFlash.current
    val confirm = LocalAffirm.current
    val scope = rememberCoroutineScope()
    val server = hub.computer.name

    var query by remember { mutableStateOf("") }
    var target by remember { mutableStateOf(Mcp.USER) }
    var busy by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var answer by remember { mutableStateOf<Result<AvailableReply>?>(null) }
    val asked = remember { PlgAsked() }

    LaunchedEffect(hub, agent, folder, query, attempt) {
        // A new non-empty query waits a moment; typing again restarts this effect, and so the wait.
        if (asked.query != null && query != asked.query && query.isNotEmpty()) delay(300)
        asked.query = query
        if (answer?.isFailure == true) answer = null
        answer = hub.pluginsAvailable(agent, folder, query)
    }

    // Any answer that came back is an answer, whatever its `ok`: one with an acceptCommand asks to agree to it first.
    fun install(p: AvailablePlugin, accept: String?) {
        busy = true
        trouble = null
        val scopeNow = target
        scope.launch {
            hub.pluginInstall(agent, p.id, scopeNow, if (scopeNow == Mcp.USER) null else folder, accept).fold(
                onSuccess = { c ->
                    val again = c.acceptCommand
                    if (!again.isNullOrBlank()) {
                        codeCheck(strings, confirm, toast, server, p.id, strings.getString(Str.pl_run_command, c.command ?: "")) {
                            install(p, again)
                        }
                    } else {
                        toast(c.message.orWords(strings.getString(Str.pl_installed, server)))
                        onBack()
                    }
                },
                onFailure = { trouble = it.message.orWords(strings.getString(Str.as_edit_err)) },
            )
            busy = false
        }
    }

    fun ask(p: AvailablePlugin) {
        if (busy) return
        val from = plgJoined(p.marketplace, p.marketplaceSource, p.source).ifBlank { strings.getString(Str.pl_run_unknown) }
        codeCheck(strings, confirm, toast, server, p.id, strings.getString(Str.pl_run_install, p.id, from)) { install(p, null) }
    }

    val roomy = folder != null && folder != Mcp.HOME
    PlgFrame(
        hub = hub,
        sourceKey = "plugin-browse:$agent:$folder",
        title = stringResource(Str.pl_browse_title),
        onBack = onBack,
    ) {
        item(key = "search") {
            TextInput(query, { query = it }, Modifier.fillMaxWidth(), placeholder = stringResource(Str.pl_search), said = stringResource(Str.pl_search))
        }
        if (!codex) {
            item(key = "target") {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    EntryCaption(stringResource(Str.pl_install_for))
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((s, words) in listOf(Mcp.USER to Str.mcp_f_global, Mcp.PROJECT to Str.mcp_f_project, Mcp.LOCAL to Str.mcp_f_local)) {
                            Button(
                                stringResource(words),
                                { target = s },
                                kind = if (s == target) ButtonKind.Main else ButtonKind.Quiet,
                                enabled = s == Mcp.USER || roomy,
                            )
                        }
                    }
                }
            }
        }
        plgTrouble(trouble)
        plgBusy(busy)
        when (val read = answer) {
            null -> plgLoading()
            else -> read.fold(
                onFailure = { e -> plgFailure(e) { attempt++ } },
                onSuccess = { a ->
                    if (a.plugins.isEmpty()) {
                        item(key = "none") { Prose(stringResource(Str.pl_no_found), style = Lettering.main, color = Hue.textMuted) }
                    }
                    for (p in a.plugins.distinctBy { it.id }) {
                        item(key = "plugin-" + p.id) { PlgAvailableCard(p) { ask(p) } }
                    }
                    if (a.total > a.plugins.size) {
                        item(key = "more") { PlgSmallDim(stringResource(Str.pl_more, a.total - a.plugins.size)) }
                    }
                },
            )
        }
    }
}

/** A plugin that can be installed, tapping as a whole. */
@Composable
private fun PlgAvailableCard(p: AvailablePlugin, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth(), onClick = onClick) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Prose(plgPlainName(p.id), style = Lettering.main, color = Hue.text)
            val facts = plgJoined(p.marketplace, p.version)
            if (facts.isNotEmpty()) Prose(facts, style = Lettering.codeSmall, color = Hue.textMuted)
            p.description?.takeIf { it.isNotBlank() }?.let {
                Prose(it, style = Lettering.fine, color = Hue.textDim, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ─── Shared private pieces ──────────────────────────────────────────────────

/** A screen frame: the kit's look, the app's bar with the server's name under the title, and a list of [items]; [after] draws over it (sheets). */
@Composable
private fun PlgFrame(hub: Station, sourceKey: String, title: String, onBack: () -> Unit, after: @Composable () -> Unit = {}, items: LazyListScope.() -> Unit) {
    KitScreen {
        PageFrame(sourceKey = sourceKey, title = title, onBack = onBack, subtitle = hub.computer.name) { top, source ->
            LazyColumn(
                Modifier.fillMaxSize().then(source),
                contentPadding = screenPadding(top = top, bottom = pageBottom() + 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = items,
            )
        }
        after()
    }
}

/** Small, dim words. */
@Composable
private fun PlgSmallDim(words: String) {
    Prose(words, style = Lettering.fine, color = Hue.textDim)
}

private fun LazyListScope.plgLoading() {
    item(key = "loading") { BusyLine(stringResource(Str.pulling)) }
}

private fun LazyListScope.plgFailure(e: Throwable, retry: () -> Unit) {
    item(key = "failure") { McpFailure(e, Str.pl_err, retry) }
}

private fun LazyListScope.plgTrouble(trouble: String?) {
    if (trouble != null) item(key = "trouble") { Prose(trouble, style = Lettering.fine, color = Hue.caution) }
}

private fun LazyListScope.plgBusy(busy: Boolean) {
    if (busy) item(key = "busy") { BusyLine(stringResource(Str.as_saving)) }
}

/** These words when there are some, else [fallback]. */
private fun String?.orWords(fallback: String): String = if (isNullOrBlank()) fallback else this

/** The words present (not null, not blank) joined by a middle dot. */
private fun plgJoined(vararg parts: String?): String = parts.filterNot { it.isNullOrBlank() }.joinToString(" · ")

/** The part of `name@marketplace` before the first '@' (all of it with none). */
private fun plgPlainName(id: String): String = id.substringBefore('@')

/** The part of `name@marketplace` after the first '@' (none with no '@' or nothing after it). */
private fun plgMarketOf(id: String): String? = id.indexOf('@').takeIf { it >= 0 }?.let { id.substring(it + 1) }?.takeIf { it.isNotEmpty() }
