package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Servers
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.desktop.DesktopStrings
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.home.AllUsage
import com.prudnikweb.hypernova.ui.home.atlasUsageLook
import com.prudnikweb.hypernova.ui.home.usageClock
import com.prudnikweb.hypernova.ui.home.usageSection
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.usage.FullestUsage
import com.prudnikweb.hypernova.ui.usage.UsageClock
import com.prudnikweb.hypernova.ui.usage.UsagePanel
import com.prudnikweb.hypernova.ui.usage.UsageSection
import com.prudnikweb.hypernova.ui.usage.UsageTone
import com.prudnikweb.hypernova.ui.usage.fullestUsage
import kotlin.math.roundToInt

/*
 * The phone's usage on the desktop (owner, 2026-12-16): one quiet mark by the server's name in the top bar, how full the fullest window is
 * beside it, and a box under it with the phone's own sections (`ui/home/AllowanceCards.kt` in `sharedui` builds them, `ui/usage/` draws
 * them). The same at every width: it never takes room from the list or the chat. Nothing is shown while the server has said nothing.
 */

private val BOX_WIDTH = 420.dp
private val EDGE = 8.dp

/** What the mark and the box show: the sections the phone would draw for this server, the clock that says a reset, and the fullest window. */
@Stable
internal class UsageNow(val sections: List<UsageSection>, val clock: UsageClock, val fullest: FullestUsage?)

/**
 * The server's usage as the phone's pop-up has it, at [now]; null while the server has said nothing about usage. A server that isn't
 * linked is told as the phone's All servers tells it: its name says it's offline, and Codex's numbers say when they're from.
 */
@Composable
internal fun rememberUsage(hub: Station, server: String, now: Long): UsageNow? {
    val allowance = hub.allowance
    val claude = hub.claude
    val codex = hub.codex
    val live = Servers.fresh(hub.reach.condition)
    val style = SharedUi.platform.clock.style()
    val clock = remember(style) { usageClock(style) }
    if (!AllUsage.said(allowance, claude, codex)) return null
    val slots = if (live) AllUsage.of(hub, claude, codex) else AllUsage.of(hub, claude, codex, server = server, name = hub.computer.name, live = false)
    val sections = slots.mapNotNull { usageSection(it, now, Kernel.platform.strings, clock) }
    return UsageNow(sections, clock, fullestUsage(sections))
}

/**
 * Whether the box is open, and where its mark is. It opens under the mark and goes with a click outside or Escape. Opened with the
 * keyboard (the mark had the focus) the focus goes back to the mark when it closes; opened with the mouse nothing takes the focus.
 */
@Stable
internal class UsageBox {
    var open by mutableStateOf(false)
        private set
    var anchor by mutableStateOf<Rect?>(null)
    val key = FocusRequester()
    private var byKeyboard = false

    fun toggle(keyboard: Boolean) {
        if (open) close() else {
            byKeyboard = keyboard
            open = true
        }
    }

    fun close(restoreFocus: Boolean = true) {
        if (!open) return
        open = false
        if (restoreFocus && byKeyboard) runCatching { key.requestFocus() }
    }
}

/** The mark: the phone's usage dial, then how full the fullest window is, in the colour its bar has. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun UsageMark(usage: UsageNow, box: UsageBox, modifier: Modifier = Modifier) {
    val label = DesktopStrings.text(Str.allowance)
    val fullest = usage.fullest
    val said = if (fullest == null) label else Kernel.platform.strings.getString(Str.allowance_spoken_bare, label, fullest.percent)
    var focused by remember { mutableStateOf(false) }
    // A mark that's gone takes its box with it.
    DisposableEffect(Unit) {
        onDispose {
            box.anchor = null
            box.close(restoreFocus = false)
        }
    }
    TooltipArea(
        tooltip = { Tip(label) },
        delayMillis = 500,
        tooltipPlacement = TooltipPlacement.ComponentRect(anchor = Alignment.BottomStart, alignment = Alignment.BottomEnd, offset = DpOffset(0.dp, 4.dp)),
        modifier = modifier.onGloballyPositioned { box.anchor = it.boundsInWindow() },
    ) {
        // Compact, as a bar short of room needs: the dial and the figure in a 32dp-high target, not a square key.
        val source = remember { MutableInteractionSource() }
        val hovered by source.collectIsHoveredAsState()
        Row(
            Modifier
                .height(32.dp)
                .focusRequester(box.key)
                // The mouse opens it without taking the focus (and its ring); Tab and Enter, or Space, are the keyboard's way.
                .focusProperties { canFocus = !hovered }
                .onFocusChanged { focused = it.isFocused }
                .background(if (hovered) Hue.text.copy(alpha = 0.06f) else Color.Transparent)
                .pointerHoverIcon(PointerIcon.Hand)
                .hoverable(source)
                .then(SharedUi.platform.input.focusRing(source, RectangleShape))
                .clickable(source, indication = null, role = Role.Button, onClickLabel = label) { box.toggle(keyboard = focused) }
                .semantics { contentDescription = said }
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Emblem(Mark.Usage, size = 16.dp, color = Hue.textMuted)
            if (fullest != null) {
                Spacer(Modifier.width(4.dp))
                Prose("${fullest.percent}%", style = Lettering.caption, color = toneOf(fullest.tone), maxLines = 1)
            }
        }
    }
}

private fun toneOf(tone: UsageTone): Color = when (tone) {
    UsageTone.Quiet -> Hue.textMuted
    UsageTone.Warn -> Hue.caution
    UsageTone.Danger -> Hue.alarm
}

/**
 * The open box, over the window: a click outside puts it away, and it's under its mark, starting where the mark does and kept inside the
 * window. It's the same size at every width, and as much of it as there is room for scrolls inside.
 */
@Composable
internal fun UsageLayer(box: UsageBox, usage: UsageNow?, now: Long) {
    if (!box.open || usage == null) return
    val anchor = box.anchor ?: return
    val density = LocalDensity.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        val margin = with(density) { EDGE.roundToPx() }
        val wide = with(density) { BOX_WIDTH.roundToPx() }.coerceAtMost(constraints.maxWidth - 2 * margin)
        val x = (anchor.left - origin.x).roundToInt().coerceIn(margin, (constraints.maxWidth - wide - margin).coerceAtLeast(margin))
        val y = (anchor.bottom - origin.y).roundToInt() + with(density) { 4.dp.roundToPx() }
        val room = with(density) { (constraints.maxHeight - y - margin).coerceAtLeast(120).toDp() }
        // Under it: a click anywhere else only puts the box away.
        Box(Modifier.fillMaxSize().pointerInput(origin) { detectTapGestures { box.close() } })
        Column(
            Modifier
                .offset { IntOffset(x, y) }
                .width(with(density) { wide.toDp() })
                .heightIn(max = room)
                .testTag(USAGE_TAG)
                .background(Hue.ground800)
                .border(1.dp, Hue.text.copy(alpha = 0.25f))
                .onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) box.close().let { true } else false
                },
        ) {
            Spacer(Modifier.height(4.dp))
            UsagePanel(usage.sections, now, usage.clock, atlasUsageLook())
        }
    }
}
