package com.prudnikweb.hypernova.data

import kotlinx.coroutines.runBlocking
import com.prudnikweb.hypernova.data.DataPairingFakes.FakePlatform
import com.prudnikweb.hypernova.data.DataPairingFakes.MemStorage
import com.prudnikweb.hypernova.data.DataPairingFakes.closeAll
import com.prudnikweb.hypernova.data.DataPairingFakes.json
import com.prudnikweb.hypernova.data.DataPairingFakes.paired
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.UUID
import java.util.concurrent.TimeUnit
import com.prudnikweb.hypernova.data.DataPairingFakes.refusal

/** Enroller: copyId and each step of enrol. */
class DataPairingPairerTest {
    private val code = "PAIRCODE-7Q4Z"
    private val token = "hn_tok_0123456789abcdef"
    private val servers = ArrayList<MockWebServer>()

    @After
    fun closeServers() = closeAll(*servers.toTypedArray())

    private fun base(vararg answers: MockResponse) = DataPairingFakes.plain().also { s -> servers += s; answers.forEach(s::enqueue) }

    private fun listener(cert: okhttp3.tls.HeldCertificate, vararg answers: MockResponse) =
        DataPairingFakes.listener(cert).also { s -> servers += s; answers.forEach(s::enqueue) }

    private fun fpOf(cert: okhttp3.tls.HeldCertificate) = DataPairingFakes.sha256Hex(cert.certificate.encoded)

    private fun failure(block: suspend () -> Unit): CallerException = runBlocking {
        try {
            block()
            fail("expected a failure")
            throw AssertionError()
        } catch (e: CallerException) {
            e
        }
    }

    // ---- copyId ----

    @Test
    fun installIdNewWhenMissingThenKept() {
        val storage = MemStorage()
        val id = Enroller.copyId(storage)
        assertEquals(id, UUID.fromString(id).toString())
        assertEquals(id, storage.mem("hypernova").getString("installId", null))
        assertEquals(id, Enroller.copyId(storage))
    }

    @Test
    fun installIdKeptWhenWellFormed() {
        for (kept in listOf("abcd_-12", "A".repeat(64), "install-0001")) {
            val storage = MemStorage()
            storage.mem("hypernova").edit().putString("installId", kept).apply()
            assertEquals(kept, Enroller.copyId(storage))
        }
    }

    @Test
    fun installIdReplacedWhenMalformed() {
        for (bad in listOf("short", "A".repeat(65), "has space ok", "dots.not.ok", "")) {
            val storage = MemStorage()
            storage.mem("hypernova").edit().putString("installId", bad).apply()
            val id = Enroller.copyId(storage)
            assertNotEquals(bad, id)
            assertEquals(id, UUID.fromString(id).toString())
            assertEquals(id, storage.mem("hypernova").getString("installId", null))
        }
    }

    @Test
    fun installIdSurvivesForgettingTheServer() {
        val storage = MemStorage()
        val id = Enroller.copyId(storage)
        EnrolmentStore(storage).clear()
        assertEquals(id, Enroller.copyId(storage))
    }

    // ---- the request ----

    @Test
    fun theRequestBodysFiveFields() = runBlocking {
        val b = base(paired(token = token))
        val platform = FakePlatform()
        Enroller.enrol(platform, EnrolUrl(DataPairingFakes.baseOf(b), code, "Studio"))
        val body = JSONObject(DataPairingFakes.pairRequests(b).single().body.readUtf8())
        assertEquals(setOf("passcode", "phoneName", "llm", "appRelease", "appCopyRef"), body.keys().asSequence().toSet())
        assertEquals(code, body.getString("passcode"))
        assertEquals("Test Phone", body.getString("phoneName"))
        assertEquals("Acme T1", body.getString("llm"))
        assertEquals("4.2.0-test", body.getString("appRelease"))
        assertEquals(Enroller.copyId(platform.storage), body.getString("appCopyRef"))
    }

    // ---- over the listener ----

    @Test
    fun overTheListenerTheFirstAddressToAnswerWins() = runBlocking {
        val cert = DataPairingFakes.serverCert()
        val lan = listener(cert, paired(token = token, name = "Lan Mac", id = "mac-9", deviceId = "dev-9"))
        val b = base()
        // A first address that can't be used ("bad host" fails before any connection), then the real one.
        val link = EnrolUrl(DataPairingFakes.baseOf(b), code, "Studio", fpOf(cert), listOf("bad host", "127.0.0.1"), lan.port)
        val p = Enroller.enrol(FakePlatform(), link)
        assertEquals(token, p.secret)
        assertEquals("Lan Mac", p.computerName)
        assertEquals("mac-9", p.computerId)
        assertEquals("dev-9", p.phoneId)
        assertEquals("https://127.0.0.1:${lan.port}", p.pinnedAt)
        assertEquals("http base: the winner's own https base is kept", "https://127.0.0.1:${lan.port}", p.address)
        assertEquals(link.certHash, p.certHash)
        assertEquals(link.localNet, p.localnetAddresses)
        assertEquals(lan.port, p.localnetPort)
        assertEquals(0, b.requestCount)
    }

    @Test
    fun overTheListenerWithAnHttpsBaseTheBaseIsKept() = runBlocking {
        val cert = DataPairingFakes.serverCert()
        val lan = listener(cert, paired(token = token))
        val httpsBase = "https://127.0.0.1:${DataPairingFakes.closedPort()}"
        val link = EnrolUrl(httpsBase, code, "Studio", fpOf(cert), listOf("127.0.0.1"), lan.port)
        val p = Enroller.enrol(FakePlatform(), link)
        assertEquals(httpsBase, p.address)
        assertEquals("https://127.0.0.1:${lan.port}", p.pinnedAt)
    }

    @Test
    fun aSilentListenerFallsBackToTheBaseUrl() = runBlocking {
        val b = base(paired(token = token))
        val port = DataPairingFakes.closedPort()
        val p = Enroller.enrol(FakePlatform(), EnrolUrl(DataPairingFakes.baseOf(b), code, "Studio", "ab".repeat(32), listOf("127.0.0.1"), port))
        assertEquals(token, p.secret)
        assertNull(p.pinnedAt)
        assertEquals(DataPairingFakes.baseOf(b), p.address)
        assertEquals(1, DataPairingFakes.pairCount(b))
    }

    @Test
    fun aListenerAnswering500IsSilenceAndTheBaseUrlIsTried() = runBlocking {
        val cert = DataPairingFakes.serverCert()
        val lan = listener(cert, refusal(500, "boom"))
        val b = base(paired(token = token))
        val p = Enroller.enrol(FakePlatform(), EnrolUrl(DataPairingFakes.baseOf(b), code, "Studio", fpOf(cert), listOf("127.0.0.1"), lan.port))
        assertNull(p.pinnedAt)
        assertEquals(1, DataPairingFakes.pairCount(b))
    }

    @Test
    fun aListenerRefusing401IsFinal() {
        val cert = DataPairingFakes.serverCert()
        val lan = listener(cert, refusal(401, "passcode_wrong", "no"))
        val b = base(paired(token = token))
        val e = failure { Enroller.enrol(FakePlatform(), EnrolUrl(DataPairingFakes.baseOf(b), code, "S", fpOf(cert), listOf("127.0.0.1"), lan.port)) }
        assertEquals(Issue.CodeSpent, e.issue)
        assertEquals(401, e.httpCode)
        assertEquals("passcode_wrong", e.causeWord)
        assertEquals("no", e.sentence)
        assertEquals(0, b.requestCount)
    }

    // ---- over the base URL: refusals ----

    private fun baseFailure(answer: MockResponse, lan: Boolean = false): CallerException {
        val b = base(answer)
        val link = if (lan) {
            EnrolUrl(DataPairingFakes.baseOf(b), code, "S", "ab".repeat(32), listOf("127.0.0.1"), DataPairingFakes.closedPort())
        } else {
            EnrolUrl(DataPairingFakes.baseOf(b), code, "S")
        }
        return failure { Enroller.enrol(FakePlatform(), link) }
    }

    @Test
    fun base401IsACodeNoGood() {
        val e = baseFailure(refusal(401, "not_signed", "bad code"))
        assertEquals(Issue.CodeSpent, e.issue)
        assertEquals(401, e.httpCode)
        assertEquals("not_signed", e.causeWord)
        assertEquals("bad code", e.sentence)
        assertTrue(e.cause is CallerException)
        assertEquals(Issue.Unenrolled, (e.cause as CallerException).issue)
    }

    @Test
    fun base404IsACodeNoGood() {
        val e = baseFailure(refusal(404, "no_code"))
        assertEquals(Issue.CodeSpent, e.issue)
        assertEquals(404, e.httpCode)
        assertEquals("no_code", e.causeWord)
    }

    @Test
    fun base429StaysAsItWas() {
        val e = baseFailure(refusal(429, "slow_down"))
        assertEquals(Issue.HostFault, e.issue)
        assertEquals(429, e.httpCode)
        assertEquals("slow_down", e.causeWord)
    }

    @Test
    fun base500StaysAsItWas() {
        val e = baseFailure(refusal(500, "boom"))
        assertEquals(Issue.HostFault, e.issue)
        assertEquals(500, e.httpCode)
    }

    // ---- over the base URL after a silent listener ----

    @Test
    fun silentListenerThenBaseCodeExpiredIsThrownAsItIs() {
        val e = baseFailure(refusal(410, "expired"), lan = true)
        assertEquals(Issue.CodeSpent, e.issue)
        assertEquals(410, e.httpCode)
    }

    @Test
    fun silentListenerThenBaseServerErrorIsThrownAsItIs() {
        val e = baseFailure(refusal(500, "boom"), lan = true)
        assertEquals(Issue.HostFault, e.issue)
        assertEquals(500, e.httpCode)
        val t = baseFailure(refusal(429, "attempts_used_up"), lan = true)
        assertEquals(Issue.HostFault, t.issue)
        assertEquals(429, t.httpCode)
    }

    @Test
    fun silentListenerThenBaseNotRunningIsUnreachable() {
        val e = baseFailure(MockResponse().setResponseCode(503), lan = true)
        assertEquals(Issue.NoRoute, e.issue)
        assertEquals(Issue.Stopped, (e.cause as CallerException).issue)
    }

    @Test
    fun silentListenerThenBaseRefusedIsUnreachable() {
        val port = DataPairingFakes.closedPort()
        val link = EnrolUrl("http://127.0.0.1:${DataPairingFakes.closedPort()}", code, "S", "ab".repeat(32), listOf("127.0.0.1"), port)
        val e = failure { Enroller.enrol(FakePlatform(), link) }
        assertEquals(Issue.NoRoute, e.issue)
        assertTrue(e.cause is CallerException)
    }

    @Test
    fun noListenerAndBaseRefusedIsThrownAsItIs() {
        val link = EnrolUrl("http://127.0.0.1:${DataPairingFakes.closedPort()}", code, "S")
        val e = failure { Enroller.enrol(FakePlatform(), link) }
        assertEquals(Issue.Stopped, e.issue)
    }

    @Test
    fun noListenerAndBase503IsThrownAsItIs() {
        val e = baseFailure(MockResponse().setResponseCode(503))
        assertEquals(Issue.Stopped, e.issue)
    }

    // ---- the answer ----

    @Test
    fun theAnswersNameIsCleaned() = runBlocking {
        val b = base(json(200, """{"secret":"$token","phoneRef":"d","computer":{"handle":"  Big‮\n Mac ","ref":"m"}}"""))
        val p = Enroller.enrol(FakePlatform(), EnrolUrl(DataPairingFakes.baseOf(b), code, "Link Name"))
        assertEquals("Big Mac", p.computerName)
        assertEquals("m", p.computerId)
        assertEquals("d", p.phoneId)
    }

    @Test
    fun withoutANameTheLinksIsKept() = runBlocking {
        val b = base(
            json(200, """{"secret":"$token"}"""),
            json(200, """{"secret":"$token","computer":{"handle":" \u0001 "}}"""),
        )
        val p = Enroller.enrol(FakePlatform(), EnrolUrl(DataPairingFakes.baseOf(b), code, "Link Name"))
        assertEquals("Link Name", p.computerName)
        assertNull(p.computerId)
        assertNull(p.phoneId)
        assertEquals(DataPairingFakes.baseOf(b), p.address)
        val q = Enroller.enrol(FakePlatform(), EnrolUrl(DataPairingFakes.baseOf(b), code, "Link Name"))
        assertEquals("Link Name", q.computerName)
    }

    @Test
    fun noTokenIsAServerProblem() {
        for (answer in listOf("""{"phoneRef":"d"}""", """{"secret":""}""", "")) {
            val e = baseFailure(json(200, answer))
            assertEquals(Issue.HostFault, e.issue)
            assertEquals(200, e.httpCode)
            assertEquals("no_token", e.causeWord)
        }
    }

    @Test
    fun theRouteIsTheLinksOwnNeverAnActiveRoute() = runBlocking {
        val b = base(paired(token = token))
        // Even with a pairing under the same base elsewhere, the request goes to the link's base exactly.
        val link = EnrolUrl(DataPairingFakes.baseOf(b) + "/", code, "S")
        Enroller.enrol(FakePlatform(), link)
        val r = DataPairingFakes.pairRequests(b).single()
        assertEquals("/api/link-phone", r.path)
        assertSame(Http.plain, HttpLane.far(link.address).http)
    }

    // ---- the protocol check before pairing (protocol 2) ----

    private fun nothingStored(storage: MemStorage) = synchronized(storage.files) { storage.files.values.all { it.all.isEmpty() } }

    private fun listenerLink(base: MockWebServer, cert: okhttp3.tls.HeldCertificate, lan: MockWebServer) =
        EnrolUrl(DataPairingFakes.baseOf(base), code, "S", fpOf(cert), listOf("127.0.0.1"), lan.port)

    @Test
    fun anOlderServerAtTheBaseUrlIsServerOutdatedAndNothingIsSentOrStored() {
        val b = DataPairingFakes.plain(version = null).also { servers += it; it.enqueue(paired(token = token)) }
        val platform = FakePlatform()
        val e = failure { Enroller.enrol(platform, EnrolUrl(DataPairingFakes.baseOf(b), code, "S")) }
        assertEquals(Issue.ServerOutdated, e.issue)
        assertEquals(listOf("/api/health", "/v1/health"), DataPairingFakes.seen(b).map { it.path })
        assertEquals(0, DataPairingFakes.pairCount(b))
        assertTrue(nothingStored(platform.storage as MemStorage))
    }

    @Test
    fun anOlderListenerIsServerOutdatedAndFinal() {
        val cert = DataPairingFakes.serverCert()
        val lan = DataPairingFakes.listener(cert, version = null).also { servers += it; it.enqueue(paired(token = token)) }
        val b = base(paired(token = token))
        val platform = FakePlatform()
        val e = failure { Enroller.enrol(platform, listenerLink(b, cert, lan)) }
        assertEquals(Issue.ServerOutdated, e.issue)
        assertEquals(0, DataPairingFakes.pairCount(lan))
        assertEquals("no other route is tried", 0, b.requestCount)
        assertTrue(nothingStored(platform.storage as MemStorage))
    }

    @Test
    fun aNewerServerAtTheBaseUrlIsAppOutdated() {
        val b = DataPairingFakes.plain(version = 3).also { servers += it; it.enqueue(paired(token = token)) }
        val platform = FakePlatform()
        val e = failure { Enroller.enrol(platform, EnrolUrl(DataPairingFakes.baseOf(b), code, "S")) }
        assertEquals(Issue.AppOutdated, e.issue)
        assertEquals("app_too_old", e.causeWord)
        assertEquals(0, DataPairingFakes.pairCount(b))
        assertTrue(nothingStored(platform.storage as MemStorage))
    }

    @Test
    fun aNewerListenerIsAppOutdatedAndFinal() {
        val cert = DataPairingFakes.serverCert()
        val lan = DataPairingFakes.listener(cert, version = 3).also { servers += it; it.enqueue(paired(token = token)) }
        val b = base(paired(token = token))
        val platform = FakePlatform()
        val e = failure { Enroller.enrol(platform, listenerLink(b, cert, lan)) }
        assertEquals(Issue.AppOutdated, e.issue)
        assertEquals("app_too_old", e.causeWord)
        assertEquals(0, DataPairingFakes.pairCount(lan))
        assertEquals(0, b.requestCount)
        assertTrue(nothingStored(platform.storage as MemStorage))
    }

    @Test
    fun aFailedVersionCheckAtTheBaseUrlIsNeverACodeNoGood() {
        val b = MockWebServer().also { servers += it }
        val paths = java.util.Collections.synchronizedList(ArrayList<String?>())
        b.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                paths += request.path
                return refusal(404, "nothing_there")
            }
        }
        b.start(DataPairingFakes.LOOPBACK, 0)
        val e = failure { Enroller.enrol(FakePlatform(), EnrolUrl(DataPairingFakes.baseOf(b), code, "S")) }
        assertEquals(Issue.HostFault, e.issue)
        assertEquals(404, e.httpCode)
        assertEquals(listOf("/api/health", "/v1/health"), paths.toList())
    }

    @Test
    fun a426FromThePairingRequestKeepsItsProblem() {
        for (lan in listOf(false, true)) {
            val s = baseFailure(refusal(426, "server_too_old", "update the server"), lan)
            assertEquals(Issue.ServerOutdated, s.issue)
            assertEquals(426, s.httpCode)
            assertEquals("server_too_old", s.causeWord)
            val a = baseFailure(refusal(426, "app_too_old"), lan)
            assertEquals(Issue.AppOutdated, a.issue)
            assertEquals(426, a.httpCode)
        }
    }

    @Test
    fun a426FromTheListenerIsFinal() {
        val cert = DataPairingFakes.serverCert()
        val lan = listener(cert, refusal(426, "app_too_old"))
        val b = base(paired(token = token))
        val e = failure { Enroller.enrol(FakePlatform(), listenerLink(b, cert, lan)) }
        assertEquals(Issue.AppOutdated, e.issue)
        assertEquals(426, e.httpCode)
        assertEquals(0, b.requestCount)
    }

    @Test
    fun everyRequestCarriesProtocol2() = runBlocking {
        val cert = DataPairingFakes.serverCert()
        val lan = listener(cert, refusal(500, "boom"))
        val b = base(paired(token = token))
        Enroller.enrol(FakePlatform(), listenerLink(b, cert, lan))
        val all = DataPairingFakes.seen(lan) + DataPairingFakes.seen(b)
        assertEquals(listOf("/api/health", "/api/link-phone", "/api/health", "/api/link-phone"), all.map { it.path })
        for (r in all) assertEquals(r.path, "2", r.getHeader("Protocol"))
    }

    @Test
    fun oldNamesAreNoLongerRead() {
        // The pairing answer in the old names: no secret is found.
        val e = baseFailure(json(200, """{"token":"$token","deviceId":"d","mac":{"name":"Old","id":"m"}}"""))
        assertEquals(Issue.HostFault, e.issue)
        assertEquals("no_token", e.causeWord)
        // A refusal in the old shape: its code isn't read, so a 429 from the listener is no longer final.
        val cert = DataPairingFakes.serverCert()
        val lan = listener(cert, json(429, """{"error":{"code":"too_many_tries","message":"slow down"}}"""))
        val b = base(paired(token = token))
        val p = runBlocking { Enroller.enrol(FakePlatform(), listenerLink(b, cert, lan)) }
        assertEquals(token, p.secret)
        assertEquals(1, DataPairingFakes.pairCount(b))
    }
}
