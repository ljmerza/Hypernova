package com.prudnikweb.hypernova.ui.fx

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.prudnikweb.hypernova.ui.theme.LocalMovement

@Composable
fun ProvideSceneClock(clock: SceneClock, content: @Composable () -> Unit) {
    val motion = LocalMovement.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(clock, motion) {
        if (motion.subdued) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            clock.drive({ FrameAllowance.frameRate(it, motion.load, motion.lowPower) }, FrameAllowance.grainRate(motion.load, motion.lowPower))
        }
    }
    CompositionLocalProvider(LocalScene provides clock, content = content)
}
