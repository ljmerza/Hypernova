package com.prudnikweb.hypernova.ui.platform

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.unit.Dp
import com.prudnikweb.hypernova.data.AppOffer
import com.prudnikweb.hypernova.data.EnterKey
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.Fault
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.data.TipsLedger
import com.prudnikweb.hypernova.data.Transfer
import java.util.Locale

/*
 * What the shared drawing asks of the app it's in: the only way out of this module to an operating system, as Seams.kt is for
 * :shared's data. :app implements it (ui/AndroidUiPlatform.kt), each call the one the phone's screens always made; :desktop
 * implements it (DesktopUiPlatform.kt). Nothing here imports android.* or java.awt. docs/PLATFORMS.md, "The shared drawing".
 */

/** A character somebody typed, not a control code or a key with none. */
fun typable(codePoint: Int): Boolean = codePoint >= 0x20 && codePoint != 0x7f && codePoint != 0xffff && codePoint <= 0x10ffff

/** What the app hands over, once, before anything draws. */
interface UiPlatform {
    val words: UiWords
    val fonts: UiFonts
    val device: UiDevice
    val input: UiInput
    val clock: UiClock
    val diagrams: UiDiagrams
    val overlays: UiOverlays
    val images: UiImages
    val screens: UiScreens
}

/** The one in this process. */
object SharedUi {
    internal var installed: UiPlatform? = null
        private set

    val platform: UiPlatform get() = checkNotNull(installed) { "SharedUi.install hasn't run: the app does it as it starts" }

    fun install(platform: UiPlatform) {
        installed = platform
    }
}

/** The app's words, by resource name ([Str], [Plural]). On the phone, Compose's own resource calls; on the desktop the same text from the same files. */
interface UiWords {
    @Composable @ReadOnlyComposable fun text(key: Str): String
    @Composable @ReadOnlyComposable fun text(key: Str, vararg args: Any): String
    @Composable @ReadOnlyComposable fun quantity(key: Plural, count: Int): String
    @Composable @ReadOnlyComposable fun quantity(key: Plural, count: Int, vararg args: Any): String
    /** These words as an object, for a line built from several. On the phone it follows `LocalContext.current.resources`. */
    @Composable @ReadOnlyComposable fun strings(): Strings
}

/** The app's fonts: the same files, each app's own way to them. */
interface UiFonts {
    /** Plus Jakarta Sans, variable (200 to 800). */
    fun sans(weight: Int): Font
    /** JetBrains Mono, variable. */
    fun mono(weight: Int): Font
    /** Noto Sans, the Font setting's third choice ([com.prudnikweb.hypernova.ui.theme.FontChoice.Noto]): two static files, 400 and 700, so [weight] is one of those. */
    fun noto(weight: Int): Font
    /** What a mono style asks of its font: nothing on the phone, as it always was; the desktop turns ligatures off. */
    val monoFeatures: String?
}

/** The machine under the drawing: its vibrations, its clipboard, how tall it is. */
interface UiDevice {
    @Composable fun haptics(): Haptics
    @Composable fun copier(): Copier
    /** How tall the screen or the window is: the share an approval may take of it goes by this. */
    @Composable fun windowHeightDp(): Int
    /** Whether what's leaving the screen now only leaves for a moment, as the phone's activity is recreated on a rotation: a screen's "you've left" isn't true then. */
    @Composable fun recreating(): () -> Boolean
    /** The system's way to a web page, for a link the app itself gives: a story's source, a sign-in page. What's in a chat asks first (LinkAsk). */
    @Composable fun browser(): Browser
    /** The think-twice card's cases. */
    @Composable fun incidents(): IncidentSource
    /** What this app can do about its own newer version: [AppUpdate]. */
    @Composable fun appUpdate(): AppUpdate
    /** Which of the hidden-gesture tips this install has seen, for Home's note about them: the phone's own set, the desktop's own file. */
    @Composable fun tipsLedger(): TipsLedger
    /** Whether the app is on screen now: on the phone, its activity is at least started; on the desktop, its window is showing and not minimised. A screen that keeps fetching waits while it's false. */
    @Composable fun onScreen(): State<Boolean>
    /** A glow round a filled capsule: its own shape, blurred, outside it. */
    fun blurOutside(paint: Paint, radius: Float)
}

/**
 * What a system can do about this app's own newer version. [begin] starts the update for an offer, where the app installs itself (the
 * phone); null where it can't. [step] is what to do instead, as a line to show beside the note that the app is behind: null where
 * [begin] is there.
 */
class AppUpdate(val begin: ((AppOffer) -> Unit)?, val step: String?)

fun interface Browser {
    /** [onFail] where it can't be opened. */
    fun open(url: String, onFail: () -> Unit)
}

/** Real cases where an agent with too much freedom did damage. */
interface IncidentSource {
    /** A random one, never the one shown last unless it's the only one. Null with no list to show: the choice goes on rather than being blocked. */
    fun next(): Fault?
    fun byId(id: String?): Fault?
}

/** A small physical answer to a press. */
interface Haptics {
    /** A long press took. */
    fun longPress()
    /** A button's light tick. */
    fun tick()
    /** Something weighty went: an Allow, a plan approved. */
    fun confirm()
}

/** The system's clipboard. */
interface Copier {
    fun copy(label: String, text: String)
    /** [words] where the system doesn't show its own word for it. */
    fun sayCopied(words: String)
    /** Whether the system shows its own confirmation of a copy. Where it doesn't, the app's toast can. */
    val saysCopied: Boolean
    /** The clipboard's text, as one string: null when there is none (nothing on it, no text, or the system won't say). Never throws. */
    fun pasted(): String?
}

/** Fingers and a keyboard, or a pointer and a keyboard: what differs in how a thing is pressed, selected and typed in. */
interface UiInput {
    /** A pill is at least this tall to the touch, whatever is drawn. */
    val minTouchTarget: Dp
    /** A pill under a pointer: a hand over it. */
    @Composable fun pillPointer(modifier: Modifier, interaction: MutableInteractionSource, enabled: Boolean): Modifier
    /** The pointer is over it, so it lights. */
    @Composable fun hovered(interaction: MutableInteractionSource): Boolean
    /** A pill with the keyboard on it: a ring. */
    @Composable fun focusRing(interaction: MutableInteractionSource, shape: Shape): Modifier
    /** A code block's long press that copies it whole. Where a mouse selects, a held press is the start of a selection. */
    fun longPressCopies(modifier: Modifier, key: Any, copy: () -> Unit): Modifier
    /** Output or a plan a mouse can select. The phone's chat leaves these to a long press on the row. */
    @Composable fun SelectableOutput(content: @Composable () -> Unit)
    /** Settings' Enter key: one state for the app, so a change reaches every open box at once. */
    @Composable fun enterSetting(): EnterKey
    /**
     * A hardware Enter in a box that sends, decided by [com.prudnikweb.hypernova.data.EnterKeys.decide]: a send happens on the key's press,
     * once (not while it repeats); Nothing swallows it. [shiftEnter] is told when a Shift+Enter is let through to the field in Send mode.
     */
    fun enterKey(modifier: Modifier, setting: EnterKey, canSend: () -> Boolean, onSend: () -> Unit, shiftEnter: (Boolean) -> Unit): Modifier
    /** What this key event types, for a view that takes keys itself and has no text field (the terminal): null when it types nothing. */
    fun typedText(event: KeyEvent): String? = event.utf16CodePoint.takeIf { event.type == KeyEventType.KeyDown && typable(it) }?.let { String(Character.toChars(it)) }
    /** What opens a message's menu ([open]): a long press on the phone ([pressed], for its tick), the other mouse button here. Assistive tech is offered it as [label]. */
    fun messageMenu(modifier: Modifier, label: String, pressed: () -> Unit, open: () -> Unit): Modifier
    /** Whether that press leaves no way to select a message's words: the phone's menu then offers a page for it, and a mouse needs none. */
    val menuTakesThePress: Boolean
    /** Whether a menu is a small box at the pointer or under a button ([com.prudnikweb.hypernova.ui.components.MenuBox]), not a sheet: where there's a pointer. */
    val menusAtPointer: Boolean get() = false
    /** As [messageMenu], and [open] is told where the press was, in the window's pixels: null where there's no pointer to say (a long press). */
    fun menuAt(modifier: Modifier, label: String, pressed: () -> Unit, open: (at: Offset?) -> Unit): Modifier =
        messageMenu(modifier, label, pressed) { open(null) }
}

/** This device's way of telling the time. */
interface UiClock {
    /** Its locale and whether its clock is 24 hours. */
    @Composable fun style(): ClockStyle
    /** A date as this device writes it short, with its month named: "4 Dec 2026", "Dec 4, 2026". The phone's own setting, the computer's own format. */
    @Composable fun mediumDate(): (Long) -> String
    /** How long ago a moment was, in this system's words: "3 hours ago". */
    @Composable fun sinceNow(): (Long) -> String
    /** A moment as its weekday and time: "Tue 14:05". */
    @Composable fun dayAndTime(): (Long) -> String
    /** This locale's own order for [skeleton]'s fields, as a SimpleDateFormat pattern. */
    fun bestDatePattern(locale: Locale, skeleton: String): String
}

@Immutable
data class ClockStyle(val locale: Locale, val is24Hour: Boolean)

/** The window a floating glass card comes up in ([com.prudnikweb.hypernova.ui.components.GlassDialog], GlassSheet). The card itself is shared. */
interface UiOverlays {
    /**
     * Over everything, with a scrim: outside the card or Back or Escape calls [onDismiss]. [pane] names it to assistive tech, [tint] warms the scrim (Bypass).
     * [content] gets whether the card should be on screen yet, for its arrival.
     */
    @Composable fun Window(onDismiss: () -> Unit, pane: String, tint: Color?, content: @Composable (shown: Boolean) -> Unit)
    /**
     * A layer over the whole window with nothing drawn on it, for a menu box ([com.prudnikweb.hypernova.ui.components.MenuBox]), where [UiInput.menusAtPointer]: [content] fills it.
     * [focusable]: the keys and the focus are the layer's while it's up (and go back where they were after), else they stay with the window. Escape in it calls [onEscape].
     * Nothing draws one where menus are sheets.
     */
    @Composable fun MenuLayer(focusable: Boolean, onEscape: () -> Unit, content: @Composable () -> Unit) {}
}

/** What one system's picked files are, for [com.prudnikweb.hypernova.ui.session.EncloseState]: a content:// address on the phone, a file on a computer. */
interface AttachSource {
    /** Its name, and its size (-1 when unknown). */
    fun nameAndSize(source: Any): Pair<String, Long>
    fun isImage(source: Any, name: String): Boolean
    /** Whether it can go at this size. */
    fun fits(image: Boolean, size: Long): Boolean
    /** A small preview for the box. */
    suspend fun thumbnail(source: Any): ImageBitmap?
    /** Ready to upload, by this system's rules for a photo. */
    suspend fun read(source: Any): Transfer
    /** Our own copy has gone up: it goes. */
    suspend fun discard(source: Any)
}

/** Pictures attached to prompts: the system's decoder, and what's kept of them by their path on the computer, so a sent one shows at once. */
interface UiImages {
    /** A small preview of image bytes, or null when they aren't an image this system can read. */
    fun thumbnail(bytes: ByteArray): ImageBitmap?
    fun cached(path: String): ImageBitmap?
    fun keep(path: String, image: ImageBitmap)
}

/** A screen the shared drawing opens and only some systems have yet. What hasn't one says where it is. */
interface UiScreens {
    /** What changed in the session's folder. */
    @Composable fun WhatChanged(hub: Station, s: Chat, onDismiss: () -> Unit)
    /**
     * A full page's frame, for a page both apps have ([com.prudnikweb.hypernova.ui.components.PageFrame]): the phone's blurred head with Back,
     * this window's title row on the desktop. [content] gets how far down it starts and what it hangs on its scrolling part, as the phone's frame gives them.
     */
    @Composable fun Page(sourceKey: String, title: String, onBack: () -> Unit, subtitle: String?, content: @Composable BoxScope.(top: Dp, source: Modifier) -> Unit)
    /** The room a page leaves under its last row: the phone's tabs and navigation bar, nothing in a window. */
    @Composable fun pageBottom(): Dp
}

/** A closed ```mermaid block: the phone draws it in a web view; what has none says what it is. */
interface UiDiagrams {
    @Composable fun Diagram(source: String)
}
