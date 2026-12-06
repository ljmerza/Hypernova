package com.prudnikweb.hypernova.ui.onboarding

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.data.Computer
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.components.kitLook
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.ui.console.tag

/** The home-network glyph's square, and its line. */
private val netGlyphSide = 12.dp
private val netGlyphLine = 1.2.dp

/** The glyph's drawing, in fractions of its side: the dot's centre height and radius, and the two arcs' radii. */
private const val NET_DOT_RADIUS = 1f / 12f
private const val NET_INNER_ARC = 4f / 12f
private const val NET_OUTER_ARC = 7f / 12f

/** The arcs' sweep, centred straight up (Compose measures angles clockwise from 3 o'clock). */
private const val NET_ARC_SWEEP = 90f
private const val NET_ARC_START = -90f - NET_ARC_SWEEP / 2f

/**
 * A small square chip in the Console look saying how the phone reaches this computer: over the home network when
 * [via] is [Computer.OVER_LOCAL], at a remote address otherwise. A screen reader hears it as one element saying the route.
 */
@Composable
fun LaneChip(via: String, modifier: Modifier = Modifier) {
    val look = kitLook()
    val local = via == Computer.OVER_LOCAL
    val word = stringResource(if (local) R.string.lane_chip_nearby else R.string.lane_chip_distant)
    val said = stringResource(if (local) R.string.lane_spoken_nearby else R.string.lane_spoken_distant)
    val ink = if (local) Hue.highlight else look.dim
    val outline = if (local) Hue.highlight else look.line

    Row(
        modifier
            .clearAndSetSemantics { contentDescription = said }
            .border(1.dp, outline, RectangleShape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (local) HomeNetIcon(ink) else Emblem(Mark.World, size = netGlyphSide, color = ink)
        Prose(word.uppercase(), style = look.tag, color = ink)
    }
}

/**
 * Settings' line for a computer's route: its name [key] in quiet small words at the start, the [LaneChip] for [via]
 * at the end, across the full width and at least 48dp tall. A long key wraps and leaves the chip its room.
 */
@Composable
fun LaneRow(key: String, via: String, modifier: Modifier = Modifier) {
    val look = kitLook()
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Weighted, so it's measured after the chip: it takes only what the chip leaves, and wraps in it.
        Prose(key, Modifier.weight(1f).padding(end = 12.dp), style = look.body, color = look.dim)
        LaneChip(via)
    }
}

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
