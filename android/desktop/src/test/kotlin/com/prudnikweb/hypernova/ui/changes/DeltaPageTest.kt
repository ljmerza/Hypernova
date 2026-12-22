package com.prudnikweb.hypernova.ui.changes

import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.prudnikweb.hypernova.data.changes.Answer
import com.prudnikweb.hypernova.data.changes.ChangesWords
import com.prudnikweb.hypernova.data.changes.DiffRow
import com.prudnikweb.hypernova.data.changes.FileDelta
import com.prudnikweb.hypernova.data.changes.FileState
import com.prudnikweb.hypernova.data.changes.RowKind
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DeltaPageTest {
    private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
    private val files = changeList(
        path("src/app/Main.kt", FileState.Edited, 1200, 3),
        path("logo.png", FileState.New, add = null, del = null, binary = true),
    )

    private fun ComposeUiTest.openMain(host: FakeHost): Inputs {
        val inputs = show(host)
        host.answerList(files)
        waitForIdle()
        onNode(hasText("Main.kt") and isButton).performClick()
        waitForIdle()
        return inputs
    }

    private val rows = listOf(
        DiffRow(RowKind.Section, "@@ -1,3 +1,3 @@"),
        DiffRow(RowKind.Same, "val kept = 1", 1, 1),
        DiffRow(RowKind.Removed, "val gone = 2", oldNumber = 2),
        DiffRow(RowKind.Added, "val came = 3", newNumber = 2),
        DiffRow(RowKind.Remark, "No newline at end of file"),
        DiffRow(RowKind.Section, "@@ -40 +40 @@"),
        DiffRow(RowKind.Same, "", 40, 40),
    )

    @Test fun openingAFileAsksForItAndShowsTheBand() = runComposeUiTest {
        val host = FakeHost()
        val inputs = openMain(host)
        assertEquals("src/app/Main.kt", inputs.state.openPath)
        assertEquals(listOf("src/app/Main.kt"), host.deltaAsks.map { it.first })
        assertEquals("Changes", inputs.state.title)
        assertEquals("main in proj", inputs.state.subtitle)
        onNodeWithText(ChangesWords.loading).assertExists()
        onNode(hasText("Main.kt") and isHeading).assertExists()
        val inBand = hasAnyAncestor(hasTestTag(ChangesTags.band))
        onNode(hasText("src/app") and inBand, useUnmergedTree = true).assertExists()
        onNode(hasText("+1,200") and inBand, useUnmergedTree = true).assertExists()
        onNode(hasText("−3") and inBand, useUnmergedTree = true).assertExists()
    }

    @Test fun binaryInTheBandAndABinaryFile() = runComposeUiTest {
        val host = FakeHost()
        val inputs = show(host)
        host.answerList(files)
        waitForIdle()
        onNode(hasText("logo.png") and isButton).performClick()
        waitForIdle()
        assertEquals("logo.png", inputs.state.openPath)
        val inBand = hasAnyAncestor(hasTestTag(ChangesTags.band))
        onNode(hasText(ChangesWords.binary) and inBand, useUnmergedTree = true).assertExists()
        // A file at the top has no folder line.
        assertEquals(listOf("logo.png", "Binary"), onNodeWithTag(ChangesTags.band).fetchSemanticsNode().children.flatMap { it.texts() })
        host.answerDelta(FileDelta("logo.png", emptyList(), cutShort = false, binary = true))
        waitForIdle()
        onNodeWithText(ChangesWords.binaryFile).assertExists()
    }

    @Test fun aFileNotInTheListHasNoCounts() = runComposeUiTest {
        val host = FakeHost()
        val inputs = show(host)
        host.answerList(files)
        waitForIdle()
        runOnIdle { inputs.state.open("other/place/Gone.kt") }
        waitForIdle()
        onNode(hasText("Gone.kt") and isHeading).assertExists()
        val inBand = hasAnyAncestor(hasTestTag(ChangesTags.band))
        assertEquals(0, onAllNodes(hasText("+", substring = true) and inBand, useUnmergedTree = true).fetchSemanticsNodes().size)
        onNode(hasText(ChangesWords.binary) and inBand, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun aFailureWithAMessageAndRetry() = runComposeUiTest {
        val host = FakeHost()
        openMain(host)
        host.failDelta("No such file.")
        waitForIdle()
        onNodeWithText("No such file.").assertExists()
        onNodeWithText(ChangesWords.loading).assertDoesNotExist()
        onNode(hasText(ChangesWords.retry) and isButton).performClick()
        waitForIdle()
        onNodeWithText("No such file.").assertDoesNotExist()
        onNodeWithText(ChangesWords.loading).assertExists()
        assertEquals(2, host.deltaAsks.size)
    }

    @Test fun aFailureWithoutAMessage() = runComposeUiTest {
        val host = FakeHost()
        openMain(host)
        host.failDelta(null)
        waitForIdle()
        onNodeWithText(ChangesWords.couldNotLoad).assertExists()
        onNodeWithText(ChangesWords.retry).assertExists()
    }

    @Test fun noRows() = runComposeUiTest {
        val host = FakeHost()
        openMain(host)
        host.answerDelta(FileDelta("src/app/Main.kt", emptyList(), cutShort = false, binary = false))
        waitForIdle()
        onNodeWithText(ChangesWords.noLines).assertExists()
    }

    @Test fun rowsWithNumbersMarksWashesSectionsAndRemarks() = runComposeUiTest {
        val host = FakeHost()
        openMain(host)
        host.answerDelta(FileDelta("src/app/Main.kt", rows, cutShort = true, binary = false))
        waitForIdle()
        fun rowTexts(i: Int) = onNodeWithTag(ChangesTags.diffRow(i), useUnmergedTree = true).fetchSemanticsNode()
            .let { node -> node.children.flatMap { c -> c.texts() + c.children.flatMap { it.texts() } } }
        assertEquals(listOf("1", "val kept = 1"), rowTexts(1))
        assertEquals(listOf("2", "−", "val gone = 2"), rowTexts(2))
        assertEquals(listOf("2", "+", "val came = 3"), rowTexts(3))
        assertEquals(listOf("40", ""), rowTexts(6))
        onNodeWithText("@@ -1,3 +1,3 @@").assertExists()
        onNodeWithText(ChangesWords.cutOff).assertExists()

        // Washes: added green, removed magenta, unchanged none.
        fun edge(i: Int) = onNodeWithTag(ChangesTags.diffRow(i)).captureToImage().toPixelMap().let { it[it.width - 2, it.height / 2] }
        assertEquals(testLook.addedWash, edge(3))
        assertEquals(testLook.removedWash, edge(2))
        assertTrue(edge(1) != testLook.addedWash && edge(1) != testLook.removedWash)

        // An empty line still takes a line's height.
        val emptyHeight = onNodeWithTag(ChangesTags.diffRow(6)).fetchSemanticsNode().boundsInRoot.height
        val fullHeight = onNodeWithTag(ChangesTags.diffRow(1)).fetchSemanticsNode().boundsInRoot.height
        assertTrue(emptyHeight > 0f && abs(emptyHeight - fullHeight) < 1f)

        // A remark starts at the code's column.
        val remarkLeft = onNodeWithText("No newline at end of file").fetchSemanticsNode().boundsInRoot.left
        val codeLeft = onNodeWithText("val came = 3").fetchSemanticsNode().boundsInRoot.left
        assertTrue(abs(remarkLeft - codeLeft) < 0.5f, "$remarkLeft vs $codeLeft")

        // A divider above the second section, none above the first.
        val dividers = onAllNodes(hasTestTag(ChangesTags.divider) and hasAnyAncestor(hasTestTag(ChangesTags.delta)), useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertEquals(1, dividers.size)
        val secondSection = onNodeWithText("@@ -40 +40 @@").fetchSemanticsNode().boundsInRoot.top
        val remarkBottom = onNodeWithText("No newline at end of file").fetchSemanticsNode().boundsInRoot.bottom
        assertTrue(dividers[0].boundsInRoot.top in remarkBottom - 0.5f..secondSection)
    }

    @Test fun anAnswerForAFileNoLongerOpenIsIgnored() = runComposeUiTest {
        val host = FakeHost()
        val inputs = openMain(host)
        runOnIdle { assertTrue(inputs.state.back()) }
        waitForIdle()
        onNode(hasText("logo.png") and isButton).performClick()
        waitForIdle()
        host.deltaAsks[0].second.complete(Answer.Got(FileDelta("src/app/Main.kt", rows, false, false)))
        waitForIdle()
        onNodeWithText("val came = 3").assertDoesNotExist()
        onNodeWithText(ChangesWords.loading).assertExists()
    }

    @Test fun backAndOpeningAgain() = runComposeUiTest {
        val host = FakeHost()
        val inputs = openMain(host)
        runOnIdle { assertTrue(inputs.state.back()) }
        waitForIdle()
        assertNull(inputs.state.openPath)
        onNode(hasText("Main.kt") and isButton).assertExists()
        runOnIdle { assertFalse(inputs.state.back()) }
        onNode(hasText("Main.kt") and isButton).performClick()
        waitForIdle()
        assertEquals(listOf("src/app/Main.kt", "src/app/Main.kt"), host.deltaAsks.map { it.first })
        onNodeWithText(ChangesWords.loading).assertExists()
    }

    @Test fun theListStaysOnHandWhileAFileIsOpen() = runComposeUiTest {
        val host = FakeHost()
        val inputs = openMain(host)
        val asks = host.listAsks.size
        inputs.agentAtWork = true
        waitForIdle()
        // Not asked while the list page isn't showing; asked again on the way back.
        assertEquals(asks, host.listAsks.size)
        runOnIdle { inputs.state.back() }
        waitForIdle()
        assertEquals(asks + 1, host.listAsks.size)
        onNode(hasText("Main.kt") and isButton).assertExists()
    }
}
