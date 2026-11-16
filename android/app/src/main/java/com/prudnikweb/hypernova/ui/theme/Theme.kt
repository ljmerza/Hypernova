// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.theme

import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import android.content.BroadcastReceiver
import android.os.Build
import android.database.ContentObserver
import android.content.Context
import android.os.Handler
import com.prudnikweb.hypernova.ui.fx.Heat
import com.prudnikweb.hypernova.ui.fx.HeatPolicy
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.lifecycle.repeatOnLifecycle

/** How far ahead the thermal forecast looks, and how often it may be asked (it reads NaN when asked oftener). */
private const val FORECAST_SECONDS = 10
private const val FORECAST_EVERY_MS = 10_000L

/** First API level with a thermal status (Android 10), and with a thermal forecast (Android 11). */
private const val API_THERMAL_STATUS = 29
private const val API_THERMAL_FORECAST = 30

/** The accent's share in the selected text's background. */
private const val SELECTION_ALPHA = 0.3f

private val hnSelectionColors = TextSelectionColors(
    handleColor = HN.accent,
    backgroundColor = HN.accent.copy(alpha = SELECTION_ALPHA),
)

/**
 * The theme every screen of the phone app is drawn inside. It works out how much motion the phone can afford now
 * (Reduce Motion, battery saver, how warm it is) and keeps that current in [LocalMotion]; it scales every `sp` by the
 * owner's own text size; and it colours text selection in the accent. Then it draws [content] inside all that.
 */
@Composable
fun HypernovaTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val motion = remember(context) { mutableStateOf(readSystemMotion(context, Heat.COOL)) }

    DisposableEffect(context) {
        // Neither change recreates the activity, so watch both. Re-reading keeps the current heat.
        val refresh = { motion.value = readSystemMotion(context, motion.value.heat) }
        val saverReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        val scaleObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = refresh()
        }
        context.registerReceiver(saverReceiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        context.contentResolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, scaleObserver,
        )
        // Battery saver may have moved between the first read and registering.
        refresh()
        onDispose {
            context.unregisterReceiver(saverReceiver)
            context.contentResolver.unregisterContentObserver(scaleObserver)
        }
    }

    LaunchedEffect(context, lifecycle) {
        if (Build.VERSION.SDK_INT < API_THERMAL_STATUS) return@LaunchedEffect
        val power = context.getSystemService(PowerManager::class.java) ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { followHeat(context, power, motion) }
    }

    val textSize by TextSize.state(context)
    val density = LocalDensity.current
    val scaledDensity = remember(density.density, density.fontScale, textSize) {
        Density(density.density, density.fontScale * textSize)
    }

    CompositionLocalProvider(
        LocalMotion provides motion.value,
        LocalDensity provides scaledDensity,
        LocalTextSelectionColors provides hnSelectionColors,
    ) {
        content()
    }
}

/** Reduce Motion and battery saver as the system says now, with [heat] kept as it is. */
private fun readSystemMotion(context: Context, heat: Int): MotionPrefs {
    val scale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    val saver = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode ?: false
    return MotionPrefs(reduced = scale == 0f, powerSave = saver, heat = heat)
}

/**
 * Follows the phone's warmth while the app is in front: the thermal status as it changes and, from Android 11, the
 * forecast every [FORECAST_EVERY_MS]. Only a different level is written into [motion]. Returns only by cancellation,
 * removing its listener however it ends.
 */
private suspend fun followHeat(context: Context, power: PowerManager, motion: MutableState<MotionPrefs>) {
    var status = power.currentThermalStatus
    var headroom = Float.NaN

    fun settle() {
        val now = motion.value
        val level = HeatPolicy.level(status, headroom, now.heat)
        if (level != now.heat) motion.value = now.copy(heat = level)
    }

    settle()
    val listener = PowerManager.OnThermalStatusChangedListener { changed ->
        if (changed != status) {
            status = changed
            settle()
        }
    }
    power.addThermalStatusListener(context.mainExecutor, listener)
    try {
        if (Build.VERSION.SDK_INT >= API_THERMAL_FORECAST) {
            while (true) {
                headroom = power.getThermalHeadroom(FORECAST_SECONDS)
                settle()
                delay(FORECAST_EVERY_MS)
            }
        } else {
            awaitCancellation()
        }
    } finally {
        power.removeThermalStatusListener(listener)
    }
}
