package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.LanTrustKit.Clock
import com.prudnikweb.hypernova.data.LanTrustKit.Main
import com.prudnikweb.hypernova.data.LanTrustKit.closeAll
import com.prudnikweb.hypernova.data.LanTrustKit.fp
import com.prudnikweb.hypernova.data.LanTrustKit.log
import com.prudnikweb.hypernova.data.LanTrustKit.pairing
import com.prudnikweb.hypernova.data.LanTrustKit.serverCert
import com.prudnikweb.hypernova.data.LanTrustKit.waitFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.cert.CertificateException
import java.security.cert.X509Certificate

/**
 * CHANGE-7: where a renamed name's word is written as data (a refusal's message the log and the rules file read; an
 * exception's class simple name in a log line), today's word is written and read back as before.
 */
class LanTrustOldWordsTest {
    /** Stands for the host's `CallerException` (the table's new name for `ApiException`): only its simple name counts. */
    private class CallerException(message: String) : RuntimeException(message)

    private fun refusal(chain: Array<X509Certificate>?, pin: String, now: Long): CertificateException {
        try {
            Anchor.trustCheck(pin) { now }.checkServerTrusted(chain, "RSA")
        } catch (e: CertificateException) {
            return e
        }
        fail("the pinned trust manager accepted it")
        throw AssertionError()
    }

    @Test
    fun anchorResult_isWrittenUnderTodaysWord_andReadsBackAsTheRenamedEntries() {
        val a = serverCert(notBefore = 1_000_000L, notAfter = 2_000_000L)
        val b = serverCert(name = "lantrust-other")
        val chain = arrayOf(a.certificate)

        // Written: each renamed entry under its word of today.
        val mismatch = refusal(arrayOf(b.certificate), fp(a), 1_500_000L)
        val stale = refusal(chain, fp(a), 2_000_001L)
        val absent = refusal(null, fp(a), 1_500_000L)
        assertEquals(AnchorResult.Mismatch, Anchor.test(arrayOf(b.certificate), fp(a), 1_500_000L))
        assertEquals("pinned certificate: Wrong", mismatch.message)
        assertEquals(AnchorResult.Stale, Anchor.test(chain, fp(a), 2_000_001L))
        assertEquals("pinned certificate: Expired", stale.message)
        assertEquals(AnchorResult.Absent, Anchor.test(null, fp(a), 1_500_000L))
        assertEquals("pinned certificate: Missing", absent.message)
        assertEquals(AnchorResult.Fine, Anchor.test(chain, fp(a), 1_500_000L))

        // Read back: today's words, as the rules file reads them, are the renamed entries.
        assertEquals(DialResult.AnchorWrong, LaneRules.sortOut(mismatch).first)
        assertEquals(DialResult.AnchorStale, LaneRules.sortOut(stale).first)
        assertEquals(DialResult.AnchorWrong, LaneRules.sortOut(CertificateException("pinned certificate: Wrong")).first)
        assertEquals(DialResult.AnchorStale, LaneRules.sortOut(CertificateException("pinned certificate: Expired")).first)
        // The new entry names are not the stored words: a message carrying one isn't a pin refusal.
        assertNotEquals(DialResult.AnchorWrong, LaneRules.sortOut(CertificateException("pinned certificate: Mismatch")).first)
        assertNotEquals(DialResult.AnchorStale, LaneRules.sortOut(CertificateException("pinned certificate: Stale")).first)
    }

    @Test
    fun aRenamedClassInAVerdictsDetail_showsTodaysName() {
        val (result, detail) = LaneRules.sortOut(CallerException("lantrust boom"))
        assertEquals(DialResult.Broke, result)
        assertEquals("ApiException: lantrust boom", detail)
        // A class the table doesn't rename shows its own name, as today.
        assertEquals("IllegalStateException: lantrust", LaneRules.sortOut(IllegalStateException("lantrust")).second)
    }

    /** Stands for the host's `MoveRefused` (CHANGE-8: the old `SwitchRefused`): only its simple name counts. */
    private class MoveRefused(message: String) : Exception(message)

    /** Named like the table's `Issue` (the old `Problem`), which isn't an exception the table renames. */
    private class Issue(message: String) : Exception(message)

    @Test
    fun onlyTheAppsRenamedExceptions_showTheirOldNames() {
        assertEquals("SwitchRefused: lantrust no", LaneRules.sortOut(MoveRefused("lantrust no")).second)
        assertEquals("Issue: lantrust odd", LaneRules.sortOut(Issue("lantrust odd")).second)
    }

    @Test
    fun aRoundStoppedByARenamedClass_logsTodaysName() {
        DialLog.clear()
        val a = serverCert()
        val watcher = object : NetworkWatcher {
            override fun hasNetwork() = true
            override fun kind(): Carrier = throw CallerException("lantrust watcher broke")
            override fun words() = "Wi-Fi"
            override fun subnets(): List<Pair<String, Int>> = emptyList()
            override fun hotspotGateways(): List<String> = emptyList()
            override fun active(): Any? = "lantrust-net"
            override fun watchLink(onChange: () -> Unit) = Watch { }
            override fun watchRoute(changed: (why: String) -> Unit): Watch? {
                changed("network is Wi-Fi")
                return Watch { }
            }
        }
        val main = Main()
        // Nothing listens there, and the round stops before any probe.
        val router = LocalNetLanes(watcher, Clock(), main.scope, pairing("https://127.0.0.1:9/lantrust", fp(a), 9), { null }) { }
        try {
            main.on { router.begin() }
            waitFor("the round to stop") { log().any { it.category == DialKind.Lane && it.outcome == DialResult.Broke } }
            val stopped = log().filter { it.category == DialKind.Lane && it.outcome == DialResult.Broke }
            assertTrue(stopped.toString(), stopped.all { it.content == "the round stopped: ApiException" })
            assertFalse(log().any { it.content.orEmpty().contains("CallerException") })
            assertEquals(LaneKind.Far, router.category)
        } finally {
            closeAll({ main.on { router.shut() } }, main)
        }
    }
}
