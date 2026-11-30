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
    // (Change 4: tool status and tone `error`, decision `terminal`/`unknown` and `by` `terminal`/`timeout` are
    // still sent as they were, so they are checked in ChatRowsChange4Test instead.)
    @Test fun oldServerWordsAreNoLongerRead() {
        val read = rows(listOf(tool("x-1", "Read", status = "running"))).single() as Post.Call
        assertFalse(read.inFlight)

        val term = rows(listOf(tool("b-1", "Bash", status = "running", ts = 1))).single() as Post.Shell
        assertFalse(term.inFlight)
        assertFalse(term.halted)
        assertEquals(0, term.exitStatus)

        assertEquals(Mood.Plain, (rows(listOf(notice("n-1", "careful", "warn"))).single() as Post.Alert).mood)

        fun approval(decision: String? = null, by: String? = null, kind: String = "call", event: String? = null): Post.Permit {
            val res = if (decision != null || by != null) mapOf("ap-1" to Decided(decision ?: "", by)) else emptyMap()
            return rows(listOf(approvalEvent("e-1", "ap-1", "Bash: ls", event)), mapOf("ap-1" to waiting("ap-1", kind = kind)), res)
                .single() as Post.Permit
        }
        assertEquals(PermitKind.Call, approval(kind = "question").category)
        assertEquals(PermitKind.Call, approval(kind = "plan").category)
        assertEquals(Settlement.Refused, approval(decision = "allow").settled)
        assertEquals(Settlement.Refused, approval(decision = "always").settled)
        assertEquals(Settlement.Refused, approval(event = "allow").settled)
        assertEquals(Settlement.Refused, approval(decision = "timeout").settled)

        val hidden = rows(
            listOf(tool("b-3", "Bash", status = "running", input = mapOf("command" to "make seeds"))),
            mapOf("ap-2" to waiting("ap-2")),
        )
        assertEquals(listOf("b-3", "approval-ap-2"), hidden.map { it.rowId })

        val board = WorkerBoard(
            mapOf("ag-1" to agent("ag-1", "c-1", status = "running")),
            mapOf("wf-1" to workflow("wf-1", "c-2", status = "running")),
        )
        assertTrue(rows(emptyList(), board = board).isEmpty())
    }
}
