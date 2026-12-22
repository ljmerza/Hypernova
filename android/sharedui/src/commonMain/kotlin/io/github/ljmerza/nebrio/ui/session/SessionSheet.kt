package io.github.ljmerza.nebrio.ui.session

import io.github.ljmerza.nebrio.data.Strings
import io.github.ljmerza.nebrio.data.compactCount
import io.github.ljmerza.nebrio.ui.components.choiceShape
import io.github.ljmerza.nebrio.ui.platform.SharedUi

import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.Plural
import io.github.ljmerza.nebrio.ui.platform.wordsNow
import io.github.ljmerza.nebrio.data.ChatSpend
import io.github.ljmerza.nebrio.data.ChatCalls
import io.github.ljmerza.nebrio.data.WentBack
import io.github.ljmerza.nebrio.data.startedFrom
import io.github.ljmerza.nebrio.data.starterOf
import io.github.ljmerza.nebrio.ui.home.startedBySaid
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import io.github.ljmerza.nebrio.ui.platform.pluralStringResource
import io.github.ljmerza.nebrio.ui.platform.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.ClaudeEffort
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.LlmNames
import io.github.ljmerza.nebrio.data.OutdatedClaude
import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.data.WorkerRecord
import io.github.ljmerza.nebrio.ui.LocalLauncher
import io.github.ljmerza.nebrio.ui.LocalFlash
import io.github.ljmerza.nebrio.ui.components.Button
import io.github.ljmerza.nebrio.ui.components.ButtonKind
import io.github.ljmerza.nebrio.ui.components.TallyDots
import io.github.ljmerza.nebrio.ui.components.ShrinkRow
import io.github.ljmerza.nebrio.ui.components.Mark
import io.github.ljmerza.nebrio.ui.components.ThinRule
import io.github.ljmerza.nebrio.ui.components.Emblem
import io.github.ljmerza.nebrio.ui.components.DetailRow
import io.github.ljmerza.nebrio.ui.components.ListRow
import io.github.ljmerza.nebrio.ui.components.ModeBadge
import io.github.ljmerza.nebrio.ui.components.LlmChip
import io.github.ljmerza.nebrio.ui.components.Ribbon
import io.github.ljmerza.nebrio.ui.components.Imprint
import io.github.ljmerza.nebrio.ui.components.TabRow
import io.github.ljmerza.nebrio.ui.components.kitLook
import io.github.ljmerza.nebrio.ui.components.engineName
import io.github.ljmerza.nebrio.ui.fx.durationWords
import io.github.ljmerza.nebrio.ui.home.MenuActions
import io.github.ljmerza.nebrio.ui.home.MenuOffer
import io.github.ljmerza.nebrio.ui.home.MenuPage
import io.github.ljmerza.nebrio.ui.home.SessionMenu
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Prose
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.theme.LocalConsole
import io.github.ljmerza.nebrio.ui.components.consoleCase
import io.github.ljmerza.nebrio.ui.console.ConsoleRow

/**
 * The session sheet, a tap on the chat's usage strip or its status line (owner, 2026-10-29: "it's
 * not just usage, it's all the information about this session and what you can change"). Under
 * its header a summary line, always in view, then tabs (owner, 2026-10-30; [SheetTab]): Overview
 * (the model, the plan's windows), Permissions (the mode, the blocked calls), Agents (the agents
 * at work, the isolated sessions it started) and Session (its time and git line, where it runs, the Home card's menu), each scrolling in the sheet. What
 * changes here, changes at once: the sheet stays open and shows it.
 *
 * [usage]: the screen's, null until the Mac has answered (the model's id). [onModel] opens the
 * model picker over the sheet, [onSwitchAgent] the switch to the other agent. [atBlocked]: opened
 * from the strip's blocked mark, so it opens on Permissions with the blocked calls in view.
 * [onRetried]: an Allow & retry went out (the sheet stays for the others; [onEmptied] closes it
 * once none is left).
 */
@Composable
internal fun SessionSheet(
    hub: Station,
    session: Chat,
    usage: ChatSpend?,
    onModel: () -> Unit,
    onSwitchAgent: (String) -> Unit,
    onRetried: () -> Unit,
    /** The last blocked call was retried or dismissed: the sheet goes. */
    onEmptied: () -> Unit = {},
    onDismiss: () -> Unit,
    atBlocked: Boolean = false,
    /** Opened from the strip's agents count: on the Agents tab. */
    atAgents: Boolean = false,
    /** Sends /compact as the strip's chip does; there at any fullness, for a Claude Code session that can take it. */
    onCompact: (() -> Unit)? = null,
    /** The rewind the Conversation section's Rewind… asks for: the server's (ChatRepo); a screen test passes its own. */
    rewindOf: suspend (sessionId: String, eventId: String) -> Result<WentBack> = ChatCalls::backtrack,
) {
    // Rename or Delete from the actions, over the sheet (ui/home/SessionMenu.kt).
    var menuPage by remember { mutableStateOf<MenuPage?>(null) }
    ChatDrawer(stringResource(Str.session_sheet_title), onDismiss, height = SHEET_HEIGHT, scroll = false) {
        SessionSheetBody(hub, session, usage, onModel, onSwitchAgent, onRetried, onEmptied, onDismiss, { menuPage = it }, atBlocked, atAgents, onCompact, rewindOf)
    }
    menuPage?.let { SessionMenu(hub, session, { menuPage = null }, start = it) }
}

/**
 * The sheet's content, whatever it opens in: the phone's bottom sheet, or the desktop's panel beside the chat. [onMenu]: the actions' Rename, Delete and the rest,
 * which open over it.
 */
@Composable
internal fun ColumnScope.SessionSheetBody(
    hub: Station,
    session: Chat,
    usage: ChatSpend?,
    onModel: () -> Unit,
    onSwitchAgent: (String) -> Unit,
    onRetried: () -> Unit,
    onEmptied: () -> Unit,
    onDismiss: () -> Unit,
    onMenu: (MenuPage) -> Unit,
    atBlocked: Boolean = false,
    atAgents: Boolean = false,
    onCompact: (() -> Unit)? = null,
    rewindOf: suspend (sessionId: String, eventId: String) -> Result<WentBack> = ChatCalls::backtrack,
) {
    val opener = LocalLauncher.current
    val change = canSwap(session)
    // The open tab, kept while the sheet is (a new one opens on Overview again).
    var tab by rememberSaveable { mutableStateOf(openingTab(atBlocked, atAgents)) }
    // The BTW tab's box, shared with its buttons in the Close row, while that tab is open.
    val btw = if (tab == SheetTab.Btw) rememberBtwBox(hub, session) else null
    // The blocked calls into view once, not each time Permissions is chosen again.
    var toBlocked by remember { mutableStateOf(atBlocked) }
    val agents = sheetAgents(hub.workers(session.ref))
    val atWork = agentsAtWork(session, agents)
    run {
        // No name, folder or id first: the chat's top bar has them, right behind the sheet (the owner, 2026-11-07). The mode, model and agents come first.
        val unknown = stringResource(Str.llm_standard)
        SummaryLine(sheetSummary(session, atWork, if (usage == null) session.llm else stripLlm(usage, session.llm, unknown)))
        Spacer(Modifier.height(14.dp))
        SheetTabs(tab, onTab = { tab = it })

        // The tab's parts, scrolling under the row, from the top for each tab; a floor under them
        // so the sheet doesn't jump much from one tab to the next. BTW scrolls its questions itself,
        // over its box, which stays at the foot.
        key(tab) {
            val ownScroll = tab == SheetTab.Btw
            Column(Modifier.weight(1f).heightIn(min = TAB_MIN_HEIGHT).fillMaxWidth().then(if (ownScroll) Modifier else Modifier.verticalScroll(rememberScrollState()))) {
                when (tab) {
                    SheetTab.Overview -> {
                        SheetSeam(stringResource(Str.llm))
                        ModelPart(hub, session, usage, change, canChangeModel(session), onModel, onSwitchAgent)
                        // Claude Code's effort (EffortPart.kt), on the subscription only; Codex's goes with its model.
                        if (ClaudeEffort.shown(session)) {
                            SheetSeam(stringResource(Str.effort))
                            EffortPart(hub, session)
                        }
                        // Only the plan's windows: none for another provider, nor while they're unknown.
                        if (planShown(hub, session)) {
                            SheetSeam(stringResource(Str.session_sheet_usage))
                            UsageDetails(hub)
                        }
                        // Compact, Rewind… and Clear… (ConversationPart.kt); none for Codex.
                        ConversationPart(hub, session, if (onCompact != null && change) ({ onCompact(); onDismiss() }) else null, onDismiss, rewindOf)
                    }
                    SheetTab.Btw -> btw?.let { BtwTab(hub, session, onDismiss, it) }
                    SheetTab.Permissions -> {
                        SheetSeam(stringResource(Str.session_sheet_permissions))
                        PermissionsPart(hub, session, canChangeMode(session), toBlocked, onRetried, onEmptied, onBrought = { toBlocked = false })
                        // Why the waiting ask asked (WhyAsked.kt); with several, each says it under "Asks waiting".
                        if (!session.codex) WhyAskedPart(hub, session)
                        // Several asks waiting: allowed together, each listed (AllowSeveral.kt).
                        AllowSeveralPart(hub, session)
                        // Claude Code's rules in effect, folded (RulesPart.kt); Codex has none.
                        if (!session.codex) RulesPart(hub, session)
                    }
                    SheetTab.Agents -> AgentsBoard(
                        hub, session,
                        onAgent = { id -> onDismiss(); opener.agent(session.ref, id) },
                        onSession = { id -> onDismiss(); opener.chat(id) },
                    )
                    SheetTab.Mcp -> McpTab(hub, session, onDismiss)
                    SheetTab.Commands -> CommandsTab(hub, session, onDismiss, onModel)
                    SheetTab.Session -> {
                        // How it's going, then what it changed (SessionInfo.kt), before where it runs.
                        SheetSeam(stringResource(Str.session_sheet_time))
                        TimePart(session)
                        GitPart(hub, session) { SheetSeam(stringResource(Str.session_sheet_git)) }
                        SheetSeam(stringResource(Str.session_sheet_where))
                        WherePart(hub, session, onDismiss)
                        // An isolated session: its container, network and folders, then its end checks (IsolatedPart.kt).
                        session.isolation?.let { iso ->
                            SheetSeam(stringResource(Str.iso_sheet_seam))
                            // The session that started it, when it's known here (data/Family.kt).
                            hub.starterOf(session)?.let { by ->
                                if (by.name.isNotBlank()) SheetLink(startedBySaid(by.name), null, { onDismiss(); opener.chat(by.ref) })
                            }
                            IsolatedPart(hub, session.ref, iso)
                        }
                        // The Home card's long-press menu.
                        if (MenuOffer.of(session).any) {
                            SheetSeam(stringResource(Str.session_sheet_actions))
                            // Its job runs an older Claude Code: said quietly, above Restart.
                            session.agentOutdated?.let { OutdatedNotice(it) }
                            MenuActions(hub, session, onMenu, onDismiss)
                        }
                    }
                }
                if (!ownScroll) Spacer(Modifier.height(8.dp))
            }
        }
        // Close at the end; with BTW open, its microphone and Ask go in the same row (owner, 2026-11-15).
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically,
        ) {
            if (btw != null) {
                BtwActions(session, btw)
                Spacer(Modifier.width(8.dp))
            }
            Button(stringResource(Str.thread_dismiss), onDismiss, kind = ButtonKind.Quiet)
        }
    }
}

/**
 * A session's agents board: its agents at work by workflow, the isolated sessions it started and its background commands. The sheet's
 * Agents tab, and the desktop's board in its side pane. [row]: what a system adds to the row of an agent (its id) or of a started
 * session (its id, and it), for a pointer and keys.
 */
@Composable
internal fun AgentsBoard(
    hub: Station,
    session: Chat,
    onAgent: (String) -> Unit,
    onSession: (String) -> Unit,
    row: @Composable (ref: String, started: Chat?) -> Modifier = { _, _ -> Modifier },
) {
    val agents = sheetAgents(hub.workers(session.ref))
    val atWork = agentsAtWork(session, agents)
    SheetSeam(stringResource(Str.session_sheet_agents), trail = if (atWork > 0) consoleCase(stringResource(Str.workers_live, atWork)) else null)
    AgentsPart(agents, atWork, onAgent, row)
    // The isolated sessions it started (StartedPart.kt): no seam when there are none.
    val started = hub.startedFrom(session.ref)
    if (started.isNotEmpty()) {
        val going = started.count { it.occupied }
        SheetSeam(stringResource(Str.iso_started), trail = if (going > 0) consoleCase(stringResource(Str.workers_live, going)) else null)
        StartedPart(hub, started, onSession, row)
    }
    // Its background commands (ShellsPart.kt): no seam when it has none, or the Mac doesn't say.
    val shells = sheetShells(hub.workers(session.ref))
    if (shells.isNotEmpty()) {
        val going = shellsAtWork(session, shells)
        SheetSeam(stringResource(Str.session_sheet_shells), trail = if (going > 0) consoleCase(stringResource(Str.workers_live, going)) else null)
        ShellsPart(shells)
    }
}

/** The least a tab's parts take, so a short tab (no agents) doesn't shrink the sheet to a strip. */
private val TAB_MIN_HEIGHT = 320.dp

/**
 * The sheet's one height, whichever tab is open, so it doesn't jump from tab to tab and Close stays where it was (the owner, 2026-11-07): a
 * sheet's most, shrunk to fit a short screen or the keyboard. The tabs' parts fill what the summary and the tab row leave, and scroll in it.
 */
private val SHEET_HEIGHT = 640.dp

/** A part's seam. */
@Composable
internal fun SheetSeam(label: String, trail: String? = null) {
    Ribbon(label, Modifier.padding(top = 18.dp, bottom = 10.dp), trail = trail)
}

/**
 * What the session is, in one line under the header (owner, 2026-10-30), drawn as the app draws a
 * session's metadata, never "·"-joined: the mode's glyph and words, the model's chip, how long it
 * has run after a stopwatch, then the agents at work (mint) and the calls blocked (amber) as counts
 * with their point of light. Short of room, whole parts give way ([FitRow]): the time first, then
 * the chip keeps only the family, the mode only its glyph, then the chip goes. TalkBack reads it
 * as sentences.
 */
@Composable
private fun SummaryLine(sum: SheetSummary) {
    val res = wordsNow()
    val words = modeWords(sum.mode)
    val ran = sum.ranMs?.let { durationWords(res, it) }
    val agentsText = pluralStringResource(Plural.workers_count, sum.atWork, sum.atWork)
    val blockedText = pluralStringResource(Plural.blocked_chip, sum.blocked, sum.blocked)
    val said = buildString {
        append(res.getString(Str.facts_level_spoken, words))
        sum.model?.let { append(' ').append(res.getString(Str.facts_llm_spoken, it)) }
        ran?.let { append(' ').append(res.getString(Str.took_span, it)).append('.') }
        if (sum.showsAgents) append(' ').append(res.getQuantityString(Plural.session_sheet_agents_said, sum.atWork, sum.atWork))
        if (sum.showsBlocked) append(' ').append(res.getQuantityString(Plural.blocked_mark_said, sum.blocked, sum.blocked))
    }
    val mode = buildList<@Composable () -> Unit> {
        add { ModeBadge(sum.mode, words, color = Hue.textMuted) }
        add { ModeBadge(sum.mode, null, color = Hue.textMuted) }
    }
    val chips = buildList<@Composable () -> Unit> {
        val model = sum.model ?: return@buildList
        add { LlmChip(model) }
        LlmNames.line(model)?.let { family -> add { LlmChip(family) } }
    }
    val time = buildList<@Composable () -> Unit> { if (ran != null) add { Imprint(Mark.Hourglass, ran) } }
    val counts = buildList<@Composable () -> Unit> { if (sum.showsAgents) add { TallyDots(agentsText, Hue.highlight) } }
    val blocked = buildList<@Composable () -> Unit> { if (sum.showsBlocked) add { TallyDots(blockedText, Hue.caution) } }
    ShrinkRow(
        parts = listOf(mode, chips, time, counts, blocked),
        // The time, then the chip to its family, the mode to its glyph, then the chip.
        giveWay = intArrayOf(2, 1, 0, 1),
        modifier = Modifier.fillMaxWidth().heightIn(min = 22.dp).clearAndSetSemantics { contentDescription = said },
        gap = 10.dp,
    )
}

/**
 * The sheet's tabs, the kit's [TabRow]: square tabs, the open one reversed, wrapping onto a second line rather than scrolling
 * sideways, every tab whole (owner, 2026-11-10). TalkBack hears each as a tab, by its name.
 */
@Composable
private fun SheetTabs(tab: SheetTab, onTab: (SheetTab) -> Unit) {
    val tabs = SheetTab.entries
    TabRow(tabs.map { stringResource(it.label) }, tabs.indexOf(tab), { i -> onTab(tabs[i]) }, Modifier.fillMaxWidth())
}

/** The context as the session sheet says it, "about" while its size is worked out rather than Claude Code's own; null while it's unknown. */
private fun contextWords(res: Strings, usage: ChatSpend?): String? {
    val used = usage?.windowUsed ?: return null
    val size = usage.windowSize?.takeIf { it > 0 } ?: return null
    val percent = usage.windowPercent ?: return null
    val words = if (usage.windowExact) Str.session_sheet_context else Str.session_sheet_context_about
    return res.getString(words, compactCount(res, used), compactCount(res, size), percent)
}

/**
 * The model, as the status line's panel had it: its chip and a way to another one (or, where it
 * can't be changed from here, [changeModel] false, the chip alone), its full id when that says more,
 * its context's size and how much of it is used ([contextWords]), and the way to the other agent (where [change]).
 */
@Composable
private fun ModelPart(hub: Station, s: Chat, usage: ChatSpend?, change: Boolean, changeModel: Boolean, onModel: () -> Unit, onSwitchAgent: (String) -> Unit) {
    val res = wordsNow()
    val id = modelId(usage, s.llm, res.getString(Str.llm_standard))
    if (changeModel) LlmLine(s.llm, onClick = onModel)
    else {
        val name = LlmNames.short(s.llm)
        Row(Modifier.clearAndSetSemantics { contentDescription = res.getString(Str.facts_llm_spoken, name) }) { LlmChip(name) }
    }
    if (id != null) {
        Spacer(Modifier.height(6.dp))
        Prose(id, style = Lettering.codeSmall, color = Hue.textDim, maxLines = 1, modifier = Modifier.padding(start = 4.dp))
    }
    contextWords(res, usage)?.let {
        Spacer(Modifier.height(6.dp))
        Prose(it, style = Lettering.fine, color = Hue.textMuted, modifier = Modifier.padding(start = 4.dp))
    }
    // The other agent goes on from here (docs/PROTOCOL.md, "Switching agents"): Codex once it's on
    // this Mac, and back to Claude from any Codex session.
    val other = if (change) moveTarget(hub, s) else null
    if (other != null) {
        Spacer(Modifier.height(10.dp))
        EngineLine(s.codex, onClick = { onSwitchAgent(other) })
    }
}

/**
 * What it may do: the permission mode, changed here as in the new-session sheet (Codex's two from
 * its next turn while one runs; Auto and Bypass behind the think-twice card), or said with why it
 * can't be; then the calls refused without the owner, with
 * Allow & retry and Dismiss, while any wait (and once shown, until the sheet closes, so the last
 * one dismissed doesn't take the part away under the finger). Claude Code's rules in effect come
 * after it, read-only (RulesPart.kt). [atBlocked]: the calls into view once they're in, then
 * [onBrought].
 */
@Composable
private fun PermissionsPart(hub: Station, s: Chat, change: Boolean, atBlocked: Boolean, onRetried: () -> Unit, onEmptied: () -> Unit, onBrought: () -> Unit) {
    // The mode and the way to change it (ModeChange.kt), as Home's long-press menu opens it too.
    ModeChangePart(hub, s, change)
    var seen by remember(s.ref) { mutableStateOf(s.blockedCalls > 0) }
    LaunchedEffect(s.blockedCalls) { if (s.blockedCalls > 0) seen = true }
    if (s.blockedCalls == 0 && !seen) return
    // Opened from the strip's mark: the calls into view once they're in.
    val calls = remember { BringIntoViewRequester() }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(loaded) {
        if (atBlocked && loaded) {
            withFrameNanos { }
            calls.bringIntoView()
            onBrought()
        }
    }
    Column(Modifier.bringIntoViewRequester(calls)) {
        Spacer(Modifier.height(14.dp))
        ThinRule(Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val blockedWords = stringResource(Str.session_sheet_blocked)
            Prose(if (LocalConsole.current != null) blockedWords else blockedWords.uppercase(), style = Lettering.caption, color = Hue.textDim, modifier = Modifier.weight(1f))
            if (s.blockedCalls > 0) Prose("${s.blockedCalls}", style = Lettering.codeSmall, color = Hue.caution, maxLines = 1)
        }
        Spacer(Modifier.height(8.dp))
        BlockedCalls(hub, s, onRetried, onLoaded = { loaded = true }, onEmptied = onEmptied)
    }
}

/**
 * The agents at work: each running workflow with its agents done of started ("review-changes
 * 1/7") and its agents at work under it, then the others. A tap on an agent opens its screen.
 */
@Composable
private fun AgentsPart(agents: SheetAgents, atWork: Int, onOpen: (String) -> Unit, row: @Composable (String, Chat?) -> Modifier) {
    if (agents.isEmpty) {
        // The board isn't on this phone yet: the seam's count says it.
        if (atWork == 0) Prose(stringResource(Str.session_sheet_no_agents), style = Lettering.fine, color = Hue.textDim, modifier = Modifier.padding(start = 4.dp))
        return
    }
    // How long each has run, a second at a time while the sheet is open.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(1000)
        }
    }
    for (w in agents.workflows) {
        WorkflowRow(w)
        for (a in w.agents) key(a.ref) { SheetAgentRow(a, now, indent = true, onOpen = { onOpen(a.ref) }, row(a.ref, null)) }
    }
    for (a in agents.loose) key(a.ref) { SheetAgentRow(a, now, indent = false, onOpen = { onOpen(a.ref) }, row(a.ref, null)) }
}

/** A running workflow: its name, and its agents done of those it has started so far. */
@Composable
private fun WorkflowRow(w: SheetWorkflow) {
    val said = stringResource(Str.session_sheet_workflow_said, w.name, w.done, w.started)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 36.dp).clearAndSetSemantics { contentDescription = said }.padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Prose(if (LocalConsole.current != null) w.name else w.name.uppercase(), style = Lettering.caption, color = Hue.highlightDim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(10.dp))
        Prose("${w.done}/${w.started}", style = Lettering.codeSmall, color = Hue.textMuted, maxLines = 1)
    }
}

/** One agent at work: a mint dot, its label, what it does now and how long it has run; a tap opens it. */
@Composable
private fun SheetAgentRow(a: WorkerRecord, now: Long, indent: Boolean, onOpen: () -> Unit, extra: Modifier) {
    val res = wordsNow()
    val doing = a.busyWith?.takeIf { it.isNotBlank() } ?: stringResource(Str.session_sheet_agent_working)
    val time = durationWords(res, now - a.launchTime)
    val said = stringResource(Str.session_sheet_agent_said, a.caption, doing, time)
    LocalConsole.current?.let { look ->
        ConsoleRow(
            a.caption, look, Modifier.fillMaxWidth().padding(start = if (indent) 14.dp else 0.dp, bottom = 8.dp).then(extra).semantics(mergeDescendants = true) { contentDescription = said },
            detail = doing, end = time, lead = { _ -> Box(Modifier.size(7.dp).background(look.live)) },
            trail = { tint -> Emblem(Mark.Caret, size = 10.dp, color = tint) },
            onClick = onOpen, onClickLabel = stringResource(Str.session_sheet_open_agent),
        )
        return
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .then(extra)
            .choiceShape(10.dp)
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClickLabel = stringResource(Str.session_sheet_open_agent), onClick = onOpen)
            .semantics(mergeDescendants = true) { contentDescription = said }
            .padding(start = if (indent) 14.dp else 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).background(Hue.highlight, RoundedCornerShape(50)))
        Spacer(Modifier.width(10.dp))
        Prose(a.caption, style = Lettering.codeSmall, color = Hue.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        Prose(doing, style = Lettering.codeSmall, color = Hue.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(10.dp))
        Prose(time, style = Lettering.codeSmall, color = Hue.textDim, maxLines = 1)
        Spacer(Modifier.width(6.dp))
        Emblem(Mark.Caret, size = 10.dp, color = Hue.textDim)
    }
}

/**
 * Where it runs: its folder (and the file browser, where the Mac lets the phone browse), what holds
 * it (and its live terminal), the agent and provider, its `claude agents` job and its id.
 */
@Composable
private fun WherePart(hub: Station, s: Chat, onDismiss: () -> Unit) {
    val opener = LocalLauncher.current
    val cwd = s.workFolder
    if (cwd != null) DetailRow(stringResource(Str.session_sheet_folder), cwd)
    // As the header's Folder button: quieter where only Browse outside projects would open it.
    if (cwd != null && (s.canOpenFolder || s.beyondWorkspaces)) {
        SheetLink(stringResource(Str.documents), null, { onDismiss(); opener.documents(cwd, s.workspace) }, dim = !s.canOpenFolder)
        Spacer(Modifier.height(4.dp))
    }
    DetailRow(
        stringResource(Str.session_sheet_runs_in),
        stringResource(
            when (runsIn(s)) {
                RunsIn.Terminal -> Str.session_sheet_runs_terminal
                RunsIn.Mac -> Str.session_sheet_runs_mac
                RunsIn.Watched -> Str.session_sheet_runs_watched
            },
        ),
    )
    // A Codex session gets a terminal when it's asked for, as from the header.
    if (s.tty != null || s.codex) {
        SheetLink(stringResource(Str.view_tty), null, { onDismiss(); opener.tty(s.ref) })
        Spacer(Modifier.height(4.dp))
    }
    DetailRow(stringResource(Str.session_sheet_agent), engineName(s.codex))
    if (!s.codex) {
        hub.backends.firstOrNull { it.ref == (s.backendRef ?: "anthropic") }?.let { DetailRow(stringResource(Str.session_sheet_provider), it.name) }
    }
    s.agentJob?.let { DetailRow(stringResource(Str.session_sheet_job), it) }
    DetailRow(stringResource(Str.session_sheet_id), s.ref)
}

/**
 * A `claude agents` job on an older Claude Code than the one installed (it updated itself since):
 * "Runs Claude Code 2.1.312; 2.1.314 is installed", quiet, over the actions' Restart.
 */
@Composable
private fun OutdatedNotice(v: OutdatedClaude) {
    Prose(
        stringResource(Str.session_outdated, v.runs, v.installed),
        style = Lettering.fine, color = Hue.textMuted, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
    )
}

/** A way somewhere from the sheet, as the model's line: the kit's [ListRow], its words, a quiet [trail], a chevron. */
@Composable
internal fun SheetLink(text: String, trail: String?, onClick: () -> Unit, dim: Boolean = false) {
    ListRow(text, Modifier.padding(bottom = 8.dp), value = trail, tone = if (dim) kitLook().dim else null, onClick = onClick)
}
