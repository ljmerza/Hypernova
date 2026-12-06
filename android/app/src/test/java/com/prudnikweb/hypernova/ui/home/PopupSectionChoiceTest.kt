package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.ClaudeFacts
import com.prudnikweb.hypernova.data.CodexFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Which agents' sections Home's usage pop-up holds.
class PopupSectionChoiceTest {

    private val claudeInstalled = ClaudeFacts(present = true, release = "8.14.2")
    private val claudeMissing = ClaudeFacts(present = false, release = null)

    private val codexInUse = CodexFacts(present = true, isOn = true, linked = true)
    private val codexIdle = CodexFacts(present = true, isOn = false, linked = true)
    private val codexAbsent = CodexFacts(present = false, isOn = false, linked = false)

    private fun assertSections(cards: AllowanceCards, claude: Boolean, codex: Boolean, case: String) {
        assertEquals("$case: Claude Code section", claude, cards.claude)
        assertEquals("$case: Codex section", codex, cards.codex)
    }

    @Test
    fun claudeInstalledOrUnreportedWithCodexNotInUseShowsClaudeOnly() {
        val claudes = listOf("installed" to claudeInstalled, "unreported" to null)
        val codexes = listOf("unreported" to null, "installed, idle" to codexIdle, "not installed" to codexAbsent)
        for ((claudeName, claude) in claudes) {
            for ((codexName, codex) in codexes) {
                val case = "Claude $claudeName, Codex $codexName"
                assertSections(AllowanceCards.choose(claude, codex), claude = true, codex = false, case = case)
            }
        }
    }

    @Test
    fun claudeInstalledWithCodexInUseShowsBoth() {
        val cards = AllowanceCards.choose(claudeInstalled, codexInUse)
        assertTrue(cards.claude)
        assertTrue(cards.codex)
    }

    @Test
    fun claudeUnreportedWithCodexInUseEqualsClaudeInstalled() {
        assertEquals(
            AllowanceCards.choose(claudeInstalled, codexInUse),
            AllowanceCards.choose(null, codexInUse),
        )
    }

    @Test
    fun claudeMissingWithCodexInUseShowsCodexOnly() {
        assertSections(AllowanceCards.choose(claudeMissing, codexInUse), claude = false, codex = true, case = "in use")
    }

    @Test
    fun claudeMissingWithCodexNotInUseShowsCodexOnly() {
        assertSections(AllowanceCards.choose(claudeMissing, codexIdle), claude = false, codex = true, case = "idle")
        assertSections(AllowanceCards.choose(claudeMissing, codexAbsent), claude = false, codex = true, case = "absent")
    }

    @Test
    fun claudeMissingWithNothingAboutCodexStillShowsClaude() {
        val cards = AllowanceCards.choose(claudeMissing, null)
        assertTrue(cards.claude)
        assertFalse(cards.codex)
    }
}
