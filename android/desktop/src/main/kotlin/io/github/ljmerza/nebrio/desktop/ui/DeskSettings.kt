package io.github.ljmerza.nebrio.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.desktop.Shell
import io.github.ljmerza.nebrio.desktop.Ui
import io.github.ljmerza.nebrio.ui.components.Capsule
import io.github.ljmerza.nebrio.ui.components.CapsuleKind
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.theme.Prose

// What Settings draws beyond its own sections, and the pages that open from there. SettingsScreen.kt has a place for each and doesn't change
// for a new one: a new row goes in here, and a new page is a branch of [DeskSettingsPage] opened with `shell.settingsPage = "name"`.

/** This app's further settings, below the top bar's: each with the gap above it that it needs. */
@Composable
internal fun DeskAppSettings(shell: Shell) {
    Spacer(Modifier.height(16.dp))
    DeskNotifications(saysNoTray = false)
    Spacer(Modifier.height(16.dp))
    DeskDisplay()
}

/** The same for [hub]'s server, last on the page. */
@Composable
internal fun DeskServerSettings(shell: Shell, hub: Station) {
    Box(Modifier.padding(top = 16.dp)) { ProvidersRow(shell, hub) }
    DeskAgentRows(shell, hub)
    Spacer(Modifier.height(16.dp))
    DeskServerOptions(shell, hub)
}

/** The page of Settings called [page]; [hub] is null with no server on screen. A name nothing answers to goes back. */
@Composable
internal fun DeskSettingsPage(shell: Shell, hub: Station?, page: String, onBack: () -> Unit) {
    when {
        page.startsWith(PROVIDERS_PAGE) && hub != null -> ProvidersPage(shell, hub, page, onBack)
        page.startsWith(AGENT_PAGE) -> DeskAgentPage(shell, hub, page, onBack)
        else -> LaunchedEffect(page) { onBack() }
    }
}

/** The widest a settings page grows: wider than Settings' own column, since a list and a form sit in it. */
private val PAGE_MAX = 900.dp

/** How wide the page on screen grows: a page with two panes asks for more. */
internal val LocalDeskPageMax = compositionLocalOf { PAGE_MAX }

/** A page both apps have, in this window: its title and Back in a row, then [content], which starts right under it. */
@Composable
internal fun DeskPageFrame(title: String, onBack: () -> Unit, subtitle: String?, max: Dp? = null, content: @Composable BoxScope.(top: Dp, source: Modifier) -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = max ?: LocalDeskPageMax.current).fillMaxSize().padding(horizontal = 24.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Prose(title, Modifier.semantics { heading() }, style = Lettering.banner, color = Hue.text)
                    if (subtitle != null) Prose(subtitle, style = Lettering.fine, color = Hue.textDim)
                }
                Capsule(Ui.go_previous.text(), onClick = onBack, kind = CapsuleKind.Faint, height = 32.dp)
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { content(8.dp, Modifier) }
        }
    }
}
