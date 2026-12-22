package com.prudnikweb.hypernova.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import com.prudnikweb.hypernova.data.Storage
import com.prudnikweb.hypernova.ui.theme.Faces
import com.prudnikweb.hypernova.ui.theme.FontChoice
import com.prudnikweb.hypernova.ui.theme.TextSizes
import kotlin.math.roundToInt

/**
 * Settings → Display on this computer: the text's size and the font, kept here as the phone keeps its own. The size is on
 * top of the window's zoom (Scale.kt), which grows everything and not the words alone.
 */
object Display {
    private const val PREFS = "hypernova_display"
    private const val TEXT = "textPercent"
    private const val FONT = "font"

    var textScale by mutableFloatStateOf(TextSizes.DEFAULT)
        private set

    /** What's kept, put on screen: before anything draws. */
    fun reload(storage: Storage) {
        val prefs = storage.prefs(PREFS)
        val percent = prefs.getInt(TEXT, 100)
        textScale = TextSizes.ALL.firstOrNull { (it * 100).roundToInt() == percent } ?: TextSizes.DEFAULT
        Faces.choice = FontChoice.of(prefs.getString(FONT, null))
    }

    fun setTextScale(storage: Storage, scale: Float) {
        storage.prefs(PREFS).edit().putInt(TEXT, (scale * 100).roundToInt()).apply()
        textScale = scale
    }

    fun setFont(storage: Storage, choice: FontChoice) {
        storage.prefs(PREFS).edit().putString(FONT, choice.key).apply()
        Faces.choice = choice
    }
}
