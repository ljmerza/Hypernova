package com.prudnikweb.hypernova.ui.term

import android.view.KeyEvent
import com.prudnikweb.hypernova.data.term.TermKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Runs [decideKey] for a key press that must not reach the character rule. */
internal fun press(keyCode: Int, meta: Int = 0): KeyOutcome =
    decideKey(KeyEvent.ACTION_DOWN, keyCode, meta, null) { fail("character rule reached"); 0 }

class TtyPageKeyTableTest {
    private val esc = "\u001b"

    private fun text(s: String) = KeyOutcome.Text(s)

    @Test fun enter() {
        assertEquals(text("\r"), press(KeyEvent.KEYCODE_ENTER))
        assertEquals(text("\r"), press(KeyEvent.KEYCODE_NUMPAD_ENTER))
    }

    @Test fun deleteAndForwardDelete() {
        assertEquals(text("\u007f"), press(KeyEvent.KEYCODE_DEL))
        assertEquals(text("$esc[3~"), press(KeyEvent.KEYCODE_FORWARD_DEL))
    }

    @Test fun tabAndShiftTab() {
        assertEquals(text("\t"), press(KeyEvent.KEYCODE_TAB))
        assertEquals(text("$esc[Z"), press(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON))
        assertEquals(text("$esc[Z"), press(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON))
    }

    @Test fun escape() = assertEquals(text(esc), press(KeyEvent.KEYCODE_ESCAPE))

    @Test fun arrowsGoToOnKey() {
        assertEquals(KeyOutcome.Arrow(TermKey.Up), press(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(KeyOutcome.Arrow(TermKey.Down), press(KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(KeyOutcome.Arrow(TermKey.Left), press(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(KeyOutcome.Arrow(TermKey.Right), press(KeyEvent.KEYCODE_DPAD_RIGHT))
    }

    @Test fun arrowsSendNoText() {
        val sink = Sink()
        for (code in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) {
            assertTrue(sink.keyboard.deliver(press(code)))
        }
        assertTrue(sink.texts.isEmpty())
        assertEquals(listOf(TermKey.Up, TermKey.Down, TermKey.Left, TermKey.Right), sink.keys)
    }

    @Test fun homeEndPages() {
        assertEquals(text("$esc[H"), press(KeyEvent.KEYCODE_MOVE_HOME))
        assertEquals(text("$esc[F"), press(KeyEvent.KEYCODE_MOVE_END))
        assertEquals(text("$esc[5~"), press(KeyEvent.KEYCODE_PAGE_UP))
        assertEquals(text("$esc[6~"), press(KeyEvent.KEYCODE_PAGE_DOWN))
    }

    @Test fun tableKeysIgnoreCtrlAndAlt() {
        val meta = KeyEvent.META_CTRL_ON or KeyEvent.META_ALT_ON
        assertEquals(text("\r"), press(KeyEvent.KEYCODE_ENTER, meta))
        assertEquals(text("\t"), press(KeyEvent.KEYCODE_TAB, meta))
    }

    @Test fun everyTablePressIsHandled() {
        val sink = Sink()
        for (code in listOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DEL,
                KeyEvent.KEYCODE_FORWARD_DEL, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_ESCAPE,
                KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END, KeyEvent.KEYCODE_PAGE_UP,
                KeyEvent.KEYCODE_PAGE_DOWN)) {
            assertTrue(sink.keyboard.deliver(press(code)))
        }
        assertEquals(10, sink.texts.size)
    }
}
