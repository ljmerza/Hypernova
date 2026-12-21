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
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import com.prudnikweb.hypernova.data.AgentStarting
import com.prudnikweb.hypernova.ui.chat.AskStack
import com.prudnikweb.hypernova.ui.chat.Asks
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.EmptyParts
import com.prudnikweb.hypernova.ui.theme.Easing
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.components.Imprint
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.components.Liveliness
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.PostRecord
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.ui.components.ShrinkRow
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.WorkerRecord
import com.prudnikweb.hypernova.data.WorkerState
import com.prudnikweb.hypernova.ui.chat.clock
import com.prudnikweb.hypernova.ui.chat.kindName
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.rememberOnScreen
import com.prudnikweb.hypernova.ui.components.screenPadding
import com.prudnikweb.hypernova.ui.components.shrinkVariants
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.chat.tokenTally
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.data.workerState

// ─── The feed ───────────────────────────────────────────────────────────────

/**
 * What the fetches have brought for one (session, agent) pair, read as Compose state. Only the fetching that
 * [rememberAgentFeed] starts writes the cells it is built on; from outside, [tryAgain] is the one way to touch it.
 */
internal class AgentFeed internal constructor(
    private val hub: Station,
    private val sessionId: String,
    private val agentId: String,
    private val eventsCell: State<List<PostRecord>?>,
    private val startingCell: State<Boolean>,
    private val errorCell: MutableState<String?>,
    private val roundCell: MutableIntState,
) {
    /** An answer with the transcript has come at least once. */
    val loaded: Boolean get() = eventsCell.value != null
    /** The server said the agent has only just started. */
    val starting: Boolean get() = startingCell.value
    /** Words for a failure to show, while nothing has been fetched. */
    val error: String? get() = errorCell.value

    /** The transcript as the chat's rows; hub state read while building them still updates them. */
    val rows: List<Post> by derivedStateOf {
        val events = eventsCell.value
        if (events == null) emptyList() else hub.workerTranscript(sessionId, agentId, events)
    }

    /** An approval in the transcript is still waiting for an answer. */
    val asking: Boolean by derivedStateOf { rows.any { it is Post.Permit && it.settled == null } }

    /** Clears the error and fetches again at once. */
    fun tryAgain() {
        errorCell.value = null
        roundCell.intValue++
    }
}

/** The writable side of a feed, kept by [rememberAgentFeed] and its fetching only. */
private class FeedCells {
    val events = mutableStateOf<List<PostRecord>?>(null)
    val starting = mutableStateOf(false)
    val error = mutableStateOf<String?>(null)
    /** Bumped by Try again: the fetching restarts with a fetch at once. */
    val round = mutableIntStateOf(0)
}

private const val FEED_PACE_MS = 1_500L

private fun Station.agentRuns(sessionId: String, agentId: String): Boolean =
    workers(sessionId).workers[agentId]?.inFlight == true

@Composable
internal fun rememberAgentFeed(hub: Station, sessionId: String, agentId: String): AgentFeed {
    val cells = remember(sessionId, agentId) { FeedCells() }
    val feed = remember(hub, sessionId, agentId, cells) {
        AgentFeed(hub, sessionId, agentId, cells.events, cells.starting, cells.error, cells.round)
    }
    val onScreen = rememberOnScreen()
    LaunchedEffect(hub, sessionId, agentId, cells, cells.round.intValue, onScreen) {
        fetchForever(hub, sessionId, agentId, cells, onScreen)
    }
    return feed
}

/** Fetches the transcript at the pace the rules ask, until cancelled with the page or the pair. */
private suspend fun fetchForever(hub: Station, sessionId: String, agentId: String, cells: FeedCells, onScreen: State<Boolean>) {
    while (true) {
        snapshotFlow { onScreen.value }.first { it }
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
                cells.events.value = result.getOrNull().orEmpty()
                cells.starting.value = false
                cells.error.value = null
            }
            is AgentStarting -> {
                cells.starting.value = true
                cells.error.value = null
            }
            else -> {
                cells.starting.value = false
                if (cells.events.value == null) cells.error.value = failure.message ?: failure.toString()
                waitForLink = true
            }
        }

        if (waitForLink) snapshotFlow { hub.reach.condition == ReachState.Open }.first { it }
        if (cells.starting.value || hub.agentRuns(sessionId, agentId)) {
            delay(FEED_PACE_MS)
        } else {
            snapshotFlow { hub.agentRuns(sessionId, agentId) }.first { it }
        }
    }
}

// ─── The kind line ──────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgentByline(record: WorkerRecord?, sessionName: String) {
    val kind = stringResource(Str.worker_sort, kindName(record?.variety ?: "agent"))
    val said = stringResource(Str.worker_byline_spoken, kind, sessionName)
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

private class RibbonLook(val label: Str, val activity: Liveliness, val color: Color)

private fun ribbonLook(record: WorkerRecord?, asking: Boolean): RibbonLook = when {
    record == null -> RibbonLook(Str.worker_caption, Liveliness.Idle, Hue.textMuted)
    record.inFlight && asking -> RibbonLook(Str.condition_wants_you, Liveliness.Urgent, Hue.caution)
    record.inFlight -> RibbonLook(Str.condition_active, Liveliness.Busy, Hue.highlightDim)
    else -> when (workerState(record.progress)) {
        WorkerState.Finished -> RibbonLook(Str.worker_condition_complete, Liveliness.Idle, Hue.textMuted)
        WorkerState.Broke -> RibbonLook(Str.worker_condition_broke, Liveliness.Idle, Hue.alarm)
        // InFlight can't be reached here: running is exactly the in-flight state.
        WorkerState.Halted, WorkerState.InFlight -> RibbonLook(Str.worker_condition_halted, Liveliness.Idle, Hue.textMuted)
    }
}

@Composable
internal fun AgentStateStrip(record: WorkerRecord?, asking: Boolean) {
    val look = ribbonLook(record, asking)
    val units = record?.units ?: 0L
    val calls = record?.callCount ?: 0
    Ribbon(
        label = stringResource(look.label),
        modifier = Modifier.fillMaxWidth(),
        activity = look.activity,
        color = look.color,
        after = record?.let { ranForText(it) },
        line = false,
        trailContent = if (units > 0 || calls > 0) ({ UsageFigures(units, calls) }) else null,
    )
}

@OptIn(ExperimentalTime::class)
private fun epochNowMs(): Long = Clock.System.now().toEpochMilliseconds()

@Composable
private fun ranForText(record: WorkerRecord): String {
    val words = wordsNow()
    val running = record.inFlight
    val launch = record.launchTime
    val now by produceState(epochNowMs(), running, launch) {
        value = epochNowMs()
        while (running) {
            // Wake on the next whole second of run time so the figure turns over on time.
            val intoSecond = (value - launch).mod(1_000L)
            delay(1_000L - intoSecond)
            value = epochNowMs()
        }
    }
    val ms = ((record.closeTime ?: now) - launch).coerceAtLeast(0L)
    return clock(words, ms)
}

@Composable
private fun UsageFigures(units: Long, calls: Int) {
    val tally = tokenTally(units)
    val heard = listOfNotNull(
        if (units > 0) stringResource(Str.tally_day_tokens, tally) else null,
        if (calls > 0) pluralStringResource(Plural.worker_action_calls, calls, calls) else null,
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

private const val TASK_FOLD_CHARS = 240
private const val TASK_FOLD_LINES = 4
private const val LIST_EMPTY_KEY = "\u0000worker-list:empty"
private const val LIST_ASKS_KEY = "\u0000worker-list:asks"

private fun isLongTask(text: String): Boolean = text.length > TASK_FOLD_CHARS || text.lines().size > TASK_FOLD_LINES

@Composable
internal fun AgentTranscript(hub: Station, sessionId: String, agentId: String, feed: AgentFeed, top: Dp, source: Modifier) {
    val rows = feed.rows
    val split = remember(rows) { Asks.split(rows) }
    val drawn = split.first
    val asks = split.second

    // Opening the page is a fresh start at the end: no scroll place or following is brought back from saved state.
    val listState = remember(sessionId, agentId) { LazyListState() }
    val follower = remember(sessionId, agentId) { EndFollower() }
    KeepEndInView(listState, follower, drawn, asks)

    val subdued = LocalMovement.current.subdued
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    LazyColumn(
        modifier = Modifier.fillMaxSize().then(source).nestedScroll(follower.watch),
        state = listState,
        contentPadding = screenPadding(top = top + 12.dp, bottom = navBottom + 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (drawn.isEmpty()) {
            item(key = LIST_EMPTY_KEY) {
                EmptyFeedItem(feed, Modifier.fillMaxWidth().moving(this, subdued))
            }
        }
        itemsIndexed(drawn, key = { _, row -> row.rowId }) { index, row ->
            val modifier = Modifier.fillMaxWidth().moving(this, subdued)
            if (index == 0 && row is Post.Mine) AgentTaskCard(row, modifier) else TranscriptPost(hub, sessionId, row, modifier)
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

/**
 * Who is moving the list. Only the person's scrolling may stop the following; this code's own jumps never do, however
 * they end. `ownScrolls` is plain memory, counted only around this code's own scroll calls.
 */
private class EndFollower {
    val following = mutableStateOf(true)
    /** The person has scrolled since the last time a scroll of theirs settled. */
    val personMoved = mutableStateOf(false)
    /** Bumped each time a person's scroll settles, so a follow that was held off for it runs again. */
    val settled = mutableIntStateOf(0)
    var ownScrolls = 0

    /** Drags, flings and the wheel pass through here; this code's own scroll calls never do. */
    val watch = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            personMoved.value = true
            return Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            personMoved.value = true
            return Velocity.Zero
        }
    }

    suspend fun <T> own(block: suspend () -> T): T {
        ownScrolls++
        try {
            return block()
        } finally {
            ownScrolls--
        }
    }
}

/** Keeps the end of the list in view while following, like a terminal; the person letting go short of the end stops it. */
@Composable
private fun KeepEndInView(listState: LazyListState, follower: EndFollower, drawn: List<Post>, asks: List<Post.Permit>) {
    LaunchedEffect(listState, follower) {
        snapshotFlow { Triple(listState.isScrollInProgress, follower.personMoved.value, listState.canScrollForward) }
            .collect { (scrolling, personMoved, canGoOn) ->
                when {
                    // A scroll that isn't one of this code's own (a scrollbar, keys, an accessibility action) is the person's.
                    scrolling -> if (follower.ownScrolls == 0) follower.personMoved.value = true
                    personMoved -> {
                        follower.following.value = !canGoOn
                        follower.personMoved.value = false
                        follower.settled.intValue++
                    }
                    // Back at the end, however it got there: follow again.
                    !follower.following.value && !canGoOn -> follower.following.value = true
                }
            }
    }

    val itemCount = drawn.size.coerceAtLeast(1) + if (asks.isEmpty()) 0 else 1
    val lastThing: Any? = if (asks.isNotEmpty()) asks else drawn.lastOrNull()
    val following = follower.following.value
    LaunchedEffect(listState, follower, itemCount, lastThing, following, follower.settled.intValue) {
        if (!following) return@LaunchedEffect
        // Settle a few frames: the new rows are composed and measured first, and a last item still growing is caught.
        repeat(FOLLOW_FRAMES) { frame ->
            withFrameNanos { }
            if (follower.personMoved.value || (listState.isScrollInProgress && follower.ownScrolls == 0)) return@LaunchedEffect
            if (frame == 0) follower.own { listState.scrollToItem(itemCount - 1) }
            // The last item may be taller than the view: bring its end in.
            var tries = 0
            while (listState.canScrollForward && tries++ < 4) follower.own { listState.scrollBy(100_000f) }
        }
    }
}

private const val FOLLOW_FRAMES = 3

internal enum class AgentEmpty { Loading, Starting, Error, Nothing }

internal fun agentEmpty(loaded: Boolean, error: String?, starting: Boolean): AgentEmpty = when {
    !loaded && starting -> AgentEmpty.Starting
    error != null -> AgentEmpty.Error
    !loaded -> AgentEmpty.Loading
    else -> AgentEmpty.Nothing
}

@Composable
private fun EmptyFeedItem(feed: AgentFeed, modifier: Modifier) {
    when (agentEmpty(feed.loaded, feed.error, feed.starting)) {
        AgentEmpty.Loading -> BusyLine(stringResource(Str.pulling_dialogue), modifier)
        AgentEmpty.Starting -> BusyLine(stringResource(Str.worker_booting), modifier)
        AgentEmpty.Error -> Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Prose(feed.error.orEmpty(), style = Lettering.main, color = Hue.alarm)
            Button(text = stringResource(Str.redo_attempt), onClick = { feed.tryAgain() })
        }
        AgentEmpty.Nothing -> Prose(
            stringResource(Str.worker_blank),
            modifier.padding(vertical = 16.dp),
            style = Lettering.fine,
            color = Hue.textDim,
        )
    }
}

// ─── The task ───────────────────────────────────────────────────────────────

@Composable
private fun AgentTaskCard(row: Post.Mine, modifier: Modifier) {
    val text = row.content
    val long = isLongTask(text)
    var folded by rememberSaveable(row.rowId) { mutableStateOf(true) }
    val hint = stringResource(if (folded) Str.display_all else Str.shrink)
    val subdued = LocalMovement.current.subdued
    KitScreen {
        Card(
            modifier = modifier
                .heightIn(min = 48.dp)
                .animateContentSize(if (subdued) snap() else tween(Easing.UNVEIL, easing = Easing.Swift)),
            onClick = if (long) ({ folded = !folded }) else null,
            onClickLabel = if (long) hint else null,
        ) {
            Prose(stringResource(Str.worker_task), style = Lettering.caption, color = Hue.textDim)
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
