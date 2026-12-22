package io.github.ljmerza.nebrio.ui.settings

import io.github.ljmerza.nebrio.ui.components.KitScreen
import io.github.ljmerza.nebrio.ui.components.kitLook
import io.github.ljmerza.nebrio.ui.components.screenPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.ServerStatus
import io.github.ljmerza.nebrio.data.activity.rememberActivityState
import io.github.ljmerza.nebrio.ui.activity.ActivityPeriodMenu
import io.github.ljmerza.nebrio.ui.activity.ActivityReportBody
import io.github.ljmerza.nebrio.ui.activity.ActivityTitle
import io.github.ljmerza.nebrio.ui.activity.activitySources
import io.github.ljmerza.nebrio.ui.activity.rememberActivityLook
import io.github.ljmerza.nebrio.ui.components.HomeMark
import io.github.ljmerza.nebrio.ui.components.ScreenFrame
import io.github.ljmerza.nebrio.ui.components.screenBottom

/**
 * Statistics on the phone: a page of Settings with the bar every page has, the logo and the period in it, and the report under
 * it. [every]: all servers, added up; null, the one on screen. [onHome]: the logo, to the Sessions list.
 */
@Composable
fun StatisticsScreen(hub: Station, onBack: () -> Unit, every: List<Pair<ServerStatus, Station>>? = null, onHome: () -> Unit = {}) {
    val state = rememberActivityState(activitySources(hub, every), combined = every != null)
    // The page's frame in the kit's look (docs/DESIGN.md, "The kit"); the report, a sealed part, takes it through its look.
    KitScreen {
    val look = rememberActivityLook(kitLook())
    ScreenFrame(
        sourceKey = "statistics",
        title = ActivityTitle(state),
        onBack = onBack,
        lead = {
            Spacer(Modifier.width(4.dp))
            HomeMark(onHome, target = 30.dp)
        },
        actions = { ActivityPeriodMenu(state, look) },
        // The period's words sit 12dp inside the menu's target: they end on the side margin.
        endInset = 12.dp,
    ) { top, source ->
        ActivityReportBody(
            state, look, Modifier.fillMaxSize().then(source),
            contentPadding = screenPadding(top = top + 8.dp, bottom = screenBottom() + 32.dp),
        )
    }
    }
}
