package io.github.ljmerza.nebrio.ui.activity

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.ServerStatus
import io.github.ljmerza.nebrio.data.activity.ActivitySource
import io.github.ljmerza.nebrio.ui.console.ConsoleLook
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.restyle
import io.github.ljmerza.nebrio.ui.theme.LocalMovement
import io.github.ljmerza.nebrio.ui.theme.Lettering

// What connects the activity report to this app. The report itself is this package's other files.

/**
 * The report's colours and type, from the theme; with [console] (the phone's page in the kit, docs/DESIGN.md, "The kit"), its
 * words in the Console look's face and sizes and its colours the look's, so the Font setting reaches it. Code stays mono.
 */
@Composable
internal fun rememberActivityLook(console: ConsoleLook? = null): ActivityLook {
    val reduced = LocalMovement.current.subdued
    return remember(reduced, console) {
        if (console != null) ActivityLook(
            ink = console.ink, muted = console.muted, faint = console.dim, accent = console.live, second = Hue.highlightDim,
            warning = console.ask, danger = console.stop, rule = console.line,
            lead = console.restyle(Lettering.banner), body = console.restyle(Lettering.main), small = console.restyle(Lettering.fine), figure = Lettering.code,
            reducedMotion = reduced,
        )
        else ActivityLook(
            ink = Hue.text, muted = Hue.textMuted, faint = Hue.textDim, accent = Hue.highlight, second = Hue.highlightDim,
            warning = Hue.caution, danger = Hue.alarm, rule = Hue.rule,
            lead = Lettering.banner, body = Lettering.main, small = Lettering.fine, figure = Lettering.code,
            reducedMotion = reduced,
        )
    }
}

/** Whom the report asks: every server, with All servers ([every]), else the one on screen. */
internal fun activitySources(hub: Station, every: List<Pair<ServerStatus, Station>>?): List<ActivitySource> =
    every?.map { (status, server) -> ActivitySource(status.id, status.name) { server.activityReport(it) } }
        ?: listOf(ActivitySource(hub.computer.name, hub.computer.name) { hub.activityReport(it) })
