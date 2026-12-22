package io.github.ljmerza.nebrio.ui.providers

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Lettering

/** The app's own colours and faces for the shared agents-and-providers pieces, their words [side] from the edge. */
fun providersLook(side: Dp) = ProvidersLook(
    band = Hue.text.copy(alpha = 0.09f),
    ink = Hue.text, muted = Hue.textMuted, faint = Hue.textDim, accent = Hue.highlight, warning = Hue.caution, danger = Hue.alarm, rule = Hue.rule,
    heading = Lettering.main, body = Lettering.fine, small = Lettering.fine.copy(fontSize = 12.sp, lineHeight = 16.sp), code = Lettering.codeSmall,
    side = side,
)
