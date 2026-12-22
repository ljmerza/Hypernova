package io.github.ljmerza.nebrio.ui.home

import io.github.ljmerza.nebrio.data.Allowance
import io.github.ljmerza.nebrio.data.ClaudeFacts
import io.github.ljmerza.nebrio.data.CodexFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the server has said something about usage (AllowanceCards.kt, AllUsage.said): the desktop's mark and box wait for it. */
class UsageSaidTest {
    private val claude = ClaudeFacts(true, "2.1.0")
    private val noClaude = ClaudeFacts(false, null)
    private val codexOn = CodexFacts(present = true, isOn = true, linked = true)
    private val codexOff = CodexFacts(present = true, isOn = false, linked = true)

    /** What a hub has before any numbers: none heard, and stand-in resets. */
    private val nothing = Allowance(0f, 0f, 1L, 1L, heard = false)
    private val heard = Allowance(0.3f, 0.6f, 1L, 1L, heard = true)
    private val dated = nothing.copy(old = true)

    @Test fun nothingHeardIsNothingSaid() {
        assertFalse(AllUsage.said(nothing, claude, null))
        assertFalse(AllUsage.said(nothing, null, null))
        assertFalse(AllUsage.said(nothing, claude, codexOff))
    }

    @Test fun claudesNumbersAreSaidOnceHeardAndDatedOnesToo() {
        assertTrue(AllUsage.said(heard, claude, null))
        assertTrue(AllUsage.said(dated, claude, null))
    }

    @Test fun codexsStateIsSaidWhereItsSectionShows() {
        // In use, so its section shows, with or without numbers: it says one line (signed out, none yet).
        assertTrue(AllUsage.said(nothing, claude, codexOn))
        // Claude Code isn't here: Codex's shows whenever Codex is, and Claude's section is none then, so numbers it heard are no part of it.
        assertTrue(AllUsage.said(nothing, noClaude, codexOff))
        assertTrue(AllUsage.said(heard, noClaude, codexOff))
        // Neither: the phone's pop-up keeps Claude's section (AllowanceCards.choose), so what it heard is said.
        assertTrue(AllUsage.said(heard, noClaude, null))
        assertFalse(AllUsage.said(nothing, noClaude, null))
    }

    @Test fun theSectionsTheMarkAndTheBoxShowAreThePhonesSections() {
        val one = AllUsage.of("hub", claude, codexOn)
        assertEquals(listOf(UsageAgent.Claude, UsageAgent.Codex), one.map { it.agent })
        assertTrue("a linked server isn't named: its sections are the phone's one-computer ones", one.all { it.name == null && !it.offline })
        val off = AllUsage.of("hub", claude, codexOn, server = "s", name = "vega", live = false)
        assertTrue(off.all { it.name == "vega" && it.offline })
    }
}
