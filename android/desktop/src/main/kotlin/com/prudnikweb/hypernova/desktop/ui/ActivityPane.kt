package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.activity.rememberActivityState
import com.prudnikweb.hypernova.desktop.Shell
import com.prudnikweb.hypernova.ui.activity.ActivityPeriodMenu
import com.prudnikweb.hypernova.ui.activity.ActivityReportBody
import com.prudnikweb.hypernova.ui.activity.ActivityTitle
import com.prudnikweb.hypernova.ui.activity.activitySources
import com.prudnikweb.hypernova.ui.activity.rememberActivityLook
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering

/** The tag of Statistics' page, for the tests. */
const val STATS_TAG = "statistics"

/** Statistics under the top bar: the report, across the whole window. The top bar's server pills choose whose, with All servers beside them. */
@Composable
internal fun ActivityPane(hub: Station, shell: Shell, modifier: Modifier = Modifier) {
    val every = if (shell.statsAll) Kernel.everyHub else null
    val state = rememberActivityState(activitySources(hub, every), combined = every != null)
    val look = rememberActivityLook()
    Column(modifier.fillMaxSize().testTag(STATS_TAG), horizontalAlignment = Alignment.CenterHorizontally) {
        // In line with the report under it, which is at most this wide and centred.
        Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp).widthIn(max = 1200.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Prose(ActivityTitle(state), Modifier.weight(1f).semantics { heading() }, style = Lettering.banner, maxLines = 1)
            Spacer(Modifier.width(12.dp))
            ActivityPeriodMenu(state, look)
        }
        ActivityReportBody(state, look, Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp))
    }
}
