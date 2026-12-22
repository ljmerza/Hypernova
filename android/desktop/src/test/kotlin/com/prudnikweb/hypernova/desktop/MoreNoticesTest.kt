package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.BackendStatus
import com.prudnikweb.hypernova.data.ClaudeStatusBook
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.PrefsTipsLedger
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import java.io.File
import java.text.DateFormat
import java.util.Date
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The four notices that were still the phone's alone (the login-expiry, Claude Code status, outdated-jobs and tips cards), on the
 * desktop through the real screen and hub over real mutual TLS: each shows on the phone's rule and not otherwise, in the phone's
 * order, and its main action works with the mouse or says it's on the phone (docs/PLATFORMS.md, "Notices above the list").
 */
@OptIn(ExperimentalTestApi::class)
class MoreNoticesTest {
    private lateinit var d: FakeDaemon
    private fun word(key: Str, vararg args: Any) = DesktopStrings.getString(key, *args)
    private fun words(key: Plural, count: Int, vararg args: Any) = DesktopStrings.getQuantityString(key, count, *args)

    private class StandDesk : DeskActions {
        val browsed = java.util.concurrent.CopyOnWriteArrayList<String>()
        override fun openFolder(folder: File) = true
        override fun copy(text: String) = Unit
        override fun browse(url: String): Boolean { browsed += url; return true }
    }

    private val rested = session("s1", state = "resting", title = "Tune the encoder")
    private val day = 24 * 3_600_000L

    @Before fun fresh() {
        DesktopRig.reset()
        DesktopRig.unseeTips()
        // What Home last heard of a server's Claude Code is kept for the process: every test asks afresh.
        ClaudeStatusBook.forget()
        // Show on the status card opens Settings, and a reset doesn't close it: no test starts under it.
        DesktopRig.main { shell.settings = false }
        d = FakeDaemon("vega", lan = true)
    }

    @After fun tearDown() {
        DesktopRig.main { shell.settings = false }
        DesktopRig.reset()
        ClaudeStatusBook.forget()
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats != null }
        waitForIdle()
    }

    private fun ComposeUiTest.top(text: String) = onNodeWithText(text).getBoundsInRoot().top

    /** A server whose Claude sign-in's end (its `accessLapseTime`) is [lapseIn] from now; the notice counts from 3 days before. */
    private fun fine(lapseIn: Long?) = JSONObject().put("condition", "fine").apply { if (lapseIn != null) put("accessLapseTime", System.currentTimeMillis() + lapseIn) }

    private fun medium(at: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at))

    private fun status(vararg problems: String) = JSONObject().put("engine", "claude").put("present", true).put("busyChecking", false)
        .put("release", "2.1.327").put("problemsShown", true).put("moment", System.currentTimeMillis())
        .put("problems", JSONArray().apply { for (p in problems) put(JSONObject().put("document", "/home/me/.claude/$p.json").put("about", p).put("sentence", "$p isn't valid")) })

    private fun job(id: String, runs: String = "2.1.100", installed: String = "2.1.200") = session(id, state = "resting", title = "Job $id") {
        put("runsAsJob", "job-$id").put("engineOutdated", JSONObject().put("tally", runs).put("present", installed))
    }

    // ─── Sign-in ends soon ───

    @Test fun theLoginExpiryCardShowsWithinTenDaysOfTheEndAndSignInAgainSaysItsOnThePhone() = runDesktopComposeUiTest(1200, 800) {
        val lapse = 6 * day
        d.snapshot = snapshot("vega", sessions = listOf(rested)) { put("identity", fine(lapse)) }
        up()
        // The notice counts from 3 days before the sign-in's end (data/LoginExpiry.kt): 3 days from now.
        val ends = System.currentTimeMillis() + lapse - 3 * day
        onNodeWithText(word(Str.login_expiry_title_on, "vega", medium(ends))).assertIsDisplayed()
        onNodeWithText(word(Str.login_expiry_body)).assertIsDisplayed()
        onNodeWithText(word(Str.identity_log_in_again)).assertIsDisplayed().performClick()
        waitForIdle()
        assertEquals(Ui.desk_settings_on_phone.text(), shell.toast)
    }

    @Test fun noLoginExpiryCardBeyondTenDaysOrWithNoEndKnown() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(rested)) { put("identity", fine(20 * day)) }
        up()
        onNodeWithText(word(Str.login_expiry_body)).assertDoesNotExist()
    }

    @Test fun noLoginExpiryCardWithNoEndKnown() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(rested)) { put("identity", fine(null)) }
        up()
        onNodeWithText(word(Str.login_expiry_body)).assertDoesNotExist()
    }

    @Test fun inTheLastTwoDaysTheTitleCountsHours() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(rested)) { put("identity", fine(3 * day + 5 * 3_600_000L)) }
        up()
        onNodeWithText(words(Plural.login_expiry_title_hours, 5, 5, "vega")).assertIsDisplayed()
    }

    // ─── Claude Code reports problems ───

    @Test fun theStatusCardShowsHowManyProblemsAndShowOpensTheServersClaudeCodePart() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(rested))
        d.ok("GET", "/api/engines/health-report", status("settings", "agents"))
        up()
        until("the status asked for") { d.count("GET", "/api/engines/health-report") >= 1 }
        waitForIdle()
        onNodeWithText(words(Plural.ccs_notice_title, 2, 2, "vega")).assertIsDisplayed()
        onNodeWithText(word(Str.ccs_notice_line)).assertIsDisplayed()
        assertTrue("Settings isn't open yet", !shell.settings)
        onNodeWithText(word(Str.ccs_notice_open)).performClick()
        waitForIdle()
        // The desktop's own Settings, which has the server's Claude Code part with its problems.
        assertTrue("Settings is open", shell.settings)
        onNodeWithText("settings isn't valid", substring = true).assertExists()
    }

    @Test fun noStatusCardWhenClaudeCodeReportsNothing() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(rested))
        d.ok("GET", "/api/engines/health-report", status())
        up()
        until("the status asked for") { d.count("GET", "/api/engines/health-report") >= 1 }
        waitForIdle()
        onNodeWithText(word(Str.ccs_notice_line)).assertDoesNotExist()
    }

    // ─── Jobs on an older Claude Code ───

    @Test fun theOutdatedJobsCardAsksBeforeRestartingAndRestartsEachJob() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = snapshot("vega", sessions = listOf(rested, job("j1"), job("j2")))
        d.ok(
            "POST", "/api/background-jobs/relaunch",
            JSONObject().put(
                "hits",
                JSONArray().put(JSONObject().put("ref", "j1").put("success", true).put("spokenText", "")).put(JSONObject().put("ref", "j2").put("success", true).put("spokenText", "")),
            ),
        )
        up()
        onNodeWithText(words(Plural.jobs_outdated_title, 2, 2)).assertIsDisplayed()
        onNodeWithText(word(Str.jobs_outdated_line, "2.1.200")).assertIsDisplayed()
        onNodeWithText(word(Str.jobs_restart_all)).assertIsDisplayed().performClick()
        waitForIdle()
        // Asked first, as the phone does: a job at work is interrupted.
        onNodeWithText(words(Plural.jobs_restart_q, 2, 2)).assertIsDisplayed()
        onNodeWithText(word(Str.jobs_restart_body)).assertIsDisplayed()
        assertEquals(0, d.count("POST", "/api/background-jobs/relaunch"))
        onAllNodesWithText(word(Str.jobs_restart_all)).onLast().performClick()
        until("the restart") { d.count("POST", "/api/background-jobs/relaunch") == 1 }
        val asked = JSONObject(d.calls("POST", "/api/background-jobs/relaunch").single().body).getJSONArray("refs")
        assertEquals(listOf("j1", "j2"), (0 until asked.length()).map { asked.getString(it) }.sorted())
    }

    @Test fun theOutdatedJobsCardsReleaseNotesOpenTheDesktopsBrowser() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = snapshot("vega", sessions = listOf(rested, job("j1")))
        val desk = StandDesk()
        val before = shell.desk
        shell.desk = desk
        try {
            up()
            onNodeWithText(word(Str.jobs_release_notes, "2.1.200")).assertIsDisplayed().performClick()
            until("the browser") { desk.browsed.isNotEmpty() }
            assertEquals("https://github.com/anthropics/claude-code/releases/tag/v2.1.200", desk.browsed.single())
        } finally {
            shell.desk = before
        }
    }

    @Test fun noOutdatedJobsCardForJobsOnTheInstalledVersion() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = snapshot("vega", sessions = listOf(rested, session("j1", state = "resting") { put("runsAsJob", "job-j1") }))
        up()
        onNodeWithText(words(Plural.jobs_outdated_title, 1, 1)).assertDoesNotExist()
    }

    // ─── New tips ───

    @Test fun theTipsNoteShowsWhileTipsAreUnseenAndShowTheTipsSaysItsOnThePhone() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(rested))
        up()
        onNodeWithText(word(Str.tips_note_title)).assertIsDisplayed()
        onNodeWithText("new tips about holds, swipes and pinches", substring = true).assertIsDisplayed()
        onNodeWithText(word(Str.tips_note_open)).assertIsDisplayed().performClick()
        waitForIdle()
        assertNotNull(shell.toast)
        assertTrue("it says the tips are on the phone: ${shell.toast}", shell.toast!!.contains("phone"))
        // Asking for them is seeing them, as opening the page is on the phone: the note goes, and stays gone.
        onNodeWithText(word(Str.tips_note_title)).assertDoesNotExist()
        assertEquals(emptyList<String>(), PrefsTipsLedger(DesktopRig.platform.storage.prefs("hypernova.tips")).unseen())
    }

    // ─── Order, search and a narrow window ───

    @Test fun theFourCardsComeAfterThePhonesOwnInThePhonesOrder() = runDesktopComposeUiTest(1200, 1000) {
        d.snapshot = snapshot("vega", sessions = listOf(rested, job("j1"), job("j2"))) {
            put("identity", fine(6 * day))
            put(
                "backends",
                JSONArray().put(
                    JSONObject().put("ref", "or").put("handle", "OpenRouter").put("category", "openrouter").put("secretStored", true)
                        .put("standing", JSONObject().put("condition", BackendStatus.CREDIT_OUT).put("content", "").put("spendCap", false)),
                ),
            )
        }
        d.ok("GET", "/api/engines/health-report", status("settings"))
        up()
        until("the status asked for") { d.count("GET", "/api/engines/health-report") >= 1 }
        waitForIdle()
        val expiry = top(word(Str.login_expiry_body))
        val problems = top(word(Str.ccs_notice_line))
        val provider = top(word(Str.backend_panel_no_funds, "OpenRouter"))
        val jobs = top(word(Str.jobs_restart_all))
        val tips = top(word(Str.tips_note_title))
        val session = top("Tune the encoder")
        assertTrue("sign-in $expiry above status $problems", expiry < problems)
        assertTrue("status $problems above the provider $provider", problems < provider)
        assertTrue("provider $provider above the jobs $jobs", provider < jobs)
        assertTrue("jobs $jobs above the tips $tips", jobs < tips)
        assertTrue("tips $tips above the sessions $session", tips < session)
    }

    @Test fun cardsThatComeInWhileTheListIsAtItsTopLeaveItAtItsTop() = runDesktopComposeUiTest(1200, 700) {
        // The status card is asked for after the list is first drawn, so it comes in above what's there: the list mustn't stay on the row it began with.
        val more = (1..6).map { session("x$it", state = "resting", title = "Older work $it") }
        d.snapshot = snapshot("vega", sessions = listOf(rested, job("j1"), job("j2")) + more) { put("identity", fine(6 * day)) }
        d.ok("GET", "/api/engines/health-report", status("settings"))
        up()
        until("the status asked for") { d.count("GET", "/api/engines/health-report") >= 1 }
        waitForIdle()
        val searchBottom = onNode(hasSetTextAction()).getBoundsInRoot().bottom
        val first = onNodeWithText(word(Str.login_expiry_body)).getBoundsInRoot().top
        assertTrue("the first card ($first) starts under the search box ($searchBottom)", first >= searchBottom)
        onNodeWithText(word(Str.ccs_notice_line)).assertIsDisplayed()
    }

    @Test fun aCardThatTakesTheBlankCardsPlaceLeavesTheListAtItsTop() = runDesktopComposeUiTest(600, 700) {
        // Before the sessions arrive the list has the blank card and the tips' note; with them, the jobs' card and the note: as many cards, other ones.
        val more = (1..6).map { session("x$it", state = "resting", title = "Older work $it") }
        d.snapshot = snapshot("vega", sessions = listOf(rested, job("j1"), job("j2")) + more)
        up()
        waitForIdle()
        val searchBottom = onNode(hasSetTextAction()).getBoundsInRoot().bottom
        val first = onNodeWithText(words(Plural.jobs_outdated_title, 2, 2)).getBoundsInRoot().top
        assertTrue("the first card ($first) starts under the search box ($searchBottom)", first >= searchBottom)
    }

    @Test fun searchPutsAwayAllFour() = runDesktopComposeUiTest(1200, 1000) {
        d.snapshot = snapshot("vega", sessions = listOf(rested, job("j1"), job("j2"))) { put("identity", fine(6 * day)) }
        d.ok("GET", "/api/engines/health-report", status("settings"))
        up()
        until("the status asked for") { d.count("GET", "/api/engines/health-report") >= 1 }
        waitForIdle()
        for (shown in listOf(word(Str.login_expiry_body), word(Str.ccs_notice_line), word(Str.jobs_restart_all), word(Str.tips_note_title))) {
            onNodeWithText(shown).assertIsDisplayed()
        }
        onNode(hasSetTextAction()).performTextInput("encoder")
        waitForIdle()
        for (gone in listOf(word(Str.login_expiry_body), word(Str.ccs_notice_line), word(Str.jobs_restart_all), word(Str.tips_note_title))) {
            onNodeWithText(gone).assertDoesNotExist()
        }
    }

    @Test fun aNarrowWindowKeepsEveryCardsButtonsInsideIt() = runDesktopComposeUiTest(420, 900) {
        d.snapshot = snapshot("vega", sessions = listOf(rested, job("j1"), job("j2"))) { put("identity", fine(6 * day)) }
        d.ok("GET", "/api/engines/health-report", status("settings"))
        up()
        until("the status asked for") { d.count("GET", "/api/engines/health-report") >= 1 }
        waitForIdle()
        for (label in listOf(word(Str.identity_log_in_again), word(Str.ccs_notice_open), word(Str.jobs_restart_all), word(Str.tips_note_open))) {
            val box = onNodeWithText(label).assertIsDisplayed().getBoundsInRoot()
            assertTrue("$label inside 420dp: $box", box.left.value >= 0f && box.right.value <= 420f)
        }
    }
}
