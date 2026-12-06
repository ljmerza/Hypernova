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

    private fun provider(status: BackendStatus? = null, balance: Credit? = null, builtIn: Boolean = false, id: String = "or", name: String = "OpenRouter") =
        BackendInfo(id, name, "openrouter", "https://openrouter.ai/api", true, BackendLlms(), builtIn, status, balance)

    private fun st(state: String, since: Long? = now, resetsAt: Long? = null, budget: Boolean = false) = BackendStatus(state, "t", since, resetsAt, budget)

    private fun bal(remaining: Double? = null, usedToday: Double? = null, freeLeft: Int? = null, freeLimit: Int? = null) =
        Credit(remaining, usedToday, freeLeft, freeLimit, 0L, null)

    // ── Reading ──

    @Test fun checkReader() {
        assertNull(BackendDecode.trial(null))
        assertNull(BackendDecode.trial(JSONObject()))
        assertNull(BackendDecode.trial(JSONObject("""{"condition":" "}""")))
        assertEquals(BackendTrial("fine", "", null, null, 0L), BackendDecode.trial(JSONObject("""{"condition":"fine","llms":"x","credit":"y"}""")))
        val c = BackendDecode.trial(
            JSONObject("""{"condition":"fine","content":"Key works. $4.20 left.","llms":["a"," ",null,"b",3],"credit":{"leftOver":4.2},"verifiedTime":77}"""),
        )!!
        assertEquals(BackendTrial("fine", "Key works. $4.20 left.", listOf("a", "b", "3"), Credit(4.2, null, null, null, 0L, null), 77L), c)
        assertTrue(c.success)
        assertFalse(BackendDecode.trial(JSONObject("""{"condition":"Fine"}"""))!!.success)
        assertEquals(emptyList<String>(), BackendDecode.trial(JSONObject("""{"condition":"key_refused","llms":[]}"""))!!.llms)
        assertEquals(
            listOf("fine", "key_refused", "credit_out", "capped", "nothing_there", "no_route"),
            listOf(BackendTrial.FINE, BackendTrial.KEY_REFUSED, BackendTrial.CREDIT_OUT, BackendTrial.CAPPED, BackendTrial.NOTHING_THERE, BackendTrial.NO_ROUTE),
        )
    }

    @Test fun resumeReader() {
        assertNull(BackendDecode.pickUp(null))
        assertNull(BackendDecode.pickUp(JSONObject("""{"moment":5}""")))
        assertNull(BackendDecode.pickUp(JSONObject("""{"condition":""}""")))
        assertEquals(PickUp("scheduled", 5L, true, true, true, "cap_hit"), BackendDecode.pickUp(JSONObject("""{"condition":"scheduled","moment":5,"actor":"claude","canAbort":true,"canSchedule":"true","because":"cap_hit"}""")))
        assertEquals(PickUp("inactive", null, false, false, false, null), BackendDecode.pickUp(JSONObject("""{"condition":"inactive","moment":0,"actor":"server"}""")))
        assertNull(BackendDecode.pickUp(JSONObject("""{"condition":"inactive","moment":-3}"""))!!.moment)
        val armed = PickUp("scheduled", null, false, false, false, null)
        assertTrue(armed.scheduled); assertFalse(armed.inactive); assertFalse(armed.due)
        assertTrue(armed.copy(condition = PickUp.INACTIVE).inactive)
        assertTrue(armed.copy(condition = PickUp.DUE).due)
        assertFalse(armed.copy(condition = "Due").due)
        assertEquals(listOf("scheduled", "inactive", "due"), listOf(PickUp.SCHEDULED, PickUp.INACTIVE, PickUp.DUE))
    }

    @Test fun balanceReader() {
        assertNull(BackendDecode.credit(null))
        assertEquals(Credit(null, null, null, null, 0L, null), BackendDecode.credit(JSONObject()))
        assertEquals(
            Credit(4.2, 1.1, 37, 50, 9L, "timed_out"),
            BackendDecode.credit(JSONObject("""{"leftOver":4.2,"spentToday":"1.1","freeRemaining":37,"freeCap":50.0,"verifiedTime":9,"trouble":"timed_out"}""")),
        )
        assertEquals(Credit(null, null, null, null, 0L, null), BackendDecode.credit(JSONObject("""{"leftOver":"lots","freeRemaining":true,"verifiedTime":"x"}""")))
    }

    @Test fun statusReader() {
        assertNull(BackendDecode.health(null))
        assertNull(BackendDecode.health(JSONObject("""{"content":"x"}""")))
        assertEquals(BackendStatus("capped", "", null, null, false), BackendDecode.health(JSONObject("""{"condition":"capped","refillTime":0}""")))
        assertEquals(
            BackendStatus("credit_out", "Out", 10L, 20L, true),
            BackendDecode.health(JSONObject("""{"condition":"credit_out","content":"Out","beganTime":10,"refillTime":20,"spendCap":true}""")),
        )
    }

    // ── Chat.onOtherBackend ──

    private fun session(providerId: String?, agent: String = EngineKind.CLAUDE) =
        Chat("h", "s1", "n", "p", ChatState.Resting, "m", "default", "", 0L, backendRef = providerId, engine = agent)

    @Test fun onOtherProvider() {
        assertFalse(session(null).onOtherBackend)
        assertFalse(session("anthropic").onOtherBackend)
        assertTrue(session("or").onOtherBackend)
        assertFalse(session("codex", EngineKind.CODEX).onOtherBackend)
        assertFalse(session("or", EngineKind.CODEX).onOtherBackend)
    }

    // ── Words ──

    @Test fun usd() {
        assertEquals("$4.20", BackendText.dollarText(4.2))
        assertEquals("$0.01", BackendText.dollarText(0.005))
        assertEquals("$1.13", BackendText.dollarText(1.125))
        assertEquals("$0.00", BackendText.dollarText(0.0))
        assertEquals("$0.00", BackendText.dollarText(-3.0))
        assertEquals("$1234.50", BackendText.dollarText(1234.5))
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            assertEquals("$4.20", BackendText.dollarText(4.2))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test fun stateWords() {
        assertEquals("backend_condition_allotment", BackendText.healthText(res, st("credit_out", budget = true)))
        assertEquals("backend_condition_no_funds", BackendText.healthText(res, st("credit_out")))
        assertEquals("backend_condition_invalid_secret", BackendText.healthText(res, st("key_refused")))
        assertEquals("backend_condition_capped", BackendText.healthText(res, st("capped")))
        assertEquals("backend_condition_unresponsive", BackendText.healthText(res, st("unreachable_now")))
        assertEquals("backend_condition_misc", BackendText.healthText(res, st("weird")))
    }

    @Test fun needsYou() {
        assertFalse(BackendText.yourMove(null))
        assertTrue(BackendText.yourMove(st("credit_out")))
        assertTrue(BackendText.yourMove(st("key_refused")))
        assertFalse(BackendText.yourMove(st("capped")))
        assertFalse(BackendText.yourMove(st("unreachable_now")))
    }

    @Test fun capLeft() {
        assertNull(BackendText.roomUnderCap(null, null))
        assertEquals(3.0, BackendText.roomUnderCap(bal(3.0), null)!!, 0.0)
        assertNull(BackendText.roomUnderCap(bal(3.0), st("credit_out")))
        assertEquals(3.0, BackendText.roomUnderCap(bal(3.0), st("credit_out", budget = true))!!, 0.0)
        assertEquals(3.0, BackendText.roomUnderCap(bal(3.0), st("capped"))!!, 0.0)
        assertNull(BackendText.roomUnderCap(bal(), null))
    }

    @Test fun balanceWords() {
        assertNull(BackendText.creditText(res, null))
        assertEquals("wallet_left($4.20)", BackendText.creditText(res, bal(4.2, 1.0, 1, 2)))
        assertEquals("wallet_today($1.10)", BackendText.creditText(res, bal(null, 1.1, 37, 50)))
        assertEquals("wallet_today($1.10)", BackendText.creditText(res, bal(4.2, 1.1), st("credit_out")))
        assertEquals("wallet_gratis(37,50)", BackendText.creditText(res, bal(null, 0.0, 37, 50)))
        assertEquals("wallet_today($0.00)", BackendText.creditText(res, bal(null, 0.0, 37, 0)))
        assertEquals("wallet_today($0.00)", BackendText.creditText(res, bal(null, 0.0, null, 50)))
        assertNull(BackendText.creditText(res, bal(null, null, 37, null)))
        assertNull(BackendText.creditText(res, bal()))
    }

    @Test fun trailWords() {
        val later = now + 60_000
        assertEquals("backend_capped_return(${IdentityText.timeText(res, later, now)})" to true, BackendText.tail(res, provider(st("capped", resetsAt = later)), now))
        assertEquals("backend_condition_capped" to true, BackendText.tail(res, provider(st("capped", resetsAt = now)), now))
        assertEquals("backend_condition_capped" to true, BackendText.tail(res, provider(st("capped")), now))
        assertEquals("backend_condition_no_funds" to true, BackendText.tail(res, provider(st("credit_out"), bal(4.0)), now))
        assertEquals("wallet_left($4.00)" to false, BackendText.tail(res, provider(null, bal(4.0)), now))
        assertNull(BackendText.tail(res, provider(null, null), now))
        assertNull(BackendText.tail(res, provider(null, bal()), now))
    }

    @Test fun sentenceAndTitle() {
        assertEquals("backend_panel_allotment(OR)", BackendText.line(res, "OR", st("credit_out", budget = true)))
        assertEquals("backend_panel_no_funds(OR)", BackendText.line(res, "OR", st("credit_out")))
        assertEquals("backend_is_invalid_secret(OR)", BackendText.line(res, "OR", st("key_refused")))
        assertEquals("backend_panel_capped(OR)", BackendText.line(res, "OR", st("capped")))
        assertEquals("backend_panel_unresponsive(OR)", BackendText.line(res, "OR", st("unreachable_now")))
        assertEquals("backend_panel_misc(OR)", BackendText.line(res, "OR", st("x")))
        assertEquals("stalled_backend(OR)", BackendText.heading(res, "OR", null))
        assertEquals("backend_panel_unresponsive(OR)", BackendText.heading(res, "OR", st("unreachable_now")))
    }

    @Test fun activityWords() {
        val at = now + 120_000
        val plain = HoldUp(HoldUp.BACKEND, "Provider stopped")
        assertEquals("Provider stopped", BackendText.busyWith(res, plain, null, now))
        val armed = plain.copy(pickUp = PickUp("scheduled", at, false, true, true, null))
        assertEquals("Provider stopped", BackendText.busyWith(res, armed, null, now))
        assertEquals("doing_backend_auto(OpenRouter,${IdentityText.timeText(res, at, now)})", BackendText.busyWith(res, armed, provider(st("capped")), now))
        val armedNoAt = plain.copy(pickUp = PickUp("scheduled", null, false, true, true, null))
        assertEquals("backend_panel_capped(OpenRouter)", BackendText.busyWith(res, armedNoAt, provider(st("capped")), now))
        val ready = plain.copy(pickUp = PickUp("due", null, false, false, false, null))
        assertEquals("doing_backend_primed(OpenRouter)", BackendText.busyWith(res, ready, provider(st("capped")), now))
        assertEquals("backend_panel_no_funds(OpenRouter)", BackendText.busyWith(res, plain, provider(st("credit_out")), now))
        assertEquals("doing_backend(OpenRouter)", BackendText.busyWith(res, plain, provider(null), now))
        val off = plain.copy(pickUp = PickUp("inactive", at, false, false, true, null))
        assertEquals("doing_backend(OpenRouter)", BackendText.busyWith(res, off, provider(null), now))
    }

    @Test fun worthNotice() {
        assertFalse(BackendText.worthAlert(st("capped", resetsAt = now + 300_000), now))
        assertFalse(BackendText.worthAlert(st("capped", resetsAt = now + 1), now))
        assertFalse(BackendText.worthAlert(st("capped", resetsAt = now - 1), now))
        assertTrue(BackendText.worthAlert(st("capped", resetsAt = now + 300_001), now))
        assertTrue(BackendText.worthAlert(st("capped"), now))
        assertTrue(BackendText.worthAlert(st("credit_out", resetsAt = now + 1), now))
        assertTrue(BackendText.worthAlert(st("unreachable_now", resetsAt = now + 1), now))
    }

    // ── alert ──

    private fun said(storage: DataApiFakes.Mem): String? = storage.prefs("hypernova").getString("providerNoticed", null)

    @Test fun theSubscriptionNeverNotifies() {
        val m = DataApiFakes.Mem()
        assertNull(BackendText.alert(res, m, null, provider(st("credit_out"), builtIn = true), 2, now))
        assertNull(BackendText.alert(res, m, provider(st("credit_out"), builtIn = true), provider(null, builtIn = true), 2, now))
        assertNull(said(m))
    }

    @Test fun noCreditNotice() {
        val m = DataApiFakes.Mem()
        val n = BackendText.alert(res, m, provider(null), provider(st("credit_out")), 2, now)
        assertEquals(Alert("provider:or", Alert.Sort.Identity, null, "alert_backend_no_funds_heading(OpenRouter)", "alert_backend_no_funds[2](2)"), n)
        assertEquals("or:no_credit:$now", said(m))
        // Said once.
        assertNull(BackendText.alert(res, m, null, provider(st("credit_out")), 2, now))
        // None paused; a budget.
        val b = BackendText.alert(res, m, null, provider(st("credit_out", since = now - 1, budget = true)), 0, now)
        assertEquals(Alert("provider:or", Alert.Sort.Identity, null, "alert_backend_allotment_heading(OpenRouter)", "alert_backend_no_funds_none"), b)
    }

    @Test fun badKeyNotice() {
        val m = DataApiFakes.Mem()
        val n = BackendText.alert(res, m, null, provider(st("key_refused")), 1, now)
        assertEquals(Alert("provider:or", Alert.Sort.Identity, null, "alert_backend_invalid_secret_heading(OpenRouter)", "alert_backend_invalid_secret"), n)
    }

    @Test fun limitedNotice() {
        val m = DataApiFakes.Mem()
        val back = now + 3_600_000
        val n = BackendText.alert(res, m, null, provider(st("capped", resetsAt = back)), 1, now)
        assertEquals(Alert("provider:or", Alert.Sort.Cap, null, "alert_backend_capped_heading(OpenRouter)", "alert_backend_capped(${IdentityText.atTimeText(res, back, now)})"), n)
        val u = BackendText.alert(res, m, null, provider(st("capped", since = null)), 1, now)
        assertEquals(Alert("provider:or", Alert.Sort.Cap, null, "alert_backend_capped_heading(OpenRouter)", "alert_backend_capped_unclear"), u)
        assertEquals("or:limited:$now\nor:limited:null", said(m))
    }

    @Test fun downIsRecordedButSaysNothing() {
        val m = DataApiFakes.Mem()
        assertNull(BackendText.alert(res, m, null, provider(st("unreachable_now")), 1, now))
        assertEquals("or:down:$now", said(m))
        assertNull(BackendText.alert(res, m, null, provider(st("odd", since = now - 5)), 1, now))
        assertEquals("or:down:$now\nor:odd:${now - 5}", said(m))
    }

    @Test fun troubleStepsInOrder() {
        val m = DataApiFakes.Mem()
        // 1. The same state and since as before: nothing new, nothing recorded.
        assertNull(BackendText.alert(res, m, provider(st("key_refused")), provider(st("key_refused")), 1, now))
        assertNull(said(m))
        // A different since is new.
        assertEquals(Alert.Sort.Identity, BackendText.alert(res, m, provider(st("key_refused", since = now - 1)), provider(st("key_refused")), 1, now)!!.category)
        // 2. Old news: more than 10 minutes before now; exactly 10 minutes is still news.
        assertNull(BackendText.alert(res, m, null, provider(st("credit_out", since = now - 600_001)), 1, now))
        assertEquals("or:bad_key:$now", said(m))
        assertEquals(Alert.Sort.Identity, BackendText.alert(res, m, null, provider(st("credit_out", since = now - 600_000)), 1, now)!!.category)
        // 3. A short limit isn't worth a notice, and isn't recorded.
        val m2 = DataApiFakes.Mem()
        assertNull(BackendText.alert(res, m2, null, provider(st("capped", resetsAt = now + 60_000)), 1, now))
        assertNull(said(m2))
        // 4. Already said.
        assertNotNull(BackendText.alert(res, m2, null, provider(st("capped", resetsAt = now + 600_000)), 1, now))
        assertNull(BackendText.alert(res, m2, null, provider(st("capped", resetsAt = now + 900_000)), 1, now))
    }

    private fun assertNotNull(v: Any?) = assertTrue(v != null)

    @Test fun troubleOverNotice() {
        val m = DataApiFakes.Mem()
        val before = provider(st("credit_out", since = 42))
        // No paused sessions, or not no_credit before, or unknown before: nothing.
        assertNull(BackendText.alert(res, m, before, provider(null), 0, now))
        assertNull(BackendText.alert(res, m, provider(st("capped", since = 42)), provider(null), 3, now))
        assertNull(BackendText.alert(res, m, null, provider(null), 3, now))
        assertNull(BackendText.alert(res, m, provider(null), provider(null), 3, now))
        assertNull(said(m))
        val n = BackendText.alert(res, m, before, provider(null), 3, now)
        assertEquals(Alert("provider:or", Alert.Sort.Cap, null, "alert_backend_replying_heading(OpenRouter)", "alert_backend_return"), n)
        assertEquals("or:back:42", said(m))
        assertNull(BackendText.alert(res, m, before, provider(null), 3, now))
        val budget = BackendText.alert(res, m, provider(st("credit_out", since = null, budget = true)), provider(null), 1, now)
        assertEquals(Alert("provider:or", Alert.Sort.Cap, null, "alert_backend_return_heading(OpenRouter)", "alert_backend_return"), budget)
        assertEquals("or:back:42\nor:back:null", said(m))
    }

    @Test fun rememberedThroughANewStorageAsAnEarlierVersionWroteIt() {
        val files = HashMap<String, MutableMap<String, Any?>>()
        // An earlier version's text: blank lines and a trailing newline.
        DataApiFakes.Mem(files).prefs("hypernova").edit().putString("providerNoticed", "x:down:1\n\nor:no_credit:$now\n").apply()
        val fresh = DataApiFakes.Mem(files)
        assertNull(BackendText.alert(res, fresh, null, provider(st("credit_out")), 2, now))
        assertEquals("x:down:1\n\nor:no_credit:$now\n", said(fresh))
        assertNotNull(BackendText.alert(res, fresh, null, provider(st("key_refused")), 2, now))
        assertEquals("x:down:1\nor:no_credit:$now\nor:bad_key:$now", said(DataApiFakes.Mem(files)))
        assertNull(BackendText.alert(res, DataApiFakes.Mem(files), null, provider(st("key_refused")), 2, now))
    }

    @Test fun keepsTheLastTwenty() {
        val m = DataApiFakes.Mem()
        for (i in 0 until 25) {
            assertNotNull(BackendText.alert(res, m, null, provider(st("key_refused", since = now - i)), 1, now))
        }
        val lines = said(m)!!.split("\n")
        assertEquals(20, lines.size)
        assertEquals("or:bad_key:${now - 5}", lines.first())
        assertEquals("or:bad_key:${now - 24}", lines.last())
        // The oldest were forgotten, so they'd be said again.
        assertNotNull(BackendText.alert(res, m, null, provider(st("key_refused", since = now)), 1, now))
        assertNull(BackendText.alert(res, m, null, provider(st("key_refused", since = now - 24)), 1, now))
    }

    @Test fun otherTypes() {
        val p = provider()
        val saved = BackendStored(p, null, true)
        assertEquals(p, saved.backend); assertTrue(saved.secretCleared)
        val r = BackendRejected("address_not_safe", "Use https")
        assertEquals("address_not_safe", r.causeWord); assertEquals("Use https", r.message)
        assertTrue(r is StationException)
    }
}
