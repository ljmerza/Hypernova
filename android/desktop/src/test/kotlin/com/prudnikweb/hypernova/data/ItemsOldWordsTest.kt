package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ItemsFixtures.agent
import com.prudnikweb.hypernova.data.ItemsFixtures.approval
import com.prudnikweb.hypernova.data.ItemsFixtures.approvalEvent
import com.prudnikweb.hypernova.data.ItemsFixtures.board
import com.prudnikweb.hypernova.data.ItemsFixtures.build
import com.prudnikweb.hypernova.data.ItemsFixtures.keys
import com.prudnikweb.hypernova.data.ItemsFixtures.notice
import com.prudnikweb.hypernova.data.ItemsFixtures.one
import com.prudnikweb.hypernova.data.ItemsFixtures.tool
import com.prudnikweb.hypernova.data.ItemsFixtures.workflow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Change 1: the server's old words are now unknown words, treated the way an unknown word was before. */
class ItemsOldWordsTest {

    // ---------------------------------------------------------------- tool status

    @Test fun inFlightToolIsRunning() {
        val row = one(tool("t", "Grep", status = "in_flight")) as Item.Tool
        assertTrue(row.running)
        assertFalse(row.failed)
    }

    @Test fun oldRunningToolIsAnUnknownStatus() {
        val old = one(tool("t", "Grep", status = "running"))
        assertEquals(one(tool("t", "Grep", status = "mystery")), old)
        old as Item.Tool
        assertFalse(old.running)
        assertFalse(old.failed)
    }

    @Test fun oldRunningBashIsAnUnknownStatus() {
        val old = one(tool("b", "Bash", input = mapOf("command" to "sleep 9"), status = "running", ts = 10)) as Item.Terminal
        assertEquals(one(tool("b", "Bash", input = mapOf("command" to "sleep 9"), status = "mystery", ts = 10)), old)
        assertFalse(old.running)
        assertFalse(old.stopped)
        assertEquals(0, old.exitCode)
        assertEquals(0L, old.elapsedMs)
    }

    @Test fun oldRunningBashWhileInactiveIsNotStopped() {
        val old = one(tool("b", "Bash", status = "running"), active = false) as Item.Terminal
        assertFalse(old.stopped)
        val now = one(tool("b", "Bash", status = "in_flight"), active = false) as Item.Terminal
        assertTrue(now.stopped)
    }

    @Test fun inFlightBashShowsAClock() {
        val row = one(tool("b", "Bash", status = "in_flight", ts = ItemsFixtures.NOW - 250)) as Item.Terminal
        assertTrue(row.running)
        assertEquals(250L, row.elapsedMs)
        assertEquals(ItemsFixtures.NOW - 250, row.startedAt)
    }

    @Test fun oldDoneToolIsAnUnknownStatus() {
        assertEquals(one(tool("t", "Grep", status = "mystery")), one(tool("t", "Grep", status = "done")))
        assertEquals(one(tool("b", "Bash", status = "mystery")), one(tool("b", "Bash", status = "done")))
    }

    @Test fun oldRunningToolIsNotHiddenByAWaitingApproval() {
        val approvals = mapOf("p1" to approval("p1", input = mapOf("command" to "make")))
        val old = listOf(tool("t1", "Bash", input = mapOf("command" to "make"), status = "running"))
        assertEquals(listOf("t1", "approval-p1"), keys(build(old, approvals = approvals)))
        val now = listOf(tool("t1", "Bash", input = mapOf("command" to "make"), status = "in_flight"))
        assertEquals(listOf("approval-p1"), keys(build(now, approvals = approvals)))
    }

    @Test fun oldRunningBashIsCachedLikeAnyFinishedRow() {
        val cache = Items.Cache()
        val ev = tool("b", "Bash", status = "running", ts = 5)
        val first = build(listOf(ev), cache = cache, now = 100).single()
        val second = build(listOf(ev), cache = cache, now = 900).single()
        assertSame(first, second)
    }

    // ---------------------------------------------------------------- notice tone and blocker

    @Test fun newTones() {
        assertEquals(Tone.Warn, (one(notice("n", tone = "alert")) as Item.Notice).tone)
        assertEquals(Tone.Info, (one(notice("n", tone = "plain")) as Item.Notice).tone)
        assertEquals(Tone.Error, (one(notice("n", tone = "broke")) as Item.Notice).tone)
    }

    @Test fun oldTonesAreUnknownTones() {
        assertEquals(Tone.Info, (one(notice("n", tone = "warn")) as Item.Notice).tone)
        assertEquals(Tone.Info, (one(notice("n", tone = "info")) as Item.Notice).tone)
        assertEquals(one(notice("n", tone = "mystery")), one(notice("n", tone = "warn")))
    }

    @Test fun oldToneInFoldedCommandOutput() {
        val rows = build(listOf(WEvent.User("u", 0, "/x"), notice("n1", "out", "warn", command = "u"), notice("n2", "bad", "alert", command = "u")))
        val user = rows.single() as Item.User
        assertEquals(listOf(Tone.Info, Tone.Warn), user.output.map { it.tone })
    }

    @Test fun blockerPassesThrough() {
        assertEquals("cap_hit", (one(notice("n", tone = "alert", blocker = "cap_hit")) as Item.Notice).blocker)
    }

    // ---------------------------------------------------------------- approval decisions

    private val toolApproval = approval("p1")
    private val planApproval = approval("p1", kind = "proposal", toolName = "ExitPlanMode", summary = "Plan", input = emptyMap())

    private fun decided(eventWord: String? = null, server: Resolved? = null, a: Boolean = true, plan: Boolean = false): Resolution? {
        val approvals = if (a) mapOf("p1" to if (plan) planApproval else toolApproval) else emptyMap()
        val rows = build(
            listOf(approvalEvent("e", "p1", resolution = eventWord)),
            approvals = approvals,
            resolved = if (server != null) mapOf("p1" to server) else emptyMap(),
        )
        return (rows.single() as Item.Approval).resolved
    }

    @Test fun newDecisions() {
        assertEquals(Resolution.Allowed, decided("grant"))
        assertEquals(Resolution.Denied, decided("refuse"))
        assertEquals(Resolution.TimedOut, decided("timed_out"))
        assertEquals(Resolution.PlanApproved, decided("grant", plan = true))
        assertEquals(Resolution.KeptPlanning, decided("refuse", plan = true))
        assertEquals(Resolution.Allowed, decided(server = Resolved("grant", "handset")))
        assertEquals(Resolution.TimedOut, decided(server = Resolved("timed_out", null)))
    }

    @Test fun oldAllowIsAnUnknownDecision() {
        assertEquals(Resolution.Denied, decided("allow"))
        assertEquals(Resolution.KeptPlanning, decided("allow", plan = true))
        assertEquals(Resolution.Denied, decided(server = Resolved("allow", null)))
        assertEquals(decided("mystery"), decided("allow", a = false))
    }

    @Test fun oldTimeoutIsAnUnknownDecision() {
        assertEquals(Resolution.Denied, decided("timeout"))
        assertEquals(Resolution.KeptPlanning, decided("timeout", plan = true))
        assertEquals(Resolution.Denied, decided(server = Resolved("timeout", null)))
    }

    @Test fun oldDenyIsAnUnknownDecision() {
        assertEquals(decided("mystery"), decided("deny"))
        assertEquals(decided("mystery", plan = true), decided("deny", plan = true))
    }

    // ---------------------------------------------------------------- agents and workflows

    @Test fun inFlightOrphansShow() {
        val b = board(listOf(agent("a1", toolUseId = "x", status = "in_flight")), listOf(workflow("w1", status = "in_flight")))
        assertEquals(listOf("agent:a1", "workflow:w1"), keys(build(emptyList(), board = b)))
    }

    @Test fun oldRunningOrphansAreNotRunning() {
        val b = board(listOf(agent("a1", toolUseId = "x", status = "running")), listOf(workflow("w1", status = "running")))
        assertEquals(emptyList(), keys(build(emptyList(), board = b)))
    }

    @Test fun newEndedStatusesAreNotRunning() {
        for (word in listOf("finished", "halted", "broke")) {
            val b = board(listOf(agent("a1", toolUseId = "x", status = word)), listOf(workflow("w1", status = word)))
            assertEquals(emptyList(), keys(build(emptyList(), board = b)), word)
        }
    }

    // ---------------------------------------------------------------- event kinds

    @Test fun oldKindsAreUnknownEvents() {
        for (kind in listOf("tool", "thinking", "notice", "result", "approval")) {
            val row = one(WEvent.Unknown("u", 0, kind, "said $kind"))
            assertEquals(Item.Notice("u", "said $kind", Tone.Info), row, kind)
            assertEquals(emptyList(), build(listOf(WEvent.Unknown("u", 0, kind, " "))), kind)
        }
    }
}
