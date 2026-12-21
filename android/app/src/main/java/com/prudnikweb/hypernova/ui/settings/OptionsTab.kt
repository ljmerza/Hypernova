package com.prudnikweb.hypernova.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.AboutUpdate
import com.prudnikweb.hypernova.ui.update.AboutUpdateRow
import com.prudnikweb.hypernova.data.AppOffer
import com.prudnikweb.hypernova.data.AppUpgrader
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.ui.components.Banner
import com.prudnikweb.hypernova.ui.components.BannerKind
import com.prudnikweb.hypernova.ui.components.PowerMark
import com.prudnikweb.hypernova.ui.components.Spark
import com.prudnikweb.hypernova.BuildConfig
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.data.Computer
import com.prudnikweb.hypernova.ui.components.ReachChip
import android.content.Context
import com.prudnikweb.hypernova.ui.components.EmptyState
import com.prudnikweb.hypernova.data.EngineLead
import com.prudnikweb.hypernova.data.EnterKey
import com.prudnikweb.hypernova.ui.components.EnterKeyPref
import com.prudnikweb.hypernova.ui.theme.Faces
import com.prudnikweb.hypernova.ui.components.FactRow
import com.prudnikweb.hypernova.ui.components.FactRows
import com.prudnikweb.hypernova.ui.theme.FontChoice
import com.prudnikweb.hypernova.ui.theme.FontPref
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.home.HOME_ORIGIN
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.components.Heading
import com.prudnikweb.hypernova.ui.components.Emblem
import android.content.Intent
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.LocalAlertPrompt
import com.prudnikweb.hypernova.ui.LocalAffirm
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.components.LocalFrost
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.components.ExtraToggle
import com.prudnikweb.hypernova.data.NetStation
import com.prudnikweb.hypernova.ui.components.Panel
import com.prudnikweb.hypernova.data.Power
import android.os.PowerManager
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.ui.onboarding.LaneRow
import com.prudnikweb.hypernova.data.Screen
import com.prudnikweb.hypernova.ui.components.ScreenFrame
import com.prudnikweb.hypernova.ui.components.Section
import com.prudnikweb.hypernova.ui.components.Segments
import com.prudnikweb.hypernova.data.ServerStatus
import android.provider.Settings
import com.prudnikweb.hypernova.data.StationViewModel
import com.prudnikweb.hypernova.ui.components.SwitchRow
import com.prudnikweb.hypernova.ui.theme.TextSize
import com.prudnikweb.hypernova.ui.theme.Lettering
import android.net.Uri
import com.prudnikweb.hypernova.ui.link.VersionGap
import com.prudnikweb.hypernova.ui.link.VersionGapNote
import com.prudnikweb.hypernova.ui.components.Layer
import com.prudnikweb.hypernova.ui.console.body
import dev.chrisbanes.haze.hazeSource
import com.prudnikweb.hypernova.ui.components.kitLook
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.data.reachIssueText
import com.prudnikweb.hypernova.ui.platform.rememberCopier
import com.prudnikweb.hypernova.ui.home.rememberIsolatedReadiness
import com.prudnikweb.hypernova.ui.components.laneWord
import com.prudnikweb.hypernova.ui.components.screenBottom
import com.prudnikweb.hypernova.ui.components.screenPadding
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.data.strings
import com.prudnikweb.hypernova.ui.console.strong

// ─── The contract's plain values ────────────────────────────────────────────

internal const val GITHUB_REPO = "https://github.com/ljmerza/Hypernova"

/** The build About shows. */
internal object AboutBuild {
    var name: String = BuildConfig.VERSION_NAME
    var code: Int = BuildConfig.VERSION_CODE
}

/** The testing tools' switch on this phone, kept in the app's preferences. */
object QaTools {
    fun isOpen(context: Context): Boolean =
        context.getSharedPreferences(SX_PREFS, Context.MODE_PRIVATE).getBoolean(SX_TESTING_KEY, false)

    fun open(context: Context) {
        context.getSharedPreferences(SX_PREFS, Context.MODE_PRIVATE).edit().putBoolean(SX_TESTING_KEY, true).apply()
    }
}

private const val SX_PREFS = "hypernova"
private const val SX_TESTING_KEY = "testingTools"
private const val SX_PAGE_KEY = "page"
private const val SX_SERVER_SOURCE = "server-settings"
private const val SX_PERCENT = "%"

/** The seventh tap on the build turns the testing tools on. */
private const val SX_UNLOCK_TAPS = 7

/** How often the notification and battery banners look again. */
private const val SX_RECHECK_MS = 2_000L

// ─── Sizes (the Console look's rhythm) ──────────────────────────────────────

/** Room between one part of a list and the next. */
private val SxPartGap = 10.dp

/** Room between the rows inside a part. */
private val SxRowGap = 6.dp

/** Room under a phone page's bar before its first part (the tab adds none: Home's `top` already counts its bar). */
private val SxTopRoom = 8.dp

/** Room past the last part, over the bottom inset, on the pages (they already count the tabs). */
private val SxBottomRoom = 24.dp

/**
 * Room past the tab's last part, over the navigation bar's inset: the bottom tabs (64dp) drawn over the list, their
 * blur's 14dp fade, and a little more, so the last row is whole above them when scrolled to the end.
 */
private val SxTabBottomRoom = 84.dp

/** Room between the battery row's pieces. */
private val SxMarkGap = 6.dp

/** The testing tools are on: a debug build, or unlocked on this phone. */
private fun sxTestingOn(context: Context): Boolean = BuildConfig.DEBUG || QaTools.isOpen(context)

// ─── The tab ────────────────────────────────────────────────────────────────

@Composable
fun OptionsTab(vm: StationViewModel, top: Dp) {
    val context = LocalContext.current
    var testing by remember { mutableStateOf(sxTestingOn(context)) }

    val every = vm.everyHub
    val live = vm.running
    val all = every.size > 1
    val listed: List<ServerStatus> =
        if (all) every.map { it.first } else every.map { it.first }.filter { live != null && it.id == live.serverId }
    val parts = SettingsPlan.parts(listed.map { it.id }, testing)

    val offer: AppOffer? = if (all) {
        val connected = every.filter { it.first.state == ReachState.Open }
        val onScreen = connected.filter { live != null && it.first.id == live.serverId }
        val others = connected.filterNot { live != null && it.first.id == live.serverId }
        AboutUpdate.newest((onScreen + others).map { it.second.appUpgrade })
    } else {
        live?.appUpgrade
    }

    SxTabJump(vm)

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    KitScreen {
        LazyColumn(
            modifier = Modifier.fillMaxSize().hazeSource(LocalFrost.current, zIndex = Layer.BODY, key = HOME_ORIGIN),
            contentPadding = screenPadding(top = top, bottom = navBottom + SxTabBottomRoom),
            verticalArrangement = Arrangement.spacedBy(SxPartGap),
        ) {
            for (part in parts) {
                item(key = part.key) {
                    when (part) {
                        is SettingsPlan.Servers -> SxServersPart(vm, listed, all)
                        SettingsPlan.Statistics -> ListRow(
                            title = stringResource(R.string.tally_heading),
                            detail = if (all) stringResource(R.string.st_stats_desc_all)
                            else stringResource(R.string.st_stats_desc, listed.firstOrNull()?.name.orEmpty()),
                            onClick = { vm.navigator.open(Screen.Statistics) },
                        )
                        SettingsPlan.Scheduled -> ListRow(
                            title = stringResource(R.string.scheduled_title),
                            detail = if (all) stringResource(R.string.st_scheduled_desc_all)
                            else stringResource(R.string.st_scheduled_desc, listed.firstOrNull()?.name.orEmpty()),
                            onClick = { vm.navigator.open(Screen.Scheduled) },
                        )
                        is SettingsPlan.Phone -> SxPhonePart(vm, part.pages)
                        SettingsPlan.Display -> DisplaySection()
                        SettingsPlan.TerminalEngine -> TerminalEngineSection()
                        SettingsPlan.About -> SxAbout(offer = offer, testing = testing, onUnlock = { testing = true })
                    }
                }
            }
        }
    }
}

/** Another screen asked for a part of Settings: the parts it can ask for live on a server's page, so open that page. */
@Composable
private fun SxTabJump(vm: StationViewModel) {
    val asked = SettingsLink.prompted
    val hasHub = vm.station != null
    LaunchedEffect(asked, hasHub) {
        if (SettingsLink.due() == null || vm.station == null) return@LaunchedEffect
        val ids = vm.everyHub.map { it.first.id }
        val target = SettingsLink.server?.takeIf { it in ids } ?: vm.running?.serverId
        if (target != null) vm.navigator.open(Screen.ServerSettings(target)) else SettingsLink.served()
    }
}

@Composable
private fun SxServersPart(vm: StationViewModel, listed: List<ServerStatus>, all: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(SxRowGap)) {
        // The tab's first heading: the kit's heading with nothing added above it.
        Heading(stringResource(if (all) R.string.st_servers else R.string.computer))
        if (listed.isEmpty()) {
            EmptyState(stringResource(R.string.not_enrolled), glyph = Mark.Notebook)
        } else {
            val rowDetail = stringResource(R.string.st_server_row_desc)
            for (s in listed) {
                ListRow(
                    title = s.name,
                    detail = rowDetail,
                    trailing = { ReachChip(s.state, problem = s.problem) },
                    onClick = { vm.navigator.open(Screen.ServerSettings(s.id)) },
                )
            }
        }
    }
}

private class SxPhoneRow(val title: Int, val detail: Int, val route: Screen)

private fun sxPhoneRow(page: SettingsPlan.PhonePage): SxPhoneRow = when (page) {
    SettingsPlan.PhonePage.Notifications -> SxPhoneRow(R.string.shade_prefs, R.string.st_page_notifications_desc, Screen.NotificationSettings)
    SettingsPlan.PhonePage.TopBar -> SxPhoneRow(R.string.st_top_bar, R.string.st_page_top_bar_desc, Screen.TopBarSettings)
    SettingsPlan.PhonePage.CardSwipes -> SxPhoneRow(R.string.st_card_swipes, R.string.st_page_card_swipes_desc, Screen.CardSwipeSettings)
    SettingsPlan.PhonePage.TypingAndVoice -> SxPhoneRow(R.string.st_typing_voice, R.string.st_page_typing_voice_desc, Screen.TypingVoiceSettings)
    SettingsPlan.PhonePage.Tips -> SxPhoneRow(R.string.tips_title, R.string.tips_row_desc, Screen.Tips)
    SettingsPlan.PhonePage.Logs -> SxPhoneRow(R.string.st_logs, R.string.st_page_logs_desc, Screen.LogSettings)
}

@Composable
private fun SxPhonePart(vm: StationViewModel, pages: List<SettingsPlan.PhonePage>) {
    Column(verticalArrangement = Arrangement.spacedBy(SxRowGap)) {
        Heading(stringResource(R.string.st_all_phone))
        for (page in pages) {
            val row = sxPhoneRow(page)
            ListRow(
                title = stringResource(row.title),
                detail = stringResource(row.detail),
                onClick = { vm.navigator.open(row.route) },
            )
        }
    }
}

// ─── About ──────────────────────────────────────────────────────────────────

@Composable
private fun SxAbout(offer: AppOffer?, testing: Boolean, onUnlock: () -> Unit) {
    val context = LocalContext.current
    val toast = LocalFlash.current
    val copier = rememberCopier()
    val build = stringResource(R.string.info_app_compile, AboutBuild.name, AboutBuild.code)
    val unlockedWords = stringResource(R.string.prefs_qa_unlocked)
    val copiedWords = stringResource(R.string.thread_clipped)
    val noBrowserWords = stringResource(R.string.about_github_no_browser)
    var taps by remember { mutableIntStateOf(0) }
    val row = AboutUpdate.of(offer, AppUpgrader.step, AppUpgrader.offer)

    Section(stringResource(R.string.info)) {
        Panel {
            FactRow(
                key = stringResource(R.string.info_app),
                value = build,
                code = true,
                // Counts only while the testing tools are off; once they're on, a tap does nothing.
                onClick = if (testing) null else fun() {
                    taps += 1
                    if (taps == SX_UNLOCK_TAPS) {
                        onUnlock()
                        QaTools.open(context)
                        toast(unlockedWords)
                    }
                },
                onLongClick = {
                    copier.copy(build, build)
                    if (!copier.saysCopied) toast(copiedWords)
                },
                onLongClickLabel = stringResource(R.string.thread_clip),
            )
            if (row != null) AboutUpdateRow(row)
        }
        ListRow(
            title = stringResource(R.string.about_github),
            detail = stringResource(R.string.about_github_repo),
            onClick = {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_REPO)))
                } catch (e: Exception) {
                    toast(noBrowserWords)
                }
            },
        )
    }
}

// ─── Display, Typing and their words ────────────────────────────────────────

@Composable
internal fun ChoiceWords(title: String, body: String) {
    val look = kitLook()
    Column {
        Prose(title, style = look.strong, color = look.ink)
        Prose(body, style = look.body, color = look.muted)
    }
}

@Composable
internal fun DisplaySection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val size by TextSize.state(context)
    Section(stringResource(R.string.st_display), modifier) {
        Panel {
            ChoiceWords(stringResource(R.string.st_text_size), stringResource(R.string.st_text_size_desc))
            Segments(
                options = listOf(
                    TextSize.SMALL to stringResource(R.string.st_text_small),
                    TextSize.DEFAULT to stringResource(R.string.st_text_default),
                    TextSize.LARGE to stringResource(R.string.st_text_large),
                ),
                value = size,
                onChange = { TextSize.set(context, it) },
            )
        }
        Panel {
            ChoiceWords(stringResource(R.string.st_font), stringResource(R.string.st_font_desc))
            Segments(
                options = listOf(
                    FontChoice.Console to stringResource(R.string.st_font_console),
                    FontChoice.Original to stringResource(R.string.st_font_original),
                    FontChoice.Noto to stringResource(R.string.st_font_noto),
                ),
                value = Faces.choice,
                onChange = { FontPref.set(context, it) },
            )
        }
        AgentsInListRow()
    }
}

@Composable
internal fun TypingSection() {
    val context = LocalContext.current
    val enter by EnterKeyPref.state(context)
    Section(stringResource(R.string.st_typing)) {
        Panel {
            ChoiceWords(stringResource(R.string.st_enter_key), stringResource(R.string.st_enter_key_desc))
            Segments(
                options = listOf(
                    EnterKey.Send to stringResource(R.string.st_enter_send),
                    EnterKey.NewLine to stringResource(R.string.st_enter_newline),
                ),
                value = enter,
                onChange = { EnterKeyPref.set(context, it) },
            )
        }
    }
}

// ─── The sub pages ──────────────────────────────────────────────────────────

@Composable
internal fun SettingsSubPage(r: Screen, vm: StationViewModel, onBack: () -> Unit) {
    when (r) {
        is Screen.ServerSettings -> SxServerPage(r.server, vm, onBack)
        is Screen.IsolatedSettings -> SxIsolatedPage(r, vm, onBack)
        Screen.NotificationSettings -> SxPhonePage(r, stringResource(R.string.shade_prefs), onBack) { SxNotifications(vm) }
        Screen.TopBarSettings -> SxPhonePage(r, stringResource(R.string.st_top_bar), onBack) { TopBarSection() }
        Screen.CardSwipeSettings -> SxPhonePage(r, stringResource(R.string.st_card_swipes), onBack) { CardSwipeSection() }
        Screen.TypingVoiceSettings -> SxPhonePage(r, stringResource(R.string.st_typing_voice), onBack) {
            TypingSection()
            VoiceRecognitionSection()
        }
        Screen.LogSettings -> SxPhonePage(r, stringResource(R.string.st_logs), onBack) {
            ListRow(
                title = stringResource(R.string.diallog_heading),
                detail = stringResource(R.string.diallog_blurb),
                onClick = { vm.navigator.open(Screen.DialLog) },
            )
            DebugLogSection()
        }
        else -> Unit
    }
}

/** A page of this phone's own settings: the app's bar, then [parts] in one scrolling column. */
@Composable
private fun SxPhonePage(r: Screen, title: String, onBack: () -> Unit, parts: @Composable ColumnScope.() -> Unit) {
    KitScreen {
        ScreenFrame(sourceKey = r.slot, title = title, onBack = onBack) { top, source ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().then(source),
                contentPadding = screenPadding(top = top + SxTopRoom, bottom = screenBottom() + SxBottomRoom),
            ) {
                item(key = SX_PAGE_KEY) {
                    Column(verticalArrangement = Arrangement.spacedBy(SxPartGap), content = parts)
                }
            }
        }
    }
}

/** A value looked at now, and again every two seconds while it's on screen. */
@Composable
private fun <T> sxPolled(read: () -> T): T {
    val latest by rememberUpdatedState(read)
    val state = remember { mutableStateOf(read()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(SX_RECHECK_MS)
            state.value = latest()
        }
    }
    return state.value
}

@Composable
private fun SxNotifications(vm: StationViewModel) {
    val context = LocalContext.current
    val ask = LocalAlertPrompt.current
    val canPost = sxPolled { Kernel.alerts.mayAlert() }
    val exempt = sxPolled {
        val power = context.getSystemService(PowerManager::class.java)
        power == null || power.isIgnoringBatteryOptimizations(context.packageName)
    }

    NotificationDefaults()
    SwitchRow(
        title = stringResource(R.string.bg_heading),
        checked = vm.behind,
        onChange = { vm.holdReach(it) },
        detail = stringResource(R.string.bg_blurb),
    )
    if (!canPost) {
        Banner(BannerKind.Warning, stringResource(R.string.shade_off), action = stringResource(R.string.shade_let), onAction = ask)
    }
    if (vm.behind && !exempt) {
        Banner(
            BannerKind.Warning,
            stringResource(R.string.prefs_power_note),
            action = stringResource(R.string.prefs_power_let),
            onAction = {
                try {
                    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                    // Nothing on this phone opens it: the banner stays, there's nothing more to do.
                }
            },
        )
    }
}

// ─── A server's page ────────────────────────────────────────────────────────

/** What a server's page keeps across its parts: a request on its way, so a second tap does nothing. */
private class SxPageWork(val scope: CoroutineScope) {
    val checklistBusy: MutableState<Boolean> = mutableStateOf(false)
    val browseBusy: MutableState<Boolean> = mutableStateOf(false)
}

@Composable
private fun SxServerPage(server: String, vm: StationViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val testing = remember { sxTestingOn(context) }
    val entry = vm.everyHub.firstOrNull { it.first.id == server }
    val wentBack = remember { mutableStateOf(false) }

    if (entry == null) {
        SxForgotten(Screen.ServerSettings(server), vm, onBack, wentBack)
        return
    }

    val (s, h) = entry
    val all = vm.everyHub.size > 1
    // Asked again whenever the screen on top changes, so coming back from Isolated sessions' page shows what changed there.
    val isolated = rememberIsolatedReadiness(h, again = vm.navigator.current)
    val facts = SettingsPlan.ServerFacts(
        id = h.serverId,
        link = s.state,
        files = h.computer.browseOutsideWorkspaces != null,
        claude = EngineLead.hasClaude(h.claude),
        isolated = isolated.offered,
    )
    val parts = SettingsPlan.serverParts(facts, all, testing)
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val work = remember(scope) { SxPageWork(scope) }

    val currentParts by rememberUpdatedState(parts)
    val asked = SettingsLink.prompted
    LaunchedEffect(asked) {
        val began = SettingsLink.prompted
        val key = SettingsLink.due() ?: return@LaunchedEffect
        try {
            val index = currentParts.indexOfFirst { it.key == key }
            if (index >= 0) listState.animateScrollToItem(index)
        } finally {
            if (SettingsLink.prompted == began) SettingsLink.served()
        }
    }

    KitScreen {
        ScreenFrame(
            sourceKey = SX_SERVER_SOURCE,
            title = s.name,
            onBack = onBack,
            actions = { ReachChip(s.state, problem = h.reach.issue) },
            // The chip is drawn to the bar's edge; it isn't a button with room of its own.
            endInset = 0.dp,
        ) { top, source ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().then(source),
                state = listState,
                contentPadding = screenPadding(top = top, bottom = screenBottom() + SxBottomRoom),
                verticalArrangement = Arrangement.spacedBy(SxPartGap),
            ) {
                for (part in parts) {
                    item(key = part.key) {
                        when (part) {
                            is SettingsPlan.Server -> SxServerBox(vm, s, h, part.waiting)
                            is SettingsPlan.ClaudeCode -> ClaudeCodeSection(h)
                            is SettingsPlan.Isolated -> IsolatedSettingsRow(
                                readiness = isolated,
                                onOpen = { vm.navigator.open(Screen.IsolatedSettings(part.server)) },
                            )
                            is SettingsPlan.Providers -> SxProvidersRow(vm, h, part.server, all)
                            is SettingsPlan.Files -> SxFiles(h, work)
                            is SettingsPlan.Checklist -> SxChecklistRow(h, work)
                        }
                    }
                }
            }
        }
    }
}

/** A page whose server was forgotten: it draws nothing, and leaves once if it ([r]) is still the screen on top. */
@Composable
private fun SxForgotten(r: Screen, vm: StationViewModel, onBack: () -> Unit, wentBack: MutableState<Boolean>) {
    val back by rememberUpdatedState(onBack)
    LaunchedEffect(Unit) {
        if (!wentBack.value && vm.navigator.current == r) {
            wentBack.value = true
            back()
        }
    }
}

/** A server's Isolated sessions page: a phone page's frame around the host's [IsolatedSettings] for that server's hub. */
@Composable
private fun SxIsolatedPage(r: Screen.IsolatedSettings, vm: StationViewModel, onBack: () -> Unit) {
    val entry = vm.everyHub.firstOrNull { it.first.id == r.server }
    val wentBack = remember { mutableStateOf(false) }
    if (entry == null) {
        SxForgotten(r, vm, onBack, wentBack)
        return
    }
    val h = entry.second
    SxPhonePage(r, stringResource(R.string.iso_settings_title), onBack) { IsolatedSettings(h) }
}

@Composable
private fun SxServerBox(vm: StationViewModel, s: ServerStatus, h: NetStation, waiting: Boolean) {
    val context = LocalContext.current
    val toast = LocalFlash.current
    val confirm = LocalAffirm.current
    val connected = h.reach.condition == ReachState.Open
    val unknown = stringResource(R.string.unclear)

    Column(verticalArrangement = Arrangement.spacedBy(SxRowGap)) {
        // The Connection box.
        Panel {
            if (connected && laneWord(h.computer.over) != null) LaneRow(stringResource(R.string.computer_lane), h.computer.over)
            val address = h.computer.link ?: h.enrolment.address
            val addressKey = stringResource(R.string.computer_address)
            val daemonKey = stringResource(R.string.info_server_app)
            val claudeKey = stringResource(R.string.info_claude)
            val claudeValue = if (!EngineLead.hasClaude(h.claude)) stringResource(R.string.engines_info_not_set_up)
            else h.claude?.release ?: h.computer.claudeRelease ?: unknown
            val codex = h.codex
            val codexKey = stringResource(R.string.engines_info_codex)
            val waitingWords = stringResource(R.string.st_all_waiting)
            FactRows(code = true) {
                fact(addressKey, address)
                if (waiting) {
                    Prose(waitingWords, style = Lettering.fine, color = Hue.textMuted)
                } else {
                    fact(daemonKey, h.computer.release ?: unknown)
                    fact(claudeKey, claudeValue)
                    if (codex != null) fact(codexKey, codex.release ?: unknown)
                }
            }
            val battery = h.computer.power
            if (battery != null && connected) SxBatteryRow(battery)
        }
        if (!waiting) {
            h.computer.update?.let { AutoUpdateRow(h, it) }
            if (connected) LoginContinueRow(h)
            h.computer.debug?.let { ServerDebugRow(h, it) }
        }
        if (h.reach.condition == ReachState.Cut || h.reach.condition == ReachState.Reopening) {
            val link = h.reach
            when (val gap = VersionGap.of(link.issue)) {
                null -> Panel {
                    Prose(reachIssueText(context.resources.strings, link), style = Lettering.fine, color = Hue.textMuted)
                    link.attempts?.let { LaneTriedRow(it, showBase = h.computer.over == Computer.OVER_REMOTE) }
                    Button(stringResource(R.string.redo_now), onClick = { h.tryAgain() })
                }
                VersionGap.ServerBehind -> VersionGapNote(gap, s.name)
                VersionGap.AppBehind -> {
                    val offer = link.offer
                    VersionGapNote(gap, s.name, onUpdate = offer?.let { { AppUpgrader.begin(context, it) } })
                }
            }
        }
        val question = stringResource(R.string.unlist_q, s.name)
        val questionBody = stringResource(R.string.unlist_detail)
        val forgetWord = stringResource(R.string.unlist)
        val offlineWords = stringResource(R.string.unlisted_disconnected)
        val id = h.serverId
        Button(
            stringResource(R.string.unlist_computer),
            kind = ButtonKind.Danger,
            onClick = {
                confirm(
                    AreYouSure(heading = question, mainText = questionBody, intent = forgetWord, risky = true) {
                        vm.dropServer(id) { reached -> if (!reached) toast(offlineWords) }
                    },
                )
            },
        )
    }
}

/** The battery's state in words. */
@Composable
private fun sxBatteryWords(b: Power): String {
    val minutes = b.runtimeLeft
    return when {
        b.plugged -> stringResource(R.string.computer_power_topping)
        b.onMains -> stringResource(R.string.computer_power_on_mains)
        minutes != null -> {
            val time = if (minutes < 60) stringResource(R.string.span_m, minutes)
            else stringResource(R.string.span_hm, minutes / 60, minutes % 60)
            stringResource(R.string.computer_power_left, time)
        }
        else -> stringResource(R.string.computer_power_discharging)
    }
}

@Composable
private fun SxBatteryRow(b: Power) {
    val words = sxBatteryWords(b)
    val tone = when {
        b.nearlyEmpty -> Hue.alarm
        b.weak -> Hue.caution
        else -> Hue.textMuted
    }
    val said = stringResource(R.string.computer_power_spoken, b.charge, words)
    Row(
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = said },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Prose(stringResource(R.string.computer_power), style = Lettering.fine, color = Hue.textDim)
        Spacer(Modifier.weight(1f))
        when {
            b.plugged -> Spark(Hue.highlight.copy(alpha = 0.7f))
            b.onMains -> Emblem(Mark.Connector, color = Hue.textDim)
            b.runtimeLeft != null -> Emblem(Mark.Hourglass, color = Hue.textDim)
            else -> Unit
        }
        Spacer(Modifier.width(SxMarkGap))
        // Whole and wrapping: it may take more than one line on a narrow phone, never cut.
        Prose(words, modifier = Modifier.weight(1f, fill = false), style = Lettering.fine, color = Hue.textDim)
        Spacer(Modifier.width(SxMarkGap))
        PowerMark(b.charge, tone)
        Spacer(Modifier.width(SxMarkGap))
        Prose(b.charge.toString() + SX_PERCENT, style = Lettering.codeSmall, color = tone, maxLines = 1)
    }
}

@Composable
private fun SxProvidersRow(vm: StationViewModel, h: NetStation, server: String, all: Boolean) {
    val n = h.backends.size
    ListRow(
        title = stringResource(R.string.backends),
        detail = if (h.codex != null) pluralStringResource(R.plurals.engines_settings_blurb, n, n) else stringResource(R.string.backends_blurb, n),
        onClick = {
            if (all) vm.visit(server)
            vm.navigator.open(Screen.Backends)
        },
    )
}

@Composable
private fun SxChecklistRow(h: NetStation, work: SxPageWork) {
    val opener = LocalLauncher.current
    val toast = LocalFlash.current
    val title = stringResource(R.string.testing_qa)
    ListRow(
        title = title,
        detail = stringResource(R.string.qa_blurb),
        onClick = {
            if (!work.checklistBusy.value) {
                work.checklistBusy.value = true
                work.scope.launch {
                    try {
                        h.qaList().fold(
                            onSuccess = { opener.browse(it, title) },
                            onFailure = { toast(it.message.orEmpty()) },
                        )
                    } finally {
                        work.checklistBusy.value = false
                    }
                }
            }
        },
    )
}

@Composable
private fun SxFiles(h: NetStation, work: SxPageWork) {
    val toast = LocalFlash.current
    val confirm = LocalAffirm.current
    val on = h.computer.browseOutsideWorkspaces == true
    var open by rememberSaveable { mutableStateOf(false) }
    val checkTitle = stringResource(R.string.prefs_explore_verify_heading)
    val checkSub = stringResource(R.string.prefs_explore_verify_under)
    val checkAction = stringResource(R.string.st_browse_check_action)

    fun set(value: Boolean) {
        work.browseBusy.value = true
        work.scope.launch {
            try {
                h.allowBeyondWorkspaces(value).onFailure { toast(it.message.orEmpty()) }
            } finally {
                work.browseBusy.value = false
            }
        }
    }

    Section(stringResource(R.string.prefs_documents)) {
        SwitchRow(
            title = stringResource(R.string.prefs_explore_heading),
            checked = on,
            onChange = { want ->
                if (!work.browseBusy.value) {
                    if (want) confirm(AreYouSure(checkTitle, checkSub, checkAction, risky = true) { set(true) }) else set(false)
                }
            },
            detail = stringResource(R.string.prefs_explore_blurb),
        )
        ExtraToggle(stringResource(R.string.reason_it_counts), open) { open = !open }
        AnimatedVisibility(open) {
            Prose(stringResource(R.string.prefs_explore_reason), style = Lettering.fine, color = Hue.textMuted)
        }
    }
}
