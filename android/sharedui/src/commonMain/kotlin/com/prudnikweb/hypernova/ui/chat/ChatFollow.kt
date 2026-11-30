package com.prudnikweb.hypernova.ui.chat

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.ui.components.LoadingLine
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.platform.stringResource
import kotlin.coroutines.coroutineContext

// ─── chatTail ───────────────────────────────────────────────────────────────

/**
 * What the chat watches on its last items: equal for two versions of one item exactly when nothing that makes it
 * grow has changed. The key comes first with its length, so no two keys can ever give the same value.
 */
internal fun chatTail(item: Post): String {
    val growth = when (item) {
        is Post.Shell -> "T${item.textRows.size},${item.inFlight}"
        is Post.Reply -> "A${item.content.length}"
        is Post.Permit -> "P${item.incomplete}," + (item.settled?.let { "+$it" } ?: "-")
        is Post.Mine -> "U${item.printout.size}," + (item.delivery?.name ?: "-")
        is Post.WorkerCard -> "G${item.worker.condition.name},${item.under.size}"
        is Post.PipelineCard -> "W${item.pipeline.condition.name},${item.pipeline.stages.sumOf { it.workers.size }}"
        else -> ""
    }
    return "${item.rowId.length}:${item.rowId}$growth"
}

// ─── glide ──────────────────────────────────────────────────────────────────

private const val GLIDE_NANOS = 360_000_000L

/** A frame this close before a move is due counts as due. */
private const val EARLY_NANOS = 2_000_000L

/** After a move, frames are asked for again this long before the next one is due. */
private const val WAKE_LEAD_NANOS = 12_000_000L

/**
 * Moves [scrollBy] by [dist], easing out with [Motion.Expo] over 360 ms × [scale], but at most [fps] times a second;
 * between moves it sleeps instead of waiting on every frame.
 */
internal suspend fun glide(dist: Float, fps: Int, scale: Float, scrollBy: (Float) -> Float, frame: suspend () -> Long) {
    if (scale <= 0f) {
        scrollBy(dist)
        return
    }
    val duration = (GLIDE_NANOS * scale.toDouble()).toLong().coerceAtLeast(1L)
    val step = 1_000_000_000L / fps.coerceAtLeast(1)
    val start = frame()
    val end = start + duration
    var moved = 0f
    var nextDue = start + step
    var now = start
    while (true) {
        val wakeAt = minOf(nextDue, end) - WAKE_LEAD_NANOS
        if (wakeAt > now) delay((wakeAt - now) / 1_000_000L)
        now = frame()
        if (now < nextDue - EARLY_NANOS) continue
        if (now >= end) {
            scrollBy(dist - moved)
            return
        }
        val fraction = (now - start).toFloat() / duration
        val target = dist * Motion.Expo.transform(fraction.coerceIn(0f, 1f))
        moved += scrollBy(target - moved)
        nextDue = maxOf(nextDue + step, now + step - EARLY_NANOS)
    }
}

// ─── followTail ─────────────────────────────────────────────────────────────

/** Brings the end of [list]'s last item into view: a glide when it is near, a jump when it is far. */
internal suspend fun followTail(list: LazyListState, fps: Int, reduced: Boolean) {
    withFrameNanos { }
    val info = list.layoutInfo
    val count = info.totalItemsCount
    if (count == 0) return
    val last = info.visibleItemsInfo.lastOrNull { it.index == count - 1 }
    if (last == null) {
        // Far from the end: the list stops at its end, so an offset past any item's size lands there.
        list.scrollToItem(count - 1, JUMP_PAST_END)
        return
    }
    val below = last.offset + last.size - (info.viewportEndOffset - info.afterContentPadding)
    if (below <= 0) return
    val scale = if (reduced) 0f else coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
    list.scroll {
        glide(below.toFloat(), fps, scale, { scrollBy(it) }, { withFrameNanos { it } })
    }
}

/** Large enough to pass the end of any item, small enough to stay clear of overflow in the list's arithmetic. */
private const val JUMP_PAST_END = Int.MAX_VALUE / 4

// ─── The fade a new row comes in with ───────────────────────────────────────

internal val ItemFadeIn: FiniteAnimationSpec<Float> = tween(durationMillis = Motion.DIALOG, delayMillis = 0, easing = LinearEasing)

// ─── Show earlier ───────────────────────────────────────────────────────────

/** The first line of a long chat whose start isn't loaded: a quiet button, or a loading line while it loads. */
@Composable
internal fun ShowEarlier(loading: Boolean, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
        if (loading) {
            LoadingLine(stringResource(Str.earlier_loading))
        } else {
            Button(stringResource(Str.earlier_show), onClick, kind = ButtonKind.Quiet)
        }
    }
}
