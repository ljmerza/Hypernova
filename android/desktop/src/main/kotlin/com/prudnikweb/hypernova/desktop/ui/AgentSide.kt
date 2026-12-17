package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.desktop.DesktopStrings
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.ui.components.Capsule
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.components.screenSides
import com.prudnikweb.hypernova.ui.session.AgentByline
import com.prudnikweb.hypernova.ui.session.AgentStateStrip
import com.prudnikweb.hypernova.ui.session.AgentTranscript
import com.prudnikweb.hypernova.ui.session.rememberAgentFeed
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose

/** The tag of the agent's page in the side pane, for the tests. */
const val AGENT_TAG = "agent-pane"

/**
 * One agent of the session [s] in the side pane ([SidePane]): its name with a way out, its kind and session, its state with how
 * long it has run, and its transcript, all the phone's own parts (`ui.session`, AgentParts.kt) read from the hub as on the phone: fetched
 * while it runs and only while the window is on screen. An ask in the transcript is answered where it stands. [inPlace]: the pane
 * is in the chat's place, so there's a way back to the chat as well.
 */
@Composable
internal fun AgentSide(hub: Station, s: Chat, at: Side.Agent, inPlace: Boolean) {
    // A fresh page for each pair: nothing of one agent's list or fetching carries over to the next.
    key(at.session, at.agent) { AgentBody(hub, s, at.agent, inPlace) }
}

@Composable
private fun AgentBody(hub: Station, s: Chat, agentId: String, inPlace: Boolean) {
    val record = hub.workers(s.ref).workers[agentId]
    val feed = rememberAgentFeed(hub, s.ref, agentId)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().screenSides(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (inPlace) Capsule(Ui.go_previous.text(), { SidePane.close() }, kind = CapsuleKind.Faint, height = 32.dp)
            Column(Modifier.weight(1f)) {
                Prose(
                    record?.caption ?: DesktopStrings.getString(Str.worker_caption),
                    Modifier.semantics { heading() }, style = Lettering.headline, maxLines = 2,
                )
                AgentByline(record, s.name)
            }
            Capsule(DesktopStrings.getString(Str.thread_dismiss), { SidePane.close() }, kind = CapsuleKind.Faint, height = 32.dp)
        }
        Spacer(Modifier.height(10.dp))
        // On the transcript's own side margin, as the phone's page has them.
        Box(Modifier.screenSides()) { AgentStateStrip(record, feed.asking) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AgentTranscript(hub, s.ref, agentId, feed, top = 0.dp, source = Modifier)
        }
    }
}
