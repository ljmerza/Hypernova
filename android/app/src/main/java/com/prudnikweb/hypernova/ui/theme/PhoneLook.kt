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
import com.prudnikweb.hypernova.ui.theme.Hue
import android.content.Intent
import android.content.IntentFilter
import androidx.lifecycle.Lifecycle
import com.prudnikweb.hypernova.ui.fx.Load
import com.prudnikweb.hypernova.ui.fx.LoadRules
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import android.os.Looper
import com.prudnikweb.hypernova.ui.theme.MotionChoices
import android.os.PowerManager
import android.provider.Settings
import com.prudnikweb.hypernova.ui.theme.TextSize
import androidx.lifecycle.repeatOnLifecycle

private const val ANDROID_10 = 29
private const val ANDROID_11 = 30
private const val FORECAST_SECONDS = 10
private const val FORECAST_EVERY_MS = 10_000L

private val AccentSelection = TextSelectionColors(
    handleColor = Hue.highlight,
    backgroundColor = Hue.highlight.copy(alpha = 0.3f),
)

@Composable
fun PhoneTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val motion = remember(context) { mutableStateOf(MotionChoices(context.subdued(), context.lowPower(), Load.EASY)) }

    DisposableEffect(context, motion) {
        val stop = watchSystem(context, motion)
        onDispose { stop() }
    }

    LaunchedEffect(context, motion, lifecycle) {
        val power = context.powerManager() ?: return@LaunchedEffect
        if (Build.VERSION.SDK_INT < ANDROID_10) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { followHeat(context, power, motion) }
    }

    val textSize by TextSize.state(context)
    val outer = LocalDensity.current
    val density = remember(outer.density, outer.fontScale, textSize) {
        Density(outer.density, outer.fontScale * textSize)
    }

    CompositionLocalProvider(
        LocalMovement provides motion.value,
        LocalDensity provides density,
        LocalTextSelectionColors provides AccentSelection,
        content = content,
    )
}

private fun Context.powerManager(): PowerManager? = getSystemService(PowerManager::class.java)

private fun Context.subdued(): Boolean =
    Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

private fun Context.lowPower(): Boolean = powerManager()?.isPowerSaveMode == true

/** Re-reads `subdued` and `lowPower` into [motion]; `load` is left alone. */
private fun reread(context: Context, motion: MutableState<MotionChoices>) {
    val now = motion.value
    val next = now.copy(subdued = context.subdued(), lowPower = context.lowPower())
    if (next != now) motion.value = next
}

/** Starts watching battery saver and the animator scale; the returned function stops it. */
private fun watchSystem(context: Context, motion: MutableState<MotionChoices>): () -> Unit {
    val ours = context
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = reread(ours, motion)
    }
    val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = reread(context, motion)
    }
    context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
    context.contentResolver.registerContentObserver(
        Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
        false,
        observer,
    )
    // Something may have changed between the first read and registering.
    reread(context, motion)
    return {
        context.unregisterReceiver(receiver)
        context.contentResolver.unregisterContentObserver(observer)
    }
}

/** One started stretch of following the phone's warmth; returns only by cancellation. */
private suspend fun followHeat(context: Context, power: PowerManager, motion: MutableState<MotionChoices>) {
    var status = power.currentThermalStatus
    var headroom = Float.NaN

    fun regrade() {
        val now = motion.value
        val level = LoadRules.grade(status, headroom, now.load)
        if (level != now.load) motion.value = now.copy(load = level)
    }

    val listener = PowerManager.OnThermalStatusChangedListener { next ->
        if (next != status) {
            status = next
            regrade()
        }
    }

    power.addThermalStatusListener(context.mainExecutor, listener)
    try {
        regrade()
        if (Build.VERSION.SDK_INT < ANDROID_11) awaitCancellation()
        while (true) {
            val answer = power.getThermalHeadroom(FORECAST_SECONDS)
            // NaN means the system has nothing new to say: keep the last real forecast.
            if (!answer.isNaN() && answer != headroom) {
                headroom = answer
                regrade()
            }
            delay(FORECAST_EVERY_MS)
        }
    } finally {
        power.removeThermalStatusListener(listener)
    }
}
