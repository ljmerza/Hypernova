package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.home.AgentsMark
import com.prudnikweb.hypernova.ui.home.agentsMarkSaid

/**
 * The agents mark on a session's row (ui/home/AgentsMark.kt), with what a pointer is owed where there's only a mark: its
 * words under it on hover ("3 agents, show"), and the hand. The keys are the list's, so a Tab doesn't stop at each mark, as it doesn't at
 * each row: the right arrow opens the row the keys are on and the left one shuts it (SessionsScreen). On the phone the mark
 * is only a line tall, its 48dp target past it for a finger; a mouse gets no such reach, so here it is laid out 48dp tall (and
 * is what the hover words are over), which costs the row nothing: the row's words beside it are always taller.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FoldMark(count: Int, open: Boolean, onToggle: () -> Unit) {
    TooltipArea(
        tooltip = { Tip(agentsMarkSaid(count, open)) },
        delayMillis = 500,
        tooltipPlacement = TooltipPlacement.ComponentRect(anchor = Alignment.BottomEnd, alignment = Alignment.BottomStart, offset = DpOffset(0.dp, 4.dp)),
    ) {
        AgentsMark(count, open, onToggle, Modifier.defaultMinSize(48.dp, 48.dp).focusProperties { canFocus = false }.pointerHoverIcon(PointerIcon.Hand))
    }
}
