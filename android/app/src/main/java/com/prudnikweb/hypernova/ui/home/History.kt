// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.ui.components.screenSides
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.HistorySearch
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.data.Reopen
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.TextHit
import com.prudnikweb.hypernova.data.rememberFullText
import com.prudnikweb.hypernova.ui.components.LocalHaze
import com.prudnikweb.hypernova.ui.components.EmptyState
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.components.Heading
import com.prudnikweb.hypernova.ui.components.SearchInput
import com.prudnikweb.hypernova.ui.components.Segments
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.components.Z
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.Type
import dev.chrisbanes.haze.hazeSource
import java.time.ZoneId

/**
 * Ended sessions, most recent first, but for the ones a restart of the Mac ended lately (Home keeps
 * those), under the days they ended on (Today, Yesterday, Mon 13 Oct): every conversation /resume would
 * offer, the ones taken off Home too. A tap opens one to read, with nothing started; writing in it
 * resumes it, and it's back on Home, as does Resume in a card's long-press menu ([HistoryMenu]), with nothing sent. A search finds one by its
 * title, project or last line, and from 3 characters by the words inside it, which the current
 * Mac looks for ([Hub.searchHistory]; a hit shows its snippet in its card, [HitSnippet]); with several projects,
 * choices narrow it to one (audit P9).
 */
@Composable
internal fun HistoryTab(hub: Hub, top: Dp, bottom: Dp, now: Long, onOpen: (String) -> Unit) {
    HistoryList(
        listOf(HistoryServer(null, null, hub.link.state, hub)), top, bottom, now,
        onOpen = { onOpen(it.session.id) },
    )
}

/**
 * History with "All servers" (AllHistory.kt): every computer's ended sessions in one list by time,
 * each row naming its computer ("z2 offline" and dimmed while that one isn't linked), searched on
 * every one of them, and a row opening on its own computer.
 */
@Composable
internal fun AllHistoryTab(everywhere: Everywhere, top: Dp, bottom: Dp, now: Long) {
    HistoryList(
        everywhere.servers.map { (st, h) -> HistoryServer(st.id, st.name, st.state, h) }, top, bottom, now,
        onOpen = { row -> row.server?.let { everywhere.onOpen(it, row.session.id) } },
    )
}

/** A computer History lists: [id] and [name] null for History on one computer (its rows untagged). */
private class HistoryServer(val id: String?, val name: String?, val state: LinkState, val hub: Hub)

@Composable
private fun HistoryList(
    servers: List<HistoryServer>, top: Dp, bottom: Dp, now: Long,
    onOpen: (HistoryItem<Hub>) -> Unit,
) {
    val haze = LocalHaze.current
    val look = kitLook()
    val tagged = servers.any { it.id != null }
    var query by rememberSaveable { mutableStateOf("") }
    var project by rememberSaveable { mutableStateOf<String?>(null) }
    // Each computer is asked for the words inside its own conversations, as Home's search does.
    val fulls = servers.map { sv -> key(sv.id) { rememberFullText(sv.hub, query) } }
    val parts = servers.mapIndexed { i, sv -> ServerPart(sv.id.orEmpty(), sv.name.orEmpty(), sv.state, sv.hub, sv.hub.sessions, fulls[i].hits) }
    val sessionLists = servers.map { it.hub.sessions }
    val states = servers.map { it.state }
    val hitLists = fulls.map { it.hits }
    val endedCount = remember(sessionLists) { AllHistory.endedCount(parts) }
    val projects = remember(sessionLists) { AllHistory.projects(parts) }
    // A project chip that has gone (its sessions aged out) no longer narrows anything.
    val narrowed = project?.takeIf { it in projects }
    val rows = remember(sessionLists, states, hitLists, query, narrowed) { AllHistory.rows(parts, query, narrowed, tagged) }
    val offline = if (tagged) AllHistory.offline(parts) else emptyList()
    val searching = fulls.any { it.searching }
    val partial = fulls.any { it.hits?.partial == true }
    val zone = remember { ZoneId.systemDefault() }
    val locale = LocalConfiguration.current.locales[0]
    val today = HistorySearch.day(now, zone)
    val todayWord = stringResource(R.string.history_today)
    val yesterdayWord = stringResource(R.string.history_yesterday)
    LazyColumn(
        Modifier.fillMaxSize().hazeSource(haze, zIndex = Z.CONTENT, key = HOME_SOURCE),
        contentPadding = PaddingValues(top = top + 84.dp, bottom = bottom + 120.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // In the kit's look (docs/DESIGN.md, "The kit"; owner, 2026-11-10): its heading, search and project choices, an empty
        // state, the days as group headings over Home's cards. Each on the side margin (screenSides), as Home's.
        item(key = "seam") {
            Heading(
                stringResource(R.string.history), Modifier.screenSides(), count = endedCount,
                said = stringResource(R.string.history) + ", " + stringResource(R.string.history_trail, endedCount),
            )
        }
        // "All servers": the ones not linked are named, never silently missing.
        if (offline.isNotEmpty()) {
            item(key = "offline") {
                HText(
                    pluralStringResource(R.plurals.history_all_offline, offline.size, offline.joinToString(", ")),
                    style = look.body, color = look.dim,
                    modifier = Modifier.screenSides(),
                )
            }
        }
        if (endedCount == 0) {
            item(key = "empty") {
                EmptyState(stringResource(R.string.history_empty), Modifier.screenSides(), glyph = Glyph.Clock)
            }
            return@LazyColumn
        }
        item(key = "search") {
            SearchInput(query, { query = it }, stringResource(R.string.history_search), Modifier.screenSides())
        }
        if (projects.isNotEmpty()) {
            // A project narrows the list; a tap on the chosen one again shows them all. They wrap onto lines, never cut.
            item(key = "projects") {
                Segments(projects.map { it to it }, narrowed, { project = if (narrowed == it) null else it }, Modifier.screenSides())
            }
        }
        // A quiet line while the Mac looks (any of them, with "All servers"), and when one couldn't look everywhere in time.
        val note = when {
            searching -> R.string.history_searching
            partial -> R.string.history_partial
            else -> null
        }
        if (note != null) {
            item(key = "searching") {
                HText(
                    stringResource(note), style = look.body, color = look.dim,
                    modifier = Modifier.screenSides().semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        if (rows.isEmpty() && !searching) {
            item(key = "none") {
                EmptyState(
                    if (query.isBlank()) stringResource(R.string.history_none_in, narrowed.orEmpty()) else stringResource(R.string.history_no_match, query.trim()),
                    Modifier.screenSides(),
                )
            }
        }
        var lastDay: java.time.LocalDate? = null
        for (row in rows) {
            val day = HistorySearch.day(row.session.updatedAt, zone)
            if (day != lastDay) {
                lastDay = day
                item(key = "day:$day") {
                    Heading(HistorySearch.label(day, today, todayWord, yesterdayWord, locale), Modifier.screenSides().animateItem())
                }
            }
            item(key = row.key) {
                val s = row.session
                val hub = row.hub
                val dim = if (row.offline) Modifier.graphicsLayer { alpha = OFFLINE_ALPHA } else Modifier
                // A hit shows the snippet the server found inside it in the card's two lines, as on Home while searching.
                // A long press offers Resume with nothing sent (owner, 2026-11-16), on the row's own computer while it's linked.
                val menu: (@Composable (() -> Unit) -> Unit)? =
                    if (!row.offline && Reopen.offered(s)) { dismiss -> HistoryMenu(hub, s, dismiss) } else null
                SessionCard(
                    s, now = now, scramble = false, onClick = { onOpen(row) }, modifier = Modifier.screenSides().animateItem().then(dim),
                    codex = s.codex && com.prudnikweb.hypernova.data.AgentLead.both(hub.claude, hub.codex), hit = row.hit, server = row.name, offline = row.offline,
                    menu = menu,
                )
            }
        }
    }
}

/** A hit's snippet in mono, the words it found in the accent: a card that a search found inside, on Home and History. */
@Composable
internal fun HitSnippet(hit: TextHit, maxLines: Int = 3) {
    val accent = HN.accent
    val snippet = remember(hit, accent) {
        buildAnnotatedString {
            append(hit.snippet)
            for (m in hit.marks) addStyle(SpanStyle(color = accent), m.first, m.last + 1)
        }
    }
    HText(snippet, style = Type.monoSmall, color = HN.inkMuted, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}
