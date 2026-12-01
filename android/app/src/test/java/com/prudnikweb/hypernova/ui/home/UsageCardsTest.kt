package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.ClaudeFacts
import com.prudnikweb.hypernova.data.CodexFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which agents Home's usage pop-up shows, by scenario (ui/home/UsageCards.kt). */
class AllowanceCardsTest {
    private fun codex(available: Boolean = true, enabled: Boolean = true) = CodexFacts(present = available, isOn = enabled, linked = true)
    private val claude = ClaudeFacts(true, "2.1.0")
    private val noClaude = ClaudeFacts(false, null)

    @Test fun claudeAloneIsClaudesOnly() {
        for (c in listOf(null, codex(enabled = false), codex(available = false, enabled = false))) {
            for (cl in listOf(null, claude)) {
                val u = AllowanceCards.choose(cl, c)
                assertTrue(u.claude)
                assertFalse(u.codex)
            }
        }
    }

    @Test fun bothInUseAreBoth() {
        val u = AllowanceCards.choose(claude, codex())
        assertTrue(u.claude && u.codex)
        // An older Mac (no claude field) with Codex on is the same.
        assertEquals(u, AllowanceCards.choose(null, codex()))
    }

    @Test fun codexAloneIsCodexsAndClaudesGoes() {
        for (c in listOf(codex(), codex(enabled = false))) {
            val u = AllowanceCards.choose(noClaude, c)
            assertFalse(u.claude)
            assertTrue(u.codex)
        }
    }

    @Test fun neitherAgentKeepsClaudes() {
        val u = AllowanceCards.choose(noClaude, null)
        assertTrue(u.claude)
        assertFalse(u.codex)
    }
}
