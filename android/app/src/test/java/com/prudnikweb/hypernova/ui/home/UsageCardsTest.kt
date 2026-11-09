// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.ClaudeState
import com.prudnikweb.hypernova.data.CodexState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which agents Home's usage pop-up shows, by scenario (ui/home/UsageCards.kt). */
class UsageCardsTest {
    private fun codex(available: Boolean = true, enabled: Boolean = true) = CodexState(available = available, enabled = enabled, connected = true)
    private val claude = ClaudeState(true, "2.1.0")
    private val noClaude = ClaudeState(false, null)

    @Test fun claudeAloneIsClaudesOnly() {
        for (c in listOf(null, codex(enabled = false), codex(available = false, enabled = false))) {
            for (cl in listOf(null, claude)) {
                val u = UsageCards.of(cl, c)
                assertTrue(u.claude)
                assertFalse(u.codex)
            }
        }
    }

    @Test fun bothInUseAreBoth() {
        val u = UsageCards.of(claude, codex())
        assertTrue(u.claude && u.codex)
        // An older Mac (no claude field) with Codex on is the same.
        assertEquals(u, UsageCards.of(null, codex()))
    }

    @Test fun codexAloneIsCodexsAndClaudesGoes() {
        for (c in listOf(codex(), codex(enabled = false))) {
            val u = UsageCards.of(noClaude, c)
            assertFalse(u.claude)
            assertTrue(u.codex)
        }
    }

    @Test fun neitherAgentKeepsClaudes() {
        val u = UsageCards.of(noClaude, null)
        assertTrue(u.claude)
        assertFalse(u.codex)
    }
}
