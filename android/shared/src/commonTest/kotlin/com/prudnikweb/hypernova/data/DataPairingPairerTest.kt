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

/** Pairer: installId and each step of pair. */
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

    private fun failure(block: suspend () -> Unit): ApiException = runBlocking {
        try {
            block()
            fail("expected a failure")
            throw AssertionError()
        } catch (e: ApiException) {
            e
        }
    }

    // ---- installId ----

    @Test
    fun installIdNewWhenMissingThenKept() {
        val storage = MemStorage()
        val id = Pairer.installId(storage)
        assertEquals(id, UUID.fromString(id).toString())
        assertEquals(id, storage.mem("hypernova").getString("installId", null))
        assertEquals(id, Pairer.installId(storage))
    }

    @Test
    fun installIdKeptWhenWellFormed() {
        for (kept in listOf("abcd_-12", "A".repeat(64), "install-0001")) {
            val storage = MemStorage()
            storage.mem("hypernova").edit().putString("installId", kept).apply()
            assertEquals(kept, Pairer.installId(storage))
        }
    }

    @Test
    fun installIdReplacedWhenMalformed() {
        for (bad in listOf("short", "A".repeat(65), "has space ok", "dots.not.ok", "")) {
            val storage = MemStorage()
            storage.mem("hypernova").edit().putString("installId", bad).apply()
            val id = Pairer.installId(storage)
            assertNotEquals(bad, id)
            assertEquals(id, UUID.fromString(id).toString())
            assertEquals(id, storage.mem("hypernova").getString("installId", null))
        }
    }

    @Test
    fun installIdSurvivesForgettingTheServer() {
        val storage = MemStorage()
        val id = Pairer.installId(storage)
        PairingStore(storage).clear()
        assertEquals(id, Pairer.installId(storage))
    }

    // ---- the request ----

    @Test
    fun theRequestBodysFiveFields() = runBlocking {
        val b = base(paired(token = token))
        val platform = FakePlatform()
        Pairer.pair(platform, PairLink(DataPairingFakes.baseOf(b), code, "Studio"))
        val body = JSONObject(b.takeRequest(10, TimeUnit.SECONDS)!!.body.readUtf8())
        assertEquals(setOf("code", "deviceName", "model", "appVersion", "installId"), body.keys().asSequence().toSet())
        assertEquals(code, body.getString("code"))
        assertEquals("Test Phone", body.getString("deviceName"))
        assertEquals("Acme T1", body.getString("model"))
        assertEquals("4.2.0-test", body.getString("appVersion"))
        assertEquals(Pairer.installId(platform.storage), body.getString("installId"))
    }

    // ---- over the listener ----

    @Test
    fun overTheListenerTheFirstAddressToAnswerWins() = runBlocking {
        val cert = DataPairingFakes.serverCert()
        val lan = listener(cert, paired(token = token, name = "Lan Mac", id = "mac-9", deviceId = "dev-9"))
        val b = base()
        // A first address that can't be used ("bad host" fails before any connection), then the real one.
        val link = PairLink(DataPairingFakes.baseOf(b), code, "Studio", fpOf(cert), listOf("bad host", "127.0.0.1"), lan.port)
        val p = Pairer.pair(FakePlatform(), link)
        assertEquals(token, p.token)
        assertEquals("Lan Mac", p.macName)
        assertEquals("mac-9", p.macId)
        assertEquals("dev-9", p.deviceId)
        assertEquals("https://127.0.0.1:${lan.port}", p.pinnedAt)
        assertEquals("http base: the winner's own https base is kept", "https://127.0.0.1:${lan.port}", p.baseUrl)
        assertEquals(link.fingerprint, p.fingerprint)
        assertEquals(link.lan, p.lanAddresses)
        assertEquals(lan.port, p.lanPort)
        assertEquals(0, b.requestCount)
    }

    @Test
    fun overTheListenerWithAnHttpsBaseTheBaseIsKept() = runBlocking {
        val cert = DataPairingFakes.serverCert()
        val lan = listener(cert, paired(token = token))
        val httpsBase = "https://127.0.0.1:${DataPairingFakes.closedPort()}"
        val link = PairLink(httpsBase, code, "Studio", fpOf(cert), listOf("127.0.0.1"), lan.port)
        val p = Pairer.pair(FakePlatform(), link)
        assertEquals(httpsBase, p.baseUrl)
        assertEquals("https://127.0.0.1:${lan.port}", p.pinnedAt)
    }

    @Test
    fun aSilentListenerFallsBackToTheBaseUrl() = runBlocking {
        val b = base(paired(token = token))
        val port = DataPairingFakes.closedPort()
        val p = Pairer.pair(FakePlatform(), PairLink(DataPairingFakes.baseOf(b), code, "Studio", "ab".repeat(32), listOf("127.0.0.1"), port))
        assertEquals(token, p.token)
        assertNull(p.pinnedAt)
        assertEquals(DataPairingFakes.baseOf(b), p.baseUrl)
        assertEquals(1, b.requestCount)
    }

    @Test
    fun aListenerAnswering500IsSilenceAndTheBaseUrlIsTried() = runBlocking {
        val cert = DataPairingFakes.serverCert()
        val lan = listener(cert, json(500, """{"error":{"code":"boom"}}"""))
        val b = base(paired(token = token))
        val p = Pairer.pair(FakePlatform(), PairLink(DataPairingFakes.baseOf(b), code, "Studio", fpOf(cert), listOf("127.0.0.1"), lan.port))
        assertNull(p.pinnedAt)
        assertEquals(1, b.requestCount)
    }

    @Test
    fun aListenerRefusing401IsFinal() {
        val cert = DataPairingFakes.serverCert()
        val lan = listener(cert, json(401, """{"error":{"code":"bad_code","message":"no"}}"""))
        val b = base(paired(token = token))
        val e = failure { Pairer.pair(FakePlatform(), PairLink(DataPairingFakes.baseOf(b), code, "S", fpOf(cert), listOf("127.0.0.1"), lan.port)) }
        assertEquals(Problem.CodeExpired, e.problem)
        assertEquals(401, e.status)
        assertEquals("bad_code", e.code)
        assertEquals("no", e.serverMessage)
        assertEquals(0, b.requestCount)
    }

    // ---- over the base URL: refusals ----

    private fun baseFailure(answer: MockResponse, lan: Boolean = false): ApiException {
        val b = base(answer)
        val link = if (lan) {
            PairLink(DataPairingFakes.baseOf(b), code, "S", "ab".repeat(32), listOf("127.0.0.1"), DataPairingFakes.closedPort())
        } else {
            PairLink(DataPairingFakes.baseOf(b), code, "S")
        }
        return failure { Pairer.pair(FakePlatform(), link) }
    }

    @Test
    fun base401IsACodeNoGood() {
        val e = baseFailure(json(401, """{"error":{"code":"unauthorized","message":"bad code"}}"""))
        assertEquals(Problem.CodeExpired, e.problem)
        assertEquals(401, e.status)
        assertEquals("unauthorized", e.code)
        assertEquals("bad code", e.serverMessage)
        assertTrue(e.cause is ApiException)
        assertEquals(Problem.Unauthorized, (e.cause as ApiException).problem)
    }

    @Test
    fun base404IsACodeNoGood() {
        val e = baseFailure(json(404, """{"error":{"code":"no_code"}}"""))
        assertEquals(Problem.CodeExpired, e.problem)
        assertEquals(404, e.status)
        assertEquals("no_code", e.code)
    }

    @Test
    fun base429StaysAsItWas() {
        val e = baseFailure(json(429, """{"error":{"code":"slow_down"}}"""))
        assertEquals(Problem.Server, e.problem)
        assertEquals(429, e.status)
        assertEquals("slow_down", e.code)
    }

    @Test
    fun base500StaysAsItWas() {
        val e = baseFailure(json(500, """{"error":{"code":"boom"}}"""))
        assertEquals(Problem.Server, e.problem)
        assertEquals(500, e.status)
    }

    // ---- over the base URL after a silent listener ----

    @Test
    fun silentListenerThenBaseCodeExpiredIsThrownAsItIs() {
        val e = baseFailure(json(410, """{"error":{"code":"expired"}}"""), lan = true)
        assertEquals(Problem.CodeExpired, e.problem)
        assertEquals(410, e.status)
    }

    @Test
    fun silentListenerThenBaseServerErrorIsThrownAsItIs() {
        val e = baseFailure(json(500, """{"error":{"code":"boom"}}"""), lan = true)
        assertEquals(Problem.Server, e.problem)
        assertEquals(500, e.status)
        val t = baseFailure(json(429, """{"error":{"code":"too_many_tries"}}"""), lan = true)
        assertEquals(Problem.Server, t.problem)
        assertEquals(429, t.status)
    }

    @Test
    fun silentListenerThenBaseNotRunningIsUnreachable() {
        val e = baseFailure(MockResponse().setResponseCode(503), lan = true)
        assertEquals(Problem.Unreachable, e.problem)
        assertEquals(Problem.NotRunning, (e.cause as ApiException).problem)
    }

    @Test
    fun silentListenerThenBaseRefusedIsUnreachable() {
        val port = DataPairingFakes.closedPort()
        val link = PairLink("http://127.0.0.1:${DataPairingFakes.closedPort()}", code, "S", "ab".repeat(32), listOf("127.0.0.1"), port)
        val e = failure { Pairer.pair(FakePlatform(), link) }
        assertEquals(Problem.Unreachable, e.problem)
        assertTrue(e.cause is ApiException)
    }

    @Test
    fun noListenerAndBaseRefusedIsThrownAsItIs() {
        val link = PairLink("http://127.0.0.1:${DataPairingFakes.closedPort()}", code, "S")
        val e = failure { Pairer.pair(FakePlatform(), link) }
        assertEquals(Problem.NotRunning, e.problem)
    }

    @Test
    fun noListenerAndBase503IsThrownAsItIs() {
        val e = baseFailure(MockResponse().setResponseCode(503))
        assertEquals(Problem.NotRunning, e.problem)
    }

    // ---- the answer ----

    @Test
    fun theAnswersNameIsCleaned() = runBlocking {
        val b = base(json(200, """{"token":"$token","deviceId":"d","mac":{"name":"  Big‮\n Mac ","id":"m"}}"""))
        val p = Pairer.pair(FakePlatform(), PairLink(DataPairingFakes.baseOf(b), code, "Link Name"))
        assertEquals("Big Mac", p.macName)
        assertEquals("m", p.macId)
        assertEquals("d", p.deviceId)
    }

    @Test
    fun withoutANameTheLinksIsKept() = runBlocking {
        val b = base(
            json(200, """{"token":"$token"}"""),
            json(200, """{"token":"$token","mac":{"name":" \u0001 "}}"""),
        )
        val p = Pairer.pair(FakePlatform(), PairLink(DataPairingFakes.baseOf(b), code, "Link Name"))
        assertEquals("Link Name", p.macName)
        assertNull(p.macId)
        assertNull(p.deviceId)
        assertEquals(DataPairingFakes.baseOf(b), p.baseUrl)
        val q = Pairer.pair(FakePlatform(), PairLink(DataPairingFakes.baseOf(b), code, "Link Name"))
        assertEquals("Link Name", q.macName)
    }

    @Test
    fun noTokenIsAServerProblem() {
        for (answer in listOf("""{"deviceId":"d"}""", """{"token":""}""", "")) {
            val e = baseFailure(json(200, answer))
            assertEquals(Problem.Server, e.problem)
            assertEquals(200, e.status)
            assertEquals("no_token", e.code)
        }
    }

    @Test
    fun theRouteIsTheLinksOwnNeverAnActiveRoute() = runBlocking {
        val b = base(paired(token = token))
        // Even with a pairing under the same base elsewhere, the request goes to the link's base exactly.
        val link = PairLink(DataPairingFakes.baseOf(b) + "/", code, "S")
        Pairer.pair(FakePlatform(), link)
        val r = b.takeRequest(10, TimeUnit.SECONDS)!!
        assertEquals("/v1/pair", r.path)
        assertSame(Net.client, NetRoute.remote(link.baseUrl).client)
    }
}
