package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.desktop.DesktopStrings
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.IconKey
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.home.HomeFilter
import com.prudnikweb.hypernova.ui.home.HomeFilterChoices
import com.prudnikweb.hypernova.ui.home.HomeSort
import com.prudnikweb.hypernova.ui.home.homeSortWord
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.ui.unit.DpOffset
import kotlin.math.roundToInt

/*
 * The Sessions list's filter and sort (owner, 2026-12-16): the phone's rules (ui/home/HomeFilter.kt, HomeSort.kt) and its
 * choices (HomeFilterChoices.kt), drawn for a pointer: two square keys beside the search box, a small box under each, and a
 * line under the search box that says what's shown. Nothing here decides which sessions show: SessionsScreen applies the rules.
 */

/** The two boxes the keys open. */
internal enum class ListBox { Filter, Sort }

/**
 * Which box is open, and where its key is. A box opens under its key and goes with a click outside or Escape. Opened with the keyboard
 * (the key had the focus), the focus goes into it and comes back to the key; opened with the mouse nothing takes the focus, so the
 * cursor in the search box stays where it is.
 */
@Stable
internal class ListBoxes {
    var open by mutableStateOf<ListBox?>(null)
        private set
    private var byKeyboard = false
    /** Each key's place in the window. */
    val anchors = mutableStateMapOf<ListBox, Rect>()
    val keys: Map<ListBox, FocusRequester> = ListBox.entries.associateWith { FocusRequester() }

    /** True while [close] gives the focus back to a key: it may take it then, whatever else says it mayn't. */
    var restoring = false
        private set

    /** A click on the other key while a box is open: that box in its place, opened with the mouse. */
    fun switchTo(box: ListBox) {
        byKeyboard = false
        open = box
    }

    fun toggle(box: ListBox, keyboard: Boolean) {
        if (open == box) {
            close()
        } else {
            byKeyboard = keyboard
            open = box
        }
    }

    /** Puts the open box away; the focus goes back to its key if the keyboard opened it ([restoreFocus]). */
    fun close(restoreFocus: Boolean = true) {
        val was = open ?: return
        open = null
        if (restoreFocus && byKeyboard) {
            restoring = true
            runCatching { keys.getValue(was).requestFocus() }
            restoring = false
        }
    }

    /** Whether the keyboard opened the one that's open: the focus is to go into it. */
    val focusIn: Boolean get() = byKeyboard
}

private val FILTER_WIDTH = 340.dp
private val SORT_WIDTH = 300.dp
/** Many projects scroll inside the filter's box past this, or less where the window has no more room under the key. */
private val PROJECTS_HEIGHT = 132.dp
/** What the rest of the filter's box takes: the project list gets what's left of the room. */
private val OTHER_CHOICES = 300.dp
private val EDGE = 8.dp

/**
 * The filter key and the sort key, square, with the phone's marks: lit, with a dot, while something's chosen. [canFocus] says
 * whether they may take the focus: from a Tab press in the line they're in, not from a mouse press (which would take the cursor
 * out of the search box) and not from a Tab press from anywhere else (that one is only reached on purpose).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FilterSortKeys(boxes: ListBoxes, filter: HomeFilter, sort: HomeSort, canFocus: () -> Boolean) {
    val live = kitLook().live
    Row(verticalAlignment = Alignment.CenterVertically) {
        for (box in ListBox.entries) {
            val on = if (box == ListBox.Filter) filter.on else sort.changed
            val label = when (box) {
                ListBox.Filter -> if (on) Ui.filter_button_on.text() else Ui.filter_title.text()
                ListBox.Sort -> if (on) Ui.sort_button_on.format(homeSortWord(sort)) else Ui.sort_title.text()
            }
            var focused by remember { mutableStateOf(false) }
            // A key that's gone (the list isn't on screen) takes its box with it.
            DisposableEffect(box) {
                onDispose {
                    boxes.anchors.remove(box)
                    if (boxes.open == box) boxes.close(restoreFocus = false)
                }
            }
            TooltipArea(
                tooltip = { Tip(label) },
                delayMillis = 500,
                tooltipPlacement = TooltipPlacement.ComponentRect(anchor = Alignment.BottomEnd, alignment = Alignment.BottomStart, offset = DpOffset(0.dp, 4.dp)),
            ) {
                IconKey(
                    if (box == ListBox.Filter) Mark.Filter else Mark.Sort, label, { boxes.toggle(box, keyboard = focused) },
                    Modifier
                        .focusProperties { this.canFocus = boxes.restoring || canFocus() }
                        .focusRequester(boxes.keys.getValue(box))
                        .onFocusChanged { focused = it.isFocused }
                        .onGloballyPositioned { boxes.anchors[box] = it.boundsInWindow() },
                    lit = if (on) live else null, dot = if (on) live else null,
                    clickLabel = if (box == ListBox.Filter) Ui.filter_title.text() else Ui.sort_title.text(),
                )
            }
        }
    }
}

/** What a key says on hover. */
@Composable
internal fun Tip(words: String) {
    Box(Modifier.background(Hue.ground800).border(1.dp, Hue.text.copy(alpha = 0.25f)).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Prose(words, style = Lettering.fine, color = Hue.text, maxLines = 1)
    }
}

/**
 * The open box, over the window: a click outside puts it away, and it's under its key, ending where the key does, so it stays in
 * the window. The filter's applies at once and stays; the sort's applies and goes.
 */
@Composable
internal fun FilterSortLayer(
    boxes: ListBoxes,
    filter: HomeFilter,
    sort: HomeSort,
    projects: List<String>,
    agents: Boolean,
    onFilter: (HomeFilter) -> Unit,
    onClear: () -> Unit,
    onSort: (HomeSort) -> Unit,
) {
    val which = boxes.open ?: return
    val anchor = boxes.anchors[which] ?: return
    val density = LocalDensity.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        val margin = with(density) { EDGE.roundToPx() }
        val wide = with(density) { (if (which == ListBox.Filter) FILTER_WIDTH else SORT_WIDTH).roundToPx() }.coerceAtMost(constraints.maxWidth - 2 * margin)
        val x = (anchor.right - origin.x - wide).roundToInt().coerceIn(margin, (constraints.maxWidth - wide - margin).coerceAtLeast(margin))
        val y = (anchor.bottom - origin.y).roundToInt() + with(density) { 4.dp.roundToPx() }
        val room = with(density) { (constraints.maxHeight - y - margin).coerceAtLeast(120).toDp() }
        // Under it: a click anywhere else only puts the box away.
        // The other key is the one place a click does more: it opens its box in this one's place.
        Box(
            Modifier.fillMaxSize().pointerInput(which, origin) {
                detectTapGestures { at ->
                    val other = ListBox.entries.firstOrNull { it != which && boxes.anchors[it]?.contains(at + origin) == true }
                    if (other != null) boxes.switchTo(other) else boxes.close()
                }
            },
        )
        val focus = LocalFocusManager.current
        val entry = remember(which) { FocusRequester() }
        Column(
            Modifier
                .offset { IntOffset(x, y) }
                .width(with(density) { wide.toDp() })
                .heightIn(max = room)
                .testTag(if (which == ListBox.Filter) FILTER_TAG else SORT_TAG)
                .background(Hue.ground800)
                .border(1.dp, Hue.text.copy(alpha = 0.25f))
                .focusRequester(entry)
                .focusGroup()
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (e.key) {
                        Key.Escape -> boxes.close().let { true }
                        Key.DirectionDown, Key.DirectionRight -> focus.moveFocus(FocusDirection.Next).let { true }
                        Key.DirectionUp, Key.DirectionLeft -> focus.moveFocus(FocusDirection.Previous).let { true }
                        else -> false
                    }
                }
                .verticalScroll(rememberScrollState()),
        ) {
            when (which) {
                ListBox.Filter -> Column(
                    Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 12.dp),
                ) {
                    HomeFilterChoices(filter, onFilter, onClear, projects, agents, servers = null, dense = true, projectsHeight = (room - OTHER_CHOICES).coerceIn(64.dp, PROJECTS_HEIGHT), canFocus = boxes.focusIn)
                }
                ListBox.Sort -> Column(Modifier.padding(vertical = 6.dp).selectableGroup()) {
                    for (s in HomeSort.offered(false)) {
                        SortChoiceRow(s, ticked = s == sort, canFocus = boxes.focusIn) {
                            onSort(s)
                            boxes.close()
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Prose(Ui.sort_within_groups.text(), Modifier.padding(horizontal = 10.dp), style = Lettering.fine, color = Hue.textDim)
                }
            }
        }
        // From the keyboard the focus goes in, to the first choice; a frame first, as what isn't laid out can't be found.
        LaunchedEffect(which) {
            if (boxes.focusIn) {
                // The box is laid out a frame or two after it's composed: asked again, the focus goes in once it can.
                repeat(3) {
                    withFrameNanos { }
                    runCatching { entry.requestFocus() }
                }
            }
        }
    }
}

/** One way to sort, ticked while it's the one: the phone's words. */
@Composable
private fun SortChoiceRow(sort: HomeSort, ticked: Boolean, canFocus: Boolean, onPick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val ground = when {
        hovered -> Hue.text.copy(alpha = 0.06f)
        ticked -> Hue.highlight.copy(alpha = 0.06f)
        else -> Color.Transparent
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 36.dp)
            .background(ground)
            .pointerHoverIcon(PointerIcon.Hand)
            .hoverable(source)
            .focusProperties { this.canFocus = canFocus }
            .then(SharedUi.platform.input.focusRing(source, RectangleShape))
            .selectable(selected = ticked, interactionSource = source, indication = null, role = Role.RadioButton, onClick = onPick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            if (ticked) Emblem(Mark.Tick, size = 14.dp, color = Hue.highlight, stroke = 1.8.dp)
        }
        Spacer(Modifier.width(10.dp))
        Prose(homeSortWord(sort), Modifier.weight(1f), style = Lettering.fine, color = if (ticked) Hue.text else Hue.textMuted, maxLines = 1)
    }
}

/**
 * Under the search box while a filter is on: "Showing: …" with a cross that clears it, and in amber how many that need you the
 * filter hides ([hidden], when there are some); a click on that shows them (the phone's chip over its list).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FilterLine(words: String, hidden: Int, onClear: () -> Unit, canFocus: () -> Boolean, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically) {
        Button(words, onClear, Modifier.focusProperties { this.canFocus = canFocus() }.semantics { contentDescription = words }, glyph = Mark.Close)
        if (hidden > 0) {
            val label = Lettering.caption
            Prose(
                DesktopStrings.quantityNamed("filter_waiting_hidden", hidden).format(hidden),
                Modifier
                    .focusProperties { this.canFocus = canFocus() }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClickLabel = Ui.reader_narrow_clear.text(),
                        onClick = onClear,
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
                    .padding(vertical = 14.dp),
                style = label.copy(letterSpacing = label.letterSpacing * 0.5f),
                color = Hue.caution,
            )
        }
    }
}
