package com.prudnikweb.hypernova.data.live

import com.prudnikweb.hypernova.data.AccountCalls
import com.prudnikweb.hypernova.data.AccountSwitchAsked
import com.prudnikweb.hypernova.data.AccountsBook
import com.prudnikweb.hypernova.data.AgentSettingRefused
import com.prudnikweb.hypernova.data.LiveSignIn
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Saved accounts' calls through the real hub (docs/PROTOCOL.md, "Saved accounts"): the list as data, a switch that the server asks about first,
 * and the refusals in the server's words. The daemon answers with the contract's own fixtures.
 */
@RunWith(RigRunner::class)
class AccountCallsTest {
    private val daemon = FakeDaemon()
    private val rig by lazy { HubRig(daemon) }
    private val accounts by lazy { AccountCalls(rig.hub) }

    @After fun tearDown() {
        AccountsBook.forget()
        rig.close()
    }

    private fun fixture(name: String): JSONObject = JSONObject(javaClass.classLoader!!.getResource("fixtures/$name.json")!!.readText())

    private fun answer(method: String, path: String, name: String) {
        val f = fixture(name)
        val status = f.optInt("status", 200)
        f.remove("status")
        daemon.on(method, path) { json(status, f) }
    }

    private fun connect() {
        daemon.snapshot = snapshot()
        rig.connect()
    }

    private fun sent(method: String, path: String): JSONObject = JSONObject(daemon.calls(method, path).last().body)

    @Test fun theListIsReadAsDataAndNoTokenIsAskedFor() {
        connect()
        answer("GET", "/api/accounts", "rest-accounts-list")
        val v = rig.call { accounts.list() }.getOrThrow()
        val c = v.of("claude")!!
        assertEquals(LiveSignIn.UNSAVED, c.live.state)
        assertNull(v.of("codex"))
        assertEquals(1, daemon.count("GET", "/api/accounts"))
    }

    @Test fun savingSendsTheNameAndTakesTheWholeAnswer() {
        connect()
        answer("POST", "/api/accounts/claude/save", "rest-accounts-save")
        val c = rig.call { accounts.save("claude", "Home") }.getOrThrow().of("claude")!!
        assertEquals("Home", sent("POST", "/api/accounts/claude/save").getString("name"))
        assertEquals("Home", c.liveAccount!!.name)
    }

    @Test fun aSwitchTheServerAsksAboutComesBackAsItsWordsAndGoesOnWithSure() {
        connect()
        answer("POST", "/api/accounts/claude/switch", "rest-accounts-switch-ask")
        val asked = rig.call { accounts.switchTo("claude", "abc", main = false, sure = false) }.exceptionOrNull()
        assertTrue(asked is AccountSwitchAsked)
        assertTrue((asked as AccountSwitchAsked).words.contains("2 Claude Code sessions are running"))
        assertFalse(sent("POST", "/api/accounts/claude/switch").getBoolean("sure"))
        assertEquals("abc", sent("POST", "/api/accounts/claude/switch").getString("account"))
        answer("POST", "/api/accounts/claude/switch", "rest-accounts-switch-done")
        val done = rig.call { accounts.switchTo("claude", null, main = true, sure = true) }.getOrThrow().of("claude")!!
        assertTrue(sent("POST", "/api/accounts/claude/switch").getBoolean("sure"))
        assertTrue(sent("POST", "/api/accounts/claude/switch").getBoolean("main"))
        assertEquals("Home", done.liveAccount!!.name)
    }

    @Test fun aRefusalArrivesWithItsCodeAndTheServersWords() {
        connect()
        answer("POST", "/api/accounts/claude/remove", "rest-accounts-refused-live")
        val e = rig.call { accounts.remove("claude", "abc") }.exceptionOrNull() as AgentSettingRefused
        assertEquals("live_account", e.code)
        assertTrue(e.message!!.contains("live now"))
        answer("POST", "/api/accounts/claude/rename", "rest-accounts-refused-name-taken")
        assertEquals("name_taken", (rig.call { accounts.rename("claude", "abc", "Home") }.exceptionOrNull() as AgentSettingRefused).code)
    }

    @Test fun aServerWithoutTheRoutesIsOneTheBookCallsTooOld() {
        connect()
        daemon.on("GET", "/api/accounts") { json(404, JSONObject().put("refusal", JSONObject().put("cause", "nothing_there").put("sentence", "Nothing here."))) }
        val r = rig.call { AccountsBook.look(rig.hub) }
        assertTrue(r.isFailure)
        assertTrue(AccountsBook.of(rig.hub)!!.tooOld)
        assertNull(AccountsBook.of(rig.hub)!!.view)
    }

    @Test fun theBookKeepsEachAnswerAndAFailedActionIsOnlyReturned() {
        connect()
        answer("GET", "/api/accounts", "rest-accounts-list")
        rig.call { AccountsBook.look(rig.hub) }
        assertEquals(LiveSignIn.UNSAVED, AccountsBook.of(rig.hub)!!.view!!.of("claude")!!.live.state)
        answer("POST", "/api/accounts/claude/save", "rest-accounts-save")
        rig.call { AccountsBook.act(rig.hub) { it.save("claude", "Home") } }
        assertEquals(LiveSignIn.SAVED, AccountsBook.of(rig.hub)!!.view!!.of("claude")!!.live.state)
        answer("POST", "/api/accounts/claude/remove", "rest-accounts-refused-live")
        val r = rig.call { AccountsBook.act(rig.hub) { it.remove("claude", "x") } }
        assertTrue(r.isFailure)
        val after = AccountsBook.of(rig.hub)!!
        assertNull("an action's failure isn't kept on the list", after.failure)
        assertEquals(LiveSignIn.SAVED, after.view!!.of("claude")!!.live.state)
        assertFalse(after.busy)
    }
}
