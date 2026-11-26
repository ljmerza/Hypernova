package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DataTypesSessionTest {

    private fun s(state: SessionState = SessionState.Idle, updatedAt: Long = 1000L) =
        Session("h", "id", "n", "p", state, "m", "mode", "act", updatedAt)

    private fun provider(id: String, status: ProviderStatus? = null, builtIn: Boolean = false, hasKey: Boolean = true, kind: String = "api") =
        Provider(id, id, kind, null, hasKey, ProviderModels(), builtIn, status)

    private val trouble = ProviderStatus(ProviderStatus.DOWN, "down", null)
    private fun resume(state: String) = Resume(state, null, false, false, false, null)

    // ── Phase.of and defaults ──

    @Test fun phaseOfEveryState() {
        assertEquals(Phase.Working, Phase.of(SessionState.Working))
        assertEquals(Phase.NeedsYou, Phase.of(SessionState.NeedsYou))
        assertEquals(Phase.Idle, Phase.of(SessionState.Idle))
    }

    @Test fun defaultPhaseFollowsState() {
        for (st in SessionState.entries) assertEquals(Phase.of(st), s(st).phase)
    }

    @Test fun sessionDefaults() {
        val x = Session("h", "i", "n", "p", SessionState.Working, "m", "md", "a", 7L)
        assertEquals("h", x.hex); assertEquals("i", x.id); assertEquals("n", x.name); assertEquals("p", x.project)
        assertEquals(SessionState.Working, x.state); assertEquals("m", x.model); assertEquals("md", x.mode)
        assertEquals("a", x.activity); assertEquals(7L, x.updatedAt)
        assertFalse(x.isNew)
        assertEquals(Phase.Working, x.phase)
        assertNull(x.cwd); assertNull(x.origin)
        assertFalse(x.stoppedForAway)
        assertEquals(0, x.queued)
        assertNull(x.providerId); assertNull(x.contextPct); assertNull(x.costUsd); assertNull(x.term); assertNull(x.menu)
        assertFalse(x.loginScreen)
        assertEquals(0L, x.createdAt)
        assertEquals(0, x.agentsRunning); assertEquals(0, x.shellsRunning); assertEquals(0, x.monitorsRunning)
        assertNull(x.blocked)
        assertTrue(x.bypassAvailable)
        assertNull(x.endedBy)
        assertTrue(x.browsable)
        assertFalse(x.outsideProjects)
        assertEquals(AgentKind.CLAUDE, x.agent)
        assertNull(x.switchedFrom); assertNull(x.switchedTo); assertNull(x.agentJob); assertNull(x.agentRunning)
        assertFalse(x.removeLeavesOpen)
        assertNull(x.agentOutdated)
        assertFalse(x.died)
        assertNull(x.question); assertNull(x.questionText)
        assertEquals(0, x.blockedCalls)
        assertNull(x.effort)
        assertFalse(x.modelDefault)
        assertEquals(0L, x.turnStartedAt)
        assertNull(x.todo); assertNull(x.turn)
    }

    @Test fun turnNowDefaults() {
        val t = TurnNow()
        assertEquals(0L, t.waitedMs); assertNull(t.waitingSince); assertNull(t.tokens); assertNull(t.step)
    }

    @Test fun constants() {
        assertEquals("computer_restart", MAC_RESTART)
        assertEquals("cap_hit", Blocked.LIMIT)
        assertEquals("llm_capped", Blocked.MODEL)
        assertEquals("credit_out", Blocked.NO_CREDIT)
        assertEquals("signed_out", Blocked.LOGGED_OUT)
        assertEquals("plan_absent", Blocked.NO_SUBSCRIPTION)
        assertEquals("paused_now", Blocked.ON_HOLD)
        assertEquals("backend", Blocked.PROVIDER)
        assertEquals("signed_in", Blocked.SIGNED_IN)
    }

    @Test fun sessionEnumOrder() {
        assertEquals(listOf(SessionState.Working, SessionState.NeedsYou, SessionState.Idle), SessionState.entries)
        assertEquals(
            listOf(Phase.Starting, Phase.Working, Phase.NeedsYou, Phase.Idle, Phase.Error, Phase.Ended, Phase.Unknown),
            Phase.entries,
        )
    }

    // ── Simple rules ──

    @Test fun codex() {
        assertFalse(s().codex)
        assertTrue(s().copy(agent = AgentKind.CODEX).codex)
        assertFalse(s().copy(agent = "Codex").codex)
    }

    @Test fun cutByRestart() {
        assertTrue(s().copy(phase = Phase.Ended, endedBy = MAC_RESTART).cutByRestart)
        assertFalse(s().copy(phase = Phase.Ended, endedBy = "user").cutByRestart)
        assertFalse(s().copy(phase = Phase.Ended).cutByRestart)
        assertFalse(s().copy(phase = Phase.Idle, endedBy = MAC_RESTART).cutByRestart)
    }

    @Test fun oldWireWordsNoLongerCount() {
        // Protocol 2 (Change 4): the old words are read as unknown ones.
        val oldRestart = s().copy(phase = Phase.Ended, endedBy = "mac_restart")
        assertFalse(oldRestart.cutByRestart)
        assertFalse(oldRestart.onHome)
        assertTrue(oldRestart.inHistory)
        assertTrue(s().copy(phase = Phase.Ended, endedBy = "computer_restart").cutByRestart)
        val oldOk = Account(state = "ok")
        assertFalse(oldOk.ok)
        assertTrue(Account(state = "fine").ok)
        assertFalse(oldOk.needsYou)
        assertFalse(oldOk.eclipsed)
    }

    @Test fun modelLimitBlockInNewWord() {
        // Change 5: a model's own limit is the block kind "llm_capped"; "model" is now an unknown kind.
        val capped = Blocked("llm_capped", "")
        assertFalse(capped.needsYou)
        // Held until its reset, whatever the account.
        val open = s().copy(blocked = capped)
        assertSame(capped, open.activeBlock(bad, emptyList(), 100L))
        val later = Blocked("llm_capped", "", resetsAt = 101L)
        assertSame(later, s().copy(blocked = later).activeBlock(Account.Ok, emptyList(), 100L))
        val reset = Blocked("llm_capped", "", resetsAt = 100L)
        assertNull(s().copy(blocked = reset).activeBlock(bad, emptyList(), 100L))
        // The old word: the owner's to fix, follows the account, resetsAt ignored.
        val old = Blocked("model", "", resetsAt = 1L)
        assertTrue(old.needsYou)
        assertSame(old, s().copy(blocked = old).activeBlock(bad, emptyList(), 100L))
        assertNull(s().copy(blocked = Blocked("model", "")).activeBlock(Account.Ok, emptyList(), 100L))
    }

    @Test fun goesOn() {
        assertFalse(s().goesOn)
        assertTrue(s().copy(agentsRunning = 1).goesOn)
        assertTrue(s().copy(monitorsRunning = 1).goesOn)
        assertFalse(s().copy(shellsRunning = 3).goesOn)
    }

    @Test fun busy() {
        assertTrue(s(SessionState.Working).busy)
        assertFalse(s(SessionState.Idle).busy)
        assertTrue(s(SessionState.Idle).copy(agentsRunning = 1).busy)
        assertTrue(s(SessionState.Idle).copy(monitorsRunning = 1).busy)
        assertFalse(s(SessionState.Idle).copy(shellsRunning = 1).busy)
        // Needing the owner always wins.
        assertFalse(s(SessionState.NeedsYou).copy(agentsRunning = 2).busy)
        // Ended never busy.
        assertFalse(s(SessionState.Working).copy(phase = Phase.Ended).busy)
        assertFalse(s(SessionState.Idle).copy(phase = Phase.Ended, agentsRunning = 1).busy)
    }

    @Test fun busyWhileStartingAndNeverOverAnAsk() {
        // A session whose first turn is still being set up already counts as at work.
        assertTrue(s(SessionState.Working).copy(phase = Phase.Starting).busy)
        // A waiting Monitor and a plain shell together still lose to a question for the owner.
        assertFalse(s(SessionState.NeedsYou).copy(monitorsRunning = 1, shellsRunning = 1).busy)
    }

    @Test fun plainShells() {
        assertEquals(2, s().copy(shellsRunning = 3, monitorsRunning = 1).plainShells)
        assertEquals(0, s().copy(shellsRunning = 1, monitorsRunning = 3).plainShells)
        assertEquals(0, s().copy(shellsRunning = 3, phase = Phase.Ended).plainShells)
        assertEquals(0, s().copy(shellsRunning = Int.MIN_VALUE, monitorsRunning = 1).plainShells)
        assertEquals(Int.MAX_VALUE, s().copy(shellsRunning = Int.MAX_VALUE, monitorsRunning = -1).plainShells)
    }

    @Test fun diedLine() {
        assertTrue(s(SessionState.Idle).copy(died = true).diedLine)
        assertFalse(s(SessionState.Idle).diedLine)
        assertFalse(s(SessionState.Idle).copy(died = true, phase = Phase.Ended).diedLine)
        assertFalse(s(SessionState.NeedsYou).copy(died = true).diedLine)
        assertFalse(s(SessionState.Working).copy(died = true).diedLine)
        assertFalse(s(SessionState.Idle).copy(died = true, agentsRunning = 1).diedLine)
        assertTrue(s(SessionState.Idle).copy(died = true, phase = Phase.Error).diedLine)
    }

    @Test fun lengthMin() {
        assertEquals(2.5f, s(updatedAt = 1_150_000L).copy(createdAt = 1_000_000L).lengthMin, 0f)
        assertEquals(1f / 60_000f, s(updatedAt = 1_000_001L).copy(createdAt = 1_000_000L).lengthMin, 1e-9f)
        assertEquals(0f, s(updatedAt = 1_150_000L).copy(createdAt = 0L).lengthMin, 0f)
        assertEquals(0f, s(updatedAt = 1_150_000L).copy(createdAt = -5L).lengthMin, 0f)
        assertEquals(0f, s(updatedAt = 900_000L).copy(createdAt = 1_000_000L).lengthMin, 0f)
        assertEquals(0f, s(updatedAt = 1_000_000L).copy(createdAt = 1_000_000L).lengthMin, 0f)
        assertTrue(s(updatedAt = Long.MAX_VALUE).copy(createdAt = 1L).lengthMin > 0f)
    }

    @Test fun onHomeAndInHistory() {
        val alive = s()
        assertTrue(alive.onHome); assertFalse(alive.inHistory)
        val ended = s().copy(phase = Phase.Ended)
        assertFalse(ended.onHome); assertTrue(ended.inHistory)
        val cut = s().copy(phase = Phase.Ended, endedBy = MAC_RESTART)
        assertTrue(cut.onHome); assertFalse(cut.inHistory)
        val switchedAlive = s().copy(switchedTo = "other")
        assertFalse(switchedAlive.onHome); assertFalse(switchedAlive.inHistory)
        val switchedEnded = s().copy(phase = Phase.Ended, switchedTo = "other")
        assertFalse(switchedEnded.onHome); assertTrue(switchedEnded.inHistory)
        val switchedCut = s().copy(phase = Phase.Ended, endedBy = MAC_RESTART, switchedTo = "o")
        assertFalse(switchedCut.onHome); assertFalse(switchedCut.inHistory)
        // phase, not state
        val idleStateEndedPhase = s(SessionState.Working).copy(phase = Phase.Ended)
        assertFalse(idleStateEndedPhase.onHome); assertTrue(idleStateEndedPhase.inHistory)
    }

    // ── Blocked.needsYou ──

    @Test fun blockedNeedsYou() {
        for (k in listOf(Blocked.LIMIT, Blocked.MODEL, Blocked.SIGNED_IN)) assertFalse(k, Blocked(k, "").needsYou)
        for (k in listOf(Blocked.NO_CREDIT, Blocked.LOGGED_OUT, Blocked.NO_SUBSCRIPTION, Blocked.ON_HOLD, Blocked.PROVIDER, "mystery"))
            assertTrue(k, Blocked(k, "").needsYou)
    }

    @Test fun blockedDefaults() {
        val b = Blocked("k", "t")
        assertNull(b.resetsAt); assertNull(b.autoResumeAt); assertNull(b.resume)
    }

    // ── activeBlock, step by step ──

    private val bad = Account(state = Account.LOGGED_OUT)

    @Test fun step1NoBlock() {
        assertNull(s().activeBlock(bad, emptyList(), 0L))
    }

    @Test fun step2EndedWinsOverArmedResume() {
        val b = Blocked(Blocked.LIMIT, "", resume = resume(Resume.ARMED))
        assertNull(s().copy(blocked = b, phase = Phase.Ended).activeBlock(bad, emptyList(), 0L))
    }

    @Test fun step3WorkingOrWaitingIgnoresBlock() {
        val b = Blocked(Blocked.LOGGED_OUT, "", resume = resume(Resume.READY))
        assertNull(s(SessionState.Working).copy(blocked = b).activeBlock(bad, emptyList(), 0L))
        assertNull(s(SessionState.NeedsYou).copy(blocked = b).activeBlock(bad, emptyList(), 0L))
        // Phase Error lets a non-idle state through.
        assertSame(b, s(SessionState.Working).copy(blocked = b, phase = Phase.Error).activeBlock(bad, emptyList(), 0L))
        // Idle state with a Starting phase still counts.
        assertSame(b, s(SessionState.Idle).copy(blocked = b, phase = Phase.Starting).activeBlock(bad, emptyList(), 0L))
    }

    @Test fun step4ResumeArmedOrReadyKeepsBlockWhateverKind() {
        // Kind limit, already reset: step 5 would say null.
        val armed = Blocked(Blocked.LIMIT, "", resetsAt = 10L, resume = resume(Resume.ARMED))
        assertSame(armed, s().copy(blocked = armed).activeBlock(Account.Ok, emptyList(), 100L))
        val ready = Blocked(Blocked.NO_CREDIT, "", resume = resume(Resume.READY))
        assertSame(ready, s().copy(blocked = ready).activeBlock(Account.Ok, emptyList(), 100L))
        // Off doesn't keep it.
        val off = Blocked(Blocked.LIMIT, "", resetsAt = 10L, resume = resume(Resume.OFF))
        assertNull(s().copy(blocked = off).activeBlock(Account.Ok, emptyList(), 100L))
        val unknown = Blocked(Blocked.LIMIT, "", resetsAt = 10L, resume = resume("weird"))
        assertNull(s().copy(blocked = unknown).activeBlock(Account.Ok, emptyList(), 100L))
    }

    @Test fun step5LimitAndModel() {
        for (k in listOf(Blocked.LIMIT, Blocked.MODEL)) {
            val open = Blocked(k, "")
            // An account in trouble doesn't matter for these kinds (step 7 would keep it; here null resetsAt keeps it anyway).
            assertSame(open, s().copy(blocked = open).activeBlock(Account.Ok, emptyList(), 100L))
            val later = Blocked(k, "", resetsAt = 101L)
            assertSame(later, s().copy(blocked = later).activeBlock(Account.Ok, emptyList(), 100L))
            val exact = Blocked(k, "", resetsAt = 100L)
            assertNull(s().copy(blocked = exact).activeBlock(bad, emptyList(), 100L))
            val past = Blocked(k, "", resetsAt = 99L)
            assertNull(s().copy(blocked = past).activeBlock(bad, emptyList(), 100L))
        }
    }

    @Test fun step6Provider() {
        val b = Blocked(Blocked.PROVIDER, "")
        val withId = s().copy(blocked = b, providerId = "x")
        // Found, in trouble.
        assertSame(b, withId.activeBlock(Account.Ok, listOf(provider("x", trouble)), 0L))
        // Found, healthy: null even though the account is bad (step 7 would keep it).
        assertNull(withId.activeBlock(bad, listOf(provider("x")), 0L))
        // Not found, list non-empty: removed.
        assertSame(b, withId.activeBlock(Account.Ok, listOf(provider("y")), 0L))
        // Not found, list empty: nothing known yet.
        assertNull(withId.activeBlock(bad, emptyList(), 0L))
        // No providerId.
        assertNull(s().copy(blocked = b).activeBlock(bad, listOf(provider("y", trouble)), 0L))
        // First match by id is used.
        assertNull(withId.activeBlock(Account.Ok, listOf(provider("y", trouble), provider("x")), 0L))
    }

    @Test fun step7OtherKindsFollowAccount() {
        for (k in listOf(Blocked.NO_CREDIT, Blocked.LOGGED_OUT, Blocked.NO_SUBSCRIPTION, Blocked.ON_HOLD, Blocked.SIGNED_IN, "unknown_kind")) {
            val b = Blocked(k, "", resetsAt = 1L) // resetsAt in the past doesn't matter here
            assertSame(k, b, s().copy(blocked = b).activeBlock(bad, emptyList(), 100L))
            assertSame(k, b, s().copy(blocked = b).activeBlock(Account(state = Account.LIMITED), emptyList(), 100L))
            assertNull(k, s().copy(blocked = b).activeBlock(Account.Ok, emptyList(), 100L))
        }
    }
}
