package com.prudnikweb.hypernova.ui.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.toLowerCase
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.BuildConfig
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.Card
import android.content.ClipData
import android.content.ClipboardManager
import com.prudnikweb.hypernova.ui.components.ConditionChip
import com.prudnikweb.hypernova.data.DialEntry
import com.prudnikweb.hypernova.data.DialKind
import com.prudnikweb.hypernova.data.DialLog
import com.prudnikweb.hypernova.data.DialResult
import com.prudnikweb.hypernova.data.DialText
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.EmptyState
import com.prudnikweb.hypernova.ui.onboarding.HomeNetIcon
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.components.Imprint
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.data.LaneKind
import com.prudnikweb.hypernova.data.LaneReport
import com.prudnikweb.hypernova.ui.theme.Lettering
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.ScreenFrame
import com.prudnikweb.hypernova.ui.components.ThinRule
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.components.screenBottom
import com.prudnikweb.hypernova.ui.components.screenPadding
import androidx.compose.ui.res.stringResource

// ─── Spacing ────────────────────────────────────────────────────────────────

private val RoundGap = 12.dp
private val ListTail = 24.dp
private val LineMinHeight = 48.dp
private val LinePadV = 8.dp
private val AgeGap = 12.dp
private val PartGap = 4.dp
private val ChipGapH = 6.dp
private val ChipGapV = 4.dp
private val AimGap = 8.dp
private val TagPadH = 6.dp
private val TagPadV = 3.dp
private val TagGap = 4.dp
private val TagOutline = 1.dp

private const val TickMs = 5_000L
private const val ClipLabel = "Hypernova connection log"

// The widest age DialText.since gives in practice ("123d"); the age column is at least this wide.
private const val AgeSample = "000d"

// ─── Words and colours ──────────────────────────────────────────────────────

private val DialKind.wordId: Int
    get() = when (this) {
        DialKind.Net -> R.string.diallog_sort_signal
        DialKind.Ping -> R.string.diallog_sort_probe
        DialKind.Lane -> R.string.diallog_sort_lane
        DialKind.Reach -> R.string.diallog_sort_tether
        DialKind.Live -> R.string.diallog_sort_socket
        DialKind.Pause -> R.string.diallog_sort_stay
        DialKind.Computer -> R.string.diallog_sort_computer
    }

private val LaneKind.wordId: Int
    get() = when (this) {
        LaneKind.Near -> R.string.diallog_lane_nearby
        LaneKind.Far -> R.string.diallog_lane_base
    }

/** Null for [DialResult.Note], which carries no verdict. */
private val DialResult.wordId: Int?
    get() = when (this) {
        DialResult.Fine -> R.string.diallog_outcome_ok
        DialResult.Rejected -> R.string.diallog_outcome_declined
        DialResult.TooSlow -> R.string.diallog_outcome_expiry
        DialResult.NoRoute -> R.string.diallog_outcome_silent
        DialResult.NoDns -> R.string.diallog_outcome_no_naming
        DialResult.AnchorWrong -> R.string.diallog_outcome_anchor_wrong
        DialResult.AnchorStale -> R.string.diallog_outcome_anchor_lapsed
        DialResult.BadTls -> R.string.diallog_outcome_tls
        DialResult.BadHttp -> R.string.diallog_outcome_http
        DialResult.Shut -> R.string.diallog_outcome_shut
        DialResult.Broke -> R.string.diallog_outcome_broke
        DialResult.Passed -> R.string.diallog_outcome_skipped
        DialResult.Note -> null
    }

private val DialResult.hue: Color
    get() = when (this) {
        DialResult.Fine -> Hue.highlight
        DialResult.Shut -> Hue.caution
        DialResult.Passed, DialResult.Note -> Hue.textDim
        DialResult.Rejected, DialResult.TooSlow, DialResult.NoRoute, DialResult.NoDns, DialResult.AnchorWrong,
        DialResult.AnchorStale, DialResult.BadTls, DialResult.BadHttp, DialResult.Broke -> Hue.alarm
    }

@Composable
private fun answerWord(result: DialResult): String? = result.wordId?.let { stringResource(it) }

// ─── Durations ──────────────────────────────────────────────────────────────

/** Whole ms below a second; from a second up, tenths rounded half up, in the default locale's decimal style. */
private fun shownDuration(ms: Long): String {
    val v = ms.coerceAtLeast(0)
    if (v < 1_000) return "$v ms"
    val tenths = (v + 50) / 100
    // tenths / 10.0 is the closest double to the exact decimal, so "%.1f" prints those digits unchanged.
    return "%.1f s".format(tenths / 10.0)
}

private fun heardDuration(ms: Long): String = "$ms ms"

// ─── Rounds ─────────────────────────────────────────────────────────────────

/** Splits newest-first entries into rounds, each closed by (and including) its Net line; leftovers form the last. */
private fun splitIntoRounds(entries: List<DialEntry>): List<List<DialEntry>> {
    val rounds = mutableListOf<List<DialEntry>>()
    var current = mutableListOf<DialEntry>()
    for (e in entries) {
        current += e
        if (e.category == DialKind.Net) {
            rounds += current
            current = mutableListOf()
        }
    }
    if (current.isNotEmpty()) rounds += current
    return rounds
}

private fun String?.orNullIfBlank(): String? = this?.takeIf { it.isNotBlank() }

// ─── The screen ─────────────────────────────────────────────────────────────

@Composable
fun DialLogScreen(onBack: () -> Unit) {
    val version = DialLog.layoutNo
    val entries = remember(version) { DialLog.entries() }
    val rounds = remember(entries) { splitIntoRounds(entries) }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(TickMs)
            now = System.currentTimeMillis()
        }
    }

    val context = LocalContext.current
    val flash = LocalFlash.current
    val copied = stringResource(R.string.diallog_clipped)
    val copyLog = {
        val stamp = DateFormat.getDateTimeInstance().format(Date())
        val header = context.getString(R.string.diallog_header, BuildConfig.VERSION_NAME, stamp)
        val text = DialText.clipboard(DialLog.entries(), header)
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(ClipLabel, text))
        flash(copied)
    }

    KitScreen {
        ScreenFrame(
            sourceKey = "connlog",
            title = stringResource(R.string.diallog_heading),
            onBack = onBack,
            subtitle = stringResource(R.string.diallog_byline, entries.size),
            actions = { Button(text = stringResource(R.string.diallog_clip), onClick = copyLog) },
            endInset = 0.dp,
        ) { top, source ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().then(source),
                contentPadding = screenPadding(top = top, bottom = screenBottom() + ListTail),
                verticalArrangement = Arrangement.spacedBy(RoundGap),
            ) {
                if (rounds.isEmpty()) {
                    item(key = "empty") { EmptyState(title = stringResource(R.string.diallog_blank)) }
                } else {
                    items(rounds) { round -> RoundCard(round, now) }
                }
            }
        }
    }
}

@Composable
private fun RoundCard(round: List<DialEntry>, now: Long) {
    Card(Modifier.fillMaxWidth().semantics { isTraversalGroup = true }) {
        round.forEachIndexed { i, entry ->
            if (i > 0) ThinRule(color = Hue.ruleSoft)
            LogLine(entry, now)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LogLine(entry: DialEntry, now: Long) {
    val age = DialText.since(now, entry.moment)
    val kindWord = stringResource(entry.category.wordId)
    val routeWord = entry.lane?.let { stringResource(it.wordId) }
    val answer = answerWord(entry.outcome)
    val content = entry.content.orNullIfBlank()
    val aim = entry.aim.orNullIfBlank()
    val elapsed = entry.elapsed
    val parts = listOfNotNull(kindWord, routeWord, answer, content, aim, elapsed?.let(::heardDuration)).joinToString(", ")
    val said = stringResource(R.string.diallog_line_spoken, age, parts)

    val measurer = rememberTextMeasurer()
    val ageWidth = with(LocalDensity.current) {
        remember(measurer, this) { measurer.measure(AgeSample, Lettering.codeSmall).size.width.toDp() }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = LineMinHeight)
            .semantics(mergeDescendants = true) { contentDescription = said }
            .padding(vertical = LinePadV),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(AgeGap),
    ) {
        Prose(age, Modifier.widthIn(min = ageWidth), style = Lettering.codeSmall, color = Hue.textDim)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(PartGap)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(ChipGapH),
                verticalArrangement = Arrangement.spacedBy(ChipGapV),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Prose(kindWord, style = Lettering.caption, color = Hue.textDim)
                entry.lane?.let { LaneTag(it) }
                if (answer != null) ConditionChip(answer, entry.outcome.hue)
            }
            if (content != null) {
                Prose(content, style = Lettering.fine, color = if (entry.category == DialKind.Lane) Hue.text else Hue.textMuted)
            }
            if (aim != null || elapsed != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (aim != null) {
                        Prose(aim, Modifier.weight(1f, fill = false), style = Lettering.codeSmall, color = Hue.textDim)
                    }
                    if (aim != null && elapsed != null) Spacer(Modifier.width(AimGap))
                    if (elapsed != null) Imprint(Mark.Hourglass, shownDuration(elapsed))
                }
            }
        }
    }
}

// ─── Route tags ─────────────────────────────────────────────────────────────

@Composable
fun LaneTag(route: LaneKind, modifier: Modifier = Modifier, trail: String? = null, trailColor: Color = Hue.textDim) {
    val outline = when (route) {
        LaneKind.Near -> Hue.highlight
        LaneKind.Far -> kitLook().line
    }
    Row(
        modifier = modifier.border(TagOutline, outline, RectangleShape).padding(horizontal = TagPadH, vertical = TagPadV),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TagGap),
    ) {
        Box(Modifier.testTag("lane-mark-${route.name}")) {
            when (route) {
                LaneKind.Near -> HomeNetIcon(Hue.highlight)
                LaneKind.Far -> Emblem(Mark.World, color = Hue.textDim)
            }
        }
        // A Row hands each unweighted child only the width still free, so the words wrap inside the outline.
        Prose(stringResource(route.wordId), style = Lettering.caption, color = Hue.textMuted)
        if (trail != null) Prose(trail, style = Lettering.caption, color = trailColor)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LaneTriedRow(report: LaneReport, showBase: Boolean, modifier: Modifier = Modifier) {
    val tries = listOfNotNull(
        report.forLane(LaneKind.Near),
        if (showBase) report.forLane(LaneKind.Far) else null,
    )
    if (tries.isEmpty()) return

    val shown = tries.map { t -> Triple(t, stringResource(t.lane.wordId), answerWord(t.outcome)) }
    val sentence = shown.joinToString(", ") { (_, route, answer) ->
        if (answer == null) route else "$route ${answer.toLowerCase(Locale.current)}"
    }
    val said = stringResource(R.string.lane_tried_spoken, sentence)

    FlowRow(
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = said },
        horizontalArrangement = Arrangement.spacedBy(ChipGapH),
        verticalArrangement = Arrangement.spacedBy(ChipGapV),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        for ((t, _, answer) in shown) LaneTag(t.lane, trail = answer, trailColor = t.outcome.hue)
    }
}
