package com.prudnikweb.hypernova.ui.files

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import com.prudnikweb.hypernova.data.files.clampTextZoom

/** The longest a two-finger tap may last, from the first finger down to the last one up. */
internal const val TwoFingerTapMs = 300L

/**
 * Two fingers on text: a pinch changes the text zoom live ([onLive]) and reports it once when the last finger lifts
 * ([onDone], with null when it didn't change); a two-finger double tap resets it ([onReset]).
 *
 * Events are read on the `Initial` pass, so the lists underneath never see them: while two fingers are down they are
 * all consumed, and nothing scrolls, taps or selects. One finger is left alone entirely.
 */
internal fun Modifier.textPinch(
    zoomNow: () -> Float,
    onLive: (Float) -> Unit,
    onDone: (Float?) -> Unit,
    onReset: () -> Unit,
): Modifier = composed {
    val currentZoom by rememberUpdatedState(zoomNow)
    val live by rememberUpdatedState(onLive)
    val done by rememberUpdatedState(onDone)
    val reset by rememberUpdatedState(onReset)
    pointerInput(Unit) {
        // When the last two-finger tap ended, for spotting the second of a double tap; -1 when there's none pending.
        var lastTapEnd = -1L
        awaitEachGesture {
            val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val downAt = first.uptimeMillis
            val slop = viewConfiguration.touchSlop
            val origins = HashMap<PointerId, androidx.compose.ui.geometry.Offset>()
            origins[first.id] = first.position
            var twoFingers = false
            var most = 1
            var moved = false
            var startZoom = 1f
            var stretch = 1f
            var zoom = 1f
            var endAt = downAt
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                for (c in event.changes) {
                    if (c.pressed && c.id !in origins) origins[c.id] = c.position
                    val origin = origins[c.id]
                    if (c.pressed && origin != null && (c.position - origin).getDistance() > slop) moved = true
                }
                val pressed = event.changes.count { it.pressed }
                if (pressed > most) most = pressed
                if (!twoFingers && pressed >= 2) {
                    twoFingers = true
                    startZoom = currentZoom()
                    zoom = startZoom
                }
                if (twoFingers) {
                    if (pressed >= 2) {
                        stretch *= event.calculateZoom()
                        val next = clampTextZoom(startZoom * stretch)
                        if (next != zoom) {
                            zoom = next
                            live(zoom)
                        }
                    }
                    event.changes.forEach { it.consume() }
                }
                if (event.changes.none { it.pressed }) {
                    endAt = event.changes.maxOf { it.uptimeMillis }
                    break
                }
            }
            if (!twoFingers) {
                lastTapEnd = -1L
                return@awaitEachGesture
            }
            val tap = most == 2 && !moved && endAt - downAt <= TwoFingerTapMs
            if (tap) {
                done(null)
                if (lastTapEnd >= 0 && downAt - lastTapEnd <= viewConfiguration.doubleTapTimeoutMillis) {
                    lastTapEnd = -1L
                    reset()
                } else {
                    lastTapEnd = endAt
                }
            } else {
                lastTapEnd = -1L
                done(if (zoom != startZoom) zoom else null)
            }
        }
    }
}
