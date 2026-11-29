package com.prudnikweb.hypernova.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** SPEC 3: the board, live and loaded; an agent's own transcript and its rows. */
class ChatAgentsTest {
    private val rig = ChatRig()
    private val chat get() = rig.chat

    @After fun close() = rig.close()

    private fun agentJson(id: String, status: String = "in_flight", last: Long = 0, label: String = id, sid: String = "s1") =
        JSONObject().put("ref", id).put("chatRef", sid).put("progress", status).put("recentTime", last).put("caption", label)

    private fun agent(id: String, status: String = "in_flight", last: Long = 0, label: String = id): WorkerRecord = Decode.worker(agentJson(id, status, last, label))!!
    private fun workflowJson(id: String, status: String) = JSONObject().put("ref", id).put("chatRef", "s1").put("progress", status)
    private fun shellJson(id: String, status: String) = JSONObject().put("ref", id).put("chatRef", "s1").put("progress", status)

    @Test fun theBoardStartsEmptyAndFollowsLiveChanges() {
        assertSame(WorkerBoard.Nothing, chat.agents("s1"))
        chat.agentChanged(agent("a1"), superseded = false)
        chat.agentChanged(agent("a1", label = "renamed"), superseded = false)
        chat.workflowChanged(Decode.pipeline(workflowJson("w1", "in_flight"))!!)
        chat.shellChanged(Decode.shell(shellJson("sh1", "in_flight"))!!)
        val b = chat.agents("s1")
        assertEquals("renamed", b.workers["a1"]?.caption)
        assertTrue("w1" in b.pipelines)
        assertTrue("sh1" in b.shells)
        chat.agentChanged(agent("a1"), superseded = true)
        assertFalse("a1" in chat.agents("s1").workers)
        assertSame(WorkerBoard.Nothing, chat.agents("s2"))
    }

    @Test fun aLoadedBoardKeepsWhatTheSocketBroughtThatIsNewer() {
        rig.snapshot(ChatSession("s1"))
        chat.agentChanged(agent("A", last = 200, label = "live A"), false)
        chat.agentChanged(agent("B", label = "live B"), false)
        chat.agentChanged(agent("C", status = "finished", label = "live C"), false)
        chat.agentChanged(agent("D", last = 100, label = "live D"), false)
        chat.workflowChanged(Decode.pipeline(workflowJson("W1", "finished"))!!)
        chat.workflowChanged(Decode.pipeline(workflowJson("W2", "in_flight"))!!)
        chat.workflowChanged(Decode.pipeline(workflowJson("W3", "in_flight"))!!)
        chat.shellChanged(Decode.shell(shellJson("S1", "finished"))!!)
        chat.shellChanged(Decode.shell(shellJson("S2", "in_flight"))!!)
        chat.shellChanged(Decode.shell(shellJson("S3", "in_flight"))!!)
        rig.respond(
            "GET", "/api/chats/s1/workers",
            JSONObject()
                .put("workers", JSONArray(listOf(agentJson("A", last = 100, label = "loaded A"), agentJson("C", label = "loaded C"), agentJson("D", last = 300, label = "loaded D"), agentJson("E", label = "loaded E"))))
                .put("pipelines", JSONArray(listOf(workflowJson("W1", "in_flight"), workflowJson("W3", "finished"))))
                .put("processes", JSONArray(listOf(shellJson("S1", "in_flight"), shellJson("S3", "finished")))),
        )
        rig.history("s1", emptyList())
        chat.opened("s1")
        rig.pump { chat.agents("s1").workers["E"] != null }
        val b = chat.agents("s1")
        assertEquals("live A", b.workers["A"]?.caption)
        assertEquals("live B", b.workers["B"]?.caption)
        assertEquals("live C", b.workers["C"]?.caption)
        assertEquals("loaded D", b.workers["D"]?.caption)
        assertEquals("loaded E", b.workers["E"]?.caption)
        assertEquals("finished", b.pipelines["W1"]?.progress)
        assertEquals("in_flight", b.pipelines["W2"]?.progress)
        assertEquals("finished", b.pipelines["W3"]?.progress)
        assertEquals("finished", b.shells["S1"]?.status)
        assertEquals("in_flight", b.shells["S2"]?.status)
        assertEquals("finished", b.shells["S3"]?.status)
    }

    @Test fun aBoardWithMissingArraysHasNone() {
        rig.snapshot(ChatSession("s1"))
        rig.respond("GET", "/api/chats/s1/workers", JSONObject().put("workers", JSONArray(listOf(agentJson("X")))))
        rig.history("s1", emptyList())
        chat.opened("s1")
        rig.pump { chat.agents("s1").workers["X"] != null }
        assertTrue(chat.agents("s1").pipelines.isEmpty())
        assertTrue(chat.agents("s1").shells.isEmpty())
    }

    @Test fun aFailedBoardLoadIsIgnoredButA401Unpairs() {
        rig.snapshot(ChatSession("s1"), ChatSession("s2"))
        chat.agentChanged(agent("A"), false)
        val before = chat.agents("s1")
        rig.refuse("GET", "/api/chats/s1/workers", 404, "nothing_there")
        rig.history("s1", emptyList())
        chat.opened("s1")
        rig.pump { rig.requestsTo("GET", "/api/chats/s1/workers").isNotEmpty() && !chat.loadingTranscript("s1") }
        rig.drain()
        assertSame(before, chat.agents("s1"))
        assertEquals(0, rig.unpaired)
        assertEquals(null, chat.transcriptError("s1"))
        rig.refuse("GET", "/api/chats/s2/workers", 401, "not_signed")
        rig.history("s2", emptyList())
        chat.opened("s2")
        rig.pump { rig.unpaired == 1 }
    }

    // ── agentEvents ──

    private val agentPath = "/api/chats/s1/workers/ag1/posts"

    private fun agentAnswer(events: List<JSONObject>, cursor: String? = "c1", full: Boolean? = true, starting: Boolean = false) =
        JSONObject().put("posts", JSONArray(events)).apply {
            if (cursor != null) put("pageMark", cursor)
            if (full != null) put("whole", full)
            if (starting) put("launching", true)
        }

    private fun ask(agentId: String = "ag1"): Result<List<PostRecord>> = rig.call { chat.agentEvents("s1", agentId) }

    @Test fun agentEventsWholeThenOnlyWhatCameAfterWhileItRuns() {
        chat.agentChanged(agent("ag1"), false)
        rig.respond("GET", agentPath, agentAnswer(ChatEvents("e1", "e2"), cursor = "cur 1"))
        val first = ask().getOrThrow()
        assertEquals(listOf("e1", "e2"), ChatIds(first))
        assertEquals("$agentPath?most=300", rig.requestsTo("GET", agentPath).last().path)

        rig.respond("GET", agentPath, agentAnswer(listOf(ChatSaid("e2", 5, "changed"), ChatSaid("e3", 6)), cursor = "cur2", full = false))
        val second = ask().getOrThrow()
        assertEquals("$agentPath?most=300&fromMark=cur+1", rig.requestsTo("GET", agentPath).last().path)
        assertEquals(listOf("e1", "e2", "e3"), ChatIds(second))
        assertEquals("changed", (second[1] as PostRecord.Reply).content)

        rig.respond("GET", agentPath, agentAnswer(emptyList(), cursor = "cur2", full = false))
        val third = ask().getOrThrow()
        assertSame(second, third)
        assertEquals("$agentPath?most=300&fromMark=cur2", rig.requestsTo("GET", agentPath).last().path)

        // An older server ignores the cursor: no `full`, taken whole.
        rig.respond("GET", agentPath, agentAnswer(ChatEvents("z"), cursor = "cur3", full = null))
        assertEquals(listOf("z"), ChatIds(ask().getOrThrow()))
    }

    @Test fun agentEventsKeepTheFirstAndTheLast599() {
        chat.agentChanged(agent("ag1"), false)
        rig.respond("GET", agentPath, agentAnswer((0 until 300).map { ChatSaid("e$it", it.toLong()) }))
        ask()
        rig.respond("GET", agentPath, agentAnswer((300 until 650).map { ChatSaid("e$it", it.toLong()) }, full = false))
        val list = ask().getOrThrow()
        assertEquals(600, list.size)
        assertEquals("e0", list[0].ref)
        assertEquals("e51", list[1].ref)
        assertEquals("e649", list.last().ref)
    }

    @Test fun anAgentJustStartingDropsWhatWasKept() {
        chat.agentChanged(agent("ag1"), false)
        rig.respond("GET", agentPath, agentAnswer(ChatEvents("e1")))
        ask()
        rig.respond("GET", agentPath, agentAnswer(emptyList(), cursor = "", starting = true))
        val r = ask()
        assertTrue(r.exceptionOrNull() is AgentStarting)
        rig.respond("GET", agentPath, agentAnswer(ChatEvents("e9")))
        ask()
        assertEquals("$agentPath?most=300", rig.requestsTo("GET", agentPath).last().path)
    }

    @Test fun anEndedAgentIsAskedWhole() {
        chat.agentChanged(agent("ag1"), false)
        rig.respond("GET", agentPath, agentAnswer(ChatEvents("e1")))
        ask()
        chat.agentChanged(agent("ag1", status = "finished"), false)
        rig.respond("GET", agentPath, agentAnswer(ChatEvents("e1", "e2")))
        assertEquals(listOf("e1", "e2"), ChatIds(ask().getOrThrow()))
        assertEquals("$agentPath?most=300", rig.requestsTo("GET", agentPath).last().path)
    }

    @Test fun onlyTheFourAskedMostRecentlyAreKept() {
        for (i in 1..5) chat.agentChanged(agent("ag$i"), false)
        for (i in 1..5) {
            rig.respond("GET", "/api/chats/s1/workers/ag$i/posts", agentAnswer(ChatEvents("e$i")))
            ask("ag$i")
        }
        rig.respond("GET", "/api/chats/s1/workers/ag1/posts", agentAnswer(ChatEvents("e1")))
        ask("ag1")
        assertEquals("/api/chats/s1/workers/ag1/posts?most=300", rig.requestsTo("GET", "/api/chats/s1/workers/ag1/posts").last().path)
        rig.respond("GET", "/api/chats/s1/workers/ag5/posts", agentAnswer(emptyList(), full = false))
        ask("ag5")
        assertEquals("/api/chats/s1/workers/ag5/posts?most=300&fromMark=c1", rig.requestsTo("GET", "/api/chats/s1/workers/ag5/posts").last().path)
    }

    @Test fun anAgentIdIsEncodedAndFailuresAreSaid() {
        chat.agentChanged(agent("a b"), false)
        rig.refuse("GET", "/api/chats/s1/workers/a+b/posts", 500, "x", "Agent trouble")
        val r = ask("a b")
        assertEquals("/api/chats/s1/workers/a+b/posts?most=300", rig.requests.last().path)
        val e = r.exceptionOrNull()
        assertTrue(e is StationException && e !is AgentStarting)
        assertEquals("Agent trouble", e!!.message)
    }

    @Test fun agentRowsAreTheSameWhileNothingTheyAreBuiltFromChanged() {
        rig.snapshot(ChatSession("s1"))
        chat.agentChanged(agent("ag1"), false)
        val events: List<PostRecord> = listOf(PostRecord.Reply("x", 1, "hello", false))
        val rows = chat.agentTranscript("s1", "ag1", events)
        assertEquals(listOf("x"), rows.map { it.rowId })
        assertSame(rows, chat.agentTranscript("s1", "ag1", events))
        assertNotSame(rows, chat.agentTranscript("s1", "ag1", listOf(PostRecord.Reply("x", 1, "hello", false))))
        val again = chat.agentTranscript("s1", "ag1", events)
        chat.agentChanged(agent("ag1", status = "finished"), false)
        val ended = chat.agentTranscript("s1", "ag1", events)
        assertNotSame(again, ended)
        // Another agent's change that touches neither workflows nor children: the same rows.
        chat.agentChanged(agent("other"), false)
        assertSame(ended, chat.agentTranscript("s1", "ag1", events))
        // A child of this agent.
        chat.agentChanged(Decode.worker(agentJson("kid").put("parentWorkerRef", "ag1"))!!, false)
        val withKid = chat.agentTranscript("s1", "ag1", events)
        assertNotSame(ended, withKid)
        // Its own approval is answerable at the end; another agent's isn't shown.
        rig.state.message(HubMessage.ApprovalAsked(Decode.permit(JSONObject().put("ref", "p1").put("chatRef", "s1").put("workerRef", "ag1").put("function", "Bash"))))
        rig.state.message(HubMessage.ApprovalAsked(Decode.permit(JSONObject().put("ref", "p2").put("chatRef", "s1").put("workerRef", "zz").put("function", "Bash"))))
        val asked = chat.agentTranscript("s1", "ag1", events)
        assertEquals(listOf("x", "approval-p1"), asked.map { it.rowId })
    }
}
