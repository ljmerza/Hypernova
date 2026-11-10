package com.prudnikweb.hypernova.ui.web

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prudnikweb.hypernova.data.web.PageState
import com.prudnikweb.hypernova.data.web.PageTrouble
import com.prudnikweb.hypernova.data.web.WebWords
import org.junit.Rule
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PageFrameTest {
    @get:Rule val rule = createComposeRule()

    private val look = WebLook(
        ink = Color.Black, muted = Color.DarkGray, faint = Color.Gray, accent = Color.Blue,
        rule = Color.LightGray, pageBack = Color.White,
        heading = TextStyle(fontSize = 16.sp), body = TextStyle(fontSize = 13.sp),
        address = TextStyle(fontSize = 11.sp, fontFamily = FontFamily.Monospace),
        side = 24.dp,
    )

    private fun show(state: PageState, look: WebLook = this.look, onTryAgain: () -> Unit = {}, downloads: (@androidx.compose.runtime.Composable () -> Unit)? = null) {
        rule.setContent {
            Box(Modifier.size(400.dp, 600.dp)) {
                PageFrame(state, look, onTryAgain, downloads = downloads) { m ->
                    Box(m.testTag("the-page"))
                }
            }
        }
    }

    @Test fun loadLineFillsAtMidProgress() {
        val state = PageState("https://a.example/")
        state.progressChanged(40)
        show(state)
        val line = rule.onNodeWithTag(PageTags.LoadLine).getBoundsInRoot()
        val fill = rule.onNodeWithTag(PageTags.LoadFill).getBoundsInRoot()
        assertEquals(2.dp, line.bottom - line.top)
        assertEquals(line.left, fill.left)
        assertTrue(abs((fill.right - fill.left).value - 0.4f * (line.right - line.left).value) < 1f)
        rule.runOnIdle { state.progressChanged(75) }
        val fill2 = rule.onNodeWithTag(PageTags.LoadFill).getBoundsInRoot()
        assertTrue(abs((fill2.right - fill2.left).value - 0.75f * (line.right - line.left).value) < 1f)
    }

    @Test fun loadLineEmptyAtZeroAndOne() {
        val state = PageState("https://a.example/")
        show(state)
        rule.onNodeWithTag(PageTags.LoadLine).assertExists()
        rule.onNodeWithTag(PageTags.LoadFill).assertDoesNotExist()
        rule.runOnIdle { state.progressChanged(100) }
        rule.onNodeWithTag(PageTags.LoadFill).assertDoesNotExist()
        val line = rule.onNodeWithTag(PageTags.LoadLine).getBoundsInRoot()
        assertEquals(2.dp, line.bottom - line.top)
    }

    @Test fun pageAlwaysDrawn() {
        val state = PageState("https://a.example/")
        show(state)
        rule.onNodeWithTag("the-page").assertExists()
        val page = rule.onNodeWithTag("the-page").getBoundsInRoot()
        assertEquals(2.dp, page.top)
        assertEquals(600.dp, page.bottom)
        rule.runOnIdle { state.failed(PageTrouble.Other) }
        rule.onNodeWithTag("the-page").assertExists()
    }

    @Test fun troublePanelShownOnlyWithTrouble() {
        val state = PageState("https://a.example/")
        show(state)
        rule.onNodeWithTag(PageTags.Trouble).assertDoesNotExist()
        rule.onNodeWithText(WebWords.troubleHeading).assertDoesNotExist()
        rule.runOnIdle { state.failed(PageTrouble.DevServerStopped(5173)) }
        rule.onNodeWithText("This page didn't open").assertIsDisplayed()
        rule.onNodeWithText("Port 5173 isn't answering on your server. Start its dev server again.").assertIsDisplayed()
        rule.onNodeWithText("Load it again").assertIsDisplayed()
        val panel = rule.onNodeWithTag(PageTags.Trouble).getBoundsInRoot()
        assertEquals(2.dp, panel.top)
        assertEquals(600.dp, panel.bottom)
        rule.onNodeWithTag(PageTags.Trouble)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        rule.runOnIdle { state.clearTrouble() }
        rule.onNodeWithTag(PageTags.Trouble).assertDoesNotExist()
    }

    @Test fun headingSemantics() {
        val state = PageState("https://a.example/")
        state.failed(PageTrouble.NoAnswer)
        show(state)
        rule.onNodeWithText(WebWords.troubleHeading)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText(WebWords.troubleBody(PageTrouble.NoAnswer))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Heading))
    }

    @Test fun buttonCallsTryAgain() {
        val state = PageState("https://a.example/")
        state.failed(PageTrouble.TooSlow)
        var tries = 0
        show(state, onTryAgain = { tries++ })
        val button = rule.onNodeWithTag(PageTags.TryAgain)
        button.assertHasClickAction()
        button.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Button))
        val b = button.getBoundsInRoot()
        assertTrue(b.bottom - b.top >= 48.dp)
        button.performClick()
        rule.runOnIdle { assertEquals(1, tries) }
    }

    @Test fun downloadsOnlyWhenGiven() {
        val state = PageState("https://a.example/")
        show(state)
        rule.onNodeWithTag(PageTags.Downloads).assertDoesNotExist()
        rule.onNodeWithTag(PageTags.DownloadsRule).assertDoesNotExist()
    }

    @Test fun downloadsWithDivider() {
        val state = PageState("https://a.example/")
        show(state, downloads = { BasicText("report.zip", Modifier.testTag("the-download")) })
        rule.onNodeWithText("report.zip").assertIsDisplayed()
        val divider = rule.onNodeWithTag(PageTags.DownloadsRule).getBoundsInRoot()
        val strip = rule.onNodeWithTag(PageTags.Downloads).getBoundsInRoot()
        val item = rule.onNodeWithTag("the-download").getBoundsInRoot()
        assertEquals(1.dp, divider.bottom - divider.top)
        assertEquals(400.dp, divider.right - divider.left)
        assertTrue(divider.bottom <= item.top)
        assertEquals(600.dp, strip.bottom)
        rule.onNodeWithTag("the-page").assertExists()
    }

    @Test fun detailLineAbsentForNull() {
        rule.setContent { PageDetailLine(null, look) }
        rule.onNodeWithTag(PageTags.DetailLine).assertDoesNotExist()
    }

    @Test fun detailLineWrapsLongAddress() {
        val long = "averyveryverylonghostnamewithoutanybreakingpointsatall.example.com:47323"
        rule.setContent {
            Box(Modifier.width(80.dp).height(600.dp)) { PageDetailLine(long, look, Modifier.width(80.dp)) }
        }
        val node = rule.onNodeWithTag(PageTags.DetailLine)
        node.assertIsDisplayed()
        val results = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)
        action!!.action!!.invoke(results)
        val layout = results.single()
        assertTrue(layout.lineCount > 1, "lines: ${layout.lineCount}")
        assertFalse(layout.hasVisualOverflow)
        assertFalse(layout.isLineEllipsized(layout.lineCount - 1))
        assertEquals(long.length, layout.getLineEnd(layout.lineCount - 1))
        val bounds = node.getBoundsInRoot()
        assertTrue(bounds.right - bounds.left <= 80.dp)
    }

    private fun checkSideMargin(side: androidx.compose.ui.unit.Dp) {
        val state = PageState("https://a.example/")
        state.failed(PageTrouble.NoAnswer)
        show(state, look = look.copy(side = side))
        val heading = rule.onNodeWithTag(PageTags.TroubleHeading).getBoundsInRoot()
        val body = rule.onNodeWithTag(PageTags.TroubleBody).getBoundsInRoot()
        val button = rule.onNodeWithTag(PageTags.TryAgain).getBoundsInRoot()
        assertEquals(side, heading.left)
        assertEquals(side, button.left)
        assertEquals(400.dp - side, body.right)
        assertEquals(2.dp + 24.dp, heading.top)
        // The load line and the page still run the full width.
        val line = rule.onNodeWithTag(PageTags.LoadLine).getBoundsInRoot()
        assertEquals(0.dp, line.left)
        assertEquals(400.dp, line.right)
        val panel = rule.onNodeWithTag(PageTags.Trouble).getBoundsInRoot()
        assertEquals(0.dp, panel.left)
        assertEquals(400.dp, panel.right)
    }

    @Test fun failurePanelUsesSideMargin12() = checkSideMargin(12.dp)

    @Test fun failurePanelUsesSideMargin32() = checkSideMargin(32.dp)

    @Test fun failurePanelWrapsWithZeroSide() {
        val state = PageState("https://a.example/")
        state.failed(PageTrouble.Other)
        show(state, look = look.copy(side = 0.dp))
        val heading = rule.onNodeWithTag(PageTags.TroubleHeading).getBoundsInRoot()
        val body = rule.onNodeWithTag(PageTags.TroubleBody).getBoundsInRoot()
        assertEquals(0.dp, heading.left)
        assertEquals(400.dp, body.right)
    }

    @Test fun downloadsDividerFullWidthWithSide() {
        val state = PageState("https://a.example/")
        show(state, look = look.copy(side = 32.dp), downloads = { BasicText("report.zip") })
        val divider = rule.onNodeWithTag(PageTags.DownloadsRule).getBoundsInRoot()
        assertEquals(0.dp, divider.left)
        assertEquals(400.dp, divider.right)
    }
}
