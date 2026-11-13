package com.prudnikweb.hypernova.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Blocked
import com.prudnikweb.hypernova.data.CommandOutput
import com.prudnikweb.hypernova.data.DiffLine
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.data.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class TranscriptRowsTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = testSetUp()

    private fun countText(t: String, substring: Boolean = false) =
        rule.onAllNodesWithText(t, substring = substring, useUnmergedTree = true).fetchSemanticsNodes().size

    // ─── Output rows ─────────────────────────────────────────────────

    @Test fun backticksMarkedAndDropped() {
        rule.setContent { CommandOutputRow("k", "Ultracode on `reviewer` now", Tone.Info) }
        val node = rule.onNodeWithText("Ultracode on reviewer now", useUnmergedTree = true)
        node.assertExists()
        val results = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        val spans = results.first().layoutInput.text.spanStyles
        assertEquals(1, spans.size)
        assertEquals(HN.ink, spans[0].item.color)
        assertEquals("reviewer", results.first().layoutInput.text.text.substring(spans[0].start, spans[0].end))
        assertEquals(HN.inkMuted, node.textColor())
        assertEquals(0, rule.onAllNodes(hasClickLabel("show all")).fetchSemanticsNodes().size)
        // The mark is silent to a screen reader.
        assertEquals(0, countText("└"))
    }

    @Test fun warnMarksInToneColour() {
        rule.setContent { CommandOutputRow("k", "careful with `x`", Tone.Warn) }
        val node = rule.onNodeWithText("careful with x", useUnmergedTree = true)
        assertEquals(HN.amber, node.textColor())
    }

    @Test fun unclosedBacktickKept() {
        rule.setContent { CommandOutputRow("k", "a `b` c `d e", Tone.Error) }
        rule.onNodeWithText("a b c `d e", useUnmergedTree = true).assertExists()
    }

    @Test fun tailKeepsBackticks() {
        rule.setContent { CommandOutputRow("k", "a `b`", Tone.Info, tail = true) }
        rule.onNodeWithText("a `b`", useUnmergedTree = true).assertExists()
    }

    @Test fun foldsAtFiveLinesAndOpens() {
        val text = (1..9).joinToString("\n") { "line $it" }
        rule.setContent { CommandOutputRow("k", text, Tone.Info) }
        rule.onNode(hasClickLabel("show all")).assertExists()
        rule.onNode(hasClickLabel("show all") and hasButtonRole()).assertExists()
        assertEquals(5, rule.onNodeWithText(text, useUnmergedTree = true).textMaxLines())
        rule.onNode(hasClickLabel("show all")).performClick()
        rule.onNode(hasClickLabel("collapse")).assertExists()
        assertEquals(Int.MAX_VALUE, rule.onNodeWithText(text, useUnmergedTree = true).textMaxLines())
        rule.onNode(hasClickLabel("collapse")).performClick()
        rule.onNode(hasClickLabel("show all")).assertExists()
    }

    @Test fun fiveShortLinesCannotOpen() {
        val text = (1..5).joinToString("\n") { "line $it" }
        rule.setContent { CommandOutputRow("k", text, Tone.Info) }
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodes(hasClickLabel("show all")).fetchSemanticsNodes().size)
    }

    @Test fun longWrappedTextCanOpen() {
        val text = "word ".repeat(200)
        rule.setContent { Column(Modifier.width(200.dp)) { CommandOutputRow("k", text, Tone.Info) } }
        rule.onNode(hasClickLabel("show all")).assertExists()
    }

    @Test fun tailShowsLastFive() {
        val text = (1..8).joinToString("\n") { "out$it" }
        rule.setContent { CommandOutputRow("k", text, Tone.Error, tail = true) }
        for (i in 1..3) assertEquals(0, countText("out$i"))
        for (i in 4..8) assertEquals(1, countText("out$i"))
        rule.onNode(hasClickLabel("show all")).performClick()
        rule.onNodeWithText(text, useUnmergedTree = true).assertExists()
        rule.onNode(hasClickLabel("collapse")).performClick()
        assertEquals(0, countText("out1"))
    }

    @Test fun tailOfFewLinesCannotOpen() {
        rule.setContent { CommandOutputRow("k", "a\nb", Tone.Info, tail = true) }
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodes(hasClickLabel("show all")).fetchSemanticsNodes().size)
    }

    @Test fun openStateSavedPerKey() {
        val shown = mutableStateOf(true)
        val text = (1..9).joinToString("\n") { "line $it" }
        rule.setContent {
            val holder = rememberSaveableStateHolder()
            if (shown.value) holder.SaveableStateProvider("screen") {
                Column {
                    CommandOutputRow("a", text, Tone.Info)
                    CommandOutputRow("b", text, Tone.Info)
                }
            }
        }
        rule.onAllNodes(hasClickLabel("show all"))[0].performClick()
        rule.onNode(hasClickLabel("collapse")).assertExists()
        shown.value = false
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodes(hasClickLabel("collapse")).fetchSemanticsNodes().size)
        shown.value = true
        rule.waitForIdle()
        rule.onNode(hasClickLabel("collapse")).assertExists()
        rule.onNode(hasClickLabel("show all")).assertExists()
    }

    @Test fun keyChangeResetsOpenState() {
        val key = mutableStateOf("a")
        val text = (1..9).joinToString("\n") { "line $it" }
        rule.setContent { CommandOutputRow(key.value, text, Tone.Info) }
        rule.onNode(hasClickLabel("show all")).performClick()
        rule.onNode(hasClickLabel("collapse")).assertExists()
        key.value = "b"
        rule.waitForIdle()
        rule.onNode(hasClickLabel("show all")).assertExists()
    }

    @Test fun outputsDrawEach() {
        rule.setContent {
            Outputs(listOf(CommandOutput("1", "first", Tone.Info), CommandOutput("2", "second", Tone.Warn)), tail = false)
        }
        rule.onNodeWithText("first", useUnmergedTree = true).assertExists()
        assertEquals(HN.amber, rule.onNodeWithText("second", useUnmergedTree = true).textColor())
    }

    // ─── Preview buttons ─────────────────────────────────────────────

    @Test fun previewPillsCallBack() {
        val got = mutableListOf<Int>()
        rule.setContent { PreviewPills(listOf(3000, 5173)) { got += it } }
        rule.onNodeWithText("Open preview on :5173").performClick()
        rule.onNodeWithText("Open preview on :3000").performClick()
        assertEquals(listOf(5173, 3000), got)
    }

    @Test fun noPillsWithoutPorts() {
        rule.setContent { PreviewPills(emptyList()) {} }
        assertEquals(0, countText("Open preview", substring = true))
    }

    // ─── Thinking ────────────────────────────────────────────────────

    @Test fun thinkingWordings() {
        rule.setContent {
            Column {
                ThinkingRow(Item.Thinking("1", chars = 50, ongoing = true, tookMs = 3000))
                ThinkingRow(Item.Thinking("2", chars = 50, tookMs = 4_900))
                ThinkingRow(Item.Thinking("3", chars = 50, tookMs = 125_000))
                ThinkingRow(Item.Thinking("4", chars = 1234))
                ThinkingRow(Item.Thinking("5", chars = 0))
            }
        }
        assertEquals(2, countText("Thinking"))
        assertEquals(1, countText("Thought for 4s"))
        assertEquals(1, countText("Thought for 2m 5s"))
        assertEquals(1, countText("Thought in 1,234 characters"))
    }

    // ─── End of a turn ───────────────────────────────────────────────

    @Test fun resultSentenceAllFigures() {
        rule.setContent { ResultRow(Item.Result("r", ok = true, durationMs = 1500, costUsd = 0.1234, turns = 3, error = null)) }
        rule.onNode(hasContentDescription("Done. 3 turns, took 1.5s, cost $0.12.")).assertExists()
    }

    @Test fun resultSentenceSomeFigures() {
        rule.setContent {
            Column {
                ResultRow(Item.Result("r", ok = true, durationMs = 125_000, costUsd = 0.004, turns = null, error = null))
                ResultRow(Item.Result("s", ok = true, durationMs = null, costUsd = 0.005, turns = 1, error = null))
            }
        }
        rule.onNode(hasContentDescription("Done. took 2m 5s.")).assertExists()
        rule.onNode(hasContentDescription("Done. 1 turn, cost $0.01.")).assertExists()
    }

    @Test fun resultHeadAlone() {
        rule.setContent { ResultRow(Item.Result("r", ok = false, durationMs = null, costUsd = null, turns = null, error = "  ")) }
        rule.onNode(hasContentDescription("Stopped with an error")).assertExists()
    }

    @Test fun resultErrorUnderFailedTurn() {
        rule.setContent {
            Column {
                ResultRow(Item.Result("r", ok = false, durationMs = 1000, costUsd = null, turns = null, error = "Boom"))
                ResultRow(Item.Result("s", ok = true, durationMs = 1000, costUsd = null, turns = null, error = "Hidden"))
            }
        }
        val node = rule.onNodeWithText("Boom", useUnmergedTree = true)
        assertEquals(HN.danger.copy(alpha = 0.85f), node.textColor())
        assertEquals(0, countText("Hidden"))
    }

    // ─── Notices ─────────────────────────────────────────────────────

    @Test fun blockerHeadAndRest() {
        rule.setContent { NoticeRow(Item.Notice("n", "You've hit your limit · resets 5pm ", Tone.Error, blocker = Blocked.LIMIT)) }
        val node = rule.onNodeWithText("You've hit your limit  resets 5pm", useUnmergedTree = true)
        assertEquals(HN.inkMuted, node.textColor())
    }

    @Test fun blockerWithoutRestAndOwnerColour() {
        rule.setContent { NoticeRow(Item.Notice("n", " Logged out ", Tone.Info, blocker = Blocked.LOGGED_OUT)) }
        assertEquals(HN.amber, rule.onNodeWithText("Logged out", useUnmergedTree = true).textColor())
    }

    @Test fun noticeText() {
        rule.setContent {
            Column {
                NoticeRow(Item.Notice("n", "Compacted the chat", Tone.Info))
                NoticeRow(Item.Notice("m", "Hook failed", Tone.Warn))
            }
        }
        assertEquals(HN.inkMuted, rule.onNodeWithText("Compacted the chat", useUnmergedTree = true).textColor())
        assertEquals(HN.amber, rule.onNodeWithText("Hook failed", useUnmergedTree = true).textColor())
    }

    // ─── The terminal ────────────────────────────────────────────────

    private fun term(
        lines: List<String> = listOf("> tsc -p .", "src/parser.ts(12,5): error TS2322"),
        running: Boolean = false,
        exit: Int? = 2,
        stopped: Boolean = false,
        ports: List<Int> = emptyList(),
    ) = Item.Terminal("t", "npm run build", lines, running, exit, elapsedMs = 3200, ports = ports, stopped = stopped)

    @Test fun terminalDoneTrailAndExit() {
        rule.setContent { MiniTerminal(term()) }
        rule.onNode(hasContentDescription("Ran for 3.2s"), useUnmergedTree = true).assertExists()
        rule.onNodeWithText("exit 2", useUnmergedTree = true).assertExists()
        assertEquals(HN.danger, rule.onNodeWithText("exit 2", useUnmergedTree = true).textColor())
        rule.onNodeWithText("$ npm run build", useUnmergedTree = true).assertExists()
        rule.onAllNodesWithTag("tx-cursor", useUnmergedTree = true).assertCountEquals(0)
        assertEquals(0, rule.onAllNodes(hasClickLabel(null) and hasButtonRole()).fetchSemanticsNodes().size)
    }

    @Test fun terminalSuccessExit() {
        rule.setContent { MiniTerminal(term(exit = 0)) }
        assertEquals(HN.accent, rule.onNodeWithText("exit 0", useUnmergedTree = true).textColor())
    }

    @Test fun terminalRunning() {
        rule.setContent { MiniTerminal(term(running = true, exit = null)) }
        rule.onNode(hasContentDescription("Running for 3.2s"), useUnmergedTree = true).assertExists()
        rule.onAllNodesWithTag("tx-cursor", useUnmergedTree = true).assertCountEquals(1)
        assertEquals(0, countText("exit", substring = true))
    }

    @Test fun terminalRunningNoLinesHasCursor() {
        rule.setContent { MiniTerminal(term(lines = emptyList(), running = true, exit = null)) }
        rule.onAllNodesWithTag("tx-cursor", useUnmergedTree = true).assertCountEquals(1)
    }

    @Test fun terminalRunningTicksFromStart() {
        val start = System.currentTimeMillis() - 65_000
        rule.setContent { MiniTerminal(term(running = true, exit = null).copy(startedAt = start)) }
        rule.onNode(hasContentDescription("Running for 1m 5s"), useUnmergedTree = true).assertExists()
    }

    @Test fun terminalStopped() {
        rule.setContent {
            Column {
                MiniTerminal(term(exit = null))
                MiniTerminal(term(exit = 0, stopped = true).copy(key = "u"))
            }
        }
        assertEquals(2, countText("stopped"))
        assertEquals(0, rule.onAllNodes(hasContentDescription("Ran for", substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun terminalFoldsAtSevenLines() {
        val lines = (1..10).map { "l$it" }
        rule.setContent { MiniTerminal(term(lines = lines, exit = 0)) }
        for (i in 1..3) assertEquals(0, countText("l$i"))
        for (i in 4..10) assertEquals(1, countText("l$i"))
        rule.onNodeWithText("10 lines", useUnmergedTree = true).assertExists()
        val card = rule.onNode(hasButtonRole() and hasClickLabel(null))
        card.performClick()
        assertEquals(1, countText("l1"))
        rule.onNodeWithText("collapse", useUnmergedTree = true).assertExists()
        card.performClick()
        assertEquals(0, countText("l1"))
    }

    @Test fun terminalSevenLinesCannotOpen() {
        rule.setContent { MiniTerminal(term(lines = (1..7).map { "l$it" }, exit = 0)) }
        assertEquals(0, rule.onAllNodes(hasButtonRole()).fetchSemanticsNodes().size)
        assertEquals(0, countText("lines", substring = true))
    }

    @Test fun terminalLineColours() {
        val lines = listOf("Some Error here", "BUILD FAILED", "e: x", "w: y", "a Warning", "BUILD SUCCESSFUL", "✓ ok")
        rule.setContent { MiniTerminal(term(lines = lines + "plain", exit = 0)) }
        // 8 lines: the first is folded away; check the rest.
        assertEquals(HN.danger, rule.onNodeWithText("BUILD FAILED", useUnmergedTree = true).textColor())
        assertEquals(HN.danger, rule.onNodeWithText("e: x", useUnmergedTree = true).textColor())
        assertEquals(HN.amber, rule.onNodeWithText("w: y", useUnmergedTree = true).textColor())
        assertEquals(HN.amber, rule.onNodeWithText("a Warning", useUnmergedTree = true).textColor())
        assertEquals(HN.accent, rule.onNodeWithText("BUILD SUCCESSFUL", useUnmergedTree = true).textColor())
        assertEquals(HN.accent, rule.onNodeWithText("✓ ok", useUnmergedTree = true).textColor())
        assertEquals(HN.inkMuted, rule.onNodeWithText("plain", useUnmergedTree = true).textColor())
    }

    @Test fun terminalErrorBeatsWarning() {
        rule.setContent { MiniTerminal(term(lines = listOf("warning: error"), exit = 0)) }
        assertEquals(HN.danger, rule.onNodeWithText("warning: error", useUnmergedTree = true).textColor())
    }

    @Test fun terminalPreviewButtons() {
        val got = mutableListOf<Int>()
        rule.setContent { MiniTerminal(term(ports = listOf(8080)), onPreview = { got += it }) }
        rule.onNodeWithText("Open preview on :8080").performClick()
        assertEquals(listOf(8080), got)
    }

    // ─── The diff card ───────────────────────────────────────────────

    private fun diff(n: Int, path: String? = "/p/src/parser.ts", verb: String? = null) = Item.Diff(
        "d", "src/parser.ts", added = 1, removed = 1,
        lines = (1..n).map { DiffLine(if (it % 2 == 0) '+' else '-', "row$it") },
        path = path, verb = verb,
    )

    @Test fun diffHead() {
        rule.setContent {
            Column {
                DiffCard(diff(2))
                DiffCard(diff(2, verb = "Write").copy(key = "e"))
            }
        }
        assertEquals(1, countText("EDIT"))
        assertEquals(1, countText("WRITE"))
        assertEquals(2, countText("+1"))
        assertEquals(2, countText("−1"))
        assertEquals(HN.danger, rule.onAllNodesWithText("−1", useUnmergedTree = true)[0].textColor())
        assertEquals(HN.accent, rule.onAllNodesWithText("+1", useUnmergedTree = true)[0].textColor())
    }

    @Test fun diffFoldsAtEight() {
        rule.setContent { DiffCard(diff(11)) }
        assertEquals(0, countText("row9"))
        rule.onNodeWithText("3 more lines").assertExists().performClick()
        assertEquals(1, countText("row11"))
        rule.onNodeWithText("collapse").performClick()
        assertEquals(0, countText("row9"))
        rule.onNodeWithText("1 more line", substring = true).assertDoesNotExist()
    }

    @Test fun diffEightLinesNoToggle() {
        rule.setContent { DiffCard(diff(8)) }
        assertEquals(1, countText("row8"))
        assertEquals(0, countText("more line", substring = true))
    }

    @Test fun diffOpenOnlyWithPath() {
        val opened = mutableListOf<String>()
        rule.setContent {
            Column {
                DiffCard(diff(2), onOpen = { opened += it })
                DiffCard(diff(2, path = null).copy(key = "x"), onOpen = { opened += "none" })
            }
        }
        val buttons = rule.onAllNodes(hasButtonRole() and hasClickLabel(null)).fetchSemanticsNodes()
        assertEquals(1, buttons.size)
        rule.onNode(hasButtonRole() and hasClickLabel(null)).performClick()
        assertEquals(listOf("/p/src/parser.ts"), opened)
    }

    @Test fun diffNotTappableWithoutOnOpen() {
        rule.setContent { DiffCard(diff(2)) }
        assertEquals(0, rule.onAllNodes(hasButtonRole()).fetchSemanticsNodes().size)
    }

    @Test fun diffPreviewOnlyForWebPage() {
        val got = mutableListOf<String>()
        rule.setContent {
            Column {
                DiffCard(diff(1, path = "/site/index.HTML"), onPreviewFile = { got += it })
                DiffCard(diff(1).copy(key = "y"), onPreviewFile = { got += it })
                DiffCard(diff(1, path = "/site/b.htm").copy(key = "z"))
            }
        }
        assertEquals(1, countText("Open preview"))
        rule.onNodeWithText("Open preview").performClick()
        assertEquals(listOf("/site/index.HTML"), got)
    }

    @Test fun diffLinesKinds() {
        rule.setContent {
            DiffLines(
                listOf(
                    DiffLine('+', "added"), DiffLine('-', "gone"), DiffLine(' ', "same"),
                    DiffLine('~', ""), DiffLine('…', "12"), DiffLine('…', "x"), DiffLine('…', "1"),
                ),
            )
        }
        assertEquals(HN.accentBright, rule.onNodeWithText("added", useUnmergedTree = true).textColor())
        assertEquals(HN.danger.copy(alpha = 0.9f), rule.onNodeWithText("gone", useUnmergedTree = true).textColor())
        assertEquals(HN.inkDim, rule.onNodeWithText("same", useUnmergedTree = true).textColor())
        assertEquals(1, countText("+"))
        assertEquals(1, countText("−"))
        assertEquals(1, countText("⋯"))
        assertEquals(HN.inkGhost, rule.onNodeWithText("⋯", useUnmergedTree = true).textColor())
        assertEquals(1, countText("12 more lines"))
        assertEquals(1, countText("0 more lines"))
        assertEquals(1, countText("1 more line"))
        assertEquals(1, rule.onNodeWithText("same", useUnmergedTree = true).textMaxLines())
    }

    @Test fun diffLinesWrap() {
        rule.setContent { DiffLines(listOf(DiffLine('+', "a")), wrap = 3) }
        assertEquals(3, rule.onNodeWithText("a", useUnmergedTree = true).textMaxLines())
    }

    @Test fun selectableTextDefaultsTrue() {
        var seen = false
        rule.setContent { seen = LocalSelectableText.current }
        rule.waitForIdle()
        assertTrue(seen)
    }

    @Test fun hasTextHelperSanity() {
        rule.setContent { CommandOutputRow("k", "hello", Tone.Info) }
        rule.onNode(hasText("hello")).assertExists()
    }
}
