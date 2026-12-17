package com.prudnikweb.hypernova.data.files

/**
 * The endings of what a computer's own program may be handed (owner's rule for the desktop's "Open with"): pictures, a PDF,
 * plain text, sound and film. Nothing that runs, nor anything that can carry a script (a web page, an SVG, a document with
 * macros, an archive), whatever it's called.
 */
private val harmless = setOf(
    "png", "jpg", "jpeg", "gif", "webp", "bmp",
    "pdf",
    "txt", "log", "md", "csv", "tsv",
    "mp3", "wav", "flac", "ogg", "oga", "opus", "m4a", "aac",
    "mp4", "m4v", "webm", "mkv", "mov", "avi",
)

/**
 * Whether a computer's own program may be handed a file called [name]: only the kinds in [harmless], by the last ending of its
 * last part, so `report.pdf.exe` is an `.exe`, and a name ending in a dot or a space has no ending at all.
 */
fun harmlessToOpen(name: String): Boolean {
    val last = name.substringAfterLast('/').substringAfterLast('\\')
    val dot = last.lastIndexOf('.')
    if (dot < 0) return false
    return last.substring(dot + 1).lowercase() in harmless
}

private val withLine = Regex("""^(.+?):(\d{1,7})(?::\d{1,7})?$""")

/**
 * A file named in words as `path:12` (or `path:12:3`, the line then the column): the path, and the line when one is given.
 * A name that only looks like it ends in a line (`a.kt:0`, `a:b/c`, a drive's colon) is left whole.
 */
fun splitLine(named: String): Pair<String, Int?> {
    val found = withLine.matchEntire(named) ?: return named to null
    val line = found.groupValues[2].toInt()
    return if (line >= 1) found.groupValues[1] to line else named to null
}
