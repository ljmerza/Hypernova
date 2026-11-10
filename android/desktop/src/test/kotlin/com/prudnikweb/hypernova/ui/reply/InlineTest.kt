package com.prudnikweb.hypernova.ui.reply

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InlineTest {
    private val look = testLook()
    private val rec = Recorder()
    private val calls = rec.calls()

    private fun inline(src: String, links: Boolean = true) = replyInline(src, look, calls, links)

    private fun AnnotatedString.styleOn(shown: String) =
        spanStyles.filter { substring(it.start, it.end).contains(shown) }.map { it.item }

    @Test
    fun `bold is drawn bold in ink without its stars`() {
        val s = inline("a **b** c")
        assertEquals("a b c", s.text)
        val bold = s.spanStyles.single()
        assertEquals("b", s.substring(bold.start, bold.end))
        assertEquals(FontWeight.Bold, bold.item.fontWeight)
        assertEquals(700, bold.item.fontWeight!!.weight)
        assertEquals(Paint.ink, bold.item.color)
    }

    @Test
    fun `bold that never closes is ordinary text with its links still found`() {
        val s = inline("a **b https://a.org/x")
        assertEquals("a **b https://a.org/x", s.text)
        assertTrue(s.spanStyles.none { it.item.fontWeight == FontWeight.Bold })
        assertEquals(listOf("https://a.org/x" to "https://a.org/x"), s.links())
    }

    @Test
    fun `inline code is drawn in accent without its backticks`() {
        val s = inline("Found it: `split` drops")
        assertEquals("Found it: split drops", s.text)
        assertEquals(Paint.accent, s.styleOn("split").single().color)
        assertEquals(null, s.styleOn("split").single().background.takeIf { it.alpha > 0f })
    }

    @Test
    fun `a backtick that never closes is ordinary text`() {
        val s = inline("a `b c")
        assertEquals("a `b c", s.text)
        assertTrue(s.spanStyles.isEmpty())
    }

    @Test
    fun `bold with code in it keeps both`() {
        val s = inline("**run `make` now**")
        assertEquals("run make now", s.text)
        assertTrue(s.styleOn("make").any { it.color == Paint.accent })
        assertTrue(s.styleOn("make").any { it.fontWeight == FontWeight.Bold })
    }

    @Test
    fun `a picture's path in backticks with a space in it is one link`() {
        val s = inline("see `/home/me/My Shots/a b.png` here")
        assertEquals(listOf("/home/me/My Shots/a b.png" to "/home/me/My Shots/a b.png"), s.links())
    }

    @Test
    fun `an address inside code is a link`() {
        val s = inline("open `http://localhost:5173` now")
        assertEquals(listOf("http://localhost:5173" to "http://localhost:5173"), s.links())
    }

    @Test
    fun `a markdown link shows its label and links its url`() {
        val s = inline("Read [the docs](https://a.org/docs) first.")
        assertEquals("Read the docs first.", s.text)
        assertEquals(listOf("https://a.org/docs" to "the docs"), s.links())
    }

    @Test
    fun `a markdown link to a picture's path links the path`() {
        val s = inline("[the shot](/home/me/a.png)")
        assertEquals("the shot", s.text)
        assertEquals(listOf("/home/me/a.png" to "the shot"), s.links())
    }

    @Test
    fun `a markdown link to another scheme is only its label`() {
        val s = inline("[mail me](mailto:a@b.c) and [x](ftp://a.org)")
        assertEquals("mail me and x", s.text)
        assertEquals(emptyList(), s.links())
    }

    @Test
    fun `the javascript example draws exactly with one link`() {
        val s = inline("Read [the docs](https://a.org/docs), not [this](javascript:alert(1)).")
        assertEquals("Read the docs, not this).", s.text)
        assertEquals(listOf("https://a.org/docs" to "the docs"), s.links())
    }

    @Test
    fun `bare addresses and pictures' paths are links in ordinary text and in bold`() {
        val s = inline("At https://github.com/x, saved /tmp/a.png. **See www.example.com/p and ~/b.gif**")
        assertEquals(
            listOf(
                "https://github.com/x" to "https://github.com/x",
                "/tmp/a.png" to "/tmp/a.png",
                "www.example.com/p" to "www.example.com/p",
                "~/b.gif" to "~/b.gif",
            ),
            s.links(),
        )
    }

    @Test
    fun `links are drawn in the link colour and underlined`() {
        val s = inline("go https://a.org now")
        val r = s.getLinkAnnotations(0, s.length).single()
        val style = (r.item as androidx.compose.ui.text.LinkAnnotation.Url).styles!!.style!!
        assertEquals(Paint.link, style.color)
        assertEquals(TextDecoration.Underline, style.textDecoration)
    }

    @Test
    fun `the app's own ports and file addresses are never links`() {
        val s = inline("http://localhost:47322/qa and file:///home/me/a.png and [x](http://127.0.0.1:47321)")
        assertEquals(emptyList(), s.links())
        assertEquals("http://localhost:47322/qa and file:///home/me/a.png and x", s.text)
    }

    @Test
    fun `with links off nothing is a link anywhere`() {
        val s = inline("https://a.org `/a/b.png` [d](https://a.org/d) /c/d.png `http://localhost:3000`", links = false)
        assertEquals(emptyList(), s.links())
        assertEquals("https://a.org /a/b.png d /c/d.png http://localhost:3000", s.text)
    }

    @Test
    fun `nothing else is a mark`() {
        val s = inline("a *b* _c_ ~~d~~ x # y <b>z</b>")
        assertEquals("a *b* _c_ ~~d~~ x # y <b>z</b>", s.text)
        assertTrue(s.spanStyles.isEmpty())
    }

    @Test
    fun `the owner's text links an address, a home path and a mention with spaces`() {
        val t = "**look** at `https://a.org/x` and ~/shots/a.png and @\"/home/me/My Shots/a b.png\" please"
        val s = ownerText(t, look, calls)
        assertEquals(t, s.text)
        assertEquals(
            listOf(
                "https://a.org/x" to "https://a.org/x",
                "~/shots/a.png" to "~/shots/a.png",
                "/home/me/My Shots/a b.png" to "/home/me/My Shots/a b.png",
            ),
            s.links(),
        )
        assertTrue(s.spanStyles.isEmpty())
    }

    @Test
    fun `the owner's plain words have no links`() {
        assertEquals(emptyList(), ownerText("just some words, and/or more", look, calls).links())
    }

    @Test
    fun `tapping a path opens the viewer and an address opens the link, once each`() {
        val r = Recorder()
        val s = replyInline("see /tmp/a.png and https://a.org/x", look, r.calls())
        s.tap("/tmp/a.png")
        assertEquals(listOf("/tmp/a.png"), r.files)
        assertEquals(emptyList(), r.opened)
        s.tap("https://a.org/x")
        assertEquals(listOf("https://a.org/x"), r.opened)
        assertEquals(listOf("/tmp/a.png"), r.files)
    }

    @Test
    fun `a bare www address keeps its text as the url`() {
        assertEquals(listOf("www.example.com/path" to "www.example.com/path"), inline("Try www.example.com/path!").links())
    }
}
