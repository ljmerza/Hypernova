package com.prudnikweb.hypernova.data.live

import com.prudnikweb.hypernova.data.AttachDrafts
import com.prudnikweb.hypernova.data.Attachment
import com.prudnikweb.hypernova.data.DraftFile
import com.prudnikweb.hypernova.data.ServerFiles
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.refusal
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.sendPrompt
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Files picked on the server, on the wire (docs/DECISIONS.md, "Files in Attach"): the prompt the daemon gets carries them as
 * `@"path"` mentions before the words, the form it gives uploads, and never as `attachments`, which it only takes from its own
 * attachments folder. No wire change, so an older daemon reads it the same way.
 */
@RunWith(RigRunner::class)
class ServerFilesSendTest {
    private val daemon = FakeDaemon()
    private val rig by lazy { HubRig(daemon) }

    @After fun tearDown() {
        rig.close()
        AttachDrafts.take("s1")
        AttachDrafts.takeBack("s1")
    }

    private fun connect() {
        daemon.snapshot = snapshot(sessions = listOf(session("s1")), platform = "linux")
        rig.connect()
    }

    private val upload = Attachment("/home/owner/.local/share/hypernova/attachments/0123456789ab/shot.png", "shot.png", "image/png", 2048)

    private fun box(): List<DraftFile> {
        val up = DraftFile(AttachDrafts.nextId(), "shot.png", true).also { it.attachment = upload }
        AttachDrafts.add("s1", up)
        ServerFiles.add("s1", listOf("/home/owner/projects/app/src/a.kt" to 120L, "/home/owner/projects/app/notes with space.txt" to 8L))
        return AttachDrafts.take("s1")
    }

    private fun send(words: String, files: List<DraftFile>): List<String> {
        val said = ArrayList<String>()
        rig.call {
            sendPrompt(rig.hub, "s1", words, files, false, onSwitch = { said += "switch $it" }, onBusy = { said += "busy $it" }, onFail = { said += "fail $it" })
            Result.success(Unit)
        }
        return said
    }

    @Test fun theDaemonGetsMentionsBeforeTheWordsAndOnlyUploadsAsAttachments() {
        connect()
        daemon.ok("POST", "/v1/sessions/s1/prompt", JSONObject().put("session", session("s1")))
        assertEquals(emptyList<String>(), send("what do these do", box()))
        val body = JSONObject(daemon.calls("POST", "/v1/sessions/s1/prompt").single().body)
        assertEquals(
            "@\"/home/owner/projects/app/src/a.kt\" @\"/home/owner/projects/app/notes with space.txt\"\n\nwhat do these do",
            body.getString("text"),
        )
        val sent = body.getJSONArray("attachments")
        assertEquals(1, sent.length())
        assertEquals(upload.path, sent.getString(0))
    }

    /** The hub trims what it sends (and the daemon trims what it gets), so the mentions' space goes: the holder adds one for a prompt ending in a mention. */
    @Test fun withNoWordsOnlyTheMentionsGo() {
        connect()
        daemon.ok("POST", "/v1/sessions/s1/prompt", JSONObject().put("session", session("s1")))
        ServerFiles.add("s1", listOf("/home/owner/projects/app/a.kt" to 1L))
        send("", AttachDrafts.take("s1"))
        val body = JSONObject(daemon.calls("POST", "/v1/sessions/s1/prompt").single().body)
        assertEquals("@\"/home/owner/projects/app/a.kt\"", body.getString("text"))
        assertFalse("no attachments at all", body.has("attachments") && body.getJSONArray("attachments").length() > 0)
    }

    @Test fun aSendThatFailsGivesBackTheWordsAndTheChipsNotTheMentions() {
        connect()
        daemon.on("POST", "/v1/sessions/s1/prompt") { refusal(409, "typing", "There's text in the terminal") { put("pending", "half") } }
        val said = send("what do these do", box())
        assertTrue(said.toString(), said.isNotEmpty())
        assertEquals("what do these do", AttachDrafts.takeBack("s1"))
        val back = AttachDrafts.of("s1")
        assertEquals(listOf("shot.png", "a.kt", "notes with space.txt"), back.map { it.name })
        assertEquals(listOf(false, true, true), back.map { it.onServer })
    }
}
