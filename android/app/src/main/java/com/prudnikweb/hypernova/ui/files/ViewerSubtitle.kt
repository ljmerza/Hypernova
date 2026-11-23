package com.prudnikweb.hypernova.ui.files

private const val APP_FOLDER = "hypernova"
private const val ATTACHMENTS_TAIL = "/attachments/"

/**
 * The one-line subtitle under a viewed file's name: the [attachments] label for files the owner
 * attached from the phone (anything under `/<Hypernova in any ASCII case>/attachments/`), otherwise
 * the file's folder as written by [shorten].
 */
internal fun viewerSubtitle(path: String, attachments: String, shorten: (String) -> String): String {
    if (isAttachment(path)) return attachments
    val cut = path.lastIndexOf('/')
    val folder = if (cut < 0) path else path.substring(0, cut)
    return shorten(folder)
}

/** True when [path] contains `/X/attachments/` where X is `hypernova` in any mix of ASCII case. */
private fun isAttachment(path: String): Boolean {
    var at = path.indexOf(ATTACHMENTS_TAIL)
    while (at >= 0) {
        val start = at - APP_FOLDER.length
        if (start >= 1 && path[start - 1] == '/' && sameIgnoringAsciiCase(path, start, APP_FOLDER)) return true
        at = path.indexOf(ATTACHMENTS_TAIL, at + 1)
    }
    return false
}

/** Compares [word] (lower-case ASCII) with [text] at [start], folding only ASCII A–Z. */
private fun sameIgnoringAsciiCase(text: String, start: Int, word: String): Boolean {
    for (i in word.indices) {
        val c = text[start + i]
        val lower = if (c in 'A'..'Z') c + ('a' - 'A') else c
        if (lower != word[i]) return false
    }
    return true
}
