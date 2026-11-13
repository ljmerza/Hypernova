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

/** `Pin`, `PinnedTls`, `NetRoute` and `ActiveRoutes` as SPEC describes them. */
class LanTrustPinTest {
    @Test
    fun sha256HexIsLowercaseHex() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Pin.sha256Hex("abc".toByteArray()))
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Pin.sha256Hex(ByteArray(0)))
    }

    @Test
    fun fingerprintIsTheSha256OfTheDer() {
        val c = serverCert()
        assertEquals(Pin.sha256Hex(c.certificate.encoded), Pin.fingerprint(c.certificate))
        assertTrue(Regex("[0-9a-f]{64}").matches(Pin.fingerprint(c.certificate)))
    }

    @Test
    fun checkOnRealCertificates() {
        val now = System.currentTimeMillis() / 1000 * 1000
        val c = serverCert(notBefore = now - 60_000, notAfter = now + 60_000)
        val other = serverCert("other")
        val pin = fp(c)
        assertEquals(PinResult.Ok, Pin.check(arrayOf(c.certificate), pin))
        assertEquals(PinResult.Ok, Pin.check(arrayOf(c.certificate), pin.uppercase()))
        assertEquals(PinResult.Wrong, Pin.check(arrayOf(other.certificate), pin))
        assertEquals(PinResult.Expired, Pin.check(arrayOf(c.certificate), pin, now + 120_000))
        assertEquals(PinResult.Expired, Pin.check(arrayOf(c.certificate), pin, now - 120_000))
        assertEquals(PinResult.Missing, Pin.check(arrayOf(), pin))
        assertEquals(PinResult.Missing, Pin.check(null, pin))
    }

    @Test
    fun trustManagerUsesItsClockAtTheMomentOfTheCheck() {
        val now = System.currentTimeMillis() / 1000 * 1000
        val c = serverCert(notBefore = now - 60_000, notAfter = now + 60_000)
        var t = now
        val tm = Pin.trustManager(fp(c)) { t }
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
        val c = PinnedTls.client(fp(serverCert()), null)
        assertSame(DebugNet.events, c.eventListenerFactory)
        assertEquals(4_000, c.connectTimeoutMillis)
        assertEquals(30_000, c.readTimeoutMillis)
        assertEquals(30_000, c.writeTimeoutMillis)
        assertEquals(20_000, c.pingIntervalMillis)
        assertFalse(c.followSslRedirects)
        assertTrue(c.hostnameVerifier.verify("anything.invalid", null))
        assertEquals(1_234, PinnedTls.client(fp(serverCert()), identity(), 1_234).connectTimeoutMillis)
        // A fresh TLS context per client: two clients never share a socket factory.
        assertNotSame(c.sslSocketFactory, PinnedTls.client(fp(serverCert()), null).sslSocketFactory)
    }

    @Test
    fun sweepHasItsOwnDispatcherAndShortConnectTimeout() {
        val pinned = PinnedTls.client(fp(serverCert()), identity())
        val s = PinnedTls.sweep(pinned)
        assertNotSame(pinned.dispatcher, s.dispatcher)
        assertTrue(s.dispatcher.maxRequests >= RoutePolicy.PARALLEL)
        assertTrue(s.dispatcher.maxRequestsPerHost >= 1)
        assertEquals(RoutePolicy.SWEEP_CONNECT_MS.toInt(), s.connectTimeoutMillis)
        assertSame(pinned.sslSocketFactory, s.sslSocketFactory)
        assertSame(pinned.x509TrustManager, s.x509TrustManager)
        assertSame(DebugNet.events, s.eventListenerFactory)
    }

    @Test
    fun netRouteRemoteAndUploads() {
        val r = NetRoute.remote("https://127.0.0.1:9/x")
        assertEquals("https://127.0.0.1:9/x", r.base)
        assertEquals(RouteKind.Remote, r.kind)
        assertSame(Net.client, r.client)
        assertNull(r.fingerprint)
        assertNull(r.identity)
        assertSame(Net.uploads, r.uploads)
        assertSame(r.uploads, r.uploads)

        val pin = fp(serverCert())
        val pinned = PinnedTls.client(pin, null)
        val local = NetRoute("https://127.0.0.1:9", RouteKind.Local, pinned, pin)
        val up = local.uploads
        assertSame(up, local.uploads)
        assertNotSame(pinned, up)
        assertNotSame(pinned.dispatcher, up.dispatcher)
        assertSame(pinned.sslSocketFactory, up.sslSocketFactory)
        assertSame(pinned.x509TrustManager, up.x509TrustManager)
        assertEquals(120_000, up.readTimeoutMillis)
        assertEquals(120_000, up.writeTimeoutMillis)

        // Any client will do for a NetRoute.
        val any = OkHttpClient()
        val other = NetRoute("https://127.0.0.1:9", RouteKind.Remote, any)
        assertNotSame(any.dispatcher, other.uploads.dispatcher)
        assertEquals(120_000, other.uploads.readTimeoutMillis)
    }

    @Test
    fun uploadsOverThePinnedRouteReachThePinnedServer() {
        val a = serverCert()
        val id = identity()
        val s = TlsServer(a)
        try {
            val r = NetRoute(s.base, RouteKind.Local, PinnedTls.client(fp(a), id), fp(a), id)
            r.uploads.newCall(Request.Builder().url(s.base + "/v1/upload").build()).execute().use { assertEquals(200, it.code) }
            assertTrue(s.clientChains.isNotEmpty())
            assertTrue(s.clientChains.all { it == id.chain.toList() })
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
            ActiveRoutes.register("$base/", one.router)
            assertSame(one.router.route, ActiveRoutes.route(base))
            ActiveRoutes.register(base, two.router)
            assertSame(two.router.route, ActiveRoutes.route("$base/"))
            ActiveRoutes.unregister(base, one.router)
            assertSame(two.router.route, ActiveRoutes.route(base))
            ActiveRoutes.unregister(base, two.router)
            val unknown = ActiveRoutes.route(base)
            assertNotSame(two.router.route, unknown)
            assertEquals(base, unknown.base)
            assertSame(Net.client, unknown.client)
            // A Remote route is never a listener.
            ActiveRoutes.register(base, one.router)
            assertNull(ActiveRoutes.listenerFor(base))
            assertNull(ActiveRoutes.listenerFor("$base/p/page.html"))
        } finally {
            ActiveRoutes.unregister(base, one.router)
            closeAll(one, two)
        }
    }
}
