package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.BackendStatus
import com.prudnikweb.hypernova.data.ClaudeStatusBook
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Pictures of the login-expiry, Claude Code status, outdated-jobs and tips cards, with the cards above them, in
 * desktop/build/renders as `notices-more-*`: a wide window, an ordinary one and a narrow one. The data is invented.
 * [MoreNoticesTest] says what they do.
 */
@OptIn(ExperimentalTestApi::class)
class MoreNoticesRendersTest {
    private lateinit var d: FakeDaemon
    private val shell get() = DesktopRig.shell
    private val day = 24 * 3_600_000L

    @Before fun fresh() {
        DesktopRig.reset()
        DesktopRig.unseeTips()
        ClaudeStatusBook.forget()
        d = FakeDaemon("atlas", lan = true)
    }

    @After fun tearDown() {
        ClaudeStatusBook.forget()
        DesktopRig.reset()
        d.close()
    }

    private fun job(id: String) = session(id, state = "resting", title = "Nightly $id") {
        put("workspaceName", "ops").put("runsAsJob", "job-$id").put("engineOutdated", JSONObject().put("tally", "2.1.100").put("present", "2.1.200"))
    }

    private val sessions = listOf(
        session("s1", state = "busy", title = "Stream invoice exports") { put("workspaceName", "invoices").put("latestWords", "Writing the export files") },
        session("s2", state = "resting", title = "Landing page copy") { put("workspaceName", "site").put("latestWords", "Pushed to main.") },
    )

    private fun atEverySize(name: String, make: ComposeUiTest.() -> Unit) {
        for ((w, h, label) in listOf(Triple(1600, 900, "wide"), Triple(1200, 800, "ordinary"), Triple(600, 700, "narrow"))) {
            DesktopRig.reset()
            DesktopRig.unseeTips()
            ClaudeStatusBook.forget()
            runDesktopComposeUiTest(w, h) {
                make()
                val file = render("notices-more-$name-$label")
                assertTrue("$file", file.exists() && file.length() > 0)
            }
        }
    }

    private fun ComposeUiTest.open() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 2 }
        waitForIdle()
    }

    @Test fun theSignInEndingAndTheTips() = atEverySize("expiry-tips") {
        d.snapshot = snapshot("atlas", sessions = sessions) {
            put("identity", JSONObject().put("condition", "fine").put("accessLapseTime", System.currentTimeMillis() + 6 * day))
        }
        open()
    }

    @Test fun theLastTwoDaysAreAmberAndCountHours() = atEverySize("expiry-hours") {
        d.snapshot = snapshot("atlas", sessions = sessions) {
            put("identity", JSONObject().put("condition", "fine").put("accessLapseTime", System.currentTimeMillis() + 3 * day + 30 * 3_600_000L))
        }
        open()
    }

    @Test fun claudeCodesProblems() = atEverySize("status") {
        d.snapshot = snapshot("atlas", sessions = sessions)
        d.ok(
            "GET", "/api/engines/health-report",
            JSONObject().put("engine", "claude").put("present", true).put("busyChecking", false).put("release", "2.1.327").put("problemsShown", true)
                .put("moment", System.currentTimeMillis())
                .put(
                    "problems",
                    JSONArray().put(JSONObject().put("document", "/home/me/.claude/settings.json").put("about", "User settings").put("sentence", "permissions.bogusKey isn't a permissions setting"))
                        .put(JSONObject().put("document", "/home/me/.claude/agents/a.md").put("about", "a.md").put("sentence", "not loaded: no description")),
                ),
        )
        open()
        until("the status asked for") { d.count("GET", "/api/engines/health-report") >= 1 }
        waitForIdle()
    }

    @Test fun jobsOnAnOlderClaudeCode() = atEverySize("jobs") {
        d.snapshot = snapshot("atlas", sessions = sessions + job("j1") + job("j2"))
        open()
    }

    @Test fun everyCardTogether() = atEverySize("all") {
        d.snapshot = snapshot("atlas", sessions = sessions + job("j1") + job("j2")) {
            put("identity", JSONObject().put("condition", "fine").put("accessLapseTime", System.currentTimeMillis() + 6 * day))
            put(
                "backends",
                JSONArray().put(
                    JSONObject().put("ref", "or").put("handle", "OpenRouter").put("category", "openrouter").put("secretStored", true)
                        .put("standing", JSONObject().put("condition", BackendStatus.CREDIT_OUT).put("content", "").put("spendCap", false)),
                ),
            )
        }
        d.ok(
            "GET", "/api/engines/health-report",
            JSONObject().put("engine", "claude").put("present", true).put("busyChecking", false).put("release", "2.1.327").put("problemsShown", true)
                .put("moment", System.currentTimeMillis())
                .put("problems", JSONArray().put(JSONObject().put("document", "/home/me/.claude/settings.json").put("about", "User settings").put("sentence", "permissions.bogusKey isn't a permissions setting"))),
        )
        open()
        until("the status asked for") { d.count("GET", "/api/engines/health-report") >= 1 }
        waitForIdle()
    }
}
