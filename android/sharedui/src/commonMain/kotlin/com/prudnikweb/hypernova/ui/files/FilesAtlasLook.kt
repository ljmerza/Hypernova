package com.prudnikweb.hypernova.ui.files

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Spacing

/**
 * The folder browser's and the file view's colours and type in the app's own palette, for every host: the phone's frame
 * (`app/.../ui/files/FilesHost.kt`) and the desktop's side pane draw with this one, the side margin given by the host.
 */
fun atlasFilesLook(side: Dp = Spacing.side): FilesLook = FilesLook(
    ink = Hue.text, muted = Hue.textMuted, faint = Hue.textDim, accent = Hue.highlight, warning = Hue.caution, danger = Hue.alarm, rule = Hue.rule,
    heading = Lettering.main, body = Lettering.fine, small = Lettering.fine.copy(fontSize = 12.sp, lineHeight = 16.sp), code = Lettering.codeSmall,
    side = side,
)
