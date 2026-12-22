package io.github.ljmerza.nebrio.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.Prefs

/**
 * How wide the side pane beside the chat is, kept on this computer. One width for whatever the pane holds, as there's
 * one pane: the session sheet and What changed. The window's own file ([Zoom.PREFS]), since forgetting a server
 * mustn't forget it.
 */
class SideWidth(private val prefs: Prefs) {
    var width: Dp by mutableStateOf(read())
        private set

    /**
     * The pane [to] wide while the line is dragged, kept between [MIN] and [MAX], and at most [most] where the window has less
     * room (the chat keeps its own). Not saved until [keep].
     */
    fun set(to: Dp, most: Dp = MAX) {
        width = to.coerceIn(MIN, most.coerceIn(MIN, MAX))
    }

    /** The width as it is, saved. */
    fun keep() {
        prefs.edit().putInt(KEY, width.value.toInt()).apply()
    }

    /** The drag's pane width after the pointer moved left by [dx] (right, if negative), [DragRoom] being what the window has. */
    fun widen(dx: Dp, room: DragRoom) {
        set(width + widenBy(dx, room), room.most)
    }

    private fun read(): Dp {
        val saved = if (prefs.contains(KEY)) prefs.getInt(KEY, 0) else return DEFAULT
        // A hand-edited file: not a width to draw a pane at.
        return saved.dp.takeIf { it in MIN..MAX } ?: DEFAULT
    }

    companion object {
        /**
         * How much wider the pane must be for its line to follow a pointer that moved left by [dx] (right, if negative). The block of
         * list, chat and pane is centered in a window that has more room than it takes, so while it has some [DragRoom.slack] the line moves
         * only half as far as the pane grows; and while the chat is squeezed ([DragRoom.squeeze]) a pane gives its width back
         * to the chat, the line moving as far as it shrinks.
         */
        fun widenBy(dx: Dp, room: DragRoom): Dp {
            if (dx >= 0.dp) return if (dx <= room.slack / 2) dx * 2 else dx + room.slack / 2
            val back = -dx
            return -(if (back <= room.squeeze) back else room.squeeze + (back - room.squeeze) * 2)
        }

        /** Narrowest the pane goes: the sheet's tabs and a diff's lines are still readable. */
        val MIN = 440.dp
        /** Widest it goes, whatever the window: a list and a file's lines side by side, with room. */
        val MAX = 1200.dp
        /** The width at the first start: the sheet's, with all its tabs in view. */
        val DEFAULT = 580.dp
        private const val KEY = "sidePaneDp"
    }
}

/**
 * What the window leaves a drag of the pane's line to work with: [slack], the width the window has beyond the block of list, chat
 * and pane; [squeeze], how far the chat is under its own full width; [most], the widest the pane may be, the chat keeping its room.
 */
class DragRoom(val slack: Dp, val squeeze: Dp, val most: Dp)
