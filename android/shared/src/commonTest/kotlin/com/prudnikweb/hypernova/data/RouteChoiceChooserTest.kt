package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class RouteChoiceChooserTest {
    private val paired = "https://studio.lan.test:9443"
    private val pairedPort = 52811

    private fun chooser() = LaneChooser(paired, pairedPort)

    private val Duration.ms: Long get() = inWholeMilliseconds

    /** Checks a whole chooser state in one call. */
    private fun assertState(c: LaneChooser, category: LaneKind, nearUrl: String?, lastPick: String?, url: String) {
        assertEquals("category", category, c.category)
        assertEquals("nearUrl", nearUrl, c.nearUrl)
        assertEquals("lastPick", lastPick, c.lastPick)
        assertEquals("url", url, c.url)
    }

    private fun sidelinedAt(c: LaneChooser, at: Duration) = c.sidelined(at.ms)

    private val none = emptySet<LaneKind>()

    @Test
    fun startsOnRemote() {
        assertState(chooser(), LaneKind.Far, nearUrl = null, lastPick = null, url = paired)
    }

    @Test
    fun settleWinnerAndNull() {
        val c = chooser()
        c.fix("10.44.7.9")
        assertState(c, LaneKind.Near, "https://10.44.7.9:52811", "10.44.7.9", "https://10.44.7.9:52811")
        // the port the server answered on wins over the pairing's; a zone is dropped and IPv6 bracketed
        c.fix("fe80::a1b2%en3", lanPort = 60123)
        assertState(c, LaneKind.Near, "https://[fe80::a1b2]:60123", "fe80::a1b2%en3", "https://[fe80::a1b2]:60123")
        // no winner: Far, no near URL, the last pick kept
        c.fix(null)
        assertState(c, LaneKind.Far, null, "fe80::a1b2%en3", paired)
    }

    @Test
    fun localFailedKeepsLastWinner() {
        val c = chooser()
        c.fix("172.31.250.6")
        assertState(c, LaneKind.Near, "https://172.31.250.6:52811", "172.31.250.6", "https://172.31.250.6:52811")
        c.localBroke()
        assertState(c, LaneKind.Far, null, "172.31.250.6", paired)
    }

    @Test
    fun knownPutsLastWinnerFirst() {
        val c = chooser()
        val reported = listOf("alpha", "beta")
        assertEquals(reported, c.merged(reported)) // no last pick yet: unchanged
        c.fix("beta")
        assertEquals(listOf("beta", "alpha", "beta"), c.merged(reported)) // duplicates are left alone
        assertEquals(listOf("beta"), c.merged(listOf()))
    }

    @Test
    fun wantsRetest() {
        val c = chooser()
        val known = listOf("10.9.8.7")
        // any network is worth it, with somewhere to try
        assertTrue(c.wantsRetest(Carrier.Wireless, hotspot = false, known = known, hotspotGateways = listOf()))
        assertTrue(c.wantsRetest(Carrier.Cellular, hotspot = false, known = known, hotspotGateways = listOf()))
        // no network and no hotspot: not worth it
        assertFalse(c.wantsRetest(Carrier.Offline, hotspot = false, known = known, hotspotGateways = listOf()))
        // nowhere to try: a blank address and a malformed gateway
        assertFalse(c.wantsRetest(Carrier.Wireless, hotspot = false, known = listOf("\t"), hotspotGateways = listOf("router.home")))
        // offline, but hosting a hotspot whose /24 can be swept
        assertTrue(c.wantsRetest(Carrier.Offline, hotspot = true, known = listOf(), hotspotGateways = listOf("10.77.0.1")))
        // on Near: nothing better to find
        c.fix("10.9.8.7")
        assertFalse(c.wantsRetest(Carrier.Wireless, hotspot = false, known = known, hotspotGateways = listOf()))
        // back on Far: nothing reported, but the last pick is still somewhere to try
        c.localBroke()
        assertTrue(c.wantsRetest(Carrier.Cellular, hotspot = false, known = listOf(), hotspotGateways = listOf()))
    }

    @Test
    fun remoteFailuresExample() {
        val c = chooser()
        val t = 7.minutes + 250.milliseconds
        val failures = listOf(
            t to Duration.ZERO,
            t + 4.seconds to 8.seconds,
            t + 11.seconds to 16.seconds,
            t + 12.5.seconds to 32.seconds,
        )
        for ((at, hold) in failures) assertEquals("hold at $at", hold.ms, c.brokeInUse(LaneKind.Far, at.ms))
        val last = t + 12.5.seconds
        assertEquals(setOf(LaneKind.Far), sidelinedAt(c, last)) // Far sidelined, Near not
        assertEquals(setOf(LaneKind.Far), sidelinedAt(c, last + 32.seconds - 1.milliseconds))
        assertEquals(none, sidelinedAt(c, last + 32.seconds))
    }

    @Test
    fun holdsGrowToTwoMinutes() {
        val c = chooser()
        val expected = listOf(
            Duration.ZERO, 8.seconds, 16.seconds, 32.seconds, 64.seconds, 2.minutes, 2.minutes, 2.minutes,
        )
        val start = 33.minutes
        expected.forEachIndexed { i, hold ->
            assertEquals("failure ${i + 1}", hold.ms, c.brokeInUse(LaneKind.Far, (start + (3 * i).seconds).ms))
        }
    }

    @Test
    fun localFailuresExample() {
        val c = chooser()
        val t0 = 90.minutes + 32.1.seconds
        assertEquals(0L, c.brokeInUse(LaneKind.Near, t0.ms))
        assertEquals(none, sidelinedAt(c, t0)) // a hiccup demotes nothing
        assertEquals(8.seconds.ms, c.brokeInUse(LaneKind.Near, (t0 + 12.seconds).ms))
        assertEquals(setOf(LaneKind.Near), sidelinedAt(c, t0 + 12.seconds))
        assertEquals(setOf(LaneKind.Near), sidelinedAt(c, t0 + 20.seconds - 1.milliseconds))
        assertEquals(none, sidelinedAt(c, t0 + 20.seconds))
    }

    @Test
    fun quietSpellMakesAFailureAHiccupAgain() {
        val c = chooser()
        val window = LaneChooser.HEALTH_BUCKET_MS.milliseconds
        val first = 41.seconds
        val second = first + 3.seconds
        assertEquals(0L, c.brokeInUse(LaneKind.Far, first.ms))
        assertEquals(8.seconds.ms, c.brokeInUse(LaneKind.Far, second.ms))
        val third = second + window // exactly the window after: still counts up
        assertEquals(16.seconds.ms, c.brokeInUse(LaneKind.Far, third.ms))
        val fourth = third + window + 1.milliseconds // one millisecond more than the window: a hiccup again
        assertEquals(0L, c.brokeInUse(LaneKind.Far, fourth.ms))
        assertEquals(8.seconds.ms, c.brokeInUse(LaneKind.Far, (fourth + 250.milliseconds).ms))
    }

    @Test
    fun oneRoutesFailuresNeverDemoteTheOther() {
        val c = chooser()
        val start = 100.seconds
        // six Far failures 2 s apart: the last holds 2 minutes, from 110 s to 230 s
        for (i in 0 until 6) c.brokeInUse(LaneKind.Far, (start + (2 * i).seconds).ms)
        assertEquals(setOf(LaneKind.Far), sidelinedAt(c, 111.seconds))
        // Near's first failure is still a hiccup: its count is its own
        assertEquals(0L, c.brokeInUse(LaneKind.Near, 111.seconds.ms))
        assertEquals(setOf(LaneKind.Far), sidelinedAt(c, 111.seconds))
        assertEquals(8.seconds.ms, c.brokeInUse(LaneKind.Near, 113.seconds.ms))
        assertEquals(setOf(LaneKind.Near, LaneKind.Far), sidelinedAt(c, 113.seconds))
        assertEquals(setOf(LaneKind.Far), sidelinedAt(c, 121.seconds))
        // pausing Near doesn't touch Far, whose demotion has ended by then
        c.pause(LaneKind.Near, 15.minutes.ms)
        assertEquals(setOf(LaneKind.Near), sidelinedAt(c, 10.minutes))
    }

    @Test
    fun holdOnlyExtendsAndLeavesTheCountAlone() {
        val c = chooser()
        c.pause(LaneKind.Near, 70.seconds.ms)
        assertEquals(setOf(LaneKind.Near), sidelinedAt(c, 70.seconds - 1.milliseconds))
        c.pause(LaneKind.Near, 33.seconds.ms) // earlier: nothing changes
        assertEquals(setOf(LaneKind.Near), sidelinedAt(c, 70.seconds - 1.milliseconds))
        assertEquals(none, sidelinedAt(c, 70.seconds))
        c.pause(LaneKind.Near, 260.seconds.ms) // later: extends
        assertEquals(setOf(LaneKind.Near), sidelinedAt(c, 181.seconds))
        // the count was never touched: the first failure is a hiccup, and replaces the pause's end
        assertEquals(0L, c.brokeInUse(LaneKind.Near, 181.seconds.ms))
        assertEquals(none, sidelinedAt(c, 181.seconds))
        assertEquals(setOf(LaneKind.Near), sidelinedAt(c, 181.seconds - 1.milliseconds)) // until 181 s now, not 260 s
    }

    @Test
    fun failureReplacesAnEarlierLongerDemotion() {
        val c = chooser()
        c.brokeInUse(LaneKind.Far, 50.seconds.ms)
        c.brokeInUse(LaneKind.Far, 53.seconds.ms) // 8 s: until 61 s
        assertEquals(setOf(LaneKind.Far), sidelinedAt(c, 60.5.seconds))
        c.brokeInUse(LaneKind.Far, 57.seconds.ms) // 16 s: until 73 s
        assertEquals(setOf(LaneKind.Far), sidelinedAt(c, 72.seconds))
        assertEquals(none, sidelinedAt(c, 73.seconds))
    }
}
