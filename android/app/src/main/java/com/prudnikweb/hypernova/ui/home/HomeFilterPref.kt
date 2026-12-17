package com.prudnikweb.hypernova.ui.home

import android.content.Context
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import com.prudnikweb.hypernova.data.AndroidPrefs
import com.prudnikweb.hypernova.data.KeyValue
import com.prudnikweb.hypernova.data.PrefsKeyValue

/** Home's filter, kept on this phone. One state for the whole app (as CardSwipePref), so the sheet's change reaches Home at once. */
internal object HomeFilterPref {
    private const val PREFS = "hypernova_ui"
    private var current: MutableState<HomeFilter>? = null

    fun state(context: Context): State<HomeFilter> = holder(context)

    fun set(context: Context, value: HomeFilter) {
        value.save(store(context))
        holder(context).value = value
    }

    private fun store(context: Context): KeyValue = PrefsKeyValue(AndroidPrefs(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)))

    private fun holder(context: Context): MutableState<HomeFilter> = current
        ?: mutableStateOf(HomeFilter.load(store(context))).also { current = it }
}
