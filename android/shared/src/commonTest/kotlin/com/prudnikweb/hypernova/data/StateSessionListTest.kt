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

class StateSessionListTest {
    /** For the words only: the host's words for a darwin computer. */
    private val kit = StateHarness()
    private val menu = obj("id" to "m1", "title" to "Pick one", "options" to arr(obj("label" to "Yes"), obj("label" to "No")))

    /** A state with one session [s] (and optional approvals and providers), returning its Session. */
    private fun one(s: JSONObject, approvals: List<JSONObject> = emptyList(), h: StateHarness = StateHarness(), vararg extra: Pair<String, Any?>): Session {
        h.snap(snapshot(listOf(s), approvals, extra = extra))
        return h.state.session(s.getString("id"))!!
    }

    @Test fun phasesByState() {
        val cases = mapOf(
            "starting" to Phase.Starting, "working" to Phase.Working, "needs_you" to Phase.NeedsYou, "idle" to Phase.Idle,
            "error" to Phase.Error, "ended" to Phase.Ended, "sleeping" to Phase.Unknown,
        )
        for ((wire, phase) in cases) assertEquals(wire, phase, one(session("s", wire)).phase)
    }

    @Test fun statesByPhaseAndAsk() {
        assertEquals(SessionState.NeedsYou, one(session("s", "needs_you")).state)
        assertEquals(SessionState.NeedsYou, one(session("s", "working"), listOf(approval("1", "s"))).state)
        assertEquals(SessionState.Working, one(session("s", "working")).state)
        assertEquals(SessionState.Working, one(session("s", "starting")).state)
        assertEquals(SessionState.Idle, one(session("s", "idle")).state)
        assertEquals(SessionState.Idle, one(session("s", "error")).state)
        assertEquals(SessionState.Idle, one(session("s", "ended")).state)
        assertEquals(SessionState.Idle, one(session("s", "what")).state)
    }

    @Test fun activityRows() {
        // It has an ask: the ask's summary, or needs-you when blank.
        assertEquals(line("Bash: npm test 1"), one(session("s", "working", "activity" to "busy"), listOf(approval("1", "s"))).activity)
        assertEquals(line(kit.word(Str.activity_needs_you)), one(session("s", "working"), listOf(approval("1", "s", "summary" to " "))).activity)
        // NeedsYou, no menu, a questionText.
        assertEquals(line("Which file?"), one(session("s", "needs_you", "questionText" to "Which file?", "activity" to "act")).activity)
        // NeedsYou with a menu: the activity, else needs-you.
        assertEquals(line("act"), one(session("s", "needs_you", "questionText" to "Which file?", "menu" to menu, "activity" to "act")).activity)
        assertEquals(line(kit.word(Str.activity_needs_you)), one(session("s", "needs_you", "menu" to menu)).activity)
        // stoppedForAway.
        assertEquals(line(kit.word(Str.activity_paused_away)), one(session("s", "idle", "stoppedForAway" to true, "lastText" to "x")).activity)
        // Starting / Working.
        assertEquals(line("booting"), one(session("s", "starting", "activity" to "booting")).activity)
        assertEquals(line(kit.word(Str.activity_starting)), one(session("s", "starting")).activity)
        assertEquals(line("Bash: gh run watch 123"), one(session("s", "working", "activity" to "Bash: gh run watch 123")).activity)
        assertEquals(line(kit.word(Str.activity_working)), one(session("s", "working")).activity)
        // Error / Ended.
        assertEquals(line("boom"), one(session("s", "error", "lastText" to "boom")).activity)
        assertEquals(line(kit.word(Str.activity_error)), one(session("s", "error")).activity)
        assertEquals(line("**done** it"), one(session("s", "ended", "lastText" to "**done** it")).activity)
        assertEquals(line(kit.word(Str.activity_ended)), one(session("s", "ended")).activity)
        // Idle with monitors and no agents.
        assertEquals(line(kit.plural(Plural.status_waiting_monitors, 2, 2)), one(session("s", "idle", "monitorsRunning" to 2, "lastText" to "x")).activity)
        assertEquals(line("last"), one(session("s", "idle", "monitorsRunning" to 2, "agentsRunning" to 1, "lastText" to "last")).activity)
        // Otherwise.
        assertEquals(line("\n# first line\nsecond"), one(session("s", "idle", "lastText" to "\n# first line\nsecond")).activity)
        assertEquals(line(kit.word(Str.activity_waiting)), one(session("s", "idle")).activity)
        // A line the host finds nothing readable in: empty.
        assertEquals(line("**"), one(session("s", "idle", "lastText" to "**")).activity)
    }

    /** What the host's [AccountWords.activity] says for a session sent as [s] (its block), on the snapshot's default account and providers. */
    private fun blockedLine(h: StateHarness, s: JSONObject): String {
        val w = Wire.session(s)
        val provider = Wire.provider(StateKit.anthropic()).takeIf { it.id == w.providerId }
        val account = Wire.account(obj("state" to "ok", "providerId" to "anthropic"))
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
        val limit = obj("kind" to "limit", "text" to "limit hit", "resetsAt" to BASE + 3600_000)
        assertBlocked(session("s", "idle", "blocked" to limit, "lastText" to "x"))
        // Not when it isn't idle, or it's ended.
        assertEquals(line(kit.word(Str.activity_working)), one(session("s", "working", "blocked" to limit)).activity)
        assertEquals(line(kit.word(Str.activity_ended)), one(session("s", "ended", "blocked" to limit)).activity)
        // A provider block with no reset holds; so does a model block with none.
        assertBlocked(session("s", "idle", "blocked" to obj("kind" to "provider", "text" to "t")))
        assertBlocked(session("s", "idle", "blocked" to obj("kind" to "model", "text" to "t")))
        // Its provider, by name and as itself.
        val providers = arr(StateKit.anthropic(), provider("ds", "DeepSeek", default = "deepseek-v4"))
        val h = StateHarness()
        val s = session("s", "idle", "providerId" to "ds", "blocked" to obj("kind" to "provider", "text" to "t"))
        val ds = Wire.provider(provider("ds", "DeepSeek", default = "deepseek-v4"))
        val account = Wire.account(obj("state" to "ok", "providerId" to "anthropic"))
        assertEquals(
            AccountWords.activity(h.platform.strings, Wire.session(s).blocked!!, account, "DeepSeek", h.now(), p = ds),
            one(s, h = h, extra = arrayOf("providers" to providers)).activity,
        )
        // And the account as it is.
        val h2 = StateHarness()
        val limited = obj("state" to "limited", "since" to BASE, "limit" to obj("window" to "five_hour", "resetsAt" to BASE + 3_600_000))
        val s2 = session("s", "idle", "blocked" to limit)
        assertEquals(
            AccountWords.activity(h2.platform.strings, Wire.session(s2).blocked!!, Wire.account(limited), "Claude (your subscription)", h2.now(), p = Wire.provider(StateKit.anthropic())),
            one(s2, h = h2, extra = arrayOf("account" to limited)).activity,
        )
    }

    @Test fun aBlockNoLongerHoldsOnceItsResetPassed() {
        val passed = obj("kind" to "limit", "text" to "t", "resetsAt" to BASE - 1)
        assertEquals(line("x"), one(session("s", "idle", "blocked" to passed, "lastText" to "x")).activity)
        assertEquals(line("x"), one(session("s", "idle", "blocked" to obj("kind" to "model", "text" to "t", "resetsAt" to BASE - 1), "lastText" to "x")).activity)
        // An armed or ready resume still holds.
        assertBlocked(session("s", "idle", "blocked" to obj("kind" to "limit", "text" to "t", "resetsAt" to BASE - 1, "resume" to obj("state" to "armed"))))
        assertBlocked(session("s", "idle", "blocked" to obj("kind" to "limit", "text" to "t", "resetsAt" to BASE - 1, "resume" to obj("state" to "ready"))))
        // A provider block holds even past its reset.
        assertBlocked(session("s", "idle", "blocked" to obj("kind" to "provider", "text" to "t", "resetsAt" to BASE - 1)))
    }

    @Test fun modelRule() {
        val providers = arr(StateKit.anthropic(), provider("ds", "DeepSeek", default = "deepseek-v4"), provider("bare", "Bare"))
        val named = one(session("s", "idle", "model" to "claude-opus-5-5"), extra = arrayOf("providers" to providers))
        assertEquals("claude-opus-5-5", named.model)
        assertFalse(named.modelDefault)
        val viaProvider = one(session("s", "idle", "providerId" to "ds"), extra = arrayOf("providers" to providers))
        assertEquals("deepseek-v4", viaProvider.model)
        assertFalse(viaProvider.modelDefault)
        val anth = one(session("s", "idle"), extra = arrayOf("providers" to providers))
        assertEquals(kit.word(Str.model_default), anth.model)
        assertTrue(anth.modelDefault)
        val bare = one(session("s", "idle", "providerId" to "bare"), extra = arrayOf("providers" to providers))
        assertEquals(kit.word(Str.model_default), bare.model)
        assertTrue(bare.modelDefault)
        val unknown = one(session("s", "idle", "providerId" to "gone"), extra = arrayOf("providers" to providers))
        assertEquals(kit.word(Str.model_default), unknown.model)
    }

    @Test fun hexAndName() {
        assertEquals("c0", one(session("C0ffee00-1")).hex)
        assertEquals("ab", one(session("--a-b-c")).hex)
        assertEquals("··", one(session("---")).hex)
        assertEquals("Title C0ffee00-1", one(session("C0ffee00-1")).name)
        assertEquals("Fix it", one(session("s", "idle", "title" to "\n   \n  Fix it  \nmore")).name)
        assertEquals(kit.word(Str.untitled_session), one(session("s", "idle", "title" to "  \n ")).name)
    }

    @Test fun everyFieldIsCarried() {
        val s = one(session(
            "s", "idle", "cwd" to "/w", "projectName" to "proj", "origin" to "hypernova", "permissionMode" to "plan", "effort" to "high",
            "bypassAvailable" to false, "lastActivityAt" to 77, "contextPct" to 42.5, "turnStartedAt" to 9, "queued" to 2, "costUsd" to 1.5,
            "term" to obj("id" to "t1", "mac" to 1, "phone" to 0), "loginScreen" to true, "createdAt" to 3, "agentsRunning" to 1,
            "shellsRunning" to 2, "monitorsRunning" to 3, "endedBy" to "you", "browsable" to false, "outsideProjects" to true, "agent" to "codex",
            "switchedFrom" to "a", "switchedTo" to "b", "agentJob" to "j", "agentRunning" to true, "removeLeavesOpen" to true,
            "agentOutdated" to obj("runs" to "1", "installed" to "2"), "died" to obj(), "question" to "q?", "questionText" to "qt",
            "blockedCalls" to 4, "todo" to obj("total" to 3, "done" to 1, "active" to "x"), "turn" to obj("waitedMs" to 5), "stoppedForAway" to false,
        ))
        assertEquals("proj", s.project)
        assertEquals("plan", s.mode)
        assertEquals("high", s.effort)
        assertFalse(s.bypassAvailable)
        assertEquals(77L, s.updatedAt)
        assertEquals(42.5f, s.contextPct!!, 0.0f)
        assertEquals(9L, s.turnStartedAt)
        assertEquals("/w", s.cwd)
        assertEquals("hypernova", s.origin)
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
        val none = one(session("s", "idle"))
        assertEquals(0L, none.turnStartedAt)
        assertNull(none.contextPct)
    }

    @Test fun questionTextOnlyWithoutAskOrMenu() {
        assertEquals("qt", one(session("s", "needs_you", "questionText" to "qt")).questionText)
        assertNull(one(session("s", "needs_you", "questionText" to "qt", "menu" to menu)).questionText)
        assertNull(one(session("s", "needs_you", "questionText" to "qt"), listOf(approval("1", "s"))).questionText)
    }

    @Test fun orderedByMostRecentActivity() {
        val h = StateHarness()
        h.snap(snapshot(listOf(session("a", "idle", "lastActivityAt" to 1), session("b", "idle", "lastActivityAt" to 3), session("c", "idle", "lastActivityAt" to 2))))
        assertEquals(listOf("b", "c", "a"), h.state.sessions.map { it.id })
    }

    @Test fun isNewAndRevealOnce() {
        val h = StateHarness()
        h.snap(snapshot(listOf(session("old"))))
        h.msg("""{"t":"session","session":${session("fresh")}}""")
        val fresh = h.state.session("fresh")!!
        assertTrue(fresh.isNew)
        assertTrue(h.state.consumeReveal(fresh))
        assertFalse(h.state.consumeReveal(fresh))
        assertFalse(h.state.consumeReveal(h.state.session("fresh")!!))
        assertFalse(h.state.consumeReveal(h.state.session("old")!!))
        // A replacement's id counts as known.
        h.msg("""{"t":"session","session":${session("rewound")}}""")
        assertTrue(h.state.session("rewound")!!.isNew)
        h.msg("""{"t":"session.removed","id":"old","replacedBy":"rewound"}""")
        assertFalse(h.state.session("rewound")!!.isNew)
    }

    @Test fun approvalOfASessionTwoWays() {
        val h = StateHarness()
        h.snap(snapshot(
            listOf(session("a", "needs_you", "pendingApprovalIds" to arr("gone", "2")), session("b"), session("c")),
            listOf(approval("1", "a"), approval("2", "a"), approval("3", "b")),
        ))
        assertEquals("first pending of its own ids", "2", h.state.approval("a")!!.id)
        assertEquals("any pending approval of the session", "3", h.state.approval("b")!!.id)
        assertNull(h.state.approval("c"))
        assertNull("not a stored session", h.state.approval("x"))
    }
}
