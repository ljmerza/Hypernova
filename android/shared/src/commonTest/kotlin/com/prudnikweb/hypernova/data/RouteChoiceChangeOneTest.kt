package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.RouteKind.Local
import com.prudnikweb.hypernova.data.RouteKind.Remote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException

/** The tests CHANGE-1.md lists, stated as behaviour only. */
class RouteChoiceChangeOneTest {
    private val s = 1_000L
    private val m = 60_000L
    private val none = emptySet<RouteKind>()
    private val noGw = emptyList<String>()

    // ---- RoundJudge: every cell of the settle table ---------------------------------------------

    /** The table's columns: nothing demoted, Remote demoted (with or without Local), only Local demoted. */
    private val columns: List<Set<RouteKind>> = listOf(none, setOf(Remote), setOf(Local, Remote), setOf(Local))

    private fun judges(demoted: Set<RouteKind>) = listOf(true, false).map { RoundJudge(it, demoted) }

    @Test
    fun settleNothingAnsweredIsAlwaysNull() {
        val pendings = listOf(none, setOf(Local), setOf(Remote), setOf(Local, Remote))
        for (d in columns) for (j in judges(d)) for (p in pendings) {
            assertNull(j.settle(answered = none, pending = p))
        }
    }

    @Test
    fun settleLocalAlone() {
        for (d in columns) for (j in judges(d)) assertEquals(Local, j.settle(answered = setOf(Local), pending = none))
    }

    @Test
    fun settleLocalWithRemotePending() {
        for (d in listOf(none, setOf(Remote), setOf(Local, Remote))) for (j in judges(d)) {
            assertEquals(Local, j.settle(answered = setOf(Local), pending = setOf(Remote)))
        }
        for (j in judges(setOf(Local))) assertNull(j.settle(answered = setOf(Local), pending = setOf(Remote)))
    }

    @Test
    fun settleRemoteAlone() {
        for (d in columns) for (j in judges(d)) assertEquals(Remote, j.settle(answered = setOf(Remote), pending = none))
    }

    @Test
    fun settleRemoteWithLocalPending() {
        assertNull(RoundJudge(waitForLocal = true).settle(answered = setOf(Remote), pending = setOf(Local)))
        assertEquals(Remote, RoundJudge(waitForLocal = false).settle(answered = setOf(Remote), pending = setOf(Local)))
        for (d in listOf(setOf(Remote), setOf(Local, Remote))) for (j in judges(d)) {
            assertNull(j.settle(answered = setOf(Remote), pending = setOf(Local)))
        }
        for (j in judges(setOf(Local))) assertEquals(Remote, j.settle(answered = setOf(Remote), pending = setOf(Local)))
    }

    @Test
    fun settleBothAnswered() {
        for (d in listOf(none, setOf(Remote), setOf(Local, Remote))) for (j in judges(d)) {
            assertEquals(Local, j.settle(answered = setOf(Local, Remote), pending = none))
        }
        for (j in judges(setOf(Local))) assertEquals(Remote, j.settle(answered = setOf(Local, Remote), pending = none))
    }

    @Test
    fun settleARouteBothAnsweredAndPendingCountsAsAnswered() {
        for (d in columns) for (j in judges(d)) {
            assertEquals(Local, j.settle(answered = setOf(Local), pending = setOf(Local)))
            assertEquals(Remote, j.settle(answered = setOf(Remote), pending = setOf(Remote)))
            assertEquals(
                j.settle(answered = setOf(Local, Remote), pending = none),
                j.settle(answered = setOf(Local, Remote), pending = setOf(Local, Remote)),
            )
            assertEquals(
                j.settle(answered = setOf(Remote), pending = setOf(Local)),
                j.settle(answered = setOf(Remote), pending = setOf(Local, Remote)),
            )
            assertEquals(
                j.settle(answered = setOf(Local), pending = setOf(Remote)),
                j.settle(answered = setOf(Local), pending = setOf(Local, Remote)),
            )
        }
    }

    @Test
    fun upgradeAndMayImproveEveryCombination() {
        val pendings = listOf(none, setOf(Local), setOf(Remote), setOf(Local, Remote))
        for (d in columns) for (j in judges(d)) {
            val localOk = Local !in d
            for (cur in RouteKind.entries) for (k in RouteKind.entries) {
                assertEquals("$d $cur $k", cur == Remote && k == Local && localOk, j.upgrade(cur, k))
            }
            for (cur in RouteKind.entries) for (p in pendings) {
                assertEquals("$d $cur $p", cur == Remote && Local in p && localOk, j.mayImprove(cur, p))
            }
        }
    }

    // ---- RecheckBackoff -------------------------------------------------------------------------

    @Test
    fun backoffFirstCallWithGatewaysStartsOver() {
        val b = RecheckBackoff(0)
        assertTrue(b.due(10 * s, listOf("192.168.43.1"), "n"))
        assertFalse(b.due(10 * s + 2 * m - 1, listOf("192.168.43.1"), "n")) // gap 0: 2 min
        assertTrue(b.due(10 * s + 2 * m, listOf("192.168.43.1"), "n"))
    }

    @Test
    fun backoffFirstCallWithNearStartsOver() {
        val b = RecheckBackoff(0)
        assertTrue(b.due(1, emptyList(), "n", near = true))
        assertFalse(b.due(1 + 30 * s - 1, emptyList(), "n", near = true))
        assertTrue(b.due(1 + 30 * s, emptyList(), "n", near = true))
    }

    @Test
    fun backoffFirstCallWithANetworkIsNotAStartOver() {
        val b = RecheckBackoff(0)
        assertFalse(b.due(1, noGw, "wifi"))
        assertFalse(b.due(2 * m - 1, noGw, "wifi"))
        assertTrue(b.due(2 * m, noGw, "wifi"))
        assertFalse(b.due(6 * m - 1, noGw, "wifi")) // gap 1: 4 min
        assertTrue(b.due(6 * m, noGw, "wifi"))
    }

    private data class RouteChoiceNet(val id: String)

    @Test
    fun backoffAnEqualNewNetworkObjectIsNotAChange() {
        val b = RecheckBackoff(0)
        assertFalse(b.due(1, noGw, RouteChoiceNet("a")))
        assertFalse(b.due(2, noGw, RouteChoiceNet("a")))
        assertTrue(b.due(2 * m, noGw, RouteChoiceNet("a")))
        assertTrue(b.due(2 * m + 1, noGw, RouteChoiceNet("b")))
    }

    @Test
    fun backoffNearAndNotNearMixedTheGapFollowsTheCallThatSetsIt() {
        val b = RecheckBackoff(0)
        assertTrue(b.due(2 * m, noGw, "n")) // sets gap 1 not near: 4 min, due at 6 min
        assertFalse(b.due(6 * m - 1, noGw, "n"))
        // near switches on: a start over, gap 0 near = 30 s
        assertTrue(b.due(6 * m, noGw, "n", near = true))
        // stays near no more; the gap set earlier is still what counts
        assertFalse(b.due(6 * m + 29 * s, noGw, "n", near = false))
        assertTrue(b.due(6 * m + 30 * s, noGw, "n", near = false)) // sets gap 1 not near: 4 min
        assertFalse(b.due(6 * m + 30 * s + 4 * m - 1, noGw, "n", near = false))
        // back to near: start over again
        assertTrue(b.due(6 * m + 30 * s + 4 * m - 1, noGw, "n", near = true)) // gap 0 near: 30 s
        val t = 6 * m + 30 * s + 4 * m - 1
        assertTrue(b.due(t + 30 * s, noGw, "n", near = true)) // gap 1 near: 60 s
        assertFalse(b.due(t + 90 * s - 1, noGw, "n", near = true))
        assertTrue(b.due(t + 90 * s, noGw, "n", near = false)) // gap 2 not near: 8 min
        assertFalse(b.due(t + 90 * s + 8 * m - 1, noGw, "n", near = false))
        assertTrue(b.due(t + 90 * s + 8 * m, noGw, "n", near = false))
    }

    @Test
    fun backoffStartOverInTheMiddleOfANearSchedule() {
        val b = RecheckBackoff(0)
        assertTrue(b.due(0, noGw, "n", near = true)) // gap 0: 30 s
        assertTrue(b.due(30 * s, noGw, "n", near = true)) // gap 1: 60 s
        assertTrue(b.due(90 * s, noGw, "n", near = true)) // gap 2: 120 s
        assertFalse(b.due(100 * s, noGw, "n", near = true))
        assertTrue(b.due(100 * s, noGw, "other", near = true)) // start over: gap 0 again
        assertFalse(b.due(130 * s - 1, noGw, "other", near = true))
        assertTrue(b.due(130 * s, noGw, "other", near = true)) // gap 1: 60 s
        assertFalse(b.due(190 * s - 1, noGw, "other", near = true))
        assertTrue(b.due(190 * s, noGw, "other", near = true))
    }

    // ---- failedInUse ----------------------------------------------------------------------------

    @Test
    fun failuresExactlyTheWindowApartContinueOneMoreStartsAgain() {
        val w = RouteChooser.HEALTH_WINDOW_MS
        val c = RouteChooser("https://mac.example.com", 47323)
        assertEquals(0L, c.failedInUse(Remote, 0))
        assertEquals(8 * s, c.failedInUse(Remote, w))
        assertEquals(16 * s, c.failedInUse(Remote, 2 * w))
        assertEquals(0L, c.failedInUse(Remote, 3 * w + 1))
        assertEquals(8 * s, c.failedInUse(Remote, 3 * w + 1))
    }

    @Test
    fun aFailureWithHoldZeroEndsALongerHold() {
        val c = RouteChooser("https://mac.example.com", 47323)
        c.hold(Local, 10 * m)
        assertEquals(setOf(Local), c.demoted(5 * m))
        assertEquals(0L, c.failedInUse(Local, 5 * m))
        assertEquals(emptySet<RouteKind>(), c.demoted(5 * m))
    }

    @Test
    fun aFailureReplacesALaterHoldEnd() {
        val c = RouteChooser("https://mac.example.com", 47323)
        assertEquals(0L, c.failedInUse(Local, 0))
        c.hold(Local, 10 * m)
        assertEquals(8 * s, c.failedInUse(Local, 1 * m)) // streak 2: ends at 1 min 8 s, not 10 min
        assertEquals(setOf(Local), c.demoted(1 * m + 8 * s - 1))
        assertEquals(emptySet<RouteKind>(), c.demoted(1 * m + 8 * s))
    }

    @Test
    fun aStreakOfSevenHolds120s() {
        val c = RouteChooser("https://mac.example.com", 47323)
        val holds = (0 until 7).map { c.failedInUse(Remote, it * 10 * s) }
        assertEquals(listOf(0L, 8 * s, 16 * s, 32 * s, 64 * s, 120 * s, 120 * s), holds)
        assertEquals(120 * s, c.failedInUse(Remote, 70 * s))
        assertEquals(setOf(Remote), c.demoted(70 * s + 120 * s - 1))
        assertEquals(emptySet<RouteKind>(), c.demoted(70 * s + 120 * s))
    }

    @Test
    fun wantsRecheckNeedsSomewhereToTryLocal() {
        val c = RouteChooser("https://mac.example.com", 47323)
        assertFalse(c.wantsRecheck(NetKind.Wifi, false, known = listOf(" ", ""), hotspotGateways = listOf("x")))
        assertTrue(c.wantsRecheck(NetKind.Wifi, false, known = listOf(" ", "fd00::1"), hotspotGateways = noGw))
        assertTrue(c.wantsRecheck(NetKind.None, true, known = emptyList(), hotspotGateways = listOf("192.168.43.1")))
        assertFalse(c.wantsRecheck(NetKind.None, false, known = listOf("192.168.1.20"), hotspotGateways = noGw))
        c.settle("192.168.1.20")
        assertFalse(c.wantsRecheck(NetKind.Wifi, false, known = listOf("192.168.1.20"), hotspotGateways = noGw))
        c.localFailed()
        assertTrue(c.wantsRecheck(NetKind.Mobile, false, known = emptyList(), hotspotGateways = noGw)) // last winner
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
            assertEquals("failed $n", want.first, RoutePolicy.failedRecheckMs(n))
            assertEquals("near $n", want.second, RoutePolicy.nearRecheckMs(n))
            assertEquals("delay $n", want.third, RoutePolicy.recheckDelayMs(n))
        }
    }

    // ---- URLs -----------------------------------------------------------------------------------

    @Test
    fun hostOfHalfBrackets() {
        assertEquals("fd00::1", RoutePolicy.hostOf("[fd00::1"))
        assertEquals("fd00::1", RoutePolicy.hostOf("fd00::1]"))
        assertEquals("fd00::1", RoutePolicy.hostOf(" [FD00::1] "))
        assertEquals("mac.example.com", RoutePolicy.hostOf("Mac.Example.COM"))
    }

    @Test
    fun rebaseOfAnUnparsableUrlIsTheUrlAsGiven() {
        val bad = " http://a b/c?d "
        assertEquals(bad, RoutePolicy.rebase(bad, "https://192.168.1.20:47323"))
        assertEquals("%zz", RoutePolicy.rebase("%zz", "https://192.168.1.20:47323"))
    }

    @Test
    fun originOfASchemeWithNoDefaultPort() {
        assertEquals(RoutePolicy.Origin("ftp", "mac.example.com", -1), RoutePolicy.originOf("FTP://Mac.Example.com/x"))
        assertEquals(RoutePolicy.Origin("ftp", "mac.example.com", 21), RoutePolicy.originOf("ftp://mac.example.com:21"))
        assertEquals(RoutePolicy.Origin("ws", "h", 80), RoutePolicy.originOf("ws://h"))
        assertEquals(RoutePolicy.Origin("wss", "h", 443), RoutePolicy.originOf("wss://h"))
    }

    // ---- classify -------------------------------------------------------------------------------

    @Test
    fun classifyAChainThatLoopsBackOnItself() {
        val a = RuntimeException("outer")
        val b = IllegalStateException("inner")
        a.initCause(b)
        b.initCause(a)
        assertEquals(ConnResult.Failed to "RuntimeException: outer", RoutePolicy.classify(a))
        val t = SocketTimeoutException("slow")
        val u = RuntimeException("wrap", t)
        t.initCause(u)
        assertEquals(ConnResult.Timeout to null, RoutePolicy.classify(u))
    }

    @Test
    fun classifyAPinRefusalNinthInTheChainIsNotSeen() {
        var e: Throwable = CertificateException("pinned certificate: Wrong")
        repeat(8) { e = RuntimeException("w$it", e) }
        val (r, d) = RoutePolicy.classify(e)
        assertEquals(ConnResult.Failed, r)
        assertEquals("RuntimeException: w7", d)
        // eighth: still seen
        var f: Throwable = CertificateException("pinned certificate: Expired")
        repeat(7) { f = RuntimeException("w$it", f) }
        assertEquals(ConnResult.PinExpired to null, RoutePolicy.classify(f))
    }

    @Test
    fun classifyTheHigherRowWins() {
        // NoName (row 2) over Refused (row 4)
        assertEquals(ConnResult.NoName to null, RoutePolicy.classify(UnknownHostException("connection refused")))
        // Pin (row 1) over Timeout (row 6) and Tls
        val pin = SSLHandshakeException("timed out")
        pin.initCause(CertificateException("pinned certificate: Wrong"))
        assertEquals(ConnResult.PinWrong to null, RoutePolicy.classify(pin))
        // The first pin refusal in chain order decides
        val two = CertificateException("pinned certificate: Expired", CertificateException("pinned certificate: Wrong"))
        assertEquals(ConnResult.PinExpired to null, RoutePolicy.classify(two))
        // Closed (row 5) over Timeout (row 6)
        assertEquals(
            ConnResult.Closed to "connection reset",
            RoutePolicy.classify(SocketTimeoutException("Connection reset")),
        )
        // Unreachable by message (row 3) over Refused (row 4)
        assertEquals(ConnResult.Unreachable to null, RoutePolicy.classify(RuntimeException("refused: unreachable")))
        // Timeout (row 6) over Tls (row 8)
        assertEquals(ConnResult.Timeout to null, RoutePolicy.classify(SSLHandshakeException("Timeout")))
    }
}
