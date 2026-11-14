// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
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

/**
 * The phone's window that every pop-up's card floats in: a full-screen, edge-to-edge, clear dialog window over the app,
 * with the app's own scrim (warmed by [tint] where there is one) and the app behind blurred while it's open (Android 12
 * and later; dimmed a little more where it can't be). A tap on the scrim, or Back, calls [onDismiss]; [pane] names the
 * window to a screen reader. [content] is placed at the bottom centre and told whether its card should be on screen yet
 * (`shown`), a moment after the window arrives (at once under Reduce Motion).
 */
@Composable
internal fun GlassWindow(onDismiss: () -> Unit, pane: String, tint: Color?, content: @Composable (shown: Boolean) -> Unit) {
    val appView = LocalView.current
    val canBlur = Build.VERSION.SDK_INT >= 31
    val density = LocalDensity.current
    val reduced = LocalMotion.current.reduced
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        CompositionLocalProvider(LocalDensity provides density) {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            SideEffect { window?.let { glassClearWindow(it) } }

            var shown by remember { mutableStateOf(reduced) }
            val fade = remember { Animatable(if (reduced) 1f else 0f) }
            LaunchedEffect(Unit) {
                shown = true
                fade.animateTo(1f, tween(Motion.DIALOG))
            }

            if (canBlur) {
                val full = with(density) { 14.dp.toPx() }
                DisposableEffect(appView) {
                    val count = (appView.getTag(R.id.glass_blur_count) as? Int) ?: 0
                    appView.setTag(R.id.glass_blur_count, count + 1)
                    onDispose {
                        val left = ((appView.getTag(R.id.glass_blur_count) as? Int) ?: 1) - 1
                        appView.setTag(R.id.glass_blur_count, left)
                        if (left <= 0) appView.setRenderEffect(null)
                    }
                }
                LaunchedEffect(appView) {
                    snapshotFlow { fade.value }.collect { share -> glassBlur(appView, full * share) }
                }
            }

            val scrim = HN.bg.copy(alpha = if (canBlur) 0.34f else 0.66f)
            Box(
                Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val warmth = tint?.let { Brush.verticalGradient(listOf(Color.Transparent, it.copy(alpha = 0.10f))) }
                        onDrawBehind {
                            val a = fade.value
                            drawRect(scrim, alpha = a)
                            if (warmth != null) drawRect(warmth, alpha = a)
                        }
                    }
                    .pointerInput(Unit) { detectTapGestures { onDismiss() } }
                    .semantics { paneTitle = pane }
                    .imePadding()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(top = 24.dp, bottom = 10.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
                content(shown)
            }
        }
    }
}

/** Blurs [view] by [px] (none under half a pixel, or before Android 12). */
private fun glassBlur(view: View, px: Float) {
    val effect = if (px < 0.5f || Build.VERSION.SDK_INT < 31) null else RenderEffect.createBlurEffect(px, px, Shader.TileMode.CLAMP)
    view.setRenderEffect(effect)
}

/** Clears the dialog's [window]: full screen, transparent, no dim of its own, edge to edge, light bar icons. */
private fun glassClearWindow(window: AndroidWindow) {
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
    val attributes = window.attributes
    if (attributes.layoutInDisplayCutoutMode != mode) {
        attributes.layoutInDisplayCutoutMode = mode
        window.attributes = attributes
    }
    WindowCompat.setDecorFitsSystemWindows(window, false)
    val bars = WindowCompat.getInsetsController(window, window.decorView)
    bars.isAppearanceLightStatusBars = false
    bars.isAppearanceLightNavigationBars = false
}
