// Modified by Leonardo Merza, 2026. See NOTICE.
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
import com.prudnikweb.hypernova.data.Ruling
import com.prudnikweb.hypernova.data.Callout
import com.prudnikweb.hypernova.ui.components.CalloutStore
import androidx.activity.compose.BackHandler
import com.prudnikweb.hypernova.ui.components.BlurredBottom
import com.prudnikweb.hypernova.ui.components.BlurredTop
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ConnectionChip
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import android.view.HapticFeedbackConstants
import com.prudnikweb.hypernova.data.HomeFolds
import com.prudnikweb.hypernova.ui.components.HomeMark
import com.prudnikweb.hypernova.data.HomeSearch
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.ui.link.VersionGap
import com.prudnikweb.hypernova.ui.LocalAppScope
import com.prudnikweb.hypernova.ui.components.LocalAttentionFrom
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.components.LocalHaze
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.LocalToast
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
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.components.Z
import com.prudnikweb.hypernova.ui.theme.atlasConsoleLook
import com.prudnikweb.hypernova.data.bothEngines
import com.prudnikweb.hypernova.data.hasClaude
import dev.chrisbanes.haze.hazeSource
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.ui.fx.rememberCountdownNow
import com.prudnikweb.hypernova.data.rememberFullText
import com.prudnikweb.hypernova.ui.platform.rememberHaptics
import com.prudnikweb.hypernova.ui.components.screenSides
import com.prudnikweb.hypernova.data.storage
import androidx.compose.ui.res.stringResource

/** Home's bottom bar's tabs. */
enum class Tab { Sessions, History, Settings }

/** Home's tab, kept across the switcher and the screen being rebuilt (saveable), starting on Sessions. */
@Composable
fun rememberHomeTab(): MutableState<Tab> = rememberSaveable { mutableStateOf(Tab.Sessions) }

/** The key of Home's list as the source the blurred bars blur (the History tab and Settings use it too). */
const val HOME_SOURCE = "home"

/** "All servers": every paired server with its hub, in the order paired; [pickedName] the one picked last; where a card opens and a new session goes. */
class Everywhere(
    val servers: List<Pair<ServerStatus, Station>>,
    val pickedName: String,
    val onOpen: (server: String, id: String) -> Unit,
    val onNewSession: (server: String) -> Unit,
)

/** Where the account notice sits in Home's list: after the filter chip's item and the offline notice's, when they're there. */
internal fun homeHeadIndex(filter: Boolean, offline: Boolean): Int = (if (filter) 1 else 0) + (if (offline) 1 else 0)

/** The narrowest phone width on which the top bar keeps to one line. */
private const val ONE_LINE_WIDTH_DP = 378

/** How often the clock moves by itself. */
private const val CLOCK_STEP_MS = 30_000L

/** How long after the first Back on Sessions the next one goes through. */
private const val BACK_AGAIN_MS = 2_000L

@Composable
fun HomeScreen(
    hub: Station,
    project: String?,
    onClearProject: () -> Unit,
    onOpen: (String) -> Unit,
    onNewSession: () -> Unit,
    settings: @Composable (top: Dp) -> Unit,
    toAccount: MutableState<Boolean>? = null,
    servers: ServerChoice? = null,
    everywhere: Everywhere? = null,
    tabState: MutableState<Tab> = rememberSaveable { mutableStateOf(Tab.Sessions) },
    toTop: MutableState<Boolean> = remember { mutableStateOf(false) },
    settingsDot: Boolean = false,
) {
    val context = LocalContext.current
    val toast = LocalToast.current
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
    LaunchedEffect(tab) { if (tab != Tab.Sessions) closeSearch() }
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
    BackHandler(enabled = tab != Tab.Sessions || searchOpen || !backArmed) {
        when {
            tab != Tab.Sessions -> tab = Tab.Sessions
            searchOpen -> closeSearch()
            else -> {
                toast(context.getString(R.string.home_back_again))
                backArmed = true
            }
        }
    }

    // ── Settings asked for elsewhere ──
    val jumpAsked = SettingsLink.asked
    LaunchedEffect(jumpAsked) { if (SettingsLink.wanted() != null) tab = Tab.Settings }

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
        CalloutStore.show("offline", offlineAttention(hub.reach)) != Callout.Display.Blank)
    val accountShown = hub.hasClaude && accountCardShown(hub.identity, now) &&
        CalloutStore.show(ACCOUNT_CARD, accountAttention(hub.identity, now)) != Callout.Display.Blank
    val removed = remember(hub.backends, all) { removedProviderSessions(hub.backends, all) }
    val removedShown = removed.isNotEmpty() &&
        CalloutStore.show(REMOVED_CARD, removed.size.toString()) != Callout.Display.Blank
    val gone = CalloutStore.gone
    val troubled = remember(hub.backends, hub.chats, gone) {
        troubledProviders(hub.backends, hub.chats).filter { t ->
            val st = t.provider.standing ?: return@filter true
            CalloutStore.show("provider:" + t.provider.ref, providerAttention(st)) != Callout.Display.Blank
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

    // ── The mark and toTop ──
    val onMark: () -> Unit = {
        toTop.value = true
        tab = Tab.Sessions
    }
    LaunchedEffect(toTop.value, tab) {
        if (toTop.value && tab == Tab.Sessions) {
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
    val latestHead by rememberUpdatedState(homeHeadIndex(narrowing, offlineShown))
    val accountOffset = with(density) { (statusTop + 72.dp).roundToPx() }
    if (toAccount != null) {
        LaunchedEffect(toAccount) {
            snapshotFlow { toAccount.value }.collectLatest { asked ->
                if (!asked) return@collectLatest
                toAccount.value = false
                val stale = latestTab != Tab.Sessions || latestTyped
                tab = Tab.Sessions
                closeSearch()
                if (!accountCardShown(latestAccount, latestNow)) return@collectLatest
                CalloutStore.undo(ACCOUNT_CARD)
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
    val searchShows = tab == Tab.Sessions && searchOpen
    // Where every tab's content starts: the bottom of the room kept for the bar (the Sessions list adds the search's 52 dp).
    val contentTop = maxOf(barHeight, statusTop + 80.dp)
    val look = atlasConsoleLook()

    Box(Modifier.fillMaxSize()) {
        when (tab) {
            Tab.Sessions -> CompositionLocalProvider(LocalAttentionFrom provides everywhere?.pickedName) {
                val view = if (everywhere != null) HomeFolds.ALL else ReadState.server(hub) ?: HomeFolds.ONE
                val folds = HomeFoldPref.folded(context, view)
                val groups = if (everywhere != null) AllHome.groups(cards, sort)
                else homeGroupsOf(cards, { it.session }, sort = sort)
                val topPad = contentTop + (if (searchShows) 52.dp else 0.dp)
                val chipWords = filterChipWords(filter, project, everywhere)
                val opener = LocalOpener.current
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().hazeSource(LocalHaze.current, zIndex = Z.CONTENT, key = HOME_SOURCE),
                    contentPadding = PaddingValues(top = topPad, bottom = navBottom + 84.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (narrowing) item(key = "filter") {
                        FilterChip(
                            chipWords, filter.on, waitingEverywhere - waiting, clear,
                            Modifier.animateItem().screenSides().padding(top = 12.dp, bottom = 8.dp),
                        )
                    }
                    if (offlineShown) item(key = "offline") {
                        OfflineCard(hub, Modifier.animateItem().screenSides().padding(bottom = 6.dp))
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
                    if (accountShown && !typed) item(key = ACCOUNT_CARD) {
                        AccountCard(hub, onOpen, onNewSession, Modifier.animateItem().screenSides().padding(bottom = 6.dp))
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
                    if (removedShown && !typed) item(key = REMOVED_CARD) {
                        RemovedProviderCard(removed, onOpen, Modifier.animateItem().screenSides().padding(bottom = 6.dp))
                    }
                    if (!typed) for (w in orphaned) item(key = "gone:" + w.pendingId) {
                        GonePromptCard(hub, w, onOpen, Modifier.animateItem().screenSides().padding(bottom = 6.dp))
                    }
                    if (!typed) for (t in troubled) item(key = "provider:" + t.provider.ref) {
                        ProviderCard(t, Modifier.animateItem().screenSides().padding(bottom = 6.dp))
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
                                stringResource(R.string.browse_files),
                                onClick = { opener.files(browsePath, project) },
                                glyph = Glyph.Folder,
                            )
                        }
                    }
                    if (nothing && project == null && !typed && !outOfStep) item(key = "empty") {
                        EmptyCard(hub, onHistory = { tab = Tab.History }, modifier = Modifier.animateItem().screenSides())
                    }
                    if (!nothing && narrowing && cards.isEmpty() && !typed) item(key = "filter-none") {
                        Column(Modifier.animateItem().screenSides().padding(vertical = 10.dp)) {
                            HomeNote(stringResource(R.string.filter_none))
                            Spacer(Modifier.height(10.dp))
                            Button(stringResource(R.string.filter_clear), onClick = clear)
                        }
                    }
                    for ((group, inGroup) in groups) {
                        val folded = group.key in folds
                        item(key = group.key) {
                            GroupHeading(
                                group, inGroup.size, Modifier.animateItem(), folded = folded,
                                onToggle = { HomeFoldPref.toggle(context, view, group.key) },
                            )
                        }
                        if (!folded) for (c in inGroup) item(key = c.key) {
                            CardItem(
                                c, group, now, typed,
                                hit = if (typed) hitsOf(c)?.of(c.session.ref) else null,
                                codex = c.session.codex && (if (everywhere != null) c.hub.bothEngines else bothAgentsHere),
                                defaultModel = if (c.session.codex) codexNames[c.hub] else claudeNames[c.hub],
                                onOpen = { opening(c) },
                            )
                        }
                    }
                }
            }
            Tab.History -> {
                if (everywhere != null) AllHistoryTab(everywhere, contentTop, navBottom, now)
                else HistoryTab(hub, contentTop, navBottom, now, onOpen)
            }
            Tab.Settings -> settings(contentTop)
        }

        BlurredTop(LocalHaze.current, HOME_SOURCE, Modifier.fillMaxWidth()) {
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
        BlurredBottom(
            LocalHaze.current, HOME_SOURCE,
            Modifier.fillMaxWidth().align(Alignment.BottomCenter),
            fade = 14.dp,
        ) {
            BottomTabs(tab, settingsDot = settingsDot, onSelect = { tab = it })
        }
    }

    // ── The sheets ──
    if (filterSheet && tab == Tab.Sessions) {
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
    if (sortSheet && tab == Tab.Sessions) {
        HomeSortSheet(sort, HomeSort.offered(everywhere != null), onPick = { HomeSortPref.set(context, it) }, onDismiss = { sortSheet = false })
    }
    if (usageSheet && tab == Tab.Sessions) {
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
    HText(text, modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = Type.small, color = HN.inkDim)
}

/** One card in the list, with its ask, swipes, menu and read state. */
@Composable
private fun LazyItemScope.CardItem(
    c: HomeCard<Station>,
    group: HomeGroup,
    now: Long,
    typed: Boolean,
    hit: TextHit?,
    codex: Boolean,
    defaultModel: String?,
    onOpen: () -> Unit,
) {
    val context = LocalContext.current
    val toast = LocalToast.current
    val appScope = LocalAppScope.current
    val s = c.session
    val h = c.hub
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
        .then(cardSwipe(left, right, onSwipe))
        .then(if (c.offline) Modifier.alpha(OFFLINE_ALPHA) else Modifier)
    val menu: (@Composable (onDismiss: () -> Unit) -> Unit)? =
        if (!c.offline && MenuOffer.of(s).any) { dismiss -> SessionMenu(h, s, dismiss) } else null
    SessionCard(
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
    )
    menuPage?.let { page ->
        SessionMenu(h, s, onDismiss = { menuPage = null }, start = MenuPage.valueOf(page))
    }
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
    val said = if (homeFilter) words else stringResource(R.string.a11y_filter_showing, words)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Button(
            words, onClick = clearTap, glyph = Glyph.Cross,
            modifier = Modifier.weight(1f, fill = false).semantics { contentDescription = said },
        )
        if (elsewhere > 0) {
            Spacer(Modifier.width(12.dp))
            val label = Type.label
            HText(
                pluralStringResource(
                    if (homeFilter) R.plurals.filter_waiting_hidden else R.plurals.filter_waiting_elsewhere,
                    elsewhere, elsewhere,
                ),
                Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.a11y_filter_clear),
                        onClick = onClear,
                    )
                    .padding(vertical = 14.dp),
                style = label.copy(letterSpacing = label.letterSpacing * 0.5f),
                color = HN.amber,
            )
        }
    }
}

/** The search box under the bar; it asks for the keyboard once it appears. */
@Composable
private fun HomeSearchBox(words: String, onChange: (String) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    SearchField(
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
    tab: Tab,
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
    if (tab == Tab.Sessions) {
        keys += { SquareKey(stringResource(R.string.usage), Glyph.Usage, look, onUsage) }
        keys += {
            SquareKey(
                stringResource(if (filterOn) R.string.filter_button_on else R.string.filter_title), Glyph.Filter, look, onFilter,
                lit = filterOn, dot = filterOn, clickLabel = stringResource(R.string.filter_title),
            )
        }
        keys += {
            val label = if (sort.changed) stringResource(R.string.sort_button_on, sortWord(sort)) else stringResource(R.string.sort_title)
            SquareKey(
                label, Glyph.Sort, look, onSort,
                lit = sort.changed, dot = sort.changed, clickLabel = stringResource(R.string.sort_title),
            )
        }
        keys += {
            SquareKey(
                stringResource(if (searchOpen) R.string.home_search_close else R.string.home_search), Glyph.Search, look, onSearch,
                lit = searchOpen,
            )
        }
        keys += { SquareKey(stringResource(R.string.new_session), Glyph.Plus, look, onNewSession, tint = look.live) }
    }
    if (tab != Tab.Settings) keys += { ServerKey(look, hub, servers, everywhere, onSwitcher) }
    ConsoleBar(look = look, lead = { HomeMark(onMark) }, keys = keys, oneLine = oneLine, modifier = modifier)
}

/** A square key: a 14 dp glyph; a tap ticks, then acts. */
@Composable
private fun SquareKey(
    label: String,
    glyph: Glyph,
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
        Icon(glyph, size = 14.dp, color = tint ?: keyTint, stroke = 1.4.dp)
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
            ConnectionChip(
                Servers.worst(states),
                name = stringResource(R.string.servers_all_chip),
                named = true,
                said = if (down > 0) pluralStringResource(R.plurals.servers_all_said_down, down, down)
                else stringResource(R.string.servers_all_said),
                glass = false,
            )
        } else {
            ConnectionChip(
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
    val now = rememberCountdownNow()
    val style = SharedUi.platform.clock.style()
    val clock = remember(style) { usageClock(style) }
    val resources = LocalContext.current.resources
    val sections = slots.mapNotNull { usageSection(it, now, resources, clock) }
    UsageSheetBody(sections, now, clock, onDismiss)
}
