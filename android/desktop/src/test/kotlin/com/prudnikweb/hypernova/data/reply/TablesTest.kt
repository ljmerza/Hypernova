package com.prudnikweb.hypernova.data.reply

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TablesTest {
    private fun table(src: String, streaming: Boolean = false): ReplyTable? = tableAt(splitLines(src), 0, streaming)?.table

    @Test
    fun `a header, separator and rows`() {
        val f = assertNotNull(tableAt(splitLines("| a | b |\n|---|---|\n| 1 | 2 |\n| 3 | 4 |"), 0))
        val t = assertNotNull(f.table)
        assertEquals(listOf("a", "b"), t.header)
        assertEquals(listOf(listOf("1", "2"), listOf("3", "4")), t.rows)
        assertEquals(4, f.end)
        assertEquals(2, t.columns)
        assertFalse(t.live)
    }

    @Test
    fun `outer pipes or none, and indented`() {
        assertEquals(listOf("a", "b"), table("a | b\n---|---\n1 | 2")!!.header)
        assertEquals(listOf(listOf("1", "2")), table("   | a | b |\n   |---|---|\n   | 1 | 2 |")!!.rows)
    }

    @Test
    fun `alignment marks of each kind`() {
        val t = table("| a | b | c | d |\n|:---|:---:|---:|---|\n| x | y | z | w |")!!
        assertEquals(listOf(ColumnAlign.Left, ColumnAlign.Center, ColumnAlign.Right, null), t.marks)
        assertEquals(listOf(ColumnAlign.Left, ColumnAlign.Center, ColumnAlign.Right, ColumnAlign.Left), t.aligns)
    }

    @Test
    fun `a separator with a different number of cells is no table`() {
        assertNull(tableAt(splitLines("| a | b |\n|---|\n| 1 | 2 |"), 0))
    }

    @Test
    fun `a lone cell over dashes is a sentence and a rule`() {
        assertNull(tableAt(splitLines("| text\n---"), 0))
        val b = parseBlocks("| text\n---")
        assertEquals(listOf(ReplyBlock.Para("| text"), ReplyBlock.Rule), b)
    }

    @Test
    fun `a sentence right under a table ends it`() {
        val f = tableAt(splitLines("| a | b |\n|---|---|\n| 1 | 2 |\nThat is all.\n"), 0)!!
        assertEquals(3, f.end)
        assertEquals(1, f.table!!.rows.size)
        val b = parseBlocks("| a | b |\n|---|---|\n| 1 | 2 |\nThat is all.")
        assertEquals(ReplyBlock.Para("That is all."), b.last())
    }

    @Test
    fun `a dashes row and a glued second table stay in it`() {
        val t = table("| a | b |\n|---|---|\n| 1 | 2 |\n|---|---|\n| 3 | 4 |\n| c | d |\n|---|---|\n| 5 | 6 |")!!
        assertEquals(6, t.rows.size)
        assertTrue(isDividerRow(t.rows[1]))
        assertEquals(listOf("c", "d"), t.rows[3])
        assertTrue(isDividerRow(t.rows[4]))
    }

    @Test
    fun `an escaped pipe and a pipe in code stay inside their cell`() {
        assertEquals(listOf("a | b", "c"), tableCells("| a \\| b | c |"))
        assertEquals(listOf("`x | y`", "z"), tableCells("| `x | y` | z |"))
        assertEquals(listOf("`x | y`", "z"), tableCells("| `x \\| y` | z |"))
        assertEquals(listOf("``a ` | b``", "z"), tableCells("| ``a ` | b`` | z |"))
        assertEquals(listOf("`x", "y"), tableCells("| `x | y |"))
        assertEquals(listOf("a", "b |"), tableCells("a | b \\|"))
    }

    @Test
    fun `rows are padded and cut to the header's width`() {
        val t = table("| a | b | c |\n|---|---|---|\n| 1 |\n| 1 | 2 | 3 | 4 |")!!
        assertEquals(listOf(listOf("1", "", ""), listOf("1", "2", "3")), t.rows)
    }

    @Test
    fun `source is the table's lines trimmed`() {
        val t = table("  | a | b |  \n|---|---|\n | 1 | 2 |")!!
        assertEquals("| a | b |\n|---|---|\n| 1 | 2 |", t.source)
    }

    @Test
    fun `quantities read as numbers`() {
        for (q in listOf("3.2k", "1.6%", "$0.42", "~11 px", "1 234", "12:30", "647.8k tokens (64.8%)", "68.7k / 200k", "**2**",
            "41 (3 skipped)", "-5", "2,040", "1 234", "1 234")) {
            assertTrue(isQuantity(q), q)
        }
    }

    @Test
    fun `words do not read as numbers`() {
        for (q in listOf("2h ago", "0–4.8 s", "41 (3 skipped because they need a device)", "parser.ts", "`99472fe`",
            "v2 beta release candidate", "", "abc")) {
            assertFalse(isQuantity(q), q)
        }
    }

    @Test
    fun `a numeric column takes placeholders but not words or code`() {
        val t = table("| f | n | w | c |\n|---|---|---|---|\n| a | 3.2k | 1 | 1 |\n| b | — | 2h ago | `99472fe` |\n| c | n/a | 3 | 2 |")!!
        assertEquals(listOf(false, true, false, false), t.numeric)
        assertEquals(ColumnAlign.Right, t.aligns[1])
        assertEquals(ColumnAlign.Left, t.aligns[2])
        val blank = table("| a | b |\n|---|---|\n| x | - |\n| y | ? |")!!
        assertEquals(listOf(false, false), blank.numeric)
    }

    @Test
    fun `blank cells and placeholders`() {
        for (c in listOf("", "  ", "-", "–", "—", "---", "?", "…", "·", "n/a", "N/A", "na", "NA", "**", "``")) {
            assertTrue(isBlankCell(c), c)
        }
        for (c in listOf("0", "x", "`-`", "nab")) assertFalse(isBlankCell(c), c)
    }

    @Test
    fun `divider rows`() {
        assertTrue(isDividerRow(listOf("---", ":---:", "")))
        assertTrue(isDividerRow(listOf("----:")))
        assertFalse(isDividerRow(listOf("-", "—")))
        assertFalse(isDividerRow(listOf("", "")))
        assertFalse(isDividerRow(listOf("---", "x")))
    }

    @Test
    fun `plain text takes off inline marks`() {
        assertEquals("a b c", plainText("a<br>b<BR />c"))
        assertEquals("a b", plainText("a<br/>b"))
        assertEquals("see docs and pic", plainText("see [docs](https://a.org) and ![pic](/a.png)"))
        assertEquals("bold code struck", plainText("**bold** `code` ~~struck~~"))
        assertEquals("a | b", plainText("a \\| b"))
        assertEquals("a b", plainText("  a \n\t b  "))
    }

    @Test
    fun `cell markdown turns br into a line break except in code`() {
        assertEquals("a\nb\nc\nd", cellMarkdown("a<br>b<br/>c<BR />d"))
        assertEquals("`a<br>b`\nc", cellMarkdown("`a<br>b`<br>c"))
        assertEquals("**bold", cellMarkdown("**bold"))
    }

    @Test
    fun `cell markdown while typing drops an unpaired mark`() {
        assertEquals("bold", cellMarkdown("**bold", typing = true))
        assertEquals("**a** b", cellMarkdown("**a** b", typing = true))
        assertEquals("**a** b", cellMarkdown("**a** **b", typing = true))
        assertEquals("cod", cellMarkdown("`cod", typing = true))
        assertEquals("`a` b", cellMarkdown("`a` b", typing = true))
    }

    @Test
    fun `while streaming a header alone is a table with its header open`() {
        val f = tableAt(splitLines("| Name | Size"), 0, streaming = true)!!
        val t = f.table!!
        assertTrue(t.live)
        assertTrue(t.headerOpen)
        assertEquals(listOf("Name", "Size"), t.header)
        assertEquals(emptyList(), t.rows)
        assertEquals(listOf(null, null), t.marks)
        assertEquals(1, f.end)
        assertNull(tableAt(splitLines("| Name | Size"), 0, streaming = false))
        assertEquals("| Name | Size", t.source)
        val trailing = tableAt(splitLines("| Name | Size\n  "), 0, streaming = true)!!
        assertEquals(2, trailing.end)
        assertEquals("| Name | Size\n", trailing.table!!.source)
    }

    @Test
    fun `while streaming a header with a separator half typed is a table`() {
        val f = tableAt(splitLines("| Name | Size |\n|---|-"), 0, streaming = true)!!
        val t = f.table!!
        assertTrue(t.live)
        assertFalse(t.headerOpen)
        assertEquals(emptyList(), t.rows)
        assertEquals(2, f.end)
        assertEquals("| Name | Size |\n|---|-", t.source)
    }

    @Test
    fun `while streaming an all blank header is not drawn yet`() {
        val f = tableAt(splitLines("|"), 0, streaming = true)!!
        assertNull(f.table)
        assertNull(tableAt(splitLines("|  |"), 0, streaming = true)!!.table)
    }

    @Test
    fun `the last row still being typed does not decide its column`() {
        val t = table("| a | when |\n|---|---|\n| x | 2h a", streaming = true)!!
        assertTrue(t.live)
        assertEquals(listOf(false, false), t.numeric)
        val t2 = table("| a | when |\n|---|---|\n| x | 5 |\n| y | 2h a", streaming = true)!!
        assertEquals(listOf(false, true), t2.numeric)
        // Finished, "2h a" is a quantity (a unit and a one-letter word), so it is the typing rule that kept it out above.
        assertTrue(isQuantity("2h a"))
        val done = table("| a | when |\n|---|---|\n| x | 5 |\n| y | 2h ago |", streaming = false)!!
        assertEquals(listOf(false, false), done.numeric)
    }

    @Test
    fun `a row of dashes still arriving is dropped`() {
        val t = table("| a | b |\n|---|---|\n| 1 | 2 |\n|---|--", streaming = true)!!
        assertEquals(listOf(listOf("1", "2")), t.rows)
    }

    @Test
    fun `a blank last row is dropped while streaming`() {
        val t = table("| a | b |\n|---|---|\n| 1 | 2 |\n|  |", streaming = true)!!
        assertEquals(listOf(listOf("1", "2")), t.rows)
    }

    @Test
    fun `a table with more text after it is not live`() {
        val t = table("| a | b |\n|---|---|\n| 1 | 2 |\n\nmore", streaming = true)!!
        assertFalse(t.live)
    }
}
