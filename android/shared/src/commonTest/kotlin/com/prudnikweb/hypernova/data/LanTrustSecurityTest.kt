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
    fun clearLog() = DialLog.clear()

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
        assertEquals(AnchorResult.Fine, Anchor.test(arrayOf(a.certificate), fp(a)))
        assertEquals(AnchorResult.Fine, Anchor.test(arrayOf(a.certificate), fp(a).uppercase()))
        assertEquals(AnchorResult.Fine, Anchor.test(arrayOf(a.certificate, b.certificate), fp(a)))
        assertEquals(AnchorResult.Mismatch, Anchor.test(arrayOf(b.certificate), fp(a)))
        // The pinned certificate second in the chain is no help.
        assertEquals(AnchorResult.Mismatch, Anchor.test(arrayOf(b.certificate, a.certificate), fp(a)))
        assertEquals(
            "pinned certificate: Wrong",
            refusal { Anchor.trustCheck(fp(a)).checkServerTrusted(arrayOf(b.certificate, a.certificate), "EC") },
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
            assertEquals(pin, AnchorResult.Mismatch, Anchor.test(arrayOf(a.certificate), pin))
            assertEquals("pinned certificate: Wrong", refusal { Anchor.trustCheck(pin).checkServerTrusted(arrayOf(a.certificate), "EC") })
        }
    }

    @Test
    fun rule1_overTls_onlyThePinnedServerIsTrusted_noFallback() {
        val a = serverCert("a")
        val b = serverCert("b")
        val sa = TlsServer(a)
        val sb = TlsServer(b)
        try {
            val c = AnchoredTls.http(fp(a), null)
            assertEquals(200, get(c, sa.base + "/v1/health"))
            val e = failsWith(c, sb.base + "/v1/health")
            assertEquals(DialResult.AnchorWrong, LaneRules.sortOut(e).first)
            assertTrue(sb.requests.isEmpty())
            // A blank pin trusts nobody at all.
            assertEquals(DialResult.AnchorWrong, LaneRules.sortOut(failsWith(AnchoredTls.http("", null), sa.base + "/v1/health")).first)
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
            val e = failsWith(AnchoredTls.http(fp(ca), null), s.base + "/v1/health")
            assertEquals(DialResult.AnchorWrong, LaneRules.sortOut(e).first)
            assertTrue(s.requests.isEmpty())
            // The first one pinned: trusted, with no chain building (the CA is trusted nowhere).
            assertEquals(200, get(AnchoredTls.http(fp(leaf), null), s.base + "/v1/health"))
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
        assertEquals(AnchorResult.Fine, Anchor.test(chain, pin, start))
        assertEquals(AnchorResult.Fine, Anchor.test(chain, pin, end))
        assertEquals(AnchorResult.Stale, Anchor.test(chain, pin, start - 1))
        assertEquals(AnchorResult.Stale, Anchor.test(chain, pin, end + 1))
        assertEquals("pinned certificate: Expired", refusal { Anchor.trustCheck(pin) { end + 1 }.checkServerTrusted(chain, "EC") })
        assertEquals("pinned certificate: Expired", refusal { Anchor.trustCheck(pin) { start - 1 }.checkServerTrusted(chain, "EC") })
        Anchor.trustCheck(pin) { start }.checkServerTrusted(chain, "EC")
        // Not the pinned one: Wrong, whatever its dates.
        val old = serverCert(notBefore = now - 7_200_000, notAfter = now - 3_600_000)
        assertEquals(AnchorResult.Mismatch, Anchor.test(arrayOf(old.certificate), pin))
        assertEquals(AnchorResult.Mismatch, Anchor.test(arrayOf(old.certificate), pin, old.certificate.notBefore.time + 1))
    }

    @Test
    fun rule2_overTls_pinnedButExpiredIsRefusedAndNeverLocal() {
        val now = System.currentTimeMillis() / 1000 * 1000
        val expired = serverCert(notBefore = now - 7_200_000, notAfter = now - 3_600_000)
        val future = serverCert(notBefore = now + 3_600_000, notAfter = now + 7_200_000)
        for (cert in listOf(expired, future)) {
            DialLog.clear()
            val s = TlsServer(cert)
            val rig = Rig(pairing(refusedBase(), fp(cert), s.port), identity = identity())
            try {
                assertEquals(DialResult.AnchorStale, LaneRules.sortOut(failsWith(AnchoredTls.http(fp(cert), null), s.base + "/v1/health")).first)
                val rep = rig.startAndSettle()
                assertEquals(DialResult.AnchorStale, rep.forLane(LaneKind.Near)!!.outcome)
                assertNull(rep.pick)
                assertEquals(LaneKind.Far, rig.router.lane.category)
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
        assertEquals(AnchorResult.Absent, Anchor.test(null, pin))
        assertEquals(AnchorResult.Absent, Anchor.test(arrayOf(), pin))
        val tm = Anchor.trustCheck(pin)
        val messages = listOf(
            refusal { tm.checkServerTrusted(null, "EC") },
            refusal { tm.checkServerTrusted(arrayOf(), "EC") },
            refusal { tm.checkServerTrusted(arrayOf(b.certificate), "EC") },
            refusal { Anchor.trustCheck(pin) { 0L }.checkServerTrusted(arrayOf(a.certificate), "EC") },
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
            val e = failsWith(AnchoredTls.http(fp(a), identity()), sb.base + "/v1/health")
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
        val tm = Anchor.trustCheck(fp(a)) as X509ExtendedTrustManager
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
        val netFactory = Http.plain.sslSocketFactory
        val netVerifier = Http.plain.hostnameVerifier
        val netTrust = Http.plain.x509TrustManager
        val a = serverCert("a")
        val b = serverCert("b")
        val sa = TlsServer(a)
        val sb = TlsServer(b)
        try {
            val pinned = AnchoredTls.http(fp(a), identity())
            // Its certificate names lantrust.invalid; reached at 127.0.0.1 through the pin alone.
            assertEquals(200, get(pinned, sa.base + "/v1/health"))
            assertNotSame(netVerifier, pinned.hostnameVerifier)
            // The app's own client is untouched and still checks certificates the ordinary way.
            assertSame(netFactory, Http.plain.sslSocketFactory)
            assertSame(netVerifier, Http.plain.hostnameVerifier)
            assertSame(netTrust, Http.plain.x509TrustManager)
            assertTrue(failsWith(Http.plain, sa.base + "/v1/health") is SSLException)
            // Derived clients keep the very same socket factory and trust manager, and stay pinned.
            val sweep = AnchoredTls.scanner(pinned)
            val uploads = HttpLane("https://127.0.0.1:${sa.port}", LaneKind.Near, pinned, fp(a)).transfers
            for (c in listOf(sweep, uploads)) {
                assertSame(pinned.sslSocketFactory, c.sslSocketFactory)
                assertSame(pinned.x509TrustManager, c.x509TrustManager)
                assertSame(pinned.hostnameVerifier, c.hostnameVerifier)
                assertEquals(200, get(c, sa.base + "/v1/health"))
                assertEquals(DialResult.AnchorWrong, LaneRules.sortOut(failsWith(c, sb.base + "/v1/health")).first)
            }
            assertTrue(sb.requests.isEmpty())
            // A sweep is only ever made from a pinned client.
            for (other in listOf(Http.plain, OkHttpClient(), pinned.newBuilder().sslSocketFactory(netFactory, netTrust!!).build())) {
                try {
                    AnchoredTls.scanner(other)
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
            val pinned = AnchoredTls.http(fp(a), id)
            assertEquals(200, get(pinned, sa.base + "/v1/health"))
            assertTrue(sa.clientChains.isNotEmpty())
            assertTrue(sa.clientChains.all { it == id.certificates.toList() })
            assertTrue(sa.requests.isNotEmpty())
            assertTrue(sa.requests.all { it.handshake!!.peerCertificates == id.certificates.toList() })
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
            val bare = AnchoredTls.http(fp(a), null)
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
                assertNull(rep.pick)
                assertTrue(rep.forLane(LaneKind.Near)!!.outcome.broke)
                assertEquals(LaneKind.Far, rig.router.lane.category)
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
            assertEquals(LaneKind.Near, r.category)
            assertSame(id, r.keys)
            assertTrue(sa.clientChains.all { it == id.certificates.toList() })
            assertTrue(sa.clientChains.isNotEmpty())
            assertNull(HttpLane.far(rig.pairing.address).keys)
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
            waitFor("Local") { rig.router.category == LaneKind.Near }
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
            failsWith(AnchoredTls.http(fp(a), identity()), sb.base + "/v1/things", auth = "Bearer $TOKEN")
            assertTrue(sb.connections.get() >= 1)
            assertTrue(sb.requests.isEmpty())
            assertEquals(0, sb.server.requestCount)
            // A whole round against it: no request either.
            val rig = Rig(pairing(refusedBase(), fp(a), sb.port), identity = identity())
            try {
                val rep = rig.startAndSettle()
                assertEquals(DialResult.AnchorWrong, rep.forLane(LaneKind.Near)!!.outcome)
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
            val c = AnchoredTls.http(fp(a), identity())
            assertEquals(302, get(c, s.base + "/v1/health"))
            assertTrue(plain.requests.isEmpty())
            assertTrue(failsWith(c, plain.base + "/v1/health") is UnknownServiceException)
            assertTrue(plain.requests.isEmpty())
            // The rules file never makes an http listener base.
            assertTrue(LaneRules.urlFor("127.0.0.1", 1).startsWith("https://"))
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
            assertEquals(LaneKind.Far, rep.pick) // a 2xx from the base URL alone: never Local
            assertTrue(rep.forLane(LaneKind.Near)!!.outcome.broke)
            assertEquals("127.0.0.1:${local.port}", rep.forLane(LaneKind.Near)!!.aim)
            val r = rig.router.lane
            assertEquals(LaneKind.Far, r.category)
            assertEquals(stored, r.root)
            assertSame(Http.plain, r.http)
            assertNull(r.certHash)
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
            rig.on { localNet = LocalNetFacts(named.port, listOf("127.0.0.1"), fp(a), true) }
            rig.start()
            waitFor("Local") { rig.router.category == LaneKind.Near }
            assertEquals("https://127.0.0.1:${named.port}", rig.router.lane.root)
            rig.on { retest("again") }
            waitFor("the second decision") { logOfRoute().size >= 2 }
            assertEquals(0, unnamed.connections.get())
            assertTrue(named.requests.isNotEmpty())
        } finally {
            closeAll(rig, named, unnamed)
        }
    }

    private fun logOfRoute() = log().filter { it.category == DialKind.Lane }

    @Test
    fun rule10_noPinNoHandshake_andNoAddressNoProbe() {
        val a = serverCert()
        val listed = TlsServer(a)
        val counter = LanTrustKit.CountingSocket()
        val noPin = Rig(pairing(refusedBase(), null, listed.port), identity = identity())
        val noAddress = Rig(pairing(refusedBase(), fp(a), counter.port, addresses = emptyList()), identity = identity())
        try {
            val r1 = noPin.startAndSettle()
            assertEquals(DialResult.Passed, r1.forLane(LaneKind.Near)!!.outcome)
            assertEquals("no certificate pin from the Mac yet", r1.forLane(LaneKind.Near)!!.because)
            assertEquals(0, listed.connections.get())
            val r2 = noAddress.startAndSettle()
            assertEquals("no local address known", r2.forLane(LaneKind.Near)!!.because)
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
            assertEquals(DialResult.Passed, rep.forLane(LaneKind.Far)!!.outcome)
            assertEquals("the base URL is the local listener", rep.forLane(LaneKind.Far)!!.because)
            assertEquals(LaneKind.Near, rep.pick)
            good.waitIdle()
            // The pinned probes only; never Http.plain. Each round makes at most one pinned connection (fewer
            // when one is reused), so a Http.plain attempt in any round would push connections past this count.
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
            assertEquals(DialResult.Passed, rep.forLane(LaneKind.Far)!!.outcome)
            assertEquals(DialResult.AnchorWrong, rep.forLane(LaneKind.Near)!!.outcome)
            assertNull(rep.pick)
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
        log().count { it.category == DialKind.Ping && it.lane == LaneKind.Near && it.outcome != DialResult.Passed && it.aim != null }

    // ---- rule 12 --------------------------------------------------------------------------------

    @Test
    fun rule12_anErrorStatusFromThePinnedListenerIsNoAnswer() {
        val a = serverCert()
        for (status in listOf(401, 500)) {
            DialLog.clear()
            val s = TlsServer(a, respond = { MockResponse().setResponseCode(status) })
            val base = PlainServer()
            val rig = Rig(pairing(base.base, fp(a), s.port), net = FakeNet(subnets = listOf("127.0.0.9" to 8)), identity = identity())
            try {
                rig.start()
                waitFor("both tries") { rig.router.findings?.attempts?.size == 2 }
                val rep = rig.router.findings!!
                assertEquals(DialResult.BadHttp, rep.forLane(LaneKind.Near)!!.outcome)
                assertEquals("HTTP $status", rep.forLane(LaneKind.Near)!!.because)
                assertEquals(LaneKind.Far, rep.pick)
                assertEquals(LaneKind.Far, rig.router.category)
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
            val t = rep.forLane(LaneKind.Near)!!
            assertEquals(DialResult.TooSlow, t.outcome)
            assertEquals("no answer in 4s", t.because)
            assertEquals(4000L, t.timeSpent)
            assertNull(rep.pick)
            assertEquals(LaneKind.Far, rig.router.category)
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
            assertEquals(LaneKind.Near, local.category)
            rig.net.broken = true
            rig.clock.now.addAndGet(LaneRules.RECENT_MS + 1)
            val rep = rig.prepare("broken")
            assertNull(rep.pick)
            assertEquals(Carrier.Offline, rep.carrier)
            assertFalse(rep.local)
            assertTrue(rep.attempts.isEmpty())
            assertSame(local, rig.router.lane)
            assertTrue(log().any { it.category == DialKind.Lane && it.outcome == DialResult.Broke && it.content == "the round stopped: IllegalStateException" })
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
            assertSame(rig.router.lane, OpenLanes.lane(rig.pairing.address))
            rig.on { shut() }
            assertTrue(rig.net.stopped.get())
            assertNotSame(local, OpenLanes.lane(rig.pairing.address))
            assertEquals(LaneKind.Far, OpenLanes.lane(rig.pairing.address).category)
            val before = log().size
            val requests = s.requests.size
            rig.on {
                retest("after close")
                localNet = LocalNetFacts(s.port, listOf("127.0.0.1"), fp(serverCert("b")), false)
                broke(LaneKind.Near)
                pause(LaneKind.Near, 10_000, "held")
                keysChanged()
            }
            rig.net.report?.invoke("network changed after close")
            try {
                rig.prepare("after close")
                fail("prepare after close")
            } catch (e: CancellationException) {
                // as it should
            }
            rig.on { } // let anything queued on the main thread run
            assertSame(local, rig.router.lane)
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
                        runBlocking { withTimeout(30_000) { rig.router.ready("waiting") } }
                    } catch (e: Throwable) {
                        e
                    },
                )
            }
            t.start()
            waitFor("the probe to reach the listener") { s.requests.isNotEmpty() }
            rig.on { shut() }
            t.join(30_000)
            assertTrue(outcome.get().toString(), outcome.get() is CancellationException)
            assertEquals(LaneKind.Far, rig.router.category)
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
            rig.on { localNet = LocalNetFacts(sa.port, listOf("127.0.0.1"), fp(b), false) }
            rig.start()
            waitFor("a round on the new pin") { rig.router.findings?.forLane(LaneKind.Near)?.outcome == DialResult.AnchorWrong }
            assertEquals(LaneKind.Far, rig.router.category)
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
            assertEquals(fp(a), first.certHash)
            assertPinnedTo(first.http, a.certificate, b.certificate)
            rig.on { localNet = LocalNetFacts(sb.port, listOf("127.0.0.1"), fp(b), false) }
            val second = rig.nextRoute()
            assertEquals(LaneKind.Near, second.category)
            assertEquals(fp(b), second.certHash)
            assertNotSame(first.http, second.http)
            assertPinnedTo(second.http, b.certificate, a.certificate)
            assertEquals("https://127.0.0.1:${sb.port}", second.root)
            assertTrue(log().any { it.category == DialKind.Net && it.content!!.startsWith("the Mac's local addresses: ") })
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
                keysChanged()
                lane
            }
            assertEquals(LaneKind.Near, swapped.category)
            assertEquals(fp(a), swapped.certHash)
            assertSame(second, swapped.keys)
            assertNotSame(local.http, swapped.http)
            assertPinnedTo(swapped.http, a.certificate, b.certificate)

            // The server's word names pin b, and before its round decides, the identity changes: the route
            // must not become Local with a client for a pin that never answered. It leaves Local at once.
            rig.identity = third
            val after = rig.on {
                localNet = LocalNetFacts(closedPort(), listOf("127.0.0.1"), fp(b), false)
                keysChanged()
                lane
            }
            assertEquals(LaneKind.Far, after.category)
            assertNull(after.certHash)
            assertNull(after.keys)
            assertSame(Http.plain, after.http)
            assertTrue(rig.published.isEmpty())
            waitFor("the rounds") { rig.router.findings?.forLane(LaneKind.Near)?.outcome != DialResult.Fine }
            assertEquals(LaneKind.Far, rig.router.category)
            // The third identity was never shown to anyone.
            assertTrue(sa.clientChains.none { it == third.certificates.toList() })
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
            waitFor("the first report") { rig.router.findings?.pick == LaneKind.Near }
            // lan from null with the pairing's pin (in upper case: the same pin): the same client, no onRoute.
            val r0 = rig.router.findings
            rig.on { localNet = LocalNetFacts(sa.port, listOf("127.0.0.1"), fp(a).uppercase(), false) }
            waitFor("its round") { rig.router.findings.let { it !== r0 && it?.pick == LaneKind.Near } }
            assertSame(local.http, rig.router.lane.http)
            assertEquals(fp(a), rig.router.lane.certHash)
            assertTrue(rig.published.isEmpty())
            // Another pin: the a-pinned client is never used for it; the same server with a is refused.
            val seen = sa.requests.size
            rig.on { localNet = LocalNetFacts(sa.port, listOf("127.0.0.1"), fp(b), false) }
            val after = rig.nextRoute()
            assertEquals(LaneKind.Far, after.category)
            assertNull(after.certHash)
            assertEquals(DialResult.AnchorWrong, rig.router.findings!!.forLane(LaneKind.Near)!!.outcome)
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
            OpenLanes.enlist(remoteOnly.pairing.address, remoteOnly.router)
            rig.start()
            waitFor("Local") { rig.router.category == LaneKind.Near }
            val got = OpenLanes.listenerFor("${s.base}/p/AbC/index.html?x=1#top")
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
                remoteOnly.pairing.address,
                "not a url at all",
                "",
            )) {
                assertNull(other, OpenLanes.listenerFor(other))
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
        val reports = ArrayList<LaneReport>()
        try {
            rig.start()
            waitFor("Local") { rig.router.category == LaneKind.Near }
            reports += rig.router.findings!!
            rig.on { broke(LaneKind.Near) }
            rig.on { broke(LaneKind.Far) }
            rig.on { broke(LaneKind.Far) }
            rig.on { pause(LaneKind.Near, 30_000, "the Mac doesn't know this device yet") }
            rig.on { localNet = LocalNetFacts(sb.port, listOf("127.0.0.1"), fp(a), true) } // wrong certificate there
            waitFor("the wrong-pin round") { rig.router.findings?.forLane(LaneKind.Near)?.outcome == DialResult.AnchorWrong }
            reports += rig.router.findings!!
            rig.on { localNet = null }
            rig.on { keysChanged() }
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
        val entries = DialLog.entries()
        assertTrue(entries.size > 10)
        for (e in entries) {
            e.aim?.let { assertTrue(it, hostPort.matches(it)) }
            for (s in secrets) {
                assertFalse("${e.content} holds $s", e.content?.contains(s) == true)
                assertFalse("${e.aim} holds $s", e.aim?.contains(s) == true)
            }
        }
        for (r in reports) {
            for (t in r.attempts) {
                t.aim?.let { assertTrue(it, hostPort.matches(it)) }
                for (s in secrets) assertFalse(t.because?.contains(s) == true)
            }
        }
        assertFalse(rig.router.lane.toString().contains(fp(a)))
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
            OpenLanes.enlist("https://127.0.0.1:1001/", r1.router)
            OpenLanes.enlist("https://127.0.0.1:1002", r2.router)
            assertSame(r1.router.lane, OpenLanes.lane("https://127.0.0.1:1001"))
            assertSame(r1.router.lane, OpenLanes.lane("https://127.0.0.1:1001/"))
            assertSame(r2.router.lane, OpenLanes.lane("https://127.0.0.1:1002"))
            val unknown = OpenLanes.lane("https://127.0.0.1:1003")
            assertEquals("https://127.0.0.1:1003", unknown.root)
            assertEquals(LaneKind.Far, unknown.category)
            assertSame(Http.plain, unknown.http)
            // Unregistering by another router changes nothing.
            OpenLanes.delist("https://127.0.0.1:1001", r2.router)
            assertSame(r1.router.lane, OpenLanes.lane("https://127.0.0.1:1001"))
            // A replacement serves from then on; the replaced one can't remove it.
            OpenLanes.enlist("https://127.0.0.1:1001", r3.router)
            OpenLanes.delist("https://127.0.0.1:1001", r1.router)
            assertSame(r3.router.lane, OpenLanes.lane("https://127.0.0.1:1001"))
            OpenLanes.delist("https://127.0.0.1:1001/", r3.router)
            assertNotSame(r3.router.lane, OpenLanes.lane("https://127.0.0.1:1001"))
            assertSame(r2.router.lane, OpenLanes.lane("https://127.0.0.1:1002"))
        } finally {
            OpenLanes.delist("https://127.0.0.1:1002", r2.router)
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
            waitFor("Local") { rig.router.category == LaneKind.Near }
            assertEquals(LaneKind.Near, OpenLanes.lane(rig.pairing.address).category)
            val r = OpenLanes.lane(other)
            assertEquals(LaneKind.Far, r.category)
            assertEquals(other, r.root)
            assertSame(Http.plain, r.http)
        } finally {
            closeAll(rig, s)
        }
    }
}
