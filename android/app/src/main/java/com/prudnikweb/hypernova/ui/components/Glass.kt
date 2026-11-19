// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import android.graphics.Color as AndroidColor
import android.view.Window as AndroidWindow
import android.os.Build
import android.graphics.drawable.ColorDrawable
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import androidx.compose.ui.platform.LocalView
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.R
import android.graphics.RenderEffect
import android.graphics.Shader
import android.view.View
import android.view.ViewGroup
import androidx.core.view.WindowCompat
import android.view.WindowManager

/** The scrim's strength where the app behind is blurred, and where it can't be (so words behind stay unreadable). */
private const val GlScrimBlurred = 0.55f
private const val GlScrimPlain = 0.88f
/** The tint's wash at the bottom, at its strongest. */
private const val GlTintWash = 0.16f
/** The blur's radius at full strength. */
private val GlBlurRadius = 24.dp
/** Room above and below the card. */
private val GlRoom = 12.dp

@Composable
internal fun GlassWindow(onDismiss: () -> Unit, pane: String, tint: Color?, content: @Composable (shown: Boolean) -> Unit) {
    val appDensity = LocalDensity.current
    val appView = LocalView.current
    val reduced = LocalMotion.current.reduced
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = true, usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        CompositionLocalProvider(LocalDensity provides appDensity) {
            val dialogView = LocalView.current
            DisposableEffect(dialogView) {
                (dialogView.parent as? DialogWindowProvider)?.window?.let(::glClear)
                onDispose { }
            }

            var shown by remember { mutableStateOf(reduced) }
            val fade = remember { Animatable(if (reduced) 1f else 0f) }
            LaunchedEffect(Unit) {
                if (!shown) {
                    withFrameNanos { }
                    shown = true
                }
                fade.animateTo(1f, tween(Motion.DIALOG))
            }

            val blurs = Build.VERSION.SDK_INT >= 31
            if (blurs) GlBlur(appView) { fade.value }

            val scrim = if (blurs) GlScrimBlurred else GlScrimPlain
            Box(Modifier.fillMaxSize().semantics { paneTitle = pane }) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .drawBehind {
                            val f = fade.value
                            drawRect(HN.bg.copy(alpha = scrim * f))
                            if (tint != null) {
                                drawRect(
                                    Brush.verticalGradient(
                                        0.45f to Color.Transparent,
                                        1f to tint.copy(alpha = GlTintWash * f),
                                    ),
                                )
                            }
                        }
                        .pointerInput(onDismiss) { detectTapGestures { onDismiss() } },
                )
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime))
                        .padding(vertical = GlRoom)
                        // The card takes its own taps; a tap on it never reaches the scrim.
                        .pointerInput(Unit) { detectTapGestures { } },
                ) {
                    KitScreen { content(shown) }
                }
            }
        }
    }
}

/** Makes the dialog's window clear: full screen, no background or dim, edge to edge, into the cutout, light bar icons. */
private fun glClear(window: AndroidWindow) {
    window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    window.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
    window.setDimAmount(0f)
    window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
    window.statusBarColor = AndroidColor.TRANSPARENT
    window.navigationBarColor = AndroidColor.TRANSPARENT
    window.isStatusBarContrastEnforced = false
    window.isNavigationBarContrastEnforced = false
    val mode = if (Build.VERSION.SDK_INT >= 30) {
        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    } else {
        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }
    val attrs = window.attributes
    if (attrs.layoutInDisplayCutoutMode != mode) {
        attrs.layoutInDisplayCutoutMode = mode
        window.attributes = attrs
    }
    WindowCompat.setDecorFitsSystemWindows(window, false)
    val bars = WindowCompat.getInsetsController(window, window.decorView)
    bars.isAppearanceLightStatusBars = false
    bars.isAppearanceLightNavigationBars = false
}

/**
 * Blurs the app's own [view] behind the window as [strength] (0..1) grows, counting the windows open over it on its
 * [R.id.glass_blur_count] tag; the last to close takes the effect away. A window that opens over another already blurred
 * keeps the blur full from the start, so it doesn't flicker.
 */
@Composable
private fun GlBlur(view: View, strength: () -> Float) {
    val full = with(LocalDensity.current) { GlBlurRadius.toPx() }
    var already by remember { mutableStateOf(false) }
    DisposableEffect(view) {
        val open = (view.getTag(R.id.glass_blur_count) as? Int) ?: 0
        already = open > 0
        view.setTag(R.id.glass_blur_count, open + 1)
        onDispose {
            val left = (((view.getTag(R.id.glass_blur_count) as? Int) ?: 1) - 1).coerceAtLeast(0)
            view.setTag(R.id.glass_blur_count, left)
            if (left == 0) view.setRenderEffect(null)
        }
    }
    LaunchedEffect(view) {
        var last = Float.NaN
        snapshotFlow { if (already) 1f else strength() }.collect { s ->
            val r = full * s.coerceIn(0f, 1f)
            if (r != last) {
                last = r
                view.setRenderEffect(if (r < 0.5f) null else RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP))
            }
        }
    }
}
