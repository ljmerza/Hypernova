package io.github.ljmerza.nebrio.ui.home

import android.content.Context
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import io.github.ljmerza.nebrio.data.AndroidPrefs
import io.github.ljmerza.nebrio.data.KeyValue
import io.github.ljmerza.nebrio.data.PrefsKeyValue

/** Home's filter, kept on this phone. One state for the whole app (as CardSwipePref), so the sheet's change reaches Home at once. */
internal object HomeFilterPref {
    private const val PREFS = "nebrio_ui"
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
