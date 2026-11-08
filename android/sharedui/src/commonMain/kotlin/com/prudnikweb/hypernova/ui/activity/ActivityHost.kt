package com.prudnikweb.hypernova.ui.activity

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.activity.ActivitySource
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.theme.Type

// What connects the activity report to this app. The report itself is this package's other files.

/** The report's colours and type, from the theme. */
@Composable
internal fun rememberActivityLook(): ActivityLook {
    val reduced = LocalMotion.current.reduced
    return remember(reduced) {
        ActivityLook(
            ink = HN.ink, muted = HN.inkMuted, faint = HN.inkDim, accent = HN.accent, second = HN.accentDim,
            warning = HN.amber, danger = HN.danger, rule = HN.line,
            lead = Type.title, body = Type.body, small = Type.small, figure = Type.mono,
            reducedMotion = reduced,
        )
    }
}

/** Whom the report asks: every server, with All servers ([every]), else the one on screen. */
internal fun activitySources(hub: Hub, every: List<Pair<ServerStatus, Hub>>?): List<ActivitySource> =
    every?.map { (status, server) -> ActivitySource(status.id, status.name) { server.activityReport(it) } }
        ?: listOf(ActivitySource(hub.mac.name, hub.mac.name) { hub.activityReport(it) })
