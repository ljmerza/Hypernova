package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalWindowInfo
import com.prudnikweb.hypernova.ui.fx.SceneClock
import com.prudnikweb.hypernova.ui.fx.FrameAllowance
import com.prudnikweb.hypernova.ui.fx.Load
import com.prudnikweb.hypernova.ui.fx.LocalScene
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.theme.MotionChoices

/** Mint selection, as the phone's. */
private val ChosenTextColours = TextSelectionColors(handleColor = Hue.highlight, backgroundColor = Hue.highlight.copy(alpha = 0.28f))

/**
 * What the phone's HypernovaTheme is to it: the motion the marks may use and the clock they read. There's no system-wide Reduce Motion a JVM
 * can read: a test or a later setting says it in [reduced]. Still while the window hasn't the focus.
 */
@Composable
fun AtlasTheme(reduced: Boolean, content: @Composable () -> Unit) {
    val focused = LocalWindowInfo.current.isWindowFocused
    val clock = remember { SceneClock() }
    LaunchedEffect(clock, reduced, focused) {
        if (reduced || !focused) return@LaunchedEffect
        // A computer's one pace of frames, and no grain to move.
        clock.drive({ FrameAllowance.frameRate(it, Load.EASY, powerSave = false) }, grainFps = 0)
    }
    CompositionLocalProvider(
        LocalMovement provides MotionChoices(subdued = reduced),
        LocalScene provides clock,
        LocalTextSelectionColors provides ChosenTextColours,
        content = content,
    )
}
