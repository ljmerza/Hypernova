package io.github.ljmerza.nebrio.ui.changes

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.changes.ChangesWords
import io.github.ljmerza.nebrio.data.changes.DiffRow
import io.github.ljmerza.nebrio.data.changes.FileDelta
import io.github.ljmerza.nebrio.data.changes.FileState
import io.github.ljmerza.nebrio.data.changes.RowKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class WholePageTest {
    private val longName = "a_really_long_file_name_that_will_never_fit_on_one_narrow_line_of_a_phone_screen.kt"
    private val longFolder = "some/deeply/nested/folder/structure/that/goes/on/and/on"

    private fun ComposeUiTest.checkEverything() {
        val nodes = onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes()
        var texts = 0
        for (node in nodes) {
            for (t in node.config.getOrElse(SemanticsProperties.Text) { emptyList() }) {
                texts++
                val letters = t.text.filter { it.isLetter() }
                assertTrue(letters.length < 2 || letters != letters.uppercase(), "upper-cased: ${t.text}")
            }
            layoutOf(node)?.let { layout ->
                assertTrue(!layout.didOverflowHeight && !layout.multiParagraph.didExceedMaxLines, "cut off: ${layout.layoutInput.text} size=${layout.size} para=${layout.multiParagraph.width}x${layout.multiParagraph.height} c=${layout.layoutInput.constraints} lines=${layout.lineCount}")
                for (line in 0 until layout.lineCount) {
                    assertTrue(layout.getLineRight(line) <= layout.multiParagraph.width + 0.5f, "too wide: ${layout.layoutInput.text}")
                }
                assertEquals(Int.MAX_VALUE, layout.layoutInput.maxLines, "maxLines on ${layout.layoutInput.text}")
                assertTrue(layout.layoutInput.softWrap)
                assertTrue(layout.layoutInput.overflow != androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
        assertTrue(texts > 0)
        val tappable = onAllNodes(hasClickAction()).fetchSemanticsNodes()
        for (node in tappable) {
            val height = with(density) { node.boundsInRoot.height.toDp() }
            assertTrue(height >= 48.dp - 0.5.dp, "too short to tap: ${node.config} $height")
        }
    }

    private fun layoutOf(node: SemanticsNode): TextLayoutResult? {
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult) ?: return null
        val results = mutableListOf<TextLayoutResult>()
        action.action?.invoke(results)
        return results.firstOrNull()
    }

    @Test fun theListPageOnANarrowScreen() = runComposeUiTest {
        val host = FakeHost()
        val inputs = Inputs().apply { width = 220.dp }
        show(host, inputs)
        checkEverything()
        host.answerList(
            changeList(
                path("$longFolder/$longName", FileState.Edited, 12345, 6789),
                path("b.png", FileState.New, binary = true, add = null, del = null),
                others = 2, hidden = 3, more = true,
            ),
        )
        waitForIdle()
        checkEverything()
        // The long name wraps rather than being cut.
        val name = onNodeWithText(longName, useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(layoutOf(name)!!.lineCount > 1)
        onNode(hasText(ChangesWords.showEveryChange, substring = true) and hasClickAction()).performClick()
        waitForIdle()
        host.answerList(changeList(path("a.kt"), session = false))
        waitForIdle()
        checkEverything()
    }

    @Test fun theFailurePages() = runComposeUiTest {
        val host = FakeHost()
        val inputs = Inputs().apply { width = 220.dp; agentAtWork = true }
        show(host, inputs)
        host.failList("The server didn't answer in time, so try again in a moment.")
        waitForIdle()
        checkEverything()
    }

    @Test fun theDifferencesPageOnANarrowScreen() = runComposeUiTest {
        val host = FakeHost()
        val inputs = Inputs().apply { width = 220.dp }
        show(host, inputs)
        host.answerList(changeList(path("$longFolder/$longName")))
        waitForIdle()
        onNode(hasText(longName) and hasClickAction()).performClick()
        waitForIdle()
        checkEverything()
        host.answerDelta(
            FileDelta(
                "$longFolder/$longName",
                listOf(
                    DiffRow(RowKind.Section, "@@ -1,2 +1,2 @@ class something_with_a_long_name_here"),
                    DiffRow(RowKind.Removed, "val x = \"a long string that goes well past the edge of the screen\"", oldNumber = 1),
                    DiffRow(RowKind.Added, "val x = \"a longer string that goes well past the edge of the screen\" // note", newNumber = 1),
                    DiffRow(RowKind.Remark, "No newline at end of file"),
                ),
                cutShort = true,
                binary = false,
            ),
        )
        waitForIdle()
        checkEverything()
        val code = onNodeWithText("val x = \"a longer string", substring = true, useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(layoutOf(code)!!.lineCount > 1)
        host.failDelta(null)
    }

    @Test fun theOpenFileAndEverythingSurviveARestoredScreen() = runComposeUiTest {
        val host = FakeHost()
        val inputs = show(host)
        host.answerList(changeList(path("src/a.kt"), others = 4))
        waitForIdle()
        onNode(hasText(ChangesWords.showEveryChange, substring = true) and hasClickAction()).performClick()
        waitForIdle()
        host.answerList(changeList(path("src/a.kt"), path("b.kt"), session = false))
        waitForIdle()
        onNode(hasText("a.kt") and hasClickAction()).performClick()
        waitForIdle()
        assertEquals("src/a.kt", inputs.state.openPath)

        val deltaAsksBefore = host.deltaAsks.size
        inputs.recreate(this)
        waitForIdle()
        assertEquals("src/a.kt", inputs.state.openPath)
        assertTrue(inputs.state.everything)
        assertEquals(deltaAsksBefore + 1, host.deltaAsks.size)
        assertEquals("src/a.kt", host.deltaAsks.last().first)
        onNodeWithText(ChangesWords.loading).assertExists()
        // Back on the list, the ask is still for everything.
        runOnIdle { inputs.state.back() }
        waitForIdle()
        assertEquals(true, host.listAsks.last().first)
    }
}
