package com.prudnikweb.hypernova.data.reply

import com.prudnikweb.hypernova.data.reply.LinkRules.Target
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LinkRulesTest {
    private fun found(text: String) = LinkRules.find(text).map { it.url }
    private fun covered(text: String, list: List<LinkRules.Found>) = list.map { text.substring(it.range) }

    @Test
    fun `an address in a sentence is found without the comma after it`() {
        val t = "The repo now exists at https://github.com/secondlife/webcorelib, with a worktree."
        val f = LinkRules.find(t)
        assertEquals(listOf("https://github.com/secondlife/webcorelib"), f.map { it.url })
        assertEquals(listOf("https://github.com/secondlife/webcorelib"), covered(t, f))
    }

    @Test
    fun `a query and fragment are kept and the full stop dropped`() {
        assertEquals(listOf("http://a.org/x?y=1&z=2#top"), found("see http://a.org/x?y=1&z=2#top."))
    }

    @Test
    fun `two addresses are both found`() {
        assertEquals(listOf("https://a.org", "https://b.org/c"), found("https://a.org and https://b.org/c;"))
    }

    @Test
    fun `a www address is found without the exclamation mark`() {
        assertEquals(listOf("www.example.com/path"), found("Try www.example.com/path!"))
    }

    @Test
    fun `addresses after an at sign, a bare scheme and a lone www are not found`() {
        assertEquals(emptyList(), found("me@www.example.com"))
        assertEquals(emptyList(), found("look at https:// soon"))
        assertEquals(emptyList(), found("www. alone"))
        assertEquals(emptyList(), found("no addresses here at all"))
    }

    @Test
    fun `trim takes off what prose put after an address`() {
        assertEquals("https://a.org/x", LinkRules.trim("https://a.org/x.,);:"))
        assertEquals("https://en.wikipedia.org/wiki/Foo_(bar)", LinkRules.trim("https://en.wikipedia.org/wiki/Foo_(bar)"))
    }

    @Test
    fun `addresses are found without the brackets, stars and quotes round them`() {
        assertEquals(listOf("https://a.org/x"), found("(see https://a.org/x)"))
        assertEquals(listOf("https://en.wikipedia.org/wiki/Foo_(bar)"), found("(https://en.wikipedia.org/wiki/Foo_(bar))."))
        assertEquals(listOf("https://a.org/x"), found("**https://a.org/x**"))
        assertEquals(listOf("https://a.org/x"), found("\"https://a.org/x\""))
        assertEquals(listOf("https://a.org/x"), found("[https://a.org/x]"))
    }

    @Test
    fun `a markdown link gives its label, url and end`() {
        val s = "Read [the docs](https://a.org/docs) first."
        val m = assertNotNull(LinkRules.markdownLink(s, 5))
        assertEquals("the docs", m.label)
        assertEquals("https://a.org/docs", m.url)
        assertEquals(" first.", s.substring(m.end))
    }

    @Test
    fun `malformed markdown links and positions off a bracket are null`() {
        assertNull(LinkRules.markdownLink("[not a link] (x)", 0))
        assertNull(LinkRules.markdownLink("[a](b c)", 0))
        assertNull(LinkRules.markdownLink("Read [the docs](https://a.org/docs)", 0))
        assertNull(LinkRules.markdownLink("[](x)", 0))
    }

    @Test
    fun `a markdown link's url stops at the first closing bracket`() {
        val s = "[this](javascript:alert(1))"
        val m = assertNotNull(LinkRules.markdownLink(s, 0))
        assertEquals("this", m.label)
        assertEquals("javascript:alert(1", m.url)
        assertEquals(")", s.substring(m.end))
    }

    @Test
    fun `pictures' paths are recognised`() {
        for (p in listOf("/home/me/a.png", "~/shots/b.JPG", "/a/b.jpeg", "/a/b.gif", "/a/b.webp", "/a/b.PnG", "/home/me/My Shots/a b.png")) {
            assertEquals(p, LinkRules.picturePath(p), p)
        }
    }

    @Test
    fun `things that are not pictures' paths are not`() {
        for (p in listOf("/home/me/a.txt", "a.png", "shots/a.png", "//host/a.png", "/home/me/.png", "https://a.org/a.png",
            "~user/a.png", "/a/b.png.txt", "/a/b.pngx", "file:///a.png", "~/", "/", "/a/b\nc.png", "/a/\nb.png")) {
            assertNull(LinkRules.picturePath(p), p)
        }
    }

    @Test
    fun `a mention with spaces gives the path between the quotes`() {
        val t = "@\"/home/me/My Shots/a b.png\" what is this?"
        val f = LinkRules.pictures(t)
        assertEquals(listOf("/home/me/My Shots/a b.png"), f.map { it.url })
        assertEquals(listOf("/home/me/My Shots/a b.png"), covered(t, f))
        assertEquals(emptyList(), LinkRules.pictures("@\"/x/notes.txt\""))
    }

    @Test
    fun `bare pictures' paths are found in prose`() {
        assertEquals(listOf("/home/me/.claude/jobs/x/tmp/shot.png"), LinkRules.pictures("Saved to /home/me/.claude/jobs/x/tmp/shot.png.").map { it.url })
        assertEquals(listOf("~/shots/a.webp"), LinkRules.pictures("(see ~/shots/a.webp)").map { it.url })
        assertEquals(listOf("/tmp/a.gif"), LinkRules.pictures("`/tmp/a.gif`").map { it.url })
        val both = "/a/b.png and /c/d.JPG, both"
        val f = LinkRules.pictures(both)
        assertEquals(listOf("/a/b.png", "/c/d.JPG"), f.map { it.url })
        assertEquals(listOf("/a/b.png", "/c/d.JPG"), covered(both, f))
    }

    @Test
    fun `no picture is found in addresses, relative paths or glued words`() {
        for (t in listOf("https://a.org/img/a.png", "www.a.org/a.png", "file:///home/me/a.png", "foo/home/a.png", "x~/a.png",
            "\$HOME/a.png", "me@/a.png", "src/assets/logo.png", "logo.png", "/a/b.png.txt")) {
            assertEquals(emptyList(), LinkRules.pictures(t), t)
        }
    }

    @Test
    fun `findAll gives the address then the path, and an address wins over a path in it`() {
        val t = "https://a.org/x.png and /a/b.png"
        assertEquals(listOf("https://a.org/x.png", "/a/b.png"), LinkRules.findAll(t).map { it.url })
        assertEquals(listOf("https://a.org/img/a.png"), LinkRules.findAll("https://a.org/img/a.png").map { it.url })
    }

    @Test
    fun `web targets keep their case and www is given https`() {
        assertEquals(Target.Web("https://github.com/x"), LinkRules.target("https://github.com/x"))
        assertEquals(Target.Web("http://a.org"), LinkRules.target("http://a.org"))
        assertEquals(Target.Web("HTTPS://A.ORG"), LinkRules.target("HTTPS://A.ORG"))
        assertEquals(Target.Web("https://www.example.com"), LinkRules.target("www.example.com"))
        assertEquals(Target.Web("https://github.com@evil.example/login?x=1"), LinkRules.target("https://github.com@evil.example/login?x=1"))
    }

    @Test
    fun `other schemes and broken addresses go nowhere`() {
        for (t in listOf("intent://x#Intent;end", "file:///etc/passwd", "javascript:alert(1)", "content://media/1", "ftp://a.org",
            "mailto:a@b.c", "a.org", "https://", "https://a.org:99999/", "https://:80/", "http://[]:80/", "http://a.org:/", "http://[::1")) {
            assertEquals(Target.Never, LinkRules.target(t), t)
        }
    }

    @Test
    fun `development servers on the server are local with their ports`() {
        assertEquals(Target.Local(5173), LinkRules.target("http://localhost:5173/"))
        assertEquals(Target.Local(3000), LinkRules.target("http://127.0.0.1:3000/app"))
        assertEquals(Target.Local(8080), LinkRules.target("http://0.0.0.0:8080"))
        assertEquals(Target.Local(5173), LinkRules.target("http://[::1]:5173/"))
        assertEquals(Target.Local(80), LinkRules.target("http://localhost/"))
        assertEquals(Target.Local(443), LinkRules.target("https://LOCALHOST"))
    }

    @Test
    fun `the app's own ports go nowhere`() {
        assertEquals(Target.Never, LinkRules.target("http://localhost:47322/qa"))
        assertEquals(Target.Never, LinkRules.target("http://localhost:47321"))
        assertEquals(Target.Never, LinkRules.target("http://127.0.0.1:47323/"))
    }

    @Test
    fun `parts split an address so a lookalike shows`() {
        assertEquals(LinkRules.Parts("https://", "github.com@", "evil.example", "/login?x=1"), LinkRules.parts("https://github.com@evil.example/login?x=1"))
        assertEquals(LinkRules.Parts("http://", "", "a.org:8080", ""), LinkRules.parts("http://a.org:8080"))
        assertNull(LinkRules.parts("javascript:alert(1)"))
        assertNull(LinkRules.parts("www.a.org"))
    }
}
