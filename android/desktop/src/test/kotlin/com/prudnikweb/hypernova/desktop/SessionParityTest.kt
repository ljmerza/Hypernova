package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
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
import com.prudnikweb.hypernova.desktop.ui.SHEET_TAG
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * What docs/PLATFORMS.md's parity list says of the session sheet, through the real screen over [FakeDaemon] on real mutual TLS: "Allow these N", the
 * background commands, and Bypass behind its think-twice card. Each of these was a "Not yet" or a "No" on the list while the phone's own part was
 * already in the sheet.
 */
@OptIn(ExperimentalTestApi::class)
class SessionParityTest {
    private val shell get() = DesktopRig.shell
    private lateinit var d: FakeDaemon
    private val name = "Stream invoice exports"
    private fun word(key: Str) = DesktopStrings.getString(key)

    private fun bash(id: String, command: String, at: Long) =
        approval(id, "s1", summary = "Bash: $command") { put("function", "Bash").put("madeTime", at).put("toolArgs", JSONObject().put("command", command)) }

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "your_turn", title = name) { put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices").put("llm", "claude-opus") }))
        d.ok("GET", "/api/chats/s1/spend", JSONObject().put("spend", JSONObject().put("llm", "claude-opus").put("windowTokens", JSONObject().put("consumed", 84_200).put("bucket", 200_000).put("percentUsed", 42).put("precise", true))))
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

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

    /** Case aside: a seam's name is drawn in capitals where the look isn't the Console's. */
    private fun ComposeUiTest.inSheet(text: String) = onNode(hasText(text, ignoreCase = true) and hasAnyAncestor(hasTestTag(SHEET_TAG)))

    private fun allow(n: Int) = DesktopStrings.getQuantityString(Plural.several_allow, n, n)

    // ─── Allow these N ───

    @Test fun severalAsksWaitingAreAllowedTogetherFromThePermissionsTab() = runDesktopComposeUiTest(1700, 1100) {
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "your_turn", title = name) { put("workFolder", "/home/dev/invoices") }),
            approvals = listOf(bash("a1", "npm test", 900), bash("a2", "npm run lint", 910), bash("a3", "git status", 920)))
        d.ok("POST", "/api/chats/s1/grant-all", JSONObject().put("granted", JSONArray(listOf("a1", "a2", "a3"))))
        up()
        openSheet()
        tab(Str.session_sheet_permissions)
        // Each command whole, in the order they came, then the one button.
        inSheet(word(Str.several_seam)).performScrollTo().assertIsDisplayed()
        inSheet("npm test").performScrollTo().assertIsDisplayed()
        inSheet("npm run lint").assertIsDisplayed()
        inSheet("git status").assertIsDisplayed()
        render("parity-allow-several")
        inSheet(allow(3)).performScrollTo().performClick()
        waitForIdle()
        // It asks first, and nothing has gone.
        onNodeWithText(DesktopStrings.getQuantityString(Plural.several_q, 3, 3)).assertIsDisplayed()
        assertEquals(0, d.count("POST", "/api/chats/s1/grant-all"))
        onNode(hasText(allow(3)) and hasAnyAncestor(hasTestTag(SHEET_TAG)).not()).performClick()
        until("the grant") { d.count("POST", "/api/chats/s1/grant-all") == 1 }
        val sent = d.calls("POST", "/api/chats/s1/grant-all").last().json.getJSONArray("refs")
        assertEquals(listOf("a1", "a2", "a3"), (0 until sent.length()).map { sent.getString(it) })
    }

    @Test fun oneAskWaitingHasNoAllowThese() = runDesktopComposeUiTest(1700, 1100) {
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "your_turn", title = name) { put("workFolder", "/home/dev/invoices") }), approvals = listOf(bash("a1", "npm test", 900)))
        up()
        openSheet()
        tab(Str.session_sheet_permissions)
        inSheet(word(Str.several_seam)).assertDoesNotExist()
    }

    // ─── Background commands ───

    @Test fun theAgentsTabListsTheBackgroundCommandsWithTheirState() = runDesktopComposeUiTest(1700, 1100) {
        val now = System.currentTimeMillis()
        fun shellOf(id: String, command: String, progress: String, started: Long, ended: Long? = null, code: Int? = null) = JSONObject()
            .put("ref", id).put("chatRef", "s1").put("category", "shell").put("invocation", command).put("progress", progress).put("launchTime", started)
            .apply { if (ended != null) put("closeTime", ended); if (code != null) put("exitStatus", code) }
        d.ok(
            "GET", "/api/chats/s1/workers",
            JSONObject().put("workers", JSONArray()).put("pipelines", JSONArray()).put(
                "processes",
                JSONArray()
                    .put(shellOf("p1", "npm run dev", "in_flight", now - 90_000))
                    .put(shellOf("p2", "npm test", "broke", now - 300_000, now - 240_000, 3)),
            ),
        )
        up()
        openSheet()
        tab(Str.session_sheet_agents)
        until("the commands") { runCatching { inSheet(word(Str.session_sheet_shells)).assertIsDisplayed() }.isSuccess }
        onNode(hasContentDescription("npm run dev, ${word(Str.session_sheet_shell_running)}", substring = true) and hasAnyAncestor(hasTestTag(SHEET_TAG))).assertIsDisplayed()
        onNode(hasContentDescription("npm test, ${DesktopStrings.getString(Str.session_sheet_shell_failed_code, 3)}", substring = true) and hasAnyAncestor(hasTestTag(SHEET_TAG))).assertIsDisplayed()
        render("parity-shells")
    }

    // ─── Bypass in the session sheet ───

    @Test fun bypassInTheSheetAsksToThinkTwiceAndGoesOnlyWhenChosen() = runDesktopComposeUiTest(1700, 1100) {
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = name) { put("workFolder", "/home/me/invoices").put("canSkipAsking", true) }))
        d.ok("POST", "/api/chats/s1/ask-mode", JSONObject())
        up()
        openSheet()
        tab(Str.session_sheet_permissions)
        inSheet(word(Str.level_bypass)).performClick()
        waitForIdle()
        onNode(hasText(Ui.caution_kicker_bypass.text(), ignoreCase = true)).assertIsDisplayed()
        // Keep asking: it stays as it was.
        onNodeWithText(Ui.caution_retain.text()).performClick()
        waitForIdle()
        assertEquals(0, d.count("POST", "/api/chats/s1/ask-mode"))
        inSheet(word(Str.level_bypass)).performClick()
        waitForIdle()
        onNodeWithText(Ui.caution_employ_bypass.text()).performClick()
        until("the mode") { d.count("POST", "/api/chats/s1/ask-mode") == 1 }
        assertEquals("bypassPermissions", d.calls("POST", "/api/chats/s1/ask-mode").last().json.getString("askMode"))
    }
}
