// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Toast
import com.prudnikweb.hypernova.ui.console.body
import dev.chrisbanes.haze.hazeSource
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.ui.console.tag
import com.prudnikweb.hypernova.ui.console.title

// ─── A pushed screen's frame ─────────────────────────────────────────────────────

/** The top bar's fading edge: the room left under its words so they never sit over the fade. */
private val BarFade = 30.dp

/** How far the content's first line may start inside the bar's faded edge. */
private val BarOverlap = 6.dp

/** The guess for the bar's height below the status bar, before it's measured. */
private val BarGuess = 100.dp

/**
 * The frame of every page opened from another (a settings page, an agent's page, a file): the page fills the screen and
 * scrolls beneath a frosted top bar holding Back ([onBack]), the page's [title] with its [subtitle] (or
 * [subtitleContent]) and a [lead] mark, the page's own [actions], and optionally [below] under that row. [content] gets
 * `top`, how far down its first line must start to read under the bar, and `source`, the modifier that makes the page's
 * scrolling container this screen's blur source (keyed [sourceKey]). [endInset] is how far the last action's target
 * reaches into the side margin.
 */
@Composable
fun ScreenScaffold(
    sourceKey: String,
    title: String,
    onBack: () -> Unit,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    below: (@Composable ColumnScope.() -> Unit)? = null,
    subtitleContent: (@Composable () -> Unit)? = null,
    lead: (@Composable () -> Unit)? = null,
    endInset: Dp = TargetInset,
    content: @Composable BoxScope.(top: Dp, source: Modifier) -> Unit,
) {
    val haze = LocalHaze.current
    val look = kitLook()
    val density = LocalDensity.current
    var barPx by remember { mutableIntStateOf(-1) }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val top = if (barPx < 0) {
        statusTop + BarGuess
    } else {
        (with(density) { barPx.toDp() } - BarOverlap).coerceAtLeast(1.dp)
    }
    val source = remember(haze, sourceKey) { Modifier.hazeSource(haze, zIndex = Z.CONTENT, key = sourceKey) }

    Box(Modifier.fillMaxSize()) {
        content(top, source)
        BlurredTop(
            haze, sourceKey,
            Modifier.fillMaxWidth().onSizeChanged { barPx = it.height },
            fade = BarFade,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(top = 6.dp, bottom = BarFade)
                    .barSides(startInset = TargetInset, endInset = endInset),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    GlyphButton(Glyph.Back, stringResource(R.string.back), onBack)
                    Spacer(Modifier.width(6.dp))
                    if (lead != null) {
                        lead()
                        Spacer(Modifier.width(8.dp))
                    }
                    Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                        HText(
                            title, style = look.title, color = look.ink,
                            maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip,
                        )
                        if (subtitleContent != null) {
                            Spacer(Modifier.height(2.dp))
                            subtitleContent()
                        } else if (subtitle != null) {
                            Spacer(Modifier.height(2.dp))
                            HText(
                                subtitle, style = look.quiet(), color = HN.inkDim,
                                maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip,
                            )
                        }
                    }
                    actions()
                }
                if (below != null) {
                    Spacer(Modifier.height(8.dp))
                    Column(Modifier.fillMaxWidth().padding(start = TargetInset, end = endInset), content = below)
                }
            }
        }
    }
}

/** The look's small, quiet monospaced style: the tag's size at the regular weight. */
private fun ConsoleLook.quiet() = tag.copy(fontWeight = FontWeight.Normal)

// ─── The room at the bottom ──────────────────────────────────────────────────────

/**
 * How tall the tabs are, from the screen's bottom edge, on a Settings page that shows them (the root provides it there);
 * 0 elsewhere.
 */
val LocalTabsRoom: ProvidableCompositionLocal<Dp> = compositionLocalOf { 0.dp }

/**
 * What a pushed screen's content must leave free at its bottom: the tabs' room ([LocalTabsRoom]) or the navigation bar,
 * whichever is taller (the tabs already stand on the navigation bar).
 */
@Composable
fun screenBottom(): Dp =
    maxOf(LocalTabsRoom.current, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())

// ─── Asking before a tab leaves a page ───────────────────────────────────────────

/**
 * The holder through which a page asks before a tab takes it away. The root provides it on Settings' pages; a tapped
 * tab calls the held function with its "go", or goes at once when it holds none. Null (no asking) elsewhere.
 */
val LocalTabsAsk: ProvidableCompositionLocal<MutableState<((go: () -> Unit) -> Unit)?>?> =
    staticCompositionLocalOf { null }

/**
 * Makes a tab ask before leaving this page, as its Back does, while the page is shown: puts into [LocalTabsAsk]'s
 * holder a function that always calls the latest [ask] with the tab's "go", and empties the holder when the page leaves
 * unless another page has put its own there since. Does nothing where no holder is provided.
 */
@Composable
fun AskBeforeTabs(ask: (go: () -> Unit) -> Unit) {
    val holder = LocalTabsAsk.current
    val latest = rememberUpdatedState(ask)
    val mine: (go: () -> Unit) -> Unit = remember { { go -> latest.value(go) } }
    DisposableEffect(holder, mine) {
        holder?.value = mine
        onDispose {
            if (holder != null && holder.value === mine) holder.value = null
        }
    }
}

// ─── The toast ───────────────────────────────────────────────────────────────────

/** How high the toast sits above the navigation bar, clear of the tabs and a chat's message box. */
private val ToastLift = 148.dp

/** How far under the status bar the toast sits while the keyboard is open. */
private val ToastDrop = 12.dp

/**
 * A short message ([toast]) floating up for a moment over everything, centred near the bottom (near the top while the
 * keyboard is open). A tap on it calls [onDismiss]; the app takes it away by passing null, and it fades out still
 * showing its last words. Fills the screen ([modifier]).
 */
@Composable
fun ToastHost(toast: Toast?, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val last = remember { arrayOfNulls<Toast>(1) }
    if (toast != null) last[0] = toast
    val shown = toast ?: last[0]
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = toast != null,
            modifier = if (keyboard) {
                Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.statusBars).padding(top = ToastDrop)
            } else {
                Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = ToastLift)
            },
            enter = fadeIn(tween(Motion.DIALOG)) +
                slideInVertically(tween(Motion.REVEAL, easing = Motion.Expo)) { it / 2 },
            exit = fadeOut(tween(Motion.DIALOG)) + slideOutVertically(tween(Motion.DIALOG)) { it / 3 },
        ) {
            if (shown != null) ToastCard(shown.text, onDismiss)
        }
    }
}

@Composable
private fun ToastCard(text: String, onDismiss: () -> Unit) {
    val look = kitLook()
    Box(Modifier.screenSides()) {
        Box(
            Modifier
                .semantics { liveRegion = LiveRegionMode.Polite }
                .background(look.panel.compositeOver(HN.bg))
                .border(1.dp, look.line)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            HText(text, style = look.body, color = look.ink, maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip)
        }
    }
}
