package com.prudnikweb.hypernova.data.reply

import androidx.compose.runtime.Immutable

sealed interface ReplyBlock {
    data class Para(val text: String) : ReplyBlock
    data class Heading(val text: String, val level: Int) : ReplyBlock

    /** A list item. mark: "•" for "-", "*" or "+" items; "3." for a numbered one (whether written "3." or "3)"). indent: its nesting depth. */
    data class Bullet(val text: String, val mark: String, val indent: Int) : ReplyBlock

    /**
     * A code block. paths: it was a paragraph of paths alone (see pathsAlone), whose pictures' paths are links.
     * diff: its fence's language is `diff` or `patch`; its lines are coloured by their kind (see diffLines). Never also paths.
     */
    data class Code(val text: String, val paths: Boolean = false, val diff: Boolean = false) : ReplyBlock

    /** A closed ```mermaid block: a diagram. */
    data class Mermaid(val source: String) : ReplyBlock
    data class Table(val table: ReplyTable) : ReplyBlock
    data object Rule : ReplyBlock
}

/** A whole document read ahead, for a long one drawn as a list's rows (it may be read off the main thread). */
@Immutable
class ReplyDoc(val blocks: List<ReplyBlock>)

fun readReply(text: String): ReplyDoc = ReplyDoc(parseBlocks(text))

/** Splits at "\n", "\r\n" or "\r". */
internal fun splitLines(text: String): List<String> {
    val out = ArrayList<String>()
    var start = 0
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '\n' || c == '\r') {
            out += text.substring(start, i)
            if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
            start = i + 1
        }
        i++
    }
    out += text.substring(start)
    return out
}

private val pathLine = Regex("^(?:~(?:/[^\\s/`]+)+|(?:/[^\\s/`]+){2,})/?$")

/** The lines of text, joined with "\n", when every line is one file path and nothing else; null otherwise. */
fun pathsAlone(text: String): String? {
    val t = text.trim()
    if (t.isEmpty()) return null
    val lines = splitLines(t).map { raw ->
        val l = raw.trim()
        if (l.length >= 2 && l.startsWith("`") && l.endsWith("`")) l.substring(1, l.length - 1) else l
    }
    if (lines.any { !pathLine.matches(it) }) return null
    return lines.joinToString("\n")
}

/** A fence line's language: its first word, lower-cased; null for none. */
fun fenceLanguage(line: String): String? {
    val rest = line.trimStart().trimStart('`').trim()
    val word = rest.takeWhile { !it.isWhitespace() }.lowercase()
    return word.ifEmpty { null }
}

/** Whether a fence's language (fenceLanguage) marks a diff block: exactly `diff` or `patch`. */
fun isDiffLanguage(lang: String?): Boolean = lang == "diff" || lang == "patch"

/** A diff block's line's kind. */
enum class DiffKind { Header, Addition, Removal, Context }

/** One line of a diff block: [start, end) in its text (without the line break), and its kind. */
data class PatchLine(val start: Int, val end: Int, val category: DiffKind)

/**
 * A diff block's lines, split at "\n", "\r\n" or "\r", each with its kind.
 * Header: any line starting `@@`; and, when the block has an `@@` line, a line starting `diff `, `index `, `--- ` or `+++ `
 * before the first one. Addition: any other line starting `+`. Removal: any other line starting `-`. Context: the rest.
 */
fun diffLines(text: String): List<PatchLine> {
    val ranges = ArrayList<IntArray>()
    var start = 0
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '\n' || c == '\r') {
            ranges += intArrayOf(start, i)
            if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
            start = i + 1
        }
        i++
    }
    ranges += intArrayOf(start, text.length)
    val lines = ranges.map { text.substring(it[0], it[1]) }
    val firstHunk = lines.indexOfFirst { it.startsWith("@@") }
    return lines.mapIndexed { n, line ->
        val kind = when {
            line.startsWith("@@") -> DiffKind.Header
            firstHunk >= 0 && n < firstHunk && headerStarts.any { line.startsWith(it) } -> DiffKind.Header
            line.startsWith("+") -> DiffKind.Addition
            line.startsWith("-") -> DiffKind.Removal
            else -> DiffKind.Context
        }
        PatchLine(ranges[n][0], ranges[n][1], kind)
    }
}

/** Each line's kind in a diff block (see diffLines). */
fun diffKinds(text: String): List<DiffKind> = diffLines(text).map { it.category }

private val headerStarts = listOf("diff ", "index ", "--- ", "+++ ")

private val ruleLine = Regex("^([-*_])(?:[ \\t]*\\1){2,}[ \\t]*$")

fun isHorizontalBar(line: String): Boolean = ruleLine.matches(line.trim())

private val numbered = Regex("^(\\d+)[.)] ")

/** streaming: the text is still arriving (only tables read it differently). */
fun parseBlocks(src: String, streaming: Boolean = false): List<ReplyBlock> {
    val lines = splitLines(src)
    val out = ArrayList<ReplyBlock>()
    val para = StringBuilder()
    var inPara = false

    fun endPara() {
        if (!inPara) return
        val text = para.toString()
        para.clear()
        inPara = false
        if (text.isBlank()) return
        val paths = pathsAlone(text)
        out += if (paths != null) ReplyBlock.Code(paths, paths = true) else ReplyBlock.Para(text.trim())
    }

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val start = line.trimStart()
        if (start.startsWith("```")) {
            endPara()
            val lang = fenceLanguage(line)
            val body = ArrayList<String>()
            var j = i + 1
            var closed = false
            while (j < lines.size) {
                if (lines[j].trimStart().startsWith("```")) { closed = true; break }
                body += lines[j]
                j++
            }
            val text = body.joinToString("\n").trimEnd()
            out += when {
                lang == "mermaid" && closed && text.isNotBlank() -> ReplyBlock.Mermaid(text)
                isDiffLanguage(lang) -> ReplyBlock.Code(text, diff = true)
                else -> ReplyBlock.Code(text)
            }
            i = if (closed) j + 1 else j
            continue
        }
        val found = gridAt(lines, i, streaming)
        if (found != null) {
            endPara()
            found.table?.let { out += ReplyBlock.Table(it) }
            i = maxOf(found.end, i + 1)
            continue
        }
        if (isHorizontalBar(line)) {
            endPara(); out += ReplyBlock.Rule; i++; continue
        }
        if (start.startsWith("#")) {
            endPara()
            val level = start.takeWhile { it == '#' }.length
            out += ReplyBlock.Heading(start.substring(level).trim(), level)
            i++; continue
        }
        val lead = line.length - start.length
        if (start.startsWith("- ") || start.startsWith("* ") || start.startsWith("+ ")) {
            endPara()
            out += ReplyBlock.Bullet(start.substring(2), "•", lead / 2)
            i++; continue
        }
        val num = numbered.find(start)
        if (num != null) {
            endPara()
            out += ReplyBlock.Bullet(start.substring(num.value.length), num.groupValues[1] + ".", lead / 2)
            i++; continue
        }
        if (line.isBlank()) {
            endPara(); i++; continue
        }
        if (inPara) para.append('\n')
        para.append(line)
        inPara = true
        i++
    }
    endPara()
    return out
}
