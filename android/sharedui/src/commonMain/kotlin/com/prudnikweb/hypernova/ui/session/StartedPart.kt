package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.platform.stringResource

/**
 * The isolated sessions this one started (data/Family.kt's startedFrom), in its sheet's Agents tab (owner, 2026-12-15):
 * each with its state and, while it works, what it's doing; a tap opens it.
 */
@Composable
internal fun StartedPart(hub: Station, started: List<Chat>, onOpen: (String) -> Unit, row: @Composable (ref: String, started: Chat?) -> Modifier = { _, _ -> Modifier }) {
    for (s in started) key(s.ref) {
        val look = kitLook()
        val stall = currentStall(hub, s)
        val tone = when {
            s.stage == ChatStage.Over -> look.line
            s.stage == ChatStage.Broke -> look.stop
            s.condition == ChatState.YourTurn -> look.ask
            s.occupied -> look.live
            else -> look.idle
        }
        ListRow(
            s.name, Modifier.padding(bottom = 8.dp).then(row(s.ref, s)),
            detail = s.busyWith.takeIf { s.occupied && it.isNotBlank() },
            value = when {
                stall != null -> stallLabel(stall)
                // Its agents still run, so it's working, as its card in the list says.
                s.occupied && s.stage == ChatStage.Resting -> stringResource(Str.condition_active)
                else -> stageLabel(s)
            },
            onClick = { onOpen(s.ref) }, onClickLabel = stringResource(Str.view_chat),
            lead = { Box(Modifier.size(7.dp).background(tone)) },
        )
    }
}
