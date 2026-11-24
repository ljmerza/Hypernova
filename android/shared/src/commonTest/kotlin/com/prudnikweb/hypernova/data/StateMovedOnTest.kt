package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.StateKit.approval
import com.prudnikweb.hypernova.data.StateKit.arr
import com.prudnikweb.hypernova.data.StateKit.obj
import com.prudnikweb.hypernova.data.StateKit.session
import com.prudnikweb.hypernova.data.StateKit.snapshot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StateMovedOnTest {
    private val menu = obj("ref" to "m1", "heading" to "Pick one", "alternatives" to arr(obj("caption" to "Yes"), obj("caption" to "No")))

    private fun with(s: JSONObject, visible: Boolean = false): StateHarness = StateHarness(visible = visible).also { it.snap(snapshot(listOf(s))) }
    private fun StateHarness.send(s: JSONObject) = msg("""{"topic":"chat.changed","chat":$s}""")

    // ── idle, coming from working ──

    @Test fun finishedIsSaidAfterOneAndAHalfSeconds() {
        val h = with(session("s", "busy"))
        h.send(session("s", "resting", "latestWords" to "**All** tests pass\nmore", "recentTime" to 500))
        h.advance(1_499)
        assertTrue(h.events.notices.isEmpty())
        h.advance(1)
        val text = readableLine("**All** tests pass\nmore") ?: h.word(Str.notice_finished)
        assertEquals(listOf(Notice("Finished:s:500", Notice.Kind.Finished, "s", "Title s", text)), h.events.notices)
    }

    @Test fun finishedWithoutLastTextAndAsABannerOnScreen() {
        val h = with(session("s", "busy"), visible = true)
        h.send(session("s", "resting", "recentTime" to 500))
        h.advance(1_500)
        assertEquals(listOf(Notice("Finished:s:500", Notice.Kind.Finished, "s", "Title s", h.word(Str.notice_finished))), h.banners())
        assertTrue(h.events.notices.isEmpty())
    }

    @Test fun finishedUsesTheStoredSessionAtTheMomentItIsSaid() {
        val h = with(session("s", "busy"))
        h.send(session("s", "resting", "recentTime" to 500, "latestWords" to "first"))
        h.advance(1_000)
        h.state.patch("s") { it.copy(lastActivityAt = 600, lastText = "later") }
        h.advance(500)
        assertEquals(Notice("Finished:s:600", Notice.Kind.Finished, "s", "Title s", readableLine("later") ?: h.word(Str.notice_finished)), h.events.notices.single())
    }

    @Test fun whatCancelsFinished() {
        // A turn that carries on.
        var h = with(session("s", "busy"))
        h.send(session("s", "resting"))
        h.advance(500)
        h.send(session("s", "busy"))
        h.advance(5_000)
        assertTrue(h.events.notices.isEmpty())
        // Agents still running, monitors running, or blocked when the time comes.
        for (extra in listOf("busyWorkerCount" to 1, "monitorsRunning" to 1, "heldUp" to obj("cause" to "cap_hit", "content" to "t"))) {
            h = with(session("s", "busy"))
            h.send(session("s", "resting"))
            h.state.patch("s") { StateKit.wsession("s", "resting", extra) }
            h.advance(1_500)
            assertTrue(extra.first, h.events.notices.isEmpty())
        }
        // Not from working.
        h = with(session("s", "launching"))
        h.send(session("s", "resting"))
        h.advance(1_500)
        assertTrue(h.events.notices.isEmpty())
        // Forgotten meanwhile.
        h = with(session("s", "busy"))
        h.send(session("s", "resting"))
        h.state.forget("s")
        h.advance(1_500)
        assertTrue(h.events.notices.isEmpty())
    }

    @Test fun finishedOncePerId() {
        val h = with(session("s", "busy"))
        h.send(session("s", "resting", "recentTime" to 500))
        h.advance(1_500)
        h.send(session("s", "busy", "recentTime" to 500))
        h.send(session("s", "resting", "recentTime" to 500))
        h.advance(1_500)
        assertEquals(1, h.events.notices.size)
        h.send(session("s", "busy", "recentTime" to 700))
        h.send(session("s", "resting", "recentTime" to 700))
        h.advance(1_500)
        assertEquals(listOf("Finished:s:500", "Finished:s:700"), h.events.notices.map { it.id })
    }

    // ── needs_you ──

    @Test fun waitingIsSaidAfterOneAndAHalfSeconds() {
        val h = with(session("s", "busy"))
        h.send(session("s", "your_turn", "inquiry" to "Push now?", "recentTime" to 9))
        h.advance(1_499)
        assertTrue(h.events.notices.isEmpty())
        h.advance(1)
        assertEquals(listOf(Notice("Waiting:s:9", Notice.Kind.Waiting, "s", "Title s", "Push now?")), h.events.notices)
    }

    @Test fun waitingTextAndMenu() {
        // The menu's title, and its menu when it has a terminal.
        var h = with(session("s", "busy"))
        h.send(session("s", "your_turn", "dialog" to menu, "tty" to obj("ref" to "t1", "computerCols" to 1, "handsetCols" to 0), "recentTime" to 9))
        h.advance(1_500)
        val n = h.events.notices.single()
        assertEquals("Pick one", n.text)
        assertEquals("m1", n.menu!!.id)
        // No terminal: no menu.
        h = with(session("s", "busy"))
        h.send(session("s", "your_turn", "dialog" to menu, "recentTime" to 9))
        h.advance(1_500)
        assertNull(h.events.notices.single().menu)
        // A Codex session: no menu.
        h = with(session("s", "busy"))
        h.send(session("s", "your_turn", "dialog" to menu, "engine" to "codex", "tty" to obj("ref" to "t1"), "recentTime" to 9))
        h.advance(1_500)
        assertNull(h.events.notices.single().menu)
        // Neither: the default words.
        h = with(session("s", "resting"))
        h.send(session("s", "your_turn"))
        h.advance(1_500)
        assertEquals(h.word(Str.notice_waiting), h.events.notices.single().text)
    }

    @Test fun whatCancelsWaiting() {
        // An approval arriving with the wait.
        var h = with(session("s", "busy"))
        h.send(session("s", "your_turn"))
        h.msg("""{"topic":"permit.opened","permit":${approval("1", "s")}}""")
        h.advance(1_500)
        assertTrue(h.events.notices.isEmpty())
        // No longer needs_you.
        h = with(session("s", "busy"))
        h.send(session("s", "your_turn"))
        h.advance(1_000)
        h.send(session("s", "busy"))
        h.advance(1_000)
        assertTrue(h.events.notices.isEmpty())
    }

    @Test fun waitingOncePerId() {
        val h = with(session("s", "busy"))
        h.send(session("s", "your_turn", "recentTime" to 9))
        h.advance(1_500)
        h.send(session("s", "busy", "recentTime" to 9))
        h.send(session("s", "your_turn", "recentTime" to 9))
        h.advance(1_500)
        assertEquals(1, h.events.notices.size)
    }

    // ── error ──

    @Test fun errorIsSaidAtOnceEachTime() {
        val h = with(session("s", "busy"))
        h.send(session("s", "broke", "latestWords" to "crashed", "recentTime" to 4))
        assertEquals(listOf(Notice("error:s:4", Notice.Kind.Error, "s", "Title s", "crashed")), h.events.notices)
        h.send(session("s", "busy", "recentTime" to 4))
        h.send(session("s", "broke", "recentTime" to 4))
        assertEquals(Notice("error:s:4", Notice.Kind.Error, "s", "Title s", h.word(Str.activity_error)), h.events.notices.last())
        assertEquals(2, h.events.notices.size)
    }

    @Test fun errorWhenBlockedIsNotSaid() {
        val h = with(session("s", "busy"))
        h.send(session("s", "broke", "heldUp" to obj("cause" to "cap_hit", "content" to "t")))
        assertTrue(h.events.notices.isEmpty())
    }

    @Test fun sameStateOrNewSessionsSayNothing() {
        val h = with(session("s", "busy"))
        h.send(session("s", "busy", "busyWith" to "more"))
        h.send(session("n", "broke"))
        h.advance(5_000)
        assertTrue(h.events.notices.isEmpty())
    }

    @Test fun answersOfRequestsSayNothing() {
        val h = with(session("s", "busy"))
        h.state.sessionFrom(JSONObject().put("chat", session("s", "broke")))
        h.state.sessionFrom(JSONObject().put("chat", session("s", "resting")))
        h.advance(5_000)
        assertTrue(h.events.notices.isEmpty())
    }

    // ── Asked again ──

    @Test fun askedAgainAfterASnapshot() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(listOf(session("s", "your_turn", "recentTime" to 3)), listOf(approval("1", "s"))))
        h.events.notices.clear()
        h.snap(snapshot(listOf(session("s", "your_turn", "recentTime" to 3, "inquiry" to "Go on?"))))
        assertEquals(listOf(Notice("Waiting:s:3", Notice.Kind.Waiting, "s", "Title s", "Go on?")), h.events.notices)
        // Once per id.
        h.snap(snapshot(listOf(session("s", "your_turn", "recentTime" to 3)), listOf(approval("2", "s"))))
        h.snap(snapshot(listOf(session("s", "your_turn", "recentTime" to 3))))
        assertEquals(1, h.events.notices.size)
    }

    @Test fun askedAgainOnlyWhenNeedsYouWithNoneLeft() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(listOf(session("s", "your_turn"), session("t", "your_turn")), listOf(approval("1", "s"), approval("2", "t"))))
        h.events.notices.clear()
        h.snap(snapshot(listOf(session("s", "busy"), session("t", "your_turn")), listOf(approval("3", "t"))))
        assertTrue(h.events.notices.isEmpty())
    }
}
