package io.github.ljmerza.nebrio.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import io.github.ljmerza.nebrio.data.AgentSettingsReply
import io.github.ljmerza.nebrio.data.AgentVersion
import io.github.ljmerza.nebrio.data.AreYouSure
import io.github.ljmerza.nebrio.data.BackendForm
import io.github.ljmerza.nebrio.data.BackendLlms
import io.github.ljmerza.nebrio.data.IdentityText
import io.github.ljmerza.nebrio.data.LlmNames
import io.github.ljmerza.nebrio.data.Plural
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.Strings
import io.github.ljmerza.nebrio.data.agentVersion
import io.github.ljmerza.nebrio.data.providers.keyCheck
import io.github.ljmerza.nebrio.data.providers.offer
import io.github.ljmerza.nebrio.data.providers.pageReply
import io.github.ljmerza.nebrio.data.providers.savedBackend
import io.github.ljmerza.nebrio.data.providers.wire
import io.github.ljmerza.nebrio.data.updateAgent
import io.github.ljmerza.nebrio.ui.LocalAffirm
import io.github.ljmerza.nebrio.ui.LocalFlash
import io.github.ljmerza.nebrio.ui.platform.wordsNow
import io.github.ljmerza.nebrio.ui.providers.AgentId
import io.github.ljmerza.nebrio.ui.providers.EditorHost
import io.github.ljmerza.nebrio.ui.providers.OverviewHost
import io.github.ljmerza.nebrio.ui.providers.ProvidersLook
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.theme.Spacing
import kotlinx.coroutines.launch

/** The app's colours and lettering for the shared agents-and-providers pages (`ui/providers`), whichever app frames them. */
fun providersLook(side: Dp = Spacing.side) = ProvidersLook(
    band = Hue.text.copy(alpha = 0.09f),
    ink = Hue.text, muted = Hue.textMuted, faint = Hue.textDim, accent = Hue.highlight, warning = Hue.caution, danger = Hue.alarm, rule = Hue.rule,
    heading = Lettering.main, body = Lettering.fine, small = Lettering.fine.copy(fontSize = 12.sp, lineHeight = 16.sp), code = Lettering.codeSmall,
    side = side,
)

/**
 * What the overview page asks, of [hub]. The app says how to open a provider's editor, an agent's settings, a web page and how to copy. [openPage]
 * answers false where nothing opens a page.
 */
@Composable
fun providersOverviewHost(
    hub: Station,
    nowMs: Long,
    openEditor: (id: String?, kind: String) -> Unit,
    openAgentSettings: (agent: String) -> Unit,
    openPage: (url: String) -> Boolean,
    copy: (String) -> Unit,
): OverviewHost {
    val toast = LocalFlash.current
    val confirm = LocalAffirm.current
    val scope = rememberCoroutineScope()
    val words = wordsNow()
    // The same confirm and update as the agent's Settings › Version: its
    // view is read fresh first, which runs only `--version` on the server, so the confirm says what that section would.
    val updateAgent: (AgentId) -> Unit = { id ->
        val agent = if (id == AgentId.Claude) AgentSettingsReply.CLAUDE else AgentSettingsReply.CODEX
        val name = words.getString(if (id == AgentId.Claude) Str.engine_worker_claude else Str.engine_worker_codex)
        fun said(e: Throwable) = toast(e.message?.takeIf { it.isNotBlank() } ?: words.getString(Str.av_err))
        scope.launch {
            hub.agentVersion(agent).onSuccess { v ->
                when {
                    v.updating -> toast(words.getString(Str.av_updating))
                    v.canUpdate -> confirm(
                        agentUpdateQuestion(words, hub.computer.name, name, v) {
                            scope.launch {
                                hub.updateAgent(agent).onSuccess { toast(words.getString(Str.av_updating)) }.onFailure(::said)
                            }
                        },
                    )
                    // Nothing to update from here after all: the Version section says why.
                    else -> openAgentSettings(agent)
                }
            }.onFailure(::said)
        }
    }
    return OverviewHost(
        refreshSpend = { hub.checkBackend(it) },
        setBackgroundSessions = { on -> hub.setClaudeAgents(on).pageReply {} },
        setCodexInUse = { on -> hub.switchCodex(on).pageReply {} },
        openAgentSettings = { openAgentSettings(if (it == AgentId.Claude) AgentSettingsReply.CLAUDE else AgentSettingsReply.CODEX) },
        openEditor = { id, kind -> openEditor(id, kind.wire()) },
        openPage = openPage,
        copy = copy,
        say = { toast(it) },
        shortModelName = LlmNames::short,
        clockWords = { IdentityText.timeText(words, it, nowMs) },
        updateAgent = updateAgent,
    )
}

/** What the editor asks, of [hub], for a provider of the wire's [kind]; [finish] is told what to say once it's done with. */
fun providerEditorHost(hub: Station, kind: String, openPage: (url: String) -> Boolean, finish: (note: String) -> Unit) = EditorHost(
    loadOffers = { hub.llms().getOrNull()?.map { it.offer() } },
    check = { _, address, key, backendId -> hub.checkNewBackend(kind, address, key, backendId).pageReply { it.keyCheck() } },
    save = { backendId, draft ->
        hub.saveBackend(
            backendId,
            BackendForm(draft.name, kind, draft.address, draft.key, BackendLlms(draft.picks.main, draft.picks.opus, draft.picks.sonnet, draft.picks.haiku)),
        ).pageReply { it.savedBackend() }
    },
    remove = { backendId -> hub.deleteBackend(backendId).pageReply {} },
    sessionsUsing = { backendId -> hub.chats.count { it.backendRef == backendId } },
    openPage = openPage,
    finish = finish,
)

/**
 * The confirm before an agent's update, the same from its Version section and from Agents & providers: what changes and how, what's running,
 * what the update does to it, and any warning. [go] runs only after it's confirmed.
 */
fun agentUpdateQuestion(words: Strings, server: String, name: String, current: AgentVersion, go: () -> Unit): AreYouSure {
    val latest = current.latest.orEmpty()
    val parts = listOfNotNull(
        words.getString(Str.av_confirm_what, name, current.version ?: words.getString(Str.av_unknown), latest, current.words.orEmpty()),
        current.running.takeIf { it > 0 }?.let { words.getQuantityString(Plural.av_confirm_running, it, it) },
        current.effect,
        current.warning,
    )
    return AreYouSure(
        heading = words.getString(Str.pl_run_title, server),
        mainText = parts.joinToString("\n\n"),
        intent = words.getString(Str.pl_run_action),
        risky = true,
        onYes = go,
    )
}
