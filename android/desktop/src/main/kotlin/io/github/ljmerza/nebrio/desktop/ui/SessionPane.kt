package io.github.ljmerza.nebrio.desktop.ui

import io.github.ljmerza.nebrio.ui.components.MenuAnchor
import io.github.ljmerza.nebrio.ui.components.Liveliness
import io.github.ljmerza.nebrio.ui.components.FrostedCard
import io.github.ljmerza.nebrio.ui.components.Capsule
import io.github.ljmerza.nebrio.ui.components.CapsuleKind
import io.github.ljmerza.nebrio.ui.components.Ribbon
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Prose
import io.github.ljmerza.nebrio.ui.theme.Lettering
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.desktop.DesktopStrings
import io.github.ljmerza.nebrio.ui.components.Emblem
import io.github.ljmerza.nebrio.ui.components.Mark
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.data.ChatState
import io.github.ljmerza.nebrio.data.inHistory
import io.github.ljmerza.nebrio.desktop.CardOffer
import io.github.ljmerza.nebrio.ui.chat.AskDetailBox
import io.github.ljmerza.nebrio.desktop.Shell
import io.github.ljmerza.nebrio.desktop.Ui
import io.github.ljmerza.nebrio.desktop.alwaysWords
import io.github.ljmerza.nebrio.desktop.answerAlways
import io.github.ljmerza.nebrio.desktop.answerCard
import io.github.ljmerza.nebrio.desktop.answerForChat
import io.github.ljmerza.nebrio.desktop.forChatDoneWords
import io.github.ljmerza.nebrio.desktop.forChatWords
import io.github.ljmerza.nebrio.desktop.doingLine
import io.github.ljmerza.nebrio.desktop.factsOf
import io.github.ljmerza.nebrio.desktop.inChatWords
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.ljmerza.nebrio.ui.LocalLauncher
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import java.io.File
import io.github.ljmerza.nebrio.ui.components.popupFrost
import io.github.ljmerza.nebrio.ui.home.MenuPage
import io.github.ljmerza.nebrio.ui.home.SessionMenu
import io.github.ljmerza.nebrio.ui.home.SessionMenuState
import io.github.ljmerza.nebrio.data.Post
import io.github.ljmerza.nebrio.ui.session.AlwaysSheet
import io.github.ljmerza.nebrio.ui.session.EngineMoveSheet
import io.github.ljmerza.nebrio.ui.session.MoveLine
import io.github.ljmerza.nebrio.ui.session.ModelPickerHost
import io.github.ljmerza.nebrio.ui.session.WaitingNameLine
import io.github.ljmerza.nebrio.ui.session.SessionSheet
import io.github.ljmerza.nebrio.ui.review.LocalReviewEntry
import io.github.ljmerza.nebrio.ui.review.ReviewEntry
import io.github.ljmerza.nebrio.ui.session.SessionSheetBody
import io.github.ljmerza.nebrio.ui.term.rememberLiveTerminal
import io.github.ljmerza.nebrio.desktop.Zoom
import io.github.ljmerza.nebrio.data.EditsRepo
import io.github.ljmerza.nebrio.ui.session.fileEdits
import io.github.ljmerza.nebrio.ui.session.rememberQuickSend
import io.github.ljmerza.nebrio.ui.session.ChatAllowance
import io.github.ljmerza.nebrio.ui.session.agentsAtWork
import io.github.ljmerza.nebrio.ui.session.chatListRows
import io.github.ljmerza.nebrio.ui.session.chatWorking
import io.github.ljmerza.nebrio.ui.session.rememberChatAllowance
import io.github.ljmerza.nebrio.ui.session.rememberTopBarGit
import io.github.ljmerza.nebrio.ui.session.sheetAgents
import io.github.ljmerza.nebrio.ui.session.stripMore
import io.github.ljmerza.nebrio.data.ReachState
import io.github.ljmerza.nebrio.ui.session.ChatTopLine
import io.github.ljmerza.nebrio.ui.session.reachWord
import io.github.ljmerza.nebrio.ui.session.rememberTopLine
import io.github.ljmerza.nebrio.ui.chat.LinkAsk
import io.github.ljmerza.nebrio.ui.chat.LinkHandler

/** The tag of the pane beside the list, for the tests. */
const val PANE_TAG = "session-pane"
/** The most a pane has when it's the only one on screen (a window under [TWO_PANES] is never wider than this). In two panes the pane has all the room beside the list. */
internal val PANE_MAX = 800.dp

/**
 * The right pane: [session], or why there's none. It's never another session than the one chosen: if [chosen] goes,
 * it says so and waits, so an Allow can't move under the pointer onto something nobody picked. [room] is the width the window has
 * for the pane were the side pane open: what decides whether that stands beside the chat.
 */
@Composable
internal fun SessionPane(hub: Station, chosen: String?, session: Chat?, shell: Shell, menu: SessionMenuState, stale: Boolean, onBack: (() -> Unit)?, room: Dp, modifier: Modifier = Modifier) {
    // The side pane is the session on screen's: it goes when the pane does (Settings, History, nothing chosen), and doesn't come back with the next.
    DisposableEffect(Unit) { onDispose { SidePane.close() } }
    Box(modifier.testTag(PANE_TAG)) {
        when {
            // By the server too: two servers may have a session of the same id, and nothing of one's chat may stay for the other's.
            session != null -> key(hub, session.ref) { Details(hub, session, shell, menu, stale, onBack, room) }
            chosen != null -> PaneWords(Ui.desk_pane_gone.text(), Ui.desk_pane_gone_body.text(), onBack)
            else -> PaneWords(Ui.desk_pane_none.text(), null, onBack)
        }
        if (session == null) LaunchedEffect(Unit) { SidePane.close() }
    }
}

/** Nothing to show: a line or two, plainly, in the middle of the pane. */
@Composable
private fun PaneWords(title: String, body: String?, onBack: (() -> Unit)?) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        if (onBack != null) BackPill(onBack)
        Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Prose(title, style = Lettering.main.copy(textAlign = TextAlign.Center), color = Hue.textMuted)
            if (body != null) {
                Spacer(Modifier.height(4.dp))
                Prose(body, style = Lettering.fine.copy(textAlign = TextAlign.Center), color = Hue.textDim)
            }
        }
    }
}

@Composable
private fun BackPill(onBack: () -> Unit) {
    Capsule(Ui.go_previous.text(), onBack, kind = CapsuleKind.Faint, height = 32.dp)
}

/**
 * What it is and what it asks, always in view, then the chat, then the box. The facts and what can be done to it are at the start of the chat, where
 * they don't take room from it: a short conversation has them on screen, and a long one is a scroll up.
 * What has ended is the same: opening it only reads it, and only writing in it resumes it, which the box and the note say.
 */
@Composable
private fun Details(hub: Station, s: Chat, shell: Shell, menu: SessionMenuState, stale: Boolean, onBack: (() -> Unit)?, room: Dp) {
    val following = remember { ChatFollowing() }
    // The window's ways out, with a file opening in the side pane where the window says it's on the phone.
    val window = LocalLauncher.current
    val opener = remember(window, s.ref) { window.withFilesInPane({ hub.chat(s.ref)?.workFolder ?: s.workFolder }, { hub.chat(s.ref)?.workspace ?: s.workspace }).withProviderPages(shell) }
    val links = remember(opener) { LinkHandler(opener) }
    val box = remember { FocusRequester() }
    val status = rememberTopLine(hub, s, hub.posts(s.ref), hub.delivering(s.ref), away = if (hub.reach.condition == ReachState.Open) null else reachWord(hub.reach.condition, hub.reach.issue))
    val items = hub.posts(s.ref)
    val tail = chatListRows(items).tailKey
    val linked = hub.reach.condition == ReachState.Open
    // Asked again as the transcript settles, and when the session's model changes, as on the phone.
    val usage = rememberChatAllowance(s.ref, "$tail|${chatWorking(hub, s, items)}|${s.llm}")
    val edits = remember(items) { fileEdits(items) }
    val git = rememberTopBarGit(s, edits, linked) { EditsRepo.fetch(it) }
    val side = SidePane.shown.value
    val sheet = (side as? Side.Sheet)?.at
    var modelOpen by remember { mutableStateOf(false) }
    // The model picker is a box where it was asked for with the mouse; from the keys there's no such place, and it comes up in the window's middle.
    val presses = remember { LastPress() }
    var modelAt by remember { mutableStateOf<MenuAnchor?>(null) }
    val askModel = {
        modelAt = presses.justNow()?.let(MenuAnchor::Point)
        modelOpen = true
    }
    // The other agent's switch, as a card over the window: which agent it goes to, as the phone keeps it.
    var moveTo by remember(s.ref) { mutableStateOf<String?>(null) }
    // Escape goes back a step in the pane, then puts it away, before it goes on to the window's keys; Ctrl+I opens the sheet or puts it away (SessionsScreen).
    DisposableEffect(Unit) {
        val escape = {
            when (SidePane.shown.value) {
                null -> false
                is Side.Changes, is Side.Files, is Side.Review, is Side.Terminal -> {
                    if (SidePane.back?.invoke() != true) SidePane.close()
                    true
                }
                is Side.Sheet, is Side.Agent, is Side.Board -> {
                    SidePane.close()
                    true
                }
            }
        }
        val toggle = { if (SidePane.shown.value is Side.Sheet) SidePane.close() else SidePane.openSheet(SheetAt.Overview) }
        ChatKeys.escape = escape
        ChatKeys.sheet = toggle
        onDispose {
            if (ChatKeys.escape === escape) ChatKeys.escape = null
            if (ChatKeys.sheet === toggle) ChatKeys.sheet = null
            // Choosing another session folds the sheet, as leaving the phone's chat does, and its project's files, its agents board, its terminal and its agent's page with it (they're of this one). What changed stays, and shows the next one's.
            if (SidePane.shown.value is Side.Sheet || SidePane.shown.value is Side.Files || SidePane.shown.value is Side.Agent || SidePane.shown.value is Side.Board || SidePane.shown.value is Side.Review || SidePane.shown.value is Side.Terminal) SidePane.close()
        }
    }
    val quick = rememberQuickSend(hub, s.ref, onBusy = shell::say)
    // Review changes of an isolated session, in the side pane, from the session sheet's Isolated part (ui.review).
    val review = remember { ReviewEntry(Ui.desk_review_open.text()) { SidePane.openReview() } }
    // The box's files, and whether a side view has the chat's place: a drop there puts the box back, where they can be seen.
    val attach = rememberChatFiles(hub, s.ref, shell)
    var covered by remember { mutableStateOf(false) }
    val drop = { files: List<File> ->
        if (covered) SidePane.close()
        attachDropped(files, { attach.take(it) }, shell::say)
    }
    CompositionLocalProvider(LocalLauncher provides opener, LocalUriHandler provides links, LocalReviewEntry provides review) {
        FileDrop(drop, Modifier.fillMaxSize().then(presses.modifier)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val askMax = maxHeight * ASK_SHARE
            val statusMax = maxHeight * STATUS_SHARE
            // The box always has its room, in the smallest window too: the card gives way, what's asked scrolling above its pills.
            val rest = maxHeight - BOX_ROOM - if (onBack != null) BACK_ROOM else 0.dp
            // The pane stands beside the chat where the chat keeps its CHAT_MIN (by the room there is, not by this region: it grows when the pane opens); narrower, What changed takes the chat's place and the sheet comes up over it.
            val wide = shell.side.width
            val region = maxWidth
            // A terminal told to fill the window has no chat beside it.
            val beside = room >= CHAT_MIN + wide && !(side is Side.Terminal && SidePane.filled.value)
            val inPlace = (side is Side.Changes || side is Side.Files || side is Side.Agent || side is Side.Board || side is Side.Review || side is Side.Terminal) && !beside
            // Held here, above where it's drawn: filling the window or a narrower one moves the view, not the connection.
            val terminal = if (side is Side.Terminal && side.session == s.ref) rememberLiveTerminal(hub, s.ref, Kernel.platform.storage.prefs(Zoom.PREFS)) else null
            SideEffect { covered = inPlace }
            Row(Modifier.fillMaxSize()) {
            if (inPlace) Box(Modifier.weight(1f).fillMaxHeight().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
                Column(Modifier.fillMaxSize().testTag(if (side is Side.Terminal) TERM_TAG else if (side is Side.Files) FILES_TAG else if (side is Side.Agent) AGENT_TAG else if (side is Side.Board) BOARD_TAG else if (side is Side.Review) REVIEW_PANE_TAG else CHANGES_TAG).popupFrost(null, radius = 20.dp).padding(18.dp)) {
                    if (side is Side.Terminal) { if (terminal != null) TerminalSide(hub, s, terminal) } else if (side is Side.Files) FilesSide(hub, s, side, inPlace = true) else if (side is Side.Agent) AgentSide(hub, s, side, inPlace = true) else if (side is Side.Board) BoardSide(hub, s, menu, inPlace = true) else if (side is Side.Review) ReviewSide(hub, s, inPlace = true) else ChangesSide(hub, s, inPlace = true)
                }
            } else Column(
                Modifier.weight(1f).fillMaxHeight().padding(start = 16.dp, end = if (side != null && beside) 4.dp else 16.dp, top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (onBack != null) BackPill(onBack)
                val card = Modifier.fillMaxWidth().graphicsLayer { alpha = if (stale) STALE_ALPHA else 1f }
                PaneAsk(hub, s, shell, menu, askMax, card.heightIn(max = rest.coerceAtLeast(0.dp)))
                // Where the conversation went on, or came from, where the phone has it: under what it is and what it asks.
                MoveLine(hub, s, Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                // The top bar, between what it is and the chat: what Settings chose. A click opens the session sheet.
                ChatAllowance(
                    hub, s, usage, agentsAtWork(s, sheetAgents(hub.workers(s.ref))), git, onCompact = { quick("/compact") },
                    onOpen = { SidePane.openSheet(SheetAt.Overview) }, onAgents = { SidePane.openBoard() }, onBlocked = { SidePane.openSheet(SheetAt.Blocked) },
                    more = stripMore(s), modifier = Modifier.fillMaxWidth(),
                )
                ChatList(hub, s, shell, following, box, Modifier.weight(1f).fillMaxWidth()) {
                    Facts(s, Modifier.fillMaxWidth())
                    SessionActions(hub, s, shell, menu, Modifier.fillMaxWidth())
                    val note = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                    if (s.inHistory) Prose(Ui.desk_pane_in_history.text(), note, style = Lettering.fine, color = Hue.textDim)
                }
                // The status bar over the box, as on the phone; opened, it keeps to a share of the pane, and the chat has the rest.
                ChatTopLine(hub, s, status, Modifier.fillMaxWidth().heightIn(max = statusMax))
                ChatBox(hub, s, shell, box, attach, Modifier.fillMaxWidth())
            }
            // The one side pane beside the chat where there's room, so both can be read: the line to drag, then the session sheet or What changed.
            // The sheet comes up over the chat as the phone's card where there's none; the content is the same.
            if (beside && side != null) {
                SideHandle(shell.side, room, region)
                if (terminal != null) SidePanel(wide, TERM_TAG) { TerminalSide(hub, s, terminal) }
                if (side is Side.Changes) SidePanel(wide, CHANGES_TAG) { ChangesSide(hub, s, inPlace = false) }
                if (side is Side.Files) SidePanel(wide, FILES_TAG) { FilesSide(hub, s, side, inPlace = false) }
                if (side is Side.Agent) SidePanel(wide, AGENT_TAG) { AgentSide(hub, s, side, inPlace = false) }
                if (side is Side.Board) SidePanel(wide, BOARD_TAG) { BoardSide(hub, s, menu, inPlace = false) }
                if (side is Side.Review) SidePanel(wide, REVIEW_PANE_TAG) { ReviewSide(hub, s, inPlace = false) }
            }
            if (beside && sheet != null) key(sheet) {
                var menuPage by remember { mutableStateOf<MenuPage?>(null) }
                SidePanel(wide, SHEET_TAG) {
                    SessionSheetBody(
                        hub, s, usage, onModel = askModel, onSwitchAgent = { to -> SidePane.close(); moveTo = to },
                        onRetried = {},onEmptied = { SidePane.close() }, onDismiss = { SidePane.close() }, onMenu = { menuPage = it },
                        atBlocked = sheet == SheetAt.Blocked, atAgents = sheet == SheetAt.Agents, onCompact = { quick("/compact") },
                    )
                }
                menuPage?.let { SessionMenu(hub, s, { menuPage = null }, start = it) }
            }
            }
            if (!beside && sheet != null) key(sheet) {
                SessionSheet(
                    hub, s, usage, onModel = askModel, onSwitchAgent = { to -> SidePane.close(); moveTo = to },
                    onRetried = {},onEmptied = { SidePane.close() }, onDismiss = { SidePane.close() },
                    atBlocked = sheet == SheetAt.Blocked, atAgents = sheet == SheetAt.Agents, onCompact = { quick("/compact") },
                )
            }
            // The menu brings its own model picker; two at once would both show a switch's questions.
            if (menu.shown?.ref != s.ref) ModelPickerHost(hub, s, modelOpen, onDismiss = { modelOpen = false }, under = modelAt)
            moveTo?.let { to ->
                EngineMoveSheet(hub, s, to, onSwitched = { id -> moveTo = null; opener.moveChat(id) }, onDismiss = { moveTo = null })
            }
            LinkAsk(
                links, shell::say,
                browse = { url, done ->
                    Kernel.jobs.launch {
                        val opened = withContext(Dispatchers.IO) { shell.desk.browse(url) }
                        done(opened)
                    }
                },
                copy = { url -> shell.desk.copy(url) },
            )
        }
        }
    }
}

/** Its project and short id, its name, which opens its menu, what it's doing, its state, and what it asks, in full, with Deny and Allow. */
@Composable
private fun PaneAsk(hub: Station, s: Chat, shell: Shell, menu: SessionMenuState, askMax: Dp, modifier: Modifier = Modifier) {
    val ask = hub.approval(s.ref)
    val offer = remember(ask, s) { CardOffer.of(ask, s) }
    val needs = s.condition == ChatState.YourTurn
    val block = s.stopNow(hub.identity, hub.backends, System.currentTimeMillis())
    FrostedCard(modifier, edge = if (needs) Hue.caution else null) {
        Column(Modifier.padding(16.dp)) {
            Ribbon(
                s.workspace, activity = if (needs) Liveliness.Urgent else if (s.occupied) Liveliness.Busy else Liveliness.Idle,
                color = if (needs) Hue.caution else Hue.textMuted,
                trailContent = { Prose(s.tag, style = Lettering.codeSmall, color = Hue.textDim, maxLines = 1) },
            )
            Spacer(Modifier.height(8.dp))
            // Tab doesn't stop at it: the keyboard's way to the menu is its own key (SessionsScreen).
            Prose(s.name, Modifier.focusProperties { canFocus = false }.then(menu.onName(s)).semantics { heading() }, style = Lettering.headline)
            // A rename waiting for this answer: the new name under the one it has (PendingName.kt).
            s.pendingName?.let { WaitingNameLine(it, Modifier.padding(top = 2.dp)) }
            Spacer(Modifier.height(4.dp))
            // The whole of what it asks, however long, and the pills stay in view under it: past a share of the window this scrolls.
            val askScroll = rememberScrollState()
            Box(Modifier.weight(1f, fill = false).heightIn(max = askMax)) {
                Column(Modifier.verticalScroll(askScroll)) {
                    when (offer) {
                        is CardOffer.Whole -> WholeCommand(offer)
                        is CardOffer.Partial -> PartialCommand(offer)
                        is CardOffer.InChat -> Prose(inChatWords(offer), style = Lettering.fine, color = Hue.caution)
                        null -> when {
                            s.diedLine -> Prose(Ui.card_job_died.text(), style = Lettering.codeSmall, color = Hue.alarm)
                            // A job's question in words: the reply goes in the box.
                            needs && s.question != null -> {
                                Prose(s.question.orEmpty(), style = Lettering.codeSmall, color = Hue.caution)
                                Spacer(Modifier.height(6.dp))
                                Prose(Ui.desk_reply_below.text(), style = Lettering.fine, color = Hue.caution)
                            }
                            needs -> Prose(s.busyWith, style = Lettering.codeSmall, color = Hue.caution)
                            else -> Prose(doingLine(s), style = Lettering.codeSmall, color = Hue.textMuted)
                        }
                    }
                }
                if (askScroll.maxValue > 0) {
                    VerticalScrollbar(
                        rememberScrollbarAdapter(askScroll),
                        Modifier.matchParentSize().wrapContentWidth(Alignment.End),
                        style = LocalScrollbarStyle.current.copy(unhoverColor = Hue.text.copy(alpha = 0.12f), hoverColor = Hue.text.copy(alpha = 0.3f)),
                    )
                }
            }
            ask?.takeIf { it.workerRef != null }?.workerCaption?.let { agent ->
                Spacer(Modifier.height(4.dp))
                Prose(Ui.desk_from_agent.format(agent), style = Lettering.codeSmall, color = Hue.textDim, maxLines = 1)
            }
            (hub.waitingAsks(s.ref).size - 1).takeIf { it > 0 }?.let { more ->
                Spacer(Modifier.height(4.dp))
                Prose(Ui.desk_more_asks.format(more), style = Lettering.fine, color = Hue.textDim)
            }
            block?.content?.takeIf { it.isNotBlank() }?.let { why ->
                Spacer(Modifier.height(6.dp))
                Prose(why, style = Lettering.fine, color = Hue.textMuted)
            }
            Spacer(Modifier.height(12.dp))
            // With "Allow … for this session" there's one more button: the chip keeps its own width and the buttons have the rest, side by side where they fit and wrapping where they don't.
            val roomy = offer is CardOffer.Whole && offer.forChat
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (roomy) StateChip(s, block) else Box(Modifier.weight(1f)) { StateChip(s, block) }
                if (offer is CardOffer.Whole || offer is CardOffer.Partial) {
                    Spacer(Modifier.width(8.dp))
                    if (roomy) Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { PaneAskPills(hub, s.ref, offer, shell) } else PaneAskPills(hub, s.ref, offer, shell)
                }
            }
        }
    }
}

/** Where it runs and for how long. The times go on by themselves, so this reads the clock each second. */
@Composable
private fun Facts(s: Chat, modifier: Modifier = Modifier) {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }
    FrostedCard(modifier) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (fact in factsOf(s, now)) {
                Row(if (fact.board) Modifier.fillMaxWidth().opensBoard() else Modifier) {
                    Prose(fact.label, Modifier.width(FACT_LABEL), style = Lettering.fine, color = Hue.textDim, maxLines = 1)
                    Prose(fact.value, if (fact.board) Modifier else Modifier.weight(1f), style = Lettering.fine, color = if (fact.board) Hue.highlight else Hue.text)
                    if (fact.board) Emblem(Mark.Caret, Modifier.padding(start = 8.dp).align(Alignment.CenterVertically), size = 12.dp, color = Hue.highlight)
                }
            }
        }
    }
}

/** The facts' line that opens the agents board: a hand and a wash under the pointer or the keys, said as the phone's strip says it. */
@Composable
private fun Modifier.opensBoard(): Modifier {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    return pointerHoverIcon(PointerIcon.Hand)
        .background(if (hovered || focused) Hue.text.copy(alpha = 0.08f) else Color.Transparent)
        .clickable(source, indication = null, role = Role.Button, onClickLabel = DesktopStrings.getString(Str.top_bar_agents_open)) { SidePane.openBoard() }
}

private val FACT_LABEL = 128.dp

/** The share of the pane what's asked may take before it scrolls: the chat and the box need the rest. */
private const val ASK_SHARE = 0.4f

/** The share of the pane the status bar may take, opened. */
private const val STATUS_SHARE = 0.45f

/** What the pane keeps for the box and the gaps round it, and for Back. */
private val BOX_ROOM = 88.dp
private val BACK_ROOM = 52.dp

private fun annotatedCommand(tool: String, text: String): AnnotatedString = buildAnnotatedString {
    withStyle(SpanStyle(color = Hue.caution)) { append(if (tool.startsWith("Bash", ignoreCase = true)) "$ " else "› ") }
    append(text)
}

/** Allow promises this exact command: the tool, then all of it as it will run, line breaks and all, never cut. */
@Composable
private fun WholeCommand(offer: CardOffer.Whole) {
    Prose(offer.tool.uppercase(), style = Lettering.caption, color = Hue.caution)
    Spacer(Modifier.height(4.dp))
    MouseSelectable {
        androidx.compose.foundation.text.BasicText(annotatedCommand(offer.tool, offer.text), style = Lettering.codeSmall.copy(color = Hue.text))
    }
}

/**
 * What can't be shown whole on the card (too long, masked, an edit, an MCP tool's input): a few lines of it, masked, and "Show
 * all N lines" to open the rest in place, "Fold away" to shut it. Allow answers it all the same (2026-12-18).
 */
@Composable
private fun PartialCommand(offer: CardOffer.Partial) {
    var open by remember(offer.id) { mutableStateOf(false) }
    Prose(offer.tool.uppercase(), style = Lettering.caption, color = Hue.caution)
    Spacer(Modifier.height(4.dp))
    AskDetailBox(offer.full, if (offer.tool.startsWith("Bash", ignoreCase = true)) "$ " else "› ", open, { open = !open })
}

/**
 * Deny and Allow for every tool's ask ([CardOffer]), and beside a whole command Always and "Allow … for this session" where the ask offers them. While an answer goes it says "Allowing…" or
 * "Denying…" in their place; one that didn't get through brings them back, and says so on the card and in the toast.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaneAskPills(hub: Station, sessionId: String, offer: CardOffer, shell: Shell) {
    var going by remember(offer.id) { mutableStateOf<Boolean?>(null) }
    var failed by remember(offer.id) { mutableStateOf(false) }
    // Whether the answer going is "for this session": it says the phone's words for it, not "Allowing…".
    var forSession by remember(offer.id) { mutableStateOf(false) }
    var askingAlways by remember(offer.id) { mutableStateOf(false) }
    val always = (offer as? CardOffer.Whole)?.takeIf { it.always != null }
    fun send(allow: Boolean, session: Boolean = false, answer: suspend () -> Boolean = { answerCard(hub, sessionId, offer, allow, shell::say) }) {
        if (going != null) return
        going = allow
        forSession = session
        failed = false
        Kernel.jobs.launch {
            val ok = runCatching { answer() }.getOrDefault(false)
            // Answered: the card goes with the hub's next word on it, and these stay until then.
            if (!ok) {
                going = null
                failed = true
            }
        }
    }
    val now = going
    if (now != null) {
        Box(Modifier.heightIn(min = 40.dp), contentAlignment = Alignment.CenterEnd) {
            Prose(
                if (forSession) forChatDoneWords((offer as? CardOffer.Whole)?.tool.orEmpty()) else if (now) Ui.tile_letting.text() else Ui.tile_refusing.text(),
                style = Lettering.fine, color = if (now) Hue.highlight else Hue.textMuted, maxLines = 1,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        return
    }
    Column(horizontalAlignment = Alignment.End) {
        if (failed) {
            Prose(
                Ui.desk_answer_failed.text(), style = Lettering.fine, color = Hue.alarm, maxLines = 2,
                modifier = Modifier.widthIn(max = 280.dp).semantics { liveRegion = LiveRegionMode.Assertive },
            )
            Spacer(Modifier.height(6.dp))
        }
        val buttons: @Composable () -> Unit = {
            Capsule(Ui.refuse.text(), { send(false) }, kind = CapsuleKind.Risky)
            if (always != null) Capsule(Ui.forever.text(), { askingAlways = true }, kind = CapsuleKind.Neutral)
            Capsule(Ui.let.text(), { send(true) }, kind = CapsuleKind.Main)
            // Last and quiet, so Tab reaches it after Allow, and Enter on a button sends that one alone.
            if (offer is CardOffer.Whole && offer.forChat) Capsule(forChatWords(offer.tool), { send(true, session = true) { answerForChat(hub, offer) } }, kind = CapsuleKind.Faint)
        }
        // Side by side, wrapping under in a narrow window only where there's the session's button too; with the three, as before.
        if (offer is CardOffer.Whole && offer.forChat) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) { buttons() }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { buttons() }
        }
    }
    if (askingAlways && always != null) {
        // Claude Code's rule to edit and where it goes: the phone's own sheet, which is the confirm. The ask's row in the chat has what it needs.
        val item = remember(offer.id) { alwaysItem(hub, sessionId, always) }
        if (item != null) {
            AlwaysSheet(
                item,
                onDismiss = { askingAlways = false },
                onSave = { saved ->
                    askingAlways = false
                    send(true) { hub.answerApproval(offer.id, saved) }
                },
            )
        } else {
            // No rule to edit (Claude Code's own "don't ask again"): what Always means, and the whole command.
            ConfirmModal(
                Ui.always_confirm_title.text(), alwaysWords(always, always.always!!), Ui.always_save.text(),
                onConfirm = {
                    askingAlways = false
                    send(true) { answerAlways(hub, always) }
                },
                onDismiss = { askingAlways = false },
                danger = true,
            )
        }
    }
}

/** The ask's row in the chat, which the rule sheet is given: only where Claude Code suggested a rule to edit. */
private fun alwaysItem(hub: Station, sessionId: String, offer: CardOffer.Whole): Post.Permit? =
    if (offer.always?.rules.isNullOrEmpty()) null else hub.posts(sessionId).filterIsInstance<Post.Permit>().firstOrNull { it.permitId == offer.id && it.settled == null }

/** The tag of the session sheet's panel, for the tests. */
const val SHEET_TAG = "session-sheet"

/** Which part of the session sheet a click on the top bar opens. */
internal enum class SheetAt { Overview, Agents, Blocked }
