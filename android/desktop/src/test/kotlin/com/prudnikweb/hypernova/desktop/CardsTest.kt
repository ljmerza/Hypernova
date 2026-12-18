package com.prudnikweb.hypernova.desktop

import com.prudnikweb.hypernova.data.Ruling
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.TerminalAsk
import com.prudnikweb.hypernova.data.TodoNow
import com.prudnikweb.hypernova.data.Decode
import com.prudnikweb.hypernova.ui.home.HomeGroup
import com.prudnikweb.hypernova.ui.home.homeGroup
import com.prudnikweb.hypernova.ui.home.homeGroups
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/** What a card says and offers, by the phone's rule (HomeCardTest.noBlindAllow, WidgetModelTest). */
class CardsTest {
    private fun ask(kind: String, tool: String, input: String) = Decode.permit(
        JSONObject("""{"ref":"ap1","chatRef":"s1","category":"$kind","function":"$tool","gist":"$tool: …","toolArgs":$input}"""),
    )

    private fun session(state: ChatState, name: String = "t", id: String = "s1", agents: Int = 0, phase: ChatStage = ChatStage.from(state), todo: TodoNow? = null, activity: String = "") =
        Chat(id, id, name, "alpha", state, "opus", "default", activity, 0L, stage = phase, busyWorkerCount = agents, todo = todo)

    @Test fun aWholeCommandCanBeAllowed() {
        assertEquals(CardOffer.Whole("ap1", "Bash", "git push origin main"), CardOffer.of(ask("call", "Bash", """{"command":"git push origin main"}""")))
        assertEquals(CardOffer.Whole("ap1", "Read", "/p/a.kt"), CardOffer.of(ask("call", "Read", """{"file_path":"/p/a.kt"}""")))
        // Line breaks and all: it's shown as it will run.
        assertEquals(CardOffer.Whole("ap1", "Bash", "a\nb"), CardOffer.of(ask("call", "Bash", """{"command":"a\nb"}""")))
    }

    @Test fun noBlindAllow() {
        // Too long to show whole, a secret that would be masked, an edit (only its path shows).
        val long = "echo " + "x".repeat(500)
        assertTrue(CardOffer.of(ask("call", "Bash", """{"command":"$long"}""")) is CardOffer.Partial)
        assertTrue(CardOffer.of(ask("call", "Edit", """{"file_path":"/p/a.kt","old_string":"a","new_string":"b"}""")) is CardOffer.Partial)
        // Characters that hide or reorder what follows.
        assertTrue(CardOffer.of(ask("call", "Bash", """{"command":"rm -rf ‮/ safe"}""")) is CardOffer.Partial)
        assertTrue(CardOffer.of(ask("call", "Bash", """{"command":"ls​"}""")) is CardOffer.Partial)
    }

    @Test fun whatsMaskedIsNeverShownAndNeverAllowed() {
        val offer = CardOffer.of(ask("call", "Bash", """{"command":"curl -H 'Authorization: Bearer sk-ant-api03-abcdefghijklmnopqrstuvwxyz0123456789' https://x"}"""))
        assertTrue(offer is CardOffer.Partial)
        val detail = (offer as CardOffer.Partial).detail
        assertFalse(detail, detail.contains("sk-ant"))
        assertTrue(detail, detail.contains("•••"))
    }

    @Test fun questionsAndPlansAreForThePhone() {
        assertEquals(CardOffer.InChat("ap1", plan = false), CardOffer.of(ask("inquiry", "AskUserQuestion", "{}")))
        assertEquals(CardOffer.InChat("ap1", plan = true), CardOffer.of(ask("proposal", "ExitPlanMode", "{}")))
        assertNull(CardOffer.of(null, session(ChatState.Resting)))
    }

    private fun terminal(command: String?) = TerminalAsk("m1", "Bash command", command, listOf("Do you want to proceed?"), allow = 0, deny = 2, extras = emptyList())

    @Test fun aTerminalsDialogGoesByTheSameRule() {
        assertEquals(CardOffer.Whole("m1", "Bash command", "npm test", terminal("npm test")), CardOffer.of(terminal("npm test")))
        val none = CardOffer.of(terminal(null))
        assertTrue(none is CardOffer.Partial)
        val long = CardOffer.of(terminal("x".repeat(500)))
        assertTrue(long is CardOffer.Partial)
        assertTrue((long as CardOffer.Partial).detail.length <= 400)
    }

    /** A hub that records what's asked of it: only its answering calls should ever be reached here. */
    private class Calls {
        val approvals = mutableListOf<Pair<String, Ruling>>()
        val menus = mutableListOf<Int?>()
        val hub: Station = Proxy.newProxyInstance(Station::class.java.classLoader, arrayOf(Station::class.java)) { _, m, args ->
            // A value class in its signature mangles the name: pickInDialog-yxL6bBk.
            when (m.name.substringBefore('-')) {
                "answerApproval" -> { approvals += (args[0] as String) to (args[1] as Ruling); true }
                // A suspend Result<Unit> comes back as its value.
                "pickInDialog" -> { menus += args[2] as Int?; Unit }
                else -> error("unexpected ${m.name}")
            }
        } as Station
    }

    /** Was "allowIsRefusedForWhatCantBeReadWhoeverAsks": since 2026-12-18 only a question or a plan has no Allow here. */
    @Test fun allowIsRefusedOnlyForAQuestionOrAPlan() = runBlocking {
        val c = Calls()
        assertTrue(answerCard(c.hub, "s1", CardOffer.Partial("ap1", "Bash", "…"), allow = true) { })
        assertEquals(listOf("ap1" to Ruling.Grant), c.approvals)
        assertFalse(answerCard(c.hub, "s1", CardOffer.InChat("ap2", plan = false), allow = true) { })
        assertFalse(answerCard(c.hub, "s1", CardOffer.InChat("ap2", plan = false), allow = false) { })
        assertEquals("nothing more went out", 1, c.approvals.size)
    }

    @Test fun denyAndAllowGoForAnyTool() = runBlocking {
        val c = Calls()
        assertTrue(answerCard(c.hub, "s1", CardOffer.Partial("a", "Bash", "…"), allow = false) { })
        assertTrue(answerCard(c.hub, "s1", CardOffer.Whole("b", "Bash", "ls"), allow = true) { })
        assertTrue(answerCard(c.hub, "s1", CardOffer.Partial("c", "Edit", "/p/a.kt"), allow = true) { })
        assertEquals(listOf("a" to Ruling.Refuse, "b" to Ruling.Grant, "c" to Ruling.Grant), c.approvals)
    }

    @Test fun aTerminalsDialogIsAnsweredThroughItsMenu() = runBlocking {
        val c = Calls()
        val whole = CardOffer.of(terminal("npm test"))
        assertTrue(answerCard(c.hub, "s1", whole, allow = true) { })
        assertTrue(answerCard(c.hub, "s1", whole, allow = false) { })
        assertEquals("its Yes, then its last No", listOf<Int?>(0, 2), c.menus)
        assertTrue("never the approval route", c.approvals.isEmpty())
        // One that can't be read whole has Allow too (2026-12-18), through the same menu.
        val notWhole = CardOffer.of(terminal(null))
        assertTrue(answerCard(c.hub, "s1", notWhole, allow = true) { })
        assertEquals(listOf<Int?>(0, 2, 0), c.menus)
        assertTrue(answerCard(c.hub, "s1", notWhole, allow = false) { })
        assertEquals(listOf<Int?>(0, 2, 0, 2), c.menus)
    }

    @Test fun theGroupsAreThePhones() {
        assertEquals(HomeGroup.NeedsInput, homeGroup(session(ChatState.YourTurn)))
        assertEquals(HomeGroup.Working, homeGroup(session(ChatState.Busy)))
        assertEquals("its agents count, though its main agent is idle", HomeGroup.Working, homeGroup(session(ChatState.Resting, agents = 2)))
        assertEquals(HomeGroup.Completed, homeGroup(session(ChatState.Resting)))
        assertEquals(HomeGroup.Completed, homeGroup(session(ChatState.Resting, phase = ChatStage.Over)))
    }

    @Test fun readyForReviewComesFirstAsInClaudeCode() {
        assertEquals(listOf(HomeGroup.ReadyForReview, HomeGroup.NeedsInput, HomeGroup.Working, HomeGroup.Completed), HomeGroup.entries)
        val review = session(ChatState.Resting, "r", "r").copy(reviewPrs = 6)
        assertEquals(HomeGroup.ReadyForReview, homeGroup(review))
        assertEquals("its agents run, its own agent rests", HomeGroup.ReadyForReview, homeGroup(review.copy(busyWorkerCount = 1)))
        assertEquals(HomeGroup.NeedsInput, homeGroup(review.copy(condition = ChatState.YourTurn, stage = ChatStage.YourTurn)))
        assertEquals(HomeGroup.Working, homeGroup(review.copy(condition = ChatState.Busy, stage = ChatStage.Busy)))
        assertEquals(HomeGroup.Completed, homeGroup(review.copy(stage = ChatStage.Over)))
        assertEquals(HomeGroup.Completed, homeGroup(review.copy(stage = ChatStage.Broke)))
        val g = homeGroups(listOf(session(ChatState.Resting, "c", "1"), session(ChatState.Busy, "b", "2"), session(ChatState.YourTurn, "n", "3"), review))
        assertEquals(listOf(HomeGroup.ReadyForReview, HomeGroup.NeedsInput, HomeGroup.Working, HomeGroup.Completed), g.map { it.first })
        assertEquals(listOf("r"), g[0].second.map { it.name })
        // Its mark says the count as Claude Code's list does.
        assertEquals("6 PRs", reviewMark(review))
        assertEquals("1 PR", reviewMark(review.copy(reviewPrs = 1)))
        assertEquals(null, reviewMark(session(ChatState.Resting)))
    }

    @Test fun groupsGoInOrderEmptyOnesOutAToZWithin() {
        val g = homeGroups(listOf(session(ChatState.Resting, "z", "1"), session(ChatState.Busy, "b", "2"), session(ChatState.Busy, "A", "3")))
        assertEquals(listOf(HomeGroup.Working, HomeGroup.Completed), g.map { it.first })
        assertEquals(listOf("A", "b"), g[0].second.map { it.name })
    }

    @Test fun aPlainShellStaysCompletedWithAMarkAndAMonitorIsWorkingWithout() {
        val shell = session(ChatState.Resting).copy(shellsRunning = 2)
        assertEquals(HomeGroup.Completed, homeGroup(shell))
        assertEquals("2 shells", shellMark(shell))
        assertEquals("1 shell", shellMark(session(ChatState.Resting).copy(shellsRunning = 1)))
        assertEquals(null, shellMark(session(ChatState.Resting)))
        val monitor = session(ChatState.Resting).copy(shellsRunning = 1, monitorsRunning = 1)
        assertEquals(HomeGroup.Working, homeGroup(monitor))
        assertEquals(null, shellMark(monitor))
        val both = session(ChatState.Resting).copy(shellsRunning = 2, monitorsRunning = 1)
        assertEquals(HomeGroup.Working, homeGroup(both))
        assertEquals("1 shell", shellMark(both))
        // An ended session runs nothing as far as anyone can say.
        assertEquals(null, shellMark(session(ChatState.Resting, phase = ChatStage.Over).copy(shellsRunning = 1)))
    }

    @Test fun aWorkingCardSaysItsTodoElseItsActivity() {
        assertEquals("Bash: npm test", doingLine(session(ChatState.Busy, activity = "Bash: npm test")))
        assertEquals("Running the tests 3/7", doingLine(session(ChatState.Busy, activity = "x", todo = TodoNow("Running the tests", 3, 7))))
        assertEquals("x", doingLine(session(ChatState.Busy, activity = "x", todo = TodoNow(" ", 3, 7))))
    }

    @Test fun aWorkingRowSaysClaudeCodesOwnWordInPlaceOfThinking() {
        val thinking = session(ChatState.Busy, activity = "Thinking")
        assertEquals("Pondering…", doingLine(thinking.copy(verb = "Pondering")))
        assertEquals("no word: as before", "Thinking", doingLine(thinking))
        assertEquals("Bash: npm test", doingLine(session(ChatState.Busy, activity = "Bash: npm test").copy(verb = "Pondering")))
        assertEquals(RowLine("Pondering…", RowLine.Tone.Quiet), rowLine(null, thinking.copy(verb = "Pondering")))
    }

    // ─── The list and the pane ───

    private val zone = java.time.ZoneOffset.UTC

    @Test fun theArrowsWalkTheListAndStopAtItsEnds() {
        val order = listOf("a", "b", "c")
        assertEquals("b", neighbour(order, "a", 1))
        assertEquals("a", neighbour(order, "b", -1))
        assertEquals("c", neighbour(order, "c", 1))
        assertEquals("a", neighbour(order, "a", -1))
        assertEquals("from nothing, down", "a", neighbour(order, null, 1))
        assertEquals("from nothing, up", "c", neighbour(order, null, -1))
        assertEquals("from a row that's gone", "a", neighbour(order, "gone", 1))
        assertNull(neighbour(emptyList(), null, 1))
    }

    @Test fun aRowsItemIsCountedPastTheSeams() {
        val g = homeGroups(listOf(session(ChatState.YourTurn, "n", "1"), session(ChatState.Busy, "a", "2"), session(ChatState.Busy, "b", "3"), session(ChatState.Resting, "c", "4")))
        assertEquals(listOf("1", "2", "3", "4"), orderOf(g))
        // seam, 1, seam, 2, 3, seam, 4
        assertEquals(1, itemIndexOf(g, "1"))
        assertEquals(3, itemIndexOf(g, "2"))
        assertEquals(4, itemIndexOf(g, "3"))
        assertEquals(6, itemIndexOf(g, "4"))
        assertNull(itemIndexOf(g, "gone"))
    }

    @Test fun aRowsLineIsOneLineAndNeverShowsASecret() {
        val whole = CardOffer.of(ask("call", "Bash", """{"command":"git status\ngit push"}"""))
        assertEquals("git status git push", rowLine(whole, session(ChatState.YourTurn)).text)
        val secret = "sk-ant-api03-abcdefghijklmnopqrstuvwxyz0123456789"
        val masked = rowLine(CardOffer.of(ask("call", "Bash", """{"command":"curl -H 'Authorization: Bearer $secret' https://x"}""")), session(ChatState.YourTurn))
        assertFalse(masked.text, masked.text.contains(secret))
        val question = rowLine(CardOffer.of(ask("inquiry", "AskUserQuestion", "{}")), session(ChatState.YourTurn))
        assertEquals(Ui.desk_ask_question.text(), question.text)
        assertEquals(RowLine.Tone.Quiet, rowLine(null, session(ChatState.Busy, activity = "Bash: ls")).tone)
        assertEquals("Bash: ls", rowLine(null, session(ChatState.Busy, activity = "Bash: ls")).text)
    }

    @Test fun aRowHasAChipOnlyForWhatItsGroupDoesntSay() {
        assertFalse(rowHasChip(session(ChatState.Busy), null))
        assertFalse(rowHasChip(session(ChatState.YourTurn), null))
        assertFalse(rowHasChip(session(ChatState.Resting), null))
        assertTrue(rowHasChip(session(ChatState.Resting, phase = ChatStage.Over), null))
        assertTrue(rowHasChip(session(ChatState.Resting, phase = ChatStage.Broke), null))
        assertTrue(rowHasChip(session(ChatState.Resting), com.prudnikweb.hypernova.data.HoldUp("limit", "Limit reached")))
    }

    private fun fact(facts: List<Fact>, label: Ui) = facts.firstOrNull { it.label == label.text() }?.value

    @Test fun theFactsAreTheSessionsOwn() {
        val now = 1_800_000_000_000L
        val s = session(ChatState.Busy).copy(
            workFolder = "/home/me/proj", llm = "claude-opus-5-5", permissionLevel = "acceptEdits", startedIn = "this_app",
            madeTime = now - 3_600_000 * 2 - 60_000 * 5, touchedTime = now - 120_000, turnStartedAt = now - 300_000, busyWorkerCount = 2, waitingCount = 1, contextUsedPercent = 44.4f,
        )
        val f = factsOf(s, now, zone)
        assertEquals("/home/me/proj", fact(f, Ui.session_sheet_folder))
        assertEquals("Opus 5.5", fact(f, Ui.llm))
        assertEquals(Ui.level_caption_take.text(), fact(f, Ui.level))
        assertEquals(Ui.session_sheet_runs_mac.text(), fact(f, Ui.session_sheet_runs_in))
        assertEquals(Ui.anthropic_agent.text(), fact(f, Ui.session_sheet_agent))
        assertEquals(Ui.workers_live.format(2), fact(f, Ui.session_sheet_agents))
        assertEquals(Ui.upcoming.format(1), fact(f, Ui.upcoming_caption))
        assertEquals("44%", fact(f, Ui.st_top_bar_context))
        assertEquals("2h 5m", fact(f, Ui.session_sheet_running_for))
        assertEquals("5:00", fact(f, Ui.session_sheet_this_turn))
        assertEquals("2 minutes ago", fact(f, Ui.session_sheet_last_activity))
    }

    @Test fun whatIsntKnownIsLeftOut() {
        val f = factsOf(session(ChatState.Resting).copy(touchedTime = 0L), 1_000L, zone)
        for (u in listOf(Ui.session_sheet_folder, Ui.session_sheet_started, Ui.session_sheet_running_for, Ui.session_sheet_this_turn, Ui.session_sheet_last_activity, Ui.session_sheet_agents, Ui.upcoming_caption, Ui.st_top_bar_context)) {
            assertNull(u.name, fact(f, u))
        }
    }

    @Test fun anEndedSessionRanAndHasNoTurn() {
        val now = 1_800_000_000_000L
        val s = session(ChatState.Resting, phase = ChatStage.Over).copy(madeTime = now - 600_000, touchedTime = now - 60_000, turnStartedAt = now - 100_000, busyWorkerCount = 3)
        val f = factsOf(s, now, zone)
        assertEquals("9:00", fact(f, Ui.session_sheet_ran_for))
        assertNull(fact(f, Ui.session_sheet_running_for))
        assertNull(fact(f, Ui.session_sheet_this_turn))
        assertNull(fact(f, Ui.session_sheet_agents))
    }

    @Test fun aModeIsInPlainWordsAndAnUnknownOneAsItIs() {
        assertEquals(Ui.level_caption_standard.text(), modeWord("default"))
        assertEquals(Ui.level_caption_bypass.text(), modeWord("bypassPermissions"))
        assertEquals(Ui.engine_level_caption_look_only.text(), modeWord("read-only"))
        assertEquals("newOne", modeWord("newOne"))
    }

    @Test fun agoAndClockWords() {
        assertEquals(Ui.facts_since_now.text(), agoWords(59_000))
        assertEquals("1 minute ago", agoWords(60_000))
        assertEquals("3 hours ago", agoWords(3 * 3_600_000L))
        assertEquals("1 day ago", agoWords(24 * 3_600_000L))
        val now = java.time.ZonedDateTime.of(2026, 11, 2, 15, 0, 0, 0, zone).toInstant().toEpochMilli()
        val time = java.time.format.DateTimeFormatter.ofPattern(DesktopStrings.timePattern(false), DesktopStrings.locale)
        val fourteen = java.time.LocalTime.of(14, 5)
        assertEquals("today, the time alone", time.format(fourteen), clockWords(now - 55 * 60_000, now, zone))
        assertTrue("this week, with its day", clockWords(now - 86_400_000, now, zone).endsWith(time.format(java.time.LocalTime.of(15, 0))))
        assertTrue("before, with its date", clockWords(now - 20 * 86_400_000L, now, zone).contains("Oct"))
    }
}
