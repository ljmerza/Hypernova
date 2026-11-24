package com.prudnikweb.hypernova.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch

class HubLinkTriggersTest : LinkHarness() {
    private val gate = CountDownLatch(1)

    @After
    fun openGate() = gate.countDown()

    private fun asked(reason: String) = logTexts().count { it == "$reason: asking for the snapshot" }

    /** Offline after a failure while off screen: nothing scheduled, nothing running. */
    private fun offlineWithNothingScheduled(l: HubLink<String>, s: LinkFakeServer) {
        connect(l, s)
        onScreen = false
        s.ws().close(1000, "")
        pump("offline") { l.link.state == LinkState.Offline }
        onScreen = true
    }

    /** Reconnecting with an attempt stuck on the snapshot. */
    private fun reconnectingWithAnAttemptRunning(l: HubLink<String>, s: LinkFakeServer) {
        connect(l, s)
        s.snapshot = { gate.await(); LinkFakeServer.json(LinkFakeServer.snapshotJson()) }
        s.ws().close(1000, "")
        pump("the attempt to ask for the snapshot") { s.count("/api/overview") == 2 }
        assertEquals(LinkState.Reconnecting, l.link.state)
        s.snapshot = { LinkFakeServer.json(LinkFakeServer.snapshotJson()) }
    }

    @Test
    fun retry_startsAnAttemptAtOnce_unlessConnected() {
        val s = server()
        val l = link(pairing(s.base))
        offlineWithNothingScheduled(l, s)
        l.retry()
        pump("connected") { l.connected }
        assertEquals(1, asked("Retry now"))
        val total = s.total
        l.retry()
        settle()
        assertEquals(total, s.total)
    }

    @Test
    fun foreground_whenOffline_triesAgain() {
        val s = server()
        val l = link(pairing(s.base))
        offlineWithNothingScheduled(l, s)
        l.foreground()
        pump("connected") { l.connected }
        assertEquals(1, asked("the app is back"))
    }

    @Test
    fun foreground_whenConnected_onlyReplacesASocketSilentForMoreThan30Seconds() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        advance(30_000)
        l.foreground()
        settle()
        assertEquals(1, s.sockets.size)
        advance(1)
        l.foreground()
        pump("a new socket") { s.sockets.size == 2 && l.connected }
        assertEquals(1, asked("the app is back and the socket was silent"))
    }

    @Test
    fun foreground_andTheNetwork_leaveAFreshAttemptAlone_forThreeSeconds() {
        val s = server()
        val l = link(pairing(s.base))
        reconnectingWithAnAttemptRunning(l, s)
        l.foreground()
        net.change()
        advance(2_999)
        net.change()
        settle()
        assertEquals(2, s.count("/api/overview"))
        assertEquals(0, asked("the app is back"))
        assertEquals(0, asked("the network changed"))
        advance(1)
        net.change()
        pump("connected") { l.connected }
        assertEquals(1, asked("the network changed"))
        assertEquals(3, s.count("/api/overview"))
    }

    @Test
    fun theNetworkChanging_triesAgainWhenOfflineOrReconnecting_onlyOnScreenOrHeldOpen() {
        val s = server()
        val l = link(pairing(s.base))
        offlineWithNothingScheduled(l, s)
        onScreen = false
        heldOpen = false
        net.change()
        settle()
        assertEquals(0, asked("the network changed"))
        heldOpen = true
        net.change()
        pump("connected") { l.connected }
        assertEquals(1, asked("the network changed"))
        // Connected: a network change asks for nothing.
        val total = s.total
        net.change()
        settle()
        assertEquals(total, s.total)
    }

    @Test
    fun theScreenComingOn_startsAScheduledAttempt_only30SecondsAfterTheLastOne() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        s.snapshot = { s.refuse(500) }
        s.ws().close(1000, "")
        pump("the second failure") { logTexts().count { it.startsWith("next try in") } == 2 }
        s.snapshot = { LinkFakeServer.json(LinkFakeServer.snapshotJson()) }
        val total = s.total

        screen.on()
        settle()
        assertEquals(total, s.total)

        // The device slept 30 s: the delay hasn't moved, the screen comes on (twice).
        slept += 30_000
        screen.on()
        screen.on()
        pump("connected") { l.connected }
        assertEquals(1, asked("the screen came on"))

        // Nothing scheduled any more: the screen asks for nothing.
        val after = s.total
        slept += 60_000
        screen.on()
        settle()
        assertEquals(after, s.total)
    }

    @Test
    fun theRouterChangingRoute_reconnectsOverIt() {
        val s = server()
        val tls = tlsListener()
        net.phoneSubnets = listOf("127.0.0.9" to 8)
        val l = link(pairing(s.base))
        connect(l, s)
        assertEquals(RouteKind.Remote, l.routeKind)

        // The server tells of its listener: the router finds Local and says so.
        l.listener(tls.info(deviceCert = true))
        pump("connected over Local") { l.connected && tls.server.sockets.isNotEmpty() }
        assertEquals(RouteKind.Local, l.routeKind)
        assertEquals("https://127.0.0.1:${tls.server.port}", l.routeBase)
        val changed = log().single { it.text == "the route changed: reconnecting over it" }
        assertEquals(ConnKind.Link, changed.kind)
        assertEquals(ConnResult.Info, changed.result)
        assertEquals(RouteKind.Local, changed.route)
        assertEquals("127.0.0.1:${tls.server.port}", changed.target)
        val asking = log().single { it.text == "connecting: asking for the snapshot" }
        assertEquals(RouteKind.Local, asking.route)
        assertEquals(1, tls.server.count("/api/overview"))
    }

    @Test
    fun aRouteChangeWhileTheAttemptWaitsOnTheRound_startsNoOtherAttempt() {
        val s = server()
        val tls = tlsListener()
        net.phoneSubnets = listOf("127.0.0.9" to 8)
        val l = link(pairing(s.base, fingerprint = tls.pin, lanAddresses = listOf("127.0.0.1"), lanPort = tls.server.port))
        l.start()
        pump("connected over Local") { l.connected }
        assertEquals(RouteKind.Local, l.routeKind)
        assertFalse(logTexts().contains("the route changed: reconnecting over it"))
        assertEquals(1, logTexts().count { it.endsWith(": asking for the snapshot") })
        assertEquals(0, s.count("/api/overview"))
        assertEquals(1, tls.server.count("/api/overview"))
    }
}
