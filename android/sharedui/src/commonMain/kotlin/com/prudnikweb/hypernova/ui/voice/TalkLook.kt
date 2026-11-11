package com.prudnikweb.hypernova.ui.voice

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp

data class TalkLook(
    val ink: Color,
    val soft: Color,
    val faint: Color,
    val accent: Color,
    val danger: Color,
    val warn: Color,
    val line: Color,
    val panel: Color,
    val panelSolid: Color,
    val noteFill: Color,
    val body: TextStyle,
    val label: TextStyle,
    val small: TextStyle,
    val figure: TextStyle,
    val reducedMotion: Boolean,
    /** Square corners on everything the voice part would otherwise round (Change 7). */
    val square: Boolean = false,
)

enum class TalkGlyph { Send, Mic }

class TalkParts(
    val glyph: @Composable (TalkGlyph, tint: Color, size: Dp) -> Unit,
    /**
     * The key's round surface (44 dp, given by the host): `lit` is the colour of its light, null is plain.
     * `filled` says it's also tinted with that colour throughout, rather than only lit from inside; never true when `lit` is null.
     * Draw `content` centred on it.
     */
    val disc: @Composable (lit: Color?, filled: Boolean, content: @Composable () -> Unit) -> Unit,
    /** A small busy mark; the host's. */
    val spinner: @Composable () -> Unit,
)

/** A rounded shape of [radius], or a square one when [TalkLook.square]. */
internal fun TalkLook.corners(radius: Dp): Shape = if (square) RectangleShape else RoundedCornerShape(radius)

/** An exponential ease out, used for things that appear. */
internal val ExpoOut = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
