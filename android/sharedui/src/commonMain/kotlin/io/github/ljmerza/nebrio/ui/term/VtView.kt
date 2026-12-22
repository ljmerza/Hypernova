package io.github.ljmerza.nebrio.ui.term

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.ljmerza.nebrio.data.term.TermSession
import io.github.ljmerza.nebrio.data.vt.VtColour
import io.github.ljmerza.nebrio.data.vt.VtCursorShape
import io.github.ljmerza.nebrio.data.vt.VtKey
import io.github.ljmerza.nebrio.data.vt.VtMods
import io.github.ljmerza.nebrio.data.vt.VtNamedKey
import io.github.ljmerza.nebrio.data.vt.VtPoint
import io.github.ljmerza.nebrio.data.vt.VtRow
import io.github.ljmerza.nebrio.data.vt.VtSelection
import io.github.ljmerza.nebrio.data.vt.VtStyle
import io.github.ljmerza.nebrio.data.vt.VtUnderline
import io.github.ljmerza.nebrio.ui.platform.SharedUi
import io.github.ljmerza.nebrio.ui.theme.Faces
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.LocalMovement
import kotlinx.coroutines.delay
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** A drawn terminal's cell, in pixels, its grid and the size of its text. */
data class VtCellSize(val width: Int, val height: Int, val cols: Int, val rows: Int, val textSp: Float)

val VtCells = SemanticsPropertyKey<VtCellSize>("VtCells")
var SemanticsPropertyReceiver.vtCells: VtCellSize by VtCells

/** What the view asks of whoever holds it. */
class VtActions(
    /** Ctrl+click on an address: the app's way, which asks first. */
    val link: (String) -> Unit,
    val copy: (String) -> Unit,
    /** Ctrl+Shift+V. */
    val paste: () -> Unit,
    /** Ctrl+Shift+F. */
    val find: () -> Unit,
    /** The view has been measured and has a size to ask for. */
    val ready: () -> Unit,
)

private const val BLINK_MS = 530L
private const val CLICK_MS = 400L

/**
 * A [TermSession]'s screen on a Canvas, every character in its own cell: the app's mono font, the program's colours
 * and marks, box and block characters drawn to the cell's edges. It takes the keys while it has the focus, and the
 * mouse selects, scrolls and follows links. docs/DESIGN.md, "Terminal".
 */
@Composable
fun VtView(session: TermSession, actions: VtActions, focus: FocusRequester, modifier: Modifier = Modifier, onFocus: (Boolean) -> Unit = {}) {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current
    val latest by rememberUpdatedState(actions)
    var size by remember { mutableStateOf(IntSize.Zero) }
    var focused by remember { mutableStateOf(false) }
    var overLink by remember { mutableStateOf(false) }

    val own = remember(session.textSp, density, Faces.code) { Glyphs(measurer, session.textSp, density.density * density.fontScale) }
    val snapshot = session.snapshot
    // A size held elsewhere is drawn smaller, until the whole of it fits (the page's rule).
    val glyphs = remember(own, session.following, snapshot.cols, snapshot.rows, size) {
        if (!session.following || size == IntSize.Zero) own else {
            var sp = floor(own.sp * minOf(1f, size.width / (own.cellW * snapshot.cols.toFloat()), size.height / (own.cellH * snapshot.rows.toFloat())) * 2) / 2
            var g = Glyphs(measurer, maxOf(SMALLEST_SP, sp), density.density * density.fontScale)
            while (sp > SMALLEST_SP && (g.cellW * snapshot.cols > size.width || g.cellH * snapshot.rows > size.height)) {
                sp -= 0.5f
                g = Glyphs(measurer, sp, density.density * density.fontScale)
            }
            g
        }
    }
    LaunchedEffect(size, own) {
        if (size.width > 0 && size.height > 0) {
            session.fit(size.width / own.cellW, size.height / own.cellH)
            latest.ready()
        }
    }

    val still = LocalMovement.current.subdued
    var lit by remember { mutableStateOf(true) }
    val blinks = focused && !still && snapshot.cursor.visible && snapshot.cursor.blink != false
    LaunchedEffect(blinks, snapshot.cursor) {
        lit = true
        while (blinks) {
            delay(BLINK_MS)
            lit = !lit
        }
    }

    val top = session.top
    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged { size = it }
            .testTag("vt")
            .semantics {
                contentDescription = (0 until snapshot.rows).joinToString("\n") { snapshot.line(top + it)?.text().orEmpty() }
                vtCells = VtCellSize(glyphs.cellW, glyphs.cellH, snapshot.cols, snapshot.rows, session.textSp)
            }
            .focusRequester(focus)
            .onFocusChanged {
                focused = it.isFocused
                onFocus(it.isFocused)
            }
            .onPreviewKeyEvent { focused && typed(it, session, latest) }
            .focusable()
            .pointerHoverIcon(if (overLink) PointerIcon.Hand else PointerIcon.Text)
            .pointerInput(session, glyphs) { mouse(session, glyphs, focus, { latest }) { overLink = it } },
    ) {
        Canvas(Modifier.fillMaxSize().clipToBounds()) {
            draw(session, glyphs, focused, lit)
        }
    }
}

private const val SMALLEST_SP = 4f

// ---- The keyboard

private val NAMED = mapOf(
    Key.DirectionUp to VtNamedKey.Up, Key.DirectionDown to VtNamedKey.Down,
    Key.DirectionLeft to VtNamedKey.Left, Key.DirectionRight to VtNamedKey.Right,
    Key.MoveHome to VtNamedKey.Home, Key.MoveEnd to VtNamedKey.End,
    Key.Insert to VtNamedKey.Insert, Key.Delete to VtNamedKey.Delete,
    Key.PageUp to VtNamedKey.PageUp, Key.PageDown to VtNamedKey.PageDown,
    Key.Enter to VtNamedKey.Enter, Key.Tab to VtNamedKey.Tab,
    Key.Backspace to VtNamedKey.Backspace, Key.Escape to VtNamedKey.Escape,
    Key.F1 to VtNamedKey.F1, Key.F2 to VtNamedKey.F2, Key.F3 to VtNamedKey.F3, Key.F4 to VtNamedKey.F4,
    Key.F5 to VtNamedKey.F5, Key.F6 to VtNamedKey.F6, Key.F7 to VtNamedKey.F7, Key.F8 to VtNamedKey.F8,
    Key.F9 to VtNamedKey.F9, Key.F10 to VtNamedKey.F10, Key.F11 to VtNamedKey.F11, Key.F12 to VtNamedKey.F12,
)

/** The keys that stand for a character, for Ctrl and Alt, which type nothing by themselves. */
private val CHARS: Map<Key, Char> = buildMap {
    val letters = listOf(
        Key.A, Key.B, Key.C, Key.D, Key.E, Key.F, Key.G, Key.H, Key.I, Key.J, Key.K, Key.L, Key.M,
        Key.N, Key.O, Key.P, Key.Q, Key.R, Key.S, Key.T, Key.U, Key.V, Key.W, Key.X, Key.Y, Key.Z,
    )
    letters.forEachIndexed { i, k -> put(k, 'a' + i) }
    listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)
        .forEachIndexed { i, k -> put(k, '0' + i) }
    put(Key.Spacebar, ' ')
    put(Key.LeftBracket, '[')
    put(Key.RightBracket, ']')
    put(Key.Backslash, '\\')
    put(Key.Slash, '/')
}

private val MODIFIERS = setOf(
    Key.CtrlLeft, Key.CtrlRight, Key.ShiftLeft, Key.ShiftRight, Key.AltLeft, Key.AltRight, Key.MetaLeft, Key.MetaRight, Key.CapsLock,
)

/** Every key is the terminal's while it has them, but for the few said here. True where it was used up. */
private fun typed(e: KeyEvent, session: TermSession, actions: VtActions): Boolean {
    // The system's own (the Windows or Command key).
    if (e.key in MODIFIERS || e.isMetaPressed) return false
    val ctrl = e.isCtrlPressed
    val alt = e.isAltPressed
    val shift = e.isShiftPressed
    val down = e.type == KeyEventType.KeyDown
    if (down && ctrl && !alt) {
        if (shift) when (e.key) {
            Key.C -> {
                session.selectedText()?.let(actions.copy)
                return true
            }
            Key.V -> {
                actions.paste()
                return true
            }
            Key.F -> {
                actions.find()
                return true
            }
        }
        when (e.key) {
            Key.Equals, Key.Plus, Key.NumPadAdd -> {
                session.zoom(1)
                return true
            }
            // With Shift it's Ctrl+_, the program's.
            Key.Minus, Key.NumPadSubtract -> if (!shift) {
                session.zoom(-1)
                return true
            }
            Key.Zero, Key.NumPad0 -> if (!shift) {
                session.zoom(0)
                return true
            }
            Key.C -> session.selectedText()?.let {
                actions.copy(it)
                session.clearSelection()
                return true
            }
        }
    }
    val mods = VtMods(shift = shift, alt = alt, ctrl = ctrl)
    if (down) {
        if (e.key == Key.NumPadEnter) {
            session.key(VtKey.Keypad('\r'), mods)
            return true
        }
        NAMED[e.key]?.let {
            session.key(VtKey.Named(it), mods)
            return true
        }
        if (ctrl && !alt) {
            val char = if (shift && e.key == Key.Minus) '_' else CHARS[e.key]
            if (char != null) session.key(VtKey.Typed(char.toString()), mods)
            return true
        }
        if (alt && !ctrl) CHARS[e.key]?.let {
            session.type((if (shift) it.uppercaseChar() else it).toString(), alt = true)
            return true
        }
    }
    val text = SharedUi.platform.input.typedText(e) ?: return true
    // What Ctrl or Alt with a key also "types" was sent above. Ctrl with Alt is AltGr on some systems: its character is typed.
    if (ctrl && !alt) return true
    if (alt && !ctrl && text.length == 1 && text[0].isLetterOrDigit()) return true
    session.type(text, alt = alt && !ctrl)
    return true
}

// ---- The mouse

private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.mouse(
    session: TermSession,
    glyphs: Glyphs,
    focus: FocusRequester,
    actions: () -> VtActions,
    overLink: (Boolean) -> Unit,
) {
    var from: VtPoint? = null
    var clicks = 0
    var last: VtPoint? = null
    var lastAt = 0L
    var turned = 0f
    fun cell(at: Offset) = floor(at.x / glyphs.cellW).toInt().coerceIn(0, session.snapshot.cols - 1) to
        floor(at.y / glyphs.cellH).toInt().coerceIn(0, session.snapshot.rows - 1)
    fun point(at: Offset) = cell(at).let { (col, row) -> VtPoint(session.top + row, col) }
    fun PointerEvent.mods() = VtMods(keyboardModifiers.isShiftPressed, keyboardModifiers.isAltPressed, keyboardModifiers.isCtrlPressed)
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent()
            val change = e.changes.firstOrNull() ?: continue
            val at = change.position
            when (e.type) {
                PointerEventType.Press -> if (e.buttons.isPrimaryPressed) {
                    focus.requestFocus()
                    change.consume()
                    val here = point(at)
                    if (e.keyboardModifiers.isCtrlPressed) {
                        session.linkAt(here)?.let { actions().link(it) }
                        from = null
                        continue
                    }
                    clicks = if (here == last && change.uptimeMillis - lastAt < CLICK_MS) clicks % 3 + 1 else 1
                    last = here
                    lastAt = change.uptimeMillis
                    from = here
                    session.clearSelection()
                    if (clicks > 1) session.select(here, here, clicks)
                }
                PointerEventType.Move -> {
                    val start = from
                    if (start != null && e.buttons.isPrimaryPressed) {
                        change.consume()
                        if (at.y < 0) session.nudge(-1) else if (at.y > size.height) session.nudge(1)
                        session.select(start, point(at), clicks)
                    } else {
                        overLink(e.keyboardModifiers.isCtrlPressed && session.linkAt(point(at)) != null)
                    }
                }
                PointerEventType.Release -> from = null
                PointerEventType.Exit -> overLink(false)
                PointerEventType.Scroll -> {
                    change.consume()
                    turned -= change.scrollDelta.y
                    // A touchpad sends parts of a notch.
                    val notches = turned.toInt()
                    if (notches != 0 && abs(turned) >= 1) {
                        turned -= notches
                        val (col, row) = cell(at)
                        session.wheel(notches, col, row, e.mods())
                    }
                }
            }
        }
    }
}

// ---- Drawing

/** The colours the page gives xterm.js (assets/term/index.html), so a program looks the same in both apps. */
private val ANSI = longArrayOf(
    0xFF11141F, 0xFFEE4468, 0xFF6FE0C2, 0xFFFFA63C, 0xFF8AB4FF, 0xFFD69CFF, 0xFF7FE7FF, 0xFFB6B1A2,
    0xFF8E8C80, 0xFFFF9C9C, 0xFFB3E8CF, 0xFFF2CC6E, 0xFFAFCBFF, 0xFFE5BDFF, 0xFFA9F0FF, 0xFFF1E9D6,
)
private val Selected = Color(0x476FE0C2)
private val Found = Color(0xFF4A4326)
private val FoundHere = Color(0xFF2F7A4A)
private val CUBE = intArrayOf(0, 95, 135, 175, 215, 255)

private fun colour(c: VtColour, otherwise: Color): Color {
    c.rgb?.let { return Color(0xFF000000.toInt() or it) }
    val n = c.index ?: return otherwise
    return when {
        n < 16 -> Color(ANSI[n])
        n < 232 -> (n - 16).let { Color(CUBE[it / 36], CUBE[it / 6 % 6], CUBE[it % 6]) }
        else -> (8 + (n - 232) * 10).let { Color(it, it, it) }
    }
}

/** A cell's ink and ground, with bold's bright colour, dim, inverse and the screen drawn inverted applied. */
private fun colours(style: VtStyle, reversed: Boolean): Pair<Color, Color> {
    val index = style.fg.index
    val fg = if (style.bold && index != null && index < 8) VtColour.indexed(index + 8) else style.fg
    var ink = colour(fg, if (reversed) Hue.ground else Hue.text)
    var ground = colour(style.bg, if (reversed) Hue.text else Hue.ground)
    if (style.inverse) ink = ground.also { ground = ink }
    if (style.dim) ink = ink.copy(alpha = 0.55f)
    return ink to ground
}

/** How many rows have been laid out, for the test that an unchanged one isn't again. */
internal var vtRowsLaidOut = 0
    private set

private class Piece(val x: Float, val layout: TextLayoutResult, val colour: Color, val squeeze: Float)
private class Drawn(val cp: Int, val col: Int, val colour: Color)
private class Fill(val col: Int, val cols: Int, val colour: Color)
private class Mark(val col: Int, val cols: Int, val style: VtStyle, val ink: Color)

/** One row laid out: what's behind it, its words, its boxes and its lines. */
private class Plan(val fills: List<Fill>, val pieces: List<Piece>, val boxes: List<Drawn>, val marks: List<Mark>)

/** The font at one size, its cell, and what has been laid out with it: a row that didn't change is the same object and isn't laid out again. */
private class Glyphs(private val measurer: TextMeasurer, val sp: Float, private val pxPerSp: Float) {
    private val base = TextStyle(fontFamily = Faces.code, fontSize = sp.sp, fontFeatureSettings = SharedUi.platform.fonts.monoFeatures)
    private val advance: Float
    val cellW: Int
    val cellH: Int
    private val spaced: TextStyle
    private val laid = HashMap<Triple<String, Boolean, Boolean>, TextLayoutResult>()
    private var plans = IdentityHashMap<VtRow, Plan>()
    private var next = IdentityHashMap<VtRow, Plan>()
    private var reversed = false

    init {
        val ten = measurer.measure("MMMMMMMMMM", base)
        advance = ten.getHorizontalPosition(10, true) / 10
        cellW = maxOf(1, advance.roundToInt())
        cellH = maxOf(1, ten.size.height)
        // A run of letters keeps to the grid: what rounding the cell added goes between them.
        spaced = base.copy(letterSpacing = ((cellW - advance) / (sp * pxPerSp)).em)
    }

    fun layout(text: String, bold: Boolean, italic: Boolean): TextLayoutResult {
        if (laid.size > KEPT) laid.clear()
        return laid.getOrPut(Triple(text, bold, italic)) {
            measurer.measure(
                text,
                spaced.copy(fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal),
                softWrap = false, maxLines = 1,
            )
        }
    }

    fun plan(row: VtRow, cols: Int, screenReversed: Boolean): Plan {
        if (screenReversed != reversed) {
            reversed = screenReversed
            plans.clear()
            next.clear()
        }
        next[row]?.let { return it }
        val plan = plans[row] ?: make(row, cols)
        next[row] = plan
        return plan
    }

    /** The rows of the frame just drawn are the ones kept. */
    fun drawn() {
        plans = next
        next = IdentityHashMap()
    }

    private fun make(row: VtRow, cols: Int): Plan {
        vtRowsLaidOut++
        val fills = ArrayList<Fill>()
        val pieces = ArrayList<Piece>()
        val boxes = ArrayList<Drawn>()
        val marks = ArrayList<Mark>()
        val run = StringBuilder()
        var runAt = 0
        var runStyle = VtStyle.Plain
        var runInk = Color.Unspecified
        fun flush() {
            if (run.isNotBlank()) pieces.add(Piece(runAt * cellW.toFloat(), layout(run.toString(), runStyle.bold, runStyle.italic), runInk, 1f))
            run.setLength(0)
        }
        var col = 0
        val length = minOf(row.length, cols)
        while (col < length) {
            val style = row.style(col)
            val width = maxOf(1, row.width(col))
            val text = row.text(col)
            val (ink, ground) = colours(style, reversed)
            if (ground != if (reversed) Hue.text else Hue.ground) {
                val before = fills.lastOrNull()
                if (before != null && before.colour == ground && before.col + before.cols == col) {
                    fills[fills.lastIndex] = Fill(before.col, before.cols + width, ground)
                } else fills.add(Fill(col, width, ground))
            }
            if (style.underline != VtUnderline.None || style.strike || style.overline) marks.add(Mark(col, width, style, ink))
            val plain = width == 1 && text.length == 1 && text[0] in ' '..'~'
            if (style.hidden || text.isEmpty() || !plain || style.bold != runStyle.bold || style.italic != runStyle.italic || ink != runInk) flush()
            if (!style.hidden && text.isNotEmpty()) {
                if (plain) {
                    if (run.isEmpty()) {
                        runAt = col
                        runStyle = style
                        runInk = ink
                    }
                    run.append(text)
                } else if (text.length == 1 && text[0] in BOX_FIRST..BLOCK_LAST) {
                    boxes.add(Drawn(text[0].code, col, ink))
                } else {
                    // One character in its own cell or two: centred, and squeezed where another font's is wider.
                    val laid = layout(text, style.bold, style.italic)
                    val room = width * cellW.toFloat()
                    val squeeze = minOf(1f, room / laid.size.width.coerceAtLeast(1))
                    pieces.add(Piece(col * cellW + (room - laid.size.width * squeeze) / 2, laid, ink, squeeze))
                }
            }
            col += width
        }
        flush()
        return Plan(fills, pieces, boxes, marks)
    }

    private companion object {
        const val KEPT = 4000
    }
}

private fun DrawScope.draw(session: TermSession, g: Glyphs, focused: Boolean, lit: Boolean) {
    val s = session.snapshot
    val top = session.top
    val reversed = s.modes.reverseScreen
    val w = g.cellW.toFloat()
    val h = g.cellH.toFloat()
    drawRect(if (reversed) Hue.text else Hue.ground)
    val selection = session.selection
    val found = session.found
    for (i in 0 until s.rows) {
        val line = top + i
        val row = s.line(line) ?: continue
        val plan = g.plan(row, s.cols, reversed)
        val y = i * h
        for (f in plan.fills) drawRect(f.colour, Offset(f.col * w, y), Size(f.cols * w, h))
        for ((n, hit) in found.withIndex()) band(hit, line, s.cols, w, h, y, if (n == session.foundAt) FoundHere else Found)
        selection?.let { band(it, line, s.cols, w, h, y, Selected) }
        for (p in plan.pieces) words(p, y)
        for (b in plan.boxes) box(b.cp, b.col * w, y, w, h, b.colour)
        for (m in plan.marks) marks(m, y, w, h)
    }
    g.drawn()
    cursor(session, g, focused, lit)
}

private fun DrawScope.band(of: VtSelection, line: Long, cols: Int, w: Float, h: Float, y: Float, colour: Color) {
    if (line < of.start.line || line > of.end.line) return
    val from = if (line == of.start.line) of.start.col else 0
    val to = if (line == of.end.line) of.end.col + 1 else cols
    drawRect(colour, Offset(from * w, y), Size((to - from) * w, h))
}

private fun DrawScope.words(p: Piece, y: Float) {
    if (p.squeeze >= 1f) drawText(p.layout, p.colour, Offset(p.x, y))
    else scale(p.squeeze, 1f, pivot = Offset(p.x, y)) { drawText(p.layout, p.colour, Offset(p.x, y)) }
}

private fun DrawScope.marks(m: Mark, y: Float, w: Float, h: Float) {
    val x = m.col * w
    val wide = m.cols * w
    val thick = maxOf(1f, (h / 16).roundToInt().toFloat())
    val colour = colour(m.style.underlineColour, m.ink)
    fun rule(at: Float, c: Color) = drawRect(c, Offset(x, at), Size(wide, thick))
    val under = y + h - 2 * thick
    when (m.style.underline) {
        VtUnderline.None -> {}
        VtUnderline.Single -> rule(under, colour)
        VtUnderline.Double -> {
            rule(under - 2 * thick, colour)
            rule(under, colour)
        }
        VtUnderline.Dotted, VtUnderline.Dashed -> {
            val on = if (m.style.underline == VtUnderline.Dotted) thick else w / 2
            drawLine(colour, Offset(x, under), Offset(x + wide, under), thick, pathEffect = PathEffect.dashPathEffect(floatArrayOf(on, on)))
        }
        VtUnderline.Curly -> {
            val path = Path().apply {
                moveTo(x, under)
                var at = x
                var up = true
                while (at < x + wide) {
                    quadraticTo(at + w / 4, under + if (up) -2 * thick else 2 * thick, at + w / 2, under)
                    at += w / 2
                    up = !up
                }
            }
            clipRect(x, y, x + wide, y + h) { drawPath(path, colour, style = Stroke(thick)) }
        }
    }
    if (m.style.strike) rule(y + (h / 2).roundToInt(), m.ink)
    if (m.style.overline) rule(y, m.ink)
}

private fun DrawScope.cursor(session: TermSession, g: Glyphs, focused: Boolean, lit: Boolean) {
    val s = session.snapshot
    val c = s.cursor
    val i = s.screenLine + c.row - session.top
    if (!c.visible || i < 0 || i >= s.rows) return
    val w = g.cellW.toFloat()
    val h = g.cellH.toFloat()
    val row = s.line(s.screenLine + c.row) ?: return
    val at = Offset(c.col * w, i * h)
    val wide = w * maxOf(1, row.width(c.col))
    val colour = Hue.highlight
    val thick = maxOf(1f, (w / 6).roundToInt().toFloat())
    // Without the keys it's an outline, so it's plain where typing doesn't go.
    if (!focused) {
        drawRect(colour, at + Offset(0.5f, 0.5f), Size(wide - 1, h - 1), style = Stroke(1f))
        return
    }
    if (!lit) return
    when (c.shape ?: VtCursorShape.Bar) {
        VtCursorShape.Block -> {
            drawRect(colour, at, Size(wide, h))
            val text = row.text(c.col)
            if (text.isNotEmpty()) drawText(g.layout(text, row.style(c.col).bold, row.style(c.col).italic), Hue.ground, at)
        }
        VtCursorShape.Underline -> drawRect(colour, at + Offset(0f, h - thick * 2), Size(wide, thick * 2))
        VtCursorShape.Bar -> drawRect(colour, at, Size(thick, h))
    }
}
