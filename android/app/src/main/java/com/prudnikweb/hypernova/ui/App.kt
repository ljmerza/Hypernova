// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import com.prudnikweb.hypernova.ui.settings.AgentEnvScreen
import com.prudnikweb.hypernova.ui.settings.AgentFormScreen
import com.prudnikweb.hypernova.data.EngineLead
import com.prudnikweb.hypernova.ui.settings.AgentRawScreen
import com.prudnikweb.hypernova.ui.settings.AgentRulesScreen
import com.prudnikweb.hypernova.ui.session.AgentScreen
import com.prudnikweb.hypernova.ui.settings.AgentSettingsScreen
import com.prudnikweb.hypernova.data.AppUpgrader
import com.prudnikweb.hypernova.ui.fx.AtlasBackground
import androidx.activity.compose.BackHandler
import android.os.Build
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.ui.components.ConfirmDialog
import com.prudnikweb.hypernova.ui.settings.ConnectionLogScreen
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.DebugLog
import com.prudnikweb.hypernova.ui.home.Everywhere
import com.prudnikweb.hypernova.ui.files.FileViewer
import com.prudnikweb.hypernova.ui.files.FilesScreen
import com.prudnikweb.hypernova.ui.fx.Grain
import android.view.HapticFeedbackConstants
import dev.chrisbanes.haze.HazeState
import com.prudnikweb.hypernova.ui.home.HomeScreen
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.StationViewModel
import com.prudnikweb.hypernova.ui.components.LinkConfirmHost
import com.prudnikweb.hypernova.ui.chat.LinkHandler
import com.prudnikweb.hypernova.data.ReachState
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.components.LocalHaze
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.components.LocalTabsAsk
import com.prudnikweb.hypernova.ui.components.LocalTabsRoom
import com.prudnikweb.hypernova.ui.components.LocalToastNow
import androidx.compose.ui.platform.LocalView
import com.prudnikweb.hypernova.data.MarkReadOnScreen
import com.prudnikweb.hypernova.ui.settings.McpEditScreen
import com.prudnikweb.hypernova.ui.settings.McpServerScreen
import com.prudnikweb.hypernova.ui.settings.McpServersScreen
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.data.Navigator
import com.prudnikweb.hypernova.ui.home.NewSessionSheet
import com.prudnikweb.hypernova.data.Alert
import com.prudnikweb.hypernova.ui.components.NoticeHost
import com.prudnikweb.hypernova.ui.onboarding.OfferScreen
import com.prudnikweb.hypernova.ui.onboarding.Onboarding
import com.prudnikweb.hypernova.ui.onboarding.PairScreen
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.ui.voice.PhoneVoiceTyping
import com.prudnikweb.hypernova.ui.settings.PluginBrowseScreen
import com.prudnikweb.hypernova.ui.settings.PluginScreen
import com.prudnikweb.hypernova.ui.settings.PluginsScreen
import com.prudnikweb.hypernova.ui.fx.ProvideAmbientClock
import com.prudnikweb.hypernova.ui.settings.ProviderEditScreen
import com.prudnikweb.hypernova.ui.settings.ProvidersScreen
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Screen
import com.prudnikweb.hypernova.ui.settings.ScheduledScreen
import com.prudnikweb.hypernova.ui.home.ServerChoice
import com.prudnikweb.hypernova.ui.session.SessionScreen
import com.prudnikweb.hypernova.ui.settings.SettingsLink
import com.prudnikweb.hypernova.ui.home.SettingsPageBar
import com.prudnikweb.hypernova.ui.settings.SettingsSubPage
import com.prudnikweb.hypernova.ui.settings.SettingsTab
import com.prudnikweb.hypernova.ui.share.ShareStart
import com.prudnikweb.hypernova.ui.home.SheetScrim
import com.prudnikweb.hypernova.ui.home.SignInSheet
import com.prudnikweb.hypernova.ui.settings.SkillsScreen
import com.prudnikweb.hypernova.ui.settings.StatisticsScreen
import com.prudnikweb.hypernova.ui.home.Tab
import com.prudnikweb.hypernova.ui.term.TerminalScreen
import com.prudnikweb.hypernova.ui.tips.TipsScreen
import com.prudnikweb.hypernova.ui.components.ToastHost
import com.prudnikweb.hypernova.ui.components.ToastNow
import com.prudnikweb.hypernova.ui.onboarding.UnpairedScreen
import com.prudnikweb.hypernova.ui.update.UpdateBannerHost
import com.prudnikweb.hypernova.data.Allowance
import com.prudnikweb.hypernova.ui.web.WebPageHost
import com.prudnikweb.hypernova.ui.components.Z
import com.prudnikweb.hypernova.data.codexFirst
import dev.chrisbanes.haze.hazeSource
import com.prudnikweb.hypernova.data.inSettings
import com.prudnikweb.hypernova.data.isSettingsPage
import com.prudnikweb.hypernova.ui.home.rememberHomeTab
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.data.strings
import com.prudnikweb.hypernova.data.upgradeAlert
import com.prudnikweb.hypernova.data.upgradeAlerted
import java.security.MessageDigest

/** How any screen asks for the notification permission (or opens its settings page once refused). */
val LocalAskNotifications: ProvidableCompositionLocal<() -> Unit> = staticCompositionLocalOf { {} }

/** The root of the app's screens: the chart, the screen the stack says, the sheet, pairing, dialogs and banners. */
@Composable
fun App(vm: StationViewModel, askNotifications: () -> Unit) {
    val ui = rememberRootUi()
    val hub = vm.hub
    val nav = vm.nav
    val route = nav.current
    val unpaired = vm.live?.reach?.condition == ReachState.Unenrolled
    val adding = vm.addingServer && vm.pairFlow == null
    val covered = vm.pairFlow != null || unpaired || adding

    // The two rules that hold at every composition.
    val focus = ui.focus
    if (focus != null && !hasAliveIn(hub, focus)) ui.focus = null
    if (hub == null && ui.sheetOpen) ui.sheetOpen = false

    val scope = rememberCoroutineScope()
    val haze = remember { HazeState() }
    val opener = remember(hub, nav) { rootOpener(vm, hub, nav, ui, scope) }
    val links = remember(opener) { LinkHandler(opener) }
    val toast = remember(vm) { { text: String -> vm.showToast(text) } }
    val toastNow = remember(vm) { ToastNow({ vm.toast?.content }, vm::dismissToast) }
    val confirm = remember(vm) { { c: AreYouSure -> vm.confirm = c } }

    val leads = hub?.codexFirst == true
    val codex = hub?.codex
    val usage = hub?.allowance
    val lead = remember(hub, leads, codex, usage) {
        when {
            hub == null -> null
            leads -> EngineLead.codexSunAllowance(codex, System.currentTimeMillis())
            else -> usage
        }
    }

    ProvideAmbientClock(vm.clock) {
        CompositionLocalProvider(
            LocalUriHandler provides links,
            LocalHaze provides haze,
            LocalToast provides toast,
            LocalOpener provides opener,
            LocalToastNow provides toastNow,
            LocalConfirm provides confirm,
            LocalAppScope provides vm.appScope,
            LocalAskNotifications provides askNotifications,
            LocalVoiceTyping provides PhoneVoiceTyping,
        ) {
            RootByItself(vm, hub, ui, lead)
            Box(Modifier.fillMaxSize()) {
                // 1. The chart, the same one under every screen.
                RootChart(week = lead?.weeklyWindow ?: 0f, full = route == Screen.Front && hub != null && !covered, haze = haze)

                // Back for the root: registered before the screens, so their own handlers come first.
                BackHandler(enabled = ui.sheetOpen || nav.count > 1 || ui.focus != null) {
                    when {
                        ui.sheetOpen -> ui.sheetOpen = false
                        nav.back() -> Unit
                        else -> ui.focus = null
                    }
                }

                // 2. The screen.
                when {
                    adding || (!covered && hub == null) -> if (vm.offeredLink == null) {
                        Onboarding(onPaste = vm::handleLink, onClose = if (adding && hub != null) ({ vm.addServer(false) }) else null)
                    }
                    !covered && hub != null -> RootScreens(vm, hub, ui, opener)
                    else -> Unit
                }

                // 3. The New session sheet.
                if (hub != null && !covered) RootSheet(vm, hub, ui)

                // 4. Signing in.
                if (ui.signingIn && hub != null) SignInSheet(hub, onDismiss = { ui.signingIn = false })

                // 5. Unpaired.
                val live = vm.live
                if (unpaired && live != null && !adding) UnpairedScreen(macName = live.computer.name, onPairAgain = vm::pairAgain)

                // 6. The pairing steps.
                vm.pairFlow?.let { flow ->
                    PairScreen(
                        flow,
                        onRetry = vm::pair,
                        onClose = vm::closePairFlow,
                        onDone = { vm.closePairFlow(); askNotifications() },
                    )
                }

                // 7. The confirm dialog.
                RootConfirm(vm)

                // 8, 9.
                LinkConfirmHost(links, toast)
                ToastHost(vm.toast, onDismiss = vm::dismissToast)

                // 10, 11. Banners.
                RootBanners(vm, hub, ui, opener)
                UpdateBannerHost(covered = vm.notice != null)

                // 12. "Add this server?" over everything.
                vm.offeredLink?.let { OfferScreen(it, onAdd = vm::acceptOffer, onCancel = vm::declineOffer) }

                // 13.
                Grain(Modifier.fillMaxSize())
            }
        }
    }
}

// ---- the root's own state ----

private const val CHART_DIMMED = 0.42f

/** The tab bar's height before it's measured (the navigation bar's inset is added to it). */
private val TAB_BAR_GUESS = 72.dp

/** How long a tapped notification's session is waited for: its computer's link, then the session itself. */
private const val CONNECT_WAIT_MS = 30_000L
private const val ARRIVE_WAIT_MS = 10_000L

/** Between the two buzzes of a limit. */
private const val SECOND_BUZZ_MS = 90L

private class RootUi(
    sheetOpen: MutableState<Boolean>,
    sheetProject: MutableState<String?>,
    sheetLaunch: MutableState<Long>,
    sheetServer: MutableState<String?>,
    focus: MutableState<String?>,
    tabTaps: MutableState<Int>,
    val homeTab: MutableState<Tab>,
) {
    var sheetOpen by sheetOpen
    var sheetProject by sheetProject
    var sheetLaunch by sheetLaunch
    var sheetServer by sheetServer

    /** The one project Home lists (a project's name); null: all. */
    var focus by focus

    /** Tab taps on Settings' pages: Home's Settings tab is made anew on each. */
    var tabTaps by tabTaps

    val toTop = mutableStateOf(false)
    val toAccount = mutableStateOf(false)
    var signingIn by mutableStateOf(false)

    /** A preview is being asked for (one at a time). */
    var previewAsking = false

    /** A Settings page's ask-first, for the tab bar. */
    val tabsAsk: MutableState<((go: () -> Unit) -> Unit)?> = mutableStateOf(null)

    /** The tab bar's measured height; 0 until measured. */
    var tabBarHeight by mutableStateOf(0.dp)

    fun openSheet(project: String?, server: String?) {
        sheetProject = project
        sheetServer = server
        sheetOpen = true
    }
}

@Composable
private fun rememberRootUi(): RootUi {
    val sheetOpen = rememberSaveable { mutableStateOf(false) }
    val sheetProject = rememberSaveable { mutableStateOf<String?>(null) }
    val sheetLaunch = rememberSaveable { mutableLongStateOf(0L) }
    val sheetServer = rememberSaveable { mutableStateOf<String?>(null) }
    val focus = rememberSaveable { mutableStateOf<String?>(null) }
    val tabTaps = rememberSaveable { mutableIntStateOf(0) }
    val homeTab = rememberHomeTab()
    return remember { RootUi(sheetOpen, sheetProject, sheetLaunch, sheetServer, focus, tabTaps, homeTab) }
}

/** Whether [hub] has a session that's alive (not ended, not switched away) in [project], by name or by its path. */
private fun hasAliveIn(hub: Station?, project: String): Boolean {
    if (hub == null) return false
    val paths = hub.workspaces.filter { it.name == project }.map { it.location }.toSet()
    return hub.chats.any { s ->
        s.stage != ChatStage.Over && s.movedTo == null && (s.workspace == project || s.workspace in paths)
    }
}

/** The session a route shows: the chat, its terminal, one of its agents. */
private fun sessionOnScreen(r: Screen): String? = when (r) {
    is Screen.Chat -> r.ref
    is Screen.Tty -> r.chatId
    is Screen.Worker -> r.chatId
    else -> null
}

/** Home's saveable-state key for a computer: from its pairing token, without keeping the token itself. */
private fun homeKeyOf(token: String?): String {
    if (token == null) return "home:none"
    val digest = MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8))
    return "home:" + digest.take(8).joinToString("") { "%02x".format(it) }
}

// ---- the opener ----

private fun rootOpener(vm: StationViewModel, hub: Station?, nav: Navigator, ui: RootUi, scope: CoroutineScope): Opener = Opener(
    session = { nav.openSession(it) },
    switchSession = { nav.switchSession(it) },
    files = { root, title -> nav.open(Screen.Documents(root, title)) },
    file = { nav.open(Screen.Document(it)) },
    preview = preview@{ path, port, title ->
        // The hub on screen as the preview is asked (the opener is made again with it, but a screen may hold an older one).
        val hub = vm.hub
        if (hub == null || ui.previewAsking) return@preview
        ui.previewAsking = true
        scope.launch {
            try {
                val answer = try {
                    hub.openPage(path, port)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
                answer.fold(
                    onSuccess = { url -> nav.open(Screen.Page(url, title, preview = true, port = port)) },
                    onFailure = { e -> vm.showToast(e.message ?: "") },
                )
            } finally {
                ui.previewAsking = false
            }
        }
    },
    web = { url, title -> nav.open(Screen.Page(url, title)) },
    terminal = { nav.open(Screen.Tty(it)) },
    agent = { sessionId, agentId ->
        val r = Screen.Worker(sessionId, agentId)
        if (nav.current is Screen.Worker) nav.swapTop(r) else nav.open(r)
    },
    providers = {
        ui.sheetOpen = false
        nav.open(Screen.Backends)
    },
    provider = { id, kind ->
        ui.sheetOpen = false
        nav.open(Screen.BackendEdit(id, kind))
    },
    connectionLog = { nav.open(Screen.DialLog) },
    settings = { key ->
        val server = Kernel.activeId
        ui.sheetOpen = false
        nav.home()
        SettingsLink.show(key, server)
    },
    signIn = { ui.signingIn = true },
    mcpServers = { nav.open(Screen.McpServers(it)) },
    // Change 1: the server's folder browser in pick mode, for the message box keyed [key].
    pickFiles = { root, title, key -> nav.open(Screen.Documents(root, title, pickFor = key)) },
    // Change 2: the "Hidden gestures" tips page, one of Settings' pages.
    tips = { nav.open(Screen.Tips) },
)

// ---- layer 1: the chart ----

@Composable
private fun RootChart(week: Float, full: Boolean, haze: HazeState) {
    val strength = animateFloatAsState(
        targetValue = if (full) 1f else CHART_DIMMED,
        animationSpec = tween(Motion.SECTION, easing = Motion.Expo),
        label = "chart",
    )
    val read = remember(strength) { { strength.value } }
    AtlasBackground(
        week = week,
        modifier = Modifier.fillMaxSize(),
        strength = read,
        backdrop = Modifier.hazeSource(haze, zIndex = Z.COSMOS),
    )
}

// ---- what happens by itself ----

@Composable
private fun RootByItself(vm: StationViewModel, hub: Station?, ui: RootUi, lead: Allowance?) {
    val nav = vm.nav
    val route = nav.current
    val view by rememberUpdatedState(LocalView.current)
    val context = LocalContext.current
    val reduced = LocalMotion.current.reduced

    LaunchedEffect(route.slot) { DebugLog.screen(route) }

    val tab = ui.homeTab.value
    LaunchedEffect(tab) { DebugLog.i("screen") { "Home's ${tab.name} tab" } }

    // A usage limit felt: two buzzes.
    LaunchedEffect(lead) {
        if (lead != null && vm.limitFeel.see(lead, System.currentTimeMillis(), reduced)) {
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            delay(SECOND_BUZZ_MS)
            view.performHapticFeedback(
                if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS,
            )
        }
    }

    // A tapped notification's session: opened once its computer has it, given up on after a while.
    val pending = vm.pendingOpen
    val pendingServer = vm.pendingServer
    val target = pendingServer?.let { vm.hubOf(it) } ?: hub
    if (pending != null && target != null) {
        LaunchedEffect(pending, pendingServer, target) {
            val arrival = launch {
                snapshotFlow { target.chat(pending) != null }.first { it }
                ui.sheetOpen = false
                if (pendingServer != null) vm.visit(pendingServer)
                nav.openSession(pending, fresh = true)
                vm.pendingOpen = null
                vm.pendingServer = null
            }
            // Raced with a plain delay (not withTimeout) so the wait runs on the composition's clock.
            val connected = coroutineScope {
                val timeUp = async { delay(CONNECT_WAIT_MS); false }
                val link = async { snapshotFlow { target.reach.condition == ReachState.Open }.first { it }; true }
                select { timeUp.onAwait { it }; link.onAwait { it } }.also { timeUp.cancel(); link.cancel() }
            }
            if (connected) delay(ARRIVE_WAIT_MS)
            if (vm.pendingOpen == pending && target.chat(pending) == null) {
                arrival.cancel()
                vm.pendingOpen = null
                vm.pendingServer = null
                vm.showToast(context.getString(if (connected) R.string.open_gone else R.string.open_unreachable))
            }
        }
    }

    // A launcher shortcut or Share asks for the sheet.
    val launchAsk = ShareStart.newSession
    LaunchedEffect(launchAsk, hub) {
        if (launchAsk == null || hub == null) return@LaunchedEffect
        nav.home()
        ui.focus = launchAsk.workspacePath?.let { path -> hub.workspaces.firstOrNull { it.location == path }?.name }
        ui.sheetLaunch = launchAsk.ref
        ui.openSheet(project = launchAsk.workspacePath, server = null)
        ShareStart.newSession = null
    }

    // Home again: the picked computer's History, Settings and Statistics.
    val atHome = route == Screen.Front
    val all = vm.allServers
    val activeId = Kernel.activeId
    LaunchedEffect(atHome, all, activeId) { if (atHome) vm.backToPicked() }
}

// ---- layer 3: the New session sheet ----

@Composable
private fun RootSheet(vm: StationViewModel, hub: Station, ui: RootUi) {
    AnimatedVisibility(
        visible = ui.sheetOpen,
        enter = fadeIn(tween(Motion.DIALOG)),
        exit = fadeOut(tween(Motion.DIALOG)),
    ) {
        SheetScrim(onDismiss = { ui.sheetOpen = false })
    }
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = ui.sheetOpen,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(Motion.REVEAL, easing = Motion.Expo)) +
                slideInVertically(tween(Motion.REVEAL, easing = Motion.Expo)) { (it * 0.08f).toInt() },
            exit = fadeOut(tween(Motion.DIALOG)) + slideOutVertically(tween(Motion.DIALOG)) { (it * 0.04f).toInt() },
        ) {
            val server = ui.sheetServer
            key(server) {
                NewSessionSheet(
                    hub = server?.let { vm.hubOf(it) } ?: hub,
                    initialProject = ui.sheetProject,
                    onStarted = started@{ id ->
                        if (!ui.sheetOpen) return@started
                        ui.sheetOpen = false
                        ui.focus = null
                        ui.sheetServer?.let { vm.visit(it) }
                        vm.nav.openSession(id)
                    },
                    launch = ui.sheetLaunch,
                    onScheduled = {
                        ui.sheetOpen = false
                        ui.focus = null
                    },
                )
            }
        }
        // Registered when the sheet opens, so after Home's own handlers: Back closes the sheet first.
        if (ui.sheetOpen) BackHandler { ui.sheetOpen = false }
    }
}

// ---- layer 7: the confirm dialog ----

/** The last confirm shown, kept so the dialog can animate out with its words. */
private class RootConfirmMemo {
    var last: AreYouSure? = null
}

@Composable
private fun RootConfirm(vm: StationViewModel) {
    val current = vm.confirm
    val memo = remember { RootConfirmMemo() }
    if (current != null) memo.last = current
    val c = memo.last ?: return
    ConfirmDialog(
        visible = current != null,
        title = c.heading,
        body = c.mainText,
        confirm = c.intent,
        onConfirm = {
            vm.confirm = null
            c.onYes()
        },
        onDismiss = { vm.confirm = null },
        danger = c.risky,
    )
}

// ---- layer 10: banners ----

@Composable
private fun RootBanners(vm: StationViewModel, hub: Station?, ui: RootUi, opener: Opener) {
    val nav = vm.nav
    val view by rememberUpdatedState(LocalView.current)
    val context = LocalContext.current

    LaunchedEffect(hub) {
        val h = hub ?: return@LaunchedEffect
        h.alerts.collect { n ->
            // As things are now, not as they were when collecting began.
            val top = nav.current
            val show = n.chatId == null || (n.chatId != sessionOnScreen(top) && top != Screen.Front)
            if (show && vm.showNotice(n) && n.category != Alert.Sort.Done && n.category != Alert.Sort.Upgrade) {
                view.performHapticFeedback(
                    if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.KEYBOARD_TAP,
                )
            }
        }
    }

    val update = hub?.appUpgrade
    LaunchedEffect(update?.build) {
        if (update != null && upgradeAlerted(context.storage, update.build)) {
            vm.showNotice(upgradeAlert(context.strings, update))
        }
    }

    val onScreen = sessionOnScreen(nav.current)
    LaunchedEffect(onScreen) {
        if (onScreen != null && vm.notice?.chatId == onScreen) vm.dismissNotice()
    }
    val atHome = nav.current == Screen.Front
    LaunchedEffect(atHome) {
        if (atHome && vm.notice?.chatId != null) vm.dismissNotice()
    }

    MarkReadOnScreen(hub, (nav.current as? Screen.Chat)?.ref)

    NoticeHost(
        vm.notice,
        onOpen = { n ->
            vm.dismissNotice()
            val id = n.chatId
            when {
                n.category == Alert.Sort.Upgrade -> hub?.appUpgrade?.let { AppUpgrader.start(context, it) }
                n.category == Alert.Sort.ServerUpdateFailed -> opener.settings(SettingsLink.SERVER)
                n.category == Alert.Sort.Cap || n.category == Alert.Sort.Identity -> {
                    ui.sheetOpen = false
                    nav.home()
                    ui.toAccount.value = true
                }
                id != null && hub?.chat(id) != null -> {
                    ui.sheetOpen = false
                    nav.openSession(id)
                }
                else -> Unit
            }
        },
        onDismiss = vm::putAwayNotice,
        // The ask's summary for the notice shown, on the hub on screen; an answer from the banner just clears it.
        ask = needsYouAsk(vm.notice, hub, onAnswered = { vm.dismissNotice() }),
    )
}

// ---- layer 2: the screens ----

/** What the screens' animated change is keyed on: the route, how deep the stack was, and the session's opening. */
private data class RootStage(val route: Screen, val depth: Int, val opening: Int)

/** A number for each new route object of a session's chat, so each opening lands at the latest. */
private class RootOpenings {
    private val seen = HashMap<String, Screen>()
    private val numbers = HashMap<String, Int>()
    private var next = 0

    fun of(r: Screen): Int {
        if (r !is Screen.Chat) return 0
        if (seen[r.slot] !== r) {
            seen[r.slot] = r
            numbers[r.slot] = ++next
        }
        return numbers.getValue(r.slot)
    }
}

@Composable
private fun RootScreens(vm: StationViewModel, hub: Station, ui: RootUi, opener: Opener) {
    val nav = vm.nav
    val route = nav.current
    val onPages = inSettings(nav.screens)
    val holder = rememberSaveableStateHolder()
    val openings = remember { RootOpenings() }
    val stage = RootStage(route, nav.count, openings.of(route))
    val homeKey = if (vm.allServers) "home:all" else homeKeyOf(vm.pairing?.secret)
    val density = LocalDensity.current
    val inset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val barRoom = if (ui.tabBarHeight > 0.dp) ui.tabBarHeight else inset + TAB_BAR_GUESS

    AnimatedContent(
        targetState = stage,
        modifier = Modifier.fillMaxSize(),
        contentKey = { it.route.slot },
        label = "screens",
        transitionSpec = {
            val enter = tween<Float>(Motion.REVEAL, easing = Motion.Expo)
            val exit = tween<Float>(Motion.DIALOG)
            if (targetState.depth >= initialState.depth) {
                (fadeIn(enter) + scaleIn(enter, initialScale = 0.96f)) togetherWith
                    (fadeOut(exit) + scaleOut(exit, targetScale = 1.03f))
            } else {
                (fadeIn(enter) + scaleIn(enter, initialScale = 1.04f)) togetherWith
                    (fadeOut(exit) + scaleOut(exit, targetScale = 0.97f))
            }
        },
    ) { s ->
        val isHome = s.route is Screen.Front
        holder.SaveableStateProvider(if (isHome) homeKey else s.route.slot) {
            val firstHub = remember { hub }
            val hadTabs = remember { onPages }
            CompositionLocalProvider(
                LocalTabsRoom provides (if (hadTabs) barRoom else 0.dp),
                LocalTabsAsk provides ui.tabsAsk,
            ) {
                val fill = if (s.route.isSettingsPage) Modifier.fillMaxSize().imePadding() else Modifier.fillMaxSize()
                Box(fill) {
                    RootRoute(vm, s, if (isHome) hub else firstHub, ui, opener)
                }
            }
        }
    }

    SettingsPageBar(
        visible = onPages,
        settingsDot = vm.agentUpdateWaiting,
        onSelect = { tab ->
            val go = {
                ui.tabsAsk.value = null
                nav.home()
                ui.tabTaps += 1
                ui.homeTab.value = tab
            }
            val ask = ui.tabsAsk.value
            if (ask != null) ask(go) else go()
        },
        modifier = Modifier
            .fillMaxSize()
            .wrapContentHeight(Alignment.Bottom)
            .onSizeChanged { size ->
                if (size.height > 0) ui.tabBarHeight = with(density) { size.height.toDp() }
            },
    )
}

@Composable
private fun RootRoute(vm: StationViewModel, s: RootStage, shown: Station, ui: RootUi, opener: Opener) {
    val nav = vm.nav
    val pop: () -> Unit = { nav.back() }
    val every = vm.everyHub.takeIf { it.size > 1 }
    val goHome: () -> Unit = {
        nav.home()
        ui.homeTab.value = Tab.Sessions
        ui.toTop.value = true
    }
    when (val r = s.route) {
        Screen.Front -> {
            val taps = ui.tabTaps
            val settings: @Composable (Dp) -> Unit = remember(taps) { { top -> key(taps) { SettingsTab(vm, top) } } }
            HomeScreen(
                hub = shown,
                project = ui.focus,
                onClearProject = { ui.focus = null },
                onOpen = opener.session,
                onNewSession = { ui.openSheet(project = ui.focus, server = null) },
                settings = settings,
                tabState = ui.homeTab,
                toAccount = ui.toAccount,
                toTop = ui.toTop,
                servers = ServerChoice(
                    vm.servers,
                    vm::switchServer,
                    { vm.addServer(true) },
                    all = vm.allServers,
                    onAll = vm::showAll,
                    onNext = vm::nextServer,
                ),
                everywhere = if (vm.allServers) {
                    Everywhere(
                        vm.everyHub,
                        pickedName = shown.computer.name,
                        onOpen = { server, id ->
                            vm.visit(server)
                            nav.openSession(id)
                        },
                        onNewSession = { server -> ui.openSheet(project = ui.focus, server = server) },
                    )
                } else {
                    null
                },
                settingsDot = vm.agentUpdateWaiting,
            )
        }
        is Screen.Chat -> SessionScreen(shown, r.ref, onBack = pop, opening = s.opening)
        Screen.Statistics -> StatisticsScreen(shown, onBack = pop, every = every, onHome = goHome)
        Screen.Scheduled -> ScheduledScreen(
            shown,
            onBack = pop,
            every = every,
            onHome = goHome,
            onOpenSession = { server, id ->
                val entry = vm.everyHub.firstOrNull { it.second === server }
                if (entry != null && entry.first.id != vm.live?.serverId) vm.visit(entry.first.id)
                nav.openSession(id)
            },
        )
        is Screen.Documents -> FilesScreen(shown, r, pop)
        is Screen.Document -> FileViewer(shown, r.location, pop)
        is Screen.Page -> WebPageHost(r.link, r.heading, pop, preview = r.preview, port = r.port)
        is Screen.Tty -> TerminalScreen(shown, r.chatId, pop)
        is Screen.Worker -> AgentScreen(shown, r.chatId, r.workerId, pop)
        Screen.Backends -> ProvidersScreen(
            shown,
            pop,
            onEdit = { id, kind -> nav.open(Screen.BackendEdit(id, kind)) },
            onAgentSettings = { nav.open(Screen.AgentSettings(it)) },
        )
        is Screen.AgentSettings -> AgentSettingsScreen(
            shown,
            r.agent,
            pop,
            onMcp = { nav.open(Screen.McpServers(r.agent)) },
            onPlugins = { nav.open(Screen.Plugins(r.agent)) },
            onSkills = { nav.open(Screen.Skills(r.agent)) },
            onEnv = { nav.open(Screen.AgentEnv(r.agent)) },
            onJson = { nav.open(Screen.AgentRaw(r.agent)) },
            onRules = { nav.open(Screen.AgentRules(r.agent)) },
            onAll = { nav.open(Screen.AgentForm(r.agent)) },
        )
        is Screen.AgentRaw -> AgentRawScreen(shown, r.agent, pop)
        is Screen.AgentRules -> AgentRulesScreen(shown, r.agent, pop)
        is Screen.AgentEnv -> AgentEnvScreen(shown, r.agent, pop)
        is Screen.Skills -> SkillsScreen(shown, r.agent, pop)
        is Screen.AgentForm -> AgentFormScreen(shown, r.agent, pop, onScreen = { name ->
            when (name) {
                "tool_server" -> nav.open(Screen.McpServers(r.agent))
                "extensions" -> nav.open(Screen.Plugins(r.agent))
                "variables" -> nav.open(Screen.AgentEnv(r.agent))
                "policy_lists" -> nav.open(Screen.AgentRules(r.agent))
                else -> nav.back()
            }
        })
        is Screen.Plugins -> PluginsScreen(
            shown,
            r.agent,
            pop,
            onOpen = { id, scope, folder, on -> nav.open(Screen.PluginPage(r.agent, id, scope, folder, on)) },
            onBrowse = { folder -> nav.open(Screen.PluginBrowse(r.agent, folder)) },
        )
        is Screen.PluginPage -> PluginScreen(shown, r.agent, r.id, r.scope, r.folder, r.enabled, pop)
        is Screen.PluginBrowse -> PluginBrowseScreen(shown, r.agent, r.folder, pop)
        is Screen.McpServers -> McpServersScreen(
            shown,
            r.agent,
            pop,
            onOpen = { name, scope, folder -> nav.open(Screen.McpServerPage(r.agent, name, scope, folder)) },
            onAdd = { nav.open(Screen.McpEdit(r.agent, null, null, null)) },
        )
        is Screen.McpServerPage -> McpServerScreen(
            shown,
            r.agent,
            r.name,
            r.scope,
            r.folder,
            pop,
            onEdit = { nav.open(Screen.McpEdit(r.agent, r.name, r.scope, r.folder)) },
        )
        is Screen.McpEdit -> McpEditScreen(shown, r.agent, r.name, r.scope, r.folder, pop)
        Screen.DialLog -> ConnectionLogScreen(pop)
        is Screen.ServerSettings, Screen.NotificationSettings, Screen.TopBarSettings, Screen.CardSwipeSettings,
        Screen.TypingVoiceSettings, Screen.LogSettings,
        -> SettingsSubPage(r, vm, pop)
        is Screen.BackendEdit -> ProviderEditScreen(shown, r.ref, r.category, pop)
        Screen.Tips -> TipsScreen(pop)
    }
}
