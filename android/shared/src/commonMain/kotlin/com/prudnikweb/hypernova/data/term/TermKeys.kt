package com.prudnikweb.hypernova.data.term

/** The keys of the extra key row (and the arrow keys of a hardware keyboard). */
enum class TermKey { Esc, Tab, ShiftTab, Up, Down, Left, Right, CtrlC, Slash, Enter }

/** The bytes each key sends to the terminal. */
fun TermKey.sequence(): String = when (this) {
    TermKey.Esc -> "\u001b"
    TermKey.Tab -> "\t"
    TermKey.ShiftTab -> "\u001b[Z"
    TermKey.Up -> "\u001b[A"
    TermKey.Down -> "\u001b[B"
    TermKey.Right -> "\u001b[C"
    TermKey.Left -> "\u001b[D"
    TermKey.CtrlC -> "\u0003"
    TermKey.Slash -> "/"
    TermKey.Enter -> "\r"
}

/** Ctrl with this character as its one control code, or null when it has none. */
fun controlCodeOf(c: Char): Char? {
    val u = c.uppercaseChar()
    return if (u.code in 0x40..0x5f) (u.code and 0x1f).toChar() else null
}

/** The longest link that may be opened. */
const val LINK_LIMIT = 8192

/** [url], if it may be opened: http or https only (any case) and at most 8192 characters, and [refused] doesn't say no. Whatever a program printed can arrive here. */
fun linkToOpen(url: String, refused: (String) -> Boolean): String? {
    if (url.length > LINK_LIMIT) return null
    if (!url.startsWith("http", ignoreCase = true)) return null
    if (refused(url)) return null
    return url
}
