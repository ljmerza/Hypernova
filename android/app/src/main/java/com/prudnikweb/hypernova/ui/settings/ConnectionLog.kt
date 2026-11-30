// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.BuildConfig
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.Card
import android.content.ClipData
import android.content.ClipboardManager
import com.prudnikweb.hypernova.data.DialEntry
import com.prudnikweb.hypernova.data.DialKind
import com.prudnikweb.hypernova.data.DialLog
import com.prudnikweb.hypernova.data.DialResult
import com.prudnikweb.hypernova.data.DialText
import android.content.Context
import com.prudnikweb.hypernova.ui.components.EmptyState
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.components.Hairline
import com.prudnikweb.hypernova.ui.onboarding.HomeNetIcon
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.ui.components.KitScreen
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.LaneKind
import com.prudnikweb.hypernova.data.LaneReport
import com.prudnikweb.hypernova.data.LaneTry
import com.prudnikweb.hypernova.ui.components.ScreenScaffold
import com.prudnikweb.hypernova.ui.components.Stamp
import com.prudnikweb.hypernova.ui.components.StatusChip
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.components.screenBottom
import com.prudnikweb.hypernova.ui.components.screenPadding
import androidx.compose.ui.res.stringResource

// ─── Words and tones ────────────────────────────────────────────────────────

/** The clipboard label of a copied log (given as is by the specification). */
private const val CONNLOG_CLIP_LABEL = "Hypernova connection log"

/** How often the ages move on while the screen is up. */
private const val CONNLOG_AGE_TICK_MS = 5_000L

private val DialKind.wordRes: Int
    get() = when (this) {
        DialKind.Net -> R.string.connlog_kind_network
        DialKind.Ping -> R.string.connlog_kind_probe
        DialKind.Lane -> R.string.connlog_kind_route
        DialKind.Reach -> R.string.connlog_kind_link
        DialKind.Live -> R.string.connlog_kind_socket
        DialKind.Pause -> R.string.connlog_kind_wait
        DialKind.Computer -> R.string.connlog_kind_mac
    }

private val LaneKind.wordRes: Int
    get() = when (this) {
        LaneKind.Near -> R.string.connlog_route_local
        LaneKind.Far -> R.string.connlog_route_base
    }

/** The answer's word, or null for [DialResult.Note], which has none. */
private val DialResult.wordRes: Int?
    get() = when (this) {
        DialResult.Fine -> R.string.connlog_result_ok
        DialResult.Rejected -> R.string.connlog_result_refused
        DialResult.TooSlow -> R.string.connlog_result_timeout
        DialResult.NoRoute -> R.string.connlog_result_unreachable
        DialResult.NoDns -> R.string.connlog_result_no_name
        DialResult.AnchorWrong -> R.string.connlog_result_pin_wrong
        DialResult.AnchorStale -> R.string.connlog_result_pin_expired
        DialResult.BadTls -> R.string.connlog_result_tls
        DialResult.BadHttp -> R.string.connlog_result_http
        DialResult.Shut -> R.string.connlog_result_closed
        DialResult.Broke -> R.string.connlog_result_failed
        DialResult.Passed -> R.string.connlog_result_skipped
        DialResult.Note -> null
    }

private val DialResult.tone: Color
    get() = when (this) {
        DialResult.Fine -> HN.accent
        DialResult.Shut -> HN.amber
        DialResult.Passed, DialResult.Note -> HN.inkDim
        DialResult.Rejected, DialResult.TooSlow, DialResult.NoRoute, DialResult.NoDns, DialResult.AnchorWrong,
        DialResult.AnchorStale, DialResult.BadTls, DialResult.BadHttp, DialResult.Broke -> HN.danger
    }

/** The answer's word in composition, or null when it has none. */
@Composable
private fun answerWordOf(result: DialResult): String? = result.wordRes?.let { stringResource(it) }

/**
 * How long something took, as a person reads it: under a second "42 ms"; from a second up the seconds with exactly one
 * decimal (rounded half up, the device locale's separator) and " s".
 */
private fun connDurationWords(ms: Long): String {
    val v = ms.coerceAtLeast(0)
    if (v < 1_000) return "$v ms"
    val tenths = (v + 50) / 100
    // The value is already rounded to tenths, so formatting it to one decimal only picks the locale's separator.
    return "%.1f s".format(tenths / 10.0)
}

/** The milliseconds as a screen reader hears them: always "200 ms", never seconds. */
private fun connMsSaid(ms: Long): String = "$ms ms"

// ─── Rounds ─────────────────────────────────────────────────────────────────

/**
 * Splits the log (newest first) into probe rounds, newest round first. A round ends (going down) with its Network line;
 * lines older than every Network line make the last round. Each round keeps its lines newest first.
 */
private fun connRoundsOf(newestFirst: List<DialEntry>): List<List<DialEntry>> {
    val rounds = mutableListOf<List<DialEntry>>()
    var current = mutableListOf<DialEntry>()
    for (e in newestFirst) {
        current += e
        if (e.category == DialKind.Net) {
            rounds += current
            current = mutableListOf()
        }
    }
    if (current.isNotEmpty()) rounds += current
    return rounds
}

// ─── Copy ───────────────────────────────────────────────────────────────────

/** Puts the whole log, as it is now, on the clipboard (when the phone has one). */
private fun copyConnLog(context: Context) {
    val header = context.getString(
        R.string.connlog_header,
        BuildConfig.VERSION_NAME,
        DateFormat.getDateTimeInstance().format(Date()),
    )
    val text = DialText.clipboard(DialLog.entries(), header)
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(CONNLOG_CLIP_LABEL, text))
}

// ─── The screen ─────────────────────────────────────────────────────────────

@Composable
fun ConnectionLogScreen(onBack: () -> Unit) {
    val version = DialLog.layoutNo
    val entries = remember(version) { DialLog.entries() }
    val rounds = remember(entries) { connRoundsOf(entries) }
    val clock by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(CONNLOG_AGE_TICK_MS)
            value = System.currentTimeMillis()
        }
    }
    val context = LocalContext.current
    val toast = LocalToast.current
    val copiedWords = stringResource(R.string.connlog_copied)

    KitScreen {
        ScreenScaffold(
            sourceKey = "connlog",
            title = stringResource(R.string.connlog_title),
            onBack = onBack,
            subtitle = stringResource(R.string.connlog_subtitle, entries.size),
            actions = {
                Button(
                    text = stringResource(R.string.connlog_copy),
                    onClick = {
                        copyConnLog(context)
                        toast(copiedWords)
                    },
                )
            },
            endInset = 0.dp,
        ) { top, source ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().then(source),
                contentPadding = screenPadding(top = top, bottom = screenBottom() + 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (rounds.isEmpty()) {
                    item { EmptyState(stringResource(R.string.connlog_empty)) }
                } else {
                    items(rounds) { round -> ConnRoundBox(round, clock) }
                }
            }
        }
    }
}

/** One probe round: its lines one under the other, a soft rule between two. */
@Composable
private fun ConnRoundBox(lines: List<DialEntry>, clock: Long) {
    // A traversal group: a screen reader goes through one round before the next. It says nothing itself.
    Card(Modifier.fillMaxWidth().semantics { isTraversalGroup = true }) {
        lines.forEachIndexed { i, e ->
            if (i > 0) Hairline(Modifier.fillMaxWidth(), color = HN.lineSoft)
            ConnLineRow(e, clock)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConnLineRow(e: DialEntry, clock: Long) {
    val age = DialText.since(clock, e.moment)
    val kindWord = stringResource(e.category.wordRes)
    val routeWord = e.lane?.let { stringResource(it.wordRes) }
    val answerWord = answerWordOf(e.outcome)
    val parts = listOfNotNull(kindWord, routeWord, answerWord, e.content, e.aim, e.elapsed?.let(::connMsSaid))
    val said = stringResource(R.string.connlog_row_said, age, parts.joinToString(", "))

    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .semantics(mergeDescendants = true) { contentDescription = said }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        HText(age, Modifier.widthIn(min = 28.dp).padding(top = 2.dp), style = Type.monoSmall, color = HN.inkDim)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                HText(kindWord, style = Type.label, color = HN.inkDim)
                e.lane?.let { route -> RouteTag(route) }
                if (answerWord != null) StatusChip(answerWord, e.outcome.tone)
            }
            e.content?.let { text ->
                HText(text, style = Type.small, color = if (e.category == DialKind.Lane) HN.ink else HN.inkMuted)
            }
            if (e.aim != null || e.elapsed != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    e.aim?.let { target ->
                        HText(target, Modifier.weight(1f, fill = false), style = Type.monoSmall, color = HN.inkDim)
                    }
                    if (e.aim != null && e.elapsed != null) Spacer(Modifier.width(8.dp))
                    e.elapsed?.let { ms -> Stamp(Glyph.Timer, connDurationWords(ms)) }
                }
            }
        }
    }
}

// ─── Reused pieces ──────────────────────────────────────────────────────────

@Composable
fun RouteTag(route: LaneKind, modifier: Modifier = Modifier, trail: String? = null, trailColor: Color = HN.inkDim) {
    val edge = if (route == LaneKind.Near) HN.accent else kitLook().line
    Row(
        modifier.border(1.dp, edge, RectangleShape).padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        when (route) {
            LaneKind.Near -> HomeNetIcon(HN.accent)
            LaneKind.Far -> Icon(Glyph.Globe, color = HN.inkDim)
        }
        HText(stringResource(route.wordRes), Modifier.weight(1f, fill = false), style = Type.label, color = HN.inkMuted)
        if (trail != null) HText(trail, Modifier.weight(1f, fill = false), style = Type.label, color = trailColor)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RouteTriedRow(report: LaneReport, showBase: Boolean, modifier: Modifier = Modifier) {
    val shown: List<LaneTry> = listOfNotNull(
        report.forLane(LaneKind.Near),
        if (showBase) report.forLane(LaneKind.Far) else null,
    )
    if (shown.isEmpty()) return

    val tags = shown.map { t -> Triple(t, stringResource(t.lane.wordRes), answerWordOf(t.outcome)) }
    val sentence = tags.joinToString(", ") { (_, routeWord, answer) -> "$routeWord ${answer?.lowercase() ?: ""}".trim() }
    val said = stringResource(R.string.route_tried_said, sentence)

    FlowRow(
        modifier.semantics(mergeDescendants = true) { contentDescription = said },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        for ((t, _, answer) in tags) RouteTag(t.lane, trail = answer, trailColor = t.outcome.tone)
    }
}
