package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Core
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.desktop.Shell
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.ui.later.ScheduledBody
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.Type

/** The tag of the Scheduled page, for the tests. */
const val SCHEDULED_TAG = "scheduled"

/** Scheduled under the top bar, as Statistics is: the top bar's server pills choose whose, with All servers beside them. */
@Composable
internal fun ScheduledPane(hub: Hub, shell: Shell, modifier: Modifier = Modifier) {
    val every = if (shell.statsAll) Core.everyHub else null
    Column(modifier.fillMaxSize().testTag(SCHEDULED_TAG), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp).widthIn(max = 800.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            HText(Ui.scheduled_title.text(), Modifier.semantics { heading() }, style = Type.title, maxLines = 1)
        }
        ScheduledBody(
            hub, every,
            onOpenSession = { owner, id ->
                // That server's session on screen, from every server's list too.
                Core.everyHub.firstOrNull { it.second === owner }?.first?.id?.let { server ->
                    Core.switchTo(server)
                    shell.started(server, id)
                }
            },
            Modifier.widthIn(max = 800.dp).fillMaxSize(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 32.dp),
        )
    }
}
