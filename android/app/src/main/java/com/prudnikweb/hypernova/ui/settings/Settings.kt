// Modified by Leonardo Merza, 2026. See NOTICE.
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.AboutUpdate
import com.prudnikweb.hypernova.ui.update.AboutUpdateRow
import com.prudnikweb.hypernova.data.AgentLead
import com.prudnikweb.hypernova.data.AppUpdate
import com.prudnikweb.hypernova.data.AppUpdater
import com.prudnikweb.hypernova.ui.components.Banner
import com.prudnikweb.hypernova.ui.components.BannerKind
import com.prudnikweb.hypernova.ui.components.BatteryMark
import com.prudnikweb.hypernova.ui.components.Bolt
import com.prudnikweb.hypernova.BuildConfig
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.data.Confirm
import com.prudnikweb.hypernova.ui.components.ConnectionChip
import android.content.Context
import com.prudnikweb.hypernova.data.Core
import com.prudnikweb.hypernova.ui.components.EmptyState
import com.prudnikweb.hypernova.data.EnterKey
import com.prudnikweb.hypernova.ui.components.EnterKeyPref
import com.prudnikweb.hypernova.ui.components.FactRow
import com.prudnikweb.hypernova.ui.components.FactRows
import com.prudnikweb.hypernova.ui.theme.Faces
import com.prudnikweb.hypernova.ui.theme.FontChoice
import com.prudnikweb.hypernova.ui.theme.FontPref
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.home.HOME_SOURCE
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.components.Heading
import com.prudnikweb.hypernova.data.HubViewModel
import com.prudnikweb.hypernova.ui.components.Icon
import android.content.Intent
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.data.LiveHub
import com.prudnikweb.hypernova.ui.LocalAskNotifications
import com.prudnikweb.hypernova.ui.LocalConfirm
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.components.LocalHaze
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.data.Mac
import com.prudnikweb.hypernova.data.MacBattery
import com.prudnikweb.hypernova.ui.components.MoreToggle
import com.prudnikweb.hypernova.ui.components.Panel
import android.os.PowerManager
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Route
import com.prudnikweb.hypernova.ui.onboarding.RouteRow
import com.prudnikweb.hypernova.ui.components.ScreenScaffold
import com.prudnikweb.hypernova.ui.components.Section
import com.prudnikweb.hypernova.ui.components.Segments
import com.prudnikweb.hypernova.data.ServerStatus
import android.provider.Settings
import com.prudnikweb.hypernova.ui.components.SwitchRow
import com.prudnikweb.hypernova.ui.theme.TextSize
import com.prudnikweb.hypernova.ui.theme.Type
import android.net.Uri
import com.prudnikweb.hypernova.ui.components.Z
import com.prudnikweb.hypernova.ui.console.body
import dev.chrisbanes.haze.hazeSource
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.data.linkProblemText
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.rememberCopier
import com.prudnikweb.hypernova.ui.components.routeWord
import com.prudnikweb.hypernova.ui.components.screenBottom
import com.prudnikweb.hypernova.ui.components.screenPadding
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.data.strings
import com.prudnikweb.hypernova.ui.console.strong

// ─── The contract ───────────────────────────────────────────────────────────

internal const val GITHUB_REPO = "https://github.com/ljmerza/Hypernova"

/** The build About shows; a screen test pins it. */
internal object AboutBuild {
    var name: String = BuildConfig.VERSION_NAME
    var code: Int = BuildConfig.VERSION_CODE
}

/** The testing tools' switch on this phone. */
object TestingTools {
    private const val FILE = "hypernova"
    private const val KEY = "testingTools"
    fun unlocked(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY, false)
    fun unlock(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY, true).apply()
    }
}

private fun testingOn(context: Context): Boolean = BuildConfig.DEBUG || TestingTools.unlocked(context)

// ─── The tab ────────────────────────────────────────────────────────────────

@Composable
fun SettingsTab(vm: HubViewModel, top: Dp) {
    val context = LocalContext.current
    var testing by remember { mutableStateOf(testingOn(context)) }
    val every = vm.everyHub
    val all = every.size > 1
    val live = vm.live
    val listed: List<Pair<ServerStatus, LiveHub>> =
        if (all) every else every.filter { live != null && it.first.id == live.serverId }
    val parts = SettingsPlan.parts(listed.map { it.first.id }, testing)

    val offer: AppUpdate? = if (all) {
        val connected = every.filter { it.first.state == LinkState.Connected }
        val (mine, others) = connected.partition { live != null && it.first.id == live.serverId }
        AboutUpdate.newest((mine + others).map { it.second.appUpdate })
    } else live?.appUpdate

    // A jump another screen asked for: open the server's page that holds it.
    val hasHub = vm.hub != null
    LaunchedEffect(SettingsJump.asked, hasHub) {
        if (SettingsJump.wanted() == null || vm.hub == null) return@LaunchedEffect
        val ids = vm.everyHub.map { it.first.id }
        val target = SettingsJump.server?.takeIf { it in ids } ?: vm.live?.serverId
        if (target != null) vm.nav.push(Route.ServerSettings(target)) else SettingsJump.shown()
    }

    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    KitScreen {
        LazyColumn(
            Modifier.fillMaxSize().hazeSource(LocalHaze.current, zIndex = Z.CONTENT, key = HOME_SOURCE),
            contentPadding = screenPadding(top = top + 84.dp, bottom = bottomInset + 120.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (part in parts) {
                item(key = part.key) {
                    when (part) {
                        is SettingsPlan.Servers -> ServersPart(vm, listed, all)
                        SettingsPlan.Statistics -> ListRow(
                            stringResource(R.string.stats_title),
                            detail = if (all) stringResource(R.string.st_stats_desc_all)
                            else stringResource(R.string.st_stats_desc, listed.firstOrNull()?.first?.name ?: ""),
                            onClick = { vm.nav.push(Route.Statistics) },
                        )
                        SettingsPlan.Scheduled -> ListRow(
                            stringResource(R.string.scheduled_title),
                            detail = if (all) stringResource(R.string.st_scheduled_desc_all)
                            else stringResource(R.string.st_scheduled_desc, listed.firstOrNull()?.first?.name ?: ""),
                            onClick = { vm.nav.push(Route.Scheduled) },
                        )
                        is SettingsPlan.Phone -> PhonePart(vm, part.pages)
                        SettingsPlan.Display -> DisplaySection(Modifier.padding(top = 12.dp))
                        SettingsPlan.TerminalEngine -> TerminalEngineSection(Modifier.padding(top = 12.dp))
                        SettingsPlan.About -> AboutSection(offer, testing) { testing = true }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServersPart(vm: HubViewModel, listed: List<Pair<ServerStatus, LiveHub>>, all: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Heading(stringResource(if (all) R.string.st_servers else R.string.mac))
        if (listed.isEmpty()) {
            EmptyState(stringResource(R.string.not_paired), glyph = Glyph.Laptop)
        } else {
            val desc = stringResource(R.string.st_server_row_desc)
            for ((s, _) in listed) {
                ListRow(
                    s.name,
                    detail = desc,
                    trailing = { ConnectionChip(s.state) },
                    onClick = { vm.nav.push(Route.ServerSettings(s.id)) },
                )
            }
        }
    }
}

private class PageRow(val title: Int, val detail: Int, val route: Route)

private fun pageRow(p: SettingsPlan.PhonePage): PageRow = when (p) {
    SettingsPlan.PhonePage.Notifications -> PageRow(R.string.notifications, R.string.st_page_notifications_desc, Route.NotificationSettings)
    SettingsPlan.PhonePage.TopBar -> PageRow(R.string.st_top_bar, R.string.st_page_top_bar_desc, Route.TopBarSettings)
    SettingsPlan.PhonePage.CardSwipes -> PageRow(R.string.st_card_swipes, R.string.st_page_card_swipes_desc, Route.CardSwipeSettings)
    SettingsPlan.PhonePage.TypingAndVoice -> PageRow(R.string.st_typing_voice, R.string.st_page_typing_voice_desc, Route.TypingVoiceSettings)
    SettingsPlan.PhonePage.Tips -> PageRow(R.string.tips_title, R.string.tips_row_desc, Route.Tips)
    SettingsPlan.PhonePage.Logs -> PageRow(R.string.st_logs, R.string.st_page_logs_desc, Route.LogSettings)
}

@Composable
private fun PhonePart(vm: HubViewModel, pages: List<SettingsPlan.PhonePage>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Heading(stringResource(R.string.st_all_phone), Modifier.padding(top = 8.dp))
        for (p in pages) {
            val row = pageRow(p)
            ListRow(stringResource(row.title), detail = stringResource(row.detail), onClick = { vm.nav.push(row.route) })
        }
    }
}

// ─── About ──────────────────────────────────────────────────────────────────

@Composable
private fun AboutSection(offer: AppUpdate?, testing: Boolean, onUnlock: () -> Unit) {
    val context = LocalContext.current
    val toast = LocalToast.current
    val copier = rememberCopier()
    val build = stringResource(R.string.about_app_build, AboutBuild.name, AboutBuild.code)
    val unlockedWords = stringResource(R.string.st_checklist_unlocked)
    val copiedWords = stringResource(R.string.chat_copied)
    val noBrowser = stringResource(R.string.about_github_no_browser)
    val testingNow by rememberUpdatedState(testing)
    var taps by remember { mutableIntStateOf(0) }
    Section(stringResource(R.string.about), Modifier.padding(top = 12.dp)) {
        Panel {
            FactRow(
                stringResource(R.string.about_app),
                build,
                code = true,
                onClick = {
                    if (!testingNow) {
                        taps++
                        if (taps >= 7) {
                            onUnlock()
                            TestingTools.unlock(context)
                            toast(unlockedWords)
                        }
                    }
                },
                onLongClick = {
                    copier.copy(build, build)
                    if (!copier.saysCopied) toast(copiedWords)
                },
                onLongClickLabel = stringResource(R.string.chat_copy),
            )
            AboutUpdate.of(offer, AppUpdater.state, AppUpdater.target)?.let { AboutUpdateRow(it) }
        }
        ListRow(
            stringResource(R.string.about_github),
            detail = stringResource(R.string.about_github_repo),
            onClick = {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_REPO)))
                } catch (_: Exception) {
                    toast(noBrowser)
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
        HText(title, style = look.strong, color = look.ink)
        Spacer(Modifier.height(2.dp))
        HText(body, style = look.body, color = look.muted)
    }
}

@Composable
internal fun DisplaySection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Section(stringResource(R.string.st_display), modifier) {
        Panel {
            ChoiceWords(stringResource(R.string.st_text_size), stringResource(R.string.st_text_size_desc))
            val size by TextSize.state(context)
            Segments(
                listOf(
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
                listOf(
                    FontChoice.Console to stringResource(R.string.st_font_console),
                    FontChoice.Original to stringResource(R.string.st_font_original),
                    FontChoice.Noto to stringResource(R.string.st_font_noto),
                ),
                value = Faces.choice,
                onChange = { FontPref.set(context, it) },
            )
        }
    }
}

@Composable
internal fun TypingSection() {
    val context = LocalContext.current
    Section(stringResource(R.string.st_typing)) {
        Panel {
            ChoiceWords(stringResource(R.string.st_enter_key), stringResource(R.string.st_enter_key_desc))
            val enter by EnterKeyPref.state(context)
            Segments(
                listOf(
                    EnterKey.Send to stringResource(R.string.st_enter_send),
                    EnterKey.NewLine to stringResource(R.string.st_enter_newline),
                ),
                value = enter,
                onChange = { EnterKeyPref.set(context, it) },
            )
        }
    }
}

// ─── Sub pages ──────────────────────────────────────────────────────────────

@Composable
internal fun SettingsSubPage(r: Route, vm: HubViewModel, onBack: () -> Unit) {
    when (r) {
        is Route.ServerSettings -> ServerPage(r, vm, onBack)
        Route.NotificationSettings -> PhonePage(r, stringResource(R.string.notifications), onBack) { NotificationsSection(vm) }
        Route.TopBarSettings -> PhonePage(r, stringResource(R.string.st_top_bar), onBack) { TopBarSection() }
        Route.CardSwipeSettings -> PhonePage(r, stringResource(R.string.st_card_swipes), onBack) { CardSwipeSection() }
        Route.TypingVoiceSettings -> PhonePage(r, stringResource(R.string.st_typing_voice), onBack) {
            TypingSection()
            VoiceRecognitionSection()
        }
        Route.LogSettings -> PhonePage(r, stringResource(R.string.st_logs), onBack) {
            ListRow(
                stringResource(R.string.connlog_title),
                detail = stringResource(R.string.connlog_desc),
                onClick = { vm.nav.push(Route.ConnectionLog) },
            )
            DebugLogSection(modifier = Modifier.padding(top = 12.dp))
        }
        else -> Unit
    }
}

@Composable
private fun PhonePage(r: Route, title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    KitScreen {
        ScreenScaffold(sourceKey = r.key, title = title, onBack = onBack) { top, source ->
            LazyColumn(
                Modifier.fillMaxSize().then(source),
                contentPadding = screenPadding(top = top + 10.dp, bottom = screenBottom() + 32.dp),
            ) {
                item(key = "page") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.NotificationsSection(vm: HubViewModel) {
    val context = LocalContext.current
    NotificationDefaults()
    SwitchRow(
        stringResource(R.string.bg_title),
        vm.background,
        onChange = { vm.stayConnected(it) },
        detail = stringResource(R.string.bg_desc),
    )
    var canPost by remember { mutableStateOf(Core.notifier.canPost()) }
    var exempt by remember { mutableStateOf(batteryExempt(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000)
            canPost = Core.notifier.canPost()
            exempt = batteryExempt(context)
        }
    }
    if (!canPost) {
        Banner(
            BannerKind.Warning,
            stringResource(R.string.notif_off),
            action = stringResource(R.string.notif_allow),
            onAction = LocalAskNotifications.current,
        )
    }
    if (vm.background && !exempt) {
        Banner(
            BannerKind.Warning,
            stringResource(R.string.st_battery_line),
            action = stringResource(R.string.st_battery_allow),
            onAction = {
                try {
                    context.startActivity(
                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                } catch (_: Exception) {
                }
            },
        )
    }
}

private fun batteryExempt(context: Context): Boolean {
    val pm = context.getSystemService(PowerManager::class.java) ?: return true
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}

// ─── A server's page ────────────────────────────────────────────────────────

@Composable
private fun ServerPage(r: Route.ServerSettings, vm: HubViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val testing = remember { testingOn(context) }
    var wentBack by remember { mutableStateOf(false) }
    val entry = vm.everyHub.firstOrNull { it.first.id == r.server }
    if (entry == null) {
        LaunchedEffect(Unit) {
            if (!wentBack && vm.nav.top == r) {
                wentBack = true
                onBack()
            }
        }
        return
    }
    val (s, h) = entry
    val all = vm.everyHub.size > 1
    val parts = SettingsPlan.serverParts(
        SettingsPlan.ServerFacts(
            id = h.serverId,
            link = s.state,
            files = h.mac.browseOutsideProjects != null,
            claude = AgentLead.claudeAvailable(h.claude),
        ),
        all,
        testing,
    )
    val list = rememberLazyListState()
    val currentParts by rememberUpdatedState(parts)
    LaunchedEffect(SettingsJump.asked) {
        val began = SettingsJump.asked
        val key = SettingsJump.wanted() ?: return@LaunchedEffect
        try {
            val index = currentParts.indexOfFirst { it.key == key }
            if (index >= 0) list.animateScrollToItem(index)
        } finally {
            if (SettingsJump.asked == began) SettingsJump.shown()
        }
    }
    KitScreen {
        ScreenScaffold(
            sourceKey = "server-settings",
            title = s.name,
            onBack = onBack,
            actions = {
                Spacer(Modifier.width(10.dp))
                ConnectionChip(s.state)
            },
            endInset = 0.dp,
        ) { top, source ->
            LazyColumn(
                Modifier.fillMaxSize().then(source),
                state = list,
                contentPadding = screenPadding(top = top, bottom = screenBottom() + 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (part in parts) {
                    item(key = part.key) {
                        when (part) {
                            is SettingsPlan.Server -> ServerBox(vm, s, h, part.waiting)
                            is SettingsPlan.ClaudeCode -> ClaudeCodeSection(h, Modifier.padding(top = 12.dp))
                            is SettingsPlan.Providers -> ProvidersRow(vm, h, part.server, all)
                            is SettingsPlan.Files -> FilesSection(h)
                            is SettingsPlan.Checklist -> ChecklistRow(h)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerBox(vm: HubViewModel, s: ServerStatus, h: LiveHub, waiting: Boolean) {
    val context = LocalContext.current
    val toast = LocalToast.current
    val confirm = LocalConfirm.current
    val connected = h.link.state == LinkState.Connected
    val mac = h.mac
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Panel {
            if (connected && routeWord(mac.via) != null) RouteRow(stringResource(R.string.mac_route), mac.via)
            val unknown = stringResource(R.string.unknown)
            FactRows(code = true) {
                fact(stringResource(R.string.mac_address), mac.url ?: h.pairing.baseUrl)
                if (waiting) {
                    HText(stringResource(R.string.st_all_waiting), style = Type.small, color = HN.inkMuted)
                } else {
                    fact(stringResource(R.string.about_daemon), mac.daemonVersion ?: unknown)
                    val claude = if (!AgentLead.claudeAvailable(h.claude)) stringResource(R.string.ag_about_not_installed)
                    else h.claude?.version ?: mac.claudeVersion ?: unknown
                    fact(stringResource(R.string.about_claude), claude)
                    h.codex?.let { fact(stringResource(R.string.ag_about_codex), it.version ?: unknown) }
                }
            }
            val battery = mac.battery
            if (battery != null && connected) BatteryRow(battery)
        }
        if (!waiting) {
            mac.update?.let { AutoUpdateRow(h, it) }
            if (connected) LoginContinueRow(h)
            mac.debug?.let { ServerDebugRow(h, it) }
        }
        if (h.link.state == LinkState.Offline || h.link.state == LinkState.Reconnecting) {
            Panel {
                HText(linkProblemText(context.resources.strings, h.link), style = Type.small, color = HN.inkMuted)
                h.link.tried?.let { RouteTriedRow(it, showBase = mac.via == Mac.VIA_REMOTE) }
                Button(stringResource(R.string.retry_now), onClick = { h.retry() })
            }
        }
        val title = stringResource(R.string.forget_q, s.name)
        val body = stringResource(R.string.forget_body)
        val action = stringResource(R.string.forget)
        val offline = stringResource(R.string.forgot_offline)
        val id = s.id
        Button(
            stringResource(R.string.forget_mac),
            onClick = {
                confirm(
                    Confirm(title = title, body = body, action = action, danger = true) {
                        vm.forget(id) { reached -> if (!reached) toast(offline) }
                    },
                )
            },
            kind = ButtonKind.Danger,
        )
    }
}

@Composable
private fun BatteryRow(b: MacBattery) {
    val state = when {
        b.charging -> stringResource(R.string.mac_battery_charging)
        b.onAC -> stringResource(R.string.mac_battery_on_power)
        b.minutesLeft != null -> {
            val m = b.minutesLeft
            val time = if (m < 60) stringResource(R.string.dur_m, m) else stringResource(R.string.dur_hm, m / 60, m % 60)
            stringResource(R.string.mac_battery_left, time)
        }
        else -> stringResource(R.string.mac_battery_draining)
    }
    val tone = when {
        b.critical -> HN.danger
        b.low -> HN.amber
        else -> HN.inkMuted
    }
    val said = stringResource(R.string.mac_battery_said, b.percent, state)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 7.dp).clearAndSetSemantics { contentDescription = said },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HText(stringResource(R.string.mac_battery), style = Type.small, color = HN.inkDim)
        Spacer(Modifier.weight(1f))
        when {
            b.charging -> Bolt(HN.accent.copy(alpha = 0.85f))
            b.onAC -> Icon(Glyph.Plug, size = 12.dp, color = HN.inkDim, stroke = 1.2.dp)
            b.minutesLeft != null -> Icon(Glyph.Timer, size = 12.dp, color = HN.inkDim, stroke = 1.2.dp)
            else -> Unit
        }
        Spacer(Modifier.width(5.dp))
        HText(state, style = Type.small, color = HN.inkDim, maxLines = 1)
        Spacer(Modifier.width(14.dp))
        BatteryMark(b.percent, tone)
        Spacer(Modifier.width(5.dp))
        HText("${b.percent}%", style = Type.monoSmall, color = tone, maxLines = 1)
    }
}

@Composable
private fun ProvidersRow(vm: HubViewModel, h: LiveHub, server: String, all: Boolean) {
    val n = h.providers.size
    ListRow(
        stringResource(R.string.providers),
        Modifier.padding(top = 12.dp),
        detail = if (h.codex != null) pluralStringResource(R.plurals.ag_settings_desc, n, n)
        else stringResource(R.string.providers_desc, n),
        onClick = {
            if (all) vm.visit(server)
            vm.nav.push(Route.Providers)
        },
    )
}

@Composable
private fun ChecklistRow(h: LiveHub) {
    val scope = rememberCoroutineScope()
    val opener = LocalOpener.current
    val toast = LocalToast.current
    val title = stringResource(R.string.testing_checklist)
    var asking by remember { mutableStateOf(false) }
    ListRow(
        title,
        Modifier.padding(top = 12.dp),
        detail = stringResource(R.string.checklist_desc),
        onClick = {
            if (!asking) {
                asking = true
                scope.launch {
                    try {
                        h.checklist().fold(
                            onSuccess = { opener.web(it, title) },
                            onFailure = { toast(it.message ?: "") },
                        )
                    } finally {
                        asking = false
                    }
                }
            }
        },
    )
}

@Composable
private fun FilesSection(h: LiveHub) {
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    val confirm = LocalConfirm.current
    val on = h.mac.browseOutsideProjects == true
    var busy by remember { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf(false) }
    val checkTitle = stringResource(R.string.st_browse_check_title)
    val checkSub = stringResource(R.string.st_browse_check_sub)
    val checkAction = stringResource(R.string.st_browse_check_action)
    fun set(value: Boolean) {
        busy = true
        scope.launch {
            try {
                h.setBrowseOutsideProjects(value).onFailure { toast(it.message ?: "") }
            } finally {
                busy = false
            }
        }
    }
    Section(stringResource(R.string.st_files), Modifier.padding(top = 12.dp)) {
        SwitchRow(
            stringResource(R.string.st_browse_title),
            on,
            onChange = { value ->
                if (!busy) {
                    if (value) confirm(Confirm(checkTitle, checkSub, checkAction, danger = true) { set(true) })
                    else set(false)
                }
            },
            detail = stringResource(R.string.st_browse_desc),
        )
        MoreToggle(stringResource(R.string.why_it_matters), open) { open = !open }
        AnimatedVisibility(open) {
            HText(
                stringResource(R.string.st_browse_why),
                Modifier.padding(bottom = 8.dp),
                style = Type.small,
                color = HN.inkMuted,
            )
        }
    }
}
