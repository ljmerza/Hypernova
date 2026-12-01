package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.components.PopupSheet
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.ui.session.ReopenButton
import com.prudnikweb.hypernova.ui.session.ReopenWords
import com.prudnikweb.hypernova.ui.session.rememberReopen
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering

/**
 * A History card's long-press menu (owner, 2026-11-16: "allow me to take a session out of History and put it back in [the
 * sessions] list without having to type something in"): its project and name, then Resume, which starts it again on its own
 * computer with nothing sent. The sheet stays while the server starts it ("Resuming…"), and says the server's words if it
 * refuses (its folder gone, say). Once started it's off History by its state and back on Home, idle: the sheet closes and a
 * toast says so. Nothing else is offered here: History has nothing running to stop, rename or restart.
 */
@Composable
internal fun HistoryMenu(hub: Station, s: Chat, onDismiss: () -> Unit) {
    val res = wordsNow()
    val toast = LocalFlash.current
    val run = rememberReopen(hub, s.ref)
    PopupSheet(s.name, onDismiss) {
        Prose(consoleCase(s.workspace), style = Lettering.caption, color = Hue.textDim)
        Spacer(Modifier.height(6.dp))
        Prose(s.name, style = Lettering.fine, color = Hue.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(12.dp))
        ReopenButton(run, onResumed = {
            onDismiss()
            toast(res.getString(Str.reopen_done, s.name))
        }, Modifier.fillMaxWidth())
        ReopenWords(run, Modifier.padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 4.dp))
    }
}
