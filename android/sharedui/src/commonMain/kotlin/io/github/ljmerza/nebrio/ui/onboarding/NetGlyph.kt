package io.github.ljmerza.nebrio.ui.onboarding

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * The home-network glyph's square: the glyph is drawn in it, and the route chip draws its remote glyph at the same
 * size, so the chip keeps one size whichever route it shows.
 */
internal val netGlyphSide = 12.dp

/** The glyph's line. */
private val netGlyphLine = 1.2.dp

/** The glyph's drawing, in fractions of its side: the dot's centre height and radius, and the two arcs' radii. */
private const val NET_DOT_RADIUS = 1f / 12f
private const val NET_INNER_ARC = 4f / 12f
private const val NET_OUTER_ARC = 7f / 12f

/** The arcs' sweep, centred straight up (Compose measures angles clockwise from 3 o'clock). */
private const val NET_ARC_SWEEP = 90f
private const val NET_ARC_START = -90f - NET_ARC_SWEEP / 2f

/**
 * The home-network glyph, 12dp square, in thin round-capped lines of [color]: a dot low in the middle with two
 * concentric arcs above it like a signal's waves, the smaller nearer the dot, the whole drawing centred in its square.
 */
@Composable
internal fun HomeNetIcon(color: Color) {
    Canvas(Modifier.size(netGlyphSide)) {
        val side = size.minDimension
        val line = netGlyphLine.toPx()
        val dotR = NET_DOT_RADIUS * side
        val outer = NET_OUTER_ARC * side
        val inner = NET_INNER_ARC * side
        // Centre the drawing vertically: from the outer arc's top (with its line) to the dot's bottom.
        val dotY = (side + outer + line / 2f - dotR) / 2f
        val centre = Offset(size.width / 2f, dotY)
        drawCircle(color, radius = dotR, center = centre)
        for (r in floatArrayOf(inner, outer)) {
            drawArc(
                color = color,
                startAngle = NET_ARC_START,
                sweepAngle = NET_ARC_SWEEP,
                useCenter = false,
                topLeft = Offset(centre.x - r, centre.y - r),
                size = Size(r * 2f, r * 2f),
                style = Stroke(width = line, cap = StrokeCap.Round),
            )
        }
    }
}
