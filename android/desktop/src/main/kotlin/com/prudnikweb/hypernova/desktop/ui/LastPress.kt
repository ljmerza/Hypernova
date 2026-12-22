package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned

/** Where the mouse last went down in what [modifier] is on, for a box that should stand there: what was pressed hears of a click, not where. */
internal class LastPress {
    private var at: Offset? = null
    private var time = 0L
    private var here: LayoutCoordinates? = null

    /** Watches on the way in and takes nothing, so what's under the mouse is pressed as ever. */
    val modifier: Modifier = Modifier.onGloballyPositioned { here = it }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.type == PointerEventType.Press) {
                    at = here?.takeIf { it.isAttached }?.localToWindow(e.changes.first().position)
                    time = System.nanoTime()
                }
            }
        }
    }

    /** The place in the window, of a press that belongs to what's being opened now; null when the last one was too long ago to (the keys did it). */
    fun justNow(): Offset? = at.takeIf { System.nanoTime() - time < CLICK_NANOS }

    private companion object {
        const val CLICK_NANOS = 3_000_000_000L
    }
}
