package com.prudnikweb.hypernova.ui.components

import android.content.ClipboardManager
import android.content.Context

/**
 * The clipboard's text, for Paste: the first item of the system clipboard's clip, as text. Null when there is no
 * clipboard, no clip, a clip with no items or no text, or when reading it fails (Android may refuse); never throws.
 */
fun pasteboardText(context: Context): String? = try {
    val board = context.getSystemService(ClipboardManager::class.java)
    val clip = board?.primaryClip
    if (clip == null || clip.itemCount == 0) null
    else clip.getItemAt(0).coerceToText(context).toString().takeIf { it.isNotEmpty() }
} catch (_: Exception) {
    null
}
