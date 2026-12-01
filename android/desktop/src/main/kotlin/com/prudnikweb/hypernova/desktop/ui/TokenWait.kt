package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.components.Capsule
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.desktop.DesktopTokens
import com.prudnikweb.hypernova.ui.components.FrostedCard
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.desktop.Shell
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.desktop.WaitWhy
import com.prudnikweb.hypernova.desktop.WaitingServer

/** How bright the star chart is behind the wait card when it's the whole screen. */
private const val WAITING_CHART = 0.45f

/**
 * The window: the [RootScreen] as it is when no server waits for its token; otherwise the wait card said above
 * everything, as the whole screen (with a way into Settings) when there's no hub running and Settings isn't open, or
 * as a band over the root. A waiting server never shows the pairing field, which would read as being unpaired.
 */
@Composable
fun Root(shell: Shell, tokens: DesktopTokens, reduced: Boolean = false) {
    val waiting = tokens.waiting
    when {
        waiting.isEmpty() -> RootScreen(shell, reduced)
        Kernel.running == null && !shell.settings -> AtlasTheme(reduced) {
            Box(Modifier.fillMaxSize().background(Hue.ground)) {
                AtlasBackground(week = 0f, modifier = Modifier.fillMaxSize(), strength = WAITING_CHART)
                BoxWithConstraints(Modifier.fillMaxSize().padding(bottom = 64.dp)) {
                    val tall = maxHeight
                    Box(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Box(
                            Modifier.fillMaxWidth().heightIn(min = tall).padding(horizontal = 24.dp, vertical = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            WaitCard(tokens)
                        }
                    }
                }
                Capsule(
                    Ui.desk_settings.text(),
                    onClick = { shell.settings = true },
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
                    kind = CapsuleKind.Faint,
                    height = 36.dp,
                )
            }
        }
        else -> Column(Modifier.fillMaxSize()) {
            AtlasTheme(reduced) {
                Box(
                    Modifier.fillMaxWidth().background(Hue.ground).padding(horizontal = 16.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    WaitCard(tokens)
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                RootScreen(shell, reduced)
            }
        }
    }
}

/**
 * Asks the keychain again for the waiting servers' tokens: says it's asking (and can't be pressed) while it is. Settings
 * uses it too.
 */
@Composable
internal fun TryAgain(tokens: DesktopTokens) {
    val retrying = tokens.retrying
    Capsule(
        if (retrying) Ui.desk_token_retrying.text() else Ui.desk_token_retry.text(),
        onClick = { tokens.retry() },
        kind = CapsuleKind.Main,
        height = 36.dp,
        enabled = !retrying,
    )
}

/** One sentence, with its name, on why [w]'s sign-in token is still waiting in the keychain. */
internal fun waitWords(w: WaitingServer): String = when (w.why) {
    WaitWhy.Locked -> Ui.desk_wait_locked
    WaitWhy.Gone -> Ui.desk_wait_gone
    WaitWhy.NoHelper -> Ui.desk_wait_no_helper
    WaitWhy.TurnedOff -> Ui.desk_wait_off
}.format(w.name)

/** The wait card: why each server waits, a way to ask again, a way to forget each one, and what forgetting means. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WaitCard(tokens: DesktopTokens) {
    FrostedCard(
        modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        edge = Hue.caution,
    ) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
            Ribbon(Ui.desk_wait_title.text(), color = Hue.caution)
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                tokens.waiting.forEach { w -> Prose(waitWords(w), style = Lettering.fine, color = Hue.text) }
            }
            Spacer(Modifier.height(14.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TryAgain(tokens)
                tokens.waiting.forEach { w ->
                    Capsule(
                        Ui.desk_wait_forget.format(w.name),
                        onClick = { tokens.forget(w.id) },
                        kind = CapsuleKind.Faint,
                        height = 36.dp,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Prose(Ui.desk_wait_forget_note.text(), style = Lettering.fine, color = Hue.textMuted)
        }
    }
}
