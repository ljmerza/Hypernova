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
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import com.prudnikweb.hypernova.data.WorkerState
import com.prudnikweb.hypernova.data.WorkerView
import com.prudnikweb.hypernova.data.ChatCalls
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.data.Task
import com.prudnikweb.hypernova.data.TaskStatus
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.components.Activity
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.ui.components.Planet
import com.prudnikweb.hypernova.ui.components.agentName
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.fx.LocalAmbient
import com.prudnikweb.hypernova.ui.fx.Pace
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.platform.windowHeightDp
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.ui.theme.consoleCodeLook
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** The test tag of the question's text, folded or whole, under the head line or in the opened panel. */
const val REPLY_TAG = "status-reply"

/** The test tag of the head line's one target. */
internal const val wpHeadTag = "status-head"

/** The test tag of the panel's card. */
internal const val wpCardTag = "status-card"

/** The test tag of the progress line (silent to a screen reader; the tag is for tests only). */
internal const val wpLineTag = "status-line"

/** Open or folded, per session id, for the whole process (not saved). */
private val wpOpenSessions = mutableStateMapOf<String, Boolean>()

private val wpFoldedHeight = 71.dp
private val wpRowHeight = 52.dp

// CHANGE-7: the thin bar with room round its words. The kit's card draws its 1dp outline inside its 10dp padding, so the
// body adds 1dp above the head line (10dp from the outline's inside edge to the line) and 2dp under its last part: the 2dp
// progress line is drawn over the card's bottom 2dp (the outline there and 1dp above it), its top 10dp under the last part.
private val wpAboveHead = 1.dp
private val wpBelowLast = 2.dp
private val wpLineHeight = 2.dp

/** CHANGE-6: Stop's drawn height; its touch target reaches past it to the platform's minimum (48dp). */
private val wpStopHeight = 28.dp
private const val WP_ERROR_FOLD_MS = 30_000L
private const val WP_STOPPING_MS = 3_000L

/** What the panel keeps for one session across recompositions: whether the owner kept an error, whether it folded by itself. */
@Stable
internal class WpBarMemory {
    var wpKept by mutableStateOf(false)
    var wpAutoFolded by mutableStateOf(false)
}

/**
 * The panel's state for one session: what it says now ([wpStatus], from [wpInput]), whether it's open, and whether it shows
 * at all ([visible]). Made by [rememberStatusBar] only.
 */
@Stable
internal class StatusBarState(
    private val sessionId: String,
    internal val wpInput: WpInput,
    internal val wpStatus: WpStatus,
    internal val wpAway: String?,
    private val memory: WpBarMemory,
) {
    /** Whether the panel shows: shown by the rules, and not an error that has folded by itself. */
    val visible: Boolean
        get() = wpStatus.shown && !(wpStatus.tone == WpTone.Error && memory.wpAutoFolded)

    /** Whether the panel is open (per session, for the whole process). */
    internal val wpOpen: Boolean
        get() = wpOpenSessions[sessionId] == true

    /** A tap on the head line: opens or folds, and in error keeps the error or lets it fold. */
    internal fun wpToggle() {
        wpOpenSessions[sessionId] = !wpOpen
        if (wpStatus.tone == WpTone.Error) memory.wpKept = !memory.wpKept
    }
}

/**
 * Gathers what the chat's working panel needs for [session] (its [items], whether a message is [sending], the link being
 * down as [away]'s words, the to-do list loaded with [todosOf] and the hub's helper agents), works out what it says, and keeps
 * whether it's open and whether an error has folded by itself.
 */
@Composable
internal fun rememberStatusBar(
    hub: Station, session: Chat, items: List<Post>, sending: Boolean, away: String? = null,
    todosOf: suspend (String) -> Result<List<Task>> = ChatCalls::tasks,
): StatusBarState {
    val res = wordsNow()
    val todos = rememberTodos(session.ref, items, todosOf)
    val input = wpGather(res, session, items, sending, todos, hub.workers(session.ref))
    val status = wpStatusOf(res, input)
    val memory = remember(session.ref) { WpBarMemory() }

    // An error folds by itself after 30 seconds unless kept; out of error, both reset.
    val inError = status.shown && status.tone == WpTone.Error
    LaunchedEffect(memory, inError, memory.wpKept) {
        if (!inError) {
            memory.wpKept = false
            memory.wpAutoFolded = false
        } else if (!memory.wpKept) {
            delay(WP_ERROR_FOLD_MS)
            memory.wpAutoFolded = true
        }
    }

    // Leaving the chat folds it, unless the screen is only being rebuilt.
    val recreating = SharedUi.platform.device.recreating()
    val stillRecreating by rememberUpdatedState(recreating)
    DisposableEffect(session.ref) {
        val id = session.ref
        onDispose { if (!stillRecreating()) wpOpenSessions.remove(id) }
    }
    return StatusBarState(session.ref, input, status, away, memory)
}

/** The last state the panel showed, so it keeps saying it while it leaves. */
private class WpShown(var bar: StatusBarState? = null)

/**
 * The chat's working panel for [session], just above the message box, as [bar] says: what the agent is doing, how long, how
 * far, Stop, and a tap to open more. It appears and leaves animated, keeping what it last said while it leaves.
 */
@Composable
internal fun ChatStatusBar(hub: Station, session: Chat, bar: StatusBarState, modifier: Modifier = Modifier) {
    val last = remember { WpShown() }
    if (bar.visible) last.bar = bar
    val drawn = last.bar ?: bar
    AnimatedVisibility(
        visible = bar.visible,
        modifier = modifier,
        enter = fadeIn(tween(Motion.DIALOG)) + expandVertically(tween(Motion.REVEAL, easing = Motion.Expo)),
        exit = fadeOut(tween(Motion.DIALOG)) + shrinkVertically(tween(Motion.DIALOG)),
    ) {
        Box(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
            WpPanel(hub, session, drawn)
        }
    }
}

/**
 * How much of the chat's height the panel may take: with a bounded height, 65% of the room below the chat's header (plus
 * [columnTop], less the header's [headerPx]), at least the folded panel and one row when there's room, never more than the
 * room; only the folded panel when that's all that fits; nothing at all when not even that does.
 */
internal fun Modifier.statusPanelRoom(columnTop: Dp, headerPx: () -> Int): Modifier = layout { measurable, constraints ->
    if (!constraints.hasBoundedHeight) {
        val p = measurable.measure(constraints)
        return@layout layout(p.width, p.height) { p.place(0, 0) }
    }
    val cap = wpRoomCap(
        room = constraints.maxHeight, header = headerPx(), columnTop = columnTop.roundToPx(),
        folded = wpFoldedHeight.roundToPx(), row = wpRowHeight.roundToPx(),
    )
    if (cap <= 0) return@layout layout(constraints.minWidth, constraints.minHeight) {}
    val p = measurable.measure(constraints.copy(minHeight = 0, maxHeight = cap))
    layout(p.width, p.height) { p.place(0, 0) }
}

// ---------------------------------------------------------------------------------------------------------------------
// The panel

@Composable
private fun WpPanel(hub: Station, session: Chat, bar: StatusBarState) {
    val look = kitLook()
    val res = wordsNow()
    val input = bar.wpInput
    val status = bar.wpStatus
    val away = bar.wpAway
    val open = bar.wpOpen

    // Now: the moment it was composed, then once a second while the link is up. The moment it appeared: once on screen.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var appearedAt by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) { appearedAt = System.currentTimeMillis() }
    LaunchedEffect(away == null) {
        if (away == null) while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }

    val working = status.tone == WpTone.Working && away == null
    val details = if (status.tone == WpTone.Working && away == null) wpDetails(input, now) else null
    val kind = wpOpenKind(input, status, details)
    val time = wpTimeShown(res, input, now, appearedAt)
    val sentence = wpSentence(res, input, status, time.heard, away)
    val toneColour = when {
        away != null -> look.dim
        status.tone == WpTone.Working -> look.live
        status.tone == WpTone.NeedsYou -> look.ask
        else -> look.stop
    }
    val tone by animateColorAsState(toneColour, tween(300), label = "tone")

    // Stop: one tap interrupts; Stopping… until the turn stops working or 3 seconds pass.
    var stopping by remember(session.ref) { mutableStateOf(false) }
    val canStop = status.stop && away == null
    LaunchedEffect(stopping, canStop) {
        if (!canStop) stopping = false
        else if (stopping) {
            delay(WP_STOPPING_MS)
            stopping = false
        }
    }

    val edge = when {
        away != null -> null
        status.tone == WpTone.NeedsYou -> look.ask
        status.tone == WpTone.Error -> look.stop
        else -> null
    }
    val roomCapPx = windowHeightDp().dp
    // CHANGE-7: the progress line is drawn over the card (after it), at its bottom edge, inside the side outlines.
    Box(Modifier.fillMaxWidth()) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag(wpCardTag).animateContentSize(tween(Motion.DIALOG, easing = Motion.Expo)),
        edge = edge,
    ) {
        WpBody(
            fallbackRoom = roomCapPx * 0.6f,
            head = {
                WpHeadLine(
                    look = look, res = res, session = session, bar = bar, kind = kind, open = open, tone = tone,
                    says = away ?: status.says, time = time.shown, sentence = sentence, working = working,
                    canStop = canStop, stopping = stopping,
                    onStop = {
                        if (!stopping) {
                            stopping = true
                            hub.halt(session.ref)
                        }
                    },
                )
            },
            question = {
                val q = status.question
                if (q != null && !(open && kind == WpOpen.Question)) {
                    // CHANGE-7: the 4dp under the question only when an opened part follows it; when it's the last folded
                    // part, the room under it is the bar's own 10dp to the progress line.
                    val under = if (open && kind != WpOpen.None) 4.dp else 0.dp
                    WpText(q, look.body, look.ink, Modifier.padding(bottom = under).testTag(REPLY_TAG), maxLines = 2, silent = true)
                }
            },
            opened = {
                if (open && kind != WpOpen.None) {
                    WpOpened(look, res, session, input, status, kind, details, now, appearedAt)
                }
            },
        )
    }
    WpProgressLine(
        tone = tone, track = look.line, working = working, done = status.done, total = status.total,
        modifier = Modifier.testTag(wpLineTag).clearAndSetSemantics {}
            .align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 1.dp).height(wpLineHeight),
    )
    }
}

/**
 * The panel's inside: the head line, the folded question and the opened part (given the room left, and nothing at all when
 * that's under a row's height), with [wpAboveHead] above the head line and [wpBelowLast] under the last part (the progress line is drawn over the card's foot).
 */
@Composable
private fun WpBody(
    fallbackRoom: Dp,
    head: @Composable () -> Unit,
    question: @Composable () -> Unit,
    opened: @Composable () -> Unit,
) {
    Layout(contents = listOf(head, question, opened)) { (headMs, questionMs, openedMs), constraints ->
        val width = constraints.maxWidth
        val loose = Constraints(maxWidth = width)
        val headPs = headMs.map { it.measure(loose) }
        val questionPs = questionMs.map { it.measure(loose) }
        val used = headPs.sumOf { it.height } + questionPs.sumOf { it.height }
        val maxH = if (constraints.hasBoundedHeight) constraints.maxHeight else fallbackRoom.roundToPx()
        val above = wpAboveHead.roundToPx()
        val below = wpBelowLast.roundToPx()
        val left = (maxH - above - below - used).coerceAtLeast(0)
        val openedPs = if (openedMs.isEmpty() || left < wpRowHeight.roundToPx()) emptyList()
        else openedMs.map { it.measure(Constraints(maxWidth = width, maxHeight = left)) }
        val height = (above + used + openedPs.sumOf { it.height } + below)
            .coerceIn(constraints.minHeight, maxOf(constraints.minHeight, maxH))
        layout(width, height) {
            var y = above
            for (p in headPs + questionPs + openedPs) {
                p.place(0, y)
                y += p.height
            }
        }
    }
}

/**
 * Words drawn, kept in the semantics tree as text (found by their words); the row they sit in merges them and is heard as its
 * sentence. [silent] words (the question's lines) are their own node with nothing a screen reader reads.
 */
@Composable
private fun WpText(
    text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE,
    silent: Boolean = false,
) {
    BasicText(
        text = text,
        modifier = if (silent) modifier.clearAndSetSemantics {} else modifier,
        style = style.copy(color = color),
        softWrap = true,
        maxLines = maxLines,
        overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
    )
}

// ---------------------------------------------------------------------------------------------------------------------
// The head line

@Composable
private fun WpHeadLine(
    look: ConsoleLook, res: Strings, session: Chat, bar: StatusBarState, kind: WpOpen, open: Boolean, tone: Color,
    says: String, time: String, sentence: String, working: Boolean, canStop: Boolean, stopping: Boolean, onStop: () -> Unit,
) {
    val input = bar.wpInput
    val status = bar.wpStatus
    val target = kind != WpOpen.None || status.tone == WpTone.Error
    val label = wpClickLabel(res, kind, open)
    val code = consoleCodeLook(look)
    val opens = kind != WpOpen.None
    val stateWords = if (open) res.getString(Str.status_open) else res.getString(Str.status_folded)
    // CHANGE-6: the head line is drawn thin; its touch target still reaches the platform's minimum (48dp), past the drawn edges.
    val tap = if (target) {
        Modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null,
                onClickLabel = label, role = Role.Button, onClick = bar::wpToggle,
            )
    } else Modifier
    // CHANGE-7: the head line is at least one full line of the body style (its 17sp line height, which a one-line text
    // trims off its drawing), so the words sit centred with the bar's 10dp above and below that line; in sp, it shrinks with
    // small text and grows only with the text.
    val oneLine = with(LocalDensity.current) { look.body.lineHeight.toDp() }
    Row(Modifier.fillMaxWidth().heightIn(min = oneLine).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .testTag(wpHeadTag)
                .then(tap)
                .semantics(mergeDescendants = true) {
                    contentDescription = sentence
                    if (opens) stateDescription = stateWords
                    if (!working) liveRegion = LiveRegionMode.Polite
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).background(tone).clearAndSetSemantics {})
            Spacer(Modifier.width(10.dp))
            // CHANGE-5: the words are held to one line and cut at the end with "…", taking the room the figures leave; the
            // figures (tally, time, chevron) stay whole at the line's end.
            WpText(says, look.body, look.ink, Modifier.weight(1f), maxLines = 1)
            Spacer(Modifier.width(10.dp))
            if (wpTodoTally(input)) {
                WpText(res.getString(Str.status_todo_label), look.body, look.dim, maxLines = 1)
                Spacer(Modifier.width(6.dp))
                WpText("${status.done}/${status.total}", code.body, look.dim, maxLines = 1)
                Spacer(Modifier.width(10.dp))
            } else if (status.total > 0) {
                WpText("${status.done}/${status.total}", code.body, look.dim, maxLines = 1)
                Spacer(Modifier.width(10.dp))
            }
            WpText(time, code.body, look.dim, maxLines = 1)
            if (opens || open) {
                Spacer(Modifier.width(8.dp))
                // The kit's chevron points to the end (">"): turned down while open, up while folded.
                Icon(Glyph.Chevron, Modifier.rotate(if (open) 90f else -90f).clearAndSetSemantics {}, size = 12.dp, color = look.dim)
            }
        }
        if (canStop) {
            Spacer(Modifier.width(8.dp))
            val words = if (stopping) res.getString(Str.status_stopping) else res.getString(Str.status_stop)
            val heard = if (stopping) res.getString(Str.status_stopping)
            else res.getString(Str.status_stop_desc, agentName(res, session.codex))
            WpStop(look, words, heard, enabled = !stopping, onClick = onStop)
        }
    }
}

/**
 * CHANGE-6: Stop, drawn small and quiet (about 28dp tall, its words on one line, a 1dp outline in the look's line); its touch
 * target reaches past the drawing to the platform's minimum touch size (48 by 48dp), so a thumb near it still stops the turn.
 * Not [enabled]: at 40%, disabled to a screen reader.
 */
@Composable
private fun WpStop(look: ConsoleLook, words: String, heard: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = wpStopHeight)
            .alpha(if (enabled) 1f else 0.4f)
            .border(1.dp, look.line)
            .semantics {
                contentDescription = heard
                if (!enabled) disabled()
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null,
                enabled = enabled, role = Role.Button, onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(words, style = look.body.copy(color = look.muted), maxLines = 1, softWrap = false)
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// The opened part

@Composable
private fun WpOpened(
    look: ConsoleLook, res: Strings, session: Chat, input: WpInput, status: WpStatus, kind: WpOpen,
    details: WpDetails?, now: Long, appearedAt: Long?,
) {
    val todos = input.todos
    // CHANGE-7: no padding of its own under it: the bar's 10dp to the progress line follows the last part.
    Box(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        when (kind) {
            WpOpen.Question -> WpQuestionOpened(look, status.question.orEmpty(), todos)
            WpOpen.Todos -> if (details == null) WpChecklist(todos, Modifier.fillMaxWidth()) else {
                val list = rememberLazyListState()
                val base = 1
                WpFollow(list, wpActiveTodo(todos)?.let { (id, i) -> id to base + 1 + i })
                LazyColumn(Modifier.fillMaxWidth().panelViewport(list), state = list) {
                    item(key = "details") { WpDetailsRow(look, res, details) }
                    wpTodoSection(look, res, todos)
                }
            }
            WpOpen.Details -> LazyColumn(Modifier.fillMaxWidth()) {
                if (details != null) item(key = "details") { WpDetailsRow(look, res, details) }
            }
            WpOpen.Agents -> {
                val wf = input.workflow ?: return@Box
                val agents = wpWorkflowAgents(wf)
                val base = if (details != null) 1 else 0
                val list = rememberLazyListState()
                val newest = agents.withIndex().filter { it.value.inFlight }.maxByOrNull { it.value.launchTime }
                WpFollow(list, newest?.let { it.value.ref to base + it.index } ?: wpActiveTodo(todos)?.let { (id, i) -> id to base + agents.size + 1 + i })
                LazyColumn(Modifier.fillMaxWidth().panelViewport(list), state = list) {
                    if (details != null) item(key = "details") { WpDetailsRow(look, res, details) }
                    agents.forEachIndexed { i, a ->
                        item(key = "wf-agent-$i-" + a.ref) { WpWorkflowAgentRow(look, res, a, a.ref in input.askingIds) }
                    }
                    wpTodoSection(look, res, todos)
                }
            }
            WpOpen.Main -> {
                val agents = input.agents
                val base = if (details != null) 1 else 0
                val list = rememberLazyListState()
                val follow = if (agents.size > 3) agents.last().id to base + agents.size
                else wpActiveTodo(todos)?.let { (id, i) -> id to base + 1 + agents.size + 1 + i }
                WpFollow(list, follow)
                val turnMs = wpTurnMs(input, now, appearedAt)
                LazyColumn(Modifier.fillMaxWidth().panelViewport(list), state = list) {
                    if (details != null) item(key = "details") { WpDetailsRow(look, res, details) }
                    item(key = "main") { WpMainRow(look, res, status, turnMs) }
                    agents.forEach { a -> item(key = "agent-" + a.id) { WpAgentRow(look, res, session, a, now) } }
                    wpTodoSection(look, res, todos)
                }
            }
            WpOpen.None -> Unit
        }
    }
}

/** The to-do being done and its place in the list. */
private fun wpActiveTodo(todos: List<Task>): Pair<String, Int>? {
    val i = todos.indexOfFirst { it.standing == TaskStatus.Ongoing }
    return if (i < 0) null else todos[i].ref to i
}

/**
 * Keeps what's happening now ([target]: its key and index) in view, animating, moving only when it moves, and scrolling the
 * least it can: nothing when it's already wholly in view, else just far enough to bring it wholly in at the bottom of the
 * visible part (see [wpBringIntoView]).
 */
@Composable
private fun WpFollow(list: LazyListState, target: Pair<String, Int>?) {
    LaunchedEffect(target?.first) {
        if (target == null) return@LaunchedEffect
        // Wait for the list's first layout, so what's in view is known.
        snapshotFlow { list.layoutInfo.visibleItemsInfo.isNotEmpty() && list.layoutInfo.totalItemsCount > target.second }
            .first { it }
        wpBringIntoView(list, target.second)
    }
}

/**
 * The least scroll that shows item [index] wholly. Below the visible part, its bottom comes to the visible part's bottom;
 * above it, its top comes to the top (the least move). One taller than the visible part shows its start. When the item isn't
 * laid out yet, the distance is estimated from the rows in view, then corrected once it is.
 */
private suspend fun wpBringIntoView(list: LazyListState, index: Int) {
    repeat(6) {
        val info = list.layoutInfo
        val start = info.viewportStartOffset
        val end = info.viewportEndOffset - info.afterContentPadding
        val visible = info.visibleItemsInfo
        if (visible.isEmpty() || end <= start) return
        val item = visible.firstOrNull { it.index == index }
        val delta: Int = if (item != null) {
            val top = item.offset
            val bottom = item.offset + item.size
            when {
                top >= start && bottom <= end -> return
                item.size > end - start -> top - start
                bottom > end -> bottom - end
                else -> top - start
            }
        } else {
            val avg = visible.sumOf { it.size } / visible.size
            val last = visible.last()
            val first = visible.first()
            if (index > last.index) (last.offset + last.size - end) + avg * (index - last.index)
            else (first.offset - start) - avg * (first.index - index)
        }
        if (delta == 0) return
        val moved = list.animateScrollBy(delta.toFloat())
        if (moved == 0f) return
    }
}

/** The to-do list as a column that scrolls, following the to-do being done. */
@Composable
private fun WpChecklist(todos: List<Task>, modifier: Modifier) {
    val scroll = rememberScrollState()
    WpFollowScroll(scroll, todos)
    Column(modifier.verticalScroll(scroll)) { TodoChecklist(todos) }
}

/**
 * Follows the to-do being done in a plain scrolling column, the least it can. The given checklist doesn't tell where its rows
 * are, so the row's place is taken as its share of the column's height; nothing moves when that share is already in view,
 * else the column scrolls just far enough to bring it in at the bottom (or at the top when it is above).
 */
@Composable
private fun WpFollowScroll(scroll: ScrollState, todos: List<Task>) {
    val active = wpActiveTodo(todos)
    LaunchedEffect(active?.first) {
        if (active == null || todos.size < 2) return@LaunchedEffect
        withFrameNanos { }
        val view = scroll.viewportSize
        if (view <= 0 || scroll.maxValue <= 0) return@LaunchedEffect
        val content = scroll.maxValue.toLong() + view
        val top = (content * active.second / todos.size).toInt()
        val bottom = (content * (active.second + 1) / todos.size).toInt()
        val from = scroll.value
        val to = when {
            top >= from && bottom <= from + view -> return@LaunchedEffect
            bottom - top > view || top < from -> top
            else -> bottom - view
        }
        scroll.animateScrollTo(to.coerceIn(0, scroll.maxValue))
    }
}

/** The whole question (scrolling when long), then the to-do list in the room left. */
@Composable
private fun WpQuestionOpened(look: ConsoleLook, question: String, todos: List<Task>) {
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            WpText(question, look.body, look.ink, Modifier.fillMaxWidth().testTag(REPLY_TAG), silent = true)
        }
        if (todos.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            WpChecklist(todos, Modifier.weight(1f, fill = false).fillMaxWidth())
        }
    }
}

/** The to-do list's heading (a heading to a screen reader) and its rows, when there are to-dos. */
private fun LazyListScope.wpTodoSection(look: ConsoleLook, res: Strings, todos: List<Task>) {
    if (todos.isEmpty()) return
    val done = todos.count { it.standing == TaskStatus.Finished }
    item(key = "todo-heading") {
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp).semantics(mergeDescendants = true) {
                heading()
                contentDescription = res.getString(Str.status_todo_heading_said, done, todos.size)
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WpText(res.getString(Str.status_todo_label), look.body, look.dim)
            Spacer(Modifier.width(6.dp))
            WpText("$done/${todos.size}", consoleCodeLook(look).body, look.dim)
        }
    }
    todoRows(todos)
}

/**
 * The details row: what it's doing (only when that isn't a command: the chat's terminal card already shows a command whole),
 * then its facts.
 */
@Composable
private fun WpDetailsRow(look: ConsoleLook, res: Strings, d: WpDetails) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        val doing = d.doing?.takeUnless { d.command }
        if (doing != null) {
            Box(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = doing }) {
                WpText(doing, look.body, look.ink, Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(4.dp))
        }
        d.turnMs?.let { WpFact(look, res.getString(Str.status_detail_turn), wpSpinner(it), wpSpokenDuration(res, it)) }
        d.tokens?.let {
            WpFact(look, res.getString(Str.status_detail_tokens), res.getString(Str.status_tokens_figure, wpTerseTokens(it)), wpSpokenTokens(res, it))
        }
        d.stepMs?.let { WpFact(look, res.getString(Str.status_detail_step), wpSpinner(it), wpSpokenDuration(res, it)) }
        d.atOnce?.let {
            val words = res.getQuantityString(Plural.status_detail_commands, it, it)
            WpFact(look, res.getString(Str.status_detail_at_once), words, words)
        }
    }
}

/** One fact: its name quiet at the start, its value at the end in the code face; heard as "name, value". */
@Composable
private fun WpFact(look: ConsoleLook, name: String, value: String, spoken: String) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 24.dp).semantics(mergeDescendants = true) { contentDescription = "$name, $spoken" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WpText(name, look.body, look.dim, Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        WpText(value, consoleCodeLook(look).body, look.ink)
    }
}

/** One agent of the workflow: its mark, its label, its state. */
@Composable
private fun WpWorkflowAgentRow(look: ConsoleLook, res: Strings, a: WorkerView, asks: Boolean) {
    val doing = a.busyWith?.trim()?.takeIf { it.isNotEmpty() }?.let { wpAgentDoing(res, it) }
    val stateWords = when (a.condition) {
        WorkerState.InFlight -> doing ?: res.getString(Str.status_agent_running)
        WorkerState.Finished -> res.getString(Str.status_agent_done)
        WorkerState.Broke -> res.getString(Str.agent_failed_short)
        WorkerState.Halted -> res.getString(Str.tool_stopped)
    }
    val stateColour = when {
        asks -> look.ask
        a.condition == WorkerState.Finished -> HN.accentDim
        a.condition == WorkerState.Broke -> look.stop
        else -> look.dim
    }
    val heard = if (a.inFlight && doing != null) res.getString(Str.status_agent_said_doing, a.caption, doing)
    else res.getString(Str.status_agent_said, a.caption, stateWords)
    Row(
        Modifier.fillMaxWidth()
            .background(if (a.inFlight) look.live.copy(alpha = 0.06f) else Color.Transparent)
            .heightIn(min = 36.dp)
            .semantics(mergeDescendants = true) { contentDescription = heard }
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(14.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            when (a.condition) {
                WorkerState.InFlight -> Planet(if (asks) Activity.Alert else Activity.Live)
                WorkerState.Finished -> Icon(Glyph.Check, size = 12.dp, color = HN.accentDim)
                WorkerState.Broke -> Icon(Glyph.Cross, size = 10.dp, color = look.stop)
                WorkerState.Halted -> Canvas(Modifier.size(8.dp)) {
                    drawCircle(look.dim, radius = size.minDimension / 2f - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        WpText(a.caption, consoleCodeLook(look).body, if (a.inFlight) look.ink else look.muted, Modifier.weight(1f), maxLines = 2)
        Spacer(Modifier.width(10.dp))
        WpText(stateWords, look.body, stateColour, Modifier.weight(1f, fill = false), maxLines = 2)
    }
}

/** The main agent: its mark, "main" and its turn time, and what it's doing. */
@Composable
private fun WpMainRow(look: ConsoleLook, res: Strings, status: WpStatus, turnMs: Long) {
    val needs = status.tone == WpTone.NeedsYou
    val mark = when {
        needs -> Activity.Alert
        status.tone == WpTone.Working && status.mainBusy -> Activity.Live
        else -> Activity.Rest
    }
    val main = res.getString(Str.status_main)
    val heard = listOf(main, status.mainDoing, wpSpokenDuration(res, turnMs)).joinToString(", ")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 40.dp).semantics(mergeDescendants = true) { contentDescription = heard }
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(14.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) { Planet(mark) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                WpText(main, consoleCodeLook(look).body, look.ink, Modifier.weight(1f))
                WpText(wpTerseDuration(turnMs), consoleCodeLook(look).body, look.dim)
            }
            // CHANGE-4: the agent's own word is drawn whole (wrapping), its "…" the only ellipsis it gets.
            WpText(status.mainDoing, look.body, if (needs) look.ask else look.muted, maxLines = if (status.mainVerb) Int.MAX_VALUE else 2)
        }
    }
}

/** One agent at work: one target that opens the agent. */
@Composable
private fun WpAgentRow(look: ConsoleLook, res: Strings, session: Chat, a: WpAgent, now: Long) {
    val opener = LocalOpener.current
    val ms = (now - a.startedAt).coerceAtLeast(0L)
    val waitYou = res.getString(Str.status_wait_you)
    val under = a.doing ?: (if (a.asks) waitYou else a.kind)
    val figures = wpTerseDuration(ms) + (a.tokens?.let { " · " + res.getString(Str.status_tokens_figure, wpTerseTokens(it)) } ?: "")
    val heard = listOfNotNull(
        a.title, a.kind, a.doing, if (a.asks) waitYou else null, wpSpokenDuration(res, ms), a.tokens?.let { wpSpokenTokens(res, it) },
    ).joinToString(", ")
    val wash = if (a.asks) look.ask.copy(alpha = 0.08f) else look.live.copy(alpha = 0.05f)
    Row(
        Modifier.fillMaxWidth()
            .padding(vertical = 2.dp)
            .background(wash)
            .heightIn(min = 48.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null,
                onClickLabel = res.getString(Str.session_sheet_open_agent), role = Role.Button,
                onClick = { opener.agent(session.ref, a.id) },
            )
            .semantics(mergeDescendants = true) { contentDescription = heard }
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(14.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            Planet(if (a.asks) Activity.Alert else Activity.Live)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            WpText(a.title, consoleCodeLook(look).body, look.ink, maxLines = 2)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (under != null) {
                    WpText(under, look.body, if (a.asks && a.doing == null) look.ask else look.muted, Modifier.weight(1f, fill = false), maxLines = 2)
                    Spacer(Modifier.width(8.dp))
                }
                WpText(figures, consoleCodeLook(look).body, look.dim)
            }
        }
        Spacer(Modifier.width(8.dp))
        Icon(Glyph.Chevron, Modifier.clearAndSetSemantics {}, size = 10.dp, color = look.dim)
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// The progress line

/**
 * The thin line under everything. Not working: the whole line in the tone, steady. Working with no total: a light sweeping
 * across about every 1.7 s (or, with motion held back, a steady short piece in the middle). Working with a total: the done
 * share in the tone and the next step breathing, as separate pieces when each can be one. The clock is read only in drawing,
 * and only while something moves.
 */
@Composable
private fun WpProgressLine(tone: Color, track: Color, working: Boolean, done: Int, total: Int, modifier: Modifier) {
    val clock = LocalAmbient.current
    val motion = LocalMotion.current
    val moves = !motion.reduced && !motion.powerSave
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (!working) {
            drawRect(tone)
            return@Canvas
        }
        if (total <= 0) {
            drawRect(track)
            if (moves) {
                val t = clock.seconds(Pace.Live) / 1.7f
                val f = t - kotlin.math.floor(t)
                val piece = w * 0.24f
                drawRect(tone, topLeft = Offset(-piece + (w + piece) * f, 0f), size = Size(piece, h))
            } else {
                val piece = w * 0.2f
                drawRect(tone, topLeft = Offset((w - piece) / 2f, 0f), size = Size(piece, h))
            }
            return@Canvas
        }
        val doneN = done.coerceIn(0, total)
        fun breath(): Float = if (moves) 0.2f + 0.5f * clock.pulse(2.4f, pace = Pace.Calm) else 0.45f
        val gap = 2.dp.toPx()
        val each = (w - gap * (total - 1)) / total
        if (total >= 2 && each >= 3 * gap) {
            for (i in 0 until total) {
                val c = when {
                    i < doneN -> tone
                    i == doneN -> tone.copy(alpha = breath())
                    else -> track
                }
                drawRect(c, topLeft = Offset(i * (each + gap), 0f), size = Size(each, h))
            }
        } else {
            drawRect(track)
            val doneW = w * doneN / total
            drawRect(tone, size = Size(doneW, h))
            if (doneN < total) {
                drawRect(tone.copy(alpha = breath()), topLeft = Offset(doneW, 0f), size = Size(minOf(w / total, w - doneW), h))
            }
        }
    }
}
