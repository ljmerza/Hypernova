// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.data.Todo
import com.prudnikweb.hypernova.data.spokenHours
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.TodoStatus
import com.prudnikweb.hypernova.data.ChatRepo
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.layout
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.AgentState
import com.prudnikweb.hypernova.data.AgentView
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.WorkflowView
import com.prudnikweb.hypernova.ui.components.Activity
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.ui.components.Planet
import com.prudnikweb.hypernova.ui.fx.LocalAmbient
import com.prudnikweb.hypernova.ui.fx.Pace
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.ui.theme.Type

/** One pass of the moving highlight across the line (seconds), and its width as a share of the line. */
private const val SWEEP_S = 1.7f
private const val SWEEP_WIDTH = 0.30f
/** One breath of the to-do the agent is on (seconds). */
private const val BREATH_S = 1.6f

/** What the screen needs to know about the bar: the session header hides its own words while it shows. */
@androidx.compose.runtime.Stable
internal class StatusBarState(
    /** What the bar says now, or null when it isn't showing (no turn, or an error bar that timed out). */
    val model: BarModel?,
    val todos: List<Todo>,
    val open: Boolean,
    val onToggle: () -> Unit,
    /** The Mac isn't linked: the link's word, said instead of what Claude was last doing; no Stop, no clock. */
    val away: String? = null,
    /** The session's running workflow: opened, the bar lists its agents (and the to-dos under them). */
    val workflow: WorkflowView? = null,
    /** The agents at work outside a running workflow: opened, the bar lists the main agent and them. */
    val agents: List<BarAgent> = emptyList(),
) {
    val visible: Boolean get() = model != null
}

/**
 * The sessions whose bar is opened, while their chat is on screen: leaving it closes the bar (owner,
 * 2026-11-01). Not saved state, which the screens' state holder (App.kt) would hand back on the way
 * back, and a restart would too. In memory, as a configuration change recreates the activity and
 * that's not leaving; a process restart starts with none.
 */
private val openBars = mutableStateSetOf<String>()

/**
 * The bar's state for a session. The to-do list is asked of the Mac here. The red error bar
 * folds by itself after [ERROR_SHOW_MS] so a stopped session doesn't wear it forever; a tap on it
 * keeps it until tapped again.
 */
@Composable
internal fun rememberStatusBar(hub: Hub, session: Session, items: List<Item>, sending: Boolean, away: String? = null, todosOf: suspend (String) -> Result<List<Todo>> = ChatRepo::todos): StatusBarState {
    val todos = rememberTodos(session.id, items, todosOf)
    val pending = remember(items) { items.lastOrNull { it is Item.Approval && it.resolved == null } as? Item.Approval }
    val reads = remember(items) { trailingReads(items) }
    val workflow = remember(items) { runningWorkflow(items) }
    // The agents at work beside the main one, from the board (a new board as they change).
    val board = hub.agents(session.id)
    val asking = remember(items) { askingAgents(items) }
    val agents = remember(board, asking) { barAgents(board, asking) }
    // Stop sends Esc to a shared terminal or interrupts a session the Mac runs; a terminal session
    // the Mac only watches can't be stopped from here (the Mac answers 409).
    val stoppable = session.term != null || session.origin == "hypernova"
    val raw = statusBar(
        BarInput(
            session.phase, session.state, session.activity, sending, session.agentsRunning, pending, todos, reads, stoppable = stoppable, workflow = workflow, agents = agents, monitorsRunning = session.monitorsRunning,
            // Only a question in words: an approval, a question card or Claude Code's own dialog keep "Waiting for you".
            reply = session.questionText?.takeIf { pending == null && session.menu == null },
        ),
    )
    val isError = raw?.tone == BarTone.Error
    // Kept out here so the list stays open (or folded) across short gaps between two steps.
    val open = session.id in openBars
    val recreating = SharedUi.platform.device.recreating()
    DisposableEffect(session.id) {
        val id = session.id
        onDispose { if (!recreating()) openBars.remove(id) }
    }
    var kept by remember(session.id) { mutableStateOf(false) }
    var expired by remember(session.id) { mutableStateOf(false) }
    LaunchedEffect(isError, kept) {
        if (!isError) { expired = false; kept = false; return@LaunchedEffect }
        if (kept) { expired = false; return@LaunchedEffect }
        kotlinx.coroutines.delay(ERROR_SHOW_MS)
        expired = true
    }
    // While an approval waits the bar stays, amber, saying what it waits on (owner, 2026-10-18).
    val model = if (raw != null && isError && errorFolded(expired, kept)) null else raw
    return StatusBarState(model, todos, open, {
        if (!openBars.remove(session.id)) openBars.add(session.id)
        if (isError) kept = !kept
    }, away = away, workflow = workflow, agents = agents)
}

/**
 * The agent status bar above the prompt box, only while a turn runs (owner, 2026-10-17): one line
 * of what Claude is doing, the to-dos as 3/7, the turn's time and Stop, with a thin progress line
 * along the bottom. It is the to-do panel folded: tap it to open the checklist, tap again to fold
 * it. When the turn ends it folds away; it keeps its last look while it does. While a workflow
 * runs it says the workflow's name and counts its agents instead, with its own time and tokens
 * as Claude Code's footer writes them ("review-changes 1/7 · 19m08s · ↓ 181.1k"), and opens to
 * them, the to-dos under them. With no workflow, while the main agent's agents work, it says
 * "main + 3 agents" and opens to the main agent and a row for each, as Claude Code's footer lists
 * them (owner, 2026-10-30). The to-dos keep a labelled tally of their own, never read as agents.
 */
@Composable
internal fun ChatStatusBar(hub: Hub, session: Session, bar: StatusBarState, modifier: Modifier = Modifier) {
    val model = bar.model
    val last = remember { arrayOfNulls<BarModel>(1) }
    if (model != null) last[0] = model
    // Only for a Mac that doesn't say when the turn began (barClockMs): from the moment the bar appears.
    var since by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val alive = model != null
    LaunchedEffect(alive) { if (alive) since = System.currentTimeMillis() }
    // No turn and no agents while only a Monitor runs: how long that has, as the board knows it.
    val monitorSince = hub.agents(session.id).shells.values.filter { it.running && it.monitor }.minOfOrNull { it.startedAt }
    // Stop pressed: "Stopping…" and no second Esc (a second one opens Claude Code's rewind menu
    // in a shared terminal) until the turn ends, or 3 seconds pass.
    var stopping by remember(session.id) { mutableStateOf(false) }
    val turnOn = model != null && model.tone == BarTone.Working
    LaunchedEffect(stopping, turnOn) {
        if (!stopping) return@LaunchedEffect
        if (!turnOn) { stopping = false; return@LaunchedEffect }
        kotlinx.coroutines.delay(STOPPING_MS)
        stopping = false
    }
    AnimatedVisibility(
        model != null,
        modifier,
        enter = fadeIn(tween(Motion.DIALOG)) + expandVertically(tween(Motion.REVEAL, easing = Motion.Expo)),
        exit = fadeOut(tween(Motion.DIALOG)) + shrinkVertically(tween(Motion.DIALOG, easing = Motion.Expo)),
    ) {
        val shown = model ?: last[0]
        if (shown != null) {
            Column {
                val opener = com.prudnikweb.hypernova.ui.LocalOpener.current
                StatusBarCard(shown, session, bar.todos, bar.workflow, bar.agents, bar.open, bar.onToggle, monitorSince ?: since, bar.away, stopping, codex = session.codex, onOpenAgent = { id -> opener.agent(session.id, id) }, modifier = Modifier.weight(1f, fill = false)) {
                    if (!stopping) {
                        stopping = true
                        hub.interrupt(session.id)
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

/** How far the panel's head row is drawn up into the card's top padding (its 48dp target kept). */
internal val HEAD_LIFT = 12.dp

@Composable
private fun StatusBarCard(model: BarModel, session: Session, todos: List<Todo>, workflow: WorkflowView?, barAgents: List<BarAgent>, open: Boolean, onToggle: () -> Unit, since: Long, away: String?, stopping: Boolean, codex: Boolean, onOpenAgent: (String) -> Unit, modifier: Modifier = Modifier, onStop: () -> Unit) {
    // Ticks once a second while the card is on screen and the Mac is linked; gone with it.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(away == null) {
        while (away == null) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(1000)
        }
    }
    val tone by animateColorAsState(if (away != null) HN.inkDim else toneColor(model.tone), tween(300), label = "statusTone")
    val res = wordsNow()
    val said = away ?: sayText(model.say)
    val turnMs = barClockMs(session.turnStartedAt, session.turn, barAgents, since, now)
    val details = barDetails(session.activity, session.turnStartedAt, session.turn, now)
    // A running workflow's own time and tokens, as Claude Code's footer writes them (19m08s,
    // ↓ 181.1k); otherwise the turn's clock.
    val run = workflow?.takeIf { model.hasWorkflow }
    val runMs = run?.let { (now - it.startedAt).coerceAtLeast(0) }
    val runTokens = run?.let { workflowTokens(it) }
    val time = if (runMs != null) {
        listOfNotNull(ccDuration(runMs), runTokens?.let { stringResource(Str.status_tokens_short, ccTokens(it)) }).joinToString(" · ")
    } else clockText(turnMs)
    val timeSaid = if (runMs != null) {
        listOfNotNull(stringResource(Str.status_run_said, durationSaid(res, runMs)), runTokens?.let { tokensSaid(res, it) }).joinToString(", ")
    } else clockText(turnMs)
    // The workflow's agents, phase by phase as its card has them, then any of no phase.
    val agents = remember(workflow) { workflow?.let { w -> w.phases.flatMap { it.agents } + w.loose }.orEmpty() }
    val listsAgents = model.hasWorkflow && agents.isNotEmpty()
    // No workflow: the main agent and the agents it runs, a row each.
    val listsMain = model.hasAgents
    // It opens whenever Claude works and there's something to say (owner, 2026-11-03). The chevron stays
    // what it was: nothing new on the folded bar, so a plain line wears one only once it's open.
    val hinted = model.hasTodos || listsAgents || listsMain
    // Claude's question in words (owner, 2026-11-11): two lines folded, whole opened.
    val reply = model.say.arg.takeIf { model.say.kind == SayKind.WaitReply && away == null && it.isNotBlank() }
    val expandable = hinted || (model.tone == BarTone.Working && details.any) || reply != null
    // The rows above the agents in the opened list.
    val top = if (details.any) 1 else 0
    val saidAloud = when {
        away == null && model.say.kind == SayKind.MainAndAgents -> pluralStringResource(Plural.status_main_agents_said, model.say.n, model.say.n)
        reply != null -> stringResource(Str.status_wait_reply_said, reply)
        else -> said
    }
    val spoken = when {
        model.hasWorkflow && away == null && model.say.kind == SayKind.Workflow ->
            stringResource(Str.status_desc_workflow_only, model.workflow!!, model.done, model.total, timeSaid)
        model.hasWorkflow -> stringResource(Str.status_desc_workflow, said, model.workflow!!, model.done, model.total, timeSaid)
        model.hasTodos -> stringResource(Str.status_desc_todos, saidAloud, model.done, model.total, timeSaid)
        else -> stringResource(Str.status_desc_plain, saidAloud, timeSaid)
    }
    val stateWord = stringResource(if (open) Str.status_open else Str.status_folded)
    val label = stringResource(
        when {
            listsAgents -> if (open) Str.status_fold_agents else Str.status_expand_agents
            listsMain -> if (open) Str.status_fold_main else Str.status_expand_main
            reply != null -> if (open) Str.status_fold_question else Str.status_expand_question
            !model.hasTodos && model.tone == BarTone.Working -> if (open) Str.status_fold_details else Str.status_expand_details
            else -> if (open) Str.status_fold else Str.status_expand
        },
    )
    // The kit's card (docs/DESIGN.md, "The kit"), square over the star chart.
    Card(modifier.fillMaxWidth().animateContentSize(tween(Motion.DIALOG, easing = Motion.Expo))) {
        // Owner, 2026-11-12: "less top padding". The head row keeps its 48dp target, drawn [HEAD_LIFT]
        // up into the card's own top padding, so the air above its words is no more than below the bar.
        Row(
            Modifier.fillMaxWidth().layout { m, c ->
                val lift = HEAD_LIFT.roundToPx()
                val p = m.measure(c)
                layout(p.width, (p.height - lift).coerceAtLeast(0)) { p.place(0, -lift) }
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .weight(1f)
                    // 48dp, the touch target for opening the list.
                    .heightIn(min = 48.dp)
                    .then(
                        if (expandable || model.tone == BarTone.Error) Modifier.clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClickLabel = label, onClick = onToggle)
                        else Modifier,
                    )
                    .semantics(mergeDescendants = true) {
                        contentDescription = spoken
                        if (expandable) stateDescription = stateWord
                        // Said aloud when it needs you or fails, never for the tool-by-tool chatter.
                        if (model.tone != BarTone.Working) liveRegion = LiveRegionMode.Polite
                    }
                    .padding(start = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(7.dp).background(tone))
                Spacer(Modifier.width(10.dp))
                HText(said, style = Type.small, color = HN.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (model.hasTodos) {
                    // The to-dos' tally, labelled so it never reads as a count of agents.
                    Spacer(Modifier.width(10.dp))
                    TodoTally(model.done, model.total)
                } else if (model.counted) {
                    Spacer(Modifier.width(10.dp))
                    HText("${model.done}/${model.total}", style = Type.monoSmall, color = HN.inkMuted, maxLines = 1)
                }
                Spacer(Modifier.width(10.dp))
                HText(time, style = Type.monoSmall, color = HN.inkDim, maxLines = 1)
                if (hinted || (open && expandable)) {
                    Spacer(Modifier.width(8.dp))
                    Icon(Glyph.Chevron, Modifier.rotate(if (open) 90f else -90f), size = 12.dp, color = HN.inkDim)
                }
            }
            if (model.canStop && away == null) StopButton(stopping, codex, onStop)
            else Spacer(Modifier.width(8.dp))
        }
        // Folded, the question's first two lines under the state (the row above says it whole to TalkBack).
        if (reply != null && !open) ReplyLines(reply, whole = false)
        // The body takes what the row above and the line below leave (weight: measured after them),
        // so the card's own cap can never squeeze either of those.
        if (open && reply != null) {
            // Opened: the question whole, scrolling if it must, then the to-dos when there are any.
            Column(Modifier.weight(1f, fill = false).panelBody()) {
                ReplyLines(reply, whole = true, Modifier.weight(1f, fill = false))
                if (model.hasTodos) TodoChecklist(todos, Modifier.weight(1f, fill = false))
            }
        } else if (open && listsAgents) {
            // The running agent stays in view.
            val at = agents.indexOfFirst { it.running }
            PanelList(todos, follow = if (at > 1) at - 1 + top else 0, Modifier.weight(1f, fill = false).panelBody(), atTop = details.any) {
                detailRows(details)
                items(agents, key = { it.id }) { WorkflowAgentRow(it) }
            }
        } else if (open && listsMain) {
            // The newest agent stays in view, with the one before it.
            PanelList(todos, follow = if (barAgents.size > 3) barAgents.size - 1 + top else 0, Modifier.weight(1f, fill = false).panelBody(), atTop = details.any) {
                detailRows(details)
                item(key = "main") { MainRow(model, turnMs) }
                items(barAgents, key = { it.id }) { a -> BarAgentRow(a, now, onOpen = { onOpenAgent(a.id) }) }
            }
        } else if (open && expandable && !details.any) TodoChecklist(todos, Modifier.weight(1f, fill = false).panelBody())
        else if (open && expandable) {
            // The to-do Claude is on stays in view as the list moves on, under the details and the to-dos' heading.
            val at = todos.indexOfFirst { it.status == TodoStatus.Active }
            PanelList(todos, follow = if (at > 1) at + 1 else 0, Modifier.weight(1f, fill = false).panelBody(), atTop = true) { detailRows(details) }
        }
        StatusLine(model, tone, Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 2.dp), frozen = away != null)
    }
}

/** Stop, or "Stopping…" (dim, not a button) once pressed until the turn ends. TalkBack: "Stop Claude", or Codex ([codex]). */
@Composable
private fun StopButton(stopping: Boolean, codex: Boolean, onClick: () -> Unit) {
    val desc = if (stopping) stringResource(Str.status_stopping) else stringResource(Str.status_stop_desc, com.prudnikweb.hypernova.ui.components.agentName(codex))
    // The kit's quiet button, square in the card's row.
    com.prudnikweb.hypernova.ui.components.Button(
        stringResource(if (stopping) Str.status_stopping else Str.status_stop), onClick,
        // Its old height, 30dp, so the panel stays as short as it was (owner, 2026-11-11).
        Modifier.padding(start = 6.dp).height(30.dp).semantics { contentDescription = desc },
        kind = com.prudnikweb.hypernova.ui.components.ButtonKind.Quiet, enabled = !stopping,
    )
}

/**
 * Claude's question under "Waiting for your reply": at most two lines folded, whole ([whole]) when the
 * bar is opened, scrolling there if it's longer than the room. Lined up with the state's words; silent
 * to TalkBack, which hears it with the state from the row above.
 */
/** The question's lines in the bar, for tests to measure (they're silent to TalkBack, so no text to find). */
const val REPLY_TAG = "status-reply"

@Composable
private fun ReplyLines(question: String, whole: Boolean, modifier: Modifier = Modifier) {
    val scroll = androidx.compose.foundation.rememberScrollState()
    // Under the state's words: past the row's 2dp, its 7dp mark and the 10dp after it; clear of the card's end.
    Row(modifier.fillMaxWidth()) {
        Spacer(Modifier.width(19.dp))
        Column(Modifier.weight(1f)) {
            HText(
                question, style = Type.small, color = HN.ink,
                maxLines = if (whole) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clearAndSetSemantics { testTag = REPLY_TAG }
                    .then(if (whole) Modifier.weight(1f, fill = false).verticalScroll(scroll) else Modifier),
            )
            Spacer(Modifier.height(8.dp))
        }
        Spacer(Modifier.width(8.dp))
    }
}

/** How long "Stopping…" holds at most when the turn doesn't end (the Esc didn't take). */
private const val STOPPING_MS = 3000L

/**
 * The thin line. Without a to-do list: a soft highlight sweeps along it while Claude works.
 * With one (or a workflow's agents): the share done fills it and the item Claude is on breathes.
 * Still when Claude waits for you or stopped on an error, and under Reduce Motion or battery saver.
 * The clock is read only inside the draw lambda and only when something moves, so a still line
 * asks for no frames.
 */
@Composable
private fun StatusLine(model: BarModel, tone: Color, modifier: Modifier = Modifier, frozen: Boolean = false) {
    val motion = LocalMotion.current
    val clock = LocalAmbient.current
    val moves = model.tone == BarTone.Working && !frozen && !motion.reduced && !motion.powerSave
    val progress = model.progress
    val still = frozen || model.tone != BarTone.Working
    Canvas(modifier.height(3.dp).clearAndSetSemantics { }) {
        val w = size.width
        val h = size.height
        val r = CornerRadius(h / 2, h / 2)
        val gap = 1.5.dp.toPx()
        // A divider for each step (owner, 2026-11-01), while there's room for them to read as steps.
        val steps = model.total.takeIf { progress != null && !still && stepsFit(it, w, gap) } ?: 0
        // The track.
        if (steps == 0) drawRoundRect(HN.ink.copy(alpha = 0.09f), Offset.Zero, size, r)
        when {
            // Stopped for you or by an error: the whole line in that colour.
            still -> drawRoundRect(tone.copy(alpha = 0.75f), Offset.Zero, size, r)
            progress == null -> {
                if (!moves) {
                    // Held: a soft bar across the middle instead of a travelling one.
                    drawRoundRect(tone.copy(alpha = 0.55f), Offset(w * 0.2f, 0f), Size(w * 0.6f, h), r)
                } else {
                    val seg = w * SWEEP_WIDTH
                    val t = (clock.seconds(Pace.Live) / SWEEP_S) % 1f
                    // From fully off the left edge to fully off the right.
                    val x = -seg + (w + seg) * t
                    val brush = Brush.horizontalGradient(listOf(Color.Transparent, tone, Color.Transparent), startX = 0f, endX = seg)
                    translate(x) { drawRect(brush, Offset.Zero, Size(seg, h)) }
                }
            }
            steps > 0 -> {
                val doneSteps = kotlin.math.round(progress!! * steps).toInt()
                val a = if (moves) 0.25f + 0.6f * clock.pulse(BREATH_S, pace = Pace.Calm) else 0.5f
                val seg = w / steps
                for (i in 0 until steps) {
                    val color = when {
                        i < doneSteps -> tone
                        // The item Claude is on, breathing.
                        i == doneSteps -> tone.copy(alpha = a)
                        else -> HN.ink.copy(alpha = 0.09f)
                    }
                    drawRoundRect(color, Offset(seg * i, 0f), Size(if (i < steps - 1) seg - gap else seg, h), r)
                }
            }
            else -> {
                val done = w * progress!!
                if (done > 0f) drawRoundRect(tone, Offset.Zero, Size(done, h), r)
                // The item Claude is on: the stretch after the done part, breathing.
                if (progress < 1f && model.total > 0) {
                    val seg = w / model.total
                    val a = if (moves) 0.25f + 0.6f * clock.pulse(BREATH_S, pace = Pace.Calm) else 0.5f
                    drawRoundRect(tone.copy(alpha = a), Offset(done + gap, 0f), Size((seg - gap).coerceAtLeast(h), h), r)
                }
            }
        }
    }
}

/** Whether [total] steps can each show as their own piece of a line [width] wide: two or more, each at least 3 gaps long. */
internal fun stepsFit(total: Int, width: Float, gap: Float): Boolean = total >= 2 && width / total >= gap * 3

private fun toneColor(t: BarTone): Color = when (t) {
    BarTone.Working -> HN.accent
    BarTone.NeedsYou -> HN.amber
    BarTone.Error -> HN.danger
}

@Composable
private fun sayText(s: Say): String = when (s.kind) {
    SayKind.Starting -> stringResource(Str.status_starting)
    SayKind.Sending -> stringResource(Str.status_sending)
    SayKind.Thinking -> stringResource(Str.status_thinking)
    SayKind.Writing -> stringResource(Str.status_writing)
    SayKind.Working -> stringResource(Str.status_working)
    SayKind.Retrying -> stringResource(Str.status_retrying, s.arg)
    SayKind.Reading -> stringResource(Str.status_reading, s.arg)
    SayKind.ReadingMany -> stringResource(Str.status_reading_many, s.n)
    SayKind.Searching -> stringResource(Str.status_searching, s.arg)
    SayKind.Editing -> stringResource(Str.status_editing, s.arg)
    SayKind.Creating -> stringResource(Str.status_creating, s.arg)
    SayKind.Running -> stringResource(Str.status_running, s.arg)
    SayKind.Fetching -> stringResource(Str.status_fetching, s.arg)
    SayKind.SearchingWeb -> stringResource(Str.status_searching_web, s.arg)
    SayKind.Agents -> pluralStringResource(Plural.status_agents, s.n, s.n)
    SayKind.Planning -> stringResource(Str.status_planning)
    SayKind.Tool -> stringResource(Str.status_tool, s.arg)
    SayKind.Workflow -> stringResource(Str.status_workflow, s.arg)
    SayKind.MainAndAgents -> pluralStringResource(Plural.status_main_agents, s.n, s.n)
    SayKind.MainWaiting -> stringResource(Str.status_main_waiting)
    SayKind.WaitingMonitors -> pluralStringResource(Plural.status_waiting_monitors, s.n, s.n)
    SayKind.Raw -> s.arg
    SayKind.WaitApprove -> stringResource(Str.status_wait_approve, s.arg)
    SayKind.WaitAnswer -> stringResource(Str.status_wait_answer)
    SayKind.WaitPlan -> stringResource(Str.status_wait_plan)
    SayKind.WaitYou -> stringResource(Str.status_wait_you)
    SayKind.WaitReply -> stringResource(Str.status_wait_reply)
    SayKind.Failed -> stringResource(Str.status_failed)
}

/**
 * The opened bar's agents ([rows]) and, under their heading, the to-dos: one list that scrolls as
 * one, since a list each couldn't share a small panel (the first took all of it, leaving the to-dos
 * out of reach). It follows the agents ([follow], a row to bring into view; 0 for none), not the
 * to-dos, whose tally stays in the row above: two things to follow in one list would pull it about.
 * [atTop]: the details are its first row: it opens on them, and follows only once something moves on.
 */
@Composable
private fun PanelList(todos: List<Todo>, follow: Int, modifier: Modifier = Modifier, atTop: Boolean = false, rows: LazyListScope.() -> Unit) {
    val list = rememberLazyListState()
    val opened = remember { follow }
    LaunchedEffect(follow) { if (follow > 0 && !(atTop && follow == opened)) list.animateScrollToItem(follow) }
    LazyColumn(
        modifier.fillMaxWidth().panelViewport(list),
        state = list,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        // The kit's card already holds it 12dp in.
        contentPadding = PaddingValues(start = 2.dp, end = 2.dp),
    ) {
        rows()
        if (todos.isNotEmpty()) {
            item(key = "todo-heading") { TodoHeading(todos) }
            todoRows(todos)
        }
    }
}

/**
 * What the terminal says above its box, as the first row of the opened bar's list (owner, 2026-11-03):
 * what it's doing whole, wrapped, then the turn's time and tokens, the step's time and how many
 * commands run at once. What isn't known has no row. Commands running in the background (the session
 * sheet's Agents tab) aren't here; a row of theirs would go last.
 */
private fun LazyListScope.detailRows(d: BarDetails) {
    if (!d.any) return
    item(key = "details") {
        val res = wordsNow()
        Column(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 2.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // A command is in the chat already, where a tap opens it (the owner, 2026-11-09): only words of another kind say something here.
            d.doing?.takeUnless { d.isCommand }?.let { HText(it, style = Type.small, color = HN.ink, modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) }
            d.turnMs?.let { DetailRow(stringResource(Str.status_detail_turn), spinnerDuration(it), durationSaid(res, it)) }
            d.tokens?.let { DetailRow(stringResource(Str.status_detail_tokens), stringResource(Str.status_tokens_figure, ccTokens(it)), tokensSaid(res, it)) }
            d.stepMs?.let { DetailRow(stringResource(Str.status_detail_step), spinnerDuration(it), durationSaid(res, it)) }
            if (d.atOnce > 0) {
                val n = pluralStringResource(Plural.status_detail_commands, d.atOnce, d.atOnce)
                DetailRow(stringResource(Str.status_detail_at_once), n, n)
            }
        }
    }
}

/** A fact in the opened bar: its name, its value on the right; TalkBack hears the two as one. */
@Composable
private fun DetailRow(name: String, value: String, said: String) {
    Row(
        Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "$name, $said" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HText(name, style = Type.small, color = HN.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        HText(value, style = Type.monoSmall, color = HN.inkDim, maxLines = 1)
    }
}

/**
 * The opened bar's list gets no sliver: with less room than a row and its gap it isn't drawn, and
 * the bar reads as folded until there's room (the chevron still folds and opens it).
 */
private fun Modifier.panelBody(): Modifier = layout { measurable, constraints ->
    if (constraints.maxHeight < StatusPanel.ONE_ROW.roundToPx()) layout(0, 0) {}
    else {
        val list = measurable.measure(constraints)
        layout(list.width, list.height) { list.place(0, 0) }
    }
}

/**
 * Keeps the bar to its share of the room above the prompt box ([statusPanelMaxPx]). For a child of
 * weight in the box's column: all that column's other children are measured first, so what this
 * sees is what they left, keyboard and a grown box already taken off. [columnTop]: the padding at
 * the top of that column; [headerPx]: how tall the session's header is.
 */
internal fun Modifier.statusPanelRoom(columnTop: Dp, headerPx: () -> Int): Modifier = layout { measurable, constraints ->
    val max = statusPanelMaxPx(constraints.maxHeight, headerPx(), columnTop.roundToPx(), StatusPanel.FOLDED.roundToPx(), StatusPanel.ONE_ROW.roundToPx())
    if (max == 0) layout(0, 0) {}
    else {
        val bar = measurable.measure(constraints.copy(minHeight = 0, maxHeight = max))
        layout(bar.width, bar.height) { bar.place(0, 0) }
    }
}

/** The heights the bar's room is reckoned in. */
private object StatusPanel {
    /** The folded bar: its 48dp row, the 3dp line and the 10dp under it, and the 10dp between the card and what's below. */
    val FOLDED = 71.dp
    /** One row of the list whichever it is (an agent's is 44dp, a to-do's 30dp), and the 8dp under it. */
    val ONE_ROW = 52.dp
}

/**
 * One of a running workflow's agents inside the opened bar: a turning planet while it runs (amber
 * while it asks), a tick once done, a cross when it failed, a ring when stopped; its label, and its
 * state in a word, or what it does now while it runs. No tap through to an agent yet (LATER L95);
 * its card in the chat opens it.
 */
@Composable
private fun WorkflowAgentRow(a: AgentView) {
    val state = when (a.state) {
        AgentState.Running -> a.activity?.takeIf { it.isNotBlank() } ?: stringResource(Str.status_agent_running)
        AgentState.Done -> stringResource(Str.status_agent_done)
        AgentState.Failed -> stringResource(Str.agent_failed_short)
        AgentState.Stopped -> stringResource(Str.tool_stopped)
    }
    val said = if (a.running && a.activity != null) stringResource(Str.status_agent_said_doing, a.label, a.activity)
    else stringResource(Str.status_agent_said, a.label, state)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 30.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (a.running) HN.accent.copy(alpha = 0.07f) else HN.bg.copy(alpha = 0f))
            .clearAndSetSemantics { contentDescription = said }
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
            when (a.state) {
                AgentState.Running -> Planet(if (a.asking) Activity.Alert else Activity.Live)
                AgentState.Done -> Icon(Glyph.Check, size = 13.dp, color = HN.accentDim, stroke = 1.6.dp)
                AgentState.Failed -> Icon(Glyph.Cross, size = 9.dp, color = HN.danger)
                AgentState.Stopped -> Canvas(Modifier.size(9.dp)) { drawCircle(HN.inkGhost, radius = size.minDimension / 2 - 0.5.dp.toPx(), style = Stroke(1.dp.toPx())) }
            }
        }
        Spacer(Modifier.width(10.dp))
        HText(a.label, style = Type.monoSmall, color = if (a.running) HN.ink else HN.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        HText(
            state, style = Type.monoSmall,
            color = when {
                a.asking -> HN.amber
                a.state == AgentState.Done -> HN.accentDim
                a.state == AgentState.Failed -> HN.danger.copy(alpha = 0.85f)
                else -> HN.inkDim
            },
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
        )
    }
}

/** The folded bar's to-do tally, `TO-DO 7/10`: labelled, so it never reads as a count of agents. */
@Composable
private fun TodoTally(done: Int, total: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        HText(stringResource(Str.status_todo_label).uppercase(), style = Type.label, color = HN.accentDim, maxLines = 1)
        Spacer(Modifier.width(5.dp))
        HText("$done/$total", style = Type.monoSmall, color = HN.inkMuted, maxLines = 1)
    }
}

/** The to-dos' heading in the opened bar, under the agents: `TO-DO 7/10`. TalkBack hears a heading. */
@Composable
private fun TodoHeading(todos: List<Todo>) {
    val done = todos.count { it.status == TodoStatus.Done }
    val said = stringResource(Str.status_todo_heading_said, done, todos.size)
    Row(
        Modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = said; heading() }
            // In the list, which gives 14dp at the sides and 2dp between rows.
            .padding(start = 6.dp, top = 12.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TodoTally(done, todos.size)
    }
}

/**
 * The main agent, first of the rows the opened bar lists as Claude Code's footer does (owner,
 * 2026-10-30), with what it does and the turn's time: turning while it works, amber when it needs
 * you, still while it waits on its agents. A row per agent follows, oldest first.
 */
@Composable
private fun MainRow(model: BarModel, turnMs: Long) {
    val res = wordsNow()
    val doing = sayText(model.main)
    val name = stringResource(Str.status_main)
    val said = listOf(name, doing, durationSaid(res, turnMs)).joinToString(", ")
    val activity = when {
        model.tone == BarTone.NeedsYou -> Activity.Alert
        model.tone == BarTone.Working && model.main.kind != SayKind.MainWaiting -> Activity.Live
        else -> Activity.Rest
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clearAndSetSemantics { contentDescription = said }
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) { Planet(activity) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HText(name, style = Type.monoSmall, color = HN.ink, maxLines = 1, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                HText(ccDuration(turnMs), style = Type.monoSmall, color = HN.inkDim, maxLines = 1)
            }
            HText(
                doing, style = Type.small, color = if (model.tone == BarTone.NeedsYou) HN.amber else HN.inkMuted,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        // As wide as the agents' chevron, so the times line up.
        Spacer(Modifier.width(16.dp))
    }
}

/**
 * One agent at work: what it's for in mono, on a line of its own so the words fit; under it what it
 * does now in words, or its kind before its first step, and on the right how long it has run and its
 * tokens as Claude Code writes them (`4m12s · ↓ 81.2k tokens`). Amber while it asks. A tap opens its screen.
 */
@Composable
private fun BarAgentRow(a: BarAgent, now: Long, onOpen: () -> Unit) {
    val res = wordsNow()
    val ms = (now - a.startedAt).coerceAtLeast(0)
    val doing = when {
        a.asking -> stringResource(Str.status_wait_you)
        else -> a.doing?.let { sayText(it) } ?: a.kind
    }
    val figures = listOfNotNull(ccDuration(ms), a.tokens?.let { stringResource(Str.status_tokens_figure, ccTokens(it)) }).joinToString(" · ")
    val said = listOfNotNull(a.title, a.kind, a.doing?.let { sayText(it) }, if (a.asking) doing else null, durationSaid(res, ms), a.tokens?.let { tokensSaid(res, it) })
        .joinToString(", ")
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (a.asking) HN.amber.copy(alpha = 0.07f) else HN.accent.copy(alpha = 0.05f))
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClickLabel = stringResource(Str.session_sheet_open_agent), onClick = onOpen)
            .semantics(mergeDescendants = true) { contentDescription = said }
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) { Planet(if (a.asking) Activity.Alert else Activity.Live) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            HText(a.title, style = Type.monoSmall, color = HN.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                HText(doing.orEmpty(), style = Type.small, color = if (a.asking) HN.amber else HN.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                HText(figures, style = Type.monoSmall, color = HN.inkDim, maxLines = 1)
            }
        }
        Spacer(Modifier.width(6.dp))
        Icon(Glyph.Chevron, size = 10.dp, color = HN.inkDim)
    }
}

/** How long, for TalkBack: "42 seconds", "4 minutes", "1 hour 12 minutes". */
internal fun durationSaid(res: Strings, ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0).toInt()
    return if (s < 60) res.getQuantityString(Plural.status_seconds_said, s, s)
    else spokenHours(res, ms)
}

/** Tokens, for TalkBack: "980 tokens", "81 thousand tokens", "1.2 million tokens". */
internal fun tokensSaid(res: Strings, n: Long): String {
    val t = spokenTokens(n)
    return when (t.scale) {
        TokenScale.Units -> res.getQuantityString(Plural.status_tokens_said_units, t.count, t.count)
        TokenScale.Thousands -> res.getString(Str.status_tokens_said_thousands, t.figure)
        TokenScale.Millions -> res.getString(Str.status_tokens_said_millions, t.figure)
    }
}
