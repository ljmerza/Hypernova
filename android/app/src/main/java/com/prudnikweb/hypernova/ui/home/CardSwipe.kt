package com.prudnikweb.hypernova.ui.home

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.Chat
import android.view.HapticFeedbackConstants
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import androidx.compose.ui.platform.LocalView
import com.prudnikweb.hypernova.data.MenuOffer
import com.prudnikweb.hypernova.R
import androidx.compose.ui.res.stringResource
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign

internal enum class CardSwipe {
    Open, Stop, Delete, Rename, Restart, MarkRead;

    companion object {
        fun of(group: HomeGroup, s: Chat): CardSwipe? = smartSwipe(group, s) { MenuOffer.of(it) }

        fun of(choice: SwipeChoice, group: HomeGroup, s: Chat, unread: Boolean): CardSwipe? =
            chosenSwipe(choice, group, s, unread) { MenuOffer.of(it) }
    }
}

// The rules behind CardSwipe.of, with the menu passed in so tests can count how often it is asked.

internal fun smartSwipe(group: HomeGroup, s: Chat, menu: (Chat) -> MenuOffer): CardSwipe? = when (group) {
    HomeGroup.NeedsInput -> CardSwipe.Open
    HomeGroup.Working -> null
    HomeGroup.ReadyForReview, HomeGroup.Completed -> {
        val m = menu(s)
        when {
            m.stop -> CardSwipe.Stop
            m.delete -> CardSwipe.Delete
            else -> null
        }
    }
}

internal fun chosenSwipe(
    choice: SwipeChoice,
    group: HomeGroup,
    s: Chat,
    unread: Boolean,
    menu: (Chat) -> MenuOffer,
): CardSwipe? = when (choice) {
    SwipeChoice.Smart -> smartSwipe(group, s, menu)
    SwipeChoice.Open -> CardSwipe.Open
    SwipeChoice.Stop -> CardSwipe.Stop.takeIf { menu(s).stop }
    SwipeChoice.Delete -> CardSwipe.Delete.takeIf { menu(s).delete }
    SwipeChoice.Rename -> CardSwipe.Rename.takeIf { menu(s).rename }
    SwipeChoice.Restart -> CardSwipe.Restart.takeIf { menu(s).restart }
    SwipeChoice.MarkRead -> CardSwipe.MarkRead.takeIf { unread }
    SwipeChoice.Nothing -> null
}

private val CardSwipe.word: Int
    get() = when (this) {
        CardSwipe.Open -> R.string.swipe_open
        CardSwipe.Stop -> R.string.session_stop
        CardSwipe.Delete -> R.string.session_remove_short
        CardSwipe.Rename -> R.string.session_rename
        CardSwipe.Restart -> R.string.session_restart
        CardSwipe.MarkRead -> R.string.swipe_mark_read
    }

private val CardSwipe.spoken: Int
    get() = if (this == CardSwipe.Open) R.string.open_session else word

private val CardSwipe.hue: Color
    get() = when (this) {
        CardSwipe.Open, CardSwipe.MarkRead -> Hue.highlight
        CardSwipe.Stop, CardSwipe.Restart -> Hue.caution
        CardSwipe.Delete -> Hue.alarm
        CardSwipe.Rename -> Hue.text
    }

// ─── The gesture's numbers ──────────────────────────────────────────────────

/** How far, as a share of the card's width, the card must slide for letting go to act. */
internal const val SWIPE_THRESHOLD = 0.36f

/** Toward a way with no action the card follows this share of the finger, up to [GIVE_CAP]. */
private const val GIVE_FRACTION = 0.12f
private val GIVE_CAP = 24.dp

/** A flick acts when the finger leaves this fast (per second) after the card has slid at least [FLING_MIN_SLIDE]. */
private val FLING_SPEED = 900.dp
private val FLING_MIN_SLIDE = 16.dp

/** The uncovered strip's wash, the card's corners, and the word's inset from the uncovered edge. */
private const val WASH = 1f / 7f
private val CARD_CORNER = 16.dp
private val WORD_INSET = 22.dp

/** The word starts to show at this share of the threshold and is whole at the threshold. */
private const val WORD_FADE_FROM = 0.3f

/** Where the card sits for a finger that has travelled [raw] px (negative: left). */
internal fun slideFor(raw: Float, width: Float, leftOn: Boolean, rightOn: Boolean, giveCap: Float): Float {
    val toward = if (raw < 0f) leftOn else rightOn
    val far = abs(raw)
    val slid = if (toward) min(far, width) else min(far * GIVE_FRACTION, giveCap)
    return slid * sign(raw)
}

/** The finger travel that puts the card at [slide]: used to pick up a card that is still springing back. */
private fun rawFor(slide: Float, leftOn: Boolean, rightOn: Boolean): Float {
    val toward = if (slide < 0f) leftOn else rightOn
    return if (toward) slide else slide / GIVE_FRACTION
}

private class Slide {
    var offset by mutableFloatStateOf(0f)
    var settling: Job? = null
}

@Composable
internal fun cardSwipe(left: CardSwipe?, right: CardSwipe?, onSwipe: (CardSwipe) -> Unit): Modifier {
    if (left == null && right == null) return Modifier

    val latestSwipe by rememberUpdatedState(onSwipe)
    val latestLeft by rememberUpdatedState(left)
    val latestRight by rememberUpdatedState(right)
    val subdued by rememberUpdatedState(LocalMovement.current.subdued)
    val view by rememberUpdatedState(LocalView.current)
    val scope = rememberCoroutineScope()
    val slide = remember { Slide() }

    val leftWord = measuredWord(left)
    val rightWord = measuredWord(right)

    val leftLabel = left?.let { stringResource(it.spoken) }
    val rightLabel = right?.let { stringResource(it.spoken) }
    val actions = buildList {
        if (left != null && leftLabel != null) add(CustomAccessibilityAction(leftLabel) { latestSwipe(left); true })
        if (right != null && rightLabel != null && right != left) {
            add(CustomAccessibilityAction(rightLabel) { latestSwipe(right); true })
        }
    }

    return Modifier
        .semantics { customActions = actions }
        .pointerInput(slide) {
            val tracker = VelocityTracker()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var overSlop = 0f
                val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                    change.consume()
                    overSlop = over
                } ?: return@awaitEachGesture

                slide.settling?.cancel()
                val width = size.width.toFloat()
                val giveCap = GIVE_CAP.toPx()
                fun actionAt(o: Float): CardSwipe? = when {
                    o < 0f -> latestLeft
                    o > 0f -> latestRight
                    else -> null
                }
                fun pastAt(o: Float) = width > 0f && abs(o) >= width * SWIPE_THRESHOLD && actionAt(o) != null

                var raw = rawFor(slide.offset, latestLeft != null, latestRight != null)
                var past = pastAt(slide.offset)
                fun move(dx: Float) {
                    raw += dx
                    val o = slideFor(raw, width, latestLeft != null, latestRight != null, giveCap)
                    slide.offset = o
                    val now = pastAt(o)
                    if (now != past) {
                        past = now
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                }

                tracker.resetTracking()
                tracker.addPosition(start.uptimeMillis, start.position)
                move(overSlop)
                val lifted = try {
                    horizontalDrag(start.id) { change ->
                        tracker.addPosition(change.uptimeMillis, change.position)
                        move(change.positionChange().x)
                        change.consume()
                    }
                } catch (e: CancellationException) {
                    slide.offset = 0f
                    throw e
                }

                if (lifted) {
                    currentEvent.changes.firstOrNull { it.changedToUp() }?.let {
                        tracker.addPosition(it.uptimeMillis, it.position)
                    }
                    val o = slide.offset
                    val v = tracker.calculateVelocity().x
                    val flung = abs(o) >= FLING_MIN_SLIDE.toPx() && abs(v) >= FLING_SPEED.toPx() && sign(v) == sign(o)
                    val chosen = actionAt(o).takeIf { past || flung }
                    if (chosen != null) {
                        if (!past) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        latestSwipe(chosen)
                    }
                }
                settle(slide, scope, subdued)
            }
        }
        .drawBehind {
            val o = slide.offset
            if (o == 0f) return@drawBehind
            val action = (if (o < 0f) left else right) ?: return@drawBehind
            drawUncovered(o, action.hue, if (o < 0f) leftWord else rightWord)
        }
        .graphicsLayer { translationX = slide.offset }
}

private fun settle(slide: Slide, scope: CoroutineScope, subdued: Boolean) {
    if (subdued || slide.offset == 0f) {
        slide.offset = 0f
        return
    }
    slide.settling = scope.launch {
        animate(
            initialValue = slide.offset,
            targetValue = 0f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        ) { value, _ -> slide.offset = value }
    }
}

/** The action's word, upper-cased and laid out once per word and text style. */
@Composable
private fun measuredWord(action: CardSwipe?): TextLayoutResult? {
    if (action == null) return null
    val word = stringResource(action.word).uppercase()
    val style = Lettering.caption
    val measurer = rememberTextMeasurer()
    return remember(word, style, measurer) { measurer.measure(word, style) }
}

private fun DrawScope.drawUncovered(o: Float, hue: Color, word: TextLayoutResult?) {
    val w = size.width
    val span = min(abs(o), w)
    val from = if (o < 0f) w - span else 0f
    clipRect(left = from, right = from + span) {
        drawRoundRect(hue.copy(alpha = hue.alpha * WASH), cornerRadius = CornerRadius(CARD_CORNER.toPx()))
    }
    if (word == null || w <= 0f) return
    val reach = span / (w * SWIPE_THRESHOLD)
    val alpha = ((reach - WORD_FADE_FROM) / (1f - WORD_FADE_FROM)).coerceIn(0f, 1f)
    if (alpha <= 0f) return
    val inset = WORD_INSET.toPx()
    val x = if (o < 0f) w - inset - word.size.width else inset
    val y = (size.height - word.size.height) / 2f
    drawText(word, color = hue, topLeft = Offset(x, y), alpha = alpha)
}
