package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.components.AffirmDialog
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.data.DebugLog
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.ui.Launcher
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.LocalAffirm
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.desktop.LocalShell
import com.prudnikweb.hypernova.ui.components.LocalToastNow
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.desktop.Shell
import com.prudnikweb.hypernova.ui.components.ToastNow
import com.prudnikweb.hypernova.desktop.Ui

/** How bright the star chart is while a server is being paired. */
private const val PAIRING_CHART = 0.45f

/** How opaque the toast's and the zoom note's dark fill is. */
private const val NOTE_FILL_ALPHA = 0.96f

/** How strong the toast's red outline is. */
private const val TOAST_EDGE_ALPHA = 0.33f

/**
 * The window's content: the star chart, the one screen the shell's state asks for (Settings, an agent's rules,
 * pairing, or the sessions), the toast and the zoom note, all inside [AtlasTheme] with [reduced] motion, and with the
 * shared drawing's locals (questions, flashes, the toast, the ways out, the app's scope, the shell) provided.
 */
@Composable
fun RootScreen(shell: Shell, reduced: Boolean = false) {
    AtlasTheme(reduced) {
        WindowLocals(shell) {
            val hub = Kernel.running
            val pairing = hub == null || shell.adding
            val screenName = when {
                shell.settings -> "settings"
                pairing -> "pairing"
                else -> "sessions"
            }
            LaunchedEffect(screenName) { DebugLog.i("screen") { screenName } }
            Box(Modifier.fillMaxSize().background(Hue.ground)) {
                AtlasBackground(
                    week = hub?.allowance?.weeklyWindow ?: 0f,
                    modifier = Modifier.fillMaxSize(),
                    strength = if (pairing) PAIRING_CHART else 1f,
                )
                val agent = shell.rulesAgent
                when {
                    shell.settings && agent != null && hub != null -> RulesScreen(hub, agent, shell)
                    shell.settings -> SettingsScreen(shell)
                    hub == null || shell.adding -> EnrolScreen(shell, canCancel = hub != null)
                    else -> SessionsScreen(hub, Kernel.statuses, shell)
                }
                shell.toast?.let { words ->
                    WindowToast(
                        words,
                        onDismiss = { shell.dismissToast() },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(start = 24.dp, end = 24.dp, bottom = 64.dp),
                    )
                }
                shell.zoomNote?.let { words ->
                    ZoomBadge(words, Modifier.align(Alignment.TopCenter).padding(top = 14.dp))
                }
            }
        }
    }
}

/**
 * Everything in [content] drawn at [scale] pixels per dp, the font scale kept: only what a dp and an sp come to
 * changes, while layout, drawing and the pointer stay in pixels (so a click lands where it's aimed).
 */
@Composable
fun Scaled(scale: Float, content: @Composable () -> Unit) {
    val fontScale = LocalDensity.current.fontScale
    CompositionLocalProvider(LocalDensity provides Density(scale, fontScale), content = content)
}

/** What the root provides to everything below it, and the question it keeps (asked through [LocalAffirm]). */
@Composable
private fun WindowLocals(shell: Shell, content: @Composable () -> Unit) {
    var question by remember(shell) { mutableStateOf<AreYouSure?>(null) }
    val toastNow = remember(shell) { ToastNow(text = { shell.toast }, dismiss = { shell.dismissToast() }) }
    val launcher = remember(shell) { waysOut(shell) }
    val ask = remember(shell) { { q: AreYouSure -> question = q } }
    val flash = remember(shell) { { words: String -> shell.say(words) } }
    CompositionLocalProvider(
        LocalAffirm provides ask,
        LocalFlash provides flash,
        LocalToastNow provides toastNow,
        LocalLauncher provides launcher,
        LocalLifeScope provides Kernel.jobs,
        LocalShell provides shell,
    ) {
        content()
        question?.let { q ->
            AffirmDialog(
                visible = true,
                title = q.heading,
                body = q.mainText,
                confirm = q.intent,
                onConfirm = {
                    question = null
                    q.onYes()
                },
                onDismiss = { question = null },
                danger = q.risky,
            )
        }
    }
}

/**
 * The window's ways out for the shared drawing: a session it can show; what the desktop has no screen for yet says
 * it's on the phone rather than doing nothing; a file in a row doesn't open here; the Isolated sessions page opens
 * in this window's Settings.
 */
private fun waysOut(shell: Shell): Launcher {
    val choose = { id: String -> shell.choose(Kernel.activeId ?: "", id) }
    val onPhone = { words: Ui -> shell.say(words.text()) }
    return Launcher(
        chat = { id -> choose(id) },
        moveChat = { id -> choose(id) },
        documents = { _, _ -> onPhone(Ui.desk_files_on_phone) },
        document = { onPhone(Ui.desk_files_on_phone) },
        peek = { _, _, _ -> onPhone(Ui.desk_preview_on_phone) },
        browse = { _, _ -> onPhone(Ui.desk_preview_on_phone) },
        tty = { onPhone(Ui.desk_terminal_on_phone) },
        agent = { _, _ -> onPhone(Ui.desk_agent_on_phone) },
        providers = { onPhone(Ui.desk_settings_on_phone) },
        provider = { _, _ -> onPhone(Ui.desk_settings_on_phone) },
        connectionLog = { onPhone(Ui.desk_settings_on_phone) },
        settings = { onPhone(Ui.desk_settings_on_phone) },
        signIn = { onPhone(Ui.desk_settings_on_phone) },
        mcpServers = { onPhone(Ui.desk_settings_on_phone) },
        opensFiles = false,
        // This computer has the page; Settings is always about the server on screen, so the hub isn't needed.
        isolatedSettings = { _ -> shell.openIsolatedSettings() },
    )
}

/** The toast: the hub's refusal or a lost link, in a square dark box outlined faintly in red; a click puts it away. */
@Composable
private fun WindowToast(words: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .widthIn(max = 560.dp)
            .semantics { liveRegion = LiveRegionMode.Assertive }
            .background(Hue.ground900.copy(alpha = NOTE_FILL_ALPHA))
            .border(1.dp, Hue.alarm.copy(alpha = TOAST_EDGE_ALPHA))
            .clickable(onClickLabel = Ui.dismiss.text(), onClick = onDismiss)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Prose(words, style = Lettering.fine, color = Hue.text)
    }
}

/** The zoom note: the zoom level for a moment, small and out of the way at the top, on one line. */
@Composable
private fun ZoomBadge(words: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .background(Hue.ground900.copy(alpha = NOTE_FILL_ALPHA))
            .border(1.dp, Hue.ruleStrong)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Prose(words, style = Lettering.fine, color = Hue.text, maxLines = 1)
    }
}
