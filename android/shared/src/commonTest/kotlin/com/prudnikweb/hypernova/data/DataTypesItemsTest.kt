package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataTypesItemsTest {

    // ── Mac and battery ──

    @Test fun macDefaultsAndConstants() {
        val m = Mac("n", true, Mac.VIA_LOCAL)
        assertNull(m.url); assertNull(m.daemonVersion); assertNull(m.claudeVersion); assertNull(m.battery)
        assertEquals("darwin", m.platform); assertNull(m.browseOutsideProjects); assertNull(m.update); assertNull(m.debug)
        assertEquals(emptyMap<String, String>(), m.unavailable)
        assertEquals("darwin", Mac.DARWIN)
        assertEquals("linux", Mac.LINUX)
        assertEquals("openWindow", Mac.FEATURE_OPEN_WINDOW)
        assertEquals("local", Mac.VIA_LOCAL)
        assertEquals("remote", Mac.VIA_REMOTE)
        assertNull(MacBattery(50, false, false).minutesLeft)
    }

    @Test fun isMacAndHas() {
        val m = Mac("n", true, Mac.VIA_REMOTE)
        assertTrue(m.isMac)
        assertFalse(m.copy(platform = Mac.LINUX).isMac)
        assertTrue(m.copy(platform = "win32").isMac)
        assertTrue(m.copy(platform = "").isMac)
        assertTrue(m.has(Mac.FEATURE_OPEN_WINDOW))
        val off = m.copy(unavailable = mapOf(Mac.FEATURE_OPEN_WINDOW to "not on Linux"))
        assertFalse(off.has(Mac.FEATURE_OPEN_WINDOW))
        assertTrue(off.has("other"))
    }

    @Test fun battery() {
        assertTrue(MacBattery(50, false, false).draining)
        assertFalse(MacBattery(50, true, false).draining)
        assertFalse(MacBattery(50, false, true).draining)
        assertTrue(MacBattery(20, false, false).low)
        assertFalse(MacBattery(21, false, false).low)
        assertFalse(MacBattery(20, true, false).low)
        assertFalse(MacBattery(5, false, true).low)
        assertTrue(MacBattery(9, false, false).critical)
        assertFalse(MacBattery(10, false, false).critical)
        assertTrue(MacBattery(10, false, false).low)
        assertFalse(MacBattery(5, true, false).critical)
        assertFalse(MacBattery(5, false, true).critical)
    }

    // ── Item.User ──

    @Test fun userDefaults() {
        val u = Item.User("k", "t")
        assertNull(u.status); assertEquals(emptyList<Attachment>(), u.files); assertNull(u.command)
        assertEquals(emptyList<CommandOutput>(), u.output); assertEquals(0L, u.sentAt)
        assertNull(u.waitingId); assertNull(u.heldId); assertNull(u.queueId); assertFalse(u.editing)
    }

    @Test fun userRules() {
        data class Row(val s: SendStatus?, val pending: Boolean, val queued: Boolean, val waiting: Boolean, val held: Boolean)
        val rows = listOf(
            Row(null, false, false, false, false),
            Row(SendStatus.Sending, true, false, false, false),
            Row(SendStatus.QueuedStep, true, true, false, false),
            Row(SendStatus.QueuedReply, true, true, false, false),
            Row(SendStatus.WaitingMac, true, false, true, false),
            Row(SendStatus.SessionGone, true, false, true, false),
            Row(SendStatus.Held, true, false, false, true),
        )
        for (r in rows) {
            val u = Item.User("k", "t", status = r.s)
            assertEquals("${r.s}", r.pending, u.pending)
            assertEquals("${r.s}", r.queued, u.queued)
            assertEquals("${r.s}", r.waiting, u.waiting)
            assertEquals("${r.s}", r.held, u.held)
            assertEquals("${r.s}", r.waiting || r.held, u.changeable)
            assertTrue(u.copy(queueId = "q").changeable)
        }
    }

    @Test fun userCommandType() {
        val u = Item.User("k", "!ls", command = CommandRun.typed("!ls"))
        assertEquals(CommandKind.Bash, u.command?.type)
    }

    // ── Item.Approval ──

    @Test fun approvalDefaults() {
        val a = Item.Approval("k", "Bash", "ls", "why")
        assertNull(a.resolved); assertNull(a.approvalId); assertEquals(ApprovalKind.Tool, a.kind)
        assertTrue(a.canAlways); assertFalse(a.canSession); assertEquals(emptyList<Question>(), a.questions)
        assertNull(a.plan); assertNull(a.expiresAt); assertNull(a.by); assertFalse(a.partial); assertNull(a.agent)
        assertNull(a.change); assertFalse(a.autoDeny); assertEquals(emptyList<String>(), a.alwaysRules)
        assertNull(a.alwaysScope); assertNull(a.why)
    }

    @Test fun autoDenyIn() {
        val a = Item.Approval("k", "Bash", "ls", "why", expiresAt = 1000L, autoDeny = true)
        assertEquals(400L, a.autoDenyIn(600L))
        assertEquals(1L, a.autoDenyIn(999L))
        assertNull(a.autoDenyIn(1000L))
        assertNull(a.autoDenyIn(1001L))
        assertNull(a.copy(autoDeny = false).autoDenyIn(600L))
        assertNull(a.copy(expiresAt = null).autoDenyIn(600L))
        // Never throws, even at the extremes.
        assertEquals(Long.MAX_VALUE, a.copy(expiresAt = Long.MAX_VALUE).autoDenyIn(Long.MIN_VALUE))
    }

    // ── Other rows' defaults ──

    @Test fun otherRowDefaults() {
        Item.Assistant("k", "t").let { assertFalse(it.streaming); assertEquals(emptyList<Int>(), it.ports) }
        Item.Tool("k", "Read", "f").let {
            assertNull(it.path); assertFalse(it.running); assertFalse(it.failed); assertNull(it.error)
            assertEquals(emptyList<Int>(), it.ports); assertNull(it.server)
        }
        Item.Terminal("k", "ls", emptyList(), false, 0, 1L).let {
            assertNull(it.startedAt); assertEquals(emptyList<Int>(), it.ports); assertFalse(it.stopped)
        }
        Item.Diff("k", "f", 1, 2, emptyList()).let { assertNull(it.path); assertNull(it.verb) }
        Item.Thinking("k", 3).let { assertFalse(it.ongoing); assertNull(it.tookMs) }
        Item.Notice("k", "t", Tone.Info).let { assertNull(it.command); assertNull(it.blocker) }
        val av = AgentView("i", "l", "t", AgentState.Done, null, 0L, null, null, null, null)
        assertFalse(av.asking); assertEquals(0, av.depth); assertNull(av.phase)
        assertEquals(emptyList<AgentView>(), Item.AgentCard("k", av).nested)
        val items: List<Item> = listOf(Item.Assistant("a", ""), Item.Result("r", true, null, null, null, null))
        assertEquals(listOf("a", "r"), items.map { it.key })
    }

    @Test fun workflowViewDefaults() {
        val w = WorkflowView("i", "n", null, AgentState.Running, 0L, null, null, 2, 1, emptyList())
        assertEquals(0, w.finished)
        assertEquals(emptyList<AgentView>(), w.loose)
    }

    @Test fun agentViewRunning() {
        for (st in AgentState.entries) {
            val av = AgentView("i", "l", "t", st, null, 0L, null, null, null, null)
            assertEquals(st == AgentState.Running, av.running)
        }
    }

    // ── Enum order ──

    @Test fun enumOrder() {
        assertEquals(listOf(ApprovalKind.Tool, ApprovalKind.Question, ApprovalKind.Plan), ApprovalKind.entries)
        assertEquals(listOf(Tone.Info, Tone.Warn, Tone.Error), Tone.entries)
        assertEquals(listOf(CommandKind.Local, CommandKind.Skill, CommandKind.Prompt, CommandKind.Bash), CommandKind.entries)
        assertEquals(
            listOf(SendStatus.Sending, SendStatus.QueuedStep, SendStatus.QueuedReply, SendStatus.WaitingMac, SendStatus.SessionGone, SendStatus.Held),
            SendStatus.entries,
        )
        assertEquals(listOf(AgentState.Running, AgentState.Done, AgentState.Failed, AgentState.Stopped), AgentState.entries)
        assertEquals(listOf(PhaseState.Waiting, PhaseState.Live, PhaseState.Done, PhaseState.Failed), PhaseState.entries)
        assertEquals(
            listOf(
                Resolution.Allowed, Resolution.AllowedAlways, Resolution.AllowedSession, Resolution.Denied, Resolution.TimedOut,
                Resolution.Answered, Resolution.PlanApproved, Resolution.KeptPlanning, Resolution.AnsweredOnMac,
                Resolution.AnsweredElsewhere, Resolution.Closed,
            ),
            Resolution.entries,
        )
    }

    @Test fun dataClassEquality() {
        assertEquals(DiffLine('+', "a"), DiffLine('+', "a"))
        assertEquals(Question("q", "h", false, listOf(Question.Option("l", null))), Question("q", "h", false, listOf(Question.Option("l", null))))
        assertEquals(Item.User("k", "t"), Item.User("k", "t"))
    }

    // ── Change 2: a chart on a tool row ──

    @Test fun toolChartDefaultsToNull() {
        assertNull(Item.Tool("k", "Read", "f").chart)
        assertNull(Item.Tool(key = "k", verb = "Read", target = "f", server = "s").chart)
        // Every earlier positional argument still means what it did.
        val t = Item.Tool("k", "Run", "t", "p", true, true, "e", listOf(3000), "s")
        assertEquals("s", t.server)
        assertNull(t.chart)
    }

    @Test fun toolChartIsLastParameterAfterServer() {
        val c = chartForTests("a")
        val t = Item.Tool("k", "Chart", "t", "p", false, false, null, listOf(1), "s", c)
        assertEquals("s", t.server)
        assertEquals(c, t.chart)
    }

    @Test fun toolChartIsPartOfEquality() {
        val plain = Item.Tool("k", "Chart", "t", server = "s")
        val withChart = Item.Tool("k", "Chart", "t", server = "s", chart = chartForTests("a"))
        assertEquals(chartForTests("a"), withChart.chart)
        assertFalse(plain == withChart)
        assertFalse(withChart == Item.Tool("k", "Chart", "t", server = "s", chart = chartForTests("b")))
        assertEquals(plain, withChart.copy(chart = null))
        assertEquals(plain.hashCode(), withChart.copy(chart = null).hashCode())
        assertEquals(withChart, plain.copy(chart = chartForTests("a")))
    }

    @Test fun toolChartKeepsKey() {
        val plain = Item.Tool("k", "Chart", "t")
        val withChart = plain.copy(chart = chartForTests("a"))
        assertEquals(plain.key, withChart.key)
        assertEquals("k", (withChart as Item).key)
    }
}
