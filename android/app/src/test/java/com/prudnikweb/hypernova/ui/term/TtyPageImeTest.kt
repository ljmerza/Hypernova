package com.prudnikweb.hypernova.ui.term

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TtyPageImeTest {
    @Test fun inputTypeIsVisiblePasswordWithoutSuggestions() {
        val t = terminalInputType()
        assertEquals(InputType.TYPE_CLASS_TEXT, t and InputType.TYPE_MASK_CLASS)
        assertEquals(InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, t and InputType.TYPE_MASK_VARIATION)
        assertTrue(t and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0)
        assertEquals(0, t and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        assertEquals(0, t and InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE)
    }

    @Test fun imeOptions() {
        val o = terminalImeOptions()
        assertEquals(EditorInfo.IME_ACTION_NONE, o and EditorInfo.IME_MASK_ACTION)
        assertTrue(o and EditorInfo.IME_FLAG_NO_FULLSCREEN != 0)
        assertTrue(o and EditorInfo.IME_FLAG_NO_EXTRACT_UI != 0)
        assertTrue(o and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0)
        assertEquals(0, o and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        assertEquals(
            EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_FULLSCREEN or
                EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_ENTER_ACTION,
            o,
        )
    }
}
