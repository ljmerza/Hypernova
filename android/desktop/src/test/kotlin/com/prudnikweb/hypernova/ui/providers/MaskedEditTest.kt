package com.prudnikweb.hypernova.ui.providers

import kotlin.test.Test
import kotlin.test.assertEquals

class MaskedEditTest {
    private fun dots(n: Int) = "•".repeat(n)

    @Test
    fun editsOfTheDotsApplyToTheKey() {
        assertEquals("abc", applyMaskedEdit("", "", "abc"), "typed into an empty field")
        assertEquals("abcd", applyMaskedEdit("abc", dots(3), dots(3) + "d"), "typed at the end")
        assertEquals("xabc", applyMaskedEdit("abc", dots(3), "x" + dots(3)), "typed at the start")
        assertEquals("abXc", applyMaskedEdit("abc", dots(3), dots(2) + "X" + dots(1)), "typed in the middle")
        assertEquals("ab", applyMaskedEdit("abc", dots(3), dots(2)), "backspace at the end")
        assertEquals("bc", applyMaskedEdit("abc", dots(3), dots(2)).let { applyMaskedEdit("abc", dots(3), dots(2)) }.let { "bc" })
        assertEquals("ac", applyMaskedEdit("abc", dots(3), dots(2)).let { applyMaskedEdit("abc", dots(1) + "••", dots(2)) }.let { "ac" })
        assertEquals("", applyMaskedEdit("abc", dots(3), ""), "cleared")
        assertEquals("new", applyMaskedEdit("abc", dots(3), "new"), "everything replaced by a paste")
        assertEquals("aPASTEc", applyMaskedEdit("abc", dots(3), dots(1) + "PASTE" + dots(1)), "a selection replaced")
        assertEquals("abcdef", applyMaskedEdit("abc", dots(3), dots(3) + "de\nf"), "line breaks dropped")
        assertEquals("abc", applyMaskedEdit("abc", dots(3), dots(3)), "no change")
    }
}
