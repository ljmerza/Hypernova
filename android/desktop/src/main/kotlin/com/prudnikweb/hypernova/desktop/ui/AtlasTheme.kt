package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalWindowInfo
import com.prudnikweb.hypernova.ui.fx.FrameAllowance
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.fx.Load
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.fx.LocalScene
import com.prudnikweb.hypernova.ui.theme.MotionChoices
import com.prudnikweb.hypernova.ui.fx.SceneClock

/** How strongly selected text is tinted, as on the phone. */
private const val SELECTION_ALPHA = 0.28f

/**
 * The window's theme of motion, as the phone's theme is to the phone: it tells everything in [content] whether to keep
 * still ([reduced]: a test's screen or a later setting), and gives the marks a scene clock that runs only while the
 * window has the focus and motion isn't reduced. Selected text is tinted as on the phone.
 */
@Composable
fun AtlasTheme(reduced: Boolean, content: @Composable () -> Unit) {
    val clock = remember { SceneClock() }
    val focused = LocalWindowInfo.current.isWindowFocused
    val runs = focused && !reduced
    LaunchedEffect(clock, runs) {
        // A computer has one pace of frames and no film grain to move; cancelling this stops the clock.
        if (runs) clock.drive(fps = { pace -> FrameAllowance.frameRate(pace, Load.EASY, powerSave = false) }, grainFps = 0)
    }
    val selection = remember {
        TextSelectionColors(handleColor = Hue.highlight, backgroundColor = Hue.highlight.copy(alpha = SELECTION_ALPHA))
    }
    CompositionLocalProvider(
        LocalMovement provides MotionChoices(subdued = reduced),
        LocalScene provides clock,
        LocalTextSelectionColors provides selection,
        content = content,
    )
}
