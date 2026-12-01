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
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.components.ThinRule
import com.prudnikweb.hypernova.ui.onboarding.HomeNetIcon
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.KitScreen
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.LaneKind
import com.prudnikweb.hypernova.data.LaneReport
import com.prudnikweb.hypernova.data.LaneTry
import com.prudnikweb.hypernova.ui.components.ScreenFrame
import com.prudnikweb.hypernova.ui.components.Imprint
import com.prudnikweb.hypernova.ui.components.ConditionChip
import com.prudnikweb.hypernova.ui.theme.Lettering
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
        DialResult.Fine -> Hue.highlight
        DialResult.Shut -> Hue.caution
        DialResult.Passed, DialResult.Note -> Hue.textDim
        DialResult.Rejected, DialResult.TooSlow, DialResult.NoRoute, DialResult.NoDns, DialResult.AnchorWrong,
        DialResult.AnchorStale, DialResult.BadTls, DialResult.BadHttp, DialResult.Broke -> Hue.alarm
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
fun DialLogScreen(onBack: () -> Unit) {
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
    val toast = LocalFlash.current
    val copiedWords = stringResource(R.string.connlog_copied)

    KitScreen {
        ScreenFrame(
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
            if (i > 0) ThinRule(Modifier.fillMaxWidth(), color = Hue.ruleSoft)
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
        Prose(age, Modifier.widthIn(min = 28.dp).padding(top = 2.dp), style = Lettering.codeSmall, color = Hue.textDim)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Prose(kindWord, style = Lettering.caption, color = Hue.textDim)
                e.lane?.let { route -> LaneTag(route) }
                if (answerWord != null) ConditionChip(answerWord, e.outcome.tone)
            }
            e.content?.let { text ->
                Prose(text, style = Lettering.fine, color = if (e.category == DialKind.Lane) Hue.text else Hue.textMuted)
            }
            if (e.aim != null || e.elapsed != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    e.aim?.let { target ->
                        Prose(target, Modifier.weight(1f, fill = false), style = Lettering.codeSmall, color = Hue.textDim)
                    }
                    if (e.aim != null && e.elapsed != null) Spacer(Modifier.width(8.dp))
                    e.elapsed?.let { ms -> Imprint(Mark.Hourglass, connDurationWords(ms)) }
                }
            }
        }
    }
}

// ─── Reused pieces ──────────────────────────────────────────────────────────

@Composable
fun LaneTag(route: LaneKind, modifier: Modifier = Modifier, trail: String? = null, trailColor: Color = Hue.textDim) {
    val edge = if (route == LaneKind.Near) Hue.highlight else kitLook().line
    Row(
        modifier.border(1.dp, edge, RectangleShape).padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        when (route) {
            LaneKind.Near -> HomeNetIcon(Hue.highlight)
            LaneKind.Far -> Emblem(Mark.World, color = Hue.textDim)
        }
        Prose(stringResource(route.wordRes), Modifier.weight(1f, fill = false), style = Lettering.caption, color = Hue.textMuted)
        if (trail != null) Prose(trail, Modifier.weight(1f, fill = false), style = Lettering.caption, color = trailColor)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LaneTriedRow(report: LaneReport, showBase: Boolean, modifier: Modifier = Modifier) {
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
        for ((t, _, answer) in tags) LaneTag(t.lane, trail = answer, trailColor = t.outcome.tone)
    }
}
