package com.prudnikweb.hypernova.ui.home

import android.content.Context
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import com.prudnikweb.hypernova.data.AndroidPrefs
import com.prudnikweb.hypernova.data.KeyValue
import com.prudnikweb.hypernova.data.PrefsKeyValue

/** Home's sort, kept on this phone. One state for the whole app (as HomeFilterPref). */
internal object HomeSortPref {
    private const val PREFS = "hypernova_ui"
    private var current: MutableState<HomeSort>? = null

    fun state(context: Context): State<HomeSort> = holder(context)

    fun set(context: Context, value: HomeSort) {
        HomeSort.save(store(context), value)
        holder(context).value = value
    }

    private fun store(context: Context): KeyValue = PrefsKeyValue(AndroidPrefs(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)))

    private fun holder(context: Context): MutableState<HomeSort> = current
        ?: mutableStateOf(HomeSort.load(store(context))).also { current = it }
}
