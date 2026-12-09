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

    /** A state with one session [s] (and optional approvals and providers), returning its Chat. */
    private fun one(s: JSONObject, approvals: List<JSONObject> = emptyList(), h: StateHarness = StateHarness(), vararg extra: Pair<String, Any?>): Chat {
        h.snap(snapshot(listOf(s), approvals, extra = extra))
        return h.state.session(s.getString("ref"))!!
    }

    @Test fun phasesByState() {
        val cases = mapOf(
            "launching" to ChatStage.Launching, "busy" to ChatStage.Busy, "your_turn" to ChatStage.YourTurn, "resting" to ChatStage.Resting,
            "broke" to ChatStage.Broke, "over" to ChatStage.Over, "sleeping" to ChatStage.Unclear,
            // The old words are no longer read: each is a state this app doesn't know.
            "starting" to ChatStage.Unclear, "working" to ChatStage.Unclear, "needs_you" to ChatStage.Unclear, "idle" to ChatStage.Unclear,
            "error" to ChatStage.Unclear, "ended" to ChatStage.Unclear,
        )
        for ((wire, phase) in cases) assertEquals(wire, phase, one(session("s", wire)).stage)
    }

    @Test fun statesByPhaseAndAsk() {
        assertEquals(ChatState.YourTurn, one(session("s", "your_turn")).condition)
        assertEquals(ChatState.YourTurn, one(session("s", "busy"), listOf(approval("1", "s"))).condition)
        assertEquals(ChatState.Busy, one(session("s", "busy")).condition)
        assertEquals(ChatState.Busy, one(session("s", "launching")).condition)
        assertEquals(ChatState.Resting, one(session("s", "resting")).condition)
        assertEquals(ChatState.Resting, one(session("s", "broke")).condition)
        assertEquals(ChatState.Resting, one(session("s", "over")).condition)
        assertEquals(ChatState.Resting, one(session("s", "what")).condition)
    }

    @Test fun activityRows() {
        // It has an ask: the ask's summary, or needs-you when blank.
        assertEquals(line("Bash: npm test 1"), one(session("s", "busy", "busyWith" to "busy"), listOf(approval("1", "s"))).busyWith)
        assertEquals(line(kit.word(Str.doing_wants_you)), one(session("s", "busy"), listOf(approval("1", "s", "gist" to " "))).busyWith)
        // NeedsYou, no menu, a questionText.
        assertEquals(line("Which file?"), one(session("s", "your_turn", "inquiryWords" to "Which file?", "busyWith" to "act")).busyWith)
        // NeedsYou with a menu: the activity, else needs-you.
        assertEquals(line("act"), one(session("s", "your_turn", "inquiryWords" to "Which file?", "dialog" to menu, "busyWith" to "act")).busyWith)
        assertEquals(line(kit.word(Str.doing_wants_you)), one(session("s", "your_turn", "dialog" to menu)).busyWith)
        // stoppedForAway.
        assertEquals(line(kit.word(Str.doing_suspended_absent)), one(session("s", "resting", "pausedAway" to true, "latestWords" to "x")).busyWith)
        // Starting / Working.
        assertEquals(line("booting"), one(session("s", "launching", "busyWith" to "booting")).busyWith)
        assertEquals(line(kit.word(Str.doing_booting)), one(session("s", "launching")).busyWith)
        assertEquals(line("Bash: gh run watch 123"), one(session("s", "busy", "busyWith" to "Bash: gh run watch 123")).busyWith)
        assertEquals(line(kit.word(Str.doing_active)), one(session("s", "busy")).busyWith)
        // Error / Ended.
        assertEquals(line("boom"), one(session("s", "broke", "latestWords" to "boom")).busyWith)
        assertEquals(line(kit.word(Str.doing_fault)), one(session("s", "broke")).busyWith)
        assertEquals(line("**done** it"), one(session("s", "over", "latestWords" to "**done** it")).busyWith)
        assertEquals(line(kit.word(Str.doing_concluded)), one(session("s", "over")).busyWith)
        // Idle with monitors and no agents.
        assertEquals(line(kit.plural(Plural.status_waiting_monitors, 2, 2)), one(session("s", "resting", "monitorsRunning" to 2, "latestWords" to "x")).busyWith)
        assertEquals(line("last"), one(session("s", "resting", "monitorsRunning" to 2, "busyWorkerCount" to 1, "latestWords" to "last")).busyWith)
        // Otherwise.
        assertEquals(line("\n# first line\nsecond"), one(session("s", "resting", "latestWords" to "\n# first line\nsecond")).busyWith)
        assertEquals(line(kit.word(Str.doing_pending)), one(session("s", "resting")).busyWith)
        // A line the host finds nothing readable in: empty.
        assertEquals(line("**"), one(session("s", "resting", "latestWords" to "**")).busyWith)
    }

    /** What the host's [IdentityText.busyWith] says for a session sent as [s] (its block), on the snapshot's default account and providers. */
    private fun blockedLine(h: StateHarness, s: JSONObject): String {
        val w = Decode.chat(s)
        val provider = Decode.backend(StateKit.anthropic()).takeIf { it.ref == w.backendRef }
        val account = Decode.identity(obj("condition" to "fine", "backendRef" to "anthropic"))
        return IdentityText.busyWith(h.platform.strings, w.heldUp!!, account, provider?.name, h.now(), p = provider)
    }

    /** The card's line for [s] alone in a snapshot, with what the host's blocked line would say for it. */
    private fun blockedPair(s: JSONObject): Pair<String, String> {
        val h = StateHarness()
        val activity = one(s, h = h).busyWith
        return blockedLine(h, s) to activity
    }

    private fun assertBlocked(s: JSONObject) { val (expected, actual) = blockedPair(s); assertEquals(expected, actual) }

    @Test fun aBlockedSessionSaysWhy() {
        val limit = obj("cause" to "cap_hit", "content" to "limit hit", "refillTime" to BASE + 3600_000)
        assertBlocked(session("s", "resting", "heldUp" to limit, "latestWords" to "x"))
        // Not when it isn't idle, or it's ended.
        assertEquals(line(kit.word(Str.doing_active)), one(session("s", "busy", "heldUp" to limit)).busyWith)
        assertEquals(line(kit.word(Str.doing_concluded)), one(session("s", "over", "heldUp" to limit)).busyWith)
        // A provider block with no reset holds; so does a model block with none.
        assertBlocked(session("s", "resting", "heldUp" to obj("cause" to "backend", "content" to "t")))
        assertBlocked(session("s", "resting", "heldUp" to obj("cause" to "llm_capped", "content" to "t")))
        // Its provider, by name and as itself.
        val providers = arr(StateKit.anthropic(), provider("ds", "DeepSeek", default = "deepseek-v4"))
        val h = StateHarness()
        val s = session("s", "resting", "backendRef" to "ds", "heldUp" to obj("cause" to "backend", "content" to "t"))
        val ds = Decode.backend(provider("ds", "DeepSeek", default = "deepseek-v4"))
        val account = Decode.identity(obj("condition" to "fine", "backendRef" to "anthropic"))
        assertEquals(
            IdentityText.busyWith(h.platform.strings, Decode.chat(s).heldUp!!, account, "DeepSeek", h.now(), p = ds),
            one(s, h = h, extra = arrayOf("backends" to providers)).busyWith,
        )
        // And the account as it is.
        val h2 = StateHarness()
        val limited = obj("condition" to "capped", "beganTime" to BASE, "cap" to obj("bucket" to "short_window", "refillTime" to BASE + 3_600_000))
        val s2 = session("s", "resting", "heldUp" to limit)
        assertEquals(
            IdentityText.busyWith(h2.platform.strings, Decode.chat(s2).heldUp!!, Decode.identity(limited), "Claude (your subscription)", h2.now(), p = Decode.backend(StateKit.anthropic())),
            one(s2, h = h2, extra = arrayOf("identity" to limited)).busyWith,
        )
    }

    @Test fun aBlockNoLongerHoldsOnceItsResetPassed() {
        val passed = obj("cause" to "cap_hit", "content" to "t", "refillTime" to BASE - 1)
        assertEquals(line("x"), one(session("s", "resting", "heldUp" to passed, "latestWords" to "x")).busyWith)
        assertEquals(line("x"), one(session("s", "resting", "heldUp" to obj("cause" to "llm_capped", "content" to "t", "refillTime" to BASE - 1), "latestWords" to "x")).busyWith)
        // An armed or ready resume still holds.
        assertBlocked(session("s", "resting", "heldUp" to obj("cause" to "cap_hit", "content" to "t", "refillTime" to BASE - 1, "pickUp" to obj("condition" to "scheduled"))))
        assertBlocked(session("s", "resting", "heldUp" to obj("cause" to "cap_hit", "content" to "t", "refillTime" to BASE - 1, "pickUp" to obj("condition" to "due"))))
        // A provider block holds even past its reset.
        assertBlocked(session("s", "resting", "heldUp" to obj("cause" to "backend", "content" to "t", "refillTime" to BASE - 1)))
    }

    @Test fun modelRule() {
        val providers = arr(StateKit.anthropic(), provider("ds", "DeepSeek", default = "deepseek-v4"), provider("bare", "Bare"))
        val named = one(session("s", "resting", "llm" to "claude-opus-5-5"), extra = arrayOf("backends" to providers))
        assertEquals("claude-opus-5-5", named.llm)
        assertFalse(named.modelDefault)
        val viaProvider = one(session("s", "resting", "backendRef" to "ds"), extra = arrayOf("backends" to providers))
        assertEquals("deepseek-v4", viaProvider.llm)
        assertFalse(viaProvider.modelDefault)
        val anth = one(session("s", "resting"), extra = arrayOf("backends" to providers))
        assertEquals(kit.word(Str.llm_standard), anth.llm)
        assertTrue(anth.modelDefault)
        val bare = one(session("s", "resting", "backendRef" to "bare"), extra = arrayOf("backends" to providers))
        assertEquals(kit.word(Str.llm_standard), bare.llm)
        assertTrue(bare.modelDefault)
        val unknown = one(session("s", "resting", "backendRef" to "gone"), extra = arrayOf("backends" to providers))
        assertEquals(kit.word(Str.llm_standard), unknown.llm)
    }

    @Test fun hexAndName() {
        assertEquals("c0", one(session("C0ffee00-1")).tag)
        assertEquals("ab", one(session("--a-b-c")).tag)
        assertEquals("··", one(session("---")).tag)
        assertEquals("Title C0ffee00-1", one(session("C0ffee00-1")).name)
        assertEquals("Fix it", one(session("s", "resting", "heading" to "\n   \n  Fix it  \nmore")).name)
        assertEquals(kit.word(Str.unnamed_chat), one(session("s", "resting", "heading" to "  \n ")).name)
    }

    @Test fun everyFieldIsCarried() {
        val sent = session(
            "s", "resting", "workFolder" to "/w", "workspaceName" to "proj", "startedIn" to "this_app", "askMode" to "plan", "depth" to "high",
            "canSkipAsking" to false, "recentTime" to 77, "contextUsedPercent" to 42.5, "roundLaunchTime" to 9, "waitingCount" to 2, "dollars" to 1.5,
            "tty" to obj("ref" to "t1", "computerCols" to 1, "handsetCols" to 0), "loginScreen" to true, "madeTime" to 3, "busyWorkerCount" to 1,
            "shellsRunning" to 2, "monitorsRunning" to 3, "closedBy" to "you", "canOpenFolder" to false, "beyondWorkspaces" to true, "engine" to "codex",
            "movedFrom" to "a", "movedTo" to "b", "runsAsJob" to "j", "engineBusy" to true, "removeLeavesOpen" to true,
            "engineOutdated" to obj("tally" to "1", "present" to "2"), "died" to obj(), "inquiry" to "q?", "inquiryWords" to "qt",
            "blockedCalls" to 4, "todo" to obj("count" to 3, "finishedCount" to 1, "ongoing" to "x"), "round" to obj("waitedMs" to 5), "pausedAway" to false,
            "verb" to "Pondering", "reviewPrCount" to 6,
        )
        val s = one(sent)
        assertEquals("proj", s.workspace)
        assertEquals("plan", s.permissionLevel)
        assertEquals("high", s.effort)
        assertFalse(s.canSkipAsking)
        assertEquals(77L, s.touchedTime)
        assertEquals(42.5f, s.contextUsedPercent!!, 0.0f)
        assertEquals(9L, s.turnStartedAt)
        assertEquals("/w", s.workFolder)
        assertEquals("this_app", s.startedIn)
        assertEquals(2, s.waitingCount)
        assertEquals("anthropic", s.backendRef)
        assertEquals(1.5, s.dollars!!, 0.0)
        assertEquals("t1", s.tty!!.ref)
        assertTrue(s.loginScreen)
        assertEquals(3L, s.madeTime)
        assertEquals(1, s.busyWorkerCount)
        assertEquals(2, s.shellsRunning)
        assertEquals(3, s.monitorsRunning)
        assertEquals("you", s.closedBy)
        assertFalse(s.canOpenFolder)
        assertTrue(s.beyondWorkspaces)
        assertEquals("codex", s.engine)
        assertEquals("a", s.movedFrom)
        assertEquals("b", s.movedTo)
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
        assertNotNull(Decode.chat(sent).verb)
        assertEquals(Decode.chat(sent).verb, s.verb)
        assertTrue(Decode.chat(sent).reviewPrs > 0)
        assertEquals(Decode.chat(sent).reviewPrs, s.reviewPrs)
        val none = one(session("s", "resting"))
        assertNull(none.verb)
        assertEquals(0, none.reviewPrs)
        assertEquals(0L, none.turnStartedAt)
        assertNull(none.contextUsedPercent)
    }

    @Test fun questionTextOnlyWithoutAskOrMenu() {
        assertEquals("qt", one(session("s", "your_turn", "inquiryWords" to "qt")).questionText)
        assertNull(one(session("s", "your_turn", "inquiryWords" to "qt", "dialog" to menu)).questionText)
        assertNull(one(session("s", "your_turn", "inquiryWords" to "qt"), listOf(approval("1", "s"))).questionText)
    }

    @Test fun orderedByMostRecentActivity() {
        val h = StateHarness()
        h.snap(snapshot(listOf(session("a", "resting", "recentTime" to 1), session("b", "resting", "recentTime" to 3), session("c", "resting", "recentTime" to 2))))
        assertEquals(listOf("b", "c", "a"), h.state.sessions.map { it.ref })
    }

    @Test fun isNewAndRevealOnce() {
        val h = StateHarness()
        h.snap(snapshot(listOf(session("old"))))
        h.msg("""{"topic":"chat.changed","chat":${session("fresh")}}""")
        val fresh = h.state.session("fresh")!!
        assertTrue(fresh.fresh)
        assertTrue(h.state.consumeReveal(fresh))
        assertFalse(h.state.consumeReveal(fresh))
        assertFalse(h.state.consumeReveal(h.state.session("fresh")!!))
        assertFalse(h.state.consumeReveal(h.state.session("old")!!))
        // A replacement's id counts as known.
        h.msg("""{"topic":"chat.changed","chat":${session("rewound")}}""")
        assertTrue(h.state.session("rewound")!!.fresh)
        h.msg("""{"topic":"chat.gone","ref":"old","replacedBy":"rewound"}""")
        assertFalse(h.state.session("rewound")!!.fresh)
    }

    @Test fun approvalOfASessionTwoWays() {
        val h = StateHarness()
        h.snap(snapshot(
            listOf(session("a", "your_turn", "openPermitRefs" to arr("gone", "2")), session("b"), session("c")),
            listOf(approval("1", "a"), approval("2", "a"), approval("3", "b")),
        ))
        assertEquals("first pending of its own ids", "2", h.state.approval("a")!!.ref)
        assertEquals("any pending approval of the session", "3", h.state.approval("b")!!.ref)
        assertNull(h.state.approval("c"))
        assertNull("not a stored session", h.state.approval("x"))
    }

    /**
     * Change 5: a model's own limit is `llm_capped` on the wire (the host's [HoldUp.LLM]). It holds until its reset
     * passes, as a limit does, and only then gives way at the next rebuild. The old word `model` is an unknown kind
     * now, so it holds as any other block does, even past its reset.
     */
    @Test fun change5ModelLimitIsLlmCappedAndHeldUntilItsReset() {
        assertEquals("llm_capped", Decode.chat(session("s", "resting", "heldUp" to obj("cause" to "llm_capped", "content" to "t"))).heldUp!!.cause)
        assertEquals(HoldUp.LLM, Decode.chat(session("s", "resting", "heldUp" to obj("cause" to "llm_capped", "content" to "t"))).heldUp!!.cause)

        // `llm_capped` and a limit behave alike: held before the reset, let go once a rebuild sees it passed.
        for (kind in listOf("llm_capped", HoldUp.CAP)) {
            val h = StateHarness()
            val s = session("s", "resting", "heldUp" to obj("cause" to kind, "content" to "t", "refillTime" to BASE + 10_000), "latestWords" to "x")
            h.snap(snapshot(listOf(s)))
            assertEquals(kind, blockedLine(h, s), h.state.session("s")!!.busyWith)
            h.advance(5_000)
            h.msg("""{"topic":"chat.changed","chat":$s}""")
            assertEquals(kind, blockedLine(h, s), h.state.session("s")!!.busyWith)
            h.slept += 10_000
            h.msg("""{"topic":"chat.changed","chat":$s}""")
            assertEquals(kind, line("x"), h.state.session("s")!!.busyWith)
        }
        // An armed resume keeps it held past its reset, as for a limit.
        assertBlocked(session("s", "resting", "heldUp" to obj("cause" to "llm_capped", "content" to "t", "refillTime" to BASE - 1, "pickUp" to obj("condition" to "scheduled")), "latestWords" to "x"))

        // `model` is no longer a model's limit: an unknown block kind, held even past its reset.
        val old = session("s", "resting", "heldUp" to obj("cause" to "model", "content" to "t", "refillTime" to BASE - 1), "latestWords" to "x")
        assertTrue(Decode.chat(old).heldUp!!.cause != HoldUp.LLM)
        assertBlocked(old)
        assertTrue(one(old).busyWith != line("x"))
        val h = StateHarness()
        val later = session("s", "resting", "heldUp" to obj("cause" to "model", "content" to "t", "refillTime" to BASE + 1000), "latestWords" to "x")
        h.snap(snapshot(listOf(later)))
        h.slept += 5_000
        h.msg("""{"topic":"chat.changed","chat":$later}""")
        assertEquals(blockedLine(h, later), h.state.session("s")!!.busyWith)
    }

    /** Change 9: an isolated session's network and folders, as sent. */
    private val isolated = obj(
        "network" to "lan",
        "directories" to arr(
            obj("location" to "/home/me/Projects/app", "isWritable" to true),
            obj("location" to "/home/me/shared", "isWritable" to false),
        ),
    )

    @Test fun `change 9- a snapshot's isolated session carries its isolation, and one without has null`() {
        val sentWith = session("i", "resting", "isolation" to isolated)
        val sentWithout = session("p", "resting")
        val h = StateHarness()
        h.snap(snapshot(listOf(sentWith, sentWithout)))
        val expected = Decode.chat(sentWith).isolation
        assertNotNull(expected)
        assertEquals(
            Isolation(Isolation.LAN, listOf(IsolatedFolder("/home/me/Projects/app", true), IsolatedFolder("/home/me/shared", false))),
            expected,
        )
        assertEquals(expected, h.state.session("i")!!.isolation)
        assertNull(Decode.chat(sentWithout).isolation)
        assertNull(h.state.session("p")!!.isolation)
    }

    @Test fun `change 9- a session change adding isolation gives it, and one dropping it gives null`() {
        val h = StateHarness()
        val plain = session("s", "resting", "latestWords" to "done")
        h.snap(snapshot(listOf(plain)))
        val first = h.state.session("s")!!
        assertNull(first.isolation)

        val addedSent = session("s", "resting", "latestWords" to "done", "isolation" to isolated)
        h.msg("""{"topic":"chat.changed","chat":$addedSent}""")
        val added = h.state.session("s")!!
        val expected = Decode.chat(addedSent).isolation
        assertNotNull(expected)
        assertEquals(expected, added.isolation)
        // Nothing else about it changes.
        assertEquals(first.copy(isolation = expected), added)

        h.msg("""{"topic":"chat.changed","chat":$plain}""")
        val dropped = h.state.session("s")!!
        assertNull(dropped.isolation)
        assertEquals(first, dropped)
    }

    @Test fun `change 10- a snapshot's session carries its pending name, its name still its heading, and one without has null`() {
        val sentWith = session("r", "your_turn", "heading" to "Old title", "pendingHeading" to "Parser fix")
        val sentWithout = session("p", "your_turn", "heading" to "Other title")
        val h = StateHarness()
        h.snap(snapshot(listOf(sentWith, sentWithout)))
        val expected = Decode.chat(sentWith).pendingHeading
        assertEquals("Parser fix", expected)
        val renamed = h.state.session("r")!!
        assertEquals(expected, renamed.pendingName)
        assertEquals("Old title", renamed.name)
        assertNull(Decode.chat(sentWithout).pendingHeading)
        val other = h.state.session("p")!!
        assertNull(other.pendingName)
        assertEquals("Other title", other.name)
        // The pending name changes nothing else: the same session without it differs only in `pendingName`.
        val bare = StateHarness()
        bare.snap(snapshot(listOf(session("r", "your_turn", "heading" to "Old title"))))
        assertEquals(bare.state.session("r")!!.copy(pendingName = expected), renamed)
    }

    @Test fun `change 10- a session change adding a pending name gives it, and one dropping it gives null`() {
        val h = StateHarness()
        val plain = session("s", "your_turn", "heading" to "Old title", "latestWords" to "done")
        h.snap(snapshot(listOf(plain)))
        val first = h.state.session("s")!!
        assertNull(first.pendingName)
        val order = h.state.sessions.map { it.ref }

        val addedSent = session("s", "your_turn", "heading" to "Old title", "latestWords" to "done", "pendingHeading" to "Parser fix")
        h.msg("""{"topic":"chat.changed","chat":$addedSent}""")
        val added = h.state.session("s")!!
        val expected = Decode.chat(addedSent).pendingHeading
        assertNotNull(expected)
        assertEquals(expected, added.pendingName)
        assertEquals("Old title", added.name)
        // Nothing else about it changes.
        assertEquals(first.copy(pendingName = expected), added)
        assertEquals(order, h.state.sessions.map { it.ref })

        h.msg("""{"topic":"chat.changed","chat":$plain}""")
        val dropped = h.state.session("s")!!
        assertNull(dropped.pendingName)
        assertEquals(first, dropped)
    }
}
