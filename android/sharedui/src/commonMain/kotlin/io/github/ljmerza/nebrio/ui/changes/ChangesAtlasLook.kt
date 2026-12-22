package io.github.ljmerza.nebrio.ui.changes

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.theme.Spacing

/**
 * The Changes pages' colours and type in the app's own palette, for a host that draws them beside something else:
 * the same values as the phone's own frame (`app/.../ui/changes/ChangesHost.kt`, `phoneChangesLook`), with the
 * side margin given by the host.
 */
fun atlasChangesLook(side: Dp = Spacing.side): ChangesLook = ChangesLook(
    ink = Hue.text,
    muted = Hue.textMuted,
    faint = Hue.textDim,
    accent = Hue.highlight,
    warning = Hue.caution,
    danger = Hue.alarm,
    rule = Hue.rule,
    band = Hue.text.copy(alpha = 0.09f),
    addedWash = Hue.highlight.copy(alpha = 0.10f),
    removedWash = Hue.alarm.copy(alpha = 0.10f),
    codeKeyword = Hue.highlightBright,
    codeText = Hue.caution,
    codeNumber = Hue.caution.copy(alpha = 0.7f),
    codeComment = Hue.textDim,
    heading = Lettering.main,
    body = Lettering.fine,
    small = Lettering.fine.copy(fontSize = 12.sp, lineHeight = 16.sp),
    code = Lettering.codeSmall,
    side = side,
)
