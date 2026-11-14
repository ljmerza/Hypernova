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
    private val loggedOut = obj("state" to "logged_out", "reason" to "not_logged_in", "since" to BASE)
    private fun limited(since: Long = BASE) = obj("state" to "limited", "since" to since, "limit" to obj("window" to "five_hour", "resetsAt" to BASE + 3_600_000))
    private val ok = obj("state" to "ok", "plan" to "max")

    /** What the host's [AccountWords.notice] says of [a] on the computer named [name], as the state must ask it. */
    private fun StateHarness.expected(a: JSONObject, name: String = "server", claude: JSONObject? = null, codex: JSONObject? = null): Notice? =
        AccountWords.notice(platform.strings, Wire.account(a), name, now(), both = AgentLead.both(ClaudeState.parse(claude), CodexWire.state(codex)))

    /** Off screen, only a notice of kind Account is notified (a plain limit's notification is the background one). */
    private fun StateHarness.offScreen(n: Notice?): List<Notice> = listOfNotNull(n?.takeIf { it.kind == Notice.Kind.Account })

    private fun StateHarness.account(a: JSONObject) = msg(JSONObject().put("t", "account").put("account", a).toString())
    private fun StateHarness.snapWith(a: JSONObject?, claude: JSONObject? = null, sessions: List<JSONObject> = emptyList()) =
        snap(snapshot(sessions, extra = arrayOf("account" to a, "claude" to claude)))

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
        h.snapWith(ok, sessions = listOf(session("s", "idle", "blocked" to obj("kind" to "provider", "text" to "t"))))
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
        h.snapWith(ok, sessions = listOf(session("s", "idle", "blocked" to obj("kind" to "provider", "text" to "t"))))
        val published = h.events.published
        h.account(limited())
        assertEquals(Account.LIMITED, h.state.account.state)
        assertEquals(published + 1, h.events.published)
        assertEquals("the hit fills the meter at once", 1f, h.state.usage.fiveHour, 0f)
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
        val codex = obj("available" to true, "enabled" to true, "connected" to true)
        val claude = obj("available" to true, "version" to "2.1.314")
        h.snap(snapshot(extra = arrayOf("account" to ok, "claude" to claude, "codex" to codex)))
        h.account(loggedOut)
        assertEquals(h.offScreen(h.expected(loggedOut, claude = claude, codex = codex)), h.events.notices)
    }

    @Test fun theNoticeNamesTheComputer() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(mac = StateKit.mac("name" to "build-box"), extra = arrayOf("account" to ok)))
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
        h.account(loggedOut.put("checkedAt", 5))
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
        h.account(JSONObject(loggedOut.toString()).put("checkedAt", 77))
        assertEquals(1, h.events.notices.size)
        // A new stretch is said.
        h.account(JSONObject(loggedOut.toString()).put("since", BASE + 1))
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
        h.snapWith(ok, claude = obj("available" to false))
        h.account(loggedOut)
        assertTrue(h.events.notices.isEmpty())
        assertEquals("the account is still taken", Account.LOGGED_OUT, h.state.account.state)
        // With it back, a new episode is said.
        h.msg("""{"t":"claude","claude":{"available":true}}""")
        h.account(JSONObject(loggedOut.toString()).put("since", BASE + 9))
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
