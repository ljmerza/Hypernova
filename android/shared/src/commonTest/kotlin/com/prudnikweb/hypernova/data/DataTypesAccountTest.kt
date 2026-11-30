package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DataTypesAccountTest {

    private fun limit(window: String = "short_window", resetsAt: Long? = null, credits: Boolean = false) =
        Identity.Cap(window, null, resetsAt, null, credits)

    private fun provider(id: String, status: BackendStatus? = null, builtIn: Boolean = false, hasKey: Boolean = true, kind: String = "api") =
        BackendInfo(id, id, kind, null, hasKey, BackendLlms(), builtIn, status)

    private val anthropic = provider("anthropic", builtIn = true, hasKey = false, kind = "anthropic")
    private val trouble = BackendStatus(BackendStatus.KEY_REFUSED, "bad", null)

    @Test fun accountDefaults() {
        val a = Identity()
        assertEquals("fine", a.condition); assertEquals("anthropic", a.backendRef)
        assertNull(a.tier); assertNull(a.cap); assertNull(a.cause); assertNull(a.content); assertNull(a.beganTime)
        assertNull(a.chatRef); assertNull(a.verifiedTime); assertNull(a.signinFlow); assertNull(a.loginExpiresAt)
        assertEquals(Identity(), Identity.Fine)
        assertFalse(Identity.Signin("s", null, false, null).console)
    }

    @Test fun accountConstants() {
        assertEquals("fine", Identity.FINE)
        assertEquals("capped", Identity.CAPPED)
        assertEquals("credit_out", Identity.CREDIT_OUT)
        assertEquals("signed_out", Identity.SIGNED_OUT)
        assertEquals("plan_absent", Identity.PLAN_ABSENT)
        assertEquals("paused_now", Identity.PAUSED_NOW)
        assertEquals("unclear", Identity.UNCLEAR)
    }

    @Test fun okNeedsYouEclipsed() {
        data class Row(val state: String, val ok: Boolean, val needs: Boolean, val eclipsed: Boolean)
        val rows = listOf(
            Row("fine", true, false, false),
            Row("capped", false, false, false),
            Row("credit_out", false, true, false),
            Row("signed_out", false, true, true),
            Row("plan_absent", false, true, true),
            Row("paused_now", false, true, true),
            Row("unclear", false, false, false),
            Row("FINE", false, false, false),
        )
        for (r in rows) {
            val a = Identity(condition = r.state)
            assertEquals(r.state, r.ok, a.success)
            assertEquals(r.state, r.needs, a.yourMove)
            assertEquals(r.state, r.eclipsed, a.shutOut)
        }
    }

    @Test fun resting() {
        val l = limit(resetsAt = 100L)
        assertSame(l, Identity(condition = Identity.CAPPED, cap = l).capNow(99L))
        assertNull(Identity(condition = Identity.CAPPED, cap = l).capNow(100L))
        assertNull(Identity(condition = Identity.CAPPED, cap = l).capNow(101L))
        val open = limit(resetsAt = null)
        assertSame(open, Identity(condition = Identity.CAPPED, cap = open).capNow(Long.MAX_VALUE))
        assertSame(l, Identity(condition = Identity.CREDIT_OUT, cap = l).capNow(0L))
        assertNull(Identity(condition = Identity.FINE, cap = l).capNow(0L))
        assertNull(Identity(condition = Identity.SIGNED_OUT, cap = l).capNow(0L))
        assertNull(Identity(condition = Identity.CAPPED).capNow(0L))
    }

    @Test fun stopsNewSessions() {
        assertFalse(Identity.Fine.stopsNewChats(0L))
        assertTrue(Identity(condition = Identity.SIGNED_OUT).stopsNewChats(0L))
        assertTrue(Identity(condition = Identity.CREDIT_OUT).stopsNewChats(0L))
        assertTrue(Identity(condition = Identity.CAPPED, cap = limit()).stopsNewChats(0L))
        assertFalse(Identity(condition = Identity.CAPPED, cap = limit(window = "llm_window")).stopsNewChats(0L))
        assertFalse(Identity(condition = Identity.CAPPED, cap = limit(credits = true)).stopsNewChats(0L))
        assertFalse(Identity(condition = Identity.CAPPED, cap = limit(resetsAt = 5L)).stopsNewChats(5L))
        assertFalse(Identity(condition = Identity.CAPPED).stopsNewChats(0L))
    }

    @Test fun modelWindowInNewWord() {
        // Change 5: a model's own limit window is "llm_window"; "model" is now any other window.
        val llm = Identity(condition = Identity.CAPPED, cap = limit(window = "llm_window", resetsAt = 100L))
        assertFalse(llm.stopsNewChats(50L))
        val old = Identity(condition = Identity.CAPPED, cap = limit(window = "model", resetsAt = 100L))
        assertTrue(old.stopsNewChats(50L))
        assertFalse(old.stopsNewChats(100L)) // over at its reset, as any window
        assertSame(anthropic, listOf(anthropic).sparePick(llm, "x", 50L))
        assertNull(listOf(anthropic).sparePick(old, "x", 50L))
        assertEquals("capped:llm_window:100:null", llm.spell)
    }

    @Test fun episode() {
        assertEquals("capped:5", Identity(condition = "capped", beganTime = 5).spell)
        assertEquals("capped:short_window:99:null", Identity(condition = "capped", cap = Identity.Cap("short_window", null, 99, null, false)).spell)
        assertEquals("fine:null:null:null", Identity().spell)
        assertEquals("credit_out:null:null:spent", Identity(condition = "credit_out", cause = "spent").spell)
        assertEquals("fine:3", Identity(beganTime = 3, cause = "r", cap = limit()).spell)
    }

    @Test fun usage() {
        val u = Allowance(0.1f, 0.2f, 1L, 2L)
        assertNull(u.cappedAt); assertNull(u.weekCappedAt)
        assertTrue(u.heard); assertFalse(u.old); assertEquals(emptyList<LlmWeek>(), u.perLlm); assertNull(u.pace)
        assertTrue(u.fiveHourReported); assertTrue(u.weekReported)
        assertFalse(u.capped); assertFalse(u.weekCapped); assertFalse(u.anyCapped)
        u.copy(cappedAt = 0L).let { assertTrue(it.capped); assertFalse(it.weekCapped); assertTrue(it.anyCapped) }
        u.copy(weekCappedAt = 0L).let { assertFalse(it.capped); assertTrue(it.weekCapped); assertTrue(it.anyCapped) }
        u.copy(cappedAt = 1L, weekCappedAt = 1L).let { assertTrue(it.anyCapped) }
    }

    // ── sparePick ──

    private val other = provider("other")

    @Test fun healthyOtherExceptNullSkipsAnthropic() {
        assertSame(other, listOf(anthropic, other).sparePick(Identity.Fine, null, 0L))
        assertNull(listOf(anthropic).sparePick(Identity.Fine, null, 0L))
    }

    @Test fun healthyOtherExceptSet() {
        assertSame(anthropic, listOf(anthropic, other).sparePick(Identity.Fine, "other", 0L))
        assertSame(other, listOf(other, anthropic).sparePick(Identity.Fine, "zzz", 0L))
        assertNull(listOf(other).sparePick(Identity.Fine, "other", 0L))
        assertNull(emptyList<BackendInfo>().sparePick(Identity.Fine, null, 0L))
    }

    @Test fun healthyOtherBuiltInFollowsAccount() {
        val list = listOf(anthropic)
        val limited = Identity(condition = Identity.CAPPED, cap = limit(resetsAt = 100L))
        assertNull(list.sparePick(limited, "x", 50L))
        // The limit is over at its refillTime.
        assertSame(anthropic, list.sparePick(limited, "x", 100L))
        val model = Identity(condition = Identity.CAPPED, cap = limit(window = "llm_window"))
        assertSame(anthropic, list.sparePick(model, "x", 0L))
        val credits = Identity(condition = Identity.CAPPED, cap = limit(credits = true))
        assertSame(anthropic, list.sparePick(credits, "x", 0L))
        assertNull(list.sparePick(Identity(condition = Identity.SIGNED_OUT), "x", 0L))
    }

    @Test fun healthyOtherTroubleAndKeys() {
        assertNull(listOf(provider("t", status = trouble)).sparePick(Identity.Fine, null, 0L))
        assertNull(listOf(anthropic.copy(standing = trouble)).sparePick(Identity.Fine, "x", 0L))
        assertNull(listOf(provider("nk", hasKey = false)).sparePick(Identity.Fine, null, 0L))
        val custom = provider("c", hasKey = false, kind = "self_hosted")
        assertSame(custom, listOf(custom).sparePick(Identity.Fine, null, 0L))
        // A non-built-in provider doesn't care about the account.
        assertSame(other, listOf(other).sparePick(Identity(condition = Identity.SIGNED_OUT), null, 0L))
    }

    @Test fun healthyOtherOrderDecides() {
        val a = provider("a"); val b = provider("b")
        assertSame(a, listOf(a, b).sparePick(Identity.Fine, null, 0L))
        assertSame(b, listOf(b, a).sparePick(Identity.Fine, null, 0L))
        val sick = provider("s", status = trouble)
        assertSame(b, listOf(sick, b, a).sparePick(Identity.Fine, null, 0L))
    }
}
