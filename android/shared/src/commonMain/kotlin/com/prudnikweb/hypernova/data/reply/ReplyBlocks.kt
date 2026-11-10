package com.prudnikweb.hypernova.data.reply

import androidx.compose.runtime.Immutable

sealed interface ReplyBlock {
    data class Para(val text: String) : ReplyBlock
    data class Heading(val text: String, val level: Int) : ReplyBlock

    /** A list item. mark: "•" for "-", "*" or "+" items; "3." for a numbered one (whether written "3." or "3)"). indent: its nesting depth. */
    data class Bullet(val text: String, val mark: String, val indent: Int) : ReplyBlock

    /** A code block. paths: it was a paragraph of paths alone (see pathsAlone), whose pictures' paths are links. */
    data class Code(val text: String, val paths: Boolean = false) : ReplyBlock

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

private val ruleLine = Regex("^([-*_])(?:[ \\t]*\\1){2,}[ \\t]*$")

fun isRule(line: String): Boolean = ruleLine.matches(line.trim())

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
            out += if (lang == "mermaid" && closed && text.isNotBlank()) ReplyBlock.Mermaid(text) else ReplyBlock.Code(text)
            i = if (closed) j + 1 else j
            continue
        }
        val found = tableAt(lines, i, streaming)
        if (found != null) {
            endPara()
            found.table?.let { out += ReplyBlock.Table(it) }
            i = maxOf(found.end, i + 1)
            continue
        }
        if (isRule(line)) {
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
