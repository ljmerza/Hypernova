package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.AgentSettingRefused
import com.prudnikweb.hypernova.data.IsolatedCalls
import com.prudnikweb.hypernova.data.QueuedStart
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.hollowDiamond
import com.prudnikweb.hypernova.ui.console.ConsoleRow
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.theme.atlasConsoleLook
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * The starts that wait for a place on the server (owner, 2026-12-20; docs/PROTOCOL.md, "The queue"): when `hypernova isolated run --queue`
 * finds the limit full, its start waits there and begins by itself. The Sessions list shows each as a quiet row, "queued, 2nd, in <folder>",
 * with an action that takes it out. The server has no topic for it: the list asks every few seconds while it's on screen.
 */

/** How often the queue is asked for while the list is on screen. */
private const val LOOK_MS = 4000L

/** What a server from before the queue, or one that can't run isolated sessions (a Mac), answers: it's left alone from then on. */
private val NO_QUEUE = setOf("not_found", "feature_missing")

/** What the list shows of the queue: the starts that wait now, and the action that takes one out. */
@Stable
class QueuedStarts internal constructor(val items: List<QueuedStart>, val remove: (QueuedStart) -> Unit)

/**
 * The starts waiting on [hub]'s server, while this is on screen, and how to remove one. The server's own words go to [onRefused] when it
 * won't (it began meanwhile, or isn't waiting any more); the list is asked again then. A server with no queue shows none and isn't asked again.
 */
@Composable
fun rememberQueuedStarts(hub: Station, onRefused: (String) -> Unit = {}): QueuedStarts {
    val calls = remember(hub) { IsolatedCalls(hub) }
    var items by remember(hub) { mutableStateOf(emptyList<QueuedStart>()) }
    var again by remember(hub) { mutableIntStateOf(0) }
    val said by rememberUpdatedState(onRefused)
    val isOpen = hub.reach.condition == ReachState.Open
    LaunchedEffect(hub, isOpen, again) {
        if (!isOpen) return@LaunchedEffect
        while (true) {
            val got = calls.queue()
            val e = got.exceptionOrNull()
            if (e is AgentSettingRefused && e.code in NO_QUEUE) {
                items = emptyList()
                return@LaunchedEffect
            }
            got.onSuccess { items = it }
            delay(LOOK_MS)
        }
    }
    val scope = rememberCoroutineScope()
    val remove = remember(calls) {
        { s: QueuedStart ->
            scope.launch {
                calls.removeQueued(s.id)
                    .onSuccess { items = items.filterNot { it.id == s.id } }
                    .onFailure { e -> e.message?.takeIf { it.isNotBlank() }?.let(said) }
                again++
            }
            Unit
        }
    }
    return remember(items, remove) { QueuedStarts(items, remove) }
}

/** [starts] as rows of the list, first to begin first. */
fun LazyListScope.queuedStartItems(starts: List<QueuedStart>, onRemove: (QueuedStart) -> Unit, modifier: Modifier = Modifier) {
    items(starts, key = { "queued:" + it.id }) { QueuedStartRow(it, { onRemove(it) }, modifier) }
}

/**
 * One start that waits: a hollow diamond (it hasn't begun), its task's first line over "queued, 2nd, in parser", and Remove at the end,
 * the one action, with the mouse or the keyboard. A screen reader hears the row whole, with its action.
 */
@Composable
fun QueuedStartRow(start: QueuedStart, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    val look = atlasConsoleLook()
    ConsoleRow(
        start.task.ifBlank { start.folderName }, look, modifier,
        detail = stringResource(Str.iso_queued, start.placeWords, start.folderName),
        lead = {
            Canvas(Modifier.size(12.dp)) {
                hollowDiamond(Offset(size.width / 2f, size.height / 2f), size.width / 2f - 1f, look.dim, 1f)
            }
        },
        trail = { Button(stringResource(Str.iso_queue_remove), onRemove, kind = ButtonKind.Outline) },
    )
}
