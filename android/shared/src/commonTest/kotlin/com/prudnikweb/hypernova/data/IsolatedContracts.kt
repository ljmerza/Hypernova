package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * The contract fixtures of isolated sessions from the apps (daemon/test/contract.test.ts, "isolated sessions from the
 * apps"), each read by what the app's own code calls for it: [IsolatedSetup.read], [EndCheck.readAll] and the refusals
 * [IsolatedCalls] turns into [IsolatedConfirmAsked] or [AgentSettingRefused]. [ContractTest] adds these to its own checks.
 */
object IsolatedContracts {
    private const val T = 1_800_000_000_000L

    /** A refusal fixture ({status, refusal}) as the app reads it: its status, code and the server's sentence. */
    private fun refused(o: JSONObject, status: Int, code: String): String {
        assertEquals(status, o.getInt("status"))
        val e = Caller.refusalOf(status, JSONObject().put("refusal", o.getJSONObject("refusal")).toString())
        assertEquals(code, e.causeWord)
        return e.sentence!!.also { assertTrue(it.isNotBlank()) }
    }

    val checks: Map<String, (JSONObject) -> Unit> = mapOf(
        "rest-isolated-setup" to { o ->
            val s = IsolatedSetup.read(o)
            assertFalse(s.isReady)
            assertEquals("isolated_off", s.obstacle)
            assertTrue(s.guidance!!.contains("hypernova isolated on"))
            assertEquals(listOf(SetupField.ISOLATED, SetupField.TOKEN, SetupField.IMAGE, SetupField.HOST_PORTS), s.fields.map { it.field })
            assertEquals(listOf(SetupField.TOGGLE, SetupField.STATUS, SetupField.STATUS, SetupField.PORTS), s.fields.map { it.widget })
            val toggle = s.field(SetupField.ISOLATED)!!
            assertFalse(toggle.isOn)
            assertTrue(toggle.wantsConfirm)
            val token = s.field(SetupField.TOKEN)!!
            assertEquals("absent", token.condition)
            assertEquals("hypernova isolated token --setup", token.invocation)
            val image = s.field(SetupField.IMAGE)!!
            assertEquals("absent", image.condition)
            assertFalse(image.canBuild)
            assertEquals(listOf(8123), s.field(SetupField.HOST_PORTS)!!.ports)
        },
        "rest-isolated-setup-ports" to { o -> assertEquals(listOf(8123, 1883), IsolatedSetup.read(o).field(SetupField.HOST_PORTS)!!.ports) },
        "rest-isolated-setup-confirm" to { o -> assertTrue(refused(o, 403, "confirm_needed").endsWith("Turn them on?")) },
        "rest-isolated-setup-wrong" to { o -> assertTrue(refused(o, 400, "setting_wrong").contains("65535")) },
        "rest-isolated-image-source" to { o -> assertTrue(refused(o, 409, "isolated_image_source").contains("git checkout")) },
        "rest-isolated-checks" to { o ->
            val c = EndCheck.readAll(o).single()
            assertEquals("k3vq81xz0p", c.ref)
            assertEquals("closed", c.cause)
            val d = c.directories.single()
            assertEquals("/home/me/Projects/app", d.location)
            assertEquals(listOf(SetAside(".mcp.json", "changed", null), SetAside(".claude/skills/tidy/SKILL.md", "new", null)), d.quarantined)
            assertEquals(listOf(".mcp.json"), d.putBack)
            assertEquals(listOf("bin/run"), d.stripped)
            assertEquals(listOf("notes-link"), d.outsideLinks)
            assertEquals(listOf(FileEdit("Dockerfile", "changed")), d.watchedChanges)
            assertEquals(listOf(FileEdit("CLAUDE.md", "changed")), d.claudeMdChanges)
            assertFalse(d.isCut)
            assertFalse(c.isEmpty)
        },
        "rest-isolated-restore-confirm" to { o ->
            val words = refused(o, 403, "confirm_needed")
            assertTrue(words, words.startsWith("Puts .claude/skills/tidy/SKILL.md back into /home/me/Projects/app."))
        },
        "rest-isolated-restore" to { o ->
            val q = EndCheck.readAll(o).single().directories.single().quarantined
            assertNull(q[0].restoredTime)
            assertEquals(T, q[1].restoredTime)
        },
        "rest-isolated-restore-refused" to { o -> refused(o, 409, "restore_refused") },
        "rest-isolated-check-missing" to { o -> refused(o, 404, "check_missing") },
        "rest-sessions-isolated-token-missing" to { o -> assertTrue(refused(o, 409, "isolated_token_missing").contains("hypernova isolated token --setup")) },
    )
}
