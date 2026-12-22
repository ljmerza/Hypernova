package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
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
 * Pictures of the session sheet's parts the parity list now says are there (Allow these N, the background commands, Bypass's think-twice card) and of
 * the Always rule sheet on an ask, in desktop/build/renders as `parity-*`: a wide window, an ordinary one and a narrow one. The data is invented.
 * SessionParityTest and ApproveTest say what they do.
 */
@OptIn(ExperimentalTestApi::class)
class ParityRendersTest {
    private lateinit var d: FakeDaemon
    private val shell get() = DesktopRig.shell
    private val name = "Stream invoice exports"
    private fun word(key: Str) = DesktopStrings.getString(key)

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("atlas", lan = true)
        d.ok("GET", "/api/chats/s1/spend", JSONObject().put("spend", JSONObject().put("llm", "claude-opus").put("windowTokens", JSONObject().put("consumed", 84_200).put("bucket", 200_000).put("percentUsed", 42).put("precise", true))))
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun bash(id: String, command: String, at: Long, more: JSONObject.() -> Unit = {}) =
        approval(id, "s1", summary = "Bash: $command") { put("function", "Bash").put("madeTime", at).put("toolArgs", JSONObject().put("command", command)); more() }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 1 }
        waitForIdle()
        choose(name)
        waitForIdle()
    }

    private fun ComposeUiTest.openSheet() {
        val said = DesktopStrings.getString(Str.thread_window_spoken, 42)
        until("the strip") { runCatching { onNode(hasContentDescription(said, substring = true)).assertIsDisplayed() }.isSuccess }
        onNode(hasContentDescription(said, substring = true)).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.tab(key: Str) {
        onNodeWithText(word(key)).performClick()
        waitForIdle()
    }

    /** One picture at each of the three sizes: [make] brings what's to be seen on screen. */
    private fun atEverySize(name: String, make: ComposeUiTest.() -> Unit) {
        for ((w, h, label) in listOf(Triple(1600, 900, "wide"), Triple(1200, 800, "ordinary"), Triple(600, 700, "narrow"))) {
            DesktopRig.reset()
            runDesktopComposeUiTest(w, h) {
                make()
                val file = render("parity-$name-$label")
                assertTrue("$file", file.exists() && file.length() > 0)
            }
        }
    }

    @Test fun allowTheseInThePermissionsTab() = atEverySize("allow-several") {
        d.snapshot = snapshot("atlas", sessions = listOf(session("s1", state = "your_turn", title = name) { put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices").put("llm", "claude-opus") }),
            approvals = listOf(bash("a1", "npm test -- --runInBand", 900), bash("a2", "npm run lint", 910) { put("workerCaption", "implement:fix") }, bash("a3", "git status --short", 920)))
        up()
        openSheet()
        tab(Str.session_sheet_permissions)
        // The last of the part is the button: scrolled to, the commands are over it.
        onNode(hasText(DesktopStrings.getQuantityString(Plural.several_allow, 3, 3))).performScrollTo()
        waitForIdle()
    }

    @Test fun backgroundCommandsInTheAgentsTab() = atEverySize("shells") {
        val now = System.currentTimeMillis()
        fun shellOf(id: String, command: String, progress: String, started: Long, ended: Long? = null, code: Int? = null) = JSONObject()
            .put("ref", id).put("chatRef", "s1").put("category", "shell").put("invocation", command).put("progress", progress).put("launchTime", started)
            .apply { if (ended != null) put("closeTime", ended); if (code != null) put("exitStatus", code) }
        d.snapshot = snapshot("atlas", sessions = listOf(session("s1", state = "busy", title = name) { put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices").put("llm", "claude-opus") }))
        d.ok(
            "GET", "/api/chats/s1/workers",
            JSONObject().put("workers", JSONArray()).put("pipelines", JSONArray()).put(
                "processes",
                JSONArray()
                    .put(shellOf("p1", "npm run dev -- --port 4000", "in_flight", now - 90_000))
                    .put(shellOf("p3", "tail -f logs/export.log", "in_flight", now - 600_000).also { it.put("category", "monitor") })
                    .put(shellOf("p2", "npm test", "broke", now - 300_000, now - 240_000, 3))
                    .put(shellOf("p4", "npm run build", "finished", now - 900_000, now - 800_000, 0)),
            ),
        )
        up()
        openSheet()
        tab(Str.session_sheet_agents)
    }

    @Test fun bypassBehindItsThinkTwiceCardInTheSheet() = atEverySize("sheet-bypass") {
        d.snapshot = snapshot("atlas", sessions = listOf(session("s1", state = "resting", title = name) { put("workspaceName", "invoices").put("workFolder", "/home/me/invoices").put("llm", "claude-opus").put("canSkipAsking", true) }))
        up()
        openSheet()
        tab(Str.session_sheet_permissions)
        onAllNodes(hasText(word(Str.level_bypass), ignoreCase = true)).onFirst().performScrollTo().performClick()
        waitForIdle()
    }

    @Test fun theRuleSheetOnAnAsk() = atEverySize("always-rule") {
        d.snapshot = snapshot("atlas", sessions = listOf(session("s1", state = "your_turn", title = name) { put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices") }),
            approvals = listOf(bash("a1", "npm test -- --runInBand", 900) { put("canRemember", true).put("alwaysRules", JSONArray(listOf("Bash(npm test *)"))).put("alwaysScope", "project") }))
        up()
        onNodeWithText(Ui.forever.text()).performClick()
        waitForIdle()
    }
}
