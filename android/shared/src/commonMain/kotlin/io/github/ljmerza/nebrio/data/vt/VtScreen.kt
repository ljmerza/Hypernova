package io.github.ljmerza.nebrio.data.vt

import io.github.ljmerza.nebrio.data.term.LINK_LIMIT

/** How many columns a character takes: a holder says which in `tty.opened`'s `unicode` ("15-graphemes" or "6"). */
enum class VtWidthRules { Graphemes, Unicode6 }

/**
 * A terminal without a screen: it takes what a session's terminal sends ([feed]) and keeps the grid, the cursor,
 * the modes and the scrollback. It behaves as xterm does (ECMA-48 and xterm's control sequences); characters' widths
 * are counted as the holder counts them, so a `tty.screen` draws as it was.
 *
 * Not safe to use from two threads at once: feed it and take its [snapshot]s on one. A snapshot never changes
 * and may go anywhere.
 */
class VtScreen(
    cols: Int,
    rows: Int,
    scrollbackLimit: Int = 5000,
    var widths: VtWidthRules = VtWidthRules.Graphemes,
    private val onEvent: (VtEvent) -> Unit = {},
) {
    private class Saved(
        var col: Int = 0,
        var row: Int = 0,
        var waiting: Boolean = false,
        var style: VtStyle = VtStyle.Plain,
        var origin: Boolean = false,
        var sets: Int = 0,
        var set: Int = 0,
    )

    var cols = cols.coerceIn(1, MOST)
        private set
    var rows = rows.coerceIn(1, MOST)
        private set

    private val limit = scrollbackLimit.coerceAtLeast(0)
    private val history = ArrayDeque<VtRow>()
    private var historyMade: List<VtRow>? = null

    /** The lines that are gone for good, so the ones left keep their numbers. */
    private var dropped = 0L

    private var main = blankScreen()
    private var alternate = blankScreen()
    private var lines = main

    private var col = 0
    private var row = 0

    /** The last column has been written: the next character wraps first. */
    private var waiting = false
    private var top = 0
    private var bottom = this.rows - 1
    private var tabs = BooleanArray(this.cols) { it % 8 == 0 }

    private val styles = HashMap<VtStyle, VtStyle>()
    private var style = VtStyle.Plain

    /** What erased cells take: the background in force. */
    private var erased = VtStyle.Plain

    /** G0 and G1, a bit each: set where it's the line-drawing set. [set] says which of the two is in use. */
    private var sets = 0
    private var set = 0

    private var savedMain = Saved()
    private var savedAlternate = Saved()

    /** Where the cursor was when the main screen was left: what a resize meanwhile keeps on its text. */
    private val left = Saved()

    var modes = VtModes()
        private set
    private var cursorVisible = true
    private var cursorShape: VtCursorShape? = null
    private var cursorBlink: Boolean? = null
    private var title = ""
    private val titles = ArrayList<String>()

    /** The cell the last character went into, which a combining mark may still join. */
    private var lastLine: VtLine? = null
    private var lastCol = 0
    private var lastWidth = 0

    private var last: VtSnapshot? = null

    private val parser = VtParser(object : VtParser.Handler {
        override fun print(cp: Int) = this@VtScreen.print(cp)
        override fun control(code: Int) = this@VtScreen.control(code)
        override fun escape(intermediate: String, final: Char) = this@VtScreen.escape(intermediate, final)
        override fun sequence(prefix: Char, params: VtParams, intermediate: String, final: Char) =
            this@VtScreen.sequence(prefix, params, intermediate, final)

        override fun command(words: String) = this@VtScreen.command(words)
    })

    /** Bytes as the terminal socket's binary frames carry them, cut anywhere. */
    fun feed(bytes: ByteArray, from: Int = 0, to: Int = bytes.size) = parser.feed(bytes, from, to)

    /** Text, such as a `tty.screen`'s `contents` (after a [reset]), cut anywhere. */
    fun feed(text: String) = parser.feed(text)

    /** As new: what a terminal does before it draws a snapshot. The size and the width rules stay. */
    fun reset() {
        parser.reset()
        fullReset()
        last = null
    }

    /**
     * The terminal as it is now. While a program holds the picture (2026) it's the last one taken, unless
     * [evenIfHeld]: a program that never lets go is the caller's to time out.
     */
    fun snapshot(evenIfHeld: Boolean = false): VtSnapshot {
        val before = last
        if (modes.synchronized && !evenIfHeld && before != null) return before
        val screen = ArrayList<VtRow>(rows)
        for (line in lines) screen.add(line.row())
        val changed = ArrayList<Int>()
        for (i in screen.indices) if (screen[i] !== before?.screen?.getOrNull(i)) changed.add(i)
        val past = if (modes.alternateScreen) emptyList() else historyMade ?: ArrayList(history).also { historyMade = it }
        return VtSnapshot(
            cols, rows, past, screen, dropped + history.size - past.size,
            VtCursor(col, row, cursorVisible, cursorShape, cursorBlink), modes, title, changed,
        ).also { last = it }
    }

    // ---- Printing

    private fun print(code: Int) {
        var cp = code
        if (cp == 0xfeff) return
        if (sets and (1 shl set) != 0 && cp in 0x60..0x7e) cp = LINE_DRAWING[cp - 0x60].code
        lastLine?.let { if (join(it, cp)) return }
        var width = widthOf(cp, widths)
        if (width > cols) width = 1
        if (waiting) wrap()
        if (col + width > cols) {
            if (modes.autowrap) {
                erase(lines[row], col, cols)
                wrap()
            } else {
                // Nowhere to put it: it isn't drawn.
                lastLine = null
                return
            }
        }
        val line = lines[row]
        if (modes.insert) insertCells(width)
        put(line, col, cp, width)
        lastLine = line
        lastCol = col
        lastWidth = width
        advance(width)
    }

    private fun put(line: VtLine, at: Int, cp: Int, width: Int) {
        split(line, at)
        split(line, at + width)
        line.set(at, cp, style)
        if (width == 2) line.set(at + 1, TAIL, style)
    }

    /** Blanks a wide character that a cut before column [at] would go through. */
    private fun split(line: VtLine, at: Int) {
        if (at <= 0 || at >= cols || line.codes[at] != TAIL) return
        line.set(at - 1, 0, line.styles[at - 1])
        line.set(at, 0, line.styles[at])
    }

    private fun advance(by: Int) {
        if (col + by < cols) {
            col += by
        } else {
            col = cols - 1
            waiting = modes.autowrap
        }
    }

    private fun wrap() {
        waiting = false
        col = 0
        val line = lines[row]
        if (row == bottom || row < rows - 1) {
            line.wrapped = true
            index(wrapping = true)
        }
    }

    /** Joins [cp] to the character before it, where it's part of it. */
    private fun join(line: VtLine, cp: Int): Boolean {
        val at = lastCol
        val before = line.text(at)
        if (before.isEmpty()) return false
        val width = joinedWidth(before, lastWidth, cp, widths).coerceAtMost(cols)
        if (width == 0) return false
        val text = before + String(Character.toChars(cp))
        var target = line
        var x = at
        if (width > lastWidth) {
            if (x + width > cols) {
                if (!modes.autowrap) {
                    line.cluster(x, text)
                    return true
                }
                val first = line.codes[x]
                val drawn = line.styles[x]
                line.set(x, 0, drawn)
                waiting = false
                wrap()
                target = lines[row]
                x = 0
                put(target, 0, first, width)
                col = 0
                advance(width)
            } else {
                split(target, x + width)
                target.set(x + 1, TAIL, target.styles[x])
                waiting = false
                col = x + 1
                advance(1)
            }
        }
        target.cluster(x, text)
        lastLine = target
        lastCol = x
        lastWidth = maxOf(width, lastWidth)
        return true
    }

    // ---- Moving and scrolling

    private fun blankLine() = VtLine(cols, erased)

    private fun blankScreen() = ArrayDeque<VtLine>().also { d -> repeat(rows) { d.add(VtLine(cols, VtStyle.Plain)) } }

    private fun keep(line: VtRow) {
        if (limit == 0) {
            dropped++
            return
        }
        history.add(line)
        if (history.size > limit) {
            history.removeFirst()
            dropped++
        }
        historyMade = null
    }

    private fun forgetHistory() {
        dropped += history.size
        history.clear()
        historyMade = null
    }

    /** The line above [at] no longer goes on into it. */
    private fun unlink(at: Int) {
        if (at > 0) {
            lines[at - 1].wrapped = false
            return
        }
        if (modes.alternateScreen) return
        val above = history.lastOrNull()?.takeIf { it.wrapped } ?: return
        val copy = lineOf(above)
        copy.wrapped = false
        history[history.lastIndex] = copy.row()
        historyMade = null
    }

    /** The lines from [from] to the region's end go up by [count]; those that leave the screen's top are kept if [save]. */
    private fun scrollUp(count: Int, from: Int = top, save: Boolean = false, wrapping: Boolean = false) {
        val n = count.coerceAtMost(bottom - from + 1)
        if (!save) unlink(from)
        repeat(n) {
            if (bottom < rows - 1 && !wrapping) lines[bottom].wrapped = false
            val gone = lines.removeAt(from)
            if (save) keep(gone.kept())
            lines.add(bottom, blankLine())
        }
    }

    private fun scrollDown(count: Int, from: Int = top) {
        val n = count.coerceAtMost(bottom - from + 1)
        unlink(from)
        repeat(n) {
            lines.removeAt(bottom)
            lines.add(from, blankLine())
        }
        lines[bottom].wrapped = false
    }

    private fun index(wrapping: Boolean = false) {
        if (row == bottom) scrollUp(1, save = top == 0 && !modes.alternateScreen, wrapping = wrapping)
        else if (row < rows - 1) row++
    }

    private fun reverseIndex() {
        if (row == top) scrollDown(1) else if (row > 0) row--
    }

    /** To a column and row of the screen; in origin mode the row counts from the region's top and stays in it. */
    private fun moveTo(x: Int, y: Int) {
        col = x.coerceIn(0, cols - 1)
        row = if (modes.origin) (top + y).coerceIn(top, bottom) else y.coerceIn(0, rows - 1)
        waiting = false
    }

    private fun moveToRow(y: Int) = moveTo(col, y)

    private fun up(n: Int) {
        row = (row - n).coerceAtLeast(if (row >= top) top else 0)
        waiting = false
    }

    private fun down(n: Int) {
        row = (row + n).coerceAtMost(if (row <= bottom) bottom else rows - 1)
        waiting = false
    }

    private fun across(x: Int) {
        col = x.coerceIn(0, cols - 1)
        waiting = false
    }

    private fun tab(n: Int) {
        repeat(n.coerceAtMost(cols)) {
            var x = col + 1
            while (x < cols - 1 && !tabs[x]) x++
            col = x.coerceAtMost(cols - 1)
        }
    }

    private fun backTab(n: Int) {
        repeat(n.coerceAtMost(cols)) {
            var x = col - 1
            while (x > 0 && !tabs[x]) x--
            col = x.coerceAtLeast(0)
        }
        waiting = false
    }

    // ---- Erasing, inserting, deleting

    private fun erase(line: VtLine, from: Int, to: Int) {
        var a = from
        var b = to
        if (a > 0 && line.codes[a] == TAIL) a--
        if (b < cols && line.codes[b] == TAIL) b++
        line.fill(a, b, erased)
        if (b == cols) line.wrapped = false
    }

    private fun eraseInLine(how: Int) {
        val line = lines[row]
        when (how) {
            0 -> {
                if (col == 0) unlink(row)
                erase(line, col, cols)
            }
            1 -> {
                unlink(row)
                erase(line, 0, col + 1)
            }
            2 -> {
                unlink(row)
                erase(line, 0, cols)
            }
            else -> return
        }
        waiting = false
    }

    private fun eraseLines(from: Int, to: Int) {
        if (from >= to) return
        unlink(from)
        for (i in from until to) erase(lines[i], 0, cols)
    }

    private fun eraseInDisplay(how: Int) {
        when (how) {
            0 -> {
                eraseInLine(0)
                eraseLines(row + 1, rows)
            }
            1 -> {
                eraseInLine(1)
                eraseLines(0, row)
            }
            2 -> eraseLines(0, rows)
            3 -> if (!modes.alternateScreen) forgetHistory()
            else -> return
        }
        waiting = false
    }

    private fun insertCells(count: Int) {
        val line = lines[row]
        val n = count.coerceAtMost(cols - col)
        split(line, col)
        split(line, cols - n)
        line.move(col, col + n, cols - col - n)
        line.fill(col, col + n, erased)
        line.wrapped = false
    }

    private fun deleteCells(count: Int) {
        val line = lines[row]
        val n = count.coerceAtMost(cols - col)
        split(line, col)
        split(line, col + n)
        line.move(col + n, col, cols - col - n)
        line.fill(cols - n, cols, erased)
        line.wrapped = false
        waiting = false
    }

    private fun insertLines(n: Int) {
        if (row !in top..bottom) return
        scrollDown(n, from = row)
        across(0)
    }

    private fun deleteLines(n: Int) {
        if (row !in top..bottom) return
        scrollUp(n, from = row)
        across(0)
    }

    // ---- Controls and escape sequences

    private fun control(code: Int) {
        lastLine = null
        when (code) {
            0x07 -> onEvent(VtEvent.Bell)
            0x08 -> across(col - 1)
            0x09 -> tab(1)
            0x0a, 0x0b, 0x0c -> {
                if (modes.newline) col = 0
                waiting = false
                index()
            }
            0x0d -> across(0)
            0x0e -> set = 1
            0x0f -> set = 0
        }
    }

    private fun escape(intermediate: String, final: Char) {
        lastLine = null
        when (intermediate) {
            "" -> when (final) {
                '7' -> save()
                '8' -> restore()
                'D' -> {
                    waiting = false
                    index()
                }
                'E' -> {
                    across(0)
                    index()
                }
                'H' -> tabs[col] = true
                'M' -> {
                    waiting = false
                    reverseIndex()
                }
                'c' -> fullReset()
                '=' -> modes = modes.copy(applicationKeypad = true)
                '>' -> modes = modes.copy(applicationKeypad = false)
            }
            "(", ")" -> {
                val bit = if (intermediate == "(") 1 else 2
                sets = if (final == '0') sets or bit else sets and bit.inv()
            }
            "#" -> if (final == '8') {
                top = 0
                bottom = rows - 1
                moveTo(0, 0)
                for (line in lines) {
                    for (x in 0 until cols) line.set(x, 'E'.code, VtStyle.Plain)
                    line.wrapped = false
                }
            }
        }
    }

    private fun sequence(prefix: Char, p: VtParams, intermediate: String, final: Char) {
        // A repeat goes by the character before it, and is not itself a place to join one.
        val repeated = lastLine?.text(lastCol).orEmpty()
        lastLine = null
        if (intermediate.isNotEmpty()) {
            when {
                intermediate == " " && final == 'q' && prefix.code == 0 -> cursorStyle(p.at(0))
                intermediate == "!" && final == 'p' && prefix.code == 0 -> softReset()
                intermediate == "$" && final == 'p' && (prefix.code == 0 || prefix == '?') -> reportMode(prefix == '?', p.at(0))
            }
            return
        }
        when (prefix) {
            '?' -> when (final) {
                'h' -> for (i in 0 until p.size) privateMode(p.at(i), true)
                'l' -> for (i in 0 until p.size) privateMode(p.at(i), false)
                'J' -> eraseInDisplay(p.at(0))
                'K' -> eraseInLine(p.at(0))
                'n' -> if (p.at(0) == 6) reply("\u001b[?${reportedRow()};${col + 1}R")
            }
            // Not the device attributes' own answer, which has three numbers.
            '>' -> if (final == 'c' && p.size <= 1 && p.at(0) == 0) reply("\u001b[>0;276;0c")
            0.toChar() -> when (final) {
                '@' -> insertCells(p.count(0))
                'A' -> up(p.count(0))
                'B', 'e' -> down(p.count(0))
                'C', 'a' -> across(col + p.count(0))
                'D' -> across(col - p.count(0))
                'E' -> {
                    down(p.count(0))
                    col = 0
                }
                'F' -> {
                    up(p.count(0))
                    col = 0
                }
                'G', '`' -> across(p.count(0) - 1)
                'H', 'f' -> moveTo(p.count(1) - 1, p.count(0) - 1)
                'I' -> tab(p.count(0))
                'J' -> eraseInDisplay(p.at(0))
                'K' -> eraseInLine(p.at(0))
                'L' -> insertLines(p.count(0))
                'M' -> deleteLines(p.count(0))
                'P' -> deleteCells(p.count(0))
                'S' -> scrollUp(p.count(0))
                'T' -> if (p.size <= 1) scrollDown(p.count(0))
                'X' -> {
                    erase(lines[row], col, (col + p.count(0)).coerceAtMost(cols))
                    waiting = false
                }
                'Z' -> backTab(p.count(0))
                'b' -> repeatCharacter(repeated, p.count(0))
                'c' -> if (p.size <= 1 && p.at(0) == 0) reply("\u001b[?1;2c")
                'd' -> moveToRow(p.count(0) - 1)
                'g' -> when (p.at(0)) {
                    0 -> tabs[col] = false
                    3 -> tabs.fill(false)
                }
                'h' -> for (i in 0 until p.size) ansiMode(p.at(i), true)
                'l' -> for (i in 0 until p.size) ansiMode(p.at(i), false)
                'm' -> rendition(p)
                'n' -> when (p.at(0)) {
                    5 -> reply("\u001b[0n")
                    6 -> reply("\u001b[${reportedRow()};${col + 1}R")
                }
                'r' -> region(p.count(0) - 1, p.at(1, rows).let { if (it == 0) rows else it } - 1)
                's' -> save()
                't' -> window(p)
                'u' -> restore()
            }
        }
    }

    /** REP: the character before, all of it, [times] more. */
    private fun repeatCharacter(text: String, times: Int) {
        if (text.isEmpty()) return
        repeat(times.coerceAtMost(cols * rows)) {
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                print(cp)
                i += Character.charCount(cp)
            }
        }
        lastLine = null
    }

    private fun reply(text: String) = onEvent(VtEvent.Reply(text))

    private fun reportedRow(): Int = (if (modes.origin) row - top else row) + 1

    private fun region(from: Int, to: Int) {
        val last = to.coerceAtMost(rows - 1)
        if (from >= last) return
        top = from
        bottom = last
        moveTo(0, 0)
    }

    private fun window(p: VtParams) {
        when (p.at(0)) {
            18 -> reply("\u001b[8;$rows;${cols}t")
            22 -> if (titles.size < TITLES) titles.add(title)
            23 -> titles.removeLastOrNull()?.let { retitle(it) }
        }
    }

    private fun cursorStyle(n: Int) {
        if (n !in 0..6) return
        cursorShape = when (n) {
            0 -> null
            1, 2 -> VtCursorShape.Block
            3, 4 -> VtCursorShape.Underline
            else -> VtCursorShape.Bar
        }
        cursorBlink = if (n == 0) null else n % 2 == 1
    }

    private fun save() {
        val s = if (modes.alternateScreen) savedAlternate else savedMain
        s.col = col
        s.row = row
        s.waiting = waiting
        s.style = style
        s.origin = modes.origin
        s.sets = sets
        s.set = set
    }

    private fun restore() {
        val s = if (modes.alternateScreen) savedAlternate else savedMain
        col = s.col.coerceIn(0, cols - 1)
        row = s.row.coerceIn(0, rows - 1)
        waiting = s.waiting && col == cols - 1
        use(s.style)
        modes = modes.copy(origin = s.origin)
        sets = s.sets
        set = s.set
    }

    // ---- Modes

    private fun ansiMode(n: Int, on: Boolean) {
        when (n) {
            4 -> modes = modes.copy(insert = on)
            20 -> modes = modes.copy(newline = on)
        }
    }

    private fun mouse(mode: VtMouseMode, on: Boolean) = modes.copy(mouse = if (on) mode else VtMouseMode.Off)

    private fun encoding(e: VtMouseEncoding, on: Boolean) = when {
        on -> modes.copy(mouseEncoding = e)
        modes.mouseEncoding == e -> modes.copy(mouseEncoding = VtMouseEncoding.Default)
        else -> modes
    }

    private fun privateMode(n: Int, on: Boolean) {
        when (n) {
            1 -> modes = modes.copy(applicationCursor = on)
            5 -> modes = modes.copy(reverseScreen = on)
            6 -> {
                modes = modes.copy(origin = on)
                moveTo(0, 0)
            }
            7 -> {
                modes = modes.copy(autowrap = on)
                if (!on) waiting = false
            }
            9 -> modes = mouse(VtMouseMode.Press, on)
            12 -> cursorBlink = on
            25 -> cursorVisible = on
            47 -> show(on)
            66 -> modes = modes.copy(applicationKeypad = on)
            1000 -> modes = mouse(VtMouseMode.Click, on)
            1002 -> modes = mouse(VtMouseMode.Drag, on)
            1003 -> modes = mouse(VtMouseMode.Any, on)
            1004 -> modes = modes.copy(focusReports = on)
            1005 -> modes = encoding(VtMouseEncoding.Utf8, on)
            1006 -> modes = encoding(VtMouseEncoding.Sgr, on)
            1015 -> modes = encoding(VtMouseEncoding.Urxvt, on)
            1047 -> {
                if (!on && modes.alternateScreen) eraseLines(0, rows)
                show(on)
            }
            1048 -> if (on) save() else restore()
            // Already on the other screen, it only saves the cursor: nothing is cleared.
            1049 -> if (on) {
                val there = modes.alternateScreen
                save()
                show(true)
                if (!there) eraseLines(0, rows)
            } else {
                show(false)
                restore()
            }
            2004 -> modes = modes.copy(bracketedPaste = on)
            2026 -> modes = modes.copy(synchronized = on)
        }
    }

    /** The alternate screen, or back to the main one. */
    private fun show(other: Boolean) {
        if (other == modes.alternateScreen) return
        if (other) {
            left.col = col
            left.row = row
            left.waiting = waiting
        }
        modes = modes.copy(alternateScreen = other)
        lines = if (other) alternate else main
    }

    private fun reportMode(private: Boolean, n: Int) {
        fun known(on: Boolean) = if (on) 1 else 2
        val state = if (!private) {
            when (n) {
                4 -> known(modes.insert)
                20 -> known(modes.newline)
                else -> 0
            }
        } else {
            when (n) {
                1 -> known(modes.applicationCursor)
                5 -> known(modes.reverseScreen)
                6 -> known(modes.origin)
                7 -> known(modes.autowrap)
                9 -> known(modes.mouse == VtMouseMode.Press)
                25 -> known(cursorVisible)
                47, 1047, 1049 -> known(modes.alternateScreen)
                66 -> known(modes.applicationKeypad)
                1000 -> known(modes.mouse == VtMouseMode.Click)
                1002 -> known(modes.mouse == VtMouseMode.Drag)
                1003 -> known(modes.mouse == VtMouseMode.Any)
                1004 -> known(modes.focusReports)
                1005 -> known(modes.mouseEncoding == VtMouseEncoding.Utf8)
                1006 -> known(modes.mouseEncoding == VtMouseEncoding.Sgr)
                1015 -> known(modes.mouseEncoding == VtMouseEncoding.Urxvt)
                2004 -> known(modes.bracketedPaste)
                2026 -> known(modes.synchronized)
                else -> 0
            }
        }
        reply("\u001b[${if (private) "?" else ""}$n;$state\$y")
    }

    private fun softReset() {
        modes = modes.copy(applicationCursor = false, applicationKeypad = false, origin = false, insert = false, autowrap = true)
        cursorVisible = true
        top = 0
        bottom = rows - 1
        sets = 0
        set = 0
        use(VtStyle.Plain)
        savedMain = Saved()
        savedAlternate = Saved()
    }

    private fun fullReset() {
        dropped += history.size + rows
        history.clear()
        historyMade = null
        modes = VtModes()
        softReset()
        main = blankScreen()
        alternate = blankScreen()
        lines = main
        col = 0
        row = 0
        waiting = false
        tabs = BooleanArray(cols) { it % 8 == 0 }
        styles.clear()
        cursorShape = null
        cursorBlink = null
        title = ""
        titles.clear()
        lastLine = null
    }

    // ---- Colours and attributes (SGR)

    private fun use(next: VtStyle) {
        if (styles.size >= STYLES) styles.clear()
        style = if (next == VtStyle.Plain) VtStyle.Plain else styles.getOrPut(next) { next }
        erased = if (style.bg.isDefault) VtStyle.Plain else VtStyle(bg = style.bg)
    }

    private fun rendition(p: VtParams) {
        var s = style
        var i = 0
        do {
            val n = p.at(i)
            var next = i + 1
            while (p.isSub(next)) next++
            when (n) {
                0 -> s = VtStyle(link = s.link)
                1 -> s = s.copy(bold = true)
                2 -> s = s.copy(dim = true)
                3 -> s = s.copy(italic = true)
                4 -> s = s.copy(underline = if (next > i + 1) VtUnderline.entries.getOrElse(p.at(i + 1)) { VtUnderline.Single } else VtUnderline.Single)
                5, 6 -> s = s.copy(blink = true)
                7 -> s = s.copy(inverse = true)
                8 -> s = s.copy(hidden = true)
                9 -> s = s.copy(strike = true)
                21 -> s = s.copy(underline = VtUnderline.Double)
                22 -> s = s.copy(bold = false, dim = false)
                23 -> s = s.copy(italic = false)
                24 -> s = s.copy(underline = VtUnderline.None)
                25 -> s = s.copy(blink = false)
                27 -> s = s.copy(inverse = false)
                28 -> s = s.copy(hidden = false)
                29 -> s = s.copy(strike = false)
                in 30..37 -> s = s.copy(fg = VtColour.indexed(n - 30))
                39 -> s = s.copy(fg = VtColour.Default)
                in 40..47 -> s = s.copy(bg = VtColour.indexed(n - 40))
                49 -> s = s.copy(bg = VtColour.Default)
                53 -> s = s.copy(overline = true)
                55 -> s = s.copy(overline = false)
                59 -> s = s.copy(underlineColour = VtColour.Default)
                in 90..97 -> s = s.copy(fg = VtColour.indexed(n - 90 + 8))
                in 100..107 -> s = s.copy(bg = VtColour.indexed(n - 100 + 8))
                38, 48, 58 -> {
                    val colour: VtColour?
                    if (next > i + 1) {
                        // With colons: 38:5:n, 38:2:r:g:b, or 38:2:<colour space>:r:g:b.
                        val r = if (next - i >= 6) i + 3 else i + 2
                        colour = when (p.at(i + 1)) {
                            5 -> VtColour.indexed(p.at(i + 2))
                            2 -> VtColour.rgb(p.at(r), p.at(r + 1), p.at(r + 2))
                            else -> null
                        }
                    } else {
                        val form = p.at(i + 1)
                        val whole = (form == 5 && i + 2 < p.size) || (form == 2 && i + 4 < p.size)
                        colour = when {
                            !whole -> null
                            form == 5 -> VtColour.indexed(p.at(i + 2))
                            else -> VtColour.rgb(p.at(i + 2), p.at(i + 3), p.at(i + 4))
                        }
                        // A colour cut short takes the numbers after it with it.
                        next = if (!whole) p.size else if (form == 5) i + 3 else i + 5
                    }
                    if (colour != null) {
                        s = when (n) {
                            38 -> s.copy(fg = colour)
                            48 -> s.copy(bg = colour)
                            else -> s.copy(underlineColour = colour)
                        }
                    }
                }
            }
            i = next
        } while (i < p.size)
        use(s)
    }

    // ---- Strings (OSC)

    private fun command(words: String) {
        lastLine = null
        val kind = words.substringBefore(';')
        if (kind.length == words.length) return
        val rest = words.substring(kind.length + 1)
        when (kind) {
            "0", "2" -> retitle(rest.take(TITLE_LENGTH))
            "8" -> {
                val params = rest.substringBefore(';')
                if (params.length == rest.length) return
                val uri = rest.substring(params.length + 1)
                val id = params.split(':').firstOrNull { it.startsWith("id=") }?.substring(3)
                use(style.copy(link = if (uri.isEmpty() || uri.length > LINK_LIMIT) null else VtLink(uri, id?.take(LINK_LIMIT))))
            }
            "52" -> clipboard(rest.substringBefore(';'), rest.substringAfter(';', ""))
        }
    }

    private fun retitle(next: String) {
        title = next
        onEvent(VtEvent.Title(next))
    }

    private fun clipboard(targets: String, data: String) {
        if (data == "?") {
            onEvent(VtEvent.Clipboard(targets, null))
            return
        }
        val bytes = try {
            java.util.Base64.getDecoder().decode(data)
        } catch (_: IllegalArgumentException) {
            return
        }
        onEvent(VtEvent.Clipboard(targets, String(bytes, Charsets.UTF_8)))
    }

    // ---- Size

    /**
     * A new size. Lines that wrapped by themselves are laid out again and the cursor stays on its text. The
     * lines' numbers no longer mean the same words afterwards: a selection or a find made before is to be dropped.
     */
    fun resize(cols: Int, rows: Int) {
        val wide = cols.coerceIn(1, MOST)
        val high = rows.coerceIn(1, MOST)
        if (wide == this.cols && high == this.rows) return
        val onAlternate = modes.alternateScreen
        // The main screen's own cursor: the live one, or where it was when the other screen came.
        val cursor = VtMark(
            history.size + if (onAlternate) left.row else row,
            if (onAlternate) left.col else col,
            if (onAlternate) left.waiting else waiting,
        )
        val saved = VtMark(history.size + savedMain.row, savedMain.col, savedMain.waiting)

        val all = ArrayList<VtLine>(history.size + this.rows)
        for (r in history) all.add(lineOf(r))
        all.addAll(main)
        val laid = reflow(all, this.cols, wide, listOf(cursor, saved))
        // Blank rows below the cursor go before anything leaves the top.
        while (laid.size > high && laid.size - 1 > cursor.row && laid.last().let { l -> l.codes.indices.all { l.blank(it) } }) {
            laid.removeAt(laid.lastIndex)
        }
        val from = minOf(maxOf(0, laid.size - high), cursor.row)

        history.clear()
        historyMade = null
        for (i in 0 until from) keep(laid[i].kept())
        main = ArrayDeque()
        for (i in from until from + high) main.add(laid.getOrNull(i) ?: VtLine(wide, VtStyle.Plain))
        // Rows cut off below the screen: the last one left goes on nowhere.
        main.last().wrapped = false
        for (line in alternate) {
            line.resize(wide)
            line.wrapped = false
        }
        while (alternate.size > high) {
            // The cursor's row stays.
            if (onAlternate && row > 0 && alternate.size - 1 <= row) {
                alternate.removeFirst()
                row--
            } else {
                alternate.removeLast()
            }
        }
        while (alternate.size < high) alternate.add(VtLine(wide, VtStyle.Plain))

        this.cols = wide
        this.rows = high
        lines = if (onAlternate) alternate else main
        savedMain.row = (saved.row - from).coerceIn(0, high - 1)
        savedMain.col = saved.col.coerceIn(0, wide - 1)
        savedMain.waiting = saved.waiting
        val moved = (cursor.row - from).coerceIn(0, high - 1)
        if (onAlternate) {
            left.row = moved
            left.col = cursor.col
            left.waiting = cursor.waiting
            row = row.coerceIn(0, high - 1)
            col = col.coerceIn(0, wide - 1)
            waiting = false
        } else {
            row = moved
            col = cursor.col
            waiting = cursor.waiting
        }
        top = 0
        bottom = high - 1
        tabs = BooleanArray(wide) { if (it < tabs.size) tabs[it] else it % 8 == 0 }
        lastLine = null
        // A held picture is the wrong size now.
        last = null
    }

    private fun lineOf(r: VtRow): VtLine {
        val line = VtLine(r.length, VtStyle.Plain)
        for (i in 0 until r.length) r.copyCell(i, line)
        line.wrapped = r.wrapped
        return line
    }

    private companion object {
        /** The widest and highest a terminal is made. */
        const val MOST = 1000

        /** Distinct styles shared between cells before the sharing starts over. */
        const val STYLES = 4096
        const val TITLES = 10
        const val TITLE_LENGTH = 1000

        /** What ` to ~ draw in the DEC special graphics set. */
        const val LINE_DRAWING = "◆▒␉␌␍␊°±␤␋┘┐┌└┼⎺⎻─⎼⎽├┤┴┬│≤≥π≠£·"
    }
}
