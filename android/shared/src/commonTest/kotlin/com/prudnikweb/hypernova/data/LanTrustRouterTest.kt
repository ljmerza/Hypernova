package com.prudnikweb.hypernova.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeout
import com.prudnikweb.hypernova.data.LanTrustKit.FakeNet
import com.prudnikweb.hypernova.data.LanTrustKit.PlainServer
import com.prudnikweb.hypernova.data.LanTrustKit.Rig
import com.prudnikweb.hypernova.data.LanTrustKit.TlsServer
import com.prudnikweb.hypernova.data.LanTrustKit.WatchMode
import com.prudnikweb.hypernova.data.LanTrustKit.closeAll
import com.prudnikweb.hypernova.data.LanTrustKit.closedPort
import com.prudnikweb.hypernova.data.LanTrustKit.fp
import com.prudnikweb.hypernova.data.LanTrustKit.identity
import com.prudnikweb.hypernova.data.LanTrustKit.log
import com.prudnikweb.hypernova.data.LanTrustKit.logOf
import com.prudnikweb.hypernova.data.LanTrustKit.pairing
import com.prudnikweb.hypernova.data.LanTrustKit.serverCert
import com.prudnikweb.hypernova.data.LanTrustKit.waitFor
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport

/** `LocalNetLanes`'s behaviour, against real pinned listeners on 127.0.0.1. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LanTrustRouterTest {
    @Before
    fun clearLog() = DialLog.clear()

    private fun refusedBase() = "http://127.0.0.1:${closedPort()}"

    /** This phone "in the server's subnet" (127/8, as far as `sameSubnet` can tell). */
    private fun nearNet() = FakeNet(subnets = listOf("127.0.0.9" to 8))

    private fun networkLines() = logOf(DialKind.Net).map { it.content!! }

    private fun prepareInThread(rig: Rig, reason: String, out: AtomicReference<Any?>): Thread {
        val t = Thread {
            out.set(
                try {
                    runBlocking { withTimeout(30_000) { rig.router.ready(reason) } }
                } catch (e: Throwable) {
                    e
                },
            )
        }
        t.isDaemon = true
        t.start()
        // Once it parks it has handed its work to the main thread; flushing that thread lets it run.
        waitFor("prepare to wait") { t.state == Thread.State.WAITING || t.state == Thread.State.TIMED_WAITING }
        rig.on { }
        return t
    }

    // ---- choosing -------------------------------------------------------------------------------

    @Test
    fun aRoundSettlesOnLocalAndPublishesThePinAndTheIdentity() {
        val a = serverCert()
        val id = identity()
        val s = TlsServer(a)
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = id)
        try {
            rig.start()
            val r = rig.nextRoute()
            assertEquals(LaneKind.Near, r.category)
            assertEquals("https://127.0.0.1:${s.port}", r.root)
            assertEquals(fp(a), r.certHash)
            assertSame(id, r.keys)
            assertSame(r, rig.router.lane)
            assertEquals(LaneKind.Near, rig.router.category)
            assertSame(r, OpenLanes.lane(rig.pairing.address))
            waitFor("the report") { rig.router.findings?.pick == LaneKind.Near }
            val t = rig.router.findings!!.forLane(LaneKind.Near)!!
            assertEquals(DialResult.Fine, t.outcome)
            assertEquals("127.0.0.1:${s.port}", t.aim)
            // The published client is the pinned one: it reaches the listener and shows the identity.
            r.http.newCall(Request.Builder().url(r.root + "/v1/other").build()).execute().use { assertEquals(200, it.code) }
            assertTrue(s.clientChains.all { it == id.certificates.toList() })
        } finally {
            closeAll(rig, s)
        }
    }

    @Test
    fun theBaseUrlIsChosenWhenLocalCantBe() {
        val base = PlainServer()
        val rig = Rig(pairing(base.base, fp(serverCert()), closedPort()), net = nearNet())
        try {
            val rep = rig.startAndSettle()
            assertEquals(LaneKind.Far, rep.pick)
            assertEquals(DialResult.Rejected, rep.forLane(LaneKind.Near)!!.outcome)
            assertEquals(DialResult.Fine, rep.forLane(LaneKind.Far)!!.outcome)
            assertEquals("127.0.0.1:${base.port}", rep.forLane(LaneKind.Far)!!.aim)
            assertEquals(LaneKind.Far, rig.router.category)
            assertSame(Http.plain, rig.router.lane.http)
            assertTrue(rig.published.isEmpty()) // it was on the base URL already
            val decision = logOf(DialKind.Lane).last()
            assertEquals(DialResult.Fine, decision.outcome)
            assertEquals(LaneKind.Far, decision.lane)
            assertEquals("127.0.0.1:${base.port}", decision.aim)
            assertEquals("the base URL answered as it is; Local refused", decision.content)
        } finally {
            closeAll(rig, base)
        }
    }

    @Test
    fun localIsPreferredWhenBothAnswer() {
        val a = serverCert()
        val s = TlsServer(a)
        val base = PlainServer()
        val rig = Rig(pairing(base.base, fp(a), s.port), net = nearNet(), identity = identity())
        try {
            val rep = rig.startAndSettle()
            assertEquals(LaneKind.Near, rep.pick)
            assertTrue(rep.local)
            assertEquals(LaneKind.Near, rig.nextRoute().category)
        } finally {
            closeAll(rig, s, base)
        }
    }

    @Test
    fun anUpgradeToLocalAfterSettlingOnTheBaseUrlCallsOnRoute() {
        val a = serverCert()
        val release = CountDownLatch(1)
        val s = TlsServer(a, respond = { release.await(20, TimeUnit.SECONDS); LanTrustKit.ok() })
        val base = PlainServer()
        val rig = Rig(pairing(base.base, fp(a), s.port), identity = identity()) // not near, no hotspot
        try {
            val first = rig.startAndSettle()
            assertEquals(LaneKind.Far, first.pick)
            assertTrue(rig.published.isEmpty())
            release.countDown()
            val r = rig.nextRoute()
            assertEquals(LaneKind.Near, r.category)
            assertEquals(LaneKind.Near, rig.router.findings!!.pick)
            // The first decision was the base URL; the upgrade came after it (however many rounds ran).
            val decisions = logOf(DialKind.Lane).map { it.content }
            assertEquals("the base URL answered as it is", decisions.first())
            assertTrue(decisions.drop(1).contains("Local answered after all: moving to it; base URL answered"))
        } finally {
            release.countDown()
            closeAll(rig, s, base)
        }
    }

    // ---- prepare --------------------------------------------------------------------------------

    @Test
    fun prepareReusesAFreshReportUntilTimeOrTroubleSaysOtherwise() {
        val a = serverCert()
        val s = TlsServer(a)
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
        try {
            rig.start()
            rig.nextRoute()
            waitFor("the report") { rig.router.findings?.pick == LaneKind.Near }
            rig.waitIdle()
            val first = rig.router.findings!!
            val asked = s.requests.size
            val linesBefore = networkLines().size
            assertSame(first, rig.prepare())
            assertEquals(asked, s.requests.size)
            assertEquals(linesBefore, networkLines().size) // reused: no round of its own
            assertTrue(networkLines().none { it.startsWith("lantrust prepare: ") })
            // A hold noted since: a new round, even though the report is fresh.
            rig.on { pause(LaneKind.Far, 1_000, "lantrust hold") }
            val second = rig.prepare("after a hold")
            assertNotSame(first, second)
            assertEquals(LaneKind.Near, second.pick)
            assertTrue(networkLines().any { it.startsWith("after a hold: ") })
            assertSame(second, rig.prepare())
            // Old by the clock: a new round.
            rig.clock.now.addAndGet(LaneRules.RECENT_MS)
            val third = rig.prepare("stale")
            assertNotSame(second, third)
            assertTrue(networkLines().any { it.startsWith("stale: ") })
        } finally {
            closeAll(rig, s)
        }
    }

    @Test
    fun prepareJoinsTheRoundUnderWay() {
        val a = serverCert()
        val gate = CountDownLatch(1)
        val s = TlsServer(a, respond = { gate.await(20, TimeUnit.SECONDS); LanTrustKit.ok() })
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
        val out = AtomicReference<Any?>()
        try {
            rig.start()
            waitFor("the round to reach the listener") { s.requests.isNotEmpty() }
            val t = prepareInThread(rig, "joined", out)
            gate.countDown()
            t.join(30_000)
            val rep = out.get() as LaneReport
            assertEquals(LaneKind.Near, rep.pick)
            assertSame(rig.router.findings, rep)
            // It joined the round under way: no round of its own.
            assertEquals("network is Wi-Fi: Wi-Fi", networkLines().first())
            assertTrue(networkLines().none { it.startsWith("joined: ") })
        } finally {
            gate.countDown()
            closeAll(rig, s)
        }
    }

    @Test
    fun prepareFollowsARoundReplacedByRecheck() {
        val a = serverCert()
        val gate = CountDownLatch(1)
        val s = TlsServer(a, respond = { gate.await(20, TimeUnit.SECONDS); LanTrustKit.ok() })
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
        val out = AtomicReference<Any?>()
        try {
            rig.start()
            waitFor("the round to reach the listener") { s.requests.isNotEmpty() }
            val t = prepareInThread(rig, "joined", out)
            rig.on { retest("replacing it") }
            waitFor("the new round to reach the listener") { s.requests.size >= 2 }
            gate.countDown()
            t.join(30_000)
            val rep = out.get() as LaneReport
            assertEquals(LaneKind.Near, rep.pick)
            assertSame(rig.router.findings, rep)
            assertEquals("network is Wi-Fi: Wi-Fi", networkLines().first())
            assertTrue(networkLines().contains("replacing it: Wi-Fi"))
            assertTrue(networkLines().none { it.startsWith("joined: ") })
            // The replaced round decided nothing: every decision comes after the replacing round's network line.
            val all = log()
            val replacedAt = all.indexOfFirst { it.category == DialKind.Net && it.content == "replacing it: Wi-Fi" }
            assertTrue(all.take(replacedAt).none { it.category == DialKind.Lane })
            assertTrue(all.drop(replacedAt).any { it.category == DialKind.Lane })
        } finally {
            gate.countDown()
            closeAll(rig, s)
        }
    }

    @Test
    fun prepareThrowsAfterClose() {
        val rig = Rig(pairing(refusedBase(), null, closedPort()))
        try {
            rig.on { shut() }
            try {
                rig.prepare()
                fail("prepare after close")
            } catch (e: CancellationException) {
                // as it should
            }
        } finally {
            rig.close()
        }
    }

    // ---- failures, holds, identity, lan ----------------------------------------------------------

    @Test
    fun failedLeavesLocalWithoutOnRoute_andSaysSoWhenItHoldsBack() {
        val a = serverCert()
        val s = TlsServer(a)
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
        try {
            rig.start()
            rig.nextRoute()
            rig.on { broke(LaneKind.Near) } // a hiccup: no hold, no words
            assertEquals(LaneKind.Far, rig.router.category)
            assertEquals(rig.pairing.address, rig.router.lane.root)
            assertTrue(rig.published.isEmpty())
            assertTrue(logOf(DialKind.Pause).isEmpty())
            rig.on { broke(LaneKind.Near) }
            val w = logOf(DialKind.Pause).single()
            assertEquals(DialResult.Note, w.outcome)
            assertEquals(LaneKind.Near, w.lane)
            assertEquals("failed again within minutes: tried after the other routes for 8s", w.content)
            assertTrue(rig.published.isEmpty())
        } finally {
            closeAll(rig, s)
        }
    }

    @Test
    fun holdLeavesLocalWithoutOnRoute_withItsWords() {
        val a = serverCert()
        val s = TlsServer(a)
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
        try {
            rig.start()
            val local = rig.nextRoute()
            rig.on { pause(LaneKind.Far, 5_000, "the base URL is busy") }
            assertSame(local, rig.router.lane) // a hold of the other route leaves Local alone
            rig.on { pause(LaneKind.Near, 30_000, "the Mac doesn't know this device yet") }
            assertEquals(LaneKind.Far, rig.router.category)
            assertTrue(rig.published.isEmpty())
            val words = logOf(DialKind.Pause)
            assertEquals(listOf(LaneKind.Far, LaneKind.Near), words.map { it.lane })
            assertEquals(
                listOf(
                    "the base URL is busy: tried after the other routes for 5s",
                    "the Mac doesn't know this device yet: tried after the other routes for 30s",
                ),
                words.map { it.content },
            )
        } finally {
            closeAll(rig, s)
        }
    }

    @Test
    fun identityChangedOnLocalSwapsTheClientInPlace() {
        val a = serverCert()
        val s = TlsServer(a)
        val first = identity("first")
        val second = identity("second")
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = first)
        try {
            rig.start()
            val r1 = rig.nextRoute()
            assertSame(first, r1.keys)
            rig.identity = second
            // In place by the time identityChanged() returns, on the main thread, before anything else runs there.
            val r2 = rig.on {
                keysChanged()
                lane
            }
            assertSame(second, r2.keys)
            assertEquals(LaneKind.Near, r2.category)
            assertEquals(r1.root, r2.root)
            assertEquals(fp(a), r2.certHash)
            assertNotSame(r1.http, r2.http)
            assertTrue(rig.published.isEmpty())
            r2.http.newCall(Request.Builder().url(r2.root + "/v1/me").build()).execute().use { assertEquals(200, it.code) }
            assertEquals(second.certificates.toList(), s.clientChains.last())
            rig.on { } // anything identityChanged() queued on the main thread has run by now
            assertTrue(networkLines().none { it.startsWith("a new device certificate") }) // no round
        } finally {
            closeAll(rig, s)
        }
    }

    @Test
    fun identityChangedOffLocalStartsARound() {
        val rig = Rig(pairing(refusedBase(), fp(serverCert()), closedPort()))
        try {
            rig.startAndSettle()
            rig.identity = identity()
            rig.on { keysChanged() }
            waitFor("the round") { networkLines().contains("a new device certificate: Wi-Fi") }
        } finally {
            rig.close()
        }
    }

    @Test
    fun lanChangesStartARoundWithTheirWords_aDeviceCertChangeAloneDoesNot() {
        val a = serverCert()
        val s = TlsServer(a)
        val rig = Rig(pairing(refusedBase(), fp(a), closedPort(), addresses = emptyList()), identity = identity())
        try {
            rig.startAndSettle()
            val info = LocalNetFacts(s.port, listOf("127.0.0.1", "::1", "[::1]", "127.0.0.1"), fp(a), false)
            rig.on { localNet = info }
            waitFor("Local") { rig.router.category == LaneKind.Near }
            assertTrue(networkLines().contains("the Mac's local addresses: Wi-Fi"))
            val mac = logOf(DialKind.Computer).single()
            assertEquals(DialResult.Note, mac.outcome)
            assertEquals(LaneKind.Near, mac.lane)
            assertEquals("the Mac is at 127.0.0.1, ::1, [::1] on port ${s.port}", mac.content)
            // The certificate flag alone is no change.
            rig.on { localNet = info.copy(phoneCredential = true) }
            assertEquals(true, rig.on { localNet }!!.phoneCredential)
            assertEquals(1, logOf(DialKind.Computer).size)
            rig.on { localNet = info.copy(ips = emptyList(), phoneCredential = true) }
            rig.on { localNet = null }
            assertEquals(
                listOf("the Mac is at 127.0.0.1, ::1, [::1] on port ${s.port}", "the Mac is at no local address on port ${s.port}", "the Mac's local listener is off"),
                logOf(DialKind.Computer).map { it.content },
            )
            // Each change started a round (a replaced one may be cancelled before its line); none has other words.
            waitFor("their rounds") { networkLines().count { it == "the Mac's local addresses: Wi-Fi" } >= 2 }
            assertTrue(networkLines().all { it == "network is Wi-Fi: Wi-Fi" || it == "the Mac's local addresses: Wi-Fi" })
        } finally {
            closeAll(rig, s)
        }
    }

    // ---- Change 2: the pinned client is rebuilt only when the pin in effect changes -------------------

    /** Sets `lan` on the main thread, then waits for the round it starts to decide on Local again. */
    private fun setLanAndSettleLocal(rig: Rig, info: LocalNetFacts): LaneReport {
        val before = rig.router.findings
        val lines = networkLines().size
        rig.on { localNet = info }
        waitFor("the round for the new lan") {
            val r = rig.router.findings
            r !== before && r?.pick != null && networkLines().size > lines
        }
        assertTrue(networkLines().drop(lines).contains("the Mac's local addresses: Wi-Fi"))
        return rig.router.findings!!
    }

    @Test
    fun lanFromNullWithThePairingsPin_keepsTheClient_andCallsNoOnRoute() {
        val a = serverCert()
        val s = TlsServer(a)
        val id = identity()
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = id)
        try {
            rig.start()
            val r1 = rig.nextRoute()
            assertEquals(LaneKind.Near, r1.category)
            waitFor("the first report") { rig.router.findings?.pick == LaneKind.Near }
            // The server's first snapshot: lan from null, the very pin, address and port the pairing gave.
            val rep = setLanAndSettleLocal(rig, LocalNetFacts(s.port, listOf("127.0.0.1"), fp(a), false))
            assertEquals(LaneKind.Near, rep.pick)
            val r2 = rig.router.lane
            assertSame(r1, r2)
            assertSame(r1.http, r2.http)
            assertEquals(fp(a), r2.certHash)
            assertSame(id, r2.keys)
            assertTrue("no onRoute", rig.published.isEmpty())
            assertEquals(1, logOf(DialKind.Computer).size)
        } finally {
            closeAll(rig, s)
        }
    }

    @Test
    fun lanWithTheSamePinAndAnAddedAddress_keepsTheClient_andCallsNoOnRoute() {
        val a = serverCert()
        val s = TlsServer(a)
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
        try {
            rig.start()
            val r1 = rig.nextRoute()
            waitFor("the first report") { rig.router.findings?.pick == LaneKind.Near }
            setLanAndSettleLocal(rig, LocalNetFacts(s.port, listOf("127.0.0.1"), fp(a), false))
            // Another value of lan with the same fingerprint: one more address (nothing listens on ::1 there).
            val rep = setLanAndSettleLocal(rig, LocalNetFacts(s.port, listOf("127.0.0.1", "::1"), fp(a), false))
            assertEquals(LaneKind.Near, rep.pick)
            assertEquals("127.0.0.1:${s.port}", rep.forLane(LaneKind.Near)!!.aim)
            val r2 = rig.router.lane
            assertSame(r1.http, r2.http)
            assertEquals(r1.root, r2.root)
            assertSame(r1, r2)
            assertTrue("no onRoute", rig.published.isEmpty())
            assertEquals(2, logOf(DialKind.Computer).size)
        } finally {
            closeAll(rig, s)
        }
    }

    @Test
    fun lanWithAnotherPin_dropsTheClient_andTheRoundUsesOnePinnedToTheNewPin() {
        val a = serverCert("a")
        val b = serverCert("b")
        val sa = TlsServer(a)
        val sb = TlsServer(b)
        val rig = Rig(pairing(refusedBase(), fp(a), sa.port), identity = identity())
        try {
            rig.start()
            val r1 = rig.nextRoute()
            assertEquals(fp(a), r1.certHash)
            waitFor("the first report") { rig.router.findings?.pick == LaneKind.Near }
            val seenBySa = sa.requests.size
            // The server now says b, at a's old address: the round's client is pinned to b, so a is refused.
            rig.on { localNet = LocalNetFacts(sa.port, listOf("127.0.0.1"), fp(b), false) }
            val left = rig.nextRoute()
            assertEquals(LaneKind.Far, left.category)
            assertSame(Http.plain, left.http)
            assertEquals(DialResult.AnchorWrong, rig.router.findings!!.forLane(LaneKind.Near)!!.outcome)
            assertEquals(seenBySa, sa.requests.size)
            // Then it names its listener with b: Local again, with a new client for b, and b as the fingerprint.
            rig.on { localNet = LocalNetFacts(sb.port, listOf("127.0.0.1"), fp(b), false) }
            val r2 = rig.nextRoute()
            assertEquals(LaneKind.Near, r2.category)
            assertEquals("https://127.0.0.1:${sb.port}", r2.root)
            assertEquals(fp(b), r2.certHash)
            assertNotSame(r1.http, r2.http)
            r2.http.x509TrustManager!!.checkServerTrusted(arrayOf(b.certificate), "EC")
            try {
                r2.http.x509TrustManager!!.checkServerTrusted(arrayOf(a.certificate), "EC")
                fail("a's certificate trusted by b's client")
            } catch (e: java.security.cert.CertificateException) {
                assertEquals("pinned certificate: Wrong", e.message)
            }
            // Over the network too: b's client never reaches the server with a's certificate.
            try {
                r2.http.newCall(Request.Builder().url(sa.base + "/v1/health").build()).execute().close()
                fail("a server with the old certificate answered")
            } catch (e: java.io.IOException) {
                // refused in the handshake
            }
            assertEquals(seenBySa, sa.requests.size)
        } finally {
            closeAll(rig, sa, sb)
        }
    }

    // ---- skips ----------------------------------------------------------------------------------

    @Test
    fun theBaseUrlThatIsTheListenerIsSkipped_andTheRoundsLogLines() {
        val a = serverCert()
        val s = TlsServer(a)
        val rig = Rig(pairing(s.base, fp(a), s.port), net = nearNet(), identity = identity())
        try {
            rig.startAndSettle()
            // The first round's four lines, in order (a later round, e.g. the ticker's, only adds after them).
            val lines = log()
            assertTrue(lines.size >= 4)
            val (net, skip, probe, decision) = lines.take(4)
            assertEquals(DialKind.Net, net.category)
            assertEquals("network is Wi-Fi: Wi-Fi, same subnet as the Mac", net.content)
            assertNull(net.lane)
            assertEquals(DialKind.Ping, skip.category)
            assertEquals(DialResult.Passed, skip.outcome)
            assertEquals(LaneKind.Far, skip.lane)
            assertEquals("the base URL is the local listener", skip.content)
            assertEquals(DialKind.Ping, probe.category)
            assertEquals(DialResult.Fine, probe.outcome)
            assertEquals(LaneKind.Near, probe.lane)
            assertEquals("127.0.0.1:${s.port}", probe.aim)
            assertTrue((probe.elapsed ?: -1) >= 0)
            assertEquals(DialKind.Lane, decision.category)
            assertEquals(DialResult.Fine, decision.outcome)
            assertEquals(LaneKind.Near, decision.lane)
            assertEquals("127.0.0.1:${s.port}", decision.aim)
            assertEquals("Local answered; base URL not tried (the base URL is the local listener)", decision.content)
        } finally {
            closeAll(rig, s)
        }
    }

    @Test
    fun aRoundWhereNothingAnswers_itsLogLines() {
        val base = refusedBase()
        val rig = Rig(pairing(base, fp(serverCert()), closedPort()), net = nearNet())
        try {
            val rep = rig.startAndSettle()
            assertNull(rep.pick)
            val probes = logOf(DialKind.Ping)
            assertTrue(probes.any { it.lane == LaneKind.Far && it.outcome == DialResult.Rejected && it.content == "the base URL as it is" })
            assertTrue(probes.any { it.lane == LaneKind.Near && it.outcome == DialResult.Rejected && it.aim!!.startsWith("127.0.0.1:") })
            val d = logOf(DialKind.Lane).first()
            assertEquals(DialResult.Broke, d.outcome)
            assertEquals(LaneKind.Far, d.lane)
            assertEquals(base.removePrefix("http://"), d.aim)
            assertEquals("nothing answered: Local refused, base URL refused; the base URL is the fallback", d.content)
            assertEquals(LaneText.issue(rep), LaneIssue.NearOnly)
        } finally {
            rig.close()
        }
    }

    @Test
    fun everySkipReason() {
        val cases = listOf(
            Triple(pairing(refusedBase(), null, closedPort()), FakeNet(), "no certificate pin from the Mac yet"),
            Triple(pairing(refusedBase(), fp(serverCert()), closedPort()), FakeNet(kind = Carrier.Offline, words = "no network"), "no network"),
            Triple(pairing(refusedBase(), fp(serverCert()), closedPort(), addresses = emptyList()), FakeNet(), "no local address known"),
            // A malformed pin is no pin at all.
            Triple(pairing(refusedBase(), "not-a-pin", closedPort()), FakeNet(), "no certificate pin from the Mac yet"),
        )
        for ((p, net, why) in cases) {
            DialLog.clear()
            val rig = Rig(p, net = net)
            try {
                val rep = rig.startAndSettle()
                val t = rep.forLane(LaneKind.Near)!!
                assertEquals(DialResult.Passed, t.outcome)
                assertEquals(why, t.because)
                assertFalse(t.attempted)
                val line = logOf(DialKind.Ping).first { it.lane == LaneKind.Near }
                assertEquals(DialResult.Passed, line.outcome)
                assertEquals(why, line.content)
            } finally {
                rig.close()
            }
        }
        // On mobile data Local is still tried (a VPN may reach the server).
        DialLog.clear()
        val mobile = Rig(pairing(refusedBase(), fp(serverCert()), closedPort()), net = FakeNet(kind = Carrier.Cellular, words = "mobile data"))
        try {
            val rep = mobile.startAndSettle()
            assertTrue(rep.forLane(LaneKind.Near)!!.attempted)
        } finally {
            mobile.close()
        }
    }

    @Test
    fun theNetworkLineSaysHotspotAndNear() {
        // No pin, the base URL the listener: nothing at all is contacted.
        val p = pairing("https://127.0.0.1:47323", null, 47323)
        val rig = Rig(p, net = FakeNet(subnets = listOf("127.0.0.9" to 8), gateways = listOf("192.168.43.1"), firstWhy = "hotspot on"))
        try {
            val rep = rig.startAndSettle()
            assertEquals("hotspot on: Wi-Fi, same subnet as the Mac, hosting a hotspot", networkLines().first())
            assertTrue(rep.local)
            assertEquals(listOf(DialResult.Passed, DialResult.Passed), rep.attempts.map { it.outcome })
            assertEquals("nothing answered: Local not tried (no certificate pin from the Mac yet), base URL not tried (the base URL is the local listener); the base URL is the fallback", logOf(DialKind.Lane).first().content)
        } finally {
            rig.close()
        }
    }

    @Test
    fun withoutAWatchTheFirstRoundIsStart() {
        for (mode in listOf(WatchMode.Null, WatchMode.Throw)) {
            DialLog.clear()
            val rig = Rig(pairing("https://127.0.0.1:47323", null, 47323), net = FakeNet(mode = mode))
            try {
                rig.startAndSettle()
                assertEquals("start: Wi-Fi", networkLines().first())
            } finally {
                rig.close()
            }
        }
    }

    @Test
    fun theWatchersWordsStartARound() {
        val rig = Rig(pairing("https://127.0.0.1:47323", null, 47323))
        try {
            rig.startAndSettle()
            rig.net.report!!("network is a VPN")
            waitFor("the round") { networkLines().contains("network is a VPN: Wi-Fi") }
        } finally {
            rig.close()
        }
    }

    // ---- under a test dispatcher -----------------------------------------------------------------

    /** A router on a [StandardTestDispatcher] the test pumps itself, with an identity it can swap or break. */
    private class Pumping(val pairing: Enrolment, @Volatile var id: PhoneKeys?) {
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(StandardTestDispatcher(scheduler) + SupervisorJob())
        val routes = java.util.concurrent.CopyOnWriteArrayList<HttpLane>()
        @Volatile var throwOnce = false
        @Volatile var onRead: () -> Unit = {}
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val router = LocalNetLanes(FakeNet(), Ticks { scheduler.currentTime }, scope, pairing, {
            reads.incrementAndGet()
            onRead()
            if (throwOnce) {
                throwOnce = false
                throw IllegalStateException("lantrust: the store can't be read")
            }
            id
        }) { routes += it }
        val pump = Pumped(scheduler)

        fun close() {
            router.shut()
            scope.cancel()
        }
    }

    @Test
    fun identityChangedOnLocal_theNewClientIsInPlaceWhenItReturns_withNothingPumped() {
        val a = serverCert()
        val s = TlsServer(a)
        val first = identity("first")
        val second = identity("second")
        val p = Pumping(pairing(refusedBase(), fp(a), s.port), first)
        try {
            p.router.begin()
            p.pump.until("Local") { p.router.category == LaneKind.Near && p.router.findings != null }
            val r1 = p.router.lane
            assertSame(first, r1.keys)
            assertSame(r1, p.routes.last())
            val routesBefore = p.routes.size
            val linesBefore = networkLines().size

            p.id = second
            val readsBefore = p.reads.get()
            val caller = Thread.currentThread()
            var readOn: Thread? = null
            p.onRead = { readOn = Thread.currentThread() }
            p.router.keysChanged()
            assertEquals(readsBefore + 1, p.reads.get()) // read right there,
            assertSame(caller, readOn) // on the calling thread
            // From here on, nothing is pumped: no coroutine of the router's can run until the end of this test.
            val r2 = p.router.lane
            assertNotSame(r1, r2)
            assertNotSame(r1.http, r2.http)
            assertSame(second, r2.keys)
            assertEquals(LaneKind.Near, r2.category)
            assertEquals(r1.root, r2.root)
            assertEquals(r1.certHash, r2.certHash)
            assertEquals(fp(a), r2.certHash)
            assertEquals(routesBefore, p.routes.size) // no onRoute
            assertSame(r2, OpenLanes.lane(p.pairing.address))

            val chainsBefore = s.clientChains.size
            r2.http.newCall(Request.Builder().url(r2.root + "/v1/me").build()).execute().use { assertEquals(200, it.code) }
            assertTrue(s.clientChains.size > chainsBefore)
            assertEquals(second.certificates.toList(), s.clientChains.last())
            assertEquals("/v1/me", s.requests.last().path)

            assertEquals(linesBefore, networkLines().size) // and no round started
        } finally {
            p.close()
            s.close()
        }
    }

    @Test
    fun identityChangedOnLocal_whenTheIdentityCantBeRead_leavesLocalAtOnceAndLooksAgain() {
        val a = serverCert()
        val s = TlsServer(a)
        val p = Pumping(pairing(refusedBase(), fp(a), s.port), identity())
        try {
            p.router.begin()
            p.pump.until("Local") { p.router.category == LaneKind.Near && p.router.findings != null }
            assertEquals(LaneKind.Near, p.routes.last().category)
            val routesBefore = p.routes.size

            p.throwOnce = true
            p.router.keysChanged()
            // At once, nothing pumped: off Local, the paired base as it is, without onRoute.
            assertEquals(LaneKind.Far, p.router.category)
            assertSame(Http.plain, p.router.lane.http)
            assertEquals(p.pairing.address, p.router.lane.root)
            assertNull(p.router.lane.keys)
            assertNull(p.router.lane.certHash)
            assertEquals(routesBefore, p.routes.size)

            // And a round with its reason.
            p.pump.until("the round") { networkLines().any { it.startsWith("a new device certificate: ") } }
            assertEquals("a new device certificate: Wi-Fi", networkLines().first { it.startsWith("a new device certificate: ") })
        } finally {
            p.close()
            s.close()
        }
    }

    private class Pumped(val scheduler: TestCoroutineScheduler) {
        fun until(what: String, cond: () -> Boolean) {
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            while (true) {
                scheduler.runCurrent()
                if (cond()) return
                if (System.nanoTime() > end) fail("timed out waiting for $what")
                LockSupport.parkNanos(2_000_000)
            }
        }
    }

    @Test
    fun aRoundUnderAStandardTestDispatcherCompletesWithRunCurrentAlone() {
        val a = serverCert()
        val s = TlsServer(a)
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(StandardTestDispatcher(scheduler) + SupervisorJob())
        val id: PhoneKeys = identity()
        val routes = ArrayList<HttpLane>()
        val router = LocalNetLanes(FakeNet(), Ticks { scheduler.currentTime }, scope, pairing(refusedBase(), fp(a), s.port), { id }) { routes += it }
        try {
            router.begin()
            Pumped(scheduler).until("Local") { router.category == LaneKind.Near }
            assertEquals(0L, scheduler.currentTime)
            assertTrue(routes.isNotEmpty())
            assertEquals(LaneKind.Near, routes.last().category)
            assertSame(id, routes.last().keys)
            assertSame(routes.last(), router.lane)
        } finally {
            router.shut()
            scope.cancel()
            s.close()
        }
    }

    @Test
    fun theTickerLooksAgainThroughTheBackoff_underVirtualTime() {
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(StandardTestDispatcher(scheduler) + SupervisorJob())
        val net = FakeNet()
        // No pin and the base URL the listener: rounds contact nothing.
        val router = LocalNetLanes(net, Ticks { scheduler.currentTime }, scope, pairing("https://127.0.0.1:47323", null, 47323), { null }) { }
        val pump = Pumped(scheduler)
        try {
            router.begin()
            pump.until("the first round") { router.findings != null }
            for (tick in 1..3) {
                scheduler.advanceTimeBy(LaneRules.BEAT_MS)
                pump.until("tick $tick") { net.activeCalls.get() >= tick }
                repeat(5) { scheduler.runCurrent() }
            }
            assertTrue(networkLines().none { it.startsWith("periodic re-check") }) // 30, 60, 90 s: not due yet
            scheduler.advanceTimeBy(LaneRules.BEAT_MS) // 120 s: due
            pump.until("the periodic re-check") { networkLines().contains("periodic re-check: Wi-Fi") }
        } finally {
            router.shut()
            scope.cancel()
        }
    }

    @Test
    fun theTickerLooksForLocalAtOnceWhenNear_underVirtualTime() {
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(StandardTestDispatcher(scheduler) + SupervisorJob())
        val net = FakeNet(subnets = listOf("127.0.0.9" to 8))
        val router = LocalNetLanes(net, Ticks { scheduler.currentTime }, scope, pairing("https://127.0.0.1:47323", null, 47323), { null }) { }
        val pump = Pumped(scheduler)
        try {
            router.begin()
            pump.until("the first round") { router.findings != null }
            scheduler.advanceTimeBy(LaneRules.BEAT_MS)
            pump.until("the near re-check") {
                networkLines().contains("looking for Local again (same subnet as the Mac): Wi-Fi, same subnet as the Mac")
            }
        } finally {
            router.shut()
            scope.cancel()
        }
    }

    @Test
    fun phoneSubnetsAndHotspotGatewaysOnlyReadThisMachine() {
        // Read, never probed.
        val subnets = LocalNetLanes.ownSubnets()
        assertTrue(subnets.all { (a, p) -> !a.startsWith("127.") && p in 0..32 })
        val gateways = LocalNetLanes.tetherGateways()
        assertTrue(gateways.all { it.endsWith(".1") && it.isNotEmpty() })
    }
}
