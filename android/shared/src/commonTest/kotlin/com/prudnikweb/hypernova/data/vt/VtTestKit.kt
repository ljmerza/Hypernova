package com.prudnikweb.hypernova.data.vt

/** A terminal for a test: what it was told, its rows as words, and what it handed back. `\e` in [say] is Escape. */
internal class Rig(cols: Int = 20, rows: Int = 5, limit: Int = 5000, widths: VtWidthRules = VtWidthRules.Graphemes) {
    val events = ArrayList<VtEvent>()
    val vt = VtScreen(cols, rows, limit, widths) { events.add(it) }

    fun say(text: String): Rig {
        vt.feed(text.replace("\\e", "\u001b"))
        return this
    }

    val snap: VtSnapshot get() = vt.snapshot()
    val screen: List<String> get() = snap.screen.map { it.text() }
    /** The screen's rows without the blank ones at the end. */
    val shown: List<String> get() = screen.dropLastWhile { it.isEmpty() }
    val history: List<String> get() = snap.history.map { it.text() }
    val at: Pair<Int, Int> get() = snap.cursor.let { it.col to it.row }
    val replies: List<String> get() = events.filterIsInstance<VtEvent.Reply>().map { it.text.replace("\u001b", "\\e") }
    fun style(col: Int, row: Int = 0): VtStyle = snap.screen[row].style(col)
}

/** Everything a drawing would see, as words, to compare two terminals. */
internal fun VtSnapshot.picture(): String = buildString {
    append("$cols x $rows, first $firstLine, cursor $cursor, $modes, title $title\n")
    for (row in history + screen) {
        for (col in 0 until row.length) {
            append(row.text(col)).append('/').append(row.width(col))
            row.style(col).let { if (it != VtStyle.Plain) append(it) }
            append(' ')
        }
        append(if (row.wrapped) "↩\n" else "\n")
    }
}
