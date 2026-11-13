package com.prudnikweb.hypernova.data

import org.json.JSONException
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WireSessionTest {
    private fun j(s: String) = JSONObject(s)
    private fun s(fields: String) = Wire.session(j("""{"id":"s"$fields}"""))

    @Test fun requiredId() {
        assertFailsWith<JSONException> { Wire.session(JSONObject()) }
        assertFailsWith<JSONException> { Wire.session(j("""{"id":null}""")) }
        assertFailsWith<JSONException> { Wire.session(j("""{"id":5}""")) }
        assertEquals("", Wire.session(j("""{"id":""}""")).id)
    }

    @Test fun defaults() {
        val expected = WSession(
            id = "s", title = "", cwd = "", projectName = "~", origin = "hypernova", state = "idle",
            providerId = null, model = null, permissionMode = "default",
            createdAt = 0, lastActivityAt = 0, lastText = null, activity = null,
            pendingApprovalIds = emptyList(), stoppedForAway = false, contextPct = null, costUsd = null, queued = 0,
        )
        assertEquals(expected, Wire.session(j("""{"id":"s"}""")))
        val d = Wire.session(j("""{"id":"s"}"""))
        assertTrue(d.bypassAvailable)
        assertTrue(d.browsable)
        assertEquals(AgentKind.CLAUDE, d.agent)
        assertNull(d.agentRunning)
    }

    @Test fun everyField() {
        val o = j(
            """{"id":"s1","title":"T","cwd":"/home/me/app","projectName":"App","origin":"terminal","state":"needs_you",
               "providerId":"anthropic","model":"m","permissionMode":"acceptEdits","createdAt":10,"lastActivityAt":20,
               "lastText":"last","activity":"Bash: ls","pendingApprovalIds":["a1",null,"a2"],"stoppedForAway":true,
               "contextPct":42.5,"costUsd":1.25,"queued":2,"term":{"id":"t1","mac":1,"phone":2},
               "menu":{"id":"m1","options":[{"label":"Yes"},{"label":"No"}]},"loginScreen":true,
               "queue":[{"id":"q1","text":"hello","files":[{"path":"/a/b.png","mime":"image/png","size":12}],"at":5,"clientId":"c1","editing":true}],
               "agentsRunning":1,"shellsRunning":2,"monitorsRunning":3,
               "blocked":{"kind":"limit","text":"wait","resetsAt":100,"autoResumeAt":200,"resume":{"at":1}},
               "bypassAvailable":false,"endedBy":"user","browsable":false,"outsideProjects":true,"agent":"codex",
               "switchedFrom":"old","switchedTo":"new","agentJob":"job1","agentRunning":true,
               "agentOutdated":{"runs":"1.0","installed":"2.0"},"died":{"reason":"exit 1"},"question":"q?","questionText":"full q",
               "blockedCalls":4,"held":[{"id":"h1","text":"later"}],"queueEdit":true,"removeLeavesOpen":true,"effort":"high",
               "turnStartedAt":30,"todo":{"active":"Running","done":1,"total":3},
               "turn":{"waitedMs":7,"waitingSince":8,"tokens":9,"step":{"tool":"Bash","command":"npm test","startedAt":11,"running":2}}}"""
        )
        val s = Wire.session(o)
        assertEquals("s1", s.id)
        assertEquals("T", s.title)
        assertEquals("/home/me/app", s.cwd)
        assertEquals("App", s.projectName)
        assertEquals("terminal", s.origin)
        assertEquals("needs_you", s.state)
        assertEquals("anthropic", s.providerId)
        assertEquals("m", s.model)
        assertEquals("acceptEdits", s.permissionMode)
        assertEquals(10, s.createdAt)
        assertEquals(20, s.lastActivityAt)
        assertEquals("last", s.lastText)
        assertEquals("Bash: ls", s.activity)
        assertEquals(listOf("a1", "a2"), s.pendingApprovalIds)
        assertTrue(s.stoppedForAway)
        assertEquals(42.5, s.contextPct)
        assertEquals(1.25, s.costUsd)
        assertEquals(2, s.queued)
        assertEquals(TermLink("t1", 1, 2), s.term)
        assertEquals(listOf("Yes", "No"), s.menu!!.options.map { it.label })
        assertTrue(s.loginScreen)
        assertEquals(listOf(WQueued("q1", "hello", listOf(Attachment("/a/b.png", "b.png", "image/png", 12)), 5, "c1", true)), s.queue)
        assertEquals(1, s.agentsRunning)
        assertEquals(2, s.shellsRunning)
        assertEquals(3, s.monitorsRunning)
        assertEquals(Blocked("limit", "wait", 100, 200, ProviderWire.resume(j("""{"at":1}"""))), s.blocked)
        assertFalse(s.bypassAvailable)
        assertEquals("user", s.endedBy)
        assertFalse(s.browsable)
        assertTrue(s.outsideProjects)
        assertEquals("codex", s.agent)
        assertEquals("old", s.switchedFrom)
        assertEquals("new", s.switchedTo)
        assertEquals("job1", s.agentJob)
        assertEquals(true, s.agentRunning)
        assertEquals(OutdatedClaude("1.0", "2.0"), s.agentOutdated)
        assertTrue(s.died)
        assertEquals("q?", s.question)
        assertEquals("full q", s.questionText)
        assertEquals(4, s.blockedCalls)
        assertEquals(listOf(WQueued("h1", "later", emptyList(), 0, null)), s.held)
        assertTrue(s.queueEdit)
        assertTrue(s.removeLeavesOpen)
        assertEquals("high", s.effort)
        assertEquals(30L, s.turnStartedAt)
        assertEquals(TodoNow("Running", 1, 3), s.todo)
        assertEquals(TurnNow(7, 8, 9, TurnStep("Bash", "npm test", 11, 2)), s.turn)
    }

    @Test fun projectNameFromCwd() {
        assertEquals("b", s(""","cwd":"/a/b/"""").projectName)
        assertEquals("b", s(""","cwd":"/a/b"""").projectName)
        assertEquals("~", s(""","cwd":"/"""").projectName)
        assertEquals("~", s(""","cwd":""""").projectName)
        assertEquals("name", s(""","cwd":"name"""").projectName)
        assertEquals("b", s(""","cwd":"/a/b","projectName":"  """").projectName)
    }

    @Test fun lastActivityFallsBack() {
        assertEquals(10, s(""","createdAt":10""").lastActivityAt)
        assertEquals(10, s(""","createdAt":10,"lastActivityAt":"soon"""").lastActivityAt)
        assertEquals(0, s(""","lastActivityAt":null""").lastActivityAt)
        assertEquals(12, s(""","lastActivityAt":"12"""").lastActivityAt)
    }

    @Test fun trueUnlessFalse() {
        for ((v, expected) in listOf("false" to false, "\"false\"" to false, "\"FALSE\"" to false, "true" to true, "null" to true, "1" to true, "0" to true, "\"yes\"" to true, "\"\"" to true, "{}" to true)) {
            assertEquals(expected, s(""","bypassAvailable":$v""").bypassAvailable, v)
            assertEquals(expected, s(""","browsable":$v""").browsable, v)
        }
    }

    @Test fun agentRunning() {
        assertNull(s("").agentRunning)
        assertEquals(false, s(""","agentRunning":null""").agentRunning)
        assertEquals(true, s(""","agentRunning":true""").agentRunning)
        assertEquals(false, s(""","agentRunning":"no"""").agentRunning)
    }

    @Test fun died() {
        assertTrue(s(""","died":{}""").died)
        assertFalse(s(""","died":true""").died)
        assertFalse(s(""","died":null""").died)
    }

    @Test fun agentOutdatedNeedsBoth() {
        assertNull(s(""","agentOutdated":{"runs":"1"}""").agentOutdated)
        assertNull(s(""","agentOutdated":{"runs":"1","installed":" "}""").agentOutdated)
        assertNull(s(""","agentOutdated":"1"""").agentOutdated)
    }

    @Test fun blankTextsAreNull() {
        val x = s(""","endedBy":" ","agent":"","switchedFrom":"","switchedTo":" ","agentJob":"","question":"","questionText":" ","effort":""""")
        assertNull(x.endedBy)
        assertEquals(AgentKind.CLAUDE, x.agent)
        assertNull(x.switchedFrom)
        assertNull(x.switchedTo)
        assertNull(x.agentJob)
        assertNull(x.question)
        assertNull(x.questionText)
        assertNull(x.effort)
    }

    @Test fun turnStartedAtPositive() {
        assertNull(s(""","turnStartedAt":0""").turnStartedAt)
        assertNull(s(""","turnStartedAt":-3""").turnStartedAt)
    }

    @Test fun termNeedsId() {
        assertNull(s(""","term":{"mac":1}""").term)
        assertEquals(TermLink("t", 0, 0), s(""","term":{"id":"t"}""").term)
    }

    @Test fun todo() {
        assertNull(s(""","todo":{"total":0,"done":0}""").todo)
        assertNull(s(""","todo":{}""").todo)
        assertNull(s(""","todo":null""").todo)
        assertEquals(TodoNow(null, 3, 3), s(""","todo":{"total":3,"done":9,"active":" "}""").todo)
        assertEquals(TodoNow("a", 0, 2), s(""","todo":{"total":2,"done":-4,"active":"a"}""").todo)
        assertEquals(TodoNow(null, 0, 2), s(""","todo":{"total":2}""").todo)
    }

    @Test fun turn() {
        assertNull(s("").turn)
        assertEquals(TurnNow(0, null, null, null), s(""","turn":{}""").turn)
        assertEquals(TurnNow(0, null, null, null), s(""","turn":{"waitedMs":-50,"waitingSince":0,"tokens":-1}""").turn)
        assertNull(s(""","turn":{"step":{"tool":"Bash"}}""").turn!!.step)
        assertNull(s(""","turn":{"step":{"tool":"Bash","startedAt":0}}""").turn!!.step)
        assertEquals(TurnStep("", null, 5, 0), s(""","turn":{"step":{"startedAt":5,"running":-2,"command":" "}}""").turn!!.step)
    }

    @Test fun blocked() {
        assertNull(s(""","blocked":{"text":"no kind"}""").blocked)
        assertNull(s(""","blocked":{"kind":" "}""").blocked)
        assertNull(Wire.blocked(null))
        assertEquals(Blocked("limit", "", null, null, null), Wire.blocked(j("""{"kind":"limit","resetsAt":0,"autoResumeAt":-1}""")))
    }

    @Test fun queuedIds() {
        val q = s(""","queue":[{"text":"no id"},{"id":"","text":"blank"},{"id":null},5,{"id":"x"}]""").queue
        assertEquals(listOf("", "x"), q.map { it.id })
        assertEquals(WQueued("x", "", emptyList(), 0, null, false), q[1])
        assertEquals(WQueued("", "blank", emptyList(), 0, null, false), q[0])
        assertEquals(null, s(""","held":[{"id":"h","clientId":" "}]""").held.single().clientId)
    }

    // ── the terminal menu ──

    private fun menu(m: String): TermMenu? = s(""","menu":$m""").menu

    private val two = """[{"label":"Yes"},{"label":"No"}]"""

    @Test fun menuNullCases() {
        assertNull(menu("""{"options":$two}"""))
        assertNull(menu("""{"id":"m"}"""))
        assertNull(menu("""{"id":"m","options":{}}"""))
        assertNull(menu("""{"id":"m","options":[{"label":"Only"}]}"""))
        assertNull(menu("""{"id":"m","options":[{"label":"Only"},{"detail":"no label"},"x",null]}"""))
        assertNull(menu("\"m\""))
    }

    @Test fun menuDefaults() {
        val m = menu("""{"id":"m","options":$two}""")
        assertEquals(
            TermMenu("m", null, emptyList(), listOf(TermMenu.Option("Yes", null, false), TermMenu.Option("No", null, false)), 0, false, false, null),
            m,
        )
        assertFalse(m!!.checklist)
    }

    @Test fun menuEveryField() {
        val o = j(
            """{"id":"m","title":"Pick","body":["line 1",null,"line 2"],
               "options":[{"label":"A","detail":"d","current":true,"checked":true},{"label":"B","checked":false},5,{"label":"C","checked":null}],
               "cursor":1,"more":true,"cancel":true,"alt":{"enter":"e","key":"k","label":"l"},
               "permission":{"tool":"Bash","command":"ls","question":"Allow?","why":{"r":1}},
               "steps":{"labels":["One","Two","Three"],"answered":[true,"TRUE"]},"submit":2,"shownAt":99}"""
        )
        val m = menu(o.toString())!!
        assertEquals("m", m.id)
        assertEquals("Pick", m.title)
        assertEquals(listOf("line 1", "line 2"), m.body)
        assertEquals(
            listOf(TermMenu.Option("A", "d", true, true), TermMenu.Option("B", null, false, false), TermMenu.Option("C", null, false, null)),
            m.options,
        )
        assertTrue(m.checklist)
        assertEquals(1, m.cursor)
        assertTrue(m.more)
        assertTrue(m.cancel)
        assertEquals(TermMenu.Alt("e", "k", "l"), m.alt)
        assertEquals(TermMenu.Permission("Bash", "ls", "Allow?", Why.wire(j("""{"r":1}"""))), m.permission)
        assertEquals(TermMenu.Steps(listOf("One", "Two", "Three"), listOf(true, true, false)), m.steps)
        assertEquals(2, m.submit)
        assertEquals(99L, m.shownAt)
    }

    @Test fun menuChecked() {
        val m = menu("""{"id":"m","options":[{"label":"a"},{"label":"b","checked":null},{"label":"c","checked":false},{"label":"d","checked":true},{"label":"e","checked":"yes"}]}""")!!
        assertEquals(listOf(null, null, false, true, false), m.options.map { it.checked })
        assertTrue(m.checklist)
    }

    @Test fun menuAltMissingPart() {
        assertNull(menu("""{"id":"m","options":$two,"alt":{"enter":"e","key":"k"}}""")!!.alt)
        assertNull(menu("""{"id":"m","options":$two,"alt":{"enter":"e","key":null,"label":"l"}}""")!!.alt)
    }

    @Test fun menuPermission() {
        assertNull(menu("""{"id":"m","options":$two,"permission":{"tool":"Bash"}}""")!!.permission)
        assertEquals(
            TermMenu.Permission(null, null, "Q", null),
            menu("""{"id":"m","options":$two,"permission":{"question":"Q","command":" "}}""")!!.permission,
        )
    }

    @Test fun menuSteps() {
        assertNull(menu("""{"id":"m","options":$two,"steps":{"labels":[]}}""")!!.steps)
        assertNull(menu("""{"id":"m","options":$two,"steps":{}}""")!!.steps)
        assertEquals(
            TermMenu.Steps(listOf("a", "b"), listOf(false, false)),
            menu("""{"id":"m","options":$two,"steps":{"labels":["a","b"]}}""")!!.steps,
        )
        assertEquals(
            TermMenu.Steps(listOf("a", "b", "c"), listOf(false, true, false)),
            menu("""{"id":"m","options":$two,"steps":{"labels":["a","b","c"],"answered":[1,"True"]}}""")!!.steps,
        )
    }

    @Test fun menuSubmit() {
        assertEquals(0, menu("""{"id":"m","options":$two,"submit":0}""")!!.submit)
        assertEquals(1, menu("""{"id":"m","options":$two,"submit":1}""")!!.submit)
        assertNull(menu("""{"id":"m","options":$two,"submit":2}""")!!.submit)
        assertNull(menu("""{"id":"m","options":$two,"submit":-1}""")!!.submit)
        assertNull(menu("""{"id":"m","options":$two,"submit":"x"}""")!!.submit)
    }
}
