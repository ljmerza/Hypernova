package com.prudnikweb.hypernova.ui.home

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import com.prudnikweb.hypernova.data.AndroidPrefs
import com.prudnikweb.hypernova.data.HomeFolds
import com.prudnikweb.hypernova.data.KeyValue
import com.prudnikweb.hypernova.data.PrefsKeyValue

/** Home's folded groups on this phone, per view (data/HomeFolds.kt), as state the list reads. */
internal object HomeFoldPref {
    private const val PREFS = "hypernova_ui"
    private val views = mutableStateMapOf<String, Set<String>>()

    /** The groups folded in [view]: read once, then kept here. */
    fun folded(context: Context, view: String): Set<String> = views[view] ?: HomeFolds.load(store(context), view).also { views[view] = it }

    fun toggle(context: Context, view: String, group: String) {
        views[view] = HomeFolds.toggle(store(context), view, group)
    }

    /** Forgets what's read into memory, as a restart of the app does; what's stored stays (tests). */
    fun forgetKept() = views.clear()

    /** Forgets what's kept here and what's stored (tests). */
    fun reset(context: Context) {
        views.clear()
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().apply { prefs.all.keys.filter { it.startsWith("home_folded:") }.forEach(::remove) }.apply()
    }

    private fun store(context: Context): KeyValue = PrefsKeyValue(AndroidPrefs(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)))
}
