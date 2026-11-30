package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * The device certificate. The local route is real here: a pinned TLS listener on 127.0.0.1 (okhttp-tls), which
 * the router finds because the fake phone's subnet holds 127.0.0.1.
 */
class HubLinkCertTest : LinkHarness() {
    private val certLine = "the Mac issued a device certificate"
    private val stillWants = "the Mac still wants a device certificate: tried after the other routes for 60s"
    private val noCert = "no device certificate from the Mac: tried after the other routes for 60s"

    private fun setUp(deviceId: String? = "device-1"): Triple<LinkFakeServer, LinkTlsListener, HubLink<String>> {
        val remote = server()
        val tls = tlsListener()
        net.phoneSubnets = listOf("127.0.0.9" to 8)
        val l = link(pairing(remote.base, fingerprint = tls.pin, lanAddresses = listOf("127.0.0.1"), lanPort = tls.server.port, deviceId = deviceId))
        return Triple(remote, tls, l)
    }

    /** The listener refuses the first [refusals] snapshots for want of a certificate. */
    private fun wantsCert(tls: LinkTlsListener, refusals: Int) {
        val n = AtomicInteger()
        tls.server.snapshot = {
            if (n.incrementAndGet() <= refusals) tls.server.refuse(401, "certificate_needed") else LinkFakeServer.json(LinkFakeServer.snapshotJson())
        }
    }

    @Test
    fun certRequiredOverLocal_asksOnce_andConnectsAgainWithIt() {
        val (remote, tls, l) = setUp()
        wantsCert(tls, 1)
        l.start()
        pump("connected") { l.connected }
        assertEquals(LaneKind.Near, l.routeKind)
        assertEquals(1, tls.server.certCount())
        assertEquals(2, tls.server.count("/api/overview"))
        assertEquals(0, remote.count("/api/overview"))
        val failed = log().single { it.content == "failed: Unauthorized, HTTP 401, certificate_needed" }
        assertEquals(LaneKind.Near, failed.lane)
        val issued = log().single { it.content == certLine }
        assertEquals(DialKind.Reach, issued.category)
        assertEquals(DialResult.Fine, issued.outcome)
        assertEquals(LaneKind.Near, issued.lane)
        assertTrue(logTexts().contains("with the new device certificate: asking for the snapshot"))
        // The link waited for the certificate: no next try was scheduled.
        assertTrue(logTexts().none { it.startsWith("next try in") })
        assertEquals(ReachState.Open, l.link.condition)
        // The certificate the server issued is the one kept, and the one the listener saw on the next try.
        val deviceCert = tls.server.issued.single()
        val id = certStore().keys()!!
        assertEquals(deviceCert, id.certificates[0])
        assertEquals(LinkDeviceCa.held.certificate, id.certificates[1])
        assertEquals(platform.deviceKeys.publicKey(), deviceCert.publicKey)
        assertTrue(deviceCert.subjectX500Principal.name, deviceCert.subjectX500Principal.name.contains("CN=device-1"))
        assertEquals(0, tls.server.csrMissing.get())
        val snapshots = tls.server.clientCerts.filter { it.first == "/api/overview" }
        assertNull(snapshots.first().second)
        assertEquals(deviceCert, snapshots.last().second)
        assertEquals(deviceCert, tls.server.clientCert("/api/live"))
    }

    @Test
    fun theStore_opensItsPreferences_whenMade_andHasNothingBeforeACertificate() {
        val s = server()
        link(pairing(s.base))
        assertTrue(platform.storage.opened.contains("hypernova.cert.s1"))
        assertNull(certStore().keys())
    }

    @Test
    fun aCertificateKeptFromBefore_isOfferedToTheListener_andNothingIsAsked() {
        val (remote, tls, l) = setUp()
        // A certificate issued in an earlier run, kept in the store's preferences.
        val (pub, _) = platform.deviceKeys.ensure()
        val kept = LinkDeviceCa.issue(pub, "device-1")
        platform.storage.prefs("hypernova.cert.s1").edit()
            .putString("cert", LinkDeviceCa.b64(kept)).putString("ca", LinkDeviceCa.b64(LinkDeviceCa.held.certificate)).apply()
        connect(l, tls.server)
        assertEquals(LaneKind.Near, l.routeKind)
        assertEquals(0, tls.server.certCount())
        assertEquals(kept, tls.server.clientCert("/api/overview"))
        assertEquals(kept, tls.server.clientCert("/api/live"))
        assertEquals(0, remote.count("/api/overview"))
    }

    @Test
    fun aCertificateForAnotherKey_isNeverOffered_andTheLinkGoesOnWithoutLocal() {
        val (remote, tls, l) = setUp()
        wantsCert(tls, 100)
        // The server signs for some other key than the one this device holds.
        val other = java.security.KeyPairGenerator.getInstance("EC")
            .apply { initialize(java.security.spec.ECGenParameterSpec("secp256r1")) }.generateKeyPair().public
        tls.server.deviceKey = { other }
        l.start()
        pump("connected over the base URL") { l.connected }
        assertEquals(LaneKind.Far, l.routeKind)
        assertEquals(1, tls.server.certCount())
        assertEquals(other, tls.server.issued.single().publicKey)
        // The host's store refuses a certificate for another key, so the listener never saw one.
        assertNull(certStore().keys())
        assertTrue(tls.server.clientCerts.all { it.second == null })
        assertLogHas(stillWants)
    }

    @Test
    fun anAnswerWithoutACertificate_holdsTheLocalRoute_andKeepsNothing() {
        val (remote, tls, l) = setUp()
        wantsCert(tls, 100)
        tls.server.cert = { LinkFakeServer.json("{}") }
        l.start()
        pump("connected over the base URL") { l.connected }
        assertEquals(LaneKind.Far, l.routeKind)
        assertLogHas(noCert)
        assertEquals(1, remote.count("/api/overview"))
        assertNull(certStore().keys())
        assertTrue(tls.server.clientCerts.all { it.second == null })
    }

    @Test
    fun aSecondRefusal_holdsTheLocalRoute_andGoesOnWithoutIt() {
        val (remote, tls, l) = setUp()
        wantsCert(tls, 100)
        l.start()
        pump("connected over the base URL") { l.connected }
        assertEquals(LaneKind.Far, l.routeKind)
        assertEquals(1, tls.server.certCount())
        assertEquals(2, tls.server.count("/api/overview"))
        assertEquals(1, remote.count("/api/overview"))
        assertLogHas(stillWants)
        assertEquals("next try in 0s (attempt 1)", logTexts().single { it.startsWith("next try in") })
    }

    @Test
    fun theSecondRefusal_isUnreachableOverLocal() {
        val (remote, tls, l) = setUp()
        wantsCert(tls, 100)
        remote.health = { remote.refuse(503) }
        onScreen = false
        l.start()
        pump("offline") { l.link.condition == ReachState.Cut }
        assertEquals(Issue.NoRoute, l.link.issue)
        assertEquals(LaneKind.Near, l.link.fellBackTo)
        assertNull(l.link.attempts)
        assertEquals(1, tls.server.certCount())
    }

    @Test
    fun aFailedCertificateRequest_holdsTheLocalRoute_andTriesWithoutIt() {
        val (remote, tls, l) = setUp()
        wantsCert(tls, 100)
        tls.server.cert = { tls.server.refuse(500) }
        l.start()
        pump("connected over the base URL") { l.connected }
        assertEquals(LaneKind.Far, l.routeKind)
        assertTrue(platform.warnings.any { it.startsWith("Hypernova: device cert: ") })
        assertLogHas(noCert)
        assertTrue(logTexts().contains("trying without Local: asking for the snapshot"))
        assertEquals(1, remote.count("/api/overview"))
        assertFalse(logTexts().contains(certLine))
        assertNull(certStore().keys())
    }

    @Test
    fun a401OnTheCertificateRequest_unpairs() {
        val (remote, tls, l) = setUp()
        wantsCert(tls, 100)
        tls.server.cert = { tls.server.refuse(401) }
        l.start()
        pump("unpaired") { l.link.condition == ReachState.Unenrolled }
        pump("all requests in") { tls.server.certCount() == 1 }
        val total = remote.total + tls.server.total
        l.retry()
        l.foreground()
        net.change()
        advance(120_000)
        settle()
        assertEquals(total, remote.total + tls.server.total)
    }

    @Test
    fun withoutADeviceId_neverWaitsForACertificate() {
        val (remote, tls, l) = setUp(deviceId = null)
        wantsCert(tls, 100)
        l.start()
        pump("connected over the base URL") { l.connected }
        assertEquals(0, tls.server.certCount())
        assertLogHas(stillWants)
        assertEquals(1, remote.count("/api/overview"))
        assertEquals(LaneKind.Far, l.routeKind)
    }

    @Test
    fun certRequiredOverTheBaseUrl_isNotUnpaired() {
        val remote = server()
        remote.snapshot = { remote.refuse(401, "certificate_needed") }
        onScreen = false
        val l = link(pairing(remote.base))
        l.start()
        pump("offline") { l.link.condition == ReachState.Cut }
        assertEquals(Issue.NoRoute, l.link.issue)
        assertEquals(0, remote.certCount())
        assertLogHas(stillWants)
    }

    @Test
    fun theListener_withoutACertificateForThisDevice_asksForOne_onceBetweenFailures() {
        val (remote, tls, l) = setUp()
        events.onSnapshot = { s -> l.listener(s.localNet) }
        tls.server.snapshot = { LinkFakeServer.json(LinkFakeServer.snapshotJson(lan = LinkFakeServer.lanJson(tls.server.port, tls.pin, deviceCert = false))) }
        l.start()
        pump("connected and the certificate in") { l.connected && logTexts().contains(certLine) }
        assertEquals(1, tls.server.certCount())
        // The next snapshot says the same: no second request before a failure.
        l.listener(tls.info(deviceCert = false))
        settle()
        assertEquals(1, tls.server.certCount())
        assertEquals(0, remote.count("/api/overview"))
        assertEquals(tls.server.issued.single(), certStore().keys()?.certificates?.get(0))
    }

    @Test
    fun theListener_withACertificate_orOff_asksForNothing() {
        val (_, tls, l) = setUp()
        l.start()
        pump("connected") { l.connected }
        l.listener(tls.info(deviceCert = true))
        l.listener(null)
        settle()
        assertEquals(0, tls.server.certCount())
    }

    @Test
    fun addresses_keepTheDeviceCertFlag_orTrueWithoutOne() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        val fp = "a".repeat(64)
        // No listener known yet: deviceCert reads true.
        l.addresses(LocalNetFacts(s.port, listOf("127.0.0.1"), fp, phoneCredential = false))
        assertEquals(LocalNetFacts(s.port, listOf("127.0.0.1"), fp, phoneCredential = true), l.lan)
        l.listener(LocalNetFacts(s.port, listOf("127.0.0.1"), fp, phoneCredential = false))
        pump("the certificate asked for") { s.certCount() == 1 }
        l.addresses(LocalNetFacts(s.port + 0, listOf("127.0.0.1", " 127.0.0.1"), fp, phoneCredential = true))
        assertEquals(LocalNetFacts(s.port, listOf("127.0.0.1", " 127.0.0.1"), fp, phoneCredential = false), l.lan)
        l.addresses(null)
        assertNull(l.lan)
        l.listener(LocalNetFacts(s.port, listOf("127.0.0.1"), fp, phoneCredential = true))
        assertEquals(true, l.lan?.phoneCredential)
        settle()
        assertEquals(1, s.certCount())
    }
}
