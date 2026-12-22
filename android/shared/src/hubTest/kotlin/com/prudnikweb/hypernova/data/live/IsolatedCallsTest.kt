package com.prudnikweb.hypernova.data.live

import com.prudnikweb.hypernova.data.AgentSettingRefused
import com.prudnikweb.hypernova.data.ChatOrder
import com.prudnikweb.hypernova.data.BringHow
import com.prudnikweb.hypernova.data.IsolatedAsk
import com.prudnikweb.hypernova.data.Isolation
import com.prudnikweb.hypernova.data.IsolatedCalls
import com.prudnikweb.hypernova.data.IsolatedConfirmAsked
import com.prudnikweb.hypernova.data.ReviewCalls
import com.prudnikweb.hypernova.data.ReviewPart
import com.prudnikweb.hypernova.data.SetupField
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
 * Isolated sessions' calls through the real hub (docs/PROTOCOL.md, "Isolated sessions", "From the apps"): the settings as
 * data, the server's confirms, the end checks and Restore. The daemon answers with the contract's own fixtures.
 */
@RunWith(RigRunner::class)
class IsolatedCallsTest {
    private val daemon = FakeDaemon()
    private val rig by lazy { HubRig(daemon) }
    private val iso by lazy { IsolatedCalls(rig.hub) }

    @After fun tearDown() = rig.close()

    private fun fixture(name: String): JSONObject = JSONObject(javaClass.classLoader!!.getResource("fixtures/$name.json")!!.readText())

    /** A refusal fixture ({status, refusal}) answered with its own status. */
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

    @Test fun theSetupIsReadAsDataWithWhyItIsNotReady() {
        connect()
        answer("GET", IsolatedCalls.SETUP, "rest-isolated-setup")
        val s = rig.call { iso.setup() }.getOrThrow()
        assertFalse(s.isReady)
        assertEquals("isolated_off", s.obstacle)
        assertTrue(s.guidance!!.contains("off"))
        assertEquals(listOf(SetupField.ISOLATED, SetupField.TOKEN, SetupField.IMAGE, SetupField.LOCAL_NETWORK, SetupField.COMMAND, SetupField.NOTE, SetupField.NOTE_MODE, SetupField.LIMIT), s.fields.map { it.field })
        assertEquals("absent", s.field(SetupField.TOKEN)!!.condition)
        assertEquals("hypernova isolated token --setup", s.field(SetupField.TOKEN)!!.invocation)
        assertEquals("hypernova isolated token --setup", s.tokenCommand)
        assertFalse(s.localNetwork)
        assertEquals(SetupField.TOGGLE, s.field(SetupField.LOCAL_NETWORK)!!.widget)
        assertTrue(s.field(SetupField.ISOLATED)!!.wantsConfirm)
    }

    @Test fun turningOnAsksTheServersConfirmThenSendsSure() {
        connect()
        answer("PUT", IsolatedCalls.SETUP, "rest-isolated-setup-confirm")
        val e = rig.call { iso.turnOn(true) }.exceptionOrNull()
        assertTrue(e.toString(), e is IsolatedConfirmAsked)
        assertTrue((e as IsolatedConfirmAsked).words.contains("every permission ask skipped"))
        assertEquals(false, sent("PUT", IsolatedCalls.SETUP).getBoolean("sure"))
        answer("PUT", IsolatedCalls.SETUP, "rest-isolated-setup-local-network")
        rig.call { iso.turnOn(true, sure = true) }.getOrThrow()
        val b = sent("PUT", IsolatedCalls.SETUP)
        assertEquals("isolated", b.getString("field"))
        assertEquals(true, b.getBoolean("setTo"))
        assertEquals(true, b.getBoolean("sure"))
    }

    @Test fun allowingTheLocalNetworkAsksTheServersConfirmThenSendsSure() {
        connect()
        answer("PUT", IsolatedCalls.SETUP, "rest-isolated-setup-local-network-confirm")
        val e = rig.call { iso.allowLocalNetwork(true) }.exceptionOrNull()
        assertTrue(e.toString(), e is IsolatedConfirmAsked)
        assertTrue((e as IsolatedConfirmAsked).words.contains("this server included"))
        assertEquals(false, sent("PUT", IsolatedCalls.SETUP).getBoolean("sure"))
        answer("PUT", IsolatedCalls.SETUP, "rest-isolated-setup-local-network")
        val s = rig.call { iso.allowLocalNetwork(true, sure = true) }.getOrThrow()
        assertTrue(s.localNetwork)
        val b = sent("PUT", IsolatedCalls.SETUP)
        assertEquals(SetupField.LOCAL_NETWORK, b.getString("field"))
        assertEquals(true, b.getBoolean("setTo"))
        assertEquals(true, b.getBoolean("sure"))
        answer("PUT", IsolatedCalls.SETUP, "rest-isolated-setup-wrong")
        val wrong = rig.call { iso.allowLocalNetwork(false) }.exceptionOrNull()
        assertTrue(wrong is AgentSettingRefused)
        assertEquals("setting_wrong", (wrong as AgentSettingRefused).code)
    }

    @Test fun allowingTheServersCommandAsksTheServersConfirmThenSendsSureAndOffAsksNothing() {
        connect()
        answer("PUT", IsolatedCalls.SETUP, "rest-isolated-setup-command-confirm")
        val e = rig.call { iso.allowCommand(true) }.exceptionOrNull()
        assertTrue(e.toString(), e is IsolatedConfirmAsked)
        assertTrue((e as IsolatedConfirmAsked).words.startsWith("Any program running as you on this server"))
        assertEquals(false, sent("PUT", IsolatedCalls.SETUP).getBoolean("sure"))
        answer("PUT", IsolatedCalls.SETUP, "rest-isolated-setup")
        rig.call { iso.allowCommand(true, sure = true) }.getOrThrow()
        val on = sent("PUT", IsolatedCalls.SETUP)
        assertEquals("isolatedCommand", on.getString("field"))
        assertEquals(true, on.getBoolean("setTo"))
        assertEquals(true, on.getBoolean("sure"))
        rig.call { iso.allowCommand(false) }.getOrThrow()
        val off = sent("PUT", IsolatedCalls.SETUP)
        assertEquals(false, off.getBoolean("setTo"))
        assertEquals(false, off.getBoolean("sure"))
    }

    @Test fun theLimitIsSetByItsStopAsANumberOrTheWordAndAnyOtherIsRefusedWithTheServersWords() {
        connect()
        answer("PUT", IsolatedCalls.SETUP, "rest-isolated-setup-limit")
        val s = rig.call { iso.setCommandLimit("3") }.getOrThrow()
        assertEquals("3", s.commandLimit!!.stop)
        val three = sent("PUT", IsolatedCalls.SETUP)
        assertEquals(SetupField.LIMIT, three.getString("field"))
        assertEquals(3, three.get("setTo"))
        assertFalse(three.getBoolean("sure"))
        rig.call { iso.setCommandLimit("unlimited") }.getOrThrow()
        assertEquals("unlimited", sent("PUT", IsolatedCalls.SETUP).get("setTo"))
        answer("PUT", IsolatedCalls.SETUP, "rest-isolated-setup-limit-wrong")
        val wrong = rig.call { iso.setCommandLimit("4") }.exceptionOrNull()
        assertTrue(wrong.toString(), wrong is AgentSettingRefused)
        assertEquals("setting_wrong", (wrong as AgentSettingRefused).code)
        assertTrue(wrong.message!!.contains("1, 3, 5, 10 or unlimited"))
    }

    @Test fun theQueueIsAskedForAndOneIsRemovedByItsId() {
        connect()
        answer("GET", IsolatedCalls.QUEUE, "rest-isolated-queue")
        val waiting = rig.call { iso.queue() }.getOrThrow()
        assertEquals(listOf("q-abc123"), waiting.map { it.id })
        assertEquals("Tidy the parser", waiting.single().task)
        answer("POST", "${IsolatedCalls.QUEUE}/q-abc123/remove", "rest-isolated-queue-remove")
        rig.call { iso.removeQueued("q-abc123") }.getOrThrow()
        assertEquals(1, daemon.calls("POST", "${IsolatedCalls.QUEUE}/q-abc123/remove").size)
        answer("POST", "${IsolatedCalls.QUEUE}/q-abc123/remove", "rest-isolated-queue-remove-unknown")
        val gone = rig.call { iso.removeQueued("q-abc123") }.exceptionOrNull()
        assertTrue(gone.toString(), gone is AgentSettingRefused)
        assertEquals("isolated_queue_unknown", (gone as AgentSettingRefused).code)
    }

    @Test fun aCopyIsReviewedItsFileIsReadAndBringBackAsksFirstThenSendsSure() {
        connect()
        val chat = "00000000-0000-4000-8000-000000000001"
        val review = ReviewCalls(rig.hub)
        val at = ReviewCalls.path(chat)
        answer("GET", at, "rest-isolated-review")
        val r = rig.call { review.review(chat) }.getOrThrow()
        assertEquals("b66a5e0cbf9d", r.head)
        assertEquals(listOf("migrations/0002.sql"), r.flagged.map { it.location })
        // A file's diff is asked by its part and its name, escaped.
        answer("GET", "$at/diff", "rest-isolated-review-diff")
        rig.call { review.diff(chat, ReviewPart.Committed, "migrations/0002.sql") }.getOrThrow()
        assertEquals("part=committed&location=migrations%2F0002.sql", daemon.calls("GET", "$at/diff").single().query)
        // Bring back: asked without sure, the server's ask comes back as its words; then sure, with exactly what was asked before.
        answer("POST", "$at/bring", "rest-isolated-bring-ask")
        val ask = rig.call { review.bring(chat, BringHow.Apply, "/home/me/Work/billing", "ignored", "b66a5e0cbf9d", sure = false) }.exceptionOrNull()
        assertTrue(ask.toString(), ask is IsolatedConfirmAsked)
        assertTrue((ask as IsolatedConfirmAsked).words.contains("1 commit onto main in /home/me/Work/billing"))
        val first = sent("POST", "$at/bring")
        assertEquals(listOf("apply", "/home/me/Work/billing", "b66a5e0cbf9d", false), listOf(first.getString("how"), first.getString("folder"), first.getString("head"), first.getBoolean("sure")))
        assertFalse("a branch name goes only with a new branch", first.has("branch"))
        answer("POST", "$at/bring", "rest-isolated-bring-branch")
        val made = rig.call { review.bring(chat, BringHow.Branch, "/home/me/Work/billing", "tax", "b66a5e0cbf9d", sure = true) }.getOrThrow()
        assertEquals(1, made.count)
        val second = sent("POST", "$at/bring")
        assertEquals(listOf("branch", "tax", true), listOf(second.getString("how"), second.getString("branch"), second.getBoolean("sure")))
        // A refusal is the server's words and code, for the person to read.
        answer("POST", "$at/bring", "rest-isolated-bring-dirty")
        val dirty = rig.call { review.bring(chat, BringHow.Apply, "/home/me/Work/billing", "", "b66a5e0cbf9d", sure = true) }.exceptionOrNull()
        assertTrue(dirty.toString(), dirty is AgentSettingRefused)
        assertEquals("bring_back_dirty", (dirty as AgentSettingRefused).code)
        assertTrue(dirty.message!!.contains("invoice.ts"))
        // The patch is written on the server, and the answer says where.
        answer("POST", "$at/patch", "rest-isolated-review-patch")
        assertEquals(1, rig.call { review.savePatch(chat) }.getOrThrow().files)
    }

    @Test fun tellingAgentsAsksTheServersConfirmThenSendsSureAndOffAsksNothing() {
        connect()
        answer("PUT", IsolatedCalls.SETUP, "rest-isolated-setup-note-confirm")
        val e = rig.call { iso.tellAgents(true) }.exceptionOrNull()
        assertTrue(e.toString(), e is IsolatedConfirmAsked)
        assertTrue((e as IsolatedConfirmAsked).words.startsWith("A short note then goes into the context of every new Claude Code session"))
        assertEquals(false, sent("PUT", IsolatedCalls.SETUP).getBoolean("sure"))
        answer("PUT", IsolatedCalls.SETUP, "rest-isolated-setup")
        rig.call { iso.tellAgents(true, sure = true) }.getOrThrow()
        val on = sent("PUT", IsolatedCalls.SETUP)
        assertEquals("isolatedNote", on.getString("field"))
        assertEquals(true, on.getBoolean("setTo"))
        assertEquals(true, on.getBoolean("sure"))
        rig.call { iso.tellAgents(false) }.getOrThrow()
        val off = sent("PUT", IsolatedCalls.SETUP)
        assertEquals(false, off.getBoolean("setTo"))
        assertEquals(false, off.getBoolean("sure"))
    }

    @Test fun choosingWhatAgentsAreToldAsksFirstThenSendsSure() {
        connect()
        answer("PUT", IsolatedCalls.SETUP, "rest-isolated-setup-note-always-confirm")
        val e = rig.call { iso.chooseNote("always") }.exceptionOrNull()
        assertTrue(e.toString(), e is IsolatedConfirmAsked)
        assertTrue((e as IsolatedConfirmAsked).words.startsWith("Agents will then start other agents by themselves"))
        assertEquals(false, sent("PUT", IsolatedCalls.SETUP).getBoolean("sure"))
        answer("PUT", IsolatedCalls.SETUP, "rest-isolated-setup-note-always")
        val s = rig.call { iso.chooseNote("always", sure = true) }.getOrThrow()
        assertEquals("always", s.noteChoice?.stop)
        val b = sent("PUT", IsolatedCalls.SETUP)
        assertEquals(listOf("isolatedNoteMode", "always", true), listOf(b.getString("field"), b.getString("setTo"), b.getBoolean("sure")))
    }

    @Test fun theImageFromACheckoutIsRefusedInTheServersWords() {
        connect()
        answer("POST", IsolatedCalls.IMAGE, "rest-isolated-image-source")
        val e = rig.call { iso.buildImage(sure = true) }.exceptionOrNull()
        assertTrue(e is AgentSettingRefused)
        assertTrue(e!!.message!!.contains("git checkout"))
    }

    @Test fun endChecksAreReadAndRestoreAsksFirst() {
        connect()
        val path = IsolatedCalls.checksPath("9e1c0a52-4d3b-4f6a-8c21-7b5e9d0f3a14")
        answer("GET", path, "rest-isolated-checks")
        val checks = rig.call { iso.checks("9e1c0a52-4d3b-4f6a-8c21-7b5e9d0f3a14") }.getOrThrow()
        val d = checks.single().directories.single()
        assertEquals("closed", checks.single().cause)
        assertEquals(listOf(".mcp.json", ".claude/skills/tidy/SKILL.md"), d.quarantined.map { it.location })
        assertNull(d.quarantined.first().restoredTime)
        assertEquals("CLAUDE.md", d.claudeMdChanges.single().location)
        assertEquals("Dockerfile", d.watchedChanges.single().location)
        assertFalse(checks.single().isEmpty)
        val at = "$path/k3vq81xz0p/restore"
        answer("POST", at, "rest-isolated-restore-confirm")
        val e = rig.call { iso.restore("9e1c0a52-4d3b-4f6a-8c21-7b5e9d0f3a14", "k3vq81xz0p", d.location, ".claude/skills/tidy/SKILL.md") }.exceptionOrNull()
        assertTrue(e is IsolatedConfirmAsked)
        assertTrue((e as IsolatedConfirmAsked).words.contains("may run code"))
        answer("POST", at, "rest-isolated-restore")
        val after = rig.call { iso.restore("9e1c0a52-4d3b-4f6a-8c21-7b5e9d0f3a14", "k3vq81xz0p", d.location, ".claude/skills/tidy/SKILL.md", sure = true) }.getOrThrow()
        val b = sent("POST", at)
        assertEquals(d.location, b.getString("directory"))
        assertEquals(".claude/skills/tidy/SKILL.md", b.getString("location"))
        assertEquals(true, b.getBoolean("sure"))
        assertTrue(after.single().directories.single().quarantined[1].restoredTime != null)
        answer("POST", at, "rest-isolated-restore-refused")
        assertTrue(rig.call { iso.restore("9e1c0a52-4d3b-4f6a-8c21-7b5e9d0f3a14", "k3vq81xz0p", d.location, ".claude/skills/tidy/SKILL.md", sure = true) }.exceptionOrNull() is AgentSettingRefused)
    }

    /** A start asked isolated sends the four isolated keys after the others; a refusal is the server's sentence. */
    @Test fun anIsolatedStartSendsItsAskAndARefusalIsTheServersWords() {
        connect()
        daemon.ok("POST", "/api/chats", fixture("rest-sessions-start"))
        val ask = IsolatedAsk(Isolation.LAN).withFolder("/home/me/notes").withFolder("/home/me/tools").writable("/home/me/tools", true)
        val order = ChatOrder("/home/me/Projects/app", null, "Tidy the README", null, null, "bypassPermissions", isolated = ask)
        rig.call { rig.hub.begin(order) }.getOrThrow()
        val b = sent("POST", "/api/chats")
        assertEquals(true, b.getBoolean("isIsolated"))
        assertEquals("lan", b.getString("isolatedNetwork"))
        assertEquals(true, b.getBoolean("confirmIsolated"))
        val folders = b.getJSONArray("isolatedFolders")
        assertEquals(listOf("/home/me/notes" to false, "/home/me/tools" to true), (0 until folders.length()).map { folders.getJSONObject(it).let { f -> f.getString("location") to f.getBoolean("isWritable") } })
        // Without an ask the body has none of them.
        rig.call { rig.hub.begin(order.copy(isolated = null)) }.getOrThrow()
        val plain = sent("POST", "/api/chats")
        assertTrue(listOf("isIsolated", "isolatedNetwork", "isolatedFolders", "confirmIsolated").none(plain::has))
        answer("POST", "/api/chats", "rest-sessions-isolated-token-missing")
        val e = rig.call { rig.hub.begin(order) }.exceptionOrNull()
        assertEquals("Isolated sessions have no sign-in yet. Run hypernova isolated token --setup on the server.", e?.message)
    }
}
