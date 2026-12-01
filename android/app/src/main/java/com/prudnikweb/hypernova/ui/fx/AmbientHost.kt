package com.prudnikweb.hypernova.ui.fx

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import com.prudnikweb.hypernova.ui.fx.FrameAllowance
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.fx.LocalScene
import com.prudnikweb.hypernova.ui.fx.SceneClock
import com.prudnikweb.hypernova.ui.fx.Tempo
import androidx.lifecycle.repeatOnLifecycle

@Composable
fun ProvideSceneClock(clock: SceneClock, content: @Composable () -> Unit) {
    val motion = LocalMovement.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    // Keyed on the whole MotionChoices: any change cancels the running drive and starts afresh.
    LaunchedEffect(clock, motion, lifecycle) {
        if (motion.subdued) return@LaunchedEffect
        val rates = Tempo.entries.associateWith { FrameAllowance.frameRate(it, motion.load, motion.lowPower) }
        val grain = FrameAllowance.grainRate(motion.load, motion.lowPower)
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            clock.drive({ rates.getValue(it) }, grain)
        }
    }

    CompositionLocalProvider(LocalScene provides clock, content = content)
}
