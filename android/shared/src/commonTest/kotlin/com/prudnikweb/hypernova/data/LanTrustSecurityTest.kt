package com.prudnikweb.hypernova.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import com.prudnikweb.hypernova.data.LanTrustKit.ClientAuth
import com.prudnikweb.hypernova.data.LanTrustKit.FakeNet
import com.prudnikweb.hypernova.data.LanTrustKit.PlainServer
import com.prudnikweb.hypernova.data.LanTrustKit.Rig
import com.prudnikweb.hypernova.data.LanTrustKit.TOKEN
import com.prudnikweb.hypernova.data.LanTrustKit.TlsServer
import com.prudnikweb.hypernova.data.LanTrustKit.closeAll
import com.prudnikweb.hypernova.data.LanTrustKit.closedPort
import com.prudnikweb.hypernova.data.LanTrustKit.fp
import com.prudnikweb.hypernova.data.LanTrustKit.identity
import com.prudnikweb.hypernova.data.LanTrustKit.log
import com.prudnikweb.hypernova.data.LanTrustKit.pairing
import com.prudnikweb.hypernova.data.LanTrustKit.serverCert
import com.prudnikweb.hypernova.data.LanTrustKit.waitFor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.UnknownServiceException
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLException
import javax.net.ssl.X509ExtendedTrustManager

/** SPEC security rules 1 to 16, each by name; every way of failing shown failing closed. */
class LanTrustSecurityTest {
    @Before
    fun clearLog() = ConnLog.clear()

    private fun get(c: OkHttpClient, url: String, auth: String? = null): Int {
        val b = Request.Builder().url(url)
        if (auth != null) b.header("Authorization", auth)
        return c.newCall(b.build()).execute().use { it.code }
    }

    private fun failsWith(c: OkHttpClient, url: String, auth: String? = null): IOException {
        try {
            get(c, url, auth)
        } catch (e: IOException) {
            return e
        }
        fail("the request to $url should have failed")
        throw AssertionError()
    }

    private fun refusal(block: () -> Unit): String? {
        try {
            block()
        } catch (e: CertificateException) {
            return e.message
        }
        fail("should have been refused")
        throw AssertionError()
    }

    private fun refusedBase() = "http://127.0.0.1:${closedPort()}"

    // ---- rule 1 ---------------------------------------------------------------------------------

    @Test
    fun rule1_onlyTheFirstCertificatesFingerprintIsTrusted() {
        val a = serverCert("a")
        val b = serverCert("b")
        assertEquals(PinResult.Ok, Pin.check(arrayOf(a.certificate), fp(a)))
        assertEquals(PinResult.Ok, Pin.check(arrayOf(a.certificate), fp(a).uppercase()))
        assertEquals(PinResult.Ok, Pin.check(arrayOf(a.certificate, b.certificate), fp(a)))
        assertEquals(PinResult.Wrong, Pin.check(arrayOf(b.certificate), fp(a)))
        // The pinned certificate second in the chain is no help.
        assertEquals(PinResult.Wrong, Pin.check(arrayOf(b.certificate, a.certificate), fp(a)))
        assertEquals(
            "pinned certificate: Wrong",
            refusal { Pin.trustManager(fp(a)).checkServerTrusted(arrayOf(b.certificate, a.certificate), "EC") },
        )
    }

    @Test
    fun rule1_blankOrMalformedPinMatchesNothing() {
        val a = serverCert()
        val good = fp(a)
        val bad = listOf(
            "", "   ", good.dropLast(1), good + "0", " $good", "$good ", "g" + good.drop(1),
            good.chunked(2).joinToString(":"), "sha256/" + Base64.getEncoder().encodeToString(ByteArray(32)),
        )
        for (pin in bad) {
            assertEquals(pin, PinResult.Wrong, Pin.check(arrayOf(a.certificate), pin))
            assertEquals("pinned certificate: Wrong", refusal { Pin.trustManager(pin).checkServerTrusted(arrayOf(a.certificate), "EC") })
        }
    }

    @Test
    fun rule1_overTls_onlyThePinnedServerIsTrusted_noFallback() {
        val a = serverCert("a")
        val b = serverCert("b")
        val sa = TlsServer(a)
        val sb = TlsServer(b)
        try {
            val c = PinnedTls.client(fp(a), null)
            assertEquals(200, get(c, sa.base + "/v1/health"))
            val e = failsWith(c, sb.base + "/v1/health")
            assertEquals(ConnResult.PinWrong, RoutePolicy.classify(e).first)
            assertTrue(sb.requests.isEmpty())
            // A blank pin trusts nobody at all.
            assertEquals(ConnResult.PinWrong, RoutePolicy.classify(failsWith(PinnedTls.client("", null), sa.base + "/v1/health")).first)
        } finally {
            closeAll(sa, sb)
        }
    }

    @Test
    fun rule1_overTls_pinnedCertificateSecondInTheChainIsRefused() {
        val ca = HeldCertificate.Builder().commonName("lantrust-ca").certificateAuthority(0).build()
        val leaf = HeldCertificate.Builder().commonName("leaf").addSubjectAlternativeName("lantrust.invalid").signedBy(ca).build()
        val s = TlsServer(leaf, more = listOf(ca.certificate))
        try {
            val e = failsWith(PinnedTls.client(fp(ca), null), s.base + "/v1/health")
            assertEquals(ConnResult.PinWrong, RoutePolicy.classify(e).first)
            assertTrue(s.requests.isEmpty())
            // The first one pinned: trusted, with no chain building (the CA is trusted nowhere).
            assertEquals(200, get(PinnedTls.client(fp(leaf), null), s.base + "/v1/health"))
        } finally {
            s.close()
        }
    }

    // ---- rule 2 ---------------------------------------------------------------------------------

    @Test
    fun rule2_withinItsDates_bothEndsInclusive() {
        val now = System.currentTimeMillis() / 1000 * 1000
        val c = serverCert(notBefore = now - 3_600_000, notAfter = now + 3_600_000)
        val start = c.certificate.notBefore.time
        val end = c.certificate.notAfter.time
        val pin = fp(c)
        val chain = arrayOf(c.certificate)
        assertEquals(PinResult.Ok, Pin.check(chain, pin, start))
        assertEquals(PinResult.Ok, Pin.check(chain, pin, end))
        assertEquals(PinResult.Expired, Pin.check(chain, pin, start - 1))
        assertEquals(PinResult.Expired, Pin.check(chain, pin, end + 1))
        assertEquals("pinned certificate: Expired", refusal { Pin.trustManager(pin) { end + 1 }.checkServerTrusted(chain, "EC") })
        assertEquals("pinned certificate: Expired", refusal { Pin.trustManager(pin) { start - 1 }.checkServerTrusted(chain, "EC") })
        Pin.trustManager(pin) { start }.checkServerTrusted(chain, "EC")
        // Not the pinned one: Wrong, whatever its dates.
        val old = serverCert(notBefore = now - 7_200_000, notAfter = now - 3_600_000)
        assertEquals(PinResult.Wrong, Pin.check(arrayOf(old.certificate), pin))
        assertEquals(PinResult.Wrong, Pin.check(arrayOf(old.certificate), pin, old.certificate.notBefore.time + 1))
    }

    @Test
    fun rule2_overTls_pinnedButExpiredIsRefusedAndNeverLocal() {
        val now = System.currentTimeMillis() / 1000 * 1000
        val expired = serverCert(notBefore = now - 7_200_000, notAfter = now - 3_600_000)
        val future = serverCert(notBefore = now + 3_600_000, notAfter = now + 7_200_000)
        for (cert in listOf(expired, future)) {
            ConnLog.clear()
            val s = TlsServer(cert)
            val rig = Rig(pairing(refusedBase(), fp(cert), s.port), identity = identity())
            try {
                assertEquals(ConnResult.PinExpired, RoutePolicy.classify(failsWith(PinnedTls.client(fp(cert), null), s.base + "/v1/health")).first)
                val rep = rig.startAndSettle()
                assertEquals(ConnResult.PinExpired, rep.of(RouteKind.Local)!!.result)
                assertNull(rep.winner)
                assertEquals(RouteKind.Remote, rig.router.route.kind)
                assertTrue(s.requests.isEmpty())
                assertTrue(s.clientChains.isEmpty())
            } finally {
                closeAll(rig, s)
            }
        }
    }

    // ---- rule 3 ---------------------------------------------------------------------------------

    @Test
    fun rule3_refusalWordsAreExactAndHoldNothingFromTheCertificate() {
        val a = serverCert()
        val b = serverCert("b")
        val pin = fp(a)
        assertEquals(PinResult.Missing, Pin.check(null, pin))
        assertEquals(PinResult.Missing, Pin.check(arrayOf(), pin))
        val tm = Pin.trustManager(pin)
        val messages = listOf(
            refusal { tm.checkServerTrusted(null, "EC") },
            refusal { tm.checkServerTrusted(arrayOf(), "EC") },
            refusal { tm.checkServerTrusted(arrayOf(b.certificate), "EC") },
            refusal { Pin.trustManager(pin) { 0L }.checkServerTrusted(arrayOf(a.certificate), "EC") },
        )
        assertEquals(
            listOf("pinned certificate: Missing", "pinned certificate: Missing", "pinned certificate: Wrong", "pinned certificate: Expired"),
            messages,
        )
        // The extended forms the platform calls say exactly the same.
        val x = tm as X509ExtendedTrustManager
        assertEquals("pinned certificate: Wrong", refusal { x.checkServerTrusted(arrayOf(b.certificate), "EC", null as java.net.Socket?) })
        assertEquals("pinned certificate: Wrong", refusal { x.checkServerTrusted(arrayOf(b.certificate), "EC", null as javax.net.ssl.SSLEngine?) })
    }

    @Test
    fun rule3_overTls_refusalIsAFailedHandshakeAndNoRequestIsSent() {
        val a = serverCert("a")
        val b = serverCert("b")
        val sb = TlsServer(b)
        try {
            val e = failsWith(PinnedTls.client(fp(a), identity()), sb.base + "/v1/health")
            assertTrue(e is SSLException)
            var cur: Throwable? = e
            var found: CertificateException? = null
            while (cur != null && found == null) {
                if (cur is CertificateException) found = cur
                cur = cur.cause
            }
            assertEquals("pinned certificate: Wrong", found?.message)
            assertFalse(e.toString().contains(fp(a)) || e.toString().contains(fp(b)))
            assertTrue(sb.requests.isEmpty())
            assertEquals(0, sb.server.requestCount)
        } finally {
            sb.close()
        }
    }

    // ---- rule 4 ---------------------------------------------------------------------------------

    @Test
    fun rule4_neverTrustsAClient() {
        val a = serverCert()
        val tm = Pin.trustManager(fp(a)) as X509ExtendedTrustManager
        val chain = arrayOf(a.certificate)
        refusal { tm.checkClientTrusted(chain, "EC") }
        refusal { tm.checkClientTrusted(chain, "EC", null as java.net.Socket?) }
        refusal { tm.checkClientTrusted(chain, "EC", null as javax.net.ssl.SSLEngine?) }
        refusal { tm.checkClientTrusted(null, "EC") }
        assertEquals(0, tm.acceptedIssuers.size)
    }

    // ---- rule 5 ---------------------------------------------------------------------------------

    @Test
    fun rule5_pinnedClientsStayPinned_andNetClientIsNeverChanged() {
        val netFactory = Net.client.sslSocketFactory
        val netVerifier = Net.client.hostnameVerifier
        val netTrust = Net.client.x509TrustManager
        val a = serverCert("a")
        val b = serverCert("b")
        val sa = TlsServer(a)
        val sb = TlsServer(b)
        try {
            val pinned = PinnedTls.client(fp(a), identity())
            // Its certificate names lantrust.invalid; reached at 127.0.0.1 through the pin alone.
            assertEquals(200, get(pinned, sa.base + "/v1/health"))
            assertNotSame(netVerifier, pinned.hostnameVerifier)
            // The app's own client is untouched and still checks certificates the ordinary way.
            assertSame(netFactory, Net.client.sslSocketFactory)
            assertSame(netVerifier, Net.client.hostnameVerifier)
            assertSame(netTrust, Net.client.x509TrustManager)
            assertTrue(failsWith(Net.client, sa.base + "/v1/health") is SSLException)
            // Derived clients keep the very same socket factory and trust manager, and stay pinned.
            val sweep = PinnedTls.sweep(pinned)
            val uploads = NetRoute("https://127.0.0.1:${sa.port}", RouteKind.Local, pinned, fp(a)).uploads
            for (c in listOf(sweep, uploads)) {
                assertSame(pinned.sslSocketFactory, c.sslSocketFactory)
                assertSame(pinned.x509TrustManager, c.x509TrustManager)
                assertSame(pinned.hostnameVerifier, c.hostnameVerifier)
                assertEquals(200, get(c, sa.base + "/v1/health"))
                assertEquals(ConnResult.PinWrong, RoutePolicy.classify(failsWith(c, sb.base + "/v1/health")).first)
            }
            assertTrue(sb.requests.isEmpty())
            // A sweep is only ever made from a pinned client.
            for (other in listOf(Net.client, OkHttpClient(), pinned.newBuilder().sslSocketFactory(netFactory, netTrust!!).build())) {
                try {
                    PinnedTls.sweep(other)
                    fail("sweep of an unpinned client")
                } catch (e: IllegalArgumentException) {
                    // refused
                }
            }
        } finally {
            closeAll(sa, sb)
        }
    }

    // ---- rule 6 ---------------------------------------------------------------------------------

    @Test
    fun rule6_theDeviceCertificateGoesOnlyToThePinnedServer() {
        val a = serverCert("a")
        val b = serverCert("b")
        val id = identity()
        val sa = TlsServer(a, auth = ClientAuth.Want)
        val sb = TlsServer(b, auth = ClientAuth.Want)
        try {
            val pinned = PinnedTls.client(fp(a), id)
            assertEquals(200, get(pinned, sa.base + "/v1/health"))
            assertTrue(sa.clientChains.isNotEmpty())
            assertTrue(sa.clientChains.all { it == id.chain.toList() })
            assertTrue(sa.requests.isNotEmpty())
            assertTrue(sa.requests.all { it.handshake!!.peerCertificates == id.chain.toList() })
            // Another certificate: the handshake fails before the device certificate would be sent.
            failsWith(pinned, sb.base + "/v1/health")
            assertTrue(sb.connections.get() >= 1)
            assertTrue(sb.clientChains.isEmpty())
            assertTrue(sb.requests.isEmpty())
        } finally {
            closeAll(sa, sb)
        }
    }

    @Test
    fun rule6_noIdentityPresentsNothing_andARequiringServerIsNoAnswer() {
        val a = serverCert("a")
        val want = TlsServer(a, auth = ClientAuth.Want)
        val need = TlsServer(a, auth = ClientAuth.Need)
        try {
            val bare = PinnedTls.client(fp(a), null)
            assertEquals(200, get(bare, want.base + "/v1/health"))
            assertTrue(want.clientChains.isEmpty())
            assertTrue(want.requests.isNotEmpty())
            assertTrue(want.requests.all { it.handshake!!.peerCertificates.isEmpty() })
            failsWith(bare, need.base + "/v1/health")
            assertTrue(need.requests.isEmpty())
            // Through the router: no identity, a server that requires one, no Local.
            val rig = Rig(pairing(refusedBase(), fp(a), need.port), identity = null)
            try {
                val rep = rig.startAndSettle()
                assertNull(rep.winner)
                assertTrue(rep.of(RouteKind.Local)!!.result.failed)
                assertEquals(RouteKind.Remote, rig.router.route.kind)
            } finally {
                rig.close()
            }
        } finally {
            closeAll(want, need)
        }
    }

    @Test
    fun rule6_theRouterHandsTheIdentityOnlyToThePinnedRoute() {
        val a = serverCert("a")
        val id = identity()
        val sa = TlsServer(a, auth = ClientAuth.Want)
        val rig = Rig(pairing(refusedBase(), fp(a), sa.port), identity = id)
        try {
            rig.start()
            val r = rig.nextRoute()
            assertEquals(RouteKind.Local, r.kind)
            assertSame(id, r.identity)
            assertTrue(sa.clientChains.all { it == id.chain.toList() })
            assertTrue(sa.clientChains.isNotEmpty())
            assertNull(NetRoute.remote(rig.pairing.baseUrl).identity)
        } finally {
            closeAll(rig, sa)
        }
    }

    // ---- rule 7 ---------------------------------------------------------------------------------

    @Test
    fun rule7_probesCarryNoCredentials() {
        val a = serverCert()
        val base = PlainServer()
        val baseAsked = CountDownLatch(1)
        base.respond = { baseAsked.countDown(); LanTrustKit.ok() }
        // The listener answers only once the base URL has been asked too, so both are probed.
        val local = TlsServer(a, respond = { baseAsked.await(20, TimeUnit.SECONDS); LanTrustKit.ok() })
        val rig = Rig(pairing(base.base, fp(a), local.port), identity = identity())
        try {
            rig.start()
            waitFor("Local") { rig.router.kind == RouteKind.Local }
            val all = local.requests + base.requests
            assertTrue(local.requests.isNotEmpty() && base.requests.isNotEmpty())
            for (r in all) {
                assertEquals("GET", r.method)
                assertEquals("/api/health", r.path)
                assertEquals("2", r.getHeader("Protocol"))
                assertNull(r.getHeader("Authorization"))
                assertNull(r.getHeader("Cookie"))
                assertFalse(r.requestLine.contains(TOKEN))
                assertFalse(r.headers.toString().contains(TOKEN))
                assertEquals(0L, r.bodySize)
            }
        } finally {
            baseAsked.countDown()
            closeAll(rig, local, base)
        }
    }

    // ---- rule 8 ---------------------------------------------------------------------------------

    @Test
    fun rule8_nothingGoesOutBeforeThePin() {
        val a = serverCert("a")
        val b = serverCert("b")
        val sb = TlsServer(b)
        try {
            failsWith(PinnedTls.client(fp(a), identity()), sb.base + "/v1/things", auth = "Bearer $TOKEN")
            assertTrue(sb.connections.get() >= 1)
            assertTrue(sb.requests.isEmpty())
            assertEquals(0, sb.server.requestCount)
            // A whole round against it: no request either.
            val rig = Rig(pairing(refusedBase(), fp(a), sb.port), identity = identity())
            try {
                val rep = rig.startAndSettle()
                assertEquals(ConnResult.PinWrong, rep.of(RouteKind.Local)!!.result)
                assertEquals(0, sb.server.requestCount)
                assertTrue(sb.clientChains.isEmpty())
            } finally {
                rig.close()
            }
        } finally {
            sb.close()
        }
    }

    // ---- rule 9 ---------------------------------------------------------------------------------

    @Test
    fun rule9_aPinnedClientNeverFollowsARedirectToHttp_norSpeaksHttp() {
        val a = serverCert()
        val plain = PlainServer()
        val s = TlsServer(a, respond = { MockResponse().setResponseCode(302).setHeader("Location", plain.base + "/caught") })
        try {
            val c = PinnedTls.client(fp(a), identity())
            assertEquals(302, get(c, s.base + "/v1/health"))
            assertTrue(plain.requests.isEmpty())
            assertTrue(failsWith(c, plain.base + "/v1/health") is UnknownServiceException)
            assertTrue(plain.requests.isEmpty())
            // The rules file never makes an http listener base.
            assertTrue(RoutePolicy.baseOf("127.0.0.1", 1).startsWith("https://"))
        } finally {
            closeAll(s, plain)
        }
    }

    @Test
    fun rule9_aPlainHttpLocalAddressNeverMakesLocal_andTheBaseUrlIsUsedExactlyAsStored() {
        val local = PlainServer() // plain http where the listener should be
        val base = PlainServer()
        val stored = base.base + "/lantrust/base/"
        // Near: the round waits for Local's verdict before settling on the base URL.
        val rig = Rig(pairing(stored, fp(serverCert()), local.port), net = FakeNet(subnets = listOf("127.0.0.9" to 8)), identity = identity())
        try {
            val rep = rig.startAndSettle()
            assertEquals(RouteKind.Remote, rep.winner) // a 2xx from the base URL alone: never Local
            assertTrue(rep.of(RouteKind.Local)!!.result.failed)
            assertEquals("127.0.0.1:${local.port}", rep.of(RouteKind.Local)!!.target)
            val r = rig.router.route
            assertEquals(RouteKind.Remote, r.kind)
            assertEquals(stored, r.base)
            assertSame(Net.client, r.client)
            assertNull(r.fingerprint)
            // More than one round may run (the ticker looks again at once when near): count none of them, check
            // every probe of the base URL instead.
            rig.waitIdle()
            assertTrue(base.requests.isNotEmpty())
            for (q in base.requests) {
                assertEquals("/lantrust/base/api/health", q.path)
                assertEquals("2", q.getHeader("Protocol"))
                assertNull(q.getHeader("Authorization"))
            }
            assertTrue(local.requests.none { it.path == "/api/health" || it.path == "/v1/health" })
        } finally {
            closeAll(rig, local, base)
        }
    }

    // ---- rule 10 --------------------------------------------------------------------------------

    @Test
    fun rule10_aPinnedServerOnAPortNobodyNamedIsNeverContacted() {
        val a = serverCert()
        val named = TlsServer(a)
        val unnamed = TlsServer(a) // the very same pinned certificate, on another port
        // The pairing's port is the unnamed one's; the server's own word (lan.port) overrides it.
        val rig = Rig(pairing(refusedBase(), fp(a), unnamed.port, addresses = emptyList()), identity = identity())
        try {
            rig.on { lan = LanInfo(named.port, listOf("127.0.0.1"), fp(a), true) }
            rig.start()
            waitFor("Local") { rig.router.kind == RouteKind.Local }
            assertEquals("https://127.0.0.1:${named.port}", rig.router.route.base)
            rig.on { recheck("again") }
            waitFor("the second decision") { logOfRoute().size >= 2 }
            assertEquals(0, unnamed.connections.get())
            assertTrue(named.requests.isNotEmpty())
        } finally {
            closeAll(rig, named, unnamed)
        }
    }

    private fun logOfRoute() = log().filter { it.kind == ConnKind.Route }

    @Test
    fun rule10_noPinNoHandshake_andNoAddressNoProbe() {
        val a = serverCert()
        val listed = TlsServer(a)
        val counter = LanTrustKit.CountingSocket()
        val noPin = Rig(pairing(refusedBase(), null, listed.port), identity = identity())
        val noAddress = Rig(pairing(refusedBase(), fp(a), counter.port, addresses = emptyList()), identity = identity())
        try {
            val r1 = noPin.startAndSettle()
            assertEquals(ConnResult.Skipped, r1.of(RouteKind.Local)!!.result)
            assertEquals("no certificate pin from the Mac yet", r1.of(RouteKind.Local)!!.why)
            assertEquals(0, listed.connections.get())
            val r2 = noAddress.startAndSettle()
            assertEquals("no local address known", r2.of(RouteKind.Local)!!.why)
            assertEquals(0, counter.accepted.get())
        } finally {
            closeAll(noPin, noAddress, listed, counter)
        }
    }

    // ---- rule 11 --------------------------------------------------------------------------------

    @Test
    fun rule11_theListenerAsBaseUrlIsReachedOnlyAsLocalWithThePin() {
        val a = serverCert()
        val s = TlsServer(a)
        val good = Rig(pairing(s.base, fp(a), s.port), identity = identity())
        try {
            val rep = good.startAndSettle()
            assertEquals(ConnResult.Skipped, rep.of(RouteKind.Remote)!!.result)
            assertEquals("the base URL is the local listener", rep.of(RouteKind.Remote)!!.why)
            assertEquals(RouteKind.Local, rep.winner)
            good.waitIdle()
            // The pinned probes only; never Net.client. Each round makes at most one pinned connection (fewer
            // when one is reused), so a Net.client attempt in any round would push connections past this count.
            assertTrue(s.connections.get() >= 1)
            assertTrue(s.connections.get() <= localProbes())
            assertTrue(s.requests.isNotEmpty())
            assertTrue(s.requests.all { it.handshake!!.peerCertificates.isNotEmpty() })
        } finally {
            closeAll(good, s)
        }
    }

    @Test
    fun rule11_theListenerAsBaseUrlWithAnotherCertificateIsNeverTriedThroughNetClient() {
        val a = serverCert("a")
        val b = serverCert("b")
        val s = TlsServer(b)
        val rig = Rig(pairing(s.base, fp(a), s.port), identity = identity())
        try {
            val rep = rig.startAndSettle()
            assertEquals(ConnResult.Skipped, rep.of(RouteKind.Remote)!!.result)
            assertEquals(ConnResult.PinWrong, rep.of(RouteKind.Local)!!.result)
            assertNull(rep.winner)
            rig.waitIdle()
            assertTrue(s.connections.get() >= 1)
            assertTrue(s.connections.get() <= localProbes()) // only the pinned probes, each refused
            assertTrue(s.requests.isEmpty())
        } finally {
            closeAll(rig, s)
        }
    }

    /** How many probes of a named local address the rounds logged (one per pinned connection attempt). */
    private fun localProbes() =
        log().count { it.kind == ConnKind.Probe && it.route == RouteKind.Local && it.result != ConnResult.Skipped && it.target != null }

    // ---- rule 12 --------------------------------------------------------------------------------

    @Test
    fun rule12_anErrorStatusFromThePinnedListenerIsNoAnswer() {
        val a = serverCert()
        for (status in listOf(401, 500)) {
            ConnLog.clear()
            val s = TlsServer(a, respond = { MockResponse().setResponseCode(status) })
            val base = PlainServer()
            val rig = Rig(pairing(base.base, fp(a), s.port), net = FakeNet(subnets = listOf("127.0.0.9" to 8)), identity = identity())
            try {
                rig.start()
                waitFor("both tries") { rig.router.report?.tries?.size == 2 }
                val rep = rig.router.report!!
                assertEquals(ConnResult.Http, rep.of(RouteKind.Local)!!.result)
                assertEquals("HTTP $status", rep.of(RouteKind.Local)!!.why)
                assertEquals(RouteKind.Remote, rep.winner)
                assertEquals(RouteKind.Remote, rig.router.kind)
            } finally {
                closeAll(rig, s, base)
            }
        }
    }

    @Test
    fun rule12_silenceIsNoAnswer() {
        val a = serverCert()
        val s = TlsServer(a, respond = { MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) })
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
        try {
            val rep = rig.startAndSettle() // takes the probe's 4 s
            val t = rep.of(RouteKind.Local)!!
            assertEquals(ConnResult.Timeout, t.result)
            assertEquals("no answer in 4s", t.why)
            assertEquals(4000L, t.ms)
            assertNull(rep.winner)
            assertEquals(RouteKind.Remote, rig.router.kind)
        } finally {
            closeAll(rig, s)
        }
    }

    @Test
    fun rule12_aRoundThatThrowsChangesNoRoute() {
        val a = serverCert()
        val s = TlsServer(a)
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
        try {
            rig.start()
            val local = rig.nextRoute()
            assertEquals(RouteKind.Local, local.kind)
            rig.net.broken = true
            rig.clock.now.addAndGet(RoutePolicy.FRESH_MS + 1)
            val rep = rig.prepare("broken")
            assertNull(rep.winner)
            assertEquals(NetKind.None, rep.net)
            assertFalse(rep.near)
            assertTrue(rep.tries.isEmpty())
            assertSame(local, rig.router.route)
            assertTrue(log().any { it.kind == ConnKind.Route && it.result == ConnResult.Failed && it.text == "the round stopped: IllegalStateException" })
            assertTrue(rig.published.isEmpty())
        } finally {
            closeAll(rig, s)
        }
    }

    @Test
    fun rule12_afterCloseNothingMoves() {
        val a = serverCert()
        val s = TlsServer(a)
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
        try {
            rig.start()
            val local = rig.nextRoute()
            assertSame(rig.router.route, ActiveRoutes.route(rig.pairing.baseUrl))
            rig.on { close() }
            assertTrue(rig.net.stopped.get())
            assertNotSame(local, ActiveRoutes.route(rig.pairing.baseUrl))
            assertEquals(RouteKind.Remote, ActiveRoutes.route(rig.pairing.baseUrl).kind)
            val before = log().size
            val requests = s.requests.size
            rig.on {
                recheck("after close")
                lan = LanInfo(s.port, listOf("127.0.0.1"), fp(serverCert("b")), false)
                failed(RouteKind.Local)
                hold(RouteKind.Local, 10_000, "held")
                identityChanged()
            }
            rig.net.report?.invoke("network changed after close")
            try {
                rig.prepare("after close")
                fail("prepare after close")
            } catch (e: CancellationException) {
                // as it should
            }
            rig.on { } // let anything queued on the main thread run
            assertSame(local, rig.router.route)
            assertTrue(rig.published.isEmpty())
            assertEquals(before, log().size)
            assertEquals(requests, s.requests.size)
        } finally {
            closeAll(rig, s)
        }
    }

    @Test
    fun rule12_closeWhilePrepareWaitsThrowsCancellation() {
        val a = serverCert()
        val gate = CountDownLatch(1)
        val s = TlsServer(a, respond = { gate.await(20, TimeUnit.SECONDS); LanTrustKit.ok() })
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
        val outcome = AtomicReference<Any?>()
        try {
            rig.start()
            val t = Thread {
                outcome.set(
                    try {
                        runBlocking { withTimeout(30_000) { rig.router.prepare("waiting") } }
                    } catch (e: Throwable) {
                        e
                    },
                )
            }
            t.start()
            waitFor("the probe to reach the listener") { s.requests.isNotEmpty() }
            rig.on { close() }
            t.join(30_000)
            assertTrue(outcome.get().toString(), outcome.get() is CancellationException)
            assertEquals(RouteKind.Remote, rig.router.kind)
            assertTrue(rig.published.isEmpty())
        } finally {
            gate.countDown()
            closeAll(rig, s)
        }
    }

    // ---- rule 13 --------------------------------------------------------------------------------

    @Test
    fun rule13_thePinFollowsTheServersOwnWord() {
        val a = serverCert("a")
        val b = serverCert("b")
        val sa = TlsServer(a)
        // The pairing pinned a, but the server now says b: a is no longer trusted.
        val rig = Rig(pairing(refusedBase(), fp(a), sa.port), identity = identity())
        try {
            rig.on { lan = LanInfo(sa.port, listOf("127.0.0.1"), fp(b), false) }
            rig.start()
            waitFor("a round on the new pin") { rig.router.report?.of(RouteKind.Local)?.result == ConnResult.PinWrong }
            assertEquals(RouteKind.Remote, rig.router.kind)
            assertTrue(sa.requests.isEmpty())
        } finally {
            closeAll(rig, sa)
        }
    }

    @Test
    fun rule13_aNewPinMeansANewClientAndANewRound() {
        val a = serverCert("a")
        val b = serverCert("b")
        val sa = TlsServer(a)
        val sb = TlsServer(b)
        val rig = Rig(pairing(refusedBase(), fp(a), sa.port), identity = identity())
        try {
            rig.start()
            val first = rig.nextRoute()
            assertEquals(fp(a), first.fingerprint)
            assertPinnedTo(first.client, a.certificate, b.certificate)
            rig.on { lan = LanInfo(sb.port, listOf("127.0.0.1"), fp(b), false) }
            val second = rig.nextRoute()
            assertEquals(RouteKind.Local, second.kind)
            assertEquals(fp(b), second.fingerprint)
            assertNotSame(first.client, second.client)
            assertPinnedTo(second.client, b.certificate, a.certificate)
            assertEquals("https://127.0.0.1:${sb.port}", second.base)
            assertTrue(log().any { it.kind == ConnKind.Network && it.text!!.startsWith("the Mac's local addresses: ") })
        } finally {
            closeAll(rig, sa, sb)
        }
    }

    @Test
    fun rule13_anIdentityChangeOnLocalKeepsThePin_andNeverSwapsInAnotherPin() {
        val a = serverCert("a")
        val b = serverCert("b")
        val sa = TlsServer(a)
        val first = identity("first")
        val second = identity("second")
        val third = identity("third")
        val rig = Rig(pairing(refusedBase(), fp(a), sa.port), identity = first)
        try {
            rig.start()
            val local = rig.nextRoute()
            // Same pin: swapped in place at once, still pinned to a and only to a (rules 6 and 13).
            rig.identity = second
            val swapped = rig.on {
                identityChanged()
                route
            }
            assertEquals(RouteKind.Local, swapped.kind)
            assertEquals(fp(a), swapped.fingerprint)
            assertSame(second, swapped.identity)
            assertNotSame(local.client, swapped.client)
            assertPinnedTo(swapped.client, a.certificate, b.certificate)

            // The server's word names pin b, and before its round decides, the identity changes: the route
            // must not become Local with a client for a pin that never answered. It leaves Local at once.
            rig.identity = third
            val after = rig.on {
                lan = LanInfo(closedPort(), listOf("127.0.0.1"), fp(b), false)
                identityChanged()
                route
            }
            assertEquals(RouteKind.Remote, after.kind)
            assertNull(after.fingerprint)
            assertNull(after.identity)
            assertSame(Net.client, after.client)
            assertTrue(rig.published.isEmpty())
            waitFor("the rounds") { rig.router.report?.of(RouteKind.Local)?.result != ConnResult.Ok }
            assertEquals(RouteKind.Remote, rig.router.kind)
            // The third identity was never shown to anyone.
            assertTrue(sa.clientChains.none { it == third.chain.toList() })
        } finally {
            closeAll(rig, sa)
        }
    }

    @Test
    fun rule13_aClientIsKeptWhileThePinInEffectIsTheSame_andNeverUsedForAnother() {
        val a = serverCert("a")
        val b = serverCert("b")
        val sa = TlsServer(a)
        val rig = Rig(pairing(refusedBase(), fp(a), sa.port), identity = identity())
        try {
            rig.start()
            val local = rig.nextRoute()
            waitFor("the first report") { rig.router.report?.winner == RouteKind.Local }
            // lan from null with the pairing's pin (in upper case: the same pin): the same client, no onRoute.
            val r0 = rig.router.report
            rig.on { lan = LanInfo(sa.port, listOf("127.0.0.1"), fp(a).uppercase(), false) }
            waitFor("its round") { rig.router.report.let { it !== r0 && it?.winner == RouteKind.Local } }
            assertSame(local.client, rig.router.route.client)
            assertEquals(fp(a), rig.router.route.fingerprint)
            assertTrue(rig.published.isEmpty())
            // Another pin: the a-pinned client is never used for it; the same server with a is refused.
            val seen = sa.requests.size
            rig.on { lan = LanInfo(sa.port, listOf("127.0.0.1"), fp(b), false) }
            val after = rig.nextRoute()
            assertEquals(RouteKind.Remote, after.kind)
            assertNull(after.fingerprint)
            assertEquals(ConnResult.PinWrong, rig.router.report!!.of(RouteKind.Local)!!.result)
            assertEquals(seen, sa.requests.size)
        } finally {
            closeAll(rig, sa)
        }
    }

    private fun assertPinnedTo(c: OkHttpClient, yes: X509Certificate, no: X509Certificate) {
        c.x509TrustManager!!.checkServerTrusted(arrayOf(yes), "EC")
        assertEquals("pinned certificate: Wrong", refusal { c.x509TrustManager!!.checkServerTrusted(arrayOf(no), "EC") })
    }

    // ---- rule 14 --------------------------------------------------------------------------------

    @Test
    fun rule14_aWebPageGetsTheIdentityOnlyOnTheListener() {
        val a = serverCert()
        val s = TlsServer(a)
        val id = identity()
        val paired = "https://127.0.0.1:${closedPort()}/"
        val rig = Rig(pairing(paired, fp(a), s.port), identity = id)
        val remoteOnly = Rig(pairing("https://127.0.0.1:${closedPort()}", fp(a), closedPort()))
        try {
            ActiveRoutes.register(remoteOnly.pairing.baseUrl, remoteOnly.router)
            rig.start()
            waitFor("Local") { rig.router.kind == RouteKind.Local }
            val got = ActiveRoutes.listenerFor("${s.base}/p/AbC/index.html?x=1#top")
            assertNotNull(got)
            assertEquals(s.base, got!!.first.listenerBase)
            assertEquals(paired.trimEnd('/'), got.first.pairedBase)
            assertEquals(fp(a), got.first.pinSha256)
            assertSame(id, got.second)
            for (other in listOf(
                "http://127.0.0.1:${s.port}/p/x", // another scheme
                "wss://127.0.0.1:${s.port}/p/x",
                "https://127.0.0.1:${s.port + 1}/p/x", // another port
                "https://127.0.0.1/p/x",
                "https://[::1]:${s.port}/p/x", // another host
                paired, // the remote base URL
                remoteOnly.pairing.baseUrl,
                "not a url at all",
                "",
            )) {
                assertNull(other, ActiveRoutes.listenerFor(other))
            }
        } finally {
            closeAll(rig, remoteOnly, s)
        }
    }

    // ---- rule 15 --------------------------------------------------------------------------------

    @Test
    fun rule15_nothingSecretInTheLogOrTheReport() {
        val a = serverCert("lantrust-secret-cn")
        val b = serverCert("other")
        val sa = TlsServer(a)
        val sb = TlsServer(b)
        val base = PlainServer()
        val stored = base.base + "/SECRETPATH-91/?q=SECRETQUERY-42#frag"
        val rig = Rig(pairing(stored, fp(a), sa.port), identity = identity())
        val reports = ArrayList<RouteReport>()
        try {
            rig.start()
            waitFor("Local") { rig.router.kind == RouteKind.Local }
            reports += rig.router.report!!
            rig.on { failed(RouteKind.Local) }
            rig.on { failed(RouteKind.Remote) }
            rig.on { failed(RouteKind.Remote) }
            rig.on { hold(RouteKind.Local, 30_000, "the Mac doesn't know this device yet") }
            rig.on { lan = LanInfo(sb.port, listOf("127.0.0.1"), fp(a), true) } // wrong certificate there
            waitFor("the wrong-pin round") { rig.router.report?.of(RouteKind.Local)?.result == ConnResult.PinWrong }
            reports += rig.router.report!!
            rig.on { lan = null }
            rig.on { identityChanged() }
            rig.clock.now.addAndGet(60_000)
            reports += rig.prepare("again")
        } finally {
            closeAll(rig, sa, sb, base)
        }
        val secrets = listOf(
            TOKEN, fp(a), fp(a).uppercase(), fp(b), "SECRETPATH", "SECRETQUERY", "frag", "lantrust-secret-cn",
            "BEGIN", Base64.getEncoder().encodeToString(a.certificate.encoded).take(40), "/api/health", "/v1/health", "https://", "http://",
        )
        val hostPort = Regex("""^(\[[0-9a-fA-F:.]+]|[^\s/?#@\[\]]+):\d+$""")
        val entries = ConnLog.entries()
        assertTrue(entries.size > 10)
        for (e in entries) {
            e.target?.let { assertTrue(it, hostPort.matches(it)) }
            for (s in secrets) {
                assertFalse("${e.text} holds $s", e.text?.contains(s) == true)
                assertFalse("${e.target} holds $s", e.target?.contains(s) == true)
            }
        }
        for (r in reports) {
            for (t in r.tries) {
                t.target?.let { assertTrue(it, hostPort.matches(it)) }
                for (s in secrets) assertFalse(t.why?.contains(s) == true)
            }
        }
        assertFalse(rig.router.route.toString().contains(fp(a)))
    }

    // ---- rule 16 --------------------------------------------------------------------------------

    @Test
    fun rule16_oneServersRouteIsItsOwn() {
        val p1 = pairing("https://127.0.0.1:1001", null, 1)
        val p2 = pairing("https://127.0.0.1:1002", null, 1)
        val r1 = Rig(p1)
        val r2 = Rig(p2)
        val r3 = Rig(p1)
        try {
            ActiveRoutes.register("https://127.0.0.1:1001/", r1.router)
            ActiveRoutes.register("https://127.0.0.1:1002", r2.router)
            assertSame(r1.router.route, ActiveRoutes.route("https://127.0.0.1:1001"))
            assertSame(r1.router.route, ActiveRoutes.route("https://127.0.0.1:1001/"))
            assertSame(r2.router.route, ActiveRoutes.route("https://127.0.0.1:1002"))
            val unknown = ActiveRoutes.route("https://127.0.0.1:1003")
            assertEquals("https://127.0.0.1:1003", unknown.base)
            assertEquals(RouteKind.Remote, unknown.kind)
            assertSame(Net.client, unknown.client)
            // Unregistering by another router changes nothing.
            ActiveRoutes.unregister("https://127.0.0.1:1001", r2.router)
            assertSame(r1.router.route, ActiveRoutes.route("https://127.0.0.1:1001"))
            // A replacement serves from then on; the replaced one can't remove it.
            ActiveRoutes.register("https://127.0.0.1:1001", r3.router)
            ActiveRoutes.unregister("https://127.0.0.1:1001", r1.router)
            assertSame(r3.router.route, ActiveRoutes.route("https://127.0.0.1:1001"))
            ActiveRoutes.unregister("https://127.0.0.1:1001/", r3.router)
            assertNotSame(r3.router.route, ActiveRoutes.route("https://127.0.0.1:1001"))
            assertSame(r2.router.route, ActiveRoutes.route("https://127.0.0.1:1002"))
        } finally {
            ActiveRoutes.unregister("https://127.0.0.1:1002", r2.router)
            closeAll(r1, r2, r3)
        }
    }

    @Test
    fun rule16_aLocalRouteIsNeverAnotherServersRoute() {
        val a = serverCert()
        val s = TlsServer(a)
        val rig = Rig(pairing(refusedBase(), fp(a), s.port), identity = identity())
        val other = "http://127.0.0.1:${closedPort()}"
        try {
            rig.start()
            waitFor("Local") { rig.router.kind == RouteKind.Local }
            assertEquals(RouteKind.Local, ActiveRoutes.route(rig.pairing.baseUrl).kind)
            val r = ActiveRoutes.route(other)
            assertEquals(RouteKind.Remote, r.kind)
            assertEquals(other, r.base)
            assertSame(Net.client, r.client)
        } finally {
            closeAll(rig, s)
        }
    }
}
