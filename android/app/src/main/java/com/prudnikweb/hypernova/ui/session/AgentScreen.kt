package com.prudnikweb.hypernova.ui.session

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.time.Clock
import com.prudnikweb.hypernova.ui.components.Liveliness
import com.prudnikweb.hypernova.data.AgentStarting
import com.prudnikweb.hypernova.data.WorkerState
import com.prudnikweb.hypernova.ui.chat.AskStack
import com.prudnikweb.hypernova.ui.chat.Asks
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.ShrinkRow
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.ui.components.KitScreen
import androidx.lifecycle.Lifecycle
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.ui.components.BusyLine
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.theme.Easing
import com.prudnikweb.hypernova.ui.components.EmptyParts
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.ScreenFrame
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.ui.components.Imprint
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.data.WorkerRecord
import com.prudnikweb.hypernova.data.PostRecord
import com.prudnikweb.hypernova.data.workerState
import com.prudnikweb.hypernova.ui.chat.clock
import com.prudnikweb.hypernova.ui.components.shrinkVariants
import com.prudnikweb.hypernova.ui.chat.kindName
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.ui.components.screenPadding
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.ui.chat.tokenTally

// ─── The contract ───────────────────────────────────────────────────────────

internal enum class AgentEmpty { Loading, Starting, Error, Nothing }

internal fun agentEmpty(loaded: Boolean, error: String?, starting: Boolean): AgentEmpty = when {
    starting && !loaded -> AgentEmpty.Starting
    error != null -> AgentEmpty.Error
    !loaded -> AgentEmpty.Loading
    else -> AgentEmpty.Nothing
}

@Composable fun WorkerScreen(hub: Station, sessionId: String, agentId: String, onBack: () -> Unit) {
    LaunchedEffect(hub, sessionId) { hub.viewed(sessionId) }

    val back by rememberUpdatedState(onBack)
    val went = remember(sessionId) { WentBack() }
    val session = hub.chat(sessionId)
    if (session == null) {
        if (computerAway(hub)) {
            PendingForComputer(hub, onBack)
        } else {
            LaunchedEffect(sessionId) {
                if (!went.done) { went.done = true; back() }
            }
        }
        return
    }

    val feed = remember(hub, sessionId, agentId) { TranscriptFeed() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    TranscriptLoop(hub, sessionId, agentId, feed, lifecycle)

    val agent: WorkerRecord? = hub.workers(sessionId).workers[agentId]
    val events = feed.events
    val rows: List<Post> = if (events == null) emptyList() else hub.workerTranscript(sessionId, agentId, events)
    val (chat, asks) = remember(rows) { Asks.split(rows) }
    val asking = rows.any { it is Post.Permit && it.settled == null }
    val running = agent?.inFlight == true
    val shownMs = rememberShownTime(agent)

    val listState = rememberSaveable(sessionId, agentId, saver = LazyListState.Saver) { LazyListState() }
    FollowTheEnd(listState, agentId, rows, chat.size, asks.isNotEmpty())

    ScreenFrame(
        sourceKey = "agent:$sessionId:$agentId",
        title = agent?.caption ?: stringResource(R.string.agent_label),
        onBack = onBack,
        subtitleContent = { WorkerSubtitle(agent?.variety ?: "agent", session.name) },
        below = { WorkerSeam(agent, asking, running, shownMs) },
    ) { top, source ->
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        LazyColumn(
            modifier = Modifier.fillMaxSize().then(source),
            state = listState,
            contentPadding = screenPadding(top = top + 8.dp, bottom = navBottom + 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (rows.isEmpty()) {
                item(key = "empty") {
                    WorkerEmpty(
                        state = agentEmpty(events != null, feed.error, feed.starting),
                        error = feed.error,
                        onTryAgain = { feed.error = null; feed.retry++ },
                    )
                }
            }
            chat.forEachIndexed { i, row ->
                item(key = row.rowId) {
                    val m = Modifier.fillMaxWidth().animateItem()
                    if (i == 0 && row is Post.Mine) WorkerTask(row, m) else TranscriptPost(hub, sessionId, row, m)
                }
            }
            if (asks.isNotEmpty()) {
                item(key = "asks") {
                    AskStack(asks, Modifier.fillMaxWidth().animateItem()) { ask, m -> TranscriptPost(hub, sessionId, ask, m.fillMaxWidth()) }
                }
            }
        }
    }
}

// ─── Its transcript ─────────────────────────────────────────────────────────

/** Whether the screen has already gone back for its session id. */
private class WentBack { var done = false }

/** What's kept per (session id, agent id): the events read, an error's words, whether it's starting, and Try again's count. */
@Stable
private class TranscriptFeed {
    var events by mutableStateOf<List<PostRecord>?>(null)
    var error by mutableStateOf<String?>(null)
    var starting by mutableStateOf(false)
    var retry by mutableIntStateOf(0)
}

private const val ASK_EVERY_MS = 1500L

@Composable
private fun TranscriptLoop(hub: Station, sessionId: String, agentId: String, feed: TranscriptFeed, lifecycle: Lifecycle) {
    val life by rememberUpdatedState(lifecycle)
    LaunchedEffect(hub, sessionId, agentId, feed.retry) {
        fun runningNow(): Boolean = hub.workers(sessionId).workers[agentId]?.inFlight == true
        while (true) {
            // 1. Only while the app is on screen.
            life.currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) }

            // 2. Ask.
            val result = hub.workerPosts(sessionId, agentId)
            val failure = result.exceptionOrNull()
            if (failure is CancellationException) throw failure
            when {
                failure == null -> {
                    feed.events = result.getOrThrow()
                    feed.error = null
                    feed.starting = false
                }
                failure is AgentStarting -> {
                    feed.starting = true
                    feed.error = null
                }
                else -> {
                    feed.starting = false
                    if (feed.events == null) feed.error = failure.message ?: failure.toString()
                    snapshotFlow { hub.reach.condition }.first { it == ReachState.Open }
                }
            }

            // 3. Wait for it to run again, or a moment.
            if (!runningNow() && !feed.starting) snapshotFlow { runningNow() }.first { it } else delay(ASK_EVERY_MS)
        }
    }
}

// ─── Following the end ──────────────────────────────────────────────────────

@Composable
private fun FollowTheEnd(listState: LazyListState, agentId: String, rows: List<Post>, chatCount: Int, hasAsks: Boolean) {
    var following by rememberSaveable(agentId) { mutableStateOf(true) }
    LaunchedEffect(listState, agentId) {
        var wasScrolling = false
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (wasScrolling && !scrolling) following = !listState.canScrollForward
            wasScrolling = scrolling
        }
    }
    val count = rows.size
    val lastKey = rows.lastOrNull()?.rowId
    LaunchedEffect(listState, count, lastKey) {
        if (following && count > 0) {
            val index = if (hasAsks) chatCount else chatCount - 1
            if (index >= 0) listState.scrollToItem(index, END_OFFSET)
        }
    }
}

/** An offset past any item's end: the list stops at its end. */
private const val END_OFFSET = 1_000_000

// ─── Its time ───────────────────────────────────────────────────────────────

private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

@Composable
private fun rememberShownTime(agent: WorkerRecord?): () -> Long {
    val shown = remember { mutableLongStateOf(0L) }
    val has = agent != null
    val start = agent?.launchTime
    val end = agent?.closeTime
    val running = agent?.inFlight == true
    LaunchedEffect(has, start, end, running) {
        if (start == null) { shown.longValue = 0L; return@LaunchedEffect }
        shown.longValue = ((end ?: nowMs()) - start).coerceAtLeast(0L)
        while (running) {
            delay(1000L)
            shown.longValue = (nowMs() - start).coerceAtLeast(0L)
        }
    }
    return { shown.longValue }
}

// ─── The bar ────────────────────────────────────────────────────────────────

@Composable
private fun WorkerSubtitle(type: String, sessionName: String) {
    val kind = stringResource(R.string.agent_kind, kindName(type))
    val said = stringResource(R.string.agent_subtitle_said, kind, sessionName)
    FlowRow(
        modifier = Modifier.clearAndSetSemantics { contentDescription = said },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Prose(kind, style = Lettering.caption, color = Hue.textDim)
        Prose(sessionName, style = Lettering.codeSmall, color = Hue.textDim)
    }
}

@Composable
private fun WorkerSeam(agent: WorkerRecord?, asking: Boolean, running: Boolean, shownMs: () -> Long) {
    val resources = LocalContext.current.resources
    val state: WorkerState? = agent?.let { workerState(it.progress) }
    val label = when {
        asking && running -> stringResource(R.string.state_needs_you)
        state == WorkerState.InFlight -> stringResource(R.string.state_working)
        state == WorkerState.Finished -> stringResource(R.string.agent_state_done)
        state == WorkerState.Broke -> stringResource(R.string.agent_state_failed)
        state == WorkerState.Halted -> stringResource(R.string.agent_state_stopped)
        else -> stringResource(R.string.agent_label)
    }
    val activity = when {
        asking && running -> Liveliness.Urgent
        running -> Liveliness.Busy
        else -> Liveliness.Idle
    }
    val color = when {
        asking && running -> Hue.caution
        running -> Hue.highlightDim
        state == WorkerState.Broke -> Hue.alarm
        else -> Hue.textMuted
    }
    val tokens = agent?.units ?: 0L
    val tools = agent?.callCount ?: 0
    Ribbon(
        label = label,
        line = false,
        after = if (agent != null) clock(resources, shownMs()) else null,
        activity = activity,
        color = color,
        trailContent = if (agent != null && (tokens > 0 || tools > 0)) {
            { WorkerFigures(tokens, tools) }
        } else null,
    )
}

@Composable
private fun WorkerFigures(tokens: Long, tools: Int) {
    val phrases = buildList {
        if (tokens > 0) add(stringResource(R.string.stats_day_tokens, tokenTally(tokens)))
        if (tools > 0) add(pluralStringResource(R.plurals.agent_tool_calls, tools, tools))
    }
    val said = phrases.joinToString(", ")
    val tokenPart = if (tokens > 0) shrinkVariants({ Imprint(Mark.Coin, tokenTally(tokens)) }) else EmptyParts
    val toolPart = if (tools > 0) shrinkVariants({ Imprint(Mark.Wrench, tools.toString()) }) else EmptyParts
    ShrinkRow(
        parts = listOf(tokenPart, toolPart),
        giveWay = intArrayOf(1, 0),
        modifier = Modifier.clearAndSetSemantics { contentDescription = said },
    )
}

// ─── The list's items ───────────────────────────────────────────────────────

@Composable
private fun WorkerEmpty(state: AgentEmpty, error: String?, onTryAgain: () -> Unit) {
    when (state) {
        AgentEmpty.Loading -> BusyLine(stringResource(R.string.loading_conversation))
        AgentEmpty.Starting -> BusyLine(stringResource(R.string.agent_starting))
        AgentEmpty.Error -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Prose(error.orEmpty(), style = Lettering.main, color = Hue.alarm)
            Button(stringResource(R.string.try_again), onClick = onTryAgain)
        }
        AgentEmpty.Nothing -> Prose(stringResource(R.string.agent_empty), Modifier.padding(vertical = 8.dp), style = Lettering.fine, color = Hue.textDim)
    }
}

private const val TASK_LONG_CHARS = 240
private const val TASK_FOLDED_LINES = 4

@Composable
private fun WorkerTask(row: Post.Mine, modifier: Modifier) {
    var open by rememberSaveable(row.rowId) { mutableStateOf(false) }
    val long = row.content.length > TASK_LONG_CHARS || row.content.lines().size > TASK_FOLDED_LINES
    val reduced = LocalMovement.current.subdued
    KitScreen {
        Card(
            modifier = modifier,
            onClick = if (long) ({ open = !open }) else null,
            onClickLabel = stringResource(if (open) R.string.collapse else R.string.show_all),
        ) {
            Column(
                Modifier.fillMaxWidth().animateContentSize(if (reduced) snap() else tween(Easing.UNVEIL, easing = Easing.Swift)),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Prose(stringResource(R.string.agent_task), style = Lettering.caption, color = Hue.textDim)
                Prose(
                    row.content,
                    style = Lettering.main,
                    color = Hue.textMuted,
                    maxLines = if (open) Int.MAX_VALUE else TASK_FOLDED_LINES,
                    overflow = TextOverflow.Ellipsis,
                )
                if (long) {
                    Prose(stringResource(if (open) R.string.collapse else R.string.show_all), style = Lettering.codeSmall, color = Hue.textDim)
                }
            }
        }
    }
}
