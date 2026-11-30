package com.prudnikweb.hypernova.data.live

import com.prudnikweb.hypernova.data.AgentStarting
import com.prudnikweb.hypernova.data.PostRecord
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A session's agents (docs/PROTOCOL.md, "Agents and workflows"): the board `GET …/agents` fills as the
 * session opens and the socket keeps current, and one agent's transcript as its screen asks for it
 * (`agentEvents`): whole at first, then only what changed since its cursor while it runs, whole again
 * once it has ended, and nothing kept while it has only just started.
 */
@RunWith(RigRunner::class)
class AgentsLiveTest {
    private val daemon = FakeDaemon()
    private val rig by lazy { HubRig(daemon) }

    private companion object {
        const val MAIN = "c0ffee00-0000-4000-8000-00000000c0de"
        const val PLAIN = "a0123456789abcdef"
        const val SURVEYOR = "a2222222222222222"
        const val RUN = "wf_0a1b2c3d-4e5"
        const val EVENTS = "/api/chats/$MAIN/workers/$PLAIN/posts"
    }

    @After fun tearDown() = rig.close()

    /** The main session of the fixtures, opened: its history, and its board from rest-agents.json. */
    private fun open(agents: JSONObject = Fixtures.json("rest-agents")) {
        daemon.snapshot = snapshot(sessions = listOf(session(MAIN, state = "busy")))
        rig.connect()
        daemon.ok("GET", "/api/chats/$MAIN/posts", JSONObject().put("posts", JSONArray()))
        daemon.ok("GET", "/api/chats/$MAIN/workers", agents)
        rig.hub.viewed(MAIN)
        rig.until("the board") { !rig.hub.workers(MAIN).bare() }
    }

    private fun event(id: String, text: String) = JSONObject().put("ref", id).put("category", "assistant").put("stamp", 5_000L).put("content", text)

    @Test fun theBoardComesWithTheSessionAndTheSocketKeepsItCurrent() {
        open()
        val board = rig.hub.workers(MAIN)
        assertEquals(setOf(PLAIN, SURVEYOR), board.workers.keys)
        assertTrue(board.workers.getValue(PLAIN).inFlight)
        assertEquals(RUN, board.workers.getValue(SURVEYOR).pipelineRef)
        assertEquals(setOf(RUN), board.pipelines.keys)
        assertEquals(PLAIN, board.perCall["toolu_agent"]?.ref)
        assertEquals(1, daemon.count("GET", "/api/chats/$MAIN/workers"))

        // {t:"agent"}: the agent moves on, then ends.
        val moved = Fixtures.json("ws-agent")
        moved.getJSONObject("worker").put("busyWith", "Edit: parser.ts").put("recentTime", 1_900_000_000_000L)
        rig.push(moved) { rig.hub.workers(MAIN).workers.getValue(PLAIN).busyWith == "Edit: parser.ts" }
        moved.getJSONObject("worker").put("progress", "finished")
        rig.push(moved) { !rig.hub.workers(MAIN).workers.getValue(PLAIN).inFlight }
        // {t:"workflow"}: its tally.
        val wf = Fixtures.json("ws-workflow")
        wf.getJSONObject("pipeline").put("finishedCount", 2)
        rig.push(wf) { rig.hub.workers(MAIN).pipelines.getValue(RUN).finishedCount == 2 }
        // Superseded (its transcript went on as another's): off the board.
        moved.getJSONObject("worker").put("outdated", true)
        rig.push(moved) { PLAIN !in rig.hub.workers(MAIN).workers }
    }

    @Test fun anOlderMacWithoutTheRouteLeavesTheBoardEmpty() {
        daemon.snapshot = snapshot(sessions = listOf(session(MAIN)))
        rig.connect()
        daemon.ok("GET", "/api/chats/$MAIN/posts", JSONObject().put("posts", JSONArray()))
        rig.hub.viewed(MAIN)
        rig.until("asked") { daemon.count("GET", "/api/chats/$MAIN/workers") == 1 && !rig.hub.fetchingPosts(MAIN) }
        rig.sync()
        assertTrue(rig.hub.workers(MAIN).bare())
    }

    @Test fun whileItRunsOnlyWhatChangedSinceTheCursorComesAndIsMergedIn() {
        open()
        daemon.ok("GET", EVENTS, Fixtures.json("rest-agent-events"))
        val first = rig.call { rig.hub.workerPosts(MAIN, PLAIN) }.getOrThrow()
        assertEquals("most=300", daemon.calls("GET", EVENTS).last().query)
        assertEquals(listOf(PostRecord.Mine::class, PostRecord.Reply::class, PostRecord.Call::class), first.map { it::class })

        // The next ask carries the cursor; the answer is only a changed reply and a new line.
        val changedId = first[1].ref
        daemon.ok("GET", EVENTS, JSONObject().put("posts", JSONArray().put(event(changedId, "Reading it again.")).put(event("ev-new", "Found it."))).put("pageMark", "cursor-2").put("whole", false))
        val second = rig.call { rig.hub.workerPosts(MAIN, PLAIN) }.getOrThrow()
        assertEquals("most=300&fromMark=cursor", daemon.calls("GET", EVENTS).last().query)
        assertEquals(first.map { it.ref } + "ev-new", second.map { it.ref })
        assertEquals("Reading it again.", (second[1] as PostRecord.Reply).content)
        assertSame("the task is kept as it was", first[0], second[0])

        // Nothing changed: the same list comes back, so the screen doesn't rebuild.
        daemon.ok("GET", EVENTS, JSONObject().put("posts", JSONArray()).put("pageMark", "cursor-3").put("whole", false))
        val third = rig.call { rig.hub.workerPosts(MAIN, PLAIN) }.getOrThrow()
        assertEquals("most=300&fromMark=cursor-2", daemon.calls("GET", EVENTS).last().query)
        assertSame(second, third)
    }

    @Test fun onceItHasEndedTheWholeTranscriptIsReadAgain() {
        open()
        daemon.ok("GET", EVENTS, Fixtures.json("rest-agent-events"))
        rig.call { rig.hub.workerPosts(MAIN, PLAIN) }
        val ended = Fixtures.json("ws-agent")
        ended.getJSONObject("worker").put("progress", "finished").put("recentTime", 1_900_000_000_000L)
        rig.push(ended) { !rig.hub.workers(MAIN).workers.getValue(PLAIN).inFlight }
        daemon.ok("GET", EVENTS, JSONObject().put("posts", JSONArray().put(event("only", "The report."))).put("pageMark", "c"))
        val whole = rig.call { rig.hub.workerPosts(MAIN, PLAIN) }.getOrThrow()
        assertEquals("no cursor: the whole of it", "most=300", daemon.calls("GET", EVENTS).last().query)
        assertEquals(listOf("only"), whole.map { it.ref })
    }

    @Test fun anOlderMacThatIgnoresTheCursorSendsItWholeAndThatReplacesWhatWasThere() {
        open()
        daemon.ok("GET", EVENTS, Fixtures.json("rest-agent-events"))
        rig.call { rig.hub.workerPosts(MAIN, PLAIN) }
        // No `full` in the answer: whole.
        daemon.ok("GET", EVENTS, JSONObject().put("posts", JSONArray().put(event("e1", "Hi."))))
        assertEquals(listOf("e1"), rig.call { rig.hub.workerPosts(MAIN, PLAIN) }.getOrThrow().map { it.ref })
    }

    @Test fun justStartedIsAgentStartingAndNothingIsKeptSoTheNextIsWhole() {
        open()
        daemon.ok("GET", EVENTS, Fixtures.json("rest-agent-events-starting"))
        assertTrue(rig.call { rig.hub.workerPosts(MAIN, PLAIN) }.exceptionOrNull() is AgentStarting)
        daemon.ok("GET", EVENTS, Fixtures.json("rest-agent-events"))
        rig.call { rig.hub.workerPosts(MAIN, PLAIN) }
        assertEquals("most=300", daemon.calls("GET", EVENTS).last().query)
        // Running with a cursor, then starting again (its file went): back to whole.
        daemon.ok("GET", EVENTS, Fixtures.json("rest-agent-events-starting"))
        assertTrue(rig.call { rig.hub.workerPosts(MAIN, PLAIN) }.exceptionOrNull() is AgentStarting)
        assertEquals("most=300&fromMark=cursor", daemon.calls("GET", EVENTS).last().query)
        daemon.ok("GET", EVENTS, Fixtures.json("rest-agent-events"))
        rig.call { rig.hub.workerPosts(MAIN, PLAIN) }
        assertEquals("most=300", daemon.calls("GET", EVENTS).last().query)
    }

    @Test fun aFailureIsSaidAndAnAgentGoneIsTheMacsWords() {
        open()
        daemon.on("GET", EVENTS) { FakeDaemon.refusal(404, "engine_missing", "That agent isn’t in this session any more.") }
        assertEquals("That agent isn’t in this session any more.", rig.call { rig.hub.workerPosts(MAIN, PLAIN) }.exceptionOrNull()!!.message)
        assertFalse(rig.hub.workers(MAIN).bare())
        // The phone ignores fields it doesn't know.
        daemon.on("GET", EVENTS) { json(200, Fixtures.json("rest-agent-events").put("brandNew", 1)) }
        assertTrue(rig.call { rig.hub.workerPosts(MAIN, PLAIN) }.isSuccess)
    }
}
