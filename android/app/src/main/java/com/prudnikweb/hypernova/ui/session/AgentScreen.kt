// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.session

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import com.prudnikweb.hypernova.ui.components.Activity
import com.prudnikweb.hypernova.data.AgentStarting
import com.prudnikweb.hypernova.data.AgentState
import com.prudnikweb.hypernova.ui.chat.AskStack
import com.prudnikweb.hypernova.ui.chat.Asks
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.FitRow
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.ui.components.KitScreen
import androidx.lifecycle.Lifecycle
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.ui.components.LoadingLine
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.ui.components.NoPart
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.ScreenScaffold
import com.prudnikweb.hypernova.ui.components.Seam
import com.prudnikweb.hypernova.ui.components.Stamp
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.data.WAgent
import com.prudnikweb.hypernova.data.WEvent
import com.prudnikweb.hypernova.data.agentState
import com.prudnikweb.hypernova.ui.chat.clock
import com.prudnikweb.hypernova.ui.components.fitPart
import com.prudnikweb.hypernova.ui.chat.kindLabel
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.ui.components.screenPadding
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.ui.chat.tokensFigure

/** What an agent's screen shows while it has no transcript rows. */
internal enum class AgentEmpty { Loading, Starting, Error, Nothing }

/** [loaded]: an answer came. */
internal fun agentEmpty(loaded: Boolean, error: String?, starting: Boolean): AgentEmpty = when {
    starting && !loaded -> AgentEmpty.Starting
    error != null -> AgentEmpty.Error
    !loaded -> AgentEmpty.Loading
    else -> AgentEmpty.Nothing
}

/** What the screen keeps per (session id, agent id). */
private class AgentLoad {
    var events by mutableStateOf<List<WEvent>?>(null)
    var error by mutableStateOf<String?>(null)
    var starting by mutableStateOf(false)
    var retry by mutableIntStateOf(0)
}

private const val ASK_EVERY_MS = 1500L
private const val TICK_MS = 1000L
private const val TASK_LONG_CHARS = 240
private const val TASK_FOLDED_LINES = 4

@OptIn(kotlin.time.ExperimentalTime::class)
private fun nowMs(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()

private fun agentOf(hub: Hub, sessionId: String, agentId: String): WAgent? = hub.agents(sessionId).agents[agentId]

@Composable
fun AgentScreen(hub: Hub, sessionId: String, agentId: String, onBack: () -> Unit) {
    LaunchedEffect(sessionId) { hub.opened(sessionId) }
    val session = hub.session(sessionId)
    if (session == null) {
        if (macAway(hub)) {
            WaitingForMac(hub, onBack)
        } else {
            val back by rememberUpdatedState(onBack)
            LaunchedEffect(sessionId) { back() }
        }
        return
    }

    val load = remember(sessionId, agentId) { AgentLoad() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentLifecycle by rememberUpdatedState(lifecycle)

    LaunchedEffect(sessionId, agentId, load.retry) {
        while (true) {
            currentLifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) }
            val answer = hub.agentEvents(sessionId, agentId)
            val failure = answer.exceptionOrNull()
            when {
                failure == null -> {
                    load.events = answer.getOrNull().orEmpty()
                    load.error = null
                    load.starting = false
                }
                failure is AgentStarting -> {
                    load.starting = true
                    load.error = null
                }
                else -> {
                    load.starting = false
                    if (load.events == null) load.error = failure.message ?: ""
                    snapshotFlow { hub.link.state }.first { it == LinkState.Connected }
                }
            }
            val running = agentOf(hub, sessionId, agentId)?.running == true
            if (!running && !load.starting) {
                snapshotFlow { agentOf(hub, sessionId, agentId)?.running == true }.first { it }
            } else {
                delay(ASK_EVERY_MS)
            }
        }
    }

    val agent = agentOf(hub, sessionId, agentId)
    val events = load.events
    val rows = if (events == null) emptyList() else hub.agentTranscript(sessionId, agentId, events)
    val (chat, asks) = Asks.split(rows)
    val asking = rows.any { it is Item.Approval && it.resolved == null }
    val running = agent?.running == true
    val state = agent?.let { agentState(it.status) }

    // Following the end.
    val listState = rememberLazyListState()
    var following by rememberSaveable(agentId) { mutableStateOf(true) }
    LaunchedEffect(listState) {
        var wasScrolling = false
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (wasScrolling && !scrolling) following = !listState.canScrollForward
            wasScrolling = scrolling
        }
    }
    val lastIndex = chat.size - (if (asks.isEmpty()) 1 else 0)
    LaunchedEffect(rows.size, rows.lastOrNull()?.key) {
        if (following && rows.isNotEmpty() && lastIndex >= 0) listState.scrollToItem(lastIndex, Int.MAX_VALUE)
    }

    // Its time.
    var shown by remember(sessionId, agentId) { mutableLongStateOf(0L) }
    val startedAt = agent?.startedAt
    val endedAt = agent?.endedAt
    LaunchedEffect(startedAt, endedAt, running) {
        if (startedAt == null) {
            shown = 0L
            return@LaunchedEffect
        }
        shown = ((endedAt ?: nowMs()) - startedAt).coerceAtLeast(0L)
        if (running) {
            while (true) {
                delay(TICK_MS)
                shown = (nowMs() - startedAt).coerceAtLeast(0L)
            }
        }
    }

    val resources = LocalContext.current.resources
    val kindWords = stringResource(R.string.agent_kind, kindLabel(agent?.type ?: "agent"))
    val said = stringResource(R.string.agent_subtitle_said, kindWords, session.name)

    ScreenScaffold(
        sourceKey = "agent:$sessionId:$agentId",
        title = agent?.label ?: stringResource(R.string.agent_label),
        subtitleContent = {
            Row(
                Modifier.heightIn(min = 18.dp).clearAndSetSemantics { contentDescription = said },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HText(kindWords.uppercase(), style = Type.label, color = HN.inkDim, maxLines = 1)
                Spacer(Modifier.width(8.dp))
                HText(session.name, style = Type.monoSmall, color = HN.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        onBack = onBack,
        below = {
            val label = when {
                asking && running -> stringResource(R.string.state_needs_you)
                state == AgentState.Running -> stringResource(R.string.state_working)
                state == AgentState.Done -> stringResource(R.string.agent_state_done)
                state == AgentState.Failed -> stringResource(R.string.agent_state_failed)
                state == AgentState.Stopped -> stringResource(R.string.agent_state_stopped)
                else -> stringResource(R.string.agent_label)
            }
            val tokens = agent?.tokens ?: 0L
            val tools = agent?.toolUses ?: 0
            val trail: (@Composable () -> Unit)? = if (agent != null && (tokens > 0 || tools > 0)) {
                {
                    val phrases = buildList {
                        if (tokens > 0) add(stringResource(R.string.stats_day_tokens, tokensFigure(tokens)))
                        if (tools > 0) add(pluralStringResource(R.plurals.agent_tool_calls, tools, tools))
                    }.joinToString(", ")
                    FitRow(
                        parts = listOf(
                            if (tokens > 0) fitPart({ Stamp(Glyph.Token, tokensFigure(tokens)) }) else NoPart,
                            if (tools > 0) fitPart({ Stamp(Glyph.Tool, tools.toString()) }) else NoPart,
                        ),
                        giveWay = intArrayOf(1),
                        modifier = Modifier.clearAndSetSemantics { contentDescription = phrases },
                        gap = 10.dp,
                    )
                }
            } else null
            Seam(
                label = label,
                line = false,
                after = if (agent != null) clock(resources, shown) else null,
                trailContent = trail,
                activity = when {
                    asking && running -> Activity.Alert
                    running -> Activity.Live
                    else -> Activity.Rest
                },
                color = when {
                    asking && running -> HN.amber
                    running -> HN.accentDim
                    state == AgentState.Failed -> HN.danger
                    else -> HN.inkMuted
                },
            )
        },
    ) { top, source ->
        val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        LazyColumn(
            modifier = Modifier.fillMaxSize().then(source),
            state = listState,
            contentPadding = screenPadding(top = top + 8.dp, bottom = bottomInset + 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            if (rows.isEmpty()) {
                item(key = "empty") {
                    when (agentEmpty(load.events != null, load.error, load.starting)) {
                        AgentEmpty.Loading -> LoadingLine(stringResource(R.string.loading_conversation), Modifier.padding(top = 8.dp))
                        AgentEmpty.Starting -> LoadingLine(stringResource(R.string.agent_starting), Modifier.padding(top = 8.dp))
                        AgentEmpty.Error -> Column(Modifier.padding(top = 8.dp)) {
                            HText(load.error.orEmpty(), style = Type.body, color = HN.danger)
                            Spacer(Modifier.height(12.dp))
                            Button(stringResource(R.string.try_again), onClick = {
                                load.error = null
                                load.retry++
                            })
                        }
                        AgentEmpty.Nothing -> HText(
                            stringResource(R.string.agent_empty),
                            Modifier.padding(top = 8.dp),
                            style = Type.small,
                            color = HN.inkDim,
                        )
                    }
                }
            }
            chat.forEachIndexed { index, row ->
                item(key = row.key) {
                    val m = Modifier.fillMaxWidth().animateItem()
                    if (index == 0 && row is Item.User) Task(row, m) else TranscriptItem(hub, sessionId, row, m)
                }
            }
            if (asks.isNotEmpty()) {
                item(key = "asks") {
                    AskStack(asks, Modifier.fillMaxWidth().animateItem()) { ask, m ->
                        TranscriptItem(hub, sessionId, ask, m.fillMaxWidth())
                    }
                }
            }
        }
    }
}

/** What the agent was asked: folded, as the task it is. */
@Composable
private fun Task(row: Item.User, modifier: Modifier) {
    var open by rememberSaveable(row.key) { mutableStateOf(false) }
    val text = row.text
    val long = text.length > TASK_LONG_CHARS || text.lines().size > TASK_FOLDED_LINES
    KitScreen {
        Card(
            modifier = modifier,
            onClick = if (long) ({ open = !open }) else null,
            onClickLabel = stringResource(if (open) R.string.collapse else R.string.show_all),
        ) {
            Column(Modifier.animateContentSize(tween(Motion.REVEAL, easing = Motion.Expo))) {
                HText(stringResource(R.string.agent_task).uppercase(), style = Type.label, color = HN.inkDim, maxLines = 1)
                Spacer(Modifier.height(6.dp))
                if (open) {
                    HText(text, style = Type.body, color = HN.inkMuted)
                } else {
                    HText(text, style = Type.body, color = HN.inkMuted, maxLines = TASK_FOLDED_LINES, overflow = TextOverflow.Ellipsis)
                }
                if (long) {
                    Spacer(Modifier.height(6.dp))
                    HText(
                        stringResource(if (open) R.string.collapse else R.string.show_all),
                        style = Type.monoSmall,
                        color = HN.inkDim,
                    )
                }
            }
        }
    }
}
