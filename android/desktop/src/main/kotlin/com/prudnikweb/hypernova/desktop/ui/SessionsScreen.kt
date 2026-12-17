package com.prudnikweb.hypernova.desktop.ui

import com.prudnikweb.hypernova.ui.components.Liveliness
import com.prudnikweb.hypernova.ui.link.VersionGap
import com.prudnikweb.hypernova.ui.link.VersionGapNote
import com.prudnikweb.hypernova.ui.components.TallyDots
import com.prudnikweb.hypernova.ui.components.FrostedCard
import com.prudnikweb.hypernova.ui.components.ComputerMoon
import com.prudnikweb.hypernova.ui.components.HomeMark
import com.prudnikweb.hypernova.ui.components.Capsule
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.ui.components.ConditionChip
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.atlasConsoleLook
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.FullText
import com.prudnikweb.hypernova.data.HoldUp
import com.prudnikweb.hypernova.data.HomeSearch
import com.prudnikweb.hypernova.data.TextHit
import com.prudnikweb.hypernova.data.DialResult
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.MarkReadOnScreen
import com.prudnikweb.hypernova.data.ReadState
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.PastSearch
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Reach
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Computer
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.LaneKind
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.onHome
import com.prudnikweb.hypernova.data.reachIssueText
import com.prudnikweb.hypernova.data.rememberFullText
import com.prudnikweb.hypernova.data.AgentFoldState
import com.prudnikweb.hypernova.data.AgentsFetched
import com.prudnikweb.hypernova.data.FamilyRow
import com.prudnikweb.hypernova.data.FoldedRow
import com.prudnikweb.hypernova.data.agentsOf
import com.prudnikweb.hypernova.data.familyRows
import com.prudnikweb.hypernova.data.foldedRows
import com.prudnikweb.hypernova.data.starterOf
import com.prudnikweb.hypernova.data.bothEngines
import com.prudnikweb.hypernova.desktop.APP_NAME
import com.prudnikweb.hypernova.desktop.DesktopStrings
import com.prudnikweb.hypernova.desktop.CardOffer
import com.prudnikweb.hypernova.desktop.Page
import com.prudnikweb.hypernova.desktop.RowLine
import com.prudnikweb.hypernova.desktop.Shell
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.desktop.cardDuration
import com.prudnikweb.hypernova.desktop.deskMenuOffer
import com.prudnikweb.hypernova.desktop.findKey
import com.prudnikweb.hypernova.desktop.findShows
import com.prudnikweb.hypernova.desktop.historyModel
import com.prudnikweb.hypernova.desktop.itemIndexOf
import com.prudnikweb.hypernova.desktop.neighbour
import com.prudnikweb.hypernova.desktop.orderOf
import com.prudnikweb.hypernova.desktop.rowHasChip
import com.prudnikweb.hypernova.desktop.rowLine
import com.prudnikweb.hypernova.desktop.shellMark
import com.prudnikweb.hypernova.desktop.reviewMark
import com.prudnikweb.hypernova.ui.home.FilterAgent
import com.prudnikweb.hypernova.ui.home.HomeFilter
import com.prudnikweb.hypernova.ui.home.HomeGroup
import com.prudnikweb.hypernova.ui.home.HomeSort
import com.prudnikweb.hypernova.ui.home.SessionMenuHost
import com.prudnikweb.hypernova.ui.home.SessionMenuState
import com.prudnikweb.hypernova.ui.home.rememberSessionMenu
import com.prudnikweb.hypernova.ui.home.StartedFrom
import com.prudnikweb.hypernova.ui.home.familyJoin
import com.prudnikweb.hypernova.ui.home.filterAgentWord
import com.prudnikweb.hypernova.ui.home.filterGroupWord
import com.prudnikweb.hypernova.ui.home.homeGroup
import com.prudnikweb.hypernova.ui.home.homeGroups
import com.prudnikweb.hypernova.ui.home.startedBySaid
import com.prudnikweb.hypernova.ui.home.AgentFoldRow
import com.prudnikweb.hypernova.ui.session.WaitingNameLine
import com.prudnikweb.hypernova.ui.session.isolatedTag
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.ZoneId

/** How wide the list gets, however wide the window: past this a line of a command is too long to read. */
private val COLUMN = 720.dp
/** Under this, in dp, one pane at a time: the list, or the chosen session with a way back. */
internal val TWO_PANES = 760.dp
/** Enough for the buttons, the logo, the usage mark and the link's longest word, and 24dp of a server's name (it gives way with an ellipsis); measured. */
internal val TOP_BAR_ONE_LINE = 1140.dp
private val LIST_MIN = 340.dp
private val LIST_MAX = 460.dp
/** Off-link cards stay, as last heard, and step back. */
internal const val STALE_ALPHA = 0.55f
/** The tag of the list, for the tests. */
const val LIST_TAG = "session-list"
/** The tags of the filter's box and the sort's, for the tests. */
const val FILTER_TAG = "filter-box"
const val SORT_TAG = "sort-box"
/** The tag of the usage box, for the tests. */
const val USAGE_TAG = "usage-box"

/**
 * The sessions on one server, with its link's state at the top. The list on the left, the chosen session on the right,
 * or in a narrow window one of them at a time.
 */
@Composable
fun SessionsScreen(hub: Station, statuses: List<ServerStatus>, shell: Shell) {
    val server = Kernel.activeId.orEmpty()
    val link = hub.reach
    val onSessions = shell.page == Page.Sessions
    val onStats = shell.page == Page.Statistics || shell.page == Page.Scheduled
    val history = shell.historyOf(server)
    val words = shell.searchOf(server)
    // The search narrows what's shown; what the server found inside conversations joins it (data/HomeSearch.kt).
    val full = rememberFullText(hub, when (shell.page) { Page.History -> history.query; Page.Sessions -> words; else -> "" })
    val typed = onSessions && words.isNotBlank()
    // As the phone's Home: what's ended is in History (Session.onHome).
    val home = hub.chats.filter { it.onHome }
    // The filter and the sort are the phone's, kept for every server; the desktop shows one at a time, so no server among them.
    val filter = shell.filter.forServers(null)
    val sort = shell.sort.forServers(false)
    val kept = filter.apply(home)
    // The search looks among what the filter shows.
    val shown = remember(hub.chats, words, typed, full.hits, filter) { if (typed) HomeSearch.find(kept, words, full.hits) else kept }
    // An isolated session sits under the one that started it (data/Family.kt); the keys walk the rows as they're drawn.
    val rows = familyRows(homeGroups(shown, sort), sort.comparator<Chat>({ it }), folded = { false }, session = { it }, starterOf = { hub.starterOf(it) })
    // Each row with a mark folds its isolated sessions and its agents (data/AgentFold.kt); what's shut hides its isolated sessions, so the keys walk what's drawn.
    val fold = remember(server) { AgentFoldState.of(Kernel.platform.storage, server) }
    val fetched = remember(hub) { AgentsFetched() }
    val folded = foldedRows(rows, key = { it.ref }, agentsOf = { agentsOf(it, hub.workers(it.ref), fetched.of(it.ref)) }, open = { it in fold.open }, searching = typed)
    // A row opened for a session this window never opened asks the server for its agents: the answer its own screen asks for, again when the count moves or the link is back.
    for (f in folded.flatMap { it.second }) if (f.open && f.agentCount > 0) key(f.row.item.ref) {
        val open = link.condition == ReachState.Open
        LaunchedEffect(f.row.item.ref, f.row.item.busyWorkerCount, open) { if (open) fetched.load(hub, f.row.item.ref) }
    }
    val boxes = remember { ListBoxes() }
    val groups = folded.map { (g, r) -> g to r.map { it.row.item } }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(30_000)
            value = System.currentTimeMillis()
        }
    }
    val zone = remember { ZoneId.systemDefault() }
    val usage = rememberUsage(hub, server, now)
    val usageBox = remember { UsageBox() }
    // The unread marks begin when this server is first on screen: what finished before is read, as on the phone (data/Unread.kt).
    remember(hub) { ReadState.server(hub)?.let { ReadState.of(Kernel.platform.storage, it).since() } }
    val past = remember(hub.chats, history.query, history.project, full.hits, PastSearch.dateOf(now, zone)) {
        historyModel(hub.chats, history.query, history.project, full.hits, now, zone)
    }
    val order = if (onSessions) orderOf(groups) else past.order
    // A rewind's copy goes on as the session it replaced.
    val chosenId = (if (onSessions) shell.chosen(server) else history.chosen)?.let { hub.replacedBy(it) ?: it }
    val chosen = chosenId?.let(hub::chat)
    // The chat that's drawn is read, up to what it has now, while the window has the focus; the form over the pane, or another page, shows none.
    MarkReadOnScreen(Kernel.platform.storage, hub, chosenId.takeIf { !onStats && !shell.newSession }, LocalWindowInfo.current.isWindowFocused)
    val list = if (onSessions) shell.listOf(server) else history.list
    val menu = rememberSessionMenu(hub, ::deskMenuOffer)
    val scope = rememberCoroutineScope()
    val keys = remember { FocusRequester() }
    val box = remember { FocusRequester() }
    // Tab goes on from the list to the pane as it did: the box is reached by the mouse and by Ctrl+F, not by a Tab press. It's set for the press alone.
    var tabbing by remember { mutableStateOf(false) }
    LaunchedEffect(tabbing) {
        if (tabbing) {
            withFrameNanos { }
            tabbing = false
        }
    }
    var hasKeys by remember { mutableStateOf(false) }
    // In one pane the arrows can't choose as they go, or the list would be gone at the first press: they move this, and Enter chooses.
    var cursor by remember(server, shell.page) { mutableStateOf<String?>(null) }
    fun choose(id: String?) {
        if (id != null) {
            cursor = id
            shell.newSession = false
        }
        if (onSessions) shell.choose(server, id) else history.chosen = id
    }
    /** Only for the keys: a row the mouse reached is where it is. */
    fun showRow(id: String) {
        val at = (if (onSessions) itemIndexOf(groups, id) else past.indexOf(id)) ?: return
        val seen = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == at }
        val fits = seen != null && seen.offset >= list.layoutInfo.viewportStartOffset && seen.offset + seen.size <= list.layoutInfo.viewportEndOffset
        if (!fits) scope.launch { list.scrollToItem(at) }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val twoPanes = maxWidth >= TWO_PANES
        val listWidth = (maxWidth * 0.42f).coerceIn(LIST_MIN, LIST_MAX)
        // What a session's pane has to itself, for the side pane to stand beside the chat in (SessionPane): the window less the list.
        val oneRoom = minOf(maxWidth, PANE_MAX)
        val twoRoom = maxWidth - listWidth
        /** An arrow key: the next row chosen, or marked in one pane. False if there's nowhere to go. */
        fun walk(step: Int): Boolean {
            if (onStats) return false
            if (!twoPanes && chosenId != null) return false
            val next = neighbour(order, if (twoPanes) chosenId else cursor, step) ?: return false
            if (twoPanes) choose(next) else cursor = next
            showRow(next)
            return true
        }
        /** The right arrow opens the fold of the row the keys are on and the left one shuts it. False where the row has none (or a search is shown). */
        fun foldHere(on: Boolean): Boolean {
            if (onStats || shell.newSession || !onSessions || typed) return false
            val id = (if (twoPanes || chosenId != null) chosenId else cursor) ?: return false
            if (folded.none { (_, r) -> r.any { it.row.item.ref == id && it.folds } }) return false
            fold.set(id, on)
            return true
        }
        /** The menu key, or Shift+F10: the menu of the row the keys are on. False where there's none. */
        fun menuHere(): Boolean {
            if (onStats || shell.newSession) return false
            val s = if (twoPanes || chosenId != null) chosen else cursor?.takeIf { it in order }?.let(hub::chat)
            return s != null && menu.open(s)
        }
        Column(
            Modifier.fillMaxSize()
                .focusRequester(keys)
                .onFocusChanged { hasKeys = it.hasFocus }
                .onPreviewKeyEvent { e ->
                    if (e.key == Key.Tab && e.type == KeyEventType.KeyDown) tabbing = true
                    // Before the search box's own Escape: it puts the open box away, whoever has the keys.
                    if (e.key == Key.Escape && e.type == KeyEventType.KeyDown && (boxes.open != null || usageBox.open)) {
                        boxes.close()
                        usageBox.close()
                        return@onPreviewKeyEvent true
                    }
                    false
                }
                .onKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && e.isCtrlPressed && e.key == Key.I) return@onKeyEvent ChatKeys.sheet?.invoke() != null
                    // Where the list is shown with its box; in one pane with a session open, it isn't.
                    if (e.type == KeyEventType.KeyDown && onSessions && findKey(e.key, e.isCtrlPressed, e.isAltPressed, e.isMetaPressed)) {
                        return@onKeyEvent runCatching { box.requestFocus() }.isSuccess
                    }
                    if (e.type != KeyEventType.KeyDown || e.isCtrlPressed || e.isAltPressed || e.isMetaPressed) return@onKeyEvent false
                    when (e.key) {
                        // In the form they're the box's, even at its first and last line.
                        Key.DirectionDown -> !shell.newSession && walk(1)
                        Key.DirectionUp -> !shell.newSession && walk(-1)
                        Key.Enter, Key.NumPadEnter -> {
                            if (twoPanes || chosenId != null || shell.newSession) return@onKeyEvent false
                            val at = cursor?.takeIf { it in order } ?: return@onKeyEvent false
                            choose(at)
                            true
                        }
                        Key.Escape -> {
                            if (ChatKeys.escape?.invoke() == true) return@onKeyEvent true
                            if (shell.newSession) {
                                shell.newSession = false
                                runCatching { keys.requestFocus() }
                                return@onKeyEvent true
                            }
                            if (chosenId == null) return@onKeyEvent false
                            choose(null)
                            true
                        }
                        Key.DirectionRight -> foldHere(true)
                        Key.DirectionLeft -> foldHere(false)
                        Key.Menu -> menuHere()
                        Key.F10 -> e.isShiftPressed && menuHere()
                        Key.PageUp, Key.PageDown -> ChatKeys.page?.invoke(e.key == Key.PageDown) != null
                        else -> false
                    }
                }
                .focusable(),
        ) {
            TopBar(hub, statuses, shell, usage, usageBox)
            // Over the list, not in it: scrolled down, a card that came in above would never be seen.
            if (link.condition == ReachState.Unenrolled || link.condition == ReachState.Cut) {
                Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp), contentAlignment = Alignment.TopCenter) {
                    val m = Modifier.widthIn(max = COLUMN).fillMaxWidth()
                    val gap = VersionGap.of(link.issue)
                    when {
                        link.condition == ReachState.Unenrolled -> UnpairedCard(hub, shell, m)
                        // An old or a newer server: what to update, in place of "can't reach" (door-spec.md 2.2, 2.3).
                        gap != null -> VersionGapNote(gap, hub.computer.name, m, appStep = Ui.desk_gap_app_step.text())
                        else -> UnreachableCard(hub, hasSessions = order.isNotEmpty(), m)
                    }
                }
            }
            val stale = link.condition != ReachState.Open && link.condition != ReachState.Opening
            val onRow = { id: String ->
                choose(id)
                runCatching { keys.requestFocus() }
                Unit
            }
            // An agent's row opens its session with the agent's page showing: once the session is the chosen one, so choosing it doesn't put the page away.
            var toAgent by remember { mutableStateOf<Pair<String, String>?>(null) }
            LaunchedEffect(toAgent, chosenId) {
                val (session, agent) = toAgent ?: return@LaunchedEffect
                if (session == chosenId) {
                    SidePane.openAgent(session, agent)
                    toAgent = null
                }
            }
            val sessionList = @Composable { m: Modifier ->
                if (onSessions) {
                    val find = ListFind(home.isNotEmpty(), words, { shell.search(server, it) }, full, box, ::walk, { tabbing }) { runCatching { keys.requestFocus() } }
                    val view = ListView(boxes, filter, sort, hidden = home.count { it.condition == ChatState.YourTurn } - kept.count { it.condition == ChatState.YourTurn }, none = home.isNotEmpty() && kept.isEmpty())
                    SessionList(hub, folded, fold, now, list, stale, chosenId.takeIf { twoPanes }, cursor.takeIf { !twoPanes }, shell, menu, find, view, m, onAgent = { id, agent -> onRow(id); toAgent = id to agent }, onChoose = onRow)
                }
                else HistoryList(hub, history, past, full, stale, chosenId.takeIf { twoPanes }, cursor.takeIf { !twoPanes }, now, menu, m, ::walk, onRow)
            }
            // Nothing to choose from, nothing to say beside it. By what the server has, not by what the search leaves: the panes mustn't change as somebody types.
            val nothing = (if (onSessions) home.isEmpty() else past.endedCount == 0) && chosenId == null
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                val form = @Composable { m: Modifier, back: (() -> Unit)? -> NewSessionPane(hub, shell, server, back, m) }
                when {
                    onStats -> if (shell.page == Page.Statistics) ActivityPane(hub, shell) else ScheduledPane(hub, shell)
                    !twoPanes && shell.newSession -> form(Modifier.fillMaxSize().widthIn(max = PANE_MAX)) { shell.newSession = false; runCatching { keys.requestFocus() } }
                    !twoPanes && chosenId != null -> SessionPane(hub, chosenId, chosen, shell, menu, stale, onBack = { choose(null); runCatching { keys.requestFocus() } }, room = oneRoom, Modifier.fillMaxSize().widthIn(max = PANE_MAX))
                    !twoPanes || (nothing && !shell.newSession) -> sessionList(Modifier.fillMaxSize())
                    // A session sheet beside the chat takes more of a big window, and gives it back as it goes.
                    else -> Row(Modifier.widthIn(max = LIST_MAX + PANE_MAX + if (SidePane.shown.value != null) shell.side.width else 0.dp).fillMaxHeight()) {
                        sessionList(Modifier.width(listWidth).fillMaxHeight())
                        if (shell.newSession) form(Modifier.weight(1f).fillMaxHeight(), null)
                        else SessionPane(hub, chosenId, chosen, shell, menu, stale, onBack = null, room = twoRoom, Modifier.weight(1f).fillMaxHeight())
                    }
                }
            }
        }
        SessionMenuHost(menu)
        UsageLayer(usageBox, usage, now)
        if (onSessions) {
            FilterSortLayer(
                boxes, filter, sort,
                projects = HomeFilter.projects(home, filter.project),
                agents = hub.bothEngines || home.any { it.codex },
                onFilter = shell::filterTo, onClear = { shell.filterTo(HomeFilter.NONE) }, onSort = shell::sortTo,
            )
        } else {
            LaunchedEffect(Unit) { boxes.close(restoreFocus = false) }
        }
        // Keys from the first moment, with nothing to click first. And whatever had the focus can go with what's on screen, a pill that was just pressed, say: then they come back here.
        LaunchedEffect(hasKeys) { if (!hasKeys) runCatching { keys.requestFocus() } }
    }
}

/**
 * What the list's search has: whether the server has sessions at all (else there's no box), the [words] typed and what
 * the server found inside conversations ([full], empty unless words are typed), where the cursor goes ([box]), and
 * the arrows from the box ([onArrow], answering whether it used them).
 */
private class ListFind(
    val hasSessions: Boolean,
    val words: String,
    val onWords: (String) -> Unit,
    val full: FullText,
    val box: FocusRequester,
    val onArrow: (Int) -> Boolean,
    /** Whether a Tab press is moving the focus just now. */
    val tabbing: () -> Boolean,
    /** The keys go back to the list (Escape on an empty box). */
    val toList: () -> Unit,
) {
    val typed: Boolean get() = words.isNotBlank()
}

/** What the list says of the filter and the sort: the boxes' state, what's chosen, how many that need you it hides, and whether it leaves nothing. */
private class ListView(val boxes: ListBoxes, val filter: HomeFilter, val sort: HomeSort, val hidden: Int, val none: Boolean)

/**
 * The groups and their rows, under the search box. The list scrolls by itself: [state] is kept for this server, and
 * only the logo moves it. The box and what it says stay put.
 */
@Composable
private fun SessionList(hub: Station, rows: List<Pair<HomeGroup, List<FoldedRow<Chat>>>>, fold: AgentFoldState, now: Long, state: LazyListState, stale: Boolean, chosen: String?, cursor: String?, shell: Shell, menu: SessionMenuState, find: ListFind, view: ListView, modifier: Modifier = Modifier, onAgent: (String, String) -> Unit, onChoose: (String) -> Unit) {
    // A frame first: coming back from another screen this is mid-layout, and a list can't be moved until it's laid out.
    if (shell.toTop) LaunchedEffect(Unit) {
        withFrameNanos { }
        state.scrollToItem(0)
        shell.toTop = false
    }
    val look = atlasConsoleLook()
    val marks = ReadState.server(hub)?.let { ReadState.of(Kernel.platform.storage, it) }
    // Narrowing starts the list at its top, as the phone's does; coming back to words kept for this server doesn't move it.
    var seen by remember { mutableStateOf(find.words) }
    LaunchedEffect(find.words) {
        if (find.words != seen) {
            seen = find.words
            state.scrollToItem(0)
        }
    }
    // So does a filter or a sort that changes, as on the phone.
    var kept by remember { mutableStateOf(view.filter to view.sort) }
    LaunchedEffect(view.filter, view.sort) {
        if (kept != (view.filter to view.sort)) {
            kept = view.filter to view.sort
            state.scrollToItem(0)
        }
    }
    Column(modifier.testTag(LIST_TAG)) {
        if (find.hasSessions) Column(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val line = Modifier.widthIn(max = COLUMN).fillMaxWidth()
            var boxHas by remember { mutableStateOf(false) }
            var lineHas by remember { mutableStateOf(false) }
            // A Tab from the box goes on to the keys and the line, and then out; never into them from outside, and a click on them takes
            // no focus, so the cursor in the box stays where it was. Once one has the focus, the others may have it too.
            // "A Tab that began in the line" is noted at the key press: while the focus moves the line has none for an instant.
            var tabFromLine by remember { mutableStateOf(false) }
            LaunchedEffect(find.tabbing()) { if (!find.tabbing()) tabFromLine = false }
            val onLine = { tabFromLine || (lineHas && !boxHas) }
            Column(
                line.onFocusChanged { lineHas = it.hasFocus }.onPreviewKeyEvent { e ->
                    if (e.key == Key.Tab && e.type == KeyEventType.KeyDown) tabFromLine = true
                    false
                },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    SearchBox(
                        find.words, find.onWords, Ui.home_search.text(), find.onArrow,
                        // Before the box's own Escape: with words it clears them, and with none it gives the keys back and goes no further, so the open session stays.
                        Modifier.weight(1f).onFocusChanged { boxHas = it.hasFocus }.focusProperties { canFocus = boxHas || !find.tabbing() }.focusRequester(find.box).onPreviewKeyEvent { e ->
                            val back = e.type == KeyEventType.KeyDown && e.key == Key.Escape && find.words.isEmpty()
                            if (back) find.toList()
                            back
                        },
                    )
                    FilterSortKeys(view.boxes, view.filter, view.sort, canFocus = onLine)
                }
                if (view.filter.on) FilterLine(filterWords(view.filter), view.hidden, onClear = { shell.filterTo(HomeFilter.NONE) }, canFocus = onLine, modifier = Modifier.fillMaxWidth())
            }
            if (view.none && !find.typed) Prose(Ui.filter_none.text(), line, style = Lettering.fine, color = Hue.textDim)
            val note = when {
                find.full.searching -> Ui.history_searching.text()
                find.full.hits?.partial == true -> Ui.history_partial.text()
                else -> null
            }
            note?.let { Prose(it, line.semantics { liveRegion = LiveRegionMode.Polite }, style = Lettering.fine, color = Hue.textDim) }
            if (find.typed && rows.isEmpty() && !find.full.searching) Prose(Ui.home_no_match.text(), line, style = Lettering.fine, color = Hue.textDim)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = state,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!find.hasSessions && hub.reach.condition == ReachState.Open) {
                    item(key = "none") { NoSessions(Modifier.widthIn(max = COLUMN).fillMaxWidth()) }
                }
                for ((group, members) in rows) {
                    item(key = group.name) { GroupSeam(group, members.size, Modifier.widthIn(max = COLUMN).fillMaxWidth().padding(top = 8.dp, bottom = 2.dp)) }
                    // Its agents, when it's open, go under the row, a child's one step further in; a starter's come after the isolated sessions it started.
                    fun agentsUnder(f: FoldedRow<Chat>) = items(f.agents, key = { "${f.row.item.ref}/${it.ref}" }) { a ->
                        AgentFoldRow(
                            a, now, onOpen = { onAgent(f.row.item.ref, a.ref) },
                            Modifier.widthIn(max = COLUMN).fillMaxWidth().graphicsLayer { alpha = if (stale) STALE_ALPHA else 1f },
                            indent = if (f.row.under) 32.dp else 16.dp,
                        )
                    }
                    var starter: FoldedRow<Chat>? = null
                    for (folded in members) {
                        val row = folded.row
                        val s = row.item
                        if (!row.under) {
                            starter?.let(::agentsUnder)
                            starter = folded
                        }
                        item(key = s.ref) {
                            SessionRow(
                                hub, row, chosen = s.ref == chosen, marked = s.ref == cursor, onChoose = { onChoose(s.ref) },
                                hit = if (find.typed) find.full.hits?.of(s.ref) else null,
                                unread = marks != null && homeGroup(s) == HomeGroup.Completed && ReadState.unread(marks, s),
                                modifier = Modifier.widthIn(max = COLUMN).fillMaxWidth().familyJoin(row, look).graphicsLayer { alpha = if (stale) STALE_ALPHA else 1f }.then(menu.onRow(s)),
                                mark = if (folded.folds) ({ FoldMark(folded.count, folded.open) { fold.toggle(s.ref) } }) else null,
                            )
                        }
                        if (row.under) agentsUnder(folded)
                    }
                    starter?.let(::agentsUnder)
                }
            }
            VerticalScrollbar(
                rememberScrollbarAdapter(state),
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
                style = LocalScrollbarStyle.current.copy(unhoverColor = Hue.text.copy(alpha = 0.12f), hoverColor = Hue.text.copy(alpha = 0.3f)),
            )
        }
    }
}

/**
 * The logo, the name, where the link stands, and the buttons. On one line or two by the window's width alone, never by
 * what the chip says: the chip grows as the link changes, and that mustn't move the panes under the pointer.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopBar(hub: Station, statuses: List<ServerStatus>, shell: Shell, usage: UsageNow?, usageBox: UsageBox) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        val oneLine = maxWidth >= TOP_BAR_ONE_LINE
        val buttons = @Composable {
            Capsule(
                Ui.fresh_chat.text(),
                {
                    // Over Statistics and Scheduled it has no pane to go in.
                    if (shell.page == Page.Statistics || shell.page == Page.Scheduled) shell.page = Page.Sessions
                    shell.newSession = true
                },
                kind = CapsuleKind.Neutral, height = 32.dp,
            )
            for (page in Page.entries) {
                val on = shell.page == page
                Capsule(
                    when (page) {
                        Page.Sessions -> Ui.chats
                        Page.History -> Ui.past
                        Page.Statistics -> Ui.tally_heading
                        Page.Scheduled -> Ui.scheduled_title
                    }.text(),
                    { shell.page = page },
                    Modifier.semantics { selected = on }, kind = if (on) CapsuleKind.Main else CapsuleKind.Faint, height = 32.dp,
                )
            }
            Capsule(Ui.desk_settings.text(), { shell.settings = true }, kind = CapsuleKind.Faint, height = 32.dp)
            Capsule(Ui.desk_pair_another.text(), { shell.adding = true }, kind = CapsuleKind.Faint, height = 32.dp)
        }
        Column(Modifier.fillMaxWidth()) {
            if (oneLine) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Identity(hub, shell, usage, usageBox, Modifier.weight(1f))
                    // The buttons stand 4dp apart; 8dp between them and the name's part.
                    Spacer(Modifier.width(4.dp))
                    buttons()
                }
            } else {
                Identity(hub, shell, usage, usageBox, Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
            }
            if (statuses.size > 1) {
                Spacer(Modifier.height(8.dp))
                Switcher(statuses, shell)
            }
        }
    }
}

/** The logo, which is the way home, the name and the link's chip, on one line whatever they say. */
@Composable
private fun Identity(hub: Station, shell: Shell, usage: UsageNow?, usageBox: UsageBox, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        HomeMark(shell::goHome, target = 32.dp)
        Prose(APP_NAME, style = Lettering.logotype, maxLines = 1)
        ServerLink(hub, Modifier.weight(1f), usage?.let { { UsageMark(it, usageBox) } })
    }
}

/** One pill per paired server: a tap puts it on screen. [Kernel] already watches each. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Switcher(statuses: List<ServerStatus>, shell: Shell) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Across every server: for Statistics and Scheduled only, as nothing else here shows several at once.
        val everyServerPage = shell.page == Page.Statistics || shell.page == Page.Scheduled
        val adding = everyServerPage && shell.statsAll
        if (everyServerPage) {
            Capsule(Ui.servers_all.text(), { shell.statsAll = true }, Modifier.semantics { selected = adding }, kind = if (adding) CapsuleKind.Main else CapsuleKind.Faint, height = 32.dp)
        }
        // In the order they were paired, so a pill doesn't jump when it's picked.
        for (s in statuses.sortedBy { it.name.lowercase() }) {
            val word = if (s.needsYou > 0) "${s.name}  ${s.needsYou}" else s.name
            Capsule(
                word,
                {
                    shell.statsAll = false
                    Kernel.switchTo(s.id)
                },
                kind = if (s.active && !adding) CapsuleKind.Main else if (s.needsYou > 0) CapsuleKind.Neutral else CapsuleKind.Faint,
                height = 32.dp,
            )
        }
    }
}

/** The word and the colour for a link. */
private data class LinkWords(val word: String, val color: Color)

private fun linkWords(link: Reach): LinkWords = when (link.condition) {
    ReachState.Open -> LinkWords(Ui.desk_link_linked.text(), Hue.highlight)
    ReachState.Opening -> LinkWords(Ui.desk_link_connecting.text(), Hue.textMuted)
    ReachState.Reopening -> LinkWords(Ui.desk_link_reconnecting.text(), Hue.caution)
    ReachState.Cut -> when (VersionGap.of(link.issue)) {
        VersionGap.ServerBehind -> LinkWords(Ui.desk_link_gap_server.text(), Hue.caution)
        VersionGap.AppBehind -> LinkWords(Ui.desk_link_gap_app.text(), Hue.caution)
        null -> LinkWords(Ui.desk_link_offline.text(), Hue.alarm)
    }
    ReachState.Unenrolled -> LinkWords(Ui.desk_link_unpaired.text(), Hue.alarm)
}

/** The server's name and its link: `◆ vega  LINKED  LOCAL`. */
@Composable
private fun ServerLink(hub: Station, modifier: Modifier = Modifier, usageMark: (@Composable () -> Unit)? = null) {
    val link = hub.reach
    val words = linkWords(link)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        ComputerMoon(link.condition, animateColorAsState(words.color, tween(800), label = "link"))
        Spacer(Modifier.width(4.dp))
        // A long name gives way, not the link's word.
        Prose(hub.computer.name, Modifier.weight(1f, fill = false), style = Lettering.fine, color = Hue.textMuted, maxLines = 1)
        // By the name: the usage, quiet, as the phone's key is, and nothing while the server has said nothing of it.
        usageMark?.let {
            Spacer(Modifier.width(4.dp))
            it()
        }
        Spacer(Modifier.width(6.dp))
        Prose(words.word.uppercase(), style = Lettering.caption, color = words.color, maxLines = 1)
        if (link.condition == ReachState.Open) {
            Spacer(Modifier.width(6.dp))
            val route = if (hub.computer.over == Computer.OVER_REMOTE) Ui.diallog_lane_base else Ui.diallog_lane_nearby
            Prose(route.text().uppercase(), style = Lettering.caption, color = Hue.textDim, maxLines = 1)
        }
    }
}

/** Offline, and why: the server's silence as the link says it, when it tries again, what it tried. */
@Composable
private fun UnreachableCard(hub: Station, hasSessions: Boolean, modifier: Modifier = Modifier) {
    val link = hub.reach
    val now by produceState(System.currentTimeMillis(), link) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }
    FrostedCard(modifier, edge = Hue.alarm) {
        Column(Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
            Prose(Ui.unable_contact.format(hub.computer.name), style = Lettering.headline)
            Spacer(Modifier.height(4.dp))
            Prose(reachIssueText(Kernel.platform.strings, link), style = Lettering.fine, color = Hue.textMuted)
            link.attempts?.let { tried ->
                val shown = tried.attempts.groupBy { it.lane }.mapNotNull { (_, list) -> list.lastOrNull() }.sortedBy { it.lane.ordinal }
                if (shown.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        for (t in shown) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Prose((if (t.lane == LaneKind.Near) Ui.diallog_lane_nearby else Ui.diallog_lane_base).text().uppercase(), style = Lettering.caption, color = Hue.textDim, maxLines = 1)
                                outcomeWord(t.outcome)?.let {
                                    Spacer(Modifier.width(6.dp))
                                    Prose(it.uppercase(), style = Lettering.caption, color = if (t.outcome == DialResult.Passed) Hue.textDim else Hue.alarm, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val retry = when {
                    link.tryingAgain -> Ui.reattempting_now.text()
                    link.nextTryTime != null && (link.nextTryTime ?: 0L) - now >= 1_000 -> Ui.reattempting_in.format(cardDuration((link.nextTryTime ?: 0L) - now))
                    link.nextTryTime != null -> Ui.reattempting_now.text()
                    else -> null
                }
                Prose(retry.orEmpty(), Modifier.weight(1f), style = Lettering.codeSmall, color = Hue.textDim, maxLines = 1)
                Capsule(Ui.redo_now.text(), hub::tryAgain, kind = CapsuleKind.Neutral, height = 36.dp)
            }
            if (hasSessions) {
                Spacer(Modifier.height(8.dp))
                Prose(Ui.desk_stale.text(), style = Lettering.fine, color = Hue.textDim)
            }
        }
    }
}

private fun outcomeWord(r: DialResult): String? = when (r) {
    DialResult.Fine -> Ui.diallog_outcome_ok.text()
    DialResult.Rejected -> Ui.diallog_outcome_declined.text()
    DialResult.TooSlow -> Ui.diallog_outcome_expiry.text()
    DialResult.NoRoute -> Ui.diallog_outcome_silent.text()
    DialResult.NoDns -> Ui.diallog_outcome_no_naming.text()
    DialResult.AnchorWrong -> Ui.diallog_outcome_anchor_wrong.text()
    DialResult.AnchorStale -> Ui.diallog_outcome_anchor_lapsed.text()
    DialResult.BadTls -> Ui.diallog_outcome_tls.text()
    DialResult.BadHttp -> Ui.diallog_outcome_http.text()
    DialResult.Shut -> Ui.diallog_outcome_shut.text()
    DialResult.Broke -> Ui.diallog_outcome_broke.text()
    DialResult.Passed -> Ui.diallog_outcome_skipped.text()
    DialResult.Note -> null
}

@Composable
private fun UnpairedCard(hub: Station, shell: Shell, modifier: Modifier = Modifier) {
    FrostedCard(modifier, edge = Hue.alarm) {
        Column(Modifier.padding(16.dp)) {
            Prose(Ui.desk_unpaired_title.format(hub.computer.name), style = Lettering.headline)
            Spacer(Modifier.height(4.dp))
            Prose(Ui.desk_unpaired_body.text(), style = Lettering.fine, color = Hue.textMuted)
            Spacer(Modifier.height(10.dp))
            Capsule(Ui.desk_pair_again.text(), shell::pairAgain, kind = CapsuleKind.Main, height = 36.dp)
        }
    }
}

@Composable
private fun NoSessions(modifier: Modifier = Modifier) {
    FrostedCard(modifier) {
        Column(Modifier.padding(16.dp)) {
            Prose(Ui.desk_no_sessions.text(), style = Lettering.headline)
            Spacer(Modifier.height(4.dp))
            Prose(Ui.desk_no_sessions_body.text(), style = Lettering.fine, color = Hue.textMuted)
        }
    }
}

/** What the line says is shown: "Showing: Needs you + Working · Codex · hypernova" (the phone's chip, from [HomeFilter.pieces]). */
@Composable
private fun filterWords(filter: HomeFilter): String {
    val groupWords = HomeGroup.entries.associateWith { filterGroupWord(it) }
    val agentWords = FilterAgent.entries.associateWith { filterAgentWord(it) }
    return Ui.filter_showing.format(filter.pieces({ groupWords.getValue(it) }, { agentWords.getValue(it) }, { null }).joinToString(" · "))
}

@Composable
private fun GroupSeam(group: HomeGroup, count: Int, modifier: Modifier = Modifier) {
    val (label, color, mark) = when (group) {
        HomeGroup.ReadyForReview -> Triple(Ui.group_review.text(), Hue.highlight, Liveliness.Idle)
        HomeGroup.NeedsInput -> Triple(Ui.group_needs.text(), Hue.caution, Liveliness.Urgent)
        HomeGroup.Working -> Triple(Ui.group_working.text(), Hue.highlight, Liveliness.Busy)
        HomeGroup.Completed -> Triple(Ui.group_done.text(), Hue.textDim, Liveliness.Idle)
    }
    Ribbon(
        label, modifier.semantics { heading() }, activity = mark, color = if (group == HomeGroup.Completed) Hue.textMuted else color,
        trailContent = { TallyDots(count.toString(), color) },
    )
}

/**
 * A row of the list. The same height chosen or not, so choosing one moves nothing. Tab doesn't stop at each: the
 * arrow keys walk them (SessionsScreen), and Tab goes on to what's in the pane.
 */
@Composable
private fun SessionRow(hub: Station, row: FamilyRow<Chat>, chosen: Boolean, marked: Boolean, onChoose: () -> Unit, hit: TextHit? = null, unread: Boolean = false, modifier: Modifier = Modifier, mark: (@Composable () -> Unit)? = null) {
    val s = row.item
    val ask = hub.approval(s.ref)
    val offer = remember(ask, s) { CardOffer.of(ask, s) }
    val line = rowLine(offer, s)
    val block = s.stopNow(hub.identity, hub.backends, System.currentTimeMillis())
    val needs = s.condition == ChatState.YourTurn
    RowCard(chosen, marked, onChoose, modifier, edge = if (needs) Hue.caution else null, trailing = mark) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Ribbon(
                s.workspace, activity = if (needs) Liveliness.Urgent else if (s.occupied) Liveliness.Busy else Liveliness.Idle,
                color = if (needs) Hue.caution else Hue.textMuted,
                trailContent = {
                    // On the line that's always there, so a row is no taller with it.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (s.isolation != null) {
                            Prose(isolatedTag(), style = Lettering.codeSmall, color = Hue.caution, maxLines = 1)
                            Spacer(Modifier.width(8.dp))
                        }
                        reviewMark(s)?.let {
                            Prose(it, style = Lettering.codeSmall, color = Hue.highlight, maxLines = 1)
                            Spacer(Modifier.width(8.dp))
                        }
                        shellMark(s)?.let {
                            Prose(it, style = Lettering.codeSmall, color = Hue.textDim, maxLines = 1)
                            Spacer(Modifier.width(8.dp))
                        }
                        Prose(s.tag, style = Lettering.codeSmall, color = Hue.textDim, maxLines = 1)
                    }
                },
            )
            Spacer(Modifier.height(6.dp))
            // Under its starter the place says whose it is; a screen reader hears it with the name.
            val whose = row.starterName?.takeIf { row.under }?.let { startedBySaid(it) }
            val title = @Composable { m: Modifier ->
                Prose(s.name, if (whose == null) m else m.semantics { contentDescription = "${s.name}. $whose" }, style = Lettering.headline, maxLines = 2)
            }
            // A finished one with a reply not read here: the phone's mint point before its title, and a screen reader hears it.
            if (unread) {
                val said = DesktopStrings.text(Str.unread_said)
                Row {
                    Box(Modifier.padding(top = 7.dp).size(6.dp).background(atlasConsoleLook().live).semantics { contentDescription = said })
                    Spacer(Modifier.width(6.dp))
                    title(Modifier.weight(1f))
                }
            } else {
                title(Modifier)
            }
            row.from?.let { StartedFrom(it, atlasConsoleLook(), Modifier.padding(top = 2.dp)) }
            // A rename waiting for the session's prompt: the new name under the one it has (PendingName.kt).
            s.pendingName?.let {
                Spacer(Modifier.height(2.dp))
                WaitingNameLine(it)
            }
            // What the search found inside its conversation, in place of a plain line (a question, a block or work under way stay).
            if (hit != null && findShows(offer, s, block)) {
                Spacer(Modifier.height(4.dp))
                Prose(foundSnippet(hit), style = Lettering.codeSmall, color = Hue.textMuted, maxLines = 2)
            } else if (line.text.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                val color = when (line.tone) {
                    RowLine.Tone.Ask -> Hue.caution
                    RowLine.Tone.Danger -> Hue.alarm
                    RowLine.Tone.Quiet -> Hue.textMuted
                }
                Prose(line.text, style = Lettering.codeSmall, color = color, maxLines = 1)
            }
            if (rowHasChip(s, block)) {
                Spacer(Modifier.height(8.dp))
                StateChip(s, block)
            }
        }
    }
}

/** A row of a list, this one or History's: its ring and tint draw over what's there, so choosing one moves nothing. */
@Composable
internal fun RowCard(chosen: Boolean, marked: Boolean, onChoose: () -> Unit, modifier: Modifier = Modifier, edge: Color? = null, trailing: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RectangleShape
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val ring = when {
        marked -> Hue.text
        chosen -> Hue.highlight
        hovered -> Hue.text.copy(alpha = 0.3f)
        else -> Color.Transparent
    }
    FrostedCard(
        modifier
            .border(1.5.dp, ring, shape)
            .then(if (chosen) Modifier.background(Hue.highlight.copy(alpha = 0.08f), shape) else Modifier)
            .pointerHoverIcon(PointerIcon.Hand)
            .hoverable(hover)
            .focusProperties { canFocus = false }
            .clickable(hover, indication = null, role = Role.Button, onClick = onChoose)
            .semantics { selected = chosen },
        edge = edge,
        // The mark beside what the row says, not over it: the desktop has the width.
        content = if (trailing == null) content else {
            {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), content = content)
                    trailing()
                }
            }
        },
    )
}

/** The state chip, by the phone's rules (StartScreen's StageChip). */
@Composable
internal fun StateChip(s: Chat, block: HoldUp?) {
    if (block != null) {
        when (block.cause) {
            HoldUp.CAP, HoldUp.LLM -> ConditionChip(Ui.condition_suspended.text(), Hue.textMuted)
            HoldUp.SIGNED_OUT -> ConditionChip(Ui.condition_logged_out.text(), Hue.caution)
            HoldUp.PLAN_ABSENT -> ConditionChip(Ui.condition_no_plan.text(), Hue.caution)
            HoldUp.PAUSED_NOW -> ConditionChip(Ui.condition_on_freeze.text(), Hue.caution)
            HoldUp.CREDIT_OUT -> ConditionChip(Ui.condition_no_funds.text(), Hue.caution)
            else -> ConditionChip(Ui.condition_suspended.text(), if (block.pickUp?.scheduled == true) Hue.textMuted else Hue.caution)
        }
        return
    }
    when (s.stage) {
        ChatStage.Launching -> ConditionChip(Ui.condition_booting.text(), Hue.highlight, live = true)
        ChatStage.Broke -> ConditionChip(Ui.condition_fault.text(), Hue.alarm)
        ChatStage.Over -> if (s.endedByRestart) ConditionChip(Ui.condition_computer_rebooted.text(), Hue.textMuted) else ConditionChip(Ui.condition_concluded.text(), Hue.textDim, hollow = true)
        else -> when (s.condition) {
            ChatState.Busy -> ConditionChip(Ui.condition_active.text(), Hue.highlight, live = true)
            ChatState.YourTurn -> ConditionChip(Ui.condition_wants_you.text(), Hue.caution, filled = true)
            ChatState.Resting -> if (s.occupied) ConditionChip(Ui.condition_active.text(), Hue.highlight, live = true) else ConditionChip(Ui.condition_resting.text(), Hue.textDim)
        }
    }
}

