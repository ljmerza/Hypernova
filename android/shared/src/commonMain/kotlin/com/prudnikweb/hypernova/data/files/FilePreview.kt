package com.prudnikweb.hypernova.data.files

import androidx.compose.runtime.Immutable

/** The most text the viewer shows. */
const val TEXT_LIMIT_BYTES: Int = 524_288

/** How far in to look for a zero byte. */
const val BINARY_SNIFF_BYTES: Int = 4096

private val pictureExtensions = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif", "ico")
private val markdownExtensions = setOf("md", "markdown")

/** Worth trying as a picture: an `image/` type other than SVG, or a common image extension. */
fun looksLikePicture(name: String, type: String?): Boolean {
    val t = type?.trim()?.lowercase()
    if (t != null && t.startsWith("image/") && !t.startsWith("image/svg+xml")) return true
    return extensionOf(name) in pictureExtensions
}

/** True when the first 4096 bytes contain a zero byte. */
fun looksBinary(bytes: ByteArray): Boolean {
    val n = minOf(bytes.size, BINARY_SNIFF_BYTES)
    for (i in 0 until n) if (bytes[i] == 0.toByte()) return true
    return false
}

fun hasReadingView(name: String): Boolean = extensionOf(name) in markdownExtensions

@Immutable
class TextPreview(val text: String, val lines: List<String>, val cutOff: Boolean)

/**
 * At most the first 512 KB, decoded as UTF-8, tabs as four spaces, split into lines. A final line ending
 * doesn't make an extra empty line; an empty file is one empty line.
 */
fun textPreviewOf(bytes: ByteArray): TextPreview {
    val cutOff = bytes.size > TEXT_LIMIT_BYTES
    var end = if (cutOff) TEXT_LIMIT_BYTES else bytes.size
    if (cutOff) {
        // Don't leave half a UTF-8 character at the cut.
        var back = 0
        while (back < 3 && end - back > 0 && (bytes[end - back - 1].toInt() and 0xC0) == 0x80) back++
        val lead = if (end - back > 0) bytes[end - back - 1].toInt() and 0xFF else 0
        val needs = when {
            lead >= 0xF0 -> 3
            lead >= 0xE0 -> 2
            lead >= 0xC0 -> 1
            else -> 0
        }
        if (needs > back) end -= back + 1
    }
    val text = String(bytes, 0, end, Charsets.UTF_8).replace("\t", "    ")
    val lines = text.split("\n").map { it.removeSuffix("\r") }.toMutableList()
    if (lines.size > 1 && lines.last().isEmpty()) lines.removeAt(lines.lastIndex)
    return TextPreview(text, lines, cutOff)
}
