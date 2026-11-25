package com.prudnikweb.hypernova.widget

import com.prudnikweb.hypernova.data.AgentKind
import com.prudnikweb.hypernova.data.AllowRule
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.WApproval
import com.prudnikweb.hypernova.widget.WidgetModel.Answering
import com.prudnikweb.hypernova.widget.WidgetModel.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NeedsModelTest : NeedsModelBaseTest() {
    private fun one(vararg sources: WidgetModel.Source, live: Boolean = true, answering: Map<String, Answering> = emptyMap(), done: Set<String> = emptySet(), kept: WidgetModel? = null) =
        WidgetModel.of(sources.toList(), live, answering, done, kept)

    private fun rowsOf(s: WidgetModel.Source, answering: Map<String, Answering> = emptyMap(), done: Set<String> = emptySet()) =
        one(s, answering = answering, done = done).groups.flatMap { it.rows }

    private fun only(s: WidgetModel.Source, answering: Map<String, Answering> = emptyMap(), done: Set<String> = emptySet()) =
        rowsOf(s, answering, done).single()

    // ---- the computers ----

    @Test fun groupsInTheSourcesOrderAndNothingWaitingLeftOut() {
        val m = one(
            source(id = "b", name = "beta", approvals = listOf(approval("a1", "s1"))),
            source(id = "c", name = "calm"),
            source(id = "a", name = "alpha", approvals = listOf(approval("a2", "s2"), approval("a3", "s3"))),
        )
        assertTrue(m.paired)
        assertTrue(m.known)
        assertTrue(m.live)
        assertEquals(listOf("b", "a"), m.groups.map { it.server })
        assertEquals(listOf("beta", "alpha"), m.groups.map { it.name })
        assertEquals(3, m.count)
        assertEquals(0L, m.updatedAt)
    }

    @Test fun anUnpairedSourceDoesntCount() {
        val m = one(source(id = "x", link = LinkState.Unpaired, approvals = listOf(approval("a1", "s1"))), source(id = "y", name = "yes"), live = false)
        assertTrue(m.paired)
        assertFalse(m.live)
        assertTrue(m.groups.isEmpty())
        assertTrue(m.offline.isEmpty())
    }

    @Test fun noneCountingIsUnpaired() {
        val m = one(source(link = LinkState.Unpaired, approvals = listOf(approval("a1", "s1"))))
        assertEquals(WidgetModel.unpaired(), m)
        assertFalse(m.paired)
        assertFalse(m.live)
        assertFalse(m.known)
        assertTrue(m.groups.isEmpty())
        assertEquals(WidgetModel.unpaired(), one())
    }

    @Test fun knownOnlyOnceSomethingSyncedOrWasKept() {
        assertFalse(one(source(synced = false)).known)
        assertTrue(one(source(synced = false), source(id = "b", synced = true)).known)
        val kept = WidgetModel(paired = true, live = false, known = true, groups = listOf(WidgetModel.Group("srv", "studio", listOf(row()))))
        val m = one(source(synced = false), kept = kept)
        assertTrue(m.known)
        assertTrue(m.groups.single().kept)
        // Kept for another computer only: still nothing known.
        assertFalse(one(source(id = "other", synced = false), kept = kept).known)
    }

    @Test fun anOfflineComputerIsNamedWithAndWithoutRows() {
        val m = one(
            source(id = "a", name = "attic", link = LinkState.Offline, approvals = listOf(approval("a1", "s1"))),
            source(id = "b", name = "basement", link = LinkState.Offline),
            source(id = "c", name = "cellar", link = LinkState.Reconnecting),
        )
        assertEquals(listOf("attic", "basement"), m.offline)
        val g = m.groups.single()
        assertTrue(g.offline)
        assertFalse(g.kept)
        val r = g.rows.single()
        assertFalse(r.deny)
        assertFalse(r.allow)
        assertTrue(r.whole)
    }

    @Test fun anOfflineComputersCutMaskedAndTerminalRowsStillOnlyOpen() {
        val m = one(
            source(
                link = LinkState.Offline,
                sessions = listOf(session("s3", term = term, menu = dialog(command = "curl -u admin:hunter22 https://x"))),
                approvals = listOf(
                    approval("a1", "s1", input = mapOf("command" to "echo " + "word ".repeat(100))),
                    approval("a2", "s2", input = mapOf("command" to "export API_TOKEN=abc123def456 && deploy")),
                ),
            ),
        )
        val rows = m.groups.single().rows
        assertEquals(3, rows.size)
        assertTrue(rows.none { it.whole })
        assertTrue(rows.all { !it.deny && !it.allow })
    }

    @Test fun anOfflineKeptGroupIsBoth() {
        val kept = WidgetModel(paired = true, live = false, known = true, groups = listOf(WidgetModel.Group("srv", "studio", listOf(row()))))
        val g = one(source(link = LinkState.Offline, synced = false), kept = kept).groups.single()
        assertTrue(g.kept)
        assertTrue(g.offline)
    }

    // ---- approvals ----

    @Test fun theOldestOpenApprovalIsTheRowAndTheOthersAreMore() {
        val s = source(
            sessions = listOf(session("s1", name = "Fix it", project = "api")),
            approvals = listOf(
                approval("c", "s1", createdAt = 20),
                approval("b", "s1", createdAt = 10, input = mapOf("command" to "make")),
                approval("a", "s1", createdAt = 10, input = mapOf("command" to "ls")),
                approval("z", "s1", createdAt = 5),
            ),
        )
        val r = only(s, done = setOf("z"))
        assertEquals("a", r.askId)
        assertEquals("ls", r.detail)
        assertEquals(2, r.more)
        assertEquals(10L, r.since)
        assertEquals("Fix it", r.title)
        assertEquals("api", r.project)
    }

    @Test fun aSessionWhoseEveryApprovalIsDoneHasNoRow() {
        val s = source(
            sessions = listOf(session("s1", state = SessionState.NeedsYou, term = term, menu = dialog())),
            approvals = listOf(approval("a1", "s1"), approval("a2", "s1")),
        )
        assertTrue(rowsOf(s, done = setOf("a1", "a2")).isEmpty())
    }

    @Test fun anApprovalWhoseSessionIsMissing() {
        val r = only(source(approvals = listOf(approval("a1", "gone"))))
        assertEquals("", r.title)
        assertEquals("", r.project)
        assertEquals("gone", r.sessionId)
    }

    @Test fun aToolsRow() {
        val r = only(source(sessions = listOf(session("s1", name = "  Deploy  ")), approvals = listOf(approval("a1", "s1", createdAt = 7, expiresAt = 99, input = mapOf("command" to "  git push  ")))))
        assertEquals(Kind.Tool, r.kind)
        assertEquals("Bash", r.tool)
        assertEquals("git push", r.detail)
        assertTrue(r.whole)
        assertEquals("a1", r.askId)
        assertEquals(7L, r.since)
        assertEquals(99L, r.expiresAt)
        assertTrue(r.deny)
        assertTrue(r.allow)
        assertNull(r.answering)
        assertEquals("Deploy", r.title)
        assertEquals(-1, r.allowChoice)
        assertEquals(-1, r.denyChoice)
        assertEquals(WidgetModel.answerable(approval("a1", "s1", input = mapOf("command" to "  git push  "))), r.detail)
    }

    @Test fun aToolThatIsntWholeStillOffersDenyAndAllow() {
        val r = only(source(approvals = listOf(approval("a1", "s1", toolName = "Edit", input = mapOf("file_path" to "/a/b"), summary = "Edit: /a/b\nmore"))))
        assertEquals(Kind.Tool, r.kind)
        assertEquals("Edit", r.tool)
        assertFalse(r.whole)
        assertEquals("/a/b more", r.detail)
        assertTrue(r.deny)
        assertTrue(r.allow)
        assertEquals(0L, r.expiresAt)
    }

    @Test fun aQuestionsRow() {
        val r = only(source(approvals = listOf(approval("a1", "s1", kind = "inquiry", toolName = "AskUserQuestion", questions = listOf(question("Which\n  database?"))))))
        assertEquals(Kind.Question, r.kind)
        assertEquals("", r.tool)
        assertEquals("Which database?", r.detail)
        assertFalse(r.whole)
        assertFalse(r.deny)
        assertFalse(r.allow)
    }

    @Test fun aPlansRow() {
        val r = only(source(approvals = listOf(approval("a1", "s1", kind = "proposal", toolName = "ExitPlanMode", plan = "\n## Ship the widget\n\nsteps"))))
        assertEquals(Kind.Plan, r.kind)
        assertEquals("", r.tool)
        assertEquals("Ship the widget", r.detail)
        assertFalse(r.deny)
        assertFalse(r.allow)
    }

    // ---- the server's kind words (Change 4) ----

    @Test fun aCallIsAToolsAskAndAWholeCommandOffersAllow() {
        val r = only(source(approvals = listOf(approval("a1", "s1", kind = "call", input = mapOf("command" to " npm test ")))))
        assertEquals(Kind.Tool, r.kind)
        assertEquals("Bash", r.tool)
        assertEquals("npm test", r.detail)
        assertTrue(r.whole)
        assertTrue(r.deny)
        assertTrue(r.allow)
    }

    /** The row an unknown kind word gives for [a]'s content (the old behaviour for any unknown word). */
    private fun unknownWordRow(a: WApproval) = only(source(approvals = listOf(a.copy(kind = "mystery"))))

    @Test fun theOldWordQuestionIsNowAnUnknownWord() {
        val a = approval("a1", "s1", kind = "question", toolName = "AskUserQuestion", input = mapOf("command" to "pick one"), questions = listOf(question("Which database?")))
        val r = only(source(approvals = listOf(a)))
        assertEquals(Kind.Tool, r.kind)
        assertEquals("AskUserQuestion", r.tool)
        assertEquals("pick one", r.detail)
        assertFalse(r.whole)
        assertTrue(r.allow)
        assertEquals(unknownWordRow(a), r)
    }

    @Test fun theOldWordPlanIsNowAnUnknownWord() {
        val a = approval("a1", "s1", kind = "plan", toolName = "ExitPlanMode", input = emptyMap(), summary = "ExitPlanMode: go ahead", plan = "# Ship the widget")
        val r = only(source(approvals = listOf(a)))
        assertEquals(Kind.Tool, r.kind)
        assertEquals("ExitPlanMode", r.tool)
        assertEquals("go ahead", r.detail)
        assertFalse(r.whole)
        assertEquals(unknownWordRow(a), r)
    }

    @Test fun theOldWordToolIsNowAnUnknownWord() {
        val a = approval("a1", "s1", kind = "tool", toolName = "Read", input = mapOf("file_path" to "/etc/hosts"), summary = "Read: /etc/hosts")
        val r = only(source(approvals = listOf(a)))
        assertEquals(Kind.Tool, r.kind)
        assertEquals("/etc/hosts", r.detail)
        assertFalse(r.whole)
        assertEquals(unknownWordRow(a), r)
        // The same ask with the new word is whole.
        assertTrue(only(source(approvals = listOf(a.copy(kind = "call")))).whole)
    }

    @Test fun anInquiryWithoutQuestionsReadsLikeAToolsDetailButStaysAQuestion() {
        val r = only(source(approvals = listOf(approval("a1", "s1", kind = "inquiry", toolName = "AskUserQuestion", input = mapOf("command" to "x")))))
        assertEquals(Kind.Question, r.kind)
        assertEquals("x", r.detail)
        assertFalse(r.allow)
    }

    @Test fun answerableReadsTheNewWords() {
        assertEquals("ls", WidgetModel.answerable(approval("a1", "s1", kind = "call", input = mapOf("command" to "ls"))))
        assertNull(WidgetModel.answerable(approval("a1", "s1", kind = "tool", input = mapOf("command" to "ls"))))
        assertNull(WidgetModel.answerable(approval("a1", "s1", kind = "proposal", input = mapOf("command" to "ls"))))
        assertNull(WidgetModel.answerable(approval("a1", "s1", kind = "inquiry", input = mapOf("command" to "ls"))))
    }

    // ---- the host reads the new words too (Change 5) ----

    /** One ask in every kind word: the new ones, the old ones, and one nobody knows. */
    private val everyWord = listOf("call", "inquiry", "proposal", "question", "plan", "tool", "mystery", "")

    @Test fun answerableHandsTheApprovalToAllowRuleAsItCame() {
        for (word in everyWord) {
            for (a in listOf(
                approval("a1", "s1", kind = word, input = mapOf("command" to "git status")),
                approval("a1", "s1", kind = word, toolName = "WebFetch", input = mapOf("url" to "https://example.org/a"), summary = "WebFetch: example"),
                approval("a1", "s1", kind = word, toolName = "Read", input = mapOf("file_path" to "/srv/app.log")),
            )) {
                assertEquals(word, AllowRule.answerable(a), WidgetModel.answerable(a))
                assertEquals(word, AllowRule.answerable(a, 5), WidgetModel.answerable(a, 5))
            }
        }
    }

    @Test fun aRowsDetailIsAllowRulesDetailOfTheApprovalAsItCame() {
        for (word in everyWord) {
            val a = approval(
                "a1", "s1", kind = word, toolName = "Read", input = mapOf("file_path" to "/srv/app.log"),
                summary = "Read: the log", questions = listOf(question("Which log?")), plan = "## Rotate the logs",
            )
            val r = only(source(approvals = listOf(a)))
            assertEquals(word, AllowRule.detail(a).first, r.detail)
        }
    }

    @Test fun onlyACallReachesAllowRulesToolRows() {
        val call = approval("a1", "s1", kind = "call", toolName = "WebSearch", input = mapOf("query" to "kotlin flows"), summary = "WebSearch: kotlin flows")
        val r = only(source(approvals = listOf(call)))
        assertTrue(r.whole)
        assertEquals("kotlin flows", r.detail)
        assertEquals("kotlin flows", WidgetModel.answerable(call))
        for (old in listOf("tool", "question", "plan")) {
            val o = call.copy(kind = old)
            val ro = only(source(approvals = listOf(o)))
            assertEquals(Kind.Tool, ro.kind)
            assertFalse(ro.whole)
            assertNull(WidgetModel.answerable(o))
            assertEquals(unknownWordRow(o), ro)
        }
    }

    @Test fun anInquiryAndAProposalReadTheirOwnTextThroughAllowRule() {
        val q = only(source(approvals = listOf(approval("a1", "s1", kind = "inquiry", toolName = "AskUserQuestion", questions = listOf(question("Deploy to which region?"))))))
        assertEquals(Kind.Question, q.kind)
        assertEquals("Deploy to which region?", q.detail)
        val p = only(source(approvals = listOf(approval("a1", "s1", kind = "proposal", toolName = "ExitPlanMode", summary = "ExitPlanMode: plan", plan = "# Split the build"))))
        assertEquals(Kind.Plan, p.kind)
        assertEquals("Split the build", p.detail)
        // The old words don't read a question's or a plan's text any more.
        val oq = only(source(approvals = listOf(approval("a1", "s1", kind = "question", toolName = "AskUserQuestion", input = emptyMap(), summary = "AskUserQuestion: ask", questions = listOf(question("Deploy to which region?"))))))
        assertEquals("ask", oq.detail)
        val op = only(source(approvals = listOf(approval("a1", "s1", kind = "plan", toolName = "ExitPlanMode", input = emptyMap(), summary = "ExitPlanMode: plan", plan = "# Split the build"))))
        assertEquals("plan", op.detail)
    }

    @Test fun aCommandWithAPasswordIsShownMaskedWithAllow() {
        val r = only(source(approvals = listOf(approval("a1", "s1", input = mapOf("command" to "export API_TOKEN=abc123def456 && deploy")))))
        assertFalse(r.whole)
        assertTrue(r.detail.contains("•••"))
        assertFalse(r.detail.contains("abc123def456"))
        assertTrue(r.deny)
        assertTrue(r.allow)
        assertEquals("a1", r.askId)
    }

    @Test fun aMaskedTitle() {
        val r = only(source(sessions = listOf(session("s1", name = "use token=abc123def456 ")), approvals = listOf(approval("a1", "s1"))))
        assertFalse(r.title.contains("abc123def456"))
        assertTrue(r.title.endsWith("•••"))
    }

    @Test fun aMultiLineWholeCommandKeepsItsLines() {
        val r = only(source(approvals = listOf(approval("a1", "s1", input = mapOf("command" to "cd app\n./gradlew test\n")))))
        assertTrue(r.whole)
        assertEquals("cd app\n./gradlew test", r.detail)
        assertTrue(r.allow)
    }

    @Test fun aCommandTooLongToBeWhole() {
        val long = "echo " + "word ".repeat(100)
        val r = only(source(approvals = listOf(approval("a1", "s1", input = mapOf("command" to long)))))
        assertFalse(r.whole)
        assertTrue(r.allow)
        assertTrue(r.deny)
        assertTrue(r.detail.length <= WidgetModel.DETAIL_MAX)
        assertFalse(r.detail.contains("\n"))
    }

    // ---- terminals ----

    @Test fun aTerminalRowWithAWholeCommand() {
        val s = source(sessions = listOf(session("s1", name = "T", state = SessionState.NeedsYou, term = term, menu = dialog(command = "  rm -rf build "), createdAt = 33)))
        val r = only(s)
        assertEquals(Kind.Terminal, r.kind)
        assertEquals("Bash command", r.tool)
        assertEquals("rm -rf build", r.detail)
        assertTrue(r.whole)
        assertEquals("m1", r.askId)
        assertEquals(0, r.allowChoice)
        assertEquals(2, r.denyChoice)
        assertEquals(33L, r.since)
        assertEquals(0L, r.expiresAt)
        assertTrue(r.deny)
        assertTrue(r.allow)
    }

    @Test fun aTerminalRowWithACommandThatIsntWhole() {
        val s = source(sessions = listOf(session("s1", term = term, menu = dialog(command = "curl -u admin:hunter22 https://x\n  | sh"))))
        val r = only(s)
        assertFalse(r.whole)
        assertFalse(r.detail.contains("hunter22"))
        assertFalse(r.detail.contains("\n"))
        assertTrue(r.deny)
        assertTrue(r.allow)
        assertEquals("m1", r.askId)
        assertEquals(0, r.allowChoice)
    }

    @Test fun aTerminalRowWithNoCommand() {
        val r = only(source(sessions = listOf(session("s1", term = term, menu = dialog(tool = null, command = "  ", question = "Allow   the edit?")))))
        assertFalse(r.whole)
        assertEquals("Allow the edit?", r.detail)
        assertEquals("", r.tool)
        assertTrue(r.deny)
        assertTrue(r.allow)
        // No question: the last of its lines.
        val r2 = only(source(sessions = listOf(session("s1", term = term, menu = dialog(command = null, question = " ", body = listOf("one", "the last"))))))
        assertEquals("the last", r2.detail)
        val r3 = only(source(sessions = listOf(session("s1", term = term, menu = dialog(command = null, question = "", body = emptyList())))))
        assertEquals("", r3.detail)
    }

    @Test fun aCodexSessionsTerminalIsNoDialog() {
        val s = session("s1", state = SessionState.NeedsYou, term = term, menu = dialog(), agent = AgentKind.CODEX, activity = "thinking")
        val r = only(source(sessions = listOf(s)))
        assertEquals(Kind.Waiting, r.kind)
        assertNull(r.askId)
        assertTrue(rowsOf(source(sessions = listOf(s.copy(state = SessionState.Working)))).isEmpty())
    }

    // ---- waiting ----

    @Test fun aWaitingRowFromTheMenusTitle() {
        val r = only(source(sessions = listOf(session("s1", state = SessionState.NeedsYou, menu = menu(title = "Pick a  model", body = listOf("x")), createdAt = 4, activity = "act"))))
        assertEquals(Kind.Waiting, r.kind)
        assertEquals("Pick a model", r.detail)
        assertNull(r.askId)
        assertFalse(r.deny)
        assertFalse(r.allow)
        assertEquals(4L, r.since)
        assertEquals("", r.tool)
        assertFalse(r.whole)
    }

    @Test fun aWaitingRowFromTheMenusBody() {
        val r = only(source(sessions = listOf(session("s1", state = SessionState.NeedsYou, menu = menu(title = " ", body = listOf("", "Choose one", "  "))))))
        assertEquals("Choose one", r.detail)
    }

    @Test fun aWaitingRowFromTheActivity() {
        val r = only(source(sessions = listOf(session("s1", state = SessionState.NeedsYou, menu = menu(title = null, body = listOf(" ")), activity = "Waiting\nfor input"))))
        assertEquals("Waiting for input", r.detail)
        val masked = only(source(sessions = listOf(session("s1", state = SessionState.NeedsYou, activity = "run --password hunter2abc"))))
        assertFalse(masked.detail.contains("hunter2abc"))
    }

    @Test fun endedAndSwitchedSessionsAreLeftOut() {
        val s = source(
            sessions = listOf(
                session("s1", state = SessionState.NeedsYou, phase = Phase.Ended),
                session("s2", state = SessionState.NeedsYou, switchedTo = "s9"),
                session("s3", term = term, menu = dialog(), phase = Phase.Ended),
                session("s4", state = SessionState.Idle),
            ),
        )
        assertTrue(rowsOf(s).isEmpty())
    }

    @Test fun aSessionWithApprovalsGetsOnlyTheApprovalsRow() {
        val s = source(
            sessions = listOf(session("s1", state = SessionState.NeedsYou, term = term, menu = dialog())),
            approvals = listOf(approval("a1", "s1")),
        )
        assertEquals(Kind.Tool, only(s).kind)
        // An ended session's approval is still a row.
        val ended = source(sessions = listOf(session("s1", phase = Phase.Ended)), approvals = listOf(approval("a1", "s1")))
        assertEquals("a1", only(ended).askId)
    }

    @Test fun theOrderIsSinceThenSessionId() {
        val s = source(
            sessions = listOf(
                session("s9", state = SessionState.NeedsYou, createdAt = 5),
                session("s2", state = SessionState.NeedsYou, createdAt = 5),
                session("s0", term = term, menu = dialog(), createdAt = 50),
            ),
            approvals = listOf(approval("a1", "s5", createdAt = 1), approval("a2", "s7", createdAt = 6)),
        )
        assertEquals(listOf("s5", "s2", "s9", "s7", "s0"), rowsOf(s).map { it.sessionId })
    }

    // ---- answering and done ----

    @Test fun answeringIsOnTheRow() {
        val s = source(sessions = listOf(session("s2", term = term, menu = dialog(id = "m1"))), approvals = listOf(approval("a1", "s1")))
        val rows = rowsOf(s, answering = mapOf("a1" to Answering.Allowing, "m1" to Answering.Failed))
        assertEquals(Answering.Allowing, rows[0].answering)
        assertEquals(Answering.Failed, rows[1].answering)
    }

    @Test fun doneHidesApprovalsAndDialogs() {
        val s = source(sessions = listOf(session("s2", state = SessionState.NeedsYou, term = term, menu = dialog(id = "m1"))), approvals = listOf(approval("a1", "s1")))
        assertTrue(rowsOf(s, done = setOf("a1", "m1")).isEmpty())
    }

    // ---- kept ----

    private val keptModel = WidgetModel(
        paired = true, live = false, known = true, updatedAt = 500,
        groups = listOf(
            WidgetModel.Group("srv", "stored name", listOf(row(sessionId = "s1", askId = "a1"), row(sessionId = "s2", askId = "a2"), row(sessionId = "s3", askId = null, kind = Kind.Waiting))),
            WidgetModel.Group("other", "elsewhere", listOf(row(server = "other"))),
        ),
    )

    @Test fun keptRowsOnlyOpenWithoutTheDoneOnes() {
        val m = one(source(name = "studio", synced = false), done = setOf("a2"), answering = mapOf("a1" to Answering.Allowing), kept = keptModel)
        val g = m.groups.single()
        assertTrue(g.kept)
        assertFalse(g.offline)
        assertEquals("studio", g.name)
        assertEquals(listOf("s1", "s3"), g.rows.map { it.sessionId })
        assertTrue(g.rows.all { !it.deny && !it.allow && it.answering == null })
    }

    @Test fun theKeptNameWhenTheSourceHasNone() {
        val m = one(source(name = "", synced = false), kept = keptModel)
        assertEquals("stored name", m.groups.single().name)
    }

    @Test fun aKeptGroupLeftWithNoRowsIsntThere() {
        val m = one(source(synced = false), done = setOf("a1", "a2"), kept = keptModel.copy(groups = listOf(keptModel.groups[0].copy(rows = keptModel.groups[0].rows.take(2)))))
        assertTrue(m.groups.isEmpty())
        assertTrue(m.known)
    }

    @Test fun aSyncedSourceIgnoresWhatWasKept() {
        val m = one(source(synced = true), kept = keptModel)
        assertTrue(m.groups.isEmpty())
    }

    // ---- at ----

    private val timed = WidgetModel(
        paired = true, live = false, known = true, updatedAt = 10,
        groups = listOf(
            WidgetModel.Group("a", "A", listOf(row(sessionId = "s1", expiresAt = 100), row(sessionId = "s2", expiresAt = 0))),
            WidgetModel.Group("b", "B", listOf(row(server = "b", expiresAt = 100))),
            WidgetModel.Group("c", "C", listOf(row(server = "c", expiresAt = 101))),
        ),
    )

    @Test fun atRemovesWhatExpiredIncludingAtNow() {
        val m = timed.at(100)
        assertEquals(listOf("a", "c"), m.groups.map { it.server })
        assertEquals(listOf("s2"), m.groups[0].rows.map { it.sessionId })
        assertEquals(10L, m.updatedAt)
    }

    @Test fun atWithNothingRemovedIsTheSameModel() {
        assertSame(timed, timed.at(99))
    }

    @Test fun aLiveModelIsReturnedAsItIs() {
        val live = timed.copy(live = true)
        assertSame(live, live.at(1_000))
    }

    // ---- sameContent ----

    @Test fun sameContentLeavesTheTimeAside() {
        assertTrue(timed.sameContent(timed.copy(updatedAt = 999)))
        assertFalse(timed.sameContent(timed.copy(live = true)))
        assertFalse(timed.sameContent(null))
        assertFalse(timed.sameContent(timed.at(100)))
    }

    // ---- the host's rules, unchanged ----

    @Test fun theHostsRules() {
        assertEquals(400, WidgetModel.DETAIL_MAX)
        assertEquals("a b", WidgetModel.oneLine("  a \n\t b "))
        assertNull(WidgetModel.exactText(""))
        assertEquals("ls", WidgetModel.exactText("ls"))
        assertNull(WidgetModel.answerable(approval("a1", "s1", kind = "inquiry", questions = listOf(question("q")))))
        assertEquals("ls", WidgetModel.answerable(approval("a1", "s1", input = mapOf("command" to " ls "))))
    }

    @Test fun anUnpairedModel() {
        val u = WidgetModel.unpaired()
        assertEquals(WidgetModel(paired = false, live = false, known = false, groups = emptyList()), u)
        assertEquals(0, u.count)
        assertTrue(u.offline.isEmpty())
        assertEquals(0L, u.updatedAt)
    }
}
