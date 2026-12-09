package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DataTypesSessionTest {

    private fun s(state: ChatState = ChatState.Resting, updatedAt: Long = 1000L) =
        Chat("h", "id", "n", "p", state, "m", "mode", "act", updatedAt)

    private fun provider(id: String, status: BackendStatus? = null, builtIn: Boolean = false, hasKey: Boolean = true, kind: String = "api") =
        BackendInfo(id, id, kind, null, hasKey, BackendLlms(), builtIn, status)

    private val trouble = BackendStatus(BackendStatus.UNREACHABLE_NOW, "down", null)
    private fun resume(state: String) = PickUp(state, null, false, false, false, null)

    // ── ChatStage.from and defaults ──

    @Test fun phaseOfEveryState() {
        assertEquals(ChatStage.Busy, ChatStage.from(ChatState.Busy))
        assertEquals(ChatStage.YourTurn, ChatStage.from(ChatState.YourTurn))
        assertEquals(ChatStage.Resting, ChatStage.from(ChatState.Resting))
    }

    @Test fun defaultPhaseFollowsState() {
        for (st in ChatState.entries) assertEquals(ChatStage.from(st), s(st).stage)
    }

    @Test fun sessionDefaults() {
        val x = Chat("h", "i", "n", "p", ChatState.Busy, "m", "md", "a", 7L)
        assertEquals("h", x.tag); assertEquals("i", x.ref); assertEquals("n", x.name); assertEquals("p", x.workspace)
        assertEquals(ChatState.Busy, x.condition); assertEquals("m", x.llm); assertEquals("md", x.permissionLevel)
        assertEquals("a", x.busyWith); assertEquals(7L, x.touchedTime)
        assertFalse(x.fresh)
        assertEquals(ChatStage.Busy, x.stage)
        assertNull(x.workFolder); assertNull(x.startedIn)
        assertFalse(x.pausedAway)
        assertEquals(0, x.waitingCount)
        assertNull(x.backendRef); assertNull(x.contextUsedPercent); assertNull(x.dollars); assertNull(x.tty); assertNull(x.dialog)
        assertFalse(x.loginScreen)
        assertEquals(0L, x.madeTime)
        assertEquals(0, x.busyWorkerCount); assertEquals(0, x.shellsRunning); assertEquals(0, x.monitorsRunning)
        assertNull(x.heldUp)
        assertTrue(x.canSkipAsking)
        assertNull(x.closedBy)
        assertTrue(x.canOpenFolder)
        assertFalse(x.beyondWorkspaces)
        assertEquals(EngineKind.CLAUDE, x.engine)
        assertNull(x.movedFrom); assertNull(x.movedTo); assertNull(x.agentJob); assertNull(x.agentRunning)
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
        assertEquals("computer_restart", COMPUTER_RESTART)
        assertEquals("cap_hit", HoldUp.CAP)
        assertEquals("llm_capped", HoldUp.LLM)
        assertEquals("credit_out", HoldUp.CREDIT_OUT)
        assertEquals("signed_out", HoldUp.SIGNED_OUT)
        assertEquals("plan_absent", HoldUp.PLAN_ABSENT)
        assertEquals("paused_now", HoldUp.PAUSED_NOW)
        assertEquals("backend", HoldUp.BACKEND)
        assertEquals("signed_in", HoldUp.SIGNED_IN)
    }

    @Test fun sessionEnumOrder() {
        assertEquals(listOf(ChatState.Busy, ChatState.YourTurn, ChatState.Resting), ChatState.entries)
        assertEquals(
            listOf(ChatStage.Launching, ChatStage.Busy, ChatStage.YourTurn, ChatStage.Resting, ChatStage.Broke, ChatStage.Over, ChatStage.Unclear),
            ChatStage.entries,
        )
    }

    // ── Simple rules ──

    @Test fun codex() {
        assertFalse(s().codex)
        assertTrue(s().copy(engine = EngineKind.CODEX).codex)
        assertFalse(s().copy(engine = "Codex").codex)
    }

    @Test fun cutByRestart() {
        assertTrue(s().copy(stage = ChatStage.Over, closedBy = COMPUTER_RESTART).endedByRestart)
        assertFalse(s().copy(stage = ChatStage.Over, closedBy = "user").endedByRestart)
        assertFalse(s().copy(stage = ChatStage.Over).endedByRestart)
        assertFalse(s().copy(stage = ChatStage.Resting, closedBy = COMPUTER_RESTART).endedByRestart)
    }

    @Test fun oldWireWordsNoLongerCount() {
        // Protocol 2 (Change 4): the old words are read as unknown ones.
        val oldRestart = s().copy(stage = ChatStage.Over, closedBy = "mac_restart")
        assertFalse(oldRestart.endedByRestart)
        assertFalse(oldRestart.onHome)
        assertTrue(oldRestart.inHistory)
        assertTrue(s().copy(stage = ChatStage.Over, closedBy = "computer_restart").endedByRestart)
        val oldOk = Identity(condition = "ok")
        assertFalse(oldOk.success)
        assertTrue(Identity(condition = "fine").success)
        assertFalse(oldOk.yourMove)
        assertFalse(oldOk.shutOut)
    }

    @Test fun modelLimitBlockInNewWord() {
        // Change 5: a model's own limit is the block kind "llm_capped"; "model" is now an unknown kind.
        val capped = HoldUp("llm_capped", "")
        assertFalse(capped.yourMove)
        // Held until its reset, whatever the account.
        val open = s().copy(heldUp = capped)
        assertSame(capped, open.stopNow(bad, emptyList(), 100L))
        val later = HoldUp("llm_capped", "", refillTime = 101L)
        assertSame(later, s().copy(heldUp = later).stopNow(Identity.Fine, emptyList(), 100L))
        val reset = HoldUp("llm_capped", "", refillTime = 100L)
        assertNull(s().copy(heldUp = reset).stopNow(bad, emptyList(), 100L))
        // The old word: the owner's to fix, follows the account, refillTime ignored.
        val old = HoldUp("model", "", refillTime = 1L)
        assertTrue(old.yourMove)
        assertSame(old, s().copy(heldUp = old).stopNow(bad, emptyList(), 100L))
        assertNull(s().copy(heldUp = HoldUp("model", "")).stopNow(Identity.Fine, emptyList(), 100L))
    }

    @Test fun goesOn() {
        assertFalse(s().goesOn)
        assertTrue(s().copy(busyWorkerCount = 1).goesOn)
        assertTrue(s().copy(monitorsRunning = 1).goesOn)
        assertFalse(s().copy(shellsRunning = 3).goesOn)
    }

    @Test fun busy() {
        assertTrue(s(ChatState.Busy).occupied)
        assertFalse(s(ChatState.Resting).occupied)
        assertTrue(s(ChatState.Resting).copy(busyWorkerCount = 1).occupied)
        assertTrue(s(ChatState.Resting).copy(monitorsRunning = 1).occupied)
        assertFalse(s(ChatState.Resting).copy(shellsRunning = 1).occupied)
        // Needing the owner always wins.
        assertFalse(s(ChatState.YourTurn).copy(busyWorkerCount = 2).occupied)
        // Ended never busy.
        assertFalse(s(ChatState.Busy).copy(stage = ChatStage.Over).occupied)
        assertFalse(s(ChatState.Resting).copy(stage = ChatStage.Over, busyWorkerCount = 1).occupied)
    }

    @Test fun busyWhileStartingAndNeverOverAnAsk() {
        // A session whose first turn is still being set up already counts as at work.
        assertTrue(s(ChatState.Busy).copy(stage = ChatStage.Launching).occupied)
        // A waiting Monitor and a plain shell together still lose to a question for the owner.
        assertFalse(s(ChatState.YourTurn).copy(monitorsRunning = 1, shellsRunning = 1).occupied)
    }

    @Test fun plainShells() {
        assertEquals(2, s().copy(shellsRunning = 3, monitorsRunning = 1).plainShells)
        assertEquals(0, s().copy(shellsRunning = 1, monitorsRunning = 3).plainShells)
        assertEquals(0, s().copy(shellsRunning = 3, stage = ChatStage.Over).plainShells)
        assertEquals(0, s().copy(shellsRunning = Int.MIN_VALUE, monitorsRunning = 1).plainShells)
        assertEquals(Int.MAX_VALUE, s().copy(shellsRunning = Int.MAX_VALUE, monitorsRunning = -1).plainShells)
    }

    @Test fun diedLine() {
        assertTrue(s(ChatState.Resting).copy(died = true).diedLine)
        assertFalse(s(ChatState.Resting).diedLine)
        assertFalse(s(ChatState.Resting).copy(died = true, stage = ChatStage.Over).diedLine)
        assertFalse(s(ChatState.YourTurn).copy(died = true).diedLine)
        assertFalse(s(ChatState.Busy).copy(died = true).diedLine)
        assertFalse(s(ChatState.Resting).copy(died = true, busyWorkerCount = 1).diedLine)
        assertTrue(s(ChatState.Resting).copy(died = true, stage = ChatStage.Broke).diedLine)
    }

    @Test fun lengthMin() {
        assertEquals(2.5f, s(updatedAt = 1_150_000L).copy(madeTime = 1_000_000L).minutesLong, 0f)
        assertEquals(1f / 60_000f, s(updatedAt = 1_000_001L).copy(madeTime = 1_000_000L).minutesLong, 1e-9f)
        assertEquals(0f, s(updatedAt = 1_150_000L).copy(madeTime = 0L).minutesLong, 0f)
        assertEquals(0f, s(updatedAt = 1_150_000L).copy(madeTime = -5L).minutesLong, 0f)
        assertEquals(0f, s(updatedAt = 900_000L).copy(madeTime = 1_000_000L).minutesLong, 0f)
        assertEquals(0f, s(updatedAt = 1_000_000L).copy(madeTime = 1_000_000L).minutesLong, 0f)
        assertTrue(s(updatedAt = Long.MAX_VALUE).copy(madeTime = 1L).minutesLong > 0f)
    }

    @Test fun onHomeAndInHistory() {
        val alive = s()
        assertTrue(alive.onHome); assertFalse(alive.inHistory)
        val ended = s().copy(stage = ChatStage.Over)
        assertFalse(ended.onHome); assertTrue(ended.inHistory)
        val cut = s().copy(stage = ChatStage.Over, closedBy = COMPUTER_RESTART)
        assertTrue(cut.onHome); assertFalse(cut.inHistory)
        val switchedAlive = s().copy(movedTo = "other")
        assertFalse(switchedAlive.onHome); assertFalse(switchedAlive.inHistory)
        val switchedEnded = s().copy(stage = ChatStage.Over, movedTo = "other")
        assertFalse(switchedEnded.onHome); assertTrue(switchedEnded.inHistory)
        val switchedCut = s().copy(stage = ChatStage.Over, closedBy = COMPUTER_RESTART, movedTo = "o")
        assertFalse(switchedCut.onHome); assertFalse(switchedCut.inHistory)
        // stage, not condition
        val idleStateEndedPhase = s(ChatState.Busy).copy(stage = ChatStage.Over)
        assertFalse(idleStateEndedPhase.onHome); assertTrue(idleStateEndedPhase.inHistory)
    }

    // ── HoldUp.yourMove ──

    @Test fun blockedNeedsYou() {
        for (k in listOf(HoldUp.CAP, HoldUp.LLM, HoldUp.SIGNED_IN)) assertFalse(k, HoldUp(k, "").yourMove)
        for (k in listOf(HoldUp.CREDIT_OUT, HoldUp.SIGNED_OUT, HoldUp.PLAN_ABSENT, HoldUp.PAUSED_NOW, HoldUp.BACKEND, "mystery"))
            assertTrue(k, HoldUp(k, "").yourMove)
    }

    @Test fun blockedDefaults() {
        val b = HoldUp("k", "t")
        assertNull(b.refillTime); assertNull(b.wakeTime); assertNull(b.pickUp)
    }

    // ── stopNow, step by step ──

    private val bad = Identity(condition = Identity.SIGNED_OUT)

    @Test fun step1NoBlock() {
        assertNull(s().stopNow(bad, emptyList(), 0L))
    }

    @Test fun step2EndedWinsOverArmedResume() {
        val b = HoldUp(HoldUp.CAP, "", pickUp = resume(PickUp.SCHEDULED))
        assertNull(s().copy(heldUp = b, stage = ChatStage.Over).stopNow(bad, emptyList(), 0L))
    }

    @Test fun step3WorkingOrWaitingIgnoresBlock() {
        val b = HoldUp(HoldUp.SIGNED_OUT, "", pickUp = resume(PickUp.DUE))
        assertNull(s(ChatState.Busy).copy(heldUp = b).stopNow(bad, emptyList(), 0L))
        assertNull(s(ChatState.YourTurn).copy(heldUp = b).stopNow(bad, emptyList(), 0L))
        // Stage Broke lets a non-idle state through.
        assertSame(b, s(ChatState.Busy).copy(heldUp = b, stage = ChatStage.Broke).stopNow(bad, emptyList(), 0L))
        // Resting condition with a Launching stage still counts.
        assertSame(b, s(ChatState.Resting).copy(heldUp = b, stage = ChatStage.Launching).stopNow(bad, emptyList(), 0L))
    }

    @Test fun step4ResumeArmedOrReadyKeepsBlockWhateverKind() {
        // Kind limit, already reset: step 5 would say null.
        val armed = HoldUp(HoldUp.CAP, "", refillTime = 10L, pickUp = resume(PickUp.SCHEDULED))
        assertSame(armed, s().copy(heldUp = armed).stopNow(Identity.Fine, emptyList(), 100L))
        val ready = HoldUp(HoldUp.CREDIT_OUT, "", pickUp = resume(PickUp.DUE))
        assertSame(ready, s().copy(heldUp = ready).stopNow(Identity.Fine, emptyList(), 100L))
        // Off doesn't keep it.
        val off = HoldUp(HoldUp.CAP, "", refillTime = 10L, pickUp = resume(PickUp.INACTIVE))
        assertNull(s().copy(heldUp = off).stopNow(Identity.Fine, emptyList(), 100L))
        val unknown = HoldUp(HoldUp.CAP, "", refillTime = 10L, pickUp = resume("weird"))
        assertNull(s().copy(heldUp = unknown).stopNow(Identity.Fine, emptyList(), 100L))
    }

    @Test fun step5LimitAndModel() {
        for (k in listOf(HoldUp.CAP, HoldUp.LLM)) {
            val open = HoldUp(k, "")
            // An account in trouble doesn't matter for these kinds (step 7 would keep it; here null refillTime keeps it anyway).
            assertSame(open, s().copy(heldUp = open).stopNow(Identity.Fine, emptyList(), 100L))
            val later = HoldUp(k, "", refillTime = 101L)
            assertSame(later, s().copy(heldUp = later).stopNow(Identity.Fine, emptyList(), 100L))
            val exact = HoldUp(k, "", refillTime = 100L)
            assertNull(s().copy(heldUp = exact).stopNow(bad, emptyList(), 100L))
            val past = HoldUp(k, "", refillTime = 99L)
            assertNull(s().copy(heldUp = past).stopNow(bad, emptyList(), 100L))
        }
    }

    @Test fun step6Provider() {
        val b = HoldUp(HoldUp.BACKEND, "")
        val withId = s().copy(heldUp = b, backendRef = "x")
        // Found, in trouble.
        assertSame(b, withId.stopNow(Identity.Fine, listOf(provider("x", trouble)), 0L))
        // Found, healthy: null even though the account is bad (step 7 would keep it).
        assertNull(withId.stopNow(bad, listOf(provider("x")), 0L))
        // Not found, list non-empty: removed.
        assertSame(b, withId.stopNow(Identity.Fine, listOf(provider("y")), 0L))
        // Not found, list empty: nothing known yet.
        assertNull(withId.stopNow(bad, emptyList(), 0L))
        // No backendRef.
        assertNull(s().copy(heldUp = b).stopNow(bad, listOf(provider("y", trouble)), 0L))
        // First match by id is used.
        assertNull(withId.stopNow(Identity.Fine, listOf(provider("y", trouble), provider("x")), 0L))
    }

    @Test fun step7OtherKindsFollowAccount() {
        for (k in listOf(HoldUp.CREDIT_OUT, HoldUp.SIGNED_OUT, HoldUp.PLAN_ABSENT, HoldUp.PAUSED_NOW, HoldUp.SIGNED_IN, "unknown_kind")) {
            val b = HoldUp(k, "", refillTime = 1L) // refillTime in the past doesn't matter here
            assertSame(k, b, s().copy(heldUp = b).stopNow(bad, emptyList(), 100L))
            assertSame(k, b, s().copy(heldUp = b).stopNow(Identity(condition = Identity.CAPPED), emptyList(), 100L))
            assertNull(k, s().copy(heldUp = b).stopNow(Identity.Fine, emptyList(), 100L))
        }
    }

    // ── Change 7: reviewPrs ──

    @Test fun reviewPrsDefaultsToZero() {
        assertEquals(0, s().reviewPrs)
        assertEquals(0, Chat("h", "id", "n", "p", ChatState.Busy, "m", "mode", "act", 5L, verb = "Pondering").reviewPrs)
    }

    @Test fun reviewPrsIsPartOfEquality() {
        val plain = s()
        val three = s().copy(reviewPrs = 3)
        assertEquals(3, three.reviewPrs)
        assertEquals(3, Chat("h", "id", "n", "p", ChatState.Resting, "m", "mode", "act", 1000L, reviewPrs = 3).reviewPrs)
        assertFalse(plain == three)
        assertEquals(plain, three.copy(reviewPrs = 0))
        assertEquals(plain.hashCode(), three.copy(reviewPrs = 0).hashCode())
    }

    @Test fun reviewPrsChangesNoRule() {
        val pick = resume(PickUp.INACTIVE)
        val chats = listOf(
            // busy: shells, monitors, agents, a provider block that steps 3 ignores
            s(ChatState.Busy, 200_000L).copy(madeTime = 10_000L, shellsRunning = 3, monitorsRunning = 1, busyWorkerCount = 2,
                died = true, engine = EngineKind.CODEX, backendRef = "x", heldUp = HoldUp(HoldUp.BACKEND, "", pickUp = pick)),
            // your turn: died, a block, moved from another session
            s(ChatState.YourTurn, 90_000L).copy(madeTime = 30_000L, shellsRunning = 1, died = true, movedFrom = "old",
                heldUp = HoldUp(HoldUp.CAP, "", refillTime = 50L)),
            // resting: ended by a restart, blocked by the account
            s(ChatState.Resting, 70_000L).copy(stage = ChatStage.Over, closedBy = COMPUTER_RESTART, madeTime = 1L,
                shellsRunning = 2, heldUp = HoldUp(HoldUp.SIGNED_OUT, "")),
            // resting, still open, blocked by a provider that's down
            s(ChatState.Resting, 5_000L).copy(died = true, backendRef = "y", heldUp = HoldUp(HoldUp.BACKEND, "")),
        )
        val accounts = listOf(Identity.Fine, bad)
        val providerLists = listOf(emptyList(), listOf(provider("y", trouble)), listOf(provider("x")))
        for (c in chats) {
            val r = c.copy(reviewPrs = 2)
            assertEquals(2, r.reviewPrs)
            assertEquals(c.codex, r.codex)
            assertEquals(c.endedByRestart, r.endedByRestart)
            assertEquals(c.occupied, r.occupied)
            assertEquals(c.goesOn, r.goesOn)
            assertEquals(c.plainShells, r.plainShells)
            assertEquals(c.diedLine, r.diedLine)
            assertEquals(c.minutesLong, r.minutesLong, 0f)
            assertEquals(c.onHome, r.onHome)
            assertEquals(c.inHistory, r.inHistory)
            assertEquals(c.stage, r.stage)
            for (a in accounts) for (ps in providerLists) for (now in listOf(0L, 100L)) {
                assertSame(c.stopNow(a, ps, now), r.stopNow(a, ps, now))
            }
        }
        // the three states really differ
        assertTrue(chats[0].occupied)
        assertFalse(chats[1].occupied)
        assertTrue(chats[2].endedByRestart)
    }

    // ── Change 10: isolation ──

    private val lanBox = Isolation(Isolation.LAN, listOf(IsolatedFolder("/p", true), IsolatedFolder("/x", false)))

    @Test fun `change 10, a chat built without it has a null isolation`() {
        assertNull(s().isolation)
        assertNull(Chat("h", "id", "n", "p", ChatState.Busy, "m", "mode", "act", 5L, reviewPrs = 2).isolation)
    }

    @Test fun `change 10, isolation is kept, copied and part of equality`() {
        val boxed = Chat("h", "id", "n", "p", ChatState.Resting, "m", "mode", "act", 1000L, isolation = lanBox)
        assertEquals(lanBox, boxed.isolation)
        assertEquals(lanBox, boxed.copy(name = "other").isolation)
        assertEquals(boxed, boxed.copy())
        val plain = s()
        assertEquals(plain.copy(isolation = lanBox), boxed)
        assertFalse(plain == boxed)
        assertFalse(boxed == boxed.copy(isolation = Isolation(Isolation.INTERNET, lanBox.directories)))
        assertEquals(plain, boxed.copy(isolation = null))
        assertEquals(plain.hashCode(), boxed.copy(isolation = null).hashCode())
    }

    // ── Change 11: pendingName ──

    @Test fun `change 11, a chat built without it has a null pendingName`() {
        assertNull(s().pendingName)
        assertNull(Chat("h", "id", "n", "p", ChatState.Busy, "m", "mode", "act", 5L, isolation = lanBox).pendingName)
    }

    @Test fun `change 11, pendingName is kept, copied and part of equality`() {
        val renamed = Chat("h", "id", "n", "p", ChatState.Resting, "m", "mode", "act", 1000L, pendingName = "Parser fix")
        assertEquals("Parser fix", renamed.pendingName)
        assertEquals("n", renamed.name)
        assertEquals("Parser fix", renamed.copy().pendingName)
        assertEquals("Parser fix", renamed.copy(name = "other").pendingName)
        assertEquals(renamed, renamed.copy())
        val plain = s()
        assertEquals(plain.copy(pendingName = "Parser fix"), renamed)
        assertFalse(plain == renamed)
        assertFalse(renamed == renamed.copy(pendingName = "Other name"))
        assertEquals(plain, renamed.copy(pendingName = null))
        assertEquals(plain.hashCode(), renamed.copy(pendingName = null).hashCode())
    }
}
