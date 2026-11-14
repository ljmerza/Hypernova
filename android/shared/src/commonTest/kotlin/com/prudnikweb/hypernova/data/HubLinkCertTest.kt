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
            if (n.incrementAndGet() <= refusals) tls.server.refuse(401, "device_cert_required") else LinkFakeServer.json(LinkFakeServer.snapshotJson())
        }
    }

    @Test
    fun certRequiredOverLocal_asksOnce_andConnectsAgainWithIt() {
        val (remote, tls, l) = setUp()
        wantsCert(tls, 1)
        l.start()
        pump("connected") { l.connected }
        assertEquals(RouteKind.Local, l.routeKind)
        assertEquals(1, tls.server.count("/v1/device/cert"))
        assertEquals(2, tls.server.count("/v1/snapshot"))
        assertEquals(0, remote.count("/v1/snapshot"))
        val failed = log().single { it.text == "failed: Unauthorized, HTTP 401, device_cert_required" }
        assertEquals(RouteKind.Local, failed.route)
        val issued = log().single { it.text == certLine }
        assertEquals(ConnKind.Link, issued.kind)
        assertEquals(ConnResult.Ok, issued.result)
        assertEquals(RouteKind.Local, issued.route)
        assertTrue(logTexts().contains("with the new device certificate: asking for the snapshot"))
        // The link waited for the certificate: no next try was scheduled.
        assertTrue(logTexts().none { it.startsWith("next try in") })
        assertEquals(LinkState.Connected, l.link.state)
        // The certificate the server issued is the one kept, and the one the listener saw on the next try.
        val deviceCert = tls.server.issued.single()
        val id = certStore().identity()!!
        assertEquals(deviceCert, id.chain[0])
        assertEquals(LinkDeviceCa.held.certificate, id.chain[1])
        assertEquals(platform.deviceKeys.publicKey(), deviceCert.publicKey)
        assertTrue(deviceCert.subjectX500Principal.name, deviceCert.subjectX500Principal.name.contains("CN=device-1"))
        assertEquals(0, tls.server.csrMissing.get())
        val snapshots = tls.server.clientCerts.filter { it.first == "/v1/snapshot" }
        assertNull(snapshots.first().second)
        assertEquals(deviceCert, snapshots.last().second)
        assertEquals(deviceCert, tls.server.clientCert("/v1/ws"))
    }

    @Test
    fun theStore_opensItsPreferences_whenMade_andHasNothingBeforeACertificate() {
        val s = server()
        link(pairing(s.base))
        assertTrue(platform.storage.opened.contains("hypernova.cert.s1"))
        assertNull(certStore().identity())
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
        assertEquals(RouteKind.Local, l.routeKind)
        assertEquals(0, tls.server.count("/v1/device/cert"))
        assertEquals(kept, tls.server.clientCert("/v1/snapshot"))
        assertEquals(kept, tls.server.clientCert("/v1/ws"))
        assertEquals(0, remote.count("/v1/snapshot"))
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
        assertEquals(RouteKind.Remote, l.routeKind)
        assertEquals(1, tls.server.count("/v1/device/cert"))
        assertEquals(other, tls.server.issued.single().publicKey)
        // The host's store refuses a certificate for another key, so the listener never saw one.
        assertNull(certStore().identity())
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
        assertEquals(RouteKind.Remote, l.routeKind)
        assertLogHas(noCert)
        assertEquals(1, remote.count("/v1/snapshot"))
        assertNull(certStore().identity())
        assertTrue(tls.server.clientCerts.all { it.second == null })
    }

    @Test
    fun aSecondRefusal_holdsTheLocalRoute_andGoesOnWithoutIt() {
        val (remote, tls, l) = setUp()
        wantsCert(tls, 100)
        l.start()
        pump("connected over the base URL") { l.connected }
        assertEquals(RouteKind.Remote, l.routeKind)
        assertEquals(1, tls.server.count("/v1/device/cert"))
        assertEquals(2, tls.server.count("/v1/snapshot"))
        assertEquals(1, remote.count("/v1/snapshot"))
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
        pump("offline") { l.link.state == LinkState.Offline }
        assertEquals(Problem.Unreachable, l.link.problem)
        assertEquals(RouteKind.Local, l.link.failedOver)
        assertNull(l.link.tried)
        assertEquals(1, tls.server.count("/v1/device/cert"))
    }

    @Test
    fun aFailedCertificateRequest_holdsTheLocalRoute_andTriesWithoutIt() {
        val (remote, tls, l) = setUp()
        wantsCert(tls, 100)
        tls.server.cert = { tls.server.refuse(500) }
        l.start()
        pump("connected over the base URL") { l.connected }
        assertEquals(RouteKind.Remote, l.routeKind)
        assertTrue(platform.warnings.any { it.startsWith("Hypernova: device cert: ") })
        assertLogHas(noCert)
        assertTrue(logTexts().contains("trying without Local: asking for the snapshot"))
        assertEquals(1, remote.count("/v1/snapshot"))
        assertFalse(logTexts().contains(certLine))
        assertNull(certStore().identity())
    }

    @Test
    fun a401OnTheCertificateRequest_unpairs() {
        val (remote, tls, l) = setUp()
        wantsCert(tls, 100)
        tls.server.cert = { tls.server.refuse(401) }
        l.start()
        pump("unpaired") { l.link.state == LinkState.Unpaired }
        pump("all requests in") { tls.server.count("/v1/device/cert") == 1 }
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
        assertEquals(0, tls.server.count("/v1/device/cert"))
        assertLogHas(stillWants)
        assertEquals(1, remote.count("/v1/snapshot"))
        assertEquals(RouteKind.Remote, l.routeKind)
    }

    @Test
    fun certRequiredOverTheBaseUrl_isNotUnpaired() {
        val remote = server()
        remote.snapshot = { remote.refuse(401, "device_cert_required") }
        onScreen = false
        val l = link(pairing(remote.base))
        l.start()
        pump("offline") { l.link.state == LinkState.Offline }
        assertEquals(Problem.Unreachable, l.link.problem)
        assertEquals(0, remote.count("/v1/device/cert"))
        assertLogHas(stillWants)
    }

    @Test
    fun theListener_withoutACertificateForThisDevice_asksForOne_onceBetweenFailures() {
        val (remote, tls, l) = setUp()
        events.onSnapshot = { s -> l.listener(s.lan) }
        tls.server.snapshot = { LinkFakeServer.json(LinkFakeServer.snapshotJson(lan = LinkFakeServer.lanJson(tls.server.port, tls.pin, deviceCert = false))) }
        l.start()
        pump("connected and the certificate in") { l.connected && logTexts().contains(certLine) }
        assertEquals(1, tls.server.count("/v1/device/cert"))
        // The next snapshot says the same: no second request before a failure.
        l.listener(tls.info(deviceCert = false))
        settle()
        assertEquals(1, tls.server.count("/v1/device/cert"))
        assertEquals(0, remote.count("/v1/snapshot"))
        assertEquals(tls.server.issued.single(), certStore().identity()?.chain?.get(0))
    }

    @Test
    fun theListener_withACertificate_orOff_asksForNothing() {
        val (_, tls, l) = setUp()
        l.start()
        pump("connected") { l.connected }
        l.listener(tls.info(deviceCert = true))
        l.listener(null)
        settle()
        assertEquals(0, tls.server.count("/v1/device/cert"))
    }

    @Test
    fun addresses_keepTheDeviceCertFlag_orTrueWithoutOne() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        val fp = "a".repeat(64)
        // No listener known yet: deviceCert reads true.
        l.addresses(LanInfo(s.port, listOf("127.0.0.1"), fp, deviceCert = false))
        assertEquals(LanInfo(s.port, listOf("127.0.0.1"), fp, deviceCert = true), l.lan)
        l.listener(LanInfo(s.port, listOf("127.0.0.1"), fp, deviceCert = false))
        pump("the certificate asked for") { s.count("/v1/device/cert") == 1 }
        l.addresses(LanInfo(s.port + 0, listOf("127.0.0.1", " 127.0.0.1"), fp, deviceCert = true))
        assertEquals(LanInfo(s.port, listOf("127.0.0.1", " 127.0.0.1"), fp, deviceCert = false), l.lan)
        l.addresses(null)
        assertNull(l.lan)
        l.listener(LanInfo(s.port, listOf("127.0.0.1"), fp, deviceCert = true))
        assertEquals(true, l.lan?.deviceCert)
        settle()
        assertEquals(1, s.count("/v1/device/cert"))
    }
}
