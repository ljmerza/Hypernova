package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.LanTrustKit.PlainServer
import com.prudnikweb.hypernova.data.LanTrustKit.Rig
import com.prudnikweb.hypernova.data.LanTrustKit.TOKEN
import com.prudnikweb.hypernova.data.LanTrustKit.TlsServer
import com.prudnikweb.hypernova.data.LanTrustKit.closeAll
import com.prudnikweb.hypernova.data.LanTrustKit.closedPort
import com.prudnikweb.hypernova.data.LanTrustKit.fp
import com.prudnikweb.hypernova.data.LanTrustKit.identity
import com.prudnikweb.hypernova.data.LanTrustKit.pairing
import com.prudnikweb.hypernova.data.LanTrustKit.serverCert
import com.prudnikweb.hypernova.data.LanTrustKit.waitFor
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * CHANGE-6: the probe asks the new server's version check `GET <base>/api/health`, falls back to the older
 * servers' `GET <base>/v1/health` once only on 401 or 404, and sends `Protocol: 2` (and nothing secret) on both.
 */
class LanTrustProbeProtocolTest {
    @Before
    fun clearLog() = ConnLog.clear()

    private fun refusedBase() = "http://127.0.0.1:${closedPort()}"

    private fun status(code: Int) = MockResponse().setResponseCode(code)

    /** Every probe request: `GET`, `Protocol: 2`, no `Authorization`, no cookie, no token, no body. */
    private fun assertProbeRequests(requests: List<RecordedRequest>) {
        assertTrue(requests.isNotEmpty())
        for (r in requests) {
            assertEquals("GET", r.method)
            assertEquals("2", r.getHeader("Protocol"))
            assertNull(r.getHeader("Authorization"))
            assertNull(r.getHeader("Cookie"))
            assertFalse(r.requestLine.contains(TOKEN))
            assertFalse(r.headers.toString().contains(TOKEN))
            assertEquals(0L, r.bodySize)
        }
    }

    @Test
    fun aListenerAnsweringTheNewVersionCheckWins_withoutAskingTheOldOne() {
        val a = serverCert()
        val s = TlsServer(a, respond = { if (it.path == "/api/health") status(200) else status(404) })
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
        try {
            rig.start()
            waitFor("Local") { rig.router.kind == RouteKind.Local }
            assertEquals(RouteKind.Local, rig.router.report!!.winner)
            assertEquals(ConnResult.Ok, rig.router.report!!.of(RouteKind.Local)!!.result)
            assertEquals("/api/health", s.requests.first().path)
            assertTrue(s.requests.none { it.path == "/v1/health" })
            assertProbeRequests(s.requests)
        } finally {
            closeAll(rig, s)
        }
    }

    @Test
    fun anOlderListener_401or404OnTheNewCheck_200OnTheOld_wins_withBothRequestsInOrder() {
        val a = serverCert()
        for (refusal in listOf(401, 404)) {
            ConnLog.clear()
            val s = TlsServer(a, respond = { if (it.path == "/v1/health") status(200) else status(refusal) })
            val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
            try {
                rig.start()
                waitFor("Local after $refusal") { rig.router.kind == RouteKind.Local }
                val t = rig.router.report!!.of(RouteKind.Local)!!
                assertEquals(ConnResult.Ok, t.result)
                assertNull(t.why)
                assertEquals(listOf("/api/health", "/v1/health"), s.requests.take(2).map { it.path })
                assertProbeRequests(s.requests)
            } finally {
                closeAll(rig, s)
            }
        }
    }

    @Test
    fun aListenerAnswering401OnBothChecks_isNoAnswer_HTTP401() {
        val a = serverCert()
        val s = TlsServer(a, respond = { status(401) })
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
        try {
            rig.start()
            waitFor("Local's verdict") { rig.router.report?.of(RouteKind.Local) != null }
            val rep = rig.router.report!!
            val t = rep.of(RouteKind.Local)!!
            assertEquals(ConnResult.Http, t.result)
            assertEquals("HTTP 401", t.why)
            assertNull(rep.winner)
            assertEquals(RouteKind.Remote, rig.router.kind)
            assertEquals(listOf("/api/health", "/v1/health"), s.requests.take(2).map { it.path })
            assertProbeRequests(s.requests)
        } finally {
            closeAll(rig, s)
        }
    }

    @Test
    fun theBaseUrlProbeAsksTheNewCheckThenTheOldOne_underItsOwnPath() {
        val base = PlainServer(respond = { if (it.path == "/lantrust/v1/health") status(200) else status(404) })
        val stored = base.base + "/lantrust/"
        val rig = Rig(pairing(stored, null, closedPort())) // no pin: Local is skipped
        try {
            rig.start()
            waitFor("the base URL") { rig.router.report?.winner == RouteKind.Remote }
            assertEquals(ConnResult.Ok, rig.router.report!!.of(RouteKind.Remote)!!.result)
            assertEquals(listOf("/lantrust/api/health", "/lantrust/v1/health"), base.requests.take(2).map { it.path })
            assertEquals(stored, rig.router.route.base) // the route is still the base URL exactly as stored
            assertProbeRequests(base.requests)
        } finally {
            closeAll(rig, base)
        }
    }

    /**
     * The old names are no longer read: a server whose 200 is only at the old `/v1/health` is not taken at its
     * word unless the new check answered 401 or 404 (an older server). Here the new check answers 403: that is
     * the verdict, and the old path is never asked.
     */
    @Test
    fun theOldVersionCheckAloneNoLongerMatches_unlessTheNewOneSaysTheServerIsOlder() {
        val a = serverCert()
        val s = TlsServer(a, respond = { if (it.path == "/v1/health") status(200) else status(403) })
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
        try {
            rig.start()
            waitFor("Local's verdict") { rig.router.report?.of(RouteKind.Local) != null }
            val t = rig.router.report!!.of(RouteKind.Local)!!
            assertEquals(ConnResult.Http, t.result)
            assertEquals("HTTP 403", t.why)
            assertEquals(RouteKind.Remote, rig.router.kind)
            assertTrue(s.requests.all { it.path == "/api/health" })
            assertProbeRequests(s.requests)
        } finally {
            closeAll(rig, s)
        }
    }
}
