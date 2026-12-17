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

// ─── The page ───────────────────────────────────────────────────────────────

@Composable
private fun AgentPage(hub: Station, chat: Chat, sessionId: String, agentId: String, onBack: () -> Unit) {
    val record = hub.workers(sessionId).workers[agentId]
    val feed = rememberAgentFeed(hub, sessionId, agentId)

    ScreenFrame(
        sourceKey = "agent:$sessionId:$agentId",
        title = record?.caption ?: stringResource(R.string.worker_caption),
        onBack = onBack,
        subtitleContent = { AgentByline(record, chat.name) },
        below = { AgentStateStrip(record, feed.asking) },
    ) { top, source ->
        AgentTranscript(hub, sessionId, agentId, feed, top, source)
    }
}
