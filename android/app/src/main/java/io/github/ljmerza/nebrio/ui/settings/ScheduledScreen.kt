package io.github.ljmerza.nebrio.ui.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.ServerStatus
import io.github.ljmerza.nebrio.ui.components.HomeMark
import io.github.ljmerza.nebrio.ui.components.ScreenFrame
import io.github.ljmerza.nebrio.ui.components.screenBottom
import io.github.ljmerza.nebrio.ui.later.ScheduledBody

/** Scheduled on the phone: a page of Settings with the bar every page has. [every]: all servers; null, the one on screen. */
@Composable
fun ScheduledScreen(hub: Station, onBack: () -> Unit, every: List<Pair<ServerStatus, Station>>? = null, onHome: () -> Unit = {}, onOpenSession: (Station, String) -> Unit = { _, _ -> }) {
    ScreenFrame(
        sourceKey = "scheduled",
        title = stringResource(R.string.scheduled_title),
        onBack = onBack,
        lead = {
            Spacer(Modifier.width(4.dp))
            HomeMark(onHome, target = 30.dp)
        },
    ) { top, source ->
        ScheduledBody(
            hub, every, onOpenSession, Modifier.fillMaxSize().then(source),
            // Its rows run to the edges and put their words on the side margin themselves (LaterLook.side).
            contentPadding = PaddingValues(top = top + 8.dp, bottom = screenBottom() + 32.dp),
        )
    }
}
