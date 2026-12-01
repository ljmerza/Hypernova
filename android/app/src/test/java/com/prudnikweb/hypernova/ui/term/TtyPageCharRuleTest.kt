package com.prudnikweb.hypernova.ui.term

import android.view.KeyCharacterMap
import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class TtyPageCharRuleTest {
    private val ctrl = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
    private val alt = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
    private val shift = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON

    /** Presses [keyCode] with [meta], the key giving [char]; also returns the meta state it was asked with. */
    private fun charPress(keyCode: Int, meta: Int, char: Int): Pair<KeyOutcome, Int?> {
        var askedWith: Int? = null
        val out = decideKey(KeyEvent.ACTION_DOWN, keyCode, meta, null) { askedWith = it; char }
        return out to askedWith
    }

    private fun sent(keyCode: Int, meta: Int, char: Int) = charPress(keyCode, meta, char).first

    @Test fun plainLetter() {
        val (out, asked) = charPress(KeyEvent.KEYCODE_A, 0, 'a'.code)
        assertEquals(KeyOutcome.Text("a"), out)
        assertEquals(0, asked)
    }

    @Test fun shiftedLetterKeepsShift() {
        val (out, asked) = charPress(KeyEvent.KEYCODE_A, shift, 'A'.code)
        assertEquals(KeyOutcome.Text("A"), out)
        assertEquals(shift, asked)
    }

    @Test fun ctrlAndAltAreTakenOutWhenAsking() {
        val (_, asked) = charPress(KeyEvent.KEYCODE_C, ctrl or alt or shift or KeyEvent.META_CTRL_RIGHT_ON or
            KeyEvent.META_ALT_RIGHT_ON, 'C'.code)
        assertEquals(shift, asked)
    }

    @Test fun ctrlLowerCaseLetter() {
        assertEquals(KeyOutcome.Text("\u0003"), sent(KeyEvent.KEYCODE_C, ctrl, 'c'.code))
        assertEquals(KeyOutcome.Text("\u0001"), sent(KeyEvent.KEYCODE_A, ctrl, 'a'.code))
    }

    @Test fun ctrlUpperCaseLetter() {
        assertEquals(KeyOutcome.Text("\u0003"), sent(KeyEvent.KEYCODE_C, ctrl or shift, 'C'.code))
        assertEquals(KeyOutcome.Text("\u001a"), sent(KeyEvent.KEYCODE_Z, ctrl or shift, 'Z'.code))
    }

    @Test fun ctrlBracketIsEscape() {
        assertEquals(KeyOutcome.Text("\u001b"), sent(KeyEvent.KEYCODE_LEFT_BRACKET, ctrl, '['.code))
    }

    @Test fun ctrlRangeEdges() {
        assertEquals(KeyOutcome.Text("\u0000"), sent(KeyEvent.KEYCODE_AT, ctrl, '@'.code))
        assertEquals(KeyOutcome.Text("\u001f"), sent(KeyEvent.KEYCODE_UNKNOWN, ctrl, 0x7f))
    }

    @Test fun ctrlOutsideRangeIsSentAsIs() {
        assertEquals(KeyOutcome.Text("1"), sent(KeyEvent.KEYCODE_1, ctrl, '1'.code))
        assertEquals(KeyOutcome.Text("?"), sent(KeyEvent.KEYCODE_SLASH, ctrl, '?'.code))
        assertEquals(KeyOutcome.Text("é"), sent(KeyEvent.KEYCODE_E, ctrl, 'é'.code))
    }

    @Test fun altLetterIsPrefixedWithEscape() {
        assertEquals(KeyOutcome.Text("\u001bx"), sent(KeyEvent.KEYCODE_X, alt, 'x'.code))
    }

    @Test fun ctrlAltLetter() {
        assertEquals(KeyOutcome.Text("\u001b\u0003"), sent(KeyEvent.KEYCODE_C, ctrl or alt, 'c'.code))
    }

    @Test fun codePointAboveBmpMakesTwoChars() {
        val out = sent(KeyEvent.KEYCODE_UNKNOWN, 0, 0x1F600) as KeyOutcome.Text
        assertEquals("😀", out.text)
        assertEquals(2, out.text.length)
    }

    @Test fun combiningAccentFlagIsCleared() {
        val dead = KeyCharacterMap.COMBINING_ACCENT or '`'.code
        assertEquals(KeyOutcome.Text("`"), sent(KeyEvent.KEYCODE_GRAVE, 0, dead))
    }

    @Test fun zeroIsNotHandled() {
        assertEquals(KeyOutcome.Platform, sent(KeyEvent.KEYCODE_F1, 0, 0))
        assertEquals(KeyOutcome.Platform, sent(KeyEvent.KEYCODE_F1, ctrl or alt, 0))
        assertEquals(KeyOutcome.Platform, sent(KeyEvent.KEYCODE_F1, 0, KeyCharacterMap.COMBINING_ACCENT))
    }

    @Test fun charMetaHelper() {
        assertEquals(shift, charMeta(shift or ctrl or alt))
        assertEquals(0, charMeta(KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK))
    }
}
