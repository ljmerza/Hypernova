package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DataTypesAccountTest {

    private fun limit(window: String = "five_hour", resetsAt: Long? = null, credits: Boolean = false) =
        Account.Limit(window, null, resetsAt, null, credits)

    private fun provider(id: String, status: ProviderStatus? = null, builtIn: Boolean = false, hasKey: Boolean = true, kind: String = "api") =
        Provider(id, id, kind, null, hasKey, ProviderModels(), builtIn, status)

    private val anthropic = provider("anthropic", builtIn = true, hasKey = false, kind = "anthropic")
    private val trouble = ProviderStatus(ProviderStatus.BAD_KEY, "bad", null)

    @Test fun accountDefaults() {
        val a = Account()
        assertEquals("ok", a.state); assertEquals("anthropic", a.providerId)
        assertNull(a.plan); assertNull(a.limit); assertNull(a.reason); assertNull(a.text); assertNull(a.since)
        assertNull(a.sessionId); assertNull(a.checkedAt); assertNull(a.login); assertNull(a.loginExpiresAt)
        assertEquals(Account(), Account.Ok)
        assertFalse(Account.Login("s", null, false, null).console)
    }

    @Test fun accountConstants() {
        assertEquals("ok", Account.OK)
        assertEquals("limited", Account.LIMITED)
        assertEquals("no_credit", Account.NO_CREDIT)
        assertEquals("logged_out", Account.LOGGED_OUT)
        assertEquals("no_subscription", Account.NO_SUBSCRIPTION)
        assertEquals("on_hold", Account.ON_HOLD)
        assertEquals("unknown", Account.UNKNOWN)
    }

    @Test fun okNeedsYouEclipsed() {
        data class Row(val state: String, val ok: Boolean, val needs: Boolean, val eclipsed: Boolean)
        val rows = listOf(
            Row("ok", true, false, false),
            Row("limited", false, false, false),
            Row("no_credit", false, true, false),
            Row("logged_out", false, true, true),
            Row("no_subscription", false, true, true),
            Row("on_hold", false, true, true),
            Row("unknown", false, false, false),
            Row("OK", false, false, false),
        )
        for (r in rows) {
            val a = Account(state = r.state)
            assertEquals(r.state, r.ok, a.ok)
            assertEquals(r.state, r.needs, a.needsYou)
            assertEquals(r.state, r.eclipsed, a.eclipsed)
        }
    }

    @Test fun resting() {
        val l = limit(resetsAt = 100L)
        assertSame(l, Account(state = Account.LIMITED, limit = l).resting(99L))
        assertNull(Account(state = Account.LIMITED, limit = l).resting(100L))
        assertNull(Account(state = Account.LIMITED, limit = l).resting(101L))
        val open = limit(resetsAt = null)
        assertSame(open, Account(state = Account.LIMITED, limit = open).resting(Long.MAX_VALUE))
        assertSame(l, Account(state = Account.NO_CREDIT, limit = l).resting(0L))
        assertNull(Account(state = Account.OK, limit = l).resting(0L))
        assertNull(Account(state = Account.LOGGED_OUT, limit = l).resting(0L))
        assertNull(Account(state = Account.LIMITED).resting(0L))
    }

    @Test fun stopsNewSessions() {
        assertFalse(Account.Ok.stopsNewSessions(0L))
        assertTrue(Account(state = Account.LOGGED_OUT).stopsNewSessions(0L))
        assertTrue(Account(state = Account.NO_CREDIT).stopsNewSessions(0L))
        assertTrue(Account(state = Account.LIMITED, limit = limit()).stopsNewSessions(0L))
        assertFalse(Account(state = Account.LIMITED, limit = limit(window = "model")).stopsNewSessions(0L))
        assertFalse(Account(state = Account.LIMITED, limit = limit(credits = true)).stopsNewSessions(0L))
        assertFalse(Account(state = Account.LIMITED, limit = limit(resetsAt = 5L)).stopsNewSessions(5L))
        assertFalse(Account(state = Account.LIMITED).stopsNewSessions(0L))
    }

    @Test fun episode() {
        assertEquals("limited:5", Account(state = "limited", since = 5).episode)
        assertEquals("limited:five_hour:99:null", Account(state = "limited", limit = Account.Limit("five_hour", null, 99, null, false)).episode)
        assertEquals("ok:null:null:null", Account().episode)
        assertEquals("no_credit:null:null:spent", Account(state = "no_credit", reason = "spent").episode)
        assertEquals("ok:3", Account(since = 3, reason = "r", limit = limit()).episode)
    }

    @Test fun usage() {
        val u = Usage(0.1f, 0.2f, 1L, 2L)
        assertNull(u.limitedAt); assertNull(u.weekLimitedAt)
        assertTrue(u.known); assertFalse(u.stale); assertEquals(emptyList<ModelWeek>(), u.models); assertNull(u.rate)
        assertTrue(u.fiveHourReported); assertTrue(u.weekReported)
        assertFalse(u.limited); assertFalse(u.weekLimited); assertFalse(u.anyLimited)
        u.copy(limitedAt = 0L).let { assertTrue(it.limited); assertFalse(it.weekLimited); assertTrue(it.anyLimited) }
        u.copy(weekLimitedAt = 0L).let { assertFalse(it.limited); assertTrue(it.weekLimited); assertTrue(it.anyLimited) }
        u.copy(limitedAt = 1L, weekLimitedAt = 1L).let { assertTrue(it.anyLimited) }
    }

    // ── healthyOther ──

    private val other = provider("other")

    @Test fun healthyOtherExceptNullSkipsAnthropic() {
        assertSame(other, listOf(anthropic, other).healthyOther(Account.Ok, null, 0L))
        assertNull(listOf(anthropic).healthyOther(Account.Ok, null, 0L))
    }

    @Test fun healthyOtherExceptSet() {
        assertSame(anthropic, listOf(anthropic, other).healthyOther(Account.Ok, "other", 0L))
        assertSame(other, listOf(other, anthropic).healthyOther(Account.Ok, "zzz", 0L))
        assertNull(listOf(other).healthyOther(Account.Ok, "other", 0L))
        assertNull(emptyList<Provider>().healthyOther(Account.Ok, null, 0L))
    }

    @Test fun healthyOtherBuiltInFollowsAccount() {
        val list = listOf(anthropic)
        val limited = Account(state = Account.LIMITED, limit = limit(resetsAt = 100L))
        assertNull(list.healthyOther(limited, "x", 50L))
        // The limit is over at its resetsAt.
        assertSame(anthropic, list.healthyOther(limited, "x", 100L))
        val model = Account(state = Account.LIMITED, limit = limit(window = "model"))
        assertSame(anthropic, list.healthyOther(model, "x", 0L))
        val credits = Account(state = Account.LIMITED, limit = limit(credits = true))
        assertSame(anthropic, list.healthyOther(credits, "x", 0L))
        assertNull(list.healthyOther(Account(state = Account.LOGGED_OUT), "x", 0L))
    }

    @Test fun healthyOtherTroubleAndKeys() {
        assertNull(listOf(provider("t", status = trouble)).healthyOther(Account.Ok, null, 0L))
        assertNull(listOf(anthropic.copy(status = trouble)).healthyOther(Account.Ok, "x", 0L))
        assertNull(listOf(provider("nk", hasKey = false)).healthyOther(Account.Ok, null, 0L))
        val custom = provider("c", hasKey = false, kind = "custom")
        assertSame(custom, listOf(custom).healthyOther(Account.Ok, null, 0L))
        // A non-built-in provider doesn't care about the account.
        assertSame(other, listOf(other).healthyOther(Account(state = Account.LOGGED_OUT), null, 0L))
    }

    @Test fun healthyOtherOrderDecides() {
        val a = provider("a"); val b = provider("b")
        assertSame(a, listOf(a, b).healthyOther(Account.Ok, null, 0L))
        assertSame(b, listOf(b, a).healthyOther(Account.Ok, null, 0L))
        val sick = provider("s", status = trouble)
        assertSame(b, listOf(sick, b, a).healthyOther(Account.Ok, null, 0L))
    }
}
