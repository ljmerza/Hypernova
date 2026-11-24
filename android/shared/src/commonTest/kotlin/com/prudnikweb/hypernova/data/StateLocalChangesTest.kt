package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.StateKit.approval
import com.prudnikweb.hypernova.data.StateKit.obj
import com.prudnikweb.hypernova.data.StateKit.provider
import com.prudnikweb.hypernova.data.StateKit.session
import com.prudnikweb.hypernova.data.StateKit.snapshot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StateLocalChangesTest {
    private fun ready(): StateHarness = StateHarness().also { it.snap(snapshot(listOf(session("s"), session("t")), listOf(approval("1", "s")))) }

    @Test fun whatTheStateReadsInTheOldNamesIsNoLongerRead() {
        val h = ready()
        val sessions = h.state.sessions
        // An answer's session or account under its old key: none.
        assertNull(h.state.sessionFrom(JSONObject().put("ok", true).put("session", session("s", "busy", "heading" to "Renamed"))))
        assertSame(sessions, h.state.sessions)
        h.state.accountFrom(JSONObject().put("account", obj("condition" to "signed_out", "beganTime" to 5)))
        assertEquals(Account.Ok, h.state.account)
        // A waiting message's old `sessionId` names no session (it still counts in the whole list).
        h.msg("""{"topic":"later.changed","scheduled":[{"ref":"1","sessionId":"s","content":"one"}]}""")
        assertEquals("[]", h.state.deferredJson("s"))
        assertEquals(1, org.json.JSONArray(h.state.scheduledJson()).length())
        // The old usage source doesn't count as the official one; the old limit window is no hit.
        h.msg("""{"topic":"allowance.changed","allowance":{"shortWindow":{"percentUsed":40,"refillTime":${StateKit.BASE + 3_600_000}},"comesFrom":"official"}}""")
        assertEquals(0f, h.state.usage.fiveHour, 0f)
        assertEquals(false, h.state.usage.stale)
        h.msg("""{"topic":"allowance.changed","allowance":{"comesFrom":"stale"}}""")
        assertEquals("the old word for stale", false, h.state.usage.stale)
        h.msg("""{"topic":"allowance.changed","allowance":{"shortWindow":{"percentUsed":40,"refillTime":${StateKit.BASE + 3_600_000}},"comesFrom":"from_anthropic"}}""")
        assertEquals(0.4f, h.state.usage.fiveHour, 1e-6f)
        h.state.accountFrom(JSONObject().put("identity", obj("condition" to "capped", "beganTime" to 5, "cap" to obj("bucket" to "five_hour", "refillTime" to StateKit.BASE + 3_600_000))))
        assertEquals(Account.LIMITED, h.state.account.state)
        assertEquals("five_hour is no 5-hour hit", 0.4f, h.state.usage.fiveHour, 1e-6f)
        h.state.accountFrom(JSONObject().put("identity", obj("condition" to "capped", "beganTime" to 6, "cap" to obj("bucket" to "short_window", "refillTime" to StateKit.BASE + 3_600_000))))
        assertEquals("short_window is", 1f, h.state.usage.fiveHour, 0f)
        // The old approval kinds give the plain approval banner.
        h.visible = true
        h.msg("""{"topic":"permit.opened","permit":${approval("q", "s", "category" to "question")}}""")
        h.msg("""{"topic":"permit.opened","permit":${approval("p", "s", "category" to "plan")}}""")
        assertEquals(listOf(Notice.Kind.Approval, Notice.Kind.Approval), h.banners().filter { it.id in setOf("a:q", "a:p") }.map { it.kind })
    }

    @Test fun sessionFromAnAnswer() {
        val h = ready()
        val published = h.events.published
        val w = h.state.sessionFrom(JSONObject().put("success", true).put("chat", session("s", "busy", "heading" to "Renamed")))
        assertEquals("Renamed", w!!.title)
        assertEquals("Renamed", h.state.session("s")!!.name)
        assertEquals(published + 1, h.events.published)
        assertEquals("s", h.events.updated.single().first.id)
        // A session not known before: stored, no update told.
        h.state.sessionFrom(JSONObject().put("chat", session("n")))
        assertEquals(1, h.events.updated.size)
        assertTrue(h.state.wire("n") != null)
        // None, or one Wire can't read.
        assertNull(h.state.sessionFrom(JSONObject()))
        assertNull(h.state.sessionFrom(JSONObject().put("chat", "x")))
        assertNull(h.state.sessionFrom(JSONObject().put("chat", obj("heading" to "no id"))))
        assertEquals(published + 2, h.events.published)
    }

    @Test fun patchOnlyWhenItDiffers() {
        val h = ready()
        val list = h.state.sessions
        val published = h.events.published
        h.state.patch("s") { it }
        h.state.patch("nope") { it.copy(title = "x") }
        assertSame(list, h.state.sessions)
        assertEquals(published, h.events.published)
        h.state.patch("s") { it.copy(permissionMode = "plan") }
        assertEquals("plan", h.state.session("s")!!.mode)
        assertNotSame(list, h.state.sessions)
        assertEquals(published + 1, h.events.published)
        assertTrue(h.events.updated.isEmpty())
    }

    @Test fun forget() {
        val h = ready()
        h.state.forget("s")
        assertNull(h.state.session("s"))
        assertNull(h.state.wire("s"))
        val list = h.state.sessions
        val published = h.events.published
        h.state.forget("s")
        assertSame(list, h.state.sessions)
        assertEquals(published, h.events.published)
    }

    @Test fun accountFromAnAnswer() {
        val h = ready()
        val loggedOut = obj("condition" to "signed_out", "beganTime" to 5)
        h.state.accountFrom(JSONObject().put("identity", loggedOut))
        val notice = AccountWords.notice(h.platform.strings, Wire.account(loggedOut), "server", h.now(), both = AgentLead.both(null, null))
        assertEquals(Account.LOGGED_OUT, h.state.account.state)
        h.state.accountFrom(JSONObject())
        h.state.accountFrom(JSONObject().put("identity", "x"))
        assertEquals(Account.LOGGED_OUT, h.state.account.state)
        assertEquals(Wire.account(loggedOut), h.state.account)
        assertEquals("live: off screen an Account notice is a notification", listOfNotNull(notice?.takeIf { it.kind == Notice.Kind.Account }), h.events.notices)
    }

    @Test fun loginCancelled() {
        val h = ready()
        val signIn = Wire.account(obj("condition" to "signed_out", "beganTime" to 5, "signinFlow" to obj("condition" to "code_awaited", "link" to "https://claude.ai/x")))
        h.state.message(HubMessage.AccountChanged(signIn))
        assertTrue(h.state.account.login != null)
        h.state.loginCancelled()
        assertEquals(signIn.copy(login = null), h.state.account)
        val account = h.state.account
        h.state.loginCancelled()
        assertSame(account, h.state.account)
    }

    @Test fun simpleSetters() {
        val h = ready()
        h.state.browseChanged(true)
        assertEquals(true, h.state.browseOutsideProjects)
        h.state.debugChanged(ServerDebug(true, 5))
        assertEquals(ServerDebug(true, 5), h.state.serverDebug)
        assertEquals(ServerDebug(true, 5), h.state.mac(true, "local", null).debug)
        h.state.debugChanged(null)
        assertNull(h.state.serverDebug)
        h.state.claudeChanged(ClaudeState(true, "3.0"))
        assertEquals("3.0", h.state.claude!!.version)
    }

    @Test fun providerChangedAndRemoved() {
        val h = ready()
        val published = h.events.published
        val p = Provider("x", "Ex", "custom", null, false, ProviderModels(default = "m"), builtIn = false)
        h.state.providerChanged(p)
        assertEquals(listOf("anthropic", "x"), h.state.providers.map { it.id })
        h.state.providerChanged(p.copy(name = "Aa", builtIn = false))
        h.state.providerChanged(Provider("b", "b", "custom", null, false, ProviderModels(), builtIn = false))
        assertEquals(listOf("anthropic", "x", "b"), h.state.providers.map { it.id })
        assertEquals("Aa", h.state.providers[1].name)
        assertEquals(published + 3, h.events.published)
        h.state.providerRemoved("x")
        assertEquals(listOf("anthropic", "b"), h.state.providers.map { it.id })
        val list = h.state.providers
        h.state.providerRemoved("x")
        assertSame(list, h.state.providers)
    }

    @Test fun mapsAndListsAreNewObjectsAfterAChangeAndTheSameWithout() {
        val h = ready()
        val sessions = h.state.sessions
        val approvals = h.state.approvals
        val resolved = h.state.resolved
        val answered = h.state.answered
        val projects = h.state.projects
        val providers = h.state.providers

        // Nothing changes: the same objects.
        h.snap(snapshot(listOf(session("s"), session("t")), listOf(approval("1", "s"))))
        h.state.unmarkAnswered(listOf("1"))
        h.state.dropApprovals(listOf("zz"))
        h.msg("""{"topic":"workspaces.changed","workspaces":[]}""")
        assertSame(sessions, h.state.sessions)
        assertSame(approvals, h.state.approvals)
        assertSame(resolved, h.state.resolved)
        assertSame(answered, h.state.answered)
        assertSame(projects, h.state.projects)
        assertSame(providers, h.state.providers)

        // Each changes: new objects, and the old ones untouched.
        h.state.markAnswered(listOf("1"), Resolution.Allowed)
        assertNotSame(answered, h.state.answered)
        assertTrue(answered.isEmpty())
        h.msg("""{"topic":"permit.settled","ref":"1","verdict":"grant"}""")
        assertNotSame(approvals, h.state.approvals)
        assertEquals(setOf("1"), approvals.keys)
        assertNotSame(resolved, h.state.resolved)
        assertTrue(resolved.isEmpty())
        assertNotSame("the ask went: the list is new", sessions, h.state.sessions)
        h.msg("""{"topic":"workspaces.changed","workspaces":[{"location":"/p"}]}""")
        assertNotSame(projects, h.state.projects)
        assertTrue(projects.isEmpty())
        h.state.providerChanged(Wire.provider(provider("z")))
        assertNotSame(providers, h.state.providers)
        assertEquals(1, providers.size)
    }
}
