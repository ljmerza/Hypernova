package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.prudnikweb.hypernova.data.AgentSettingsReply
import com.prudnikweb.hypernova.ui.settings.ClaudeCodeSection
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.DebugLog
import com.prudnikweb.hypernova.data.DebugLogger
import com.prudnikweb.hypernova.data.DebugSendFlow
import com.prudnikweb.hypernova.data.DebugSendState
import com.prudnikweb.hypernova.desktop.DesktopPlatform
import com.prudnikweb.hypernova.desktop.DesktopStrings
import com.prudnikweb.hypernova.desktop.DesktopTokens
import com.prudnikweb.hypernova.data.EnterKey
import com.prudnikweb.hypernova.desktop.EnterKeyPref
import com.prudnikweb.hypernova.desktop.FileWhy
import com.prudnikweb.hypernova.ui.components.FrostedCard
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.components.HomeMark
import com.prudnikweb.hypernova.ui.settings.IsolatedSettingsRow
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.desktop.KeyPlace
import com.prudnikweb.hypernova.ui.components.Capsule
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.desktop.Shell
import com.prudnikweb.hypernova.desktop.TokenPlace
import com.prudnikweb.hypernova.ui.settings.TopBarSection
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.ui.home.rememberIsolatedReadiness
import java.text.SimpleDateFormat
import java.util.Date

/** The desktop's Settings screen. */
@Composable
fun SettingsScreen(shell: Shell) {
    val hub = Kernel.running
    var form by remember { mutableStateOf<String?>(null) }
    if (shell.isolatedPage && hub != null) {
        IsolatedSettingsPane(hub, onBack = { shell.isolatedPage = false })
        return
    }
    val page = shell.settingsPage
    if (page != null) {
        DeskSettingsPage(shell, hub, page, onBack = { shell.settingsPage = null })
        return
    }
    val open = form
    if (open != null && hub != null) {
        AgentFormPane(hub, open, onBack = { form = null })
        return
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
            SettingsHeader(shell)
            SettingsGap(16.dp)
            AlertsSection()
            val platform = Kernel.platform
            if (platform is DesktopPlatform) {
                SettingsGap(16.dp)
                KeySection(platform)
            }
            val logger = DebugLog.logger
            if (logger != null) {
                SettingsGap(16.dp)
                DebugSection(shell, logger)
            }
            SettingsGap(16.dp)
            EnterKeySection()
            SettingsGap(16.dp)
            Ribbon(Ui.st_top_bar.text())
            SettingsGap(8.dp)
            TopBarSection()
            DeskAppSettings(shell)
            if (hub != null) {
                SettingsGap(16.dp)
                RulesSection(shell, hub)
                SettingsGap(16.dp)
                ClaudeCodeSection(hub, Modifier.fillMaxWidth())
                val isolated = rememberIsolatedReadiness(hub)
                if (isolated.offered) {
                    SettingsGap(16.dp)
                    IsolatedSettingsRow(isolated, onOpen = { shell.isolatedPage = true }, Modifier.fillMaxWidth())
                }
                SettingsGap(16.dp)
                AgentFormLinks(onOpen = { form = it })
                DeskServerSettings(shell, hub)
            }
        }
    }
}

// ─── Pieces ─────────────────────────────────────────────────────────────────

@Composable
private fun SettingsGap(height: Dp) = Spacer(Modifier.height(height))

@Composable
private fun Small(text: String, color: Color = Hue.text) = Prose(text, style = Lettering.fine, color = color)

@Composable
private fun SmallPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: CapsuleKind = CapsuleKind.Neutral,
    enabled: Boolean = true,
) = Capsule(text, onClick = onClick, modifier = modifier, kind = kind, height = 36.dp, enabled = enabled)

@Composable
private fun SettingsSection(title: String, live: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Ribbon(title)
    SettingsGap(10.dp)
    FrostedCard(Modifier.fillMaxWidth()) {
        val inner = Modifier.fillMaxWidth().padding(16.dp)
        Column(if (live) inner.semantics { liveRegion = LiveRegionMode.Polite } else inner, content = content)
    }
}

@Composable
private fun SettingsHeader(shell: Shell) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        HomeMark(onClick = { shell.goHome() }, target = 32.dp)
        Spacer(Modifier.width(12.dp))
        Prose(Ui.desk_settings.text(), Modifier.weight(1f).semantics { heading() }, style = Lettering.banner)
        Capsule(Ui.go_previous.text(), onClick = { shell.settings = false }, kind = CapsuleKind.Faint, height = 32.dp)
    }
}

// ─── Alerts ─────────────────────────────────────────────────────────────────

@Composable
private fun AlertsSection() {
    SettingsSection(Ui.desk_alerts_title.text()) {
        Small(if (Kernel.alerts.mayAlert()) Ui.desk_alerts_tray.text() else Ui.desk_alerts_no_tray.text())
        SettingsGap(8.dp)
        Small(Ui.desk_alerts_only_open.text(), Hue.textMuted)
    }
}

// ─── Key and tokens ─────────────────────────────────────────────────────────

private fun keyWords(key: KeyPlace): Ui = when (key) {
    KeyPlace.Nowhere -> Ui.desk_key_none
    KeyPlace.InKeychain -> Ui.desk_key_keychain
    is KeyPlace.InFile -> when (key.why) {
        FileWhy.Down -> Ui.desk_key_file_down
        FileWhy.NoHelper -> Ui.desk_key_file_no_helper
        FileWhy.DidNotHold -> Ui.desk_key_file_did_not_hold
        FileWhy.TurnedOff -> Ui.desk_key_file_off
    }
}

private fun tokenWords(why: FileWhy): Ui = when (why) {
    FileWhy.Down -> Ui.desk_token_file_down
    FileWhy.NoHelper -> Ui.desk_token_file_no_helper
    FileWhy.DidNotHold -> Ui.desk_token_file_did_not_hold
    FileWhy.TurnedOff -> Ui.desk_token_file_off
}

private fun mightAnswer(why: FileWhy): Boolean = why == FileWhy.Down || why == FileWhy.DidNotHold

@Composable
private fun KeySection(platform: DesktopPlatform) {
    val key = platform.keys.place
    val tokens: DesktopTokens = platform.tokens
    val token = tokens.place
    val waiting = tokens.waiting
    SettingsSection(Ui.desk_key_title.text(), live = true) {
        var any = false
        if (!(key == KeyPlace.Nowhere && waiting.isNotEmpty())) {
            val inFile = key as? KeyPlace.InFile
            Small(keyWords(key).text(), if (inFile != null && inFile.why != FileWhy.TurnedOff) Hue.caution else Hue.text)
            if (inFile != null) {
                SettingsGap(8.dp)
                Small(Ui.desk_key_file_note.text(), Hue.textMuted)
            }
            any = true
        }
        for (w in waiting) {
            if (any) SettingsGap(8.dp)
            Small(waitWords(w), Hue.caution)
            any = true
        }
        when (token) {
            TokenPlace.None -> Unit
            TokenPlace.InKeychain -> {
                if (any) SettingsGap(8.dp)
                Small(Ui.desk_token_keychain.text())
                any = true
            }
            is TokenPlace.InFile -> {
                if (any) SettingsGap(8.dp)
                Small(tokenWords(token.why).text(), if (token.why == FileWhy.TurnedOff) Hue.text else Hue.caution)
                SettingsGap(8.dp)
                Small(Ui.desk_token_file_note.text(), Hue.textMuted)
                any = true
            }
        }
        val tryAgain = waiting.isNotEmpty() ||
            (key is KeyPlace.InFile && mightAnswer(key.why)) ||
            (token is TokenPlace.InFile && mightAnswer(token.why))
        if (tryAgain) {
            if (any) SettingsGap(12.dp)
            TryAgain(tokens)
        }
    }
}

// ─── Debug logging ──────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DebugSection(shell: Shell, logger: DebugLogger) {
    val scope = rememberCoroutineScope()
    val flow = remember(logger) { DebugSendFlow(scope, logger = { logger }) }
    LaunchedEffect(logger) { withContext(Dispatchers.IO) { logger.refresh() } }
    var asking by remember(logger) { mutableStateOf(false) }
    val on = logger.until > 0
    val empty = logger.empty
    val state = flow.state

    SettingsSection(Ui.debuglog_title.text()) {
        // The switch row: one switch node with the row's words.
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                value = on,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Switch,
                onValueChange = { if (on) logger.turnOff() else logger.turnOn() },
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Prose(Ui.debuglog_switch.text(), style = Lettering.main)
                SettingsGap(2.dp)
                val detail = if (on) {
                    val time = SimpleDateFormat(DesktopStrings.timePattern(withDay = true), DesktopStrings.locale).format(Date(logger.until))
                    Ui.debuglog_on_until.format(time)
                } else {
                    Ui.debuglog_off.text()
                }
                Small(detail, Hue.textDim)
            }
            Spacer(Modifier.width(12.dp))
            SwitchDrawing(on)
        }
        SettingsGap(8.dp)
        Small(Ui.debuglog_holds.text(), Hue.textMuted)
        SettingsGap(8.dp)
        Small(Ui.debuglog_crash_note.text(), Hue.textMuted)
        SettingsGap(12.dp)
        Box(Modifier.fillMaxWidth().height(1.dp).background(Hue.rule))
        SettingsGap(12.dp)
        val size = when {
            empty -> Ui.debuglog_none.text()
            logger.hasCrash -> Ui.debuglog_size_crash.format(DebugLog.size(logger.sizeBytes))
            else -> Ui.debuglog_size.format(DebugLog.size(logger.sizeBytes))
        }
        Small(size)
        SettingsGap(12.dp)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (Kernel.servers.isNotEmpty()) {
                SmallPill(
                    Ui.debuglog_send.text(),
                    onClick = { flow.send() },
                    kind = CapsuleKind.Main,
                    enabled = !empty && state !is DebugSendState.Sending,
                )
            }
            SmallPill(Ui.desk_open_folder.text(), enabled = !empty, onClick = {
                scope.launch {
                    val opened = withContext(Dispatchers.IO) {
                        logger.flush()
                        shell.desk.openFolder(logger.folder)
                    }
                    if (!opened) shell.say(Ui.desk_folder_failed.text())
                }
            })
            SmallPill(Ui.debuglog_copy_path.text(), enabled = !empty, onClick = {
                shell.desk.copy(logger.folder.path)
                shell.say(Ui.desk_folder_copied.text())
            })
            SmallPill(Ui.debuglog_clear.text(), kind = CapsuleKind.Faint, enabled = !empty, onClick = { asking = true })
        }
        if (asking) {
            SettingsGap(12.dp)
            Small(Ui.debuglog_clear_q.text())
            SettingsGap(4.dp)
            Small(Ui.debuglog_clear_body.text(), Hue.textMuted)
            SettingsGap(8.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallPill(Ui.debuglog_clear.text(), kind = CapsuleKind.Risky, onClick = {
                    asking = false
                    scope.launch {
                        withContext(Dispatchers.IO) { logger.clear() }
                        flow.dismiss()
                        shell.say(Ui.debuglog_cleared.text())
                    }
                })
                SmallPill(Ui.abort.text(), kind = CapsuleKind.Faint, onClick = { asking = false })
            }
        }
        if (state !is DebugSendState.Idle) {
            SettingsGap(12.dp)
            Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
                SendStateView(shell, flow, state)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SendStateView(shell: Shell, flow: DebugSendFlow, state: DebugSendState) {
    when (state) {
        DebugSendState.Idle -> Unit
        is DebugSendState.Choosing -> {
            Small(Ui.debuglog_send_to.text())
            SettingsGap(8.dp)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (s in state.servers) SmallPill(s.name, onClick = { flow.sendTo(s.id) })
                SmallPill(Ui.abort.text(), kind = CapsuleKind.Faint, onClick = { flow.dismiss() })
            }
        }
        is DebugSendState.Sending -> Small(Ui.debuglog_sending.format(state.server), Hue.textMuted)
        is DebugSendState.Sent -> {
            Small(Ui.debuglog_sent.format(state.server), Hue.highlight)
            SettingsGap(4.dp)
            SelectionContainer { Prose(state.saved.path, style = Lettering.codeSmall) }
            SettingsGap(8.dp)
            SmallPill(Ui.debuglog_copy_path.text(), onClick = {
                shell.desk.copy(state.saved.path)
                shell.say(Ui.debuglog_copied.text())
            })
        }
        is DebugSendState.TooOld -> Small(Ui.debuglog_too_old.format(state.server), Hue.caution)
        is DebugSendState.Failed -> Small(state.why.ifBlank { Ui.debuglog_send_failed.text() }, Hue.alarm)
    }
}

@Composable
private fun SwitchDrawing(on: Boolean) {
    Canvas(Modifier.size(36.dp, 20.dp)) {
        val half = size.height / 2f
        drawRoundRect(
            color = if (on) Hue.highlight.copy(alpha = 0.55f) else Hue.text.copy(alpha = 0.16f),
            cornerRadius = CornerRadius(half, half),
        )
        val atEnd = on == (layoutDirection == LayoutDirection.Ltr)
        val x = if (atEnd) size.width - half else half
        drawCircle(
            color = if (on) Hue.highlight else Hue.textMuted,
            radius = half * 0.72f,
            center = Offset(x, half),
        )
    }
}

// ─── Typing ─────────────────────────────────────────────────────────────────

@Composable
private fun EnterKeySection() {
    val current = EnterKeyPref.state().value
    SettingsSection(Ui.st_enter_key.text()) {
        Small(Ui.st_enter_key_desc.text())
        SettingsGap(10.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((key, words) in listOf(EnterKey.Send to Ui.st_enter_send, EnterKey.NewLine to Ui.st_enter_newline)) {
                val isCurrent = key == current
                SmallPill(
                    words.text(),
                    onClick = { EnterKeyPref.set(key) },
                    modifier = Modifier.semantics { selected = isCurrent },
                    kind = if (isCurrent) CapsuleKind.Main else CapsuleKind.Faint,
                )
            }
        }
    }
}

// ─── Permission rules ───────────────────────────────────────────────────────

@Composable
private fun RulesSection(shell: Shell, hub: Station) {
    SettingsSection(Ui.as_rules.text()) {
        Small(Ui.desk_rules_row.format(hub.computer.name))
        SettingsGap(10.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallPill(Ui.desk_rules_for_claude.text(), kind = CapsuleKind.Neutral, onClick = { shell.rulesAgent = AgentSettingsReply.CLAUDE })
            SmallPill(Ui.desk_rules_for_codex.text(), kind = CapsuleKind.Faint, onClick = { shell.rulesAgent = AgentSettingsReply.CODEX })
        }
    }
}
