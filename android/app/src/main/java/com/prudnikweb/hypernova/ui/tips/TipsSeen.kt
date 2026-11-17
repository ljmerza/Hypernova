package com.prudnikweb.hypernova.ui.tips

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Which tips this phone has seen, by id, kept as a set (not one flag), so an update that adds a tip brings Home's note
 * back for that one. Seen: the page was opened, or the note was swiped away and its Undo ran out.
 */
internal object TipsSeen {
    private const val PREFS = "hypernova_ui"
    private const val KEY = "tips_seen"
    private var kept by mutableStateOf<Set<String>?>(null)

    /** The ids of [all] not seen yet, in [all]'s order. */
    fun unseen(all: Collection<String>, seen: Set<String>): List<String> = all.filter { it !in seen }

    fun seen(context: Context): Set<String> = kept ?: read(context).also { kept = it }

    fun unseen(context: Context): List<String> = unseen(Tips.ids, seen(context))

    /** Remembers [ids] as seen, with any seen before. */
    fun see(context: Context, ids: Collection<String>) {
        val before = seen(context)
        if (before.containsAll(ids)) return
        val next = before + ids
        prefs(context).edit().putStringSet(KEY, next).apply()
        kept = next
    }

    /** Forgets what's read into memory, as a restart of the app does; what's stored stays (tests). */
    fun forgetKept() {
        kept = null
    }

    /** Stores exactly [ids] as seen (tests). */
    fun set(context: Context, ids: Set<String>) {
        prefs(context).edit().putStringSet(KEY, ids).apply()
        kept = ids
    }

    private fun read(context: Context): Set<String> = prefs(context).getStringSet(KEY, null)?.toSet() ?: emptySet()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** What the note says, for its dismissal: the unseen tips, so it comes back only when another one is added. */
internal fun tipsNoteState(unseen: List<String>): String = unseen.sorted().joinToString(",")
