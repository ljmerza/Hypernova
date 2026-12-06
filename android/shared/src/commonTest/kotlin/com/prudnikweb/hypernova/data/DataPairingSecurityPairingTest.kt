package com.prudnikweb.hypernova.data

import kotlinx.coroutines.runBlocking
import com.prudnikweb.hypernova.data.DataPairingFakes.FakePlatform
import com.prudnikweb.hypernova.data.DataPairingFakes.MemStorage
import com.prudnikweb.hypernova.data.DataPairingFakes.closeAll
import com.prudnikweb.hypernova.data.DataPairingFakes.json
import com.prudnikweb.hypernova.data.DataPairingFakes.paired
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.TimeUnit

/** SECURITY rules 1 to 10 (Enrolment.kt), against real servers on 127.0.0.1. */
class DataPairingSecurityPairingTest {
    private val code = "PAIRCODE-7Q4Z"
    private val token = "hn_tok_0123456789abcdef"
    private val fp64 = "b43b81" + "0".repeat(58)

    private fun link(base: String, fp: String? = null, lan: List<String> = emptyList(), lp: Int = LocalNetFacts.USUAL_PORT, c: String = code) =
        EnrolUrl(base, c, "Studio", fp, lan, lp)

    private fun assertOnlyInBody(r: RecordedRequest, secret: String) {
        assertEquals("POST", r.method)
        assertEquals("/api/link-phone", r.path)
        assertFalse("not in the request line", r.requestLine.contains(secret))
        for ((name, value) in r.headers) {
            assertFalse("not in header $name", name.contains(secret) || value.contains(secret))
        }
        assertEquals(secret, JSONObject(r.body.readUtf8()).getString("passcode"))
    }

    /** Everything [server] received: version checks that carry nothing of [secret], and exactly one pairing request. */
    private fun assertOnlyInOnePairBody(server: MockWebServer, secret: String): RecordedRequest {
        val all = DataPairingFakes.seen(server)
        for (r in all.filter { it.path != DataPairingFakes.PAIR_PATH }) {
            assertEquals("GET", r.method)
            assertEquals(DataPairingFakes.HEALTH_PATH, r.path)
            assertFalse(r.requestLine.contains(secret))
            for ((name, value) in r.headers) assertFalse(name.contains(secret) || value.contains(secret))
            assertEquals(0L, r.bodySize)
        }
        val pair = all.single { it.path == DataPairingFakes.PAIR_PATH }
        assertOnlyInBody(pair, secret)
        return pair
    }

    // ---- rule 1 ----

    @Test
    fun rule1_pairingToStringIsOnlyTheName() {
        val p = Enrolment("https://10.0.0.5:47323", token, "Studio", "mac-1", "dev-1", fp64, listOf("10.0.0.5"), 47323, "https://10.0.0.5:47323")
        assertEquals("Pairing(Studio)", p.toString())
        assertEquals("Pairing(Studio)", "$p")
        assertFalse(listOf(p).toString().contains(token))
        assertFalse(Server("0", p).toString().contains(token))
        assertFalse(Server("0", p).toString().contains(fp64))
    }

    @Test
    fun rule1_pairLinkToStringIsOnlyTheName() {
        val l = EnrolUrl("https://10.0.0.5:47323", code, "Studio", fp64, listOf("10.0.0.5"), 47323)
        assertEquals("PairLink(Studio)", l.toString())
        assertFalse(listOf(l).toString().contains(code))
        assertFalse(l.toString().contains("10.0.0.5"))
        assertFalse(l.toString().contains(fp64))
    }

    @Test
    fun rule1_deviceIdentityToStringHoldsNoKeyMaterial() {
        val keys = DataPairingFakes.ecPair()
        val held = okhttp3.tls.HeldCertificate.Builder().keyPair(keys).commonName("dev").build()
        val id = PhoneKeys(arrayOf(held.certificate), keys.private)
        val s = id.toString() + id.keyChooser().toString()
        assertFalse(s.contains(keys.private.toString()))
        assertFalse(s.contains(held.certificate.toString()))
        assertFalse(s.contains("BEGIN"))
        assertFalse(s.lowercase().contains(DataPairingFakes.hex(keys.private.encoded).takeLast(32)))
    }

    // ---- rule 2 ----

    @Test
    fun rule2_codeRememberedBeforeAnyRequestAndOneLogLine() = runBlocking {
        val secret = "R2CODE" + System.nanoTime().toString(36).uppercase()
        val base = MockWebServer()
        val scrubbedAtRequest = arrayOfNulls<String>(1)
        base.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                // At the very first request (the version check).
                synchronized(scrubbedAtRequest) {
                    if (scrubbedAtRequest[0] == null) scrubbedAtRequest[0] = DebugScrub.line("the code was $secret here")
                }
                return if (request.path == DataPairingFakes.HEALTH_PATH) DataPairingFakes.health() else paired(token = token)
            }
        }
        base.start(DataPairingFakes.LOOPBACK, 0)
        try {
            val platform = FakePlatform()
            val p = Enroller.enrol(platform, link(DataPairingFakes.baseOf(base), c = secret))
            assertNotNull(scrubbedAtRequest[0])
            assertFalse("remembered before the request", scrubbedAtRequest[0]!!.contains(secret))
            assertEquals(listOf("D/Hypernova: pair: base=${DataPairingFakes.baseOf(base)} lan=false"), platform.log.all())
            val logged = platform.log.all().joinToString("\n")
            assertFalse(logged.contains(secret))
            assertFalse(logged.contains(p.secret))
        } finally {
            closeAll(base)
        }
    }

    @Test
    fun rule2_logLineSaysLanTrueAndNeverTheFingerprintOrToken() = runBlocking {
        val cert = DataPairingFakes.serverCert()
        val fp = DataPairingFakes.sha256Hex(cert.certificate.encoded)
        val listener = DataPairingFakes.listener(cert)
        listener.enqueue(paired(token = token))
        val base = DataPairingFakes.plain()
        try {
            val platform = FakePlatform()
            val p = Enroller.enrol(platform, link(DataPairingFakes.baseOf(base), fp, listOf("127.0.0.1"), listener.port))
            assertEquals(listOf("D/Hypernova: pair: base=${DataPairingFakes.baseOf(base)} lan=true"), platform.log.all())
            val logged = platform.log.all().joinToString()
            for (s in listOf(code, fp, p.secret)) assertFalse(logged.contains(s))
        } finally {
            closeAll(listener, base)
        }
    }

    // ---- rule 3 ----

    @Test
    fun rule3_codeGoesOnlyToTheListenerInThePairBody() = runBlocking {
        val cert = DataPairingFakes.serverCert()
        val fp = DataPairingFakes.sha256Hex(cert.certificate.encoded)
        val listener = DataPairingFakes.listener(cert)
        listener.enqueue(paired(token = token))
        val base = DataPairingFakes.plain()
        try {
            Enroller.enrol(FakePlatform(), link(DataPairingFakes.baseOf(base), fp, listOf("127.0.0.1"), listener.port))
            assertOnlyInOnePairBody(listener, code)
            assertEquals("the base URL never hears it when the listener answers", 0, base.requestCount)
        } finally {
            closeAll(listener, base)
        }
    }

    @Test
    fun rule3_codeGoesToTheBaseUrlExactlyAsGivenInThePairBody() = runBlocking {
        val base = DataPairingFakes.plain()
        base.enqueue(paired(token = token))
        try {
            Enroller.enrol(FakePlatform(), link(DataPairingFakes.baseOf(base)))
            val r = assertOnlyInOnePairBody(base, code)
            assertEquals("127.0.0.1:${base.port}", r.getHeader("Host"))
            for (each in DataPairingFakes.seen(base)) assertNull("no bearer while pairing", each.getHeader("Authorization"))
        } finally {
            closeAll(base)
        }
    }

    @Test
    fun rule3_aListenerWithAnotherCertificateNeverReceivesTheCodeAndTheBaseUrlIsTried() = runBlocking {
        val real = DataPairingFakes.serverCert()
        val impostor = DataPairingFakes.serverCert()
        val listener = DataPairingFakes.listener(impostor)
        listener.enqueue(paired(token = "hn_tok_impostor0000"))
        val base = DataPairingFakes.plain()
        base.enqueue(paired(token = token))
        try {
            val p = Enroller.enrol(
                FakePlatform(),
                link(DataPairingFakes.baseOf(base), DataPairingFakes.sha256Hex(real.certificate.encoded), listOf("127.0.0.1"), listener.port),
            )
            assertEquals("the pin fails the handshake first", 0, listener.requestCount)
            assertEquals(token, p.secret)
            val pair = assertOnlyInOnePairBody(base, code)
            assertEquals("POST", pair.method)
        } finally {
            closeAll(listener, base)
        }
    }

    /** A network watcher that says Wi-Fi, no hotspot, and starts one round at once. */
    private class OneRound : NetworkWatcher {
        override fun hasNetwork() = true
        override fun kind() = Carrier.Wireless
        override fun words() = "Wi-Fi"
        override fun subnets(): List<Pair<String, Int>> = emptyList()
        override fun hotspotGateways(): List<String> = emptyList()
        override fun active(): Any? = "wifi"
        override fun watchLink(onChange: () -> Unit) = Watch { }
        override fun watchRoute(changed: (why: String) -> Unit): Watch? {
            changed("test")
            return Watch { }
        }
    }

    @Test
    fun rule3_neverThroughActiveRoutesEvenWhenAServerIsPairedUnderTheSameBase() = runBlocking {
        // The server already paired under this base has a route of its own: Local, to its own pinned listener.
        val pairedCert = DataPairingFakes.serverCert()
        val pairedListener = DataPairingFakes.listener(pairedCert)
        pairedListener.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                if (request.path == DataPairingFakes.HEALTH_PATH) DataPairingFakes.health() else paired(token = "hn_tok_wrongserver01")
        }
        // The base URL fails the router's probe (so Local wins), then speaks protocol 2 once pairing starts.
        val pairing = java.util.concurrent.atomic.AtomicBoolean(false)
        val base = MockWebServer()
        base.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = when {
                request.path != DataPairingFakes.HEALTH_PATH -> paired(token = token)
                pairing.get() -> DataPairingFakes.health()
                else -> MockResponse().setResponseCode(500)
            }
        }
        base.start(DataPairingFakes.LOOPBACK, 0)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default + kotlinx.coroutines.SupervisorJob())
        val old = Enrolment(
            DataPairingFakes.baseOf(base), "hn_tok_oldpairing01", "Old", "m-old", "d-old",
            DataPairingFakes.sha256Hex(pairedCert.certificate.encoded), listOf("127.0.0.1"), pairedListener.port,
        )
        val router = LocalNetLanes(OneRound(), { System.nanoTime() / 1_000_000 }, scope, old, { null }, { })
        try {
            router.begin()
            val report = kotlinx.coroutines.withTimeout(20_000) { router.ready("test") }
            assertEquals(LaneKind.Near, report.pick)
            assertEquals(LaneKind.Near, OpenLanes.lane(old.address).category)

            pairing.set(true)
            val p = Enroller.enrol(FakePlatform(), link(DataPairingFakes.baseOf(base)))
            assertEquals(token, p.secret)
            val pairs = generateSequence { pairedListener.takeRequest(0, TimeUnit.SECONDS) }.filter { it.path == DataPairingFakes.PAIR_PATH }.toList()
            assertEquals("the other server never hears the code", emptyList<RecordedRequest>(), pairs)
            val atBase = generateSequence { base.takeRequest(0, TimeUnit.SECONDS) }.filter { it.path == DataPairingFakes.PAIR_PATH }.toList()
            assertEquals(1, atBase.size)
            assertOnlyInBody(atBase.single(), code)
        } finally {
            router.shut()
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            closeAll(pairedListener, base)
        }
    }

    // ---- rule 4 ----

    @Test
    fun rule4_upstreamDomainWebLinksAreNotPairingLinks() {
        for (host in listOf("hypernova.observer", "HYPERNOVA.Observer", "api.hypernova.observer", "Api.HyperNova.OBSERVER")) {
            assertNull(host, EnrolUrls.read("https://$host/pair?c=ABC123&n=Mac"))
            assertNull(host, EnrolUrls.read("http://$host:8080/pair?c=ABC123"))
        }
    }

    @Test
    fun rule4_olderLinkIsReadFromItsFragmentAndNeverUsedAsAnAddress() {
        val l = EnrolUrls.read("scan: https://hypernova.observer/pair#v=1&u=https%3A%2F%2F192.168.0.5%3A47323&c=ABC123&n=Studio")!!
        assertEquals("https://192.168.0.5:47323", l.address)
        assertFalse(l.places.any { it.contains("hypernova.observer") })
        // An app link whose base is the upstream domain is refused too.
        assertNull(EnrolUrls.read("hypernova://pair?v=1&u=https://hypernova.observer&c=ABC123"))
        assertNull(EnrolUrls.read("https://hypernova.observer/pair#v=1&u=https://api.hypernova.observer/&c=ABC123"))
        assertNull(EnrolUrls.read("https://192.168.0.5:47323/pair?c=ABC123&u=https://hypernova.observer"))
    }

    // ---- rule 5 ----

    @Test
    fun rule5_onlyExactly64HexDigitsNameAListener() {
        val bad = listOf("b43b81", "0".repeat(63), "0".repeat(65), "g".repeat(64), "0".repeat(62) + " 0", "")
        for (fp in bad) {
            val l = EnrolUrls.read("hypernova://pair?u=https://mac.example.com&c=ABC123&fp=${fp.replace(" ", "%20")}&lan=10.0.0.5,10.0.0.6&lp=5000")!!
            assertNull(fp, l.certHash)
            assertEquals(fp, emptyList<String>(), l.localNet)
            assertEquals(fp, LocalNetFacts.USUAL_PORT, l.localnetPort)
            assertFalse(l.hasLocalnet)
            assertEquals(listOf("mac.example.com:443"), l.places)
        }
        val ok = EnrolUrls.read("hypernova://pair?u=https://mac.example.com&c=ABC123&fp=%20${"AB".repeat(32)}%20&lan=10.0.0.5&lp=5000")!!
        assertEquals("ab".repeat(32), ok.certHash)
        assertEquals(listOf("10.0.0.5"), ok.localNet)
        assertEquals(5000, ok.localnetPort)
    }

    @Test
    fun rule5_aLinkWithABadFingerprintPairsOnlyThroughItsBaseUrl() = runBlocking {
        val listener = DataPairingFakes.listener(DataPairingFakes.serverCert())
        val base = DataPairingFakes.plain()
        base.enqueue(paired(token = token))
        try {
            val l = EnrolUrls.read(
                "hypernova://pair?u=${DataPairingFakes.baseOf(base)}&c=$code&fp=notapin&lan=127.0.0.1&lp=${listener.port}",
            )!!
            val p = Enroller.enrol(FakePlatform(), l)
            assertEquals(0, listener.requestCount)
            assertEquals(1, DataPairingFakes.pairCount(base))
            assertNull(p.pinnedAt)
            assertNull(p.certHash)
        } finally {
            closeAll(listener, base)
        }
    }

    // ---- rule 6 ----

    @Test
    fun rule6_pairingOverTheListenerIsPinnedAndPresentsNoCertificate() = runBlocking {
        val cert = DataPairingFakes.serverCert()
        val listener = DataPairingFakes.listener(cert, clientAuth = true)
        listener.enqueue(paired(token = token))
        val base = DataPairingFakes.plain()
        try {
            // A device certificate exists for this device elsewhere: still nothing is presented while pairing.
            val p = Enroller.enrol(
                FakePlatform(),
                link(DataPairingFakes.baseOf(base), DataPairingFakes.sha256Hex(cert.certificate.encoded), listOf("127.0.0.1"), listener.port),
            )
            assertNotNull(p.pinnedAt)
            val r = DataPairingFakes.pairRequests(listener).single()
            val hs = r.handshake!!
            assertTrue("the server saw no client certificate", hs.peerCertificates.isEmpty())
            assertEquals(cert.certificate, hs.localCertificates.single())
        } finally {
            closeAll(listener, base)
        }
    }

    // ---- rule 7 ----

    @Test
    fun rule7_a410FromTheListenerStopsEverything() = runBlocking {
        val cert = DataPairingFakes.serverCert()
        val listener = DataPairingFakes.listener(cert)
        listener.enqueue(DataPairingFakes.refusal(410, "pairing_code_spent", "expired"))
        val base = DataPairingFakes.plain()
        base.enqueue(paired(token = token))
        try {
            val e = try {
                Enroller.enrol(FakePlatform(), link(DataPairingFakes.baseOf(base), DataPairingFakes.sha256Hex(cert.certificate.encoded), listOf("127.0.0.1"), listener.port))
                fail("should have refused"); null
            } catch (x: CallerException) {
                x
            }!!
            assertEquals(Issue.CodeSpent, e.issue)
            assertEquals(410, e.httpCode)
            assertEquals("pairing_code_spent", e.causeWord)
            assertEquals(0, base.requestCount)
        } finally {
            closeAll(listener, base)
        }
    }

    @Test
    fun rule7_tooManyTriesFromTheListenerIsFinal() = runBlocking {
        val cert = DataPairingFakes.serverCert()
        val listener = DataPairingFakes.listener(cert)
        listener.enqueue(DataPairingFakes.refusal(429, "attempts_used_up", "slow down"))
        val base = DataPairingFakes.plain()
        try {
            val e = try {
                Enroller.enrol(FakePlatform(), link(DataPairingFakes.baseOf(base), DataPairingFakes.sha256Hex(cert.certificate.encoded), listOf("127.0.0.1"), listener.port))
                null
            } catch (x: CallerException) {
                x
            }
            assertNotNull("refused", e)
            assertEquals("attempts_used_up", e!!.causeWord)
            assertEquals(429, e.httpCode)
            assertEquals(0, base.requestCount)
        } finally {
            closeAll(listener, base)
        }
    }

    // ---- rule 8 ----

    @Test
    fun rule8_aSilentListenerThatIsTheBaseUrlIsNotTriedAgain() = runBlocking {
        val port = DataPairingFakes.closedPort()
        val e = try {
            Enroller.enrol(FakePlatform(), link("https://127.0.0.1:$port", fp64, listOf("127.0.0.1"), port))
            null
        } catch (x: CallerException) {
            x
        }
        assertNotNull(e)
        assertEquals(Issue.NoRoute, e!!.issue)
        assertNull("rule 8's own failure, not a second try's", e.cause)
    }

    @Test
    fun rule8_aListenerThatHearsButNeverAnswersHearsTheCodeOnlyOnce() = runBlocking {
        val cert = DataPairingFakes.serverCert()
        val listener = DataPairingFakes.listener(cert)
        listener.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        listener.enqueue(paired(token = token))
        try {
            val base = "https://127.0.0.1:${listener.port}"
            val e = try {
                Enroller.enrol(FakePlatform(), link(base, DataPairingFakes.sha256Hex(cert.certificate.encoded), listOf("127.0.0.1"), listener.port))
                null
            } catch (x: CallerException) {
                x
            }
            assertEquals(Issue.NoRoute, e!!.issue)
            assertEquals("the code was heard once", 1, DataPairingFakes.pairCount(listener))
            assertEquals("nothing more was sent (one version check, one pairing request)", 2, listener.requestCount)
        } finally {
            closeAll(listener)
        }
    }

    // ---- rule 9 ----

    @Test
    fun rule9_pinnedAtSetOverTheListenerNullOverTheBaseUrlAndNeverStored() = runBlocking {
        val cert = DataPairingFakes.serverCert()
        val listener = DataPairingFakes.listener(cert)
        listener.enqueue(paired(token = token))
        val base = DataPairingFakes.plain()
        base.enqueue(paired(token = token))
        try {
            val fp = DataPairingFakes.sha256Hex(cert.certificate.encoded)
            val overLan = Enroller.enrol(FakePlatform(), link(DataPairingFakes.baseOf(base), fp, listOf("127.0.0.1"), listener.port))
            assertEquals("https://127.0.0.1:${listener.port}", overLan.pinnedAt)
            val overBase = Enroller.enrol(FakePlatform(), link(DataPairingFakes.baseOf(base)))
            assertNull(overBase.pinnedAt)

            val storage = MemStorage()
            val store = EnrolmentStore(storage)
            store.save(overLan)
            val kept = storage.mem("hypernova").all
            assertFalse(kept.containsKey("pinnedAt"))
            assertEquals(EnrolmentStore.PAIRING_KEYS.toSet(), kept.keys)
            assertNull(store.load()!!.pinnedAt)
            assertEquals(overLan.copy(pinnedAt = null), store.load())
        } finally {
            closeAll(listener, base)
        }
    }

    // ---- rule 10 ----

    @Test
    fun rule10_namesFromALinkAreCleaned() {
        val l = EnrolUrls.read("hypernova://pair?u=https://mac.example.com&c=ABC123&n=Evil%E2%80%AEtxt.exe%0AStudio%01" + "x".repeat(80))!!
        assertFalse(l.computerName.contains('‮'))
        assertFalse(l.computerName.contains('\n'))
        assertFalse(l.computerName.contains('\u0001'))
        assertTrue(l.computerName.length <= 60)
        assertTrue(l.computerName.startsWith("Eviltxt.exe Studio"))
        val w = EnrolUrls.read("https://10.0.0.5:47323/pair?c=ABC123&n=%E2%80%8FBad%09%09Name")!!
        assertEquals("Bad Name", w.computerName)
    }

    @Test
    fun rule10_namesFromTheServersAnswerAreCleaned() = runBlocking {
        val base = DataPairingFakes.plain()
        base.enqueue(json(200, """{"secret":"$token","computer":{"handle":"‮My\n\tMac\u0007${"y".repeat(100)}","ref":"m"}}"""))
        try {
            val p = Enroller.enrol(FakePlatform(), link(DataPairingFakes.baseOf(base)))
            assertEquals(("My Mac" + "y".repeat(100)).take(60), p.computerName)
        } finally {
            closeAll(base)
        }
    }
}
