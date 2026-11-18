package com.prudnikweb.hypernova.ui.theme

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.font.FontFamily

/**
 * The Font setting (Settings → Display → Font; owner, 2026-11-10; docs/DESIGN.md, "Type"): which faces the words are
 * drawn in. Code, commands, paths and the terminal are JetBrains Mono in every choice ([Faces.code]).
 */
enum class FontChoice(val key: String) {
    /** The Console look's own: JetBrains Mono for the Console pieces' and the chat's words; Plus Jakarta Sans where the screens are still Atlas's. The default. */
    Console("console"),
    /**
     * Plus Jakarta Sans for words everywhere, JetBrains Mono for code: the fonts from before the Console look, with the sans
     * the fork came with replaced (owner, 2026-11-17). Its key stays "original", so a phone that chose it keeps it.
     */
    Original("original"),
    /** Noto Sans for words everywhere, JetBrains Mono for code. */
    Noto("noto"),
    ;

    companion object {
        /** A stored choice, or [Console] for nothing or a key this build doesn't know. */
        fun of(key: String?): FontChoice = entries.firstOrNull { it.key == key } ?: Console
    }
}

/**
 * The faces the app draws in, by what they're for, from the one [FontChoice]. Everything that draws words reads them from
 * here, through [Type], the Console pieces' look (`atlasConsoleLook()`) and the chat's (`chatLook()`), never a face of its
 * own. The choice is one snapshot state for the whole app, so what read it draws again when it changes: a pick shows at once.
 * Each app sets it from where it keeps it (the phone: `ui/theme/FontPref.kt`); untouched, it's [FontChoice.Console].
 */
object Faces {
    private val chosen = mutableStateOf(FontChoice.Console)

    var choice: FontChoice
        get() = chosen.value
        set(value) {
            chosen.value = value
        }

    /** Words on the screens still in Atlas's look ([Type]): Plus Jakarta Sans, or Noto Sans with that choice. */
    val sans: FontFamily
        get() = if (choice == FontChoice.Noto) NotoSans else PlusJakartaSans

    /** Words in the Console pieces and the chat: JetBrains Mono with Console, Plus Jakarta Sans with Original, Noto Sans with Noto. */
    val words: FontFamily
        get() = when (choice) {
            FontChoice.Console -> JetBrainsMono
            FontChoice.Original -> PlusJakartaSans
            FontChoice.Noto -> NotoSans
        }

    /** Code, commands and paths: JetBrains Mono, whatever is chosen. */
    val code: FontFamily
        get() = JetBrainsMono
}
