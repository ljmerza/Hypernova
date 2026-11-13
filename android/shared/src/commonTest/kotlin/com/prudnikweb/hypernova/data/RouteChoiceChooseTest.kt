@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.prudnikweb.hypernova.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteChoiceChooseTest {

    @Test
    fun noCandidatesNoProbe() = runTest {
        var called = false
        assertNull(RoutePolicy.choose(emptyList()) { called = true; true })
        assertFalse(called)
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test
    fun quickestWins() = runTest {
        val r = RoutePolicy.choose(listOf("10.0.0.2", "10.0.0.3", "10.0.0.4")) { c ->
            when (c) {
                "10.0.0.2" -> { delay(300); true }
                "10.0.0.3" -> { delay(50); true }
                else -> { delay(10); false }
            }
        }
        assertEquals("10.0.0.3", r)
        assertEquals(50L, testScheduler.currentTime)
    }

    @Test
    fun alwaysThrowingProbeGivesNull() = runTest {
        assertNull(RoutePolicy.choose(listOf("a", "b")) { throw IllegalStateException("no") })
    }

    @Test
    fun slowProbeTimesOut() = runTest {
        assertNull(RoutePolicy.choose(listOf("a"), timeoutMs = 100) { delay(10_000); true })
        assertEquals(100L, testScheduler.currentTime)
    }

    @Test
    fun nobodyAnswersNullOnceAllFinished() = runTest {
        assertNull(RoutePolicy.choose(listOf("a", "b", "c")) { c -> delay(if (c == "b") 700L else 200L); false })
        assertEquals(700L, testScheduler.currentTime)
    }

    @Test
    fun tenCandidatesThreeAtATimeInOrder() = runTest {
        val cands = (1..10).map { "10.0.0.$it" }
        val started = mutableListOf<String>()
        var running = 0
        var most = 0
        val r = RoutePolicy.choose(cands, parallel = 3) { c ->
            started += c
            running++
            most = maxOf(most, running)
            try {
                delay(100)
                c == "10.0.0.10"
            } finally {
                running--
            }
        }
        assertEquals("10.0.0.10", r)
        assertEquals(cands, started)
        assertEquals(3, most)
        assertEquals(400L, testScheduler.currentTime) // four waves of 100 ms
    }

    @Test
    fun nextStartsAsSoonAsOneFinishes() = runTest {
        val startedAt = mutableMapOf<String, Long>()
        val r = RoutePolicy.choose(listOf("a", "b", "c"), parallel = 2) { c ->
            startedAt[c] = testScheduler.currentTime
            delay(if (c == "a") 30L else 200L)
            c == "c"
        }
        assertEquals("c", r)
        assertEquals(mapOf("a" to 0L, "b" to 0L, "c" to 30L), startedAt)
    }

    @Test
    fun parallelBelowOneCountsAsOne() = runTest {
        var running = 0
        var most = 0
        val started = mutableListOf<String>()
        val r = RoutePolicy.choose(listOf("a", "b", "c"), timeoutMs = 1_000, parallel = 0) { c ->
            started += c; running++; most = maxOf(most, running)
            try { delay(10); c == "c" } finally { running-- }
        }
        assertEquals("c", r)
        assertEquals(1, most)
        assertEquals(listOf("a", "b", "c"), started)
        assertEquals("a", RoutePolicy.choose(listOf("a"), parallel = -5) { true })
    }

    @Test
    fun losersSeeTheirCancellation() = runTest {
        val cancelled = mutableSetOf<String>()
        val started = mutableSetOf<String>()
        val r = RoutePolicy.choose(listOf("slow1", "fast", "slow2", "waiting"), parallel = 3) { c ->
            started += c
            try {
                if (c == "fast") { delay(10); true } else { delay(3_000); true }
            } catch (e: CancellationException) {
                cancelled += c
                throw e
            }
        }
        assertEquals("fast", r)
        assertEquals(setOf("slow1", "slow2"), cancelled)
        assertEquals(10L, testScheduler.currentTime)
        // "waiting" was still waiting for a slot when "fast" won: it is cancelled before it ever starts.
        assertEquals(setOf("slow1", "fast", "slow2"), started)
    }

    @Test
    fun waitingCandidatesNeverStartAfterAWin() = runTest {
        val started = mutableListOf<String>()
        val r = RoutePolicy.choose(listOf("a", "b", "c", "d"), parallel = 2) { c ->
            started += c
            delay(10)
            true
        }
        assertEquals("a", r) // both answer at 10; the first to complete wins
        assertEquals(listOf("a", "b"), started)
    }

    @Test
    fun callerCancellationCancelsEveryProbeAndPropagates() = runTest {
        val cancelled = mutableListOf<String>()
        val job = async {
            RoutePolicy.choose(listOf("a", "b", "c"), timeoutMs = 10_000) { c ->
                try { awaitCancellation() } finally { cancelled += c }
            }
        }
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(cancelled.isEmpty())
        job.cancel()
        runCurrent()
        assertTrue(job.isCancelled)
        assertEquals(setOf("a", "b", "c"), cancelled.toSet())
        var threw = false
        try { job.await() } catch (e: CancellationException) { threw = true }
        assertTrue(threw)
    }

    @Test
    fun callerCancellationIsNotSwallowedAsAFailedProbe() = runTest {
        val gate = CompletableDeferred<Unit>()
        var after = false
        val job = launch {
            RoutePolicy.choose(listOf("a")) { gate.await(); true }
            after = true
        }
        runCurrent()
        job.cancel()
        runCurrent()
        assertFalse(after)
        assertTrue(job.isCancelled)
    }

    @Test
    fun overallTimeIsWavesTimesTimeoutPlusHalfASecond() = runTest {
        // Probes that never finish: each wave ends at its timeout; whole call bounded.
        val r = RoutePolicy.choose(List(7) { "h$it" }, timeoutMs = 1_000, parallel = 3) { awaitCancellation() }
        assertNull(r)
        assertTrue(testScheduler.currentTime <= 3 * 1_000 + 500)
    }

    @Test
    fun sweepDecidedBeforeTwoConnectTimes() = runTest {
        val cands = RoutePolicy.candidates(listOf("192.168.1.20", "10.0.0.5"), listOf("192.168.43.1"))
        assertEquals(255, cands.size)
        assertEquals("192.168.43.254", cands.last())
        val r = RoutePolicy.choose(cands) { c ->
            if (c == "192.168.43.254") { delay(30); true } else { delay(RoutePolicy.SWEEP_CONNECT_MS); false }
        }
        assertEquals("192.168.43.254", r)
        assertTrue(testScheduler.currentTime < 2 * RoutePolicy.SWEEP_CONNECT_MS)
        assertEquals(RoutePolicy.SWEEP_CONNECT_MS + 30, testScheduler.currentTime)
    }

    @Test
    fun sweepWithHangingProbesLastHostStillWins() = runTest {
        val cands = RoutePolicy.candidates(listOf("192.168.1.20", "10.0.0.5"), listOf("192.168.43.1"))
        val r = RoutePolicy.choose(cands) { c ->
            if (c == "192.168.43.254") { delay(30); true } else { delay(60_000); true }
        }
        assertEquals("192.168.43.254", r)
        assertEquals(RoutePolicy.PROBE_TIMEOUT_MS + 30, testScheduler.currentTime)
    }

    @Test
    fun aProbeThatAnswersAfterAFalseStillWins() = runTest {
        val r = RoutePolicy.choose(listOf("no", "yes"), timeoutMs = 500) { c -> if (c == "no") false else { delay(499); true } }
        assertEquals("yes", r)
    }
}
