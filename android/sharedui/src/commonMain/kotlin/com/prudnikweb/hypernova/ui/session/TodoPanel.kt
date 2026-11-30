// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.ui.components.Activity
import com.prudnikweb.hypernova.data.ChatCalls
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.ui.components.Planet
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Task
import com.prudnikweb.hypernova.data.TaskStatus
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.platform.stringResource

// ─── Asking the server ──────────────────────────────────────────────────────

/** Claude Code's to-do tools: only their rows make the list be asked for again. */
private val todoVerbs = setOf("TodoWrite", "TaskCreate", "TaskUpdate")

/** How long after a to-do row changes before asking: the tool's result lands on the server a moment later. */
private const val TODO_SETTLE_MS = 300L

/**
 * The session's to-do list: asked for when it starts and whenever its to-do tool rows change; an all-Done list
 * answers empty.
 */
@Composable
internal fun rememberTodos(
    sessionId: String,
    items: List<Post>,
    load: suspend (String) -> Result<List<Task>> = ChatCalls::tasks,
): List<Task> {
    // The to-do rows as they stand: a new list with the same rows in the same states is equal, so it asks nothing.
    val rows = items.mapNotNull { item -> (item as? Post.Call)?.takeIf { it.action in todoVerbs }?.let { it.rowId to it.inFlight } }
    var loaded by remember(sessionId) { mutableStateOf(emptyList<Task>()) }
    val started = remember(sessionId) { booleanArrayOf(false) }
    val currentLoad by rememberUpdatedState(load)
    LaunchedEffect(sessionId, rows) {
        if (started[0] && rows.isNotEmpty()) delay(TODO_SETTLE_MS)
        started[0] = true
        currentLoad(sessionId).onSuccess { loaded = it }
    }
    return if (loaded.all { it.standing == TaskStatus.Finished }) emptyList() else loaded
}

// ─── The rows ───────────────────────────────────────────────────────────────

/** The current item: the first Active one, else the first Pending one; -1 for none. */
private fun currentTodo(todos: List<Task>): Int {
    val active = todos.indexOfFirst { it.standing == TaskStatus.Ongoing }
    return if (active >= 0) active else todos.indexOfFirst { it.standing == TaskStatus.Awaiting }
}

/** One row per to-do, keyed apart from the status bar's other rows. */
internal fun LazyListScope.todoRows(todos: List<Task>) {
    val current = currentTodo(todos)
    itemsIndexed(todos, key = { _, todo -> "todo:" + todo.ref }) { index, todo ->
        TodoLine(todo, index == current)
    }
}

private val markColumn = 20.dp
private val rowShape = RoundedCornerShape(6.dp)
private const val WASH_ALPHA = 0.10f

@Composable
private fun TodoLine(todo: Task, current: Boolean) {
    val done = todo.standing == TaskStatus.Finished
    val words = if (!done && current) todo.ongoing ?: todo.content else todo.content
    val description = when {
        done -> stringResource(Str.chat_todo_done) + ": " + todo.content
        current -> stringResource(Str.chat_todo_now) + ": " + words
        else -> todo.content
    }
    val lineHeight = with(LocalDensity.current) { Type.small.lineHeight.toDp() }
    Row(
        Modifier
            .fillMaxWidth()
            // One node for TalkBack: the drawn words merge up into it, and it carries the description too.
            .semantics(mergeDescendants = true) { contentDescription = description }
            .then(if (current && !done) Modifier.background(HN.accent.copy(alpha = WASH_ALPHA), rowShape) else Modifier)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // The mark says nothing of its own: the row's description already tells its state.
        Box(Modifier.width(markColumn).height(lineHeight).clearAndSetSemantics {}, contentAlignment = Alignment.CenterStart) {
            when {
                done -> Icon(Glyph.Check, size = 12.dp, color = HN.accentDim)
                current -> Planet(Activity.Live)
                else -> WaitingRing()
            }
        }
        HText(
            words,
            Modifier.weight(1f),
            style = if (done) Type.small.copy(textDecoration = TextDecoration.LineThrough) else Type.small,
            color = when {
                done -> HN.inkDim
                current -> HN.ink
                else -> HN.inkMuted
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A to-do still waiting: a small hollow ring. */
@Composable
private fun WaitingRing() {
    Canvas(Modifier.padding(start = 2.dp).size(10.dp)) {
        val stroke = 1.25.dp.toPx()
        drawCircle(HN.inkGhost, radius = (size.minDimension - stroke) / 2, style = Stroke(stroke))
    }
}

// ─── The checklist ──────────────────────────────────────────────────────────

/** About five compact rows (24 dp each and their gaps), then it scrolls; plus the panel's clear band. */
private val checklistMaxHeight = 24.dp * 5 + 2.dp * 4 + 8.dp

/** The to-do list on its own: about five rows tall, keeping its current item in view. */
@Composable
internal fun TodoChecklist(todos: List<Task>, modifier: Modifier = Modifier) {
    val list = rememberLazyListState()
    val current = currentTodo(todos)
    LaunchedEffect(current) {
        if (current >= 2) list.animateScrollToItem(current - 1)
    }
    LazyColumn(
        modifier.fillMaxWidth().heightIn(max = checklistMaxHeight).panelViewport(list),
        state = list,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        todoRows(todos)
    }
}

// ─── The panel's window ─────────────────────────────────────────────────────

private val clearBand = 8.dp
private val fadeEdge = 12.dp

/**
 * The window of a list in the opened status bar: an 8 dp band at the bottom kept clear of rows, and edges that fade
 * out where the list has more to show. A list that can't scroll draws with no extra layer.
 */
internal fun Modifier.panelViewport(list: LazyListState): Modifier =
    this.padding(bottom = clearBand).drawWithContent {
        val fadeTop = list.canScrollBackward
        val fadeBottom = list.canScrollForward
        if (!fadeTop && !fadeBottom) {
            drawContent()
            return@drawWithContent
        }
        val edge = fadeEdge.toPx().coerceAtMost(size.height / 2)
        drawIntoCanvas { canvas ->
            canvas.saveLayer(Rect(Offset.Zero, size), Paint())
            drawContent()
            if (fadeTop) {
                drawRect(
                    Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = 0f, endY = edge),
                    size = Size(size.width, edge),
                    blendMode = BlendMode.DstIn,
                )
            }
            if (fadeBottom) {
                drawRect(
                    Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - edge, endY = size.height),
                    topLeft = Offset(0f, size.height - edge),
                    size = Size(size.width, edge),
                    blendMode = BlendMode.DstIn,
                )
            }
            canvas.restore()
        }
    }
