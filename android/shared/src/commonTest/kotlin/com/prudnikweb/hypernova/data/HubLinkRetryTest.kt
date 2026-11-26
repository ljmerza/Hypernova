package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch

class HubLinkRetryTest : LinkHarness() {

    private fun nextTries(): List<String> = logTexts().filter { it.startsWith("next try in ") }

    @Test
    fun aDroppedSocketTriesAgainAtOnce_thenAfter27to30Seconds_reconnectingTwiceThenOffline() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        s.snapshot = { s.refuse(500) }

        s.ws().close(1000, "bye")
        pump("the second failure") { nextTries().size == 2 }
        // The server's close: answered, logged, and a failure that tries again at once.
        val closed = log().first { it.content == "the Mac closed the socket: 1000 bye" }
        assertEquals(DialKind.Live, closed.category)
        assertEquals(DialResult.Shut, closed.outcome)
        assertEquals(LaneKind.Far, closed.lane)
        val firstFail = log().first { it.content == "failed: Unreachable" }
        assertEquals(DialResult.Broke, firstFail.outcome)
        assertEquals(LaneKind.Far, firstFail.lane)
        assertEquals("127.0.0.1:${s.port}", firstFail.aim)
        assertEquals("next try in 0s (attempt 1)", nextTries()[0])
        assertTrue(logTexts().contains("the next try: asking for the snapshot"))
        val serverFail = log().first { it.content == "failed: Server, HTTP 500" }
        assertEquals(DialResult.BadHttp, serverFail.outcome)

        // Second failure in a row after having been open: still Reconnecting, next try in 27 to 30 s.
        var now = l.link
        assertEquals(ReachState.Reopening, now.condition)
        assertEquals(Issue.HostFault, now.issue)
        assertEquals(LaneKind.Far, now.fellBackTo)
        assertNull(now.attempts)
        assertFalse(now.tryingAgain)
        val wait = now.nextTryTime!! - clock()
        assertTrue("wait $wait", wait in 27_000L until 30_000L)
        assertEquals(wait, alarm.armedFor)
        assertEquals("next try in ${(wait + 500) / 1000}s (attempt 2)", nextTries()[1])

        val snaps = s.count("/api/overview")
        advance(wait - 1)
        settle(150)
        assertEquals(snaps, s.count("/api/overview"))
        advance(1)
        pump("the third failure") { nextTries().size == 3 }
        now = l.link
        assertEquals(ReachState.Cut, now.condition)
        assertTrue((now.nextTryTime!! - clock()) in 27_000L until 30_000L)
        assertTrue(nextTries()[2].endsWith("(attempt 3)"))

        // An attempt from Offline stays Offline, retrying, with no nextTryTime, the rest kept.
        val gate = CountDownLatch(1)
        s.snapshot = { gate.await(); s.refuse(500) }
        val before = s.count("/api/overview")
        advance(now.nextTryTime - clock())
        pump("the fourth attempt to ask") { s.count("/api/overview") > before }
        assertEquals(Reach(ReachState.Cut, Issue.HostFault, null, true, null, LaneKind.Far), l.link)
        gate.countDown()
        pump("the fourth failure") { nextTries().size == 4 }
        assertEquals(ReachState.Cut, l.link.condition)
        assertFalse(l.link.tryingAgain)
        assertEquals(1, platform.alarmsMade.get())
    }

    @Test
    fun beforeTheSocketWasEverOpen_aFailureIsOffline() {
        val s = server()
        s.snapshot = { s.refuse(503) }
        val l = link(pairing(s.base))
        l.start()
        pump("two failures") { nextTries().size == 2 }
        assertEquals("next try in 0s (attempt 1)", nextTries()[0])
        assertEquals(ReachState.Cut, l.link.condition)
        assertEquals(Issue.HostFault, l.link.issue)
        assertTrue(l.away)
    }

    @Test
    fun withoutANetwork_offlineWithNoRetryAt_andNothingTried_untilTheNetworkComesBack() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        net.up = false
        s.ws().close(1001, "")
        pump("the failure") { l.link.condition == ReachState.Cut }
        assertEquals(Reach(ReachState.Cut, Issue.Offline, null, false, null, LaneKind.Far), l.link)
        assertLogHas("no network: waiting for one")
        assertTrue(logTexts().contains("the Mac closed the socket: 1001"))
        assertEquals(0, alarm.sets.get())
        val total = s.total
        advance(600_000)
        settle()
        assertEquals(total, s.total)
        assertEquals(ReachState.Cut, l.link.condition)

        net.up = true
        net.change()
        pump("connected again") { l.connected }
        assertTrue(logTexts().contains("the network changed: asking for the snapshot"))
    }

    @Test
    fun offScreenWithoutTheService_offlineWithNoRetryAt_andNothingTried() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        onScreen = false
        heldOpen = false
        s.ws().close(1000, "")
        pump("the failure") { l.link.condition == ReachState.Cut }
        assertNull(l.link.nextTryTime)
        assertEquals(Issue.NoRoute, l.link.issue)
        assertLogHas("off screen without the background connection: trying again when the app opens")
        assertEquals(0, alarm.sets.get())
        val total = s.total
        advance(120_000)
        settle()
        assertEquals(total, s.total)

        // The app coming back is what tries again.
        onScreen = true
        l.foreground()
        pump("connected again") { l.connected }
    }

    @Test
    fun offScreenWithTheBackgroundService_keepsTrying() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        onScreen = false
        heldOpen = true
        s.ws().close(1000, "")
        pump("connected again") { s.sockets.size == 2 && l.connected }
        assertEquals("next try in 0s (attempt 1)", nextTries().single())
    }

    private fun failTwice(l: HubLink<String>, s: LinkFakeServer): Long {
        connect(l, s)
        s.snapshot = { s.refuse(500) }
        s.ws().close(1000, "")
        pump("the second failure") { nextTries().size == 2 }
        return l.link.nextTryTime!! - clock()
    }

    @Test
    fun theAlarmStartsTheScheduledAttempt_whenTheDelayHasNot() {
        val s = server()
        val l = link(pairing(s.base))
        val wait = failTwice(l, s)
        assertEquals(wait, alarm.armedFor)
        s.snapshot = { LinkFakeServer.json(LinkFakeServer.snapshotJson()) }
        // The device slept through the wait: the coroutine's delay hasn't moved, the alarm goes off.
        slept += wait
        val fire = alarm.fire!!
        Thread { fire() }.apply { start(); join() }
        pump("connected again") { l.connected }
        assertTrue(logTexts().contains("the next try: asking for the snapshot"))
        val snaps = s.count("/api/overview")
        // The delay ending later starts nothing more.
        advance(wait + 1_000)
        settle()
        assertEquals(snaps, s.count("/api/overview"))
        assertTrue(l.connected)
    }

    @Test
    fun theAlarmDoesNothingOnceSomethingElseStartedTheAttempt() {
        val s = server()
        val l = link(pairing(s.base))
        failTwice(l, s)
        val late = alarm.lastFire!!
        val cancels = alarm.cancels.get()
        s.snapshot = { LinkFakeServer.json(LinkFakeServer.snapshotJson()) }
        l.retry()
        assertTrue("starting an attempt cancels the alarm", alarm.cancels.get() > cancels)
        assertNull(alarm.fire)
        pump("connected again") { l.connected }
        val total = s.total
        Thread { late() }.apply { start(); join() }
        settle()
        assertEquals("${s.paths}\n${logTexts().joinToString("\n")}", total, s.total)
        assertTrue(l.connected)
    }
}
