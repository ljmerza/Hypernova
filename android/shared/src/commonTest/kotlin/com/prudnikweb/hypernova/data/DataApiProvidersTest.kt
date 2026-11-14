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
        assertNull(ProviderWire.check(JSONObject("""{"state":" "}""")))
        assertEquals(ProviderCheck("ok", "", null, null, 0L), ProviderWire.check(JSONObject("""{"state":"ok","models":"x","balance":"y"}""")))
        val c = ProviderWire.check(
            JSONObject("""{"state":"ok","text":"Key works. $4.20 left.","models":["a"," ",null,"b",3],"balance":{"remaining":4.2},"checkedAt":77}"""),
        )!!
        assertEquals(ProviderCheck("ok", "Key works. $4.20 left.", listOf("a", "b", "3"), Balance(4.2, null, null, null, 0L, null), 77L), c)
        assertTrue(c.ok)
        assertFalse(ProviderWire.check(JSONObject("""{"state":"OK"}"""))!!.ok)
        assertEquals(emptyList<String>(), ProviderWire.check(JSONObject("""{"state":"bad_key","models":[]}"""))!!.models)
        assertEquals(
            listOf("ok", "bad_key", "no_credit", "limited", "not_found", "unreachable"),
            listOf(ProviderCheck.OK, ProviderCheck.BAD_KEY, ProviderCheck.NO_CREDIT, ProviderCheck.LIMITED, ProviderCheck.NOT_FOUND, ProviderCheck.UNREACHABLE),
        )
    }

    @Test fun resumeReader() {
        assertNull(ProviderWire.resume(null))
        assertNull(ProviderWire.resume(JSONObject("""{"at":5}""")))
        assertNull(ProviderWire.resume(JSONObject("""{"state":""}""")))
        assertEquals(Resume("armed", 5L, true, true, true, "limit"), ProviderWire.resume(JSONObject("""{"state":"armed","at":5,"by":"claude","canCancel":true,"canArm":"true","why":"limit"}""")))
        assertEquals(Resume("off", null, false, false, false, null), ProviderWire.resume(JSONObject("""{"state":"off","at":0,"by":"server"}""")))
        assertNull(ProviderWire.resume(JSONObject("""{"state":"off","at":-3}"""))!!.at)
        val armed = Resume("armed", null, false, false, false, null)
        assertTrue(armed.armed); assertFalse(armed.off); assertFalse(armed.ready)
        assertTrue(armed.copy(state = Resume.OFF).off)
        assertTrue(armed.copy(state = Resume.READY).ready)
        assertFalse(armed.copy(state = "Ready").ready)
        assertEquals(listOf("armed", "off", "ready"), listOf(Resume.ARMED, Resume.OFF, Resume.READY))
    }

    @Test fun balanceReader() {
        assertNull(ProviderWire.balance(null))
        assertEquals(Balance(null, null, null, null, 0L, null), ProviderWire.balance(JSONObject()))
        assertEquals(
            Balance(4.2, 1.1, 37, 50, 9L, "timeout"),
            ProviderWire.balance(JSONObject("""{"remaining":4.2,"usedToday":"1.1","freeLeft":37,"freeLimit":50.0,"checkedAt":9,"error":"timeout"}""")),
        )
        assertEquals(Balance(null, null, null, null, 0L, null), ProviderWire.balance(JSONObject("""{"remaining":"lots","freeLeft":true,"checkedAt":"x"}""")))
    }

    @Test fun statusReader() {
        assertNull(ProviderWire.status(null))
        assertNull(ProviderWire.status(JSONObject("""{"text":"x"}""")))
        assertEquals(ProviderStatus("limited", "", null, null, false), ProviderWire.status(JSONObject("""{"state":"limited","resetsAt":0}""")))
        assertEquals(
            ProviderStatus("no_credit", "Out", 10L, 20L, true),
            ProviderWire.status(JSONObject("""{"state":"no_credit","text":"Out","since":10,"resetsAt":20,"budget":true}""")),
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
        assertEquals("provider_state_budget", ProviderWords.state(res, st("no_credit", budget = true)))
        assertEquals("provider_state_no_credit", ProviderWords.state(res, st("no_credit")))
        assertEquals("provider_state_bad_key", ProviderWords.state(res, st("bad_key")))
        assertEquals("provider_state_limited", ProviderWords.state(res, st("limited")))
        assertEquals("provider_state_down", ProviderWords.state(res, st("down")))
        assertEquals("provider_state_other", ProviderWords.state(res, st("weird")))
    }

    @Test fun needsYou() {
        assertFalse(ProviderWords.needsYou(null))
        assertTrue(ProviderWords.needsYou(st("no_credit")))
        assertTrue(ProviderWords.needsYou(st("bad_key")))
        assertFalse(ProviderWords.needsYou(st("limited")))
        assertFalse(ProviderWords.needsYou(st("down")))
    }

    @Test fun capLeft() {
        assertNull(ProviderWords.capLeft(null, null))
        assertEquals(3.0, ProviderWords.capLeft(bal(3.0), null)!!, 0.0)
        assertNull(ProviderWords.capLeft(bal(3.0), st("no_credit")))
        assertEquals(3.0, ProviderWords.capLeft(bal(3.0), st("no_credit", budget = true))!!, 0.0)
        assertEquals(3.0, ProviderWords.capLeft(bal(3.0), st("limited"))!!, 0.0)
        assertNull(ProviderWords.capLeft(bal(), null))
    }

    @Test fun balanceWords() {
        assertNull(ProviderWords.balance(res, null))
        assertEquals("balance_left($4.20)", ProviderWords.balance(res, bal(4.2, 1.0, 1, 2)))
        assertEquals("balance_today($1.10)", ProviderWords.balance(res, bal(null, 1.1, 37, 50)))
        assertEquals("balance_today($1.10)", ProviderWords.balance(res, bal(4.2, 1.1), st("no_credit")))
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
        assertEquals("provider_state_no_credit" to true, ProviderWords.trail(res, provider(st("no_credit"), bal(4.0)), now))
        assertEquals("balance_left($4.00)" to false, ProviderWords.trail(res, provider(null, bal(4.0)), now))
        assertNull(ProviderWords.trail(res, provider(null, null), now))
        assertNull(ProviderWords.trail(res, provider(null, bal()), now))
    }

    @Test fun sentenceAndTitle() {
        assertEquals("provider_card_budget(OR)", ProviderWords.sentence(res, "OR", st("no_credit", budget = true)))
        assertEquals("provider_card_no_credit(OR)", ProviderWords.sentence(res, "OR", st("no_credit")))
        assertEquals("provider_is_bad_key(OR)", ProviderWords.sentence(res, "OR", st("bad_key")))
        assertEquals("provider_card_limited(OR)", ProviderWords.sentence(res, "OR", st("limited")))
        assertEquals("provider_card_down(OR)", ProviderWords.sentence(res, "OR", st("down")))
        assertEquals("provider_card_other(OR)", ProviderWords.sentence(res, "OR", st("x")))
        assertEquals("blocked_provider(OR)", ProviderWords.title(res, "OR", null))
        assertEquals("provider_card_down(OR)", ProviderWords.title(res, "OR", st("down")))
    }

    @Test fun activityWords() {
        val at = now + 120_000
        val plain = Blocked(Blocked.PROVIDER, "Provider stopped")
        assertEquals("Provider stopped", ProviderWords.activity(res, plain, null, now))
        val armed = plain.copy(resume = Resume("armed", at, false, true, true, null))
        assertEquals("Provider stopped", ProviderWords.activity(res, armed, null, now))
        assertEquals("activity_provider_auto(OpenRouter,${AccountWords.clock(res, at, now)})", ProviderWords.activity(res, armed, provider(st("limited")), now))
        val armedNoAt = plain.copy(resume = Resume("armed", null, false, true, true, null))
        assertEquals("provider_card_limited(OpenRouter)", ProviderWords.activity(res, armedNoAt, provider(st("limited")), now))
        val ready = plain.copy(resume = Resume("ready", null, false, false, false, null))
        assertEquals("activity_provider_ready(OpenRouter)", ProviderWords.activity(res, ready, provider(st("limited")), now))
        assertEquals("provider_card_no_credit(OpenRouter)", ProviderWords.activity(res, plain, provider(st("no_credit")), now))
        assertEquals("activity_provider(OpenRouter)", ProviderWords.activity(res, plain, provider(null), now))
        val off = plain.copy(resume = Resume("off", at, false, false, true, null))
        assertEquals("activity_provider(OpenRouter)", ProviderWords.activity(res, off, provider(null), now))
    }

    @Test fun worthNotice() {
        assertFalse(ProviderWords.worthNotice(st("limited", resetsAt = now + 300_000), now))
        assertFalse(ProviderWords.worthNotice(st("limited", resetsAt = now + 1), now))
        assertFalse(ProviderWords.worthNotice(st("limited", resetsAt = now - 1), now))
        assertTrue(ProviderWords.worthNotice(st("limited", resetsAt = now + 300_001), now))
        assertTrue(ProviderWords.worthNotice(st("limited"), now))
        assertTrue(ProviderWords.worthNotice(st("no_credit", resetsAt = now + 1), now))
        assertTrue(ProviderWords.worthNotice(st("down", resetsAt = now + 1), now))
    }

    // ── notice ──

    private fun said(storage: DataApiFakes.Mem): String? = storage.prefs("hypernova").getString("providerNoticed", null)

    @Test fun theSubscriptionNeverNotifies() {
        val m = DataApiFakes.Mem()
        assertNull(ProviderWords.notice(res, m, null, provider(st("no_credit"), builtIn = true), 2, now))
        assertNull(ProviderWords.notice(res, m, provider(st("no_credit"), builtIn = true), provider(null, builtIn = true), 2, now))
        assertNull(said(m))
    }

    @Test fun noCreditNotice() {
        val m = DataApiFakes.Mem()
        val n = ProviderWords.notice(res, m, provider(null), provider(st("no_credit")), 2, now)
        assertEquals(Notice("provider:or", Notice.Kind.Account, null, "notice_provider_no_credit_title(OpenRouter)", "notice_provider_no_credit[2](2)"), n)
        assertEquals("or:no_credit:$now", said(m))
        // Said once.
        assertNull(ProviderWords.notice(res, m, null, provider(st("no_credit")), 2, now))
        // None paused; a budget.
        val b = ProviderWords.notice(res, m, null, provider(st("no_credit", since = now - 1, budget = true)), 0, now)
        assertEquals(Notice("provider:or", Notice.Kind.Account, null, "notice_provider_budget_title(OpenRouter)", "notice_provider_no_credit_none"), b)
    }

    @Test fun badKeyNotice() {
        val m = DataApiFakes.Mem()
        val n = ProviderWords.notice(res, m, null, provider(st("bad_key")), 1, now)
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
        assertNull(ProviderWords.notice(res, m, null, provider(st("down")), 1, now))
        assertEquals("or:down:$now", said(m))
        assertNull(ProviderWords.notice(res, m, null, provider(st("odd", since = now - 5)), 1, now))
        assertEquals("or:down:$now\nor:odd:${now - 5}", said(m))
    }

    @Test fun troubleStepsInOrder() {
        val m = DataApiFakes.Mem()
        // 1. The same state and since as before: nothing new, nothing recorded.
        assertNull(ProviderWords.notice(res, m, provider(st("bad_key")), provider(st("bad_key")), 1, now))
        assertNull(said(m))
        // A different since is new.
        assertEquals(Notice.Kind.Account, ProviderWords.notice(res, m, provider(st("bad_key", since = now - 1)), provider(st("bad_key")), 1, now)!!.kind)
        // 2. Old news: more than 10 minutes before now; exactly 10 minutes is still news.
        assertNull(ProviderWords.notice(res, m, null, provider(st("no_credit", since = now - 600_001)), 1, now))
        assertEquals("or:bad_key:$now", said(m))
        assertEquals(Notice.Kind.Account, ProviderWords.notice(res, m, null, provider(st("no_credit", since = now - 600_000)), 1, now)!!.kind)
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
        val before = provider(st("no_credit", since = 42))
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
        val budget = ProviderWords.notice(res, m, provider(st("no_credit", since = null, budget = true)), provider(null), 1, now)
        assertEquals(Notice("provider:or", Notice.Kind.Limit, null, "notice_provider_back_title(OpenRouter)", "notice_provider_back"), budget)
        assertEquals("or:back:42\nor:back:null", said(m))
    }

    @Test fun rememberedThroughANewStorageAsAnEarlierVersionWroteIt() {
        val files = HashMap<String, MutableMap<String, Any?>>()
        // An earlier version's text: blank lines and a trailing newline.
        DataApiFakes.Mem(files).prefs("hypernova").edit().putString("providerNoticed", "x:down:1\n\nor:no_credit:$now\n").apply()
        val fresh = DataApiFakes.Mem(files)
        assertNull(ProviderWords.notice(res, fresh, null, provider(st("no_credit")), 2, now))
        assertEquals("x:down:1\n\nor:no_credit:$now\n", said(fresh))
        assertNotNull(ProviderWords.notice(res, fresh, null, provider(st("bad_key")), 2, now))
        assertEquals("x:down:1\nor:no_credit:$now\nor:bad_key:$now", said(DataApiFakes.Mem(files)))
        assertNull(ProviderWords.notice(res, DataApiFakes.Mem(files), null, provider(st("bad_key")), 2, now))
    }

    @Test fun keepsTheLastTwenty() {
        val m = DataApiFakes.Mem()
        for (i in 0 until 25) {
            assertNotNull(ProviderWords.notice(res, m, null, provider(st("bad_key", since = now - i)), 1, now))
        }
        val lines = said(m)!!.split("\n")
        assertEquals(20, lines.size)
        assertEquals("or:bad_key:${now - 5}", lines.first())
        assertEquals("or:bad_key:${now - 24}", lines.last())
        // The oldest were forgotten, so they'd be said again.
        assertNotNull(ProviderWords.notice(res, m, null, provider(st("bad_key", since = now)), 1, now))
        assertNull(ProviderWords.notice(res, m, null, provider(st("bad_key", since = now - 24)), 1, now))
    }

    @Test fun otherTypes() {
        val p = provider()
        val saved = ProviderSaved(p, null, true)
        assertEquals(p, saved.provider); assertTrue(saved.keyDropped)
        val r = ProviderRefused("insecure_url", "Use https")
        assertEquals("insecure_url", r.code); assertEquals("Use https", r.message)
        assertTrue(r is HubException)
    }
}
