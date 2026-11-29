package com.prudnikweb.hypernova.data.live

import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.data.Enclosure
import com.prudnikweb.hypernova.data.DraftDocument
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
        EncloseDrafts.claim("s1")
        EncloseDrafts.reclaim("s1")
    }

    private fun connect() {
        daemon.snapshot = snapshot(sessions = listOf(session("s1")), platform = "linux")
        rig.connect()
    }

    private val upload = Enclosure("/home/owner/.local/share/hypernova/attachments/0123456789ab/shot.png", "shot.png", "image/png", 2048)

    private fun box(): List<DraftDocument> {
        val up = DraftDocument(EncloseDrafts.freshId(), "shot.png", true).also { it.upload = upload }
        EncloseDrafts.put("s1", up)
        ServerFiles.add("s1", listOf("/home/owner/projects/app/src/a.kt" to 120L, "/home/owner/projects/app/notes with space.txt" to 8L))
        return EncloseDrafts.claim("s1")
    }

    private fun send(words: String, files: List<DraftDocument>): List<String> {
        val said = ArrayList<String>()
        rig.call {
            sendPrompt(rig.hub, "s1", words, files, false, onSwitch = { said += "switch $it" }, onBusy = { said += "busy $it" }, onFail = { said += "fail $it" })
            Result.success(Unit)
        }
        return said
    }

    @Test fun theDaemonGetsMentionsBeforeTheWordsAndOnlyUploadsAsAttachments() {
        connect()
        daemon.ok("POST", "/api/chats/s1/say", JSONObject().put("chat", session("s1")))
        assertEquals(emptyList<String>(), send("what do these do", box()))
        val body = JSONObject(daemon.calls("POST", "/api/chats/s1/say").single().body)
        assertEquals(
            "@\"/home/owner/projects/app/src/a.kt\" @\"/home/owner/projects/app/notes with space.txt\"\n\nwhat do these do",
            body.getString("content"),
        )
        val sent = body.getJSONArray("uploads")
        assertEquals(1, sent.length())
        assertEquals(upload.location, sent.getString(0))
    }

    /** The hub trims what it sends (and the daemon trims what it gets), so the mentions' space goes: the holder adds one for a prompt ending in a mention. */
    @Test fun withNoWordsOnlyTheMentionsGo() {
        connect()
        daemon.ok("POST", "/api/chats/s1/say", JSONObject().put("chat", session("s1")))
        ServerFiles.add("s1", listOf("/home/owner/projects/app/a.kt" to 1L))
        send("", EncloseDrafts.claim("s1"))
        val body = JSONObject(daemon.calls("POST", "/api/chats/s1/say").single().body)
        assertEquals("@\"/home/owner/projects/app/a.kt\"", body.getString("content"))
        assertFalse("no attachments at all", body.has("uploads") && body.getJSONArray("uploads").length() > 0)
    }

    @Test fun aSendThatFailsGivesBackTheWordsAndTheChipsNotTheMentions() {
        connect()
        daemon.on("POST", "/api/chats/s1/say") { refusal(409, "unsent_text", "There's text in the terminal") { put("unsentText", "half") } }
        val said = send("what do these do", box())
        assertTrue(said.toString(), said.isNotEmpty())
        assertEquals("what do these do", EncloseDrafts.reclaim("s1"))
        val back = EncloseDrafts.forKey("s1")
        assertEquals(listOf("shot.png", "a.kt", "notes with space.txt"), back.map { it.name })
        assertEquals(listOf(false, true, true), back.map { it.onServer })
    }
}
