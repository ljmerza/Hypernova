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
    private fun s(fields: String) = Wire.session(j("""{"ref":"s"$fields}"""))

    @Test fun requiredId() {
        assertFailsWith<JSONException> { Wire.session(JSONObject()) }
        assertFailsWith<JSONException> { Wire.session(j("""{"ref":null}""")) }
        assertFailsWith<JSONException> { Wire.session(j("""{"ref":5}""")) }
        assertEquals("", Wire.session(j("""{"ref":""}""")).id)
    }

    @Test fun defaults() {
        val expected = WSession(
            id = "s", title = "", cwd = "", projectName = "~", origin = "this_app", state = "resting",
            providerId = null, model = null, permissionMode = "default",
            createdAt = 0, lastActivityAt = 0, lastText = null, activity = null,
            pendingApprovalIds = emptyList(), stoppedForAway = false, contextPct = null, costUsd = null, queued = 0,
        )
        assertEquals(expected, Wire.session(j("""{"ref":"s"}""")))
        val d = Wire.session(j("""{"ref":"s"}"""))
        assertTrue(d.bypassAvailable)
        assertTrue(d.browsable)
        assertEquals(AgentKind.CLAUDE, d.agent)
        assertNull(d.agentRunning)
    }

    @Test fun everyField() {
        val o = j(
            """{"ref":"s1","heading":"T","workFolder":"/home/me/app","workspaceName":"App","startedIn":"tty","condition":"your_turn",
               "backendRef":"anthropic","llm":"m","askMode":"acceptEdits","madeTime":10,"recentTime":20,
               "latestWords":"last","busyWith":"Bash: ls","openPermitRefs":["a1",null,"a2"],"pausedAway":true,
               "contextUsedPercent":42.5,"dollars":1.25,"waitingCount":2,"tty":{"ref":"t1","computerCols":1,"handsetCols":2},
               "dialog":{"ref":"m1","alternatives":[{"caption":"Yes"},{"caption":"No"}]},"loginScreen":true,
               "upcoming":[{"ref":"q1","content":"hello","documents":[{"location":"/a/b.png","mediaType":"image/png","byteCount":12}],"moment":5,"sendRef":"c1","openForChange":true}],
               "busyWorkerCount":1,"shellsRunning":2,"monitorsRunning":3,
               "heldUp":{"cause":"cap_hit","content":"wait","refillTime":100,"wakeTime":200,"pickUp":{"moment":1}},
               "canSkipAsking":false,"closedBy":"user","canOpenFolder":false,"beyondWorkspaces":true,"engine":"codex",
               "movedFrom":"old","movedTo":"new","runsAsJob":"job1","engineBusy":true,
               "engineOutdated":{"tally":"1.0","present":"2.0"},"died":{"cause":"exit 1"},"inquiry":"q?","inquiryWords":"full q",
               "blockedCalls":4,"parked":[{"ref":"h1","content":"later"}],"upcomingEdit":true,"removeLeavesOpen":true,"depth":"high",
               "roundLaunchTime":30,"todo":{"ongoing":"Running","finishedCount":1,"count":3},
               "round":{"waitedMs":7,"waitingSince":8,"units":9,"currentTool":{"function":"Bash","invocation":"npm test","launchTime":11,"inFlight":2}}}"""
        )
        val s = Wire.session(o)
        assertEquals("s1", s.id)
        assertEquals("T", s.title)
        assertEquals("/home/me/app", s.cwd)
        assertEquals("App", s.projectName)
        assertEquals("tty", s.origin)
        assertEquals("your_turn", s.state)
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
        assertEquals(Blocked("cap_hit", "wait", 100, 200, ProviderWire.resume(j("""{"moment":1}"""))), s.blocked)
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
        assertEquals("b", s(""","workFolder":"/a/b/"""").projectName)
        assertEquals("b", s(""","workFolder":"/a/b"""").projectName)
        assertEquals("~", s(""","workFolder":"/"""").projectName)
        assertEquals("~", s(""","workFolder":""""").projectName)
        assertEquals("name", s(""","workFolder":"name"""").projectName)
        assertEquals("b", s(""","workFolder":"/a/b","workspaceName":"  """").projectName)
    }

    @Test fun lastActivityFallsBack() {
        assertEquals(10, s(""","madeTime":10""").lastActivityAt)
        assertEquals(10, s(""","madeTime":10,"recentTime":"soon"""").lastActivityAt)
        assertEquals(0, s(""","recentTime":null""").lastActivityAt)
        assertEquals(12, s(""","recentTime":"12"""").lastActivityAt)
    }

    @Test fun trueUnlessFalse() {
        for ((v, expected) in listOf("false" to false, "\"false\"" to false, "\"FALSE\"" to false, "true" to true, "null" to true, "1" to true, "0" to true, "\"yes\"" to true, "\"\"" to true, "{}" to true)) {
            assertEquals(expected, s(""","canSkipAsking":$v""").bypassAvailable, v)
            assertEquals(expected, s(""","canOpenFolder":$v""").browsable, v)
        }
    }

    @Test fun agentRunning() {
        assertNull(s("").agentRunning)
        assertEquals(false, s(""","engineBusy":null""").agentRunning)
        assertEquals(true, s(""","engineBusy":true""").agentRunning)
        assertEquals(false, s(""","engineBusy":"no"""").agentRunning)
    }

    @Test fun died() {
        assertTrue(s(""","died":{}""").died)
        assertFalse(s(""","died":true""").died)
        assertFalse(s(""","died":null""").died)
    }

    @Test fun agentOutdatedNeedsBoth() {
        assertNull(s(""","engineOutdated":{"tally":"1"}""").agentOutdated)
        assertNull(s(""","engineOutdated":{"tally":"1","present":" "}""").agentOutdated)
        assertNull(s(""","engineOutdated":"1"""").agentOutdated)
    }

    @Test fun blankTextsAreNull() {
        val x = s(""","closedBy":" ","engine":"","movedFrom":"","movedTo":" ","runsAsJob":"","inquiry":"","inquiryWords":" ","depth":""""")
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
        assertNull(s(""","roundLaunchTime":0""").turnStartedAt)
        assertNull(s(""","roundLaunchTime":-3""").turnStartedAt)
    }

    @Test fun termNeedsId() {
        assertNull(s(""","tty":{"computerCols":1}""").term)
        assertEquals(TermLink("t", 0, 0), s(""","tty":{"ref":"t"}""").term)
    }

    @Test fun todo() {
        assertNull(s(""","todo":{"count":0,"finishedCount":0}""").todo)
        assertNull(s(""","todo":{}""").todo)
        assertNull(s(""","todo":null""").todo)
        assertEquals(TodoNow(null, 3, 3), s(""","todo":{"count":3,"finishedCount":9,"ongoing":" "}""").todo)
        assertEquals(TodoNow("a", 0, 2), s(""","todo":{"count":2,"finishedCount":-4,"ongoing":"a"}""").todo)
        assertEquals(TodoNow(null, 0, 2), s(""","todo":{"count":2}""").todo)
    }

    @Test fun turn() {
        assertNull(s("").turn)
        assertEquals(TurnNow(0, null, null, null), s(""","round":{}""").turn)
        assertEquals(TurnNow(0, null, null, null), s(""","round":{"waitedMs":-50,"waitingSince":0,"units":-1}""").turn)
        assertNull(s(""","round":{"currentTool":{"function":"Bash"}}""").turn!!.step)
        assertNull(s(""","round":{"currentTool":{"function":"Bash","launchTime":0}}""").turn!!.step)
        assertEquals(TurnStep("", null, 5, 0), s(""","round":{"currentTool":{"launchTime":5,"inFlight":-2,"invocation":" "}}""").turn!!.step)
    }

    @Test fun blocked() {
        assertNull(s(""","heldUp":{"content":"no kind"}""").blocked)
        assertNull(s(""","heldUp":{"cause":" "}""").blocked)
        assertNull(Wire.blocked(null))
        assertEquals(Blocked("cap_hit", "", null, null, null), Wire.blocked(j("""{"cause":"cap_hit","refillTime":0,"wakeTime":-1}""")))
    }

    @Test fun queuedIds() {
        val q = s(""","upcoming":[{"content":"no id"},{"ref":"","content":"blank"},{"ref":null},5,{"ref":"x"}]""").queue
        assertEquals(listOf("", "x"), q.map { it.id })
        assertEquals(WQueued("x", "", emptyList(), 0, null, false), q[1])
        assertEquals(WQueued("", "blank", emptyList(), 0, null, false), q[0])
        assertEquals(null, s(""","parked":[{"ref":"h","sendRef":" "}]""").held.single().clientId)
    }

    // ── the terminal menu ──

    private fun menu(m: String): TermMenu? = s(""","dialog":$m""").menu

    private val two = """[{"caption":"Yes"},{"caption":"No"}]"""

    @Test fun menuNullCases() {
        assertNull(menu("""{"alternatives":$two}"""))
        assertNull(menu("""{"ref":"m"}"""))
        assertNull(menu("""{"ref":"m","alternatives":{}}"""))
        assertNull(menu("""{"ref":"m","alternatives":[{"caption":"Only"}]}"""))
        assertNull(menu("""{"ref":"m","alternatives":[{"caption":"Only"},{"subline":"no label"},"x",null]}"""))
        assertNull(menu("\"m\""))
    }

    @Test fun menuDefaults() {
        val m = menu("""{"ref":"m","alternatives":$two}""")
        assertEquals(
            TermMenu("m", null, emptyList(), listOf(TermMenu.Option("Yes", null, false), TermMenu.Option("No", null, false)), 0, false, false, null),
            m,
        )
        assertFalse(m!!.checklist)
    }

    @Test fun menuEveryField() {
        val o = j(
            """{"ref":"m","heading":"Pick","mainText":["line 1",null,"line 2"],
               "alternatives":[{"caption":"A","subline":"d","selected":true,"ticked":true},{"caption":"B","ticked":false},5,{"caption":"C","ticked":null}],
               "caret":1,"beyondShown":true,"backOut":true,"alternate":{"submitKey":"e","field":"k","caption":"l"},
               "permission":{"function":"Bash","invocation":"ls","inquiry":"Allow?","because":{"r":1}},
               "pages":{"captions":["One","Two","Three"],"repliedTo":[true,"TRUE"]},"submit":2,"appearTime":99}"""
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
        val m = menu("""{"ref":"m","alternatives":[{"caption":"a"},{"caption":"b","ticked":null},{"caption":"c","ticked":false},{"caption":"d","ticked":true},{"caption":"e","ticked":"yes"}]}""")!!
        assertEquals(listOf(null, null, false, true, false), m.options.map { it.checked })
        assertTrue(m.checklist)
    }

    @Test fun menuAltMissingPart() {
        assertNull(menu("""{"ref":"m","alternatives":$two,"alternate":{"submitKey":"e","field":"k"}}""")!!.alt)
        assertNull(menu("""{"ref":"m","alternatives":$two,"alternate":{"submitKey":"e","field":null,"caption":"l"}}""")!!.alt)
    }

    @Test fun menuPermission() {
        assertNull(menu("""{"ref":"m","alternatives":$two,"permission":{"function":"Bash"}}""")!!.permission)
        assertEquals(
            TermMenu.Permission(null, null, "Q", null),
            menu("""{"ref":"m","alternatives":$two,"permission":{"inquiry":"Q","invocation":" "}}""")!!.permission,
        )
    }

    @Test fun menuSteps() {
        assertNull(menu("""{"ref":"m","alternatives":$two,"pages":{"captions":[]}}""")!!.steps)
        assertNull(menu("""{"ref":"m","alternatives":$two,"pages":{}}""")!!.steps)
        assertEquals(
            TermMenu.Steps(listOf("a", "b"), listOf(false, false)),
            menu("""{"ref":"m","alternatives":$two,"pages":{"captions":["a","b"]}}""")!!.steps,
        )
        assertEquals(
            TermMenu.Steps(listOf("a", "b", "c"), listOf(false, true, false)),
            menu("""{"ref":"m","alternatives":$two,"pages":{"captions":["a","b","c"],"repliedTo":[1,"True"]}}""")!!.steps,
        )
    }

    @Test fun menuSubmit() {
        assertEquals(0, menu("""{"ref":"m","alternatives":$two,"submit":0}""")!!.submit)
        assertEquals(1, menu("""{"ref":"m","alternatives":$two,"submit":1}""")!!.submit)
        assertNull(menu("""{"ref":"m","alternatives":$two,"submit":2}""")!!.submit)
        assertNull(menu("""{"ref":"m","alternatives":$two,"submit":-1}""")!!.submit)
        assertNull(menu("""{"ref":"m","alternatives":$two,"submit":"x"}""")!!.submit)
    }

    // ── Change 5: only the new wire names are read ──

    @Test fun oldNamesNoLongerRead() {
        val old = j(
            """{"ref":"s","title":"T","cwd":"/home/me/app","projectName":"App","origin":"terminal","state":"needs_you",
               "providerId":"anthropic","model":"m","permissionMode":"acceptEdits","createdAt":10,"lastActivityAt":20,
               "lastText":"last","activity":"Bash: ls","pendingApprovalIds":["a1"],"stoppedForAway":true,
               "contextPct":42.5,"costUsd":1.25,"queued":2,"term":{"id":"t1","mac":1,"phone":2},
               "menu":{"id":"m1","options":[{"label":"Yes"},{"label":"No"}]},
               "queue":[{"id":"q1","text":"hello"}],"agentsRunning":1,"blocked":{"kind":"limit"},
               "bypassAvailable":false,"endedBy":"user","browsable":false,"outsideProjects":true,"agent":"codex",
               "switchedFrom":"old","switchedTo":"new","agentJob":"job1","agentRunning":true,
               "agentOutdated":{"runs":"1.0","installed":"2.0"},"question":"q?","questionText":"full q",
               "held":[{"id":"h1","text":"later"}],"queueEdit":true,"effort":"high","turnStartedAt":30,"turn":{"waitedMs":7}}"""
        )
        val defaults = Wire.session(j("""{"ref":"s"}"""))
        assertEquals(defaults, Wire.session(old))
        // The old id key alone is no longer an id.
        assertFailsWith<JSONException> { Wire.session(j("""{"id":"s"}""")) }
        // Old names inside new containers aren't read either.
        val inner = s(""","tty":{"id":"t"},"dialog":{"id":"m","options":[{"label":"a"},{"label":"b"}]},"upcoming":[{"id":"q"}],"heldUp":{"kind":"limit"},"todo":{"total":2},"round":{"step":{"startedAt":5}}""")
        assertNull(inner.term)
        assertNull(inner.menu)
        assertEquals(emptyList(), inner.queue)
        assertNull(inner.blocked)
        assertNull(inner.todo)
        assertEquals(TurnNow(0, null, null, null), inner.turn)
    }
}
