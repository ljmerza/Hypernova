package com.prudnikweb.hypernova.desktop

import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.input.key.KeyEvent
import com.prudnikweb.hypernova.ui.platform.typable
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.skiaPaint
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.EnterDoes
import com.prudnikweb.hypernova.data.EnterKey
import com.prudnikweb.hypernova.data.EnterKeys
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Prefs
import com.prudnikweb.hypernova.data.PrefsTipsLedger
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.data.TipsLedger
import com.prudnikweb.hypernova.ui.chat.CodeBlock
import com.prudnikweb.hypernova.ui.components.MenuAnchor
import com.prudnikweb.hypernova.ui.components.MenuPointer
import com.prudnikweb.hypernova.desktop.ui.DeskPageFrame
import com.prudnikweb.hypernova.ui.platform.ClockStyle
import com.prudnikweb.hypernova.ui.platform.AppUpdate
import com.prudnikweb.hypernova.ui.platform.Copier
import com.prudnikweb.hypernova.ui.platform.Haptics
import com.prudnikweb.hypernova.ui.platform.UiClock
import com.prudnikweb.hypernova.ui.platform.UiDevice
import com.prudnikweb.hypernova.ui.platform.UiDiagrams
import com.prudnikweb.hypernova.ui.platform.UiFonts
import com.prudnikweb.hypernova.ui.platform.UiInput
import com.prudnikweb.hypernova.ui.platform.UiPlatform
import com.prudnikweb.hypernova.ui.platform.UiWords
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering
import java.awt.Toolkit
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.jetbrains.skia.FilterBlurMode
import org.jetbrains.skia.MaskFilter
import kotlinx.coroutines.CoroutineScope
import androidx.compose.runtime.LaunchedEffect
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.ui.platform.UiScreens
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.window.WindowState
import com.prudnikweb.hypernova.ui.platform.Browser
import com.prudnikweb.hypernova.ui.platform.IncidentSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.Surface
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import com.prudnikweb.hypernova.desktop.ui.DeskOverlays
import com.prudnikweb.hypernova.desktop.ui.SidePane
import com.prudnikweb.hypernova.ui.platform.UiImages
import com.prudnikweb.hypernova.ui.platform.UiOverlays

/** The shared drawing on a computer: a pointer and a keyboard, no vibrations, this app's own copies of the fonts and the words. */
object DesktopUiPlatform : UiPlatform {
    override val words: UiWords = DeskWords
    override val fonts: UiFonts = DeskFonts
    override val device: UiDevice = DeskDevice
    override val input: UiInput = DeskInput
    override val clock: UiClock = DeskClock
    override val diagrams: UiDiagrams = DeskDiagrams
    override val overlays: UiOverlays = DeskOverlays
    override val images: UiImages = DeskImages
    override val screens: UiScreens = DeskScreens
}

/** The phone's words from DesktopStrings, reworded for the computer on screen as the phone's Resources are. */
private object DeskWords : UiWords {
    /** The last computer's words: it changes when another server says what it is, which is seldom. */
    private var worded: Pair<String, Strings>? = null

    @Composable @ReadOnlyComposable
    override fun strings(): Strings {
        val computer = HostWords.os
        worded?.takeIf { it.first == computer }?.let { return it.second }
        return HostWords.wordedFor(Kernel.platform.strings, computer).also { worded = computer to it }
    }

    @Composable @ReadOnlyComposable
    override fun text(key: Str): String = strings().getString(key)

    @Composable @ReadOnlyComposable
    override fun text(key: Str, vararg args: Any): String = strings().getString(key, *args)

    @Composable @ReadOnlyComposable
    override fun quantity(key: Plural, count: Int): String = strings().getQuantityString(key, count)

    @Composable @ReadOnlyComposable
    override fun quantity(key: Plural, count: Int, vararg args: Any): String = strings().getQuantityString(key, count, *args)
}

/** Loaded from the resources the build copies from the app's res/font (their licence: third_party/fonts). */
private object DeskFonts : UiFonts {
    @OptIn(ExperimentalTextApi::class)
    private fun font(file: String, weight: Int, variable: Boolean = true): Font = Font(
        identity = "$file-$weight",
        getData = { checkNotNull(DeskFonts::class.java.classLoader.getResourceAsStream("fonts/$file")) { "no font $file" }.use { it.readBytes() } },
        weight = FontWeight(weight),
        style = FontStyle.Normal,
        variationSettings = if (variable) FontVariation.Settings(FontVariation.weight(weight)) else FontVariation.Settings(),
    )

    override fun sans(weight: Int): Font = font("plus_jakarta_sans.ttf", weight)
    override fun mono(weight: Int): Font = font("jetbrains_mono.ttf", weight)
    // Static files: Regular for up to 500, Bold from 600.
    override fun noto(weight: Int): Font = if (weight >= 600) font("noto_sans_bold.ttf", 700, variable = false) else font("noto_sans_regular.ttf", 400, variable = false)

    /** JetBrains Mono joins `--`, `->` and such by default: a command must read as the characters it is. */
    override val monoFeatures: String? = "liga 0, calt 0"
}

/** The window's [Shell], for what the platform's seams do through it. */
internal val LocalShell = staticCompositionLocalOf<Shell?> { null }

/** The window's own state, for what follows it ([UiDevice.onScreen]): given by `main` round the root; none in a test, where the window is taken to be showing. */
internal val LocalWindowState = staticCompositionLocalOf<WindowState?> { null }

private object NoHaptics : Haptics {
    override fun longPress() {}
    override fun tick() {}
    override fun confirm() {}
}

/** The clipboard behind [board] (the system's, or a test's): none where there is no display. */
internal class AwtCopier(private val board: () -> Clipboard?) : Copier {
    // No clipboard (no display): nothing to copy to, and nothing worth stopping for.
    override fun copy(label: String, text: String) {
        runCatching { board()?.setContents(StringSelection(text), null) }
    }

    override fun sayCopied(words: String) {}

    /** Nothing here shows it. */
    override val saysCopied: Boolean = false

    override fun pasted(): String? = runCatching {
        val b = board()
        if (b == null || !b.isDataFlavorAvailable(DataFlavor.stringFlavor)) null
        else (b.getData(DataFlavor.stringFlavor) as? String)?.takeIf { it.isNotEmpty() }
    }.getOrNull()
}

private val systemCopier = AwtCopier { runCatching { Toolkit.getDefaultToolkit().systemClipboard }.getOrNull() }

private object DeskDevice : UiDevice {
    @Composable
    override fun haptics(): Haptics = NoHaptics

    @Composable
    override fun copier(): Copier = systemCopier

    /** No update to start: this app is updated with get-client.sh, and says so. */
    @Composable
    override fun appUpdate(): AppUpdate = remember { AppUpdate(begin = null, step = Ui.desk_gap_app_step.text()) }

    /** The one ledger of this computer's prefs file: the note's rule and its card each ask for it, and what one sees the other reads. */
    private var tips: Pair<Prefs, TipsLedger>? = null

    /** Kept in this computer's own prefs file, one string, so it's read and written as the window's other settings are. */
    @Composable
    override fun tipsLedger(): TipsLedger {
        val prefs = Kernel.platform.storage.prefs("hypernova.tips")
        return tips?.takeIf { it.first === prefs }?.second ?: PrefsTipsLedger(prefs).also { tips = prefs to it }
    }

    @Composable
    override fun windowHeightDp(): Int = (LocalWindowInfo.current.containerSize.height / LocalDensity.current.density).toInt()

    /** Through the window's own [DeskActions], so a test's stands in. */
    @Composable
    override fun browser(): Browser {
        val shell = LocalShell.current
        return Browser { url, onFail ->
            Kernel.jobs.launch {
                val opened = withContext(Dispatchers.IO) { (shell?.desk ?: RealDesk).browse(url) }
                if (!opened) onFail()
            }
        }
    }

    @Composable
    override fun incidents(): IncidentSource = DeskIncidents

    @Composable
    override fun onScreen(): State<Boolean> {
        val window = LocalWindowState.current
        return remember(window) { derivedStateOf { window?.isMinimized != true } }
    }

    /** Nothing here is recreated in place: closing the window ends the app. */
    @Composable
    override fun recreating(): () -> Boolean = { false }

    override fun blurOutside(paint: Paint, radius: Float) {
        paint.skiaPaint.maskFilter = MaskFilter.makeBlur(FilterBlurMode.OUTER, radius / 2f)
    }
}

/** Settings' Enter key, kept on this computer under the phone's names. One state for the window, as on the phone. */
object EnterKeyPref {
    private const val PREFS = "hypernova_typing"
    private const val KEY = "enter_key"
    private var current: MutableState<EnterKey>? = null

    fun state(): State<EnterKey> = holder()

    fun set(value: EnterKey) {
        Kernel.platform.storage.prefs(PREFS).edit().putString(KEY, value.name).apply()
        holder().value = value
    }

    private fun holder(): MutableState<EnterKey> = current
        ?: mutableStateOf(EnterKey.of(Kernel.platform.storage.prefs(PREFS).getString(KEY, null))).also { current = it }
}

private object DeskInput : UiInput {
    /** A mouse has both: the main button selects a message's words, the other opens its menu. */
    override val menuTakesThePress: Boolean = false

    override fun messageMenu(modifier: Modifier, label: String, pressed: () -> Unit, open: () -> Unit): Modifier {
        // Where the row is in the window, and so where a press in it was: what MenuPointer is told just before the menu opens.
        val row = arrayOfNulls<Rect>(1)
        fun openUnder() {
            row[0]?.let { MenuPointer.set(MenuAnchor.Under(it)) }
            open()
        }
        return modifier
            .onGloballyPositioned { row[0] = it.boundsInWindow() }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) {
                        // Before a selection's own menu of one word sees it, under this one.
                        e.changes.forEach { it.consume() }
                        row[0]?.let { MenuPointer.set(MenuAnchor.Point(it.topLeft + e.changes.first().position)) }
                        open()
                    }
                }
            }
            // The menu key or Shift+F10, from the words in the row that have the keys (a click in them gives them).
            .onKeyEvent { e ->
                val menuKey = e.key == Key.Menu || (e.key == Key.F10 && e.isShiftPressed)
                if (menuKey && e.type == KeyEventType.KeyDown && row[0] != null) {
                    openUnder()
                    true
                } else false
            }
            // The screen reader's action has no pointer: the menu stands under the row.
            .semantics { onLongClick(label) { openUnder(); true } }
    }

    /** A menu is a small box at the pointer (MenuBox), not a sheet. */
    override val menusAtPointer: Boolean = true

    /** [messageMenu], told where the press was in the window: the place its element is, and where the other button went down in it. */
    override fun menuAt(modifier: Modifier, label: String, pressed: () -> Unit, open: (at: Offset?) -> Unit): Modifier {
        val where = FloatArray(4) { Float.NaN }
        return messageMenu(
            modifier
                .onGloballyPositioned { val p = it.positionInWindow(); where[0] = p.x; where[1] = p.y }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) {
                            val at = e.changes.first().position
                            where[2] = at.x
                            where[3] = at.y
                        }
                    }
                },
            label, pressed,
        ) {
            val at = if (where.any { it.isNaN() }) null else Offset(where[0] + where[2], where[1] + where[3])
            // A press that isn't this one's (the screen reader's action) says nothing of where.
            where[2] = Float.NaN
            where[3] = Float.NaN
            open(at)
        }
    }

    /** AWT says what was typed in an event of its own (KEY_TYPED), by the keyboard's layout; a press types nothing by itself. */
    override fun typedText(event: KeyEvent): String? {
        val awt = event.awtEventOrNull ?: return super.typedText(event)
        val c = awt.keyChar.takeIf { awt.id == java.awt.event.KeyEvent.KEY_TYPED && typable(it.code) } ?: return null
        // A character past the first 65536 (an emoji) comes in two halves, an event each.
        if (c.isHighSurrogate()) {
            firstHalf = c
            return null
        }
        if (!c.isLowSurrogate()) return c.toString()
        return firstHalf?.let { "$it$c" }.also { firstHalf = null }
    }

    private var firstHalf: Char? = null

    /** A pointer is exact: a pill is as tall as it's drawn. */
    override val minTouchTarget: Dp = 0.dp

    @Composable
    override fun pillPointer(modifier: Modifier, interaction: MutableInteractionSource, enabled: Boolean): Modifier =
        modifier.pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default).hoverable(interaction, enabled)

    @Composable
    override fun hovered(interaction: MutableInteractionSource): Boolean {
        val over by interaction.collectIsHoveredAsState()
        return over
    }

    @Composable
    override fun focusRing(interaction: MutableInteractionSource, shape: Shape): Modifier {
        val focused by interaction.collectIsFocusedAsState()
        return if (focused) Modifier.border(1.5.dp, Hue.text, shape) else Modifier
    }

    /** A mouse selects: a held press is the start of a selection, not a copy. Selecting and Ctrl+C copy a block here. */
    override fun longPressCopies(modifier: Modifier, key: Any, copy: () -> Unit): Modifier = modifier

    @Composable
    override fun SelectableOutput(content: @Composable () -> Unit) = SelectionContainer(content = content)

    @Composable
    override fun enterSetting(): EnterKey = EnterKeyPref.state().value

    override fun enterKey(modifier: Modifier, setting: EnterKey, canSend: () -> Boolean, onSend: () -> Unit, shiftEnter: (Boolean) -> Unit): Modifier {
        // AWT doesn't count repeats, so a held Enter is known by no key-up since the last press.
        val down = booleanArrayOf(false)
        return modifier.onPreviewKeyEvent { e ->
            if (e.key != Key.Enter && e.key != Key.NumPadEnter) return@onPreviewKeyEvent false
            val pressed = e.type == KeyEventType.KeyDown
            when (EnterKeys.decide(setting, e.isShiftPressed, canSend())) {
                EnterDoes.NewLine -> {
                    if (setting == EnterKey.Send) shiftEnter(pressed)
                    false
                }
                EnterDoes.Send -> {
                    if (pressed && !down[0]) onSend()
                    down[0] = pressed
                    true
                }
                EnterDoes.Nothing -> {
                    down[0] = pressed
                    true
                }
            }
        }
    }
}

private object DeskClock : UiClock {
    @Composable
    override fun sinceNow(): (Long) -> String = remember { { at -> agoWords(System.currentTimeMillis() - at) } }

    @Composable
    override fun dayAndTime(): (Long) -> String = remember { { at -> SimpleDateFormat("EEE " + DesktopStrings.timePattern(false), DesktopStrings.locale).format(Date(at)) } }

    @Composable
    override fun mediumDate(): (Long) -> String = remember { { at -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at)) } }

    /** A JVM can't read a 12 or 24 hour setting, so it goes by what this locale's own short time does. */
    private fun is24(locale: Locale): Boolean = (DateFormat.getTimeInstance(DateFormat.SHORT, locale) as? SimpleDateFormat)?.toPattern()?.contains('a') != true

    @Composable
    override fun style(): ClockStyle {
        val locale = Locale.getDefault()
        return ClockStyle(locale, is24(locale))
    }

    /**
     * What Android's `getBestDateTimePattern` gives in English, for the skeletons the chat asks for. The JDK has this only from 19 on
     * and this app builds for 17, so in another locale the words are that locale's and their order is this one.
     */
    override fun bestDatePattern(locale: Locale, skeleton: String): String = when (skeleton) {
        "Hm" -> "HH:mm"
        "hm" -> "h:mm a"
        "Hms" -> "HH:mm:ss"
        "hms" -> "h:mm:ss a"
        "EEEMMMd" -> "EEE MMM d"
        "EEEMMMdy" -> "EEE MMM d, y"
        "MMMd" -> "MMM d"
        "MMMdy" -> "MMM d, y"
        "EEEEMMMMd" -> "EEEE, MMMM d"
        "EEEEMMMMdy" -> "EEEE, MMMM d, y"
        else -> skeleton
    }
}

/** No web view here to draw it with (the phone's Mermaid.kt): this says it's a diagram and shows what it's made from, which can be read and copied. */
private object DeskDiagrams : UiDiagrams {
    @Composable
    override fun Diagram(source: String) {
        Column {
            Prose(Ui.desk_diagram_note.text(), style = Lettering.fine, color = Hue.textDim)
            Spacer(Modifier.height(6.dp))
            CodeBlock(source)
        }
    }
}

/** Skia's decoder, and the last few by path, as the phone's Thumbs. */
private object DeskImages : UiImages {
    private const val KEEP = 40
    private const val THUMB_PX = 320
    private val kept = object : LinkedHashMap<String, ImageBitmap>(KEEP, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean = size > KEEP
    }

    override fun thumbnail(bytes: ByteArray): ImageBitmap? = runCatching {
        val whole = SkiaImage.makeFromEncoded(bytes)
        val scale = minOf(1f, THUMB_PX.toFloat() / maxOf(whole.width, whole.height))
        val w = (whole.width * scale).toInt().coerceAtLeast(1)
        val h = (whole.height * scale).toInt().coerceAtLeast(1)
        val surface = Surface.makeRasterN32Premul(w, h)
        surface.canvas.drawImageRect(whole, SkiaRect.makeWH(w.toFloat(), h.toFloat()))
        surface.makeImageSnapshot().toComposeImageBitmap()
    }.getOrNull()

    @Synchronized override fun cached(path: String): ImageBitmap? = kept[path]

    @Synchronized override fun keep(path: String, image: ImageBitmap) {
        kept[path] = image
    }
}

/** What changed opens in the side pane beside the chat ([SidePane]), which the session on screen draws; the row that asked is done. */
private object DeskScreens : UiScreens {
    @Composable
    override fun WhatChanged(hub: Station, s: Chat, onDismiss: () -> Unit) {
        LaunchedEffect(Unit) {
            SidePane.openChanges()
            onDismiss()
        }
    }

    @Composable
    override fun Page(sourceKey: String, title: String, onBack: () -> Unit, subtitle: String?, content: @Composable BoxScope.(top: Dp, source: Modifier) -> Unit) =
        DeskPageFrame(title, onBack, subtitle, content = content)

    @Composable
    override fun pageBottom(): Dp = 24.dp
}
