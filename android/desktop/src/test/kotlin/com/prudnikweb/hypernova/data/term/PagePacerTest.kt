package com.prudnikweb.hypernova.data.term

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FakeClock : PageClock {
    val posted = ArrayList<() -> Unit>()
    val timers = ArrayList<Pair<Long, () -> Unit>>()

    override fun post(block: () -> Unit) { posted.add(block) }

    override fun postDelayed(ms: Long, block: () -> Unit): () -> Unit {
        val t = ms to block
        timers.add(t)
        return { timers.remove(t) }
    }

    fun runPosted() {
        while (posted.isNotEmpty()) posted.removeAt(0)()
    }

    fun fireTimers() {
        val due = timers.toList()
        timers.clear()
        due.forEach { it.second() }
    }
}

class PagePacerTest {
    private val clock = FakeClock()
    private val calls = ArrayList<List<String>>()
    private val pacer = PagePacer(clock, { calls.add(it) })
    private val queue = PageQueue()

    init { pacer.current(queue) }

    @Test fun onlyOneCallInFlightAndTheRestGoesInTheNext() {
        queue.text("a"); pacer.wake(); clock.runPosted()
        assertEquals(listOf(listOf("ta")), calls)
        queue.text("b"); pacer.wake(); clock.runPosted()
        queue.text("c"); pacer.wake(); clock.runPosted()
        assertEquals(1, calls.size)
        pacer.took(); clock.runPosted()
        assertEquals(listOf(listOf("ta"), listOf("tb", "tc")), calls)
    }

    @Test fun tookRunsTheNextAndNothingWaitingEndsIt() {
        queue.text("a"); pacer.wake(); clock.runPosted()
        pacer.took(); clock.runPosted()
        assertEquals(1, calls.size)
        queue.text("b"); pacer.wake(); clock.runPosted()
        assertEquals(2, calls.size)
    }

    @Test fun wakePostsOnce() {
        pacer.wake(); pacer.wake(); pacer.wake()
        assertEquals(1, clock.posted.size)
        clock.runPosted()
        pacer.wake()
        assertEquals(1, clock.posted.size)
    }

    @Test fun stuckTimerFreesIt() {
        queue.text("a"); pacer.wake(); clock.runPosted()
        assertEquals(1, clock.timers.size)
        assertEquals(2000L, clock.timers[0].first)
        queue.text("b"); pacer.wake(); clock.runPosted()
        assertEquals(1, calls.size)
        clock.fireTimers(); clock.runPosted()
        assertEquals(listOf(listOf("ta"), listOf("tb")), calls)
    }

    @Test fun tookCancelsTheStuckTimer() {
        queue.text("a"); pacer.wake(); clock.runPosted()
        pacer.took(); clock.runPosted()
        assertTrue(clock.timers.isEmpty())
    }

    @Test fun staleTimerDoesNotFreeANewerCall() {
        queue.text("a"); pacer.wake(); clock.runPosted()
        val stale = clock.timers.single().second
        pacer.took(); clock.runPosted()
        queue.text("b"); pacer.wake(); clock.runPosted()
        stale()
        queue.text("c"); pacer.wake(); clock.runPosted()
        assertEquals(2, calls.size)
    }

    @Test fun nullQueueDoesNothing() {
        pacer.current(null)
        queue.text("a")
        pacer.wake(); clock.runPosted()
        assertTrue(calls.isEmpty())
        assertTrue(clock.timers.isEmpty())
    }
}
