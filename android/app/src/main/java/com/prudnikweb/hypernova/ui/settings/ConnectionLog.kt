// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.BuildConfig
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.Card
import android.content.ClipData
import android.content.ClipboardManager
import com.prudnikweb.hypernova.data.ConnEntry
import com.prudnikweb.hypernova.data.ConnKind
import com.prudnikweb.hypernova.data.ConnLog
import com.prudnikweb.hypernova.data.ConnResult
import com.prudnikweb.hypernova.data.ConnText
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
import com.prudnikweb.hypernova.data.RouteKind
import com.prudnikweb.hypernova.data.RouteReport
import com.prudnikweb.hypernova.ui.components.ScreenScaffold
import com.prudnikweb.hypernova.ui.components.Stamp
import com.prudnikweb.hypernova.ui.components.StatusChip
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.components.frostedGlass
import com.prudnikweb.hypernova.ui.components.screenBottom
import com.prudnikweb.hypernova.ui.components.screenPadding
import androidx.compose.ui.res.stringResource

// ─── Words and colours ──────────────────────────────────────────────────────

private fun kindWord(k: ConnKind): Int = when (k) {
    ConnKind.Network -> R.string.connlog_kind_network
    ConnKind.Probe -> R.string.connlog_kind_probe
    ConnKind.Route -> R.string.connlog_kind_route
    ConnKind.Link -> R.string.connlog_kind_link
    ConnKind.Socket -> R.string.connlog_kind_socket
    ConnKind.Wait -> R.string.connlog_kind_wait
    ConnKind.Mac -> R.string.connlog_kind_mac
}

private fun routeWord(r: RouteKind): Int = when (r) {
    RouteKind.Local -> R.string.connlog_route_local
    RouteKind.Remote -> R.string.connlog_route_base
}

private fun resultWord(r: ConnResult): Int? = when (r) {
    ConnResult.Ok -> R.string.connlog_result_ok
    ConnResult.Refused -> R.string.connlog_result_refused
    ConnResult.Timeout -> R.string.connlog_result_timeout
    ConnResult.Unreachable -> R.string.connlog_result_unreachable
    ConnResult.NoName -> R.string.connlog_result_no_name
    ConnResult.PinWrong -> R.string.connlog_result_pin_wrong
    ConnResult.PinExpired -> R.string.connlog_result_pin_expired
    ConnResult.Tls -> R.string.connlog_result_tls
    ConnResult.Http -> R.string.connlog_result_http
    ConnResult.Closed -> R.string.connlog_result_closed
    ConnResult.Failed -> R.string.connlog_result_failed
    ConnResult.Skipped -> R.string.connlog_result_skipped
    ConnResult.Info -> null
}

private fun resultColor(r: ConnResult): Color = when (r) {
    ConnResult.Ok -> HN.accent
    ConnResult.Closed -> HN.amber
    ConnResult.Skipped, ConnResult.Info -> HN.inkDim
    else -> HN.danger
}

@Composable
private fun resultText(r: ConnResult): String? = resultWord(r)?.let { stringResource(it) }

/** How long something took: "42 ms" under a second, else seconds with one decimal (half up), "1.3 s". */
private fun took(ms: Long): String {
    if (ms < 1000) return "$ms ms"
    val tenths = (ms + 50) / 100
    return String.format("%.1f", tenths / 10.0) + " s"
}

private val tagStyle: TextStyle = Type.label.copy(letterSpacing = Type.label.letterSpacing * 0.6f)

// ─── Route tag ──────────────────────────────────────────────────────────────

@Composable
fun RouteTag(route: RouteKind, modifier: Modifier = Modifier, trail: String? = null, trailColor: Color = HN.inkDim) {
    Row(
        modifier
            .frostedGlass(if (route == RouteKind.Local) HN.accent else null, glowX = 12.dp)
            .heightIn(min = 22.dp)
            .padding(start = 7.dp, end = 9.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (route == RouteKind.Local) HomeNetIcon(HN.accent)
        else Icon(Glyph.Globe, size = 12.dp, color = HN.inkDim, stroke = 1.2.dp)
        Spacer(Modifier.width(5.dp))
        HText(stringResource(routeWord(route)).uppercase(), style = tagStyle, color = HN.inkMuted, maxLines = 1)
        if (trail != null) {
            Spacer(Modifier.width(6.dp))
            HText(trail.uppercase(), style = tagStyle, color = trailColor, maxLines = 1)
        }
    }
}

// ─── Routes tried ───────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RouteTriedRow(report: RouteReport, showBase: Boolean, modifier: Modifier = Modifier) {
    val shown = buildList {
        report.of(RouteKind.Local)?.let { add(it) }
        if (showBase) report.of(RouteKind.Remote)?.let { add(it) }
    }
    if (shown.isEmpty()) return
    val parts = shown.map { t ->
        val route = stringResource(routeWord(t.route))
        val answer = resultText(t.result)
        Triple(t, route, answer)
    }
    val said = stringResource(
        R.string.route_tried_said,
        parts.joinToString(", ") { (_, route, answer) -> "$route ${answer?.lowercase() ?: ""}".trim() },
    )
    FlowRow(
        modifier.clearAndSetSemantics { contentDescription = said },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for ((t, _, answer) in parts) {
            RouteTag(t.route, trail = answer, trailColor = resultColor(t.result))
        }
    }
}

// ─── The screen ─────────────────────────────────────────────────────────────

/** Newest first in, cards newest first out; a card ends with (and includes) its Network line. */
private fun rounds(entries: List<ConnEntry>): List<List<ConnEntry>> {
    val out = mutableListOf<List<ConnEntry>>()
    var cur = mutableListOf<ConnEntry>()
    for (e in entries) {
        cur += e
        if (e.kind == ConnKind.Network) {
            out += cur
            cur = mutableListOf()
        }
    }
    if (cur.isNotEmpty()) out += cur
    return out
}

private const val CLIP_LABEL = "Hypernova connection log"

@Composable
fun ConnectionLogScreen(onBack: () -> Unit) {
    val version = ConnLog.version
    val entries = remember(version) { ConnLog.entries() }
    val cards = remember(entries) { rounds(entries) }
    var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(5_000)
            clock = System.currentTimeMillis()
        }
    }
    val context = LocalContext.current
    val toast = LocalToast.current
    val copied = stringResource(R.string.connlog_copied)
    val onCopy = {
        val now = ConnLog.entries()
        val header = context.getString(R.string.connlog_header, BuildConfig.VERSION_NAME, DateFormat.getDateTimeInstance().format(Date()))
        val text = ConnText.copy(now, header)
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(CLIP_LABEL, text))
        toast(copied)
    }
    KitScreen {
        ScreenScaffold(
            sourceKey = "connlog",
            title = stringResource(R.string.connlog_title),
            onBack = onBack,
            subtitle = stringResource(R.string.connlog_subtitle, entries.size),
            actions = { Button(stringResource(R.string.connlog_copy), onClick = onCopy) },
            endInset = 0.dp,
        ) { top, source ->
            LazyColumn(
                Modifier.fillMaxSize().then(source),
                contentPadding = screenPadding(top = top, bottom = screenBottom() + 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (cards.isEmpty()) {
                    item(key = "empty") { EmptyState(stringResource(R.string.connlog_empty)) }
                } else {
                    itemsIndexed(cards) { _, card ->
                        Card(Modifier.fillMaxWidth()) {
                            card.forEachIndexed { i, e ->
                                if (i > 0) Hairline(Modifier.fillMaxWidth(), color = HN.lineSoft)
                                LogLine(e, clock)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LogLine(e: ConnEntry, clock: Long) {
    val age = ConnText.ago(clock, e.at)
    val kind = stringResource(kindWord(e.kind))
    val route = e.route?.let { stringResource(routeWord(it)) }
    val answer = resultText(e.result)
    val said = stringResource(
        R.string.connlog_row_said,
        age,
        listOfNotNull(kind, route, answer, e.text, e.target, e.ms?.let { "$it ms" }).joinToString(", "),
    )
    Row(
        Modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = said }
            .heightIn(min = 44.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        HText(
            age,
            Modifier.widthIn(min = 34.dp).padding(top = 3.dp),
            style = Type.monoSmall,
            color = HN.inkDim,
            maxLines = 1,
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                HText(
                    kind.uppercase(),
                    Modifier.padding(top = 5.dp, end = 2.dp),
                    style = Type.label,
                    color = HN.inkDim,
                    maxLines = 1,
                )
                if (e.route != null) RouteTag(e.route!!)
                if (answer != null) StatusChip(answer, resultColor(e.result))
            }
            if (e.text != null) {
                Spacer(Modifier.height(4.dp))
                HText(e.text!!, style = Type.small, color = if (e.kind == ConnKind.Route) HN.ink else HN.inkMuted)
            }
            if (e.target != null || e.ms != null) {
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (e.target != null) {
                        HText(e.target!!, Modifier.weight(1f, fill = false), style = Type.monoSmall, color = HN.inkDim)
                    }
                    if (e.target != null && e.ms != null) Spacer(Modifier.width(10.dp))
                    if (e.ms != null) Stamp(Glyph.Timer, took(e.ms!!))
                }
            }
        }
    }
}
