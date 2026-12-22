package io.github.ljmerza.nebrio.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * The contract fixtures of saved accounts (daemon/test/contract.test.ts, "saved accounts"), each read by what the app's own code calls for it:
 * [AccountsView.read] and the refusals [AccountCalls] turns into [AccountSwitchAsked] or [AgentSettingRefused]. [ContractTest] adds these to its own checks.
 */
object AccountsContracts {
    private const val T = 1_800_000_000_000L

    private fun refused(o: JSONObject, status: Int, code: String): String {
        assertEquals(status, o.getInt("status"))
        val e = Caller.refusalOf(status, JSONObject().put("refusal", o.getJSONObject("refusal")).toString())
        assertEquals(code, e.causeWord)
        return e.sentence!!.also { assertTrue(it.isNotBlank()) }
    }

    val checks: Map<String, (JSONObject) -> Unit> = mapOf(
        "rest-accounts-list" to { o ->
            val c = AccountsView.read(o).of("claude")!!
            assertTrue(c.isAvailable)
            assertNull(c.why)
            assertTrue(c.accounts.isEmpty())
            assertEquals(LiveSignIn(LiveSignIn.UNSAVED, null, "home@example.com"), c.live)
            assertTrue(c.live.isUnsaved)
        },
        "rest-accounts-save" to { o ->
            val c = AccountsView.read(o).of("claude")!!
            val home = c.accounts.single()
            assertEquals(SavedAccount(home.id, "Home", "home@example.com", isMain = true, isLive = true, savedAt = T), home)
            assertEquals(home, c.main)
            assertEquals(home, c.liveAccount)
            assertEquals(LiveSignIn(LiveSignIn.SAVED, home.id, "home@example.com"), c.live)
        },
        "rest-accounts-switch-done" to { o ->
            val c = AccountsView.read(o).of("claude")!!
            assertEquals(listOf("Home", "Work"), c.accounts.map { it.name })
            assertEquals(listOf(true, false), c.accounts.map { it.isLive })
            assertEquals(listOf(true, false), c.accounts.map { it.isMain })
            assertEquals("work@example.com", c.accounts[1].email)
            assertNotNull(c.liveAccount)
            assertEquals(2, c.running)
        },
        "rest-accounts-switch-ask" to { o ->
            val words = refused(o, 403, AccountCalls.CONFIRM_NEEDED)
            assertTrue(words.contains("from “Work” to “Home”"))
            assertTrue(words.contains("2 Claude Code sessions are running"))
            assertTrue(words.contains("none is stopped or restarted"))
        },
        "rest-accounts-refused-live" to { o -> assertTrue(refused(o, 409, "live_account").contains("“Work”")) },
        "rest-accounts-refused-name-taken" to { o -> assertFalse(refused(o, 409, "name_taken").isEmpty()) },
    )
}
