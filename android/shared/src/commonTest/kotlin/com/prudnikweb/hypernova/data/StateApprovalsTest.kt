package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.StateKit.BASE
import com.prudnikweb.hypernova.data.StateKit.approval
import com.prudnikweb.hypernova.data.StateKit.session
import com.prudnikweb.hypernova.data.StateKit.snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StateApprovalsTest {
    private fun ready(visible: Boolean = false): StateHarness = StateHarness(visible = visible).also {
        it.snap(snapshot(
            listOf(session("s", "your_turn"), session("t")),
            listOf(approval("late", "s", "madeTime" to BASE + 50), approval("early", "s", "madeTime" to BASE + 10), approval("other", "t")),
        ))
    }

    // ── The approvals the chat draws ──

    @Test fun waitingAsksAreTheSessionsUnansweredOldestFirst() {
        val h = ready()
        assertEquals(listOf("early", "late"), h.state.waitingAsks("s").map { it.ref })
        h.state.markAnswered(listOf("early"), Settlement.Granted)
        assertEquals(listOf("late"), h.state.waitingAsks("s").map { it.ref })
        assertEquals(listOf("other"), h.state.waitingAsks("t").map { it.ref })
        assertEquals(emptyList<String>(), h.state.waitingAsks("none").map { it.ref })
        assertEquals(3, h.state.pendingApprovals.size)
    }

    @Test fun markAndUnmarkAnswered() {
        val h = ready()
        val before = h.state.answered
        h.state.markAnswered(listOf("early", "late"), Settlement.Refused)
        assertEquals(mapOf("early" to Settlement.Refused, "late" to Settlement.Refused), h.state.answered)
        assertNotSame(before, h.state.answered)
        val marked = h.state.answered
        h.state.markAnswered(listOf("early"), Settlement.Refused)
        assertSame("nothing changed", marked, h.state.answered)
        h.state.unmarkAnswered(listOf("early"))
        assertEquals(mapOf("late" to Settlement.Refused), h.state.answered)
        val after = h.state.answered
        h.state.unmarkAnswered(listOf("nope"))
        assertSame(after, h.state.answered)
    }

    @Test fun dropApprovalsRebuildsTheList() {
        val h = ready()
        val published = h.events.published
        h.state.dropApprovals(listOf("other"))
        assertEquals(setOf("early", "late"), h.state.approvals.keys)
        assertEquals(published + 1, h.events.published)
        assertEquals(ChatState.Resting, h.state.session("t")!!.condition)
        val same = h.state.approvals
        h.state.dropApprovals(listOf("other"))
        assertSame(same, h.state.approvals)
    }

    @Test fun answeredElsewhere() {
        val h = ready()
        h.state.markAnswered(listOf("early"), Settlement.Granted)
        h.state.answeredElsewhere("early")
        assertTrue("early" !in h.state.answered)
        assertTrue("early" !in h.state.approvals)
        assertEquals(Decided("elsewhere", null), h.state.resolved["early"])
        // The server's own word replaces it when it comes.
        h.msg("""{"topic":"permit.settled","ref":"early","verdict":"grant","actor":"computer"}""")
        assertEquals(Decided("grant", "computer"), h.state.resolved["early"])
        // When the server already said, it stays.
        h.state.answeredElsewhere("early")
        assertEquals(Decided("grant", "computer"), h.state.resolved["early"])
    }

    // ── Announcing ──

    @Test fun theMainAgentsAreNotifiedAtOnceAndOncePerId() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(listOf(session("s"))))
        h.msg("""{"topic":"permit.opened","permit":${approval("1", "s")}}""")
        h.msg("""{"topic":"permit.opened","permit":${approval("1", "s")}}""")
        assertEquals(listOf("1"), h.events.approvals.map { it.first.ref })
        assertEquals("s", h.events.approvals.single().second!!.ref)
        // A snapshot saying it again doesn't announce it again.
        h.snap(snapshot(listOf(session("s")), listOf(approval("1", "s"))))
        assertEquals(1, h.events.approvals.size)
    }

    @Test fun onScreenItIsABanner() {
        val h = StateHarness(visible = true)
        h.snap(snapshot(listOf(session("s"))))
        h.msg("""{"topic":"permit.opened","permit":${approval("1", "s")}}""")
        h.msg("""{"topic":"permit.opened","permit":${approval("q", "s", "category" to "inquiry", "gist" to "Which?")}}""")
        h.msg("""{"topic":"permit.opened","permit":${approval("p", "nosession", "category" to "proposal", "gist" to "The plan")}}""")
        h.msg("""{"topic":"permit.opened","permit":${approval("ag", "s", "workerRef" to "a1", "workerCaption" to "Reviewer", "gist" to "Edit x")}}""")
        h.advance(10_000)
        assertEquals(
            listOf(
                Alert("a:1", Alert.Sort.Permit, "s", "Title s", "Bash: npm test 1"),
                Alert("a:q", Alert.Sort.Inquiry, "s", "Title s", "Which?"),
                Alert("a:p", Alert.Sort.Proposal, "nosession", "The plan", "The plan"),
                Alert("a:ag", Alert.Sort.Permit, "s", "Title s", h.word(Str.alert_worker_queries, "Reviewer", "Edit x")),
            ),
            h.banners(),
        )
        assertTrue(h.events.approvals.isEmpty())
    }

    @Test fun anAgentsApprovalWaitsTenSeconds() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(listOf(session("s"))))
        h.msg("""{"topic":"permit.opened","permit":${approval("ag", "s", "workerRef" to "a1")}}""")
        h.advance(9_999)
        assertTrue(h.events.approvals.isEmpty())
        h.advance(1)
        assertEquals(listOf("ag"), h.events.approvals.map { it.first.ref })
        // Said again: already seen.
        h.msg("""{"topic":"permit.opened","permit":${approval("ag", "s", "workerRef" to "a1")}}""")
        h.advance(20_000)
        assertEquals(1, h.events.approvals.size)
    }

    @Test fun anAgentsApprovalSettledWithinTheWaitIsNotNotified() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(listOf(session("s"))))
        // Resolved by the server.
        h.msg("""{"topic":"permit.opened","permit":${approval("r", "s", "workerRef" to "a1")}}""")
        // Answered here.
        h.msg("""{"topic":"permit.opened","permit":${approval("a", "s", "workerRef" to "a1")}}""")
        // No longer pending.
        h.msg("""{"topic":"permit.opened","permit":${approval("d", "s", "workerRef" to "a1")}}""")
        // Resolved while still pending (an agent settling its own).
        h.msg("""{"topic":"permit.opened","permit":${approval("k", "s", "workerRef" to "a1")}}""")
        h.advance(3_000)
        h.msg("""{"topic":"permit.settled","ref":"r","verdict":"grant"}""")
        h.state.markAnswered(listOf("a"), Settlement.Granted)
        h.state.dropApprovals(listOf("d"))
        h.state.message(HubMessage.ApprovalResolved("k", "s", "grant", "agent"))
        h.state.message(HubMessage.ApprovalAsked(StateKit.snapshotOf(snapshot(approvals = listOf(approval("k", "s", "workerRef" to "a1")))).permits.single()))
        h.advance(10_000)
        assertTrue(h.events.approvals.isEmpty())
    }

    @Test fun oneWaitPerIdAtATime() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(listOf(session("s"))))
        h.msg("""{"topic":"permit.opened","permit":${approval("ag", "s", "workerRef" to "a1")}}""")
        h.advance(5_000)
        h.msg("""{"topic":"permit.opened","permit":${approval("ag", "s", "workerRef" to "a1")}}""")
        h.advance(5_000)
        assertEquals("the first wait decides", 1, h.events.approvals.size)
        h.advance(10_000)
        assertEquals(1, h.events.approvals.size)
    }

    @Test fun aSnapshotsAgentApprovalWaitsWhatIsLeft() {
        val h = StateHarness(visible = false)
        h.advance(4_000)
        // Made 4 seconds ago: 6 left.
        h.snap(snapshot(listOf(session("s")), listOf(approval("ag", "s", "workerRef" to "a1", "madeTime" to BASE))))
        h.advance(5_999)
        assertTrue(h.events.approvals.isEmpty())
        h.advance(1)
        assertEquals(listOf("ag"), h.events.approvals.map { it.first.ref })
    }

    @Test fun aSnapshotsAgentApprovalThatHasWaitedIsNotifiedAtOnce() {
        val h = StateHarness(visible = false)
        h.advance(10_000)
        h.snap(snapshot(listOf(session("s")), listOf(approval("ag", "s", "workerRef" to "a1", "madeTime" to BASE))))
        assertEquals(listOf("ag"), h.events.approvals.map { it.first.ref })
    }

    @Test fun aSnapshotsAgentApprovalFromTheFutureCountsAsJustMade() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(listOf(session("s")), listOf(approval("ag", "s", "workerRef" to "a1", "madeTime" to BASE + 3_600_000))))
        h.advance(9_999)
        assertTrue(h.events.approvals.isEmpty())
        h.advance(1)
        assertEquals(1, h.events.approvals.size)
    }

    @Test fun foregroundOnScreenMarksPendingAsSeen() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(listOf(session("s"))))
        h.msg("""{"topic":"permit.opened","permit":${approval("ag", "s", "workerRef" to "a1")}}""")
        h.visible = true
        h.state.foreground()
        h.visible = false
        h.advance(10_000)
        assertTrue(h.events.approvals.isEmpty())
        assertTrue(h.banners().isEmpty())
        // Off screen, foreground() marks nothing.
        h.msg("""{"topic":"permit.opened","permit":${approval("ag2", "s", "workerRef" to "a1")}}""")
        h.state.foreground()
        h.advance(10_000)
        assertEquals(listOf("ag2"), h.events.approvals.map { it.first.ref })
    }
}
