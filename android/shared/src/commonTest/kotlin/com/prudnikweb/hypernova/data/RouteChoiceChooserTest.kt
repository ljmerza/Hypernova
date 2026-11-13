package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteChoiceChooserTest {
    private val remote = "https://mac.example.com:47321"
    private val s = 1_000L
    private val m = 60_000L

    @Test
    fun startsOnRemote() {
        val c = RouteChooser(remote, 47323)
        assertEquals(RouteKind.Remote, c.kind)
        assertNull(c.localBase)
        assertNull(c.lastWinner)
        assertEquals(remote, c.base)
    }

    @Test
    fun settleWinnerAndNull() {
        val c = RouteChooser(remote, 47323)
        c.settle("192.168.1.20")
        assertEquals(RouteKind.Local, c.kind)
        assertEquals("https://192.168.1.20:47323", c.localBase)
        assertEquals("https://192.168.1.20:47323", c.base)
        assertEquals("192.168.1.20", c.lastWinner)
        c.settle("fd00::5%wlan0", lanPort = 47000)
        assertEquals("https://[fd00::5]:47000", c.base)
        assertEquals("fd00::5%wlan0", c.lastWinner)
        c.settle(null)
        assertEquals(RouteKind.Remote, c.kind)
        assertNull(c.localBase)
        assertEquals(remote, c.base)
        assertEquals("fd00::5%wlan0", c.lastWinner)
    }

    @Test
    fun localFailedKeepsLastWinner() {
        val c = RouteChooser(remote, 47323)
        c.settle("192.168.1.20")
        c.localFailed()
        assertEquals(RouteKind.Remote, c.kind)
        assertNull(c.localBase)
        assertEquals(remote, c.base)
        assertEquals("192.168.1.20", c.lastWinner)
    }

    @Test
    fun knownPutsLastWinnerFirst() {
        val c = RouteChooser(remote, 47323)
        assertEquals(listOf("a", "b"), c.known(listOf("a", "b")))
        c.settle("b")
        assertEquals(listOf("b", "a", "b"), c.known(listOf("a", "b")))
        assertEquals(listOf("b"), c.known(emptyList()))
    }

    @Test
    fun wantsRecheck() {
        val c = RouteChooser(remote, 47323)
        assertTrue(c.wantsRecheck(NetKind.Wifi, hotspot = false, known = listOf("192.168.1.20"), hotspotGateways = emptyList()))
        assertTrue(c.wantsRecheck(NetKind.Mobile, hotspot = false, known = listOf("192.168.1.20"), hotspotGateways = emptyList()))
        assertFalse(c.wantsRecheck(NetKind.None, hotspot = false, known = listOf("192.168.1.20"), hotspotGateways = emptyList()))
        assertFalse(c.wantsRecheck(NetKind.Wifi, hotspot = false, known = listOf(" "), hotspotGateways = listOf("bad")))
        assertTrue(c.wantsRecheck(NetKind.None, hotspot = true, known = emptyList(), hotspotGateways = listOf("192.168.43.1")))
        c.settle("192.168.1.20")
        assertFalse(c.wantsRecheck(NetKind.Wifi, hotspot = false, known = listOf("192.168.1.20"), hotspotGateways = emptyList()))
        c.localFailed()
        // nothing reported, but the last winner is still worth a try
        assertTrue(c.wantsRecheck(NetKind.Wifi, hotspot = false, known = emptyList(), hotspotGateways = emptyList()))
    }

    @Test
    fun remoteFailuresExample() {
        val c = RouteChooser(remote, 47323)
        val t = 10 * m
        assertEquals(0L, c.failedInUse(RouteKind.Remote, t))
        assertEquals(8 * s, c.failedInUse(RouteKind.Remote, t + 5 * s))
        assertEquals(16 * s, c.failedInUse(RouteKind.Remote, t + 10 * s))
        assertEquals(32 * s, c.failedInUse(RouteKind.Remote, t + 15 * s))
        assertEquals(setOf(RouteKind.Remote), c.demoted(t + 15 * s))
        assertEquals(setOf(RouteKind.Remote), c.demoted(t + 47 * s - 1))
        assertEquals(emptySet<RouteKind>(), c.demoted(t + 47 * s))
    }

    @Test
    fun holdsGrowToTwoMinutes() {
        val c = RouteChooser(remote, 47323)
        val holds = (0 until 8).map { c.failedInUse(RouteKind.Remote, it * 10 * s) }
        assertEquals(listOf(0L, 8 * s, 16 * s, 32 * s, 64 * s, 120 * s, 120 * s, 120 * s), holds)
    }

    @Test
    fun localFailuresExample() {
        val c = RouteChooser(remote, 47323)
        val t0 = 1_000_000L
        assertEquals(0L, c.failedInUse(RouteKind.Local, t0))
        assertEquals(emptySet<RouteKind>(), c.demoted(t0))
        assertEquals(8 * s, c.failedInUse(RouteKind.Local, t0 + 30 * s))
        assertEquals(setOf(RouteKind.Local), c.demoted(t0 + 30 * s))
        assertEquals(emptySet<RouteKind>(), c.demoted(t0 + 38 * s))
    }

    @Test
    fun quietSpellMakesAFailureAHiccupAgain() {
        val c = RouteChooser(remote, 47323)
        c.failedInUse(RouteKind.Remote, 0)
        assertEquals(8 * s, c.failedInUse(RouteKind.Remote, 10 * s))
        assertEquals(16 * s, c.failedInUse(RouteKind.Remote, 10 * s + RouteChooser.HEALTH_WINDOW_MS)) // exactly the window: counts
        assertEquals(0L, c.failedInUse(RouteKind.Remote, 10 * s + 2 * RouteChooser.HEALTH_WINDOW_MS + 1))
        assertEquals(8 * s, c.failedInUse(RouteKind.Remote, 10 * s + 2 * RouteChooser.HEALTH_WINDOW_MS + 2))
    }

    @Test
    fun oneRoutesFailuresNeverDemoteTheOther() {
        val c = RouteChooser(remote, 47323)
        repeat(6) { c.failedInUse(RouteKind.Remote, it * s) }
        assertEquals(setOf(RouteKind.Remote), c.demoted(6 * s))
        // Local's first failure is still a hiccup: its count is its own.
        assertEquals(0L, c.failedInUse(RouteKind.Local, 6 * s))
        assertEquals(setOf(RouteKind.Remote), c.demoted(6 * s))
        assertEquals(8 * s, c.failedInUse(RouteKind.Local, 7 * s))
        assertEquals(setOf(RouteKind.Local, RouteKind.Remote), c.demoted(7 * s))
        assertEquals(setOf(RouteKind.Remote), c.demoted(15 * s))
        c.hold(RouteKind.Local, 1_000 * s)
        assertEquals(setOf(RouteKind.Local), c.demoted(500 * s))
    }

    @Test
    fun holdOnlyExtendsAndLeavesTheCountAlone() {
        val c = RouteChooser(remote, 47323)
        c.hold(RouteKind.Local, 100 * s)
        assertEquals(setOf(RouteKind.Local), c.demoted(99 * s))
        c.hold(RouteKind.Local, 50 * s) // earlier: nothing changes
        assertEquals(setOf(RouteKind.Local), c.demoted(99 * s))
        assertEquals(emptySet<RouteKind>(), c.demoted(100 * s))
        c.hold(RouteKind.Local, 200 * s)
        assertEquals(setOf(RouteKind.Local), c.demoted(150 * s))
        // the count was never touched: first failure is a hiccup, and replaces the hold's end
        assertEquals(0L, c.failedInUse(RouteKind.Local, 150 * s))
        assertEquals(emptySet<RouteKind>(), c.demoted(150 * s))
        assertEquals(setOf(RouteKind.Local), c.demoted(149 * s)) // until 150 s now, not 200 s
    }

    @Test
    fun failureReplacesAnEarlierLongerDemotion() {
        val c = RouteChooser(remote, 47323)
        c.failedInUse(RouteKind.Remote, 0)
        c.failedInUse(RouteKind.Remote, 1 * s) // 8 s → until 9 s
        assertEquals(setOf(RouteKind.Remote), c.demoted(8 * s))
        c.failedInUse(RouteKind.Remote, 2 * s) // 16 s → until 18 s
        assertEquals(setOf(RouteKind.Remote), c.demoted(17 * s))
    }
}
