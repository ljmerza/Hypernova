package com.prudnikweb.hypernova.ui.voice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay

/**
 * The drawing clock's step. Longer than one frame (16 ms) on purpose: Compose's test clock advances a
 * frame at a time while anything is pending, so a step of one frame or less would never let it idle.
 */
internal const val TICK_MS = 40L

/**
 * A drawing clock: while [running], the returned state advances by [TICK_MS] every [TICK_MS],
 * and [onTick] runs first with the new time. Read the state only inside draw blocks, so a tick
 * redraws without recomposing.
 *
 * It's driven by `delay` rather than `withFrameNanos`: a never-ending frame-callback loop keeps
 * Compose's test clock from ever being idle, while delays follow the test clock and never block it.
 */
@Composable
internal fun rememberDrawClock(running: Boolean, onTick: (Long) -> Unit = {}): MutableLongState {
    val clock = remember { mutableLongStateOf(0L) }
    val tick by rememberUpdatedState(onTick)
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        while (true) {
            delay(TICK_MS)
            val next = clock.longValue + TICK_MS
            tick(next)
            clock.longValue = next
        }
    }
    return clock
}
