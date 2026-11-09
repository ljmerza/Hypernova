package com.prudnikweb.hypernova.ui.term

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TerminalStateTest {
    private var time = 0L
    private val pauses = ArrayList<Long>()
    private var connects = 0
    private var result: Result<Unit> = Result.success(Unit)
    private var terminal = true
    private val s = TerminalState(
        connect = { connects++; result },
        hasTerminal = { terminal },
        now = { time },
        pause = { pauses.add(it); time += it },
    )

    @Test fun firstConnect() = runTest {
        assertEquals(TerminalStatus.Connecting, s.status)
        val key = s.connectKey
        s.pageReady()
        assertNotEquals(key, s.connectKey)
        s.connectNow()
        assertEquals(1, connects)
        assertTrue(pauses.isEmpty())
        assertEquals(TerminalStatus.Connecting, s.status)
    }

    @Test fun nothingWhenNotReady() = runTest {
        s.connectNow()
        assertEquals(0, connects)
    }

    @Test fun nothingWhenStopped() = runTest {
        s.pageReady()
        s.appStopped()
        s.connectNow()
        assertEquals(0, connects)
    }

    @Test fun nothingWhenEnded() = runTest {
        s.pageReady()
        s.sessionEnded()
        s.connectNow()
        assertEquals(0, connects)
    }

    @Test fun retriesWithGrowingWaitThenLost() = runTest {
        s.pageReady(); s.connectNow()
        s.pageState(80, 24, 0)
        for (n in 1..3) {
            val key = s.connectKey
            s.socketClosed()
            assertEquals(TerminalStatus.Connecting, s.status)
            assertNotEquals(key, s.connectKey)
            s.connectNow()
            assertEquals(700L * n, pauses.last())
            time += 1000
        }
        assertEquals(listOf(700L, 1400L, 2100L), pauses)
        val key = s.connectKey
        s.socketClosed()
        assertEquals(TerminalStatus.Lost, s.status)
        assertEquals(key, s.connectKey)
        assertEquals(4, connects)
    }

    @Test fun longConnectionResetsTheCount() = runTest {
        s.pageReady(); s.connectNow()
        s.pageState(80, 24, 0)
        s.socketClosed(); s.connectNow()
        s.pageState(80, 24, 0)
        s.socketClosed(); s.connectNow()
        assertEquals(listOf(700L, 1400L), pauses)
        s.pageState(80, 24, 0)
        time += 10_001
        s.socketClosed(); s.connectNow()
        assertEquals(700L, pauses.last())
    }

    @Test fun shortConnectionDoesNotReset() = runTest {
        s.pageReady(); s.connectNow()
        s.pageState(80, 24, 0)
        s.socketClosed(); s.connectNow()
        s.pageState(80, 24, 0)
        time += 10_000
        s.socketClosed(); s.connectNow()
        assertEquals(listOf(700L, 1400L), pauses)
    }

    @Test fun closingWhileEndedOrStoppedChangesNothing() = runTest {
        s.pageReady(); s.connectNow(); s.pageState(80, 24, 0)
        s.sessionEnded()
        var key = s.connectKey
        s.socketClosed()
        assertEquals(TerminalStatus.Ended, s.status)
        assertEquals(key, s.connectKey)

        val t = TerminalState({ Result.success(Unit) }, { true }, { 0L }, {})
        t.pageReady(); t.pageState(80, 24, 0)
        t.appStopped()
        key = t.connectKey
        t.socketClosed()
        assertEquals(TerminalStatus.Live, t.status)
        assertEquals(key, t.connectKey)
    }

    @Test fun failureMessageAndLost() = runTest {
        result = Result.failure(RuntimeException("no route"))
        s.pageReady(); s.connectNow()
        assertEquals("no route", s.problem)
        assertEquals(TerminalStatus.Lost, s.status)
    }

    @Test fun failureWithoutTerminalIsEnded() = runTest {
        result = Result.failure(RuntimeException("gone"))
        terminal = false
        s.pageReady(); s.connectNow()
        assertEquals("gone", s.problem)
        assertEquals(TerminalStatus.Ended, s.status)
    }

    @Test fun pageStateGoesLiveAndStaysLive() = runTest {
        s.pageReady(); s.connectNow()
        s.pageState(100, 30, 1)
        assertEquals(TerminalStatus.Live, s.status)
        assertEquals(TerminalInfo(100, 30, 1), s.info)
        s.pageState(90, 30, 0)
        assertEquals(TerminalStatus.Live, s.status)
        assertEquals(TerminalInfo(90, 30, 0), s.info)
    }

    @Test fun sessionEndedAlwaysWins() = runTest {
        s.pageReady(); s.connectNow(); s.pageState(80, 24, 0)
        s.sessionEnded()
        assertEquals(TerminalStatus.Ended, s.status)
        s.pageState(80, 24, 0)
        assertEquals(TerminalStatus.Ended, s.status)
        s.connectNow()
        assertEquals(1, connects)
        s.sessionPresence(true, true)
        assertEquals(TerminalStatus.Ended, s.status)
    }

    @Test fun sessionPresence() {
        s.sessionPresence(true, false)
        assertEquals(TerminalStatus.Connecting, s.status)
        s.pageState(80, 24, 0)
        s.sessionPresence(true, true)
        assertEquals(TerminalStatus.Live, s.status)
        s.sessionPresence(true, false)
        assertEquals(TerminalStatus.Ended, s.status)

        val t = TerminalState({ Result.success(Unit) }, { true })
        t.sessionPresence(false, true)
        assertEquals(TerminalStatus.Ended, t.status)
    }

    @Test fun stopAndStartResetRetriesAndReconnect() = runTest {
        s.pageReady(); s.connectNow(); s.pageState(80, 24, 0)
        s.socketClosed(); s.connectNow()
        s.socketClosed(); s.connectNow()
        assertEquals(listOf(700L, 1400L), pauses)
        s.appStopped()
        var key = s.connectKey
        s.appStarted()
        assertNotEquals(key, s.connectKey)
        s.connectNow()
        assertEquals(2, pauses.size)
        assertEquals(4, connects)
        key = s.connectKey
        s.appStarted()
        assertEquals(key, s.connectKey)
    }

    @Test fun reconnect() = runTest {
        result = Result.failure(RuntimeException("x"))
        s.pageReady(); s.connectNow()
        assertEquals(TerminalStatus.Lost, s.status)
        val key = s.connectKey
        s.reconnect()
        assertNull(s.problem)
        assertNotEquals(key, s.connectKey)
        result = Result.success(Unit)
        s.connectNow()
        assertTrue(pauses.isEmpty())
        assertEquals(2, connects)
    }

    @Test fun reconnectResetsRetries() = runTest {
        s.pageReady(); s.connectNow(); s.pageState(80, 24, 0)
        repeat(3) { s.socketClosed(); s.connectNow() }
        s.socketClosed()
        assertEquals(TerminalStatus.Lost, s.status)
        s.reconnect()
        val before = pauses.size
        s.connectNow()
        assertEquals(before, pauses.size)
    }

    @Test fun scrolled() {
        assertFalse(s.scrolledAway)
        s.onScrolled(true)
        assertTrue(s.scrolledAway)
        s.onScrolled(false)
        assertFalse(s.scrolledAway)
    }

    @Test fun ctrl() {
        assertFalse(s.ctrlArmed)
        s.toggleCtrl()
        assertTrue(s.ctrlArmed)
        s.toggleCtrl()
        assertFalse(s.ctrlArmed)
    }

    @Test fun withCtrl() {
        assertEquals("r", s.withCtrl("r"))
        s.toggleCtrl()
        assertEquals("", s.withCtrl(""))
        assertTrue(s.ctrlArmed)
        assertEquals("\u0012", s.withCtrl("r"))
        assertFalse(s.ctrlArmed)
        assertEquals("r", s.withCtrl("r"))
        s.toggleCtrl()
        assertEquals("1", s.withCtrl("1"))
        assertFalse(s.ctrlArmed)
        s.toggleCtrl()
        assertEquals("\u0003cc", s.withCtrl("ccc"))
    }
}
