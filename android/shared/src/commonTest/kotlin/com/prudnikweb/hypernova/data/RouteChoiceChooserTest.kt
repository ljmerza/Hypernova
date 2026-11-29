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
        val c = LaneChooser(remote, 47323)
        assertEquals(LaneKind.Far, c.category)
        assertNull(c.nearUrl)
        assertNull(c.lastPick)
        assertEquals(remote, c.url)
    }

    @Test
    fun settleWinnerAndNull() {
        val c = LaneChooser(remote, 47323)
        c.fix("192.168.1.20")
        assertEquals(LaneKind.Near, c.category)
        assertEquals("https://192.168.1.20:47323", c.nearUrl)
        assertEquals("https://192.168.1.20:47323", c.url)
        assertEquals("192.168.1.20", c.lastPick)
        c.fix("fd00::5%wlan0", lanPort = 47000)
        assertEquals("https://[fd00::5]:47000", c.url)
        assertEquals("fd00::5%wlan0", c.lastPick)
        c.fix(null)
        assertEquals(LaneKind.Far, c.category)
        assertNull(c.nearUrl)
        assertEquals(remote, c.url)
        assertEquals("fd00::5%wlan0", c.lastPick)
    }

    @Test
    fun localFailedKeepsLastWinner() {
        val c = LaneChooser(remote, 47323)
        c.fix("192.168.1.20")
        c.localBroke()
        assertEquals(LaneKind.Far, c.category)
        assertNull(c.nearUrl)
        assertEquals(remote, c.url)
        assertEquals("192.168.1.20", c.lastPick)
    }

    @Test
    fun knownPutsLastWinnerFirst() {
        val c = LaneChooser(remote, 47323)
        assertEquals(listOf("a", "b"), c.merged(listOf("a", "b")))
        c.fix("b")
        assertEquals(listOf("b", "a", "b"), c.merged(listOf("a", "b")))
        assertEquals(listOf("b"), c.merged(emptyList()))
    }

    @Test
    fun wantsRetest() {
        val c = LaneChooser(remote, 47323)
        assertTrue(c.wantsRetest(Carrier.Wireless, hotspot = false, known = listOf("192.168.1.20"), hotspotGateways = emptyList()))
        assertTrue(c.wantsRetest(Carrier.Cellular, hotspot = false, known = listOf("192.168.1.20"), hotspotGateways = emptyList()))
        assertFalse(c.wantsRetest(Carrier.Offline, hotspot = false, known = listOf("192.168.1.20"), hotspotGateways = emptyList()))
        assertFalse(c.wantsRetest(Carrier.Wireless, hotspot = false, known = listOf(" "), hotspotGateways = listOf("bad")))
        assertTrue(c.wantsRetest(Carrier.Offline, hotspot = true, known = emptyList(), hotspotGateways = listOf("192.168.43.1")))
        c.fix("192.168.1.20")
        assertFalse(c.wantsRetest(Carrier.Wireless, hotspot = false, known = listOf("192.168.1.20"), hotspotGateways = emptyList()))
        c.localBroke()
        // nothing reported, but the last winner is still worth a try
        assertTrue(c.wantsRetest(Carrier.Wireless, hotspot = false, known = emptyList(), hotspotGateways = emptyList()))
    }

    @Test
    fun remoteFailuresExample() {
        val c = LaneChooser(remote, 47323)
        val t = 10 * m
        assertEquals(0L, c.brokeInUse(LaneKind.Far, t))
        assertEquals(8 * s, c.brokeInUse(LaneKind.Far, t + 5 * s))
        assertEquals(16 * s, c.brokeInUse(LaneKind.Far, t + 10 * s))
        assertEquals(32 * s, c.brokeInUse(LaneKind.Far, t + 15 * s))
        assertEquals(setOf(LaneKind.Far), c.sidelined(t + 15 * s))
        assertEquals(setOf(LaneKind.Far), c.sidelined(t + 47 * s - 1))
        assertEquals(emptySet<LaneKind>(), c.sidelined(t + 47 * s))
    }

    @Test
    fun holdsGrowToTwoMinutes() {
        val c = LaneChooser(remote, 47323)
        val holds = (0 until 8).map { c.brokeInUse(LaneKind.Far, it * 10 * s) }
        assertEquals(listOf(0L, 8 * s, 16 * s, 32 * s, 64 * s, 120 * s, 120 * s, 120 * s), holds)
    }

    @Test
    fun localFailuresExample() {
        val c = LaneChooser(remote, 47323)
        val t0 = 1_000_000L
        assertEquals(0L, c.brokeInUse(LaneKind.Near, t0))
        assertEquals(emptySet<LaneKind>(), c.sidelined(t0))
        assertEquals(8 * s, c.brokeInUse(LaneKind.Near, t0 + 30 * s))
        assertEquals(setOf(LaneKind.Near), c.sidelined(t0 + 30 * s))
        assertEquals(emptySet<LaneKind>(), c.sidelined(t0 + 38 * s))
    }

    @Test
    fun quietSpellMakesAFailureAHiccupAgain() {
        val c = LaneChooser(remote, 47323)
        c.brokeInUse(LaneKind.Far, 0)
        assertEquals(8 * s, c.brokeInUse(LaneKind.Far, 10 * s))
        assertEquals(16 * s, c.brokeInUse(LaneKind.Far, 10 * s + LaneChooser.HEALTH_BUCKET_MS)) // exactly the window: counts
        assertEquals(0L, c.brokeInUse(LaneKind.Far, 10 * s + 2 * LaneChooser.HEALTH_BUCKET_MS + 1))
        assertEquals(8 * s, c.brokeInUse(LaneKind.Far, 10 * s + 2 * LaneChooser.HEALTH_BUCKET_MS + 2))
    }

    @Test
    fun oneRoutesFailuresNeverDemoteTheOther() {
        val c = LaneChooser(remote, 47323)
        repeat(6) { c.brokeInUse(LaneKind.Far, it * s) }
        assertEquals(setOf(LaneKind.Far), c.sidelined(6 * s))
        // Local's first failure is still a hiccup: its count is its own.
        assertEquals(0L, c.brokeInUse(LaneKind.Near, 6 * s))
        assertEquals(setOf(LaneKind.Far), c.sidelined(6 * s))
        assertEquals(8 * s, c.brokeInUse(LaneKind.Near, 7 * s))
        assertEquals(setOf(LaneKind.Near, LaneKind.Far), c.sidelined(7 * s))
        assertEquals(setOf(LaneKind.Far), c.sidelined(15 * s))
        c.pause(LaneKind.Near, 1_000 * s)
        assertEquals(setOf(LaneKind.Near), c.sidelined(500 * s))
    }

    @Test
    fun holdOnlyExtendsAndLeavesTheCountAlone() {
        val c = LaneChooser(remote, 47323)
        c.pause(LaneKind.Near, 100 * s)
        assertEquals(setOf(LaneKind.Near), c.sidelined(99 * s))
        c.pause(LaneKind.Near, 50 * s) // earlier: nothing changes
        assertEquals(setOf(LaneKind.Near), c.sidelined(99 * s))
        assertEquals(emptySet<LaneKind>(), c.sidelined(100 * s))
        c.pause(LaneKind.Near, 200 * s)
        assertEquals(setOf(LaneKind.Near), c.sidelined(150 * s))
        // the count was never touched: first failure is a hiccup, and replaces the hold's end
        assertEquals(0L, c.brokeInUse(LaneKind.Near, 150 * s))
        assertEquals(emptySet<LaneKind>(), c.sidelined(150 * s))
        assertEquals(setOf(LaneKind.Near), c.sidelined(149 * s)) // until 150 s now, not 200 s
    }

    @Test
    fun failureReplacesAnEarlierLongerDemotion() {
        val c = LaneChooser(remote, 47323)
        c.brokeInUse(LaneKind.Far, 0)
        c.brokeInUse(LaneKind.Far, 1 * s) // 8 s → until 9 s
        assertEquals(setOf(LaneKind.Far), c.sidelined(8 * s))
        c.brokeInUse(LaneKind.Far, 2 * s) // 16 s → until 18 s
        assertEquals(setOf(LaneKind.Far), c.sidelined(17 * s))
    }
}
