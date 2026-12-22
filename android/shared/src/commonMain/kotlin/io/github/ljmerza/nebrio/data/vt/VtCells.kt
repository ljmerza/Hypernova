package io.github.ljmerza.nebrio.data.vt

/** A colour as a program asked for it: the terminal's default, one of the 256, or a true colour. Drawing picks the shade. */
@JvmInline
value class VtColour private constructor(private val code: Int) {
    val isDefault: Boolean get() = code < 0
    /** 0 to 255, or null when this isn't one of the 256. */
    val index: Int? get() = if (code >= 0 && code and RGB == 0) code else null
    /** 0xRRGGBB, or null when this isn't a true colour. */
    val rgb: Int? get() = if (code >= 0 && code and RGB != 0) code and 0xffffff else null

    override fun toString(): String = index?.let { "#$it" } ?: rgb?.let { "rgb(%06x)".format(it) } ?: "default"

    companion object {
        private const val RGB = 0x01000000
        val Default = VtColour(-1)
        fun indexed(n: Int) = VtColour(n and 0xff)
        fun rgb(r: Int, g: Int, b: Int) = VtColour(RGB or ((r and 0xff) shl 16) or ((g and 0xff) shl 8) or (b and 0xff))
    }
}

enum class VtUnderline { None, Single, Double, Curly, Dotted, Dashed }

/** A link a program marked (OSC 8). Whether it may be opened is the caller's to ask (`data.term.linkToOpen`). */
data class VtLink(val uri: String, val id: String?)

/** How a cell is drawn. [inverse] and [hidden] are left for drawing to apply. */
data class VtStyle(
    val fg: VtColour = VtColour.Default,
    val bg: VtColour = VtColour.Default,
    val bold: Boolean = false,
    val dim: Boolean = false,
    val italic: Boolean = false,
    val blink: Boolean = false,
    val inverse: Boolean = false,
    val hidden: Boolean = false,
    val strike: Boolean = false,
    val overline: Boolean = false,
    val underline: VtUnderline = VtUnderline.None,
    val underlineColour: VtColour = VtColour.Default,
    val link: VtLink? = null,
) {
    companion object { val Plain = VtStyle() }
}

/** The second column of a wide character. */
internal const val TAIL = -1

/**
 * One row of a snapshot. Never changes, and a row that didn't change is the same object in the next snapshot.
 * A row of the history may be shorter than the screen is wide: what's beyond [length] is blank.
 */
class VtRow internal constructor(
    private val codes: IntArray,
    private val styles: Array<VtStyle>,
    private val clusters: Array<String?>?,
    /** The line goes on in the next row (it wrapped by itself, not by a line break). */
    val wrapped: Boolean,
) {
    val length: Int get() = codes.size

    /** What's drawn in this column: "" for a cell nothing was written to and for a wide character's second column. */
    fun text(col: Int): String {
        if (col < 0 || col >= codes.size) return ""
        clusters?.get(col)?.let { return it }
        val c = codes[col]
        return if (c <= 0) "" else String(Character.toChars(c))
    }

    fun style(col: Int): VtStyle = if (col < 0 || col >= codes.size) VtStyle.Plain else styles[col]

    /** 2 for a wide character, 0 for its second column, otherwise 1. */
    fun width(col: Int): Int = when {
        col < 0 || col >= codes.size -> 1
        codes[col] == TAIL -> 0
        col + 1 < codes.size && codes[col + 1] == TAIL -> 2
        else -> 1
    }

    /** This cell, written into [line] as it is here. */
    internal fun copyCell(col: Int, line: VtLine) {
        line.set(col, codes[col], styles[col])
        clusters?.get(col)?.let { line.cluster(col, it) }
    }

    /** The row as words: blanks for cells nothing was written to, without the ones at the end. */
    fun text(): String {
        val out = StringBuilder()
        var written = 0
        for (col in codes.indices) {
            if (codes[col] == TAIL) continue
            val t = text(col)
            out.append(t.ifEmpty { " " })
            if (t.isNotEmpty()) written = out.length
        }
        return out.substring(0, written)
    }

    override fun toString(): String = text()
}
