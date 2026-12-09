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
    private fun s(fields: String) = Decode.chat(j("""{"ref":"s"$fields}"""))

    @Test fun requiredId() {
        assertFailsWith<JSONException> { Decode.chat(JSONObject()) }
        assertFailsWith<JSONException> { Decode.chat(j("""{"ref":null}""")) }
        assertFailsWith<JSONException> { Decode.chat(j("""{"ref":5}""")) }
        assertEquals("", Decode.chat(j("""{"ref":""}""")).ref)
    }

    @Test fun defaults() {
        val expected = ChatRecord(
            ref = "s", heading = "", workFolder = "", workspaceName = "~", startedIn = "this_app", condition = "resting",
            backendRef = null, llm = null, askMode = "default",
            madeTime = 0, recentTime = 0, latestWords = null, busyWith = null,
            openPermitRefs = emptyList(), pausedAway = false, contextUsedPercent = null, dollars = null, waitingCount = 0,
        )
        assertEquals(expected, Decode.chat(j("""{"ref":"s"}""")))
        val d = Decode.chat(j("""{"ref":"s"}"""))
        assertTrue(d.canSkipAsking)
        assertTrue(d.canOpenFolder)
        assertEquals(EngineKind.CLAUDE, d.engine)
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
        val s = Decode.chat(o)
        assertEquals("s1", s.ref)
        assertEquals("T", s.heading)
        assertEquals("/home/me/app", s.workFolder)
        assertEquals("App", s.workspaceName)
        assertEquals("tty", s.startedIn)
        assertEquals("your_turn", s.condition)
        assertEquals("anthropic", s.backendRef)
        assertEquals("m", s.llm)
        assertEquals("acceptEdits", s.askMode)
        assertEquals(10, s.madeTime)
        assertEquals(20, s.recentTime)
        assertEquals("last", s.latestWords)
        assertEquals("Bash: ls", s.busyWith)
        assertEquals(listOf("a1", "a2"), s.openPermitRefs)
        assertTrue(s.pausedAway)
        assertEquals(42.5, s.contextUsedPercent)
        assertEquals(1.25, s.dollars)
        assertEquals(2, s.waitingCount)
        assertEquals(TtyLine("t1", 1, 2), s.tty)
        assertEquals(listOf("Yes", "No"), s.dialog!!.alternatives.map { it.caption })
        assertTrue(s.loginScreen)
        assertEquals(listOf(UpcomingRecord("q1", "hello", listOf(Enclosure("/a/b.png", "b.png", "image/png", 12)), 5, "c1", true)), s.upcoming)
        assertEquals(1, s.busyWorkerCount)
        assertEquals(2, s.shellsRunning)
        assertEquals(3, s.monitorsRunning)
        assertEquals(HoldUp("cap_hit", "wait", 100, 200, BackendDecode.pickUp(j("""{"moment":1}"""))), s.heldUp)
        assertFalse(s.canSkipAsking)
        assertEquals("user", s.closedBy)
        assertFalse(s.canOpenFolder)
        assertTrue(s.beyondWorkspaces)
        assertEquals("codex", s.engine)
        assertEquals("old", s.movedFrom)
        assertEquals("new", s.movedTo)
        assertEquals("job1", s.agentJob)
        assertEquals(true, s.agentRunning)
        assertEquals(OutdatedClaude("1.0", "2.0"), s.agentOutdated)
        assertTrue(s.died)
        assertEquals("q?", s.question)
        assertEquals("full q", s.questionText)
        assertEquals(4, s.blockedCalls)
        assertEquals(listOf(UpcomingRecord("h1", "later", emptyList(), 0, null)), s.held)
        assertTrue(s.queueEdit)
        assertTrue(s.removeLeavesOpen)
        assertEquals("high", s.effort)
        assertEquals(30L, s.turnStartedAt)
        assertEquals(TodoNow("Running", 1, 3), s.todo)
        assertEquals(TurnNow(7, 8, 9, TurnStep("Bash", "npm test", 11, 2)), s.turn)
    }

    @Test fun projectNameFromCwd() {
        assertEquals("b", s(""","workFolder":"/a/b/"""").workspaceName)
        assertEquals("b", s(""","workFolder":"/a/b"""").workspaceName)
        assertEquals("~", s(""","workFolder":"/"""").workspaceName)
        assertEquals("~", s(""","workFolder":""""").workspaceName)
        assertEquals("name", s(""","workFolder":"name"""").workspaceName)
        assertEquals("b", s(""","workFolder":"/a/b","workspaceName":"  """").workspaceName)
    }

    @Test fun lastActivityFallsBack() {
        assertEquals(10, s(""","madeTime":10""").recentTime)
        assertEquals(10, s(""","madeTime":10,"recentTime":"soon"""").recentTime)
        assertEquals(0, s(""","recentTime":null""").recentTime)
        assertEquals(12, s(""","recentTime":"12"""").recentTime)
    }

    @Test fun trueUnlessFalse() {
        for ((v, expected) in listOf("false" to false, "\"false\"" to false, "\"FALSE\"" to false, "true" to true, "null" to true, "1" to true, "0" to true, "\"yes\"" to true, "\"\"" to true, "{}" to true)) {
            assertEquals(expected, s(""","canSkipAsking":$v""").canSkipAsking, v)
            assertEquals(expected, s(""","canOpenFolder":$v""").canOpenFolder, v)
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
        assertNull(x.closedBy)
        assertEquals(EngineKind.CLAUDE, x.engine)
        assertNull(x.movedFrom)
        assertNull(x.movedTo)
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
        assertNull(s(""","tty":{"computerCols":1}""").tty)
        assertEquals(TtyLine("t", 0, 0), s(""","tty":{"ref":"t"}""").tty)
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
        assertNull(s(""","heldUp":{"content":"no kind"}""").heldUp)
        assertNull(s(""","heldUp":{"cause":" "}""").heldUp)
        assertNull(Decode.holdUp(null))
        assertEquals(HoldUp("cap_hit", "", null, null, null), Decode.holdUp(j("""{"cause":"cap_hit","refillTime":0,"wakeTime":-1}""")))
    }

    @Test fun queuedIds() {
        val q = s(""","upcoming":[{"content":"no id"},{"ref":"","content":"blank"},{"ref":null},5,{"ref":"x"}]""").upcoming
        assertEquals(listOf("", "x"), q.map { it.ref })
        assertEquals(UpcomingRecord("x", "", emptyList(), 0, null, false), q[1])
        assertEquals(UpcomingRecord("", "blank", emptyList(), 0, null, false), q[0])
        assertEquals(null, s(""","parked":[{"ref":"h","sendRef":" "}]""").held.single().sendRef)
    }

    // ── the terminal menu ──

    private fun menu(m: String): Dialog? = s(""","dialog":$m""").dialog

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
            Dialog("m", null, emptyList(), listOf(Dialog.Choice("Yes", null, false), Dialog.Choice("No", null, false)), 0, false, false, null),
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
        assertEquals("m", m.ref)
        assertEquals("Pick", m.heading)
        assertEquals(listOf("line 1", "line 2"), m.mainText)
        assertEquals(
            listOf(Dialog.Choice("A", "d", true, true), Dialog.Choice("B", null, false, false), Dialog.Choice("C", null, false, null)),
            m.alternatives,
        )
        assertTrue(m.checklist)
        assertEquals(1, m.caret)
        assertTrue(m.beyondShown)
        assertTrue(m.backOut)
        assertEquals(Dialog.Alternate("e", "k", "l"), m.alternate)
        assertEquals(Dialog.Permission("Bash", "ls", "Allow?", Why.wire(j("""{"r":1}"""))), m.permission)
        assertEquals(Dialog.Steps(listOf("One", "Two", "Three"), listOf(true, true, false)), m.steps)
        assertEquals(2, m.submit)
        assertEquals(99L, m.shownAt)
    }

    @Test fun menuChecked() {
        val m = menu("""{"ref":"m","alternatives":[{"caption":"a"},{"caption":"b","ticked":null},{"caption":"c","ticked":false},{"caption":"d","ticked":true},{"caption":"e","ticked":"yes"}]}""")!!
        assertEquals(listOf(null, null, false, true, false), m.alternatives.map { it.checked })
        assertTrue(m.checklist)
    }

    @Test fun menuAltMissingPart() {
        assertNull(menu("""{"ref":"m","alternatives":$two,"alternate":{"submitKey":"e","field":"k"}}""")!!.alternate)
        assertNull(menu("""{"ref":"m","alternatives":$two,"alternate":{"submitKey":"e","field":null,"caption":"l"}}""")!!.alternate)
    }

    @Test fun menuPermission() {
        assertNull(menu("""{"ref":"m","alternatives":$two,"permission":{"function":"Bash"}}""")!!.permission)
        assertEquals(
            Dialog.Permission(null, null, "Q", null),
            menu("""{"ref":"m","alternatives":$two,"permission":{"inquiry":"Q","invocation":" "}}""")!!.permission,
        )
    }

    @Test fun menuSteps() {
        assertNull(menu("""{"ref":"m","alternatives":$two,"pages":{"captions":[]}}""")!!.steps)
        assertNull(menu("""{"ref":"m","alternatives":$two,"pages":{}}""")!!.steps)
        assertEquals(
            Dialog.Steps(listOf("a", "b"), listOf(false, false)),
            menu("""{"ref":"m","alternatives":$two,"pages":{"captions":["a","b"]}}""")!!.steps,
        )
        assertEquals(
            Dialog.Steps(listOf("a", "b", "c"), listOf(false, true, false)),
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
        val defaults = Decode.chat(j("""{"ref":"s"}"""))
        assertEquals(defaults, Decode.chat(old))
        // The old id key alone is no longer an id.
        assertFailsWith<JSONException> { Decode.chat(j("""{"id":"s"}""")) }
        // Old names inside new containers aren't read either.
        val inner = s(""","tty":{"id":"t"},"dialog":{"id":"m","options":[{"label":"a"},{"label":"b"}]},"upcoming":[{"id":"q"}],"heldUp":{"kind":"limit"},"todo":{"total":2},"round":{"step":{"startedAt":5}}""")
        assertNull(inner.tty)
        assertNull(inner.dialog)
        assertEquals(emptyList(), inner.upcoming)
        assertNull(inner.heldUp)
        assertNull(inner.todo)
        assertEquals(TurnNow(0, null, null, null), inner.turn)
    }

    // ── Change 10: how many pull requests wait for review ──

    private fun prs(value: String) = s(""","reviewPrCount":$value""").reviewPrs

    @Test fun reviewPrsAbsent() = assertEquals(0, s("").reviewPrs)
    @Test fun reviewPrsNull() = assertEquals(0, prs("null"))
    @Test fun reviewPrsOne() = assertEquals(1, prs("1"))
    @Test fun reviewPrsSix() = assertEquals(6, prs("6"))
    @Test fun reviewPrsIntMax() = assertEquals(2147483647, prs("2147483647"))
    @Test fun reviewPrsWholeDouble() = assertEquals(2, prs("2.0"))
    @Test fun reviewPrsZero() = assertEquals(0, prs("0"))
    @Test fun reviewPrsNegative() = assertEquals(0, prs("-3"))
    @Test fun reviewPrsFraction() = assertEquals(0, prs("1.5"))
    @Test fun reviewPrsJustAboveIntMax() = assertEquals(0, prs("2147483648"))
    @Test fun reviewPrsHuge() = assertEquals(0, prs("1e12"))
    @Test fun reviewPrsText() = assertEquals(0, prs("\"3\""))
    @Test fun reviewPrsFlag() = assertEquals(0, prs("true"))
    @Test fun reviewPrsObject() = assertEquals(0, prs("""{"count":3}"""))
    @Test fun reviewPrsList() = assertEquals(0, prs("[3]"))

    // The two sessions from review/snapshot.json, exactly as the file has them.
    private val sessReview = """
            {
              "ref": "sess-review",
              "heading": "Sort the widgets",
              "workFolder": "/home/me/Projects/app-parser-fix",
              "workspaceName": "app-parser-fix",
              "startedIn": "tty",
              "condition": "resting",
              "backendRef": "anthropic",
              "llm": null,
              "depth": null,
              "askMode": "default",
              "canSkipAsking": false,
              "madeTime": 1800000000000,
              "recentTime": 1800000000000,
              "roundLaunchTime": null,
              "latestWords": null,
              "busyWith": null,
              "todo": null,
              "openPermitRefs": [],
              "pausedAway": false,
              "contextUsedPercent": null,
              "dollars": null,
              "upcoming": [],
              "waitingCount": 0,
              "tty": null,
              "dialog": null,
              "busyWorkerCount": 0,
              "heldUp": null,
              "closedBy": null,
              "canOpenFolder": true,
              "beyondWorkspaces": false,
              "runsAsJob": "review01",
              "engineBusy": false,
              "blockedCalls": 0,
              "inquiry": null,
              "upcomingEdit": true,
              "reviewPrCount": 1
            }
    """

    private val sessJob = """
            {
              "ref": "sess-job",
              "heading": "Old job",
              "workFolder": "/home/me/Projects/app-parser-fix",
              "workspaceName": "app-parser-fix",
              "startedIn": "tty",
              "condition": "busy",
              "backendRef": "anthropic",
              "llm": null,
              "depth": null,
              "askMode": "default",
              "canSkipAsking": false,
              "madeTime": 1800000000000,
              "recentTime": 1800000000000,
              "latestWords": null,
              "busyWith": null,
              "openPermitRefs": [],
              "pausedAway": false,
              "contextUsedPercent": null,
              "dollars": null,
              "upcoming": [],
              "waitingCount": 0,
              "tty": null,
              "dialog": null,
              "busyWorkerCount": 0,
              "heldUp": null,
              "roundLaunchTime": 1800000000000,
              "round": {
                "waitedMs": 0,
                "waitingSince": null,
                "units": null,
                "currentTool": null
              },
              "inquiry": null,
              "engineOutdated": {
                "tally": "2.1.312",
                "present": "2.1.314"
              },
              "closedBy": null,
              "canOpenFolder": true,
              "beyondWorkspaces": false,
              "runsAsJob": "old00001",
              "engineBusy": true,
              "blockedCalls": 0,
              "upcomingEdit": true,
              "todo": null
            }
    """

    @Test fun reviewPrsSnapshotSessions() {
        assertEquals(1, Decode.chat(j(sessReview)).reviewPrs)
        assertEquals(0, Decode.chat(j(sessJob)).reviewPrs)
    }

    @Test fun reviewPrsThroughOverview() {
        val o = Decode.overview(j("""{"chats":[$sessReview,$sessJob]}"""))
        assertEquals(listOf("sess-review", "sess-job"), o.chats.map { it.ref })
        assertEquals(listOf(1, 0), o.chats.map { it.reviewPrs })
    }

    @Test fun reviewPrsConstructorDefault() {
        val c = ChatRecord(
            ref = "s", heading = "", workFolder = "", workspaceName = "~", startedIn = "this_app", condition = "resting",
            backendRef = null, llm = null, askMode = "default",
            madeTime = 0, recentTime = 0, latestWords = null, busyWith = null,
            openPermitRefs = emptyList(), pausedAway = false, contextUsedPercent = null, dollars = null, waitingCount = 0,
        )
        assertEquals(0, c.reviewPrs)
    }

    @Test fun reviewPrsChangesNothingElse() {
        val with = j(sessReview)
        val without = j(sessReview).apply { remove("reviewPrCount") }
        val a = Decode.chat(with)
        val b = Decode.chat(without)
        assertEquals(1, a.reviewPrs)
        assertEquals(0, b.reviewPrs)
        assertEquals(b, a.copy(reviewPrs = 0))
    }

    // ── Change 14: a session that runs isolated ──

    private val isolationLan =
        """{"network":"lan","directories":[{"location":"/Users/me/code/app","isWritable":true},{"location":"/Users/me/data","isWritable":false}]}"""

    /** A session with several fields set, so "every other field equal" means something. */
    private val isoBase =
        """{"ref":"iso-1","heading":"Isolated run","workFolder":"/Users/me/code/app","condition":"working","madeTime":1800000000000,""" +
            """"recentTime":1800000005000,"llm":"opus","openPermitRefs":["p1"],"waitingCount":2,"verb":"Pondering","reviewPrCount":3}"""

    private fun isoWith(value: String?) =
        Decode.chat(j(isoBase).apply { if (value != null) put("isolation", JSONObject("""{"v":$value}""").opt("v")) })

    @Test fun change14IsolationLanTwoFolders() {
        val c = isoWith(isolationLan)
        val expected = Isolation(
            "lan",
            listOf(IsolatedFolder("/Users/me/code/app", true), IsolatedFolder("/Users/me/data", false)),
        )
        assertEquals(expected, c.isolation)
        assertEquals(Isolation.read(j(isolationLan)), c.isolation)
        assertEquals(listOf("/Users/me/code/app", "/Users/me/data"), c.isolation!!.directories.map { it.location })
        assertEquals(listOf(true, false), c.isolation!!.directories.map { it.isWritable })
        // Every other field is as without the key.
        assertEquals(isoWith(null), c.copy(isolation = null))
    }

    @Test fun change14IsolationAbsentOrNotOne() {
        val without = isoWith(null)
        assertNull(without.isolation)
        assertEquals("iso-1", without.ref)
        assertEquals(3, without.reviewPrs)
        assertEquals("Pondering", without.verb)
        for (v in listOf("null", "\"lan\"", """{"network":"moon","directories":[{"location":"/a","isWritable":true}]}""")) {
            val c = isoWith(v)
            assertNull(c.isolation, v)
            assertEquals(without, c, v)
        }
    }

    @Test fun change14FixtureSessionsWithoutIsolation() {
        for (text in listOf(sessReview, sessJob)) {
            val o = j(text)
            assertFalse(o.has("isolation"))
            val c = Decode.chat(o)
            assertNull(c.isolation)
            // Reads as before: the fields Change 10 checked, and the same record with the key present but not an isolation.
            assertEquals(c, Decode.chat(j(text).put("isolation", JSONObject.NULL)))
        }
        assertEquals(1, Decode.chat(j(sessReview)).reviewPrs)
        assertEquals("sess-review", Decode.chat(j(sessReview)).ref)
        val o = Decode.overview(j("""{"chats":[$sessReview,$sessJob]}"""))
        assertEquals(listOf(null, null), o.chats.map { it.isolation })
    }

    @Test fun change14ConstructorDefault() {
        val c = ChatRecord(
            "s", "", "", "~", "this_app", "resting", null, null, "default", 0, 0, null, null,
            emptyList(), false, null, null, 0,
        )
        assertNull(c.isolation)
    }

    // ── Change 15: the name a session takes once its question is answered ──

    /** A session with several fields set (an isolation too), so "every other field equal" means something. */
    private val headingBase =
        """{"ref":"ph-1","heading":"Old name","workFolder":"/Users/me/code/app","condition":"waiting","madeTime":1800000000000,""" +
            """"recentTime":1800000005000,"llm":"opus","openPermitRefs":["p1"],"waitingCount":1,"verb":"Pondering","reviewPrCount":2,""" +
            """"inquiry":"q-1","isolation":$isolationLan}"""

    private fun headingWith(value: String?) =
        Decode.chat(j(headingBase).apply { if (value != null) put("pendingHeading", JSONObject("""{"v":$value}""").opt("v")) })

    @Test fun change15PendingHeadingRead() {
        val c = headingWith("\"Parser fix\"")
        assertEquals("Parser fix", c.pendingHeading)
        assertEquals("Old name", c.heading)
        // Kept as sent: not trimmed.
        assertEquals("  Parser fix ", headingWith("\"  Parser fix \"").pendingHeading)
        // Every other field is as without the key.
        assertEquals(headingWith(null), c.copy(pendingHeading = null))
    }

    @Test fun change15PendingHeadingAbsentOrNotOne() {
        val without = headingWith(null)
        assertNull(without.pendingHeading)
        assertEquals("ph-1", without.ref)
        assertEquals(2, without.reviewPrs)
        assertEquals("Pondering", without.verb)
        assertEquals("lan", without.isolation?.network)
        for (v in listOf("null", "\"\"", "\"  \"", "\"\\t\"", "3", "1.5", "true", "{}", """["Parser fix"]""", """{"name":"Parser fix"}""")) {
            val c = headingWith(v)
            assertNull(c.pendingHeading, v)
            assertEquals(without, c, v)
        }
    }

    @Test fun change15FixtureSessionsWithoutPendingHeading() {
        for (text in listOf(sessReview, sessJob)) {
            val o = j(text)
            assertFalse(o.has("pendingHeading"))
            val c = Decode.chat(o)
            assertNull(c.pendingHeading)
            assertNull(c.isolation)
            // Reads as before: the same record with the key present but not a name.
            assertEquals(c, Decode.chat(j(text).put("pendingHeading", JSONObject.NULL)))
            assertEquals(c, Decode.chat(j(text).put("pendingHeading", "  ")))
        }
        assertEquals(1, Decode.chat(j(sessReview)).reviewPrs)
        assertEquals(0, Decode.chat(j(sessJob)).reviewPrs)
        assertEquals("sess-review", Decode.chat(j(sessReview)).ref)
        val o = Decode.overview(j("""{"chats":[$sessReview,$sessJob]}"""))
        assertEquals(listOf(null, null), o.chats.map { it.pendingHeading })
    }

    @Test fun change15ConstructorDefault() {
        val c = ChatRecord(
            "s", "", "", "~", "this_app", "resting", null, null, "default", 0, 0, null, null,
            emptyList(), false, null, null, 0,
        )
        assertNull(c.pendingHeading)
        val named = ChatRecord(
            ref = "s", heading = "", workFolder = "", workspaceName = "~", startedIn = "this_app", condition = "resting",
            backendRef = null, llm = null, askMode = "default", madeTime = 0, recentTime = 0, latestWords = null,
            busyWith = null, openPermitRefs = emptyList(), pausedAway = false, contextUsedPercent = null, dollars = null,
            waitingCount = 0, pendingHeading = "Parser fix",
        )
        assertEquals("Parser fix", named.pendingHeading)
        assertNull(named.isolation)
    }
}
