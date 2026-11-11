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
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.components.IconKey
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.components.Panel
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.Type

/**
 * The session's terminal has text in its input box that isn't sent (typed on the Mac, or put
 * back there by an interrupt), so the prompt didn't go. Replace it, or go and look ([onOpen]: null where there's no terminal to go to).
 */
@Composable
internal fun TerminalTextCard(pending: String, onReplace: () -> Unit, onOpen: (() -> Unit)?, onDismiss: () -> Unit) {
    // The kit's panel, outlined in the ask's colour (docs/DESIGN.md, "The kit").
    KitScreen {
        Panel(Modifier.fillMaxWidth(), edge = kitLook().ask) {
            // × lets it go once the text was dealt with in the terminal some other way.
            Row(verticalAlignment = Alignment.CenterVertically) {
                HText(stringResource(Str.busy_title), style = Type.heading, color = HN.ink, modifier = Modifier.weight(1f))
                IconKey(Glyph.Cross, stringResource(Str.busy_dismiss), onDismiss)
            }
            HText(pending, style = Type.monoSmall, color = HN.inkMuted)
            HText(stringResource(Str.busy_body), style = Type.small, color = HN.inkDim)
            Row(Modifier.height(IntrinsicSize.Min).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(stringResource(Str.busy_replace), onReplace, Modifier.weight(1f).fillMaxHeight(), kind = ButtonKind.Main)
                if (onOpen != null) Button(stringResource(Str.open_terminal), onOpen, Modifier.weight(1f).fillMaxHeight(), glyph = Glyph.Terminal)
            }
        }
    }
}

