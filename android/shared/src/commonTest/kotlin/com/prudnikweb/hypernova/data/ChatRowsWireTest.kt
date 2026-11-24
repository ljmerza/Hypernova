package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ChatRowsFixtures.agent
import com.prudnikweb.hypernova.data.ChatRowsFixtures.approvalEvent
import com.prudnikweb.hypernova.data.ChatRowsFixtures.notice
import com.prudnikweb.hypernova.data.ChatRowsFixtures.rows
import com.prudnikweb.hypernova.data.ChatRowsFixtures.tool
import com.prudnikweb.hypernova.data.ChatRowsFixtures.waiting
import com.prudnikweb.hypernova.data.ChatRowsFixtures.workflow
import org.junit.Assert.*
import org.junit.Test

class ChatRowsWireTest {

    // Words from before protocol 2 no longer match anything: each falls to the "any other word" case.
    @Test fun oldServerWordsAreNoLongerRead() {
        val read = rows(listOf(tool("x-1", "Read", status = "running"))).single() as Item.Tool
        assertFalse(read.running)
        val failed = rows(listOf(tool("x-2", "Read", status = "error", output = "boom"))).single() as Item.Tool
        assertFalse(failed.failed)
        assertNull(failed.error)

        val term = rows(listOf(tool("b-1", "Bash", status = "running", ts = 1))).single() as Item.Terminal
        assertFalse(term.running)
        assertFalse(term.stopped)
        assertEquals(0, term.exitCode)
        assertEquals(0, (rows(listOf(tool("b-2", "Bash", status = "error"))).single() as Item.Terminal).exitCode)

        assertEquals(Tone.Info, (rows(listOf(notice("n-1", "careful", "warn"))).single() as Item.Notice).tone)
        assertEquals(Tone.Info, (rows(listOf(notice("n-2", "bad", "error"))).single() as Item.Notice).tone)

        fun approval(decision: String? = null, by: String? = null, kind: String = "call", event: String? = null): Item.Approval {
            val res = if (decision != null || by != null) mapOf("ap-1" to Resolved(decision ?: "", by)) else emptyMap()
            return rows(listOf(approvalEvent("e-1", "ap-1", "Bash: ls", event)), mapOf("ap-1" to waiting("ap-1", kind = kind)), res)
                .single() as Item.Approval
        }
        assertEquals(ApprovalKind.Tool, approval(kind = "question").kind)
        assertEquals(ApprovalKind.Tool, approval(kind = "plan").kind)
        assertEquals(Resolution.Denied, approval(decision = "allow").resolved)
        assertEquals(Resolution.Denied, approval(decision = "always").resolved)
        assertEquals(Resolution.Denied, approval(event = "allow").resolved)
        assertEquals(Resolution.Denied, approval(decision = "timeout").resolved)
        assertEquals(Resolution.Denied, approval(decision = "terminal").resolved)
        assertEquals(Resolution.Denied, approval(decision = "unknown").resolved)
        assertEquals(Resolution.Denied, approval(by = "terminal").resolved)
        assertEquals(Resolution.Denied, approval(by = "timeout").resolved)

        val hidden = rows(
            listOf(tool("b-3", "Bash", status = "running", input = mapOf("command" to "make seeds"))),
            mapOf("ap-2" to waiting("ap-2")),
        )
        assertEquals(listOf("b-3", "approval-ap-2"), hidden.map { it.key })

        val board = AgentBoard(
            mapOf("ag-1" to agent("ag-1", "c-1", status = "running")),
            mapOf("wf-1" to workflow("wf-1", "c-2", status = "running")),
        )
        assertTrue(rows(emptyList(), board = board).isEmpty())
    }
}
