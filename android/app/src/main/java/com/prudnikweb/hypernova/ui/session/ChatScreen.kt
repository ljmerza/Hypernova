package com.prudnikweb.hypernova.ui.session

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.Aside
import com.prudnikweb.hypernova.data.Asides
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.ui.chat.ChatTimeLabel
import com.prudnikweb.hypernova.data.changes.ChangeList
import com.prudnikweb.hypernova.data.ChatCalls
import com.prudnikweb.hypernova.data.ChatSpend
import com.prudnikweb.hypernova.ui.console.ConsoleBar
import com.prudnikweb.hypernova.ui.console.ConsoleKey
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.console.ConsoleTitle
import com.prudnikweb.hypernova.ui.console.ConsoleWhere
import com.prudnikweb.hypernova.data.EditsRepo
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.ui.theme.Easing
import com.prudnikweb.hypernova.ui.components.FrostedFoot
import com.prudnikweb.hypernova.ui.components.FrostedHead
import com.prudnikweb.hypernova.data.HoldUp
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.components.Layer
import com.prudnikweb.hypernova.ui.theme.Lettering
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.components.LocalFrost
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.data.MenuOffer
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.ui.components.ScreenFrame
import com.prudnikweb.hypernova.ui.later.SendLaterSheet
import com.prudnikweb.hypernova.data.Servers
import com.prudnikweb.hypernova.data.SessionCarry
import com.prudnikweb.hypernova.ui.home.SessionMenu
import com.prudnikweb.hypernova.ui.theme.Spacing
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.chat.TIME_LABEL_GAP
import com.prudnikweb.hypernova.data.Task
import com.prudnikweb.hypernova.data.Dialog
import com.prudnikweb.hypernova.data.TerminalAsk
import com.prudnikweb.hypernova.ui.voice.VoiceNote
import com.prudnikweb.hypernova.ui.voice.VoicePanelAbove
import com.prudnikweb.hypernova.ui.later.WaitingLaterSheet
import com.prudnikweb.hypernova.ui.theme.atlasConsoleLook
import dev.chrisbanes.haze.hazeSource
import com.prudnikweb.hypernova.data.knownShortcuts
import com.prudnikweb.hypernova.data.reachIssueText
import com.prudnikweb.hypernova.ui.voice.rememberVoiceBox
import com.prudnikweb.hypernova.ui.later.rememberWaitingLater
import com.prudnikweb.hypernova.ui.components.screenSides
import com.prudnikweb.hypernova.data.sendPrompt
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.data.strings
import com.prudnikweb.hypernova.ui.chat.trackEnd

// The session sheet: closed, or open plainly, at its blocked calls, or on its agents.
private const val SHEET_NONE = 0
private const val SHEET_PLAIN = 1
private const val SHEET_BLOCKED = 2
private const val SHEET_AGENTS = 3

// Longest "doing" taken from what the session is busy with before the band says Working instead.
private const val DOING_MAX = 18

// The room the owner set above the bottom bar's first part, and between the working panel and the box.
private val footTopRoom = 16.dp
private val panelToBox = 2.dp

private val cardRoom = 8.dp
private val listBreath = 8.dp

@Composable
internal fun PendingForComputer(hub: Station, onBack: () -> Unit) {
    ScreenFrame(sourceKey = "waiting", title = stringResource(R.string.pending_computer_heading), onBack = onBack) { top, source ->
        Column(
            source.fillMaxSize().padding(top = top + 16.dp).screenSides(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val link = hub.reach
            val trying = link.condition == ReachState.Opening ||
                (link.condition == ReachState.Reopening && link.issue == null) ||
                link.tryingAgain
            if (trying) {
                BusyLine(stringResource(R.string.pending_computer_detail))
            } else {
                Prose(
                    reachIssueText(LocalContext.current.resources.strings, link),
                    style = Lettering.main, color = Hue.textMuted, overflow = TextOverflow.Clip,
                )
                Button(stringResource(R.string.pending_computer_redo), { hub.tryAgain() }, glyph = Mark.Refresh)
            }
        }
    }
}

@Composable
fun ChatScreen(
    hub: Station,
    sessionId: String,
    onBack: () -> Unit,
    opening: Int = 0,
    usageOf: @Composable (sessionId: String, key: String) -> ChatSpend? = { id, key -> rememberChatAllowance(id, key) },
    todosOf: suspend (String) -> Result<List<Task>> = ChatCalls::tasks,
    gitOf: suspend (String) -> Result<ChangeList> = { EditsRepo.fetch(it) },
) {
    // The attachments come first: a photo handed back after a restart lands here before any session is known.
    val (attach, pickers) = rememberEnclose(sessionId, hub)
    val launcher = LocalLauncher.current
    // What this screen has already done once (opened a replacement, gone back, told the hub it's viewed).
    val doneOnce = remember { mutableSetOf<Any>() }
    val once: (Any, () -> Unit) -> Unit = { key, act -> if (doneOnce.add(key)) act() }

    val chat = hub.chat(sessionId)
    if (chat == null) {
        val next = hub.replacedBy(sessionId)
        when {
            next != null -> SideEffect { once(sessionId to next) { launcher.moveChat(next) } }
            computerAway(hub) -> PendingForComputer(hub, onBack)
            else -> SideEffect { once("back" to sessionId) { onBack() } }
        }
        return
    }
    SideEffect { once("viewed" to sessionId) { hub.viewed(sessionId) } }

    SessionView(
        hub, sessionId, chat, attach, pickers, onBack, opening, usageOf,
        panelOf = { s, posts, delivering, away -> rememberTopLine(hub, s, posts, delivering, away = away, todosOf = todosOf) },
        gitBandOf = { s, edits, linked -> rememberTopBarGit(s, edits, linked, gitOf) },
    )
}

@Composable
private fun SessionView(
    hub: Station,
    sessionId: String,
    chat: Chat,
    attach: EncloseState,
    pickers: EnclosePickers,
    onBack: () -> Unit,
    opening: Int,
    usageOf: @Composable (String, String) -> ChatSpend?,
    panelOf: @Composable (Chat, List<Post>, Boolean, String?) -> TopLineState,
    gitBandOf: @Composable (Chat, Int, Boolean) -> SheetGit?,
) {
    val launcher = LocalLauncher.current
    val flash = LocalFlash.current
    val life = LocalLifeScope.current
    val screenScope = rememberCoroutineScope()
    val density = LocalDensity.current

    var trayOpen by rememberSaveable { mutableStateOf(false) }
    var sheet by rememberSaveable(sessionId) { mutableIntStateOf(SHEET_NONE) }
    var pickingModel by rememberSaveable { mutableStateOf(false) }
    var moveTo by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    var text by rememberSaveable(sessionId) { mutableStateOf("") }
    var leftInTerminal by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    var logoutFlag by remember(sessionId) { mutableStateOf<Boolean?>(null) }
    var letThrough by remember(sessionId) { mutableStateOf(false) }
    var following by rememberSaveable { mutableStateOf(true) }
    var laterOpen by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    var scheduling by remember(sessionId) { mutableStateOf<String?>(null) }
    var menuKey by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    var sessionMenuOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var continuing by remember(sessionId) { mutableStateOf(false) }
    val shownAsk: MutableState<String?> = rememberSaveable(sessionId) { mutableStateOf(null) }
    var followedOpening by rememberSaveable { mutableIntStateOf(opening) }
    val runOpen = remember(sessionId) { mutableStateMapOf<String, Boolean>() }
    val anchor: MutableState<String?> = remember(sessionId) { mutableStateOf(null) }
    val headPx = remember { mutableIntStateOf(0) }
    val footPx = remember { mutableIntStateOf(0) }

    CarryWords(sessionId) { text }

    val handedBack = EncloseDrafts.handedBack(sessionId)
    LaunchedEffect(sessionId, handedBack) {
        val back = EncloseDrafts.reclaim(sessionId)
        if (back != null) text = EncloseDrafts.joined(back, text)
    }

    // ── The facts ──
    val posts = hub.posts(sessionId)
    val delivering = hub.delivering(sessionId)
    val reach = hub.reach
    val linked = reach.condition == ReachState.Open
    val working = chatWorking(hub, chat, posts)
    val linkWords = reachWord(reach.condition, reach.issue)
    // The session's own menu, as Home offers it: only while the server's list is fresh and the menu has something.
    val menuOffered = Servers.fresh(reach.condition) && MenuOffer.of(chat).any
    val sessionMenuShown = sessionMenuOpen && menuOffered
    val panel = panelOf(chat, posts, delivering, if (linked) null else linkWords)
    val termAsk = TerminalAsk.of(chat)
    val rows = remember(posts, termAsk) { chatListRows(posts, termAsk) }
    val usage = usageOf(sessionId, rows.tailKey + "|" + working + "|" + chat.llm)
    val git = gitBandOf(chat, fileEdits(posts), linked)
    val block = currentStall(hub, chat)
    val quickSend = rememberQuickSend(hub, sessionId, onBusy = { leftInTerminal = it })
    val later = rememberWaitingLater(hub, sessionId)
    val glideFps = rememberGlideFps()
    val movement = LocalMovement.current
    val noFilesForAside = stringResource(R.string.aside_no_files)
    val gate = rememberFilesFirst(sessionId, attach)

    fun askAside(question: String, words: String) {
        text = ""
        leftInTerminal = null
        trayOpen = false
        if (attach.documents.isNotEmpty()) flash(noFilesForAside)
        val holder = Aside(
            id = "local:" + System.nanoTime(), question = question, state = Aside.ASKING,
            answer = null, error = null, clipped = false, askedAt = System.currentTimeMillis(),
        )
        Asides.note(sessionId, holder, chat = true)
        life.launch {
            var asked = false
            try {
                hub.askAside(sessionId, question)
                    .onSuccess {
                        Asides.remove(sessionId, holder.id)
                        Asides.note(sessionId, it, chat = true)
                        asked = true
                    }
                    .onFailure { flash(it.message ?: "") }
            } finally {
                if (!asked) {
                    Asides.remove(sessionId, holder.id)
                    EncloseDrafts.handBack(sessionId, words)
                }
            }
        }
    }

    fun sendNow(replace: Boolean) {
        val now = hub.chat(sessionId) ?: chat
        val words = text
        if (!now.codex && attach.documents.isEmpty() && isSignInCommand(words)) {
            text = ""
            leftInTerminal = null
            launcher.signIn()
            return
        }
        if (!now.codex && isSignOutCommand(words) && !letThrough) {
            logoutFlag = replace
            return
        }
        letThrough = false
        val question = Asides.sideQuestion(words)
        if (question != null && asideReach(now)) {
            askAside(question, words)
            return
        }
        if (!gate.mayGo(replace)) return
        val files = EncloseDrafts.claim(sessionId)
        if (words.isBlank() && files.isEmpty()) return
        text = ""
        leftInTerminal = null
        trayOpen = false
        life.launch {
            sendPrompt(
                hub, sessionId, words, files, replace,
                onSwitch = launcher.moveChat,
                onBusy = { leftInTerminal = it },
                onFail = flash,
            )
        }
    }

    FilesFirstEffect(gate, attach) { replace -> sendNow(replace) }

    val voice = rememberVoiceBox(hub, text = { text }, setText = { text = it }, onSend = { sendNow(false) })
    val speechAvailable = voice.voice.speechAvailable
    LaunchedEffect(voice, speechAvailable) { if (speechAvailable) voice.voice.firstAppearance() }

    // Reading an answer off the terminal while the latest side question is still being asked there.
    val lastAside = Asides.last(sessionId)
    val polledId = lastAside?.takeIf { it.asking && !it.id.startsWith("local:") }?.id
    LaunchedEffect(sessionId, lastAside?.id, lastAside?.asking) {
        if (polledId == null) return@LaunchedEffect
        while (true) {
            delay(ASIDE_POLL_MS)
            hub.aside(sessionId).getOrNull()?.let { Asides.note(sessionId, it) }
        }
    }

    // ── The list ──
    val list = rememberSaveable(sessionId, saver = LazyListState.Saver) {
        LazyListState((posts.size - 1).coerceAtLeast(0))
    }
    FollowWithTheList(list) { following = it }
    val hasOlder = hub.hasOlder(sessionId)
    val above = if (hasOlder) 1 else 0
    val laterCount = if (later.isNotEmpty()) 1 else 0
    KeepPlaceOverEarlier(list, posts, rows.rows, anchor, above = { above })

    var endOfItem by remember { mutableStateOf<Int?>(null) }
    if (opening != followedOpening) {
        followedOpening = opening
        following = true
        shownAsk.value = null
        endOfItem = if (posts.isEmpty()) 0 else (rows.rows.size - 1 + above + laterCount).coerceAtLeast(0)
    }
    LaunchedEffect(endOfItem) {
        val target = endOfItem ?: return@LaunchedEffect
        showEndOf(list, target)
        endOfItem = null
    }

    val imeInsets = WindowInsets.ime
    val navInsets = WindowInsets.navigationBars
    val statusInsets = WindowInsets.statusBars
    val lift: () -> Int = { (imeInsets.getBottom(density) - navInsets.getBottom(density)).coerceAtLeast(0) }
    LaunchedEffect(list, density) {
        var was = lift()
        snapshotFlow { lift() }.collect { now ->
            if (now > was && following) list.scrollBy((now - was).toFloat())
            was = now
        }
    }

    FollowChatTail(
        list, posts, rows, working, following = { following }, shownAsk = shownAsk,
        above = { above + laterCount }, also = footPx.intValue to later.size,
    )

    val room = remember(density, imeInsets, navInsets, statusInsets) {
        ChatListRoom(
            density,
            topPx = { headPx.intValue.takeIf { it > 0 } ?: statusInsets.getTop(density) },
            bottomPx = { footPx.intValue + lift() },
        )
    }
    val sourceKey = "session:$sessionId"
    val frost = LocalFrost.current
    val look = atlasConsoleLook()
    val openTerminal = { launcher.tty(sessionId) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().hazeSource(frost, zIndex = Layer.BODY, key = sourceKey),
            state = list,
            contentPadding = room,
        ) {
            chatRows(
                hub, sessionId, posts, rows, working, runOpen, anchor,
                known = knownShortcuts(chat.workFolder),
                onMenu = { menuKey = it.rowId },
                termAsk = { row, modifier ->
                    TerminalAskCard(
                        row.ask,
                        onPick = { choice ->
                            life.launch {
                                hub.pickInDialog(sessionId, row.ask.menuId, choice)
                                    .onFailure { flash(it.message ?: "") }
                            }
                        },
                        onOpen = openTerminal,
                        modifier = modifier,
                    )
                },
                later = later,
                onOpenLater = { laterOpen = it },
            )
        }

        val gapPx = with(density) { TIME_LABEL_GAP.roundToPx() }
        ChatTimeLabel(
            hub, sessionId, opening, list, following = { following }, top = { headPx.intValue + gapPx },
            modifier = Modifier.align(Alignment.TopCenter),
        )

        // ── The header ──
        val band = bandState(hub, chat, delivering, linked, working, linkWords, panel.shown, block)
        FrostedHead(
            frost, sourceKey,
            Modifier.fillMaxWidth().align(Alignment.TopCenter).onSizeChanged { headPx.intValue = it.height },
        ) {
            Column(Modifier.fillMaxWidth().windowInsetsPadding(statusInsets)) {
                val keys = buildList<@Composable () -> Unit> {
                    if (chat.tty != null || chat.codex) add {
                        val open = (chat.tty?.computerCols ?: 0) > 0
                        ConsoleKey(stringResource(R.string.view_tty), openTerminal, look) { tint ->
                            Emblem(Mark.Tty, color = if (open) look.live else tint)
                        }
                    }
                }
                ConsoleBar(
                    look,
                    lead = {
                        ConsoleKey(stringResource(R.string.go_previous), onBack, look) { tint -> Emblem(Mark.Return, color = tint) }
                    },
                    keys = keys,
                    leadIsKey = true,
                    middle = {
                        Column {
                            val nameSpan = remember { TouchSpan() }
                            val nameTap = if (menuOffered) {
                                Modifier.touchSpan(
                                    nameTarget, nameSpan,
                                    Modifier.clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClickLabel = stringResource(R.string.session_menu),
                                        role = Role.Button,
                                        onClick = { sessionMenuOpen = true },
                                    ),
                                )
                            } else {
                                Modifier
                            }
                            Box(nameTap) { ConsoleTitle(chat.name, look) }
                            ConsoleWhere(
                                chat.workspace, look,
                                place = hub.computer.name.takeIf { it.isNotBlank() },
                                after = chat.tag,
                            )
                        }
                    },
                )
                MoveLine(hub, chat, Modifier.screenSides())
                ChatStatusBand(
                    hub, chat, usage, agentsAtWork(chat, sheetAgents(hub.workers(sessionId))), git, band,
                    onCompact = { quickSend("/compact") },
                    onOpen = { sheet = SHEET_PLAIN },
                    onAgents = { sheet = SHEET_AGENTS },
                    onBlocked = { sheet = SHEET_BLOCKED },
                    more = stripMore(chat),
                    look = look,
                )
            }
        }

        // ── The bottom bar ──
        val navRoom: Dp = with(density) { navInsets.getBottom(density).toDp() }
        FrostedFoot(
            frost, sourceKey,
            Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(imeInsets.exclude(navInsets).only(WindowInsetsSides.Bottom))
                .onSizeChanged { footPx.intValue = it.height },
        ) {
            Column(Modifier.fillMaxWidth().screenSides().padding(top = footTopRoom)) {
                val permitWaiting = posts.any { it is Post.Permit && it.settled == null }
                val hasTerminal = chat.tty != null
                val signInShown = chat.loginScreen && hasTerminal && !chat.codex
                val menuNow: Dialog? = chat.dialog?.takeIf {
                    !permitWaiting && !signInShown && hasTerminal && !chat.codex && TerminalAsk.of(it) == null
                }

                if (signInShown) {
                    TerminalLoginCard(
                        onSignIn = { hub.halt(sessionId); launcher.signIn() },
                        onOpen = openTerminal,
                    )
                    Spacer(Modifier.height(cardRoom))
                }

                KeptWhileFolding(menuNow, movement.subdued) { menu ->
                    ChoicesCard(
                        menu,
                        onPick = { choice, alt ->
                            life.launch {
                                hub.pickInDialog(sessionId, menu.ref, choice, alt).onFailure { flash(it.message ?: "") }
                            }
                        },
                        onOpen = openTerminal,
                        onStep = { move, step ->
                            life.launch {
                                hub.menuStep(sessionId, menu.ref, move, step).onFailure { flash(it.message ?: "") }
                            }
                        },
                    )
                }

                if (hasTerminal && chat.condition == ChatState.YourTurn && !permitWaiting && !signInShown &&
                    menuNow == null && termAsk == null && chat.question == null
                ) {
                    PendingCard(codex = chat.codex, onOpen = openTerminal)
                    Spacer(Modifier.height(cardRoom))
                }

                leftInTerminal?.let { unsent ->
                    TtyTextCard(
                        unsent,
                        onReplace = { sendNow(true) },
                        onOpen = { leftInTerminal = null; openTerminal() },
                        onDismiss = { leftInTerminal = null },
                    )
                    Spacer(Modifier.height(cardRoom))
                }

                KeptWhileFolding(block, movement.subdued) { held ->
                    StalledCard(hub, chat, held) { id ->
                        following = true
                        if (id != sessionId) launcher.moveChat(id)
                    }
                }

                if (chat.pausedAway) {
                    HaltedCard(busy = continuing, codex = chat.codex) {
                        if (!continuing) {
                            continuing = true
                            following = true
                            life.launch {
                                try {
                                    hub.carryOn(sessionId)
                                        .onSuccess { id -> if (id != sessionId) launcher.moveChat(id) }
                                        .onFailure { flash(it.message ?: "") }
                                } finally {
                                    continuing = false
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(cardRoom))
                }

                val asideShown = Asides.card(sessionId)
                AsideCardHost(
                    asideShown, terminal = terminalReach(chat),
                    onTerminal = openTerminal,
                    onDismiss = { Asides.dismiss(sessionId, it.id) },
                )
                if (asideShown != null) Spacer(Modifier.height(cardRoom))

                Unfolding(!following && list.canScrollForward, movement.subdued) {
                    Column {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Button(stringResource(R.string.leap_newest), {
                                following = true
                                screenScope.launch { trackEnd(list, glideFps.value, movement.subdued) }
                            })
                        }
                        Spacer(Modifier.height(cardRoom))
                    }
                }

                ChatTopLine(
                    hub, chat, panel,
                    Modifier.weight(1f, fill = false).statusPanelRoom(footTopRoom) { headPx.intValue },
                )

                val noteShown = !hasTerminal && text.isNotBlank() && chat.startedIn == "tty" && chat.stage != ChatStage.Over
                if (noteShown) {
                    Prose(
                        stringResource(R.string.tty_chat_remark),
                        Modifier.padding(top = 4.dp),
                        style = Lettering.fine, color = Hue.textDim, overflow = TextOverflow.Clip,
                    )
                }
                if (panel.shown || noteShown) Spacer(Modifier.height(panelToBox))

                if (reopenOffered(chat)) {
                    ResumeKey(hub, chat) { id ->
                        following = true
                        if (id != sessionId) launcher.moveChat(id)
                    }
                    Spacer(Modifier.height(cardRoom))
                }

                val query = if (chat.codex) null else shortcutQuery(text)
                val commands = rememberShortcuts(hub, chat.workFolder, wanted = query != null)
                KeptWhileFolding(query, movement.subdued, fade = false) { q ->
                    Column {
                        ShortcutSuggestions(commands, q, onPick = { c ->
                            if (sendsAtOnce(c)) {
                                text = ""
                                quickSend("/" + c.name)
                            } else {
                                text = "/" + c.name + " "
                            }
                        })
                        Spacer(Modifier.height(cardRoom))
                    }
                }

                if (!chat.codex) {
                    commands.picked(text)?.takeIf { it.argsHint.isNotBlank() }?.let { c ->
                        ShortcutHint(c, Modifier.padding(vertical = 4.dp))
                    }
                }

                Unfolding(trayOpen, movement.subdued) {
                    Column {
                        EncloseTray(pickers, onPicked = { trayOpen = false })
                        Spacer(Modifier.height(cardRoom))
                    }
                }

                VoiceNote(voice)
                VoicePanelAbove(voice)

                PromptBox(
                    text = text,
                    hint = chatBoxHint(hub, chat, block),
                    onText = { text = it },
                    attach = attach,
                    trayOpen = trayOpen,
                    onTray = { trayOpen = !trayOpen },
                    voiceBox = voice,
                    onSendLater = if (attach.canWait(text)) ({ scheduling = text }) else null,
                )
                Spacer(Modifier.height(navRoom + 6.dp))
            }
        }

        // ── The sheets ──
        scheduling?.let { words ->
            SendLaterSheet(
                hub, chat, words, attach,
                onSent = { text = ""; scheduling = null },
                onDismiss = { scheduling = null },
            )
        }
        laterOpen?.let { id -> WaitingLaterSheet(hub, chat, later, id, onClose = { laterOpen = null }) }
        ChatMenuFrame(hub, chat, posts, menuKey, onQuote = { quote -> text = quote + text }, onDismiss = { menuKey = null })
        if (sheet != SHEET_NONE) {
            SessionSheet(
                hub, chat, usage,
                onModel = { pickingModel = true },
                onSwitchAgent = { to -> sheet = SHEET_NONE; moveTo = to },
                onRetried = {},
                onEmptied = { sheet = SHEET_NONE },
                onDismiss = { sheet = SHEET_NONE },
                atBlocked = sheet == SHEET_BLOCKED,
                atAgents = sheet == SHEET_AGENTS,
                onCompact = { quickSend("/compact") },
            )
        }
        if (sessionMenuShown) {
            SessionMenu(hub, chat, onDismiss = { sessionMenuOpen = false })
        } else {
            // The menu brings its own model picker; two at once would both show a switch's questions.
            ModelPickerHost(hub, chat, pickingModel, onDismiss = { pickingModel = false })
        }
        moveTo?.let { to ->
            EngineMoveSheet(
                hub, chat, to,
                onSwitched = { id -> moveTo = null; launcher.moveChat(id) },
                onDismiss = { moveTo = null },
            )
        }
        logoutFlag?.let { flag ->
            LogoutConfirm(
                hub.computer.name,
                onSignOut = { logoutFlag = null; letThrough = true; sendNow(flag) },
                onCancel = { logoutFlag = null },
            )
        }
    }
}

// Hands the box's words on after each composition that reads them; kept small so typing recomposes only this.
@Composable
private fun CarryWords(sessionId: String, words: () -> String) {
    val now = words()
    SideEffect { SessionCarry.typing(sessionId, now) }
}

@Composable
private fun bandState(
    hub: Station,
    chat: Chat,
    delivering: Boolean,
    linked: Boolean,
    working: Boolean,
    linkWords: String,
    panelShown: Boolean,
    block: HoldUp?,
): BandState {
    val look: ConsoleLook = atlasConsoleLook()
    val stage = chat.stage
    val condition = chat.condition
    val doing = when {
        delivering && stage != ChatStage.Busy -> stringResource(R.string.condition_delivering)
        stage == ChatStage.Launching -> stringResource(R.string.condition_booting)
        else -> chat.busyWith.substringBefore(':').trim().takeIf { it.isNotBlank() && it.length <= DOING_MAX }
            ?: stringResource(R.string.condition_active)
    }
    val agentsOnly = linked && !working && chat.busyWorkerCount > 0 &&
        condition == ChatState.Resting && stage != ChatStage.Over
    val quietRest = stage == ChatStage.Resting ||
        (condition == ChatState.Resting && stage != ChatStage.Over && stage != ChatStage.Broke && stage != ChatStage.Launching)
    val blockWords = block?.let { b ->
        stallLabel(b, hub.backends.firstOrNull { it.ref == chat.backendRef }?.standing)
    }
    val stageWords = stageLabel(chat)

    val words = when {
        panelShown -> ""
        !linked -> linkWords
        working -> doing
        agentsOnly -> stringResource(R.string.workers_caption)
        blockWords != null -> blockWords
        quietRest -> ""
        else -> stageWords
    }
    val tone: Color = when {
        !linked -> look.dim
        block?.yourMove == true -> look.ask
        stage == ChatStage.Broke -> look.stop
        condition == ChatState.YourTurn -> look.ask
        working || agentsOnly -> look.live
        block != null -> look.dim
        else -> look.idle
    }
    val tag = stringResource(
        when {
            !linked -> R.string.console_tag_off
            stage == ChatStage.Broke -> R.string.console_tag_err
            block != null -> R.string.console_tag_wait
            condition == ChatState.YourTurn -> R.string.console_tag_ask
            working || agentsOnly -> R.string.console_tag_run
            stage == ChatStage.Over -> R.string.console_tag_end
            else -> R.string.console_tag_idle
        },
    )
    val seconds by produceState(0L, chat.ref, working) {
        value = 0L
        if (!working) return@produceState
        val start = withFrameMillis { it }
        while (true) {
            val spent = (withFrameMillis { it } - start).coerceAtLeast(0L)
            value = spent / 1_000L
            delay(1_000L - spent % 1_000L)
        }
    }
    val after = if (working && !panelShown) spentClock(seconds) else null
    val said = words.ifEmpty {
        when {
            !linked -> linkWords
            working -> doing
            else -> stageWords
        }
    }
    return BandState(tag = tag, tone = tone, filled = linked && stage != ChatStage.Over, words = words, after = after, said = said)
}

private fun spentClock(seconds: Long): String =
    if (seconds < 60) "${seconds}s" else "${seconds / 60}m ${seconds % 60}s"

// Scrolls so the end of the item at [index] sits at the end of the list's viewport.
private suspend fun showEndOf(list: LazyListState, index: Int) {
    list.scrollToItem(index)
    val info = list.layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return
    val overBy = item.offset + item.size - (info.viewportEndOffset - info.afterContentPadding)
    if (overBy > 0) list.scrollBy(overBy.toFloat())
}

// Gives [click] an area at least [least] each way, grown evenly up and down and only towards the end side, while
// the layout around it still sees the content's own size: a finger finds the name even with the list under it.
private class TouchSpan { var limits = Constraints(); var width = 0; var height = 0 }

private val nameTarget = 48.dp

private fun Modifier.touchSpan(least: Dp, span: TouchSpan, click: Modifier): Modifier = this
    .layout { measurable, constraints ->
        span.limits = constraints
        val grown = measurable.measure(Constraints())
        val lift = (grown.height - span.height) / 2
        layout(span.width, span.height) { grown.placeRelative(0, -lift) }
    }
    .then(click)
    .layout { measurable, _ ->
        val own = measurable.measure(span.limits)
        span.width = own.width
        span.height = own.height
        val leastPx = least.roundToPx()
        val w = max(own.width, leastPx)
        val h = max(own.height, leastPx)
        layout(w, h) { own.placeRelative(0, (h - own.height) / 2) }
    }

// The list's padding, read while it measures so the keyboard's slide only lays the list out again.
private class ChatListRoom(
    private val density: Density,
    private val topPx: () -> Int,
    private val bottomPx: () -> Int,
) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp = Spacing.side
    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp = Spacing.side
    override fun calculateTopPadding(): Dp = with(density) { topPx().toDp() } + listBreath
    override fun calculateBottomPadding(): Dp = with(density) { bottomPx().toDp() } + listBreath
}

@Composable
private fun ColumnScope.Unfolding(visible: Boolean, subdued: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible,
        enter = if (subdued) EnterTransition.None else expandVertically(tween(Easing.POPUP, easing = Easing.Swift)),
        exit = if (subdued) ExitTransition.None else shrinkVertically(tween(Easing.POPUP, easing = Easing.Swift)),
    ) { content() }
}

// Unfolds while [now] is there, and keeps drawing the last one while it folds away.
@Composable
private fun <T : Any> ColumnScope.KeptWhileFolding(
    now: T?,
    subdued: Boolean,
    fade: Boolean = true,
    content: @Composable (T) -> Unit,
) {
    var last by remember { mutableStateOf(now) }
    if (now != null) last = now
    val spec = tween<IntSize>(Easing.UNVEIL, easing = Easing.Swift)
    val fadeSpec = tween<Float>(Easing.UNVEIL, easing = Easing.Swift)
    AnimatedVisibility(
        now != null,
        enter = when {
            subdued -> EnterTransition.None
            fade -> expandVertically(spec) + fadeIn(fadeSpec)
            else -> expandVertically(spec)
        },
        exit = when {
            subdued -> ExitTransition.None
            fade -> shrinkVertically(spec) + fadeOut(fadeSpec)
            else -> shrinkVertically(spec)
        },
    ) {
        last?.let { shown ->
            Column {
                content(shown)
                if (fade) Spacer(Modifier.height(cardRoom))
            }
        }
    }
}
