package com.prudnikweb.hypernova.ui.session

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import com.prudnikweb.hypernova.data.AgentStarting
import com.prudnikweb.hypernova.ui.chat.AskStack
import com.prudnikweb.hypernova.ui.chat.Asks
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.ui.components.EmptyParts
import com.prudnikweb.hypernova.ui.theme.Easing
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.components.Imprint
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.theme.Lettering
import androidx.lifecycle.Lifecycle
import com.prudnikweb.hypernova.ui.components.Liveliness
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.PostRecord
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.ui.components.ScreenFrame
import com.prudnikweb.hypernova.ui.components.ShrinkRow
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.WorkerRecord
import com.prudnikweb.hypernova.data.WorkerState
import com.prudnikweb.hypernova.ui.chat.clock
import com.prudnikweb.hypernova.ui.chat.kindName
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.ui.components.screenPadding
import com.prudnikweb.hypernova.ui.components.shrinkVariants
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.ui.chat.tokenTally
import com.prudnikweb.hypernova.data.workerState

@Composable
fun WorkerScreen(hub: Station, sessionId: String, agentId: String, onBack: () -> Unit) {
    val leftFor = remember { LeftForMemo() }
    LaunchedEffect(sessionId) { hub.viewed(sessionId) }

    val chat = hub.chat(sessionId)
    when {
        // A fresh page for each pair: nothing of one agent's list or fetching carries over to the next.
        chat != null -> key(sessionId, agentId) { AgentPage(hub, chat, sessionId, agentId, onBack) }
        computerAway(hub) -> PendingForComputer(hub, onBack)
        else -> {
            val back by rememberUpdatedState(onBack)
            LaunchedEffect(sessionId) {
                if (leftFor.sessionId != sessionId) {
                    leftFor.sessionId = sessionId
                    back()
                }
            }
        }
    }
}

internal enum class AgentEmpty { Loading, Starting, Error, Nothing }

internal fun agentEmpty(loaded: Boolean, error: String?, starting: Boolean): AgentEmpty = when {
    !loaded && starting -> AgentEmpty.Starting
    error != null -> AgentEmpty.Error
    !loaded -> AgentEmpty.Loading
    else -> AgentEmpty.Nothing
}

// ─── State ──────────────────────────────────────────────────────────────────

/** Which session the screen has already gone back for; plain memory, not state, so writing it redraws nothing. */
private class LeftForMemo { var sessionId: String? = null }

/** What the fetches have brought for one (session, agent) pair. */
private class WorkerFeed {
    var events by mutableStateOf<List<PostRecord>?>(null)
    var starting by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    /** Bumped by Try again: the fetching restarts with a fetch at once. */
    var round by mutableIntStateOf(0)
}

private const val FEED_PACE_MS = 1_500L
private const val TASK_FOLD_CHARS = 240
private const val TASK_FOLD_LINES = 4
private const val LIST_EMPTY_KEY = "\u0000worker-list:empty"
private const val LIST_ASKS_KEY = "\u0000worker-list:asks"

private fun isLongTask(text: String): Boolean = text.length > TASK_FOLD_CHARS || text.lines().size > TASK_FOLD_LINES

private fun Station.agentRuns(sessionId: String, agentId: String): Boolean =
    workers(sessionId).workers[agentId]?.inFlight == true

/** Fetches the transcript for as long as the pace rules ask, forever; cancelled with the screen or the pair. */
private suspend fun keepFetching(hub: Station, sessionId: String, agentId: String, feed: WorkerFeed, lifecycle: Lifecycle) {
    while (true) {
        lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) }
        val result = try {
            hub.workerPosts(sessionId, agentId)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            Result.failure(e)
        }
        currentCoroutineContext().ensureActive()
        val failure = result.exceptionOrNull()
        if (failure is CancellationException) throw failure

        var waitForLink = false
        when (failure) {
            null -> {
                feed.events = result.getOrNull().orEmpty()
                feed.starting = false
                feed.error = null
            }
            is AgentStarting -> {
                feed.starting = true
                feed.error = null
            }
            else -> {
                feed.starting = false
                if (feed.events == null) feed.error = failure.message ?: failure.toString()
                waitForLink = true
            }
        }

        if (waitForLink) snapshotFlow { hub.reach.condition == ReachState.Open }.first { it }
        if (feed.starting || hub.agentRuns(sessionId, agentId)) {
            delay(FEED_PACE_MS)
        } else {
            snapshotFlow { hub.agentRuns(sessionId, agentId) }.first { it }
        }
    }
}

@OptIn(ExperimentalTime::class)
private fun wallNow(): Long = Clock.System.now().toEpochMilliseconds()

// ─── The page ───────────────────────────────────────────────────────────────

@Composable
private fun AgentPage(hub: Station, chat: Chat, sessionId: String, agentId: String, onBack: () -> Unit) {
    val record = hub.workers(sessionId).workers[agentId]
    val feed = remember(sessionId, agentId) { WorkerFeed() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    LaunchedEffect(hub, sessionId, agentId, feed, feed.round, lifecycle) {
        keepFetching(hub, sessionId, agentId, feed, lifecycle)
    }

    val events = feed.events
    val rows by remember(hub, sessionId, agentId, events) {
        derivedStateOf { if (events == null) emptyList() else hub.workerTranscript(sessionId, agentId, events) }
    }
    val split = remember(rows) { Asks.split(rows) }
    val asking = rows.any { it is Post.Permit && it.settled == null }

    ScreenFrame(
        sourceKey = "agent:$sessionId:$agentId",
        title = record?.caption ?: stringResource(R.string.worker_caption),
        onBack = onBack,
        subtitleContent = { KindLine(record, chat.name) },
        below = { AgentStrip(record, asking) },
    ) { top, source ->
        AgentList(hub, sessionId, agentId, feed, split.first, split.second, top, source)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KindLine(record: WorkerRecord?, sessionName: String) {
    val kind = stringResource(R.string.worker_sort, kindName(record?.variety ?: "agent"))
    val said = stringResource(R.string.worker_byline_spoken, kind, sessionName)
    FlowRow(
        modifier = Modifier.clearAndSetSemantics { contentDescription = said },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Prose(kind, style = Lettering.caption, color = Hue.textDim)
        Prose(sessionName, style = Lettering.codeSmall, color = Hue.textDim)
    }
}

// ─── The state strip ────────────────────────────────────────────────────────

private class StripLook(val label: Int, val activity: Liveliness, val color: Color)

private fun stripLook(record: WorkerRecord?, asking: Boolean): StripLook = when {
    record == null -> StripLook(R.string.worker_caption, Liveliness.Idle, Hue.textMuted)
    record.inFlight && asking -> StripLook(R.string.condition_wants_you, Liveliness.Urgent, Hue.caution)
    record.inFlight -> StripLook(R.string.condition_active, Liveliness.Busy, Hue.highlightDim)
    else -> when (workerState(record.progress)) {
        WorkerState.Finished -> StripLook(R.string.worker_condition_complete, Liveliness.Idle, Hue.textMuted)
        WorkerState.Broke -> StripLook(R.string.worker_condition_broke, Liveliness.Idle, Hue.alarm)
        // InFlight can't be reached here: running is exactly the in-flight state.
        WorkerState.Halted, WorkerState.InFlight -> StripLook(R.string.worker_condition_halted, Liveliness.Idle, Hue.textMuted)
    }
}

@Composable
private fun AgentStrip(record: WorkerRecord?, asking: Boolean) {
    val look = stripLook(record, asking)
    val units = record?.units ?: 0L
    val calls = record?.callCount ?: 0
    Ribbon(
        label = stringResource(look.label),
        modifier = Modifier.fillMaxWidth(),
        activity = look.activity,
        color = look.color,
        after = record?.let { runTimeText(it) },
        line = false,
        trailContent = if (units > 0 || calls > 0) ({ AgentFigures(units, calls) }) else null,
    )
}

@Composable
private fun runTimeText(record: WorkerRecord): String {
    val resources = LocalContext.current.resources
    val running = record.inFlight
    val launch = record.launchTime
    val now by produceState(wallNow(), running, launch) {
        value = wallNow()
        while (running) {
            // Wake on the next whole second of run time so the figure turns over on time.
            val intoSecond = (value - launch).mod(1_000L)
            delay(1_000L - intoSecond)
            value = wallNow()
        }
    }
    val ms = ((record.closeTime ?: now) - launch).coerceAtLeast(0L)
    return clock(resources, ms)
}

@Composable
private fun AgentFigures(units: Long, calls: Int) {
    val tally = tokenTally(units)
    val heard = listOfNotNull(
        if (units > 0) stringResource(R.string.tally_day_tokens, tally) else null,
        if (calls > 0) pluralStringResource(R.plurals.worker_action_calls, calls, calls) else null,
    ).joinToString(", ")
    val tokens = if (units > 0) shrinkVariants({ Imprint(Mark.Coin, tally) }) else EmptyParts
    val tools = if (calls > 0) shrinkVariants({ Imprint(Mark.Wrench, calls.toString()) }) else EmptyParts
    ShrinkRow(
        parts = listOf(tokens, tools),
        giveWay = intArrayOf(1, 0),
        modifier = Modifier.clearAndSetSemantics { contentDescription = heard },
    )
}

// ─── The list ───────────────────────────────────────────────────────────────

@Composable
private fun AgentList(
    hub: Station,
    sessionId: String,
    agentId: String,
    feed: WorkerFeed,
    drawn: List<Post>,
    asks: List<Post.Permit>,
    top: Dp,
    source: Modifier,
) {
    val listState = rememberSaveable(sessionId, agentId, saver = LazyListState.Saver) { LazyListState() }
    val following = rememberSaveable(sessionId, agentId) { mutableStateOf(true) }
    FollowTheEnd(listState, following, drawn, asks)

    val subdued = LocalMovement.current.subdued
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    LazyColumn(
        modifier = Modifier.fillMaxSize().then(source),
        state = listState,
        contentPadding = screenPadding(top = top + 12.dp, bottom = navBottom + 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (drawn.isEmpty()) {
            item(key = LIST_EMPTY_KEY) {
                EmptyItem(feed, Modifier.fillMaxWidth().moving(this, subdued))
            }
        }
        itemsIndexed(drawn, key = { _, row -> row.rowId }) { index, row ->
            val modifier = Modifier.fillMaxWidth().moving(this, subdued)
            if (index == 0 && row is Post.Mine) TaskCard(row, modifier) else TranscriptPost(hub, sessionId, row, modifier)
        }
        if (asks.isNotEmpty()) {
            item(key = LIST_ASKS_KEY) {
                AskStack(asks, Modifier.fillMaxWidth().moving(this, subdued)) { ask, cardModifier ->
                    TranscriptPost(hub, sessionId, ask, cardModifier.fillMaxWidth())
                }
            }
        }
    }
}

private fun Modifier.moving(scope: LazyItemScope, subdued: Boolean): Modifier = with(scope) {
    if (subdued) this@moving.animateItem(fadeInSpec = null, placementSpec = null, fadeOutSpec = null)
    else this@moving.animateItem()
}

/** Keeps the end of the list in view while [following], like a terminal; letting go short of the end stops it. */
@Composable
private fun FollowTheEnd(listState: LazyListState, following: MutableState<Boolean>, drawn: List<Post>, asks: List<Post.Permit>) {
    LaunchedEffect(listState, following) {
        snapshotFlow { listState.isScrollInProgress }
            .drop(1)
            .filter { !it }
            .collect { following.value = !listState.canScrollForward }
    }

    val itemCount = drawn.size.coerceAtLeast(1) + if (asks.isEmpty()) 0 else 1
    val lastThing: Any? = if (asks.isNotEmpty()) asks else drawn.lastOrNull()
    LaunchedEffect(listState, itemCount, lastThing, following.value) {
        if (!following.value || listState.isScrollInProgress) return@LaunchedEffect
        listState.scrollToItem(itemCount - 1)
        // The last item may be taller than the view: bring its end in.
        var tries = 0
        while (listState.canScrollForward && tries++ < 4) listState.scrollBy(100_000f)
    }
}

@Composable
private fun EmptyItem(feed: WorkerFeed, modifier: Modifier) {
    when (agentEmpty(feed.events != null, feed.error, feed.starting)) {
        AgentEmpty.Loading -> BusyLine(stringResource(R.string.pulling_dialogue), modifier)
        AgentEmpty.Starting -> BusyLine(stringResource(R.string.worker_booting), modifier)
        AgentEmpty.Error -> Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Prose(feed.error.orEmpty(), style = Lettering.main, color = Hue.alarm)
            Button(
                text = stringResource(R.string.redo_attempt),
                onClick = {
                    feed.error = null
                    feed.round++
                },
            )
        }
        AgentEmpty.Nothing -> Prose(
            stringResource(R.string.worker_blank),
            modifier.padding(vertical = 16.dp),
            style = Lettering.fine,
            color = Hue.textDim,
        )
    }
}

// ─── The task ───────────────────────────────────────────────────────────────

@Composable
private fun TaskCard(row: Post.Mine, modifier: Modifier) {
    val text = row.content
    val long = isLongTask(text)
    var folded by rememberSaveable(row.rowId) { mutableStateOf(true) }
    val hint = stringResource(if (folded) R.string.display_all else R.string.shrink)
    val subdued = LocalMovement.current.subdued
    KitScreen {
        Card(
            modifier = modifier
                .heightIn(min = 48.dp)
                .animateContentSize(if (subdued) snap() else tween(Easing.UNVEIL, easing = Easing.Swift)),
            onClick = if (long) ({ folded = !folded }) else null,
            onClickLabel = if (long) hint else null,
        ) {
            Prose(stringResource(R.string.worker_task), style = Lettering.caption, color = Hue.textDim)
            Spacer(Modifier.height(4.dp))
            Prose(
                text,
                style = Lettering.main,
                color = Hue.textMuted,
                maxLines = if (long && folded) TASK_FOLD_LINES else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
            if (long) {
                Spacer(Modifier.height(6.dp))
                Prose(hint, style = Lettering.codeSmall, color = Hue.textDim)
            }
        }
    }
}
