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

/** `LanRouter`'s behaviour, against real pinned listeners on 127.0.0.1. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LanTrustRouterTest {
    @Before
    fun clearLog() = ConnLog.clear()

    private fun refusedBase() = "http://127.0.0.1:${closedPort()}"

    /** This phone "in the server's subnet" (127/8, as far as `sameSubnet` can tell). */
    private fun nearNet() = FakeNet(subnets = listOf("127.0.0.9" to 8))

    private fun networkLines() = logOf(ConnKind.Network).map { it.text!! }

    private fun prepareInThread(rig: Rig, reason: String, out: AtomicReference<Any?>): Thread {
        val t = Thread {
            out.set(
                try {
                    runBlocking { withTimeout(30_000) { rig.router.prepare(reason) } }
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
            assertEquals(RouteKind.Local, r.kind)
            assertEquals("https://127.0.0.1:${s.port}", r.base)
            assertEquals(fp(a), r.fingerprint)
            assertSame(id, r.identity)
            assertSame(r, rig.router.route)
            assertEquals(RouteKind.Local, rig.router.kind)
            assertSame(r, ActiveRoutes.route(rig.pairing.baseUrl))
            waitFor("the report") { rig.router.report?.winner == RouteKind.Local }
            val t = rig.router.report!!.of(RouteKind.Local)!!
            assertEquals(ConnResult.Ok, t.result)
            assertEquals("127.0.0.1:${s.port}", t.target)
            // The published client is the pinned one: it reaches the listener and shows the identity.
            r.client.newCall(Request.Builder().url(r.base + "/v1/other").build()).execute().use { assertEquals(200, it.code) }
            assertTrue(s.clientChains.all { it == id.chain.toList() })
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
            assertEquals(RouteKind.Remote, rep.winner)
            assertEquals(ConnResult.Refused, rep.of(RouteKind.Local)!!.result)
            assertEquals(ConnResult.Ok, rep.of(RouteKind.Remote)!!.result)
            assertEquals("127.0.0.1:${base.port}", rep.of(RouteKind.Remote)!!.target)
            assertEquals(RouteKind.Remote, rig.router.kind)
            assertSame(Net.client, rig.router.route.client)
            assertTrue(rig.published.isEmpty()) // it was on the base URL already
            val decision = logOf(ConnKind.Route).last()
            assertEquals(ConnResult.Ok, decision.result)
            assertEquals(RouteKind.Remote, decision.route)
            assertEquals("127.0.0.1:${base.port}", decision.target)
            assertEquals("the base URL answered as it is; Local refused", decision.text)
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
            assertEquals(RouteKind.Local, rep.winner)
            assertTrue(rep.near)
            assertEquals(RouteKind.Local, rig.nextRoute().kind)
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
            assertEquals(RouteKind.Remote, first.winner)
            assertTrue(rig.published.isEmpty())
            release.countDown()
            val r = rig.nextRoute()
            assertEquals(RouteKind.Local, r.kind)
            assertEquals(RouteKind.Local, rig.router.report!!.winner)
            // The first decision was the base URL; the upgrade came after it (however many rounds ran).
            val decisions = logOf(ConnKind.Route).map { it.text }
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
            waitFor("the report") { rig.router.report?.winner == RouteKind.Local }
            rig.waitIdle()
            val first = rig.router.report!!
            val asked = s.requests.size
            val linesBefore = networkLines().size
            assertSame(first, rig.prepare())
            assertEquals(asked, s.requests.size)
            assertEquals(linesBefore, networkLines().size) // reused: no round of its own
            assertTrue(networkLines().none { it.startsWith("lantrust prepare: ") })
            // A hold noted since: a new round, even though the report is fresh.
            rig.on { hold(RouteKind.Remote, 1_000, "lantrust hold") }
            val second = rig.prepare("after a hold")
            assertNotSame(first, second)
            assertEquals(RouteKind.Local, second.winner)
            assertTrue(networkLines().any { it.startsWith("after a hold: ") })
            assertSame(second, rig.prepare())
            // Old by the clock: a new round.
            rig.clock.now.addAndGet(RoutePolicy.FRESH_MS)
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
            val rep = out.get() as RouteReport
            assertEquals(RouteKind.Local, rep.winner)
            assertSame(rig.router.report, rep)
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
            rig.on { recheck("replacing it") }
            waitFor("the new round to reach the listener") { s.requests.size >= 2 }
            gate.countDown()
            t.join(30_000)
            val rep = out.get() as RouteReport
            assertEquals(RouteKind.Local, rep.winner)
            assertSame(rig.router.report, rep)
            assertEquals("network is Wi-Fi: Wi-Fi", networkLines().first())
            assertTrue(networkLines().contains("replacing it: Wi-Fi"))
            assertTrue(networkLines().none { it.startsWith("joined: ") })
            // The replaced round decided nothing: every decision comes after the replacing round's network line.
            val all = log()
            val replacedAt = all.indexOfFirst { it.kind == ConnKind.Network && it.text == "replacing it: Wi-Fi" }
            assertTrue(all.take(replacedAt).none { it.kind == ConnKind.Route })
            assertTrue(all.drop(replacedAt).any { it.kind == ConnKind.Route })
        } finally {
            gate.countDown()
            closeAll(rig, s)
        }
    }

    @Test
    fun prepareThrowsAfterClose() {
        val rig = Rig(pairing(refusedBase(), null, closedPort()))
        try {
            rig.on { close() }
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
            rig.on { failed(RouteKind.Local) } // a hiccup: no hold, no words
            assertEquals(RouteKind.Remote, rig.router.kind)
            assertEquals(rig.pairing.baseUrl, rig.router.route.base)
            assertTrue(rig.published.isEmpty())
            assertTrue(logOf(ConnKind.Wait).isEmpty())
            rig.on { failed(RouteKind.Local) }
            val w = logOf(ConnKind.Wait).single()
            assertEquals(ConnResult.Info, w.result)
            assertEquals(RouteKind.Local, w.route)
            assertEquals("failed again within minutes: tried after the other routes for 8s", w.text)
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
            rig.on { hold(RouteKind.Remote, 5_000, "the base URL is busy") }
            assertSame(local, rig.router.route) // a hold of the other route leaves Local alone
            rig.on { hold(RouteKind.Local, 30_000, "the Mac doesn't know this device yet") }
            assertEquals(RouteKind.Remote, rig.router.kind)
            assertTrue(rig.published.isEmpty())
            val words = logOf(ConnKind.Wait)
            assertEquals(listOf(RouteKind.Remote, RouteKind.Local), words.map { it.route })
            assertEquals(
                listOf(
                    "the base URL is busy: tried after the other routes for 5s",
                    "the Mac doesn't know this device yet: tried after the other routes for 30s",
                ),
                words.map { it.text },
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
            assertSame(first, r1.identity)
            rig.identity = second
            // In place by the time identityChanged() returns, on the main thread, before anything else runs there.
            val r2 = rig.on {
                identityChanged()
                route
            }
            assertSame(second, r2.identity)
            assertEquals(RouteKind.Local, r2.kind)
            assertEquals(r1.base, r2.base)
            assertEquals(fp(a), r2.fingerprint)
            assertNotSame(r1.client, r2.client)
            assertTrue(rig.published.isEmpty())
            r2.client.newCall(Request.Builder().url(r2.base + "/v1/me").build()).execute().use { assertEquals(200, it.code) }
            assertEquals(second.chain.toList(), s.clientChains.last())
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
            rig.on { identityChanged() }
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
            val info = LanInfo(s.port, listOf("127.0.0.1", "::1", "[::1]", "127.0.0.1"), fp(a), false)
            rig.on { lan = info }
            waitFor("Local") { rig.router.kind == RouteKind.Local }
            assertTrue(networkLines().contains("the Mac's local addresses: Wi-Fi"))
            val mac = logOf(ConnKind.Mac).single()
            assertEquals(ConnResult.Info, mac.result)
            assertEquals(RouteKind.Local, mac.route)
            assertEquals("the Mac is at 127.0.0.1, ::1, [::1] on port ${s.port}", mac.text)
            // The certificate flag alone is no change.
            rig.on { lan = info.copy(deviceCert = true) }
            assertEquals(true, rig.on { lan }!!.deviceCert)
            assertEquals(1, logOf(ConnKind.Mac).size)
            rig.on { lan = info.copy(addresses = emptyList(), deviceCert = true) }
            rig.on { lan = null }
            assertEquals(
                listOf("the Mac is at 127.0.0.1, ::1, [::1] on port ${s.port}", "the Mac is at no local address on port ${s.port}", "the Mac's local listener is off"),
                logOf(ConnKind.Mac).map { it.text },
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
    private fun setLanAndSettleLocal(rig: Rig, info: LanInfo): RouteReport {
        val before = rig.router.report
        val lines = networkLines().size
        rig.on { lan = info }
        waitFor("the round for the new lan") {
            val r = rig.router.report
            r !== before && r?.winner != null && networkLines().size > lines
        }
        assertTrue(networkLines().drop(lines).contains("the Mac's local addresses: Wi-Fi"))
        return rig.router.report!!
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
            assertEquals(RouteKind.Local, r1.kind)
            waitFor("the first report") { rig.router.report?.winner == RouteKind.Local }
            // The server's first snapshot: lan from null, the very pin, address and port the pairing gave.
            val rep = setLanAndSettleLocal(rig, LanInfo(s.port, listOf("127.0.0.1"), fp(a), false))
            assertEquals(RouteKind.Local, rep.winner)
            val r2 = rig.router.route
            assertSame(r1, r2)
            assertSame(r1.client, r2.client)
            assertEquals(fp(a), r2.fingerprint)
            assertSame(id, r2.identity)
            assertTrue("no onRoute", rig.published.isEmpty())
            assertEquals(1, logOf(ConnKind.Mac).size)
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
            waitFor("the first report") { rig.router.report?.winner == RouteKind.Local }
            setLanAndSettleLocal(rig, LanInfo(s.port, listOf("127.0.0.1"), fp(a), false))
            // Another value of lan with the same fingerprint: one more address (nothing listens on ::1 there).
            val rep = setLanAndSettleLocal(rig, LanInfo(s.port, listOf("127.0.0.1", "::1"), fp(a), false))
            assertEquals(RouteKind.Local, rep.winner)
            assertEquals("127.0.0.1:${s.port}", rep.of(RouteKind.Local)!!.target)
            val r2 = rig.router.route
            assertSame(r1.client, r2.client)
            assertEquals(r1.base, r2.base)
            assertSame(r1, r2)
            assertTrue("no onRoute", rig.published.isEmpty())
            assertEquals(2, logOf(ConnKind.Mac).size)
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
            assertEquals(fp(a), r1.fingerprint)
            waitFor("the first report") { rig.router.report?.winner == RouteKind.Local }
            val seenBySa = sa.requests.size
            // The server now says b, at a's old address: the round's client is pinned to b, so a is refused.
            rig.on { lan = LanInfo(sa.port, listOf("127.0.0.1"), fp(b), false) }
            val left = rig.nextRoute()
            assertEquals(RouteKind.Remote, left.kind)
            assertSame(Net.client, left.client)
            assertEquals(ConnResult.PinWrong, rig.router.report!!.of(RouteKind.Local)!!.result)
            assertEquals(seenBySa, sa.requests.size)
            // Then it names its listener with b: Local again, with a new client for b, and b as the fingerprint.
            rig.on { lan = LanInfo(sb.port, listOf("127.0.0.1"), fp(b), false) }
            val r2 = rig.nextRoute()
            assertEquals(RouteKind.Local, r2.kind)
            assertEquals("https://127.0.0.1:${sb.port}", r2.base)
            assertEquals(fp(b), r2.fingerprint)
            assertNotSame(r1.client, r2.client)
            r2.client.x509TrustManager!!.checkServerTrusted(arrayOf(b.certificate), "EC")
            try {
                r2.client.x509TrustManager!!.checkServerTrusted(arrayOf(a.certificate), "EC")
                fail("a's certificate trusted by b's client")
            } catch (e: java.security.cert.CertificateException) {
                assertEquals("pinned certificate: Wrong", e.message)
            }
            // Over the network too: b's client never reaches the server with a's certificate.
            try {
                r2.client.newCall(Request.Builder().url(sa.base + "/v1/health").build()).execute().close()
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
            assertEquals(ConnKind.Network, net.kind)
            assertEquals("network is Wi-Fi: Wi-Fi, same subnet as the Mac", net.text)
            assertNull(net.route)
            assertEquals(ConnKind.Probe, skip.kind)
            assertEquals(ConnResult.Skipped, skip.result)
            assertEquals(RouteKind.Remote, skip.route)
            assertEquals("the base URL is the local listener", skip.text)
            assertEquals(ConnKind.Probe, probe.kind)
            assertEquals(ConnResult.Ok, probe.result)
            assertEquals(RouteKind.Local, probe.route)
            assertEquals("127.0.0.1:${s.port}", probe.target)
            assertTrue((probe.ms ?: -1) >= 0)
            assertEquals(ConnKind.Route, decision.kind)
            assertEquals(ConnResult.Ok, decision.result)
            assertEquals(RouteKind.Local, decision.route)
            assertEquals("127.0.0.1:${s.port}", decision.target)
            assertEquals("Local answered; base URL not tried (the base URL is the local listener)", decision.text)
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
            assertNull(rep.winner)
            val probes = logOf(ConnKind.Probe)
            assertTrue(probes.any { it.route == RouteKind.Remote && it.result == ConnResult.Refused && it.text == "the base URL as it is" })
            assertTrue(probes.any { it.route == RouteKind.Local && it.result == ConnResult.Refused && it.target!!.startsWith("127.0.0.1:") })
            val d = logOf(ConnKind.Route).first()
            assertEquals(ConnResult.Failed, d.result)
            assertEquals(RouteKind.Remote, d.route)
            assertEquals(base.removePrefix("http://"), d.target)
            assertEquals("nothing answered: Local refused, base URL refused; the base URL is the fallback", d.text)
            assertEquals(RouteWords.problem(rep), RouteProblem.LocalOnly)
        } finally {
            rig.close()
        }
    }

    @Test
    fun everySkipReason() {
        val cases = listOf(
            Triple(pairing(refusedBase(), null, closedPort()), FakeNet(), "no certificate pin from the Mac yet"),
            Triple(pairing(refusedBase(), fp(serverCert()), closedPort()), FakeNet(kind = NetKind.None, words = "no network"), "no network"),
            Triple(pairing(refusedBase(), fp(serverCert()), closedPort(), addresses = emptyList()), FakeNet(), "no local address known"),
            // A malformed pin is no pin at all.
            Triple(pairing(refusedBase(), "not-a-pin", closedPort()), FakeNet(), "no certificate pin from the Mac yet"),
        )
        for ((p, net, why) in cases) {
            ConnLog.clear()
            val rig = Rig(p, net = net)
            try {
                val rep = rig.startAndSettle()
                val t = rep.of(RouteKind.Local)!!
                assertEquals(ConnResult.Skipped, t.result)
                assertEquals(why, t.why)
                assertFalse(t.tried)
                val line = logOf(ConnKind.Probe).first { it.route == RouteKind.Local }
                assertEquals(ConnResult.Skipped, line.result)
                assertEquals(why, line.text)
            } finally {
                rig.close()
            }
        }
        // On mobile data Local is still tried (a VPN may reach the server).
        ConnLog.clear()
        val mobile = Rig(pairing(refusedBase(), fp(serverCert()), closedPort()), net = FakeNet(kind = NetKind.Mobile, words = "mobile data"))
        try {
            val rep = mobile.startAndSettle()
            assertTrue(rep.of(RouteKind.Local)!!.tried)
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
            assertTrue(rep.near)
            assertEquals(listOf(ConnResult.Skipped, ConnResult.Skipped), rep.tries.map { it.result })
            assertEquals("nothing answered: Local not tried (no certificate pin from the Mac yet), base URL not tried (the base URL is the local listener); the base URL is the fallback", logOf(ConnKind.Route).first().text)
        } finally {
            rig.close()
        }
    }

    @Test
    fun withoutAWatchTheFirstRoundIsStart() {
        for (mode in listOf(WatchMode.Null, WatchMode.Throw)) {
            ConnLog.clear()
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
    private class Pumping(val pairing: Pairing, @Volatile var id: DeviceIdentity?) {
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(StandardTestDispatcher(scheduler) + SupervisorJob())
        val routes = java.util.concurrent.CopyOnWriteArrayList<NetRoute>()
        @Volatile var throwOnce = false
        @Volatile var onRead: () -> Unit = {}
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val router = LanRouter(FakeNet(), Ticks { scheduler.currentTime }, scope, pairing, {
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
            router.close()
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
            p.router.start()
            p.pump.until("Local") { p.router.kind == RouteKind.Local && p.router.report != null }
            val r1 = p.router.route
            assertSame(first, r1.identity)
            assertSame(r1, p.routes.last())
            val routesBefore = p.routes.size
            val linesBefore = networkLines().size

            p.id = second
            val readsBefore = p.reads.get()
            val caller = Thread.currentThread()
            var readOn: Thread? = null
            p.onRead = { readOn = Thread.currentThread() }
            p.router.identityChanged()
            assertEquals(readsBefore + 1, p.reads.get()) // read right there,
            assertSame(caller, readOn) // on the calling thread
            // From here on, nothing is pumped: no coroutine of the router's can run until the end of this test.
            val r2 = p.router.route
            assertNotSame(r1, r2)
            assertNotSame(r1.client, r2.client)
            assertSame(second, r2.identity)
            assertEquals(RouteKind.Local, r2.kind)
            assertEquals(r1.base, r2.base)
            assertEquals(r1.fingerprint, r2.fingerprint)
            assertEquals(fp(a), r2.fingerprint)
            assertEquals(routesBefore, p.routes.size) // no onRoute
            assertSame(r2, ActiveRoutes.route(p.pairing.baseUrl))

            val chainsBefore = s.clientChains.size
            r2.client.newCall(Request.Builder().url(r2.base + "/v1/me").build()).execute().use { assertEquals(200, it.code) }
            assertTrue(s.clientChains.size > chainsBefore)
            assertEquals(second.chain.toList(), s.clientChains.last())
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
            p.router.start()
            p.pump.until("Local") { p.router.kind == RouteKind.Local && p.router.report != null }
            assertEquals(RouteKind.Local, p.routes.last().kind)
            val routesBefore = p.routes.size

            p.throwOnce = true
            p.router.identityChanged()
            // At once, nothing pumped: off Local, the paired base as it is, without onRoute.
            assertEquals(RouteKind.Remote, p.router.kind)
            assertSame(Net.client, p.router.route.client)
            assertEquals(p.pairing.baseUrl, p.router.route.base)
            assertNull(p.router.route.identity)
            assertNull(p.router.route.fingerprint)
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
        val id: DeviceIdentity = identity()
        val routes = ArrayList<NetRoute>()
        val router = LanRouter(FakeNet(), Ticks { scheduler.currentTime }, scope, pairing(refusedBase(), fp(a), s.port), { id }) { routes += it }
        try {
            router.start()
            Pumped(scheduler).until("Local") { router.kind == RouteKind.Local }
            assertEquals(0L, scheduler.currentTime)
            assertTrue(routes.isNotEmpty())
            assertEquals(RouteKind.Local, routes.last().kind)
            assertSame(id, routes.last().identity)
            assertSame(routes.last(), router.route)
        } finally {
            router.close()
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
        val router = LanRouter(net, Ticks { scheduler.currentTime }, scope, pairing("https://127.0.0.1:47323", null, 47323), { null }) { }
        val pump = Pumped(scheduler)
        try {
            router.start()
            pump.until("the first round") { router.report != null }
            for (tick in 1..3) {
                scheduler.advanceTimeBy(RoutePolicy.TICK_MS)
                pump.until("tick $tick") { net.activeCalls.get() >= tick }
                repeat(5) { scheduler.runCurrent() }
            }
            assertTrue(networkLines().none { it.startsWith("periodic re-check") }) // 30, 60, 90 s: not due yet
            scheduler.advanceTimeBy(RoutePolicy.TICK_MS) // 120 s: due
            pump.until("the periodic re-check") { networkLines().contains("periodic re-check: Wi-Fi") }
        } finally {
            router.close()
            scope.cancel()
        }
    }

    @Test
    fun theTickerLooksForLocalAtOnceWhenNear_underVirtualTime() {
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(StandardTestDispatcher(scheduler) + SupervisorJob())
        val net = FakeNet(subnets = listOf("127.0.0.9" to 8))
        val router = LanRouter(net, Ticks { scheduler.currentTime }, scope, pairing("https://127.0.0.1:47323", null, 47323), { null }) { }
        val pump = Pumped(scheduler)
        try {
            router.start()
            pump.until("the first round") { router.report != null }
            scheduler.advanceTimeBy(RoutePolicy.TICK_MS)
            pump.until("the near re-check") {
                networkLines().contains("looking for Local again (same subnet as the Mac): Wi-Fi, same subnet as the Mac")
            }
        } finally {
            router.close()
            scope.cancel()
        }
    }

    @Test
    fun phoneSubnetsAndHotspotGatewaysOnlyReadThisMachine() {
        // Read, never probed.
        val subnets = LanRouter.phoneSubnets()
        assertTrue(subnets.all { (a, p) -> !a.startsWith("127.") && p in 0..32 })
        val gateways = LanRouter.hotspotGateways()
        assertTrue(gateways.all { it.endsWith(".1") && it.isNotEmpty() })
    }
}
