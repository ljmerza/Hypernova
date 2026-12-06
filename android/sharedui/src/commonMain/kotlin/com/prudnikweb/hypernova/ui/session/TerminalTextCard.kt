package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.data.Str
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.IconKey
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.components.Panel
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering

/**
 * Unsent text sits in the terminal's input box, so the prompt didn't go. Replace it, or go and look ([onOpen]: null where there's no terminal to go to).
 */
@Composable
internal fun TtyTextCard(pending: String, onReplace: () -> Unit, onOpen: (() -> Unit)?, onDismiss: () -> Unit) {
    // The kit's panel, outlined in the ask's colour (docs/DESIGN.md, "The kit").
    KitScreen {
        Panel(Modifier.fillMaxWidth(), edge = kitLook().ask) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Prose(stringResource(Str.occupied_heading), style = Lettering.headline, color = Hue.text, modifier = Modifier.weight(1f))
                IconKey(Mark.Close, stringResource(Str.occupied_putaway), onDismiss)
            }
            Prose(pending, style = Lettering.codeSmall, color = Hue.textMuted)
            Prose(stringResource(Str.occupied_detail), style = Lettering.fine, color = Hue.textDim)
            Row(Modifier.height(IntrinsicSize.Min).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(stringResource(Str.occupied_replace), onReplace, Modifier.weight(1f).fillMaxHeight(), kind = ButtonKind.Main)
                if (onOpen != null) Button(stringResource(Str.view_tty), onOpen, Modifier.weight(1f).fillMaxHeight(), glyph = Mark.Tty)
            }
        }
    }
}

