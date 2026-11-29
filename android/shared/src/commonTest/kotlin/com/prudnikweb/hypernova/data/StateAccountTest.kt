package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.StateKit.BASE
import com.prudnikweb.hypernova.data.StateKit.obj
import com.prudnikweb.hypernova.data.StateKit.session
import com.prudnikweb.hypernova.data.StateKit.snapshot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StateAccountTest {
    private val loggedOut = obj("condition" to "signed_out", "cause" to "signed_out", "beganTime" to BASE)
    private fun limited(since: Long = BASE) = obj("condition" to "capped", "beganTime" to since, "cap" to obj("bucket" to "short_window", "refillTime" to BASE + 3_600_000))
    private val ok = obj("condition" to "fine", "tier" to "max")

    /** What the host's [IdentityText.alert] says of [a] on the computer named [name], as the state must ask it. */
    private fun StateHarness.expected(a: JSONObject, name: String = "server", claude: JSONObject? = null, codex: JSONObject? = null): Alert? =
        IdentityText.alert(platform.strings, Decode.identity(a), name, now(), both = EngineLead.twoEngines(ClaudeFacts.read(claude), CodexDecode.facts(codex)))

    /** Off screen, only a notice of kind Identity is notified (a plain limit's notification is the background one). */
    private fun StateHarness.offScreen(n: Alert?): List<Alert> = listOfNotNull(n?.takeIf { it.category == Alert.Sort.Identity })

    private fun StateHarness.account(a: JSONObject) = msg(JSONObject().put("topic", "identity.changed").put("identity", a).toString())
    private fun StateHarness.snapWith(a: JSONObject?, claude: JSONObject? = null, sessions: List<JSONObject> = emptyList()) =
        snap(snapshot(sessions, extra = arrayOf("identity" to a, "claude" to claude)))

    // 1. accountFine

    @Test fun theFirstWordThatNeedsNothingIsFine() {
        val h = StateHarness()
        h.snapWith(null)
        assertEquals(1, h.events.accountFine)
        h.snapWith(ok)
        assertEquals("not first, and the one before didn't need the owner", 1, h.events.accountFine)
    }

    @Test fun fineAfterTheOwnerWasNeeded() {
        val h = StateHarness()
        h.snapWith(loggedOut)
        assertEquals(0, h.events.accountFine)
        h.account(limited())
        assertEquals("a plain limit needs nothing from the owner", 1, h.events.accountFine)
        h.account(loggedOut)
        h.account(ok)
        assertEquals(2, h.events.accountFine)
    }

    // 2. and 3.

    @Test fun theSameAccountDoesNothingMore() {
        val h = StateHarness()
        h.snapWith(ok, sessions = listOf(session("s", "resting", "heldUp" to obj("cause" to "backend", "content" to "t"))))
        val published = h.events.published
        val usage = h.state.usage
        val account = h.state.account
        h.account(ok)
        assertEquals(published, h.events.published)
        assertTrue(usage === h.state.usage)
        assertTrue(account === h.state.account)
    }

    @Test fun aLiveChangeRebuildsWhenASessionIsBlockedAndWorksOutTheUsage() {
        val h = StateHarness()
        h.snapWith(ok, sessions = listOf(session("s", "resting", "heldUp" to obj("cause" to "backend", "content" to "t"))))
        val published = h.events.published
        h.account(limited())
        assertEquals(Identity.CAPPED, h.state.account.condition)
        assertEquals(published + 1, h.events.published)
        assertEquals("the hit fills the meter at once", 1f, h.state.usage.shortWindow, 0f)
        // No blocked session: no rebuild.
        val h2 = StateHarness()
        h2.snapWith(ok, sessions = listOf(session("s")))
        val p2 = h2.events.published
        h2.account(limited())
        assertEquals(p2, h2.events.published)
    }

    // 4. – 7. The notice.

    @Test fun offScreenAnAccountNoticeIsANotification() {
        val h = StateHarness(visible = false)
        h.snapWith(ok)
        h.account(loggedOut)
        assertEquals(h.offScreen(h.expected(loggedOut)), h.events.notices)
        assertTrue(h.banners().isEmpty())
    }

    @Test fun theNoticeKnowsWhenCodexIsInUseToo() {
        val h = StateHarness(visible = false)
        val codex = obj("present" to true, "isOn" to true, "linked" to true)
        val claude = obj("present" to true, "release" to "2.1.314")
        h.snap(snapshot(extra = arrayOf("identity" to ok, "claude" to claude, "codex" to codex)))
        h.account(loggedOut)
        assertEquals(h.offScreen(h.expected(loggedOut, claude = claude, codex = codex)), h.events.notices)
    }

    @Test fun theNoticeNamesTheComputer() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(mac = StateKit.mac("handle" to "build-box"), extra = arrayOf("identity" to ok)))
        h.account(loggedOut)
        assertEquals(h.offScreen(h.expected(loggedOut, name = "build-box")), h.events.notices)
    }

    @Test fun offScreenAPlainLimitIsNotThisNotification() {
        val h = StateHarness(visible = false)
        h.snapWith(ok)
        h.account(limited())
        assertEquals(h.offScreen(h.expected(limited())), h.events.notices)
        assertTrue(h.banners().isEmpty())
    }

    @Test fun onScreenALiveChangeIsABanner() {
        val h = StateHarness(visible = true)
        h.snapWith(ok)
        h.account(limited())
        assertEquals(listOfNotNull(h.expected(limited())), h.banners())
        assertTrue(h.events.notices.isEmpty())
    }

    @Test fun onScreenASnapshotsAccountIsNoBanner() {
        val h = StateHarness(visible = true)
        h.snapWith(loggedOut)
        assertTrue(h.banners().isEmpty())
        // But the episode is used up: said live later, it isn't said again.
        h.account(loggedOut.put("verifiedTime", 5))
        assertTrue(h.banners().isEmpty())
    }

    @Test fun offScreenASnapshotsAccountIsNotified() {
        val h = StateHarness(visible = false)
        h.snapWith(loggedOut)
        assertEquals(h.offScreen(h.expected(loggedOut)), h.events.notices)
    }

    @Test fun theSameEpisodeIsSaidOnce() {
        val h = StateHarness(visible = false)
        h.snapWith(ok)
        h.account(loggedOut)
        h.account(JSONObject(loggedOut.toString()).put("verifiedTime", 77))
        assertEquals(1, h.events.notices.size)
        // A new stretch is said.
        h.account(JSONObject(loggedOut.toString()).put("beganTime", BASE + 1))
        assertEquals(2, h.events.notices.size)
    }

    @Test fun anEpisodeSaidBeforeIsNotSaidAgainOnTheSameStorage() {
        val first = StateHarness(visible = false)
        first.snapWith(ok)
        first.account(loggedOut)
        val again = StateHarness(visible = false, platform = first.platform, resetGlobals = false)
        again.snapWith(ok)
        again.account(loggedOut)
        assertTrue(again.events.notices.isEmpty())
    }

    @Test fun withoutClaudeCodeNothingIsSaid() {
        val h = StateHarness(visible = false)
        h.snapWith(ok, claude = obj("present" to false))
        h.account(loggedOut)
        assertTrue(h.events.notices.isEmpty())
        assertEquals("the account is still taken", Identity.SIGNED_OUT, h.state.account.condition)
        // With it back, a new episode is said.
        h.msg("""{"topic":"claude.changed","claude":{"present":true}}""")
        h.account(JSONObject(loggedOut.toString()).put("beganTime", BASE + 9))
        assertEquals(1, h.events.notices.size)
    }

    @Test fun okSaysNothing() {
        val h = StateHarness(visible = false)
        h.snapWith(loggedOut)
        h.events.notices.clear()
        h.account(ok)
        assertEquals(h.offScreen(h.expected(ok)), h.events.notices)
    }
}
