package com.prudnikweb.hypernova.ui.files

private const val ATTACHMENTS_MARK = "/Hypernova/attachments/"

/**
 * The one-line subtitle under a viewed file's name: the [attachments] label for files the owner
 * attached from the phone (anything under `/Hypernova/attachments/`), otherwise the file's folder
 * as written by [shorten].
 */
internal fun viewerSubtitle(path: String, attachments: String, shorten: (String) -> String): String {
    if (path.contains(ATTACHMENTS_MARK)) return attachments
    val cut = path.lastIndexOf('/')
    val folder = if (cut < 0) path else path.substring(0, cut)
    return shorten(folder)
}
