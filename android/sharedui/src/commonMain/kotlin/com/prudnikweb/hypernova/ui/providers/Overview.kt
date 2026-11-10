package com.prudnikweb.hypernova.ui.providers

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.providers.AgentUpdate
import com.prudnikweb.hypernova.data.providers.Backend
import com.prudnikweb.hypernova.data.providers.BackendKind
import com.prudnikweb.hypernova.data.providers.BackendTroubleKind
import com.prudnikweb.hypernova.data.providers.BackendWords
import com.prudnikweb.hypernova.data.providers.ClaudeFacts
import com.prudnikweb.hypernova.data.providers.CodexFacts
import com.prudnikweb.hypernova.data.providers.OverviewFacts
import com.prudnikweb.hypernova.data.providers.Reply
import com.prudnikweb.hypernova.data.providers.codexIsOutdated

/** What the overview page asks of its host. */
class OverviewHost(
    val refreshSpend: suspend (backendId: String) -> Unit,
    val setBackgroundSessions: suspend (Boolean) -> Reply<Unit>,
    val setCodexInUse: suspend (Boolean) -> Reply<Unit>,
    val openAgentSettings: (AgentId) -> Unit,
    val openEditor: (backendId: String?, kind: BackendKind) -> Unit,
    val openPage: (url: String) -> Boolean,
    val copy: (String) -> Unit,
    val say: (String) -> Unit,
    val shortModelName: (String) -> String,
    val clockWords: (Long) -> String,
    val updateAgent: (AgentId) -> Unit = {},
)

/** The page of agents and providers. Scrolls by itself, fills the space given, draws no background. */
@Composable
fun AgentsAndBackendsPage(
    facts: OverviewFacts,
    look: ProvidersLook,
    host: OverviewHost,
    nowMs: Long,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val currentHost by rememberUpdatedState(host)
    LaunchedEffect(Unit) {
        facts.backends
            .filter { it.kind == BackendKind.OpenRouter && it.keyStored }
            .forEach { b ->
                launch {
                    try {
                        currentHost.refreshSpend(b.id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        // A failed refresh does nothing.
                    }
                }
            }
    }
    val openPage: (String) -> Unit = { url -> if (!host.openPage(url)) host.say(BackendWords.noBrowser) }

    LazyColumn(modifier.fillMaxSize(), contentPadding = contentPadding) {
        item(key = "claude") { ClaudeBlock(facts.claude, facts.server, look, host, openPage) }
        item(key = "codex") {
            CodexBlock(facts.codex, facts.claude.installed, facts.server, look, host, openPage, Modifier.padding(top = BandGap))
        }
        item(key = "providers-band") {
            HeaderBand(BackendWords.providersForClaudeCode, look, modifier = Modifier.padding(top = BandGap, bottom = 4.dp))
        }
        if (!facts.claude.installed) {
            item(key = "providers-none") {
                PageLine(BackendWords.withoutClaudeCode(facts.server), look.small, look.faint, look.side)
            }
        } else {
            item(key = "providers-intro") {
                PageLine(BackendWords.providersIntro, look.small, look.muted, look.side, Modifier.padding(bottom = 4.dp))
            }
            facts.backends.forEachIndexed { i, b ->
                item(key = "backend-$i-${b.id}") {
                    Column {
                        if (i > 0) Rule(look)
                        BackendRow(b, facts.claude, look, host, nowMs, openPage)
                    }
                }
            }
            item(key = "providers-add") {
                Column {
                    if (facts.backends.isNotEmpty()) Rule(look)
                    SideFlowRow(look) {
                        QuietButton(BackendWords.connectOpenRouter, look, onClick = {
                            host.openEditor(null, BackendKind.OpenRouter)
                        }, start = 0.dp, end = 0.dp)
                        QuietButton(BackendWords.connectAnotherService, look, onClick = {
                            host.openEditor(null, BackendKind.Compatible)
                        }, start = 0.dp, end = 0.dp)
                    }
                }
            }
        }
    }
}

/** The start of an agent's block: a header band with its name, then its maker and version. */
@Composable
private fun AgentTopRow(name: String, present: Boolean, maker: String, version: String?, look: ProvidersLook) {
    HeaderBand(name, look, if (present) look.ink else look.muted)
    PageWords(
        BackendWords.makerLine(maker, version),
        look.small,
        look.faint,
        Modifier.fillMaxWidth().padding(start = look.side, end = look.side, top = RowVertical),
    )
}

/** A switch that follows a tap at once while the server answers, then follows the server again. */
@Composable
private fun ServerSwitch(
    title: String,
    description: String,
    serverValue: Boolean,
    look: ProvidersLook,
    set: suspend (Boolean) -> Reply<Unit>,
    failureWords: (Boolean) -> String,
    say: (String) -> Unit,
) {
    var pending by remember { mutableStateOf<Boolean?>(null) }
    val scope = rememberCoroutineScope()
    val currentSet by rememberUpdatedState(set)
    val currentSay by rememberUpdatedState(say)
    SwitchRow(
        title = title,
        description = description,
        on = pending ?: serverValue,
        waiting = pending != null,
        look = look,
        onToggle = { wanted ->
            if (pending == null) {
                pending = wanted
                scope.launch {
                    val reply = try {
                        currentSet(wanted)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        Reply.Declined(null, "")
                    }
                    pending = null
                    if (reply is Reply.Declined) {
                        currentSay(reply.message.takeIf { it.isNotBlank() } ?: failureWords(wanted))
                    }
                }
            }
        },
    )
}

@Composable
private fun ClaudeBlock(
    claude: ClaudeFacts,
    server: String,
    look: ProvidersLook,
    host: OverviewHost,
    openPage: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        AgentTopRow(
            BackendWords.claudeCode,
            claude.installed,
            BackendWords.anthropic,
            if (claude.installed) claude.version else null,
            look,
        )
        if (!claude.installed) {
            PageLine(BackendWords.notOnServer(server), look.small, look.faint, look.side, Modifier.padding(bottom = RowVertical))
            return@Column
        }
        val account = BackendWords.claudeAccountWords(claude.account, claude.plan, server)
        val update = claude.update
        if (update == null) {
            PageLine(account.text, look.small, if (account.needsOwner) look.warning else look.muted, look.side, Modifier.padding(bottom = RowVertical))
        } else {
            PageLine(account.text, look.small, if (account.needsOwner) look.warning else look.muted, look.side)
            UpdatePart(update, AgentId.Claude, look, host)
            Spacer(Modifier.height(RowVertical))
        }
        Rule(look)
        LinkRow(BackendWords.accountOnTheWeb, BackendWords.claudeWeb, look) { openPage(BackendWords.claudeWebUrl) }
        Rule(look)
        LinkRow(BackendWords.agentSettings, BackendWords.claudeSettingsDescription, look) {
            host.openAgentSettings(AgentId.Claude)
        }
        val background = claude.backgroundSessions
        if (background != null) {
            Rule(look)
            ServerSwitch(
                title = BackendWords.claudeAgentsSwitch,
                description = BackendWords.claudeAgentsSwitchDescription(server),
                serverValue = background,
                look = look,
                set = host.setBackgroundSessions,
                failureWords = { BackendWords.switchFailed },
                say = host.say,
            )
        }
    }
}

/** A newer version of [agent]: what it is, then how to get it (or that it's on its way). */
@Composable
private fun UpdatePart(update: AgentUpdate, agent: AgentId, look: ProvidersLook, host: OverviewHost) {
    PageLine(BackendWords.versionAvailable(update.latest), look.small, look.accent, look.side)
    val command = update.command
    when {
        update.updating -> PageLine(BackendWords.updatingTo(update.latest), look.small, look.muted, look.side)
        update.canUpdate -> QuietButton(BackendWords.updateTo(update.latest), look, onClick = { host.updateAgent(agent) })
        !command.isNullOrBlank() -> CommandToCopy(BackendWords.toUpdate, command, look, host.copy, host.say)
        else -> PageLine(BackendWords.cantUpdateHere, look.small, look.muted, look.side)
    }
}

@Composable
private fun CodexBlock(
    codex: CodexFacts?,
    claudeInstalled: Boolean,
    server: String,
    look: ProvidersLook,
    host: OverviewHost,
    openPage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        AgentTopRow(BackendWords.codex, codex != null, BackendWords.openAi, codex?.version, look)
        if (codex == null) {
            PageLine(BackendWords.notOnServer(server), look.small, look.faint, look.side)
            CommandToCopy(BackendWords.toInstall, BackendWords.installCodexCommand, look, host.copy, host.say)
            return@Column
        }
        var commandShown = false
        when {
            codexIsOutdated(codex) -> {
                PageLine(BackendWords.codexTooOld(codex.version, codex.oldestAllowed), look.small, look.warning, look.side)
                CommandToCopy(BackendWords.toUpdate, BackendWords.updateCodexCommand, look, host.copy, host.say)
                commandShown = true
            }
            !codex.inUse -> PageLine(BackendWords.codexOff, look.small, look.faint, look.side)
            codex.signIn?.isSignedIn == false -> {
                PageLine(BackendWords.codexSignedOut(server), look.small, look.warning, look.side)
                CommandToCopy(BackendWords.toSignIn, BackendWords.signInCodexCommand, look, host.copy, host.say)
                commandShown = true
            }
            codex.signIn?.isSignedIn == true ->
                PageLine(BackendWords.codexAccountWords(codex.signIn), look.small, look.muted, look.side)
            else -> Unit
        }
        val problem = codex.problem
        if (!problem.isNullOrBlank() && !commandShown && (codex.inUse || !codex.usable)) {
            PageLine(problem, look.small, look.warning, look.side)
        } else if (codex.inUse && codex.usable && !codex.reached) {
            PageLine(BackendWords.codexReaching(server), look.small, look.faint, look.side)
        }
        val update = codex.update
        if (update != null && !codexIsOutdated(codex)) UpdatePart(update, AgentId.Codex, look, host)
        Spacer(Modifier.height(RowVertical))
        Rule(look)
        LinkRow(BackendWords.accountOnTheWeb, BackendWords.codexWeb, look) { openPage(BackendWords.codexWebUrl) }
        Rule(look)
        LinkRow(BackendWords.agentSettings, BackendWords.codexSettingsDescription, look) {
            host.openAgentSettings(AgentId.Codex)
        }
        if (codex.usable || codex.inUse) {
            Rule(look)
            ServerSwitch(
                title = BackendWords.useCodexHere,
                description = BackendWords.codexSwitchDescription(claudeInstalled),
                serverValue = codex.inUse,
                look = look,
                set = host.setCodexInUse,
                failureWords = { on -> if (on) BackendWords.codexOnFailed else BackendWords.codexOffFailed },
                say = host.say,
            )
        }
    }
}

@Composable
private fun BackendRow(
    b: Backend,
    claude: ClaudeFacts,
    look: ProvidersLook,
    host: OverviewHost,
    nowMs: Long,
    openPage: (String) -> Unit,
) {
    val tappable = !b.included
    val openEditor = { host.openEditor(b.id, b.kind) }
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouch)
            .then(
                if (tappable) {
                    Modifier.clickable(role = Role.Button, onClickLabel = BackendWords.change, onClick = openEditor)
                } else {
                    Modifier
                },
            )
            .padding(vertical = RowVertical),
    ) {
        val pad = Modifier.padding(horizontal = look.side)
        PageWords(b.name, look.body, look.ink, pad)
        PageWords(BackendWords.kindAndAddress(b.kind, b.address), look.small, look.muted, pad)
        if (b.included) PageWords(BackendWords.includedDescription, look.small, look.muted, pad)

        val ids = listOf(b.picks.main, b.picks.opus, b.picks.sonnet, b.picks.haiku)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (ids.isNotEmpty()) {
            val names = ids.map { host.shortModelName(it) }.distinct()
            val description = BackendWords.modelsDescription(ids)
            PageWords(
                BackendWords.modelsLine(names),
                look.small,
                look.muted,
                pad.semantics { contentDescription = description },
            )
        }
        val detail = b.trouble?.detail
        if (!detail.isNullOrBlank()) PageWords(detail, look.small, look.muted, pad)

        val trouble = BackendWords.troubleLabel(b, claude.account, nowMs, host.clockWords)
        val spend = BackendWords.spendWords(b.spend, b.trouble)
        FlowRow(pad.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                b.included -> PageWords(BackendWords.included, look.small, look.accent)
                b.keyStored -> PageWords(BackendWords.keyStored, look.small, look.accent)
                else -> PageWords(BackendWords.noKeyYet, look.small, look.warning)
            }
            if (trouble != null) {
                val calm = b.included && !BackendWords.claudeAccountNeedsOwner(claude.account)
                PageWords(trouble, look.small, if (calm) look.muted else look.warning)
            }
            if (spend != null) {
                val gone = b.trouble?.kind == BackendTroubleKind.OutOfCredit
                PageWords(spend, look.small, if (gone) look.warning else look.muted)
            }
        }
        when {
            b.trouble?.kind == BackendTroubleKind.OutOfCredit && b.kind == BackendKind.OpenRouter ->
                QuietButton(BackendWords.topUp, look, onClick = { openPage(BackendWords.topUpUrl) })
            b.trouble?.kind == BackendTroubleKind.KeyRejected && tappable ->
                QuietButton(BackendWords.replaceTheKey, look, onClick = openEditor)
        }
    }
}
