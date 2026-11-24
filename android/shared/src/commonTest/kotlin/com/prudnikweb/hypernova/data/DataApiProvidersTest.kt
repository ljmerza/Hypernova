package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class DataApiProvidersTest {
    private val res = DataApiFakes.Res()
    private val now = 1_800_000_000_000L

    private fun provider(status: ProviderStatus? = null, balance: Balance? = null, builtIn: Boolean = false, id: String = "or", name: String = "OpenRouter") =
        Provider(id, name, "openrouter", "https://openrouter.ai/api", true, ProviderModels(), builtIn, status, balance)

    private fun st(state: String, since: Long? = now, resetsAt: Long? = null, budget: Boolean = false) = ProviderStatus(state, "t", since, resetsAt, budget)

    private fun bal(remaining: Double? = null, usedToday: Double? = null, freeLeft: Int? = null, freeLimit: Int? = null) =
        Balance(remaining, usedToday, freeLeft, freeLimit, 0L, null)

    // ── Reading ──

    @Test fun checkReader() {
        assertNull(ProviderWire.check(null))
        assertNull(ProviderWire.check(JSONObject()))
        assertNull(ProviderWire.check(JSONObject("""{"condition":" "}""")))
        assertEquals(ProviderCheck("fine", "", null, null, 0L), ProviderWire.check(JSONObject("""{"condition":"fine","llms":"x","credit":"y"}""")))
        val c = ProviderWire.check(
            JSONObject("""{"condition":"fine","content":"Key works. $4.20 left.","llms":["a"," ",null,"b",3],"credit":{"leftOver":4.2},"verifiedTime":77}"""),
        )!!
        assertEquals(ProviderCheck("fine", "Key works. $4.20 left.", listOf("a", "b", "3"), Balance(4.2, null, null, null, 0L, null), 77L), c)
        assertTrue(c.ok)
        assertFalse(ProviderWire.check(JSONObject("""{"condition":"Fine"}"""))!!.ok)
        assertEquals(emptyList<String>(), ProviderWire.check(JSONObject("""{"condition":"key_refused","llms":[]}"""))!!.models)
        assertEquals(
            listOf("fine", "key_refused", "credit_out", "capped", "nothing_there", "no_route"),
            listOf(ProviderCheck.OK, ProviderCheck.BAD_KEY, ProviderCheck.NO_CREDIT, ProviderCheck.LIMITED, ProviderCheck.NOT_FOUND, ProviderCheck.UNREACHABLE),
        )
    }

    @Test fun resumeReader() {
        assertNull(ProviderWire.resume(null))
        assertNull(ProviderWire.resume(JSONObject("""{"moment":5}""")))
        assertNull(ProviderWire.resume(JSONObject("""{"condition":""}""")))
        assertEquals(Resume("scheduled", 5L, true, true, true, "cap_hit"), ProviderWire.resume(JSONObject("""{"condition":"scheduled","moment":5,"actor":"claude","canAbort":true,"canSchedule":"true","because":"cap_hit"}""")))
        assertEquals(Resume("inactive", null, false, false, false, null), ProviderWire.resume(JSONObject("""{"condition":"inactive","moment":0,"actor":"server"}""")))
        assertNull(ProviderWire.resume(JSONObject("""{"condition":"inactive","moment":-3}"""))!!.at)
        val armed = Resume("scheduled", null, false, false, false, null)
        assertTrue(armed.armed); assertFalse(armed.off); assertFalse(armed.ready)
        assertTrue(armed.copy(state = Resume.OFF).off)
        assertTrue(armed.copy(state = Resume.READY).ready)
        assertFalse(armed.copy(state = "Due").ready)
        assertEquals(listOf("scheduled", "inactive", "due"), listOf(Resume.ARMED, Resume.OFF, Resume.READY))
    }

    @Test fun balanceReader() {
        assertNull(ProviderWire.balance(null))
        assertEquals(Balance(null, null, null, null, 0L, null), ProviderWire.balance(JSONObject()))
        assertEquals(
            Balance(4.2, 1.1, 37, 50, 9L, "timed_out"),
            ProviderWire.balance(JSONObject("""{"leftOver":4.2,"spentToday":"1.1","freeRemaining":37,"freeCap":50.0,"verifiedTime":9,"trouble":"timed_out"}""")),
        )
        assertEquals(Balance(null, null, null, null, 0L, null), ProviderWire.balance(JSONObject("""{"leftOver":"lots","freeRemaining":true,"verifiedTime":"x"}""")))
    }

    @Test fun statusReader() {
        assertNull(ProviderWire.status(null))
        assertNull(ProviderWire.status(JSONObject("""{"content":"x"}""")))
        assertEquals(ProviderStatus("limited", "", null, null, false), ProviderWire.status(JSONObject("""{"condition":"limited","refillTime":0}""")))
        assertEquals(
            ProviderStatus("credit_out", "Out", 10L, 20L, true),
            ProviderWire.status(JSONObject("""{"condition":"credit_out","content":"Out","beganTime":10,"refillTime":20,"spendCap":true}""")),
        )
    }

    // ── Session.onOtherProvider ──

    private fun session(providerId: String?, agent: String = AgentKind.CLAUDE) =
        Session("h", "s1", "n", "p", SessionState.Idle, "m", "default", "", 0L, providerId = providerId, agent = agent)

    @Test fun onOtherProvider() {
        assertFalse(session(null).onOtherProvider)
        assertFalse(session("anthropic").onOtherProvider)
        assertTrue(session("or").onOtherProvider)
        assertFalse(session("codex", AgentKind.CODEX).onOtherProvider)
        assertFalse(session("or", AgentKind.CODEX).onOtherProvider)
    }

    // ── Words ──

    @Test fun usd() {
        assertEquals("$4.20", ProviderWords.usd(4.2))
        assertEquals("$0.01", ProviderWords.usd(0.005))
        assertEquals("$1.13", ProviderWords.usd(1.125))
        assertEquals("$0.00", ProviderWords.usd(0.0))
        assertEquals("$0.00", ProviderWords.usd(-3.0))
        assertEquals("$1234.50", ProviderWords.usd(1234.5))
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            assertEquals("$4.20", ProviderWords.usd(4.2))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test fun stateWords() {
        assertEquals("provider_state_budget", ProviderWords.state(res, st("credit_out", budget = true)))
        assertEquals("provider_state_no_credit", ProviderWords.state(res, st("credit_out")))
        assertEquals("provider_state_bad_key", ProviderWords.state(res, st("key_refused")))
        assertEquals("provider_state_limited", ProviderWords.state(res, st("limited")))
        assertEquals("provider_state_down", ProviderWords.state(res, st("unreachable_now")))
        assertEquals("provider_state_other", ProviderWords.state(res, st("weird")))
    }

    @Test fun needsYou() {
        assertFalse(ProviderWords.needsYou(null))
        assertTrue(ProviderWords.needsYou(st("credit_out")))
        assertTrue(ProviderWords.needsYou(st("key_refused")))
        assertFalse(ProviderWords.needsYou(st("limited")))
        assertFalse(ProviderWords.needsYou(st("unreachable_now")))
    }

    @Test fun capLeft() {
        assertNull(ProviderWords.capLeft(null, null))
        assertEquals(3.0, ProviderWords.capLeft(bal(3.0), null)!!, 0.0)
        assertNull(ProviderWords.capLeft(bal(3.0), st("credit_out")))
        assertEquals(3.0, ProviderWords.capLeft(bal(3.0), st("credit_out", budget = true))!!, 0.0)
        assertEquals(3.0, ProviderWords.capLeft(bal(3.0), st("limited"))!!, 0.0)
        assertNull(ProviderWords.capLeft(bal(), null))
    }

    @Test fun balanceWords() {
        assertNull(ProviderWords.balance(res, null))
        assertEquals("balance_left($4.20)", ProviderWords.balance(res, bal(4.2, 1.0, 1, 2)))
        assertEquals("balance_today($1.10)", ProviderWords.balance(res, bal(null, 1.1, 37, 50)))
        assertEquals("balance_today($1.10)", ProviderWords.balance(res, bal(4.2, 1.1), st("credit_out")))
        assertEquals("balance_free(37,50)", ProviderWords.balance(res, bal(null, 0.0, 37, 50)))
        assertEquals("balance_today($0.00)", ProviderWords.balance(res, bal(null, 0.0, 37, 0)))
        assertEquals("balance_today($0.00)", ProviderWords.balance(res, bal(null, 0.0, null, 50)))
        assertNull(ProviderWords.balance(res, bal(null, null, 37, null)))
        assertNull(ProviderWords.balance(res, bal()))
    }

    @Test fun trailWords() {
        val later = now + 60_000
        assertEquals("provider_limited_back(${AccountWords.clock(res, later, now)})" to true, ProviderWords.trail(res, provider(st("limited", resetsAt = later)), now))
        assertEquals("provider_state_limited" to true, ProviderWords.trail(res, provider(st("limited", resetsAt = now)), now))
        assertEquals("provider_state_limited" to true, ProviderWords.trail(res, provider(st("limited")), now))
        assertEquals("provider_state_no_credit" to true, ProviderWords.trail(res, provider(st("credit_out"), bal(4.0)), now))
        assertEquals("balance_left($4.00)" to false, ProviderWords.trail(res, provider(null, bal(4.0)), now))
        assertNull(ProviderWords.trail(res, provider(null, null), now))
        assertNull(ProviderWords.trail(res, provider(null, bal()), now))
    }

    @Test fun sentenceAndTitle() {
        assertEquals("provider_card_budget(OR)", ProviderWords.sentence(res, "OR", st("credit_out", budget = true)))
        assertEquals("provider_card_no_credit(OR)", ProviderWords.sentence(res, "OR", st("credit_out")))
        assertEquals("provider_is_bad_key(OR)", ProviderWords.sentence(res, "OR", st("key_refused")))
        assertEquals("provider_card_limited(OR)", ProviderWords.sentence(res, "OR", st("limited")))
        assertEquals("provider_card_down(OR)", ProviderWords.sentence(res, "OR", st("unreachable_now")))
        assertEquals("provider_card_other(OR)", ProviderWords.sentence(res, "OR", st("x")))
        assertEquals("blocked_provider(OR)", ProviderWords.title(res, "OR", null))
        assertEquals("provider_card_down(OR)", ProviderWords.title(res, "OR", st("unreachable_now")))
    }

    @Test fun activityWords() {
        val at = now + 120_000
        val plain = Blocked(Blocked.PROVIDER, "Provider stopped")
        assertEquals("Provider stopped", ProviderWords.activity(res, plain, null, now))
        val armed = plain.copy(resume = Resume("scheduled", at, false, true, true, null))
        assertEquals("Provider stopped", ProviderWords.activity(res, armed, null, now))
        assertEquals("activity_provider_auto(OpenRouter,${AccountWords.clock(res, at, now)})", ProviderWords.activity(res, armed, provider(st("limited")), now))
        val armedNoAt = plain.copy(resume = Resume("scheduled", null, false, true, true, null))
        assertEquals("provider_card_limited(OpenRouter)", ProviderWords.activity(res, armedNoAt, provider(st("limited")), now))
        val ready = plain.copy(resume = Resume("due", null, false, false, false, null))
        assertEquals("activity_provider_ready(OpenRouter)", ProviderWords.activity(res, ready, provider(st("limited")), now))
        assertEquals("provider_card_no_credit(OpenRouter)", ProviderWords.activity(res, plain, provider(st("credit_out")), now))
        assertEquals("activity_provider(OpenRouter)", ProviderWords.activity(res, plain, provider(null), now))
        val off = plain.copy(resume = Resume("inactive", at, false, false, true, null))
        assertEquals("activity_provider(OpenRouter)", ProviderWords.activity(res, off, provider(null), now))
    }

    @Test fun worthNotice() {
        assertFalse(ProviderWords.worthNotice(st("limited", resetsAt = now + 300_000), now))
        assertFalse(ProviderWords.worthNotice(st("limited", resetsAt = now + 1), now))
        assertFalse(ProviderWords.worthNotice(st("limited", resetsAt = now - 1), now))
        assertTrue(ProviderWords.worthNotice(st("limited", resetsAt = now + 300_001), now))
        assertTrue(ProviderWords.worthNotice(st("limited"), now))
        assertTrue(ProviderWords.worthNotice(st("credit_out", resetsAt = now + 1), now))
        assertTrue(ProviderWords.worthNotice(st("unreachable_now", resetsAt = now + 1), now))
    }

    // ── notice ──

    private fun said(storage: DataApiFakes.Mem): String? = storage.prefs("hypernova").getString("providerNoticed", null)

    @Test fun theSubscriptionNeverNotifies() {
        val m = DataApiFakes.Mem()
        assertNull(ProviderWords.notice(res, m, null, provider(st("credit_out"), builtIn = true), 2, now))
        assertNull(ProviderWords.notice(res, m, provider(st("credit_out"), builtIn = true), provider(null, builtIn = true), 2, now))
        assertNull(said(m))
    }

    @Test fun noCreditNotice() {
        val m = DataApiFakes.Mem()
        val n = ProviderWords.notice(res, m, provider(null), provider(st("credit_out")), 2, now)
        assertEquals(Notice("provider:or", Notice.Kind.Account, null, "notice_provider_no_credit_title(OpenRouter)", "notice_provider_no_credit[2](2)"), n)
        assertEquals("or:no_credit:$now", said(m))
        // Said once.
        assertNull(ProviderWords.notice(res, m, null, provider(st("credit_out")), 2, now))
        // None paused; a budget.
        val b = ProviderWords.notice(res, m, null, provider(st("credit_out", since = now - 1, budget = true)), 0, now)
        assertEquals(Notice("provider:or", Notice.Kind.Account, null, "notice_provider_budget_title(OpenRouter)", "notice_provider_no_credit_none"), b)
    }

    @Test fun badKeyNotice() {
        val m = DataApiFakes.Mem()
        val n = ProviderWords.notice(res, m, null, provider(st("key_refused")), 1, now)
        assertEquals(Notice("provider:or", Notice.Kind.Account, null, "notice_provider_bad_key_title(OpenRouter)", "notice_provider_bad_key"), n)
    }

    @Test fun limitedNotice() {
        val m = DataApiFakes.Mem()
        val back = now + 3_600_000
        val n = ProviderWords.notice(res, m, null, provider(st("limited", resetsAt = back)), 1, now)
        assertEquals(Notice("provider:or", Notice.Kind.Limit, null, "notice_provider_limited_title(OpenRouter)", "notice_provider_limited(${AccountWords.atClock(res, back, now)})"), n)
        val u = ProviderWords.notice(res, m, null, provider(st("limited", since = null)), 1, now)
        assertEquals(Notice("provider:or", Notice.Kind.Limit, null, "notice_provider_limited_title(OpenRouter)", "notice_provider_limited_unknown"), u)
        assertEquals("or:limited:$now\nor:limited:null", said(m))
    }

    @Test fun downIsRecordedButSaysNothing() {
        val m = DataApiFakes.Mem()
        assertNull(ProviderWords.notice(res, m, null, provider(st("unreachable_now")), 1, now))
        assertEquals("or:down:$now", said(m))
        assertNull(ProviderWords.notice(res, m, null, provider(st("odd", since = now - 5)), 1, now))
        assertEquals("or:down:$now\nor:odd:${now - 5}", said(m))
    }

    @Test fun troubleStepsInOrder() {
        val m = DataApiFakes.Mem()
        // 1. The same state and since as before: nothing new, nothing recorded.
        assertNull(ProviderWords.notice(res, m, provider(st("key_refused")), provider(st("key_refused")), 1, now))
        assertNull(said(m))
        // A different since is new.
        assertEquals(Notice.Kind.Account, ProviderWords.notice(res, m, provider(st("key_refused", since = now - 1)), provider(st("key_refused")), 1, now)!!.kind)
        // 2. Old news: more than 10 minutes before now; exactly 10 minutes is still news.
        assertNull(ProviderWords.notice(res, m, null, provider(st("credit_out", since = now - 600_001)), 1, now))
        assertEquals("or:bad_key:$now", said(m))
        assertEquals(Notice.Kind.Account, ProviderWords.notice(res, m, null, provider(st("credit_out", since = now - 600_000)), 1, now)!!.kind)
        // 3. A short limit isn't worth a notice, and isn't recorded.
        val m2 = DataApiFakes.Mem()
        assertNull(ProviderWords.notice(res, m2, null, provider(st("limited", resetsAt = now + 60_000)), 1, now))
        assertNull(said(m2))
        // 4. Already said.
        assertNotNull(ProviderWords.notice(res, m2, null, provider(st("limited", resetsAt = now + 600_000)), 1, now))
        assertNull(ProviderWords.notice(res, m2, null, provider(st("limited", resetsAt = now + 900_000)), 1, now))
    }

    private fun assertNotNull(v: Any?) = assertTrue(v != null)

    @Test fun troubleOverNotice() {
        val m = DataApiFakes.Mem()
        val before = provider(st("credit_out", since = 42))
        // No paused sessions, or not no_credit before, or unknown before: nothing.
        assertNull(ProviderWords.notice(res, m, before, provider(null), 0, now))
        assertNull(ProviderWords.notice(res, m, provider(st("limited", since = 42)), provider(null), 3, now))
        assertNull(ProviderWords.notice(res, m, null, provider(null), 3, now))
        assertNull(ProviderWords.notice(res, m, provider(null), provider(null), 3, now))
        assertNull(said(m))
        val n = ProviderWords.notice(res, m, before, provider(null), 3, now)
        assertEquals(Notice("provider:or", Notice.Kind.Limit, null, "notice_provider_answering_title(OpenRouter)", "notice_provider_back"), n)
        assertEquals("or:back:42", said(m))
        assertNull(ProviderWords.notice(res, m, before, provider(null), 3, now))
        val budget = ProviderWords.notice(res, m, provider(st("credit_out", since = null, budget = true)), provider(null), 1, now)
        assertEquals(Notice("provider:or", Notice.Kind.Limit, null, "notice_provider_back_title(OpenRouter)", "notice_provider_back"), budget)
        assertEquals("or:back:42\nor:back:null", said(m))
    }

    @Test fun rememberedThroughANewStorageAsAnEarlierVersionWroteIt() {
        val files = HashMap<String, MutableMap<String, Any?>>()
        // An earlier version's text: blank lines and a trailing newline.
        DataApiFakes.Mem(files).prefs("hypernova").edit().putString("providerNoticed", "x:down:1\n\nor:no_credit:$now\n").apply()
        val fresh = DataApiFakes.Mem(files)
        assertNull(ProviderWords.notice(res, fresh, null, provider(st("credit_out")), 2, now))
        assertEquals("x:down:1\n\nor:no_credit:$now\n", said(fresh))
        assertNotNull(ProviderWords.notice(res, fresh, null, provider(st("key_refused")), 2, now))
        assertEquals("x:down:1\nor:no_credit:$now\nor:bad_key:$now", said(DataApiFakes.Mem(files)))
        assertNull(ProviderWords.notice(res, DataApiFakes.Mem(files), null, provider(st("key_refused")), 2, now))
    }

    @Test fun keepsTheLastTwenty() {
        val m = DataApiFakes.Mem()
        for (i in 0 until 25) {
            assertNotNull(ProviderWords.notice(res, m, null, provider(st("key_refused", since = now - i)), 1, now))
        }
        val lines = said(m)!!.split("\n")
        assertEquals(20, lines.size)
        assertEquals("or:bad_key:${now - 5}", lines.first())
        assertEquals("or:bad_key:${now - 24}", lines.last())
        // The oldest were forgotten, so they'd be said again.
        assertNotNull(ProviderWords.notice(res, m, null, provider(st("key_refused", since = now)), 1, now))
        assertNull(ProviderWords.notice(res, m, null, provider(st("key_refused", since = now - 24)), 1, now))
    }

    @Test fun otherTypes() {
        val p = provider()
        val saved = ProviderSaved(p, null, true)
        assertEquals(p, saved.provider); assertTrue(saved.keyDropped)
        val r = ProviderRefused("address_not_safe", "Use https")
        assertEquals("address_not_safe", r.code); assertEquals("Use https", r.message)
        assertTrue(r is HubException)
    }
}
