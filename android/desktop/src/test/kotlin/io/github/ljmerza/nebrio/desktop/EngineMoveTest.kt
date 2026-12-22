package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.refusal
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.session
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.desktop.DesktopRig.choose
import io.github.ljmerza.nebrio.desktop.DesktopRig.inPane
import io.github.ljmerza.nebrio.desktop.DesktopRig.pairedWith
import io.github.ljmerza.nebrio.desktop.DesktopRig.render
import io.github.ljmerza.nebrio.desktop.DesktopRig.shell
import io.github.ljmerza.nebrio.desktop.DesktopRig.top
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.PANE_TAG
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Switching a session to the other agent (Claude Code and Codex) in the desktop's window: the line in the session sheet and the "Carried on" line in the pane,
 * the phone's own sheet (`EngineMoveSheet`) as a floating card over the window, and the new session opening after it. Through the real screen and hub over
 * real mutual TLS, with [FakeDaemon] for the server (docs/PLATFORMS.md, the "another agent" row).
 */
@OptIn(ExperimentalTestApi::class)
class EngineMoveTest {
    private lateinit var d: FakeDaemon
    private val name = "Stream invoice exports"
    private val cameFrom = "Invoice exports, the first part"
    private val onCodex = "Invoice exports, on Codex"
    private fun word(key: Str) = DesktopStrings.getString(key)

    private val carried = "User: fix the parser\nClaude: Trimmed its input."

    private fun claude() = session("s1", state = "resting", title = name) { put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices").put("llm", "claude-opus") }

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(claude())) { put("codex", JSONObject().put("present", true).put("isOn", true)) }
        d.ok("GET", "/api/chats/s1/spend", JSONObject().put("spend", JSONObject().put("llm", "claude-opus").put("windowTokens", JSONObject().put("consumed", 84_200).put("bucket", 200_000).put("percentUsed", 42).put("precise", true))))
        d.ok(
            "GET", "/api/codex-engine/llms",
            JSONObject().put("llms", JSONArray().put(JSONObject().put("setTo", "gpt-test").put("handle", "GPT Test").put("thinkingLevels", JSONArray(listOf("low", "high"))).put("usualEffort", "low").put("isUsual", true))),
        )
        d.ok("POST", "/api/chats/s1/move-engine/dry-run", JSONObject().put("content", carried).put("turnCount", 2).put("length", carried.length).put("byteCap", 98_304))
        d.ok("POST", "/api/chats/s1/move-engine", JSONObject().put("chat", session("n1", state = "resting", title = onCodex) { put("engine", "codex").put("movedFrom", "s1").put("workspaceName", "invoices") }))
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up(count: Int = 1, pick: String = name) {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= count }
        waitForIdle()
        choose(pick)
        waitForIdle()
    }

    private fun ComposeUiTest.openSheet() {
        val said = DesktopStrings.getString(Str.thread_window_spoken, 42)
        until("the strip") { runCatching { onNode(hasContentDescription(said, substring = true)).assertIsDisplayed() }.isSuccess }
        onNode(hasContentDescription(said, substring = true)).performClick()
        waitForIdle()
    }

    private val toCodex get() = word(Str.engine_move_to_codex)

    /** The line in the session sheet, the phone's "Continue in Codex". */
    private fun ComposeUiTest.line() = onNode(hasContentDescription(toCodex))

    /** The session sheet, and the switch sheet from its line. */
    private fun ComposeUiTest.openMove() {
        openSheet()
        line().performScrollTo().performClick()
        waitForIdle()
        until("the switch sheet") { runCatching { onNodeWithText(word(Str.engine_move)).assertExists() }.isSuccess }
    }

    private fun ComposeUiTest.change() = onAllNodesWithText(word(Str.engine_move)).onFirst()

    private fun sent(): JSONObject = d.calls("POST", "/api/chats/s1/move-engine").last().json

    // ─── 1. The lines ───

    @Test fun theSheetOffersTheOtherAgentWhereThePhoneDoes() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openSheet()
        line().performScrollTo().assertIsDisplayed()
    }

    @Test fun noLineWhereThePhoneHasNoneCodexOffOrNotThere() = runDesktopComposeUiTest(1700, 1100) {
        d.snapshot = snapshot("vega", sessions = listOf(claude())) { put("codex", JSONObject().put("present", true).put("isOn", false)) }
        up()
        openSheet()
        until("the sheet") { runCatching { onNodeWithText(word(Str.session_sheet_tab_overview)).assertExists() }.isSuccess }
        line().assertDoesNotExist()
    }

    @Test fun aCodexSessionOffersClaudeAndASessionThatCarriedOnSaysSo() = runDesktopComposeUiTest(1700, 1100) {
        val back = word(Str.engine_move_to_claude)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = name) { put("engine", "codex").put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices") }))
        up()
        openSheet()
        until("the sheet") { runCatching { onNodeWithText(word(Str.session_sheet_tab_overview)).assertExists() }.isSuccess }
        onNode(hasContentDescription(back)).performScrollTo().assertIsDisplayed()
        line().assertDoesNotExist()
    }

    @Test fun theCarriedOnLineIsInThePaneAndAClickOpensTheOtherSession() = runDesktopComposeUiTest(1700, 1100) {
        d.snapshot = snapshot("vega", sessions = listOf(
            session("s2", state = "resting", title = cameFrom) { put("workspaceName", "invoices").put("movedTo", "s3") },
            session("s3", state = "resting", title = onCodex) { put("engine", "codex").put("movedFrom", "s2").put("workspaceName", "invoices") },
        )) { put("codex", JSONObject().put("present", true).put("isOn", true)) }
        up(2, onCodex)
        val from = DesktopStrings.getString(Str.engine_proceeded_from, word(Str.anthropic_agent))
        until("the line") { runCatching { onNode(hasContentDescription(from) and hasAnyAncestor(hasTestTag(PANE_TAG))).assertIsDisplayed() }.isSuccess }
        onNode(hasContentDescription(from) and hasAnyAncestor(hasTestTag(PANE_TAG))).performClick()
        waitForIdle()
        until("the first part") { runCatching { inPane(cameFrom).assertIsDisplayed() }.isSuccess }
        assertEquals("s2", shell.chosen(Kernel.activeId.orEmpty()))
        // And from there, the line says where it went on.
        val into = DesktopStrings.getString(Str.engine_proceeded_in, word(Str.engine_worker_codex))
        until("the line to the other") { runCatching { onNode(hasContentDescription(into) and hasAnyAncestor(hasTestTag(PANE_TAG))).assertIsDisplayed() }.isSuccess }
    }

    @Test fun aSessionWithoutAMoveHasNoCarriedOnLine() = runDesktopComposeUiTest(1700, 1100) {
        up()
        until("the pane") { runCatching { inPane(name).assertIsDisplayed() }.isSuccess }
        onNode(hasContentDescription(DesktopStrings.getString(Str.engine_proceeded_in, word(Str.engine_worker_codex)))).assertDoesNotExist()
        onNode(hasContentDescription(DesktopStrings.getString(Str.engine_proceeded_from, word(Str.anthropic_agent)))).assertDoesNotExist()
    }

    // ─── 2. The sheet opens and closes ───

    @Test fun theLineOpensTheSheetAsACardAndTheSessionSheetGivesWay() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openMove()
        onNodeWithText(word(Str.engine_bring_lately)).assertIsDisplayed()
        onNodeWithText(carried).assertIsDisplayed()
        assertEquals(listOf("latest"), d.calls("POST", "/api/chats/s1/move-engine/dry-run").map { it.json.getString("carryOver") })
        assertEquals("codex", d.calls("POST", "/api/chats/s1/move-engine/dry-run").single().json.getString("toward"))
        // The session sheet went away, as on the phone.
        onNodeWithText(word(Str.session_sheet_tab_overview)).assertDoesNotExist()
        assertEquals(0, d.count("POST", "/api/chats/s1/move-engine"))
    }

    @Test fun cancelPutsItAway() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openMove()
        onNodeWithText(word(Str.abort)).performClick()
        waitForIdle()
        onNodeWithText(word(Str.engine_move)).assertDoesNotExist()
        assertEquals(0, d.count("POST", "/api/chats/s1/move-engine"))
        inPane(name).assertIsDisplayed()
    }

    @Test fun escapePutsItAwayAndAClickOutsideToo() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openMove()
        top().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithText(word(Str.engine_move)).assertDoesNotExist()
        // The session stays chosen: Escape only put the card away.
        assertEquals("s1", shell.chosen(Kernel.activeId.orEmpty()))
        openMove()
        // A click on the dimmed window, away from the card.
        top().performMouseInput { click(Offset(8f, 8f)) }
        waitForIdle()
        onNodeWithText(word(Str.engine_move)).assertDoesNotExist()
        assertEquals(0, d.count("POST", "/api/chats/s1/move-engine"))
    }

    @Test fun anotherPartOfTheConversationAsksTheServerAgain() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openMove()
        onNodeWithText(word(Str.engine_bring_all)).performClick()
        waitForIdle()
        until("asked again") { d.count("POST", "/api/chats/s1/move-engine/dry-run") >= 2 }
        assertEquals(listOf("latest", "whole"), d.calls("POST", "/api/chats/s1/move-engine/dry-run").map { it.json.getString("carryOver") })
    }

    // ─── 3. The switch ───

    @Test fun switchingSendsWhatThePhoneSendsAndOpensTheNewSession() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openMove()
        until("the text") { runCatching { change().assertIsEnabled() }.isSuccess }
        change().performClick()
        until("the switch") { d.count("POST", "/api/chats/s1/move-engine") == 1 }
        val body = sent()
        assertEquals("codex", body.getString("toward"))
        assertEquals(carried, body.getString("content"))
        // Codex starts as New session would have it: read-only, its own model and effort not set.
        assertEquals("read-only", body.getString("askMode"))
        assertTrue(!body.has("llm") && !body.has("depth"))
        until("the new session") { runCatching { inPane(onCodex).assertIsDisplayed() }.isSuccess }
        assertEquals("n1", shell.chosen(Kernel.activeId.orEmpty()))
        onNodeWithText(word(Str.engine_move)).assertDoesNotExist()
    }

    @Test fun nothingBroughtAlongSendsNothingAndTheTextBoxIsEmpty() = runDesktopComposeUiTest(1700, 1100) {
        d.on("POST", "/api/chats/s1/move-engine/dry-run") { r ->
            val none = r.json.getString("carryOver") == "nothing"
            FakeDaemon.json(200, JSONObject().put("content", if (none) "" else carried).put("turnCount", if (none) 0 else 2).put("length", if (none) 0 else carried.length).put("byteCap", 98_304))
        }
        up()
        openMove()
        until("the first text") { runCatching { change().assertIsEnabled() }.isSuccess }
        onNodeWithText(word(Str.engine_bring_none)).performClick()
        waitForIdle()
        until("the empty text") { d.count("POST", "/api/chats/s1/move-engine/dry-run") >= 2 }
        until("the switch is ready") { runCatching { onNodeWithText(carried).assertDoesNotExist() }.isSuccess && runCatching { change().assertIsEnabled() }.isSuccess }
        change().performClick()
        until("the switch") { d.count("POST", "/api/chats/s1/move-engine") == 1 }
        assertEquals("", sent().getString("content"))
        assertEquals(listOf("latest", "nothing"), d.calls("POST", "/api/chats/s1/move-engine/dry-run").map { it.json.getString("carryOver") })
    }

    // ─── 4. A refusal ───

    @Test fun aTextOverWhatTheServerTakesIsRefusedInThePhonesWords() = runDesktopComposeUiTest(1700, 1100) {
        d.on("POST", "/api/chats/s1/move-engine") { refusal(409, "window_overflow", "Too much for Codex.") { put("byteCap", 49_152) } }
        up()
        openMove()
        until("the text") { runCatching { change().assertIsEnabled() }.isSuccess }
        change().performClick()
        val said = DesktopStrings.getString(Str.engine_too_lengthy, "48 KB")
        until("the refusal") { runCatching { onNodeWithText(said).assertIsDisplayed() }.isSuccess }
        // Still on the card, and nothing opened.
        change().assertIsEnabled()
        assertEquals("s1", shell.chosen(Kernel.activeId.orEmpty()))
    }

    @Test fun aSessionThatIsBusyIsStoppedFirstAndTheServersWordsShowOnARefusal() = runDesktopComposeUiTest(1700, 1100) {
        val words = "Claude is in the middle of a turn."
        d.on("POST", "/api/chats/s1/move-engine") { refusal(409, "occupied", words) }
        up()
        openMove()
        until("the text") { runCatching { change().assertIsEnabled() }.isSuccess }
        change().performClick()
        until("the refusal") { runCatching { onNodeWithText(words).assertIsDisplayed() }.isSuccess }
        // As on the phone, what's busy asks to be stopped first from then on.
        onNodeWithText(DesktopStrings.getString(Str.engine_halt_first, word(Str.anthropic_agent))).assertIsDisplayed()
        onNodeWithText(word(Str.engine_halt_and_move)).assertExists()
        assertEquals("s1", shell.chosen(Kernel.activeId.orEmpty()))
    }

    @Test fun aConversationThatWentOnAlreadyOpensWhereItWent() = runDesktopComposeUiTest(1700, 1100) {
        d.snapshot = snapshot("vega", sessions = listOf(claude(), session("s9", state = "resting", title = onCodex) { put("engine", "codex").put("workspaceName", "invoices") })) {
            put("codex", JSONObject().put("present", true).put("isOn", true))
        }
        d.on("POST", "/api/chats/s1/move-engine") { refusal(409, "moved_on", "It went on already.") { put("nowIn", "s9") } }
        up(2)
        openMove()
        until("the text") { runCatching { change().assertIsEnabled() }.isSuccess }
        change().performClick()
        until("the other session") { runCatching { inPane(onCodex).assertIsDisplayed() }.isSuccess }
        assertEquals("s9", shell.chosen(Kernel.activeId.orEmpty()))
    }

    // ─── Pictures ───

    @Test fun pictures() {
        for ((w, h, label) in listOf(Triple(1600, 900, "1600x900"), Triple(1200, 800, "1200x800"), Triple(600, 700, "600x700"))) {
            DesktopRig.reset()
            runDesktopComposeUiTest(w, h) {
                up()
                openMove()
                until("the text") { runCatching { change().assertIsEnabled() }.isSuccess }
                val file = render("engine-move-sheet-$label")
                assertTrue("$file", file.exists() && file.length() > 0)
            }
        }
    }

    @Test fun picturesOfTheLineAndOfARefusal() {
        for ((w, h, label) in listOf(Triple(1600, 900, "1600x900"), Triple(1200, 800, "1200x800"), Triple(600, 700, "600x700"))) {
            DesktopRig.reset()
            runDesktopComposeUiTest(w, h) {
                d.snapshot = snapshot("vega", sessions = listOf(
                    session("s2", state = "resting", title = cameFrom) { put("workspaceName", "invoices").put("movedTo", "s3") },
                    session("s3", state = "resting", title = onCodex) { put("engine", "codex").put("movedFrom", "s2").put("workspaceName", "invoices") },
                    claude(),
                )) { put("codex", JSONObject().put("present", true).put("isOn", true)) }
                setContent { RootScreen(shell, reduced = true) }
                pairedWith(d)
                until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 3 }
                choose(onCodex)
                until("the line") { runCatching { onNode(hasContentDescription(DesktopStrings.getString(Str.engine_proceeded_from, word(Str.anthropic_agent)))).assertIsDisplayed() }.isSuccess }
                val file = render("engine-move-line-$label")
                assertTrue("$file", file.exists() && file.length() > 0)
            }
        }
        for ((w, h, label) in listOf(Triple(1600, 900, "1600x900"), Triple(1200, 800, "1200x800"), Triple(600, 700, "600x700"))) {
            DesktopRig.reset()
            d.on("POST", "/api/chats/s1/move-engine") { refusal(409, "window_overflow", "Too much for Codex.") { put("byteCap", 49_152) } }
            runDesktopComposeUiTest(w, h) {
                d.snapshot = snapshot("vega", sessions = listOf(claude())) { put("codex", JSONObject().put("present", true).put("isOn", true)) }
                up()
                openMove()
                until("the text") { runCatching { change().assertIsEnabled() }.isSuccess }
                change().performClick()
                until("the refusal") { runCatching { onNodeWithText(DesktopStrings.getString(Str.engine_too_lengthy, "48 KB")).assertIsDisplayed() }.isSuccess }
                val file = render("engine-move-refused-$label")
                assertTrue("$file", file.exists() && file.length() > 0)
            }
        }
    }
}
