@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.prudnikweb.hypernova.ui.settings

import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.components.screenSides
import com.prudnikweb.hypernova.data.id

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AgentSettingRefused
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.data.EnvReply
import com.prudnikweb.hypernova.data.FoldRow
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.JsonFold
import com.prudnikweb.hypernova.data.JsonRows
import com.prudnikweb.hypernova.data.Mcp
import com.prudnikweb.hypernova.data.RawFile
import com.prudnikweb.hypernova.data.rawFile
import com.prudnikweb.hypernova.data.rawSave
import com.prudnikweb.hypernova.data.rawUndo
import com.prudnikweb.hypernova.ui.LocalAffirm
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.mcp.mcpScopeWord
import com.prudnikweb.hypernova.ui.components.AskBeforeTabs
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.components.NavigatorRow
import com.prudnikweb.hypernova.ui.components.ScreenFrame
import com.prudnikweb.hypernova.ui.components.screenBottom
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering
import kotlinx.coroutines.launch

/** Between the settings as rows and the file as text. Each is a screen; this says which. */
@Composable
internal fun SettingsModeSwitch(json: Boolean, onSettings: () -> Unit, onJson: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(stringResource(R.string.raw_mode_settings), { if (json) onSettings() }, kind = if (json) ButtonKind.Quiet else ButtonKind.Main)
        Button(stringResource(R.string.raw_mode_json), { if (!json) onJson() }, kind = if (json) ButtonKind.Main else ButtonKind.Quiet)
    }
}

/**
 * Agents & providers › Claude Code's Settings › JSON: one settings file as text. The server
 * keeps the secrets, and refuses or asks for what it must. Here the text is [rows], whatever's folded: what's saved is [JsonRows.join].
 */
@Composable
fun AgentRawScreen(hub: Station, agent: String, onBack: () -> Unit) {
    val bottom = screenBottom()
    val server = hub.computer.name
    val context = LocalContext.current
    val toast = LocalFlash.current
    val confirm = LocalAffirm.current
    val scope = rememberCoroutineScope()
    var attempt by remember { mutableIntStateOf(0) }
    var where by remember { mutableStateOf(Mcp.USER) }
    var folder by remember { mutableStateOf(Mcp.HOME) }
    var picking by remember { mutableStateOf(false) }
    var file by remember { mutableStateOf<Result<RawFile>?>(null) }
    var rows by remember { mutableStateOf<List<FoldRow>>(emptyList()) }
    var folded by remember { mutableStateOf<Set<String>>(emptySet()) }
    /** Set while folding is off because the text isn't JSON: it's one plain row until it is. */
    var plainBecause by remember { mutableStateOf<JsonFold.Parsed.Bad?>(null) }
    var opened by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(attempt, where, folder) {
        file = null
        trouble = null
        val got = hub.rawFile(agent, where, if (where == Mcp.USER) null else folder)
        file = got
        got.getOrNull()?.text?.let { text ->
            opened = text
            val parsed = JsonFold.parse(text)
            folded = if (parsed is JsonFold.Parsed.Ok) JsonFold.opening(text, parsed.regions) else emptySet()
            val (built, bad) = JsonRows.build(text, folded)
            rows = built
            plainBecause = bad
        }
    }
    val doc = JsonRows.join(rows)
    val stops = remember(doc) { JsonFold.parse(doc) as? JsonFold.Parsed.Bad }
    val dirty = file?.getOrNull()?.text != null && doc != opened

    /** Folds again from the whole text, or, if that isn't JSON now, falls back to plain text rather than lose anything. */
    fun refold(next: Set<String>, text: String = doc) {
        val (built, bad) = JsonRows.build(text, next)
        rows = built
        plainBecause = bad
        if (bad == null) folded = next
    }
    fun allRegions(): Set<String> = (JsonFold.parse(doc) as? JsonFold.Parsed.Ok)?.regions?.mapTo(HashSet()) { it.path }.orEmpty()
    fun afterSave() {
        toast(context.getString(R.string.as_saved, server))
        attempt++
    }
    fun failed(e: Throwable) {
        trouble = e.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.as_edit_err)
    }
    fun checked(what: String, resend: () -> Unit) {
        confirm(
            AreYouSure(context.getString(R.string.raw_check_title, server), what, context.getString(R.string.raw_check_action), risky = true, onYes = resend),
        )
    }
    fun save(hash: String?) {
        trouble = null
        // Checked here for the moment's answer; the server checks again.
        stops?.let {
            trouble = context.getString(R.string.raw_bad_at, it.line, it.column)
            return
        }
        saving = true
        val target = if (where == Mcp.USER) null else folder
        scope.launch {
            hub.rawSave(agent, where, target, doc, hash)
                .onSuccess { afterSave() }
                .onFailure { e ->
                    if (e is AgentSettingRefused && e.code == EnvReply.CONFIRM_RUN) {
                        checked(e.message.orEmpty()) {
                            saving = true
                            scope.launch {
                                hub.rawSave(agent, where, target, doc, hash, confirmRun = true).onSuccess { afterSave() }.onFailure(::failed)
                                saving = false
                            }
                        }
                    } else failed(e)
                }
            saving = false
        }
    }
    fun undo() {
        saving = true
        trouble = null
        scope.launch {
            hub.rawUndo(agent)
                .onSuccess { toast(context.getString(R.string.as_undone, server)); attempt++ }
                .onFailure { e ->
                    if (e is AgentSettingRefused && e.code == EnvReply.CONFIRM_RUN) {
                        checked(e.message.orEmpty()) {
                            scope.launch { hub.rawUndo(agent, confirmRun = true).onSuccess { toast(context.getString(R.string.as_undone, server)); attempt++ }.onFailure(::failed) }
                        }
                    } else failed(e)
                }
            saving = false
        }
    }
    /** A change of file loses what's typed, so it asks first. */
    fun leaving(go: () -> Unit) {
        if (!dirty) return go()
        confirm(AreYouSure(context.getString(R.string.raw_discard_title), context.getString(R.string.raw_discard_body), context.getString(R.string.raw_discard_action), risky = true) { go() })
    }
    AskBeforeTabs { go -> leaving(go) }
    // The system's back gesture too: App's own handler would pop the page and lose what's typed.
    BackHandler(enabled = dirty) { leaving(onBack) }
    // In the kit's look (docs/DESIGN.md, "The kit"): its pieces and what's still the older kit inside draw in it.
    KitScreen {
    ScreenFrame(sourceKey = "agent-raw:$agent", title = stringResource(R.string.raw_title), subtitle = server, onBack = { leaving(onBack) }) { top, source ->
        Column(
            Modifier.fillMaxSize().then(source).verticalScroll(rememberScrollState()).padding(top = top, bottom = bottom + 32.dp).screenSides(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingsModeSwitch(json = true, onSettings = { leaving(onBack) }, onJson = {})
            FlowRow(Modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(Mcp.USER, Mcp.PROJECT, Mcp.LOCAL).forEach { s ->
                    Button(stringResource(mcpScopeWord(s).id), { if (s != where) leaving { where = s } }, kind = if (s == where) ButtonKind.Main else ButtonKind.Quiet)
                }
            }
            val r = file
            val data = r?.getOrNull()
            if (where != Mcp.USER) FolderCard(data?.folders?.firstOrNull { it.id == folder }?.let { mcpFolderName(it) } ?: stringResource(R.string.mcp_home)) { leaving { picking = true } }
            when {
                r == null -> BusyLine(stringResource(R.string.loading), Modifier.padding(vertical = 8.dp))
                r.isFailure -> McpFailure(r.exceptionOrNull(), R.string.raw_err) { attempt++ }
                data?.text == null -> Prose(rawStateWords(data), style = Lettering.fine, color = Hue.caution)
                else -> {
                    data.undo?.let {
                        ListRow(stringResource(R.string.as_undo_row), detail = stringResource(R.string.raw_undo_body), onClick = { if (!saving) undo() })
                    }
                    Prose(data.where, style = Lettering.codeSmall, color = Hue.textMuted)
                    if (data.hidden > 0) Prose(pluralStringResource(R.plurals.raw_hidden, data.hidden, data.hidden, data.placeholder), style = Lettering.fine, color = Hue.textDim)
                    FlowRow(Modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(stringResource(R.string.raw_collapse_all), { refold(allRegions()) }, kind = ButtonKind.Quiet)
                        Button(stringResource(R.string.raw_expand_all), { refold(emptySet()) }, kind = ButtonKind.Quiet)
                    }
                    // Why folding is off, or, while typing, where it stops being JSON.
                    plainBecause?.let { Prose(stringResource(R.string.raw_no_fold, it.line, it.column), style = Lettering.fine, color = Hue.caution) }
                        ?: stops?.let { Prose(stringResource(R.string.raw_bad_at, it.line, it.column), style = Lettering.fine, color = Hue.caution) }
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(vertical = 6.dp)) {
                            rows.forEachIndexed { i, row ->
                                key(row.region?.path ?: "text-$i") {
                                    JsonRow(
                                        row,
                                        onEdit = { text ->
                                            val next = JsonRows.renumber(rows.toMutableList().also { it[i] = row.copy(text = text) })
                                            rows = next
                                            // Valid again: folding comes back as it was.
                                            val whole = JsonRows.join(next)
                                            if (plainBecause != null && JsonFold.parse(whole) is JsonFold.Parsed.Ok) refold(folded, whole)
                                        },
                                        onFold = { path -> refold(if (path in folded) folded - path else folded + path) },
                                    )
                                }
                            }
                        }
                    }
                    trouble?.let { t -> Prose(t, style = Lettering.fine, color = Hue.caution) }
                    if (saving) BusyLine(stringResource(R.string.as_saving), Modifier)
                    Row(Modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(stringResource(R.string.raw_save), { save(data.hash) }, kind = ButtonKind.Main, enabled = dirty && !saving)
                        Button(stringResource(R.string.raw_reopen), { leaving { attempt++ } }, kind = ButtonKind.Quiet)
                    }
                    Prose(stringResource(R.string.raw_note), style = Lettering.fine, color = Hue.textDim)
                }
            }
        }
    }
    }
    if (picking) FolderSheet(file?.getOrNull()?.folders.orEmpty(), folder, { picking = false }) { folder = it; picking = false }
}

@Composable
private fun rawStateWords(f: RawFile?): String = when {
    f == null -> stringResource(R.string.raw_err)
    f.state == RawFile.MALFORMED -> stringResource(R.string.raw_malformed, f.line ?: 1, f.column ?: 1)
    f.state == "points_elsewhere" -> stringResource(R.string.raw_link)
    f.state == "too_big" -> stringResource(R.string.raw_too_big)
    else -> stringResource(R.string.raw_err)
}
