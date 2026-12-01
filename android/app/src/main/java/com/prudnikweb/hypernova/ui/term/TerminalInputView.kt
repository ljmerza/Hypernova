package com.prudnikweb.hypernova.ui.term

import android.content.Context
import android.text.InputType
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.WebView
import com.prudnikweb.hypernova.data.term.TermKey

class TerminalInputView(context: Context) : WebView(context) {
    var onText: (String) -> Unit = {}
    var onKey: (TermKey) -> Unit = {}

    private val keyboard = TerminalKeyboard({ onText(it) }, { onKey(it) })

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = terminalInputType()
        outAttrs.imeOptions = terminalImeOptions()
        return Connection()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        @Suppress("DEPRECATION")
        val outcome = decideKey(event.action, event.keyCode, event.metaState, event.characters) {
            event.getUnicodeChar(it)
        }
        return if (outcome == KeyOutcome.Platform) super.dispatchKeyEvent(event) else keyboard.deliver(outcome)
    }

    private inner class Connection : BaseInputConnection(this@TerminalInputView, false) {
        override fun commitText(text: CharSequence?, newCursorPosition: Int) = keyboard.commitText(text)
        override fun setComposingText(text: CharSequence?, newCursorPosition: Int) = keyboard.setComposingText(text)
        override fun finishComposingText() = keyboard.finishComposingText()
        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) =
            keyboard.deleteSurroundingText(beforeLength, afterLength)
        override fun sendKeyEvent(event: KeyEvent): Boolean = dispatchKeyEvent(event)
        override fun performEditorAction(actionCode: Int) = keyboard.performEditorAction()
    }
}

internal fun terminalInputType(): Int =
    InputType.TYPE_CLASS_TEXT or
        InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
        InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

internal fun terminalImeOptions(): Int =
    EditorInfo.IME_ACTION_NONE or
        EditorInfo.IME_FLAG_NO_FULLSCREEN or
        EditorInfo.IME_FLAG_NO_EXTRACT_UI or
        EditorInfo.IME_FLAG_NO_ENTER_ACTION

/** Newlines in typed text become the carriage return a terminal's Enter sends. */
internal fun asTyped(text: String): String = text.replace("\r\n", "\r").replace('\n', '\r')

private const val ESC = "\u001b"
private const val DEL = "\u007f"

/** What one key event amounts to. */
internal sealed interface KeyOutcome {
    /** Not ours: let the platform's own handling run. */
    data object Platform : KeyOutcome
    /** Handled, nothing to send. */
    data object Swallowed : KeyOutcome
    data class Text(val text: String) : KeyOutcome
    data class Arrow(val key: TermKey) : KeyOutcome
}

// Android's own set of modifier key codes (KeyEvent.isModifierKey), kept here so tests need no Android.
private val modifierKeys = setOf(
    KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT,
    KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT,
    KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT,
    KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT,
    KeyEvent.KEYCODE_SYM, KeyEvent.KEYCODE_NUM, KeyEvent.KEYCODE_FUNCTION,
)

private fun isPlatformKey(keyCode: Int) =
    keyCode == KeyEvent.KEYCODE_BACK ||
        keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
        keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
        keyCode in modifierKeys

/** The meta state to ask for a key's character with: Ctrl and Alt removed. */
internal fun charMeta(metaState: Int): Int =
    metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK).inv()

/**
 * Decides a key event. [unicodeChar] stands for KeyEvent.getUnicodeChar(metaState) and is
 * only called for a press that falls through to the character rule.
 */
internal fun decideKey(
    action: Int,
    keyCode: Int,
    metaState: Int,
    characters: String?,
    unicodeChar: (metaState: Int) -> Int,
): KeyOutcome {
    if (isPlatformKey(keyCode)) return KeyOutcome.Platform
    @Suppress("DEPRECATION")
    if (action == KeyEvent.ACTION_MULTIPLE && !characters.isNullOrEmpty()) {
        return KeyOutcome.Text(asTyped(characters))
    }
    if (action != KeyEvent.ACTION_DOWN) return KeyOutcome.Swallowed

    val shift = metaState and KeyEvent.META_SHIFT_ON != 0
    return when (keyCode) {
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> KeyOutcome.Text("\r")
        KeyEvent.KEYCODE_DEL -> KeyOutcome.Text(DEL)
        KeyEvent.KEYCODE_FORWARD_DEL -> KeyOutcome.Text("$ESC[3~")
        KeyEvent.KEYCODE_TAB -> KeyOutcome.Text(if (shift) "$ESC[Z" else "\t")
        KeyEvent.KEYCODE_ESCAPE -> KeyOutcome.Text(ESC)
        KeyEvent.KEYCODE_DPAD_UP -> KeyOutcome.Arrow(TermKey.Up)
        KeyEvent.KEYCODE_DPAD_DOWN -> KeyOutcome.Arrow(TermKey.Down)
        KeyEvent.KEYCODE_DPAD_LEFT -> KeyOutcome.Arrow(TermKey.Left)
        KeyEvent.KEYCODE_DPAD_RIGHT -> KeyOutcome.Arrow(TermKey.Right)
        KeyEvent.KEYCODE_MOVE_HOME -> KeyOutcome.Text("$ESC[H")
        KeyEvent.KEYCODE_MOVE_END -> KeyOutcome.Text("$ESC[F")
        KeyEvent.KEYCODE_PAGE_UP -> KeyOutcome.Text("$ESC[5~")
        KeyEvent.KEYCODE_PAGE_DOWN -> KeyOutcome.Text("$ESC[6~")
        else -> characterOutcome(metaState, unicodeChar)
    }
}

private fun characterOutcome(metaState: Int, unicodeChar: (Int) -> Int): KeyOutcome {
    val c = unicodeChar(charMeta(metaState)) and KeyCharacterMap.COMBINING_ACCENT.inv()
    // 0 means no character; anything past the last code point can't be a character either.
    if (c == 0 || c > 0x10FFFF) return KeyOutcome.Platform
    val ctrl = metaState and KeyEvent.META_CTRL_ON != 0
    val alt = metaState and KeyEvent.META_ALT_ON != 0
    val text = if (ctrl && c in 0x40..0x7f) {
        (c and 0x1f).toChar().toString()
    } else {
        StringBuilder().appendCodePoint(c).toString()
    }
    return KeyOutcome.Text(if (alt) ESC + text else text)
}

/**
 * The keyboard's state and what it sends. Holds the word an input method is still composing,
 * and never passes an empty string to [sendText].
 */
internal class TerminalKeyboard(
    private val sendText: (String) -> Unit,
    private val sendKey: (TermKey) -> Unit,
) {
    var composing: String = ""
        private set

    private fun send(text: String) {
        if (text.isNotEmpty()) sendText(text)
    }

    fun commitText(text: CharSequence?): Boolean {
        composing = ""
        send(asTyped(text?.toString().orEmpty()))
        return true
    }

    fun setComposingText(text: CharSequence?): Boolean {
        composing = text?.toString().orEmpty()
        return true
    }

    fun finishComposingText(): Boolean {
        val word = composing
        composing = ""
        send(asTyped(word))
        return true
    }

    @Suppress("UNUSED_PARAMETER")
    fun deleteSurroundingText(before: Int, after: Int): Boolean {
        val n = if (before < 1) 1 else before
        if (composing.isNotEmpty()) {
            composing = composing.dropLast(n)
        } else {
            send(DEL.repeat(n))
        }
        return true
    }

    fun performEditorAction(): Boolean {
        send("\r")
        return true
    }

    /** Acts on a decided key event; false only for [KeyOutcome.Platform], which the caller handles. */
    fun deliver(outcome: KeyOutcome): Boolean = when (outcome) {
        KeyOutcome.Platform -> false
        KeyOutcome.Swallowed -> true
        is KeyOutcome.Text -> { send(outcome.text); true }
        is KeyOutcome.Arrow -> { sendKey(outcome.key); true }
    }
}
