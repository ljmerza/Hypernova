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

    private fun agentJson(id: String, status: String = "running", last: Long = 0, label: String = id, sid: String = "s1") =
        JSONObject().put("id", id).put("sessionId", sid).put("status", status).put("lastActivityAt", last).put("label", label)

    private fun agent(id: String, status: String = "running", last: Long = 0, label: String = id): WAgent = Wire.agent(agentJson(id, status, last, label))!!
    private fun workflowJson(id: String, status: String) = JSONObject().put("id", id).put("sessionId", "s1").put("status", status)
    private fun shellJson(id: String, status: String) = JSONObject().put("id", id).put("sessionId", "s1").put("status", status)

    @Test fun theBoardStartsEmptyAndFollowsLiveChanges() {
        assertSame(AgentBoard.Empty, chat.agents("s1"))
        chat.agentChanged(agent("a1"), superseded = false)
        chat.agentChanged(agent("a1", label = "renamed"), superseded = false)
        chat.workflowChanged(Wire.workflow(workflowJson("w1", "running"))!!)
        chat.shellChanged(Wire.shell(shellJson("sh1", "running"))!!)
        val b = chat.agents("s1")
        assertEquals("renamed", b.agents["a1"]?.label)
        assertTrue("w1" in b.workflows)
        assertTrue("sh1" in b.shells)
        chat.agentChanged(agent("a1"), superseded = true)
        assertFalse("a1" in chat.agents("s1").agents)
        assertSame(AgentBoard.Empty, chat.agents("s2"))
    }

    @Test fun aLoadedBoardKeepsWhatTheSocketBroughtThatIsNewer() {
        rig.snapshot(ChatSession("s1"))
        chat.agentChanged(agent("A", last = 200, label = "live A"), false)
        chat.agentChanged(agent("B", label = "live B"), false)
        chat.agentChanged(agent("C", status = "done", label = "live C"), false)
        chat.agentChanged(agent("D", last = 100, label = "live D"), false)
        chat.workflowChanged(Wire.workflow(workflowJson("W1", "done"))!!)
        chat.workflowChanged(Wire.workflow(workflowJson("W2", "running"))!!)
        chat.workflowChanged(Wire.workflow(workflowJson("W3", "running"))!!)
        chat.shellChanged(Wire.shell(shellJson("S1", "done"))!!)
        chat.shellChanged(Wire.shell(shellJson("S2", "running"))!!)
        chat.shellChanged(Wire.shell(shellJson("S3", "running"))!!)
        rig.respond(
            "GET", "/v1/sessions/s1/agents",
            JSONObject()
                .put("agents", JSONArray(listOf(agentJson("A", last = 100, label = "loaded A"), agentJson("C", label = "loaded C"), agentJson("D", last = 300, label = "loaded D"), agentJson("E", label = "loaded E"))))
                .put("workflows", JSONArray(listOf(workflowJson("W1", "running"), workflowJson("W3", "done"))))
                .put("shells", JSONArray(listOf(shellJson("S1", "running"), shellJson("S3", "done")))),
        )
        rig.history("s1", emptyList())
        chat.opened("s1")
        rig.pump { chat.agents("s1").agents["E"] != null }
        val b = chat.agents("s1")
        assertEquals("live A", b.agents["A"]?.label)
        assertEquals("live B", b.agents["B"]?.label)
        assertEquals("live C", b.agents["C"]?.label)
        assertEquals("loaded D", b.agents["D"]?.label)
        assertEquals("loaded E", b.agents["E"]?.label)
        assertEquals("done", b.workflows["W1"]?.status)
        assertEquals("running", b.workflows["W2"]?.status)
        assertEquals("done", b.workflows["W3"]?.status)
        assertEquals("done", b.shells["S1"]?.status)
        assertEquals("running", b.shells["S2"]?.status)
        assertEquals("done", b.shells["S3"]?.status)
    }

    @Test fun aBoardWithMissingArraysHasNone() {
        rig.snapshot(ChatSession("s1"))
        rig.respond("GET", "/v1/sessions/s1/agents", JSONObject().put("agents", JSONArray(listOf(agentJson("X")))))
        rig.history("s1", emptyList())
        chat.opened("s1")
        rig.pump { chat.agents("s1").agents["X"] != null }
        assertTrue(chat.agents("s1").workflows.isEmpty())
        assertTrue(chat.agents("s1").shells.isEmpty())
    }

    @Test fun aFailedBoardLoadIsIgnoredButA401Unpairs() {
        rig.snapshot(ChatSession("s1"), ChatSession("s2"))
        chat.agentChanged(agent("A"), false)
        val before = chat.agents("s1")
        rig.refuse("GET", "/v1/sessions/s1/agents", 404, "not_found")
        rig.history("s1", emptyList())
        chat.opened("s1")
        rig.pump { rig.requestsTo("GET", "/v1/sessions/s1/agents").isNotEmpty() && !chat.loadingTranscript("s1") }
        rig.drain()
        assertSame(before, chat.agents("s1"))
        assertEquals(0, rig.unpaired)
        assertEquals(null, chat.transcriptError("s1"))
        rig.refuse("GET", "/v1/sessions/s2/agents", 401, "unauthorized")
        rig.history("s2", emptyList())
        chat.opened("s2")
        rig.pump { rig.unpaired == 1 }
    }

    // ── agentEvents ──

    private val agentPath = "/v1/sessions/s1/agents/ag1/events"

    private fun agentAnswer(events: List<JSONObject>, cursor: String? = "c1", full: Boolean? = true, starting: Boolean = false) =
        JSONObject().put("events", JSONArray(events)).apply {
            if (cursor != null) put("cursor", cursor)
            if (full != null) put("full", full)
            if (starting) put("starting", true)
        }

    private fun ask(agentId: String = "ag1"): Result<List<WEvent>> = rig.call { chat.agentEvents("s1", agentId) }

    @Test fun agentEventsWholeThenOnlyWhatCameAfterWhileItRuns() {
        chat.agentChanged(agent("ag1"), false)
        rig.respond("GET", agentPath, agentAnswer(ChatEvents("e1", "e2"), cursor = "cur 1"))
        val first = ask().getOrThrow()
        assertEquals(listOf("e1", "e2"), ChatIds(first))
        assertEquals("$agentPath?limit=300", rig.requestsTo("GET", agentPath).last().path)

        rig.respond("GET", agentPath, agentAnswer(listOf(ChatSaid("e2", 5, "changed"), ChatSaid("e3", 6)), cursor = "cur2", full = false))
        val second = ask().getOrThrow()
        assertEquals("$agentPath?limit=300&after=cur+1", rig.requestsTo("GET", agentPath).last().path)
        assertEquals(listOf("e1", "e2", "e3"), ChatIds(second))
        assertEquals("changed", (second[1] as WEvent.Assistant).text)

        rig.respond("GET", agentPath, agentAnswer(emptyList(), cursor = "cur2", full = false))
        val third = ask().getOrThrow()
        assertSame(second, third)
        assertEquals("$agentPath?limit=300&after=cur2", rig.requestsTo("GET", agentPath).last().path)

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
        assertEquals("e0", list[0].id)
        assertEquals("e51", list[1].id)
        assertEquals("e649", list.last().id)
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
        assertEquals("$agentPath?limit=300", rig.requestsTo("GET", agentPath).last().path)
    }

    @Test fun anEndedAgentIsAskedWhole() {
        chat.agentChanged(agent("ag1"), false)
        rig.respond("GET", agentPath, agentAnswer(ChatEvents("e1")))
        ask()
        chat.agentChanged(agent("ag1", status = "done"), false)
        rig.respond("GET", agentPath, agentAnswer(ChatEvents("e1", "e2")))
        assertEquals(listOf("e1", "e2"), ChatIds(ask().getOrThrow()))
        assertEquals("$agentPath?limit=300", rig.requestsTo("GET", agentPath).last().path)
    }

    @Test fun onlyTheFourAskedMostRecentlyAreKept() {
        for (i in 1..5) chat.agentChanged(agent("ag$i"), false)
        for (i in 1..5) {
            rig.respond("GET", "/v1/sessions/s1/agents/ag$i/events", agentAnswer(ChatEvents("e$i")))
            ask("ag$i")
        }
        rig.respond("GET", "/v1/sessions/s1/agents/ag1/events", agentAnswer(ChatEvents("e1")))
        ask("ag1")
        assertEquals("/v1/sessions/s1/agents/ag1/events?limit=300", rig.requestsTo("GET", "/v1/sessions/s1/agents/ag1/events").last().path)
        rig.respond("GET", "/v1/sessions/s1/agents/ag5/events", agentAnswer(emptyList(), full = false))
        ask("ag5")
        assertEquals("/v1/sessions/s1/agents/ag5/events?limit=300&after=c1", rig.requestsTo("GET", "/v1/sessions/s1/agents/ag5/events").last().path)
    }

    @Test fun anAgentIdIsEncodedAndFailuresAreSaid() {
        chat.agentChanged(agent("a b"), false)
        rig.refuse("GET", "/v1/sessions/s1/agents/a+b/events", 500, "x", "Agent trouble")
        val r = ask("a b")
        assertEquals("/v1/sessions/s1/agents/a+b/events?limit=300", rig.requests.last().path)
        val e = r.exceptionOrNull()
        assertTrue(e is HubException && e !is AgentStarting)
        assertEquals("Agent trouble", e!!.message)
    }

    @Test fun agentRowsAreTheSameWhileNothingTheyAreBuiltFromChanged() {
        rig.snapshot(ChatSession("s1"))
        chat.agentChanged(agent("ag1"), false)
        val events: List<WEvent> = listOf(WEvent.Assistant("x", 1, "hello", false))
        val rows = chat.agentTranscript("s1", "ag1", events)
        assertEquals(listOf("x"), rows.map { it.key })
        assertSame(rows, chat.agentTranscript("s1", "ag1", events))
        assertNotSame(rows, chat.agentTranscript("s1", "ag1", listOf(WEvent.Assistant("x", 1, "hello", false))))
        val again = chat.agentTranscript("s1", "ag1", events)
        chat.agentChanged(agent("ag1", status = "done"), false)
        val ended = chat.agentTranscript("s1", "ag1", events)
        assertNotSame(again, ended)
        // Another agent's change that touches neither workflows nor children: the same rows.
        chat.agentChanged(agent("other"), false)
        assertSame(ended, chat.agentTranscript("s1", "ag1", events))
        // A child of this agent.
        chat.agentChanged(Wire.agent(agentJson("kid").put("parentAgentId", "ag1"))!!, false)
        val withKid = chat.agentTranscript("s1", "ag1", events)
        assertNotSame(ended, withKid)
        // Its own approval is answerable at the end; another agent's isn't shown.
        rig.state.message(HubMessage.ApprovalAsked(Wire.approval(JSONObject().put("id", "p1").put("sessionId", "s1").put("agentId", "ag1").put("toolName", "Bash"))))
        rig.state.message(HubMessage.ApprovalAsked(Wire.approval(JSONObject().put("id", "p2").put("sessionId", "s1").put("agentId", "zz").put("toolName", "Bash"))))
        val asked = chat.agentTranscript("s1", "ag1", events)
        assertEquals(listOf("x", "approval-p1"), asked.map { it.key })
    }
}
