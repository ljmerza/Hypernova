package com.prudnikweb.hypernova.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SlashLeadTest {
    @Test fun specExamples() {
        assertEquals(0..5, ShortcutCall.nameRange("/model opus"))
        assertEquals(2..5, ShortcutCall.nameRange("  /mod"))
        assertEquals(0..0, ShortcutCall.nameRange("/"))
        assertNull(ShortcutCall.nameRange("/ "))
        assertEquals(0..0, ShortcutCall.nameRange("!ls"))
        assertEquals(2..2, ShortcutCall.nameRange("  ! ls"))
        assertNull(ShortcutCall.nameRange("/Users/me/a.png"))
        assertNull(ShortcutCall.nameRange(""))
        assertNull(ShortcutCall.nameRange("   "))
        assertNull(ShortcutCall.nameRange("hi /model"))
    }

    @Test fun tabOrLineFeedEndsWord() {
        assertEquals(0..5, ShortcutCall.nameRange("/model\topus"))
        assertEquals(0..5, ShortcutCall.nameRange("/model\nopus"))
        assertEquals(1..6, ShortcutCall.nameRange("\n/model\n"))
    }

    @Test fun slashOnlyAtEndAfterSpaces() {
        assertEquals(3..3, ShortcutCall.nameRange("   /"))
        assertNull(ShortcutCall.nameRange("/\t"))
        assertNull(ShortcutCall.nameRange("/\n"))
    }

    @Test fun badWords() {
        assertNull(ShortcutCall.nameRange("/-x"))
        assertNull(ShortcutCall.nameRange("/model, please"))
        assertNull(ShortcutCall.nameRange("/é"))
        assertNull(ShortcutCall.nameRange("x/model"))
    }

    @Test fun bangAlone() {
        assertEquals(0..0, ShortcutCall.nameRange("!"))
        assertEquals(1..1, ShortcutCall.nameRange(" !"))
    }

    @Test fun wholeTextIsName() {
        assertEquals(0..15, ShortcutCall.nameRange("/telegram:access"))
        assertEquals("/telegram:access", "/telegram:access x".substring(ShortcutCall.nameRange("/telegram:access x")!!))
    }
}
