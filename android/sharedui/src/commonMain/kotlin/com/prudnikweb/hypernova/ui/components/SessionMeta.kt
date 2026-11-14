// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import com.prudnikweb.hypernova.ui.theme.Type

/** Words in a seam's trail: [Type.label] with half its letter spacing, worked out each time (the faces can change). */
private val trailWords: TextStyle get() = Type.label.copy(letterSpacing = Type.label.letterSpacing * 0.5f)

/** A label beside a mark: [Type.small] at 12 / 16 sp, worked out each time. */
private val metaWords: TextStyle get() = Type.small.copy(fontSize = 12.sp, lineHeight = 16.sp)

/** A stamp's figures: [Type.monoSmall] at 10 / 14 sp. */
private val stampFigures: TextStyle get() = Type.monoSmall.copy(fontSize = 10.sp, lineHeight = 14.sp)

/** The model as a small chip, exactly a [TagChip]; whoever places it says the whole of it to a screen reader. */
@Composable
fun ModelChip(name: String, modifier: Modifier = Modifier, compact: Boolean = false) = TagChip(name, modifier, compact)

/** A name (never a state) as a small chip; [compact] makes it smaller. */
@Composable
fun TagChip(text: String, modifier: Modifier = Modifier, compact: Boolean = false) {
    val look = LocalConsole.current
    if (look != null) {
        Box(
            modifier
                .border(1.dp, look.line)
                .padding(horizontal = 6.dp, vertical = if (compact) 0.dp else 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            HText(text, style = look.body, color = look.ink)
        }
        return
    }
    Box(
        modifier
            .frostedGlass(null, glowX = 0.dp)
            .heightIn(min = if (compact) 18.dp else 22.dp)
            .padding(horizontal = if (compact) 6.dp else 8.dp, vertical = if (compact) 1.dp else 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        HText(
            text.uppercase(),
            style = Type.label.copy(letterSpacing = Type.label.letterSpacing * 0.6f),
            color = HN.inkMuted,
            maxLines = 1,
        )
    }
}

/** A quiet mark for a seam's trail: an optional [glyph], then [text] in small figures, in [color]. */
@Composable
fun Stamp(glyph: Glyph?, text: String, modifier: Modifier = Modifier, color: Color = HN.inkDim) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (glyph != null) {
            Icon(glyph, size = 10.dp, color = color, stroke = 1.1.dp)
            Spacer(Modifier.width(3.dp))
        }
        HText(text, style = stampFigures, color = color, maxLines = 1)
    }
}

/** Words in a seam's trail, in [color]. */
@Composable
fun SeamWords(text: String, modifier: Modifier = Modifier, color: Color = HN.inkDim) {
    HText(text, style = trailWords, color = color, maxLines = 1, modifier = modifier)
}

/** A count with its state's point of light in [color], still. */
@Composable
fun CountMark(text: String, color: Color, modifier: Modifier = Modifier) {
    val look = LocalConsole.current
    if (look != null) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).background(color))
            Spacer(Modifier.width(6.dp))
            HText(text, style = look.body, color = color)
        }
        return
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(8.dp)) {
            val u = 1.dp.toPx()
            drawCircle(
                Brush.radialGradient(listOf(color.copy(alpha = 0.4f), color.copy(alpha = 0f)), center = center, radius = 4 * u),
                radius = 4 * u,
                center = center,
            )
            drawCircle(color, radius = 1.9f * u, center = center)
        }
        Spacer(Modifier.width(4.dp))
        HText(text, style = trailWords, color = color, maxLines = 1)
    }
}

/** A hollow diamond struck through, in [color]: Claude can't reply for a while. */
@Composable
fun EclipseMark(color: Color, modifier: Modifier = Modifier, size: Dp = 12.dp) {
    Canvas(modifier.size(size)) {
        val r = this.size.minDimension / 2f
        struckDiamond(center, r * 0.78f, color.copy(alpha = 0.9f), 1.dp.toPx())
    }
}

/** The permission [mode] as its glyph, with its words [label] when given, in [color]. */
@Composable
fun ModeTag(mode: String, label: String?, modifier: Modifier = Modifier, color: Color = HN.inkDim) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(modeGlyph(mode), size = 12.dp, color = color, stroke = 1.2.dp)
        if (label != null) {
            Spacer(Modifier.width(4.dp))
            HText(label, style = metaWords, color = color, maxLines = 1)
        }
    }
}

/** A figure [text] in [color] after its [glyph], the glyph a step dimmer. */
@Composable
fun GlyphFigure(glyph: Glyph, text: String, modifier: Modifier = Modifier, color: Color = HN.inkMuted, size: Dp = 12.dp) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(glyph, size = size, color = HN.inkDim, stroke = 1.1.dp)
        Spacer(Modifier.width(4.dp))
        HText(text, style = Type.monoSmall, color = color, maxLines = 1)
    }
}

/** How long since a session was last active: a clock and [age]; a screen reader hears [said] and nothing inside. */
@Composable
fun SessionStamp(age: String, said: String, modifier: Modifier = Modifier) {
    Row(modifier.clearAndSetSemantics { contentDescription = said }, verticalAlignment = Alignment.CenterVertically) {
        Icon(Glyph.Clock, size = 10.dp, color = HN.inkDim, stroke = 1.1.dp)
        Spacer(Modifier.width(3.dp))
        HText(age, style = stampFigures, color = HN.inkDim, maxLines = 1)
    }
}
