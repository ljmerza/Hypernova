package com.prudnikweb.hypernova.ui.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.data.AgentState
import com.prudnikweb.hypernova.data.AgentView
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.FitRow
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.components.Hairline
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.ui.components.NoPart
import com.prudnikweb.hypernova.ui.components.Planet
import com.prudnikweb.hypernova.data.PhaseState
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.ui.components.SeamWords
import com.prudnikweb.hypernova.ui.components.Stamp
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.components.fitPart
import com.prudnikweb.hypernova.ui.components.frostedGlass
import com.prudnikweb.hypernova.ui.reply.replyInline
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.ui.components.Activity as Act

// ─── Words and figures ──────────────────────────────────────────────────────

fun kindLabel(type: String): String = when (type) {
    "general-purpose" -> "general"
    "workflow-subagent" -> "workflow"
    else -> type
}

fun reportLines(text: String, n: Int): String {
    if (n <= 0) return ""
    val out = ArrayList<String>()
    for (raw in text.lines()) {
        if (out.size >= n) break
        var line = raw.trim().trimStart { it == '#' || it == '>' || it.isWhitespace() }.trim()
        line = line.removePrefix("- ")
        line = line.removePrefix("* ")
        if (line.isBlank() || line.all { it == '-' || it == '|' || it == ':' || it == ' ' }) continue
        out += line
    }
    return out.joinToString("\n")
}

fun clock(res: Strings, ms: Long): String {
    val s = ms.coerceAtLeast(0L) / 1000L
    return when {
        s < 60 -> res.getString(Str.clock_secs, s)
        s < 3600 -> res.getString(Str.elapsed_min_secs, s / 60, s % 60)
        else -> res.getString(Str.clock_hours, s / 3600, (s % 3600) / 60)
    }
}

fun tokensFigure(n: Long): String = when {
    n < 1_000 -> n.toString()
    n < 10_000 -> String.format(Locale.ROOT, "%.1fk", n / 1000.0)
    n < 1_000_000 -> "${n / 1000}k"
    else -> String.format(Locale.ROOT, "%.1fM", n / 1_000_000.0)
}

// ─── Private pieces ─────────────────────────────────────────────────────────

/** Time since [start], to [end] or now, never negative; refreshed once a second while [ticking]. */
@Composable
private fun since(start: Long, end: Long?, ticking: Boolean): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(ticking) {
        while (ticking) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    return ((end ?: now) - start).coerceAtLeast(0L)
}

@Composable
private fun Mark(failed: Boolean, activity: Act) {
    Box(Modifier.size(12.dp), contentAlignment = Alignment.Center) {
        if (failed) Icon(Glyph.Cross, size = 9.dp, color = HN.danger) else Planet(activity)
    }
}

private fun AgentView.activityMark(): Act = when {
    running && asking -> Act.Alert
    running -> Act.Live
    else -> Act.Rest
}

private fun hasTokens(t: Long?): Boolean = t != null && t > 0

/** What a screen reader hears for an agent; with [time], the card's figures follow. */
private fun agentSaid(res: Strings, a: AgentView, time: Long?): String {
    val kind = res.getString(Str.agent_kind, kindLabel(a.type))
    val activity = a.activity
    val where = when {
        a.running && a.asking -> res.getString(Str.agent_asking)
        a.running && !activity.isNullOrBlank() -> res.getString(Str.agent_running_doing, activity)
        a.running -> res.getString(Str.state_working)
        a.state == AgentState.Failed -> res.getString(Str.agent_failed)
        a.state == AgentState.Stopped -> res.getString(Str.agent_stopped)
        else -> res.getString(Str.agent_done)
    }
    val base = "$kind. ${a.label}. $where"
    if (time == null) return base
    val tools = a.toolUses ?: 0
    val figures = listOfNotNull(
        res.getString(Str.ran_for, clock(res, time)),
        a.tokens?.takeIf { hasTokens(it) }?.let { res.getString(Str.stats_day_tokens, tokensFigure(it)) },
        if (tools > 0) res.getQuantityString(Plural.agent_tool_calls, tools, tools) else null,
    )
    return "$base ${figures.joinToString(", ")}."
}

@Composable
private fun HeaderLine(mark: @Composable () -> Unit, label: String, color: Color, trail: @Composable () -> Unit) {
    val c by animateColorAsState(color, tween(900))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        mark()
        Spacer(Modifier.width(10.dp))
        HText(label.uppercase(), style = Type.label, color = c, maxLines = 1)
        Spacer(Modifier.width(10.dp))
        Hairline(Modifier.weight(1f), color = HN.line)
        Spacer(Modifier.width(10.dp))
        trail()
    }
}

private fun edgeOf(asking: Boolean, running: Boolean, failed: Boolean): Color? = when {
    asking -> HN.amber
    running -> HN.accent
    failed -> HN.danger
    else -> null
}

private fun colorOf(asking: Boolean, running: Boolean, failed: Boolean): Color = when {
    asking -> HN.amber
    running -> HN.accent
    failed -> HN.danger
    else -> HN.inkMuted
}

// ─── The agent card ─────────────────────────────────────────────────────────

@Composable
fun AgentCard(item: Item.AgentCard, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val res = wordsNow()
    val a = item.agent
    val running = a.running
    val asking = running && a.asking
    val failed = a.state == AgentState.Failed
    val time = since(a.startedAt, a.endedAt, running)
    val said = agentSaid(res, a, time)
    val tools = a.toolUses ?: 0
    val tokens = a.tokens
    val source = remember { MutableInteractionSource() }
    Card(
        modifier = modifier.animateContentSize(tween(Motion.REVEAL, easing = Motion.Expo)),
        onClick = { onOpen(a.id) },
        onClickLabel = res.getString(Str.agent_open),
        edge = edgeOf(asking, running, failed),
        interactionSource = source,
    ) {
        androidx.compose.foundation.layout.Column(Modifier.clearAndSetSemantics { contentDescription = said }) {
            HeaderLine(
                mark = { Mark(failed, a.activityMark()) },
                label = res.getString(Str.agent_kind, kindLabel(a.type)),
                color = colorOf(asking, running, failed),
                trail = {
                    FitRow(
                        parts = listOf(
                            if (a.state == AgentState.Stopped) fitPart({ SeamWords(res.getString(Str.tool_stopped)) }) else NoPart,
                            fitPart({ Stamp(Glyph.Timer, clock(res, time)) }),
                            if (tokens != null && hasTokens(tokens)) fitPart({ Stamp(Glyph.Token, tokensFigure(tokens)) }) else NoPart,
                            if (tools > 0) fitPart({ Stamp(Glyph.Tool, tools.toString()) }) else NoPart,
                        ),
                        giveWay = intArrayOf(3, 2),
                        gap = 10.dp,
                    )
                },
            )
            Spacer(Modifier.height(8.dp))
            HText(a.label, style = Type.body, color = HN.ink, maxLines = 2)
            val result = a.result
            when {
                running -> {
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HText("▸ ", style = Type.monoSmall, color = if (asking) HN.amber else HN.accentDim)
                        val activity = a.activity?.takeIf { it.isNotBlank() }
                            ?: res.getString(if (asking) Str.agent_asking else Str.agent_starting)
                        HText(activity, Modifier.weight(1f, fill = false), style = Type.monoSmall, color = HN.inkMuted, maxLines = 1)
                        TxCursor()
                    }
                }
                !result.isNullOrBlank() -> {
                    Spacer(Modifier.height(6.dp))
                    HText(
                        replyInline(reportLines(result, 3), chatLook(), rememberChatCalls(), links = false),
                        style = Type.small,
                        color = if (failed) HN.danger.copy(alpha = 0.85f) else HN.inkMuted,
                        maxLines = 3,
                    )
                }
                failed -> {
                    Spacer(Modifier.height(6.dp))
                    HText(res.getString(Str.agent_failed), style = Type.small, color = HN.danger.copy(alpha = 0.85f))
                }
                a.state == AgentState.Stopped -> {
                    Spacer(Modifier.height(6.dp))
                    HText(res.getString(Str.agent_stopped), style = Type.small, color = HN.inkDim)
                }
            }
        }
        if (item.nested.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Hairline(Modifier.fillMaxWidth(), color = HN.lineSoft)
            Spacer(Modifier.height(4.dp))
            for (n in item.nested) {
                key(n.id) { AgentRow(n, onOpen, indent = (n.depth - 1).coerceAtLeast(0) * 14) }
            }
        }
    }
}

// ─── The workflow card ──────────────────────────────────────────────────────

private fun phaseColor(state: PhaseState): Color = when (state) {
    PhaseState.Done -> HN.accent
    PhaseState.Live -> HN.ink
    PhaseState.Failed -> HN.danger
    PhaseState.Waiting -> HN.inkGhost
}

private val UnfoldedSaver = listSaver<androidx.compose.runtime.MutableState<Set<String>>, String>(
    save = { it.value.toList() },
    restore = { mutableStateOf(it.toSet()) },
)

@Composable
fun WorkflowCard(item: Item.WorkflowCard, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val res = wordsNow()
    val w = item.workflow
    val running = w.state == AgentState.Running
    val failed = w.state == AgentState.Failed
    val asking = w.phases.any { p -> p.agents.any { it.asking } } || w.loose.any { it.asking }
    val time = since(w.startedAt, w.endedAt, running)
    val agentsWords = if (running && w.running > 0) {
        res.getString(Str.workflow_running_of, w.running, w.agentCount)
    } else {
        res.getQuantityString(Plural.agents_count, w.agentCount, w.agentCount)
    }
    val tokens = w.tokens
    val tokensShown = !running && tokens != null
    val timeWords = clock(res, time)
    val trailSaid = listOfNotNull(
        agentsWords,
        if (tokensShown && tokens != null) res.getString(Str.stats_day_tokens, tokensFigure(tokens)) else null,
        res.getString(Str.ran_for, timeWords),
    ).joinToString(", ")
    var unfolded by rememberSaveable(item.key, saver = UnfoldedSaver) { mutableStateOf(emptySet()) }

    Card(
        modifier = modifier.animateContentSize(tween(Motion.REVEAL, easing = Motion.Expo)),
        edge = edgeOf(asking, running, failed),
    ) {
        HeaderLine(
            mark = { Mark(failed, if (asking) Act.Alert else if (running) Act.Live else Act.Rest) },
            label = res.getString(Str.workflow_label),
            color = colorOf(asking, running, failed),
            trail = {
                FitRow(
                    parts = listOf(
                        fitPart({ SeamWords(agentsWords) }),
                        if (tokensShown && tokens != null) fitPart({ Stamp(Glyph.Token, tokensFigure(tokens)) }) else NoPart,
                        fitPart({ Stamp(Glyph.Timer, timeWords) }),
                    ),
                    giveWay = intArrayOf(1, 0),
                    modifier = Modifier.clearAndSetSemantics { contentDescription = trailSaid },
                    gap = 10.dp,
                )
            },
        )
        Spacer(Modifier.height(8.dp))
        HText(w.name, style = Type.mono, color = HN.ink, maxLines = 1)
        val summary = w.summary
        if (!summary.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            HText(summary, style = Type.small, color = HN.inkMuted, maxLines = 2)
        }
        if (w.phases.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                w.phases.forEachIndexed { i, p ->
                    if (i > 0) {
                        val lit = w.phases[i - 1].state == PhaseState.Done
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.size(width = 14.dp, height = 1.dp).background(if (lit) HN.accentDim.copy(alpha = 0.6f) else HN.lineStrong))
                        Spacer(Modifier.width(8.dp))
                    }
                    if (p.state == PhaseState.Live) {
                        Planet(Act.Live)
                        Spacer(Modifier.width(6.dp))
                    }
                    val words = p.title.uppercase() + if (p.agents.isNotEmpty()) " ${p.done}/${p.agents.size}" else ""
                    HText(words, style = Type.label, color = phaseColor(p.state), maxLines = 1)
                }
            }
        }
        val withAgents = w.phases.filter { it.agents.isNotEmpty() }
        val grouped = withAgents.size > 1
        for (p in withAgents) {
            key(p.title) {
                val done = p.state == PhaseState.Done
                val folded = grouped && done && p.title !in unfolded
                Spacer(Modifier.height(8.dp))
                if (grouped) {
                    val tap = txTap(res.getString(if (folded) Str.show_all else Str.collapse)) {
                        unfolded = if (p.title in unfolded) unfolded - p.title else unfolded + p.title
                    }
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 28.dp).then(if (done) tap else Modifier),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HText(p.title.uppercase(), style = Type.label, color = phaseColor(p.state), maxLines = 1)
                        if (folded) {
                            Spacer(Modifier.width(8.dp))
                            HText(
                                res.getQuantityString(Plural.phase_done, p.done, p.done),
                                Modifier.frostedGlass(null, glowX = 0.dp).padding(horizontal = 8.dp, vertical = 2.dp),
                                style = Type.monoSmall,
                                color = HN.accentDim,
                                maxLines = 1,
                            )
                        }
                    }
                }
                if (!folded) {
                    for (a in p.agents) key(a.id) { AgentRow(a, onOpen, phase = p.title) }
                }
            }
        }
        if (w.loose.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            for (a in w.loose) key(a.id) { AgentRow(a, onOpen) }
        }
    }
}

// ─── The agent row ──────────────────────────────────────────────────────────

private fun shortLabel(label: String, phase: String?): String {
    if (phase == null) return label
    val colon = label.indexOf(':')
    if (colon <= 0 || colon >= label.length - 1) return label
    val first = label.substring(0, colon)
    if (first.any { it.isWhitespace() }) return label
    val name = label.substring(colon + 1).trim()
    return name.ifBlank { label }
}

@Composable
fun AgentRow(a: AgentView, onOpen: (String) -> Unit, modifier: Modifier = Modifier, phase: String? = null, indent: Int = 0) {
    val res = wordsNow()
    val time = since(a.startedAt, a.endedAt, a.running)
    val said = agentSaid(res, a, null)
    val failed = a.state == AgentState.Failed
    val trail = when (a.state) {
        AgentState.Running -> a.activity?.takeIf { it.isNotBlank() } ?: clock(res, time)
        AgentState.Failed -> res.getString(Str.agent_failed_short)
        AgentState.Stopped -> res.getString(Str.tool_stopped)
        AgentState.Done -> clock(res, time)
    }
    val trailColor = when {
        a.running && a.asking -> HN.amber
        failed -> HN.danger.copy(alpha = 0.85f)
        else -> HN.inkDim
    }
    val tap = txTap(res.getString(Str.agent_open)) { onOpen(a.id) }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 36.dp)
            .then(tap)
            .clearAndSetSemantics { contentDescription = said }
            .padding(start = indent.coerceAtLeast(0).dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (indent > 0 || a.depth > 0) {
            HText("└", style = Type.monoSmall, color = HN.inkGhost)
            Spacer(Modifier.width(6.dp))
        }
        Mark(failed, a.activityMark())
        Spacer(Modifier.width(10.dp))
        HText(
            shortLabel(a.label, phase),
            Modifier.weight(1f),
            style = Type.monoSmall,
            color = if (a.running) HN.ink else HN.inkMuted,
            maxLines = 1,
        )
        Spacer(Modifier.width(10.dp))
        HText(trail, Modifier.weight(1f, fill = false), style = Type.monoSmall, color = trailColor, maxLines = 1)
    }
}
