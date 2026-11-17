package com.prudnikweb.hypernova.ui.session

// A reply's words without their Markdown, for the message menu's preview.

private val headingMark = Regex("""^#{1,6}(?:\s+|$)""")
private val quoteMark = Regex("""^> ?""")
private val listMark = Regex("""^(?:[-*+]|\d+[.)])(?:\s+|$)""")
private val taskBox = Regex("""^\[[ xX]](?:\s+|$)""")
private val linkOrPicture = Regex("""!?\[([^\]]*)]\(([^)]*)\)""")
private val strongStars = Regex("""\*\*(.+?)\*\*""")
private val strongUnders = Regex("""__(.+?)__""")
/** `*emphasis*` / `_emphasis_` whose marks aren't inside a word: not touching a letter or digit outside. */
private val emStars = Regex("""(?<![\p{L}\p{N}*])\*(?![\s*])(.+?)(?<![\s*])\*(?![\p{L}\p{N}*])""")
private val emUnders = Regex("""(?<![\p{L}\p{N}_])_(?![\s_])(.+?)(?<![\s_])_(?![\p{L}\p{N}_])""")
private const val sentenceEnds = ".!?:,"

private fun isFence(line: String) = line.startsWith("```") || line.startsWith("~~~")

private fun isTableRule(line: String) = line.startsWith("|") && line.all { it == '|' || it == '-' || it == ':' || it == ' ' }

private fun withoutLeadingMarks(line: String): String {
    var s = line
    s = headingMark.replaceFirst(s, "")
    s = quoteMark.replaceFirst(s, "")
    s = listMark.replaceFirst(s, "")
    s = taskBox.replaceFirst(s, "")
    return s
}

private fun tableCells(row: String): String {
    var s = row.removePrefix("|")
    if (s.endsWith("|")) s = s.dropLast(1)
    return s.split('|').joinToString(", ") { it.trim() }
}

private fun withoutInlineMarks(line: String): String {
    var s = linkOrPicture.replace(line) { it.groupValues[1] }
    s = strongStars.replace(s) { it.groupValues[1] }
    s = strongUnders.replace(s) { it.groupValues[1] }
    s = emStars.replace(s) { it.groupValues[1] }
    s = emUnders.replace(s) { it.groupValues[1] }
    return s.replace("`", "")
}

private fun isHeadingOrItem(original: String): Boolean {
    val c = original.firstOrNull() ?: return false
    return c == '#' || c == '-' || c == '*' || c.isDigit()
}

internal fun plainWords(markdown: String): String {
    val out = StringBuilder()
    var inFence = false
    for (raw in markdown.lines()) {
        val original = raw.trim()
        if (isFence(original)) { inFence = !inFence; continue }
        if (inFence || isTableRule(original)) continue

        var line = withoutLeadingMarks(original)
        if (line.startsWith("|")) line = tableCells(line)
        line = withoutInlineMarks(line).trim()

        if (line.isEmpty()) {
            if (out.isNotEmpty() && out.last() != '\n') out.append('\n')
            continue
        }
        if (isHeadingOrItem(original) && line.last() !in sentenceEnds) line += "."
        if (out.isNotEmpty() && out.last() != '\n') out.append(' ')
        out.append(line)
    }
    return out.toString().trim()
}
