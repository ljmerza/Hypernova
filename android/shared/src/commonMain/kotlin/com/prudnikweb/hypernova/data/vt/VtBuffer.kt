package com.prudnikweb.hypernova.data.vt

/** One row of a screen, as it's written to. */
internal class VtLine(var codes: IntArray, var styles: Array<VtStyle>) {
    /** The text of the cells that hold more than one character; most rows have none. */
    var clusters: Array<String?>? = null
        private set
    var wrapped = false
        set(value) {
            if (field != value) {
                field = value
                made = null
            }
        }

    /** The snapshot's row of this line, until the line changes. */
    private var made: VtRow? = null

    constructor(cols: Int, style: VtStyle) : this(IntArray(cols), Array(cols) { style })

    fun row(): VtRow = made ?: VtRow(codes.copyOf(), styles.copyOf(), clusters?.copyOf(), wrapped).also { made = it }

    /** The row as the history keeps it: without the blank cells at its end. */
    fun kept(): VtRow {
        var n = codes.size
        while (n > 0 && blank(n - 1)) n--
        return VtRow(codes.copyOf(n), styles.copyOfRange(0, n), clusters?.copyOf(n), wrapped)
    }

    fun blank(col: Int): Boolean = codes[col] == 0 && styles[col] == VtStyle.Plain

    fun set(col: Int, code: Int, style: VtStyle) {
        codes[col] = code
        styles[col] = style
        clusters?.set(col, null)
        made = null
    }

    fun cluster(col: Int, text: String) {
        (clusters ?: arrayOfNulls<String>(codes.size).also { clusters = it })[col] = text
        made = null
    }

    fun text(col: Int): String = clusters?.get(col) ?: if (codes[col] <= 0) "" else String(Character.toChars(codes[col]))

    fun fill(from: Int, to: Int, style: VtStyle) {
        codes.fill(0, from, to)
        styles.fill(style, from, to)
        clusters?.fill(null, from, to)
        made = null
    }

    /** Moves the cells from [from] so they start at [to]; what was there is lost, what's left behind stays. */
    fun move(from: Int, to: Int, count: Int) {
        codes.copyInto(codes, to, from, from + count)
        styles.copyInto(styles, to, from, from + count)
        clusters?.let { it.copyInto(it, to, from, from + count) }
        made = null
    }

    /** Cuts or pads the row to [cols], without reflow. */
    fun resize(cols: Int) {
        if (cols == codes.size) return
        // A wide character cut in two goes whole.
        if (cols < codes.size && codes[cols] == TAIL) set(cols - 1, 0, styles[cols - 1])
        val old = codes.size
        codes = codes.copyOf(cols)
        val had = styles
        styles = Array(cols) { if (it < old) had[it] else VtStyle.Plain }
        clusters = clusters?.copyOf(cols)
        made = null
    }
}
