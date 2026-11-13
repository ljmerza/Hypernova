package com.prudnikweb.hypernova.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SlashLeadTest {
    @Test fun specExamples() {
        assertEquals(0..5, CommandRun.lead("/model opus"))
        assertEquals(2..5, CommandRun.lead("  /mod"))
        assertEquals(0..0, CommandRun.lead("/"))
        assertNull(CommandRun.lead("/ "))
        assertEquals(0..0, CommandRun.lead("!ls"))
        assertEquals(2..2, CommandRun.lead("  ! ls"))
        assertNull(CommandRun.lead("/Users/me/a.png"))
        assertNull(CommandRun.lead(""))
        assertNull(CommandRun.lead("   "))
        assertNull(CommandRun.lead("hi /model"))
    }

    @Test fun tabOrLineFeedEndsWord() {
        assertEquals(0..5, CommandRun.lead("/model\topus"))
        assertEquals(0..5, CommandRun.lead("/model\nopus"))
        assertEquals(1..6, CommandRun.lead("\n/model\n"))
    }

    @Test fun slashOnlyAtEndAfterSpaces() {
        assertEquals(3..3, CommandRun.lead("   /"))
        assertNull(CommandRun.lead("/\t"))
        assertNull(CommandRun.lead("/\n"))
    }

    @Test fun badWords() {
        assertNull(CommandRun.lead("/-x"))
        assertNull(CommandRun.lead("/model, please"))
        assertNull(CommandRun.lead("/é"))
        assertNull(CommandRun.lead("x/model"))
    }

    @Test fun bangAlone() {
        assertEquals(0..0, CommandRun.lead("!"))
        assertEquals(1..1, CommandRun.lead(" !"))
    }

    @Test fun wholeTextIsName() {
        assertEquals(0..15, CommandRun.lead("/telegram:access"))
        assertEquals("/telegram:access", "/telegram:access x".substring(CommandRun.lead("/telegram:access x")!!))
    }
}
