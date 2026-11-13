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
import com.prudnikweb.hypernova.data.LanTrustKit.closeAll
import com.prudnikweb.hypernova.data.LanTrustKit.closedPort
import com.prudnikweb.hypernova.data.LanTrustKit.fp
import com.prudnikweb.hypernova.data.LanTrustKit.identity
import com.prudnikweb.hypernova.data.LanTrustKit.log
import com.prudnikweb.hypernova.data.LanTrustKit.logOf
import com.prudnikweb.hypernova.data.LanTrustKit.pairing
import com.prudnikweb.hypernova.data.LanTrustKit.serverCert
import com.prudnikweb.hypernova.data.LanTrustKit.waitFor
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport

/**
 * Change 5: the router's behaviour as seen from outside (the public API, the log, the report and the network),
 * pinned before its inside was redesigned.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LanTrustRouterBehaviourTest {
    @Before
    fun clearLog() = ConnLog.clear()

    private fun refusedBase() = "http://127.0.0.1:${closedPort()}"

    private fun networkLines() = logOf(ConnKind.Network).map { it.text!! }

    /** A router on a [StandardTestDispatcher] that only the test pumps; virtual time moves only on purpose. */
    private class Virtual(val pairing: Pairing, val net: FakeNet = FakeNet(), val id: DeviceIdentity? = null) {
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(StandardTestDispatcher(scheduler) + SupervisorJob())
        val routes = CopyOnWriteArrayList<NetRoute>()
        val router = LanRouter(net, Ticks { scheduler.currentTime }, scope, pairing, { id }) { routes += it }

        /** Runs what is due now until [cond] holds (real sockets and IO work on other threads meanwhile). */
        fun until(what: String, cond: () -> Boolean) {
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            while (true) {
                scheduler.runCurrent()
                if (cond()) return
                if (System.nanoTime() > end) fail("timed out waiting for $what")
                LockSupport.parkNanos(2_000_000)
            }
        }

        /** Runs what is due now for a short while, for checks that something does *not* happen. */
        fun settleBriefly() {
            repeat(50) {
                scheduler.runCurrent()
                LockSupport.parkNanos(2_000_000)
            }
        }

        fun close() {
            router.close()
            scope.cancel()
        }
    }

    // ---- route and onRoute ----------------------------------------------------------------------

    @Test
    fun failedRemoteWhileOnLocal_leavesLocalWithoutOnRoute() {
        val a = serverCert()
        val s = TlsServer(a)
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
        try {
            rig.start()
            assertEquals(RouteKind.Local, rig.nextRoute().kind)
            rig.waitIdle()
            rig.published.clear()
            rig.on { failed(RouteKind.Remote) } // whichever kind is named, Local is left
            val r = rig.router.route
            assertEquals(RouteKind.Remote, r.kind)
            assertEquals(rig.pairing.baseUrl, r.base)
            assertSame(Net.client, r.client)
            assertNull(r.fingerprint)
            assertNull(r.identity)
            assertSame(r, ActiveRoutes.route(rig.pairing.baseUrl))
            assertTrue("no onRoute", rig.published.isEmpty())
            assertTrue(logOf(ConnKind.Wait).isEmpty()) // the first failure is a hiccup: no hold, no words
        } finally {
            closeAll(rig, s)
        }
    }

    @Test
    fun aSecondRoundDecidingLocalAtTheSameAddress_leavesTheVerySameRoute_andNoOnRoute() {
        val a = serverCert()
        val s = TlsServer(a)
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
        try {
            rig.start()
            rig.nextRoute()
            waitFor("Local") { rig.router.report?.winner == RouteKind.Local }
            rig.waitIdle()
            val before = rig.router.report
            val r1 = rig.router.route
            rig.published.clear()
            rig.on { recheck("once more") }
            waitFor("the second round's decision") {
                val r = rig.router.report
                r !== before && r?.winner == RouteKind.Local && networkLines().contains("once more: Wi-Fi")
            }
            rig.on { } // whatever that decision queued on the main thread has run
            assertSame(r1, rig.router.route)
            assertSame(r1.client, rig.router.route.client)
            assertTrue("no onRoute", rig.published.isEmpty())
        } finally {
            closeAll(rig, s)
        }
    }

    // ---- start() and close() ---------------------------------------------------------------------

    @Test
    fun startTwice_registersOnce_watchesOnce_andRunsOneFirstRound() {
        // No pin and the base URL the listener itself: rounds contact nothing.
        val base = "https://127.0.0.1:47391"
        val v = Virtual(pairing(base, null, 47391))
        val other = Virtual(pairing(base, null, 47391))
        try {
            v.router.start()
            assertSame(v.router.route, ActiveRoutes.route(base)) // registered once start() returns
            ActiveRoutes.register(base, other.router)
            v.router.start() // does nothing: in particular, doesn't register again over the other one
            assertSame(other.router.route, ActiveRoutes.route(base))
            v.until("the first round") { v.router.report != null }
            v.settleBriefly()
            assertEquals(1, v.net.watchCalls.get())
            assertEquals(listOf("network is Wi-Fi: Wi-Fi"), networkLines())
            assertEquals(1, logOf(ConnKind.Route).size)
        } finally {
            ActiveRoutes.unregister(base, other.router)
            v.close()
            other.close()
        }
    }

    @Test
    fun closeWhilePrepareWaits_throwsCancellation_andNothingMovesAfter() {
        val a = serverCert()
        val gate = CountDownLatch(1)
        val s = TlsServer(a, respond = { gate.await(20, TimeUnit.SECONDS); LanTrustKit.ok() })
        val v = Virtual(pairing(refusedBase(), fp(a), s.port), net = FakeNet(subnets = listOf("127.0.0.9" to 8)), id = identity())
        val out = AtomicReference<Any?>()
        val t = Thread {
            out.set(
                try {
                    runBlocking { withTimeout(30_000) { v.router.prepare("waiting") } }
                } catch (e: Throwable) {
                    e
                },
            )
        }.apply { isDaemon = true }
        try {
            v.router.start()
            v.until("the probe to reach the listener") { s.requests.isNotEmpty() }
            t.start()
            v.until("prepare to wait") { t.state == Thread.State.WAITING || t.state == Thread.State.TIMED_WAITING }
            v.settleBriefly()
            assertTrue(t.isAlive)
            v.router.close()
            v.until("prepare to end") { !t.isAlive }
            assertTrue(out.get().toString(), out.get() is CancellationException)
            gate.countDown()
            v.settleBriefly()
            assertNull(v.router.report)
            assertEquals(RouteKind.Remote, v.router.kind)
            assertTrue(v.routes.isEmpty())
            assertTrue(logOf(ConnKind.Route).isEmpty())
        } finally {
            gate.countDown()
            v.close()
            s.close()
            t.join(30_000)
        }
    }

    // ---- the report's tries ----------------------------------------------------------------------

    @Test
    fun theReportsTries_skipsFirst_LocalsBeforeTheBaseUrls() {
        // Both skipped: Local's skip, then the base URL's.
        val both = Rig(pairing("https://127.0.0.1:47392", null, 47392))
        try {
            val rep = both.startAndSettle()
            assertEquals(listOf(RouteKind.Local, RouteKind.Remote), rep.tries.map { it.route })
            assertEquals(listOf(ConnResult.Skipped, ConnResult.Skipped), rep.tries.map { it.result })
        } finally {
            both.close()
        }
        // The base URL skipped (it is the listener) and Local answering: the skip comes first.
        ConnLog.clear()
        val a = serverCert()
        val s = TlsServer(a)
        val listener = Rig(pairing(s.base, fp(a), s.port), identity = identity())
        try {
            val rep = listener.startAndSettle()
            assertEquals(listOf(RouteKind.Remote to ConnResult.Skipped, RouteKind.Local to ConnResult.Ok), rep.tries.map { it.route to it.result })
        } finally {
            closeAll(listener, s)
        }
        // Local skipped (no address) and the base URL answering.
        ConnLog.clear()
        val base = PlainServer()
        val noAddress = Rig(pairing(base.base, fp(a), closedPort(), addresses = emptyList()))
        try {
            val rep = noAddress.startAndSettle()
            assertEquals(listOf(RouteKind.Local to ConnResult.Skipped, RouteKind.Remote to ConnResult.Ok), rep.tries.map { it.route to it.result })
            assertEquals("no local address known", rep.tries.first().why)
        } finally {
            closeAll(noAddress, base)
        }
    }

    /** Waits (on a server's own thread) until the log has a probe line of [route], at most 20 s. */
    private fun awaitProbeLine(route: RouteKind) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (log().none { it.kind == ConnKind.Probe && it.route == route && it.result != ConnResult.Skipped } && System.nanoTime() < end) {
            LockSupport.parkNanos(2_000_000)
        }
    }

    @Test
    fun theReportsTries_inTheOrderTheyFinished() {
        // Local refused at once; the base URL answers 500 only once Local's probe is in the log.
        val base = PlainServer(respond = { awaitProbeLine(RouteKind.Local); MockResponse().setResponseCode(500) })
        val first = Rig(pairing(base.base, fp(serverCert()), closedPort()))
        try {
            val rep = first.startAndSettle()
            assertNull(rep.winner)
            assertEquals(listOf(RouteKind.Local to ConnResult.Refused, RouteKind.Remote to ConnResult.Http), rep.tries.map { it.route to it.result })
            assertEquals("HTTP 500", rep.tries[1].why)
        } finally {
            closeAll(first, base)
        }
        // The base URL refused at once; the pinned listener answers 500 only once the base URL's probe is in the log.
        ConnLog.clear()
        val a = serverCert()
        val s = TlsServer(a, respond = { awaitProbeLine(RouteKind.Remote); MockResponse().setResponseCode(500) })
        val second = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
        try {
            val rep = second.startAndSettle()
            assertNull(rep.winner)
            assertEquals(listOf(RouteKind.Remote to ConnResult.Refused, RouteKind.Local to ConnResult.Http), rep.tries.map { it.route to it.result })
            assertEquals("127.0.0.1:${s.port}", rep.tries[1].target)
        } finally {
            closeAll(second, s)
        }
    }

    // ---- re-checks -------------------------------------------------------------------------------

    @Test
    fun whileOnLocal_ticksLookAtNothingAndStartNoRound_underVirtualTime() {
        val a = serverCert()
        val s = TlsServer(a)
        // Near: were the schedule consulted, a re-check would be due at the very first tick.
        val v = Virtual(pairing(refusedBase(), fp(a), s.port), net = FakeNet(subnets = listOf("127.0.0.9" to 8)), id = identity())
        try {
            v.router.start()
            v.until("Local") { v.router.kind == RouteKind.Local && v.router.report != null }
            v.settleBriefly()
            val lines = networkLines()
            val requests = s.requests.size
            repeat(10) { // five minutes of ticks
                v.scheduler.advanceTimeBy(RoutePolicy.TICK_MS)
                v.settleBriefly()
            }
            assertEquals(0, v.net.activeCalls.get()) // nothing looked at
            assertEquals(lines, networkLines()) // no round
            assertEquals(requests, s.requests.size)
            assertEquals(RouteKind.Local, v.router.kind)
            // The control: off Local, the next tick looks and, near, looks for Local again at once.
            v.router.failed(RouteKind.Local)
            assertEquals(RouteKind.Remote, v.router.kind)
            v.scheduler.advanceTimeBy(RoutePolicy.TICK_MS)
            v.until("the near re-check") {
                networkLines().contains("looking for Local again (same subnet as the Mac): Wi-Fi, same subnet as the Mac")
            }
            assertTrue(v.net.activeCalls.get() >= 1)
        } finally {
            v.close()
            s.close()
        }
    }

    @Test
    fun theScheduleStartsAfreshAtEachNetworkReport_underVirtualTime() {
        val v = Virtual(pairing("https://127.0.0.1:47393", null, 47393))
        try {
            v.router.start()
            v.until("the first round") { v.router.report != null }
            for (tick in 1..3) { // 30, 60, 90 s
                v.scheduler.advanceTimeBy(RoutePolicy.TICK_MS)
                v.until("tick $tick") { v.net.activeCalls.get() >= tick }
            }
            v.settleBriefly()
            v.net.report!!("network changed") // at 90 s: a round, and the schedule starts afresh
            v.until("its round") { networkLines().contains("network changed: Wi-Fi") }
            v.settleBriefly()
            for (tick in 4..6) { // 120 s (the old schedule's due time), 150, 180 s
                v.scheduler.advanceTimeBy(RoutePolicy.TICK_MS)
                v.until("tick $tick") { v.net.activeCalls.get() >= tick }
                v.settleBriefly()
                assertTrue(networkLines().none { it.startsWith("periodic re-check") })
            }
            v.scheduler.advanceTimeBy(RoutePolicy.TICK_MS) // 210 s: two minutes after the report
            v.until("the periodic re-check") { networkLines().contains("periodic re-check: Wi-Fi") }
        } finally {
            v.close()
        }
    }

    // ---- the base URL's own timeout ------------------------------------------------------------------

    @Test
    fun theBaseUrlGivesNoAnswerIn8s_underVirtualTime() {
        val base = PlainServer(respond = { MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) })
        val v = Virtual(pairing(base.base, null, closedPort())) // no pin: only the base URL is tried
        try {
            v.router.start()
            v.until("the base URL's probe") { base.requests.isNotEmpty() }
            v.settleBriefly()
            assertNull(v.router.report)
            v.scheduler.advanceTimeBy(RoutePolicy.BASE_PROBE_MS)
            v.until("the decision") { v.router.report != null }
            val rep = v.router.report!!
            assertNull(rep.winner)
            val t = rep.of(RouteKind.Remote)!!
            assertEquals(ConnResult.Timeout, t.result)
            assertEquals("no answer in 8s", t.why)
            assertEquals(RoutePolicy.BASE_PROBE_MS, t.ms)
            assertEquals("127.0.0.1:${base.port}", t.target)
            val line = logOf(ConnKind.Probe).single { it.route == RouteKind.Remote }
            assertEquals(ConnResult.Timeout, line.result)
            assertEquals("the base URL as it is: no answer in 8s", line.text)
            assertEquals(RoutePolicy.BASE_PROBE_MS, line.ms)
            assertEquals(
                "nothing answered: Local not tried (no certificate pin from the Mac yet), base URL no answer; the base URL is the fallback",
                logOf(ConnKind.Route).single().text,
            )
        } finally {
            v.close()
            base.close()
        }
    }
}
