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
        val row = one(tool("t", "Grep", status = "in_flight")) as Post.Call
        assertTrue(row.inFlight)
        assertFalse(row.broke)
    }

    @Test fun oldRunningToolIsAnUnknownStatus() {
        val old = one(tool("t", "Grep", status = "running"))
        assertEquals(one(tool("t", "Grep", status = "mystery")), old)
        old as Post.Call
        assertFalse(old.inFlight)
        assertFalse(old.broke)
    }

    @Test fun oldRunningBashIsAnUnknownStatus() {
        val old = one(tool("b", "Bash", input = mapOf("command" to "sleep 9"), status = "running", ts = 10)) as Post.Shell
        assertEquals(one(tool("b", "Bash", input = mapOf("command" to "sleep 9"), status = "mystery", ts = 10)), old)
        assertFalse(old.inFlight)
        assertFalse(old.halted)
        assertEquals(0, old.exitStatus)
        assertEquals(0L, old.tookMs)
    }

    @Test fun oldRunningBashWhileInactiveIsNotStopped() {
        val old = one(tool("b", "Bash", status = "running"), active = false) as Post.Shell
        assertFalse(old.halted)
        val now = one(tool("b", "Bash", status = "in_flight"), active = false) as Post.Shell
        assertTrue(now.halted)
    }

    @Test fun inFlightBashShowsAClock() {
        val row = one(tool("b", "Bash", status = "in_flight", ts = ItemsFixtures.NOW - 250)) as Post.Shell
        assertTrue(row.inFlight)
        assertEquals(250L, row.tookMs)
        assertEquals(ItemsFixtures.NOW - 250, row.launchTime)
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
        val cache = Posts.Memo()
        val ev = tool("b", "Bash", status = "running", ts = 5)
        val first = build(listOf(ev), cache = cache, now = 100).single()
        val second = build(listOf(ev), cache = cache, now = 900).single()
        assertSame(first, second)
    }

    // ---------------------------------------------------------------- notice tone and blocker

    @Test fun newTones() {
        assertEquals(Mood.Alert, (one(notice("n", tone = "alert")) as Post.Alert).mood)
        assertEquals(Mood.Plain, (one(notice("n", tone = "plain")) as Post.Alert).mood)
        assertEquals(Mood.Broke, (one(notice("n", tone = "broke")) as Post.Alert).mood)
    }

    @Test fun oldTonesAreUnknownTones() {
        assertEquals(Mood.Plain, (one(notice("n", tone = "warn")) as Post.Alert).mood)
        assertEquals(Mood.Plain, (one(notice("n", tone = "info")) as Post.Alert).mood)
        assertEquals(one(notice("n", tone = "mystery")), one(notice("n", tone = "warn")))
    }

    @Test fun oldToneInFoldedCommandOutput() {
        val rows = build(listOf(PostRecord.Mine("u", 0, "/x"), notice("n1", "out", "warn", command = "u"), notice("n2", "bad", "alert", command = "u")))
        val user = rows.single() as Post.Mine
        assertEquals(listOf(Mood.Plain, Mood.Alert), user.printout.map { it.mood })
    }

    @Test fun blockerPassesThrough() {
        assertEquals("cap_hit", (one(notice("n", tone = "alert", blocker = "cap_hit")) as Post.Alert).holdup)
    }

    // ---------------------------------------------------------------- approval decisions

    private val toolApproval = approval("p1")
    private val planApproval = approval("p1", kind = "proposal", toolName = "ExitPlanMode", summary = "Plan", input = emptyMap())

    private fun decided(eventWord: String? = null, server: Decided? = null, a: Boolean = true, plan: Boolean = false): Settlement? {
        val approvals = if (a) mapOf("p1" to if (plan) planApproval else toolApproval) else emptyMap()
        val rows = build(
            listOf(approvalEvent("e", "p1", resolution = eventWord)),
            approvals = approvals,
            resolved = if (server != null) mapOf("p1" to server) else emptyMap(),
        )
        return (rows.single() as Post.Permit).settled
    }

    @Test fun newDecisions() {
        assertEquals(Settlement.Granted, decided("grant"))
        assertEquals(Settlement.Refused, decided("refuse"))
        assertEquals(Settlement.Lapsed, decided("timed_out"))
        assertEquals(Settlement.WentAhead, decided("grant", plan = true))
        assertEquals(Settlement.KeptDrafting, decided("refuse", plan = true))
        assertEquals(Settlement.Granted, decided(server = Decided("grant", "handset")))
        assertEquals(Settlement.Lapsed, decided(server = Decided("timed_out", null)))
    }

    @Test fun oldAllowIsAnUnknownDecision() {
        assertEquals(Settlement.Refused, decided("allow"))
        assertEquals(Settlement.KeptDrafting, decided("allow", plan = true))
        assertEquals(Settlement.Refused, decided(server = Decided("allow", null)))
        assertEquals(decided("mystery"), decided("allow", a = false))
    }

    @Test fun oldTimeoutIsAnUnknownDecision() {
        assertEquals(Settlement.Refused, decided("timeout"))
        assertEquals(Settlement.KeptDrafting, decided("timeout", plan = true))
        assertEquals(Settlement.Refused, decided(server = Decided("timeout", null)))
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
            val row = one(PostRecord.Unrecognised("u", 0, kind, "said $kind"))
            assertEquals(Post.Alert("u", "said $kind", Mood.Plain), row, kind)
            assertEquals(emptyList(), build(listOf(PostRecord.Unrecognised("u", 0, kind, " "))), kind)
        }
    }
}
