package io.github.ljmerza.nebrio.data.vt

// How many columns a character takes, and which characters join the one before into one cell. A holder counts
// with grapheme clusters and Unicode 15 widths (docs/PROTOCOL.md, "Widths"); a snapshot only lines up where
// both count alike.

private const val ZWJ = 0x200d
private const val EMOJI_PRESENTATION = 0xfe0f

/** A cell holds at most this much: marks piled on one character don't grow without end. */
private const val CLUSTER_LIMIT = 32

private fun within(cp: Int, table: IntArray): Boolean {
    var low = 0
    var high = table.size / 2 - 1
    while (low <= high) {
        val mid = (low + high) ushr 1
        when {
            cp < table[mid * 2] -> high = mid - 1
            cp > table[mid * 2 + 1] -> low = mid + 1
            else -> return true
        }
    }
    return false
}

/** 1 or 2: the columns a character takes when it starts a cell. */
internal fun widthOf(cp: Int, rules: VtWidthRules): Int =
    if (cp >= 0x1100 && within(cp, if (rules == VtWidthRules.Graphemes) WIDE else WIDE_6)) 2 else 1

private fun regional(cp: Int) = cp in 0x1f1e6..0x1f1ff
private fun skinTone(cp: Int) = cp in 0x1f3fb..0x1f3ff
private fun leading(cp: Int) = cp in 0x1100..0x115f || cp in 0xa960..0xa97c
private fun vowel(cp: Int) = cp in 0x1160..0x11a7 || cp in 0xd7b0..0xd7c6
private fun trailing(cp: Int) = cp in 0x11a8..0x11ff || cp in 0xd7cb..0xd7fb
private fun syllable(cp: Int) = cp in 0xac00..0xd7a3

/**
 * The columns [cluster] takes once [cp] has joined it, having taken [width] before; 0 when [cp] doesn't
 * join it and starts a cell of its own.
 */
internal fun joinedWidth(cluster: String, width: Int, cp: Int, rules: VtWidthRules): Int {
    if (cp < 0x300 || cluster.length >= CLUSTER_LIMIT) return 0
    val type = Character.getType(cp).toByte()
    val mark = type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK
    if (rules == VtWidthRules.Unicode6) return if (mark || type == Character.FORMAT) width else 0
    if (cp == EMOJI_PRESENTATION) return 2
    if (mark || type == Character.COMBINING_SPACING_MARK) return width
    if (cp == ZWJ || cp == 0x200c || cp == 0xff9e || cp == 0xff9f || cp in 0xe0020..0xe007f) return width
    val first = cluster.codePointAt(0)
    val last = cluster.codePointBefore(cluster.length)
    if (last == ZWJ && (widthOf(cp, rules) == 2 || type == Character.OTHER_SYMBOL)) return maxOf(width, widthOf(cp, rules))
    if (skinTone(cp) && (width == 2 || Character.getType(first).toByte() == Character.OTHER_SYMBOL)) return 2
    if (regional(cp) && regional(first) && cluster.length == Character.charCount(first)) return 2
    val syllableAlone = syllable(last) && (last - 0xac00) % 28 == 0
    if (vowel(cp) && (leading(last) || vowel(last) || syllableAlone)) return width
    if (trailing(cp) && (vowel(last) || trailing(last) || syllable(last))) return width
    if ((cp == 0x0e33 || cp == 0x0eb3) && first != ' '.code) return width
    return 0
}

/** East Asian Width W and F of Unicode 15.0.0, as pairs of first and last; unassigned gaps are joined. */
private val WIDE = intArrayOf(
    0x1100, 0x115f, 0x231a, 0x231b, 0x2329, 0x232a, 0x23e9, 0x23ec, 0x23f0, 0x23f0, 0x23f3, 0x23f3,
    0x25fd, 0x25fe, 0x2614, 0x2615, 0x2648, 0x2653, 0x267f, 0x267f, 0x2693, 0x2693, 0x26a1, 0x26a1,
    0x26aa, 0x26ab, 0x26bd, 0x26be, 0x26c4, 0x26c5, 0x26ce, 0x26ce, 0x26d4, 0x26d4, 0x26ea, 0x26ea,
    0x26f2, 0x26f3, 0x26f5, 0x26f5, 0x26fa, 0x26fa, 0x26fd, 0x26fd, 0x2705, 0x2705, 0x270a, 0x270b,
    0x2728, 0x2728, 0x274c, 0x274c, 0x274e, 0x274e, 0x2753, 0x2755, 0x2757, 0x2757, 0x2795, 0x2797,
    0x27b0, 0x27b0, 0x27bf, 0x27bf, 0x2b1b, 0x2b1c, 0x2b50, 0x2b50, 0x2b55, 0x2b55, 0x2e80, 0x303e,
    0x3041, 0x3247, 0x3250, 0x4dbf, 0x4e00, 0xa4c6, 0xa960, 0xa97c, 0xac00, 0xd7a3, 0xf900, 0xfaff,
    0xfe10, 0xfe19, 0xfe30, 0xfe6b, 0xff01, 0xff60, 0xffe0, 0xffe6, 0x16fe0, 0x1b2fb, 0x1f004, 0x1f004,
    0x1f0cf, 0x1f0cf, 0x1f18e, 0x1f18e, 0x1f191, 0x1f19a, 0x1f200, 0x1f320, 0x1f32d, 0x1f335, 0x1f337, 0x1f37c,
    0x1f37e, 0x1f393, 0x1f3a0, 0x1f3ca, 0x1f3cf, 0x1f3d3, 0x1f3e0, 0x1f3f0, 0x1f3f4, 0x1f3f4, 0x1f3f8, 0x1f43e,
    0x1f440, 0x1f440, 0x1f442, 0x1f4fc, 0x1f4ff, 0x1f53d, 0x1f54b, 0x1f54e, 0x1f550, 0x1f567, 0x1f57a, 0x1f57a,
    0x1f595, 0x1f596, 0x1f5a4, 0x1f5a4, 0x1f5fb, 0x1f64f, 0x1f680, 0x1f6c5, 0x1f6cc, 0x1f6cc, 0x1f6d0, 0x1f6d2,
    0x1f6d5, 0x1f6df, 0x1f6eb, 0x1f6ec, 0x1f6f4, 0x1f6fc, 0x1f7e0, 0x1f7f0, 0x1f90c, 0x1f93a, 0x1f93c, 0x1f945,
    0x1f947, 0x1f9ff, 0x1fa70, 0x1faf8, 0x20000, 0x3fffd,
)

/** Markus Kuhn's published wcwidth ranges, from before emoji counted as wide. */
private val WIDE_6 = intArrayOf(
    0x1100, 0x115f, 0x2329, 0x232a, 0x2e80, 0x303e, 0x3040, 0xa4cf, 0xac00, 0xd7a3, 0xf900, 0xfaff,
    0xfe10, 0xfe19, 0xfe30, 0xfe6f, 0xff00, 0xff60, 0xffe0, 0xffe6, 0x20000, 0x2fffd, 0x30000, 0x3fffd,
)
