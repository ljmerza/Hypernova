package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test

private class RulesHub(override val claude: ClaudeState?, override val codex: CodexState?) : LinkSmallHub()

class BoardLeadRulesTest {
    private val claudeOn = ClaudeState(available = true, version = "2.1")
    private val claudeOff = ClaudeState(available = false, version = null)

    private val codexOff = CodexState(available = true, enabled = false, connected = false)
    private val codexOn = CodexState(available = true, enabled = true, connected = true)
    private val codexMissing = CodexState(available = false, enabled = false, connected = false)
    private val codexMissingButEnabled = CodexState(available = false, enabled = true, connected = false)

    private val claudes = listOf("null" to null, "on" to claudeOn, "off" to claudeOff)
    private val codexes = listOf(
        "absent" to null, "off" to codexOff, "on" to codexOn, "missing" to codexMissing,
        "missingEnabled" to codexMissingButEnabled,
    )

    private data class Row(val avail: Boolean, val leads: Boolean, val inUse: Boolean, val both: Boolean, val leading: String)

    private fun expected(cl: String, cx: String): Row {
        val avail = cl != "off"
        val codexAvailable = cx == "off" || cx == "on"
        val inUse = cx == "on" || cx == "missingEnabled"
        val leads = !avail && codexAvailable
        return Row(avail, leads, inUse, avail && inUse, if (leads) AgentKind.CODEX else AgentKind.CLAUDE)
    }

    @Test fun everyCombination() {
        for ((cln, cl) in claudes) for ((cxn, cx) in codexes) {
            val e = expected(cln, cxn)
            val msg = "claude=$cln codex=$cxn"
            assertEquals(msg, e.avail, AgentLead.claudeAvailable(cl))
            assertEquals(msg, e.leads, AgentLead.codexLeads(cl, cx))
            assertEquals(msg, e.inUse, AgentLead.codexInUse(cx))
            assertEquals(msg, e.both, AgentLead.both(cl, cx))
            assertEquals(msg, e.leading, AgentLead.leading(cl, cx))
        }
    }

    @Test fun hubPropertiesMatch() {
        for ((cln, cl) in claudes) for ((cxn, cx) in codexes) {
            val e = expected(cln, cxn)
            val h = RulesHub(cl, cx)
            val msg = "claude=$cln codex=$cxn"
            assertEquals(msg, e.avail, h.claudeAvailable)
            assertEquals(msg, e.leads, h.codexLeads)
            assertEquals(msg, e.inUse, h.codexInUse)
            assertEquals(msg, e.both, h.bothAgents)
            assertEquals(msg, e.leading, h.leadingAgent)
        }
    }

    @Test fun spotChecks() {
        assertEquals(true, AgentLead.claudeAvailable(null))
        assertEquals(false, AgentLead.claudeAvailable(claudeOff))
        // Codex leads whatever enabled says.
        assertEquals(true, AgentLead.codexLeads(claudeOff, codexOff))
        assertEquals(AgentKind.CODEX, AgentLead.leading(claudeOff, codexOff))
        assertEquals(false, AgentLead.codexLeads(claudeOff, null))
        assertEquals(false, AgentLead.codexLeads(null, codexOn))
        assertEquals(true, AgentLead.both(null, codexOn))
        assertEquals(false, AgentLead.both(claudeOff, codexOn))
    }

    @Test fun emptyHub() {
        val h = LinkSmallHub()
        assertEquals(true, h.claudeAvailable)
        assertEquals(false, h.codexLeads)
        assertEquals(false, h.codexInUse)
        assertEquals(false, h.bothAgents)
        assertEquals(AgentKind.CLAUDE, h.leadingAgent)
    }
}
