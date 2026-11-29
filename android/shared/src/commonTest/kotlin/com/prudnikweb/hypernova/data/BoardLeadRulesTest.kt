package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test

private class RulesHub(override val claude: ClaudeFacts?, override val codex: CodexFacts?) : LinkSmallHub()

class BoardLeadRulesTest {
    private val claudeOn = ClaudeFacts(present = true, release = "2.1")
    private val claudeOff = ClaudeFacts(present = false, release = null)

    private val codexOff = CodexFacts(present = true, isOn = false, linked = false)
    private val codexOn = CodexFacts(present = true, isOn = true, linked = true)
    private val codexMissing = CodexFacts(present = false, isOn = false, linked = false)
    private val codexMissingButEnabled = CodexFacts(present = false, isOn = true, linked = false)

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
        return Row(avail, leads, inUse, avail && inUse, if (leads) EngineKind.CODEX else EngineKind.CLAUDE)
    }

    @Test fun everyCombination() {
        for ((cln, cl) in claudes) for ((cxn, cx) in codexes) {
            val e = expected(cln, cxn)
            val msg = "claude=$cln codex=$cxn"
            assertEquals(msg, e.avail, EngineLead.hasClaude(cl))
            assertEquals(msg, e.leads, EngineLead.codexFirst(cl, cx))
            assertEquals(msg, e.inUse, EngineLead.codexOn(cx))
            assertEquals(msg, e.both, EngineLead.twoEngines(cl, cx))
            assertEquals(msg, e.leading, EngineLead.first(cl, cx))
        }
    }

    @Test fun hubPropertiesMatch() {
        for ((cln, cl) in claudes) for ((cxn, cx) in codexes) {
            val e = expected(cln, cxn)
            val h = RulesHub(cl, cx)
            val msg = "claude=$cln codex=$cxn"
            assertEquals(msg, e.avail, h.hasClaude)
            assertEquals(msg, e.leads, h.codexFirst)
            assertEquals(msg, e.inUse, h.codexOn)
            assertEquals(msg, e.both, h.bothEngines)
            assertEquals(msg, e.leading, h.leadingEngine)
        }
    }

    @Test fun spotChecks() {
        assertEquals(true, EngineLead.hasClaude(null))
        assertEquals(false, EngineLead.hasClaude(claudeOff))
        // Codex leads whatever isOn says.
        assertEquals(true, EngineLead.codexFirst(claudeOff, codexOff))
        assertEquals(EngineKind.CODEX, EngineLead.first(claudeOff, codexOff))
        assertEquals(false, EngineLead.codexFirst(claudeOff, null))
        assertEquals(false, EngineLead.codexFirst(null, codexOn))
        assertEquals(true, EngineLead.twoEngines(null, codexOn))
        assertEquals(false, EngineLead.twoEngines(claudeOff, codexOn))
    }

    @Test fun emptyHub() {
        val h = LinkSmallHub()
        assertEquals(true, h.hasClaude)
        assertEquals(false, h.codexFirst)
        assertEquals(false, h.codexOn)
        assertEquals(false, h.bothEngines)
        assertEquals(EngineKind.CLAUDE, h.leadingEngine)
    }
}
