package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import com.prudnikweb.hypernova.data.LaneKind.Near
import com.prudnikweb.hypernova.data.LaneKind.Far

/** The tests CHANGE-1.md lists, stated as behaviour only. */
class RouteChoiceChangeOneTest {
    private val s = 1_000L
    private val m = 60_000L
    private val none = emptySet<LaneKind>()
    private val noGw = emptyList<String>()

    // ---- RoundReferee: every cell of the settle table ---------------------------------------------

    /** The table's columns: nothing demoted, Far demoted (with or without Near), only Near demoted. */
    private val columns: List<Set<LaneKind>> = listOf(none, setOf(Far), setOf(Near, Far), setOf(Near))

    private fun judges(demoted: Set<LaneKind>) = listOf(true, false).map { RoundReferee(it, demoted) }

    @Test
    fun settleNothingAnsweredIsAlwaysNull() {
        val pendings = listOf(none, setOf(Near), setOf(Far), setOf(Near, Far))
        for (d in columns) for (j in judges(d)) for (p in pendings) {
            assertNull(j.decide(answered = none, pending = p))
        }
    }

    @Test
    fun settleLocalAlone() {
        for (d in columns) for (j in judges(d)) assertEquals(Near, j.decide(answered = setOf(Near), pending = none))
    }

    @Test
    fun settleLocalWithRemotePending() {
        for (d in listOf(none, setOf(Far), setOf(Near, Far))) for (j in judges(d)) {
            assertEquals(Near, j.decide(answered = setOf(Near), pending = setOf(Far)))
        }
        for (j in judges(setOf(Near))) assertNull(j.decide(answered = setOf(Near), pending = setOf(Far)))
    }

    @Test
    fun settleRemoteAlone() {
        for (d in columns) for (j in judges(d)) assertEquals(Far, j.decide(answered = setOf(Far), pending = none))
    }

    @Test
    fun settleRemoteWithLocalPending() {
        assertNull(RoundReferee(waitForLocal = true).decide(answered = setOf(Far), pending = setOf(Near)))
        assertEquals(Far, RoundReferee(waitForLocal = false).decide(answered = setOf(Far), pending = setOf(Near)))
        for (d in listOf(setOf(Far), setOf(Near, Far))) for (j in judges(d)) {
            assertNull(j.decide(answered = setOf(Far), pending = setOf(Near)))
        }
        for (j in judges(setOf(Near))) assertEquals(Far, j.decide(answered = setOf(Far), pending = setOf(Near)))
    }

    @Test
    fun settleBothAnswered() {
        for (d in listOf(none, setOf(Far), setOf(Near, Far))) for (j in judges(d)) {
            assertEquals(Near, j.decide(answered = setOf(Near, Far), pending = none))
        }
        for (j in judges(setOf(Near))) assertEquals(Far, j.decide(answered = setOf(Near, Far), pending = none))
    }

    @Test
    fun settleARouteBothAnsweredAndPendingCountsAsAnswered() {
        for (d in columns) for (j in judges(d)) {
            assertEquals(Near, j.decide(answered = setOf(Near), pending = setOf(Near)))
            assertEquals(Far, j.decide(answered = setOf(Far), pending = setOf(Far)))
            assertEquals(
                j.decide(answered = setOf(Near, Far), pending = none),
                j.decide(answered = setOf(Near, Far), pending = setOf(Near, Far)),
            )
            assertEquals(
                j.decide(answered = setOf(Far), pending = setOf(Near)),
                j.decide(answered = setOf(Far), pending = setOf(Near, Far)),
            )
            assertEquals(
                j.decide(answered = setOf(Near), pending = setOf(Far)),
                j.decide(answered = setOf(Near), pending = setOf(Near, Far)),
            )
        }
    }

    @Test
    fun upgradeAndMayImproveEveryCombination() {
        val pendings = listOf(none, setOf(Near), setOf(Far), setOf(Near, Far))
        for (d in columns) for (j in judges(d)) {
            val localOk = Near !in d
            for (cur in LaneKind.entries) for (k in LaneKind.entries) {
                assertEquals("$d $cur $k", cur == Far && k == Near && localOk, j.better(cur, k))
            }
            for (cur in LaneKind.entries) for (p in pendings) {
                assertEquals("$d $cur $p", cur == Far && Near in p && localOk, j.couldImprove(cur, p))
            }
        }
    }

    // ---- RetestEasing -------------------------------------------------------------------------

    @Test
    fun backoffFirstCallWithGatewaysStartsOver() {
        val b = RetestEasing(0)
        assertTrue(b.time(10 * s, listOf("192.168.43.1"), "n"))
        assertFalse(b.time(10 * s + 2 * m - 1, listOf("192.168.43.1"), "n")) // gap 0: 2 min
        assertTrue(b.time(10 * s + 2 * m, listOf("192.168.43.1"), "n"))
    }

    @Test
    fun backoffFirstCallWithNearStartsOver() {
        val b = RetestEasing(0)
        assertTrue(b.time(1, emptyList(), "n", near = true))
        assertFalse(b.time(1 + 30 * s - 1, emptyList(), "n", near = true))
        assertTrue(b.time(1 + 30 * s, emptyList(), "n", near = true))
    }

    @Test
    fun backoffFirstCallWithANetworkIsNotAStartOver() {
        val b = RetestEasing(0)
        assertFalse(b.time(1, noGw, "wifi"))
        assertFalse(b.time(2 * m - 1, noGw, "wifi"))
        assertTrue(b.time(2 * m, noGw, "wifi"))
        assertFalse(b.time(6 * m - 1, noGw, "wifi")) // gap 1: 4 min
        assertTrue(b.time(6 * m, noGw, "wifi"))
    }

    private data class RouteChoiceNet(val id: String)

    @Test
    fun backoffAnEqualNewNetworkObjectIsNotAChange() {
        val b = RetestEasing(0)
        assertFalse(b.time(1, noGw, RouteChoiceNet("a")))
        assertFalse(b.time(2, noGw, RouteChoiceNet("a")))
        assertTrue(b.time(2 * m, noGw, RouteChoiceNet("a")))
        assertTrue(b.time(2 * m + 1, noGw, RouteChoiceNet("b")))
    }

    @Test
    fun backoffNearAndNotNearMixedTheGapFollowsTheCallThatSetsIt() {
        val b = RetestEasing(0)
        assertTrue(b.time(2 * m, noGw, "n")) // sets gap 1 not near: 4 min, due at 6 min
        assertFalse(b.time(6 * m - 1, noGw, "n"))
        // near switches on: a start over, gap 0 near = 30 s
        assertTrue(b.time(6 * m, noGw, "n", near = true))
        // stays near no more; the gap set earlier is still what counts
        assertFalse(b.time(6 * m + 29 * s, noGw, "n", near = false))
        assertTrue(b.time(6 * m + 30 * s, noGw, "n", near = false)) // sets gap 1 not near: 4 min
        assertFalse(b.time(6 * m + 30 * s + 4 * m - 1, noGw, "n", near = false))
        // back to near: start over again
        assertTrue(b.time(6 * m + 30 * s + 4 * m - 1, noGw, "n", near = true)) // gap 0 near: 30 s
        val t = 6 * m + 30 * s + 4 * m - 1
        assertTrue(b.time(t + 30 * s, noGw, "n", near = true)) // gap 1 near: 60 s
        assertFalse(b.time(t + 90 * s - 1, noGw, "n", near = true))
        assertTrue(b.time(t + 90 * s, noGw, "n", near = false)) // gap 2 not near: 8 min
        assertFalse(b.time(t + 90 * s + 8 * m - 1, noGw, "n", near = false))
        assertTrue(b.time(t + 90 * s + 8 * m, noGw, "n", near = false))
    }

    @Test
    fun backoffStartOverInTheMiddleOfANearSchedule() {
        val b = RetestEasing(0)
        assertTrue(b.time(0, noGw, "n", near = true)) // gap 0: 30 s
        assertTrue(b.time(30 * s, noGw, "n", near = true)) // gap 1: 60 s
        assertTrue(b.time(90 * s, noGw, "n", near = true)) // gap 2: 120 s
        assertFalse(b.time(100 * s, noGw, "n", near = true))
        assertTrue(b.time(100 * s, noGw, "other", near = true)) // start over: gap 0 again
        assertFalse(b.time(130 * s - 1, noGw, "other", near = true))
        assertTrue(b.time(130 * s, noGw, "other", near = true)) // gap 1: 60 s
        assertFalse(b.time(190 * s - 1, noGw, "other", near = true))
        assertTrue(b.time(190 * s, noGw, "other", near = true))
    }

    // ---- brokeInUse ----------------------------------------------------------------------------

    @Test
    fun failuresExactlyTheWindowApartContinueOneMoreStartsAgain() {
        val w = LaneChooser.HEALTH_BUCKET_MS
        val c = LaneChooser("https://mac.example.com", 47323)
        assertEquals(0L, c.brokeInUse(Far, 0))
        assertEquals(8 * s, c.brokeInUse(Far, w))
        assertEquals(16 * s, c.brokeInUse(Far, 2 * w))
        assertEquals(0L, c.brokeInUse(Far, 3 * w + 1))
        assertEquals(8 * s, c.brokeInUse(Far, 3 * w + 1))
    }

    @Test
    fun aFailureWithHoldZeroEndsALongerHold() {
        val c = LaneChooser("https://mac.example.com", 47323)
        c.pause(Near, 10 * m)
        assertEquals(setOf(Near), c.sidelined(5 * m))
        assertEquals(0L, c.brokeInUse(Near, 5 * m))
        assertEquals(emptySet<LaneKind>(), c.sidelined(5 * m))
    }

    @Test
    fun aFailureReplacesALaterHoldEnd() {
        val c = LaneChooser("https://mac.example.com", 47323)
        assertEquals(0L, c.brokeInUse(Near, 0))
        c.pause(Near, 10 * m)
        assertEquals(8 * s, c.brokeInUse(Near, 1 * m)) // streak 2: ends at 1 min 8 s, not 10 min
        assertEquals(setOf(Near), c.sidelined(1 * m + 8 * s - 1))
        assertEquals(emptySet<LaneKind>(), c.sidelined(1 * m + 8 * s))
    }

    @Test
    fun aStreakOfSevenHolds120s() {
        val c = LaneChooser("https://mac.example.com", 47323)
        val holds = (0 until 7).map { c.brokeInUse(Far, it * 10 * s) }
        assertEquals(listOf(0L, 8 * s, 16 * s, 32 * s, 64 * s, 120 * s, 120 * s), holds)
        assertEquals(120 * s, c.brokeInUse(Far, 70 * s))
        assertEquals(setOf(Far), c.sidelined(70 * s + 120 * s - 1))
        assertEquals(emptySet<LaneKind>(), c.sidelined(70 * s + 120 * s))
    }

    @Test
    fun wantsRecheckNeedsSomewhereToTryLocal() {
        val c = LaneChooser("https://mac.example.com", 47323)
        assertFalse(c.wantsRetest(Carrier.Wireless, false, known = listOf(" ", ""), hotspotGateways = listOf("x")))
        assertTrue(c.wantsRetest(Carrier.Wireless, false, known = listOf(" ", "fd00::1"), hotspotGateways = noGw))
        assertTrue(c.wantsRetest(Carrier.Offline, true, known = emptyList(), hotspotGateways = listOf("192.168.43.1")))
        assertFalse(c.wantsRetest(Carrier.Offline, false, known = listOf("192.168.1.20"), hotspotGateways = noGw))
        c.fix("192.168.1.20")
        assertFalse(c.wantsRetest(Carrier.Wireless, false, known = listOf("192.168.1.20"), hotspotGateways = noGw))
        c.localBroke()
        assertTrue(c.wantsRetest(Carrier.Cellular, false, known = emptyList(), hotspotGateways = noGw)) // last winner
    }

    // ---- the back-off table ---------------------------------------------------------------------

    @Test
    fun backoffNumbersTable() {
        val rows = listOf(
            Int.MIN_VALUE to Triple(8 * s, 30 * s, 2 * m),
            -1 to Triple(8 * s, 30 * s, 2 * m),
            0 to Triple(8 * s, 30 * s, 2 * m),
            1 to Triple(16 * s, 60 * s, 4 * m),
            2 to Triple(32 * s, 120 * s, 8 * m),
            3 to Triple(64 * s, 120 * s, 16 * m),
            4 to Triple(120 * s, 120 * s, 30 * m),
            5 to Triple(120 * s, 120 * s, 30 * m),
            9 to Triple(120 * s, 120 * s, 30 * m),
            63 to Triple(120 * s, 120 * s, 30 * m),
            64 to Triple(120 * s, 120 * s, 30 * m),
            Int.MAX_VALUE to Triple(120 * s, 120 * s, 30 * m),
        )
        for ((n, want) in rows) {
            assertEquals("failed $n", want.first, LaneRules.brokeRetestMs(n))
            assertEquals("near $n", want.second, LaneRules.nearRetestMs(n))
            assertEquals("delay $n", want.third, LaneRules.retestDelayMs(n))
        }
    }

    // ---- URLs -----------------------------------------------------------------------------------

    @Test
    fun hostOfHalfBrackets() {
        assertEquals("fd00::1", LaneRules.normalHost("[fd00::1"))
        assertEquals("fd00::1", LaneRules.normalHost("fd00::1]"))
        assertEquals("fd00::1", LaneRules.normalHost(" [FD00::1] "))
        assertEquals("mac.example.com", LaneRules.normalHost("Mac.Example.COM"))
    }

    @Test
    fun rebaseOfAnUnparsableUrlIsTheUrlAsGiven() {
        val bad = " http://a b/c?d "
        assertEquals(bad, LaneRules.moveTo(bad, "https://192.168.1.20:47323"))
        assertEquals("%zz", LaneRules.moveTo("%zz", "https://192.168.1.20:47323"))
    }

    @Test
    fun originOfASchemeWithNoDefaultPort() {
        assertEquals(LaneRules.Site("ftp", "mac.example.com", -1), LaneRules.siteOf("FTP://Mac.Example.com/x"))
        assertEquals(LaneRules.Site("ftp", "mac.example.com", 21), LaneRules.siteOf("ftp://mac.example.com:21"))
        assertEquals(LaneRules.Site("ws", "h", 80), LaneRules.siteOf("ws://h"))
        assertEquals(LaneRules.Site("wss", "h", 443), LaneRules.siteOf("wss://h"))
    }

    // ---- sortOut -------------------------------------------------------------------------------

    @Test
    fun classifyAChainThatLoopsBackOnItself() {
        val a = RuntimeException("outer")
        val b = IllegalStateException("inner")
        a.initCause(b)
        b.initCause(a)
        assertEquals(DialResult.Broke to "RuntimeException: outer", LaneRules.sortOut(a))
        val t = SocketTimeoutException("slow")
        val u = RuntimeException("wrap", t)
        t.initCause(u)
        assertEquals(DialResult.TooSlow to null, LaneRules.sortOut(u))
    }

    @Test
    fun classifyAPinRefusalNinthInTheChainIsNotSeen() {
        var e: Throwable = CertificateException("pinned certificate: Wrong")
        repeat(8) { e = RuntimeException("w$it", e) }
        val (r, d) = LaneRules.sortOut(e)
        assertEquals(DialResult.Broke, r)
        assertEquals("RuntimeException: w7", d)
        // eighth: still seen
        var f: Throwable = CertificateException("pinned certificate: Expired")
        repeat(7) { f = RuntimeException("w$it", f) }
        assertEquals(DialResult.AnchorStale to null, LaneRules.sortOut(f))
    }

    @Test
    fun classifyTheHigherRowWins() {
        // NoName (row 2) over Refused (row 4)
        assertEquals(DialResult.NoDns to null, LaneRules.sortOut(UnknownHostException("connection refused")))
        // Pin (row 1) over Timeout (row 6) and Tls
        val pin = SSLHandshakeException("timed out")
        pin.initCause(CertificateException("pinned certificate: Wrong"))
        assertEquals(DialResult.AnchorWrong to null, LaneRules.sortOut(pin))
        // The first pin refusal in chain order decides
        val two = CertificateException("pinned certificate: Expired", CertificateException("pinned certificate: Wrong"))
        assertEquals(DialResult.AnchorStale to null, LaneRules.sortOut(two))
        // Closed (row 5) over Timeout (row 6)
        assertEquals(
            DialResult.Shut to "connection reset",
            LaneRules.sortOut(SocketTimeoutException("Connection reset")),
        )
        // Unreachable by message (row 3) over Refused (row 4)
        assertEquals(DialResult.NoRoute to null, LaneRules.sortOut(RuntimeException("refused: unreachable")))
        // Timeout (row 6) over Tls (row 8)
        assertEquals(DialResult.TooSlow to null, LaneRules.sortOut(SSLHandshakeException("Timeout")))
    }
}
