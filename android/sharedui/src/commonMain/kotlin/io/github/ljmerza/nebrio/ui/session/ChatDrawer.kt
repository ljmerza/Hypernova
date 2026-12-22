package io.github.ljmerza.nebrio.ui.session

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.ui.console.ConsoleRow
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Prose
import io.github.ljmerza.nebrio.ui.theme.LocalConsole
import io.github.ljmerza.nebrio.ui.components.PopupSheet
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.platform.rememberHaptics
import io.github.ljmerza.nebrio.ui.components.MenuAnchor
import io.github.ljmerza.nebrio.ui.components.MenuBox
import io.github.ljmerza.nebrio.ui.components.MenuPointer
import io.github.ljmerza.nebrio.ui.components.MenuRow
import io.github.ljmerza.nebrio.ui.platform.SharedUi

@Composable
internal fun ChatDrawer(
    title: String,
    onDismiss: () -> Unit,
    /**
     * When set, the drawer stays this tall rather than following the height of its content, so a list that is
     * filtered as someone types into a search box won't make the drawer grow and shrink. It still gets smaller
     * when the screen has no room for this height. Leave it out and the drawer fits its content.
     */
    height: Dp? = null,
    /**
     * On by default, so the drawer scrolls its content itself. Turn it off when the content already scrolls on
     * its own, such as a lazy list, so the two kinds of scrolling don't fight each other.
     */
    scroll: Boolean = true,
    /**
     * A menu rather than a form: where the system's menus are boxes at the pointer and a menu gesture has set where it
     * should stand, the drawer is a [MenuBox] there (its [title] said, not drawn) and each [DrawerAction] in it a
     * [MenuRow]. Anywhere else it is the sheet, as without it.
     */
    asMenu: Boolean = false,
    /**
     * The button a picker opened from. Where the system's menus are boxes, the drawer is a [MenuBox] standing there
     * (its [title] said, not drawn), whatever [asMenu] and [MenuPointer] say; its content is drawn as it is, not as
     * menu rows. On the phone it changes nothing.
     */
    under: MenuAnchor? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (under != null && SharedUi.platform.input.menusAtPointer) {
        MenuBox(under, onDismiss, pane = title, width = PickerBoxWidth, focusIn = true, scroll = scroll) {
            if (height == null) {
                content()
            } else {
                // At most [height] tall; when the box scrolls its content, the part past that scrolls here instead of
                // being cut off.
                val inner = Modifier.heightIn(max = height)
                Column(if (scroll) inner.verticalScroll(rememberScrollState()) else inner, content = content)
            }
        }
        return
    }
    // Where the box stands is taken once, when the drawer opens, so a later menu gesture elsewhere doesn't move it.
    val anchor = remember { MenuPointer.anchor }
    if (asMenu && anchor != null && SharedUi.platform.input.menusAtPointer) {
        MenuBox(anchor, onDismiss, pane = title) {
            CompositionLocalProvider(LocalInMenu provides true) { content() }
        }
        return
    }
    if (LocalInMenu.current) {
        // A sheet opened from inside a menu box: its actions are a sheet's rows again.
        PopupSheet(title, onDismiss, height, scroll) { CompositionLocalProvider(LocalInMenu provides false) { content() } }
        return
    }
    PopupSheet(title, onDismiss, height, scroll, content)
}

/** A picker's box is wider than a menu's: its rows say more. */
private val PickerBoxWidth = 340.dp

/** True inside a drawer drawn as a menu box: its actions are the box's rows. */
private val LocalInMenu = staticCompositionLocalOf { false }

@Composable
internal fun DrawerAction(glyph: ChatMark, label: String, onClick: () -> Unit, hint: String? = null, color: Color = Hue.text) {
    val haptics = rememberHaptics()
    val press = { haptics.tick(); onClick() }
    val plain = color == Hue.text
    if (LocalInMenu.current) {
        MenuRow(
            label, press,
            lead = { ChatEmblem(glyph, size = 16.dp, color = if (plain) Hue.highlightDim else color) },
            value = hint,
            danger = !plain,
        )
        return
    }
    val look = LocalConsole.current
    if (look != null) {
        ConsoleRow(
            label, look, Modifier.fillMaxWidth().padding(bottom = 8.dp),
            tone = if (plain) look.ink else color,
            end = hint,
            lead = { tint -> ChatEmblem(glyph, color = if (plain) look.live else tint) },
            onClick = press,
        )
        return
    }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (pressed) Hue.text.copy(alpha = 0.06f) else Color.Transparent)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = press)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChatEmblem(glyph, color = if (plain) Hue.highlightDim else color)
        Spacer(Modifier.width(14.dp))
        Prose(label, Modifier.weight(1f), style = Lettering.main, color = color, maxLines = 1)
        if (hint != null) {
            Spacer(Modifier.width(8.dp))
            Prose(hint, style = Lettering.codeSmall, color = Hue.textDim, maxLines = 1)
        }
    }
}

enum class ChatMark { Duplicate, Cite, Halt, Backtrack, Flag, Pick, Amend, Delete, NewChat, Restart, Servers }

@Composable
internal fun ChatEmblem(glyph: ChatMark, modifier: Modifier = Modifier, size: Dp = 18.dp, color: Color = Hue.text, stroke: Dp = 1.5.dp) {
    Canvas(modifier.size(size)) {
        val pen = Stroke(width = stroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        GlyphPen(this, color, pen).draw(glyph)
    }
}

private class GlyphPen(val d: DrawScope, val color: Color, val pen: Stroke) {
    val w = d.size.width
    val h = d.size.height
    fun p(x: Float, y: Float) = Offset(x * w, y * h)

    fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
        d.drawLine(color, p(x1, y1), p(x2, y2), strokeWidth = pen.width, cap = StrokeCap.Round)

    fun path(vararg xy: Float, closed: Boolean = false) {
        val path = Path()
        path.moveTo(xy[0] * w, xy[1] * h)
        var i = 2
        while (i < xy.size) { path.lineTo(xy[i] * w, xy[i + 1] * h); i += 2 }
        if (closed) path.close()
        d.drawPath(path, color, style = pen)
    }

    fun box(x: Float, y: Float, bw: Float, bh: Float) =
        d.drawRoundRect(color, p(x, y), Size(bw * w, bh * h), CornerRadius(0.08f * w), style = pen)

    fun arc(start: Float, sweep: Float) =
        d.drawArc(color, start, sweep, useCenter = false, topLeft = p(0.18f, 0.18f), size = Size(0.64f * w, 0.64f * h), style = pen)

    fun draw(glyph: ChatMark) {
        when (glyph) {
            ChatMark.Duplicate -> {
                box(0.32f, 0.30f, 0.48f, 0.54f)
                path(0.22f, 0.70f, 0.18f, 0.70f, 0.18f, 0.16f, 0.64f, 0.16f, 0.64f, 0.22f)
            }
            ChatMark.Cite -> {
                line(0.22f, 0.22f, 0.22f, 0.78f)
                line(0.40f, 0.34f, 0.82f, 0.34f)
                line(0.40f, 0.50f, 0.82f, 0.50f)
                line(0.40f, 0.66f, 0.66f, 0.66f)
            }
            ChatMark.Halt -> box(0.28f, 0.28f, 0.44f, 0.44f)
            ChatMark.Backtrack -> {
                arc(200f, 280f)
                path(0.14f, 0.22f, 0.21f, 0.40f, 0.39f, 0.34f)
                line(0.50f, 0.36f, 0.50f, 0.52f)
                line(0.50f, 0.52f, 0.62f, 0.60f)
            }
            ChatMark.Flag -> path(0.28f, 0.16f, 0.72f, 0.16f, 0.72f, 0.84f, 0.50f, 0.66f, 0.28f, 0.84f, closed = true)
            ChatMark.Amend -> {
                path(0.20f, 0.80f, 0.26f, 0.60f, 0.66f, 0.20f, 0.80f, 0.34f, 0.40f, 0.74f, closed = true)
                line(0.58f, 0.28f, 0.72f, 0.42f)
            }
            ChatMark.Delete -> {
                line(0.20f, 0.30f, 0.80f, 0.30f)
                line(0.40f, 0.30f, 0.42f, 0.20f)
                line(0.60f, 0.30f, 0.58f, 0.20f)
                line(0.42f, 0.20f, 0.58f, 0.20f)
                path(0.28f, 0.30f, 0.32f, 0.82f, 0.68f, 0.82f, 0.72f, 0.30f)
            }
            ChatMark.NewChat -> {
                line(0.50f, 0.22f, 0.50f, 0.78f)
                line(0.22f, 0.50f, 0.78f, 0.50f)
            }
            ChatMark.Pick -> {
                line(0.50f, 0.18f, 0.50f, 0.82f)
                line(0.36f, 0.18f, 0.64f, 0.18f)
                line(0.36f, 0.82f, 0.64f, 0.82f)
            }
            ChatMark.Restart -> {
                arc(-60f, 300f)
                path(0.27f, 0.38f, 0.34f, 0.22f, 0.17f, 0.21f)
            }
            ChatMark.Servers -> {
                box(0.18f, 0.20f, 0.64f, 0.24f)
                box(0.18f, 0.56f, 0.64f, 0.24f)
                line(0.32f, 0.32f, 0.34f, 0.32f)
                line(0.32f, 0.68f, 0.34f, 0.68f)
            }
        }
    }
}
