package io.github.ljmerza.nebrio.ui


import android.text.format.DateUtils
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.ui.changes.EditsDialog
import io.github.ljmerza.nebrio.ui.platform.UiScreens

import android.content.Intent
import android.net.Uri
import io.github.ljmerza.nebrio.ui.components.Faults
import io.github.ljmerza.nebrio.ui.components.ScreenFrame
import io.github.ljmerza.nebrio.ui.components.screenBottom
import io.github.ljmerza.nebrio.ui.platform.Browser
import io.github.ljmerza.nebrio.ui.platform.IncidentSource

import androidx.activity.compose.LocalActivity

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import io.github.ljmerza.nebrio.data.Chosen
import io.github.ljmerza.nebrio.data.Previews
import io.github.ljmerza.nebrio.ui.components.FrostedPane
import io.github.ljmerza.nebrio.ui.platform.UiImages
import io.github.ljmerza.nebrio.ui.platform.UiOverlays

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Resources
import android.graphics.BlurMaskFilter
import android.os.Build
import android.text.format.DateFormat
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Toast
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.data.AppUpgrader
import io.github.ljmerza.nebrio.data.EnterKey
import io.github.ljmerza.nebrio.data.Plural
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.Strings
import io.github.ljmerza.nebrio.data.TipsLedger
import io.github.ljmerza.nebrio.data.id
import io.github.ljmerza.nebrio.data.strings
import io.github.ljmerza.nebrio.ui.components.EnterKeyPref
import io.github.ljmerza.nebrio.ui.components.MermaidBlock
import io.github.ljmerza.nebrio.ui.components.pasteboardText
import io.github.ljmerza.nebrio.ui.home.phoneDate
import io.github.ljmerza.nebrio.ui.tips.TipsSeen
import io.github.ljmerza.nebrio.ui.components.phoneEnterKey
import io.github.ljmerza.nebrio.ui.platform.ClockStyle
import io.github.ljmerza.nebrio.ui.platform.AppUpdate
import io.github.ljmerza.nebrio.ui.platform.Copier
import io.github.ljmerza.nebrio.ui.platform.Haptics
import io.github.ljmerza.nebrio.ui.platform.UiClock
import io.github.ljmerza.nebrio.ui.platform.UiDevice
import io.github.ljmerza.nebrio.ui.platform.UiDiagrams
import io.github.ljmerza.nebrio.ui.platform.UiFonts
import io.github.ljmerza.nebrio.ui.platform.UiInput
import io.github.ljmerza.nebrio.ui.platform.UiPlatform
import io.github.ljmerza.nebrio.ui.platform.UiWords
import java.util.Locale

/** The shared drawing on the phone: each call the one its screens always made, so moving them changed nothing. */
object AndroidUiPlatform : UiPlatform {
    override val words: UiWords = PhoneWords
    override val fonts: UiFonts = PhoneFonts
    override val device: UiDevice = PhoneDevice
    override val input: UiInput = PhoneInput
    override val clock: UiClock = PhoneClock
    override val diagrams: UiDiagrams = PhoneDiagrams
    override val overlays: UiOverlays = PhoneOverlays
    override val images: UiImages = PhoneImages
    override val screens: UiScreens = PhoneScreens
}

private object PhoneWords : UiWords {
    /** These Resources' words, the one object while they're the same Resources: what a screen remembers against it stays. */
    private var last: Pair<Resources, Strings>? = null

    @Composable @ReadOnlyComposable
    override fun text(key: Str): String = stringResource(key.id)

    @Composable @ReadOnlyComposable
    override fun text(key: Str, vararg args: Any): String = stringResource(key.id, *args)

    @Composable @ReadOnlyComposable
    override fun quantity(key: Plural, count: Int): String = pluralStringResource(key.id, count)

    @Composable @ReadOnlyComposable
    override fun quantity(key: Plural, count: Int, vararg args: Any): String = pluralStringResource(key.id, count, *args)

    @Composable @ReadOnlyComposable
    override fun strings(): Strings {
        // With the Context, not Resources alone: a clock's words ask it for the phone's 12/24-hour choice, and
        // without it a time (a limit's reset in the box's hint) threw (owner's crash, 2026-11-14).
        val context = LocalContext.current
        val res = context.resources
        last?.takeIf { it.first === res }?.let { return it.second }
        return context.strings.also { last = res to it }
    }
}

private object PhoneFonts : UiFonts {
    @OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
    private fun font(id: Int, weight: Int) = Font(id, weight = FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

    override fun sans(weight: Int): Font = font(R.font.plus_jakarta_sans, weight)
    override fun mono(weight: Int): Font = font(R.font.jetbrains_mono, weight)
    // Static files: Regular for up to 500, Bold from 600.
    override fun noto(weight: Int): Font = if (weight >= 600) Font(R.font.noto_sans_bold, FontWeight(700)) else Font(R.font.noto_sans_regular, FontWeight(400))
    override val monoFeatures: String? = null
}

private class ViewHaptics(private val view: View) : Haptics {
    override fun longPress() { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
    override fun tick() { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
    override fun confirm() { view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY) }
}

private class ContextCopier(private val context: Context) : Copier {
    override fun copy(label: String, text: String) {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    // Android 13 and newer show their own "copied" preview.
    override val saysCopied: Boolean = Build.VERSION.SDK_INT >= 33

    override fun sayCopied(words: String) {
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, words, Toast.LENGTH_SHORT).show()
    }

    override fun pasted(): String? = pasteboardText(context)
}

private object PhoneDevice : UiDevice {
    @Composable
    override fun haptics(): Haptics {
        val view = LocalView.current
        return remember(view) { ViewHaptics(view) }
    }

    @Composable
    override fun copier(): Copier {
        val context = LocalContext.current
        return remember(context) { ContextCopier(context) }
    }

    @Composable
    override fun appUpdate(): AppUpdate {
        val context = LocalContext.current
        return remember(context) { AppUpdate(begin = { offer -> AppUpgrader.begin(context, offer) }, step = null) }
    }

    @Composable
    override fun tipsLedger(): TipsLedger {
        val context = LocalContext.current
        return remember(context) {
            object : TipsLedger {
                override fun unseen(): List<String> = TipsSeen.unseen(context)
                override fun see(ids: Collection<String>) = TipsSeen.see(context, ids)
            }
        }
    }

    @Composable
    override fun windowHeightDp(): Int = LocalConfiguration.current.screenHeightDp

    @Composable
    override fun browser(): Browser {
        val context = LocalContext.current
        return remember(context) {
            Browser { url, onFail ->
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { onFail() }
            }
        }
    }

    @Composable
    override fun incidents(): IncidentSource {
        val context = LocalContext.current
        return remember(context) {
            object : IncidentSource {
                override fun next() = Faults.next(context)
                override fun byId(id: String?) = Faults.lookup(context, id)
            }
        }
    }

    @Composable
    override fun onScreen(): State<Boolean> {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val state = lifecycle.currentStateFlow.collectAsState()
        return remember(state) { derivedStateOf { state.value.isAtLeast(Lifecycle.State.STARTED) } }
    }

    @Composable
    override fun recreating(): () -> Boolean {
        val activity = LocalActivity.current
        return { activity?.isChangingConfigurations == true }
    }

    override fun blurOutside(paint: Paint, radius: Float) {
        // Hardware-accelerated from Android 9 on, and the app's minimum is 10, so this is never a software path.
        paint.asFrameworkPaint().maskFilter = BlurMaskFilter(radius, BlurMaskFilter.Blur.OUTER)
    }
}

private object PhoneInput : UiInput {
    override val menuTakesThePress: Boolean = true

    override fun messageMenu(modifier: Modifier, label: String, pressed: () -> Unit, open: () -> Unit): Modifier = modifier
        .pointerInput(Unit) {
            detectTapGestures(onLongPress = {
                pressed()
                open()
            })
        }
        .semantics { onLongClick(label) { open(); true } }

    override val minTouchTarget: Dp = 48.dp

    @Composable
    override fun pillPointer(modifier: Modifier, interaction: MutableInteractionSource, enabled: Boolean): Modifier = modifier

    @Composable
    override fun hovered(interaction: MutableInteractionSource): Boolean = false

    @Composable
    override fun focusRing(interaction: MutableInteractionSource, shape: Shape): Modifier = Modifier

    override fun longPressCopies(modifier: Modifier, key: Any, copy: () -> Unit): Modifier = modifier.pointerInput(key) { detectTapGestures(onLongPress = { copy() }) }

    @Composable
    override fun SelectableOutput(content: @Composable () -> Unit) = content()

    @Composable
    override fun enterSetting(): EnterKey {
        val context = LocalContext.current
        return remember { EnterKeyPref.state(context) }.value
    }

    override fun enterKey(modifier: Modifier, setting: EnterKey, canSend: () -> Boolean, onSend: () -> Unit, shiftEnter: (Boolean) -> Unit): Modifier =
        modifier.phoneEnterKey(setting, canSend, onSend, shiftEnter)
}

private object PhoneClock : UiClock {
    @Composable
    override fun sinceNow(): (Long) -> String = remember { { at -> DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString() } }

    @Composable
    override fun dayAndTime(): (Long) -> String {
        val context = LocalContext.current
        return remember(context) { { at -> DateUtils.formatDateTime(context, at, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY or DateUtils.FORMAT_SHOW_TIME) } }
    }

    @Composable
    override fun style(): ClockStyle = ClockStyle(LocalConfiguration.current.locales[0], DateFormat.is24HourFormat(LocalContext.current))

    @Composable
    override fun mediumDate(): (Long) -> String {
        val context = LocalContext.current
        return remember(context) { { at -> phoneDate(context, at) } }
    }

    override fun bestDatePattern(locale: Locale, skeleton: String): String = DateFormat.getBestDateTimePattern(locale, skeleton)
}

private object PhoneDiagrams : UiDiagrams {
    @Composable
    override fun Diagram(source: String) = MermaidBlock(source)
}

/** Android's dialog window (components/FrostedPane.kt). */
private object PhoneOverlays : UiOverlays {
    @Composable
    override fun Window(onDismiss: () -> Unit, pane: String, tint: Color?, content: @Composable (shown: Boolean) -> Unit) = FrostedPane(onDismiss, pane, tint, content)
}

private object PhoneImages : UiImages {
    override fun thumbnail(bytes: ByteArray): ImageBitmap? = Chosen.miniature(bytes)
    override fun cached(path: String): ImageBitmap? = Previews.get(path)
    override fun keep(path: String, image: ImageBitmap) = Previews.keep(path, image)
}

private object PhoneScreens : UiScreens {
    @Composable
    override fun WhatChanged(hub: Station, s: Chat, onDismiss: () -> Unit) = EditsDialog(hub, s, onDismiss)

    @Composable
    override fun Page(sourceKey: String, title: String, onBack: () -> Unit, subtitle: String?, content: @Composable BoxScope.(top: Dp, source: Modifier) -> Unit) =
        ScreenFrame(sourceKey, title, onBack, subtitle, content = content)

    @Composable
    override fun pageBottom(): Dp = screenBottom()
}
