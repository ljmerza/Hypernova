package io.github.ljmerza.nebrio.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.AgentSettingsReply
import io.github.ljmerza.nebrio.data.AgentSettingsTooOld
import io.github.ljmerza.nebrio.data.AgentUpdateJob
import io.github.ljmerza.nebrio.data.AgentVersion
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.agentVersion
import io.github.ljmerza.nebrio.data.checkAgentVersion
import io.github.ljmerza.nebrio.data.providers.BackendWords
import io.github.ljmerza.nebrio.data.updateAgent
import io.github.ljmerza.nebrio.ui.LocalAffirm
import io.github.ljmerza.nebrio.ui.components.BusyLine
import io.github.ljmerza.nebrio.ui.components.Button
import io.github.ljmerza.nebrio.ui.components.ButtonKind
import io.github.ljmerza.nebrio.ui.components.Card
import io.github.ljmerza.nebrio.ui.components.KitScreen
import io.github.ljmerza.nebrio.ui.components.ThinRule
import io.github.ljmerza.nebrio.ui.platform.rememberCopier
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.platform.wordsNow
import io.github.ljmerza.nebrio.ui.providers.CommandToCopy
import io.github.ljmerza.nebrio.ui.providers.providersLook
import io.github.ljmerza.nebrio.ui.LocalFlash
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.theme.Prose
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** While an update runs, how often this page asks again. Coming back to the page asks at once. */
const val UPDATE_POLL_MS = 2_500L

/** A fact of the version card, in the app's own row for one: what it is, its value, the value's colour and a line under them. */
typealias VersionFact = @Composable (label: String, value: String, color: Color, body: String?) -> Unit

/**
 * An agent's Settings › Version (owner: "also add ability to check and update
 * Claude code and codex"). What [hub]'s server has, a check when asked, and an update behind a confirm. The
 * update runs on the server whether or not this page is open, so its result is here on return.
 */
@Composable
fun AgentVersionPart(hub: Station, agent: String, fact: VersionFact) {
    val words = wordsNow()
    val toast = LocalFlash.current
    val copier = rememberCopier()
    val confirm = LocalAffirm.current
    val scope = rememberCoroutineScope()
    val server = hub.computer.name
    val name = stringResource(if (agent == AgentSettingsReply.CODEX) Str.engine_worker_codex else Str.engine_worker_claude)
    var view by remember(hub, agent) { mutableStateOf<AgentVersion?>(null) }
    var tooOld by remember(hub, agent) { mutableStateOf(false) }
    var trouble by remember(hub, agent) { mutableStateOf<String?>(null) }
    var checking by remember(hub, agent) { mutableStateOf(false) }
    var showOutput by remember(hub, agent) { mutableStateOf(false) }
    fun took(r: Result<AgentVersion>) {
        r.onSuccess {
            view = it
            trouble = null
        }.onFailure { e ->
            if (e is AgentSettingsTooOld) tooOld = true
            trouble = e.message?.takeIf { it.isNotBlank() } ?: words.getString(Str.av_err)
        }
    }
    LaunchedEffect(hub, agent, hub.agentSettingsVersion) { took(hub.agentVersion(agent)) }
    val current = view
    val updating = current?.updating == true
    LaunchedEffect(hub, agent, updating) {
        while (updating) {
            delay(UPDATE_POLL_MS)
            hub.agentVersion(agent).onSuccess { view = it }
        }
    }
    // The kit's look wherever it's drawn (docs/DESIGN.md, "The kit").
    KitScreen { Card(Modifier.fillMaxWidth()) {
        Column {
            if (tooOld) {
                // Trying again can't make an older server newer.
                Prose(stringResource(Str.av_too_old, server, name), style = Lettering.fine, color = Hue.caution, modifier = Modifier.padding(vertical = 10.dp))
                return@Column
            }
            if (current != null && !current.installed) {
                Prose(BackendWords.notOnServer(server), style = Lettering.fine, color = Hue.textDim, modifier = Modifier.padding(vertical = 10.dp))
                return@Column
            }
            if (current != null) {
                fact(stringResource(Str.av_installed), current.version ?: stringResource(Str.av_unknown), Hue.text, current.words?.let { stringResource(Str.av_installed_with, it) })
                current.latest?.let { latest ->
                    ThinRule(Modifier.fillMaxWidth())
                    fact(
                        stringResource(Str.av_newest), latest, if (current.newer) Hue.caution else Hue.textMuted,
                        if (current.newer) current.channel?.takeIf { it == STABLE }?.let { stringResource(Str.av_on_stable) } else stringResource(Str.av_nothing_newer),
                    )
                }
                Words(current.problem, amber = true)
                if (!updating) Words(current.why, amber = true)
                // The row brings its own side margin, and this card has one already.
                if (!updating) current.command?.let { command ->
                    CommandToCopy(stringResource(Str.av_run), command, providersLook(16.dp), { copier.copy("Nebrio", it) }, { toast(it) }, Modifier.offset(x = (-16).dp))
                }
                if (current.autoUpdates == true && current.canUpdate) Words(stringResource(Str.av_also_itself, name), amber = false)
                current.job?.let { job -> JobPart(job, showOutput) { showOutput = !showOutput } }
            }
            Words(trouble, amber = true)
            if (checking) BusyLine(stringResource(Str.av_checking), Modifier.padding(vertical = 6.dp))
            if (!updating) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                    Button(stringResource(Str.av_check), {
                        checking = true
                        trouble = null
                        scope.launch {
                            took(hub.checkAgentVersion(agent))
                            checking = false
                        }
                    }, enabled = !checking)
                    if (current?.canUpdate == true) {
                        val latest = current.latest.orEmpty()
                        Button(stringResource(Str.av_update, latest), {
                            confirm(agentUpdateQuestion(words, server, name, current) {
                                scope.launch {
                                    trouble = null
                                    took(hub.updateAgent(agent))
                                }
                            })
                        }, kind = ButtonKind.Main, enabled = !checking)
                    }
                }
            }
        }
    } }
}

/** How the update is doing, or how it ended, and what the updater itself said on request. */
@Composable
private fun JobPart(job: AgentUpdateJob, showOutput: Boolean, onToggle: () -> Unit) {
    ThinRule(Modifier.fillMaxWidth())
    if (job.running) {
        BusyLine(stringResource(Str.av_updating), Modifier.padding(vertical = 8.dp))
        Output(job.output.takeLast(RUNNING_LINES))
        Spacer(Modifier.height(8.dp))
        return
    }
    Words(job.message, amber = job.state != AgentUpdateJob.UPDATED)
    if (job.output.isNotEmpty()) {
        Button(stringResource(if (showOutput) Str.av_output_hide else Str.av_output_show), onToggle)
        if (showOutput) {
            Spacer(Modifier.height(6.dp))
            Output(job.output)
        }
    }
}

@Composable
private fun Output(lines: List<String>) {
    if (lines.isEmpty()) return
    Prose(lines.joinToString("\n"), style = Lettering.codeSmall, color = Hue.textDim)
}

@Composable
private fun Words(text: String?, amber: Boolean) {
    if (text.isNullOrBlank()) return
    Prose(text, style = Lettering.fine, color = if (amber) Hue.caution else Hue.textDim, modifier = Modifier.padding(vertical = 6.dp))
}

private const val STABLE = "stable"
private const val RUNNING_LINES = 6
