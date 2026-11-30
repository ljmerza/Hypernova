package com.prudnikweb.hypernova.data.reply

import com.prudnikweb.hypernova.data.reply.ReplyBlock.Bullet
import com.prudnikweb.hypernova.data.reply.ReplyBlock.Code
import com.prudnikweb.hypernova.data.reply.ReplyBlock.Heading
import com.prudnikweb.hypernova.data.reply.ReplyBlock.Mermaid
import com.prudnikweb.hypernova.data.reply.ReplyBlock.Para
import com.prudnikweb.hypernova.data.reply.ReplyBlock.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BlocksTest {
    @Test
    fun `a paragraph, a closed mermaid block and a paragraph come in order`() {
        val b = parseBlocks("Here:\n```mermaid\ngraph TD\n  A-->B\n```\nDone.")
        assertEquals(listOf(Para("Here:"), Mermaid("graph TD\n  A-->B"), Para("Done.")), b)
    }

    @Test
    fun `a fence's language is its first word lower-cased`() {
        assertEquals("mermaid", fenceLanguage("```Mermaid"))
        assertEquals("mermaid", fenceLanguage("```MERMAID title=x"))
        assertEquals("mermaid", fenceLanguage("  ````mermaid"))
        assertEquals("mermaid", fenceLanguage("``` mermaid"))
        assertEquals("mermaidjs", fenceLanguage("```mermaidjs"))
        assertNull(fenceLanguage("```"))
        assertEquals(listOf(Mermaid("a")), parseBlocks("```MERMAID title=x\na\n```"))
    }

    @Test
    fun `four indented backticks open and close a fence`() {
        assertEquals(listOf(Mermaid("graph")), parseBlocks("  ````mermaid\ngraph\n  ````"))
        assertEquals(listOf(Code("x"), Para("after")), parseBlocks("````\nx\n````\nafter"))
    }

    @Test
    fun `mermaidjs, no language and kotlin stay code`() {
        assertEquals(listOf(Code("a")), parseBlocks("```mermaidjs\na\n```"))
        assertEquals(listOf(Code("a")), parseBlocks("```\na\n```"))
        assertEquals(listOf(Code("val a = 1")), parseBlocks("```kotlin\nval a = 1\n```"))
    }

    @Test
    fun `a mermaid block whose closing fence hasn't arrived stays code`() {
        assertEquals(listOf(Code("graph TD")), parseBlocks("```mermaid\ngraph TD", streaming = true))
        assertEquals(listOf(Code("graph TD")), parseBlocks("```mermaid\ngraph TD"))
        assertEquals(listOf(Code("graph TD\n``")), parseBlocks("```mermaid\ngraph TD\n``"))
    }

    @Test
    fun `an empty mermaid block is empty code`() {
        assertEquals(listOf(Code("")), parseBlocks("```mermaid\n```"))
        assertEquals(listOf(Code("")), parseBlocks("```mermaid\n   \n```"))
    }

    @Test
    fun `a fence's contents never become a table, heading or list`() {
        val src = "```\n| a | b |\n|---|---|\n| 1 | 2 |\n# not\n- item\n1. one\n---\n```"
        assertEquals(listOf(Code("| a | b |\n|---|---|\n| 1 | 2 |\n# not\n- item\n1. one\n---")), parseBlocks(src))
    }

    @Test
    fun `a code block loses trailing whitespace and keeps its indentation`() {
        assertEquals(listOf(Code("  if (x) {\n    y()\n  }")), parseBlocks("```js\n  if (x) {\n    y()\n  }   \n\n\n```"))
    }

    @Test
    fun `headings of each level and a word glued to its hash`() {
        assertEquals(
            listOf(Heading("One", 1), Heading("Two", 2), Heading("Three", 3), Heading("done", 1)),
            parseBlocks("# One\n## Two\n### Three\n#done"),
        )
    }

    @Test
    fun `list items of every kind with their marks`() {
        assertEquals(
            listOf(Bullet("a", "•", 0), Bullet("b", "•", 0), Bullet("c", "•", 0), Bullet("d", "3.", 0), Bullet("e", "4.", 0)),
            parseBlocks("- a\n* b\n+ c\n3. d\n4) e"),
        )
    }

    @Test
    fun `indents of zero, two and four spaces`() {
        assertEquals(
            listOf(Bullet("a", "•", 0), Bullet("b", "•", 1), Bullet("c", "12.", 2)),
            parseBlocks("- a\n  - b\n    12. c"),
        )
    }

    @Test
    fun `rules of dashes, stars and underscores`() {
        assertEquals(listOf(Rule, Rule, Rule, Rule), parseBlocks("- - -\n***\n___\n---"))
        assertTrue(isHorizontalBar("- - -"))
        assertTrue(isHorizontalBar("  ***  "))
        assertTrue(isHorizontalBar("___"))
        assertTrue(isHorizontalBar("-\t-\t-"))
        assertTrue(!isHorizontalBar("--"))
        assertTrue(!isHorizontalBar("-*-"))
        assertTrue(!isHorizontalBar("- a"))
    }

    @Test
    fun `a blank line ends a paragraph and line breaks are kept`() {
        assertEquals(listOf(Para("one\ntwo"), Para("three")), parseBlocks("one\ntwo\n\nthree"))
    }

    @Test
    fun `windows and old mac line ends are read`() {
        assertEquals(listOf(Para("a\nb"), Para("c")), parseBlocks("a\r\nb\r\n\r\nc"))
        assertEquals(listOf(Heading("h", 1), Para("c")), parseBlocks("# h\rc"))
    }

    @Test
    fun `a paragraph of paths alone becomes code that copies whole`() {
        assertEquals(listOf(Code("/home/me/a.md\n/home/me/b.png", paths = true)), parseBlocks("/home/me/a.md\n`/home/me/b.png`"))
        assertEquals(listOf(Para("see /home/me/a.md")), parseBlocks("see /home/me/a.md"))
    }

    @Test
    fun `paths alone, each example`() {
        assertEquals("/home/me/.claude/plans/a.md", pathsAlone("/home/me/.claude/plans/a.md"))
        assertEquals("/home/me/a.md", pathsAlone("`/home/me/a.md`"))
        assertEquals("~/plans/a.md", pathsAlone("~/plans/a.md"))
        assertEquals("/srv/app/", pathsAlone("/srv/app/"))
        assertEquals("/a/b\n~/c", pathsAlone("  /a/b\n ~/c  "))
        for (t in listOf("/compact", "and/or", "see /home/me/a.md", "/home/me/a.md is the handoff", "/home/me/a.md\nsome words",
            "https://example.com/a/b", "/home/my files/a.md", "", "~", "~/")) {
            assertNull(pathsAlone(t), t)
        }
    }

    @Test
    fun `a table right after a sentence`() {
        val b = parseBlocks("Here it is:\n| a | b |\n|---|---|\n| 1 | 2 |")
        assertEquals(Para("Here it is:"), b[0])
        val t = assertIs<ReplyBlock.Table>(b[1]).table
        assertEquals(listOf("a", "b"), t.header)
        assertEquals(listOf(listOf("1", "2")), t.rows)
        assertEquals(2, b.size)
    }

    @Test
    fun `a table inside a fence stays code`() {
        assertEquals(listOf(Code("| a | b |\n|---|---|")), parseBlocks("```\n| a | b |\n|---|---|\n```"))
    }

    @Test
    fun `a header cell starting with a hash or dash is not a heading or list`() {
        val b = parseBlocks("# | b\n---|---\n1 | 2")
        assertIs<ReplyBlock.Table>(b.single())
    }

    @Test
    fun `a table only just begun draws nothing while streaming`() {
        assertEquals(listOf(Para("Text")), parseBlocks("Text\n|", streaming = true))
    }

    @Test
    fun `readReply reads the same blocks`() {
        assertEquals(parseBlocks("# a\n- b"), readReply("# a\n- b").blocks)
    }
}
