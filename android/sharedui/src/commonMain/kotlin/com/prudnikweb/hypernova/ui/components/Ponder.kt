package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import com.prudnikweb.hypernova.ui.fx.SceneClock
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.fx.LocalScene
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.fx.Tempo
import com.prudnikweb.hypernova.ui.theme.restyle

/** One breath, dim to bright and back, in seconds: a little under two. */
private const val BreathSeconds = 1.8f

/** The breathing colour, read from [clock] each time the words are drawn and never in composition. */
private class BreathingInk(private val clock: SceneClock) : ColorProducer {
    override fun invoke(): Color {
        val t = clock.zigzag(BreathSeconds, pace = Tempo.Gentle)
        // Smoothstep: slow at both ends so it lingers at dim and at bright, quick through the middle.
        val eased = t * t * (3f - 2f * t)
        return lerp(Hue.highlightDim, Hue.highlightBright, eased)
    }
}

/** A colour that never moves. */
private class SteadyInk(private val colour: Color) : ColorProducer {
    override fun invoke(): Color = colour
}

/**
 * Words that show the agent is thinking. While [live] their colour breathes slowly between the dim and the bright accent,
 * redrawn from the app's shared clock without recomposing; under Reduce Motion or battery saver it holds still in the
 * accent; once not [live] it rests in [settled]. Inside the Console look the words take that look's type and wrap whole,
 * whatever [maxLines] says; elsewhere they keep [style] and [maxLines], ending with "…" when cut. The layout is the same
 * in every state.
 */
@Composable
fun PonderText(
    text: String,
    live: Boolean,
    modifier: Modifier = Modifier,
    style: TextStyle,
    settled: Color = Hue.highlightDim,
    maxLines: Int = 1,
) {
    val console = LocalConsole.current
    val motion = LocalMovement.current
    val clock = LocalScene.current
    val still = motion.subdued || motion.lowPower
    val ink: ColorProducer = remember(live, still, settled, clock) {
        when {
            !live -> SteadyInk(settled)
            still -> SteadyInk(Hue.highlight)
            else -> BreathingInk(clock)
        }
    }
    BasicText(
        text = text,
        modifier = modifier,
        style = if (console != null) console.restyle(style) else style,
        overflow = if (console != null) TextOverflow.Clip else TextOverflow.Ellipsis,
        maxLines = if (console != null) Int.MAX_VALUE else maxLines.coerceAtLeast(1),
        color = ink,
    )
}
