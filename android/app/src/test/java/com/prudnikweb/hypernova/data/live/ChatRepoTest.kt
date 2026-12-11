package com.prudnikweb.hypernova.data.live

import android.os.Looper
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.refusal
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.ChatCalls
import com.prudnikweb.hypernova.data.WentBack
import com.prudnikweb.hypernova.data.TaskStatus
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * The chat's own calls (ChatRepo; docs/PROTOCOL.md, "Session usage, the to-do list and Rewind") to
 * the computer [Kernel] has paired, answered with the daemon's contract fixtures: the usage strip,
 * the to-do list and Rewind to here, and what each says when it can't.
 */
@RunWith(RobolectricTestRunner::class)
class ChatRepoTest {
    private val daemon = FakeDaemon("vega")

    private fun fixture(name: String): JSONObject =
        JSONObject(javaClass.classLoader!!.getResource("fixtures/$name.json")!!.readText())

    private fun until(what: String, cond: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!cond()) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what")
            Thread.sleep(3)
        }
    }

    @Before fun setUp() {
        AndroidCore.init(RuntimeEnvironment.getApplication())
        daemon.snapshot = snapshot("vega", sessions = listOf(session("s1")), platform = "darwin")
        Kernel.enrolled(Enrolment(daemon.base, "tok-vega", "vega", "m-vega", "dev-1"))
        until("linked") { Kernel.running?.reach?.condition == ReachState.Open }
    }

    @After fun tearDown() {
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        shadowOf(Looper.getMainLooper()).idle()
        daemon.close()
    }

    private fun words(id: Int) = AndroidCore.app.getString(id)

    @Test fun theUsageStripReadsTheSessionsUsage() = runBlocking {
        daemon.ok("GET", "/api/chats/s1/spend", fixture("rest-session-usage"))
        val u = ChatCalls.spend("s1").getOrThrow()
        assertEquals(ChatCalls.readSpend(fixture("rest-session-usage").getJSONObject("spend")), u)
        assertEquals(20_100L, u.units)
        assertEquals("Bearer tok-vega", daemon.calls("GET", "/api/chats/s1/spend").single().auth)
    }

    @Test fun theToDoListReadsClaudesList() = runBlocking {
        daemon.ok("GET", "/api/chats/s1/checklist", fixture("rest-session-todos"))
        val t = ChatCalls.tasks("s1").getOrThrow()
        assertEquals(listOf(TaskStatus.Finished, TaskStatus.Ongoing, TaskStatus.Awaiting), t.map { it.standing })
        assertEquals("Running the tests", t[1].ongoing)
    }

    @Test fun rewindGoesOnInTheNewSessionWithTheMessageForThePromptBox() = runBlocking {
        val f = fixture("rest-session-rewind")
        daemon.ok("POST", "/api/chats/s1/go-back", f)
        val r = ChatCalls.backtrack("s1", "u:abc").getOrThrow()
        assertEquals(WentBack(f.getJSONObject("chat").getString("ref"), "Now make it faster", emptyList()), r)
        assertEquals("u:abc", daemon.calls("POST", "/api/chats/s1/go-back").single().json.getString("postRef"))
    }

    @Test fun aRewindSaysWhenTheEarlierSessionStaysInTheServersWordsOrThatTheServerIsOlder() = runBlocking {
        val f = fixture("rest-session-rewind")
        // The session it replaces is gone: nothing to say.
        daemon.ok("POST", "/api/chats/s1/go-back", f)
        assertEquals(null, ChatCalls.backtrack("s1", "u:abc").getOrThrow().originalStays)
        // A stop that failed: the rewind stands, in the server's words.
        val words = "Rewound. The earlier session’s terminal didn’t close, so it stays on Home too. Your message is back in the box."
        daemon.ok("POST", "/api/chats/s1/go-back", JSONObject(f.toString()).put("originalStays", words))
        assertEquals(words, ChatCalls.backtrack("s1", "u:abc").getOrThrow().originalStays)
        // An older server's answer has no such field, and it left the old session: said, and nothing breaks.
        val older = JSONObject(f.toString()).apply { remove("originalStays") }
        daemon.ok("POST", "/api/chats/s1/go-back", older)
        val r = ChatCalls.backtrack("s1", "u:abc").getOrThrow()
        assertEquals(words(R.string.chat_rewound_older), r.originalStays)
        assertEquals("Now make it faster", r.content)
    }

    @Test fun whatTheyCantDoIsTheServersWordsOrSaysTheServerIsOlder() = runBlocking {
        daemon.on("POST", "/api/chats/s1/go-back") { refusal(409, "needs_opening_words", "That’s where the conversation starts. Start a new session instead.") }
        assertEquals("That’s where the conversation starts. Start a new session instead.", ChatCalls.backtrack("s1", "u:1").exceptionOrNull()?.message)
        // An older Mac has no such route: 404 with no words of its own.
        daemon.on("GET", "/api/chats/s1/spend") { json(404, JSONObject()) }
        assertEquals(words(R.string.thread_fault_old_computer), ChatCalls.spend("s1").exceptionOrNull()?.message)
        daemon.on("GET", "/api/chats/s1/checklist") { refusal(404, "chat_missing", "That session no longer exists.") }
        assertEquals("That session no longer exists.", ChatCalls.tasks("s1").exceptionOrNull()?.message)
        // A rewind answer without a session is the app's own words.
        daemon.ok("POST", "/api/chats/s1/go-back", JSONObject())
        assertEquals(words(R.string.thread_fault_computer), ChatCalls.backtrack("s1", "u:1").exceptionOrNull()?.message)
    }
}
