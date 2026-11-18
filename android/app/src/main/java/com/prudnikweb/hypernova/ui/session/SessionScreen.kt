// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.session

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.Aside
import com.prudnikweb.hypernova.data.Asides
import com.prudnikweb.hypernova.data.AttachDrafts
import com.prudnikweb.hypernova.data.Blocked
import com.prudnikweb.hypernova.ui.components.BlurredBottom
import com.prudnikweb.hypernova.ui.components.BlurredTop
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.data.changes.ChangeList
import com.prudnikweb.hypernova.data.ChangesRepo
import com.prudnikweb.hypernova.data.ChatRepo
import com.prudnikweb.hypernova.ui.chat.ChatTimeLabel
import com.prudnikweb.hypernova.ui.console.ConsoleBar
import com.prudnikweb.hypernova.ui.console.ConsoleKey
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.console.ConsoleTitle
import com.prudnikweb.hypernova.ui.console.ConsoleWhere
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.ui.components.LoadingLine
import com.prudnikweb.hypernova.ui.LocalAppScope
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.components.LocalHaze
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.ScreenScaffold
import com.prudnikweb.hypernova.ui.later.SendLaterSheet
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SessionCarry
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.SessionUsage
import com.prudnikweb.hypernova.data.SlashCommand
import com.prudnikweb.hypernova.ui.theme.Spacing
import com.prudnikweb.hypernova.ui.chat.TIME_LABEL_GAP
import com.prudnikweb.hypernova.data.TermMenu
import com.prudnikweb.hypernova.data.TerminalAsk
import com.prudnikweb.hypernova.data.Todo
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.voice.VoiceNote
import com.prudnikweb.hypernova.ui.voice.VoicePanelAbove
import com.prudnikweb.hypernova.ui.later.WaitingLaterSheet
import com.prudnikweb.hypernova.ui.components.Z
import com.prudnikweb.hypernova.ui.theme.atlasConsoleLook
import com.prudnikweb.hypernova.ui.chat.followTail
import dev.chrisbanes.haze.hazeSource
import com.prudnikweb.hypernova.data.knownCommands
import com.prudnikweb.hypernova.data.linkProblemText
import com.prudnikweb.hypernova.ui.voice.rememberVoiceBox
import com.prudnikweb.hypernova.ui.later.rememberWaitingLater
import com.prudnikweb.hypernova.ui.components.screenSides
import com.prudnikweb.hypernova.data.sendPrompt
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.data.strings

/** The bottom bar's top padding, where the chat fades under the blur. */
private val BAR_TOP: Dp = 16.dp

/** Remembers the last non-null value it was given (so a card keeps drawing while it folds away). */
private class Last<T : Any> { var value: T? = null }

@Composable
private fun <T : Any> rememberLast(now: T?): T? {
    val last = remember { Last<T>() }
    if (now != null) last.value = now
    return last.value
}

/** The list's padding, read while measuring. */
private class LivePadding(private val top: () -> Dp, private val bottom: () -> Dp) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp = Spacing.side
    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp = Spacing.side
    override fun calculateTopPadding(): Dp = top()
    override fun calculateBottomPadding(): Dp = bottom()
}

private val menuIn: EnterTransition
    get() = fadeIn(tween(Motion.DIALOG)) + expandVertically(tween(Motion.REVEAL, easing = Motion.Expo))
private val menuOut: ExitTransition
    get() = fadeOut(tween(Motion.DIALOG)) + shrinkVertically(tween(Motion.DIALOG))
private val pillIn: EnterTransition
    get() = fadeIn(tween(Motion.FAST)) + expandVertically(tween(Motion.DIALOG, easing = Motion.Expo))
private val pillOut: ExitTransition
    get() = fadeOut(tween(Motion.FAST)) + shrinkVertically(tween(Motion.DIALOG, easing = Motion.Expo))

/** The elapsed time: `42s` under a minute, else `3m 7s`. */
private fun elapsed(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s < 60) "${s}s" else "${s / 60}m ${s % 60}s"
}

/** Where an opening lands: 0 with no items; else the last row, past "Show earlier" and the send-later row; at least 0. */
private fun openingEnd(noItems: Boolean, rows: Int, above: Int, laterRows: Int): Int =
    if (noItems) 0 else (rows - 1 + above + laterRows).coerceAtLeast(0)

/** The keyboard's lift: the IME's bottom inset less the navigation bar's, at least 0. */
private fun keyboardLift(ime: WindowInsets, nav: WindowInsets, density: Density): Int =
    (ime.getBottom(density) - nav.getBottom(density)).coerceAtLeast(0)

/** A session or agent screen opened before the server has said what it has: a header with Back, where the link is, and a way to try now. */
@Composable
internal fun WaitingForMac(hub: Hub, onBack: () -> Unit) {
    val res = LocalContext.current.resources
    ScreenScaffold(sourceKey = "waiting", title = stringResource(R.string.waiting_mac_title), onBack = onBack) { top, source ->
        Column(Modifier.fillMaxSize().then(source).padding(top = top + 8.dp).screenSides()) {
            val link = hub.link
            if (link.state == LinkState.Connecting || (link.state == LinkState.Reconnecting && link.problem == null) || link.retrying) {
                LoadingLine(stringResource(R.string.waiting_mac_body))
            } else {
                HText(linkProblemText(res.strings, link), style = Type.body, color = HN.inkMuted)
                Spacer(Modifier.height(14.dp))
                Button(stringResource(R.string.waiting_mac_retry), { hub.retry() }, glyph = Glyph.Reload)
            }
        }
    }
}

/** [opening]: which opening of the session this is (a new one each time it's opened from outside). */
@Composable
fun SessionScreen(
    hub: Hub, sessionId: String, onBack: () -> Unit, opening: Int = 0,
    /** The session's usage for its band and sheet; a screen test passes its own. */
    usageOf: @Composable (sessionId: String, key: String) -> SessionUsage? = { id, key -> rememberSessionUsage(id, key) },
    /** The agent's to-do list for the working panel; a screen test passes its own. */
    todosOf: suspend (String) -> Result<List<Todo>> = ChatRepo::todos,
    /** The changes route for the band's git item; a screen test passes its own. */
    gitOf: suspend (String) -> Result<ChangeList> = { ChangesRepo.load(it) },
) {
    // First, always: a photo the camera hands back after a restart arrives here before the sessions do.
    val (attach, pickers) = rememberAttach(sessionId, hub)
    val session = hub.session(sessionId)
    if (session == null) {
        val opener = LocalOpener.current
        val replacement = hub.replacedBy(sessionId)?.takeIf { hub.session(it) != null }
        when {
            replacement != null -> LaunchedEffect(sessionId, replacement) { opener.switchSession(replacement) }
            macAway(hub) -> WaitingForMac(hub, onBack)
            else -> LaunchedEffect(sessionId) { onBack() }
        }
        return
    }
    SessionChat(hub, session, sessionId, onBack, opening, usageOf, todosOf, gitOf, attach, pickers)
}

@Composable
private fun SessionChat(
    hub: Hub, session: Session, sessionId: String, onBack: () -> Unit, opening: Int,
    usageOf: @Composable (String, String) -> SessionUsage?,
    todosOf: suspend (String) -> Result<List<Todo>>,
    gitOf: suspend (String) -> Result<ChangeList>,
    attach: AttachState, pickers: AttachPickers,
) {
    val opener = LocalOpener.current
    val toast = LocalToast.current
    val appScope = LocalAppScope.current
    val screenScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val motion = LocalMotion.current

    LaunchedEffect(sessionId) { hub.opened(sessionId) }

    // ── The state ──
    var tray by rememberSaveable { mutableStateOf(false) }
    var sheetOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var sheetAtBlocked by rememberSaveable(sessionId) { mutableStateOf(false) }
    var sheetAtAgents by rememberSaveable(sessionId) { mutableStateOf(false) }
    var modelPicker by rememberSaveable { mutableStateOf(false) }
    var switchingTo by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    var draft by rememberSaveable(sessionId) { mutableStateOf("") }
    var busy by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    var logoutWait by remember(sessionId) { mutableStateOf<Boolean?>(null) }
    var letGo by remember(sessionId) { mutableStateOf(false) }
    var follow by rememberSaveable { mutableStateOf(true) }
    var laterOpen by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    var scheduling by remember(sessionId) { mutableStateOf<String?>(null) }
    var menuKey by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    var continuing by remember(sessionId) { mutableStateOf(false) }
    val shownAsk: MutableState<String?> = rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    var followedOpening by rememberSaveable { mutableIntStateOf(opening) }
    val runOpen = remember(sessionId) { mutableStateMapOf<String, Boolean>() }
    val anchor: MutableState<String?> = remember(sessionId) { mutableStateOf<String?>(null) }
    var headerPx by remember { mutableIntStateOf(0) }
    var bottomPx by remember { mutableIntStateOf(0) }

    // Every composition, once applied: the words go on with the session if a rewind replaces it.
    // Read here, so this scope recomposes (and tells the carry) whenever the words change.
    val typed = draft
    SideEffect { SessionCarry.typing(sessionId, typed) }

    // A send that failed puts its words back, ahead of anything typed since.
    val givenBack = AttachDrafts.givenBack(sessionId)
    LaunchedEffect(sessionId, givenBack) {
        AttachDrafts.takeBack(sessionId)?.let { draft = AttachDrafts.joined(it, draft) }
    }

    val filesFirst = rememberFilesFirst(sessionId, attach)
    val asideNoFiles = stringResource(R.string.aside_no_files)
    // Files waiting in the box (never `canWait`: that is only whether the box's words or files may be sent later).
    val hasFiles = { attach.files.isNotEmpty() }

    fun askAside(words: String, question: String) {
        draft = ""
        busy = null
        tray = false
        if (hasFiles()) toast(asideNoFiles)
        val local = Aside(
            id = "local:" + System.nanoTime(), question = question, state = Aside.ASKING,
            answer = null, error = null, clipped = false, askedAt = System.currentTimeMillis(),
        )
        Asides.note(sessionId, local, chat = true)
        appScope.launch {
            var asked = false
            try {
                hub.askAside(sessionId, question)
                    .onSuccess {
                        Asides.remove(sessionId, local.id)
                        Asides.note(sessionId, it, chat = true)
                        asked = true
                    }
                    .onFailure { toast(it.message ?: "") }
            } finally {
                if (!asked) {
                    Asides.remove(sessionId, local.id)
                    AttachDrafts.giveBack(sessionId, words)
                }
            }
        }
    }

    fun send(replace: Boolean) {
        val words = draft
        if (!session.codex && !hasFiles() && isSignInCommand(words)) {
            draft = ""
            busy = null
            opener.signIn()
            return
        }
        if (!session.codex && isSignOutCommand(words) && !letGo) {
            logoutWait = replace
            return
        }
        letGo = false
        val question = Asides.sideQuestion(words)
        if (question != null && asideReach(session)) {
            askAside(words, question)
            return
        }
        if (!filesFirst.mayGo(replace)) return
        val files = AttachDrafts.take(sessionId)
        if (words.isNotBlank() || files.isNotEmpty()) {
            draft = ""
            busy = null
            tray = false
            appScope.launch {
                sendPrompt(
                    hub, sessionId, words, files, replace,
                    onSwitch = opener.switchSession, onBusy = { busy = it }, onFail = toast,
                )
            }
        }
    }
    FilesFirstEffect(filesFirst, attach) { send(it) }

    // Following an answer being read off the terminal.
    val lastAside = Asides.last(sessionId)
    LaunchedEffect(sessionId, lastAside?.id, lastAside?.asking == true) {
        while (true) {
            val a = Asides.last(sessionId) ?: break
            if (!a.asking || a.id.startsWith("local:")) break
            delay(ASIDE_POLL_MS)
            hub.aside(sessionId).getOrNull()?.let { Asides.note(sessionId, it) }
        }
    }

    // ── The facts ──
    val items = hub.transcript(sessionId)
    val model = chatListRows(items, TerminalAsk.of(session))
    val sending = hub.sending(sessionId)
    val linked = hub.link.state == LinkState.Connected
    val working = chatWorking(hub, session, items)
    val away = if (linked) null else linkWord(hub.link.state)
    val panel = rememberStatusBar(hub, session, items, sending, away = away, todosOf = todosOf)
    val workingSince = remember(sessionId, working) { System.currentTimeMillis() }
    val usage = usageOf(sessionId, "${model.tailKey}|$working|${session.model}")
    val edits = remember(items) { fileEdits(items) }
    val git = rememberTopBarGit(session, edits, linked, gitOf)
    val block = activeBlock(hub, session)
    val quickSend = rememberQuickSend(hub, sessionId, onBusy = { busy = it })
    val later = rememberWaitingLater(hub, sessionId)
    val voice = rememberVoiceBox(hub, text = { draft }, setText = { draft = it }, onSend = { send(false) })
    val speech = voice.voice.speechAvailable
    LaunchedEffect(voice, speech) { if (speech) voice.voice.firstAppearance() }
    val glideFps = rememberGlideFps()

    // ── The list ──
    val list = rememberSaveable(sessionId, saver = LazyListState.Saver) {
        LazyListState(firstVisibleItemIndex = (items.size - 1).coerceAtLeast(0))
    }
    FollowWithTheList(list) { follow = it }

    val hasEarlier = hub.hasEarlier(sessionId)
    val above = if (hasEarlier) 1 else 0
    val laterRows = if (later.isNotEmpty()) 1 else 0

    // Each opening lands at the latest.
    SideEffect {
        if (opening != followedOpening) {
            followedOpening = opening
            follow = true
            shownAsk.value = null
            val end = openingEnd(items.isEmpty(), model.rows.size, above, laterRows)
            list.requestScrollToItem(end, Int.MAX_VALUE)
        }
    }

    // The keyboard sliding in keeps the tail pinned.
    val imeInsets = WindowInsets.ime
    val navInsets = WindowInsets.navigationBars
    LaunchedEffect(list, density) {
        var before = keyboardLift(imeInsets, navInsets, density)
        snapshotFlow { keyboardLift(imeInsets, navInsets, density) }.collect { now ->
            val grew = now - before
            before = now
            if (grew > 0 && follow) list.scrollBy(grew.toFloat())
        }
    }

    KeepPlaceOverEarlier(list, items, model.rows, anchor, { above })
    FollowChatTail(
        list, items, model, working, following = { follow }, shownAsk = shownAsk,
        above = { above + laterRows }, also = bottomPx to later.size,
    )

    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val padding = remember(density, statusTop) {
        LivePadding(
            top = { if (headerPx == 0) statusTop + 132.dp else with(density) { headerPx.toDp() } + 8.dp },
            bottom = { with(density) { (bottomPx + keyboardLift(imeInsets, navInsets, density)).toDp() } + 8.dp },
        )
    }
    val L: ConsoleLook = atlasConsoleLook()
    val haze = LocalHaze.current
    val sourceKey = "session:$sessionId"

    // ── The band ──
    val band = bandState(hub, session, linked, working, sending, block, panel.visible, workingSince, L)
    val openSheet = { sheetOpen = true; sheetAtBlocked = false; sheetAtAgents = false }
    val openAgents = { sheetOpen = true; sheetAtBlocked = false; sheetAtAgents = true }
    val openBlocked = { sheetOpen = true; sheetAtBlocked = true; sheetAtAgents = false }
    val compact = { quickSend("/compact") }

    Box(Modifier.fillMaxSize()) {
        // The list.
        LazyColumn(
            Modifier.fillMaxSize().hazeSource(haze, zIndex = Z.CONTENT, key = sourceKey),
            state = list,
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            chatRows(
                hub, sessionId, items, model, working, runOpen, anchor,
                known = knownCommands(session.cwd),
                onMenu = { it: Item -> menuKey = it.key },
                termAsk = { row, rowModifier ->
                    TerminalAskCard(
                        row.ask,
                        onPick = { choice ->
                            appScope.launch {
                                hub.answerMenu(sessionId, row.ask.menuId, choice).onFailure { toast(it.message ?: "") }
                            }
                        },
                        onOpen = { opener.terminal(sessionId) },
                        modifier = rowModifier,
                    )
                },
                later = later,
                onOpenLater = { id: String -> laterOpen = id },
            )
        }

        // The time label.
        ChatTimeLabel(
            hub, sessionId, opening, list, following = { follow },
            top = { headerPx + with(density) { TIME_LABEL_GAP.roundToPx() } },
            modifier = Modifier.align(Alignment.TopCenter),
        )

        // The header.
        BlurredTop(haze, sourceKey, Modifier.fillMaxWidth().onSizeChanged { headerPx = it.height }, fade = 16.dp) {
            Column(Modifier.fillMaxWidth().padding(top = statusTop + 4.dp, bottom = 8.dp)) {
                val keys = buildList<@Composable () -> Unit> {
                    if (session.term != null || session.codex) add {
                        ConsoleKey(stringResource(R.string.open_terminal), { opener.terminal(sessionId) }, L) { tint ->
                            Icon(Glyph.Terminal, size = 15.dp, color = if ((session.term?.mac ?: 0) > 0) L.live else tint, stroke = 1.4.dp)
                        }
                    }
                }
                ConsoleBar(
                    L,
                    lead = {
                        ConsoleKey(stringResource(R.string.back), onBack, L) { tint ->
                            Icon(Glyph.Back, size = 15.dp, color = tint, stroke = 1.4.dp)
                        }
                    },
                    keys = keys,
                    leadIsKey = true,
                    middle = {
                        Column {
                            ConsoleTitle(session.name, L)
                            ConsoleWhere(session.project, L, place = hub.mac.name.takeIf { it.isNotBlank() }, after = session.hex)
                        }
                    },
                )
                SwitchLine(hub, session, Modifier.screenSides())
                Spacer(Modifier.height(6.dp))
                ChatStatusBand(
                    hub, session, usage, agentsAtWork(session, sheetAgents(hub.agents(sessionId))), git, band,
                    onCompact = compact, onOpen = openSheet, onAgents = openAgents, onBlocked = openBlocked,
                    more = stripMore(session), look = L,
                )
            }
        }

        // The bottom bar.
        BlurredBottom(
            haze, sourceKey,
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .windowInsetsPadding(WindowInsets.ime.exclude(WindowInsets.navigationBars))
                .onSizeChanged { bottomPx = it.height },
        ) {
            Column(Modifier.fillMaxWidth().padding(top = BAR_TOP, bottom = navBottom + 12.dp).screenSides()) {
                val noCard = items.none { it is Item.Approval && it.resolved == null }
                val hasTerm = session.term != null
                val signInThere = session.loginScreen && hasTerm && !session.codex
                // 1. Claude Code's own sign-in.
                if (signInThere) {
                    TerminalLoginCard(
                        onSignIn = { hub.interrupt(sessionId); opener.signIn() },
                        onOpen = { opener.terminal(sessionId) },
                    )
                    Spacer(Modifier.height(12.dp))
                }
                // 2. The terminal's menu.
                val menuNow: TermMenu? = session.menu?.takeIf {
                    noCard && !signInThere && hasTerm && !session.codex && TerminalAsk.of(it) == null
                }
                val menuDrawn = rememberLast(menuNow)
                AnimatedVisibility(visible = menuNow != null, enter = menuIn, exit = menuOut) {
                    val m = menuDrawn
                    if (m != null) Column {
                        MenuCard(
                            m,
                            onPick = { choice, alt ->
                                appScope.launch { hub.answerMenu(sessionId, m.id, choice, alt).onFailure { toast(it.message ?: "") } }
                            },
                            onOpen = { opener.terminal(sessionId) },
                            onStep = { move, step ->
                                appScope.launch { hub.menuStep(sessionId, m.id, move, step).onFailure { toast(it.message ?: "") } }
                            },
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                }
                // 3. Waiting in the terminal.
                if (hasTerm && session.state == SessionState.NeedsYou && noCard && !signInThere && menuNow == null &&
                    model.termAsk == null && session.question == null
                ) {
                    WaitingCard(codex = session.codex, onOpen = { opener.terminal(sessionId) })
                    Spacer(Modifier.height(12.dp))
                }
                // 4. Words left in the terminal.
                busy?.let { left ->
                    TerminalTextCard(
                        left,
                        onReplace = { send(true) },
                        onOpen = { busy = null; opener.terminal(sessionId) },
                        onDismiss = { busy = null },
                    )
                    Spacer(Modifier.height(12.dp))
                }
                // 5. A block.
                val blockDrawn = rememberLast(block)
                AnimatedVisibility(visible = block != null, enter = menuIn, exit = menuOut) {
                    val b = blockDrawn
                    if (b != null) Column {
                        BlockedCard(hub, session, b, onMoved = { id: String ->
                            follow = true
                            if (id != sessionId) opener.switchSession(id)
                        })
                        Spacer(Modifier.height(12.dp))
                    }
                }
                // 6. Stopped while away.
                if (session.stoppedForAway) {
                    PausedCard(busy = continuing, codex = session.codex, onContinue = {
                        if (!continuing) {
                            continuing = true
                            follow = true
                            appScope.launch {
                                try {
                                    hub.resume(sessionId)
                                        .onSuccess { if (it != sessionId) opener.switchSession(it) }
                                        .onFailure { toast(it.message ?: "") }
                                } finally {
                                    continuing = false
                                }
                            }
                        }
                    })
                    Spacer(Modifier.height(12.dp))
                }
                // 7. A side question's answer.
                AsideCardHost(
                    Asides.card(sessionId), terminal = terminalReach(session),
                    onTerminal = { opener.terminal(sessionId) },
                    onDismiss = { Asides.dismiss(sessionId, it.id) },
                )
                // 8. Jump to latest, above the working panel.
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    AnimatedVisibility(visible = !follow && list.canScrollForward, enter = pillIn, exit = pillOut) {
                        Button(
                            stringResource(R.string.jump_latest),
                            {
                                follow = true
                                screenScope.launch { followTail(list, glideFps.value, motion.reduced) }
                            },
                            Modifier.height(40.dp),
                        )
                    }
                }
                // 9. The working panel.
                ChatStatusBar(hub, session, panel, Modifier.weight(1f, fill = false).statusPanelRoom(BAR_TOP) { headerPx })
                // 10. The terminal-session note.
                if (session.term == null && draft.isNotBlank() && session.origin == "terminal" && session.phase != Phase.Ended) {
                    Spacer(Modifier.height(8.dp))
                    HText(
                        stringResource(R.string.terminal_session_note), Modifier.padding(horizontal = 6.dp),
                        style = Type.small, color = HN.inkDim,
                    )
                }
                // 11. 2 dp (CHANGE-5; it was 10).
                Spacer(Modifier.height(2.dp))
                // 11a. Resume an ended session with nothing sent (Change 3), just above the box.
                if (reopenOffered(session)) {
                    ResumeKey(hub, session, onResumed = { id: String ->
                        follow = true
                        if (id != sessionId) opener.switchSession(id)
                    })
                    Spacer(Modifier.height(10.dp))
                }
                // 12. The `/` commands (Claude Code's only).
                val query = if (session.codex) null else commandQuery(draft)
                val commands = rememberCommands(hub, session.cwd, wanted = query != null)
                val pick = { c: SlashCommand ->
                    if (sendsAtOnce(c)) {
                        draft = ""
                        quickSend("/${c.name}")
                    } else {
                        draft = "/${c.name} "
                    }
                }
                AnimatedVisibility(visible = query != null, enter = pillIn, exit = pillOut) {
                    CommandSuggestions(commands, query ?: "", onPick = pick, Modifier.padding(bottom = 10.dp))
                }
                if (!session.codex) {
                    commands.picked(draft)?.takeIf { it.argumentHint.isNotBlank() }?.let {
                        CommandHint(it, Modifier.padding(start = 18.dp, end = 18.dp, bottom = 8.dp))
                    }
                }
                // 13. The tray.
                val picked = { tray = false }
                AnimatedVisibility(visible = tray, enter = pillIn, exit = pillOut) {
                    AttachTray(pickers, Modifier.padding(bottom = 10.dp), onPicked = picked)
                }
                // 14. Voice, above the box.
                VoiceNote(voice)
                VoicePanelAbove(voice)
                // 15. The box.
                Composer(
                    text = draft,
                    hint = chatBoxHint(hub, session, block),
                    onText = { it: String -> draft = it },
                    attach = attach,
                    trayOpen = tray,
                    onTray = { tray = !tray },
                    voiceBox = voice,
                    onSendLater = if (attach.canWait(draft)) ({ scheduling = draft }) else null,
                )
            }
        }

        // ── The sheets ──
        scheduling?.let { words ->
            SendLaterSheet(
                hub, session, words, attach,
                onSent = { draft = ""; scheduling = null },
                onDismiss = { scheduling = null },
            )
        }
        laterOpen?.let { id ->
            WaitingLaterSheet(hub, session, later, id, onClose = { laterOpen = null })
        }
        ChatMenuHost(
            hub, session, items, menuKey,
            onQuote = { q: String -> draft = q + draft },
            onDismiss = { menuKey = null },
        )
        if (sheetOpen) {
            val close = { sheetOpen = false }
            SessionSheet(
                hub, session, usage,
                onModel = { modelPicker = true },
                onSwitchAgent = { to: String -> sheetOpen = false; switchingTo = to },
                onRetried = { },
                onEmptied = close,
                onDismiss = close,
                atBlocked = sheetAtBlocked,
                atAgents = sheetAtAgents,
                onCompact = compact,
            )
        }
        ModelPickerHost(hub, session, modelPicker, onDismiss = { modelPicker = false })
        switchingTo?.let { to ->
            AgentSwitchSheet(
                hub, session, to,
                onSwitched = { id: String -> switchingTo = null; opener.switchSession(id) },
                onDismiss = { switchingTo = null },
            )
        }
        logoutWait?.let { replace ->
            LogoutConfirm(
                hub.mac.name,
                onSignOut = {
                    logoutWait = null
                    letGo = true
                    send(replace)
                },
                onCancel = { logoutWait = null },
            )
        }
    }
}

/** The status band's state: its tag, tone, words, elapsed time and what a screen reader hears. */
@Composable
private fun bandState(
    hub: Hub, session: Session, linked: Boolean, working: Boolean, sending: Boolean, block: Blocked?,
    panelVisible: Boolean, workingSince: Long, L: ConsoleLook,
): BandState {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(working) {
        while (working) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val phase = session.phase
    val activityHead = session.activity.substringBefore(':').trim()
    val doing = when {
        sending && phase != Phase.Working -> stringResource(R.string.state_sending)
        phase == Phase.Starting -> stringResource(R.string.state_starting)
        activityHead.isNotBlank() && activityHead.length <= 18 -> activityHead
        else -> stringResource(R.string.state_working)
    }
    val agentsOnly = linked && !working && session.agentsRunning > 0 && session.state == SessionState.Idle && phase != Phase.Ended
    val link = linkWord(hub.link.state)
    val words = when {
        panelVisible -> ""
        !linked -> link
        working -> doing
        agentsOnly -> stringResource(R.string.agents_label)
        block != null -> blockLabel(block, hub.providers.firstOrNull { it.id == session.providerId }?.status)
        phase == Phase.Idle -> ""
        session.state == SessionState.Idle && phase != Phase.Ended && phase != Phase.Error && phase != Phase.Starting -> ""
        else -> phaseLabel(session)
    }
    val tone = when {
        !linked -> L.dim
        block != null && block.needsYou -> L.ask
        phase == Phase.Error -> L.stop
        session.state == SessionState.NeedsYou -> L.ask
        working || agentsOnly -> L.live
        block != null -> L.dim
        else -> L.idle
    }
    val tag = stringResource(
        when {
            !linked -> R.string.console_tag_off
            phase == Phase.Error -> R.string.console_tag_err
            block != null -> R.string.console_tag_wait
            session.state == SessionState.NeedsYou -> R.string.console_tag_ask
            working || agentsOnly -> R.string.console_tag_run
            phase == Phase.Ended -> R.string.console_tag_end
            else -> R.string.console_tag_idle
        },
    )
    val after = if (working && !panelVisible) elapsed(now - workingSince) else null
    val said = words.ifEmpty {
        when {
            !linked -> link
            working -> doing
            else -> phaseLabel(session)
        }
    }
    return BandState(tag, tone, filled = linked && phase != Phase.Ended, words = words, after = after, said = said)
}
