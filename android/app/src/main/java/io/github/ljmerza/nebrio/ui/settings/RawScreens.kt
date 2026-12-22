@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.ljmerza.nebrio.ui.settings

import io.github.ljmerza.nebrio.data.Str
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.data.Mcp
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.id
import io.github.ljmerza.nebrio.ui.components.AskBeforeTabs
import io.github.ljmerza.nebrio.ui.components.BusyLine
import io.github.ljmerza.nebrio.ui.components.Button
import io.github.ljmerza.nebrio.ui.components.ButtonKind
import io.github.ljmerza.nebrio.ui.components.KitScreen
import io.github.ljmerza.nebrio.ui.components.ListRow
import io.github.ljmerza.nebrio.ui.components.ScreenFrame
import io.github.ljmerza.nebrio.ui.components.screenBottom
import io.github.ljmerza.nebrio.ui.components.screenSides
import io.github.ljmerza.nebrio.ui.mcp.mcpScopeWord
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.theme.Prose

/** Agents & providers › Claude Code's Settings › JSON: one settings file as text, as the phone lays it out (RawParts.kt in `:sharedui`). */
@Composable
fun AgentRawScreen(hub: Station, agent: String, onBack: () -> Unit) {
    val bottom = screenBottom()
    val server = hub.computer.name
    val state = rememberRawState(hub, agent)
    var picking by remember { mutableStateOf(false) }
    AskBeforeTabs { go -> state.leaving(go) }
    // The system's back gesture too: App's own handler would pop the page and lose what's typed.
    BackHandler(enabled = state.dirty) { state.leaving(onBack) }
    // In the kit's look (docs/DESIGN.md, "The kit"): its pieces and what's still the older kit inside draw in it.
    KitScreen {
    ScreenFrame(sourceKey = "agent-raw:$agent", title = stringResource(R.string.raw_title), subtitle = server, onBack = { state.leaving(onBack) }) { top, source ->
        Column(
            Modifier.fillMaxSize().then(source).verticalScroll(rememberScrollState()).padding(top = top, bottom = bottom + 32.dp).screenSides(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingsModeSwitch(json = true, onSettings = { state.leaving(onBack) }, onJson = {})
            FlowRow(Modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(Mcp.USER, Mcp.PROJECT, Mcp.LOCAL).forEach { s ->
                    Button(stringResource(mcpScopeWord(s).id), { state.show(s) }, kind = if (s == state.where) ButtonKind.Main else ButtonKind.Quiet)
                }
            }
            val r = state.file
            val data = r?.getOrNull()
            if (state.where != Mcp.USER) FolderCard(agentFolderName(data?.folders.orEmpty(), state.folder)) { state.leaving { picking = true } }
            when {
                r == null -> BusyLine(stringResource(R.string.pulling), Modifier.padding(vertical = 8.dp))
                r.isFailure -> PageFailure(r.exceptionOrNull(), Str.raw_err) { state.again() }
                data?.text == null -> Prose(rawStateWords(data), style = Lettering.fine, color = Hue.caution)
                else -> {
                    data.undo?.let {
                        ListRow(stringResource(R.string.as_undo_row), detail = stringResource(R.string.raw_undo_body), onClick = { state.undo() })
                    }
                    Prose(data.where, style = Lettering.codeSmall, color = Hue.textMuted)
                    if (data.hidden > 0) Prose(pluralStringResource(R.plurals.raw_hidden, data.hidden, data.hidden, data.placeholder), style = Lettering.fine, color = Hue.textDim)
                    FlowRow(Modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(stringResource(R.string.raw_collapse_all), { state.collapseAll() }, kind = ButtonKind.Quiet)
                        Button(stringResource(R.string.raw_expand_all), { state.expandAll() }, kind = ButtonKind.Quiet)
                    }
                    // Why folding is off, or, while typing, where it stops being JSON.
                    state.plainBecause?.let { Prose(stringResource(R.string.raw_no_fold, it.line, it.column), style = Lettering.fine, color = Hue.caution) }
                        ?: state.stops?.let { Prose(stringResource(R.string.raw_bad_at, it.line, it.column), style = Lettering.fine, color = Hue.caution) }
                    RawText(state)
                    state.trouble?.let { t -> Prose(t, style = Lettering.fine, color = Hue.caution) }
                    if (state.saving) BusyLine(stringResource(R.string.as_saving), Modifier)
                    Row(Modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(stringResource(R.string.raw_save), { state.save(data.hash) }, kind = ButtonKind.Main, enabled = state.dirty && !state.saving)
                        Button(stringResource(R.string.raw_reopen), { state.reopen() }, kind = ButtonKind.Quiet)
                    }
                    Prose(stringResource(R.string.raw_note), style = Lettering.fine, color = Hue.textDim)
                }
            }
        }
    }
    }
    if (picking) FolderSheet(state.file?.getOrNull()?.folders.orEmpty(), state.folder, { picking = false }) { state.lookFrom(it); picking = false }
}
