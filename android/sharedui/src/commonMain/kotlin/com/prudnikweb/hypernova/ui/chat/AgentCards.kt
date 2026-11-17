package com.prudnikweb.hypernova.ui.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.console.strong
import com.prudnikweb.hypernova.ui.console.tag
import com.prudnikweb.hypernova.ui.components.Activity
import com.prudnikweb.hypernova.data.AgentState
import com.prudnikweb.hypernova.data.AgentView
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.components.Hairline
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.ui.fx.LocalAmbient
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.data.PhaseState
import com.prudnikweb.hypernova.data.PhaseView
import com.prudnikweb.hypernova.ui.components.Planet
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.ui.components.Stamp
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.ui.theme.consoleCodeLook
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.reply.replyInline
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow
import java.util.Locale

// ---- Words and figures ----

/** An agent's kind as its card names it: "general-purpose" is "general", "workflow-subagent" is "workflow", others as they are. */
fun kindLabel(type: String): String = when (type) {
    "general-purpose" -> "general"
    "workflow-subagent" -> "workflow"
    else -> type
}

/**
 * The first [n] lines of an agent's report worth showing, joined with line breaks: headings' `#`, quotes' `>` and bullets'
 * `- ` or `* ` dropped, blank lines and tables' rules skipped. Nothing for [n] of 0 or less.
 */
fun reportLines(text: String, n: Int): String {
    if (n <= 0) return ""
    val out = ArrayList<String>(n)
    for (raw in text.lines()) {
        var line = raw.trim().trimStart('#', '>', ' ').trim()
        if (line.startsWith("- ") || line.startsWith("* ")) line = line.substring(2)
        if (line.isBlank() || line.all { it == '-' || it == '|' || it == ':' || it == ' ' }) continue
        out += line
        if (out.size >= n) break
    }
    return out.joinToString("\n")
}

/**
 * A running time in whole seconds (rounded down, never negative), in [res]'s words: seconds under a minute, minutes and
 * seconds under an hour, else hours and minutes.
 */
fun clock(res: Strings, ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return when {
        s < 60 -> res.getString(Str.clock_secs, s)
        s < 3600 -> res.getString(Str.elapsed_min_secs, s / 60, s % 60)
        else -> res.getString(Str.clock_hours, s / 3600, (s % 3600) / 60)
    }
}

/** A token count, short: as it is under 1,000, `1.2k` under 10,000, whole thousands (`20k`) under a million, else `1.5M`. */
fun tokensFigure(n: Long): String = when {
    n < 1_000 -> n.toString()
    n < 10_000 -> String.format(Locale.ROOT, "%.1fk", n / 1_000.0)
    n < 1_000_000 -> "${n / 1_000}k"
    else -> String.format(Locale.ROOT, "%.1fM", n / 1_000_000.0)
}

// ---- Shared bits (private) ----

/** The test tag of an agent's or a workflow's state mark. */
private const val AC_MARK_TAG = "chat-state-mark"

/** The test tag of a workflow's card. */
private const val AC_WORKFLOW_TAG = "chat-workflow-card"

/** The test tag of a running agent's cursor (the same as the terminal's). */
private const val AC_CURSOR_TAG = "chat-cursor"

/** How far each level of nesting moves a nested agent in. */
private const val AC_NEST_STEP = 14

/** Where an agent or workflow is, as its colour and mark show it. */
private enum class AcPlace { Asking, Running, Failed, Resting }

private fun acPlaceOf(a: AgentView): AcPlace = when {
    a.running && a.asking -> AcPlace.Asking
    a.running -> AcPlace.Running
    a.state == AgentState.Failed -> AcPlace.Failed
    else -> AcPlace.Resting
}

private fun acColour(place: AcPlace, look: ConsoleLook): Color = when (place) {
    AcPlace.Asking -> look.ask
    AcPlace.Running -> look.live
    AcPlace.Failed -> look.stop
    AcPlace.Resting -> look.muted
}

private fun acEdge(place: AcPlace): Color? = when (place) {
    AcPlace.Asking -> HN.amber
    AcPlace.Running -> HN.accent
    AcPlace.Failed -> HN.danger
    AcPlace.Resting -> null
}

/** The code face, small and at the body size. */
private fun ConsoleLook.acSmallCode(): TextStyle =
    consoleCodeLook(this).body.copy(fontSize = (11 * textScale).sp, lineHeight = (15 * textScale).sp)

private fun ConsoleLook.acCode(): TextStyle = consoleCodeLook(this).body

/** The state's mark: a planet at rest, at work or asking, or a small cross in `stop` when it failed. */
@Composable
private fun AcMark(place: AcPlace, look: ConsoleLook) {
    Box(Modifier.testTag(AC_MARK_TAG).size(14.dp), contentAlignment = Alignment.Center) {
        when (place) {
            AcPlace.Asking -> Planet(Activity.Alert)
            AcPlace.Running -> Planet(Activity.Live)
            AcPlace.Failed -> Icon(Glyph.Cross, size = 10.dp, color = look.stop)
            AcPlace.Resting -> Planet(Activity.Rest)
        }
    }
}

/** A running agent's cursor, blinking with the app's clock (read only while drawing), steady under Reduce Motion. */
@Composable
private fun AcCursor(look: ConsoleLook, modifier: Modifier = Modifier) {
    val clock = LocalAmbient.current
    val still = LocalMotion.current.reduced
    Box(
        modifier
            .testTag(AC_CURSOR_TAG)
            .size(6.dp, 12.dp)
            .drawBehind { if (still || clock.blink(1.0f)) drawRect(look.live) },
    )
}

/** How long something has run, from [startedAt] to [endedAt] or now, refreshed once a second only while [running]. */
@Composable
private fun acSpan(startedAt: Long, endedAt: Long?, running: Boolean): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    if (running) {
        LaunchedEffect(Unit) {
            while (true) {
                now = System.currentTimeMillis()
                delay(1_000)
            }
        }
    }
    return ((endedAt ?: now) - startedAt).coerceAtLeast(0)
}

/** A card's height change, as the app moves (still under Reduce Motion). */
@Composable
private fun Modifier.acGrow(): Modifier =
    if (LocalMotion.current.reduced) this.animateContentSize(snap())
    else this.animateContentSize(tween(Motion.REVEAL, easing = Motion.Expo))

/** What a screen reader hears for an agent: its kind, its label and where it is. */
private fun acSaid(res: Strings, a: AgentView): String {
    val where = when {
        a.running && a.asking -> res.getString(Str.agent_asking)
        a.running && !a.activity.isNullOrBlank() -> res.getString(Str.agent_running_doing, a.activity)
        a.running -> res.getString(Str.state_working)
        a.state == AgentState.Failed -> res.getString(Str.agent_failed)
        a.state == AgentState.Stopped -> res.getString(Str.agent_stopped)
        else -> res.getString(Str.agent_done)
    }
    return res.getString(Str.agent_kind, kindLabel(a.type)) + ". " + a.label + ". " + where
}

/** An agent card's figures as heard: how long it ran, its tokens and its tool calls, ended with a full stop. */
private fun acHeardFigures(res: Strings, a: AgentView, time: String): String {
    val tokens = a.tokens
    val tools = a.toolUses
    return listOfNotNull(
        res.getString(Str.ran_for, time),
        if (tokens != null && tokens > 0) res.getString(Str.stats_day_tokens, tokensFigure(tokens)) else null,
        if (tools != null && tools > 0) res.getQuantityString(Plural.agent_tool_calls, tools, tools) else null,
    ).joinToString(", ") + "."
}

/** [label] without its `prefix:` (a prefix with no space and something after the colon), or whole when that leaves nothing. */
private fun acShortLabel(label: String): String {
    val colon = label.indexOf(':')
    if (colon <= 0) return label
    if (label.substring(0, colon).any { it.isWhitespace() }) return label
    val after = label.substring(colon + 1)
    if (after.isEmpty()) return label
    val name = after.trim()
    return name.ifEmpty { label }
}

private fun acPhaseColour(state: PhaseState, look: ConsoleLook): Color = when (state) {
    PhaseState.Done -> look.live
    PhaseState.Live -> look.ink
    PhaseState.Failed -> look.stop
    PhaseState.Waiting -> look.dim
}

/** A tap target with no ripple. */
@Composable
private fun Modifier.acTap(label: String?, onClick: () -> Unit): Modifier = this.clickable(
    interactionSource = remember { MutableInteractionSource() },
    indication = null,
    onClickLabel = label,
    role = Role.Button,
    onClick = onClick,
)

/**
 * Two pieces on one line: [start] takes the room [end] leaves, and [end] (at most 45% of the line) sits at the end edge.
 * Both wrap their words; each is centred on the taller.
 */
@Composable
private fun AcEnds(modifier: Modifier, start: @Composable () -> Unit, end: @Composable () -> Unit) {
    Layout(contents = listOf(start, end), modifier = modifier) { (startMs, endMs), constraints ->
        val width = constraints.maxWidth
        val gap = 10.dp.roundToPx()
        val endP = endMs.firstOrNull()?.measure(Constraints(maxWidth = (width * 0.45f).toInt().coerceAtLeast(0)))
        val endW = if (endP != null) endP.width + gap else 0
        val startP = startMs.firstOrNull()?.measure(Constraints(maxWidth = (width - endW).coerceAtLeast(0)))
        val height = maxOf(startP?.height ?: 0, endP?.height ?: 0, constraints.minHeight)
        layout(width, height) {
            startP?.placeRelative(0, (height - startP.height) / 2)
            endP?.placeRelative(width - endP.width, (height - endP.height) / 2)
        }
    }
}

// ---- An agent's card ----

/**
 * An agent the session started, as a card: its mark, kind and figures, its label, then what it's doing, its report's first
 * lines or how it ended, and the agents it started as rows. One tap calls [onOpen] with its id; a screen reader hears it
 * as one sentence with its figures. Outlined while it asks, runs or after it failed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgentCard(item: Item.AgentCard, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val look = kitLook()
    val res = wordsNow()
    val a = item.agent
    val place = acPlaceOf(a)
    val time = clock(res, acSpan(a.startedAt, a.endedAt, a.running))
    val said = acSaid(res, a) + " " + acHeardFigures(res, a, time)
    val tone by animateColorAsState(acColour(place, look), tween(Motion.SECTION, easing = Motion.Expo), label = "agent tone")
    val small = look.acSmallCode()
    Card(
        modifier = modifier.acGrow(),
        onClick = { onOpen(a.id) },
        onClickLabel = stringResource(Str.agent_open),
        edge = acEdge(place),
    ) {
        Column(Modifier.fillMaxWidth().semantics { contentDescription = said }) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AcMark(place, look)
                    Spacer(Modifier.width(8.dp))
                    BasicText(res.getString(Str.agent_kind, kindLabel(a.type)), style = look.strong.copy(color = tone), softWrap = true)
                }
                if (a.state == AgentState.Stopped) {
                    BasicText(res.getString(Str.tool_stopped), style = look.body.copy(color = look.dim))
                }
                Stamp(Glyph.Timer, time, color = look.dim)
                val tokens = a.tokens
                if (tokens != null && tokens > 0) Stamp(Glyph.Token, tokensFigure(tokens), color = look.dim)
                val tools = a.toolUses
                if (tools != null && tools > 0) Stamp(Glyph.Tool, tools.toString(), color = look.dim)
            }
            Spacer(Modifier.height(4.dp))
            BasicText(a.label, Modifier.fillMaxWidth(), style = look.body.copy(color = look.ink), softWrap = true)
            val report = a.result?.let { reportLines(it, 3) }.orEmpty()
            when {
                a.running -> {
                    val asking = a.asking
                    val doing = a.activity?.takeIf { it.isNotBlank() }
                        ?: res.getString(if (asking) Str.agent_asking else Str.agent_starting)
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.Top) {
                        BasicText("▸", style = small.copy(color = if (asking) look.ask else HN.accentDim))
                        Spacer(Modifier.width(6.dp))
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                            BasicText(doing, Modifier.weight(1f, fill = false), style = small.copy(color = look.dim), softWrap = true)
                            Spacer(Modifier.width(4.dp))
                            AcCursor(look, Modifier.padding(bottom = 2.dp))
                        }
                    }
                }
                report.isNotEmpty() -> {
                    BasicText(
                        replyInline(report, chatLook(), rememberChatCalls(), links = false),
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                        style = look.body.copy(color = if (a.state == AgentState.Failed) look.stop else look.dim),
                        softWrap = true,
                    )
                }
                a.state == AgentState.Failed -> BasicText(
                    res.getString(Str.agent_failed),
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    style = look.body.copy(color = look.stop),
                    softWrap = true,
                )
                a.state == AgentState.Stopped -> BasicText(
                    res.getString(Str.agent_stopped),
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    style = look.body.copy(color = look.dim),
                    softWrap = true,
                )
                else -> Unit
            }
        }
        if (item.nested.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Hairline(Modifier.fillMaxWidth(), color = look.line)
            item.nested.forEach { n ->
                key(n.id) { AgentRow(n, onOpen, indent = (n.depth - 1).coerceAtLeast(0) * AC_NEST_STEP) }
            }
        }
    }
}

// ---- A workflow's card ----

/**
 * A workflow the session started, as a card: its mark, its word and figures, its name and summary, its phases as a line
 * of words, then its agents under their phases (a finished phase folds when several have agents, kept per
 * [Item.WorkflowCard.key]) and its loose agents. Each agent row calls [onOpen] with its id; the card itself takes no tap.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkflowCard(item: Item.WorkflowCard, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val look = kitLook()
    val res = wordsNow()
    val wf = item.workflow
    val running = wf.state == AgentState.Running
    val asking = wf.phases.any { ph -> ph.agents.any { it.running && it.asking } } || wf.loose.any { it.running && it.asking }
    val place = when {
        asking -> AcPlace.Asking
        running -> AcPlace.Running
        wf.state == AgentState.Failed -> AcPlace.Failed
        else -> AcPlace.Resting
    }
    val tone by animateColorAsState(acColour(place, look), tween(Motion.SECTION, easing = Motion.Expo), label = "workflow tone")
    val time = clock(res, acSpan(wf.startedAt, wf.endedAt, running))
    val agentsWords = if (running && wf.running > 0) res.getString(Str.workflow_running_of, wf.running, wf.agentCount)
    else res.getQuantityString(Plural.agents_count, wf.agentCount, wf.agentCount)
    val tokens = if (!running) wf.tokens?.let { tokensFigure(it) } else null
    val heard = listOfNotNull(
        agentsWords,
        tokens?.let { res.getString(Str.stats_day_tokens, it) },
        res.getString(Str.ran_for, time),
    ).joinToString(", ")
    val opened = rememberSaveable(
        item.key,
        saver = listSaver<SnapshotStateList<String>, String>(save = { it.toList() }, restore = { it.toMutableStateList() }),
    ) { mutableStateListOf() }

    Card(modifier = modifier.testTag(AC_WORKFLOW_TAG).acGrow(), edge = acEdge(place)) {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AcMark(place, look)
                Spacer(Modifier.width(8.dp))
                BasicText(res.getString(Str.workflow_label), style = look.strong.copy(color = tone))
            }
            FlowRow(
                Modifier.semantics(mergeDescendants = true) { contentDescription = heard },
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(agentsWords, style = look.body.copy(color = look.dim))
                if (tokens != null) Stamp(Glyph.Token, tokens, color = look.dim)
                Stamp(Glyph.Timer, time, color = look.dim)
            }
        }
        Spacer(Modifier.height(4.dp))
        BasicText(wf.name, Modifier.fillMaxWidth(), style = look.acCode().copy(color = look.ink), softWrap = true)
        val summary = wf.summary
        if (!summary.isNullOrBlank()) {
            BasicText(summary, Modifier.fillMaxWidth().padding(top = 2.dp), style = look.body.copy(color = look.dim), softWrap = true)
        }
        if (wf.phases.isNotEmpty()) AcPhaseLine(wf.phases, look)
        val withAgents = wf.phases.filter { it.agents.isNotEmpty() }
        if (withAgents.isNotEmpty()) Spacer(Modifier.height(6.dp))
        if (withAgents.size > 1) {
            withAgents.forEach { ph ->
                key(ph.title) {
                    val done = ph.state == PhaseState.Done
                    val folded = done && ph.title !in opened
                    AcPhaseHeading(ph, look, folded) {
                        if (ph.title in opened) opened.remove(ph.title) else opened.add(ph.title)
                    }
                    if (!folded) ph.agents.forEach { a -> key(a.id) { AgentRow(a, onOpen, phase = ph.title) } }
                }
            }
        } else {
            withAgents.forEach { ph -> ph.agents.forEach { a -> key(a.id) { AgentRow(a, onOpen, phase = ph.title) } } }
        }
        if (wf.loose.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            wf.loose.forEach { a -> key(a.id) { AgentRow(a, onOpen) } }
        }
    }
}

/** A workflow's phases as a line of words that wraps, joined by short rules lit after a finished phase. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AcPhaseLine(phases: List<PhaseView>, look: ConsoleLook) {
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        phases.forEachIndexed { i, ph ->
            if (i > 0) {
                val lit = phases[i - 1].state == PhaseState.Done
                Box(Modifier.size(width = 12.dp, height = 1.dp).background(if (lit) HN.accentDim else look.dim.copy(alpha = look.dim.alpha * 0.5f)))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (ph.state == PhaseState.Live) {
                    Planet(Activity.Live)
                    Spacer(Modifier.width(4.dp))
                }
                val words = if (ph.agents.isNotEmpty()) "${ph.title} ${ph.done}/${ph.agents.size}" else ph.title
                BasicText(words, style = look.body.copy(color = acPhaseColour(ph.state, look)), softWrap = true)
            }
        }
    }
}

/** A phase's heading over its agents; a finished phase's is a 48dp target that folds and unfolds it, with its done count. */
@Composable
private fun AcPhaseHeading(ph: PhaseView, look: ConsoleLook, folded: Boolean, onToggle: () -> Unit) {
    val done = ph.state == PhaseState.Done
    val tap = if (done) {
        Modifier.heightIn(min = 48.dp).acTap(stringResource(if (folded) Str.show_all else Str.collapse), onToggle)
    } else Modifier.padding(top = 8.dp, bottom = 2.dp)
    Row(Modifier.fillMaxWidth().then(tap), verticalAlignment = Alignment.CenterVertically) {
        BasicText(ph.title, Modifier.weight(1f, fill = false), style = look.strong.copy(color = acPhaseColour(ph.state, look)), softWrap = true)
        if (done) {
            Spacer(Modifier.width(8.dp))
            Box(Modifier.border(1.dp, look.line).padding(horizontal = 6.dp, vertical = 1.dp)) {
                BasicText(
                    wordsNow().getQuantityString(Plural.phase_done, ph.done, ph.done),
                    style = look.tag.copy(color = look.dim),
                )
            }
        }
    }
}

// ---- An agent in a list ----

/**
 * One agent in a list, as one full-width target at least 48dp tall that calls [onOpen] with its id and is heard as the
 * agent's sentence without figures. Its mark, its label (just the name after `prefix:` when it's under [phase]) and, at
 * the end, what it's doing or how long it took. Moved in [indent] dp at its start.
 */
@Composable
fun AgentRow(a: AgentView, onOpen: (String) -> Unit, modifier: Modifier = Modifier, phase: String? = null, indent: Int = 0) {
    val look = kitLook()
    val res = wordsNow()
    val place = acPlaceOf(a)
    val time = clock(res, acSpan(a.startedAt, a.endedAt, a.running))
    val said = acSaid(res, a)
    val label = if (phase != null) acShortLabel(a.label) else a.label
    val trail = when {
        a.running -> a.activity?.takeIf { it.isNotBlank() } ?: time
        a.state == AgentState.Failed -> res.getString(Str.agent_failed_short)
        a.state == AgentState.Stopped -> res.getString(Str.tool_stopped)
        else -> time
    }
    val trailColour = when (place) {
        AcPlace.Asking -> look.ask
        AcPlace.Failed -> look.stop
        else -> look.dim
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .acTap(stringResource(Str.agent_open)) { onOpen(a.id) }
            .semantics { contentDescription = said }
            .padding(start = indent.coerceAtLeast(0).dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (indent > 0 || a.depth > 0) {
            BasicText("└", style = look.acSmallCode().copy(color = look.dim))
            Spacer(Modifier.width(6.dp))
        }
        AcMark(place, look)
        Spacer(Modifier.width(8.dp))
        AcEnds(
            Modifier.weight(1f),
            start = {
                BasicText(
                    label,
                    style = look.acCode().copy(color = if (a.running) look.ink else look.muted),
                    softWrap = true,
                )
            },
            end = {
                BasicText(trail, style = look.body.copy(color = trailColour, textAlign = TextAlign.End), softWrap = true)
            },
        )
    }
}
