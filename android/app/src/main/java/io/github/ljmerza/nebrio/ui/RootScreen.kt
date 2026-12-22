package io.github.ljmerza.nebrio.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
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
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import io.github.ljmerza.nebrio.ui.components.AffirmDialog
import io.github.ljmerza.nebrio.ui.settings.AgentEnvScreen
import io.github.ljmerza.nebrio.ui.settings.AgentFormScreen
import io.github.ljmerza.nebrio.ui.settings.AgentRawScreen
import io.github.ljmerza.nebrio.ui.settings.AgentRulesScreen
import io.github.ljmerza.nebrio.ui.settings.AgentSettingsScreen
import io.github.ljmerza.nebrio.data.Alert
import io.github.ljmerza.nebrio.ui.components.AlertHost
import io.github.ljmerza.nebrio.data.Allowance
import io.github.ljmerza.nebrio.data.AppUpgrader
import io.github.ljmerza.nebrio.data.AreYouSure
import io.github.ljmerza.nebrio.ui.fx.AtlasBackground
import androidx.activity.compose.BackHandler
import io.github.ljmerza.nebrio.ui.settings.BackendEditScreen
import io.github.ljmerza.nebrio.ui.settings.BackendsScreen
import android.os.Build
import io.github.ljmerza.nebrio.ui.session.ChatScreen
import io.github.ljmerza.nebrio.data.ChatStage
import io.github.ljmerza.nebrio.data.DebugLog
import io.github.ljmerza.nebrio.ui.settings.DialLogScreen
import io.github.ljmerza.nebrio.ui.files.DocumentViewer
import io.github.ljmerza.nebrio.ui.files.DocumentsScreen
import io.github.ljmerza.nebrio.ui.home.DrawerShade
import io.github.ljmerza.nebrio.ui.theme.Easing
import io.github.ljmerza.nebrio.data.EngineLead
import io.github.ljmerza.nebrio.ui.onboarding.EnrolScreen
import io.github.ljmerza.nebrio.ui.home.Everywhere
import io.github.ljmerza.nebrio.ui.fx.FilmNoise
import io.github.ljmerza.nebrio.ui.components.FlashHost
import android.view.HapticFeedbackConstants
import dev.chrisbanes.haze.HazeState
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.ui.components.Layer
import io.github.ljmerza.nebrio.ui.components.LinkConfirmHost
import io.github.ljmerza.nebrio.ui.chat.LinkHandler
import androidx.compose.ui.platform.LocalContext
import io.github.ljmerza.nebrio.ui.components.LocalFrost
import io.github.ljmerza.nebrio.ui.theme.LocalMovement
import io.github.ljmerza.nebrio.ui.components.LocalTabsAsk
import io.github.ljmerza.nebrio.ui.components.LocalTabsRoom
import io.github.ljmerza.nebrio.ui.components.LocalToastNow
import androidx.compose.ui.platform.LocalView
import io.github.ljmerza.nebrio.data.MarkReadOnScreen
import io.github.ljmerza.nebrio.ui.settings.McpEditScreen
import io.github.ljmerza.nebrio.ui.settings.McpServerScreen
import io.github.ljmerza.nebrio.ui.settings.McpServersScreen
import io.github.ljmerza.nebrio.data.Navigator
import io.github.ljmerza.nebrio.ui.home.NewChatSheet
import io.github.ljmerza.nebrio.ui.onboarding.OfferScreen
import io.github.ljmerza.nebrio.ui.settings.OptionsTab
import io.github.ljmerza.nebrio.ui.home.Pane
import io.github.ljmerza.nebrio.ui.voice.PhoneVoiceTyping
import io.github.ljmerza.nebrio.ui.settings.PluginBrowseScreen
import io.github.ljmerza.nebrio.ui.settings.PluginScreen
import io.github.ljmerza.nebrio.ui.settings.PluginsScreen
import io.github.ljmerza.nebrio.ui.fx.ProvideSceneClock
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.data.ReachState
import io.github.ljmerza.nebrio.ui.settings.ScheduledScreen
import io.github.ljmerza.nebrio.data.Screen
import io.github.ljmerza.nebrio.ui.home.ServerChoice
import io.github.ljmerza.nebrio.ui.settings.SettingsLink
import io.github.ljmerza.nebrio.ui.home.SettingsPageBar
import io.github.ljmerza.nebrio.ui.settings.SettingsSubPage
import io.github.ljmerza.nebrio.ui.share.ShareStart
import io.github.ljmerza.nebrio.ui.home.SignInSheet
import io.github.ljmerza.nebrio.ui.settings.SkillsScreen
import io.github.ljmerza.nebrio.ui.home.StartScreen
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.StationViewModel
import io.github.ljmerza.nebrio.ui.settings.StatisticsScreen
import io.github.ljmerza.nebrio.ui.tips.TipsScreen
import io.github.ljmerza.nebrio.ui.components.ToastNow
import io.github.ljmerza.nebrio.ui.term.TtyScreen
import io.github.ljmerza.nebrio.ui.onboarding.UnenrolledScreen
import io.github.ljmerza.nebrio.ui.update.UpgradeBannerHost
import android.view.View
import io.github.ljmerza.nebrio.ui.onboarding.Welcome
import io.github.ljmerza.nebrio.ui.web.WebPageHost
import io.github.ljmerza.nebrio.ui.session.WorkerScreen
import io.github.ljmerza.nebrio.data.codexFirst
import dev.chrisbanes.haze.hazeSource
import io.github.ljmerza.nebrio.data.inSettings
import io.github.ljmerza.nebrio.data.isSettingsPage
import io.github.ljmerza.nebrio.data.storage
import io.github.ljmerza.nebrio.data.strings
import io.github.ljmerza.nebrio.data.upgradeAlert
import io.github.ljmerza.nebrio.ui.home.rememberHomeTab
import io.github.ljmerza.nebrio.data.upgradeAlerted
import android.content.Context

val LocalAlertPrompt: ProvidableCompositionLocal<() -> Unit> = staticCompositionLocalOf { {} }

// ---- the root's own state ----

/** What the root keeps for itself; the parts every layer and the opener read and change. */
private class RootState(
    sheetOpen: MutableState<Boolean>,
    sheetProject: MutableState<String?>,
    sheetLaunch: MutableState<Long>,
    sheetServer: MutableState<String?>,
    focus: MutableState<String?>,
    tabTaps: MutableState<Int>,
    val homeTab: MutableState<Pane>,
) {
    var sheetOpen by sheetOpen
    var sheetProject by sheetProject
    var sheetLaunch by sheetLaunch
    var sheetServer by sheetServer
    var focus by focus
    var tabTaps by tabTaps

    val toTop = mutableStateOf(false)
    val toAccount = mutableStateOf(false)
    var signingIn by mutableStateOf(false)
    var askingPreview = false
    val tabsAsk = mutableStateOf<((go: () -> Unit) -> Unit)?>(null)
    var barHeight by mutableStateOf(0.dp)

    /** Each Chat route object seen, by slot, with the opening number it was given. */
    val openings = mutableMapOf<String, Pair<Screen.Chat, Int>>()

    fun openSheet(project: String?, server: String?) {
        sheetProject = project
        sheetServer = server
        sheetOpen = true
    }

    fun openingOf(route: Screen): Int {
        if (route !is Screen.Chat) return 0
        val seen = openings[route.slot]
        if (seen != null && seen.first === route) return seen.second
        val next = (seen?.second ?: 0) + 1
        openings[route.slot] = route to next
        return next
    }
}

@Composable
private fun rememberRootState(): RootState {
    val sheetOpen = rememberSaveable { mutableStateOf(false) }
    val sheetProject = rememberSaveable { mutableStateOf<String?>(null) }
    val sheetLaunch = rememberSaveable { mutableStateOf(0L) }
    val sheetServer = rememberSaveable { mutableStateOf<String?>(null) }
    val focus = rememberSaveable { mutableStateOf<String?>(null) }
    val tabTaps = rememberSaveable { mutableStateOf(0) }
    val homeTab = rememberHomeTab()
    return remember { RootState(sheetOpen, sheetProject, sheetLaunch, sheetServer, focus, tabTaps, homeTab) }
}

// ---- the root ----

@Composable
fun RootScreen(vm: StationViewModel, askNotifications: () -> Unit) {
    val s = rememberRootState()
    val hub = vm.station
    val nav = vm.navigator
    val route = nav.current

    val unpaired = vm.running?.reach?.condition == ReachState.Unenrolled
    val adding = vm.addingServer && vm.enrolSteps == null
    val covered = vm.enrolSteps != null || unpaired || adding

    s.focus?.let { if (!hub.hasLiveSessionIn(it)) s.focus = null }
    if (hub == null && s.sheetOpen) s.sheetOpen = false

    val codexLeads = hub?.codexFirst == true
    val codex = hub?.codex
    val allowance = hub?.allowance
    val lead: Allowance? = remember(hub, codexLeads, codex, allowance) {
        when {
            hub == null -> null
            codexLeads -> EngineLead.codexSunAllowance(codex, System.currentTimeMillis())
            else -> allowance
        }
    }

    val scope = rememberCoroutineScope()
    val opener = remember(hub, nav) { makeOpener(vm, nav, s, scope) }
    val links = remember(opener) { LinkHandler(opener) }
    val haze = remember { HazeState() }
    val flash: (String) -> Unit = remember(vm) { { text: String -> vm.showFlash(text) } }
    val toastNow = remember(vm) { ToastNow({ vm.flash?.content }, { vm.dismissFlash() }) }
    val affirm: (AreYouSure) -> Unit = remember(vm) { { ask: AreYouSure -> vm.areYouSure = ask } }

    ProvideSceneClock(vm.scene) {
        CompositionLocalProvider(
            LocalUriHandler provides links,
            LocalFrost provides haze,
            LocalFlash provides flash,
            LocalLauncher provides opener,
            LocalToastNow provides toastNow,
            LocalAffirm provides affirm,
            LocalLifeScope provides vm.jobs,
            LocalAlertPrompt provides askNotifications,
            LocalVoiceTyping provides PhoneVoiceTyping,
        ) {
            RootEffects(vm, s, hub, route, lead)
            Box(Modifier.fillMaxSize()) {
                Chart(week = lead?.weeklyWindow ?: 0f, full = route == Screen.Front && hub != null && !covered, haze = haze)

                BackHandler(enabled = s.sheetOpen || nav.count > 1 || s.focus != null) {
                    if (s.sheetOpen) s.sheetOpen = false
                    else if (!nav.back()) s.focus = null
                }

                val offered = vm.offeredLink
                if (adding || (!covered && hub == null)) {
                    if (offered == null) {
                        Welcome(
                            onPaste = { vm.takeLink(it) },
                            onClose = if (adding && hub != null) ({ vm.addServer(false) }) else null,
                        )
                    }
                } else if (!covered && hub != null) {
                    ScreenStack(vm, s, hub, opener)
                }

                if (hub != null && !covered) NewSessionLayer(vm, s, hub)

                if (s.signingIn && hub != null) SignInSheet(hub, onDismiss = { s.signingIn = false })

                val running = vm.running
                if (unpaired && running != null && !adding) {
                    UnenrolledScreen(macName = running.computer.name, onPairAgain = { vm.pairAgain() })
                }

                vm.enrolSteps?.let { steps ->
                    EnrolScreen(
                        steps,
                        onRetry = { vm.enrol(it) },
                        onClose = { vm.closeEnrolSteps() },
                        onDone = {
                            vm.closeEnrolSteps()
                            askNotifications()
                        },
                    )
                }

                ConfirmLayer(vm)
                LinkConfirmHost(links, flash)
                FlashHost(vm.flash, onDismiss = { vm.dismissFlash() })
                Banners(vm, hub, route, opener, s)

                offered?.let { OfferScreen(it, onAdd = { vm.acceptOffer() }, onCancel = { vm.declineOffer() }) }

                FilmNoise(Modifier.fillMaxSize())
            }
        }
    }
}

/** Whether [project] (a name, or a path) has a session still going on this hub. */
private fun Station?.hasLiveSessionIn(project: String): Boolean {
    val hub = this ?: return false
    val paths = hub.workspaces.filter { it.name == project }.map { it.location }.toSet()
    return hub.chats.any { c ->
        c.stage != ChatStage.Over && c.movedTo == null && (c.workspace == project || c.workspace in paths)
    }
}

/** The session a route is about, if any. */
private val Screen.sessionId: String?
    get() = when (this) {
        is Screen.Chat -> ref
        is Screen.Tty -> chatId
        is Screen.Worker -> chatId
        else -> null
    }

private fun buzzSdk(new: Int, old: Int): Int = if (Build.VERSION.SDK_INT >= 30) new else old

// ---- the opener ----

private fun makeOpener(vm: StationViewModel, nav: Navigator, s: RootState, scope: CoroutineScope): Launcher {
    fun peek(path: String?, port: Int?, title: String) {
        val hub = vm.station ?: return
        if (s.askingPreview) return
        s.askingPreview = true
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
                    onFailure = { e -> vm.showFlash(e.message ?: "") },
                )
            } finally {
                s.askingPreview = false
            }
        }
    }

    return Launcher(
        chat = { nav.openSession(it) },
        moveChat = { nav.switchSession(it) },
        documents = { root, title -> nav.open(Screen.Documents(root, title)) },
        document = { nav.open(Screen.Document(it)) },
        peek = ::peek,
        browse = { url, title -> nav.open(Screen.Page(url, title)) },
        tty = { nav.open(Screen.Tty(it)) },
        agent = { sessionId, agentId ->
            val r = Screen.Worker(sessionId, agentId)
            if (nav.current is Screen.Worker) nav.swapTop(r) else nav.open(r)
        },
        providers = {
            s.sheetOpen = false
            nav.open(Screen.Backends)
        },
        provider = { id, kind ->
            s.sheetOpen = false
            nav.open(Screen.BackendEdit(id, kind))
        },
        connectionLog = { nav.open(Screen.DialLog) },
        settings = { key ->
            val active = Kernel.activeId
            s.sheetOpen = false
            nav.home()
            SettingsLink.request(key, active)
        },
        signIn = { s.signingIn = true },
        mcpServers = { nav.open(Screen.McpServers(it)) },
        pickFiles = { root, title, key -> nav.open(Screen.Documents(root, title, pickFor = key)) },
        tips = { nav.open(Screen.Tips) },
        isolatedSettings = { of ->
            s.sheetOpen = false
            val server = vm.everyHub.firstOrNull { it.second === of }?.first?.id ?: Kernel.activeId
            if (server != null) nav.open(Screen.IsolatedSettings(server))
        },
    )
}

// ---- what happens by itself ----

@Composable
private fun RootEffects(vm: StationViewModel, s: RootState, hub: Station?, route: Screen, lead: Allowance?) {
    val nav = vm.navigator
    val view = LocalView.current
    val context = LocalContext.current
    val reduced = LocalMovement.current.subdued
    val reducedNow by rememberUpdatedState(reduced)

    LaunchedEffect(route.slot) { DebugLog.screen(route) }
    val tab = s.homeTab.value
    LaunchedEffect(tab) { DebugLog.i("screen") { "Home's ${tab.name} tab" } }

    LaunchedEffect(lead) {
        val usage = lead ?: return@LaunchedEffect
        if (vm.limitFeel.see(usage, System.currentTimeMillis(), reducedNow) && !reducedNow) limitBuzz(view)
    }

    val pending = vm.openNext
    val pendingServer = vm.pendingServer
    val target = pendingServer?.let { vm.hubOf(it) } ?: hub
    if (pending != null && target != null) {
        LaunchedEffect(pending, pendingServer, target) {
            coroutineScope {
                val arrival = launch {
                    snapshotFlow { target.chat(pending) != null }.first { it }
                    s.sheetOpen = false
                    pendingServer?.let { vm.visit(it) }
                    nav.openSession(pending, fresh = true)
                    vm.openNext = null
                    vm.pendingServer = null
                }
                launch {
                    val opened = linkOpensWithin(target, 30_000)
                    if (opened) delay(10_000)
                    if (vm.openNext == pending && target.chat(pending) == null) {
                        arrival.cancel()
                        vm.openNext = null
                        vm.pendingServer = null
                        vm.showFlash(context.getString(if (opened) R.string.view_vanished else R.string.view_silent))
                    }
                }
            }
        }
    }

    val ask = ShareStart.newChat
    LaunchedEffect(ask, hub) {
        if (ask == null || hub == null) return@LaunchedEffect
        nav.home()
        val path = ask.workspacePath
        s.focus = path?.let { p -> hub.workspaces.firstOrNull { it.location == p }?.name }
        s.sheetLaunch = ask.ref
        s.openSheet(path, null)
        ShareStart.newChat = null
    }

    val atHome = route == Screen.Front
    LaunchedEffect(atHome, vm.allServers, Kernel.activeId) {
        if (atHome) vm.backToPicked()
    }
}

/** True once [hub]'s link is open, false when [ms] pass first. */
private suspend fun linkOpensWithin(hub: Station, ms: Long): Boolean = coroutineScope {
    val open = async { snapshotFlow { hub.reach.condition == ReachState.Open }.first { it }; true }
    val late = async { delay(ms); false }
    val result = select { open.onAwait { it }; late.onAwait { it } }
    open.cancel()
    late.cancel()
    result
}

private suspend fun limitBuzz(view: View) {
    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    delay(90)
    view.performHapticFeedback(buzzSdk(HapticFeedbackConstants.REJECT, HapticFeedbackConstants.LONG_PRESS))
}

// ---- the chart ----

@Composable
private fun Chart(week: Float, full: Boolean, haze: HazeState) {
    val strength = animateFloatAsState(
        targetValue = if (full) 1f else 0.42f,
        animationSpec = tween(Easing.PART, easing = Easing.Swift),
        label = "chart",
    )
    AtlasBackground(
        week = week,
        modifier = Modifier.fillMaxSize(),
        strength = { strength.value },
        backdrop = Modifier.hazeSource(haze, zIndex = Layer.SKY),
    )
}

// ---- the New session sheet ----

@Composable
private fun NewSessionLayer(vm: StationViewModel, s: RootState, hub: Station) {
    val nav = vm.navigator
    AnimatedVisibility(
        visible = s.sheetOpen,
        enter = fadeIn(tween(Easing.POPUP)),
        exit = fadeOut(tween(Easing.POPUP)),
    ) {
        DrawerShade(onDismiss = { s.sheetOpen = false })
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            visible = s.sheetOpen,
            enter = fadeIn(tween(Easing.UNVEIL, easing = Easing.Swift)) +
                slideInVertically(tween(Easing.UNVEIL, easing = Easing.Swift)) { it / 12 },
            exit = fadeOut(tween(Easing.POPUP)) + slideOutVertically(tween(Easing.POPUP)) { it / 12 },
        ) {
            val server = s.sheetServer
            key(server) {
                NewChatSheet(
                    hub = server?.let { vm.hubOf(it) } ?: hub,
                    initialProject = s.sheetProject,
                    onStarted = { id ->
                        if (s.sheetOpen) {
                            s.sheetOpen = false
                            s.focus = null
                            s.sheetServer?.let { vm.visit(it) }
                            nav.openSession(id)
                        }
                    },
                    launch = s.sheetLaunch,
                    onScheduled = {
                        s.sheetOpen = false
                        s.focus = null
                    },
                )
            }
        }
    }
    // Composed only while open, so it lands after the screens' own handlers.
    if (s.sheetOpen) BackHandler { s.sheetOpen = false }
}

// ---- the confirm dialog ----

@Composable
private fun ConfirmLayer(vm: StationViewModel) {
    val asking = vm.areYouSure
    val last = remember { arrayOfNulls<AreYouSure>(1) }
    if (asking != null) last[0] = asking
    val shown = last[0] ?: return
    AffirmDialog(
        visible = asking != null,
        title = shown.heading,
        body = shown.mainText,
        confirm = shown.intent,
        onConfirm = {
            vm.areYouSure = null
            shown.onYes()
        },
        onDismiss = { vm.areYouSure = null },
        danger = shown.risky,
    )
}

// ---- the banners ----

@Composable
private fun Banners(vm: StationViewModel, hub: Station?, route: Screen, opener: Launcher, s: RootState) {
    val nav = vm.navigator
    val view = LocalView.current
    val context = LocalContext.current

    LaunchedEffect(hub) {
        val h = hub ?: return@LaunchedEffect
        h.alerts.collect { n ->
            val top = nav.current
            val show = n.chatId == null || (n.chatId != top.sessionId && top != Screen.Front)
            if (show && vm.showAlert(n) && n.category != Alert.Sort.Done && n.category != Alert.Sort.Upgrade) {
                view.performHapticFeedback(buzzSdk(HapticFeedbackConstants.CONFIRM, HapticFeedbackConstants.KEYBOARD_TAP))
            }
        }
    }

    val update = hub?.appUpgrade
    LaunchedEffect(update?.build) {
        val u = update ?: return@LaunchedEffect
        if (upgradeAlerted(context.storage, u.build)) vm.showAlert(upgradeAlert(context.strings, u))
    }

    val onScreen = route.sessionId
    LaunchedEffect(onScreen) {
        if (onScreen != null && vm.alert?.chatId == onScreen) vm.dismissAlert()
    }
    val atHome = route == Screen.Front
    LaunchedEffect(atHome) {
        if (atHome && vm.alert?.chatId != null) vm.dismissAlert()
    }

    MarkReadOnScreen(hub, onScreen)

    val notice = vm.alert
    AlertHost(
        notice,
        onOpen = { n -> openNotice(vm, n, opener, s, context) },
        onDismiss = { vm.putAwayNotice() },
        ask = needsYouAsk(notice, hub, onAnswered = { vm.dismissAlert() }),
    )
    UpgradeBannerHost(covered = notice != null)
}

private fun openNotice(vm: StationViewModel, n: Alert, opener: Launcher, s: RootState, context: Context) {
    val nav = vm.navigator
    val hub = vm.station
    vm.dismissAlert()
    when (n.category) {
        Alert.Sort.Upgrade -> hub?.appUpgrade?.let { AppUpgrader.begin(context, it) }
        Alert.Sort.ServerUpdateFailed -> opener.settings(SettingsLink.SERVER)
        Alert.Sort.Cap, Alert.Sort.Identity -> {
            s.sheetOpen = false
            nav.home()
            s.toAccount.value = true
        }
        else -> {
            val id = n.chatId
            if (id != null && hub?.chat(id) != null) {
                s.sheetOpen = false
                nav.openSession(id)
            }
        }
    }
}

// ---- the screens ----

/** What the change of screen animates over. */
private data class Shown(val route: Screen, val depth: Int, val opening: Int)

@Composable
private fun ScreenStack(vm: StationViewModel, s: RootState, hub: Station, opener: Launcher) {
    val nav = vm.navigator
    val route = nav.current
    val shownState = Shown(route, nav.count, s.openingOf(route))
    val holder = rememberSaveableStateHolder()
    val homeKey = homeKey(vm)
    val density = LocalDensity.current
    val navBottom = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }

    AnimatedContent(
        targetState = shownState,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = { screenChange() },
        contentKey = { it.route.slot },
        label = "screens",
    ) { shown ->
        val key = if (shown.route == Screen.Front) homeKey else shown.route.slot
        PlacedScreen(holder, key, vm, s, hub, shown, opener, navBottom)
    }

    SettingsPageBar(
        visible = inSettings(nav.screens),
        settingsDot = vm.agentUpdateWaiting,
        onSelect = { pane ->
            val go = {
                s.tabsAsk.value = null
                nav.home()
                s.tabTaps++
                s.homeTab.value = pane
            }
            val ask = s.tabsAsk.value
            if (ask != null) ask(go) else go()
        },
        modifier = Modifier
            .fillMaxSize()
            .wrapContentHeight(Alignment.Bottom)
            .onSizeChanged { if (it.height > 0) s.barHeight = with(density) { it.height.toDp() } },
    )
}

private fun AnimatedContentTransitionScope<Shown>.screenChange(): ContentTransform {
    val deeper = targetState.depth >= initialState.depth
    val inSpec = tween<Float>(Easing.UNVEIL, easing = Easing.Swift)
    val outSpec = tween<Float>(Easing.POPUP)
    return if (deeper) {
        (fadeIn(inSpec) + scaleIn(inSpec, initialScale = 0.96f)) togetherWith
            (fadeOut(outSpec) + scaleOut(outSpec, targetScale = 1.03f))
    } else {
        (fadeIn(inSpec) + scaleIn(inSpec, initialScale = 1.04f)) togetherWith
            (fadeOut(outSpec) + scaleOut(outSpec, targetScale = 0.97f))
    }
}

/** Home's saveable key: one per computer, without the token itself. */
@Composable
private fun homeKey(vm: StationViewModel): String {
    if (vm.allServers) return "home:all"
    val secret = vm.enrolment?.secret
    return remember(secret) {
        if (secret == null) "home:none"
        else {
            val digest = MessageDigest.getInstance("SHA-256").digest(secret.toByteArray(Charsets.UTF_8))
            "home:" + digest.take(8).joinToString("") { "%02x".format(it) }
        }
    }
}

@Composable
private fun PlacedScreen(
    holder: SaveableStateHolder,
    key: String,
    vm: StationViewModel,
    s: RootState,
    hub: Station,
    shown: Shown,
    opener: Launcher,
    navBottom: Dp,
) {
    holder.SaveableStateProvider(key) {
        val firstHub = remember { hub }
        val drawn = if (shown.route == Screen.Front) hub else firstHub
        val underTabs = remember { inSettings(vm.navigator.screens) }
        val room = if (!underTabs) 0.dp else if (s.barHeight > 0.dp) s.barHeight else navBottom + 72.dp
        CompositionLocalProvider(
            LocalTabsRoom provides room,
            LocalTabsAsk provides s.tabsAsk,
        ) {
            val pad = if (shown.route.isSettingsPage) Modifier.imePadding() else Modifier
            Box(Modifier.fillMaxSize().then(pad)) {
                RouteScreen(vm, s, drawn, shown, opener)
            }
        }
    }
}

@Composable
private fun RouteScreen(vm: StationViewModel, s: RootState, shown: Station, at: Shown, opener: Launcher) {
    val nav = vm.navigator
    val pop: () -> Unit = { nav.back() }
    val every = vm.everyHub.takeIf { it.size > 1 }
    val goHome: () -> Unit = {
        nav.home()
        s.homeTab.value = Pane.Chats
        s.toTop.value = true
    }

    when (val r = at.route) {
        Screen.Front -> {
            val taps = s.tabTaps
            val settings: @Composable (Dp) -> Unit = remember(taps, vm) {
                { top -> key(taps) { OptionsTab(vm, top) } }
            }
            StartScreen(
                hub = shown,
                project = s.focus,
                onClearProject = { s.focus = null },
                onOpen = opener.chat,
                onNewSession = { s.openSheet(s.focus, null) },
                settings = settings,
                tabState = s.homeTab,
                toAccount = s.toAccount,
                toTop = s.toTop,
                servers = ServerChoice(
                    vm.servers,
                    { vm.switchServer(it) },
                    { vm.addServer(true) },
                    all = vm.allServers,
                    onAll = { vm.showAll() },
                    onNext = { vm.nextServer() },
                ),
                everywhere = if (vm.allServers) {
                    Everywhere(
                        vm.everyHub,
                        pickedName = shown.computer.name,
                        onOpen = { server, id ->
                            vm.visit(server)
                            nav.openSession(id)
                        },
                        onNewSession = { server -> s.openSheet(s.focus, server) },
                        onOpenAgent = { server, sessionId, agentId ->
                            vm.visit(server)
                            opener.agent(sessionId, agentId)
                        },
                    )
                } else null,
                settingsDot = vm.agentUpdateWaiting,
                onOpenAgent = opener.agent,
            )
        }
        is Screen.Chat -> ChatScreen(shown, r.ref, onBack = pop, opening = at.opening)
        Screen.Statistics -> StatisticsScreen(shown, onBack = pop, every = every, onHome = goHome)
        Screen.Scheduled -> ScheduledScreen(
            shown,
            onBack = pop,
            every = every,
            onHome = goHome,
            onOpenSession = { server, id ->
                val status = vm.everyHub.firstOrNull { it.second === server }?.first
                if (status != null && status.id != vm.running?.serverId) vm.visit(status.id)
                nav.openSession(id)
            },
        )
        is Screen.Documents -> DocumentsScreen(shown, r, pop)
        is Screen.Document -> DocumentViewer(shown, r.location, pop)
        is Screen.Page -> WebPageHost(r.link, r.heading, pop, preview = r.preview, port = r.port)
        is Screen.Tty -> TtyScreen(shown, r.chatId, pop)
        is Screen.Worker -> WorkerScreen(shown, r.chatId, r.workerId, pop)
        Screen.Backends -> BackendsScreen(
            shown,
            pop,
            onEdit = { id, kind -> nav.open(Screen.BackendEdit(id, kind)) },
            onAgentSettings = { nav.open(Screen.AgentSettings(it)) },
        )
        is Screen.AgentSettings -> AgentSettingsScreen(
            shown, r.agent, pop,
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
            shown, r.agent, pop,
            onOpen = { id, scope, folder, on -> nav.open(Screen.PluginPage(r.agent, id, scope, folder, on)) },
            onBrowse = { folder -> nav.open(Screen.PluginBrowse(r.agent, folder)) },
        )
        is Screen.PluginPage -> PluginScreen(shown, r.agent, r.id, r.scope, r.folder, r.enabled, pop)
        is Screen.PluginBrowse -> PluginBrowseScreen(shown, r.agent, r.folder, pop)
        is Screen.McpServers -> McpServersScreen(
            shown, r.agent, pop,
            onOpen = { name, scope, folder -> nav.open(Screen.McpServerPage(r.agent, name, scope, folder)) },
            onAdd = { nav.open(Screen.McpEdit(r.agent, null, null, null)) },
        )
        is Screen.McpServerPage -> McpServerScreen(
            shown, r.agent, r.name, r.scope, r.folder, pop,
            onEdit = { nav.open(Screen.McpEdit(r.agent, r.name, r.scope, r.folder)) },
        )
        is Screen.McpEdit -> McpEditScreen(shown, r.agent, r.name, r.scope, r.folder, pop)
        Screen.DialLog -> DialLogScreen(pop)
        is Screen.ServerSettings,
        is Screen.IsolatedSettings,
        Screen.NotificationSettings,
        Screen.TopBarSettings,
        Screen.CardSwipeSettings,
        Screen.TypingVoiceSettings,
        Screen.LogSettings -> SettingsSubPage(r, vm, pop)
        is Screen.BackendEdit -> BackendEditScreen(shown, r.ref, r.category, pop)
        Screen.Tips -> TipsScreen(pop)
    }
}
