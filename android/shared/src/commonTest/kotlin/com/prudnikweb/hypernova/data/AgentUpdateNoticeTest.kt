package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A newer agent the server found (the snapshot's `claude.update` and `codex.update`), and the Settings tab's dot from it. */
class AgentUpdateNoticeTest {
    private val notice = AgentUpdateNotice("2.1.320", canUpdate = true)

    @Test fun anOlderServerSaysNothingAndNullIsNone() {
        assertNull(ClaudeState.parse(JSONObject("""{"available":true,"version":"2.1.316"}"""))!!.update)
        assertNull(ClaudeState.parse(JSONObject("""{"available":true,"version":"2.1.316","update":null}"""))!!.update)
        assertNull(CodexWire.state(JSONObject("""{"available":true,"enabled":true,"connected":true,"version":"0.164.0"}"""))!!.update)
        assertNull(AgentUpdateNotice.wire(JSONObject("""{"latest":"","canUpdate":true}""")))
    }

    @Test fun eachFieldIsRead() {
        val c = ClaudeState.parse(JSONObject("""{"available":true,"update":{"latest":"2.1.320","canUpdate":false,"command":"brew upgrade claude-code","updating":false}}"""))!!
        assertEquals(AgentUpdateNotice("2.1.320", canUpdate = false, command = "brew upgrade claude-code"), c.update)
        val x = CodexWire.state(JSONObject("""{"available":true,"enabled":true,"connected":true,"update":{"latest":"0.166.0","canUpdate":true,"command":null,"updating":true}}"""))!!
        assertEquals(AgentUpdateNotice("0.166.0", canUpdate = true, command = null, updating = true), x.update)
    }

    @Test fun theDotIsForAnyAgentWithANewerVersion() {
        assertFalse(AgentUpdates.waiting(null, null))
        assertFalse(AgentUpdates.waiting(ClaudeState(true, "2.1.316"), CodexState(true, true, true)))
        assertTrue(AgentUpdates.waiting(ClaudeState(true, "2.1.316", update = notice), null))
        assertTrue(AgentUpdates.waiting(null, CodexState(true, false, false, update = AgentUpdateNotice("0.166.0", canUpdate = false))))
        assertTrue("one that can't update from here is still news", AgentUpdates.waiting(ClaudeState(true, "2.1.316", update = notice.copy(canUpdate = false, command = "brew upgrade claude-code")), null))
    }

    @Test fun aClaudeCodeThatIsntInstalledHasNoDot() {
        assertFalse(AgentUpdates.waiting(ClaudeState(false, null, update = notice), null))
    }
}
