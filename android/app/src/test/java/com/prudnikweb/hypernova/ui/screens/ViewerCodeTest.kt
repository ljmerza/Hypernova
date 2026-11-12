package com.prudnikweb.hypernova.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import com.prudnikweb.hypernova.data.PrefsKeyValue
import com.prudnikweb.hypernova.data.ViewerText
import com.prudnikweb.hypernova.data.ViewerTextStore
import com.prudnikweb.hypernova.data.files.FilesWords
import com.prudnikweb.hypernova.data.files.OpenedFile
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.files.FileViewer
import com.prudnikweb.hypernova.ui.files.SourceListTag
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.viewer.READING_SIDEWAYS_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Reading code in the viewer (owner, 2026-11-12, option 2; docs/DECISIONS.md, "Reading code in the viewer"), through the phone's
 * host (ui/files/FilesHost.kt): code in the Changes screen's colours, the Wrap switch, the pinch's zoom, both kept for the next
 * file, and Markdown's Reading view with a wide table scrolling sideways. At the owner's width (about 378dp) and small text size
 * (0.85). What the view does by itself is tested in :desktop (ui/files).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h840dp")
class ViewerCodeTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    private companion object {
        const val SMALL = 0.85f
        const val PY_PATH = "/home/owner/projects/hypernova/tools/greet.py"
        const val DEF = "def greet(name: str, times: int = 3) -> None:"
        const val LONG = "        print(f\"Hello, {name}! This line is long enough to wrap on a phone held upright: {i}\")  # count 42"
        val PY = listOf(
            "import os",
            "",
            DEF,
            "    # Say hello a few times, then stop.",
            "    for i in range(times):",
            LONG,
            "    return None",
            "",
            "if __name__ == \"__main__\":",
            "    greet(os.environ.get(\"USER\", \"you\"), 2)",
        ).joinToString("\n") + "\n"
        val MD = listOf(
            "# Release checklist",
            "",
            "What each step needs before the next one starts.",
            "",
            "| Step | Who | Where it runs | What it checks | How long |",
            "|---|---|---|---|---|",
            "| Build | Codex | the build server's runner | the debug and release packages | 6 minutes |",
            "| Pictures | Claude | Robolectric on the JVM | every baseline at the owner's size | 4 minutes |",
            "| Desktop | Claude | Compose's test scene | the window's panes over mutual TLS | 3 minutes |",
            "",
            "```",
            "./gradlew --no-daemon -q :app:assembleDebug :app:testDebugUnitTest :app:verifyRoborazziDebug --continue",
            "```",
        ).joinToString("\n") + "\n"
    }

    @Before fun setUp() = resetPrefs()

    private val storage get() = context.storage

    private fun open(hub: FeatureHub, path: String, opening: () -> Int = { 0 }) {
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, SMALL)) {
                    key(opening()) { FileViewer(hub, path, onBack = {}) }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun answering(text: String, type: String) = FeatureHub().apply { fileAnswer = { Result.success(OpenedFile(text.toByteArray(), type, false)) } }

    private fun waitForText(text: String) = rule.waitUntil(10_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun shown(text: String): AnnotatedString =
        rule.onNodeWithText(text).fetchSemanticsNode().config[SemanticsProperties.Text].first { it.text == text }

    private fun colourAt(s: AnnotatedString, index: Int) = s.spanStyles.lastOrNull { index >= it.start && index < it.end }?.item?.color

    private fun boundsOf(text: String) = rule.onNodeWithText(text).fetchSemanticsNode().boundsInRoot

    private fun startOf(text: String) = rule.onNodeWithText(text).fetchSemanticsNode().positionInRoot.x

    @Test fun aPythonFileIsInTheChangesColoursWithWrappingOn() {
        open(answering(PY, "text/x-python"), PY_PATH)
        waitForText(DEF)
        val def = shown(DEF)
        assertEquals("def: a keyword", HN.accentBright, colourAt(def, 0))
        assertEquals("None: a keyword", HN.accentBright, colourAt(def, DEF.indexOf("None")))
        assertEquals("3: a number", HN.amber.copy(alpha = 0.7f), colourAt(def, DEF.indexOf("3")))
        assertEquals("a name has no colour of its own", null, colourAt(def, DEF.indexOf("greet")))
        val comment = shown("    # Say hello a few times, then stop.")
        assertEquals(HN.inkDim, colourAt(comment, 4))
        assertEquals(HN.amber, colourAt(shown(LONG), LONG.indexOf("f\"Hello") + 1))
        // Wrapped: the long line takes more than one line's height.
        rule.onNodeWithText(FilesWords.wrapOn).assertExists()
        assertTrue(boundsOf(LONG).height > boundsOf(DEF).height * 1.5f)
        rule.snap("viewer_code_wrapped")
    }

    @Test fun wrappingOffKeepsLinesWholeAndTheCodeScrollsSidewaysPastPinnedNumbers() {
        open(answering(PY, "text/x-python"), PY_PATH)
        waitForText(DEF)
        rule.onNodeWithText(FilesWords.wrapOn).performClick()
        rule.waitForIdle()
        assertFalse(ViewerTextStore.state(storage).value.wrap)
        rule.onNodeWithText(FilesWords.wrapOff).assertExists()
        assertEquals("one line, whole", boundsOf(DEF).height, boundsOf(LONG).height, 1f)
        // Where each starts, not clipped: the code's window cuts off what has scrolled out of it.
        val numberBefore = startOf("6")
        val lineBefore = startOf(LONG)
        rule.onNodeWithTag(SourceListTag).performTouchInput { swipeLeft() }
        rule.waitForIdle()
        assertEquals("the numbers stay", numberBefore, startOf("6"), 0.5f)
        assertTrue("the code moved: $lineBefore to ${startOf(LONG)}", startOf(LONG) < lineBefore - 20f)
        rule.snap("viewer_code_unwrapped")
    }

    @Test fun theZoomAndTheWrapAreKeptForTheNextFile() {
        var opening by mutableIntStateOf(0)
        open(answering(PY, "text/x-python"), PY_PATH) { opening }
        waitForText(DEF)
        val before = boundsOf(DEF).height
        rule.onNodeWithText(FilesWords.wrapOn).performClick()
        rule.onNodeWithTag(SourceListTag).performTouchInput {
            pinch(center - Offset(40f, 0f), center - Offset(200f, 0f), center + Offset(40f, 0f), center + Offset(200f, 0f))
        }
        rule.waitForIdle()
        val kept = ViewerTextStore.state(storage).value
        assertTrue("bigger after a pinch out: ${kept.zoom}", kept.zoom > 1.2f && kept.zoom <= 2f)
        assertFalse(kept.wrap)
        // Kept on the phone, not only in memory.
        assertEquals(kept, ViewerText.load(PrefsKeyValue(storage.prefs("hypernova"))))
        // Opened afresh: the same size, still unwrapped.
        opening++
        rule.waitForIdle()
        waitForText(DEF)
        rule.onNodeWithText(FilesWords.wrapOff).assertExists()
        assertTrue("taller: $before to ${boundsOf(DEF).height}", boundsOf(DEF).height > before * 1.2f)
    }

    @Test fun markdownsReadingViewScrollsAWideTableSideways() {
        open(answering(MD, "text/markdown"), "/home/owner/projects/hypernova/RELEASE.md")
        waitForText("# Release checklist")
        rule.onNodeWithText(FilesWords.readingTab).performClick()
        rule.waitForIdle()
        // No Wrap switch on Reading: its prose wraps, and what's wide scrolls in its own row.
        assertEquals(0, rule.onAllNodesWithText(FilesWords.wrapOn).fetchSemanticsNodes().size)
        val rows = rule.onAllNodesWithTag(READING_SIDEWAYS_TAG).fetchSemanticsNodes()
        assertEquals("the table and the code block", 2, rows.size)
        for (row in rows) {
            val range = row.config[SemanticsProperties.HorizontalScrollAxisRange]
            assertTrue("wider than the screen: ${range.maxValue()}", range.maxValue() > 0f)
        }
        rule.snap("viewer_markdown_wide_table")
    }
}
