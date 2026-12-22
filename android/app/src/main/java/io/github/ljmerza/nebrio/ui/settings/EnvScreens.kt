package io.github.ljmerza.nebrio.ui.settings

import io.github.ljmerza.nebrio.data.Str
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.data.EnvVar
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.ui.components.BusyLine
import io.github.ljmerza.nebrio.ui.components.Card
import io.github.ljmerza.nebrio.ui.components.KitScreen
import io.github.ljmerza.nebrio.ui.components.PopupSheet
import io.github.ljmerza.nebrio.ui.components.ScreenFrame
import io.github.ljmerza.nebrio.ui.components.ThinRule
import io.github.ljmerza.nebrio.ui.components.screenBottom
import io.github.ljmerza.nebrio.ui.components.screenPadding
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.theme.Prose

/**
 * Agents & providers › an agent's Settings › Environment variables, as the phone lays it out: a list to tick and add to,
 * a sheet for a value (EnvParts.kt in `:sharedui`).
 */
@Composable
fun AgentEnvScreen(hub: Station, agent: String, onBack: () -> Unit) {
    val bottom = screenBottom()
    val server = hub.computer.name
    val state = rememberEnvState(hub, agent)
    var picking by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<EnvVar?>(null) }
    // In the kit's look (docs/DESIGN.md, "The kit"): its pieces and what's still the older kit inside draw in it.
    KitScreen {
    ScreenFrame(sourceKey = "agent-env:$agent", title = stringResource(R.string.env_title), subtitle = server, onBack = onBack) { top, source ->
        LazyColumn(
            Modifier.fillMaxSize().then(source),
            contentPadding = screenPadding(top = top, bottom = bottom + 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "when") { Prose(stringResource(if (state.codex) R.string.env_when_codex else R.string.env_when_claude), style = Lettering.fine, color = Hue.textMuted, modifier = Modifier.padding(vertical = 4.dp)) }
            val r = state.reply
            when {
                r == null -> item(key = "loading") { BusyLine(stringResource(R.string.pulling), Modifier.padding(vertical = 8.dp)) }
                r.isFailure -> item(key = "failure") { PageFailure(r.exceptionOrNull(), Str.env_err) { state.again() } }
                else -> {
                    val data = r.getOrThrow()
                    if (!state.codex) item(key = "folder") { FolderCard(agentFolderName(data.folders, state.folder)) { picking = true } }
                    data.undo?.let { u -> item(key = "undo") { EnvUndoRow(state, u) } }
                    for (f in data.files) {
                        if (!f.changeable) item(key = "trouble-${f.scope}") { EnvFileTrouble(f.where) }
                    }
                    state.trouble?.let { t -> item(key = "trouble") { Prose(t, style = Lettering.fine, color = Hue.caution) } }
                    item(key = "list") {
                        Card(Modifier.fillMaxWidth()) {
                            Column {
                                EnvVars(state, data) { editing = it }
                                ThinRule(Modifier.fillMaxWidth())
                                EnvAdd(state, data)
                            }
                        }
                    }
                    if (state.busy) item(key = "busy") { BusyLine(stringResource(R.string.as_saving), Modifier) }
                }
            }
        }
    }
    }
    if (picking) FolderSheet(state.reply?.getOrNull()?.folders.orEmpty(), state.folder, { picking = false }) { state.folder = it; picking = false }
    editing?.let { v ->
        PopupSheet(v.name, { editing = null }) {
            EnvEdit(v) { value ->
                editing = null
                state.save(v, value)
            }
        }
    }
}
