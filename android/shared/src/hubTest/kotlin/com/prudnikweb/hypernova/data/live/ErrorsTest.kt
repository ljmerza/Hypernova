package com.prudnikweb.hypernova.data.live

import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Ruling
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.data.DialLog
import com.prudnikweb.hypernova.data.sendPrompt
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.PaidLlm
import com.prudnikweb.hypernova.data.Issue
import com.prudnikweb.hypernova.data.Delivery
import com.prudnikweb.hypernova.data.ChatMoved
import com.prudnikweb.hypernova.data.TtyBusy
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.refusal
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** How the hub takes the daemon's refusals and its absence: 401 unpairs, 409s say why, offline retries. */
@RunWith(RigRunner::class)
class ErrorsTest {
    private val daemon = FakeDaemon()
    private val rig by lazy { HubRig(daemon) }

    @After fun tearDown() = rig.close()

    /** Connected to a Mac (its words are the app's own; a Linux server's: [aLinuxServersHubSaysServerInItsOwnMessages]). */
    private fun connect(vararg sessions: JSONObject, approvals: List<JSONObject> = emptyList()) {
        daemon.snapshot = snapshot(sessions = sessions.toList().ifEmpty { listOf(session("s1")) }, approvals = approvals, platform = "darwin")
        rig.connect()
    }

    private fun words(id: Str) = rig.res.getString(id)

    /**
     * A Linux server's hub words its own messages (toasts, errors, banners) for a server, as the
     * screens around them do (ComputerWords.wordedFor). It once kept the Resources it was made with,
     * the plain Mac ones, until the app restarted.
     */
    @Test fun aLinuxServersHubSaysServerInItsOwnMessages() {
        daemon.snapshot = snapshot(sessions = listOf(session("s1")), platform = "linux")
        rig.connect()
        // The app's words follow the server now (ComputerWords.set from the snapshot)...
        assertTrue(words(Str.problem_unpaired).contains("server"))
        // ...and so should the hub's.
        daemon.on("POST", "/api/chats/s1/retitle") { refusal(401, "not_signed", null) }
        val r = rig.call { rig.hub.renameSession("s1", "x") }
        assertEquals(words(Str.problem_unpaired), r.exceptionOrNull()?.message)
    }

    // ─── 401: the server forgot this phone ───

    @Test fun a401OnTheSnapshotUnpairsAndNothingIsTriedAgain() {
        daemon.unauthorized = true
        rig.hub.start()
        rig.until("unpaired") { rig.hub.reach.condition == ReachState.Unenrolled }
        assertEquals(Issue.Unenrolled, rig.hub.reach.issue)
        // A request already on its way when the 401 came may still land (a probe of the route's last round): let
        // those arrive first, so the count holds every request started before unpairing. The hub's own timers
        // don't move meanwhile (they wait for advance()), so nothing new can start during this wait.
        val asked = landed()
        val tries = attempts()
        rig.advance(5 * 60_000L)
        rig.hub.tryAgain()
        rig.hub.inView(true)
        rig.networkChanged()
        rig.screenOn()
        rig.pump()
        Thread.sleep(150)
        rig.pump()
        assertEquals("no request after unpairing", asked, daemon.requests.size)
        assertEquals("no attempt after unpairing", tries, attempts())
        assertEquals(0, daemon.opened.get())
    }

    /** How many attempts the hub has started at this daemon: each writes "<why>: asking for the snapshot" to the connection log. */
    private fun attempts(): Int {
        val at = ":" + daemon.base.substringAfterLast(':')
        return DialLog.entries().count { it.content?.endsWith(": asking for the snapshot") == true && it.aim?.endsWith(at) == true }
    }

    /** How many requests the daemon has had once none has arrived for 300 ms (at most 5 s). */
    private fun landed(): Int {
        val deadline = System.nanoTime() + 5_000_000_000L
        var seen = daemon.requests.size
        var quietSince = System.nanoTime()
        while (System.nanoTime() < deadline) {
            rig.pump()
            Thread.sleep(20)
            val now = daemon.requests.size
            if (now != seen) { seen = now; quietSince = System.nanoTime() }
            else if (System.nanoTime() - quietSince > 300_000_000L) break
        }
        return seen
    }

    @Test fun a401OnTheSocketUnpairs() {
        daemon.socketStatus = 401
        rig.hub.start()
        rig.until("unpaired") { rig.hub.reach.condition == ReachState.Unenrolled }
        assertEquals(1, daemon.count("GET", "/api/overview"))
    }

    @Test fun a401OnAnActionUnpairs() {
        connect()
        daemon.on("POST", "/api/chats/s1/retitle") { refusal(401, "not_signed", null) }
        val r = rig.call { rig.hub.renameSession("s1", "x") }
        assertTrue(r.isFailure)
        assertEquals(ReachState.Unenrolled, rig.hub.reach.condition)
        assertEquals(words(Str.problem_unpaired), r.exceptionOrNull()?.message)
    }

    @Test fun a401WhileOpeningASessionUnpairs() {
        connect()
        daemon.on("GET", "/api/chats/s1/posts") { refusal(401, "not_signed", null) }
        rig.hub.viewed("s1")
        rig.until("unpaired") { rig.hub.reach.condition == ReachState.Unenrolled }
    }

    // ─── 409s: the daemon says why ───

    @Test fun anApprovalAnsweredElsewhereSaysSoAndCountsAsDone() {
        connect(session("s1", state = "your_turn"), approvals = listOf(approval("a1", "s1")))
        daemon.ok("GET", "/api/chats/s1/posts", JSONObject().put("posts", JSONArray().put(JSONObject().put("ref", "ev").put("category", "permit").put("stamp", 1L).put("permitRef", "a1"))))
        rig.hub.viewed("s1")
        // The waiting approval has its card from the snapshot alone: the history is in when its load is over.
        rig.until("history") { !rig.hub.fetchingPosts("s1") }
        daemon.on("POST", "/api/permits/a1") { refusal(409, "already_resolved", "Already resolved") }
        assertTrue("the widget's Allow is done", rig.call { rig.hub.answerApproval("a1", Ruling.Grant) })
        assertTrue(rig.hub.pendingApprovals.isEmpty())
        assertEquals(listOf(words(Str.err_already_answered)), rig.toasts)
        val card = rig.hub.posts("s1").filterIsInstance<Post.Permit>().single()
        assertEquals("a neutral line until the server's own word", "elsewhere", card.actor ?: card.settled?.let { "elsewhere" })
    }

    @Test fun anAnswerThatFailsComesBackAndSaysSo() {
        connect(session("s1", state = "your_turn"), approvals = listOf(approval("a1", "s1")))
        daemon.on("POST", "/api/permits/a1") { refusal(500, "boom", "The hook is gone") }
        assertTrue(!rig.call { rig.hub.answerApproval("a1", Ruling.Grant) })
        assertEquals(listOf("The hook is gone"), rig.toasts)
        assertEquals(listOf("a1"), rig.hub.waitingAsks("s1").map { it.ref })
    }

    @Test fun aPaidModelAsksFirst() {
        connect(session("s1"))
        daemon.on("POST", "/api/chats/s1/llm") { refusal(409, "paid_needs_ok", "Opus via OpenRouter costs money. Switch?") }
        val e = rig.call { rig.hub.changeLlm("s1", "openrouter/opus", false) }.exceptionOrNull()
        assertTrue("$e", e is PaidLlm)
        assertEquals("Opus via OpenRouter costs money. Switch?", e!!.message)
    }

    @Test fun unsentTextInTheTerminalIsOfferedToReplace() {
        connect(session("s1"))
        daemon.on("POST", "/api/chats/s1/say") { refusal(409, "unsent_text", "There's text in the terminal") { put("unsentText", "half a sentence") } }
        val e = rig.call { rig.hub.deliver("s1", "hello", emptyList(), false) }.exceptionOrNull()
        assertTrue("$e", e is TtyBusy)
        assertEquals("half a sentence", (e as TtyBusy).unsentText)
        // Its copy goes: the composer has the text back.
        assertTrue(rig.hub.posts("s1").none { it is Post.Mine })
        assertEquals(0, rig.hub.pendingCount("s1"))
    }

    @Test fun aConversationThatWentOnElsewhereSaysWhere() {
        connect(session("s1"))
        daemon.on("POST", "/api/chats/s1/say") { refusal(409, "moved_on", "It went on in Codex") { put("nowIn", "s9") } }
        val e = rig.call { rig.hub.deliver("s1", "hello", emptyList(), false) }.exceptionOrNull()
        assertTrue("$e", e is ChatMoved)
        assertEquals("s9", (e as ChatMoved).toward)
    }

    /** What [sendPrompt] said, and what it put back in the boxes. */
    private fun promptToS1(): Triple<List<String>, String?, String?> {
        val said = ArrayList<String>()
        rig.call {
            sendPrompt(rig.hub, "s1", "hello", emptyList(), false, onSwitch = { said += "switch $it" }, onBusy = { said += "busy $it" }, onFail = { said += "fail $it" })
            Result.success(Unit)
        }
        return Triple(said, EncloseDrafts.reclaim("s1"), EncloseDrafts.reclaim("s9"))
    }

    @Test fun aPromptThatGoesPutsNothingBack() {
        connect(session("s1"))
        daemon.ok("POST", "/api/chats/s1/say", JSONObject().put("chat", session("s1")))
        val (said, here, there) = promptToS1()
        assertEquals(emptyList<String>(), said)
        assertNull(here)
        assertNull(there)
    }

    @Test fun aPromptStoppedByTheTerminalComesBackAndSaysWhy() {
        connect(session("s1"))
        daemon.on("POST", "/api/chats/s1/say") { refusal(409, "unsent_text", "There's text in the terminal") { put("unsentText", "half a sentence") } }
        val (said, here, there) = promptToS1()
        assertEquals(listOf("busy half a sentence"), said)
        assertEquals("hello", here)
        assertNull(there)
    }

    @Test fun aPromptToAConversationThatWentOnWaitsInThatBox() {
        connect(session("s1"))
        daemon.on("POST", "/api/chats/s1/say") { refusal(409, "moved_on", "It went on in Codex") { put("nowIn", "s9") } }
        val (said, here, there) = promptToS1()
        assertEquals(listOf("switch s9"), said)
        assertNull(here)
        assertEquals("hello", there)
    }

    @Test fun aPromptTheServerRefusesComesBackInItsWords() {
        connect(session("s1"))
        daemon.on("POST", "/api/chats/s1/say") { refusal(409, "occupied", "The terminal is starting") }
        val (said, here, _) = promptToS1()
        assertEquals(listOf("fail The terminal is starting"), said)
        assertEquals("hello", here)
    }

    @Test fun anyOther409IsTheServersOwnWords() {
        connect(session("s1"))
        daemon.on("POST", "/api/chats/s1/say") { refusal(409, "occupied", "The terminal is starting") }
        val e = rig.call { rig.hub.deliver("s1", "hello", emptyList(), false) }.exceptionOrNull()
        assertEquals("The terminal is starting", e?.message)
        assertEquals("not held on the phone: the server answered", 0, rig.hub.pendingCount("s1"))
    }

    @Test fun aRefusalWithoutWordsHasTheAppsOwn() {
        connect(session("s1"))
        daemon.on("POST", "/api/chats/s1/retitle") { refusal(500, "boom", null) }
        assertEquals(words(Str.err_rename), rig.call { rig.hub.renameSession("s1", "x") }.exceptionOrNull()?.message)
    }

    @Test fun aWaitingPromptWhoseSessionIsGoneWaitsForANewSession() {
        connect(session("s1"))
        daemon.down = true
        daemon.closeSocket()
        rig.until("not linked") { rig.hub.reach.condition != ReachState.Open && rig.hub.reach.nextTryTime != null }
        rig.call { rig.hub.deliver("s1", "still there?", emptyList(), false) }
        daemon.on("POST", "/api/chats/s1/say") { refusal(404, "chat_missing", "No such session") }
        daemon.down = false
        rig.advance(30_100)
        rig.until("the flush") { daemon.count("POST", "/api/chats/s1/say") == 1 && rig.hub.strayPrompts().isNotEmpty() }
        assertEquals(Delivery.ChatGone, rig.hub.strayPrompts().single().delivery)
        assertEquals(0, rig.hub.pendingCount("s1"))
    }

    // ─── The server offline ───

    @Test fun aServerThatIsntThereIsOfflineAndTriedAgainAtOnceThenEveryThirtySeconds() {
        daemon.close()
        rig.hub.start()
        rig.until("the at-once retry failed") { rig.hub.reach.nextTryTime != null }
        val link = rig.hub.reach
        // Never linked: Offline from the start, not "Reconnecting".
        assertEquals(ReachState.Cut, link.condition)
        assertEquals(Issue.NoRoute, link.issue)
        val tried = link.attempts!!
        assertNull("nothing answered the round", tried.pick)
        val wait = link.nextTryTime!! - rig.now
        assertTrue("next try in $wait ms", wait in 25_000L..30_000L)
    }

    @Test fun anActionWhileTheServerIsAwaySaysItIsntAnswering() {
        connect(session("s1"))
        daemon.down = true
        val r = rig.call { rig.hub.renameSession("s1", "x") }
        assertEquals(words(Str.problem_unreachable), r.exceptionOrNull()?.message)
        assertTrue("a request that failed doesn't unpair", rig.hub.reach.condition != ReachState.Unenrolled)
    }

    @Test fun aServerErrorOnTheSnapshotIsRetried() {
        daemon.on("GET", "/api/overview") { refusal(500, "boom", "Snapshot failed") }
        rig.hub.start()
        rig.until("the at-once retry failed") { daemon.count("GET", "/api/overview") >= 2 && rig.hub.reach.nextTryTime != null }
        assertEquals(Issue.HostFault, rig.hub.reach.issue)
        daemon.on("GET", "/api/overview") { FakeDaemon.json(200, daemon.snapshot) }
        rig.advance(30_100)
        rig.until("linked") { rig.hub.reach.condition == ReachState.Open }
    }
}
