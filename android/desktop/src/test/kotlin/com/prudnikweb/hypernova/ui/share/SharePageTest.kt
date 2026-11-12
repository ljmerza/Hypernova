package com.prudnikweb.hypernova.ui.share

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.share.ShareChoices
import com.prudnikweb.hypernova.ui.share.ShareUiFixtures.isButton
import com.prudnikweb.hypernova.ui.share.ShareUiFixtures.layout
import com.prudnikweb.hypernova.ui.share.ShareUiFixtures.look
import com.prudnikweb.hypernova.ui.share.ShareUiFixtures.someChoices
import com.prudnikweb.hypernova.ui.share.ShareUiFixtures.thumb
import com.prudnikweb.hypernova.ui.share.ShareUiFixtures.words
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SharePageTest {
    @get:Rule
    val rule = createComposeRule()

    private val events = mutableListOf<String>()

    @Composable
    private fun Page(
        shown: ShareShown,
        paired: Boolean = true,
        delivering: Boolean = false,
        choices: ShareChoices = someChoices,
        width: Int = 400,
    ) {
        Box(Modifier.size(width.dp, 700.dp)) {
            SharePage(
                look = look, words = words, shown = shown, paired = paired, delivering = delivering, choices = choices,
                onSession = { events += "session:$it" }, onProject = { events += "project:$it" },
                onOpenApp = { events += "openApp" }, onCancel = { events += "cancel" },
                sessionBadge = {}, top = 24.dp, bottom = 16.dp,
            )
        }
    }

    private fun setPage(
        shown: ShareShown, paired: Boolean = true, delivering: Boolean = false, width: Int = 400,
    ) = rule.setContent { Page(shown, paired, delivering, width = width) }

    private val textOnly = ShareShown("https://example.com", emptyList(), emptyList())

    @Test
    fun nothingShared() {
        setPage(ShareShown(null, emptyList(), emptyList()))
        rule.onNodeWithText("Send to Claude").assertIsDisplayed()
        rule.onNodeWithText("Nothing to send").assertIsDisplayed()
        rule.onNodeWithText("Cancel").assert(isButton).performClick()
        assertEquals(listOf("cancel"), events)
        rule.onAllNodesWithTag(ShareTags.DESTINATIONS).assertCountEquals(0)
        rule.onAllNodesWithTag(ShareTags.PREVIEW).assertCountEquals(0)
        rule.onAllNodesWithTag(ShareTags.OPEN_APP).assertCountEquals(0)
    }

    @Test
    fun blankTextCountsAsNothing() {
        setPage(ShareShown("   ", emptyList(), emptyList()))
        rule.onNodeWithText("Nothing to send").assertIsDisplayed()
    }

    @Test
    fun nothingSharedWinsOverNotPaired() {
        setPage(ShareShown(null, emptyList(), emptyList()), paired = false)
        rule.onNodeWithText("Nothing to send").assertIsDisplayed()
        rule.onAllNodesWithTag(ShareTags.NOT_PAIRED).assertCountEquals(0)
    }

    @Test
    fun notPaired() {
        setPage(textOnly, paired = false)
        rule.onNodeWithText("Not paired with a server yet").assertIsDisplayed()
        rule.onNodeWithText("Open app").assert(isButton).performClick()
        rule.onNodeWithText("Cancel").assert(isButton).performClick()
        assertEquals(listOf("openApp", "cancel"), events)
        rule.onAllNodesWithTag(ShareTags.DESTINATIONS).assertCountEquals(0)
        rule.onAllNodesWithTag(ShareTags.PREVIEW).assertCountEquals(0)
    }

    @Test
    fun notPairedButtonsSideBySideOrWrapped() {
        setPage(textOnly, paired = false)
        val open = rule.onNodeWithTag(ShareTags.OPEN_APP).fetchSemanticsNode().boundsInRoot
        val cancel = rule.onNodeWithTag(ShareTags.CANCEL).fetchSemanticsNode().boundsInRoot
        assertEquals(open.top, cancel.top)
        assertTrue(cancel.left >= open.right)
    }

    @Test
    fun notPairedButtonsWrapWhenNarrow() {
        setPage(textOnly, paired = false, width = 120)
        val open = rule.onNodeWithTag(ShareTags.OPEN_APP).fetchSemanticsNode().boundsInRoot
        val cancel = rule.onNodeWithTag(ShareTags.CANCEL).fetchSemanticsNode().boundsInRoot
        assertTrue(cancel.top >= open.bottom)
    }

    @Test
    fun pairedShowsPreviewAndDestinations() {
        setPage(textOnly)
        rule.onNodeWithTag(ShareTags.PREVIEW).assertIsDisplayed()
        rule.onNodeWithText("https://example.com").assertIsDisplayed()
        rule.onNodeWithText("New session").assertIsDisplayed()
        rule.onAllNodesWithTag(ShareTags.READING).assertCountEquals(0)
        rule.onNodeWithText("Fix the parser").performClick()
        rule.onNodeWithText("New session").performClick()
        assertEquals(listOf("session:s1", "project:null"), events)
    }

    @Test
    fun deliveringShowsReadingInsteadOfList() {
        setPage(textOnly, delivering = true)
        rule.onNodeWithText("Getting your files ready…").assertIsDisplayed()
        rule.onNodeWithTag(ShareTags.PREVIEW).assertIsDisplayed()
        rule.onAllNodesWithTag(ShareTags.DESTINATIONS).assertCountEquals(0)
        rule.onAllNodesWithTag(ShareTags.NEW_SESSION).assertCountEquals(0)
    }

    @Test
    fun titleBelowTopInset() {
        setPage(textOnly)
        val title = rule.onNodeWithTag(ShareTags.TITLE).fetchSemanticsNode().boundsInRoot
        val density = rule.density.density
        assertEquals(44f * density, title.top, 0.5f)
        assertEquals(16f * density, title.left, 0.5f)
    }

    @Test
    fun namesWithoutThumbnails() {
        setPage(ShareShown(null, listOf("a.txt", "b.pdf", "c.zip", "d.log"), emptyList()))
        rule.onAllNodesWithTag(ShareTags.FILE_NAME).assertCountEquals(3)
        rule.onNodeWithText("a.txt").assertIsDisplayed()
        rule.onNodeWithText("b.pdf").assertIsDisplayed()
        rule.onNodeWithText("c.zip").assertIsDisplayed()
        rule.onAllNodesWithText("d.log").assertCountEquals(0)
        rule.onNodeWithText("+1").assertIsDisplayed()
        rule.onAllNodesWithTag(ShareTags.FILE_GLYPH).assertCountEquals(3)
        rule.onAllNodesWithTag(ShareTags.FILE_COUNT).assertCountEquals(0)
        rule.onAllNodesWithTag(ShareTags.THUMBNAIL).assertCountEquals(0)
    }

    @Test
    fun threeNamesNoMore() {
        setPage(ShareShown(null, listOf("a", "b", "c"), emptyList()))
        rule.onAllNodesWithTag(ShareTags.FILE_NAME).assertCountEquals(3)
        rule.onAllNodesWithTag(ShareTags.MORE_FILES).assertCountEquals(0)
    }

    @Test
    fun thumbnailsWithSeveralFiles() {
        setPage(ShareShown(null, listOf("1.jpg", "2.jpg", "notes.txt"), listOf(thumb(), thumb())))
        rule.onAllNodesWithTag(ShareTags.THUMBNAIL).assertCountEquals(2)
        rule.onNodeWithText("3 files").assertIsDisplayed()
        rule.onAllNodesWithTag(ShareTags.FILE_NAME).assertCountEquals(0)
        rule.onAllNodesWithText("notes.txt").assertCountEquals(0)
    }

    @Test
    fun thumbnailsAreSquaresEightApart() {
        setPage(ShareShown(null, listOf("1.jpg", "2.jpg"), listOf(thumb(), thumb())))
        val nodes = rule.onAllNodesWithTag(ShareTags.THUMBNAIL).fetchSemanticsNodes().map { it.boundsInRoot }
        val d = rule.density.density
        assertEquals(64f * d, nodes[0].width, 0.5f)
        assertEquals(64f * d, nodes[0].height, 0.5f)
        assertEquals(8f * d, nodes[1].left - nodes[0].right, 0.5f)
    }

    @Test
    fun atMostFourThumbnails() {
        setPage(ShareShown(null, (1..6).map { "$it.jpg" }, List(6) { thumb() }))
        rule.onAllNodesWithTag(ShareTags.THUMBNAIL).assertCountEquals(4)
        rule.onNodeWithText("6 files").assertIsDisplayed()
    }

    @Test
    fun onePicture() {
        setPage(ShareShown(null, listOf("photo.jpg"), listOf(thumb())))
        rule.onAllNodesWithTag(ShareTags.THUMBNAIL).assertCountEquals(1)
        rule.onAllNodesWithTag(ShareTags.FILE_COUNT).assertCountEquals(0)
        rule.onAllNodesWithTag(ShareTags.FILE_NAME).assertCountEquals(0)
        rule.onAllNodesWithText("photo.jpg").assertCountEquals(0)
    }

    @Test
    fun shortTextInBody() {
        setPage(ShareShown("short", emptyList(), emptyList()))
        val layout = rule.onNodeWithTag(ShareTags.TEXT).layout()
        assertEquals(look.body.fontSize, layout.layoutInput.style.fontSize)
        assertEquals(look.muted, layout.layoutInput.style.color)
    }

    @Test
    fun longTextSmallAndAtMostFourLines() {
        val long = (1..80).joinToString(" ") { "word$it" }
        assertTrue(long.length >= 200)
        setPage(ShareShown(long, emptyList(), emptyList()))
        val layout = rule.onNodeWithTag(ShareTags.TEXT).layout()
        assertEquals(look.small.fontSize, layout.layoutInput.style.fontSize)
        assertEquals(4, layout.lineCount)
        assertTrue(layout.hasVisualOverflow)
    }

    @Test
    fun textUnderTheFiles() {
        setPage(ShareShown("caption", listOf("a.txt"), emptyList()))
        val name = rule.onNodeWithText("a.txt").fetchSemanticsNode().boundsInRoot
        val text = rule.onNodeWithText("caption").fetchSemanticsNode().boundsInRoot
        assertTrue(text.top >= name.bottom)
    }
}
