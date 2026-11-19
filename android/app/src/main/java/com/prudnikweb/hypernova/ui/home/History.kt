// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.ZoneId
import com.prudnikweb.hypernova.data.AgentLead
import com.prudnikweb.hypernova.ui.components.EmptyState
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.components.Heading
import com.prudnikweb.hypernova.data.HistorySearch
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.LinkState
import androidx.compose.ui.platform.LocalConfiguration
import com.prudnikweb.hypernova.ui.components.LocalHaze
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Reopen
import com.prudnikweb.hypernova.ui.components.SearchInput
import com.prudnikweb.hypernova.ui.components.Segments
import com.prudnikweb.hypernova.data.TextHit
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.components.Z
import com.prudnikweb.hypernova.ui.console.body
import dev.chrisbanes.haze.hazeSource
import com.prudnikweb.hypernova.ui.components.kitLook
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.data.rememberFullText
import com.prudnikweb.hypernova.ui.components.screenSides
import androidx.compose.ui.res.stringResource

// ─── The contract ───────────────────────────────────────────────────────────────

/** One server's History: [hub]'s ended sessions under the days they ended on; a tap opens one through [onOpen]. */
@Composable
internal fun HistoryTab(hub: Hub, top: Dp, bottom: Dp, now: Long, onOpen: (String) -> Unit) {
    val sources = listOf(PastSource(id = "", name = "", state = hub.link.state, hub = hub))
    PastList(sources, tagged = false, top = top, bottom = bottom, now = now) { item -> onOpen(item.session.id) }
}

/** "All servers": every paired server's ended sessions in one list by time, each row naming its server. */
@Composable
internal fun AllHistoryTab(everywhere: Everywhere, top: Dp, bottom: Dp, now: Long) {
    val sources = everywhere.servers.map { (status, hub) -> PastSource(status.id, status.name, status.state, hub) }
    PastList(sources, tagged = true, top = top, bottom = bottom, now = now) { item ->
        everywhere.onOpen(item.server ?: "", item.session.id)
    }
}

/** The words a search found inside a conversation, its marks in the accent; held to [maxLines], cut with "…". */
@Composable
internal fun HitSnippet(hit: TextHit, maxLines: Int = 3) {
    val marked = remember(hit) { pastMarked(hit) }
    HText(marked, style = Type.monoSmall, color = HN.inkMuted, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

// ─── The list ───────────────────────────────────────────────────────────────────

/** A server the list draws from: its id and name (both empty in a list of one), its link and its hub. */
@Immutable
private class PastSource(val id: String, val name: String, val state: LinkState, val hub: Hub)

/** What goes under the search and projects: a day's heading, or a row. */
private sealed class PastEntry {
    abstract val key: String

    class Day(val day: LocalDate, val label: String) : PastEntry() {
        override val key: String get() = "day:$day"
    }

    class Row(val item: HistoryItem<Hub>, val linked: Boolean) : PastEntry() {
        override val key: String get() = "row:" + item.key
    }
}

/** Room left over [top] for Home's bar and tabs, which float over the list's head. */
private val PastHeadRoom = 64.dp

/** Room left over [bottom] for Home's tabs and buttons, which float over the list's foot. */
private val PastFootRoom = 120.dp

/** The gap between the list's items. */
private val PastGap = 8.dp

/** The extra gap over a day's heading, so the days read as groups. */
private val PastDayGap = 8.dp

@Composable
private fun PastList(sources: List<PastSource>, tagged: Boolean, top: Dp, bottom: Dp, now: Long, open: (HistoryItem<Hub>) -> Unit) {
    var words by rememberSaveable { mutableStateOf("") }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }

    // Each server's search stays tied to that server: a server added or removed hands nobody else its search.
    val found = sources.map { s -> key(s.id) { rememberFullText(s.hub, words) } }
    val searching = found.any { it.searching }
    val partial = found.any { it.hits?.partial == true }

    // The parts change only when a server, its link, its sessions or its hits do.
    val inputs = sources.mapIndexed { i, s -> listOf(s.id, s.name, s.state, s.hub, s.hub.sessions, found[i].hits) }
    val parts = remember(inputs) {
        sources.mapIndexed { i, s -> ServerPart(s.id, s.name, s.state, s.hub, s.hub.sessions, found[i].hits) }
    }
    val ended = remember(parts) { AllHistory.endedCount(parts) }
    val projects = remember(parts) { AllHistory.projects(parts) }
    val project = chosen?.takeIf { it in projects }
    val rows = remember(parts, words, project, tagged) { AllHistory.rows(parts, words, project, tagged) }
    val offline = remember(parts, tagged) { if (tagged) AllHistory.offline(parts) else emptyList() }
    val linked = remember(parts) { parts.associate { it.id to (it.state == LinkState.Connected) } }

    val zone = remember { ZoneId.systemDefault() }
    val today = HistorySearch.day(now, zone)
    val todayWords = stringResource(R.string.history_today)
    val yesterdayWords = stringResource(R.string.history_yesterday)
    val locale = LocalConfiguration.current.locales[0]
    val entries = remember(rows, linked, today, todayWords, yesterdayWords, locale) {
        val out = ArrayList<PastEntry>(rows.size + 8)
        var last: LocalDate? = null
        for (item in rows) {
            val day = HistorySearch.day(item.session.updatedAt, zone)
            if (day != last) {
                out += PastEntry.Day(day, HistorySearch.label(day, today, todayWords, yesterdayWords, locale))
                last = day
            }
            out += PastEntry.Row(item, linked[item.server ?: ""] == true)
        }
        out
    }

    val title = stringResource(R.string.history)
    val said = title + ", " + stringResource(R.string.history_trail, ended)
    val offlineWords = if (offline.isEmpty()) null
    else pluralStringResource(R.plurals.history_all_offline, offline.size, offline.joinToString(", "))
    val note = when {
        searching -> stringResource(R.string.history_searching)
        partial -> stringResource(R.string.history_partial)
        else -> null
    }
    val none = if (ended > 0 && !searching && rows.isEmpty()) {
        val (id, arg) = pastEmpty(words, project)
        stringResource(id, arg) to (if (words.isBlank()) Glyph.Clock else Glyph.Search)
    } else null
    val placeholder = stringResource(R.string.history_search)
    val sides = Modifier.screenSides().fillMaxWidth()

    LazyColumn(
        Modifier.fillMaxSize().hazeSource(LocalHaze.current, zIndex = Z.CONTENT, key = HOME_SOURCE),
        contentPadding = PaddingValues(top = top + PastHeadRoom, bottom = bottom + PastFootRoom),
        verticalArrangement = Arrangement.spacedBy(PastGap),
    ) {
        item(key = "head") { Heading(title, sides, count = ended, said = said) }
        if (offlineWords != null) item(key = "offline") { PastQuiet(offlineWords, sides, polite = false) }
        if (ended == 0) {
            item(key = "empty") { EmptyState(stringResource(R.string.history_empty), sides, glyph = Glyph.Clock) }
            return@LazyColumn
        }
        item(key = "search") { SearchInput(words, { words = it }, placeholder = placeholder, modifier = sides) }
        if (projects.isNotEmpty()) item(key = "projects") {
            Segments(projects.map { it to it }, value = project, onChange = { p -> chosen = if (p == project) null else p }, modifier = sides)
        }
        if (note != null) item(key = "note") { PastQuiet(note, sides, polite = true) }
        if (none != null) item(key = "none") { EmptyState(none.first, sides, glyph = none.second) }
        for (entry in entries) item(key = entry.key) {
            when (entry) {
                is PastEntry.Day -> Heading(entry.label, sides.animateItem().padding(top = PastDayGap))
                is PastEntry.Row -> PastRow(entry, now, sides.animateItem(), open)
            }
        }
    }
}

/** A row: Home's card for the session, faint when its server isn't linked, with History's menu when it may be offered. */
@Composable
private fun PastRow(entry: PastEntry.Row, now: Long, modifier: Modifier, open: (HistoryItem<Hub>) -> Unit) {
    val item = entry.item
    val s = item.session
    val menu: (@Composable (() -> Unit) -> Unit)? =
        if (entry.linked && Reopen.offered(s)) { dismiss -> HistoryMenu(item.hub, s, dismiss) } else null
    SessionCard(
        s, now = now, scramble = false, onClick = { open(item) },
        modifier = if (item.offline) modifier.alpha(OFFLINE_ALPHA) else modifier,
        codex = s.codex && AgentLead.both(item.hub.claude, item.hub.codex),
        menu = menu, hit = item.hit, server = item.name, offline = item.offline,
    )
}

/** Quiet words in the look's body style, whole and wrapping; [polite]: announced politely when they change. */
@Composable
private fun PastQuiet(words: String, modifier: Modifier, polite: Boolean) {
    val look = kitLook()
    val m = if (polite) modifier.semantics { liveRegion = LiveRegionMode.Polite } else modifier
    HText(words, m, style = look.body, color = look.muted)
}

// ─── Pure helpers ───────────────────────────────────────────────────────────────

/** What an empty list says: nothing in the chosen project when the words are blank, else nothing matching them. */
private fun pastEmpty(words: String, project: String?): Pair<Int, String> =
    if (words.isBlank()) R.string.history_none_in to (project ?: "")
    else R.string.history_no_match to words.trim()

/** The snippet with each mark (a range, end included) in the accent; marks are clamped to the snippet, empty ones dropped. */
private fun pastMarked(hit: TextHit): AnnotatedString = buildAnnotatedString {
    val text = hit.snippet
    append(text)
    for (mark in hit.marks) {
        val start = mark.first.coerceAtLeast(0)
        val end = (mark.last + 1).coerceAtMost(text.length)
        if (start < end) addStyle(SpanStyle(color = HN.accent), start, end)
    }
}
