package com.prudnikweb.hypernova.ui.components

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.prudnikweb.hypernova.ui.chat.LinkHandler
import com.prudnikweb.hypernova.ui.chat.Markdown
import com.prudnikweb.hypernova.ui.screens.AppSpy
import com.prudnikweb.hypernova.ui.screens.Harness
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A picture's path in Claude's and the owner's messages opens the viewer (owner, 2026-11-09), through the app's one link
 * handler (LinkAsk.kt). Which text is a path is the chat part's own (data/reply, its tests in `:desktop`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PictureLinkedTextTest {
    @get:Rule val rule = createComposeRule()

    @Test fun aTapOpensTheViewerAndTheWebStillAsks() {
        val spy = AppSpy()
        val handler = LinkHandler(spy.opener)
        handler.openUri("/home/me/a.png")
        handler.openUri("~/b.png")
        assertEquals(listOf("file:/home/me/a.png", "file:~/b.png"), spy.opened)
        handler.openUri("https://a.org/c.png")
        assertEquals("https://a.org/c.png", handler.asking)
        assertEquals(2, spy.opened.size)
    }

    @Test fun aPictureOnALineOfItsOwnIsACodeBlockWhosePathOpens() {
        val spy = AppSpy()
        val path = "/home/me/.claude/jobs/x/tmp/shot.png"
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalUriHandler provides LinkHandler(spy.opener)) { Markdown("The screenshot is here.\n\n$path") }
            }
        }
        rule.onNodeWithText(path, useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(listOf("file:$path"), spy.opened)
    }
}
