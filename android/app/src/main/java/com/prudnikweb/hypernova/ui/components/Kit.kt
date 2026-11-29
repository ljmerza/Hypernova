// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Flash
import com.prudnikweb.hypernova.ui.console.body
import dev.chrisbanes.haze.hazeSource
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.ui.console.title

/** How deep the bar's fade is; the bar keeps this much room under its words. */
private val KtFade = 24.dp
/** How far the page's first line may start inside the bar's fade. */
private val KtOverlap = 8.dp
/** A typical bar's height under the status bar, for before the bar is measured. */
private val KtBarGuess = 56.dp + KtFade

@Composable
fun ScreenScaffold(
    sourceKey: String, title: String, onBack: () -> Unit, subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {}, below: (@Composable ColumnScope.() -> Unit)? = null,
    subtitleContent: (@Composable () -> Unit)? = null, lead: (@Composable () -> Unit)? = null,
    endInset: Dp = TargetInset,
    content: @Composable BoxScope.(top: Dp, source: Modifier) -> Unit,
) {
    val haze = LocalHaze.current
    val density = LocalDensity.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var barPx by remember { mutableIntStateOf(-1) }
    val top = if (barPx < 0) {
        statusTop + KtBarGuess
    } else {
        (with(density) { barPx.toDp() } - KtOverlap).coerceAtLeast(1.dp)
    }
    val source = remember(haze, sourceKey) { Modifier.hazeSource(haze, zIndex = Z.CONTENT, key = sourceKey) }

    Box(Modifier.fillMaxSize()) {
        content(top, source)
        BlurredTop(haze, sourceKey, Modifier.fillMaxWidth().onSizeChanged { barPx = it.height }, fade = KtFade) {
            KitScreen {
                val look = kitLook()
                Column(
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(bottom = KtFade),
                ) {
                    Row(
                        Modifier.fillMaxWidth().barSides(startInset = TargetInset, endInset = endInset),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlyphButton(Glyph.Back, stringResource(R.string.back), onBack)
                        if (lead != null) {
                            Spacer(Modifier.width(4.dp))
                            lead()
                        }
                        Column(Modifier.weight(1f).padding(start = 8.dp, end = 4.dp)) {
                            HText(title, style = look.title, color = look.ink)
                            when {
                                subtitleContent != null -> subtitleContent()
                                subtitle != null -> HText(subtitle, style = look.body, color = HN.inkDim)
                            }
                        }
                        actions()
                    }
                    if (below != null) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .barSides(startInset = TargetInset, endInset = endInset)
                                .padding(start = TargetInset, end = endInset),
                            content = below,
                        )
                    }
                }
            }
        }
    }
}

/** How tall the tabs are from the screen's bottom edge, on a Settings page that shows them; 0 elsewhere. */
val LocalTabsRoom: ProvidableCompositionLocal<Dp> = compositionLocalOf { 0.dp }

/** What a pushed page must leave free at its bottom: the tabs or the navigation bar, whichever is taller. */
@Composable
fun screenBottom(): Dp = max(LocalTabsRoom.current, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())

/** The holder a tapped tab asks before it goes (Settings' pages); null where there's none. */
val LocalTabsAsk: ProvidableCompositionLocal<MutableState<((go: () -> Unit) -> Unit)?>?> = staticCompositionLocalOf { null }

/** While this page shows, a tapped tab asks [ask] (the latest one) with its "go" before it goes. */
@Composable
fun AskBeforeTabs(ask: (go: () -> Unit) -> Unit) {
    val holder = LocalTabsAsk.current
    val latest = rememberUpdatedState(ask)
    val mine: (go: () -> Unit) -> Unit = remember { { go -> latest.value(go) } }
    if (holder != null) {
        DisposableEffect(holder) {
            holder.value = mine
            onDispose { if (holder.value === mine) holder.value = null }
        }
    }
}

/** Room under the toast: clear of the tabs and a chat's message box. */
private val KtToastLift = 120.dp
/** Room between the status bar and the toast while the keyboard is open. */
private val KtToastTop = 12.dp
/** How far the toast rises as it comes and sinks as it goes. */
private val KtToastTravel = 16.dp

@Composable
fun ToastHost(toast: Flash?, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val reduced = LocalMotion.current.reduced
    val last = remember { arrayOfNulls<String>(1) }
    if (toast != null) last[0] = toast.content
    val words = last[0]
    val keyboard = WindowInsets.ime.getBottom(density) > 0
    val travel = with(density) { KtToastTravel.roundToPx() }
    val enter: EnterTransition = fadeIn(tween(Motion.DIALOG)) +
        if (reduced) EnterTransition.None else slideInVertically(tween(Motion.REVEAL, easing = Motion.Expo)) { travel }
    val exit: ExitTransition = fadeOut(tween(Motion.DIALOG)) +
        if (reduced) ExitTransition.None else slideOutVertically(tween(Motion.DIALOG)) { travel }
    Box(modifier.fillMaxSize()) {
        val place = if (keyboard) {
            Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.statusBars).padding(top = KtToastTop)
        } else {
            Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = KtToastLift)
        }
        AnimatedVisibility(toast != null, place.screenSides(), enter = enter, exit = exit) {
            if (words != null) {
                KitScreen {
                    val look = kitLook()
                    Box(
                        Modifier
                            .background(HN.bg)
                            .background(look.panel)
                            .border(1.dp, look.line)
                            .clickable(onClick = onDismiss)
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        HText(words, style = look.body, color = look.ink)
                    }
                }
            }
        }
    }
}
