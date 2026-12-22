package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.desktop.DragRoom
import com.prudnikweb.hypernova.desktop.SideWidth
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.ui.components.popupFrost
import com.prudnikweb.hypernova.ui.theme.Hue
import java.awt.Cursor

/**
 * What the one pane at the right of the chat holds. There is one: the session sheet, What changed, the project's files, the agents board and an
 * agent's page share it, so opening one puts the others away.
 */
internal sealed interface Side {
    data class Sheet(val at: SheetAt) : Side
    data object Changes : Side

    /** The agents board of the session on screen (BoardSide.kt). */
    data object Board : Side

    /** The live terminal of the session [session] ([TerminalSide]). */
    data class Terminal(val session: String) : Side

    /** Review changes of the isolated session on screen: what its copy has that its start didn't, and the way back (ui.review). */
    data object Review : Side

    /** One agent of the session [session], read: its page, by the agent's id. */
    data class Agent(val session: String, val agent: String) : Side

    /**
     * The project's files: [root] is the top folder, [start] the one shown first, [openAt] a file read at once ([line] when it
     * was named with one). [serial] makes each request its own, so a second one for the same folder starts again.
     */
    data class Files(val root: String, val title: String, val start: String, val openAt: String?, val line: Int?, val serial: Int) : Side
}

/** The tag of the agents board in the side pane, for the tests. */
const val BOARD_TAG = "agents-board"

/** The pane's state, for the session on screen and the keys. */
internal object SidePane {
    /** What the pane holds, or null: it's away. */
    val shown = mutableStateOf<Side?>(null)

    /** The terminal fills the window: no list, no top bar, no chat. */
    val filled = mutableStateOf(false)

    /** The keys go to the pane the next time it's drawn: it was opened by hand, not by choosing another session. */
    var takeKeys = false

    /** Escape's step back inside the pane, set by what it holds: true if it took a step. */
    var back: (() -> Boolean)? = null

    fun openSheet(at: SheetAt) {
        shown.value = Side.Sheet(at)
    }

    fun openChanges() {
        takeKeys = true
        shown.value = Side.Changes
    }

    fun openTerminal(session: String) {
        filled.value = false
        shown.value = Side.Terminal(session)
    }

    fun openReview() {
        takeKeys = true
        shown.value = Side.Review
    }

    fun openBoard() {
        takeKeys = true
        shown.value = Side.Board
    }

    fun openAgent(session: String, agent: String) {
        shown.value = Side.Agent(session, agent)
    }

    private var requests = 0

    fun openFiles(root: String, title: String, start: String = root, openAt: String? = null, line: Int? = null) {
        takeKeys = true
        shown.value = Side.Files(root, title, start, openAt, line, ++requests)
    }

    fun close() {
        filled.value = false
        shown.value = null
    }
}

/** The least the chat has beside the pane: from this much room the pane stands beside it, else it takes the chat's place. */
internal val CHAT_MIN = 480.dp

private val HANDLE = 12.dp

/** What a press of an arrow on the line moves it by. */
private val KEY_STEP = 24.dp

/**
 * The panel the pane's content sits in, [width] wide beside the chat, as the session sheet always was. [tag] is for the tests.
 */
@Composable
internal fun SidePanel(width: Dp, tag: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.width(width).fillMaxHeight().padding(top = 8.dp, end = 16.dp, bottom = 16.dp).testTag(tag)
            .popupFrost(null, radius = 20.dp).padding(start = 18.dp, end = 18.dp, top = 16.dp),
        content = content,
    )
}

/**
 * The line between the chat and the pane: dragged with the mouse, or moved with Left and Right once it has the keys, and kept
 * on this computer ([SideWidth]). The pane is never wider than leaves the chat its [CHAT_MIN]. [room] is what the window has for the
 * chat and the pane, [region] what they have now.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SideHandle(side: SideWidth, room: Dp, region: Dp) {
    val label = Ui.desk_pane_resize.text()
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    // What the drag works from, as of the last frame. The chat and the pane have all the room beside the list (nothing is centered or held to a width), so the line goes as far as the pointer does.
    val now by rememberUpdatedState(
        DragRoom(
            slack = (room - region).coerceAtLeast(0.dp),
            squeeze = Dp.Infinity,
            most = room - CHAT_MIN,
        ),
    )
    val where = remember { floatArrayOf(0f) }
    TooltipArea(
        tooltip = { Tip(label) },
        delayMillis = 500,
        tooltipPlacement = TooltipPlacement.CursorPoint(offset = DpOffset(0.dp, 16.dp)),
        modifier = Modifier.fillMaxHeight(),
    ) {
        Box(
            Modifier
                .width(HANDLE)
                .fillMaxHeight()
                .pointerHoverIcon(PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)))
                .hoverable(source)
                .onGloballyPositioned { where[0] = it.positionInWindow().x }
                .pointerInput(side) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        dragging = true
                        // The line moves as the pane grows, so what the pointer moved by is told in the window's own places.
                        var last = where[0] + down.position.x
                        drag(down.id) { change ->
                            val at = where[0] + change.position.x
                            side.widen(with(density) { (last - at).toDp() }, now)
                            last = at
                            change.consume()
                        }
                        dragging = false
                        side.keep()
                    }
                }
                .onKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                    val by = when (e.key) {
                        Key.DirectionLeft -> KEY_STEP
                        Key.DirectionRight -> -KEY_STEP
                        else -> return@onKeyEvent false
                    }
                    side.set(side.width + by, now.most)
                    side.keep()
                    true
                }
                .semantics { contentDescription = label }
                .onFocusChanged { focused = it.isFocused }
                .focusable(interactionSource = source),
            contentAlignment = Alignment.Center,
        ) {
            val on = hovered || dragging || focused
            Box(
                Modifier.width(2.dp).fillMaxHeight().padding(vertical = 8.dp)
                    .background(if (on) Hue.highlight.copy(alpha = if (dragging) 0.8f else 0.5f) else Hue.rule),
            )
        }
    }
}
