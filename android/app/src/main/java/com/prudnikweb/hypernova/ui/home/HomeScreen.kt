// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.ui.theme.consoleCodeLook
import com.prudnikweb.hypernova.ui.components.screenSides
import com.prudnikweb.hypernova.ui.console.ConsoleAnswers
import com.prudnikweb.hypernova.ui.console.ConsoleBar
import com.prudnikweb.hypernova.ui.console.ConsoleButton
import com.prudnikweb.hypernova.ui.console.ConsoleCard
import com.prudnikweb.hypernova.ui.console.ConsoleCommand
import com.prudnikweb.hypernova.ui.console.ConsoleHeading
import com.prudnikweb.hypernova.ui.console.ConsoleKey
import com.prudnikweb.hypernova.ui.console.ConsoleLine
import com.prudnikweb.hypernova.ui.console.ConsolePair
import com.prudnikweb.hypernova.ui.console.ConsolePairs
import com.prudnikweb.hypernova.ui.console.ConsoleTitleLine
import com.prudnikweb.hypernova.data.ModelCatalog
import com.prudnikweb.hypernova.data.HomeFolds
import com.prudnikweb.hypernova.ui.console.strong
import com.prudnikweb.hypernova.ui.console.body
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.graphicsLayer
import com.prudnikweb.hypernova.ui.components.clipboardText
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Account
import com.prudnikweb.hypernova.data.Answer
import com.prudnikweb.hypernova.data.AccountWords
import com.prudnikweb.hypernova.data.Blocked
import com.prudnikweb.hypernova.data.OutdatedJobs
import com.prudnikweb.hypernova.data.Provider
import com.prudnikweb.hypernova.data.healthyOther
import com.prudnikweb.hypernova.data.openLink
import com.prudnikweb.hypernova.ui.LocalAppScope
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.ui.components.Field
import com.prudnikweb.hypernova.ui.components.LoadingLine
import com.prudnikweb.hypernova.data.FullText
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.rememberFullText
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.Finished
import com.prudnikweb.hypernova.data.ReadState
import com.prudnikweb.hypernova.data.AgentLead
import com.prudnikweb.hypernova.data.Usage
import com.prudnikweb.hypernova.data.bothAgents
import com.prudnikweb.hypernova.data.claudeAvailable
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.ui.components.Activity
import com.prudnikweb.hypernova.ui.components.AttentionAction
import com.prudnikweb.hypernova.ui.components.AttentionCard
import com.prudnikweb.hypernova.ui.components.AttentionStore
import com.prudnikweb.hypernova.data.Attention
import com.prudnikweb.hypernova.ui.components.BlurredBottom
import com.prudnikweb.hypernova.ui.components.BlurredTop
import com.prudnikweb.hypernova.ui.components.ConnectionChip
import com.prudnikweb.hypernova.ui.components.GlassCard
import com.prudnikweb.hypernova.ui.components.GlassSheet
import com.prudnikweb.hypernova.ui.components.glassChoice
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.components.LocalHaze
import com.prudnikweb.hypernova.ui.components.HomeMark
import com.prudnikweb.hypernova.ui.components.Pill
import com.prudnikweb.hypernova.ui.components.PillKind
import com.prudnikweb.hypernova.ui.components.Seam
import com.prudnikweb.hypernova.ui.components.StatusChip
import com.prudnikweb.hypernova.ui.components.Z
import com.prudnikweb.hypernova.ui.components.frostedGlass
import com.prudnikweb.hypernova.ui.components.FitRow
import com.prudnikweb.hypernova.ui.components.CountMark
import com.prudnikweb.hypernova.ui.components.EclipseMark
import com.prudnikweb.hypernova.ui.components.ModeTag
import com.prudnikweb.hypernova.ui.components.SessionStamp
import com.prudnikweb.hypernova.ui.components.sessionSaid
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.layout.size
import com.prudnikweb.hypernova.ui.fx.formatDuration
import com.prudnikweb.hypernova.ui.fx.rememberCountdownNow
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.usage.UsageClock
import com.prudnikweb.hypernova.ui.usage.UsagePanel
import com.prudnikweb.hypernova.ui.usage.UsageSection
import androidx.compose.foundation.clickable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.prudnikweb.hypernova.data.HomeSearch
import com.prudnikweb.hypernova.data.TextHit
import com.prudnikweb.hypernova.data.strings
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.data.problemText
import com.prudnikweb.hypernova.ui.components.Icon
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.ui.fx.rememberScrambled
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.theme.atlasConsoleLook
import com.prudnikweb.hypernova.ui.components.modeGlyph
import com.prudnikweb.hypernova.ui.console.ConsoleWhere
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first

/**
 * Home's bottom bar. Statistics isn't one of them: the mark in the top bar opens it, as a screen of its own.
 */
enum class Tab { Sessions, History, Settings }

/** Home's tab, kept across the switcher (owner, 2026-11-01: "the current page shouldn't be changed"). */
@Composable
fun rememberHomeTab(): MutableState<Tab> = rememberSaveable { mutableStateOf(Tab.Sessions) }

const val HOME_SOURCE = "home"

/**
 * Home's "All servers" (AllHome.kt): every paired computer with its hub, in the order paired, and
 * where a card's opening and a new session go. History lists them all too (AllHistory.kt), and the
 * usage cards are every computer's (AllUsage), and Statistics adds them all up (ui/activity). The
 * cards above the sessions stay the one picked last's ([pickedName], the hub Home is given).
 */
class Everywhere(
    val servers: List<Pair<com.prudnikweb.hypernova.data.ServerStatus, Hub>>,
    val pickedName: String,
    val onOpen: (server: String, id: String) -> Unit,
    val onNewSession: (server: String) -> Unit,
)

@Composable
fun HomeScreen(
    hub: Hub,
    /** The one project the list shows (from a launcher shortcut or Share, ui/App.kt), or null for everything. */
    project: String?,
    onClearProject: () -> Unit,
    onOpen: (String) -> Unit,
    onNewSession: () -> Unit,
    settings: @Composable (top: Dp) -> Unit,
    /** Set when an account banner is tapped: Home shows the account card, then clears it. */
    toAccount: MutableState<Boolean>? = null,
    /** The paired computers, for the chip's switcher (data/Servers.kt); null: the chip opens nothing. */
    servers: ServerChoice? = null,
    /** "All servers" chosen (two or more paired): the Sessions tab shows every computer's together. */
    everywhere: Everywhere? = null,
    /** The tab on screen; the app keeps it across computers ([rememberHomeTab]). */
    tabState: MutableState<Tab> = rememberSaveable { mutableStateOf(Tab.Sessions) },
    /** Set by the mark, here or on a screen over Home: Sessions at the top of its list, then Home clears it. */
    toTop: MutableState<Boolean> = remember { mutableStateOf(false) },
    /** An agent on a server Settings shows has a newer version waiting: the Settings tab's dot. */
    settingsDot: Boolean = false,
) {
    val haze = LocalHaze.current
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val screenH = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    var tab by tabState
    // The chip's switcher (ui/home/ServerSwitcher.kt) is open.
    var switching by rememberSaveable { mutableStateOf(false) }
    if (switching && servers != null) {
        ServerSwitcher(servers.servers, servers.onSwitch, servers.onPair, onDismiss = { switching = false }, all = servers.all, onAll = servers.onAll)
    }
    // New session from "All servers": which computer first (ServerPicker), then its New session sheet.
    var pickingServer by rememberSaveable { mutableStateOf(false) }
    if (pickingServer && everywhere != null) {
        ServerPicker(AllHome.picks(everywhere.servers.map { it.first }), everywhere.onNewSession, onDismiss = { pickingServer = false })
    }
    val newSession = if (everywhere != null) ({ pickingServer = true }) else onNewSession
    // Fork (owner, 2026-10-30): Back from History or Settings goes to Sessions; on
    // Sessions it closes the app only when pressed twice, the first press says so.
    BackHandler(enabled = tab != Tab.Sessions) { tab = Tab.Sessions }
    val backToast = LocalToast.current
    val backAgain = stringResource(R.string.home_back_again)
    var backArmed by remember { mutableStateOf(false) }
    LaunchedEffect(backArmed) { if (backArmed) { delay(2_000); backArmed = false } }
    BackHandler(enabled = tab == Tab.Sessions && !backArmed) { backArmed = true; backToast(backAgain) }
    // Searching Home's sessions (idea HM8): the lens in the top bar opens a field under it; Back or
    // its cross closes it and clears the words. Leaving Sessions closes it too.
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val closeSearch = { searchOpen = false; searchQuery = "" }
    BackHandler(enabled = tab == Tab.Sessions && searchOpen) { closeSearch() }
    LaunchedEffect(tab) { if (tab != Tab.Sessions) closeSearch() }
    val context = LocalContext.current
    val list = rememberLazyListState()
    // The mark (owner, 2026-11-03: "reset back to the home screen"): Sessions, at the top of its list, from any tab or
    // from Statistics. The server chosen, the filter and the sort stay; a search is gone, as on leaving the tab.
    // Waits for Sessions to be drawn: its list isn't laid out while another tab shows.
    if (toTop.value) LaunchedEffect(tab) {
        if (tab != Tab.Sessions) return@LaunchedEffect
        closeSearch()
        withFrameNanos { }
        list.scrollToItem(0)
        toTop.value = false
    }
    val goHome = {
        toTop.value = true
        tab = Tab.Sessions
    }
    // "2m ago" labels refresh on their own, not only when a session changes.
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(30_000); value = System.currentTimeMillis() }
    }
    val scope = rememberCoroutineScope()
    val account = hub.account
    val claudeHere = hub.claudeAvailable
    val density = LocalDensity.current
    // Ended sessions move to History; the home list is what's alive, and what a restart of the Mac
    // ended lately (nobody ended it): those stay here, to pick up where they left off. A conversation
    // that switched agents is its newest session; the one before it opens from there ("Continued from").
    val all = remember(hub.sessions) { AllHome.homeSessions(hub.sessions) }
    // Both agents in use (data/AgentLead.kt): Codex's sessions say CODEX. Never otherwise (where Codex
    // leads, every session is Codex's). Which usage cards show is usageSlots, below.
    val codexOn = hub.bothAgents
    val sessions = remember(all, project) { ofProject(all, project) }
    // Home's filter (HomeFilter.kt; owner, 2026-11-01): the sheet's states, agent, project and, with
    // All servers, server, kept on this phone. After the shortcut's project, before the search: a search looks
    // only among what it shows. Its server waits outside All servers (kept, not applied).
    val savedFilter = HomeFilterPref.state(context).value
    val homeFilter = savedFilter.forServers(everywhere?.servers?.map { it.first.id })
    val kept = remember(sessions, homeFilter) { homeFilter.apply(sessions) }
    // Home's sort (HomeSort.kt; owner, 2026-11-01): the order within each group, Name by default,
    // kept on this phone; Server only with All servers. Search results are sorted the same way.
    val homeSort = HomeSortPref.state(context).value.forServers(everywhere != null)
    val narrowBoth: (List<Session>) -> List<Session> = { list -> homeFilter.apply(ofProject(list, project)) }
    // What the search finds among them (HomeSearch, History's search shared): by title, project,
    // folder, last line and short id, and from 3 characters the words inside the conversations.
    // While words are typed the list is the matches in their groups; the cards above step aside.
    val typed = searchOpen && searchQuery.isNotBlank()
    val full = rememberFullText(hub, if (searchOpen && everywhere == null) searchQuery else "")
    val shown = remember(kept, typed, searchQuery, full.hits) { if (typed) HomeSearch.find(kept, searchQuery, full.hits) else kept }
    // "All servers" (AllHome.kt): each computer's sessions, filtered and searched on their own (each
    // asked for its full-text hits), then grouped together; each card goes to its own computer.
    val fullBy: Map<String, FullText> = everywhere?.servers?.associate { (st, h) ->
        st.id to key(st.id) { rememberFullText(h, if (searchOpen) searchQuery else "") }
    }.orEmpty()
    val parts = everywhere?.servers?.map { (st, h) -> ServerPart(st.id, st.name, st.state, h, h.sessions, fullBy[st.id]?.hits) }
    // The usage pop-up's cards: this computer's, or with "All servers" every computer's (AllUsage).
    val usageSlots = if (parts != null) AllUsage.all(parts, { it.claude }, { it.codex }) else AllUsage.of(hub, hub.claude, hub.codex)
    // Before Home's filter (is there anything at all?), then with it (the server's too: HomeFilter.parts).
    val ofItsProject: List<HomeCard<Hub>>? = parts?.let { AllHome.cards(it) { list -> ofProject(list, project) } }
    val narrowed: List<HomeCard<Hub>>? = parts?.let { AllHome.cards(homeFilter.parts(it), narrow = narrowBoth) }
    val cards: List<HomeCard<Hub>> = when {
        parts == null -> shown.map { HomeCard(null, null, hub, it) }
        typed -> AllHome.cards(homeFilter.parts(parts), searchQuery, narrowBoth)
        else -> narrowed.orEmpty()
    }
    val searching = if (everywhere != null) fullBy.values.any { it.searching } else full.searching
    // What each server says its agents' defaults are, for the cards on one.
    val defaults = rememberDefaultNames(cards)
    // The groups folded away by a tap on their heading, kept for this view of Home (All servers, or this server).
    val foldView = if (everywhere != null) HomeFolds.ALL else ReadState.server(hub) ?: HomeFolds.ONE
    val folded = HomeFoldPref.folded(context, foldView)
    val partial = if (everywhere != null) fullBy.values.any { it.hits?.partial == true } else full.hits?.partial == true
    // The matches start at the top.
    LaunchedEffect(searchOpen, searchQuery) { if (searchOpen) list.scrollToItem(0) }
    // A filter or the sort changed: the list from the top, its chip in view (not on coming back to Home).
    val filterSeen = remember { arrayOf<Any>(homeFilter to homeSort) }
    LaunchedEffect(homeFilter, homeSort) {
        if (filterSeen[0] == (homeFilter to homeSort)) return@LaunchedEffect
        filterSeen[0] = homeFilter to homeSort
        list.scrollToItem(0)
    }
    // A provider in trouble: a card that says what's wrong and how to fix it.
    val troubled = remember(hub.providers, hub.sessions) { troubledProviders(hub.providers, hub.sessions) }
    val opener = LocalOpener.current
    // Who needs you here and elsewhere: the filter chip says how many wait outside it.
    val waiting = if (narrowed != null) AllHome.needsYou(narrowed) else kept.count { it.state == SessionState.NeedsYou }
    val waitingAll = if (parts != null) AllHome.needsYou(AllHome.cards(parts)) else all.count { it.state == SessionState.NeedsYou }
    // Nothing on Home at all (on any computer, with "All servers"), before Home's filter.
    val nothing = if (ofItsProject != null) ofItsProject.isEmpty() else sessions.isEmpty()
    // Something is narrowed: the chip over the list says what's shown, and its Clear shows everything.
    val narrowing = project != null || homeFilter.on
    val clearFilters = {
        onClearProject()
        HomeFilterPref.set(context, HomeFilter.NONE)
    }
    // The filter sheet (HomeFilterSheet.kt), from the button beside the search.
    var filtering by rememberSaveable { mutableStateOf(false) }
    // The sort sheet (HomeSortSheet.kt), from the button beside the filter.
    var sorting by rememberSaveable { mutableStateOf(false) }
    // The usage pop-up (owner, 2026-11-08; UsageSheet, below), from the button beside the filter.
    var usageOpen by rememberSaveable { mutableStateOf(false) }
    // Claude Code's account: only where it's installed (a Mac where Codex leads has no Claude account to fix).
    val showAccount = claudeHere && accountCardShown(account, now)
    // The attention cards above the list, unless swiped away (an Undo stands in for a moment).
    val gone = AttentionStore.gone
    val showOffline = hub.link.state == LinkState.Offline && AttentionStore.show("offline", offlineAttention(hub.link)) != Attention.Show.Nothing
    val accountShown = showAccount && AttentionStore.show(ACCOUNT_CARD, accountAttention(account, now)) != Attention.Show.Nothing
    // Sessions whose provider was deleted (docs/PROTOCOL.md, "A deleted provider"): one card for them all.
    val orphans = remember(hub.providers, all) { removedProviderSessions(hub.providers, all) }
    val showOrphans = orphans.isNotEmpty() && AttentionStore.show(REMOVED_CARD, orphans.size.toString()) != Attention.Show.Nothing
    val shownTroubled = remember(troubled, gone) { troubled.filter { t -> t.provider.status?.let { AttentionStore.show("provider:${t.provider.id}", providerAttention(it)) } != Attention.Show.Nothing } }
    // Where the account card sits: after the filter chip and the offline card
    // when they're there (owner's report: a filter on, the tap landed on the filter chip).
    fun accountIndex() = homeHeadIndex(filter = narrowing, offline = hub.link.state == LinkState.Offline && AttentionStore.show("offline", offlineAttention(hub.link)) != Attention.Show.Nothing)
    // Scrolled to, it sits just under the brand row rather than beneath it.
    val underBar = with(density) { -(top + 72.dp).roundToPx() }
    // An account banner was tapped: the Sessions tab, scrolled to the card that says what to do.
    if (toAccount != null) LaunchedEffect(toAccount) {
        snapshotFlow { toAccount.value }.filter { it }.collect {
            toAccount.value = false
            // A search hides the account card: closed, the list is about to be laid out with it again.
            val fromTab = tab != Tab.Sessions || (searchOpen && searchQuery.isNotBlank())
            tab = Tab.Sessions
            closeSearch()
            if (!accountCardShown(hub.account, System.currentTimeMillis())) return@collect
            // Asked for, the account card is back even if it was swiped away.
            AttentionStore.undo(ACCOUNT_CARD)
            val at = accountIndex()
            // From History or Settings the list still holds its last layout, from before
            // it left the screen: scrolling on that would land wrong, so wait for the one it's about
            // to get.
            if (fromTab) snapshotFlow { list.layoutInfo }.drop(1).first()
            // Back from another screen, the list is only now being laid out.
            snapshotFlow { list.layoutInfo.totalItemsCount }.first { it > at }
            list.animateScrollToItem(at, underBar)
        }
    }
    // Another part of Settings was asked for ("Turn on in Settings" on a folder outside the projects folder).
    val settingsAsked = com.prudnikweb.hypernova.ui.settings.SettingsJump.asked
    LaunchedEffect(settingsAsked) {
        if (com.prudnikweb.hypernova.ui.settings.SettingsJump.wanted() == null) return@LaunchedEffect
        tab = Tab.Settings
    }

    if (filtering && tab == Tab.Sessions) {
        // Its projects are every one on Home's list (every computer's with All servers), the chosen one too.
        val listed = parts?.flatMap { AllHome.homeSessions(it.sessions) } ?: all
        HomeFilterSheet(
            homeFilter,
            // Outside All servers the sheet has no server, and the one kept for All stays kept.
            onChange = { f -> HomeFilterPref.set(context, if (everywhere == null) f.copy(server = savedFilter.server) else f) },
            onClear = clearFilters,
            projects = HomeFilter.projects(listed, homeFilter.project),
            agents = (everywhere?.servers?.any { it.second.bothAgents } ?: hub.bothAgents) || listed.any { it.codex },
            servers = everywhere?.servers?.map { it.first.id to it.first.name },
            onDismiss = { filtering = false },
        )
    }

    if (sorting && tab == Tab.Sessions) {
        HomeSortSheet(homeSort, HomeSort.offered(everywhere != null), onPick = { HomeSortPref.set(context, it) }, onDismiss = { sorting = false })
    }

    if (usageOpen && tab == Tab.Sessions) UsageSheet(usageSlots, onDismiss = { usageOpen = false })

    // The top bar's height, without the search field: its keys wrap onto a second line short of room (ConsoleBar), and
    // the list starts under it.
    var barHeight by remember { mutableStateOf(0.dp) }

    Box(Modifier.fillMaxSize()) {
        when (tab) {
            // With "All servers" the cards above the sessions are the one picked last's, and say so.
            Tab.Sessions -> androidx.compose.runtime.CompositionLocalProvider(com.prudnikweb.hypernova.ui.components.LocalAttentionFrom provides everywhere?.pickedName) { LazyColumn(
                Modifier.fillMaxSize().hazeSource(haze, zIndex = Z.CONTENT, key = HOME_SOURCE),
                state = list,
                // The first card starts under the top bar; the last
                // clears the bottom bar (fork: tabs only).
                contentPadding = PaddingValues(top = maxOf(barHeight, top + 80.dp) + (if (searchOpen) SEARCH_ROOM else 0.dp), bottom = bottom + 84.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Home is the sessions in their groups (owner, 2026-10-30). Statistics opens
                // from the mark in the top bar.
                // What the list shows, when it isn't everything: a chip that undoes it. A shortcut's project
                // alone says its name; Home's filter says "Showing: Needs you + Working", the project after.
                if (narrowing) {
                    item(key = "filter") {
                        FilterRow(
                            filterChipLabel(project, homeFilter, everywhere), homeFilter.on, elsewhere = waitingAll - waiting, onClear = clearFilters,
                            modifier = Modifier.screenSides().padding(top = 12.dp, bottom = 8.dp).animateItem(),
                        )
                    }
                }
                // Honest connection state: what's wrong and what to do, above the (stale) list.
                val link = hub.link
                // A short reconnect is only a chip; the card appears once we're really offline.
                if (showOffline) {
                    item(key = "offline") {
                        OfflineCard(hub, Modifier.animateItem().screenSides().padding(bottom = 6.dp))
                    }
                }
                // Searching: a quiet line while the Mac looks inside the conversations, or when it
                // couldn't look everywhere in time (History's words), and "No sessions match".
                if (typed) {
                    val note = when {
                        searching -> R.string.history_searching
                        partial -> R.string.history_partial
                        else -> null
                    }
                    if (note != null) {
                        item(key = "search-note") {
                            HText(
                                stringResource(note), style = Type.small, color = HN.inkDim,
                                modifier = Modifier.animateItem().screenSides().semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                    if (cards.isEmpty() && !searching) {
                        item(key = "search-none") {
                            HText(
                                stringResource(R.string.home_no_match), style = Type.small, color = HN.inkDim,
                                modifier = Modifier.animateItem().screenSides().padding(vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                }
                // The account's trouble (a limit, signed out, no plan): why Claude isn't replying,
                // and what to do, above the sessions it stopped.
                if (accountShown && !typed) {
                    item(key = ACCOUNT_CARD) {
                        AccountCard(hub, onOpen = onOpen, onNewSession = onNewSession, modifier = Modifier.screenSides().padding(bottom = 6.dp).animateItem())
                    }
                }
                if (showOrphans && !typed) {
                    item(key = REMOVED_CARD) {
                        RemovedProviderCard(orphans, onOpen, Modifier.screenSides().padding(bottom = 6.dp).animateItem())
                    }
                }
                // Prompts typed for a session the Mac no longer has: kept, with a way to start a new session with them.
                for (w in if (typed) emptyList() else hub.orphanedPrompts()) {
                    item(key = "gone:${w.waitingId}") {
                        GonePromptCard(hub, w, onOpen, Modifier.screenSides().padding(bottom = 6.dp).animateItem())
                    }
                }
                for (p in if (typed) emptyList() else shownTroubled) {
                    item(key = "provider:${p.provider.id}") {
                        ProviderCard(p, Modifier.screenSides().padding(bottom = 6.dp).animateItem())
                    }
                }
                // Jobs on an older Claude Code: one quiet notice with Restart all (SessionMenu.kt), never on a session's screen.
                val outdated = OutdatedJobs.of(all)
                if (outdated.isNotEmpty() && !typed) {
                    item(key = OUTDATED_CARD) {
                        OutdatedJobsCard(hub, outdated, Modifier.screenSides().padding(bottom = 6.dp).animateItem())
                    }
                }
                if (project != null && !typed) {
                    val name = project
                    val path = hub.projects.firstOrNull { it.name == name }?.path ?: sessions.firstOrNull { it.cwd != null }?.cwd
                    if (path != null) {
                        item(key = "browse") {
                            Row(Modifier.animateItem().screenSides().padding(bottom = 4.dp)) {
                                Pill(
                                    stringResource(R.string.browse_files), { opener.files(path, name) },
                                    kind = PillKind.Outline, height = 40.dp, leading = Glyph.Folder,
                                )
                            }
                        }
                    }
                }
                if (nothing && project == null && !typed) {
                    item(key = "empty") {
                        EmptyCard(hub, onHistory = { tab = Tab.History }, modifier = Modifier.animateItem().screenSides())
                    }
                }
                // Sessions are there, and the filter leaves none: it says so, never an empty list.
                if (!nothing && narrowing && cards.isEmpty() && !typed) {
                    item(key = "filter-none") {
                        Column(Modifier.animateItem().screenSides().padding(vertical = 10.dp)) {
                            HText(
                                stringResource(R.string.filter_none), style = Type.small, color = HN.inkDim,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                            Spacer(Modifier.height(10.dp))
                            Pill(stringResource(R.string.filter_clear), clearFilters, kind = PillKind.Outline, height = 40.dp)
                        }
                    }
                }
                // The sessions in three groups, as `claude agents` lists them (owner, 2026-10-29): needs
                // input, working, completed, each under its own seam with how many it holds. An empty
                // group has no seam. A card moves only when its group changes (homeGroups).
                // Completed cards say when they finished and mark a reply not read on this phone
                // (data/Unread.kt). Searching, the groups hold the matches (the counts theirs), and a
                // card the Mac found by its words shows the snippet under its title.
                // With "All servers" the groups hold every computer's (their counts all of them), each
                // card tagged with its computer and everything it does going there (AllHome.kt); an
                // offline computer's are dimmed and only open.
                val groups = if (everywhere != null) AllHome.groups(cards, homeSort) else homeGroupsOf(cards, { it.session }, sort = homeSort)
                for ((group, members) in groups) {
                    val fold = group.key in folded
                    item(key = group.key) {
                        // On the side margin by itself, with its own room above and below (ConsoleHeading); a tap folds it.
                        GroupHeading(group, members.size, Modifier.animateItem(), folded = fold, onToggle = { HomeFoldPref.toggle(context, foldView, group.key) })
                    }
                    // Folded: its heading and count only; what arrives in it waits there, counted.
                    if (fold) continue
                    items(members, key = { it.key }) { c ->
                        val s = c.session
                        val hub = c.hub
                        val readMarks = ReadState.server(hub)?.let { ReadState.of(context.storage, it) }
                        val hits = if (!typed) null else if (c.server == null) full.hits else fullBy[c.server]?.hits
                        val server = c.server
                        // Opening it: on its own computer (which is visited for the session's screens) with "All servers".
                        val open: (String) -> Unit = if (server != null && everywhere != null) ({ id -> everywhere.onOpen(server, id) }) else onOpen
                        // Its approval, else Claude Code's own permission dialog in its terminal (CardAsk.Terminal).
                        val ask = hub.approval(s.id).let { a -> remember(a, s) { CardAsk.of(a, s) } }.takeIf { !c.offline }
                        // A swipe each way, as Settings → Card swipes has them (CardSwipe.kt, CardSwipePref.kt):
                        // by default left is Smart (Needs input opens, a Completed job stops or is
                        // deleted, Working none) and right nothing. Delete, Rename and Restart open the
                        // menu's own page (its confirms, its sheet); Stop goes at once, as in the menu.
                        val unread = group == HomeGroup.Completed && readMarks != null && ReadState.unread(readMarks, s)
                        val swipes = CardSwipePref.state(context).value
                        val left = CardSwipe.of(swipes.left, group, s, unread).takeIf { !c.offline }
                        val right = CardSwipe.of(swipes.right, group, s, unread).takeIf { !c.offline }
                        var page by rememberSaveable(c.key) { mutableStateOf<MenuPage?>(null) }
                        page?.let { SessionMenu(hub, s, { page = null }, start = it) }
                        val appScope = LocalAppScope.current
                        val toast = LocalToast.current
                        val slide = cardSwipe(left, right) { act ->
                            when (act) {
                                CardSwipe.Open -> open(s.id)
                                CardSwipe.Stop -> appScope.launch { hub.stopSession(s.id).onFailure { toast(it.message ?: context.getString(R.string.err_stop_session)) } }
                                CardSwipe.Delete -> page = MenuPage.Delete
                                CardSwipe.Rename -> page = MenuPage.Rename
                                CardSwipe.Restart -> page = MenuPage.Restart
                                CardSwipe.MarkRead -> ReadState.server(hub)?.let { ReadState.mark(context.storage, it, s.id, s.updatedAt) }
                            }
                        }
                        SessionCard(
                            s, now = now, scramble = remember(c.key) { hub.consumeReveal(s) },
                            onClick = { open(s.id) },
                            modifier = Modifier.screenSides().animateItem().then(slide)
                                .then(if (c.offline) Modifier.graphicsLayer { alpha = OFFLINE_ALPHA } else Modifier),
                            block = s.activeBlock(hub.account, hub.providers, now),
                            waiting = hub.waitingCount(s.id),
                            held = hub.heldCount(s.id),
                            codex = (if (server == null) codexOn else hub.bothAgents) && s.codex,
                            ask = ask,
                            onAnswer = { id, answer -> answerCard(hub, s.id, ask, id, answer) },
                            menu = if (!c.offline && MenuOffer.of(s).any) { { done -> SessionMenu(hub, s, done) } } else null,
                            completed = group == HomeGroup.Completed,
                            unread = unread,
                            hit = hits?.of(s.id),
                            server = c.name,
                            offline = c.offline,
                            // `title@z2`: with one computer, its name.
                            place = c.name ?: hub.mac.name.takeIf { it.isNotBlank() },
                            defaultModel = defaults[hub]?.let { if (s.codex) it.codex else it.claude },
                        )
                    }
                }
            } }
            Tab.History -> if (everywhere != null) AllHistoryTab(everywhere, top, bottom, now)
                else HistoryTab(hub, top, bottom, now, onOpen)
            Tab.Settings -> settings(top)
        }

        // Top: status bar area + brand row, blurred over whatever scrolls beneath.
        BlurredTop(haze, HOME_SOURCE, Modifier.fillMaxWidth()) {
            val searchShown = searchOpen && tab == Tab.Sessions
            Column {
            // The Console look's bar (owner, 2026-11-10): the mark at the start, then square keys from the end, each 36dp
            // drawn in a 48dp target with 18dp clear between them (ConsoleBar). Short of room the gaps close, then the keys
            // wrap onto a second line; none is squeezed, cut or scrolled away, and the list starts under the bar.
            val consoleLook = atlasConsoleLook()
            val keys = buildList<@Composable () -> Unit> {
                if (tab == Tab.Sessions) {
                    // Usage (owner, 2026-11-08): its pop-up, the cards that sat under the sessions.
                    add { BarKey(stringResource(R.string.usage), Glyph.Usage, consoleLook, onClick = { usageOpen = true }) }
                    // Home's filter (owner, 2026-11-01): its sheet; lit, with a point, while a filter is on.
                    add {
                        BarKey(
                            stringResource(if (homeFilter.on) R.string.filter_button_on else R.string.filter_title), Glyph.Filter, consoleLook,
                            lit = homeFilter.on, onClick = { filtering = true }, clickLabel = stringResource(R.string.filter_title),
                        )
                    }
                    // Home's sort (owner, 2026-11-01): its sheet; lit while it isn't by name.
                    add {
                        val title = stringResource(R.string.sort_title)
                        BarKey(if (homeSort.changed) stringResource(R.string.sort_button_on, sortWord(homeSort)) else title, Glyph.Sort, consoleLook, lit = homeSort.changed, onClick = { sorting = true }, clickLabel = title)
                    }
                    // The lens: searching Home's sessions (idea HM8); lit while the field is open, when a tap closes it.
                    add {
                        BarKey(
                            stringResource(if (searchOpen) R.string.home_search_close else R.string.home_search), Glyph.Search, consoleLook,
                            lit = searchOpen, dot = false, onClick = { if (searchOpen) closeSearch() else searchOpen = true },
                        )
                    }
                    // New session: the plus in the accent, the main action.
                    add { BarKey(stringResource(R.string.new_session), Glyph.Plus, consoleLook, tint = consoleLook.live, dot = false, onClick = newSession) }
                }
                // The switcher (owner, 2026-10-30): Settings is the bottom tab's alone now.
                // "All" on every tab with "All servers" (owner, 2026-10-31: Settings said z2): Settings shows each server in its own block.
                // Settings is always every server's, so it has no picker (the owner, 2026-11-09).
                if (tab != Tab.Settings) add { LinkChip(hub, servers, consoleLook, all = everywhere, onClick = { if (servers != null) switching = true }) }
            }
            ConsoleBar(
                consoleLook,
                // Fork: the mark alone (owner, 2026-10-30); the word "hypernova" made the bar crowded.
                lead = { HomeMark(goHome) },
                keys = keys,
                // One line (owner, 2026-11-10: "don't put the servers drop down in a new line keep it all on one line"): the gaps
                // close first, then the chip's name wraps inside it. On a phone narrower than the owner's 378dp, where the mark and
                // six 44dp keys can't fit at all, the keys still wrap onto a second line rather than run off the screen.
                oneLine = LocalConfiguration.current.screenWidthDp >= ONE_LINE_FROM,
                modifier = Modifier.fillMaxWidth().padding(top = top + 10.dp, bottom = if (searchShown) 8.dp else 20.dp)
                    .onSizeChanged { barHeight = with(density) { it.height.toDp() } + top + 30.dp },
            )
            if (searchShown) {
                // Under the bar, over the top of the list; the keyboard comes up with it.
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                SearchField(
                    searchQuery, { searchQuery = it }, stringResource(R.string.home_search),
                    Modifier.screenSides().padding(bottom = 28.dp).focusRequester(focus),
                    onClose = closeSearch, closeLabel = stringResource(R.string.home_search_close),
                )
            }
            }
        }

        // Bottom: the text tabs (Hyperscribe's bottom nav). Fork: no pill over them (it's in the top
        // bar) and a short fade, so more of the list shows.
        BlurredBottom(haze, HOME_SOURCE, Modifier.align(Alignment.BottomCenter).fillMaxWidth(), fade = 14.dp) {
            // All servers (owner, 2026-10-31): History lists every server's; Settings shows what the phone keeps.
            BottomTabs(tab, settingsDot = settingsDot) { to -> tab = to }
        }
    }
}

/**
 * Where the account card is in Home's list: after the filter chip and the offline
 * card when they're there. The groups' seams come later, with their sessions.
 */
internal fun homeHeadIndex(filter: Boolean, offline: Boolean): Int = (if (filter) 1 else 0) + (if (offline) 1 else 0)

/** The narrowest phone (dp) whose top bar keeps to one line: the owner's, 378dp. */
private const val ONE_LINE_FROM = 378

/** How much lower Home's list starts while the search field shows under the top bar (the field and its gap). */
private val SEARCH_ROOM = 52.dp

/**
 * One of the top bar's keys (owner, 2026-11-10, the Console look): the glyph in a 32dp square box in a 44dp target
 * (ConsoleKey), a tick under the finger. [lit]: the filter, the sort or the search is on, so the box takes the accent;
 * the filter and the sort carry a point as well. [tint]: the glyph's own colour (New session's plus in the accent).
 */
@Composable
private fun BarKey(
    label: String, glyph: Glyph, look: com.prudnikweb.hypernova.ui.console.ConsoleLook, onClick: () -> Unit,
    lit: Boolean = false, dot: Boolean = lit, tint: androidx.compose.ui.graphics.Color? = null,
    /** What its tap does, where its words say a state ("Filter on": its tap still "Filter sessions"). */
    clickLabel: String? = null,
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
        // 44dp targets and 32dp squares, so the whole bar is one line on the owner's phone (owner, 2026-11-10).
        small = true,
    ) { t -> Icon(glyph, size = 14.dp, color = tint ?: t, stroke = 1.4.dp) }
}

/**
 * What the chip over Home's list says: the shortcut's project alone; with Home's filter on,
 * "Showing: " and its pieces (HomeFilter.pieces), the project last, joined by " · ".
 */
@Composable
private fun filterChipLabel(project: String?, home: HomeFilter, everywhere: Everywhere?): String {
    if (!home.on) return project.orEmpty()
    val groups = HomeGroup.entries.associateWith { filterGroupWord(it) }
    val agents = FilterAgent.entries.associateWith { filterAgentWord(it) }
    val names = everywhere?.servers?.associate { it.first.id to it.first.name }.orEmpty()
    val pieces = home.pieces({ groups.getValue(it) }, { agents.getValue(it) }, { names[it] }) + listOfNotNull(project)
    return stringResource(R.string.filter_showing, pieces.joinToString(" · "))
}

/** Home's groups, in the list's order, each with its seam's item key. */
internal enum class HomeGroup(val key: String) { NeedsInput("group-needs"), Working("group-working"), Completed("group-done") }

internal fun homeGroup(s: Session) = when {
    s.state == SessionState.NeedsYou -> HomeGroup.NeedsInput
    // Working by the one rule: its agents count, though its main agent is idle.
    s.busy -> HomeGroup.Working
    // Idle or done, and what a restart of the Mac cut short.
    else -> HomeGroup.Completed
}

/**
 * Home's sessions by group, empty groups left out, each group in [sort]'s order (HomeSort.kt). By
 * default every group by name, A to Z (then by id), not by activity: the owner saw cards "keep
 * swapping back and forth", so one moves only when its group changes. Completed sorted newest first
 * until 2026-11-01, when the sort button made Name the default for every group (Recent gives that back).
 */
internal fun homeGroups(sessions: List<Session>, sort: HomeSort = HomeSort.DEFAULT): List<Pair<HomeGroup, List<Session>>> = homeGroupsOf(sessions, { it }, sort = sort)

/** [homeGroups] for anything that carries a session (a card of "All servers", AllHome.kt); [server]: its computer's name. */
internal fun <T> homeGroupsOf(items: List<T>, session: (T) -> Session, server: (T) -> String? = { null }, sort: HomeSort = HomeSort.DEFAULT): List<Pair<HomeGroup, List<T>>> {
    val order = sort.comparator(session, server)
    return HomeGroup.entries.mapNotNull { g ->
        items.filter { homeGroup(session(it)) == g }
            .sortedWith(order)
            .takeIf { it.isNotEmpty() }?.let { g to it }
    }
}

/**
 * [block]: what stops it replying now (a limit, signed out), shown as its chip. [codex]: a CODEX chip (only while Codex is in use here).
 * [ask]: the approval it waits on, answered right on the card ([onAnswer]; [CardAsk]). [menu]: what a
 * long-press opens ([SessionMenu]), closed by the call it's given.
 */
@Composable
fun SessionCard(
    s: Session, now: Long, scramble: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, block: Blocked? = null, waiting: Int = 0, codex: Boolean = false,
    ask: CardAsk? = null, onAnswer: suspend (id: String, answer: Answer) -> Boolean = { _, _ -> false },
    menu: (@Composable (onDismiss: () -> Unit) -> Unit)? = null,
    /** Fork: prompts the Mac holds until you answer (data/Held.kt). */
    held: Int = 0,
    /** In Completed: its stamp says when it finished ("5m ago", "yesterday"). */
    completed: Boolean = false,
    /** Its latest reply came after it was last opened on this phone (data/Unread.kt): a mint dot before its title. */
    unread: Boolean = false,
    /**
     * Home's search found it by the words inside (idea HM8): the snippet under its title, the words
     * in the accent (History's [HitSnippet]), in place of a plain last line; an ask, a block or what
     * a Working one does still shows under it.
     */
    hit: TextHit? = null,
    /**
     * Home shows "All servers" (AllHome.kt): the computer it's on, a quiet name after its project in
     * the meta line, "z2 offline" while that one isn't linked.
     */
    server: String? = null,
    offline: Boolean = false,
    /**
     * Where it runs, after its project (`hypernova@z2`): the computer's name. With "All servers" it's [server]
     * (and "z2 offline" while that one isn't linked); with one computer, that computer's.
     */
    place: String? = server,
    /** What the server says its agent's default is, for a session on it ([Session.modelDefault]); null: not known, "default". */
    defaultModel: String? = null,
) {
    val needs = s.state == SessionState.NeedsYou
    val res = LocalContext.current.resources
    val look = atlasConsoleLook()
    var menuOpen by rememberSaveable(s.id) { mutableStateOf(false) }
    if (menuOpen && menu != null) menu { menuOpen = false }
    val haptics = com.prudnikweb.hypernova.ui.platform.rememberHaptics()
    // A tap on a card that asks opens its pop-up (the whole command, Deny and Allow, Open chat) instead of the chat.
    var asking by rememberSaveable(s.id) { mutableStateOf(false) }
    // The Console look (owner, 2026-11-10; docs/DESIGN.md, "The Console look"): a square box of one height for every card
    // (owner: "I want all the cards to be the same height so it's easy to see them all"): the tag, the title and `@server` on
    // one line, what it's doing in exactly two, then `Opus 5.5 / high` and the mode on one.
    ConsoleCard(
        look, modifier.fillMaxWidth(), edge = if (needs) look.ask else null,
        onClick = if (ask != null) ({ asking = true }) else onClick,
        onClickLabel = stringResource(if (ask != null) R.string.home_ask_open else R.string.open_session),
        onLongClick = if (menu != null) { { haptics.longPress(); menuOpen = true } } else null, onLongClickLabel = stringResource(R.string.session_menu),
    ) {
        // Its age at the end (no short id: owner, 2026-11-01, "1d" read like an age). Completed: when it finished.
        val age = if (completed) finishedAgo(s.updatedAt, now) else ago(s.updatedAt, now)
        val ageSaid = if (completed) finishedSaid(res, s.updatedAt, now) else sessionSaid(res, s.updatedAt, now)
        // One line: the tag, the title and `@server` (no state words, no project: owner, 2026-11-10, "it's probably a bit
        // redundant to put ask and need you", "we can get rid of the folder name in the session list"), the age at the end;
        // a long title is cut there. TalkBack still hears all of it: the state in words, the title, the project and the server.
        val where = place?.let { if (offline) stringResource(R.string.servers_tag_offline, it) else it }
        CardTitleLine(s, block, ask, age, ageSaid, scramble, unread, where, look)
        Spacer(Modifier.height(6.dp))
        // A tool's ask: the whole command in its box, then Deny and the wider Allow, inline as before (owner, 2026-11-10: "when a
        // card needs to approve or deny then it's okay to add the buttons in line like it was before"). Such a card is taller;
        // a tap on it still opens its pop-up.
        val answers = block == null && (ask is CardAsk.Exact || ask is CardAsk.Partial || ask is CardAsk.Terminal)
        if (answers) {
            when (ask) {
                // Allow promises this exact command: all of it as it will run, line breaks and all, never cut (CardAsk, the widget's rule).
                is CardAsk.Exact -> ConsoleCommand(ask.text, look, mark = if (ask.tool == "Bash") "$" else ask.tool)
                // Claude Code's own dialog in the terminal: what it would run, whole, after `$` for a command or the tool's name.
                is CardAsk.Terminal -> ConsoleCommand(
                    ask.ask.command ?: ask.ask.lines.lastOrNull().orEmpty(), look,
                    mark = if (ask.ask.isBash) "$" else ask.ask.tool ?: stringResource(R.string.menu_in_terminal),
                )
                // A command that can't show whole here: its summary (the owner allows from Home either way, 2026-10-30).
                else -> ConsoleLine(s.activity, look, tone = look.ask)
            }
            Spacer(Modifier.height(12.dp))
            CardAnswers(ask!!, onAnswer, onOpen = onClick, look = look)
        }
        // Otherwise what it's doing in exactly two lines, padded when it's shorter and cut with "…" when it's longer, so every card
        // with nothing to answer is one height; its chat and TalkBack keep it whole.
        val twoLines = with(LocalDensity.current) { (look.body.lineHeight * CARD_LINE_MAX).toDp() }
        if (!answers) Box(Modifier.fillMaxWidth().height(twoLines)) {
            val plainLine = block == null && ask == null && (needs || !s.busy) && !s.diedLine
            if (hit != null && plainLine) {
                // A search found it by its words: the snippet in place of its last line.
                HitSnippet(hit, maxLines = CARD_LINE_MAX)
            } else if (block != null) {
                // Stopped by a limit, the account or its provider: the struck-through diamond the chat's line
                // has, then what it is and when it lifts, in words ("session limit until 2:00").
                val tone = if (block.kind == Blocked.LIMIT || block.kind == Blocked.MODEL) look.muted else look.ask
                Row(verticalAlignment = Alignment.Top) {
                    EclipseMark(tone, size = 11.dp, modifier = Modifier.padding(top = 3.dp))
                    Spacer(Modifier.width(7.dp))
                    ConsoleLine(s.activity, look, tone = tone, maxLines = CARD_LINE_MAX)
                }
            } else if (!needs && s.busy) {
                // Working: the to-do under way ("Running the tests 3/7"), else what it does now (CardNow.kt).
                when (val line = WorkingLine.of(s)) {
                    is WorkingLine.Todo -> ConsoleLine(line.text, look, mark = ">", after = line.tally, maxLines = CARD_LINE_MAX)
                    is WorkingLine.Doing -> ConsoleLine(line.text, look, mark = ">", maxLines = CARD_LINE_MAX)
                }
            } else if (s.diedLine) {
                // Its `claude agents` job died (a crash, an error exit): said plainly, in place of its
                // last words (data/JobDied.kt). Its chat shows nothing of it.
                ConsoleLine(stringResource(R.string.card_job_died), look, tone = look.stop, maxLines = CARD_LINE_MAX)
            } else {
                ConsoleLine(s.activity, look, tone = if (needs) look.ask else look.muted, mark = if (needs && ask is CardAsk.Open) "?" else null, markTone = look.ask, maxLines = CARD_LINE_MAX)
            }
        }
        Spacer(Modifier.height(8.dp))
        // The model and the effort (owner, 2026-11-09, LATER L151) as `Opus 5.5 / high`, then what's waiting on it, and the
        // mode's words against the end (owner, 2026-11-10: "the mode will be right aligned we don't need the mode label"), on
        // one line: the model's name gives way first.
        CardFacts(s, defaultModel, cardPairs(s, waiting, held, codex, ask == null, look), age, ageSaid, look)
    }
    if (asking && ask != null) {
        AskPopup(s, ask, onAnswer, onOpen = { asking = false; onClick() }, onDismiss = { asking = false })
    }
}

/**
 * How many lines a card's line of what it's doing shows at most, cut with "…" after (owner, 2026-11-10, of a 13-line command:
 * "make it at most 2 or 3 lines"): the one place the list cuts words. Its chat, and what TalkBack hears, keep them whole.
 * An ask's exact command ([ConsoleCommand]) is never cut: Allow only beside the whole command.
 */
private const val CARD_LINE_MAX = 2

/**
 * The card's last row (ConsolePairs): `Opus 5.5 / high`, by the model's name ([Session.modelDefault]: the default the server
 * reports, else `default`; never the word as an id) and its effort's alone, always (`default` until Claude Code says one,
 * and for Codex without its own), then [more]'s keys and values, and the mode's words against the end, on a line of its own when they don't fit.
 * TalkBack hears it as one sentence: "Model: Opus 5.5. Effort: high. Permission mode: ask first." and the rest.
 */
@Composable
private fun CardFacts(s: Session, defaultModel: String?, more: List<Pair<ConsolePair, String?>>, age: String, ageSaid: String, look: com.prudnikweb.hypernova.ui.console.ConsoleLook) {
    val res = LocalContext.current.resources
    val model = cardModel(s, defaultModel, res.getString(R.string.console_effort_default))
    // Always after the model (owner, 2026-11-10: "add the effort level to each card [on] the right side of the model"): its
    // level, or `default` while Claude Code hasn't said one (Codex too, without its own).
    val effort = s.effort?.takeIf { it.isNotBlank() } ?: res.getString(R.string.console_effort_default)
    val mode = modeLabel(s.mode)
    // The model and the effort apart, so short of room the model's name gives way first and the effort stays.
    val first = listOfNotNull(model?.let { ConsolePair("", it) }, ConsolePair("/", effort))
    val said = listOfNotNull(
        model?.let { res.getString(R.string.meta_model_said, it) },
        res.getString(R.string.console_effort_said, effort),
    ) + more.map { (pair, words) -> words ?: "${pair.key} ${pair.value}." } + res.getString(R.string.meta_mode_said, mode) + "$ageSaid."
    // The age and the mode's glyph at the end (owner, 2026-11-10: "does the ask first, edit and auto mode have icons", "move the
    // time stamp [...] to the bottom since there's space"): the shield for ask first, the pencil for accepting edits, the
    // checked shield for auto (amber), the struck one for bypass (red), the list for plan; its words are TalkBack's.
    Row(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = said.joinToString(" ") }, verticalAlignment = Alignment.CenterVertically) {
        ConsolePairs(
            first + more.map { it.first }, look, Modifier.weight(1f),
            end = ConsolePair("", age, look.dim),
            // One line, so every card is one height (owner, 2026-11-10).
            oneLine = true,
        )
        Spacer(Modifier.width(8.dp))
        val tone = when (s.mode) { "auto" -> look.ask; "bypassPermissions" -> look.stop; else -> look.muted }
        Icon(modeGlyph(s.mode), size = 14.dp, color = tone, stroke = 1.3.dp)
    }
}

/**
 * The model a card names: the session's own by its name ("Opus 5.5"); on its agent's default, what the server says that is
 * ([defaultModel]), else [word] ("default"). Null with nothing to say.
 */
internal fun cardModel(s: Session, defaultModel: String?, word: String): String? =
    if (s.modelDefault) defaultModel ?: word
    else s.model.takeIf { it.isNotBlank() }?.let { com.prudnikweb.hypernova.data.ModelNames.chip(it) }

/** What each server says its agents' defaults are, by name, for the cards on a default ([ModelCatalog.defaultName]). */
private class DefaultNames(val claude: String?, val codex: String?)

/**
 * Asks each server with a card on its default for its model lists, once (the hub keeps them ten minutes): Claude Code's, and
 * Codex's only where a Codex card is on its default. Until they answer, those cards say `default`.
 */
@Composable
private fun rememberDefaultNames(cards: List<HomeCard<Hub>>): Map<Hub, DefaultNames> {
    val onDefault = cards.filter { it.session.modelDefault }
    val hubs = onDefault.map { it.hub }.distinct()
    val codexHubs = onDefault.filter { it.session.codex }.map { it.hub }.toSet()
    val names by produceState(emptyMap<Hub, DefaultNames>(), hubs, codexHubs) {
        value = hubs.associateWith { h ->
            DefaultNames(
                ModelCatalog.defaultName(h.models().getOrNull(), null, isCodex = false),
                if (h in codexHubs) ModelCatalog.defaultName(null, h.codexModels().getOrNull(), isCodex = true) else null,
            )
        }
    }
    return names
}

/**
 * A card's keys and values after its model and effort: only what's there: calls blocked without the owner, prompts waiting
 * on this phone, prompts the server holds, Codex as its agent, and background commands.
 */
@Composable
private fun cardPairs(s: Session, waiting: Int, held: Int, codex: Boolean, shells: Boolean, look: com.prudnikweb.hypernova.ui.console.ConsoleLook): List<Pair<ConsolePair, String?>> {
    val res = LocalContext.current.resources
    val k = { id: Int -> res.getString(id) }
    return listOfNotNull(
        s.blockedCalls.takeIf { it > 0 }?.let { n -> ConsolePair(k(R.string.console_blocked), n.toString(), look.ask) to res.getQuantityString(R.plurals.blocked_mark_said, n, n) },
        waiting.takeIf { it > 0 }?.let { n -> ConsolePair(k(R.string.console_waiting), n.toString()) to res.getString(R.string.waiting_a11y, n) },
        held.takeIf { it > 0 }?.let { n -> ConsolePair(k(R.string.console_held), n.toString()) to null },
        if (codex) ConsolePair(k(R.string.console_agent), stringResource(R.string.cx_agent_codex)) to null else null,
        s.plainShells.takeIf { it > 0 && shells }?.let { n -> ConsolePair(k(R.string.console_shells), n.toString()) to res.getQuantityString(R.plurals.session_sheet_shells_said, n, n) },
    )
}

/**
 * A card's first line (ConsoleTitleLine): its state as a reversed tag, its title with `@server` after it, quieter (the
 * point before the title while a reply is unread), and its age at the end. What stops it replying wins (a limit, signed
 * out: WAIT), then the phase (starting, an error, ended), then the state. The state's words are no longer drawn beside the
 * tag (owner, 2026-11-10) but TalkBack still hears them first, a Working card's how long its turn has run ("working for 12
 * min"), ticking on the turn's own minute in this scope only (CardNow.kt), then the title, the project on its server and
 * the age.
 */
@Composable
private fun CardTitleLine(
    s: Session, block: Blocked?, ask: CardAsk?, age: String, ageSaid: String, scramble: Boolean, unread: Boolean, where: String?,
    look: com.prudnikweb.hypernova.ui.console.ConsoleLook,
) {
    val res = LocalContext.current.resources
    val working = s.state != SessionState.NeedsYou && s.busy && block == null && s.phase != Phase.Starting && s.phase != Phase.Error && s.phase != Phase.Ended
    val since = s.turnStartedAt
    val now by produceState(System.currentTimeMillis(), since, working) {
        if (!working || since <= 0L) return@produceState
        while (true) {
            delay(Elapsed.nextTick(since, System.currentTimeMillis()) + 50)
            value = System.currentTimeMillis()
        }
    }
    val elapsed = if (working) Elapsed.of(since, now) else null
    data class Shown(val tag: Int, val tone: androidx.compose.ui.graphics.Color, val filled: Boolean, val words: String, val said: String = words)
    val shown = when {
        block != null -> {
            // Calm (the quiet grey) for a limit, and for a provider's trouble while it carries on by itself or waits for
            // Continue; amber while it waits on the owner (its line says why).
            val calm = when (block.kind) {
                Blocked.LIMIT, Blocked.MODEL -> true
                Blocked.LOGGED_OUT, Blocked.NO_SUBSCRIPTION, Blocked.ON_HOLD, Blocked.NO_CREDIT -> false
                else -> block.resume?.armed == true || block.resume?.ready == true
            }
            val words = stringResource(
                when (block.kind) {
                    Blocked.LOGGED_OUT -> R.string.console_signed_out
                    Blocked.NO_SUBSCRIPTION -> R.string.console_no_plan
                    Blocked.ON_HOLD -> R.string.console_on_hold
                    Blocked.NO_CREDIT -> R.string.console_no_credit
                    else -> R.string.console_paused
                },
            )
            Shown(R.string.console_tag_wait, if (calm) look.dim else look.ask, true, words)
        }
        s.phase == Phase.Starting -> Shown(R.string.console_tag_run, look.live, false, stringResource(R.string.console_starting))
        s.phase == Phase.Error -> Shown(R.string.console_tag_err, look.stop, true, stringResource(R.string.console_error))
        // Over: an outline in the quiet grey. Ended by a restart of the server, it says so: writing picks it up again.
        s.phase == Phase.Ended -> Shown(R.string.console_tag_end, look.dim, false, stringResource(if (s.cutByRestart) R.string.console_restarted else R.string.console_ended))
        s.state == SessionState.NeedsYou -> Shown(
            R.string.console_tag_ask, look.ask, true,
            stringResource(if (ask is CardAsk.Exact || ask is CardAsk.Partial || ask is CardAsk.Terminal) R.string.console_needs_allow else R.string.console_needs_answer),
        )
        // Working by the one rule (Session.busy): its agents count, though its main agent rests.
        working -> {
            val forWords = elapsed?.let { elapsedWords(it) }
            Shown(
                R.string.console_tag_run, look.live, true,
                if (forWords != null) stringResource(R.string.console_working_for, forWords) else stringResource(R.string.console_working),
                elapsed?.let { stringResource(R.string.working_for_said, elapsedSaid(res, it)) } ?: stringResource(R.string.console_working),
            )
        }
        else -> Shown(R.string.console_tag_idle, look.idle, true, stringResource(R.string.console_finished))
    }
    // The words the tag no longer has beside it, the project the card no longer shows, and the unread point, all still heard.
    val name = rememberScrambled(s.name, scramble)
    val project = if (where != null) stringResource(R.string.console_where_said, s.project, where) else s.project
    // The age is heard with the last line, where it's drawn.
    val said = listOfNotNull(shown.said, s.name, project, stringResource(R.string.unread_said).takeIf { unread }).joinToString(". ")
    ConsoleTitleLine(
        // The server on the right, plain and always (owner, 2026-11-10: "always show the server on the top right of the card
        // without the at symbol"); the age went to the last line.
        stringResource(shown.tag), shown.tone, name, look, filled = shown.filled, end = where,
        point = if (unread) look.live else null,
        // One line, cut with "…", so every card is one height (owner, 2026-11-10).
        maxLines = 1,
        // TalkBack reads the sentence; the line's text is the title alone, as the card's name.
        modifier = Modifier.clearAndSetSemantics { contentDescription = said; text = androidx.compose.ui.text.AnnotatedString(s.name) },
    )
}

/**
 * A card's Allow or Deny: an approval's through the approval route, Claude Code's own dialog in the
 * terminal ([CardAsk.Terminal]) as that dialog's Yes or No, pressed there (the menu route).
 */
private suspend fun answerCard(hub: Hub, sessionId: String, ask: CardAsk?, id: String, answer: Answer): Boolean =
    if (ask is CardAsk.Terminal && ask.id == id) {
        hub.answerMenu(sessionId, id, if (answer == Answer.Allow) ask.ask.allow else ask.ask.deny).isSuccess
    } else hub.answerApproval(id, answer)

/**
 * A card's answer to its session's approval ([CardAsk]): Deny and Allow for a tool's exact command,
 * Deny and Open when it can't show whole (no blind Allow), Answer (opens the session) for a question
 * or a plan. While an answer goes, "Allowing…" or "Denying…" in their place; one that didn't get
 * through brings them back (the toast says why).
 */
@Composable
private fun CardAnswers(ask: CardAsk, onAnswer: suspend (id: String, answer: Answer) -> Boolean, onOpen: () -> Unit, look: com.prudnikweb.hypernova.ui.console.ConsoleLook) {
    val view = LocalView.current
    val appScope = LocalAppScope.current
    var answering by remember(ask.id) { mutableStateOf<Answer?>(null) }
    fun send(answer: Answer) {
        if (answering != null) return
        answering = answer
        appScope.launch { if (!onAnswer(ask.id, answer)) answering = null }
    }
    val going = answering
    if (going != null) {
        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterEnd) {
            HText(
                stringResource(if (going == Answer.Allow) R.string.widget_allowing else R.string.widget_denying),
                style = look.strong, color = if (going == Answer.Allow) look.live else look.muted,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        return
    }
    when (ask) {
        // Deny a narrower outline on the left, Allow wider and solid on the right, well apart (ConsoleAnswers). The owner
        // allows from Home whether or not the whole command fits (2026-10-30): a Partial one's card shows its summary, and
        // tapping the card opens the session for the details.
        is CardAsk.Exact, is CardAsk.Partial, is CardAsk.Terminal -> ConsoleAnswers(
            stringResource(R.string.deny), stringResource(R.string.allow),
            onDeny = { send(Answer.Deny) },
            onAllow = {
                view.performHapticFeedback(if (android.os.Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
                send(Answer.Allow)
            },
            look = look,
            denyMark = { tint -> Icon(Glyph.Cross, size = 13.dp, color = tint, stroke = 1.8.dp) },
            allowMark = { tint -> Icon(Glyph.Check, size = 13.dp, color = tint, stroke = 1.8.dp) },
        )
        is CardAsk.Open -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ConsoleButton(stringResource(R.string.home_answer), onOpen, look.live, look, filled = true)
        }
    }
}

/**
 * What a card that asks opens with a tap (owner, 2026-11-10: the cards are one height, so the command and the answers left
 * the list): the session's name and where it runs, the whole command (never cut) or a question's words, Deny and Allow
 * (CardAnswers) for a tool, and Open chat. The approval answered elsewhere, the card's ask goes and so does this. Back and a
 * tap outside close it.
 */
@Composable
private fun AskPopup(s: Session, ask: CardAsk, onAnswer: suspend (id: String, answer: Answer) -> Boolean, onOpen: () -> Unit, onDismiss: () -> Unit) {
    GlassSheet(s.name, onDismiss) {
        val look = LocalConsole.current ?: atlasConsoleLook()
        HText(s.name, style = Type.title, color = HN.ink)
        Spacer(Modifier.height(4.dp))
        ConsoleWhere(s.project, look)
        Spacer(Modifier.height(14.dp))
        when (ask) {
            // In the code's face whatever the Font setting gives the words (consoleCodeLook).
            is CardAsk.Exact -> ConsoleCommand(ask.text, consoleCodeLook(look), mark = if (ask.tool == "Bash") "$" else ask.tool)
            is CardAsk.Terminal -> ConsoleCommand(
                ask.ask.command ?: ask.ask.lines.lastOrNull().orEmpty(), consoleCodeLook(look),
                mark = if (ask.ask.isBash) "$" else ask.ask.tool ?: stringResource(R.string.menu_in_terminal),
            )
            is CardAsk.Partial -> ConsoleLine(s.activity, look, tone = look.ask)
            is CardAsk.Open -> ConsoleLine(s.activity, look, tone = look.ask, mark = "?", markTone = look.ask)
        }
        if (ask !is CardAsk.Open) {
            Spacer(Modifier.height(16.dp))
            CardAnswers(ask, onAnswer, onOpen = onOpen, look = look)
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ConsoleButton(stringResource(R.string.home_open_chat), onOpen, if (ask is CardAsk.Open) look.live else look.ink, look, filled = ask is CardAsk.Open)
        }
    }
}

/**
 * A group's name on Home, larger, its count quiet after it (ConsoleHeading): amber for needs input, ink otherwise.
 * TalkBack: "Working, 3 sessions."
 */
@Composable
private fun GroupHeading(group: HomeGroup, count: Int, modifier: Modifier = Modifier, folded: Boolean = false, onToggle: () -> Unit = {}) {
    val look = atlasConsoleLook()
    val label = stringResource(
        when (group) {
            HomeGroup.NeedsInput -> R.string.group_needs
            HomeGroup.Working -> R.string.group_working
            HomeGroup.Completed -> R.string.group_done
        },
    )
    val said = stringResource(R.string.group_said, label, pluralStringResource(R.plurals.sessions_count, count, count))
    ConsoleHeading(
        label, count, look, modifier, tone = if (group == HomeGroup.NeedsInput) look.ask else look.ink, said = said,
        folded = folded, onToggle = onToggle,
        foldedWords = stringResource(R.string.group_folded), openWords = stringResource(R.string.group_open),
    )
}


/**
 * The usage pop-up (owner, 2026-11-08): [UsagePanel], one section per [UsageSlot] (UsageCards.kt),
 * Claude's, Codex's or both; with "All servers", every computer's (AllUsage.all), in the order paired,
 * each named. Its clock is the app's, moving at least once a minute while it's open.
 */
@Composable
private fun UsageSheet(slots: List<UsageSlot<Hub>>, onDismiss: () -> Unit) {
    val res = LocalContext.current.resources
    val now = rememberCountdownNow()
    val style = SharedUi.platform.clock.style()
    val clock = remember(style) { usageClock(style) }
    UsageSheetBody(slots.mapNotNull { usageSection(it, now, res, clock) }, now, clock, onDismiss)
}

/** The sheet's drawing; apart so a test can draw it at a fixed moment. The panel scrolls by itself. */
@Composable
internal fun UsageSheetBody(sections: List<UsageSection>, now: Long, clock: UsageClock, onDismiss: () -> Unit) {
    GlassSheet(stringResource(R.string.usage), onDismiss, scroll = false) {
        // Announce limits as they happen (TalkBack), not only by colour.
        UsagePanel(sections, now, clock, atlasUsageLook(), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

/**
 * The connection in the brand row: the link's mark, and the Mac's name
 * once linked (Reconnecting, Offline… otherwise; always, with several paired), with a MacBook's
 * battery after it, and an amber count while another paired computer needs you. Tap for the
 * switcher (ui/home/ServerSwitcher.kt).
 */
@Composable
private fun LinkChip(hub: Hub, servers: ServerChoice?, look: com.prudnikweb.hypernova.ui.console.ConsoleLook, all: Everywhere? = null, onClick: () -> Unit) {
    // The bar's last key, as wide as what it says (ConsoleKey): the chip's own drawing without its glass or the route's glyph, in the key's box.
    ConsoleKey(stringResource(R.string.servers_chip_label), onClick, look, wide = true, small = true) {
        if (all != null) {
            // "All servers": "All", its mark the worst of their links; every one is on screen, so no count elsewhere.
            val states = all.servers.map { it.first.state }
            val down = com.prudnikweb.hypernova.data.Servers.notLinked(states)
            ConnectionChip(
                com.prudnikweb.hypernova.data.Servers.worst(states), name = stringResource(R.string.servers_all_chip), named = true,
                said = if (down > 0) pluralStringResource(R.plurals.servers_all_said_down, down, down) else stringResource(R.string.servers_all_said),
                glass = false,
            )
            return@ConsoleKey
        }
        ConnectionChip(
            hub.link.state, name = hub.mac.name, battery = hub.mac.battery, via = hub.mac.via,
            named = servers?.several == true, elsewhere = servers?.elsewhere ?: 0, glass = false,
            // The route's glyph would push the chip onto a second line on a 392dp phone; TalkBack still hears it.
            routeMark = false,
        )
    }
}

/** How much an offline computer's cards are dimmed with "All servers" (they only open). */
internal const val OFFLINE_ALPHA = 0.5f

/** Permission modes in plain words: "ask first", "accept edits", "plan"… */
@Composable
fun modeLabel(mode: String): String = when (mode) {
    "default" -> stringResource(R.string.mode_label_default)
    "acceptEdits" -> stringResource(R.string.mode_label_accept)
    "plan" -> stringResource(R.string.mode_label_plan)
    "auto" -> stringResource(R.string.mode_label_auto)
    "bypassPermissions" -> stringResource(R.string.mode_label_bypass)
    "dontAsk" -> stringResource(R.string.mode_label_dont_ask)
    // Codex's sandboxes (data/Codex.kt).
    "read-only" -> stringResource(R.string.cx_mode_label_read_only)
    "workspace-write" -> stringResource(R.string.cx_mode_label_can_edit)
    else -> mode
}

/** The session's state as a chip; [block] (what stops it replying) wins: PAUSED at a limit, SIGNED OUT in amber. */
@Composable
fun PhaseChip(s: Session, block: Blocked? = null) {
    if (block != null) {
        when (block.kind) {
            Blocked.LIMIT, Blocked.MODEL -> StatusChip(stringResource(R.string.state_paused), HN.inkDim)
            Blocked.LOGGED_OUT -> StatusChip(stringResource(R.string.state_signed_out), HN.amber)
            Blocked.NO_SUBSCRIPTION -> StatusChip(stringResource(R.string.state_no_plan), HN.amber)
            Blocked.ON_HOLD -> StatusChip(stringResource(R.string.state_on_hold), HN.amber)
            Blocked.NO_CREDIT -> StatusChip(stringResource(R.string.state_no_credit), HN.amber)
            // Another provider's: calm while it carries on by itself or waits for Continue, amber
            // while it waits on you (its line says why: "OpenRouter is out of credits").
            else -> StatusChip(stringResource(R.string.state_paused), if (block.resume?.armed == true || block.resume?.ready == true) HN.inkDim else HN.amber)
        }
        return
    }
    when (s.phase) {
        Phase.Starting -> StatusChip(stringResource(R.string.state_starting), HN.accent, live = true)
        Phase.Error -> StatusChip(stringResource(R.string.state_error), HN.danger)
        // A hollow point: over, where idle's is a dot in the same grey. Ended by a restart of the
        // Mac, it says so, behind the resume arrow in place of its point: writing picks it up again.
        Phase.Ended -> if (s.cutByRestart) StatusChip(stringResource(R.string.state_mac_restarted), HN.inkMuted, glyph = Glyph.Reload)
        else StatusChip(stringResource(R.string.state_ended), HN.inkDim, hollow = true)
        else -> when (s.state) {
            SessionState.Working -> StatusChip(stringResource(R.string.state_working), HN.accent, live = true)
            SessionState.NeedsYou -> StatusChip(stringResource(R.string.state_needs_you), HN.amber, filled = true)
            // Its main agent rests while agents it started still run: working, as everywhere
            // (Session.busy), with the agents' chip beside it, never IDLE next to "11 AGENTS".
            SessionState.Idle -> if (s.busy) StatusChip(stringResource(R.string.state_working), HN.accent, live = true)
            else StatusChip(stringResource(R.string.state_idle), HN.inkDim)
        }
    }
}

/** What the offline card says, for its dismissal (data/Attention.kt): another problem brings it back. */
internal fun offlineAttention(link: com.prudnikweb.hypernova.data.Link): String = "${link.problem}:${link.failedOver}"

/**
 * Can't reach the Mac, as an attention card: why, and when we try again under it; Retry now; the
 * routes tried, drawn; the connection log as a link.
 * Swiped away it stays away until the problem changes (the brand row's chip still says offline).
 */
@Composable
private fun OfflineCard(hub: Hub, modifier: Modifier = Modifier) {
    val link = hub.link
    val res = LocalContext.current.resources
    val now by produceState(System.currentTimeMillis(), link) {
        while (true) { value = System.currentTimeMillis(); delay(1000) }
    }
    val opener = com.prudnikweb.hypernova.ui.LocalOpener.current
    val retry = when {
        link.retrying -> stringResource(R.string.retrying_now)
        link.retryAt != null && link.retryAt - now >= 1000 -> stringResource(R.string.retrying_in, formatDuration(res, link.retryAt - now))
        link.retryAt != null -> stringResource(R.string.retrying_now)
        else -> null
    }
    AttentionCard(
        id = "offline", state = offlineAttention(link), tone = HN.danger, glyph = Glyph.Unlink,
        title = stringResource(R.string.cant_reach, hub.mac.name),
        line = com.prudnikweb.hypernova.data.linkProblemText(res.strings, link),
        stamp = retry,
        action = AttentionAction(stringResource(R.string.retry_now), hub::retry),
        links = listOfNotNull(
            AttentionAction(stringResource(R.string.connlog_open), opener.connectionLog),
        ),
        modifier = modifier,
        content = link.tried?.let { tried ->
            // What the last round tried, drawn (`LOCAL  REFUSED`, `REMOTE  NO ANSWER`).
            { com.prudnikweb.hypernova.ui.settings.RouteTriedRow(tried, showBase = hub.mac.via == com.prudnikweb.hypernova.data.Mac.VIA_REMOTE) }
        },
    )
}

/** The account card's key in the list and for its dismissal. */
internal const val ACCOUNT_CARD = "account"

/**
 * What the account card says, for its dismissal (data/Attention.kt): another state, reason or
 * limit (a new reset is a new episode) brings it back.
 */
internal fun accountAttention(a: Account, now: Long): String {
    val l = a.resting(now)
    return "${a.state}:${a.reason}:${l?.window}:${l?.resetsAt}"
}

/** Whether Home shows the account card: something is wrong now (a limit whose reset has passed is over). */
private fun accountCardShown(a: Account, now: Long): Boolean = when (a.state) {
    Account.OK -> false
    Account.LIMITED -> a.resting(now) != null
    Account.UNKNOWN -> a.text != null
    else -> true
}

/** "Continue on OpenRouter", or on the subscription for a session that's elsewhere now. */
@Composable
fun continueLabel(p: Provider): String =
    if (p.builtIn) stringResource(R.string.account_continue_subscription) else stringResource(R.string.account_continue_on, p.name)

/** What the account card says: its seam, the countdown, a heading and one line. */
private class AccountText(val seam: String, val trail: String?, val heading: String, val body: String?)

/**
 * The account's trouble on Home, in the offline card's place and shape: what happened, what it
 * means for the sessions, and the one or two things to do. Amber only when it needs the owner
 * (signed out, no plan, out of credits, on hold); a plain limit is calm, it ends by itself.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccountCard(hub: Hub, onOpen: (String) -> Unit, onNewSession: () -> Unit, modifier: Modifier = Modifier) {
    val a = hub.account
    val context = LocalContext.current
    val res = context.resources
    val opener = LocalOpener.current
    val appScope = LocalAppScope.current
    val toast = LocalToast.current
    // The countdown in the seam moves exactly when its text changes
    // (ui/fx/Countdown.kt): it used to look every 20 s and read 6:06 beside another's 5:59.
    val now = rememberCountdownNow(a.limit?.resetsAt)
    val mac = hub.mac.name
    val limit = a.resting(now)
    // The session that hit it, while it's still stopped: the card's actions carry that one on.
    val hit = a.sessionId?.let(hub::session)?.takeIf { it.activeBlock(a, hub.providers, now) != null }
    val other = hub.providers.healthyOther(a, hit?.providerId, now)
    var busy by remember { mutableStateOf(false) }
    fun act(block: suspend () -> Result<*>) {
        if (busy) return
        busy = true
        appScope.launch {
            block().onFailure { toast(it.message.orEmpty()) }
            busy = false
        }
    }
    val left = limit?.resetsAt?.let { formatDuration(res, (it - now).coerceAtLeast(0)) }
    fun at(t: Long) = AccountWords.atClock(context.strings, t, now)
    fun clock(t: Long) = AccountWords.clock(context.strings, t, now)
    val text = when (a.state) {
        Account.LIMITED -> {
            val l = limit ?: return
            val label = AccountWords.label(context.strings, l)
            val until = l.resetsAt
            when {
                l.usingCredits -> AccountText(label, left?.let { stringResource(R.string.resets_in, it) }, stringResource(R.string.account_on_credits_title), until?.let { stringResource(R.string.account_on_credits_body, clock(it)) })
                l.window == "seven_day" -> AccountText(label, left?.let { stringResource(R.string.account_returns_in, it) }, stringResource(R.string.account_week_title), until?.let { stringResource(R.string.account_week_body, at(it)) })
                l.window == "model" -> {
                    val model = AccountWords.model(l)
                    AccountText(
                        label, left?.let { stringResource(R.string.resets_in, it) },
                        if (model != null && until != null) stringResource(R.string.account_model_title, model, clock(until)) else stringResource(R.string.account_model_title_plain, label),
                        stringResource(R.string.account_model_body),
                    )
                }
                // The extra usage's own limit (a monthly cap, say): not the plan's 5 hours.
                l.window == "credits" -> AccountText(
                    label, left?.let { stringResource(R.string.resets_in, it) },
                    if (until != null) stringResource(R.string.account_rest_title, clock(until)) else label,
                    stringResource(R.string.account_credits_limit_body),
                )
                else -> AccountText(
                    label, left?.let { stringResource(R.string.resets_in, it) },
                    if (until != null) stringResource(R.string.account_rest_title, clock(until)) else label,
                    l.autoResumeAt?.takeIf { it > now }?.let { stringResource(R.string.account_rest_body_auto, at(it)) } ?: stringResource(R.string.account_rest_body),
                )
            }
        }
        Account.NO_CREDIT -> AccountText(
            stringResource(R.string.account_seam_credits), left?.let { stringResource(R.string.resets_in, it) },
            stringResource(R.string.account_credits_title),
            stringResource(
                when (a.reason) {
                    "spend_cap" -> R.string.account_credits_body_cap
                    "api_credit" -> R.string.account_credits_body_api
                    else -> R.string.account_credits_body
                },
            ),
        )
        Account.LOGGED_OUT -> AccountText(
            stringResource(R.string.account_seam_signed_out), null,
            stringResource(R.string.account_signed_out_title, mac),
            stringResource(
                when (a.reason) {
                    "expired" -> R.string.account_signed_out_expired
                    "revoked" -> R.string.account_signed_out_revoked
                    // Turned down: a lost login and an ended plan look the same from here.
                    "rejected" -> R.string.account_signed_out_rejected
                    else -> R.string.account_signed_out_body
                },
            ),
        )
        Account.NO_SUBSCRIPTION -> AccountText(
            stringResource(R.string.account_seam_no_plan), null,
            stringResource(
                when (a.reason) {
                    "ended", "trial_ended" -> R.string.account_no_plan_ended
                    "downgraded", "org_disabled" -> R.string.account_no_plan_cover
                    // A login the server turned down can't tell an ended plan from a lost login.
                    else -> R.string.account_no_plan_maybe
                },
            ),
            stringResource(if (a.reason == "org_disabled") R.string.account_no_plan_org else R.string.account_no_plan_body),
        )
        Account.ON_HOLD -> AccountText(
            stringResource(R.string.account_seam_on_hold), null,
            stringResource(R.string.account_on_hold_title), stringResource(R.string.account_on_hold_body),
        )
        else -> AccountText(stringResource(R.string.account_seam_unknown), null, stringResource(R.string.account_unknown_title), a.text)
    }
    val needsYou = a.needsYou
    // The conversation goes on elsewhere: the session that hit it, a new one, or first a provider.
    val goOn = when {
        other != null && hit != null -> AttentionAction(continueLabel(other), { act { hub.switchProvider(hit.id, other.id).onSuccess { onOpen(it) } } })
        other != null -> AttentionAction(stringResource(R.string.account_new_on, other.name), onNewSession)
        else -> AttentionAction(stringResource(R.string.account_add_provider), opener.providers, glyph = Glyph.Plus)
    }
    val usage = AttentionAction(stringResource(R.string.account_usage_link), { openLink(context, AccountWords.USAGE_URL) }, glyph = Glyph.Globe, description = stringResource(R.string.a11y_account_usage_link))
    var action: AttentionAction? = null
    var links = emptyList<AttentionAction>()
    val signingIn = a.login != null
    // Sign in was tapped: subscription or API, in the card (null: it wasn't; true: for the Mac's window).
    var signInFor by remember { mutableStateOf<Boolean?>(null) }
    val choosing = signInFor != null
    when {
        signingIn || choosing -> Unit
        a.state == Account.LOGGED_OUT -> {
            action = AttentionAction(stringResource(R.string.account_sign_in), { signInFor = false })
            // Signing in on the computer opens a terminal window there: a Mac's, never a server's.
            links = listOfNotNull(
                if (hub.mac.has(com.prudnikweb.hypernova.data.Mac.FEATURE_OPEN_WINDOW)) AttentionAction(stringResource(R.string.account_sign_in_mac), { signInFor = true }, glyph = Glyph.Laptop) else null,
                goOn,
            )
        }
        a.state == Account.LIMITED -> {
            val l = limit
            val model = AccountWords.model(l)
            when {
                l?.usingCredits == true -> links = listOf(usage)
                l?.window == "model" -> {
                    if (hit != null) {
                        // The other everyday model: Opus resting means Sonnet, and the other way round.
                        val to = if (model.equals("sonnet", ignoreCase = true)) "opus" else "sonnet"
                        action = AttentionAction(stringResource(R.string.account_switch_model, to.replaceFirstChar { it.uppercase() }), { act { hub.send(hit.id, "/model $to").onSuccess { onOpen(it) } } })
                    }
                    links = listOf(usage)
                }
                else -> { action = goOn; links = listOf(usage) }
            }
        }
        a.state == Account.NO_CREDIT -> {
            action = AttentionAction(stringResource(R.string.account_add_funds), { openLink(context, if (a.reason == "api_credit") AccountWords.API_BILLING_URL else AccountWords.USAGE_URL) })
            links = listOf(goOn)
        }
        a.state == Account.NO_SUBSCRIPTION -> {
            // Short, with a globe like Usage, so it fits beside the words.
            action = AttentionAction(stringResource(R.string.account_renew_short), { openLink(context, AccountWords.RENEW_URL) }, glyph = Glyph.Globe, description = stringResource(R.string.account_renew))
            links = listOf(goOn, AttentionAction(stringResource(R.string.account_sign_in_again), { signInFor = false }))
        }
        a.state == Account.ON_HOLD -> {
            action = AttentionAction(stringResource(R.string.account_view_details), { openLink(context, AccountWords.link(a.text, AccountWords.HOLD_URL)) })
            links = listOf(goOn, AttentionAction(stringResource(R.string.account_check), { act { hub.checkAccount() } }))
        }
        else -> action = AttentionAction(stringResource(R.string.account_check), { act { hub.checkAccount() } })
    }
    AttentionCard(
        id = ACCOUNT_CARD, state = accountAttention(a, now),
        tone = if (needsYou) HN.amber else HN.accentDim,
        glyph = when (a.state) {
            Account.NO_CREDIT -> Glyph.Note
            Account.LOGGED_OUT, Account.NO_SUBSCRIPTION, Account.ON_HOLD -> Glyph.Person
            else -> null
        },
        title = text.heading, line = text.body, stamp = text.trail,
        action = action, links = links,
        // A sign-in under way stays until it's done or cancelled.
        dismissible = !signingIn && !choosing,
        modifier = modifier,
        content = if (signingIn || choosing) ({ SignInPanel(hub, mac, choosing = choosing, onMac = signInFor == true, onCancel = { signInFor = null }) }) else null,
    )
}

/**
 * Signing Claude Code in again, from here: Sign in asks subscription or API, opens its sign-in page
 * on this phone and takes the code the page shows back to the Mac; or it runs in a terminal on the
 * Mac, where there's one to open. Each step of the sign-in shows as it happens; once it works, the
 * account card goes. [choosing]: it starts at that question ([onMac]: for the Mac's window).
 * [onCancel]: its Cancel was tapped, at the question or during a sign-in.
 * [more]: pills for another way on (another provider), beside Sign in until a sign-in starts.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SignInPanel(hub: Hub, mac: String, modifier: Modifier = Modifier, choosing: Boolean = false, onMac: Boolean = false, onCancel: () -> Unit = {}, more: (@Composable () -> Unit)? = null) {
    val login = hub.account.login
    // The question's up, and for which way (true: the Mac's window); null: it isn't.
    var asking by remember { mutableStateOf(if (choosing) onMac else null) }
    val context = LocalContext.current
    val appScope = LocalAppScope.current
    val toast = LocalToast.current
    var busy by remember { mutableStateOf(false) }
    // A live, single-use credential: kept in memory only, never in the saved state.
    var code by remember { mutableStateOf("") }
    fun act(block: suspend () -> Result<*>) {
        if (busy) return
        busy = true
        appScope.launch {
            block().onFailure { toast(it.message.orEmpty()) }
            busy = false
        }
    }
    fun send() {
        val c = code.trim()
        if (c.isEmpty()) return
        act { hub.sendSignInCode(c).onSuccess { code = "" } }
    }
    // Signed in already (a /login, to change account): asked for, or the server turns it away.
    fun start(window: Boolean, console: Boolean) = act { hub.signIn(onMac = window, console = console, again = hub.account.state == Account.OK) }
    val cancel: @Composable () -> Unit = {
        Pill(stringResource(R.string.cancel), { onCancel(); act { hub.cancelSignIn() } }, kind = PillKind.Ghost, height = 36.dp)
    }
    val forWindow = asking
    Column(modifier.fillMaxWidth()) {
        when {
            login == null && forWindow != null -> {
                HText(stringResource(R.string.signin_choice_title), style = Type.small, color = HN.inkMuted)
                Spacer(Modifier.height(10.dp))
                SignInOption(stringResource(R.string.signin_subscription), stringResource(R.string.signin_subscription_detail)) { start(forWindow, console = false) }
                Spacer(Modifier.height(6.dp))
                SignInOption(stringResource(R.string.signin_console), stringResource(R.string.signin_console_detail)) { start(forWindow, console = true) }
                Spacer(Modifier.height(6.dp))
                Pill(stringResource(R.string.cancel), { asking = null; onCancel() }, kind = PillKind.Ghost, height = 36.dp)
            }
            login == null -> FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill(stringResource(R.string.account_sign_in), { asking = false }, kind = PillKind.Primary, height = 40.dp)
                // Signing in on the computer opens a terminal window there: a Mac's, never a server's.
                if (hub.mac.has(com.prudnikweb.hypernova.data.Mac.FEATURE_OPEN_WINDOW)) Pill(stringResource(R.string.account_sign_in_mac), { asking = true }, kind = PillKind.Ghost, height = 40.dp, leading = Glyph.Laptop)
                more?.invoke()
            }
            login.state == "starting" -> LoadingLine(stringResource(R.string.signin_starting, mac))
            login.state == "finishing" -> LoadingLine(stringResource(R.string.signin_finishing))
            login.state == "failed" -> {
                HText(login.error ?: stringResource(R.string.signin_failed), style = Type.small, color = HN.danger)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Pill(stringResource(R.string.try_again), { start(login.onMac, login.console) }, kind = PillKind.Outline, height = 40.dp)
                    cancel()
                }
            }
            login.onMac -> {
                LoadingLine(stringResource(R.string.signin_on_mac))
                Spacer(Modifier.height(8.dp))
                cancel()
            }
            else -> {
                // A code the sign-in turned down says so here, and the field is ready for the next one.
                if (login.error != null) HText(login.error, style = Type.small, color = HN.danger)
                else HText(stringResource(R.string.signin_steps), style = Type.small, color = HN.inkMuted)
                Spacer(Modifier.height(12.dp))
                if (login.url != null) {
                    Pill(stringResource(R.string.signin_open_page), { openLink(context, login.url) }, Modifier.fillMaxWidth(), kind = PillKind.Primary, height = 44.dp, leading = Glyph.Globe)
                    Spacer(Modifier.height(10.dp))
                }
                val hint = stringResource(R.string.signin_code_hint)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Field(
                        code, { code = it }, Modifier.weight(1f), placeholder = hint, mono = true, label = hint,
                        keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                        onDone = ::send,
                    )
                    Spacer(Modifier.width(8.dp))
                    // Coming back from the browser with the code copied: one tap puts it in, the next sends it.
                    if (code.isBlank()) {
                        val nothing = stringResource(R.string.signin_nothing_to_paste)
                        Pill(stringResource(R.string.signin_paste), {
                            val clip = clipboardText(context)?.trim()?.takeIf { it.isNotEmpty() && '\n' !in it }
                            if (clip != null) code = clip else toast(nothing)
                        }, kind = PillKind.Outline, height = 48.dp)
                    } else {
                        Pill(stringResource(R.string.send), ::send, kind = PillKind.Primary, height = 48.dp)
                    }
                }
                Spacer(Modifier.height(6.dp))
                cancel()
            }
        }
    }
}

/** One answer to subscription or API: its name and what it means, a tap starts that sign-in. */
@Composable
private fun SignInOption(label: String, detail: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .glassChoice(pressed, 12.dp)
            .clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        HText(label, style = Type.body, color = HN.ink)
        HText(detail, style = Type.small, color = HN.inkDim)
    }
}

/**
 * What the list shows when it isn't everything (a project from a shortcut, or Home's filter): a glass
 * chip with [label] (filterChipLabel) and a cross; tapping it shows everything again. Beside it, in
 * amber, how many sessions it leaves out need you ("2 need you elsewhere"; [home], Home's filter on:
 * "2 need you, hidden"), which also shows everything.
 */
@Composable
private fun FilterRow(label: String, home: Boolean, elsewhere: Int, onClear: () -> Unit, modifier: Modifier = Modifier) {
    val view = LocalView.current
    val clear = stringResource(R.string.a11y_filter_clear)
    // Home's filter's label already starts with "Showing:".
    val showing = if (home) label else stringResource(R.string.a11y_filter_showing, label)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f, fill = false)
                .semantics { contentDescription = showing }
                .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClickLabel = clear) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onClear()
                }
                // A 36dp capsule in a 48dp touch target.
                .padding(vertical = 6.dp)
                .heightIn(min = 36.dp)
                .frostedGlass(HN.accent, glowX = 16.dp, dense = true)
                .padding(start = 13.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(6.dp).background(HN.accent, androidx.compose.foundation.shape.CircleShape))
            Spacer(Modifier.width(9.dp))
            HText(label.uppercase(), style = Type.label, color = HN.ink, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(10.dp))
            com.prudnikweb.hypernova.ui.components.Icon(Glyph.Cross, size = 12.dp, color = HN.inkMuted)
        }
        if (elsewhere > 0) {
            Spacer(Modifier.width(12.dp))
            HText(
                pluralStringResource(if (home) R.plurals.filter_waiting_hidden else R.plurals.filter_waiting_elsewhere, elsewhere, elsewhere),
                style = Type.label.copy(letterSpacing = Type.label.letterSpacing * 0.5f), color = HN.amber, maxLines = 1,
                modifier = Modifier
                    .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClickLabel = clear, onClick = onClear)
                    .padding(vertical = 14.dp),
            )
        }
    }
}

/** A provider in trouble, and how many live sessions are on it. */
private class Troubled(val provider: Provider, val sessions: Int)

/**
 * The providers Home shows a card for: credit or a key are the owner's to fix, so always; a rate
 * limit or an outage pass by themselves, so only while sessions on it wait.
 */
private fun troubledProviders(providers: List<Provider>, sessions: List<Session>): List<Troubled> = providers.mapNotNull { p ->
    val st = p.status ?: return@mapNotNull null
    if (p.builtIn) return@mapNotNull null
    val on = sessions.count { it.providerId == p.id && it.phase != Phase.Ended }
    if (com.prudnikweb.hypernova.data.ProviderWords.needsYou(st) || on > 0) Troubled(p, on) else null
}

private const val OPENROUTER_CREDITS = "https://openrouter.ai/settings/credits"

/** The removed provider's card: its key in the list and for its dismissal. */
private const val REMOVED_CARD = "provider:removed"

/** Live sessions stopped because their provider was deleted: on a provider the list no longer has. */
internal fun removedProviderSessions(providers: List<Provider>, sessions: List<Session>): List<Session> {
    if (providers.isEmpty()) return emptyList()
    return sessions.filter { s ->
        s.phase != Phase.Ended && s.blocked?.kind == Blocked.PROVIDER && s.providerId != null && providers.none { it.id == s.providerId }
    }
}

/**
 * Sessions whose provider was removed, as one attention card: they can't reply until each is moved
 * to another provider (its chat offers that). One session: the pill opens it.
 */
@Composable
private fun RemovedProviderCard(sessions: List<Session>, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val one = sessions.singleOrNull()
    AttentionCard(
        id = REMOVED_CARD, state = sessions.size.toString(), tone = HN.amber, glyph = Glyph.Key,
        title = stringResource(R.string.provider_removed_title),
        line = pluralStringResource(R.plurals.provider_removed_line, sessions.size, sessions.size),
        action = one?.let { s -> AttentionAction(stringResource(R.string.open_session_short), { onOpen(s.id) }) },
        modifier = modifier,
    )
}

/**
 * A prompt typed while the Mac was away, whose session the Mac no longer has: it stays here, as an
 * attention card, to start a new session with ("Start a new session with it") or to remove.
 */
@Composable
private fun GonePromptCard(hub: Hub, w: Item.User, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val id = w.waitingId ?: return
    val appScope = LocalAppScope.current
    val toast = LocalToast.current
    AttentionCard(
        id = "gone:$id", state = "gone", tone = HN.amber, glyph = Glyph.Laptop,
        title = stringResource(R.string.waiting_orphan_title),
        line = w.text,
        action = AttentionAction(stringResource(R.string.waiting_start_new), {
            appScope.launch { hub.startFromWaiting(id).onSuccess(onOpen).onFailure { toast(it.message.orEmpty()) } }
        }),
        links = listOf(AttentionAction(stringResource(R.string.waiting_remove), { hub.removeWaiting(id) })),
        dismissible = false,
        modifier = modifier,
    )
}

/** What a provider's card says, for its dismissal (data/Attention.kt): another kind of trouble brings it back. */
internal fun providerAttention(st: com.prudnikweb.hypernova.data.ProviderStatus): String = "${st.state}:${st.budget}"

/**
 * A provider's trouble on Home, as an attention card (owner, 2026-10-18: errors are a card with a
 * way to fix them): what's wrong, what it means for the sessions on it, and
 * its one fix as the pill (Fix the key, Add credits). A tap on the card opens that provider's
 * settings. Amber while it's the owner's to fix; a rate limit or an outage passes by itself, calm.
 */
@Composable
private fun ProviderCard(t: Troubled, modifier: Modifier = Modifier) {
    val p = t.provider
    val st = p.status ?: return
    val context = LocalContext.current
    val opener = LocalOpener.current
    val needsYou = com.prudnikweb.hypernova.data.ProviderWords.needsYou(st)
    val now = rememberCountdownNow(st.resetsAt)
    val title = when (st.state) {
        com.prudnikweb.hypernova.data.ProviderStatus.BAD_KEY -> stringResource(R.string.provider_card_bad_key, p.name)
        com.prudnikweb.hypernova.data.ProviderStatus.NO_CREDIT -> stringResource(if (st.budget) R.string.provider_card_budget else R.string.provider_card_no_credit, p.name)
        com.prudnikweb.hypernova.data.ProviderStatus.LIMITED -> stringResource(R.string.provider_card_limited, p.name)
        com.prudnikweb.hypernova.data.ProviderStatus.DOWN -> stringResource(R.string.provider_card_down, p.name)
        else -> stringResource(R.string.provider_card_other, p.name)
    }
    val body = when (st.state) {
        com.prudnikweb.hypernova.data.ProviderStatus.BAD_KEY -> stringResource(R.string.provider_card_bad_key_body)
        com.prudnikweb.hypernova.data.ProviderStatus.NO_CREDIT -> stringResource(R.string.provider_card_no_credit_body)
        com.prudnikweb.hypernova.data.ProviderStatus.LIMITED -> st.resetsAt?.takeIf { it > now }
            ?.let { stringResource(R.string.provider_card_limited_body, com.prudnikweb.hypernova.data.AccountWords.atClock(context.strings, it, now)) }
            ?: stringResource(R.string.provider_no_reset)
        com.prudnikweb.hypernova.data.ProviderStatus.DOWN -> stringResource(R.string.provider_down_line)
        else -> st.text.takeIf { it.isNotBlank() }
    }
    val credits = st.state == com.prudnikweb.hypernova.data.ProviderStatus.NO_CREDIT && !st.budget && p.kind == "openrouter"
    val settings = { opener.provider(p.id, p.kind) }
    AttentionCard(
        id = "provider:${p.id}", state = providerAttention(st),
        tone = if (needsYou) HN.amber else HN.accentDim,
        glyph = when (st.state) {
            com.prudnikweb.hypernova.data.ProviderStatus.BAD_KEY -> Glyph.Key
            com.prudnikweb.hypernova.data.ProviderStatus.NO_CREDIT -> Glyph.Note
            com.prudnikweb.hypernova.data.ProviderStatus.LIMITED -> Glyph.Timer
            com.prudnikweb.hypernova.data.ProviderStatus.DOWN -> Glyph.Unlink
            else -> null
        },
        title = title, line = body,
        // How many of the list's sessions it holds, as a figure under the line.
        stamp = if (t.sessions > 0) pluralStringResource(R.plurals.provider_card_paused, t.sessions, t.sessions) else null,
        stampGlyph = null,
        action = when {
            st.state == com.prudnikweb.hypernova.data.ProviderStatus.BAD_KEY -> AttentionAction(stringResource(R.string.provider_fix_key), settings)
            credits -> AttentionAction(stringResource(R.string.provider_add_credits), { openLink(context, OPENROUTER_CREDITS) }, glyph = Glyph.Globe)
            needsYou -> AttentionAction(stringResource(R.string.provider_fix), settings)
            // A rate limit or an outage passes by itself: no pill; the card opens its settings.
            else -> null
        },
        onClick = settings,
        modifier = modifier,
    )
}

/**
 * No sessions: say how to get one (or that we're still connecting). With ended ones in History,
 * "Nothing running right now" and the way there, rather than "No sessions yet".
 */
@Composable
private fun EmptyCard(hub: Hub, onHistory: () -> Unit, modifier: Modifier = Modifier) {
    val ended = remember(hub.sessions) { hub.sessions.any { it.phase == Phase.Ended } }
    GlassCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            if (hub.link.state == LinkState.Connecting) {
                com.prudnikweb.hypernova.ui.components.LoadingLine(stringResource(R.string.connecting_to, hub.mac.name))
            } else if (ended) {
                HText(stringResource(R.string.empty_quiet_title), style = Type.heading, color = HN.ink)
                Spacer(Modifier.height(4.dp))
                HText(stringResource(R.string.empty_quiet_body), style = Type.small, color = HN.inkMuted)
                com.prudnikweb.hypernova.ui.components.AttentionLinks(listOf(AttentionAction(stringResource(R.string.empty_open_history), onHistory)), Modifier.padding(top = 4.dp))
            } else {
                HText(stringResource(R.string.empty_title), style = Type.heading, color = HN.ink)
                Spacer(Modifier.height(4.dp))
                // What to run in a terminal: claude, codex, or either (the shell's codex is there only
                // while Codex is on; before that, the first Codex session turns it on).
                val claudeHere = com.prudnikweb.hypernova.data.AgentLead.claudeAvailable(hub.claude)
                val codexOn = com.prudnikweb.hypernova.data.AgentLead.codexInUse(hub.codex)
                val body = when {
                    claudeHere && codexOn -> R.string.empty_body_both
                    claudeHere -> R.string.empty_body
                    codexOn -> R.string.empty_body_codex
                    hub.codex?.available == true -> R.string.empty_body_codex_off
                    else -> R.string.empty_body
                }
                HText(stringResource(body), style = Type.small, color = HN.inkMuted)
            }
        }
    }
}

@Composable
fun ago(t: Long, now: Long): String {
    val s = ((now - t) / 1000).coerceAtLeast(0)
    return when {
        s < 45 -> stringResource(R.string.ago_now)
        s < 3600 -> stringResource(R.string.ago_minutes, maxOf(1L, s / 60))
        s < 86400 -> stringResource(R.string.ago_hours, s / 3600)
        else -> stringResource(R.string.ago_days, s / 86400)
    }
}

/** A Completed card's stamp: "5m ago", "2h ago", "yesterday" ([Finished]). */
@Composable
private fun finishedAgo(t: Long, now: Long): String = when (val f = Finished.of(t, now)) {
    Finished.Now -> stringResource(R.string.done_ago_now)
    is Finished.Minutes -> stringResource(R.string.done_ago_minutes, f.n)
    is Finished.Hours -> stringResource(R.string.done_ago_hours, f.n)
    Finished.Yesterday -> stringResource(R.string.done_ago_yesterday)
    is Finished.Days -> stringResource(R.string.done_ago_days, f.n)
}

/** "Session c7, finished 5 minutes ago." */
private fun finishedSaid(res: android.content.res.Resources, t: Long, now: Long): String {
    val ago = when (val f = Finished.of(t, now)) {
        Finished.Now -> res.getString(R.string.meta_ago_now)
        is Finished.Minutes -> res.getQuantityString(R.plurals.meta_ago_minutes, f.n, f.n)
        is Finished.Hours -> res.getQuantityString(R.plurals.meta_ago_hours, f.n, f.n)
        Finished.Yesterday -> res.getString(R.string.done_ago_yesterday)
        is Finished.Days -> res.getQuantityString(R.plurals.meta_ago_days, f.n, f.n)
    }
    return res.getString(R.string.meta_finished_said, ago)
}

/** The sessions of [project] (a launcher shortcut's), or all of them when there's none. */
private fun ofProject(sessions: List<Session>, project: String?): List<Session> =
    if (project == null) sessions else sessions.filter { it.project == project }

/** A quiet outline chip on a card: its word, in tracking capitals. */
@Composable
private fun OutlineChip(text: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .frostedGlass(null, glowX = 11.dp, tint = color)
            .heightIn(min = 22.dp)
            .padding(horizontal = 9.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        HText(text.uppercase(), style = Type.label.copy(letterSpacing = Type.label.letterSpacing * 0.75f), color = color, maxLines = 1)
    }
}
