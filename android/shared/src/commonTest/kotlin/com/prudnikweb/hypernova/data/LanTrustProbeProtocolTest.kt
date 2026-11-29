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
    fun clearLog() = DialLog.clear()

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
            waitFor("Local") { rig.router.category == LaneKind.Near }
            assertEquals(LaneKind.Near, rig.router.findings!!.pick)
            assertEquals(DialResult.Fine, rig.router.findings!!.forLane(LaneKind.Near)!!.outcome)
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
            DialLog.clear()
            val s = TlsServer(a, respond = { if (it.path == "/v1/health") status(200) else status(refusal) })
            val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
            try {
                rig.start()
                waitFor("Local after $refusal") { rig.router.category == LaneKind.Near }
                val t = rig.router.findings!!.forLane(LaneKind.Near)!!
                assertEquals(DialResult.Fine, t.outcome)
                assertNull(t.because)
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
            waitFor("Local's verdict") { rig.router.findings?.forLane(LaneKind.Near) != null }
            val rep = rig.router.findings!!
            val t = rep.forLane(LaneKind.Near)!!
            assertEquals(DialResult.BadHttp, t.outcome)
            assertEquals("HTTP 401", t.because)
            assertNull(rep.pick)
            assertEquals(LaneKind.Far, rig.router.category)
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
            waitFor("the base URL") { rig.router.findings?.pick == LaneKind.Far }
            assertEquals(DialResult.Fine, rig.router.findings!!.forLane(LaneKind.Far)!!.outcome)
            assertEquals(listOf("/lantrust/api/health", "/lantrust/v1/health"), base.requests.take(2).map { it.path })
            assertEquals(stored, rig.router.lane.root) // the route is still the base URL exactly as stored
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
            waitFor("Local's verdict") { rig.router.findings?.forLane(LaneKind.Near) != null }
            val t = rig.router.findings!!.forLane(LaneKind.Near)!!
            assertEquals(DialResult.BadHttp, t.outcome)
            assertEquals("HTTP 403", t.because)
            assertEquals(LaneKind.Far, rig.router.category)
            assertTrue(s.requests.all { it.path == "/api/health" })
            assertProbeRequests(s.requests)
        } finally {
            closeAll(rig, s)
        }
    }
}
