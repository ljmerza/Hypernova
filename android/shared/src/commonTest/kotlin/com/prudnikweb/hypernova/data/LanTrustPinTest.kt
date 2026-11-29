package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.LanTrustKit.Rig
import com.prudnikweb.hypernova.data.LanTrustKit.TlsServer
import com.prudnikweb.hypernova.data.LanTrustKit.closeAll
import com.prudnikweb.hypernova.data.LanTrustKit.fp
import com.prudnikweb.hypernova.data.LanTrustKit.identity
import com.prudnikweb.hypernova.data.LanTrustKit.pairing
import com.prudnikweb.hypernova.data.LanTrustKit.serverCert
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.cert.CertificateException

/** `Anchor`, `AnchoredTls`, `HttpLane` and `OpenLanes` as SPEC describes them. */
class LanTrustPinTest {
    @Test
    fun sha256HexIsLowercaseHex() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Anchor.sha256Text("abc".toByteArray()))
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Anchor.sha256Text(ByteArray(0)))
    }

    @Test
    fun fingerprintIsTheSha256OfTheDer() {
        val c = serverCert()
        assertEquals(Anchor.sha256Text(c.certificate.encoded), Anchor.certHash(c.certificate))
        assertTrue(Regex("[0-9a-f]{64}").matches(Anchor.certHash(c.certificate)))
    }

    @Test
    fun checkOnRealCertificates() {
        val now = System.currentTimeMillis() / 1000 * 1000
        val c = serverCert(notBefore = now - 60_000, notAfter = now + 60_000)
        val other = serverCert("other")
        val pin = fp(c)
        assertEquals(AnchorResult.Fine, Anchor.test(arrayOf(c.certificate), pin))
        assertEquals(AnchorResult.Fine, Anchor.test(arrayOf(c.certificate), pin.uppercase()))
        assertEquals(AnchorResult.Mismatch, Anchor.test(arrayOf(other.certificate), pin))
        assertEquals(AnchorResult.Stale, Anchor.test(arrayOf(c.certificate), pin, now + 120_000))
        assertEquals(AnchorResult.Stale, Anchor.test(arrayOf(c.certificate), pin, now - 120_000))
        assertEquals(AnchorResult.Absent, Anchor.test(arrayOf(), pin))
        assertEquals(AnchorResult.Absent, Anchor.test(null, pin))
    }

    @Test
    fun trustManagerUsesItsClockAtTheMomentOfTheCheck() {
        val now = System.currentTimeMillis() / 1000 * 1000
        val c = serverCert(notBefore = now - 60_000, notAfter = now + 60_000)
        var t = now
        val tm = Anchor.trustCheck(fp(c)) { t }
        tm.checkServerTrusted(arrayOf(c.certificate), "EC")
        t = now + 120_000
        try {
            tm.checkServerTrusted(arrayOf(c.certificate), "EC")
            fail("expired by then")
        } catch (e: CertificateException) {
            assertEquals("pinned certificate: Expired", e.message)
        }
        assertEquals(0, tm.acceptedIssuers.size)
    }

    @Test
    fun pinnedClientIsSetUpAsDescribed() {
        val c = AnchoredTls.http(fp(serverCert()), null)
        assertSame(DebugNet.events, c.eventListenerFactory)
        assertEquals(4_000, c.connectTimeoutMillis)
        assertEquals(30_000, c.readTimeoutMillis)
        assertEquals(30_000, c.writeTimeoutMillis)
        assertEquals(20_000, c.pingIntervalMillis)
        assertFalse(c.followSslRedirects)
        assertTrue(c.hostnameVerifier.verify("anything.invalid", null))
        assertEquals(1_234, AnchoredTls.http(fp(serverCert()), identity(), 1_234).connectTimeoutMillis)
        // A fresh TLS context per client: two clients never share a socket factory.
        assertNotSame(c.sslSocketFactory, AnchoredTls.http(fp(serverCert()), null).sslSocketFactory)
    }

    @Test
    fun sweepHasItsOwnDispatcherAndShortConnectTimeout() {
        val pinned = AnchoredTls.http(fp(serverCert()), identity())
        val s = AnchoredTls.scanner(pinned)
        assertNotSame(pinned.dispatcher, s.dispatcher)
        assertTrue(s.dispatcher.maxRequests >= LaneRules.AT_ONCE)
        assertTrue(s.dispatcher.maxRequestsPerHost >= 1)
        assertEquals(LaneRules.SWEEP_DIAL_MS.toInt(), s.connectTimeoutMillis)
        assertSame(pinned.sslSocketFactory, s.sslSocketFactory)
        assertSame(pinned.x509TrustManager, s.x509TrustManager)
        assertSame(DebugNet.events, s.eventListenerFactory)
    }

    @Test
    fun netRouteRemoteAndUploads() {
        val r = HttpLane.far("https://127.0.0.1:9/x")
        assertEquals("https://127.0.0.1:9/x", r.root)
        assertEquals(LaneKind.Far, r.category)
        assertSame(Http.plain, r.http)
        assertNull(r.certHash)
        assertNull(r.keys)
        assertSame(Http.transfers, r.transfers)
        assertSame(r.transfers, r.transfers)

        val pin = fp(serverCert())
        val pinned = AnchoredTls.http(pin, null)
        val local = HttpLane("https://127.0.0.1:9", LaneKind.Near, pinned, pin)
        val up = local.transfers
        assertSame(up, local.transfers)
        assertNotSame(pinned, up)
        assertNotSame(pinned.dispatcher, up.dispatcher)
        assertSame(pinned.sslSocketFactory, up.sslSocketFactory)
        assertSame(pinned.x509TrustManager, up.x509TrustManager)
        assertEquals(120_000, up.readTimeoutMillis)
        assertEquals(120_000, up.writeTimeoutMillis)

        // Any client will do for a HttpLane.
        val any = OkHttpClient()
        val other = HttpLane("https://127.0.0.1:9", LaneKind.Far, any)
        assertNotSame(any.dispatcher, other.transfers.dispatcher)
        assertEquals(120_000, other.transfers.readTimeoutMillis)
    }

    @Test
    fun uploadsOverThePinnedRouteReachThePinnedServer() {
        val a = serverCert()
        val id = identity()
        val s = TlsServer(a)
        try {
            val r = HttpLane(s.base, LaneKind.Near, AnchoredTls.http(fp(a), id), fp(a), id)
            r.transfers.newCall(Request.Builder().url(s.base + "/v1/upload").build()).execute().use { assertEquals(200, it.code) }
            assertTrue(s.clientChains.isNotEmpty())
            assertTrue(s.clientChains.all { it == id.certificates.toList() })
        } finally {
            s.close()
        }
    }

    @Test
    fun activeRoutesRegisterReplaceUnregisterAndUnknown() {
        val base = "https://127.0.0.1:2001"
        val one = Rig(pairing(base, null, 1))
        val two = Rig(pairing(base, null, 1))
        try {
            OpenLanes.enlist("$base/", one.router)
            assertSame(one.router.lane, OpenLanes.lane(base))
            OpenLanes.enlist(base, two.router)
            assertSame(two.router.lane, OpenLanes.lane("$base/"))
            OpenLanes.delist(base, one.router)
            assertSame(two.router.lane, OpenLanes.lane(base))
            OpenLanes.delist(base, two.router)
            val unknown = OpenLanes.lane(base)
            assertNotSame(two.router.lane, unknown)
            assertEquals(base, unknown.root)
            assertSame(Http.plain, unknown.http)
            // A Remote route is never a listener.
            OpenLanes.enlist(base, one.router)
            assertNull(OpenLanes.listenerFor(base))
            assertNull(OpenLanes.listenerFor("$base/p/page.html"))
        } finally {
            OpenLanes.delist(base, one.router)
            closeAll(one, two)
        }
    }
}
