package com.prudnikweb.hypernova.ui.activity

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.activity.ActivitySource
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.restyle
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.theme.Type

// What connects the activity report to this app. The report itself is this package's other files.

/**
 * The report's colours and type, from the theme; with [console] (the phone's page in the kit, docs/DESIGN.md, "The kit"), its
 * words in the Console look's face and sizes and its colours the look's, so the Font setting reaches it. Code stays mono.
 */
@Composable
internal fun rememberActivityLook(console: ConsoleLook? = null): ActivityLook {
    val reduced = LocalMotion.current.reduced
    return remember(reduced, console) {
        if (console != null) ActivityLook(
            ink = console.ink, muted = console.muted, faint = console.dim, accent = console.live, second = HN.accentDim,
            warning = console.ask, danger = console.stop, rule = console.line,
            lead = console.restyle(Type.title), body = console.restyle(Type.body), small = console.restyle(Type.small), figure = Type.mono,
            reducedMotion = reduced,
        )
        else ActivityLook(
            ink = HN.ink, muted = HN.inkMuted, faint = HN.inkDim, accent = HN.accent, second = HN.accentDim,
            warning = HN.amber, danger = HN.danger, rule = HN.line,
            lead = Type.title, body = Type.body, small = Type.small, figure = Type.mono,
            reducedMotion = reduced,
        )
    }
}

/** Whom the report asks: every server, with All servers ([every]), else the one on screen. */
internal fun activitySources(hub: Station, every: List<Pair<ServerStatus, Station>>?): List<ActivitySource> =
    every?.map { (status, server) -> ActivitySource(status.id, status.name) { server.activityReport(it) } }
        ?: listOf(ActivitySource(hub.computer.name, hub.computer.name) { hub.activityReport(it) })
