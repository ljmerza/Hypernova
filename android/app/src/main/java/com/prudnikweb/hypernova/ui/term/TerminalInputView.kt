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

/**
 * A web view that takes the keyboard itself instead of leaving it to the page's hidden text box,
 * which drops and repeats letters with Android keyboards. Typed text goes to [onText], arrows to [onKey].
 */
class TerminalInputView(context: Context) : WebView(context) {
    var onText: (String) -> Unit = {}
    var onKey: (TermKey) -> Unit = {}

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_ACTION_NONE or
            EditorInfo.IME_FLAG_NO_ENTER_ACTION
        return TermInputConnection()
    }

    private fun send(text: String) {
        if (text.isNotEmpty()) onText(text)
    }

    private inner class TermInputConnection : BaseInputConnection(this@TerminalInputView, false) {
        private var composing = ""

        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            composing = ""
            send(asTyped(text?.toString() ?: ""))
            return true
        }

        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
            composing = text?.toString() ?: ""
            return true
        }

        override fun finishComposingText(): Boolean {
            val word = composing
            composing = ""
            send(asTyped(word))
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            val n = maxOf(1, beforeLength)
            if (composing.isNotEmpty()) {
                composing = composing.dropLast(n)
            } else {
                send(BACKSPACE.toString().repeat(n))
            }
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean = dispatchKeyEvent(event)

        override fun performEditorAction(actionCode: Int): Boolean {
            send("\r")
            return true
        }
    }

    @Suppress("DEPRECATION")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_BACK || KeyEvent.isModifierKey(code) ||
            code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
        ) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_MULTIPLE) {
            val chars = event.characters
            if (chars != null) {
                send(asTyped(chars))
                return true
            }
        }
        if (event.action != KeyEvent.ACTION_DOWN) return true
        when (code) {
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> send("\r")
            KeyEvent.KEYCODE_DEL -> send(BACKSPACE.toString())
            KeyEvent.KEYCODE_FORWARD_DEL -> send("\u001b[3~")
            KeyEvent.KEYCODE_TAB -> send(if (event.isShiftPressed) "\u001b[Z" else "\t")
            KeyEvent.KEYCODE_ESCAPE -> send("\u001b")
            KeyEvent.KEYCODE_DPAD_UP -> onKey(TermKey.Up)
            KeyEvent.KEYCODE_DPAD_DOWN -> onKey(TermKey.Down)
            KeyEvent.KEYCODE_DPAD_LEFT -> onKey(TermKey.Left)
            KeyEvent.KEYCODE_DPAD_RIGHT -> onKey(TermKey.Right)
            KeyEvent.KEYCODE_MOVE_HOME -> send("\u001b[H")
            KeyEvent.KEYCODE_MOVE_END -> send("\u001b[F")
            KeyEvent.KEYCODE_PAGE_UP -> send("\u001b[5~")
            KeyEvent.KEYCODE_PAGE_DOWN -> send("\u001b[6~")
            else -> {
                val meta = event.metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK).inv()
                val unicode = event.getUnicodeChar(meta) and KeyCharacterMap.COMBINING_ACCENT_MASK
                if (unicode == 0) return super.dispatchKeyEvent(event)
                var text = if (event.isCtrlPressed && unicode in 0x40..0x7f) {
                    (unicode and 0x1f).toChar().toString()
                } else {
                    String(Character.toChars(unicode))
                }
                if (event.isAltPressed) text = "\u001b" + text
                send(text)
            }
        }
        return true
    }

    private companion object {
        const val BACKSPACE = '\u007f'
        fun asTyped(text: String) = text.replace("\r\n", "\r").replace('\n', '\r')
    }
}
