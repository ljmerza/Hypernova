package com.prudnikweb.hypernova.ui.theme

import android.content.Context

/**
 * Settings → Display → Font ([FontChoice]; owner, 2026-11-10), kept on this phone beside the text size. The choice itself is
 * sharedui's one state ([Faces.choice]), which every screen reads through Type and the Console and chat looks: this only
 * loads it as the app starts and keeps what's picked. Console until the owner picks another.
 */
object FontPref {
    private const val PREFS = "hypernova_display"
    private const val KEY = "font"

    /** Before anything draws. */
    fun load(context: Context) {
        Faces.choice = FontChoice.of(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))
    }

    fun set(context: Context, choice: FontChoice) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, choice.key).apply()
        Faces.choice = choice
    }
}
