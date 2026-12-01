package com.prudnikweb.hypernova.ui.term

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

@Suppress("DEPRECATION")
class TtyPageUnhandledTest {
    private val modifiers = listOf(
        KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT,
        KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT,
        KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT,
        KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT,
        KeyEvent.KEYCODE_FUNCTION, KeyEvent.KEYCODE_SYM, KeyEvent.KEYCODE_NUM,
    )
    private val actions = listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP, KeyEvent.ACTION_MULTIPLE)

    private fun decide(action: Int, code: Int, chars: String? = null, meta: Int = 0) =
        decideKey(action, code, meta, chars) { fail("character rule reached"); 0 }

    @Test fun backIsNotHandled() {
        for (a in actions) assertEquals(KeyOutcome.Platform, decide(a, KeyEvent.KEYCODE_BACK))
    }

    @Test fun modifiersAreNotHandled() {
        for (code in modifiers) for (a in actions) assertEquals(KeyOutcome.Platform, decide(a, code))
    }

    @Test fun volumeKeysAreNotHandled() {
        for (a in actions) {
            assertEquals(KeyOutcome.Platform, decide(a, KeyEvent.KEYCODE_VOLUME_UP))
            assertEquals(KeyOutcome.Platform, decide(a, KeyEvent.KEYCODE_VOLUME_DOWN))
        }
    }

    @Test fun releasesAreSwallowed() {
        for (code in listOf(KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_F1)) {
            assertEquals(KeyOutcome.Swallowed, decide(KeyEvent.ACTION_UP, code, meta = KeyEvent.META_CTRL_ON))
        }
    }

    @Test fun multipleWithCharactersIsSentAsTyped() {
        assertEquals(KeyOutcome.Text("héllo\rx\r"), decide(KeyEvent.ACTION_MULTIPLE, KeyEvent.KEYCODE_UNKNOWN, "héllo\r\nx\n"))
    }

    @Test fun multipleWithoutCharactersIsSwallowed() {
        assertEquals(KeyOutcome.Swallowed, decide(KeyEvent.ACTION_MULTIPLE, KeyEvent.KEYCODE_A, null))
        assertEquals(KeyOutcome.Swallowed, decide(KeyEvent.ACTION_MULTIPLE, KeyEvent.KEYCODE_UNKNOWN, ""))
    }

    @Test fun unknownActionIsSwallowed() {
        assertEquals(KeyOutcome.Swallowed, decide(99, KeyEvent.KEYCODE_A))
    }

    @Test fun swallowedSendsNothingButIsHandled() {
        val sink = Sink()
        assertEquals(true, sink.keyboard.deliver(decide(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_A)))
        assertEquals(emptyList<String>(), sink.texts)
    }
}
