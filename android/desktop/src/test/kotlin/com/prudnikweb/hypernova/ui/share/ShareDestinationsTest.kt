package com.prudnikweb.hypernova.ui.share

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
import com.prudnikweb.hypernova.ui.share.ShareUiFixtures.noChoices
import com.prudnikweb.hypernova.ui.share.ShareUiFixtures.project
import com.prudnikweb.hypernova.ui.share.ShareUiFixtures.session
import com.prudnikweb.hypernova.ui.share.ShareUiFixtures.someChoices
import com.prudnikweb.hypernova.ui.share.ShareUiFixtures.words
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShareDestinationsTest {
    @get:Rule
    val rule = createComposeRule()

    private val events = mutableListOf<String>()

    private fun show(choices: ShareChoices, width: Int = 400) = rule.setContent {
        Box(Modifier.size(width.dp, 740.dp)) {
            ShareDestinations(
                look = look, words = words, choices = choices,
                onSession = { events += "session:$it" }, onProject = { events += "project:$it" },
                sessionBadge = { BasicText("badge ${it.id}", Modifier.testTag("badge:${it.id}")) },
                bottom = 0.dp,
            )
        }
    }

    private fun top(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top

    @Test
    fun rowsInOrder() {
        show(someChoices)
        val order = listOf(
            ShareTags.NEW_SESSION, ShareTags.RECENT_HEADING, ShareTags.session("s1"), ShareTags.session("s2"),
            ShareTags.PROJECTS_HEADING, ShareTags.project("/p/app"), ShareTags.project("/p/web"),
        )
        val tops = order.map { top(it) }
        assertEquals(tops.sorted(), tops)
        assertEquals(tops.size, tops.toSet().size)
        rule.onAllNodesWithTag(ShareTags.NO_SESSIONS).assertCountEquals(0)
    }

    @Test
    fun rowContents() {
        show(someChoices)
        rule.onNodeWithText("New session").assertIsDisplayed()
        rule.onNodeWithText("Start fresh with this").assertIsDisplayed()
        rule.onNodeWithText("Recent").assertIsDisplayed()
        rule.onNodeWithText("Fix the parser").assertIsDisplayed()
        rule.onNodeWithText("proj-s1").assertIsDisplayed()
        rule.onNodeWithText("Projects").assertIsDisplayed()
        rule.onNodeWithText("1 session").assertIsDisplayed()
        rule.onNodeWithText("4 sessions").assertIsDisplayed()
        rule.onAllNodesWithTag(ShareTags.PLUS_GLYPH, useUnmergedTree = true).assertCountEquals(1)
        rule.onAllNodesWithTag(ShareTags.FOLDER_GLYPH, useUnmergedTree = true).assertCountEquals(2)
    }

    @Test
    fun everyTap() {
        show(someChoices)
        rule.onNodeWithText("New session").assert(isButton).performClick()
        rule.onNodeWithText("Fix the parser").assert(isButton).performClick()
        rule.onNodeWithText("Write docs").performClick()
        rule.onNodeWithText("app").assert(isButton).performClick()
        rule.onNodeWithText("web").performClick()
        assertEquals(listOf("project:null", "session:s1", "session:s2", "project:/p/app", "project:/p/web"), events)
    }

    @Test
    fun headingsAreNotButtons() {
        show(someChoices)
        rule.onNodeWithText("Recent").assert(!isButton)
    }

    @Test
    fun badgeForEachSession() {
        show(someChoices)
        rule.onNodeWithTag("badge:s1", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("badge:s2", useUnmergedTree = true).assertIsDisplayed()
        val row = rule.onNodeWithTag(ShareTags.session("s1")).fetchSemanticsNode().boundsInRoot
        val badge = rule.onNodeWithTag("badge:s1", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(badge.right <= row.right && badge.left > row.center.x, "badge at the row's end")
    }

    @Test
    fun onlySessions() {
        show(ShareChoices(listOf(session("x")), emptyList()))
        rule.onNodeWithText("Recent").assertIsDisplayed()
        rule.onAllNodesWithText("Projects").assertCountEquals(0)
        rule.onAllNodesWithTag(ShareTags.NO_SESSIONS).assertCountEquals(0)
    }

    @Test
    fun onlyProjects() {
        show(ShareChoices(emptyList(), listOf(project("/a", "alpha", 0))))
        rule.onAllNodesWithText("Recent").assertCountEquals(0)
        rule.onNodeWithText("Projects").assertIsDisplayed()
        rule.onNodeWithText("0 sessions").assertIsDisplayed()
        rule.onAllNodesWithTag(ShareTags.NO_SESSIONS).assertCountEquals(0)
    }

    @Test
    fun neither() {
        show(noChoices)
        rule.onNodeWithText("New session").assertIsDisplayed()
        rule.onNodeWithText("No sessions yet").assertIsDisplayed()
        rule.onAllNodesWithText("Recent").assertCountEquals(0)
        rule.onAllNodesWithText("Projects").assertCountEquals(0)
        val layout = rule.onNodeWithTag(ShareTags.NO_SESSIONS).layout()
        assertEquals(look.dim, layout.layoutInput.style.color)
        assertEquals(look.small.fontSize, layout.layoutInput.style.fontSize)
    }

    @Test
    fun rowsAtLeastTouchSizeAndEightApart() {
        show(someChoices)
        val d = rule.density.density
        val a = rule.onNodeWithTag(ShareTags.session("s1")).fetchSemanticsNode().boundsInRoot
        val b = rule.onNodeWithTag(ShareTags.session("s2")).fetchSemanticsNode().boundsInRoot
        assertTrue(a.height >= 48f * d - 0.5f)
        assertEquals(8f * d, b.top - a.bottom, 0.5f)
        val project = rule.onNodeWithTag(ShareTags.project("/p/app")).fetchSemanticsNode().boundsInRoot
        assertTrue(project.height >= 48f * d - 0.5f)
    }

    @Test
    fun longNamesWrap() {
        val longName = "A very long session name that keeps going and going well past the width of a narrow screen"
        val longProject = "an-equally-long-project-folder-name-without-any-spaces-at-all-to-break-on"
        show(
            ShareChoices(
                listOf(session("short", "Short"), session("long", longName, longProject)),
                listOf(project("/p/long", longProject, 2)),
            ),
            width = 220,
        )
        val short = rule.onNodeWithTag(ShareTags.session("short")).fetchSemanticsNode().boundsInRoot
        val long = rule.onNodeWithTag(ShareTags.session("long")).fetchSemanticsNode().boundsInRoot
        assertTrue(long.height > short.height, "a long name makes its row taller")

        val nameLayout = rule.onNodeWithText(longName, useUnmergedTree = true).layout()
        assertTrue(nameLayout.lineCount > 1)
        assertTrue(!nameLayout.hasVisualOverflow, "nothing cut off")
        val projectLayout = rule.onAllNodesWithText(longProject, useUnmergedTree = true)[0].layout()
        assertTrue(projectLayout.lineCount > 1)
        assertTrue(!projectLayout.hasVisualOverflow)
    }

    @Test
    fun endsWithRoomAtTheBottom() {
        rule.setContent {
            Box(Modifier.size(400.dp, 2000.dp)) {
                ShareDestinations(look, words, noChoices, {}, {}, {}, bottom = 30.dp)
            }
        }
        val d = rule.density.density
        val list = rule.onNodeWithTag(ShareTags.DESTINATIONS).fetchSemanticsNode().boundsInRoot
        val last = rule.onNodeWithTag(ShareTags.NO_SESSIONS).fetchSemanticsNode().boundsInRoot
        // The list wraps its content: its bottom is the last row's plus bottom + 96dp.
        assertEquals(126f * d, list.bottom - last.bottom, 0.5f)
    }
}
