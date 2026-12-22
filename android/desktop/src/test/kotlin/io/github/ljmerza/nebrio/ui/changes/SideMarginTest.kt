package io.github.ljmerza.nebrio.ui.changes

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.changes.ChangesWords
import io.github.ljmerza.nebrio.data.changes.DiffRow
import io.github.ljmerza.nebrio.data.changes.FileDelta
import io.github.ljmerza.nebrio.data.changes.FileState
import io.github.ljmerza.nebrio.data.changes.RowKind
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** The side margin comes from the host's `look.side`, not a fixed 16 dp. */
@OptIn(ExperimentalTestApi::class)
class SideMarginTest {
    private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
    private val files = changeList(
        path("src/app/Main.kt", FileState.Edited, 1200, 3),
        path("README.md", FileState.New, add = null, del = 4),
    )
    private val rows = listOf(
        DiffRow(RowKind.Section, "@@ -1,3 +1,3 @@"),
        DiffRow(RowKind.Same, "val kept = 1", 1, 1),
        DiffRow(RowKind.Added, "val came = 3", newNumber = 2),
        DiffRow(RowKind.Section, "@@ -40 +40 @@"),
        DiffRow(RowKind.Same, "val later = 4", 40, 40),
    )

    private fun near(actual: Float, expected: Float, what: String) =
        assertTrue(abs(actual - expected) < 0.5f, "$what: expected $expected, was $actual")

    private fun ComposeUiTest.px(dp: Dp) = with(density) { dp.toPx() }

    private fun ComposeUiTest.bounds(matcher: SemanticsMatcher, unmerged: Boolean = true): Rect =
        onNode(matcher, useUnmergedTree = unmerged).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.listPage(side: Dp) {
        val host = FakeHost()
        show(host, Inputs().apply { look = testLook.copy(side = side) })
        host.answerList(files)
        waitForIdle()

        val page = onNodeWithTag(ChangesTags.list).fetchSemanticsNode().boundsInRoot
        val s = px(side)

        // The summary row starts `side` from the page's start edge.
        near(bounds(hasText(ChangesWords.filesChanged(2))).left, page.left + s, "summary")

        // A file row's name, state and folder start `side` in; nothing reaches past `side` from the end.
        val inMainRow = hasAnyAncestor(isButton)
        val name = bounds(hasText("Main.kt") and inMainRow)
        near(name.left, page.left + s, "file name")
        assertTrue(name.right <= page.right - s + 0.5f, "file name runs into the end margin")
        near(bounds(hasText(ChangesWords.state(FileState.Edited)) and inMainRow).left, page.left + s, "file state")
        near(bounds(hasText("src/app") and inMainRow).left, page.left + s, "folder")

        // The row itself still takes the whole width: its whole width is the touch target.
        val row = bounds(hasText("Main.kt") and isButton and hasClickAction(), unmerged = false)
        near(row.left, page.left, "file row's start")
        near(row.right, page.right, "file row's end")

        // The foot: its divider stays full width, its words and button use `side`.
        val foot = onNodeWithTag(ChangesTags.foot).fetchSemanticsNode().boundsInRoot
        val footDivider = bounds(hasTestTag(ChangesTags.divider) and hasAnyAncestor(hasTestTag(ChangesTags.foot)))
        near(footDivider.left, foot.left, "foot divider's start")
        near(footDivider.right, foot.right, "foot divider's end")
        near(bounds(hasText(ChangesWords.commitNote("Claude"))).left, foot.left + s, "foot words")
        near(bounds(hasText(ChangesWords.askToCommit("Claude")) and isButton, unmerged = false).left, foot.left + s, "foot button")
    }

    private fun ComposeUiTest.deltaPage(side: Dp) {
        val host = FakeHost()
        show(host, Inputs().apply { look = testLook.copy(side = side) })
        host.answerList(files)
        waitForIdle()
        onNode(hasText("Main.kt") and isButton).performClick()
        waitForIdle()

        val page = onNodeWithTag(ChangesTags.delta).fetchSemanticsNode().boundsInRoot
        val s = px(side)

        // The band is `side` from each side, with 12 dp inside.
        val band = onNodeWithTag(ChangesTags.band, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        near(band.left, page.left + s, "band's start")
        near(band.right, page.right - s, "band's end")
        val inBand = hasAnyAncestor(hasTestTag(ChangesTags.band))
        near(bounds(hasText("Main.kt") and inBand).left, band.left + px(12.dp), "band's name")

        // The loading words.
        near(bounds(hasText(ChangesWords.loading)).left, page.left + s, "loading words")

        host.answerDelta(FileDelta("src/app/Main.kt", rows, cutShort = false, binary = false))
        waitForIdle()

        // Each section's text.
        for (section in listOf("@@ -1,3 +1,3 @@", "@@ -40 +40 @@")) {
            val b = bounds(hasText(section))
            near(b.left, page.left + s, "section $section start")
            near(b.right, page.right - s, "section $section end")
        }

        // Code rows don't move: they run the full width, the number column starts at the edge,
        // and only the space after the code is `side`.
        val codeRow = onNodeWithTag(ChangesTags.diffRow(2)).fetchSemanticsNode().boundsInRoot
        near(codeRow.left, page.left, "code row's start")
        near(codeRow.right, page.right, "code row's end")
        val code = bounds(hasText("val came = 3"))
        near(code.left, page.left + px(44.dp + 12.dp), "code column")
        near(code.right, page.right - s, "space after the code")
    }

    @Test fun listPageWith12() = runComposeUiTest { listPage(12.dp) }
    @Test fun listPageWith24() = runComposeUiTest { listPage(24.dp) }
    @Test fun listPageWith0() = runComposeUiTest { listPage(0.dp) }
    @Test fun deltaPageWith12() = runComposeUiTest { deltaPage(12.dp) }
    @Test fun deltaPageWith24() = runComposeUiTest { deltaPage(24.dp) }
    @Test fun deltaPageWith0() = runComposeUiTest { deltaPage(0.dp) }
}
