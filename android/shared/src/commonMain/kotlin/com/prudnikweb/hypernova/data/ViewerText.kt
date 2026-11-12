package com.prudnikweb.hypernova.data

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import com.prudnikweb.hypernova.data.files.clampTextZoom

/**
 * How the file viewer shows a file's text, kept for the next file (owner, 2026-11-12; docs/DECISIONS.md, "Reading code in
 * the viewer"): the text's zoom, from the viewer's pinch, and whether long source lines wrap. One choice for every file.
 */
data class ViewerText(val zoom: Float = 1f, val wrap: Boolean = true) {
    fun save(kv: KeyValue) {
        val z = clampTextZoom(zoom)
        kv.put(ZOOM, if (z == 1f) null else z.toString())
        kv.put(WRAP, if (wrap) null else "off")
    }

    companion object {
        private const val ZOOM = "viewerZoom"
        private const val WRAP = "viewerWrap"

        fun load(kv: KeyValue): ViewerText =
            ViewerText(zoom = clampTextZoom(kv.get(ZOOM)?.toFloatOrNull() ?: 1f), wrap = kv.get(WRAP) != "off")
    }
}

/** [ViewerText] on this device, one state for the app: each viewer reads it, and a pinch or the Wrap switch sets it. */
object ViewerTextStore {
    private var current: MutableState<ViewerText>? = null

    fun state(storage: Storage): State<ViewerText> = holder(storage)

    fun set(storage: Storage, value: ViewerText) {
        val kept = value.copy(zoom = clampTextZoom(value.zoom))
        kept.save(store(storage))
        holder(storage).value = kept
    }

    private fun store(storage: Storage): KeyValue = PrefsKeyValue(storage.prefs("hypernova"))

    private fun holder(storage: Storage): MutableState<ViewerText> = current
        ?: mutableStateOf(ViewerText.load(store(storage))).also { current = it }
}
