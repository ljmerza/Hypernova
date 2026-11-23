package com.prudnikweb.hypernova.data.term

/** Every visible word of the terminal screen; subclass to replace them. */
open class TermWords {
    open val connecting = "Connecting…"
    open val lost = "The connection to this terminal dropped."
    open val connectAgain = "Connect again"
    open val ended = "The session is over."
    open val back = "Back"
    open val backToLatest = "Back to latest"
    open val keyEsc = "Esc"
    open val keyTab = "Tab"
    open val keyShiftTab = "⇧Tab"
    open val keyCtrl = "Ctrl"
    open val keyCtrlC = "^C"
    open val keySlash = "/"
    open val keyPaste = "Paste"
    open val keyEnter = "↵"
    open val keyboard = "Keyboard"
    open val up = "Up arrow"; open val down = "Down arrow"; open val left = "Left arrow"; open val right = "Right arrow"
    open val ctrlOff = "Tap so the next key uses Ctrl"
    open val ctrlOn = "Ctrl is on for the next key you press"
    open val firstHint = "Drag to scroll back, pinch to change the text size, tap a link to open it."
    open fun size(cols: Int, rows: Int) = "$cols by $rows"
    open fun sizeAndWindow(size: String) = "$size, open in a window too"
    open val windowToo = "Open in a window too"
    companion object { val default = TermWords() }
}

/** cols/rows when known, say "also open in a window" when some window has it open; otherwise [project]; empty when there's nothing to say. */
fun terminalSubtitle(words: TermWords, cols: Int?, rows: Int?, windows: Int, project: String?): String {
    val size = if (cols != null && rows != null) words.size(cols, rows) else null
    val window = windows > 0
    return when {
        size != null && window -> words.sizeAndWindow(size)
        size != null -> size
        window -> words.windowToo
        else -> project ?: ""
    }
}
