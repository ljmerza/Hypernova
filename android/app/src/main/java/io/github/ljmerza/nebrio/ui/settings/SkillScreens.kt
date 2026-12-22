package io.github.ljmerza.nebrio.ui.settings

import io.github.ljmerza.nebrio.data.Str
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.data.SkillRow
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.ui.components.BusyLine
import io.github.ljmerza.nebrio.ui.components.KitScreen
import io.github.ljmerza.nebrio.ui.components.PopupSheet
import io.github.ljmerza.nebrio.ui.components.ScreenFrame
import io.github.ljmerza.nebrio.ui.components.screenBottom
import io.github.ljmerza.nebrio.ui.components.screenPadding
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.theme.Prose

/** Agents & providers › an agent's Settings › Skills, as the phone lays it out: one list, a sheet for a skill (SkillsParts.kt in `:sharedui`). */
@Composable
fun SkillsScreen(hub: Station, agent: String, onBack: () -> Unit) {
    val bottom = screenBottom()
    val server = hub.computer.name
    val state = rememberSkillsState(hub, agent)
    var picking by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<SkillRow?>(null) }
    // In the kit's look (docs/DESIGN.md, "The kit"): its pieces and what's still the older kit inside draw in it.
    KitScreen {
    ScreenFrame(sourceKey = "skills:$agent", title = stringResource(if (state.codex) R.string.sk_title_codex else R.string.sk_title_claude), subtitle = server, onBack = onBack) { top, source ->
        LazyColumn(
            Modifier.fillMaxSize().then(source),
            contentPadding = screenPadding(top = top, bottom = bottom + 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val r = state.reply
            when {
                r == null -> item(key = "loading") { BusyLine(stringResource(R.string.pulling), Modifier.padding(vertical = 8.dp)) }
                r.isFailure -> item(key = "failure") { PageFailure(r.exceptionOrNull(), Str.sk_err) { state.again() } }
                else -> {
                    val data = r.getOrThrow()
                    item(key = "intro") { SkillsIntro(state.codex) }
                    if (!state.codex) item(key = "folder") { FolderCard(agentFolderName(data.folders, state.folder)) { picking = true } }
                    state.trouble?.let { t -> item(key = "trouble") { Prose(t, style = Lettering.fine, color = Hue.caution) } }
                    if (data.skills.isEmpty()) item(key = "none") { Prose(stringResource(R.string.sk_none), style = Lettering.main, color = Hue.textMuted, modifier = Modifier.padding(vertical = 8.dp)) }
                    for ((from, rows) in data.skills.groupBy { it.source ?: "" }) {
                        item(key = "seam-$from") { SkillSource(from) }
                        item(key = "card-$from") { SkillCard(state, rows, chosen = null) { open = it } }
                    }
                }
            }
        }
    }
    }
    if (picking) FolderSheet(state.reply?.getOrNull()?.folders.orEmpty(), state.folder, { picking = false }) { state.folder = it; picking = false }
    open?.let { s ->
        PopupSheet(s.name, { open = null }) {
            SkillDetail(s, state.reply?.getOrNull()?.states.orEmpty(), onSame = { open = null }) { picked ->
                open = null
                state.pick(s, picked)
            }
        }
    }
}
