package com.prudnikweb.hypernova.ui.settings

import androidx.compose.ui.unit.Dp
import com.prudnikweb.hypernova.ui.theme.Spacing
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Account
import com.prudnikweb.hypernova.data.AccountWords
import com.prudnikweb.hypernova.data.AgentSettingsReply
import com.prudnikweb.hypernova.data.AgentUpdateNotice
import com.prudnikweb.hypernova.data.Balance
import com.prudnikweb.hypernova.data.CodexAccount
import com.prudnikweb.hypernova.data.CodexState
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.ModelList
import com.prudnikweb.hypernova.data.ModelNames
import com.prudnikweb.hypernova.data.Provider
import com.prudnikweb.hypernova.data.ProviderCheck
import com.prudnikweb.hypernova.data.ProviderInput
import com.prudnikweb.hypernova.data.ProviderModels
import com.prudnikweb.hypernova.data.ProviderRefused
import com.prudnikweb.hypernova.data.ProviderSaved
import com.prudnikweb.hypernova.data.ProviderStatus
import com.prudnikweb.hypernova.data.agentVersion
import com.prudnikweb.hypernova.data.claudeAvailable
import com.prudnikweb.hypernova.data.updateAgent
import com.prudnikweb.hypernova.data.providers.AccountSummary
import com.prudnikweb.hypernova.data.providers.AgentUpdate
import com.prudnikweb.hypernova.data.providers.Backend
import com.prudnikweb.hypernova.data.providers.BackendKind
import com.prudnikweb.hypernova.data.providers.BackendTrouble
import com.prudnikweb.hypernova.data.providers.BackendTroubleKind
import com.prudnikweb.hypernova.data.providers.BackendWords
import com.prudnikweb.hypernova.data.providers.ClaudeAccountState
import com.prudnikweb.hypernova.data.providers.ClaudeFacts
import com.prudnikweb.hypernova.data.providers.CodexFacts
import com.prudnikweb.hypernova.data.providers.CodexSignIn
import com.prudnikweb.hypernova.data.providers.KeyCheck
import com.prudnikweb.hypernova.data.providers.KeyCheckState
import com.prudnikweb.hypernova.data.providers.ModelOffer
import com.prudnikweb.hypernova.data.providers.ModelPicks
import com.prudnikweb.hypernova.data.providers.OfferedModel
import com.prudnikweb.hypernova.data.providers.OverviewFacts
import com.prudnikweb.hypernova.data.providers.Reply
import com.prudnikweb.hypernova.data.providers.SavedBackend
import com.prudnikweb.hypernova.data.providers.Spend
import com.prudnikweb.hypernova.data.providers.SpendReadError
import com.prudnikweb.hypernova.data.strings
import com.prudnikweb.hypernova.ui.LocalConfirm
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.ui.components.ScreenScaffold
import com.prudnikweb.hypernova.ui.components.screenBottom
import com.prudnikweb.hypernova.ui.platform.rememberCopier
import com.prudnikweb.hypernova.ui.providers.AgentId
import com.prudnikweb.hypernova.ui.providers.AgentsAndBackendsPage
import com.prudnikweb.hypernova.ui.providers.BackendEditorPage
import com.prudnikweb.hypernova.ui.providers.CommandToCopy
import com.prudnikweb.hypernova.ui.providers.EditorHost
import com.prudnikweb.hypernova.ui.providers.OverviewHost
import com.prudnikweb.hypernova.ui.providers.ProvidersLook
import com.prudnikweb.hypernova.ui.providers.rememberBackendEditor
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.Type
import kotlinx.coroutines.launch

/** The phone's frame for the shared agents-and-providers pages (`ui/providers` in `:sharedui`): the top bar, the back gesture, and the hub's calls and models in the part's words. */
private fun phoneProvidersLook(side: Dp = Spacing.side) = ProvidersLook(
    band = HN.ink.copy(alpha = 0.09f),
    ink = HN.ink, muted = HN.inkMuted, faint = HN.inkDim, accent = HN.accent, warning = HN.amber, danger = HN.danger, rule = HN.line,
    heading = Type.body, body = Type.small, small = Type.small.copy(fontSize = 12.sp, lineHeight = 16.sp), code = Type.monoSmall,
    side = side,
)

private fun kindOf(kind: String) = when (kind) {
    "anthropic" -> BackendKind.Subscription
    "openrouter" -> BackendKind.OpenRouter
    else -> BackendKind.Compatible
}

private fun BackendKind.wire() = when (this) {
    BackendKind.Subscription -> "anthropic"
    BackendKind.OpenRouter -> "openrouter"
    BackendKind.Compatible -> "self_hosted"
}

private fun Balance.spend() = Spend(
    remaining, usedToday, freeLeft, freeLimit,
    when (error) {
        null -> null
        "key_refused" -> SpendReadError.KeyRejected
        else -> SpendReadError.Unreachable
    },
)

private fun Provider.backend() = Backend(
    id, name, kindOf(kind), baseUrl, hasKey,
    ModelPicks(models.default.orEmpty(), models.opus.orEmpty(), models.sonnet.orEmpty(), models.haiku.orEmpty()),
    builtIn,
    status?.let {
        val trouble = when (it.state) {
            ProviderStatus.NO_CREDIT -> BackendTroubleKind.OutOfCredit
            ProviderStatus.BAD_KEY -> BackendTroubleKind.KeyRejected
            ProviderStatus.LIMITED -> BackendTroubleKind.Throttled
            ProviderStatus.DOWN -> BackendTroubleKind.Silent
            else -> BackendTroubleKind.Other
        }
        BackendTrouble(trouble, it.text, it.budget, it.resetsAt)
    },
    balance?.spend(),
)

private fun Account.claudeState(now: Long) = when (state) {
    Account.OK -> ClaudeAccountState.Fine
    Account.LIMITED -> if (resting(now) != null) ClaudeAccountState.Resting else ClaudeAccountState.Fine
    Account.LOGGED_OUT -> ClaudeAccountState.SignedOut
    Account.NO_SUBSCRIPTION -> ClaudeAccountState.PlanEnded
    Account.ON_HOLD -> ClaudeAccountState.OnHold
    Account.NO_CREDIT -> ClaudeAccountState.OutOfCredit
    else -> ClaudeAccountState.Unknown
}

internal fun claudeAccountSummary(a: Account, server: String): AccountSummary =
    BackendWords.claudeAccountWords(a.claudeState(System.currentTimeMillis()), a.plan, server)

internal fun codexSignIn(a: CodexAccount) = CodexSignIn(a.signedIn, a.paid, a.planType)

private fun AgentUpdateNotice.facts() = AgentUpdate(latest, canUpdate, command, updating)

private fun CodexState.facts() = CodexFacts(available, enabled, connected, version, min, problem, account?.let(::codexSignIn), update?.facts())

private fun ProviderCheck.keyCheck() = KeyCheck(
    when (state) {
        ProviderCheck.OK -> KeyCheckState.Works
        ProviderCheck.BAD_KEY -> KeyCheckState.KeyRejected
        ProviderCheck.NO_CREDIT -> KeyCheckState.NoCredit
        ProviderCheck.LIMITED -> KeyCheckState.Throttled
        ProviderCheck.NOT_FOUND -> KeyCheckState.WrongServer
        else -> KeyCheckState.NoAnswer
    },
    text, models.orEmpty(), balance?.spend(),
)

private fun ProviderSaved.saved() = SavedBackend(provider.backend(), check?.keyCheck(), keyDropped)

private fun ModelList.offer() = ModelOffer(providerId, models.map { OfferedModel(it.model, it.value, it.name) })

private fun <T, R> Result<T>.reply(map: (T) -> R): Reply<R> = fold(
    onSuccess = { Reply.Done(map(it)) },
    onFailure = { e -> Reply.Declined((e as? ProviderRefused)?.code, e.message.orEmpty()) },
)

private fun open(context: android.content.Context, url: String): Boolean =
    runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }.isSuccess

/**
 * A command to run on the server, as the agents' pages show it, for the phone's other pages. [side]: where its words start,
 * the screen's side margin unless it sits in a card, where it's the card's own padding.
 */
@Composable
internal fun PhoneCommandRow(label: String, command: String, modifier: Modifier = Modifier, side: Dp = Spacing.side) {
    val copier = rememberCopier()
    val toast = LocalToast.current
    CommandToCopy(label, command, remember(side) { phoneProvidersLook(side) }, { copier.copy("Hypernova", it) }, { toast(it) }, modifier)
}

@Composable
fun ProvidersScreen(hub: Hub, onBack: () -> Unit, onEdit: (id: String?, kind: String) -> Unit, onAgentSettings: (agent: String) -> Unit = {}) {
    val context = LocalContext.current
    val toast = LocalToast.current
    val copier = rememberCopier()
    val look = remember { phoneProvidersLook() }
    val bottom = screenBottom()
    val nowMs = System.currentTimeMillis()
    val facts = OverviewFacts(
        server = hub.mac.name,
        claude = ClaudeFacts(
            installed = hub.claudeAvailable,
            version = (hub.claude?.version ?: hub.mac.claudeVersion)?.takeIf { hub.claudeAvailable },
            account = hub.account.claudeState(nowMs),
            plan = hub.account.plan,
            backgroundSessions = hub.claude?.agents,
            update = hub.claude?.update?.facts()?.takeIf { hub.claudeAvailable },
        ),
        codex = hub.codex?.facts(),
        backends = hub.providers.map { it.backend() },
    )
    val confirm = LocalConfirm.current
    val scope = rememberCoroutineScope()
    val names = mapOf(AgentId.Claude to stringResource(R.string.cx_agent_claude), AgentId.Codex to stringResource(R.string.cx_agent_codex))
    // The same confirm and update as the agent's Settings › Version (docs/DECISIONS.md, "A daily look for a newer agent"): its
    // view is read fresh first, which runs only `--version` on the server, so the confirm says what that section would.
    val updateAgent: (AgentId) -> Unit = { id ->
        val agent = if (id == AgentId.Claude) AgentSettingsReply.CLAUDE else AgentSettingsReply.CODEX
        scope.launch {
            hub.agentVersion(agent).onSuccess { v ->
                when {
                    v.updating -> toast(context.getString(R.string.av_updating))
                    v.canUpdate -> confirmAgentUpdate(context, confirm, toast, hub.mac.name, names.getValue(id), v) {
                        scope.launch {
                            hub.updateAgent(agent)
                                .onSuccess { toast(context.getString(R.string.av_updating)) }
                                .onFailure { e -> toast(e.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.av_err)) }
                        }
                    }
                    // Nothing to update from here after all: the Version section says why.
                    else -> onAgentSettings(agent)
                }
            }.onFailure { e -> toast(e.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.av_err)) }
        }
    }
    val host = OverviewHost(
        refreshSpend = { hub.checkProvider(it) },
        setBackgroundSessions = { on -> hub.setClaudeAgents(on).reply {} },
        setCodexInUse = { on -> hub.setCodexEnabled(on).reply {} },
        openAgentSettings = { onAgentSettings(if (it == AgentId.Claude) AgentSettingsReply.CLAUDE else AgentSettingsReply.CODEX) },
        openEditor = { id, kind -> onEdit(id, kind.wire()) },
        openPage = { open(context, it) },
        copy = { copier.copy("Hypernova", it) },
        say = { toast(it) },
        shortModelName = ModelNames::chip,
        clockWords = { AccountWords.clock(context.strings, it, nowMs) },
        updateAgent = updateAgent,
    )
    ScreenScaffold(sourceKey = "providers", title = stringResource(R.string.providers), onBack = onBack) { top, source ->
        AgentsAndBackendsPage(facts, look, host, nowMs, Modifier.then(source), PaddingValues(top = top, bottom = bottom + 32.dp))
    }
}

@Composable
fun ProviderEditScreen(hub: Hub, id: String?, kind: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val toast = LocalToast.current
    val look = remember { phoneProvidersLook() }
    val bottom = screenBottom()
    val host = EditorHost(
        loadOffers = { hub.models().getOrNull()?.map { it.offer() } },
        check = { _, address, key, backendId -> hub.checkNewProvider(kind, address, key, backendId).reply { it.keyCheck() } },
        save = { backendId, draft ->
            hub.saveProvider(
                backendId,
                ProviderInput(draft.name, kind, draft.address, draft.key, ProviderModels(draft.picks.main, draft.picks.opus, draft.picks.sonnet, draft.picks.haiku)),
            ).reply { it.saved() }
        },
        remove = { backendId -> hub.deleteProvider(backendId).reply {} },
        sessionsUsing = { backendId -> hub.sessions.count { it.providerId == backendId } },
        openPage = { open(context, it) },
        finish = { note ->
            toast(note)
            onBack()
        },
    )
    val state = rememberBackendEditor(id, kindOf(kind), hub.providers.map { it.backend() }, host)
    BackHandler(enabled = state.pickingFor != null) { state.closePicker() }
    ScreenScaffold(sourceKey = "provider:${id ?: kind}", title = state.title, onBack = { if (state.pickingFor != null) state.closePicker() else onBack() }) { top, source ->
        BackendEditorPage(state, look, Modifier.then(source), PaddingValues(top = top, bottom = bottom + 32.dp))
    }
}
