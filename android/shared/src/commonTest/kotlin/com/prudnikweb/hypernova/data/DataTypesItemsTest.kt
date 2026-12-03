package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataTypesItemsTest {

    // ── Computer and power ──

    @Test fun macDefaultsAndConstants() {
        val m = Computer("n", true, Computer.OVER_LOCAL)
        assertNull(m.link); assertNull(m.release); assertNull(m.claudeRelease); assertNull(m.power)
        assertEquals("darwin", m.os); assertNull(m.browseOutsideWorkspaces); assertNull(m.update); assertNull(m.debug)
        assertEquals(emptyMap<String, String>(), m.missingFeatures)
        assertEquals("darwin", Computer.DARWIN)
        assertEquals("linux", Computer.LINUX)
        assertEquals("showWindow", Computer.FEATURE_RAISE_WINDOW)
        assertEquals("local", Computer.OVER_LOCAL)
        assertEquals("remote", Computer.OVER_REMOTE)
        assertNull(Power(50, false, false).runtimeLeft)
    }

    @Test fun isMacAndHas() {
        val m = Computer("n", true, Computer.OVER_REMOTE)
        assertTrue(m.onDarwin)
        assertFalse(m.copy(os = Computer.LINUX).onDarwin)
        assertTrue(m.copy(os = "win32").onDarwin)
        assertTrue(m.copy(os = "").onDarwin)
        assertTrue(m.offers(Computer.FEATURE_RAISE_WINDOW))
        val off = m.copy(missingFeatures = mapOf(Computer.FEATURE_RAISE_WINDOW to "not on Linux"))
        assertFalse(off.offers(Computer.FEATURE_RAISE_WINDOW))
        assertTrue(off.offers("other"))
    }

    @Test fun battery() {
        assertTrue(Power(50, false, false).onBattery)
        assertFalse(Power(50, true, false).onBattery)
        assertFalse(Power(50, false, true).onBattery)
        assertTrue(Power(20, false, false).weak)
        assertFalse(Power(21, false, false).weak)
        assertFalse(Power(20, true, false).weak)
        assertFalse(Power(5, false, true).weak)
        assertTrue(Power(9, false, false).nearlyEmpty)
        assertFalse(Power(10, false, false).nearlyEmpty)
        assertTrue(Power(10, false, false).weak)
        assertFalse(Power(5, true, false).nearlyEmpty)
        assertFalse(Power(5, false, true).nearlyEmpty)
    }

    // ── Post.Mine ──

    @Test fun userDefaults() {
        val u = Post.Mine("k", "t")
        assertNull(u.delivery); assertEquals(emptyList<Enclosure>(), u.documents); assertNull(u.invocation)
        assertEquals(emptyList<ShortcutPrintout>(), u.printout); assertEquals(0L, u.deliveredAt)
        assertNull(u.pendingId); assertNull(u.heldId); assertNull(u.queueId); assertFalse(u.editing)
    }

    @Test fun userRules() {
        data class Row(val s: Delivery?, val pending: Boolean, val queued: Boolean, val waiting: Boolean, val held: Boolean)
        val rows = listOf(
            Row(null, false, false, false, false),
            Row(Delivery.Delivering, true, false, false, false),
            Row(Delivery.UpcomingStep, true, true, false, false),
            Row(Delivery.UpcomingReply, true, true, false, false),
            Row(Delivery.AwaitingComputer, true, false, true, false),
            Row(Delivery.ChatGone, true, false, true, false),
            Row(Delivery.Held, true, false, false, true),
        )
        for (r in rows) {
            val u = Post.Mine("k", "t", delivery = r.s)
            assertEquals("${r.s}", r.pending, u.notSent)
            assertEquals("${r.s}", r.queued, u.linedUp)
            assertEquals("${r.s}", r.waiting, u.pending)
            assertEquals("${r.s}", r.held, u.held)
            assertEquals("${r.s}", r.waiting || r.held, u.changeable)
            assertTrue(u.copy(queueId = "q").changeable)
        }
    }

    @Test fun userCommandType() {
        val u = Post.Mine("k", "!ls", invocation = ShortcutCall.fromText("!ls"))
        assertEquals(ShortcutKind.ShellCommand, u.invocation?.variety)
    }

    // ── Post.Permit ──

    @Test fun approvalDefaults() {
        val a = Post.Permit("k", "Bash", "ls", "why")
        assertNull(a.settled); assertNull(a.permitId); assertEquals(PermitKind.Call, a.category)
        assertTrue(a.canRemember); assertFalse(a.canForChat); assertEquals(emptyList<Inquiry>(), a.inquiries)
        assertNull(a.proposal); assertNull(a.lapseTime); assertNull(a.actor); assertFalse(a.incomplete); assertNull(a.worker)
        assertNull(a.editLines); assertFalse(a.autoDeny); assertEquals(emptyList<String>(), a.alwaysRules)
        assertNull(a.alwaysScope); assertNull(a.why)
    }

    @Test fun autoDenyIn() {
        val a = Post.Permit("k", "Bash", "ls", "why", lapseTime = 1000L, autoDeny = true)
        assertEquals(400L, a.autoDenyIn(600L))
        assertEquals(1L, a.autoDenyIn(999L))
        assertNull(a.autoDenyIn(1000L))
        assertNull(a.autoDenyIn(1001L))
        assertNull(a.copy(autoDeny = false).autoDenyIn(600L))
        assertNull(a.copy(lapseTime = null).autoDenyIn(600L))
        // Never throws, even at the extremes.
        assertEquals(Long.MAX_VALUE, a.copy(lapseTime = Long.MAX_VALUE).autoDenyIn(Long.MIN_VALUE))
    }

    // ── Other rows' defaults ──

    @Test fun otherRowDefaults() {
        Post.Reply("k", "t").let { assertFalse(it.stillComing); assertEquals(emptyList<Int>(), it.servesOn) }
        Post.Call("k", "Read", "f").let {
            assertNull(it.location); assertFalse(it.inFlight); assertFalse(it.broke); assertNull(it.trouble)
            assertEquals(emptyList<Int>(), it.servesOn); assertNull(it.server)
        }
        Post.Shell("k", "ls", emptyList(), false, 0, 1L).let {
            assertNull(it.launchTime); assertEquals(emptyList<Int>(), it.servesOn); assertFalse(it.halted)
        }
        Post.Patch("k", "f", 1, 2, emptyList()).let { assertNull(it.location); assertNull(it.action) }
        Post.Musing("k", 3).let { assertFalse(it.stillGoing); assertNull(it.spentMs) }
        Post.Alert("k", "t", Mood.Plain).let { assertNull(it.invocation); assertNull(it.holdup) }
        val av = WorkerView("i", "l", "t", WorkerState.Finished, null, 0L, null, null, null, null)
        assertFalse(av.waitsOnYou); assertEquals(0, av.level); assertNull(av.stage)
        assertEquals(emptyList<WorkerView>(), Post.WorkerCard("k", av).under)
        val items: List<Post> = listOf(Post.Reply("a", ""), Post.RoundEnd("r", true, null, null, null, null))
        assertEquals(listOf("a", "r"), items.map { it.rowId })
    }

    @Test fun workflowViewDefaults() {
        val w = PipelineView("i", "n", null, WorkerState.InFlight, 0L, null, null, 2, 1, emptyList())
        assertEquals(0, w.finished)
        assertEquals(emptyList<WorkerView>(), w.unstaged)
    }

    @Test fun agentViewRunning() {
        for (st in WorkerState.entries) {
            val av = WorkerView("i", "l", "t", st, null, 0L, null, null, null, null)
            assertEquals(st == WorkerState.InFlight, av.inFlight)
        }
    }

    // ── Enum order ──

    @Test fun enumOrder() {
        assertEquals(listOf(PermitKind.Call, PermitKind.Inquiry, PermitKind.Proposal), PermitKind.entries)
        assertEquals(listOf(Mood.Plain, Mood.Alert, Mood.Broke), Mood.entries)
        assertEquals(listOf(ShortcutKind.Native, ShortcutKind.Ability, ShortcutKind.WordsSent, ShortcutKind.ShellCommand), ShortcutKind.entries)
        assertEquals(
            listOf(Delivery.Delivering, Delivery.UpcomingStep, Delivery.UpcomingReply, Delivery.AwaitingComputer, Delivery.ChatGone, Delivery.Held),
            Delivery.entries,
        )
        assertEquals(listOf(WorkerState.InFlight, WorkerState.Finished, WorkerState.Broke, WorkerState.Halted), WorkerState.entries)
        assertEquals(listOf(StageState.QueuedUp, StageState.Running, StageState.Finished, StageState.Broke), StageState.entries)
        assertEquals(
            listOf(
                Settlement.Granted, Settlement.Remembered, Settlement.GrantedForChat, Settlement.Refused, Settlement.Lapsed,
                Settlement.Replied, Settlement.WentAhead, Settlement.KeptDrafting, Settlement.RepliedOnComputer,
                Settlement.RepliedElsewhere, Settlement.Shut,
            ),
            Settlement.entries,
        )
    }

    @Test fun dataClassEquality() {
        assertEquals(PatchLine('+', "a"), PatchLine('+', "a"))
        assertEquals(Inquiry("q", "h", false, listOf(Inquiry.Choice("l", null))), Inquiry("q", "h", false, listOf(Inquiry.Choice("l", null))))
        assertEquals(Post.Mine("k", "t"), Post.Mine("k", "t"))
    }

    // ── Change 2: a chart on a tool row ──

    @Test fun toolChartDefaultsToNull() {
        assertNull(Post.Call("k", "Read", "f").chart)
        assertNull(Post.Call(rowId = "k", action = "Read", aim = "f", server = "s").chart)
        // Every earlier positional argument still means what it did.
        val t = Post.Call("k", "Run", "t", "p", true, true, "e", listOf(3000), "s")
        assertEquals("s", t.server)
        assertNull(t.chart)
    }

    @Test fun toolChartIsLastParameterAfterServer() {
        val c = chartForTests("a")
        val t = Post.Call("k", "Chart", "t", "p", false, false, null, listOf(1), "s", c)
        assertEquals("s", t.server)
        assertEquals(c, t.chart)
    }

    @Test fun toolChartIsPartOfEquality() {
        val plain = Post.Call("k", "Chart", "t", server = "s")
        val withChart = Post.Call("k", "Chart", "t", server = "s", chart = chartForTests("a"))
        assertEquals(chartForTests("a"), withChart.chart)
        assertFalse(plain == withChart)
        assertFalse(withChart == Post.Call("k", "Chart", "t", server = "s", chart = chartForTests("b")))
        assertEquals(plain, withChart.copy(chart = null))
        assertEquals(plain.hashCode(), withChart.copy(chart = null).hashCode())
        assertEquals(withChart, plain.copy(chart = chartForTests("a")))
    }

    @Test fun toolChartKeepsKey() {
        val plain = Post.Call("k", "Chart", "t")
        val withChart = plain.copy(chart = chartForTests("a"))
        assertEquals(plain.rowId, withChart.rowId)
        assertEquals("k", (withChart as Post).rowId)
    }

    @Test fun alertHaltedByDefaultsToNull() {
        assertNull(Post.Alert("k", "Stopped", Mood.Plain).haltedBy)
        assertNull(Post.Alert("k", "Stopped", Mood.Plain, "/stop", "h").haltedBy)
    }

    @Test fun alertHaltedByIsLastParameterAndPartOfEquality() {
        val plain = Post.Alert("k", "Stopped", Mood.Plain, "/stop", "h")
        val byPerson = Post.Alert("k", "Stopped", Mood.Plain, "/stop", "h", "person")
        assertEquals("person", byPerson.haltedBy)
        assertEquals("person", plain.copy(haltedBy = "person").haltedBy)
        assertFalse(plain == byPerson)
        assertFalse(byPerson == byPerson.copy(haltedBy = "claude_code"))
        assertEquals(plain, byPerson.copy(haltedBy = null))
        assertEquals(plain.hashCode(), byPerson.copy(haltedBy = null).hashCode())
        assertEquals(byPerson, plain.copy(haltedBy = "person"))
    }

    @Test fun alertHaltedByChangesNothingElse() {
        val plain = Post.Alert("row-7", "Turn stopped", Mood.Alert, invocation = "/stop", holdup = "hold-1")
        val other = Post.Alert("row-7", "Turn stopped", Mood.Alert, invocation = "/stop", holdup = "hold-1", haltedBy = "other_chat")
        assertEquals("row-7", other.rowId)
        assertEquals("Turn stopped", other.content)
        assertEquals(Mood.Alert, other.mood)
        assertEquals("/stop", other.invocation)
        assertEquals("hold-1", other.holdup)
        assertEquals("other_chat", other.haltedBy)
        assertEquals(plain.rowId, other.rowId)
        assertEquals("row-7", (other as Post).rowId)
        // A word a newer server may add is kept exactly as sent.
        assertEquals("some_new_word", plain.copy(haltedBy = "some_new_word").haltedBy)
        assertEquals("unclear", plain.copy(haltedBy = "unclear").haltedBy)
    }
}
