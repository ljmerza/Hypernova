package io.github.ljmerza.nebrio.data.vt

/**
 * ECMA-48's shape of a stream, as xterm reads it: characters, controls, escape sequences, control sequences and
 * strings. It takes bytes (UTF-8) or text in pieces cut anywhere, and keeps what's unfinished for the next piece.
 * What it doesn't know it still reads to its end, so none of it is printed.
 */
internal class VtParser(private val handler: Handler) {
    interface Handler {
        fun print(cp: Int)
        fun control(code: Int)
        fun escape(intermediate: String, final: Char)
        /** [prefix] is one of `<=>?` or 0. */
        fun sequence(prefix: Char, params: VtParams, intermediate: String, final: Char)
        /** An OSC string, whole. */
        fun command(words: String)
    }

    private enum class State { Ground, Escape, Sequence, Osc, Ignored }

    private var state = State.Ground

    /** In a string, the last character was Escape: a backslash ends the string. */
    private var escapeInString = false
    private val params = VtParams()
    private var prefix = 0.toChar()
    private val intermediate = StringBuilder(2)
    private var broken = false
    private val words = StringBuilder()
    private var wordsTooLong = false

    // UTF-8 not yet whole, and the first half of a surrogate pair.
    private var needed = 0
    private var code = 0
    private var least = 0
    private var high = 0.toChar()

    fun reset() {
        state = State.Ground
        escapeInString = false
        needed = 0
        high = 0.toChar()
        words.setLength(0)
    }

    fun feed(bytes: ByteArray, from: Int, to: Int) {
        var i = from
        while (i < to) {
            val b = bytes[i].toInt() and 0xff
            i++
            if (needed > 0) {
                if (b and 0xc0 == 0x80) {
                    code = (code shl 6) or (b and 0x3f)
                    if (--needed == 0) {
                        val bad = code < least || code > 0x10ffff || code in 0xd800..0xdfff
                        take(if (bad) REPLACEMENT else code)
                    }
                    continue
                }
                needed = 0
                take(REPLACEMENT)
            }
            when {
                b < 0x80 -> take(b)
                b in 0xc2..0xdf -> start(1, b and 0x1f, 0x80)
                b in 0xe0..0xef -> start(2, b and 0x0f, 0x800)
                b in 0xf0..0xf4 -> start(3, b and 0x07, 0x10000)
                else -> take(REPLACEMENT)
            }
        }
    }

    private fun start(more: Int, bits: Int, smallest: Int) {
        needed = more
        code = bits
        least = smallest
    }

    fun feed(text: String) {
        for (c in text) {
            if (high.code != 0) {
                val first = high
                high = 0.toChar()
                if (c.isLowSurrogate()) {
                    take(Character.toCodePoint(first, c))
                    continue
                }
                take(REPLACEMENT)
            }
            when {
                c.isHighSurrogate() -> high = c
                c.isLowSurrogate() -> take(REPLACEMENT)
                else -> take(c.code)
            }
        }
    }

    private fun take(cp: Int) {
        if (state == State.Osc || state == State.Ignored) {
            inString(cp)
            return
        }
        when {
            cp == 0x1b -> escape()
            cp == 0x18 || cp == 0x1a -> state = State.Ground
            cp < 0x20 -> handler.control(cp)
            cp == 0x7f -> Unit
            cp in 0x80..0x9f -> eightBit(cp)
            state == State.Ground -> handler.print(cp)
            // Nothing beyond ASCII belongs in a sequence: it ends there and the character is printed.
            cp > 0x7f -> {
                state = State.Ground
                handler.print(cp)
            }
            state == State.Escape -> inEscape(cp.toChar())
            else -> inSequence(cp.toChar())
        }
    }

    private fun escape() {
        state = State.Escape
        intermediate.setLength(0)
        broken = false
    }

    private fun sequence() {
        state = State.Sequence
        params.clear()
        prefix = 0.toChar()
        intermediate.setLength(0)
        broken = false
    }

    private fun string(keep: Boolean) {
        state = if (keep) State.Osc else State.Ignored
        escapeInString = false
        wordsTooLong = false
        words.setLength(0)
    }

    /** The one-byte forms of Escape and a letter (C1). */
    private fun eightBit(cp: Int) {
        state = State.Ground
        when (cp) {
            0x9b -> sequence()
            0x9d -> string(keep = true)
            0x90, 0x98, 0x9e, 0x9f -> string(keep = false)
            0x84, 0x85, 0x88, 0x8d -> handler.escape("", (cp - 0x40).toChar())
        }
    }

    private fun inEscape(c: Char) {
        if (c < '0') {
            if (intermediate.length < 2) intermediate.append(c) else broken = true
            return
        }
        state = State.Ground
        if (intermediate.isEmpty()) {
            when (c) {
                '[' -> return sequence()
                ']' -> return string(keep = true)
                'P', 'X', '^', '_' -> return string(keep = false)
            }
        }
        if (!broken) handler.escape(intermediate.toString(), c)
    }

    private fun inSequence(c: Char) {
        when (c) {
            in '0'..'9' -> if (intermediate.isEmpty()) params.digit(c - '0') else broken = true
            ';', ':' -> if (intermediate.isEmpty()) params.next(sub = c == ':') else broken = true
            in '<'..'?' -> if (prefix.code == 0 && params.isEmpty && intermediate.isEmpty()) prefix = c else broken = true
            in ' '..'/' -> if (intermediate.length < 2) intermediate.append(c) else broken = true
            else -> {
                state = State.Ground
                if (!broken) handler.sequence(prefix, params, intermediate.toString(), c)
            }
        }
    }

    private fun inString(cp: Int) {
        if (escapeInString) {
            escapeInString = false
            if (cp == '\\'.code) {
                finishString()
            } else {
                // Not the string's end: the string is dropped and this is a new escape sequence.
                escape()
                take(cp)
            }
            return
        }
        when {
            cp == 0x1b -> escapeInString = true
            cp == 0x18 || cp == 0x1a -> state = State.Ground
            cp == 0x9c || (cp == 0x07 && state == State.Osc) -> finishString()
            state == State.Osc && cp >= 0x20 -> {
                if (words.length >= STRING_LIMIT) wordsTooLong = true else words.appendCodePoint(cp)
            }
        }
    }

    private fun finishString() {
        val whole = state == State.Osc && !wordsTooLong
        state = State.Ground
        if (whole) handler.command(words.toString())
        words.setLength(0)
        words.trimToSize()
    }

    private companion object {
        const val REPLACEMENT = 0xfffd

        /** The longest string kept (a clipboard is the long one); a longer one is dropped whole. */
        const val STRING_LIMIT = 1 shl 20
    }
}

/** A control sequence's numbers. Those after a `:` belong to the one before them ([isSub]). */
internal class VtParams {
    private val values = IntArray(LIMIT)
    private val subs = BooleanArray(LIMIT)
    var size = 0
        private set
    private var full = false

    val isEmpty: Boolean get() = size == 0

    fun clear() {
        size = 0
        full = false
    }

    private fun open(sub: Boolean) {
        if (size == LIMIT) {
            full = true
            return
        }
        values[size] = -1
        subs[size] = sub
        size++
    }

    fun digit(d: Int) {
        if (size == 0) open(false)
        if (full) return
        val at = size - 1
        values[at] = if (values[at] < 0) d else minOf(values[at] * 10 + d, MOST)
    }

    fun next(sub: Boolean) {
        if (size == 0) open(false)
        open(sub)
    }

    fun isSub(i: Int): Boolean = i < size && subs[i]

    /** The number at [i], or [otherwise] where none was given. */
    fun at(i: Int, otherwise: Int = 0): Int = if (i < size && values[i] >= 0) values[i] else otherwise

    /** As a count: none and 0 both mean 1. */
    fun count(i: Int): Int = maxOf(1, at(i, 1))

    private companion object {
        const val LIMIT = 32
        const val MOST = 65535
    }
}
