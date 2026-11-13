// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.session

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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.ui.components.Activity
import com.prudnikweb.hypernova.data.AgentState
import com.prudnikweb.hypernova.data.AgentView
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.data.ChatRepo
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.ui.fx.LocalAmbient
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.ui.fx.Pace
import com.prudnikweb.hypernova.ui.components.Planet
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.data.Todo
import com.prudnikweb.hypernova.data.TodoStatus
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.data.WorkflowView
import com.prudnikweb.hypernova.ui.components.agentName
import com.prudnikweb.hypernova.data.spokenHours
import com.prudnikweb.hypernova.ui.platform.windowHeightDp
import com.prudnikweb.hypernova.ui.platform.wordsNow

// ─── State ──────────────────────────────────────────────────────────────────

@Stable
internal class StatusBarState(
    val model: BarModel?,
    val todos: List<Todo>,
    val open: Boolean,
    val onToggle: () -> Unit,
    val away: String? = null,
    val workflow: WorkflowView? = null,
    val agents: List<BarAgent> = emptyList(),
) {
    val visible: Boolean get() = model != null
}

/** The sessions whose panel is open, for the whole process (not saved: a restart starts folded). */
private val openPanels = mutableStateMapOf<String, Boolean>()

@Composable
internal fun rememberStatusBar(
    hub: Hub,
    session: Session,
    items: List<Item>,
    sending: Boolean,
    away: String? = null,
    todosOf: suspend (String) -> Result<List<Todo>> = ChatRepo::todos,
): StatusBarState {
    val todos = rememberTodos(session.id, items, todosOf)
    val pending = items.lastOrNull { it is Item.Approval && it.resolved == null } as Item.Approval?
    val input = BarInput(
        phase = session.phase,
        state = session.state,
        activity = session.activity,
        sending = sending,
        agentsRunning = session.agentsRunning,
        pending = pending,
        todos = todos,
        trailingReads = trailingReads(items),
        workflow = runningWorkflow(items),
        stoppable = session.term != null || session.origin == "hypernova",
        agents = barAgents(hub.agents(session.id), askingAgents(items)),
        monitorsRunning = session.monitorsRunning,
        reply = if (pending == null && session.menu == null) session.questionText else null,
    )
    val raw = statusBar(input)
    val isError = raw?.tone == BarTone.Error

    // The red panel folds by itself after ERROR_SHOW_MS unless a tap keeps it.
    var kept by remember(session.id) { mutableStateOf(false) }
    var expired by remember(session.id) { mutableStateOf(false) }
    LaunchedEffect(session.id, isError, kept) {
        if (!isError) {
            kept = false
            expired = false
        } else if (!kept) {
            expired = false
            delay(ERROR_SHOW_MS)
            expired = true
        }
    }
    val model = if (isError && errorFolded(expired, kept)) null else raw

    // Open or folded, per session; leaving the chat folds it unless the screen is only being rebuilt.
    val id = session.id
    val recreating = SharedUi.platform.device.recreating()
    val recreatingNow by rememberUpdatedState(recreating)
    DisposableEffect(id) {
        onDispose { if (!recreatingNow()) openPanels.remove(id) }
    }
    val open = openPanels[id] == true
    val errorNow by rememberUpdatedState(isError)
    val onToggle: () -> Unit = remember(id) {
        {
            if (openPanels[id] == true) openPanels.remove(id) else openPanels[id] = true
            if (errorNow) kept = !kept
        }
    }
    return StatusBarState(model, todos, open, onToggle, away, input.workflow, input.agents)
}

// ─── The panel ──────────────────────────────────────────────────────────────

@Composable
internal fun ChatStatusBar(hub: Hub, session: Session, bar: StatusBarState, modifier: Modifier = Modifier) {
    val held = remember { arrayOfNulls<BarModel>(1) }
    if (bar.model != null) held[0] = bar.model
    val shownModel = bar.model ?: held[0]
    val visible = bar.model != null
    // The moment the panel appeared is the moment it is on screen: taken in an effect once the composition that shows it has been applied,
    // not while composing (a slow first composition must not count). Each appearance gets a fresh holder; while leaving, the last one stays.
    val appearance = remember(visible) { if (visible) mutableStateOf<Long?>(null) else null }
    val heldAppearance = remember { arrayOfNulls<MutableState<Long?>>(1) }
    if (appearance != null) heldAppearance[0] = appearance
    LaunchedEffect(appearance) { appearance?.value = System.currentTimeMillis() }
    val appearedAt = heldAppearance[0]?.value

    // Stop: one interrupt, then "Stopping…" until the turn stops working or 3 seconds pass.
    var stopping by remember(session.id) { mutableStateOf(false) }
    val working = bar.model?.tone == BarTone.Working
    LaunchedEffect(stopping, working) {
        if (stopping) {
            if (!working) stopping = false
            else {
                delay(STOPPING_MS)
                stopping = false
            }
        }
    }
    val onStop: () -> Unit = {
        if (!stopping) {
            stopping = true
            hub.interrupt(session.id)
        }
    }

    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(Motion.DIALOG)) + expandVertically(tween(Motion.REVEAL, easing = Motion.Expo)),
        exit = fadeOut(tween(Motion.DIALOG)) + shrinkVertically(tween(Motion.DIALOG, easing = Motion.Expo)),
    ) {
        val m = shownModel ?: return@AnimatedVisibility
        val board = hub.agents(session.id)
        val monitorsSince = board.shells.values.filter { it.running && it.monitor }.minOfOrNull { it.startedAt }
        Column {
            PanelCard(
                session = session,
                bar = bar,
                m = m,
                fallbackStart = monitorsSince ?: appearedAt,
                stopping = stopping,
                onStop = onStop,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.height(10.dp))
        }
    }
}

private const val STOPPING_MS = 3_000L
private val SLIVER = 52.dp

@Composable
private fun PanelCard(
    session: Session,
    bar: StatusBarState,
    m: BarModel,
    fallbackStart: Long?,
    stopping: Boolean,
    onStop: () -> Unit,
    modifier: Modifier,
) {
    val res = wordsNow()
    val away = bar.away
    // "Now" is taken when the ticking starts (in the effect, once the card is on screen), not while composing. Until then the card uses the
    // moment it was composed, and an unknown appearance counts as now, so the first frame reads 0:00.
    val composedAt = remember { System.currentTimeMillis() }
    var tickedAt by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(away) {
        tickedAt = System.currentTimeMillis()
        if (away == null) {
            while (true) {
                delay(1_000)
                tickedAt = System.currentTimeMillis()
            }
        }
    }
    val now = tickedAt ?: composedAt
    val since = fallbackStart?.coerceAtMost(now) ?: now

    val target = when {
        away != null -> HN.inkDim
        m.tone == BarTone.Working -> HN.accent
        m.tone == BarTone.NeedsYou -> HN.amber
        else -> HN.danger
    }
    val tone by animateColorAsState(target, tween(300), label = "tone")

    val said = away ?: res.say(m.say)
    val turnMs = barClockMs(session.turnStartedAt, session.turn, bar.agents, since, now)
    val details = barDetails(session.activity, session.turnStartedAt, session.turn, now)
    val run = if (m.hasWorkflow) bar.workflow else null
    val timeShown: String
    val timeSaid: String
    if (run != null) {
        val runMs = (now - run.startedAt).coerceAtLeast(0L)
        val tokens = workflowTokens(run)
        timeShown = ccDuration(runMs) + (tokens?.let { " · " + res.getString(Str.status_tokens_short, ccTokens(it)) } ?: "")
        timeSaid = res.getString(Str.status_run_said, durationSaid(res, runMs)) + (tokens?.let { ", " + tokensSaid(res, it) } ?: "")
    } else {
        timeShown = clockText(turnMs)
        timeSaid = timeShown
    }
    val wfAgents = bar.workflow?.let { w -> w.phases.flatMap { it.agents } + w.loose } ?: emptyList()
    val listsAgents = m.hasWorkflow && wfAgents.isNotEmpty()
    val listsMain = m.hasAgents
    val hinted = m.hasTodos || listsAgents || listsMain
    val question = if (m.say.kind == SayKind.WaitReply && away == null && m.say.arg.isNotBlank()) m.say.arg else null
    val expandable = hinted || (m.tone == BarTone.Working && details.any) || question != null
    val open = bar.open

    // The spoken sentence.
    val saidAloud = when {
        away == null && m.say.kind == SayKind.MainAndAgents ->
            res.getQuantityString(Plural.status_main_agents_said, m.say.n, m.say.n)
        question != null -> res.getString(Str.status_wait_reply_said, question)
        else -> said
    }
    val spoken = when {
        m.hasWorkflow && away == null && m.say.kind == SayKind.Workflow ->
            res.getString(Str.status_desc_workflow_only, m.workflow, m.done, m.total, timeSaid)
        m.hasWorkflow -> res.getString(Str.status_desc_workflow, said, m.workflow, m.done, m.total, timeSaid)
        m.hasTodos -> res.getString(Str.status_desc_todos, saidAloud, m.done, m.total, timeSaid)
        else -> res.getString(Str.status_desc_plain, saidAloud, timeSaid)
    }
    val clickLabel = res.getString(
        when {
            listsAgents -> if (open) Str.status_fold_agents else Str.status_expand_agents
            listsMain -> if (open) Str.status_fold_main else Str.status_expand_main
            question != null -> if (open) Str.status_fold_question else Str.status_expand_question
            bar.todos.isEmpty() && m.tone == BarTone.Working -> if (open) Str.status_fold_details else Str.status_expand_details
            else -> if (open) Str.status_fold else Str.status_expand
        },
    )

    Card(
        modifier
            .fillMaxWidth()
            .animateContentSize(tween(Motion.DIALOG, easing = Motion.Expo)),
    ) {
        HeadRow(
            m = m,
            tone = tone,
            said = said,
            timeShown = timeShown,
            spoken = spoken,
            stateWords = if (expandable) res.getString(if (open) Str.status_open else Str.status_folded) else null,
            clickLabel = clickLabel,
            tappable = expandable || m.tone == BarTone.Error,
            chevron = hinted || (open && expandable),
            open = open,
            onToggle = bar.onToggle,
            showStop = m.canStop && away == null,
            stopping = stopping,
            stopDesc = if (stopping) res.getString(Str.status_stopping) else res.getString(Str.status_stop_desc, agentName(session.codex)),
            onStop = onStop,
        )
        if (question != null && !open) QuestionRow(question, maxLines = 2)
        if (open) {
            val body = Modifier.weight(1f, fill = false)
            when {
                question != null -> NoSliver(body) { QuestionBody(question, bar.todos) }
                listsAgents -> NoSliver(body) {
                    val a = wfAgents.indexOfFirst { it.running }
                    val follow = if (a > 1) a - 1 + (if (details.any) 1 else 0) else 0
                    PanelList(bar.todos, follow, atTop = details.any) {
                        if (details.any) item(key = "details") { DetailsRow(details, res) }
                        items(wfAgents, key = { it.id }) { WorkflowAgentRow(it, res) }
                    }
                }
                listsMain -> NoSliver(body) {
                    val n = bar.agents.size
                    val follow = if (n > 3) n - 1 + (if (details.any) 1 else 0) else 0
                    PanelList(bar.todos, follow, atTop = details.any) {
                        if (details.any) item(key = "details") { DetailsRow(details, res) }
                        item(key = "main") { MainRow(m, turnMs, res) }
                        items(bar.agents, key = { it.id }) { AgentRow(session.id, it, now, res) }
                    }
                }
                expandable && !details.any -> NoSliver(body) { TodoChecklist(bar.todos) }
                expandable -> NoSliver(body) {
                    val t = bar.todos.indexOfFirst { it.status == TodoStatus.Active }
                    PanelList(bar.todos, if (t > 1) t + 1 else 0, atTop = true) {
                        item(key = "details") { DetailsRow(details, res) }
                    }
                }
            }
        }
        ProgressLine(m, tone, frozen = away != null)
    }
}

// ─── The head row ───────────────────────────────────────────────────────────

private val HEAD_RISE = 12.dp

@Composable
private fun HeadRow(
    m: BarModel,
    tone: Color,
    said: String,
    timeShown: String,
    spoken: String,
    stateWords: String?,
    clickLabel: String,
    tappable: Boolean,
    chevron: Boolean,
    open: Boolean,
    onToggle: () -> Unit,
    showStop: Boolean,
    stopping: Boolean,
    stopDesc: String,
    onStop: () -> Unit,
) {
    val res = wordsNow()
    Row(
        Modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val p = measurable.measure(constraints)
                val rise = HEAD_RISE.roundToPx()
                layout(p.width, (p.height - rise).coerceAtLeast(0)) { p.place(0, -rise) }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tap = if (tappable) {
            Modifier.clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = clickLabel,
                onClick = onToggle,
            )
        } else Modifier
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .then(tap)
                .semantics(mergeDescendants = true) {
                    contentDescription = spoken
                    if (stateWords != null) stateDescription = stateWords
                    if (m.tone != BarTone.Working) liveRegion = LiveRegionMode.Polite
                }
                .padding(start = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(7.dp).background(tone))
            Spacer(Modifier.width(10.dp))
            HText(said, Modifier.weight(1f, fill = false), style = Type.small, color = HN.ink, maxLines = 1)
            if (m.hasTodos) {
                Spacer(Modifier.width(10.dp))
                TodoTally(m.done, m.total)
            } else if (m.counted) {
                Spacer(Modifier.width(10.dp))
                HText("${m.done}/${m.total}", style = Type.monoSmall, color = HN.inkMuted, maxLines = 1)
            }
            Spacer(Modifier.width(10.dp))
            HText(timeShown, style = Type.monoSmall, color = HN.inkDim, maxLines = 1)
            if (chevron) {
                Spacer(Modifier.width(8.dp))
                Icon(Glyph.Chevron, Modifier.rotate(if (open) 90f else -90f), size = 12.dp, color = HN.inkDim)
            }
        }
        if (showStop) {
            Button(
                text = res.getString(if (stopping) Str.status_stopping else Str.status_stop),
                onClick = onStop,
                modifier = Modifier
                    .padding(start = 6.dp)
                    .height(30.dp)
                    .semantics { contentDescription = stopDesc },
                kind = ButtonKind.Quiet,
                enabled = !stopping,
            )
        } else {
            Spacer(Modifier.width(8.dp))
        }
    }
}

@Composable
private fun TodoTally(done: Int, total: Int) {
    val res = wordsNow()
    Row(verticalAlignment = Alignment.CenterVertically) {
        HText(res.getString(Str.status_todo_label).uppercase(res.locale), style = Type.label, color = HN.accentDim, maxLines = 1)
        Spacer(Modifier.width(5.dp))
        HText("$done/$total", style = Type.monoSmall, color = HN.inkMuted, maxLines = 1)
    }
}

// ─── The question ───────────────────────────────────────────────────────────

@Composable
private fun QuestionRow(question: String, maxLines: Int, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth()) {
        Spacer(Modifier.width(19.dp))
        Column(Modifier.weight(1f)) {
            HText(
                question,
                Modifier.fillMaxWidth().clearAndSetSemantics { testTag = REPLY_TAG },
                style = Type.small,
                color = HN.ink,
                maxLines = maxLines,
            )
            Spacer(Modifier.height(8.dp))
        }
        Spacer(Modifier.width(8.dp))
    }
}

@Composable
private fun QuestionBody(question: String, todos: List<Todo>) {
    // The question first, taking its room without filling it; the checklist takes what's left.
    Layout(
        content = {
            QuestionRow(question, Int.MAX_VALUE, Modifier.verticalScroll(rememberScrollState()))
            if (todos.isNotEmpty()) TodoChecklist(todos) else Box(Modifier)
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0)
        val first = measurables[0].measure(loose)
        val left = if (loose.hasBoundedHeight) (loose.maxHeight - first.height).coerceAtLeast(0) else loose.maxHeight
        val second = measurables[1].measure(loose.copy(maxHeight = left))
        val w = maxOf(first.width, second.width).coerceIn(constraints.minWidth, constraints.maxWidth)
        val h = (first.height + second.height).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(w, h) {
            first.place(0, 0)
            second.place(0, first.height)
        }
    }
}

// ─── The opened body ────────────────────────────────────────────────────────

/** A body that never shows as a sliver: with less than 52 dp of room it takes no space and draws nothing. */
@Composable
private fun NoSliver(modifier: Modifier, content: @Composable () -> Unit) {
    val window = windowHeightDp().dp
    BoxWithConstraints(modifier) {
        val room = if (constraints.hasBoundedHeight) maxHeight else window
        if (room >= SLIVER) {
            Box(Modifier.heightIn(max = room)) { content() }
        }
    }
}

@Composable
private fun PanelList(
    todos: List<Todo>,
    follow: Int,
    atTop: Boolean,
    rows: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    val state = rememberLazyListState()
    val openedWith = remember { follow }
    LaunchedEffect(follow) {
        if (follow > 0 && !(atTop && follow == openedWith)) state.animateScrollToItem(follow)
    }
    LazyColumn(
        Modifier.fillMaxWidth().panelViewport(state),
        state = state,
        contentPadding = PaddingValues(start = 2.dp, end = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        rows()
        if (todos.isNotEmpty()) {
            item(key = "todo-heading") { TodoHeading(todos) }
            todoRows(todos)
        }
    }
}

@Composable
private fun TodoHeading(todos: List<Todo>) {
    val res = wordsNow()
    val done = todos.count { it.status == TodoStatus.Done }
    val said = res.getString(Str.status_todo_heading_said, done, todos.size)
    Row(
        Modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                heading()
                contentDescription = said
            }
            .padding(start = 6.dp, top = 12.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { TodoTally(done, todos.size) }
}

@Composable
private fun DetailsRow(d: BarDetails, res: Strings) {
    if (!d.any) return
    Column(
        Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 2.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (d.doing != null && !d.isCommand) {
            HText(d.doing, Modifier.fillMaxWidth().padding(bottom = 4.dp), style = Type.small, color = HN.ink)
        }
        d.turnMs?.let { FactLine(res.getString(Str.status_detail_turn), spinnerDuration(it), durationSaid(res, it)) }
        d.tokens?.let {
            FactLine(res.getString(Str.status_detail_tokens), res.getString(Str.status_tokens_figure, ccTokens(it)), tokensSaid(res, it))
        }
        d.stepMs?.let { FactLine(res.getString(Str.status_detail_step), spinnerDuration(it), durationSaid(res, it)) }
        if (d.atOnce > 0) {
            val c = res.getQuantityString(Plural.status_detail_commands, d.atOnce, d.atOnce)
            FactLine(res.getString(Str.status_detail_at_once), c, c)
        }
    }
}

@Composable
private fun FactLine(name: String, value: String, said: String) {
    Row(
        Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "$name, $said" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HText(name, Modifier.weight(1f), style = Type.small, color = HN.inkMuted, maxLines = 1)
        Spacer(Modifier.width(10.dp))
        HText(value, style = Type.monoSmall, color = HN.inkDim, maxLines = 1)
    }
}

private val ROW_SHAPE = RoundedCornerShape(8.dp)

@Composable
private fun WorkflowAgentRow(a: AgentView, res: Strings) {
    val stateWord = when (a.state) {
        AgentState.Running -> a.activity?.takeIf { it.isNotBlank() } ?: res.getString(Str.status_agent_running)
        AgentState.Done -> res.getString(Str.status_agent_done)
        AgentState.Failed -> res.getString(Str.agent_failed_short)
        AgentState.Stopped -> res.getString(Str.tool_stopped)
    }
    val sentence = if (a.running && !a.activity.isNullOrBlank()) res.getString(Str.status_agent_said_doing, a.label, a.activity)
    else res.getString(Str.status_agent_said, a.label, stateWord)
    val stateColor = when {
        a.asking -> HN.amber
        a.state == AgentState.Done -> HN.accentDim
        a.state == AgentState.Failed -> HN.danger.copy(alpha = 0.85f)
        else -> HN.inkDim
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 30.dp)
            .clip(ROW_SHAPE)
            .background(if (a.running) HN.accent.copy(alpha = 0.07f) else Color.Transparent)
            .clearAndSetSemantics { contentDescription = sentence }
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
            when (a.state) {
                AgentState.Running -> Planet(if (a.asking) Activity.Alert else Activity.Live)
                AgentState.Done -> Icon(Glyph.Check, size = 13.dp, color = HN.accentDim, stroke = 1.6.dp)
                AgentState.Failed -> Icon(Glyph.Cross, size = 9.dp, color = HN.danger)
                AgentState.Stopped -> Canvas(Modifier.size(9.dp)) {
                    val w = 1.dp.toPx()
                    drawCircle(HN.inkGhost, radius = size.minDimension / 2f - w / 2f, style = Stroke(w))
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        HText(a.label, Modifier.weight(1f), style = Type.monoSmall, color = if (a.running) HN.ink else HN.inkMuted, maxLines = 1)
        Spacer(Modifier.width(10.dp))
        HText(stateWord, style = Type.monoSmall, color = stateColor, maxLines = 1)
    }
}

@Composable
private fun MainRow(m: BarModel, turnMs: Long, res: Strings) {
    val words = res.say(m.main)
    val sentence = listOf(res.getString(Str.status_main), words, durationSaid(res, turnMs)).joinToString(", ")
    val activity = when {
        m.tone == BarTone.NeedsYou -> Activity.Alert
        m.tone == BarTone.Working && m.main.kind != SayKind.MainWaiting -> Activity.Live
        else -> Activity.Rest
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clearAndSetSemantics { contentDescription = sentence }
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) { Planet(activity) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HText(res.getString(Str.status_main), Modifier.weight(1f), style = Type.monoSmall, color = HN.ink, maxLines = 1)
                Spacer(Modifier.width(8.dp))
                HText(ccDuration(turnMs), style = Type.monoSmall, color = HN.inkDim, maxLines = 1)
            }
            HText(words, style = Type.small, color = if (m.tone == BarTone.NeedsYou) HN.amber else HN.inkMuted, maxLines = 1)
        }
        Spacer(Modifier.width(16.dp))
    }
}

@Composable
private fun AgentRow(sessionId: String, a: BarAgent, now: Long, res: Strings) {
    val opener = LocalOpener.current
    val ranMs = (now - a.startedAt).coerceAtLeast(0L)
    val doingWords = a.doing?.let { res.say(it) }
    val waiting = res.getString(Str.status_wait_you)
    val sentence = listOfNotNull(
        a.title, a.kind, doingWords, if (a.asking) waiting else null, durationSaid(res, ranMs), a.tokens?.let { tokensSaid(res, it) },
    ).joinToString(", ")
    val what = if (a.asking) waiting else doingWords ?: a.kind
    val figures = ccDuration(ranMs) + (a.tokens?.let { " · " + res.getString(Str.status_tokens_figure, ccTokens(it)) } ?: "")
    val openLabel = res.getString(Str.session_sheet_open_agent)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(ROW_SHAPE)
            .background(if (a.asking) HN.amber.copy(alpha = 0.07f) else HN.accent.copy(alpha = 0.05f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = openLabel,
            ) { opener.agent(sessionId, a.id) }
            .semantics(mergeDescendants = true) { contentDescription = sentence }
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
            Planet(if (a.asking) Activity.Alert else Activity.Live)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            HText(a.title, style = Type.monoSmall, color = HN.ink, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (what != null) {
                    HText(what, Modifier.weight(1f), style = Type.small, color = if (a.asking) HN.amber else HN.inkMuted, maxLines = 1)
                } else {
                    Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.width(8.dp))
                HText(figures, style = Type.monoSmall, color = HN.inkDim, maxLines = 1)
            }
        }
        Spacer(Modifier.width(6.dp))
        Icon(Glyph.Chevron, size = 10.dp, color = HN.inkDim)
    }
}

// ─── The progress line ──────────────────────────────────────────────────────

private val STEP_GAP = 1.5.dp
private const val HIGHLIGHT_PERIOD_S = 1.7f
private const val BREATH_PERIOD_S = 1.6f

/** Whether [total] steps can each show as their own piece of a line [width] wide. */
internal fun stepsFit(total: Int, width: Float, gap: Float): Boolean =
    total >= 2 && width / total >= 3f * gap

@Composable
private fun ProgressLine(m: BarModel, tone: Color, frozen: Boolean) {
    val prefs = LocalMotion.current
    val clock = LocalAmbient.current
    val moves = m.tone == BarTone.Working && !frozen && !prefs.reduced && !prefs.powerSave
    val still = frozen || m.tone != BarTone.Working
    val p = m.progress
    val total = m.total
    Canvas(
        Modifier
            .fillMaxWidth()
            .padding(start = 2.dp, end = 2.dp, top = 2.dp)
            .height(3.dp)
            .clearAndSetSemantics {},
    ) {
        val w = size.width
        val h = size.height
        val gap = STEP_GAP.toPx()
        val r = CornerRadius(h / 2f, h / 2f)
        val track = HN.ink.copy(alpha = 0.09f)
        val steps = p != null && !still && stepsFit(total, w, gap)
        fun breath(): Float = if (moves) 0.25f + 0.6f * clock.pulse(BREATH_PERIOD_S, pace = Pace.Calm) else 0.5f
        fun piece(x: Float, len: Float, c: Color) = drawRoundRect(c, Offset(x, 0f), Size(len, h), r)

        if (!steps) piece(0f, w, track)
        when {
            still -> piece(0f, w, tone.copy(alpha = 0.75f))
            p == null -> if (moves) highlight(clock.seconds(Pace.Live), w, h, tone) else piece(0.2f * w, 0.6f * w, tone.copy(alpha = 0.55f))
            steps -> {
                val share = w / total
                val done = Math.round(p * total)
                for (k in 0 until total) {
                    val len = if (k == total - 1) share else share - gap
                    val c = when {
                        k < done -> tone
                        k == done -> tone.copy(alpha = breath())
                        else -> track
                    }
                    piece(k * share, len, c)
                }
            }
            else -> {
                val doneW = p * w
                if (doneW > 0f) piece(0f, doneW, tone)
                if (p < 1f && total > 0) {
                    val start = doneW + gap
                    val len = (w / total - gap).coerceAtLeast(h)
                    piece(start, len, tone.copy(alpha = breath()))
                }
            }
        }
    }
}

private fun DrawScope.highlight(seconds: Float, w: Float, h: Float, tone: Color) {
    val len = 0.3f * w
    val t = (seconds % HIGHLIGHT_PERIOD_S) / HIGHLIGHT_PERIOD_S
    val x = -len + t * (w + len)
    drawRect(
        Brush.horizontalGradient(listOf(Color.Transparent, tone, Color.Transparent), startX = x, endX = x + len),
        topLeft = Offset(x, 0f),
        size = Size(len, h),
    )
}

// ─── Room ───────────────────────────────────────────────────────────────────

private val FOLDED_PANEL = 71.dp
private val ONE_ROW = 52.dp

internal fun Modifier.statusPanelRoom(columnTop: Dp, headerPx: () -> Int): Modifier = this.layout { measurable, constraints ->
    if (!constraints.hasBoundedHeight) {
        val p = measurable.measure(constraints.copy(minHeight = 0))
        return@layout layout(p.width, p.height) { p.place(0, 0) }
    }
    val cap = statusPanelMaxPx(constraints.maxHeight, headerPx(), columnTop.roundToPx(), FOLDED_PANEL.roundToPx(), ONE_ROW.roundToPx())
    if (cap <= 0) {
        layout(0, 0) {}
    } else {
        val p = measurable.measure(constraints.copy(minHeight = 0, maxHeight = cap))
        layout(p.width, p.height) { p.place(0, 0) }
    }
}

/** The test tag on the question's lines in the panel (they are silent to screen readers, so tests find them by this). */
const val REPLY_TAG = "status-reply"

// ─── Words ──────────────────────────────────────────────────────────────────

private fun Strings.say(s: Say): String = when (s.kind) {
    SayKind.Starting -> getString(Str.status_starting)
    SayKind.Sending -> getString(Str.status_sending)
    SayKind.Thinking -> getString(Str.status_thinking)
    SayKind.Writing -> getString(Str.status_writing)
    SayKind.Working -> getString(Str.status_working)
    SayKind.Planning -> getString(Str.status_planning)
    SayKind.MainWaiting -> getString(Str.status_main_waiting)
    SayKind.WaitAnswer -> getString(Str.status_wait_answer)
    SayKind.WaitPlan -> getString(Str.status_wait_plan)
    SayKind.WaitYou -> getString(Str.status_wait_you)
    SayKind.WaitReply -> getString(Str.status_wait_reply)
    SayKind.Failed -> getString(Str.status_failed)
    SayKind.Retrying -> getString(Str.status_retrying, s.arg)
    SayKind.Reading -> getString(Str.status_reading, s.arg)
    SayKind.Searching -> getString(Str.status_searching, s.arg)
    SayKind.Editing -> getString(Str.status_editing, s.arg)
    SayKind.Creating -> getString(Str.status_creating, s.arg)
    SayKind.Running -> getString(Str.status_running, s.arg)
    SayKind.Fetching -> getString(Str.status_fetching, s.arg)
    SayKind.SearchingWeb -> getString(Str.status_searching_web, s.arg)
    SayKind.Tool -> getString(Str.status_tool, s.arg)
    SayKind.Workflow -> getString(Str.status_workflow, s.arg)
    SayKind.WaitApprove -> getString(Str.status_wait_approve, s.arg)
    SayKind.ReadingMany -> getString(Str.status_reading_many, s.n)
    SayKind.Agents -> getQuantityString(Plural.status_agents, s.n, s.n)
    SayKind.MainAndAgents -> getQuantityString(Plural.status_main_agents, s.n, s.n)
    SayKind.WaitingMonitors -> getQuantityString(Plural.status_waiting_monitors, s.n, s.n)
    SayKind.Raw -> s.arg
}

internal fun durationSaid(res: Strings, ms: Long): String {
    val t = ms.coerceAtLeast(0L)
    if (t < 60_000L) {
        val s = (t / 1000).toInt()
        return res.getQuantityString(Plural.status_seconds_said, s, s)
    }
    return spokenHours(res, t)
}

internal fun tokensSaid(res: Strings, n: Long): String {
    val s = spokenTokens(n)
    return when (s.scale) {
        TokenScale.Units -> res.getQuantityString(Plural.status_tokens_said_units, s.count, s.count)
        TokenScale.Thousands -> res.getString(Str.status_tokens_said_thousands, s.figure)
        TokenScale.Millions -> res.getString(Str.status_tokens_said_millions, s.figure)
    }
}
