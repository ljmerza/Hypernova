package com.prudnikweb.hypernova.ui.viewer

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.reply.ReplyBlock
import com.prudnikweb.hypernova.data.reply.ReplyDoc
import com.prudnikweb.hypernova.ui.reply.BlockView
import com.prudnikweb.hypernova.ui.reply.ChatCalls
import com.prudnikweb.hypernova.ui.reply.ChatLook
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A row of the Reading view that scrolls sideways, for tests. */
const val READING_SIDEWAYS_TAG = "viewer.readingSideways"

/** At most this wide, a table column at the normal text size, so a long cell still wraps in a wide table. */
private val ColumnMost = 320.dp

/**
 * A Markdown file's Reading view as a lazy list's rows, one block to a row: the chat's own drawing (ui.reply), with the
 * screen's [side] margins. A table or a code block wider than the screen keeps its natural width and scrolls sideways in
 * its own row, starting on the margin, instead of being squeezed to the screen (owner, 2026-11-12; docs/DECISIONS.md,
 * "Reading code in the viewer"): a code block's lines stay whole, and a table's columns are as wide as their words up to
 * [ColumnMost] each. What fits is drawn exactly as the chat draws it.
 */
fun LazyListScope.readingRows(doc: ReplyDoc, look: ChatLook, calls: ChatCalls, side: Dp, tone: Color) {
    items(doc.blocks.size) { i ->
        val block = doc.blocks[i]
        when (block) {
            is ReplyBlock.Table -> Sideways(side, block.table.columns) { BlockView(block, look, calls, tone, it, first = true) }
            is ReplyBlock.Code -> Sideways(side, null) { BlockView(block, look, calls, tone, it, first = true) }
            else -> BlockView(block, look, calls, tone, Modifier.padding(horizontal = side, vertical = 4.dp).fillMaxWidth(), first = true)
        }
    }
}

/** The block at the margins' width when it fits; wider, its own width (a table's capped by [columns]), scrolling sideways. */
@Composable
private fun Sideways(side: Dp, columns: Int?, content: @Composable (Modifier) -> Unit) {
    val scroll = rememberScrollState()
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        val room = (maxWidth - side * 2).coerceAtLeast(0.dp)
        Box(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = side).testTag(READING_SIDEWAYS_TAG)) {
            content(Modifier.atLeast(room, columns))
        }
    }
}

private fun Modifier.atLeast(room: Dp, columns: Int?): Modifier = layout { measurable, constraints ->
    val roomPx = room.roundToPx()
    val natural = measurable.maxIntrinsicWidth(Constraints.Infinity)
    val most = if (columns == null) Int.MAX_VALUE else (columns * ColumnMost.toPx() * fontScale).roundToInt()
    val width = max(roomPx, min(natural, most))
    val placed = measurable.measure(Constraints(minWidth = width, maxWidth = width, minHeight = 0, maxHeight = constraints.maxHeight))
    layout(placed.width, placed.height) { placed.place(0, 0) }
}
