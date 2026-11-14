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
            listOf(session("s", "needs_you"), session("t")),
            listOf(approval("late", "s", "createdAt" to BASE + 50), approval("early", "s", "createdAt" to BASE + 10), approval("other", "t")),
        ))
    }

    // ── The approvals the chat draws ──

    @Test fun waitingAsksAreTheSessionsUnansweredOldestFirst() {
        val h = ready()
        assertEquals(listOf("early", "late"), h.state.waitingAsks("s").map { it.id })
        h.state.markAnswered(listOf("early"), Resolution.Allowed)
        assertEquals(listOf("late"), h.state.waitingAsks("s").map { it.id })
        assertEquals(listOf("other"), h.state.waitingAsks("t").map { it.id })
        assertEquals(emptyList<String>(), h.state.waitingAsks("none").map { it.id })
        assertEquals(3, h.state.pendingApprovals.size)
    }

    @Test fun markAndUnmarkAnswered() {
        val h = ready()
        val before = h.state.answered
        h.state.markAnswered(listOf("early", "late"), Resolution.Denied)
        assertEquals(mapOf("early" to Resolution.Denied, "late" to Resolution.Denied), h.state.answered)
        assertNotSame(before, h.state.answered)
        val marked = h.state.answered
        h.state.markAnswered(listOf("early"), Resolution.Denied)
        assertSame("nothing changed", marked, h.state.answered)
        h.state.unmarkAnswered(listOf("early"))
        assertEquals(mapOf("late" to Resolution.Denied), h.state.answered)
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
        assertEquals(SessionState.Idle, h.state.session("t")!!.state)
        val same = h.state.approvals
        h.state.dropApprovals(listOf("other"))
        assertSame(same, h.state.approvals)
    }

    @Test fun answeredElsewhere() {
        val h = ready()
        h.state.markAnswered(listOf("early"), Resolution.Allowed)
        h.state.answeredElsewhere("early")
        assertTrue("early" !in h.state.answered)
        assertTrue("early" !in h.state.approvals)
        assertEquals(Resolved("elsewhere", null), h.state.resolved["early"])
        // The server's own word replaces it when it comes.
        h.msg("""{"t":"approval.resolved","id":"early","decision":"allow","by":"mac"}""")
        assertEquals(Resolved("allow", "mac"), h.state.resolved["early"])
        // When the server already said, it stays.
        h.state.answeredElsewhere("early")
        assertEquals(Resolved("allow", "mac"), h.state.resolved["early"])
    }

    // ── Announcing ──

    @Test fun theMainAgentsAreNotifiedAtOnceAndOncePerId() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(listOf(session("s"))))
        h.msg("""{"t":"approval","approval":${approval("1", "s")}}""")
        h.msg("""{"t":"approval","approval":${approval("1", "s")}}""")
        assertEquals(listOf("1"), h.events.approvals.map { it.first.id })
        assertEquals("s", h.events.approvals.single().second!!.id)
        // A snapshot saying it again doesn't announce it again.
        h.snap(snapshot(listOf(session("s")), listOf(approval("1", "s"))))
        assertEquals(1, h.events.approvals.size)
    }

    @Test fun onScreenItIsABanner() {
        val h = StateHarness(visible = true)
        h.snap(snapshot(listOf(session("s"))))
        h.msg("""{"t":"approval","approval":${approval("1", "s")}}""")
        h.msg("""{"t":"approval","approval":${approval("q", "s", "kind" to "question", "summary" to "Which?")}}""")
        h.msg("""{"t":"approval","approval":${approval("p", "nosession", "kind" to "plan", "summary" to "The plan")}}""")
        h.msg("""{"t":"approval","approval":${approval("ag", "s", "agentId" to "a1", "agentLabel" to "Reviewer", "summary" to "Edit x")}}""")
        h.advance(10_000)
        assertEquals(
            listOf(
                Notice("a:1", Notice.Kind.Approval, "s", "Title s", "Bash: npm test 1"),
                Notice("a:q", Notice.Kind.Question, "s", "Title s", "Which?"),
                Notice("a:p", Notice.Kind.Plan, "nosession", "The plan", "The plan"),
                Notice("a:ag", Notice.Kind.Approval, "s", "Title s", h.word(Str.notice_agent_asks, "Reviewer", "Edit x")),
            ),
            h.banners(),
        )
        assertTrue(h.events.approvals.isEmpty())
    }

    @Test fun anAgentsApprovalWaitsTenSeconds() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(listOf(session("s"))))
        h.msg("""{"t":"approval","approval":${approval("ag", "s", "agentId" to "a1")}}""")
        h.advance(9_999)
        assertTrue(h.events.approvals.isEmpty())
        h.advance(1)
        assertEquals(listOf("ag"), h.events.approvals.map { it.first.id })
        // Said again: already seen.
        h.msg("""{"t":"approval","approval":${approval("ag", "s", "agentId" to "a1")}}""")
        h.advance(20_000)
        assertEquals(1, h.events.approvals.size)
    }

    @Test fun anAgentsApprovalSettledWithinTheWaitIsNotNotified() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(listOf(session("s"))))
        // Resolved by the server.
        h.msg("""{"t":"approval","approval":${approval("r", "s", "agentId" to "a1")}}""")
        // Answered here.
        h.msg("""{"t":"approval","approval":${approval("a", "s", "agentId" to "a1")}}""")
        // No longer pending.
        h.msg("""{"t":"approval","approval":${approval("d", "s", "agentId" to "a1")}}""")
        // Resolved while still pending (an agent settling its own).
        h.msg("""{"t":"approval","approval":${approval("k", "s", "agentId" to "a1")}}""")
        h.advance(3_000)
        h.msg("""{"t":"approval.resolved","id":"r","decision":"allow"}""")
        h.state.markAnswered(listOf("a"), Resolution.Allowed)
        h.state.dropApprovals(listOf("d"))
        h.state.message(HubMessage.ApprovalResolved("k", "s", "allow", "agent"))
        h.state.message(HubMessage.ApprovalAsked(StateKit.snapshotOf(snapshot(approvals = listOf(approval("k", "s", "agentId" to "a1")))).approvals.single()))
        h.advance(10_000)
        assertTrue(h.events.approvals.isEmpty())
    }

    @Test fun oneWaitPerIdAtATime() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(listOf(session("s"))))
        h.msg("""{"t":"approval","approval":${approval("ag", "s", "agentId" to "a1")}}""")
        h.advance(5_000)
        h.msg("""{"t":"approval","approval":${approval("ag", "s", "agentId" to "a1")}}""")
        h.advance(5_000)
        assertEquals("the first wait decides", 1, h.events.approvals.size)
        h.advance(10_000)
        assertEquals(1, h.events.approvals.size)
    }

    @Test fun aSnapshotsAgentApprovalWaitsWhatIsLeft() {
        val h = StateHarness(visible = false)
        h.advance(4_000)
        // Made 4 seconds ago: 6 left.
        h.snap(snapshot(listOf(session("s")), listOf(approval("ag", "s", "agentId" to "a1", "createdAt" to BASE))))
        h.advance(5_999)
        assertTrue(h.events.approvals.isEmpty())
        h.advance(1)
        assertEquals(listOf("ag"), h.events.approvals.map { it.first.id })
    }

    @Test fun aSnapshotsAgentApprovalThatHasWaitedIsNotifiedAtOnce() {
        val h = StateHarness(visible = false)
        h.advance(10_000)
        h.snap(snapshot(listOf(session("s")), listOf(approval("ag", "s", "agentId" to "a1", "createdAt" to BASE))))
        assertEquals(listOf("ag"), h.events.approvals.map { it.first.id })
    }

    @Test fun aSnapshotsAgentApprovalFromTheFutureCountsAsJustMade() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(listOf(session("s")), listOf(approval("ag", "s", "agentId" to "a1", "createdAt" to BASE + 3_600_000))))
        h.advance(9_999)
        assertTrue(h.events.approvals.isEmpty())
        h.advance(1)
        assertEquals(1, h.events.approvals.size)
    }

    @Test fun foregroundOnScreenMarksPendingAsSeen() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(listOf(session("s"))))
        h.msg("""{"t":"approval","approval":${approval("ag", "s", "agentId" to "a1")}}""")
        h.visible = true
        h.state.foreground()
        h.visible = false
        h.advance(10_000)
        assertTrue(h.events.approvals.isEmpty())
        assertTrue(h.banners().isEmpty())
        // Off screen, foreground() marks nothing.
        h.msg("""{"t":"approval","approval":${approval("ag2", "s", "agentId" to "a1")}}""")
        h.state.foreground()
        h.advance(10_000)
        assertEquals(listOf("ag2"), h.events.approvals.map { it.first.id })
    }
}
