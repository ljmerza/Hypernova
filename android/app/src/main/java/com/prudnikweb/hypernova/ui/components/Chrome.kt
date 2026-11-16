// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.components

import androidx.compose.animation.core.Easing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import android.os.Build
import com.prudnikweb.hypernova.ui.fx.FrameBudget
import com.prudnikweb.hypernova.ui.theme.HN
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeSourceSelection
import dev.chrisbanes.haze.HazeState
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import dev.chrisbanes.haze.blur.hazeBlur

/**
 * The app's one blur state, which every blur source (the star chart, each screen's content) registers with and every
 * frosted bar reads from. The app's root provides it; reading it where none is provided fails with a message saying so.
 */
val LocalHaze: ProvidableCompositionLocal<HazeState> = staticCompositionLocalOf {
    error("LocalHaze: no HazeState provided. The app's root must provide one (CompositionLocalProvider(LocalHaze provides HazeState())) above any blurred bar or blur source.")
}

/** The blur sources' z-indices: the star chart behind everything ([COSMOS]) and a screen's own content ([CONTENT]). */
object Z {
    const val COSMOS = 0f
    const val CONTENT = 1f
}

/**
 * What a screen's frosted bars blur: the star chart (z-index [Z.COSMOS]) and only that screen's own content (the source
 * keyed [sourceKey]) out of [haze], so during a cross-fade a bar never picks up the other screen. Remembered per pair.
 */
@Composable
fun rememberEdgeInput(haze: HazeState, sourceKey: String): HazeInput = remember(haze, sourceKey) {
    HazeInput.Sources(haze, HazeSourceSelection.All.where { it.zIndex == Z.COSMOS || it.key == sourceKey })
}

/**
 * A frosted bar at the screen's top edge (a page's title bar): [content] over a blur of the chart and the screen keyed
 * [sourceKey], full strength at the edge and fading to none over the bar's last [fade] toward the screen's middle. On
 * phones without a live blur (before Android 12, or near the thermal limit) a still fill of the page's colour instead.
 */
@Composable
fun BlurredTop(
    haze: HazeState,
    sourceKey: String,
    modifier: Modifier = Modifier,
    fade: Dp = 30.dp,
    content: @Composable BoxScope.() -> Unit,
) = FrostedEdge(rememberEdgeInput(haze, sourceKey), atTop = true, modifier, fade, content)

/**
 * A frosted bar at the screen's bottom edge (the tabs, the chat's message box): as [BlurredTop], mirrored, so the blur is
 * full at the bottom edge and fades over the bar's top [fade].
 */
@Composable
fun BlurredBottom(
    haze: HazeState,
    sourceKey: String,
    modifier: Modifier = Modifier,
    fade: Dp = 36.dp,
    content: @Composable BoxScope.() -> Unit,
) = FrostedEdge(rememberEdgeInput(haze, sourceKey), atTop = false, modifier, fade, content)

/**
 * A frosted bottom bar that stays while screens change beneath it (the tabs on Settings' pages). Having no screen of its
 * own, it blurs the chart and every screen's content.
 */
@Composable
fun BlurredBottomOverScreens(
    haze: HazeState,
    modifier: Modifier = Modifier,
    fade: Dp = 36.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val input = remember(haze) {
        HazeInput.Sources(haze, HazeSourceSelection.All.where { it.zIndex == Z.COSMOS || it.zIndex == Z.CONTENT })
    }
    FrostedEdge(input, atTop = false, modifier, fade, content)
}

// ─── The bar itself ──────────────────────────────────────────────────────────────

/** How strong the blur is: words beneath can't be read. */
private val FrostRadius = 28.dp

/** The tint over the blur: the chart's shapes still show, the bar's words still read. */
private const val FrostTint = 0.55f

/** The still fill's strength where it's solid. */
private const val StillAlpha = 0.94f

/** Before the bar is measured, the fade is taken to start this far across it, from its edge. */
private const val GuessHold = 2f / 3f

/**
 * 0 up to [from], 1 from [to] on, a smooth step between. Fractions run from the bar's top to its bottom.
 */
private fun stepEasing(from: Float, to: Float): Easing {
    val a = from.coerceIn(0f, 1f)
    val b = to.coerceIn(a, 1f)
    return Easing { t ->
        when {
            t <= a -> 0f
            t >= b || b - a < 1e-4f -> 1f
            else -> {
                val x = (t - a) / (b - a)
                x * x * (3f - 2f * x)
            }
        }
    }
}

@Composable
private fun FrostedEdge(
    input: HazeInput,
    atTop: Boolean,
    modifier: Modifier,
    fade: Dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val sdk = Build.VERSION.SDK_INT
    val live = sdk >= 31 && FrameBudget.liveBlur(LocalMotion.current.heat)
    var heightPx by remember { mutableIntStateOf(0) }
    val fadePx = with(LocalDensity.current) { fade.toPx() }

    val behind = if (live) {
        val style = remember(heightPx, fadePx, atTop) { frostStyle(heightPx, fadePx, atTop) }
        Modifier.hazeBlur(input, style, if (sdk >= 33) HazePerformanceMode.Quality else null)
    } else {
        Modifier.drawWithCache {
            val h = size.height
            val solid = HN.bg.copy(alpha = StillAlpha)
            val clear = HN.bg.copy(alpha = 0f)
            val fadeShare = if (h > 0f) (fadePx / h).coerceIn(0f, 1f) else 1f - GuessHold
            val brush = if (atTop) {
                Brush.verticalGradient(0f to solid, (1f - fadeShare) to solid, 1f to clear)
            } else {
                Brush.verticalGradient(0f to clear, fadeShare to solid, 1f to solid)
            }
            onDrawBehind { drawRect(brush) }
        }
    }

    Box(
        modifier
            .onSizeChanged { heightPx = it.height }
            .graphicsLayer()
            .then(behind),
        content = content,
    )
}

private fun frostStyle(heightPx: Int, fadePx: Float, atTop: Boolean): HazeBlurStyle {
    val known = heightPx > 0
    // The share of the bar's height, from its top, where the fading part starts (top bar) or ends (bottom bar).
    val fadeShare = if (known) (fadePx / heightPx).coerceIn(0f, 1f) else 1f - GuessHold
    val endY = if (known) heightPx.toFloat() else Float.POSITIVE_INFINITY
    val progressive = if (atTop) {
        // Full at the top edge, held until the fade starts, none at the bar's inner border.
        HazeProgressive.verticalGradient(
            easing = stepEasing(1f - fadeShare, 1f),
            startY = 0f, startIntensity = 1f, endY = endY, endIntensity = 0f,
        )
    } else {
        // None at the bar's inner border, full once past the fade, held to the bottom edge.
        HazeProgressive.verticalGradient(
            easing = stepEasing(0f, fadeShare),
            startY = 0f, startIntensity = 0f, endY = endY, endIntensity = 1f,
        )
    }
    return HazeBlurStyle {
        blurRadius(FrostRadius)
        noiseFactor(0f)
        backgroundColor(HN.bg)
        colorEffects(listOf(HazeColorEffect.tint(HN.bg.copy(alpha = FrostTint))))
        progressive(progressive)
    }
}
