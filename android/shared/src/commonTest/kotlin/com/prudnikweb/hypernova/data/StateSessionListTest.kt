package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.StateKit.BASE
import com.prudnikweb.hypernova.data.StateKit.line
import com.prudnikweb.hypernova.data.StateKit.approval
import com.prudnikweb.hypernova.data.StateKit.arr
import com.prudnikweb.hypernova.data.StateKit.obj
import com.prudnikweb.hypernova.data.StateKit.provider
import com.prudnikweb.hypernova.data.StateKit.session
import com.prudnikweb.hypernova.data.StateKit.snapshot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Assert.assertNotNull

class StateSessionListTest {
    /** For the words only: the host's words for a darwin computer. */
    private val kit = StateHarness()
    private val menu = obj("ref" to "m1", "heading" to "Pick one", "alternatives" to arr(obj("caption" to "Yes"), obj("caption" to "No")))

    /** A state with one session [s] (and optional approvals and providers), returning its Session. */
    private fun one(s: JSONObject, approvals: List<JSONObject> = emptyList(), h: StateHarness = StateHarness(), vararg extra: Pair<String, Any?>): Session {
        h.snap(snapshot(listOf(s), approvals, extra = extra))
        return h.state.session(s.getString("ref"))!!
    }

    @Test fun phasesByState() {
        val cases = mapOf(
            "launching" to Phase.Starting, "busy" to Phase.Working, "your_turn" to Phase.NeedsYou, "resting" to Phase.Idle,
            "broke" to Phase.Error, "over" to Phase.Ended, "sleeping" to Phase.Unknown,
            // The old words are no longer read: each is a state this app doesn't know.
            "starting" to Phase.Unknown, "working" to Phase.Unknown, "needs_you" to Phase.Unknown, "idle" to Phase.Unknown,
            "error" to Phase.Unknown, "ended" to Phase.Unknown,
        )
        for ((wire, phase) in cases) assertEquals(wire, phase, one(session("s", wire)).phase)
    }

    @Test fun statesByPhaseAndAsk() {
        assertEquals(SessionState.NeedsYou, one(session("s", "your_turn")).state)
        assertEquals(SessionState.NeedsYou, one(session("s", "busy"), listOf(approval("1", "s"))).state)
        assertEquals(SessionState.Working, one(session("s", "busy")).state)
        assertEquals(SessionState.Working, one(session("s", "launching")).state)
        assertEquals(SessionState.Idle, one(session("s", "resting")).state)
        assertEquals(SessionState.Idle, one(session("s", "broke")).state)
        assertEquals(SessionState.Idle, one(session("s", "over")).state)
        assertEquals(SessionState.Idle, one(session("s", "what")).state)
    }

    @Test fun activityRows() {
        // It has an ask: the ask's summary, or needs-you when blank.
        assertEquals(line("Bash: npm test 1"), one(session("s", "busy", "busyWith" to "busy"), listOf(approval("1", "s"))).activity)
        assertEquals(line(kit.word(Str.activity_needs_you)), one(session("s", "busy"), listOf(approval("1", "s", "gist" to " "))).activity)
        // NeedsYou, no menu, a questionText.
        assertEquals(line("Which file?"), one(session("s", "your_turn", "inquiryWords" to "Which file?", "busyWith" to "act")).activity)
        // NeedsYou with a menu: the activity, else needs-you.
        assertEquals(line("act"), one(session("s", "your_turn", "inquiryWords" to "Which file?", "dialog" to menu, "busyWith" to "act")).activity)
        assertEquals(line(kit.word(Str.activity_needs_you)), one(session("s", "your_turn", "dialog" to menu)).activity)
        // stoppedForAway.
        assertEquals(line(kit.word(Str.activity_paused_away)), one(session("s", "resting", "pausedAway" to true, "latestWords" to "x")).activity)
        // Starting / Working.
        assertEquals(line("booting"), one(session("s", "launching", "busyWith" to "booting")).activity)
        assertEquals(line(kit.word(Str.activity_starting)), one(session("s", "launching")).activity)
        assertEquals(line("Bash: gh run watch 123"), one(session("s", "busy", "busyWith" to "Bash: gh run watch 123")).activity)
        assertEquals(line(kit.word(Str.activity_working)), one(session("s", "busy")).activity)
        // Error / Ended.
        assertEquals(line("boom"), one(session("s", "broke", "latestWords" to "boom")).activity)
        assertEquals(line(kit.word(Str.activity_error)), one(session("s", "broke")).activity)
        assertEquals(line("**done** it"), one(session("s", "over", "latestWords" to "**done** it")).activity)
        assertEquals(line(kit.word(Str.activity_ended)), one(session("s", "over")).activity)
        // Idle with monitors and no agents.
        assertEquals(line(kit.plural(Plural.status_waiting_monitors, 2, 2)), one(session("s", "resting", "monitorsRunning" to 2, "latestWords" to "x")).activity)
        assertEquals(line("last"), one(session("s", "resting", "monitorsRunning" to 2, "busyWorkerCount" to 1, "latestWords" to "last")).activity)
        // Otherwise.
        assertEquals(line("\n# first line\nsecond"), one(session("s", "resting", "latestWords" to "\n# first line\nsecond")).activity)
        assertEquals(line(kit.word(Str.activity_waiting)), one(session("s", "resting")).activity)
        // A line the host finds nothing readable in: empty.
        assertEquals(line("**"), one(session("s", "resting", "latestWords" to "**")).activity)
    }

    /** What the host's [AccountWords.activity] says for a session sent as [s] (its block), on the snapshot's default account and providers. */
    private fun blockedLine(h: StateHarness, s: JSONObject): String {
        val w = Wire.session(s)
        val provider = Wire.provider(StateKit.anthropic()).takeIf { it.id == w.providerId }
        val account = Wire.account(obj("condition" to "fine", "backendRef" to "anthropic"))
        return AccountWords.activity(h.platform.strings, w.blocked!!, account, provider?.name, h.now(), p = provider)
    }

    /** The card's line for [s] alone in a snapshot, with what the host's blocked line would say for it. */
    private fun blockedPair(s: JSONObject): Pair<String, String> {
        val h = StateHarness()
        val activity = one(s, h = h).activity
        return blockedLine(h, s) to activity
    }

    private fun assertBlocked(s: JSONObject) { val (expected, actual) = blockedPair(s); assertEquals(expected, actual) }

    @Test fun aBlockedSessionSaysWhy() {
        val limit = obj("cause" to "cap_hit", "content" to "limit hit", "refillTime" to BASE + 3600_000)
        assertBlocked(session("s", "resting", "heldUp" to limit, "latestWords" to "x"))
        // Not when it isn't idle, or it's ended.
        assertEquals(line(kit.word(Str.activity_working)), one(session("s", "busy", "heldUp" to limit)).activity)
        assertEquals(line(kit.word(Str.activity_ended)), one(session("s", "over", "heldUp" to limit)).activity)
        // A provider block with no reset holds; so does a model block with none.
        assertBlocked(session("s", "resting", "heldUp" to obj("cause" to "backend", "content" to "t")))
        assertBlocked(session("s", "resting", "heldUp" to obj("cause" to "llm_capped", "content" to "t")))
        // Its provider, by name and as itself.
        val providers = arr(StateKit.anthropic(), provider("ds", "DeepSeek", default = "deepseek-v4"))
        val h = StateHarness()
        val s = session("s", "resting", "backendRef" to "ds", "heldUp" to obj("cause" to "backend", "content" to "t"))
        val ds = Wire.provider(provider("ds", "DeepSeek", default = "deepseek-v4"))
        val account = Wire.account(obj("condition" to "fine", "backendRef" to "anthropic"))
        assertEquals(
            AccountWords.activity(h.platform.strings, Wire.session(s).blocked!!, account, "DeepSeek", h.now(), p = ds),
            one(s, h = h, extra = arrayOf("backends" to providers)).activity,
        )
        // And the account as it is.
        val h2 = StateHarness()
        val limited = obj("condition" to "capped", "beganTime" to BASE, "cap" to obj("bucket" to "short_window", "refillTime" to BASE + 3_600_000))
        val s2 = session("s", "resting", "heldUp" to limit)
        assertEquals(
            AccountWords.activity(h2.platform.strings, Wire.session(s2).blocked!!, Wire.account(limited), "Claude (your subscription)", h2.now(), p = Wire.provider(StateKit.anthropic())),
            one(s2, h = h2, extra = arrayOf("identity" to limited)).activity,
        )
    }

    @Test fun aBlockNoLongerHoldsOnceItsResetPassed() {
        val passed = obj("cause" to "cap_hit", "content" to "t", "refillTime" to BASE - 1)
        assertEquals(line("x"), one(session("s", "resting", "heldUp" to passed, "latestWords" to "x")).activity)
        assertEquals(line("x"), one(session("s", "resting", "heldUp" to obj("cause" to "llm_capped", "content" to "t", "refillTime" to BASE - 1), "latestWords" to "x")).activity)
        // An armed or ready resume still holds.
        assertBlocked(session("s", "resting", "heldUp" to obj("cause" to "cap_hit", "content" to "t", "refillTime" to BASE - 1, "pickUp" to obj("condition" to "scheduled"))))
        assertBlocked(session("s", "resting", "heldUp" to obj("cause" to "cap_hit", "content" to "t", "refillTime" to BASE - 1, "pickUp" to obj("condition" to "due"))))
        // A provider block holds even past its reset.
        assertBlocked(session("s", "resting", "heldUp" to obj("cause" to "backend", "content" to "t", "refillTime" to BASE - 1)))
    }

    @Test fun modelRule() {
        val providers = arr(StateKit.anthropic(), provider("ds", "DeepSeek", default = "deepseek-v4"), provider("bare", "Bare"))
        val named = one(session("s", "resting", "llm" to "claude-opus-5-5"), extra = arrayOf("backends" to providers))
        assertEquals("claude-opus-5-5", named.model)
        assertFalse(named.modelDefault)
        val viaProvider = one(session("s", "resting", "backendRef" to "ds"), extra = arrayOf("backends" to providers))
        assertEquals("deepseek-v4", viaProvider.model)
        assertFalse(viaProvider.modelDefault)
        val anth = one(session("s", "resting"), extra = arrayOf("backends" to providers))
        assertEquals(kit.word(Str.model_default), anth.model)
        assertTrue(anth.modelDefault)
        val bare = one(session("s", "resting", "backendRef" to "bare"), extra = arrayOf("backends" to providers))
        assertEquals(kit.word(Str.model_default), bare.model)
        assertTrue(bare.modelDefault)
        val unknown = one(session("s", "resting", "backendRef" to "gone"), extra = arrayOf("backends" to providers))
        assertEquals(kit.word(Str.model_default), unknown.model)
    }

    @Test fun hexAndName() {
        assertEquals("c0", one(session("C0ffee00-1")).hex)
        assertEquals("ab", one(session("--a-b-c")).hex)
        assertEquals("··", one(session("---")).hex)
        assertEquals("Title C0ffee00-1", one(session("C0ffee00-1")).name)
        assertEquals("Fix it", one(session("s", "resting", "heading" to "\n   \n  Fix it  \nmore")).name)
        assertEquals(kit.word(Str.untitled_session), one(session("s", "resting", "heading" to "  \n ")).name)
    }

    @Test fun everyFieldIsCarried() {
        val s = one(session(
            "s", "resting", "workFolder" to "/w", "workspaceName" to "proj", "startedIn" to "this_app", "askMode" to "plan", "depth" to "high",
            "canSkipAsking" to false, "recentTime" to 77, "contextUsedPercent" to 42.5, "roundLaunchTime" to 9, "waitingCount" to 2, "dollars" to 1.5,
            "tty" to obj("ref" to "t1", "computerCols" to 1, "handsetCols" to 0), "loginScreen" to true, "madeTime" to 3, "busyWorkerCount" to 1,
            "shellsRunning" to 2, "monitorsRunning" to 3, "closedBy" to "you", "canOpenFolder" to false, "beyondWorkspaces" to true, "engine" to "codex",
            "movedFrom" to "a", "movedTo" to "b", "runsAsJob" to "j", "engineBusy" to true, "removeLeavesOpen" to true,
            "engineOutdated" to obj("tally" to "1", "present" to "2"), "died" to obj(), "inquiry" to "q?", "inquiryWords" to "qt",
            "blockedCalls" to 4, "todo" to obj("count" to 3, "finishedCount" to 1, "ongoing" to "x"), "round" to obj("waitedMs" to 5), "pausedAway" to false,
        ))
        assertEquals("proj", s.project)
        assertEquals("plan", s.mode)
        assertEquals("high", s.effort)
        assertFalse(s.bypassAvailable)
        assertEquals(77L, s.updatedAt)
        assertEquals(42.5f, s.contextPct!!, 0.0f)
        assertEquals(9L, s.turnStartedAt)
        assertEquals("/w", s.cwd)
        assertEquals("this_app", s.origin)
        assertEquals(2, s.queued)
        assertEquals("anthropic", s.providerId)
        assertEquals(1.5, s.costUsd!!, 0.0)
        assertEquals("t1", s.term!!.id)
        assertTrue(s.loginScreen)
        assertEquals(3L, s.createdAt)
        assertEquals(1, s.agentsRunning)
        assertEquals(2, s.shellsRunning)
        assertEquals(3, s.monitorsRunning)
        assertEquals("you", s.endedBy)
        assertFalse(s.browsable)
        assertTrue(s.outsideProjects)
        assertEquals("codex", s.agent)
        assertEquals("a", s.switchedFrom)
        assertEquals("b", s.switchedTo)
        assertEquals("j", s.agentJob)
        assertEquals(true, s.agentRunning)
        assertTrue(s.removeLeavesOpen)
        assertEquals("2", s.agentOutdated!!.installed)
        assertTrue(s.died)
        assertEquals("q?", s.question)
        assertEquals("qt", s.questionText)
        assertEquals(4, s.blockedCalls)
        assertEquals(3, s.todo!!.total)
        assertEquals(5L, s.turn!!.waitedMs)
        val none = one(session("s", "resting"))
        assertEquals(0L, none.turnStartedAt)
        assertNull(none.contextPct)
    }

    @Test fun questionTextOnlyWithoutAskOrMenu() {
        assertEquals("qt", one(session("s", "your_turn", "inquiryWords" to "qt")).questionText)
        assertNull(one(session("s", "your_turn", "inquiryWords" to "qt", "dialog" to menu)).questionText)
        assertNull(one(session("s", "your_turn", "inquiryWords" to "qt"), listOf(approval("1", "s"))).questionText)
    }

    @Test fun orderedByMostRecentActivity() {
        val h = StateHarness()
        h.snap(snapshot(listOf(session("a", "resting", "recentTime" to 1), session("b", "resting", "recentTime" to 3), session("c", "resting", "recentTime" to 2))))
        assertEquals(listOf("b", "c", "a"), h.state.sessions.map { it.id })
    }

    @Test fun isNewAndRevealOnce() {
        val h = StateHarness()
        h.snap(snapshot(listOf(session("old"))))
        h.msg("""{"topic":"chat.changed","chat":${session("fresh")}}""")
        val fresh = h.state.session("fresh")!!
        assertTrue(fresh.isNew)
        assertTrue(h.state.consumeReveal(fresh))
        assertFalse(h.state.consumeReveal(fresh))
        assertFalse(h.state.consumeReveal(h.state.session("fresh")!!))
        assertFalse(h.state.consumeReveal(h.state.session("old")!!))
        // A replacement's id counts as known.
        h.msg("""{"topic":"chat.changed","chat":${session("rewound")}}""")
        assertTrue(h.state.session("rewound")!!.isNew)
        h.msg("""{"topic":"chat.gone","ref":"old","replacedBy":"rewound"}""")
        assertFalse(h.state.session("rewound")!!.isNew)
    }

    @Test fun approvalOfASessionTwoWays() {
        val h = StateHarness()
        h.snap(snapshot(
            listOf(session("a", "your_turn", "openPermitRefs" to arr("gone", "2")), session("b"), session("c")),
            listOf(approval("1", "a"), approval("2", "a"), approval("3", "b")),
        ))
        assertEquals("first pending of its own ids", "2", h.state.approval("a")!!.id)
        assertEquals("any pending approval of the session", "3", h.state.approval("b")!!.id)
        assertNull(h.state.approval("c"))
        assertNull("not a stored session", h.state.approval("x"))
    }

    /**
     * Change 5: a model's own limit is `llm_capped` on the wire (the host's [Blocked.MODEL]). It holds until its reset
     * passes, as a limit does, and only then gives way at the next rebuild. The old word `model` is an unknown kind
     * now, so it holds as any other block does, even past its reset.
     */
    @Test fun change5ModelLimitIsLlmCappedAndHeldUntilItsReset() {
        assertEquals("llm_capped", Wire.session(session("s", "resting", "heldUp" to obj("cause" to "llm_capped", "content" to "t"))).blocked!!.kind)
        assertEquals(Blocked.MODEL, Wire.session(session("s", "resting", "heldUp" to obj("cause" to "llm_capped", "content" to "t"))).blocked!!.kind)

        // `llm_capped` and a limit behave alike: held before the reset, let go once a rebuild sees it passed.
        for (kind in listOf("llm_capped", Blocked.LIMIT)) {
            val h = StateHarness()
            val s = session("s", "resting", "heldUp" to obj("cause" to kind, "content" to "t", "refillTime" to BASE + 10_000), "latestWords" to "x")
            h.snap(snapshot(listOf(s)))
            assertEquals(kind, blockedLine(h, s), h.state.session("s")!!.activity)
            h.advance(5_000)
            h.msg("""{"topic":"chat.changed","chat":$s}""")
            assertEquals(kind, blockedLine(h, s), h.state.session("s")!!.activity)
            h.slept += 10_000
            h.msg("""{"topic":"chat.changed","chat":$s}""")
            assertEquals(kind, line("x"), h.state.session("s")!!.activity)
        }
        // An armed resume keeps it held past its reset, as for a limit.
        assertBlocked(session("s", "resting", "heldUp" to obj("cause" to "llm_capped", "content" to "t", "refillTime" to BASE - 1, "pickUp" to obj("condition" to "scheduled")), "latestWords" to "x"))

        // `model` is no longer a model's limit: an unknown block kind, held even past its reset.
        val old = session("s", "resting", "heldUp" to obj("cause" to "model", "content" to "t", "refillTime" to BASE - 1), "latestWords" to "x")
        assertTrue(Wire.session(old).blocked!!.kind != Blocked.MODEL)
        assertBlocked(old)
        assertTrue(one(old).activity != line("x"))
        val h = StateHarness()
        val later = session("s", "resting", "heldUp" to obj("cause" to "model", "content" to "t", "refillTime" to BASE + 1000), "latestWords" to "x")
        h.snap(snapshot(listOf(later)))
        h.slept += 5_000
        h.msg("""{"topic":"chat.changed","chat":$later}""")
        assertEquals(blockedLine(h, later), h.state.session("s")!!.activity)
    }
}
