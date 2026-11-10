package com.prudnikweb.hypernova.ui.components

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import com.prudnikweb.hypernova.ui.chat.LinkHandler
import com.prudnikweb.hypernova.ui.chat.Markdown
import com.prudnikweb.hypernova.ui.chat.linked
import com.prudnikweb.hypernova.ui.chat.markdownLite
import com.prudnikweb.hypernova.ui.screens.AppSpy
import com.prudnikweb.hypernova.ui.screens.Harness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A picture's path in Claude's and the owner's messages opens the viewer (owner, 2026-11-09; Links.kt, LinkAsk.kt). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PictureLinkedTextTest {
    @get:Rule val rule = createComposeRule()

    private fun links(s: AnnotatedString) = s.getLinkAnnotations(0, s.length).map { (it.item as LinkAnnotation.Url).url to s.text.substring(it.start, it.end) }

    @Test fun eachFormOfAPicturesPathIsALink() {
        // Plain text, in a reply and in the owner's own message.
        assertEquals(listOf("/home/me/.claude/jobs/x/tmp/a.png" to "/home/me/.claude/jobs/x/tmp/a.png"), links(markdownLite("Saved to /home/me/.claude/jobs/x/tmp/a.png.")))
        assertEquals(listOf("~/shots/b.JPG" to "~/shots/b.JPG"), links(linked("what's in ~/shots/b.JPG?")))
        // In backticks, a space and all.
        assertEquals(listOf("/tmp/a.gif" to "/tmp/a.gif"), links(markdownLite("look at `/tmp/a.gif`")))
        assertEquals(listOf("/home/me/My Shots/c.webp" to "/home/me/My Shots/c.webp"), links(markdownLite("`/home/me/My Shots/c.webp`")))
        // An @"…" mention.
        assertEquals(listOf("/home/me/My Shots/d.jpeg" to "/home/me/My Shots/d.jpeg"), links(linked("@\"/home/me/My Shots/d.jpeg\" what is this?")))
        // A Markdown link whose target is a path: its words.
        assertEquals(listOf("/srv/out/e.png" to "the render"), links(markdownLite("Here's [the render](/srv/out/e.png).")))
        assertEquals(listOf("~/e.png" to "it"), links(markdownLite("[it](~/e.png)")))
    }

    @Test fun anAddressStaysAnAddressAndAPathInsideAWordIsText() {
        assertEquals(listOf("https://a.org/img/a.png" to "https://a.org/img/a.png"), links(markdownLite("https://a.org/img/a.png")))
        assertTrue(links(markdownLite("src/assets/logo.png and \$HOME/a.png and foo/home/a.png")).isEmpty())
        assertTrue(links(markdownLite("[x](file:///home/me/a.png)")).isEmpty())
        assertTrue(links(markdownLite("/home/me/notes.txt")).isEmpty())
        // An agent's card has no links at all.
        assertTrue(links(markdownLite("/home/me/a.png", links = false)).isEmpty())
    }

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
