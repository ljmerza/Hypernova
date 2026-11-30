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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.Aside
import com.prudnikweb.hypernova.data.Asides
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.data.HoldUp
import com.prudnikweb.hypernova.ui.components.BlurredBottom
import com.prudnikweb.hypernova.ui.components.BlurredTop
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.data.changes.ChangeList
import com.prudnikweb.hypernova.data.EditsRepo
import com.prudnikweb.hypernova.data.ChatCalls
import com.prudnikweb.hypernova.ui.chat.ChatTimeLabel
import com.prudnikweb.hypernova.ui.console.ConsoleBar
import com.prudnikweb.hypernova.ui.console.ConsoleKey
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.console.ConsoleTitle
import com.prudnikweb.hypernova.ui.console.ConsoleWhere
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.ui.components.LoadingLine
import com.prudnikweb.hypernova.ui.LocalAppScope
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.components.LocalHaze
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.ScreenScaffold
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.SessionCarry
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.ChatSpend
import com.prudnikweb.hypernova.ui.later.SendLaterSheet
import com.prudnikweb.hypernova.ui.theme.Spacing
import com.prudnikweb.hypernova.ui.chat.TIME_LABEL_GAP
import com.prudnikweb.hypernova.data.TerminalAsk
import com.prudnikweb.hypernova.data.Task
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.later.WaitingLaterSheet
import com.prudnikweb.hypernova.ui.theme.atlasConsoleLook
import com.prudnikweb.hypernova.ui.chat.followTail
import dev.chrisbanes.haze.hazeSource
import com.prudnikweb.hypernova.data.knownShortcuts
import com.prudnikweb.hypernova.data.reachIssueText
import com.prudnikweb.hypernova.ui.voice.rememberVoiceBox
import com.prudnikweb.hypernova.ui.later.rememberWaitingLater
import com.prudnikweb.hypernova.ui.components.screenSides
import com.prudnikweb.hypernova.data.sendPrompt
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.data.strings
import com.prudnikweb.hypernova.ui.voice.VoiceNote
import com.prudnikweb.hypernova.ui.voice.VoicePanelAbove
import com.prudnikweb.hypernova.ui.components.Z
import kotlin.math.max

// ─── Sizes (the owner's two, then the screen's own) ─────────────────────────

/** Room above the bottom bar's first part, where the chat fades under the blur (the owner's 16dp). */
private val BAR_TOP: Dp = 16.dp
/** Between the working panel (and the note) and what follows (the owner's 2dp). */
private val BOX_GAP: Dp = 2.dp
/** The little room after each card in the bottom bar. */
private val CARD_ROOM: Dp = 8.dp
/** The list's room under the header and over the bottom bar. */
private val LIST_ROOM: Dp = 8.dp
/** The longest activity word the band shows before it says Working. */
private const val DOING_MAX = 18
/** The words that end an activity's tool name ("Bash: npm run build"). */
private const val DOING_END = ':'
/** Ids of side questions noted here before the server answers. */
private const val LOCAL_ASIDE = "local:"
/** The quick send the band and the sheet hand Compact to. */
private const val COMPACT = "/compact"

private val CARD_IN: EnterTransition = fadeIn(tween(Motion.DIALOG)) + expandVertically(tween(Motion.REVEAL, easing = Motion.Expo))
private val CARD_OUT: ExitTransition = fadeOut(tween(Motion.DIALOG)) + shrinkVertically(tween(Motion.DIALOG))
private val PILL_IN: EnterTransition = fadeIn(tween(Motion.FAST)) + expandVertically(tween(Motion.DIALOG, easing = Motion.Expo))
private val PILL_OUT: ExitTransition = fadeOut(tween(Motion.FAST)) + shrinkVertically(tween(Motion.DIALOG, easing = Motion.Expo))

// ─── The contract ───────────────────────────────────────────────────────────

@Composable internal fun WaitingForMac(hub: Station, onBack: () -> Unit) {
    ScreenScaffold(sourceKey = "waiting", title = stringResource(R.string.waiting_mac_title), onBack = onBack) { top, source ->
        Column(Modifier.fillMaxSize().then(source).padding(top = top + CARD_ROOM).screenSides()) {
            val link = hub.reach
            val trying = link.condition == ReachState.Opening ||
                (link.condition == ReachState.Reopening && link.issue == null) ||
                link.tryingAgain
            if (trying) {
                LoadingLine(stringResource(R.string.waiting_mac_body))
            } else {
                HText(reachIssueText(LocalContext.current.resources.strings, link), style = Type.body, color = HN.inkMuted)
                Spacer(Modifier.height(CARD_ROOM))
                Button(stringResource(R.string.waiting_mac_retry), { hub.tryAgain() }, glyph = Glyph.Reload)
            }
        }
    }
}

@Composable fun SessionScreen(
    hub: Station, sessionId: String, onBack: () -> Unit, opening: Int = 0,
    usageOf: @Composable (sessionId: String, key: String) -> ChatSpend? = { id, key -> rememberSessionUsage(id, key) },
    todosOf: suspend (String) -> Result<List<Task>> = ChatCalls::tasks,
    gitOf: suspend (String) -> Result<ChangeList> = { EditsRepo.fetch(it) },
) {
    // First, always: a photo the camera hands back after a restart arrives here before the sessions do.
    val (attach, pickers) = rememberAttach(sessionId, hub)
    val told = remember { SsnTold() }
    val session = hub.chat(sessionId)
    if (session == null) {
        val opener = LocalOpener.current
        val next = hub.replacedBy(sessionId)?.takeIf { hub.chat(it) != null }
        when {
            next != null -> LaunchedEffect(sessionId, next) {
                val pair = sessionId to next
                if (told.switched != pair) { told.switched = pair; opener.switchSession(next) }
            }
            macAway(hub) -> WaitingForMac(hub, onBack)
            else -> LaunchedEffect(sessionId) {
                if (told.back != sessionId) { told.back = sessionId; onBack() }
            }
        }
        return
    }
    SsnChat(hub, sessionId, session, attach, pickers, onBack, opening, usageOf, todosOf, gitOf, told)
}

// ─── The chat ───────────────────────────────────────────────────────────────

/** What the screen has told once, per id. Plain fields: telling is not drawing. */
private class SsnTold {
    var back: String? = null
    var opened: String? = null
    var switched: Pair<String, String>? = null
}

/** A value kept across compositions without being state (the last menu or block drawn while it folds away). */
private class SsnKept<T>(var value: T)

@Composable
private fun SsnChat(
    hub: Station, sessionId: String, session: Chat, attach: EncloseState, pickers: EnclosePickers, onBack: () -> Unit, opening: Int,
    usageOf: @Composable (sessionId: String, key: String) -> ChatSpend?,
    todosOf: suspend (String) -> Result<List<Task>>,
    gitOf: suspend (String) -> Result<ChangeList>,
    told: SsnTold,
) {
    val opener = LocalOpener.current
    val appScope = LocalAppScope.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val sourceKey = "session:$sessionId"

    LaunchedEffect(sessionId) {
        if (told.opened != sessionId) { told.opened = sessionId; hub.viewed(sessionId) }
    }

    // ─── The state ──────────────────────────────────────────────────────────
    var tray by rememberSaveable { mutableStateOf(false) }
    var sheet by rememberSaveable(sessionId) { mutableStateOf(false) }
    var atBlocked by rememberSaveable(sessionId) { mutableStateOf(false) }
    var atAgents by rememberSaveable(sessionId) { mutableStateOf(false) }
    var picker by rememberSaveable { mutableStateOf(false) }
    var switchTo by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    var draft by rememberSaveable(sessionId) { mutableStateOf("") }
    var busy by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    var logoutWait by remember(sessionId) { mutableStateOf<Boolean?>(null) }
    var letGo by remember(sessionId) { mutableStateOf(false) }
    var follow by rememberSaveable { mutableStateOf(true) }
    var laterOpen by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    var scheduling by remember(sessionId) { mutableStateOf<String?>(null) }
    var menuKey by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    var continuing by remember(sessionId) { mutableStateOf(false) }
    val shownAsk = rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    var followed by rememberSaveable { mutableIntStateOf(opening) }
    val runOpen = remember(sessionId) { mutableStateMapOf<String, Boolean>() }
    val anchor = remember(sessionId) { mutableStateOf<String?>(null) }
    val headPx = remember { mutableIntStateOf(0) }
    val barPx = remember { mutableIntStateOf(0) }

    val typed = draft
    SideEffect { SessionCarry.typing(sessionId, typed) }

    // A send that failed puts its words back, ahead of anything typed since.
    val givenBack = EncloseDrafts.handedBack(sessionId)
    LaunchedEffect(sessionId, givenBack) {
        EncloseDrafts.reclaim(sessionId)?.let { draft = EncloseDrafts.joined(it, draft) }
    }

    val first = rememberFilesFirst(sessionId, attach)

    // ─── The facts ──────────────────────────────────────────────────────────
    val items = hub.posts(sessionId)
    val sending = hub.delivering(sessionId)
    val linked = hub.reach.condition == ReachState.Open
    val working = chatWorking(hub, session, items)
    val linkWords = linkWord(hub.reach.condition, hub.reach.issue)
    val panel = rememberStatusBar(hub, session, items, sending, away = if (linked) null else linkWords, todosOf = todosOf)
    val workingSince = remember(sessionId, working) { System.currentTimeMillis() }
    val termAsk = TerminalAsk.of(session)
    val model = remember(items, termAsk) { chatListRows(items, termAsk) }
    val usage = usageOf(sessionId, "${model.tailKey}|$working|${session.llm}")
    val edits = remember(items) { fileEdits(items) }
    val git = rememberTopBarGit(session, edits, linked, gitOf)
    val block = activeBlock(hub, session)
    val quick = rememberQuickSend(hub, sessionId, onBusy = { busy = it })
    val later = rememberWaitingLater(hub, sessionId)
    val fps = rememberGlideFps()
    val motion = LocalMotion.current
    val noFiles = stringResource(R.string.aside_no_files)

    // ─── What a send does ───────────────────────────────────────────────────
    fun askAside(words: String, question: String) {
        draft = ""; busy = null; tray = false
        if (attach.files.isNotEmpty()) toast(noFiles)
        val local = Aside(LOCAL_ASIDE + System.nanoTime(), question, Aside.ASKING, null, null, false, System.currentTimeMillis())
        Asides.note(sessionId, local, chat = true)
        appScope.launch {
            var asked = false
            try {
                hub.askAside(sessionId, question)
                    .onSuccess { Asides.remove(sessionId, local.id); Asides.note(sessionId, it, chat = true); asked = true }
                    .onFailure { toast(it.message ?: "") }
            } finally {
                if (!asked) { Asides.remove(sessionId, local.id); EncloseDrafts.handBack(sessionId, words) }
            }
        }
    }

    fun send(replace: Boolean) {
        val now = hub.chat(sessionId) ?: session
        val words = draft
        if (!now.codex && attach.files.isEmpty() && isSignInCommand(words)) {
            draft = ""; busy = null
            opener.signIn()
            return
        }
        if (!now.codex && isSignOutCommand(words) && !letGo) { logoutWait = replace; return }
        letGo = false
        val question = Asides.sideQuestion(words)
        if (question != null && asideReach(now)) { askAside(words, question); return }
        if (!first.mayGo(replace)) return
        val files = EncloseDrafts.claim(sessionId)
        if (words.isBlank() && files.isEmpty()) return
        draft = ""; busy = null; tray = false
        appScope.launch {
            sendPrompt(hub, sessionId, words, files, replace, onSwitch = opener.switchSession, onBusy = { busy = it }, onFail = toast)
        }
    }

    FilesFirstEffect(first, attach) { send(it) }

    val voice = rememberVoiceBox(hub, text = { draft }, setText = { draft = it }, onSend = { send(false) })
    val speech = voice.voice.speechAvailable
    LaunchedEffect(speech) { if (speech) voice.voice.firstAppearance() }

    // Following an answer being read off the terminal.
    val lastAside = Asides.last(sessionId)
    LaunchedEffect(sessionId, lastAside?.id, lastAside?.asking == true) {
        while (isActive) {
            val a = Asides.last(sessionId) ?: break
            if (!a.asking || a.id.startsWith(LOCAL_ASIDE)) break
            delay(ASIDE_POLL_MS)
            hub.aside(sessionId).getOrNull()?.let { Asides.note(sessionId, it) }
        }
    }

    // ─── The list ───────────────────────────────────────────────────────────
    val list = rememberSaveable(sessionId, saver = LazyListState.Saver) { LazyListState(max(items.size - 1, 0)) }
    FollowWithTheList(list) { follow = it }
    val above = if (hub.hasOlder(sessionId)) 1 else 0
    val laterRow = if (later.isNotEmpty()) 1 else 0

    val landing = remember { SsnKept<Int?>(null) }
    if (opening != followed) {
        followed = opening
        follow = true
        shownAsk.value = null
        landing.value = if (items.isEmpty()) 0 else max(model.rows.size - 1 + above + laterRow, 0)
    }
    SideEffect {
        landing.value?.let { landing.value = null; list.requestScrollToItem(it, Int.MAX_VALUE) }
    }

    val ime = WindowInsets.ime
    val nav = WindowInsets.navigationBars
    val status = WindowInsets.statusBars
    LaunchedEffect(list, density) {
        var was = ssnLift(density, ime, nav)
        snapshotFlow { ssnLift(density, ime, nav) }.collect { lift ->
            val grew = lift - was
            was = lift
            if (grew > 0 && follow) list.scrollBy(grew.toFloat())
        }
    }

    KeepPlaceOverEarlier(list, items, model.rows, anchor, above = { above })
    FollowChatTail(
        list, items, model, working, following = { follow }, shownAsk = shownAsk,
        above = { above + laterRow }, also = barPx.intValue to later.size,
    )
    val pad = remember(density, status, ime, nav) { SsnListPad(density, status, ime, nav, headPx, barPx) }

    val band = ssnBand(hub, session, linked, working, sending, panel.visible, block, workingSince)
    val moved: (String) -> Unit = { id -> follow = true; if (id != sessionId) opener.switchSession(id) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().hazeSource(LocalHaze.current, zIndex = Z.CONTENT, key = sourceKey),
            state = list,
            contentPadding = pad,
        ) {
            chatRows(
                hub, sessionId, items, model, working, runOpen, anchor,
                known = knownShortcuts(session.workFolder),
                onMenu = { menuKey = it.rowId },
                termAsk = { row, rowModifier ->
                    TerminalAskCard(
                        row.ask,
                        onPick = { choice ->
                            appScope.launch { hub.pickInDialog(sessionId, row.ask.menuId, choice).onFailure { toast(it.message ?: "") } }
                        },
                        onOpen = { opener.terminal(sessionId) },
                        modifier = rowModifier,
                    )
                },
                later = later,
                onOpenLater = { laterOpen = it },
            )
        }

        ChatTimeLabel(
            hub, sessionId, opening, list, following = { follow },
            top = { headPx.intValue + with(density) { TIME_LABEL_GAP.roundToPx() } },
            modifier = Modifier.align(Alignment.TopCenter),
        )

        SsnHeader(
            hub, session, sessionId, onBack, usage, git, band, headPx,
            onSheet = { blocked, agents -> sheet = true; atBlocked = blocked; atAgents = agents },
            onCompact = { quick(COMPACT) },
        )

        // ─── The bottom bar ─────────────────────────────────────────────────
        // The navigation bar's height is read as a plain value, never as an inset padding: the bar's outer
        // keyboard padding consumes insets, so an inner navigation-bar inset padding would shrink to nothing
        // with the keyboard up and drop the box under it (CHANGE-1).
        val navFoot = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
        BlurredBottom(
            LocalHaze.current, sourceKey,
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .windowInsetsPadding(WindowInsets.ime.exclude(WindowInsets.navigationBars))
                .onSizeChanged { barPx.intValue = it.height },
        ) {
            Column(
                Modifier.fillMaxWidth().screenSides().padding(top = BAR_TOP, bottom = navFoot + CARD_ROOM),
            ) {
                val hasTerm = session.tty != null
                val noCard = items.none { it is Post.Permit && it.settled == null }
                val signInThere = session.loginScreen && hasTerm && !session.codex

                // 1. Claude Code's own sign-in on its terminal.
                if (signInThere) {
                    TerminalLoginCard(onSignIn = { hub.halt(sessionId); opener.signIn() }, onOpen = { opener.terminal(sessionId) })
                    SsnRoom()
                }

                // 2. The terminal's menu (a permission dialog is an ask in the chat instead).
                val menu = session.dialog?.takeIf { noCard && !signInThere && hasTerm && !session.codex && TerminalAsk.of(it) == null }
                SsnFold(menu, CARD_IN, CARD_OUT) { m ->
                    Column(Modifier.padding(bottom = CARD_ROOM)) {
                        MenuCard(
                            m,
                            onPick = { choice, alt ->
                                appScope.launch { hub.pickInDialog(sessionId, m.ref, choice, alt).onFailure { toast(it.message ?: "") } }
                            },
                            onOpen = { opener.terminal(sessionId) },
                            onStep = { move, step ->
                                appScope.launch { hub.menuStep(sessionId, m.ref, move, step).onFailure { toast(it.message ?: "") } }
                            },
                        )
                    }
                }

                // 3. Waiting in the terminal.
                if (hasTerm && session.condition == ChatState.YourTurn && noCard && !signInThere && menu == null &&
                    model.termAsk == null && session.question == null
                ) {
                    WaitingCard(codex = session.codex, onOpen = { opener.terminal(sessionId) })
                    SsnRoom()
                }

                // 4. Words left in the terminal.
                busy?.let { words ->
                    TerminalTextCard(
                        words,
                        onReplace = { send(true) },
                        onOpen = { busy = null; opener.terminal(sessionId) },
                        onDismiss = { busy = null },
                    )
                    SsnRoom()
                }

                // 5. A block.
                SsnFold(block, CARD_IN, CARD_OUT) { b ->
                    Column(Modifier.padding(bottom = CARD_ROOM)) { BlockedCard(hub, session, b, onMoved = moved) }
                }

                // 6. Stopped while away.
                if (session.pausedAway) {
                    PausedCard(busy = continuing, codex = session.codex, onContinue = {
                        if (!continuing) {
                            continuing = true
                            follow = true
                            appScope.launch {
                                try {
                                    hub.carryOn(sessionId)
                                        .onSuccess { id -> if (id != sessionId) opener.switchSession(id) }
                                        .onFailure { toast(it.message ?: "") }
                                } finally {
                                    continuing = false
                                }
                            }
                        }
                    })
                    SsnRoom()
                }

                // 7. A side question's answer.
                val aside = Asides.card(sessionId)
                AsideCardHost(aside, terminal = terminalReach(session), onTerminal = { opener.terminal(sessionId) }, onDismiss = { Asides.dismiss(sessionId, it.id) })
                if (aside != null) SsnRoom()

                // 8. Jump to latest, above the working panel.
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    AnimatedVisibility(!follow && list.canScrollForward, enter = PILL_IN, exit = PILL_OUT) {
                        Button(
                            stringResource(R.string.jump_latest),
                            { follow = true; scope.launch { followTail(list, fps.value, motion.reduced) } },
                            Modifier.padding(bottom = CARD_ROOM),
                        )
                    }
                }

                // 9. The working panel: measured last, the box wins.
                ChatStatusBar(hub, session, panel, Modifier.weight(1f, fill = false).statusPanelRoom(BAR_TOP) { headPx.intValue })

                // 10. The terminal-session note.
                val noteShows = !hasTerm && draft.isNotBlank() && session.startedIn == "tty" && session.stage != ChatStage.Over
                if (noteShows) {
                    HText(stringResource(R.string.terminal_session_note), Modifier.padding(top = CARD_ROOM / 2), style = Type.small, color = HN.inkDim)
                }

                // 11. The owner's 2dp, under the panel (and the note) when they show.
                if (panel.visible || noteShows) Spacer(Modifier.height(BOX_GAP))

                // 11a. Resume an ended session with nothing sent.
                if (reopenOffered(session)) {
                    ResumeKey(hub, session, onResumed = moved)
                    SsnRoom()
                }

                // 12. The `/` commands (Claude Code's only).
                val query = if (session.codex) null else commandQuery(draft)
                val commands = rememberCommands(hub, session.workFolder, wanted = query != null)
                SsnFold(query, PILL_IN, PILL_OUT) { q ->
                    CommandSuggestions(
                        commands, q,
                        onPick = { c ->
                            if (sendsAtOnce(c)) { draft = ""; quick("/${c.name}") } else draft = "/${c.name} "
                        },
                        modifier = Modifier.padding(bottom = CARD_ROOM),
                    )
                }
                if (!session.codex) {
                    commands.picked(draft)?.takeIf { it.argsHint.isNotBlank() }?.let {
                        CommandHint(it, Modifier.padding(vertical = CARD_ROOM / 2))
                    }
                }

                // 13. The tray.
                AnimatedVisibility(tray, enter = PILL_IN, exit = PILL_OUT) {
                    AttachTray(pickers, Modifier.padding(bottom = CARD_ROOM), onPicked = { tray = false })
                }

                // 14. Voice, above the box so it never moves under the finger.
                VoiceNote(voice)
                VoicePanelAbove(voice)

                // 15. The box.
                Composer(
                    text = draft,
                    hint = chatBoxHint(hub, session, block),
                    onText = { draft = it },
                    attach = attach,
                    trayOpen = tray,
                    onTray = { tray = !tray },
                    voiceBox = voice,
                    onSendLater = if (attach.canWait(draft)) ({ scheduling = draft }) else null,
                )
            }
        }

        // ─── The sheets ─────────────────────────────────────────────────────
        scheduling?.let { words ->
            SendLaterSheet(hub, session, words, attach, onSent = { draft = ""; scheduling = null }, onDismiss = { scheduling = null })
        }
        laterOpen?.let { id -> WaitingLaterSheet(hub, session, later, id, onClose = { laterOpen = null }) }
        ChatMenuHost(hub, session, items, menuKey, onQuote = { q -> draft = q + draft }, onDismiss = { menuKey = null })
        if (sheet) {
            SessionSheet(
                hub, session, usage,
                onModel = { picker = true },
                onSwitchAgent = { to -> sheet = false; switchTo = to },
                onRetried = { },
                onEmptied = { sheet = false },
                onDismiss = { sheet = false },
                atBlocked = atBlocked,
                atAgents = atAgents,
                onCompact = { quick(COMPACT) },
            )
        }
        ModelPickerHost(hub, session, picker, onDismiss = { picker = false })
        switchTo?.let { to ->
            AgentSwitchSheet(hub, session, to, onSwitched = { id -> switchTo = null; opener.switchSession(id) }, onDismiss = { switchTo = null })
        }
        logoutWait?.let { replace ->
            LogoutConfirm(
                hub.computer.name,
                onSignOut = { logoutWait = null; letGo = true; send(replace) },
                onCancel = { logoutWait = null },
            )
        }
    }
}

// ─── The header ─────────────────────────────────────────────────────────────

@Composable
private fun SsnHeader(
    hub: Station, session: Chat, sessionId: String, onBack: () -> Unit, usage: ChatSpend?, git: SheetGit?, band: BandState,
    headPx: MutableIntState, onSheet: (atBlocked: Boolean, atAgents: Boolean) -> Unit, onCompact: () -> Unit,
) {
    val look = atlasConsoleLook()
    val opener = LocalOpener.current
    val backWord = stringResource(R.string.back)
    val terminalWord = stringResource(R.string.open_terminal)
    BlurredTop(
        LocalHaze.current, "session:$sessionId",
        Modifier.fillMaxWidth().onSizeChanged { headPx.intValue = it.height },
        fade = 24.dp,
    ) {
        Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))) {
            val keys = buildList<@Composable () -> Unit> {
                if (session.tty != null || session.codex) add {
                    ConsoleKey(terminalWord, { opener.terminal(sessionId) }, look) { tint ->
                        Icon(Glyph.Terminal, color = if ((session.tty?.computerCols ?: 0) > 0) look.live else tint)
                    }
                }
            }
            ConsoleBar(
                look,
                lead = { ConsoleKey(backWord, onBack, look) { tint -> Icon(Glyph.Back, color = tint) } },
                keys = keys,
                leadIsKey = true,
                middle = {
                    Column {
                        ConsoleTitle(session.name, look)
                        ConsoleWhere(session.workspace, look, place = hub.computer.name.takeIf { it.isNotBlank() }, after = session.tag)
                    }
                },
            )
            SwitchLine(hub, session, Modifier.screenSides())
            ChatStatusBand(
                hub, session, usage, agentsAtWork(session, sheetAgents(hub.workers(sessionId))), git, band,
                onCompact = onCompact,
                onOpen = { onSheet(false, false) },
                onAgents = { onSheet(false, true) },
                onBlocked = { onSheet(true, false) },
                more = stripMore(session),
                look = look,
            )
        }
    }
}

/** The status band's facts, as the tables say. */
@Composable
private fun ssnBand(
    hub: Station, session: Chat, linked: Boolean, working: Boolean, sending: Boolean, panelVisible: Boolean,
    block: HoldUp?, workingSince: Long,
): BandState {
    val look: ConsoleLook = atlasConsoleLook()
    val phase = session.stage
    val sendingWord = stringResource(R.string.state_sending)
    val startingWord = stringResource(R.string.state_starting)
    val workingWord = stringResource(R.string.state_working)
    val agentsWord = stringResource(R.string.agents_label)
    val linkWords = linkWord(hub.reach.condition, hub.reach.issue)
    val phaseWords = phaseLabel(session)
    val provider = hub.backends.firstOrNull { it.ref == session.backendRef }?.standing
    val blockWords = block?.let { blockLabel(it, provider) }

    val doing = when {
        sending && phase != ChatStage.Busy -> sendingWord
        phase == ChatStage.Launching -> startingWord
        else -> session.busyWith.substringBefore(DOING_END).trim().takeIf { it.isNotBlank() && it.length <= DOING_MAX } ?: workingWord
    }
    val agentsOnly = linked && !working && session.busyWorkerCount > 0 && session.condition == ChatState.Resting && phase != ChatStage.Over
    val restful = phase == ChatStage.Resting ||
        (session.condition == ChatState.Resting && phase != ChatStage.Over && phase != ChatStage.Broke && phase != ChatStage.Launching)
    val words = when {
        panelVisible -> ""
        !linked -> linkWords
        working -> doing
        agentsOnly -> agentsWord
        blockWords != null -> blockWords
        restful -> ""
        else -> phaseWords
    }
    val tone = when {
        !linked -> look.dim
        block?.yourMove == true -> look.ask
        phase == ChatStage.Broke -> look.stop
        session.condition == ChatState.YourTurn -> look.ask
        working || agentsOnly -> look.live
        block != null -> look.dim
        else -> look.idle
    }
    val tag = stringResource(
        when {
            !linked -> R.string.console_tag_off
            phase == ChatStage.Broke -> R.string.console_tag_err
            block != null -> R.string.console_tag_wait
            session.condition == ChatState.YourTurn -> R.string.console_tag_ask
            working || agentsOnly -> R.string.console_tag_run
            phase == ChatStage.Over -> R.string.console_tag_end
            else -> R.string.console_tag_idle
        },
    )
    val now = ssnClock(working)
    val after = if (working && !panelVisible) ssnElapsed(now - workingSince) else null
    val said = words.ifEmpty {
        when {
            !linked -> linkWords
            working -> doing
            else -> phaseWords
        }
    }
    return BandState(tag, tone, filled = linked && phase != ChatStage.Over, words = words, after = after, said = said)
}

/** "Now", moving once a second while [running]. */
@Composable
private fun ssnClock(running: Boolean): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(running) {
        now = System.currentTimeMillis()
        while (running) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }
    return now
}

/** Whole seconds, never negative: `42s` under a minute, else `3m 7s`. */
private fun ssnElapsed(ms: Long): String {
    val s = max(ms, 0L) / 1_000
    return if (s < 60) "${s}s" else "${s / 60}m ${s % 60}s"
}

// ─── Pieces of the bottom bar ───────────────────────────────────────────────

/** The little room after a card. */
@Composable
private fun SsnRoom() = Spacer(Modifier.height(CARD_ROOM))

/** Shows [value]'s card while there is one, keeping the last one drawn while it folds away. */
@Composable
private fun <T : Any> ColumnScope.SsnFold(value: T?, enter: EnterTransition, exit: ExitTransition, content: @Composable (T) -> Unit) {
    val kept = remember { SsnKept<T?>(null) }
    if (value != null) kept.value = value
    AnimatedVisibility(visible = value != null, enter = enter, exit = exit) {
        (value ?: kept.value)?.let { content(it) }
    }
}

// ─── The list's room ────────────────────────────────────────────────────────

/** The keyboard's lift: the IME's bottom inset less the navigation bar's, at least 0. */
private fun ssnLift(density: Density, ime: WindowInsets, nav: WindowInsets): Int =
    max(ime.getBottom(density) - nav.getBottom(density), 0)

/** The list's padding, read while measuring (the keyboard's animation re-lays the list without recomposing the screen). */
private class SsnListPad(
    private val density: Density,
    private val status: WindowInsets,
    private val ime: WindowInsets,
    private val nav: WindowInsets,
    private val headPx: IntState,
    private val barPx: IntState,
) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp = Spacing.side
    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp = Spacing.side
    override fun calculateTopPadding(): Dp = with(density) {
        val head = headPx.intValue
        (if (head == 0) status.getTop(this) else head).toDp() + LIST_ROOM
    }
    override fun calculateBottomPadding(): Dp = with(density) {
        (barPx.intValue + ssnLift(this, ime, nav)).toDp() + LIST_ROOM
    }
}
