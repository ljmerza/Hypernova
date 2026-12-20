package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.ui.console.ConsoleBar
import com.prudnikweb.hypernova.ui.console.ConsoleKey
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.data.AgentFoldState
import com.prudnikweb.hypernova.data.AgentsFetched
import com.prudnikweb.hypernova.data.FoldedRow
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.SessionAgents
import com.prudnikweb.hypernova.data.WorkerView
import com.prudnikweb.hypernova.data.agentsOf
import com.prudnikweb.hypernova.data.foldedRows
import com.prudnikweb.hypernova.data.Ruling
import com.prudnikweb.hypernova.data.Callout
import com.prudnikweb.hypernova.ui.components.CalloutStore
import androidx.activity.compose.BackHandler
import com.prudnikweb.hypernova.ui.components.FrostedFoot
import com.prudnikweb.hypernova.ui.components.FrostedHead
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ReachChip
import com.prudnikweb.hypernova.data.FamilyRow
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import android.view.HapticFeedbackConstants
import com.prudnikweb.hypernova.data.HomeFolds
import com.prudnikweb.hypernova.ui.components.HomeMark
import com.prudnikweb.hypernova.data.HomeSearch
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.components.LocalAttentionFrom
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.components.LocalFrost
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.LocalFlash
import androidx.compose.ui.platform.LocalView
import com.prudnikweb.hypernova.data.LoginExpiry
import com.prudnikweb.hypernova.data.LlmCatalog
import com.prudnikweb.hypernova.data.OutdatedJobs
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.ReadState
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.Servers
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.ui.settings.SettingsLink
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.TextHit
import com.prudnikweb.hypernova.data.TextHits
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.link.VersionGap
import com.prudnikweb.hypernova.ui.components.Layer
import com.prudnikweb.hypernova.ui.theme.atlasConsoleLook
import com.prudnikweb.hypernova.data.bothEngines
import com.prudnikweb.hypernova.data.hasClaude
import dev.chrisbanes.haze.hazeSource
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.ui.fx.rememberTimeLeftNow
import com.prudnikweb.hypernova.data.rememberFullText
import com.prudnikweb.hypernova.ui.platform.rememberHaptics
import com.prudnikweb.hypernova.ui.components.screenSides
import com.prudnikweb.hypernova.data.starterOf
import com.prudnikweb.hypernova.data.storage
import androidx.compose.ui.res.stringResource

/** Home's bottom bar's tabs. */
enum class Pane { Chats, Past, Options }

/** Home's tab, kept across the switcher and the screen being rebuilt (saveable), starting on Sessions. */
@Composable
fun rememberHomeTab(): MutableState<Pane> = rememberSaveable { mutableStateOf(Pane.Chats) }

/** The key of Home's list as the source the blurred bars blur (the History tab and Settings use it too). */
const val HOME_ORIGIN = "home"

/** "All servers": every paired server with its hub, in the order paired; [pickedName] the one picked last; where a card opens and a new session goes. */
class Everywhere(
    val servers: List<Pair<ServerStatus, Station>>,
    val pickedName: String,
    val onOpen: (server: String, id: String) -> Unit,
    val onNewSession: (server: String) -> Unit,
    val onOpenAgent: (server: String, sessionId: String, agentId: String) -> Unit = { _, _, _ -> },
)

/** Where the account notice sits in Home's list: after the filter chip's item and the offline notice's, when they're there. */
internal fun startHeadIndex(filter: Boolean, offline: Boolean): Int = (if (filter) 1 else 0) + (if (offline) 1 else 0)

/** The narrowest phone width on which the top bar keeps to one line. */
private const val ONE_LINE_WIDTH_DP = 378

/** How often the clock moves by itself. */
private const val CLOCK_STEP_MS = 30_000L

/** How long after the first Back on Sessions the next one goes through. */
private const val BACK_AGAIN_MS = 2_000L

/** The list's gap between its items, which the line joining a started session to its starter crosses too. */
private val ITEM_GAP = 8.dp

@Composable
fun StartScreen(
    hub: Station,
    project: String?,
    onClearProject: () -> Unit,
    onOpen: (String) -> Unit,
    onNewSession: () -> Unit,
    settings: @Composable (top: Dp) -> Unit,
    toAccount: MutableState<Boolean>? = null,
    servers: ServerChoice? = null,
    everywhere: Everywhere? = null,
    tabState: MutableState<Pane> = rememberSaveable { mutableStateOf(Pane.Chats) },
    toTop: MutableState<Boolean> = remember { mutableStateOf(false) },
    settingsDot: Boolean = false,
    onOpenAgent: (sessionId: String, agentId: String) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val toast = LocalFlash.current
    val density = LocalDensity.current
    var tab by tabState
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    // ── The clock ──
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(CLOCK_STEP_MS)
            now = System.currentTimeMillis()
        }
    }

    // ── The search ──
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var words by rememberSaveable { mutableStateOf("") }
    val closeSearch: () -> Unit = {
        searchOpen = false
        words = ""
    }
    val typed = searchOpen && words.isNotBlank()
    val listState = rememberLazyListState()
    LaunchedEffect(tab) { if (tab != Pane.Chats) closeSearch() }
    LaunchedEffect(searchOpen, words) { if (searchOpen) listState.scrollToItem(0) }

    // ── The filter and the sort ──
    val keptFilter by HomeFilterPref.state(context)
    val keptSort by HomeSortPref.state(context)
    val serverIds = everywhere?.servers?.map { it.first.id }
    val filter = keptFilter.forServers(serverIds)
    val sort = keptSort.forServers(everywhere != null)
    val firstShowing = remember { mutableStateOf(true) }
    LaunchedEffect(filter, sort) {
        if (firstShowing.value) firstShowing.value = false else listState.scrollToItem(0)
    }
    val clear: () -> Unit = {
        onClearProject()
        HomeFilterPref.set(context, HomeFilter.NONE)
    }

    // ── The sheets ──
    var filterSheet by rememberSaveable { mutableStateOf(false) }
    var sortSheet by rememberSaveable { mutableStateOf(false) }
    var usageSheet by rememberSaveable { mutableStateOf(false) }
    var switcher by rememberSaveable { mutableStateOf(false) }
    var picker by rememberSaveable { mutableStateOf(false) }
    var signInFor by remember { mutableStateOf<Station?>(null) }

    // ── Back ──
    var backArmed by remember { mutableStateOf(false) }
    LaunchedEffect(backArmed) {
        if (backArmed) {
            delay(BACK_AGAIN_MS)
            backArmed = false
        }
    }
    BackHandler(enabled = tab != Pane.Chats || searchOpen || !backArmed) {
        when {
            tab != Pane.Chats -> tab = Pane.Chats
            searchOpen -> closeSearch()
            else -> {
                toast(context.getString(R.string.home_back_again))
                backArmed = true
            }
        }
    }

    // ── Settings asked for elsewhere ──
    val jumpAsked = SettingsLink.prompted
    LaunchedEffect(jumpAsked) { if (SettingsLink.due() != null) tab = Pane.Options }

    // ── What the list holds ──
    val all = remember(hub.chats) { AllHome.homeSessions(hub.chats) }
    val ofProjectOne = if (project != null) all.filter { it.workspace == project } else all
    val kept = filter.apply(ofProjectOne)
    val hubText = rememberFullText(hub, if (searchOpen && everywhere == null) words else "")
    val byProject: (List<Chat>) -> List<Chat> = { l -> if (project != null) l.filter { it.workspace == project } else l }
    val narrowBy: (List<Chat>) -> List<Chat> = { l -> filter.apply(byProject(l)) }

    val partsAndText = everywhere?.servers?.map { (st, h) ->
        key(st.id) {
            val text = rememberFullText(h, if (searchOpen) words else "")
            ServerPart(st.id, st.name, st.state, h, h.chats, text.hits) to text
        }
    }
    val parts: List<ServerPart<Station>>? = partsAndText?.map { it.first }

    val nothing: Boolean
    val narrowed: List<HomeCard<Station>>
    val cards: List<HomeCard<Station>>
    val waiting: Int
    val waitingEverywhere: Int
    if (parts != null) {
        nothing = AllHome.cards(parts, narrow = byProject).isEmpty()
        narrowed = AllHome.cards(filter.parts(parts), narrow = narrowBy)
        cards = if (typed) AllHome.cards(filter.parts(parts), words, narrowBy) else narrowed
        waiting = AllHome.needsYou(narrowed)
        waitingEverywhere = AllHome.needsYou(AllHome.cards(parts))
    } else {
        nothing = ofProjectOne.isEmpty()
        narrowed = emptyList()
        val shown = if (typed) HomeSearch.find(kept, words, hubText.hits) else kept
        cards = shown.map { HomeCard(null, null, hub, it) }
        waiting = kept.count { it.condition == ChatState.YourTurn }
        waitingEverywhere = all.count { it.condition == ChatState.YourTurn }
    }
    val searching = hubText.searching || partsAndText.orEmpty().any { it.second.searching }
    val partial = hubText.hits?.partial == true || partsAndText.orEmpty().any { it.second.hits?.partial == true }
    val narrowing = project != null || filter.on
    val bothAgentsHere = hub.bothEngines
    val hitsOf: (HomeCard<Station>) -> TextHits? = { c ->
        if (c.server == null) hubText.hits else parts?.firstOrNull { it.id == c.server }?.hits
    }

    // ── The notices ──
    // A server out of step with this app can't be swiped away: an earlier dismissal never hides its update note.
    // Nor is the empty card drawn under it: nothing is known about that server's sessions.
    val outOfStep = hub.reach.condition == ReachState.Cut && VersionGap.of(hub.reach.issue) != null
    val offlineShown = hub.reach.condition == ReachState.Cut && (outOfStep ||
        CalloutStore.display("offline", unreachableCallout(hub.reach)) != Callout.Display.Blank)
    val accountShown = hub.hasClaude && identityCardShown(hub.identity, now) &&
        CalloutStore.display(IDENTITY_CARD, identityCallout(hub.identity, now)) != Callout.Display.Blank
    val removed = remember(hub.backends, all) { removedBackendChats(hub.backends, all) }
    val removedShown = removed.isNotEmpty() &&
        CalloutStore.display(DROPPED_CARD, removed.size.toString()) != Callout.Display.Blank
    val gone = CalloutStore.hidden
    val troubled = remember(hub.backends, hub.chats, gone) {
        troubledBackends(hub.backends, hub.chats).filter { t ->
            val st = t.backend.standing ?: return@filter true
            CalloutStore.display("provider:" + t.backend.ref, backendCallout(st)) != Callout.Display.Blank
        }
    }
    // Read afresh on every composition, whatever caused it; never kept from an earlier one.
    val expiryNow = LoginExpiryClock.now()
    val noticeHubs = everywhere?.servers?.map { it.second } ?: listOf(hub)
    val expiryHubs = noticeHubs.filter {
        it.hasClaude && LoginExpiry.notice(it.identity, expiryNow) != null
    }
    // State that also does the asking: called on every composition with the full list, never remembered.
    val statusHubs = claudeStatusHubs(noticeHubs)
    val outdated = remember(all) { OutdatedJobs.of(all) }
    // State: read on every composition.
    val tipsShown = tipsNoteShown()
    val orphaned = hub.strayPrompts()
    val browsePath = if (project == null) null else
        hub.workspaces.firstOrNull { it.name == project }?.location ?: ofProjectOne.firstOrNull { it.workFolder != null }?.workFolder

    // ── Opening and New session ──
    val opening: (HomeCard<Station>) -> Unit = { c ->
        val server = c.server
        if (everywhere != null && server != null) everywhere.onOpen(server, c.session.ref) else onOpen(c.session.ref)
    }
    val newSession: () -> Unit = { if (everywhere != null) picker = true else onNewSession() }
    val openingAgent: (HomeCard<Station>, WorkerView) -> Unit = { c, a ->
        val server = c.server
        if (everywhere != null && server != null) everywhere.onOpenAgent(server, c.session.ref, a.ref)
        else onOpenAgent(c.session.ref, a.ref)
    }

    // ── The agents fold ──
    // One fetch record for the list, kept across tab switches like the list's scroll.
    val fetched = remember { AgentsFetched() }

    // ── The mark and toTop ──
    val onMark: () -> Unit = {
        toTop.value = true
        tab = Pane.Chats
    }
    LaunchedEffect(toTop.value, tab) {
        if (toTop.value && tab == Pane.Chats) {
            closeSearch()
            withFrameNanos { }
            listState.scrollToItem(0)
            toTop.value = false
        }
    }

    // ── toAccount ──
    val latestTab by rememberUpdatedState(tab)
    val latestTyped by rememberUpdatedState(typed)
    val latestAccount by rememberUpdatedState(hub.identity)
    val latestNow by rememberUpdatedState(now)
    val latestHead by rememberUpdatedState(startHeadIndex(narrowing, offlineShown))
    val accountOffset = with(density) { (statusTop + 72.dp).roundToPx() }
    if (toAccount != null) {
        LaunchedEffect(toAccount) {
            snapshotFlow { toAccount.value }.collectLatest { asked ->
                if (!asked) return@collectLatest
                toAccount.value = false
                val stale = latestTab != Pane.Chats || latestTyped
                tab = Pane.Chats
                closeSearch()
                if (!identityCardShown(latestAccount, latestNow)) return@collectLatest
                CalloutStore.restore(IDENTITY_CARD)
                if (stale) snapshotFlow { listState.layoutInfo }.drop(1).first()
                snapshotFlow { listState.layoutInfo.totalItemsCount > latestHead }.first { it }
                listState.animateScrollToItem(latestHead, -accountOffset)
            }
        }
    }

    // ── The default models' names ──
    val defaultHubs = cards.filter { it.session.modelDefault }.map { it.hub }.toSet()
    val codexHubs = cards.filter { it.session.modelDefault && it.session.codex }.map { it.hub }.toSet()
    val claudeNames = remember { mutableStateMapOf<Station, String?>() }
    val codexNames = remember { mutableStateMapOf<Station, String?>() }
    LaunchedEffect(defaultHubs, codexHubs) {
        for (h in defaultHubs) {
            launch {
                val lists = h.llms().getOrNull()
                claudeNames[h] = LlmCatalog.defaultName(lists, null, isCodex = false)
            }
            if (h in codexHubs) launch {
                val models = h.codexLlms().getOrNull()
                codexNames[h] = LlmCatalog.defaultName(null, models, isCodex = true)
            }
        }
    }

    // ── The bar's measured height ──
    var barHeight by remember { mutableStateOf(0.dp) }
    val searchShows = tab == Pane.Chats && searchOpen
    // Where every tab's content starts: the bottom of the room kept for the bar (the Sessions list adds the search's 52 dp).
    val contentTop = maxOf(barHeight, statusTop + 80.dp)
    val look = atlasConsoleLook()

    Box(Modifier.fillMaxSize()) {
        when (tab) {
            Pane.Chats -> CompositionLocalProvider(LocalAttentionFrom provides everywhere?.pickedName) {
                val view = if (everywhere != null) HomeFolds.ALL else ReadState.server(hub) ?: HomeFolds.ONE
                val folds = HomeFoldPref.folded(context, view)
                // The groups as rows: a session another one started sits right under it (the host decides which row goes where).
                val familyRows = AllHome.rows(cards, sort, folds) { c -> c.hub.starterOf(c.session) }
                // The server a card is on, for its agents fold: each card's own with "All servers"; with one server the
                // one the list already keeps its folds and read marks under.
                val foldServer: (HomeCard<Station>) -> String = { c -> c.server ?: view }
                val agentsOfCard: (HomeCard<Station>) -> SessionAgents = { c ->
                    agentsOf(c.session, c.hub.workers(c.session.ref), fetched.of(c.session.ref))
                }
                // The rows through the host's fold. foldedRows asks `open` by a session's id alone, so each starter's run
                // of rows (it and those under it, all on one server) goes through with its own server's state.
                val groups = familyRows.map { (group, rows) ->
                    group to familyRuns(rows).flatMap { run ->
                        val state = AgentFoldState.of(Kernel.platform.storage, foldServer(run.first().item))
                        val open = state.open
                        foldedRows(
                            listOf(group to run),
                            key = { c -> c.session.ref },
                            agentsOf = agentsOfCard,
                            open = { id -> id in open },
                            searching = typed,
                        ).single().second
                    }
                }
                // What each group's heading counts: its rows as the host gives them, those under another one included,
                // whether shut under their starter or not, except an isolated session that has stopped going on while its
                // starter's own row is in the same group (under it or not: a folded group's rows put nothing under
                // another, and it must count the same folded as open). A search counts every row it found.
                val counts = familyRows.associate { (group, rows) ->
                    group to if (typed) rows.size else {
                        val here = rows.mapTo(HashSet()) { it.item.key }
                        rows.count { r -> !starterInGroup(r, here) || !agentsOfCard(r.item).done }
                    }
                }
                // Fetching: each open row with agents, shown, loads them while its server's link is open; again when
                // its running count changes or the link opens again.
                for ((group, rows) in groups) {
                    if (group.key in folds) continue
                    for (fr in rows) {
                        if (!fr.open || fr.agentCount <= 0) continue
                        val c = fr.row.item
                        val linkOpen = c.live && c.hub.reach.condition == ReachState.Open
                        key(c.key) {
                            LaunchedEffect(c.session.busyWorkerCount, linkOpen) {
                                if (linkOpen) fetched.load(c.hub, c.session.ref)
                            }
                        }
                    }
                }
                val topPad = contentTop + (if (searchShows) 52.dp else 0.dp)
                val chipWords = filterChipWords(filter, project, everywhere)
                val opener = LocalLauncher.current
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().hazeSource(LocalFrost.current, zIndex = Layer.BODY, key = HOME_ORIGIN),
                    contentPadding = PaddingValues(top = topPad, bottom = navBottom + 84.dp),
                    verticalArrangement = Arrangement.spacedBy(ITEM_GAP),
                ) {
                    if (narrowing) item(key = "filter") {
                        FilterChip(
                            chipWords, filter.on, waitingEverywhere - waiting, clear,
                            Modifier.animateItem().screenSides().padding(top = 12.dp, bottom = 8.dp),
                        )
                    }
                    if (offlineShown) item(key = "offline") {
                        UnreachableCard(hub, Modifier.animateItem().screenSides().padding(bottom = 6.dp))
                    }
                    if (typed && (searching || partial)) item(key = "search-note") {
                        HomeNote(
                            stringResource(if (searching) R.string.history_searching else R.string.history_partial),
                            Modifier.animateItem().screenSides(),
                        )
                    }
                    if (typed && cards.isEmpty() && !searching) item(key = "search-none") {
                        HomeNote(stringResource(R.string.home_no_match), Modifier.animateItem().screenSides().padding(vertical = 10.dp))
                    }
                    if (accountShown && !typed) item(key = IDENTITY_CARD) {
                        IdentityCard(hub, onOpen, onNewSession, Modifier.animateItem().screenSides().padding(bottom = 6.dp))
                    }
                    if (!typed) for (h in expiryHubs) item(key = loginExpiryCard(h)) {
                        LoginExpiryNotice(
                            h, expiryNow, onSignIn = { signInFor = h },
                            modifier = Modifier.animateItem().screenSides().padding(bottom = 6.dp),
                        )
                    }
                    if (!typed) for (h in statusHubs) item(key = claudeStatusCard(h)) {
                        ClaudeStatusNotice(h, Modifier.animateItem().screenSides().padding(bottom = 6.dp))
                    }
                    if (removedShown && !typed) item(key = DROPPED_CARD) {
                        RemovedBackendCard(removed, onOpen, Modifier.animateItem().screenSides().padding(bottom = 6.dp))
                    }
                    if (!typed) for (w in orphaned) item(key = "gone:" + w.pendingId) {
                        LostPromptCard(hub, w, onOpen, Modifier.animateItem().screenSides().padding(bottom = 6.dp))
                    }
                    if (!typed) for (t in troubled) item(key = "provider:" + t.backend.ref) {
                        BackendCard(t, Modifier.animateItem().screenSides().padding(bottom = 6.dp))
                    }
                    if (outdated.isNotEmpty() && !typed) item(key = OUTDATED_CARD) {
                        OutdatedJobsCard(hub, outdated, Modifier.animateItem().screenSides().padding(bottom = 6.dp))
                    }
                    if (tipsShown && !typed) item(key = TIPS_CARD) {
                        TipsNoteCard(Modifier.animateItem().screenSides().padding(bottom = 6.dp))
                    }
                    if (project != null && !typed && browsePath != null) item(key = "browse") {
                        Row(Modifier.animateItem().screenSides().padding(bottom = 4.dp)) {
                            Button(
                                stringResource(R.string.explore_documents),
                                onClick = { opener.documents(browsePath, project) },
                                glyph = Mark.Directory,
                            )
                        }
                    }
                    if (nothing && project == null && !typed && !outOfStep) item(key = "empty") {
                        BlankCard(hub, onHistory = { tab = Pane.Past }, modifier = Modifier.animateItem().screenSides())
                    }
                    if (!nothing && narrowing && cards.isEmpty() && !typed) item(key = "filter-none") {
                        Column(Modifier.animateItem().screenSides().padding(vertical = 10.dp)) {
                            HomeNote(stringResource(R.string.filter_none))
                            Spacer(Modifier.height(10.dp))
                            Button(stringResource(R.string.filter_clear), onClick = clear)
                        }
                    }
                    for ((group, rows) in groups) {
                        val folded = group.key in folds
                        item(key = group.key) {
                            GroupHeading(
                                group, counts[group] ?: rows.size, Modifier.animateItem(), folded = folded,
                                onToggle = { HomeFoldPref.toggle(context, view, group.key) },
                            )
                        }
                        if (folded) continue
                        // A starter's own agents come after the sessions under it; each of those has its own after it.
                        var trailing: Pair<FoldedRow<HomeCard<Station>>, Dp>? = null
                        fun agentItems(fr: FoldedRow<HomeCard<Station>>, indent: Dp) {
                            val c = fr.row.item
                            for (a in fr.agents) item(key = "agent:" + c.key + ":" + a.ref) {
                                AgentFoldRow(
                                    a, now, onOpen = { openingAgent(c, a) },
                                    modifier = Modifier.animateItem().screenSides(), indent = indent,
                                )
                            }
                        }
                        for (fr in rows) {
                            if (!fr.row.under) {
                                trailing?.let { (t, indent) -> agentItems(t, indent) }
                                trailing = null
                            }
                            val c = fr.row.item
                            item(key = c.key) {
                                CardItem(
                                    fr.row, look, now, typed,
                                    hit = if (typed) hitsOf(c)?.of(c.session.ref) else null,
                                    codex = c.session.codex && (if (everywhere != null) c.hub.bothEngines else bothAgentsHere),
                                    defaultModel = if (c.session.codex) codexNames[c.hub] else claudeNames[c.hub],
                                    onOpen = { opening(c) },
                                    foldMark = if (!fr.folds) null else {
                                        {
                                            AgentsMark(fr.count, fr.open, onToggle = {
                                                AgentFoldState.of(Kernel.platform.storage, foldServer(c)).toggle(c.session.ref)
                                            })
                                        }
                                    },
                                )
                            }
                            if (fr.row.under) agentItems(fr, 32.dp) else trailing = fr to 16.dp
                        }
                        trailing?.let { (t, indent) -> agentItems(t, indent) }
                    }
                }
            }
            Pane.Past -> {
                if (everywhere != null) AllHistoryTab(everywhere, contentTop, navBottom, now)
                else PastTab(hub, contentTop, navBottom, now, onOpen)
            }
            Pane.Options -> settings(contentTop)
        }

        FrostedHead(LocalFrost.current, HOME_ORIGIN, Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                HomeBar(
                    look = look,
                    tab = tab,
                    hub = hub,
                    servers = servers,
                    everywhere = everywhere,
                    filterOn = filter.on,
                    sort = sort,
                    searchOpen = searchOpen,
                    oneLine = LocalConfiguration.current.screenWidthDp >= ONE_LINE_WIDTH_DP,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = statusTop + 10.dp, bottom = if (searchShows) 8.dp else 20.dp)
                        .onSizeChanged { barHeight = with(density) { it.height.toDp() } + statusTop + 30.dp },
                    onMark = onMark,
                    onUsage = { usageSheet = true },
                    onFilter = { filterSheet = true },
                    onSort = { sortSheet = true },
                    onSearch = { if (searchOpen) closeSearch() else searchOpen = true },
                    onNewSession = newSession,
                    onSwitcher = { if (servers != null) switcher = true },
                )
                if (searchShows) HomeSearchBox(words, { words = it }, closeSearch)
            }
        }
        FrostedFoot(
            LocalFrost.current, HOME_ORIGIN,
            Modifier.fillMaxWidth().align(Alignment.BottomCenter),
            fade = 14.dp,
        ) {
            BottomTabs(tab, settingsDot = settingsDot, onSelect = { tab = it })
        }
    }

    // ── The sheets ──
    if (filterSheet && tab == Pane.Chats) {
        val listed = parts?.flatMap { AllHome.homeSessions(it.sessions) } ?: all
        val agents = (parts?.any { it.hub.bothEngines } ?: hub.bothEngines) || listed.any { it.codex }
        HomeFilterSheet(
            filter = filter,
            onChange = { f -> HomeFilterPref.set(context, if (everywhere == null) f.copy(server = keptFilter.server) else f) },
            onClear = clear,
            projects = HomeFilter.projects(listed, filter.project),
            agents = agents,
            servers = everywhere?.servers?.map { it.first.id to it.first.name },
            onDismiss = { filterSheet = false },
        )
    }
    if (sortSheet && tab == Pane.Chats) {
        HomeSortSheet(sort, HomeSort.offered(everywhere != null), onPick = { HomeSortPref.set(context, it) }, onDismiss = { sortSheet = false })
    }
    if (usageSheet && tab == Pane.Chats) {
        val slots = if (parts != null) AllUsage.all(parts, { it.claude }, { it.codex }) else AllUsage.of(hub, hub.claude, hub.codex)
        UsagePopup(slots, onDismiss = { usageSheet = false })
    }
    if (switcher && servers != null) {
        ServerSwitcher(servers.servers, servers.onSwitch, servers.onPair, onDismiss = { switcher = false }, all = servers.all, onAll = servers.onAll)
    }
    if (picker && everywhere != null) {
        ServerPicker(AllHome.picks(everywhere.servers.map { it.first }), everywhere.onNewSession, onDismiss = { picker = false })
    }
    signInFor?.let { h -> SignInSheet(h, onDismiss = { signInFor = null }) }
}

// ─── The list's pieces ──────────────────────────────────────────────────────

/** A quiet line in the list: small, dim, said politely when it changes. */
@Composable
private fun HomeNote(text: String, modifier: Modifier = Modifier) {
    Prose(text, modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = Lettering.fine, color = Hue.textDim)
}

/** One card in the list (its row: under its starter or not), with its ask, swipes, menu and read state. */
@Composable
private fun LazyItemScope.CardItem(
    row: FamilyRow<HomeCard<Station>>,
    look: ConsoleLook,
    now: Long,
    typed: Boolean,
    hit: TextHit?,
    codex: Boolean,
    defaultModel: String?,
    onOpen: () -> Unit,
    foldMark: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val toast = LocalFlash.current
    val appScope = LocalLifeScope.current
    val c = row.item
    val s = c.session
    val h = c.hub
    // What the card does goes by its session's own group, not the heading it's drawn under.
    val group = homeGroup(s)
    val approval = h.approval(s.ref)
    val ask = remember(approval, s, c.offline) { if (c.offline) null else CardAsk.of(approval, s) }
    val serverKey = ReadState.server(h)
    val unread = group == HomeGroup.Completed && serverKey != null &&
        ReadState.unread(ReadState.of(context.storage, serverKey), s)
    val swipes by CardSwipePref.state(context)
    val left = if (c.offline) null else CardSwipe.of(swipes.left, group, s, unread)
    val right = if (c.offline) null else CardSwipe.of(swipes.right, group, s, unread)
    var menuPage by rememberSaveable(c.key) { mutableStateOf<String?>(null) }
    val scramble = remember(c.key) { h.takeReveal(s) }
    val onSwipe: (CardSwipe) -> Unit = { swipe ->
        when (swipe) {
            CardSwipe.Open -> onOpen()
            CardSwipe.Stop -> appScope.launch {
                h.stopSession(s.ref).onFailure { e ->
                    toast(e.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.err_stop_session))
                }
            }
            CardSwipe.Delete -> menuPage = MenuPage.Delete.name
            CardSwipe.Rename -> menuPage = MenuPage.Rename.name
            CardSwipe.Restart -> menuPage = MenuPage.Restart.name
            CardSwipe.MarkRead -> if (serverKey != null) ReadState.mark(context.storage, serverKey, s.ref, s.touchedTime)
        }
    }
    val modifier = Modifier
        .screenSides()
        .animateItem()
        .familyJoin(row, look, ITEM_GAP)
        .then(cardSwipe(left, right, onSwipe))
        .then(if (c.offline) Modifier.alpha(OFFLINE_ALPHA) else Modifier)
    val menu: (@Composable (onDismiss: () -> Unit) -> Unit)? =
        if (!c.offline && MenuOffer.of(s).any) { dismiss -> SessionMenu(h, s, dismiss) } else null
    ChatCard(
        s, now,
        scramble = scramble,
        onClick = onOpen,
        modifier = modifier,
        block = s.stopNow(h.identity, h.backends, now),
        waiting = h.pendingCount(s.ref),
        held = h.heldCount(s.ref),
        codex = codex,
        ask = ask,
        onAnswer = { id, answer ->
            val a = ask
            if (a is CardAsk.Terminal && a.id == id) {
                h.pickInDialog(s.ref, id, if (answer == Ruling.Grant) a.ask.allow else a.ask.deny).isSuccess
            } else {
                h.answerApproval(id, answer)
            }
        },
        menu = menu,
        completed = group == HomeGroup.Completed,
        unread = unread,
        hit = if (typed) hit else null,
        server = c.name,
        offline = c.offline,
        place = c.name ?: h.computer.name.takeIf { it.isNotBlank() },
        defaultModel = defaultModel,
        stateTag = false,
        starter = row.starterName,
        under = row.under,
        foldMark = foldMark,
    )
    menuPage?.let { page ->
        SessionMenu(h, s, onDismiss = { menuPage = null }, start = MenuPage.valueOf(page))
    }
}

/** [r]'s session was started by one whose own row is among [keys] (a group's rows' card keys, on [r]'s own server). */
private fun starterInGroup(r: FamilyRow<HomeCard<Station>>, keys: Set<String>): Boolean =
    r.under || r.starter?.let { AllHome.key(r.item.server, it.ref) in keys } == true

/** [rows] cut into runs: each row that isn't under another, with the rows right under it. */
private fun <T> familyRuns(rows: List<FamilyRow<T>>): List<List<FamilyRow<T>>> {
    val runs = mutableListOf<MutableList<FamilyRow<T>>>()
    for (r in rows) if (r.under && runs.isNotEmpty()) runs.last() += r else runs += mutableListOf(r)
    return runs
}

/** What the filter chip says: the project alone without the home filter, else "Showing: …" with the pieces and the project. */
@Composable
private fun filterChipWords(filter: HomeFilter, project: String?, everywhere: Everywhere?): String {
    if (!filter.on) return project.orEmpty()
    val groupWords = HomeGroup.entries.associateWith { filterGroupWord(it) }
    val agentWords = FilterAgent.entries.associateWith { filterAgentWord(it) }
    val names = everywhere?.servers?.associate { it.first.id to it.first.name }.orEmpty()
    val pieces = filter.pieces({ groupWords.getValue(it) }, { agentWords.getValue(it) }, { names[it] }) + listOfNotNull(project)
    return stringResource(R.string.filter_showing, pieces.joinToString(" · "))
}

/** The chip over the list that says what's filtered, with Clear, and how many need the owner where it hides them. */
@Composable
private fun FilterChip(words: String, homeFilter: Boolean, elsewhere: Int, onClear: () -> Unit, modifier: Modifier = Modifier) {
    val view = LocalView.current
    val clearTap: () -> Unit = {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        onClear()
    }
    val said = if (homeFilter) words else stringResource(R.string.reader_narrow_displaying, words)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Button(
            words, onClick = clearTap, glyph = Mark.Close,
            modifier = Modifier.weight(1f, fill = false).semantics { contentDescription = said },
        )
        if (elsewhere > 0) {
            Spacer(Modifier.width(12.dp))
            val label = Lettering.caption
            Prose(
                pluralStringResource(
                    if (homeFilter) R.plurals.filter_waiting_hidden else R.plurals.narrow_pending_elsewhere,
                    elsewhere, elsewhere,
                ),
                Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.reader_narrow_clear),
                        onClick = onClear,
                    )
                    .padding(vertical = 14.dp),
                style = label.copy(letterSpacing = label.letterSpacing * 0.5f),
                color = Hue.caution,
            )
        }
    }
}

/** The search box under the bar; it asks for the keyboard once it appears. */
@Composable
private fun HomeSearchBox(words: String, onChange: (String) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    FindBox(
        words, onChange,
        placeholder = stringResource(R.string.home_search),
        modifier = Modifier.screenSides().padding(bottom = 28.dp).focusRequester(focus),
        onClose = onClose,
        closeLabel = stringResource(R.string.home_search_close),
    )
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

// ─── The top bar ────────────────────────────────────────────────────────────

/** The bar: the mark, the square keys of the tab and the server key. */
@Composable
private fun HomeBar(
    look: ConsoleLook,
    tab: Pane,
    hub: Station,
    servers: ServerChoice?,
    everywhere: Everywhere?,
    filterOn: Boolean,
    sort: HomeSort,
    searchOpen: Boolean,
    oneLine: Boolean,
    modifier: Modifier,
    onMark: () -> Unit,
    onUsage: () -> Unit,
    onFilter: () -> Unit,
    onSort: () -> Unit,
    onSearch: () -> Unit,
    onNewSession: () -> Unit,
    onSwitcher: () -> Unit,
) {
    val keys = mutableListOf<@Composable () -> Unit>()
    if (tab == Pane.Chats) {
        keys += { SquareKey(stringResource(R.string.allowance), Mark.Usage, look, onUsage) }
        keys += {
            SquareKey(
                stringResource(if (filterOn) R.string.filter_button_on else R.string.filter_title), Mark.Filter, look, onFilter,
                lit = filterOn, dot = filterOn, clickLabel = stringResource(R.string.filter_title),
            )
        }
        keys += {
            val label = if (sort.changed) stringResource(R.string.sort_button_on, sortWord(sort)) else stringResource(R.string.sort_title)
            SquareKey(
                label, Mark.Sort, look, onSort,
                lit = sort.changed, dot = sort.changed, clickLabel = stringResource(R.string.sort_title),
            )
        }
        keys += {
            SquareKey(
                stringResource(if (searchOpen) R.string.home_search_close else R.string.home_search), Mark.Magnifier, look, onSearch,
                lit = searchOpen,
            )
        }
        keys += { SquareKey(stringResource(R.string.fresh_chat), Mark.Add, look, onNewSession, tint = look.live) }
    }
    if (tab != Pane.Options) keys += { ServerKey(look, hub, servers, everywhere, onSwitcher) }
    ConsoleBar(look = look, lead = { HomeMark(onMark) }, keys = keys, oneLine = oneLine, modifier = modifier)
}

/** A square key: a 14 dp glyph; a tap ticks, then acts. */
@Composable
private fun SquareKey(
    label: String,
    glyph: Mark,
    look: ConsoleLook,
    onClick: () -> Unit,
    lit: Boolean = false,
    dot: Boolean = false,
    clickLabel: String? = null,
    tint: Color? = null,
) {
    val view = LocalView.current
    ConsoleKey(
        label,
        onClick = {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onClick()
        },
        look = look,
        lit = if (lit) look.live else null,
        dot = if (dot) look.live else null,
        clickLabel = clickLabel,
        small = true,
    ) { keyTint ->
        Emblem(glyph, size = 14.dp, color = tint ?: keyTint, stroke = 1.4.dp)
    }
}

/** The server key: a tap opens the switcher; with several servers a hold steps to the next. */
@Composable
private fun ServerKey(look: ConsoleLook, hub: Station, servers: ServerChoice?, everywhere: Everywhere?, onSwitcher: () -> Unit) {
    val haptics = rememberHaptics()
    val onLongClick: (() -> Unit)? = if (servers != null && servers.several) {
        {
            haptics.longPress()
            servers.onNext()
        }
    } else null
    ConsoleKey(
        stringResource(R.string.servers_chip_label),
        onClick = onSwitcher,
        look = look,
        wide = true,
        small = true,
        onLongClick = onLongClick,
        longClickLabel = stringResource(R.string.servers_next_label),
    ) {
        if (everywhere != null) {
            val states = everywhere.servers.map { it.first.state }
            val down = Servers.notLinked(states)
            ReachChip(
                Servers.worst(states),
                name = stringResource(R.string.servers_all_chip),
                named = true,
                said = if (down > 0) pluralStringResource(R.plurals.servers_all_said_down, down, down)
                else stringResource(R.string.servers_all_said),
                glass = false,
            )
        } else {
            ReachChip(
                hub.reach.condition,
                name = hub.computer.name,
                battery = hub.computer.power,
                via = hub.computer.over,
                named = servers?.several == true,
                elsewhere = servers?.elsewhere ?: 0,
                glass = false,
                routeMark = false,
                problem = hub.reach.issue,
            )
        }
    }
}

// ─── The usage pop-up ───────────────────────────────────────────────────────

/** The usage pop-up: each slot's section at the countdown's clock, in the phone's clock style. */
@Composable
private fun UsagePopup(slots: List<UsageSlot<Station>>, onDismiss: () -> Unit) {
    val now = rememberTimeLeftNow()
    val style = SharedUi.platform.clock.style()
    val clock = remember(style) { usageClock(style) }
    val resources = LocalContext.current.resources
    val sections = slots.mapNotNull { usageSection(it, now, resources, clock) }
    UsageSheetBody(sections, now, clock, onDismiss)
}
