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
        val closed = log().first { it.text == "the Mac closed the socket: 1000 bye" }
        assertEquals(ConnKind.Socket, closed.kind)
        assertEquals(ConnResult.Closed, closed.result)
        assertEquals(RouteKind.Remote, closed.route)
        val firstFail = log().first { it.text == "failed: Unreachable" }
        assertEquals(ConnResult.Failed, firstFail.result)
        assertEquals(RouteKind.Remote, firstFail.route)
        assertEquals("127.0.0.1:${s.port}", firstFail.target)
        assertEquals("next try in 0s (attempt 1)", nextTries()[0])
        assertTrue(logTexts().contains("the next try: asking for the snapshot"))
        val serverFail = log().first { it.text == "failed: Server, HTTP 500" }
        assertEquals(ConnResult.Http, serverFail.result)

        // Second failure in a row after having been open: still Reconnecting, next try in 27 to 30 s.
        var now = l.link
        assertEquals(LinkState.Reconnecting, now.state)
        assertEquals(Problem.Server, now.problem)
        assertEquals(RouteKind.Remote, now.failedOver)
        assertNull(now.tried)
        assertFalse(now.retrying)
        val wait = now.retryAt!! - clock()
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
        assertEquals(LinkState.Offline, now.state)
        assertTrue((now.retryAt!! - clock()) in 27_000L until 30_000L)
        assertTrue(nextTries()[2].endsWith("(attempt 3)"))

        // An attempt from Offline stays Offline, retrying, with no retryAt, the rest kept.
        val gate = CountDownLatch(1)
        s.snapshot = { gate.await(); s.refuse(500) }
        val before = s.count("/api/overview")
        advance(now.retryAt - clock())
        pump("the fourth attempt to ask") { s.count("/api/overview") > before }
        assertEquals(Link(LinkState.Offline, Problem.Server, null, true, null, RouteKind.Remote), l.link)
        gate.countDown()
        pump("the fourth failure") { nextTries().size == 4 }
        assertEquals(LinkState.Offline, l.link.state)
        assertFalse(l.link.retrying)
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
        assertEquals(LinkState.Offline, l.link.state)
        assertEquals(Problem.Server, l.link.problem)
        assertTrue(l.away)
    }

    @Test
    fun withoutANetwork_offlineWithNoRetryAt_andNothingTried_untilTheNetworkComesBack() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        net.up = false
        s.ws().close(1001, "")
        pump("the failure") { l.link.state == LinkState.Offline }
        assertEquals(Link(LinkState.Offline, Problem.NoNetwork, null, false, null, RouteKind.Remote), l.link)
        assertLogHas("no network: waiting for one")
        assertTrue(logTexts().contains("the Mac closed the socket: 1001"))
        assertEquals(0, alarm.sets.get())
        val total = s.total
        advance(600_000)
        settle()
        assertEquals(total, s.total)
        assertEquals(LinkState.Offline, l.link.state)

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
        pump("the failure") { l.link.state == LinkState.Offline }
        assertNull(l.link.retryAt)
        assertEquals(Problem.Unreachable, l.link.problem)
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
        return l.link.retryAt!! - clock()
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
