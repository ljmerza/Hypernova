// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.fx

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import com.prudnikweb.hypernova.ui.theme.LocalMotion

/** The characters noise is drawn from: capitals, digits and a few symbols. */
private const val NOISE_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789#@\$%&*"

/** How long a title takes to resolve, in ms: about two thirds of a second. */
private const val REVEAL_MS = 660L

/** How many times the noise changes along a reveal. */
private const val NOISE_STEPS = 14

/** How much of a character's place in the order comes from where it stands (the rest is its own jitter). */
private const val LEFT_TO_RIGHT = 0.55f

/**
 * [text] partway through its reveal: at [k] 0 none of it shows, at 1 (or more) all of it. Each character resolves once
 * [k] passes its own threshold, fixed by its position and the text's length; until then it shows a noise character
 * chosen by its position and [salt]. Spaces stay spaces, and the result is as long as [text].
 */
fun scramble(text: String, k: Float, salt: Int): String {
    if (k >= 1f) return text
    val thresholds = scrambleThresholds(text.length)
    val out = CharArray(text.length)
    for (i in text.indices) {
        val c = text[i]
        out[i] = when {
            c.isWhitespace() -> c
            k > thresholds[i] -> c
            else -> noiseFor(c, i, salt)
        }
    }
    return String(out)
}

/**
 * Each position's threshold for a text of [length]: all different, evenly spaced through 0..1 (exclusive), so the
 * characters resolve one by one, roughly left to right with some scatter, like a departure board.
 */
internal fun scrambleThresholds(length: Int): FloatArray {
    if (length == 0) return FloatArray(0)
    val score = FloatArray(length) { i ->
        val place = if (length == 1) 0f else i / (length - 1).toFloat()
        LEFT_TO_RIGHT * place + (1f - LEFT_TO_RIGHT) * unitHash(i, length * 7919 + 17)
    }
    val order = (0 until length).sortedWith(compareBy<Int> { score[it] }.thenBy { it })
    val thresholds = FloatArray(length)
    order.forEachIndexed { rank, i -> thresholds[i] = (rank + 1) / (length + 1).toFloat() }
    return thresholds
}

/** A noise character for position [i] under [salt], never [real] itself, so an unresolved character never looks done. */
private fun noiseFor(real: Char, i: Int, salt: Int): Char {
    val n = NOISE_CHARS.length
    var pick = (mixInts(i, salt) ushr 1) % n
    if (NOISE_CHARS[pick] == real) pick = (pick + 1) % n
    return NOISE_CHARS[pick]
}

/** A well-mixed int from two ints. */
private fun mixInts(a: Int, b: Int): Int {
    var h = a * -0x61c88647 + b * 0x27d4eb2f
    h = h xor (h ushr 15)
    h *= -0x7a143595
    h = h xor (h ushr 13)
    h *= -0x3d4d51cb
    return h xor (h ushr 16)
}

/** A value in 0..1 from two ints. */
private fun unitHash(a: Int, b: Int): Float = (mixInts(a, b) ushr 8) / (1 shl 24).toFloat()

/**
 * The session title to draw. With [enabled] and Reduce Motion off, the first time a text is composed it resolves out
 * of noise at an even speed over about two thirds of a second, the noise changing about fourteen times; then it is the
 * text. A new text starts a new reveal. Otherwise (or once Reduce Motion is on) it is the text at once.
 */
@Composable
fun rememberScrambled(text: String, enabled: Boolean): String {
    val reduced = LocalMotion.current.reduced
    // Whether this text plays its reveal is settled when it's first composed.
    val plays = remember(text) { enabled && !reduced }
    var shown by remember(text) { mutableStateOf(if (plays) scramble(text, 0f, 0) else text) }

    LaunchedEffect(text, plays) {
        if (!plays) return@LaunchedEffect
        val start = withFrameMillis { it }
        while (true) {
            val elapsed = withFrameMillis { it } - start
            val k = elapsed / REVEAL_MS.toFloat()
            if (k >= 1f) {
                shown = text
                break
            }
            shown = scramble(text, k, (k * NOISE_STEPS).toInt())
        }
    }
    return if (!enabled || reduced) text else shown
}
