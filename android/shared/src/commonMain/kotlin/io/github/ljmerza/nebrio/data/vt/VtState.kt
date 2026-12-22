package io.github.ljmerza.nebrio.data.vt

/** Which mouse things the program wants to hear of: 9, 1000, 1002, 1003. */
enum class VtMouseMode { Off, Press, Click, Drag, Any }

/** How it wants them written: the old bytes, 1005, 1006 or 1015. */
enum class VtMouseEncoding { Default, Utf8, Sgr, Urxvt }

/** The modes a program has set that drawing or input go by. */
data class VtModes(
    val applicationCursor: Boolean = false,
    val applicationKeypad: Boolean = false,
    val bracketedPaste: Boolean = false,
    val mouse: VtMouseMode = VtMouseMode.Off,
    val mouseEncoding: VtMouseEncoding = VtMouseEncoding.Default,
    val focusReports: Boolean = false,
    /** 2026: the program is in the middle of drawing. [VtScreen.snapshot] holds the last picture meanwhile. */
    val synchronized: Boolean = false,
    val alternateScreen: Boolean = false,
    val origin: Boolean = false,
    val autowrap: Boolean = true,
    val insert: Boolean = false,
    /** LNM: a line feed also returns. */
    val newline: Boolean = false,
    /** The whole screen is drawn inverted. */
    val reverseScreen: Boolean = false,
)

enum class VtCursorShape { Block, Underline, Bar }

/** The cursor, on the screen's rows. [shape] is null until the program asks for one. */
data class VtCursor(val col: Int, val row: Int, val visible: Boolean, val shape: VtCursorShape?, val blink: Boolean?)

/** What the terminal hands to whoever holds it. Nothing here is acted on by the terminal itself. */
sealed interface VtEvent {
    /** An answer to a program's question (a device or cursor report): to send, if this client is the one to answer. */
    data class Reply(val text: String) : VtEvent
    data class Title(val title: String) : VtEvent
    /** OSC 52: the program asks to set the clipboard to [text], or, when null, to read it. */
    data class Clipboard(val targets: String, val text: String?) : VtEvent
    object Bell : VtEvent
}

/**
 * The terminal at one moment, for drawing. [history] is the scrollback, oldest first (empty on the
 * alternate screen); [screen] has [rows] rows. Lines are numbered from the first the terminal ever
 * had, so a number stays with its line while old ones are dropped: [history]'s first is [firstLine].
 */
class VtSnapshot internal constructor(
    val cols: Int,
    val rows: Int,
    val history: List<VtRow>,
    val screen: List<VtRow>,
    val firstLine: Long,
    val cursor: VtCursor,
    val modes: VtModes,
    val title: String,
    /** The screen's rows that are not the same as in the snapshot before this one. */
    val changed: List<Int>,
) {
    /** The number after the last line. */
    val endLine: Long get() = firstLine + history.size + screen.size

    /** The number of the screen's top row. */
    val screenLine: Long get() = firstLine + history.size

    fun line(number: Long): VtRow? {
        val at = number - firstLine
        if (at < 0) return null
        if (at < history.size) return history[at.toInt()]
        return screen.getOrNull((at - history.size).toInt())
    }
}
