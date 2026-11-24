package com.prudnikweb.hypernova.data

import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Protocol 2's version check on the live link (`GET /api/health`), and the `426` refusals of an outdated side. */
class LinkWireVersionTest : LinkHarness() {

    private fun nextTries(): List<String> = logTexts().filter { it.startsWith("next try in ") }
    private fun failedLines(p: Problem): List<String> = logTexts().filter { it.startsWith("failed: ${p.name}") }

    /** A server that only has the legacy door: `/api/health` is 404, `/v1/health` answers. */
    private fun olderServer(s: LinkFakeServer) {
        s.health = { MockResponse().setResponseCode(404) }
        s.oldHealth = { LinkFakeServer.json("{\"ok\":true}") }
    }

    @Test
    fun aProtocol2Server_connectsAsBefore_andEveryRequestCarriesProtocol2() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        assertEquals(listOf("GET /api/health", "GET /api/health", "GET /api/overview", "GET /api/live"), s.paths.toList())
        assertEquals(Link(LinkState.Connected), l.link)
        // A certificate request goes out with it too.
        l.listener(LanInfo(s.port, listOf("127.0.0.1"), "a".repeat(64), deviceCert = false))
        pump("the certificate asked for") { s.certCount() == 1 }
        assertTrue(s.protocols.size >= 5)
        assertEquals("every request: ${s.protocols}", emptyList<Any>(), s.protocols.filter { it.second != "2" })
    }

    @Test
    fun anOlderServer_isOfflineWithServerOutdated_neverReadsTheOverview_thenConnectsByItselfOnceItSpeaksProtocol2() {
        val s = server()
        olderServer(s)
        val l = link(pairing(s.base))
        l.start()
        pump("two failures") { nextTries().size == 2 }
        val now = l.link
        assertEquals(LinkState.Offline, now.state)
        assertEquals(Problem.ServerOutdated, now.problem)
        assertNull(now.offer)
        assertNull(now.failedOver)
        assertNull(now.tried)
        assertTrue((now.retryAt!! - clock()) in 27_000L until 30_000L)
        assertEquals(0, s.count("/api/overview"))
        assertEquals(0, s.count("/api/live"))
        assertEquals(0, events.snapshots.size)
        assertEquals(LinkState.Offline, l.link.state)
        assertTrue(failedLines(Problem.ServerOutdated).all { it.endsWith("so the server must be updated") })
        assertEquals(ConnKind.Link, log().first { it.text.orEmpty().startsWith("failed: ServerOutdated") }.kind)
        assertEquals(Str.problem_server_outdated.name, linkProblemText(platform.strings, l.link))

        // The server is updated: the scheduled attempt finds it, with nothing done by the test.
        s.health = { LinkFakeServer.json(LinkFakeServer.healthJson()) }
        advance(30_000)
        pump("connected by itself") { l.connected }
        assertEquals(Link(LinkState.Connected), l.link)
        assertEquals(1, s.count("/api/overview"))
        assertEquals(1, events.connected.get())
    }

    @Test
    fun aNewerServer_isOfflineWithAppOutdated_andItsOffer() {
        val s = server()
        s.health = { LinkFakeServer.json(LinkFakeServer.healthJson(version = 3, offerBuild = 4300, offerRelease = "0.43.0")) }
        onScreen = false
        val l = link(pairing(s.base))
        l.start()
        pump("offline") { l.link.state == LinkState.Offline }
        assertEquals(Problem.AppOutdated, l.link.problem)
        assertEquals(AppUpdate("0.43.0", 4300, s.base + "/download/android", null), l.link.offer)
        assertNull(l.link.failedOver)
        assertEquals(0, s.count("/api/overview"))
        assertEquals(0, s.count("/api/live"))
        assertEquals("failed: AppOutdated, app_too_old: the server speaks a newer protocol, so this app must be updated", failedLines(Problem.AppOutdated).single())
        assertEquals(Str.problem_app_outdated.name, linkProblemText(platform.strings, l.link))
    }

    @Test
    fun rightAfterBeingConnected_anOutdatedAppIsOfflineAtOnce_notReconnecting_andTheNextTryIsScheduled() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        s.health = { LinkFakeServer.json(LinkFakeServer.healthJson(version = 3)) }
        s.ws().close(1000, "updating")
        pump("the app found outdated") { l.link.problem == Problem.AppOutdated && nextTries().size == 2 }
        assertEquals(LinkState.Offline, l.link.state)
        assertNull(l.link.offer)
        assertTrue(l.link.retryAt != null)
        assertEquals(l.link.retryAt!! - clock(), alarm.armedFor)
    }

    @Test
    fun a426AppTooOld_onTheOverview_isAppOutdated_withTheChecksOffer_andNeverUnpairs() {
        val s = server()
        s.health = { LinkFakeServer.json(LinkFakeServer.healthJson(offerBuild = 4300, offerRelease = "0.43.0")) }
        s.snapshot = { s.refuse(426, "app_too_old") }
        onScreen = false
        val l = link(pairing(s.base))
        l.start()
        pump("offline") { l.link.state == LinkState.Offline }
        assertEquals(Problem.AppOutdated, l.link.problem)
        assertEquals(AppUpdate("0.43.0", 4300, s.base + "/download/android", null), l.link.offer)
        assertEquals(0, s.count("/api/live"))
        assertEquals(0, s.certCount())
        assertEquals(
            "failed: AppOutdated, HTTP 426, app_too_old: the server speaks a newer protocol, so this app must be updated",
            failedLines(Problem.AppOutdated).single(),
        )
        // It keeps checking: retry() still asks.
        val before = s.count("/api/overview")
        l.retry()
        pump("asked again") { s.count("/api/overview") > before }
    }

    @Test
    fun a426ServerTooOld_onTheOverview_isServerOutdated() {
        val s = server()
        s.snapshot = { s.refuse(426, "server_too_old") }
        onScreen = false
        val l = link(pairing(s.base))
        l.start()
        pump("offline") { l.link.state == LinkState.Offline }
        assertEquals(Problem.ServerOutdated, l.link.problem)
        assertNull(l.link.offer)
    }

    @Test
    fun a426AppTooOld_onTheSocketsUpgrade_isAppOutdated_andNeverUnpairs() {
        val s = server()
        s.socket = { s.refuse(426, "app_too_old") }
        onScreen = false
        val l = link(pairing(s.base))
        l.start()
        pump("offline") { l.link.state == LinkState.Offline }
        assertEquals(Problem.AppOutdated, l.link.problem)
        assertEquals(0, events.connected.get())
        assertEquals(0, s.certCount())
        assertTrue(logTexts().any { it.startsWith("the socket failed: HTTP 426") })
        assertTrue(failedLines(Problem.AppOutdated).single().startsWith("failed: AppOutdated, HTTP 426, app_too_old"))
    }

    @Test
    fun a401FromTheVersionCheck_withTheOldDoorFailing_neverUnpairs() {
        val s = server()
        // The router's probe carries no token and gets in; the version check (with the token) is refused.
        s.health = { r -> if (r.getHeader("Authorization") != null) s.refuse(401) else LinkFakeServer.json(LinkFakeServer.healthJson()) }
        s.oldHealth = { s.refuse(401) }
        onScreen = false
        val l = link(pairing(s.base))
        l.start()
        pump("offline") { l.link.state == LinkState.Offline }
        assertFalse(l.link.state == LinkState.Unpaired)
        assertEquals(Problem.Server, l.link.problem)
        assertEquals(1, s.count("/v1/health"))
        assertEquals(0, s.count("/api/overview"))
        // Still not unpaired: it tries again.
        val before = s.count("/api/health")
        l.retry()
        pump("checked again") { s.count("/api/health") > before }
    }
}
