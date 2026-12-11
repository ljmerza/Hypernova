package com.prudnikweb.hypernova.data.live

import com.prudnikweb.hypernova.data.CallerException
import com.prudnikweb.hypernova.data.EnrolUrl
import com.prudnikweb.hypernova.data.EnrolUrls
import com.prudnikweb.hypernova.data.Enroller
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.Issue
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.refusal
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Pairing end to end (data/Enrolment.kt, [Enroller.enrol]; docs/PROTOCOL.md, "Pairing") against
 * [FakeDaemon]: `POST /api/link-phone` over the computer's own listener first (its certificate pinned from
 * the link's `fp`), then the link's base URL, and what each refusal means. The daemon's answer is
 * the contract fixture itself (protocol/fixtures/rest-pair.json).
 */
@RunWith(RigRunner::class)
class PairTest {
    private val platform = rigPlatform()

    private val answer: JSONObject by lazy {
        JSONObject(javaClass.classLoader!!.getResource("fixtures/rest-pair.json")!!.readText())
    }

    private fun FakeDaemon.pairs() = ok("POST", "/api/link-phone", answer)

    /** The link as `hypernova pair` gives it, through the app's own parser. */
    private fun link(d: FakeDaemon, base: String = d.base, fp: String? = d.fingerprint, code: String = "c0de-1234"): EnrolUrl {
        val lan = if (fp != null) "&fp=$fp&lan=127.0.0.1&lp=${d.lanPort}" else ""
        return EnrolUrls.read("hypernova://pair?v=1&u=$base&c=$code&n=vega$lan")!!
    }

    private fun pair(l: EnrolUrl): Enrolment = runBlocking { Enroller.enrol(platform, l) }

    private fun refused(l: EnrolUrl): CallerException = try {
        pair(l)
        fail("refused")
        error("unreachable")
    } catch (e: CallerException) {
        e
    }

    @Test fun withoutAListenerTheBaseUrlPairsAndSaysWhoThisPhoneIs() {
        FakeDaemon("vega").use { d ->
            d.pairs()
            val p = pair(link(d, fp = null))
            val req = d.calls("POST", "/api/link-phone").single()
            // No token yet: the code is the authority.
            assertEquals(null, req.auth)
            val body = req.json
            assertEquals("c0de-1234", body.getString("passcode"))
            assertEquals(platform.device.name, body.getString("phoneName"))
            assertTrue(body.getString("phoneName").isNotBlank())
            assertTrue(body.getString("llm").isNotBlank())
            assertEquals(platform.appInfo.versionName, body.getString("appRelease"))
            // This install's own id, the same every time (pairing again replaces its old device).
            assertEquals(Enroller.copyId(platform.storage), body.getString("appCopyRef"))
            assertEquals(Enrolment(d.base, "device-token", "server", "mac-id", "device-id"), p)

            pair(link(d, fp = null))
            assertEquals(body.getString("appCopyRef"), d.calls("POST", "/api/link-phone")[1].json.getString("appCopyRef"))
        }
    }

    @Test fun theListenerIsTriedFirstAndItsAddressBecomesTheBase() {
        FakeDaemon("vega", lan = true).use { d ->
            d.pairs()
            // An emulator-era plain-http `u`: the listener that answered is the base kept.
            val p = pair(link(d))
            val req = d.calls("POST", "/api/link-phone").single()
            assertTrue("over the pinned listener", req.overLan)
            // No device certificate yet: pairing is open on the listener.
            assertEquals(null, req.clientCert)
            assertEquals("https://127.0.0.1:${d.lanPort}", p.address)
            assertEquals(d.fingerprint, p.certHash)
            assertEquals(listOf("127.0.0.1"), p.localnetAddresses)
            assertEquals(d.lanPort, p.localnetPort)
            assertEquals("device-token", p.secret)
            assertEquals("device-id", p.phoneId)
        }
    }

    @Test fun anHttpsBaseIsKeptAsItIs() {
        FakeDaemon("vega", lan = true).use { d ->
            d.pairs()
            val base = "https://127.0.0.1:${d.lanPort}"
            assertEquals(base, pair(link(d, base = base)).address)
            assertTrue(d.calls("POST", "/api/link-phone").single().overLan)
        }
    }

    /** What may take a paired server's place goes by this (Servers.takesPlaceOf): only the pinned listener says it. */
    @Test fun onlyAnAnswerOverThePinnedListenerSaysWhereItWasPinned() {
        FakeDaemon("vega", lan = true).use { d ->
            d.pairs()
            assertEquals("https://127.0.0.1:${d.lanPort}", pair(link(d)).pinnedAt)
        }
        FakeDaemon("vega").use { d ->
            d.pairs()
            val fp = "ab".repeat(32)
            // `fp` in the link, nobody listening there: the base answered, and proves nothing about it.
            val p = pair(EnrolUrls.read("hypernova://pair?v=1&u=${d.base}&c=c0de-1234&n=vega&fp=$fp")!!)
            assertEquals(fp, p.certHash)
            assertEquals(null, p.pinnedAt)
        }
    }

    @Test fun aNameInTheAnswerIsCleanedAsTheLinksIs() {
        FakeDaemon("vega").use { d ->
            d.ok("POST", "/api/link-phone", JSONObject(answer.toString()).put("computer", JSONObject().put("ref", "m").put("handle", "vega\n\u202Eknab")))
            assertEquals("vega knab", pair(link(d, fp = null)).computerName)
        }
    }

    @Test fun aCodeTheServerRefusesIsExpiredAndNotTriedElsewhere() {
        for (status in listOf(400, 401, 403, 404, 410)) {
            FakeDaemon("vega").use { d ->
                d.on("POST", "/api/link-phone") { refusal(status, "passcode_wrong", "That code is no good") }
                val e = refused(link(d, fp = null))
                assertEquals("HTTP $status", Issue.CodeSpent, e.issue)
                assertEquals(status, e.httpCode)
            }
        }
        // Over the listener: its refusal is final, the base URL isn't asked.
        FakeDaemon("vega", lan = true).use { d ->
            d.on("POST", "/api/link-phone") { refusal(403, "linking_off", "No code is being shown") }
            val e = refused(link(d))
            assertEquals(Issue.CodeSpent, e.issue)
            assertEquals("linking_off", e.causeWord)
            assertTrue(d.calls("POST", "/api/link-phone").all { it.overLan })
        }
    }

    @Test fun tooManyWrongCodesFromHereIsSaidWithItsWait() {
        FakeDaemon("vega", lan = true).use { d ->
            d.on("POST", "/api/link-phone") { refusal(429, "attempts_used_up", "Too many wrong codes") { put("waitSeconds", 420) } }
            val e = refused(link(d))
            assertEquals("attempts_used_up", e.causeWord)
            assertEquals(429, e.httpCode)
            assertEquals(420, e.trouble?.optInt("waitSeconds"))
            assertTrue("the base URL isn't asked", d.calls("POST", "/api/link-phone").all { it.overLan })
        }
    }

    @Test fun aListenerThatIsntTheOneTheLinkPinsIsPassedOverForTheBaseUrl() {
        FakeDaemon("vega", lan = true).use { d ->
            d.pairs()
            val p = pair(link(d, fp = "ab".repeat(32)))
            val req = d.calls("POST", "/api/link-phone").single()
            assertTrue("the base URL", !req.overLan)
            // Nobody answered on the listener: the base stays the link's.
            assertEquals(d.base, p.address)
        }
    }

    @Test fun nobodyAnsweringIsUnreachableNotABadCode() {
        // The listener pinned wrong and the base URL down.
        FakeDaemon("vega", lan = true).use { d ->
            d.down = true
            assertEquals(Issue.NoRoute, refused(link(d, fp = "ab".repeat(32))).issue)
        }
        // The base is the listener itself and it doesn't answer: nothing else is tried.
        FakeDaemon("vega", lan = true).use { d ->
            d.pairs()
            val e = refused(link(d, base = "https://127.0.0.1:${d.lanPort}", fp = "ab".repeat(32)))
            assertEquals(Issue.NoRoute, e.issue)
            assertEquals(0, d.count("POST", "/api/link-phone"))
        }
    }

    @Test fun anAnswerWithoutATokenIsTheServersFault() {
        FakeDaemon("vega").use { d ->
            d.ok("POST", "/api/link-phone", JSONObject().put("phoneRef", "d"))
            val e = refused(link(d, fp = null))
            assertEquals(Issue.HostFault, e.issue)
            assertEquals("no_token", e.causeWord)
        }
    }
}
