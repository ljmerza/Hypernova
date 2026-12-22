package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.refusal
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.linkOf
import com.prudnikweb.hypernova.desktop.DesktopRig.main
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.takesCode
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.desktop.ui.Scaled
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import javax.imageio.ImageIO

/**
 * Pictures of the screens with no window, in desktop/build/renders, for someone to look at: these tests only say
 * they drew something. The data is invented. A window on a display is another thing (docs/PLATFORMS.md, "The desktop app").
 */
@OptIn(ExperimentalTestApi::class)
class RendersTest {
    private val daemons = mutableListOf<FakeDaemon>()

    private fun daemon(name: String = "atlas") = FakeDaemon(name, lan = true).also { daemons += it }

    @Before fun fresh() = DesktopRig.reset()

    @After fun tearDown() {
        DesktopRig.reset()
        daemons.forEach { it.close() }
    }

    private fun sessions() = listOf(
        session("5e550009", state = "your_turn", title = "Add idempotency keys to the payments webhook") { put("workspaceName", "ledgerline").put("busyWith", "Bash: npm run db:migrate -- --env staging") },
        session("5e550011", state = "your_turn", title = "Rewrite the importer's error handling") { put("workspaceName", "parcelkit").put("busyWith", "Edit: src/import/errors.ts") },
        session("5e550002", state = "your_turn", title = "Conflict rules for offline deletes") { put("workspaceName", "orchard-sync").put("busyWith", "Asking you a question") },
        session("5e550001", state = "busy", title = "Stream invoice exports instead of buffering") { put("workspaceName", "ledgerline").put("busyWith", "Bash: gh run watch --exit-status") },
        session("5e550003", state = "busy", title = "Wrong cursor position when pasting into a list") {
            put("workspaceName", "quillpad").put("busyWith", "Bash: npm test -- editor/lists")
            put("todo", JSONObject().put("ongoing", "Running the editor tests").put("finishedCount", 3).put("count", 7))
        },
        session("5e550006", state = "resting", title = "Table of contents in exported PDFs") { put("workspaceName", "quillpad").put("latestWords", "Done. Headings up to level 3 now link to their pages.").put("busyWith", "Done. Headings up to level 3 now link to their pages.") },
        session("5e550007", state = "resting", title = "Move CI to Postgres 17") { put("workspaceName", "ledgerline").put("latestWords", "CI is green on 17.").put("busyWith", "CI is green on 17.") },
    )

    private fun approvals() = listOf(
        approval("a1", "5e550009", summary = "Bash: npm run db:migrate -- --env staging") {
            put("toolArgs", JSONObject().put("command", "npm run db:migrate -- --env staging"))
            put("canRemember", true).put("alwaysRules", org.json.JSONArray(listOf("Bash(npm run db:migrate *)"))).put("alwaysScope", "project")
        },
        approval("a2", "5e550011", summary = "Edit: src/import/errors.ts") {
            put("function", "Edit").put("toolArgs", JSONObject().put("file_path", "src/import/errors.ts").put("old_string", "a").put("new_string", "b"))
        },
        approval("a3", "5e550002", kind = "inquiry", summary = "Which rule wins?") { put("function", "AskUserQuestion") },
    )

    private fun ok(file: java.io.File) {
        val img = ImageIO.read(file)
        val colours = HashSet<Int>()
        for (x in 0 until img.width step 7) for (y in 0 until img.height step 7) colours += img.getRGB(x, y)
        assertTrue("${file.name} has something on it", colours.size > 20)
    }

    @Test fun thePairScreen() = runDesktopComposeUiTest(960, 720) {
        setContent { RootScreen(shell, reduced = true) }
        ok(render("01-pair"))
    }

    @Test fun thePairScreenWithALink() = runDesktopComposeUiTest(960, 720) {
        val d = daemon()
        setContent { RootScreen(shell, reduced = true) }
        main { shell.link = linkOf(d) }
        ok(render("02-pair-link"))
    }

    @Test fun aPairingThatFailed() = runDesktopComposeUiTest(960, 720) {
        val d = daemon()
        d.on("POST", "/api/link-phone") { refusal(403, "pairing_code_spent", "This pairing code has expired or was already used.") }
        setContent { RootScreen(shell, reduced = true) }
        main { shell.link = linkOf(d); shell.submit() }
        until("it to fail") { shell.pair is PairState.Failed }
        ok(render("03-pair-failed"))
    }

    @Test fun theListWithAnApproval() = runDesktopComposeUiTest(960, 1240) {
        val d = daemon()
        d.snapshot = snapshot("atlas", sessions = sessions(), approvals = approvals())
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.size == 7 }
        ok(render("04-list-approval"))
    }

    @Test fun theListAtTheSmallestWindow() = runDesktopComposeUiTest(520, 420) {
        val d = daemon()
        d.snapshot = snapshot("atlas", sessions = sessions(), approvals = approvals())
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.size == 7 }
        ok(render("05-list-smallest"))
    }

    @Test fun theListWide() = runDesktopComposeUiTest(1600, 900) {
        val d = daemon()
        d.snapshot = snapshot("atlas", sessions = sessions(), approvals = approvals())
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.size == 7 }
        ok(render("06-list-wide"))
    }

    // A whole 4K and 1080p screen, as a maximized window: the owner's picture had a small card in a huge window.

    /** Claude Code's Ready for review first, a job's pull requests counted as it counts them, at the owner's small text (0.85). */
    @Test fun theListWithReadyForReviewAtSmallText() = runDesktopComposeUiTest(960, 1240) {
        val d = daemon()
        d.snapshot = snapshot(
            "atlas",
            sessions = sessions() + listOf(
                session("5e550012", state = "resting", title = "Sort the widgets by their last use") {
                    put("workspaceName", "parcelkit").put("busyWith", "Opened two pull requests").put("runsAsJob", "review01").put("engineBusy", false).put("reviewPrCount", 6)
                },
                session("5e550013", state = "resting", title = "Bump the parser") {
                    put("workspaceName", "quillpad").put("busyWith", "CI failed on lint").put("runsAsJob", "review02").put("engineBusy", true).put("reviewPrCount", 1)
                },
            ),
            approvals = approvals(),
        )
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(androidx.compose.ui.platform.LocalDensity.current.density, 0.85f),
            ) { RootScreen(shell, reduced = true) }
        }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.size == 9 }
        waitForIdle()
        onNodeWithText("6 PRs").assertExists()
        onNodeWithText("1 PR").assertExists()
        ok(render("07-list-review-small"))
    }

    @Test fun thePairScreenOnAWhole4kScreenAt2x() = runDesktopComposeUiTest(3840, 2160) {
        setContent { Scaled(2f) { RootScreen(shell, reduced = true) } }
        ok(render("11-pair-4k-2x"))
    }

    @Test fun thePairScreenOnAWhole1080pScreen() = runDesktopComposeUiTest(1920, 1080) {
        setContent { Scaled(1f) { RootScreen(shell, reduced = true) } }
        ok(render("12-pair-1080p-1x"))
    }

    @Test fun theListOnAWhole4kScreenAt2x() = runDesktopComposeUiTest(3840, 2160) {
        val d = daemon()
        d.snapshot = snapshot("atlas", sessions = sessions(), approvals = approvals())
        setContent { Scaled(2f) { RootScreen(shell, reduced = true) } }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.size == 7 }
        ok(render("13-list-4k-2x"))
    }

    @Test fun theListOnAWhole1080pScreen() = runDesktopComposeUiTest(1920, 1080) {
        val d = daemon()
        d.snapshot = snapshot("atlas", sessions = sessions(), approvals = approvals())
        setContent { Scaled(1f) { RootScreen(shell, reduced = true) } }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.size == 7 }
        ok(render("14-list-1080p-1x"))
    }

    @Test fun aRefusedAnswer() = runDesktopComposeUiTest(960, 720) {
        val d = daemon()
        d.snapshot = snapshot("atlas", sessions = sessions().take(1), approvals = approvals().take(1))
        d.on("POST", "/api/permits/a1") { refusal(500, "boom", "The hook is gone: this session stopped waiting.") }
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose("Add idempotency keys to the payments webhook")
        onNodeWithText(Ui.let.text()).performClick()
        until("the refusal") { shell.toast != null }
        ok(render("07-refused"))
    }

    @Test fun offlineAndWhy() = runDesktopComposeUiTest(960, 900) {
        val d = daemon()
        d.snapshot = snapshot("atlas", sessions = sessions(), approvals = approvals())
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.size == 7 }
        d.down = true
        d.closeSocket()
        until("offline", timeoutMs = 90_000) { Kernel.running?.reach?.condition == ReachState.Cut }
        ok(render("08-offline"))
    }

    @Test fun theFocusShows() = runDesktopComposeUiTest(960, 420) {
        val d = daemon()
        d.snapshot = snapshot("atlas", sessions = sessions().take(1), approvals = approvals().take(1))
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose("Add idempotency keys to the payments webhook")
        // Deny, then Always, then Allow, as the row reads. Enter on Always only opens its confirm.
        onRoot().performKeyInput { repeat(9) { pressKey(Key.Tab) } }
        onNodeWithText(Ui.forever.text()).assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.Tab) }
        onNodeWithText(Ui.let.text()).assertIsFocused()
        ok(render("10-focus"))
    }

    // The two panes (PanesTest says what they do; these are for looking at).

    private fun androidx.compose.ui.test.ComposeUiTest.panesWith(name: String?, shot: String, scale: Float = 1f) {
        val d = daemon()
        d.snapshot = snapshot("atlas", sessions = sessions(), approvals = approvals())
        setContent { Scaled(scale) { RootScreen(shell, reduced = true) } }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.size == 7 }
        waitForIdle()
        if (name != null) choose(name)
        ok(render(shot))
    }

    @Test fun twoPanesNothingChosen() = runDesktopComposeUiTest(960, 720) { panesWith(null, "30-panes-none") }

    @Test fun twoPanesAWholeCommand() = runDesktopComposeUiTest(960, 720) { panesWith("Add idempotency keys to the payments webhook", "31-panes-allow") }

    @Test fun alwaysItsConfirm() = runDesktopComposeUiTest(960, 720) {
        panesWith("Add idempotency keys to the payments webhook", "38-panes-always")
        onNodeWithText(Ui.forever.text()).performClick()
        waitForIdle()
        // The card's its own root, over the window: as NewSessionTest's pictureOfTheCard.
        val dir = java.io.File(System.getProperty("hypernova.renders") ?: "build/renders").apply { mkdirs() }
        javax.imageio.ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", java.io.File(dir, "39-always-confirm.png"))
    }

    @Test fun twoPanesWhatCantBeReadWhole() = runDesktopComposeUiTest(960, 720) { panesWith("Rewrite the importer's error handling", "32-panes-not-whole") }

    @Test fun twoPanesAQuestion() = runDesktopComposeUiTest(960, 720) { panesWith("Conflict rules for offline deletes", "33-panes-question") }

    @Test fun twoPanesWorking() = runDesktopComposeUiTest(960, 720) { panesWith("Wrong cursor position when pasting into a list", "34-panes-working") }

    @Test fun onePaneInANarrowWindow() = runDesktopComposeUiTest(600, 600) { panesWith("Add idempotency keys to the payments webhook", "35-pane-narrow") }

    @Test fun twoPanesOnAWhole4kScreenAt2x() = runDesktopComposeUiTest(3840, 2160) { panesWith("Add idempotency keys to the payments webhook", "36-panes-4k-2x", scale = 2f) }

    @Test fun twoPanesOnAWhole1080pScreen() = runDesktopComposeUiTest(1920, 1080) { panesWith("Wrong cursor position when pasting into a list", "37-panes-1080p-1x") }

    // Statistics (ActivityPaneTest says what it does).

    private fun androidx.compose.ui.test.ComposeUiTest.statsAt(shot: String, scale: Float = 1f, all: Boolean = false) {
        val d = daemon("atlas")
        d.snapshot = snapshot("atlas", sessions = sessions())
        d.on("GET", "/api/stats") { json(200, com.prudnikweb.hypernova.data.activity.Samples.full()) }
        setContent { Scaled(scale) { RootScreen(shell, reduced = true) } }
        pairedWith(d)
        if (all) {
            val e = daemon("juniper")
            e.snapshot = snapshot("juniper", sessions = sessions().drop(3).take(2))
            e.on("GET", "/api/stats") { json(200, com.prudnikweb.hypernova.data.activity.Samples.full()) }
            pairedWith(e)
            until("two servers") { Kernel.statuses.size == 2 }
        }
        waitForIdle()
        DesktopRig.main {
            shell.page = Page.Statistics
            shell.statsAll = all
        }
        until("the numbers") { onAllNodes(androidx.compose.ui.test.hasTestTag(com.prudnikweb.hypernova.ui.activity.ActivityTags.Hours), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
        ok(render(shot))
        DesktopRig.main { shell.statsAll = false }
    }

    @Test fun statisticsOnAWhole1080pScreen() = runDesktopComposeUiTest(1920, 1080) { statsAt("40-stats-1080p") }

    @Test fun statisticsOnAWhole4kScreenAt2x() = runDesktopComposeUiTest(3840, 2160) { statsAt("41-stats-4k-2x", 2f) }

    @Test fun statisticsOnAWhole4kScreenAt1x() = runDesktopComposeUiTest(3840, 2160) { statsAt("42-stats-4k-1x") }

    @Test fun statisticsInAMiddleWindow() = runDesktopComposeUiTest(1100, 1300) { statsAt("43-stats-middle") }

    @Test fun statisticsInANarrowWindow() = runDesktopComposeUiTest(520, 1900) { statsAt("44-stats-narrow") }

    @Test fun statisticsAddedUp() = runDesktopComposeUiTest(1600, 1000) { statsAt("45-stats-all-servers", all = true) }

    @Test fun twoServers() = runDesktopComposeUiTest(960, 720) {
        val a = daemon("atlas")
        val b = daemon("juniper")
        a.snapshot = snapshot("atlas", sessions = sessions().take(2), approvals = approvals().take(2))
        b.snapshot = snapshot("juniper", sessions = sessions().drop(3).take(2))
        a.takesCode()
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(a)
        waitForIdle()
        pairedWith(b)
        until("juniper's sessions") { Kernel.running?.chats?.size == 2 }
        ok(render("09-two-servers"))
    }
}

