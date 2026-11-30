package com.prudnikweb.hypernova.data

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Claude Code's /status as the app keeps it (data/ClaudeStatus.kt): reading the answer, what a dismissal is kept against, the book. */
class ClaudeStatusTest {
    private class StatusHub(val name: String) : LinkSmallHub() {
        val asked = mutableListOf<String>()
        var answer: Result<JSONObject> = Result.success(status(problem("/a/agents/x.md", "/a/agents/x.md", "not loaded: no description")))
        override suspend fun agentExt(method: String, path: String, body: JSONObject?, slow: Boolean): Result<JSONObject> {
            asked += "$method $path${body?.let { " $it" } ?: ""}"
            return answer
        }
    }

    private companion object {
        fun problem(file: String?, subject: String?, message: String) = JSONObject().put("document", file ?: JSONObject.NULL).put("about", subject ?: JSONObject.NULL).put("sentence", message)
        fun status(vararg problems: JSONObject, more: Int = 0) = JSONObject()
            .put("engine", "claude").put("present", true).put("moment", 1_800_000_000_000L).put("trouble", JSONObject.NULL).put("busyChecking", false)
            .put("release", "2.1.327").put("signIn", JSONObject().put("category", "plan_signin").put("caption", "Login method").put("setTo", "Claude Max account"))
            .put("llm", "opus").put("settingSources", JSONArray(listOf("User settings"))).put("mcp", "2 connected").put("instructionFiles", JSONObject.NULL)
            .put("problemsShown", true).put("problems", JSONArray(problems.toList())).put("moreProblems", more)
            .put("fields", JSONArray(listOf(JSONObject().put("caption", "Auto mode server").put("setTo", "Enabled"))))
    }

    @Before fun setUp() {
        ClaudeStatusBook.forget()
        ClaudeStatusBook.keyOf = { (it as? StatusHub)?.name ?: it.computer.name }
    }

    @After fun tearDown() = ClaudeStatusBook.forget()

    @Test fun theAnswerIsRead() {
        val s = ClaudeStatus.wire(status(problem("/a/k.json", "Keybindings", "Unknown action"), problem(null, null, "Running native installation"), more = 3))
        assertTrue(s.installed && s.read)
        assertEquals(StatusSignIn("plan_signin", "Login method", "Claude Max account"), s.signIn)
        assertEquals("2 connected", s.mcp)
        assertNull(s.memory)
        assertEquals(listOf(StatusProblem("/a/k.json", "Keybindings", "Unknown action"), StatusProblem(null, null, "Running native installation")), s.problems)
        assertEquals(5, s.problemCount)
        assertTrue(s.hasProblems)
        assertEquals(listOf("Auto mode server" to "Enabled"), s.rows)
    }

    @Test fun nothingReadIsEmptyAndAProblemWithNoWordsIsDropped() {
        val s = ClaudeStatus.wire(JSONObject().put("present", true).put("problems", JSONArray(listOf(JSONObject().put("document", "/x")))))
        assertFalse(s.read)
        assertNull(s.signIn)
        assertEquals(emptyList<StatusProblem>(), s.problems)
        assertFalse(s.hasProblems)
        assertFalse(s.problemsShown)
    }

    @Test fun aDismissalIsKeptAgainstTheProblemsNotTheTime() {
        val a = ClaudeStatus.wire(status(problem("/a/x.md", null, "bad")))
        assertEquals(a.problemsKey, a.copy(moment = 1L, release = "2.1.400", llm = "other").problemsKey)
        assertNotEquals(a.problemsKey, a.copy(problems = a.problems + StatusProblem(null, null, "another")).problemsKey)
        assertNotEquals(a.problemsKey, a.copy(problems = listOf(StatusProblem("/a/x.md", null, "worse"))).problemsKey)
        assertNotEquals(a.problemsKey, a.copy(moreProblems = 1).problemsKey)
    }

    @Test fun theBookAsksGetOrReadAgainAndKeepsTheAnswerPerServer() = runBlocking {
        val z2 = StatusHub("z2")
        val gym = StatusHub("gym")
        assertTrue(ClaudeStatusBook.due(z2, 0L))
        ClaudeStatusBook.look(z2, fresh = false, now = 1_000L) { "x" }
        assertEquals(listOf("GET /api/engines/health-report?engine=claude"), z2.asked)
        ClaudeStatusBook.look(z2, fresh = true, now = 2_000L) { "x" }
        assertEquals("POST /api/engines/health-report/refresh {\"engine\":\"claude\"}", z2.asked.last())
        assertEquals(1, ClaudeStatusBook.of(z2)!!.status!!.problems.size)
        assertNull(ClaudeStatusBook.of(gym))
        // Home's own asks: not again within half an hour of the last.
        assertFalse(ClaudeStatusBook.due(z2, 2_000L + ClaudeStatusBook.HOME_EVERY_MS - 1))
        assertTrue(ClaudeStatusBook.due(z2, 2_000L + ClaudeStatusBook.HOME_EVERY_MS))
    }

    @Test fun aFailureKeepsTheLastAnswerAndAnOlderServerIsSaidToBe() = runBlocking {
        val z2 = StatusHub("z2")
        ClaudeStatusBook.look(z2, fresh = false, now = 1L) { "x" }
        z2.answer = Result.failure(StationException("Couldn’t reach z2."))
        ClaudeStatusBook.look(z2, fresh = true, now = 2L) { it.message!! }
        val e = ClaudeStatusBook.of(z2)!!
        assertEquals("Couldn’t reach z2.", e.failure)
        assertEquals(1, e.status!!.problems.size)
        assertFalse(e.loading)
        z2.answer = Result.failure(AgentSettingsTooOld("old"))
        ClaudeStatusBook.look(z2, fresh = false, now = 3L) { "older" }
        assertTrue(ClaudeStatusBook.of(z2)!!.tooOld)
    }
}
