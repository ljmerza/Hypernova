package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A picture's path in the chat (data/Links.kt, owner 2026-11-09): which paths are found, and which aren't. */
class PictureLinksTest {
    private fun paths(text: String) = Links.pictures(text).map { it.url }

    @Test fun aPictureIsAnAbsoluteOrHomePathEndingInAPictureName() {
        for (p in listOf("/home/me/a.png", "~/shots/b.JPG", "/a/b.jpeg", "/a/b.gif", "/a/b.webp", "/a/b.PnG", "/home/me/My Shots/a b.png")) {
            assertEquals(p, p, Links.picturePath(p))
        }
        for (p in listOf("/home/me/a.txt", "a.png", "shots/a.png", "//host/a.png", "/home/me/.png", "https://a.org/a.png", "~user/a.png", "/a/b.png.txt", "/a/b.pngx", "file:///a.png", "~/", "/", "/a/b\n.png")) {
            assertNull(p, Links.picturePath(p))
        }
    }

    @Test fun bareInProseInBackticksAndMentions() {
        val t = "Saved to /home/me/.claude/jobs/x/tmp/shot.png."
        val f = Links.pictures(t)
        assertEquals(listOf("/home/me/.claude/jobs/x/tmp/shot.png"), f.map { it.url })
        assertEquals("/home/me/.claude/jobs/x/tmp/shot.png", t.substring(f[0].range))
        assertEquals(listOf("~/shots/a.webp"), paths("(see ~/shots/a.webp)"))
        assertEquals(listOf("/tmp/a.gif"), paths("`/tmp/a.gif`"))
        assertEquals(listOf("/a/b.png", "/c/d.JPG"), paths("/a/b.png and /c/d.JPG, both"))
        // A mention may hold spaces: the path between its quotes.
        val m = "@\"/home/me/My Shots/a b.png\" what is this?"
        val found = Links.pictures(m)
        assertEquals(listOf("/home/me/My Shots/a b.png"), found.map { it.url })
        assertEquals("/home/me/My Shots/a b.png", m.substring(found[0].range))
        assertTrue(paths("@\"/x/notes.txt\"").isEmpty())
    }

    @Test fun notAnAddressAndNotInsideAWord() {
        assertTrue(paths("https://a.org/img/a.png").isEmpty())
        assertTrue(paths("www.a.org/a.png").isEmpty())
        assertTrue(paths("file:///home/me/a.png").isEmpty())
        for (t in listOf("foo/home/a.png", "x~/a.png", "\$HOME/a.png", "me@/a.png", "src/assets/logo.png", "logo.png", "/a/b.png.txt")) {
            assertTrue(t, paths(t).isEmpty())
        }
        // Both kinds in one line: each once, in order.
        assertEquals(listOf("https://a.org/x.png", "/a/b.png"), Links.findAll("https://a.org/x.png and /a/b.png").map { it.url })
    }
}
