package com.prudnikweb.hypernova.desktop.ui

import com.prudnikweb.hypernova.ui.components.Liveliness
import com.prudnikweb.hypernova.ui.components.FrostedCard
import com.prudnikweb.hypernova.ui.components.Capsule
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.inHistory
import com.prudnikweb.hypernova.desktop.CardOffer
import com.prudnikweb.hypernova.desktop.Shell
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.desktop.alwaysWords
import com.prudnikweb.hypernova.desktop.answerAlways
import com.prudnikweb.hypernova.desktop.answerCard
import com.prudnikweb.hypernova.desktop.doingLine
import com.prudnikweb.hypernova.desktop.factsOf
import com.prudnikweb.hypernova.desktop.inChatWords
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.prudnikweb.hypernova.ui.LocalLauncher
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.runtime.DisposableEffect
import com.prudnikweb.hypernova.ui.components.popupFrost
import com.prudnikweb.hypernova.ui.home.MenuPage
import com.prudnikweb.hypernova.ui.home.SessionMenu
import com.prudnikweb.hypernova.ui.home.SessionMenuState
import com.prudnikweb.hypernova.ui.session.ModelPickerHost
import com.prudnikweb.hypernova.ui.session.WaitingNameLine
import com.prudnikweb.hypernova.ui.session.SessionSheet
import com.prudnikweb.hypernova.ui.session.SessionSheetBody
import com.prudnikweb.hypernova.data.EditsRepo
import com.prudnikweb.hypernova.ui.session.fileEdits
import com.prudnikweb.hypernova.ui.session.rememberQuickSend
import com.prudnikweb.hypernova.ui.session.ChatAllowance
import com.prudnikweb.hypernova.ui.session.agentsAtWork
import com.prudnikweb.hypernova.ui.session.chatListRows
import com.prudnikweb.hypernova.ui.session.chatWorking
import com.prudnikweb.hypernova.ui.session.rememberChatAllowance
import com.prudnikweb.hypernova.ui.session.rememberTopBarGit
import com.prudnikweb.hypernova.ui.session.sheetAgents
import com.prudnikweb.hypernova.ui.session.stripMore
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.ui.session.ChatTopLine
import com.prudnikweb.hypernova.ui.session.reachWord
import com.prudnikweb.hypernova.ui.session.rememberTopLine
import com.prudnikweb.hypernova.ui.chat.LinkAsk
import com.prudnikweb.hypernova.ui.chat.LinkHandler

/** The tag of the pane beside the list, for the tests. */
const val PANE_TAG = "session-pane"
/** The pane's width at most: past this a line of a command is too long to read. */
internal val PANE_MAX = 800.dp

/**
 * The right pane: [session], or why there's none. It's never another session than the one chosen: if [chosen] goes,
 * it says so and waits, so an Allow can't move under the pointer onto something nobody picked.
 */
@Composable
internal fun SessionPane(hub: Station, chosen: String?, session: Chat?, shell: Shell, menu: SessionMenuState, stale: Boolean, onBack: (() -> Unit)?, modifier: Modifier = Modifier) {
    Box(modifier.testTag(PANE_TAG)) {
        when {
            session != null -> key(session.ref) { Details(hub, session, shell, menu, stale, onBack) }
            chosen != null -> PaneWords(Ui.desk_pane_gone.text(), Ui.desk_pane_gone_body.text(), onBack)
            else -> PaneWords(Ui.desk_pane_none.text(), null, onBack)
        }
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
private fun Details(hub: Station, s: Chat, shell: Shell, menu: SessionMenuState, stale: Boolean, onBack: (() -> Unit)?) {
    val following = remember { ChatFollowing() }
    val opener = LocalLauncher.current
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
    var sheet by ChatKeys.sheetAt
    var modelOpen by remember { mutableStateOf(false) }
    // Escape puts the sheet away before it goes on to the window's keys, and the window's keys open it (SessionsScreen).
    DisposableEffect(Unit) {
        val escape = { (sheet != null).also { if (it) sheet = null } }
        val toggle = { sheet = if (sheet == null) SheetAt.Overview else null }
        ChatKeys.escape = escape
        ChatKeys.sheet = toggle
        onDispose {
            if (ChatKeys.escape === escape) ChatKeys.escape = null
            if (ChatKeys.sheet === toggle) ChatKeys.sheet = null
            // Choosing another session folds it, as leaving the phone's chat does.
            sheet = null
        }
    }
    val quick = rememberQuickSend(hub, s.ref, onBusy = shell::say)
    CompositionLocalProvider(LocalUriHandler provides links) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val askMax = maxHeight * ASK_SHARE
            val statusMax = maxHeight * STATUS_SHARE
            // The box always has its room, in the smallest window too: the card gives way, what's asked scrolling above its pills.
            val rest = maxHeight - BOX_ROOM - if (onBack != null) BACK_ROOM else 0.dp
            val window = LocalWindowInfo.current.containerSize.width / LocalDensity.current.density
            val beside = window >= SHEET_BESIDE.value
            val open = sheet
            Row(Modifier.fillMaxSize()) {
            Column(
                Modifier.weight(1f).fillMaxHeight().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (onBack != null) BackPill(onBack)
                val card = Modifier.widthIn(max = PANE_MAX).fillMaxWidth().graphicsLayer { alpha = if (stale) STALE_ALPHA else 1f }
                PaneAsk(hub, s, shell, menu, askMax, card.heightIn(max = rest.coerceAtLeast(0.dp)))
                // The top bar, between what it is and the chat: what Settings chose. A click opens the session sheet.
                ChatAllowance(
                    hub, s, usage, agentsAtWork(s, sheetAgents(hub.workers(s.ref))), git, onCompact = { quick("/compact") },
                    onOpen = { sheet = SheetAt.Overview }, onAgents = { sheet = SheetAt.Agents }, onBlocked = { sheet = SheetAt.Blocked },
                    more = stripMore(s), modifier = Modifier.widthIn(max = PANE_MAX).fillMaxWidth(),
                )
                ChatList(hub, s, shell, following, box, Modifier.weight(1f).widthIn(max = PANE_MAX).fillMaxWidth()) {
                    Facts(s, Modifier.fillMaxWidth())
                    SessionActions(hub, s, shell, menu, Modifier.fillMaxWidth())
                    val note = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                    Prose(if (s.inHistory) Ui.desk_pane_in_history.text() else Ui.desk_pane_phone_only.text(), note, style = Lettering.fine, color = Hue.textDim)
                }
                // The status bar over the box, as on the phone; opened, it keeps to a share of the pane, and the chat has the rest.
                ChatTopLine(hub, s, status, Modifier.widthIn(max = PANE_MAX).fillMaxWidth().heightIn(max = statusMax))
                ChatBox(hub, s, shell, box, Modifier.widthIn(max = PANE_MAX).fillMaxWidth())
            }
            // The session sheet beside the chat where there's room, so both can be read; else over it as the phone's card. The content is the same.
            if (open != null && beside) key(open) {
                var menuPage by remember { mutableStateOf<MenuPage?>(null) }
                Column(
                    Modifier.width(SHEET_WIDTH).fillMaxHeight().padding(top = 8.dp, end = 16.dp, bottom = 16.dp).testTag(SHEET_TAG)
                        .popupFrost(null, radius = 20.dp).padding(start = 18.dp, end = 18.dp, top = 16.dp),
                ) {
                    SessionSheetBody(
                        hub, s, usage, onModel = { modelOpen = true }, onSwitchAgent = { shell.say(Ui.desk_switch_on_phone.text()) },
                        onRetried = {},onEmptied = { sheet = null }, onDismiss = { sheet = null }, onMenu = { menuPage = it },
                        atBlocked = open == SheetAt.Blocked, atAgents = open == SheetAt.Agents, onCompact = { quick("/compact") },
                    )
                }
                menuPage?.let { SessionMenu(hub, s, { menuPage = null }, start = it) }
            }
            }
            if (open != null && !beside) key(open) {
                SessionSheet(
                    hub, s, usage, onModel = { modelOpen = true }, onSwitchAgent = { shell.say(Ui.desk_switch_on_phone.text()) },
                    onRetried = {},onEmptied = { sheet = null }, onDismiss = { sheet = null },
                    atBlocked = open == SheetAt.Blocked, atAgents = open == SheetAt.Agents, onCompact = { quick("/compact") },
                )
            }
            // The menu brings its own model picker; two at once would both show a switch's questions.
            if (menu.shown?.ref != s.ref) ModelPickerHost(hub, s, modelOpen, onDismiss = { modelOpen = false })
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
                        is CardOffer.NotWhole -> NotWholeCommand(offer)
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { StateChip(s, block) }
                if (offer is CardOffer.Whole || offer is CardOffer.NotWhole) {
                    Spacer(Modifier.width(8.dp))
                    PaneAskPills(hub, s.ref, offer, shell)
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
                Row {
                    Prose(fact.label, Modifier.width(FACT_LABEL), style = Lettering.fine, color = Hue.textDim, maxLines = 1)
                    Prose(fact.value, Modifier.weight(1f), style = Lettering.fine, color = Hue.text)
                }
            }
        }
    }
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

/** What can be said of a command that can't be read whole, masked, and why there's no Allow. */
@Composable
private fun NotWholeCommand(offer: CardOffer.NotWhole) {
    Prose(offer.tool.uppercase(), style = Lettering.caption, color = Hue.caution)
    Spacer(Modifier.height(4.dp))
    Prose(offer.detail, style = Lettering.codeSmall, color = Hue.textMuted, maxLines = 3)
    Spacer(Modifier.height(6.dp))
    Prose(Ui.desk_not_whole.text(), style = Lettering.fine, color = Hue.caution)
}

/**
 * Deny, and Allow only beside a whole command ([CardOffer]). While an answer goes it says "Allowing…" or
 * "Denying…" in their place; one that didn't get through brings them back, and says so on the card and in the toast.
 */
@Composable
private fun PaneAskPills(hub: Station, sessionId: String, offer: CardOffer, shell: Shell) {
    var going by remember(offer.id) { mutableStateOf<Boolean?>(null) }
    var failed by remember(offer.id) { mutableStateOf(false) }
    var askingAlways by remember(offer.id) { mutableStateOf(false) }
    val always = (offer as? CardOffer.Whole)?.takeIf { it.always != null }
    fun send(allow: Boolean, answer: suspend () -> Boolean = { answerCard(hub, sessionId, offer, allow, shell::say) }) {
        if (going != null) return
        going = allow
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
                if (now) Ui.tile_letting.text() else Ui.tile_refusing.text(),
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Capsule(Ui.refuse.text(), { send(false) }, kind = CapsuleKind.Risky)
            if (always != null) Capsule(Ui.forever.text(), { askingAlways = true }, kind = CapsuleKind.Neutral)
            if (offer is CardOffer.Whole) Capsule(Ui.let.text(), { send(true) }, kind = CapsuleKind.Main)
        }
    }
    if (askingAlways && always != null) {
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

/** The tag of the session sheet's panel, for the tests. */
const val SHEET_TAG = "session-sheet"

/** How wide the sheet is beside the chat: all its tabs in view, as a mouse can't drag a row sideways. */
internal val SHEET_WIDTH = 580.dp

/** From a window this wide the sheet goes beside the chat: the list, a readable chat and the sheet. Under it, the sheet comes up over the chat. */
private val SHEET_BESIDE = 1560.dp

/** Which part of the session sheet a click on the top bar opens. */
internal enum class SheetAt { Overview, Agents, Blocked }
