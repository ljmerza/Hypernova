package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadableLineTest {

    private fun check(text: String, expected: String?) = assertEquals(expected, readableLine(text))

    // ---- examples from the specification ----

    @Test fun heading() = check("## Done", "Done")
    @Test fun boldAndCode() = check("**Fixed** the `parser`", "Fixed the parser")
    @Test fun closedFence() = check("```\ncode\n```\nAfter", "After")
    @Test fun unclosedFence() = check("```kotlin\nval x = 1", null)
    @Test fun empty() = check("", null)
    @Test fun onlyWhitespace() = check("\n  \n\t", null)
    @Test fun ruleThenText() = check("---\nText", "Text")
    @Test fun severalRules() = check("***\n___\n- - -\nok", "ok")

    private val table = "| Category | Tokens | Percentage |\n|---|---|---|\n| a | 1 | 2 |"

    @Test fun onlyTable() = check(table, "Category, Tokens, Percentage")
    @Test fun tableThenSummary() = check("$table\n\nSummary here", "Summary here")
    @Test fun separatorBeingTyped() = check("| A | B |\n|---|--", "A, B")
    @Test fun headerAloneNothingUnder() = check("| A | B |", null)
    @Test fun headerAloneWithNewline() = check("| A | B |\n", null)
    @Test fun lonePipeUnder() = check("| A | B |\n|", "A, B")
    @Test fun shortSeparatorAtEnd() = check("| A | B |\n|---|", "A, B")
    @Test fun twoRowsNoSeparator() = check("| A | B |\n| c | d |", null)
    @Test fun headerMarks() = check("| **Name** | [Size](x) |\n|:--|--:|", "Name, Size")
    @Test fun emptyHeaderThenText() = check("|  | |\n|---|---|\nok", "ok")
    @Test fun emptyHeaderOnly() = check("|  | |\n|---|---|", null)
    @Test fun tableWithoutOuterPipes() = check("Name | Size\n--- | ---\nx | 1", "Name, Size")
    @Test fun setextHeadingIsNotTable() = check("Title\n---", "Title")
    @Test fun tableInsideFence() = check("```\n| A | B |\n|---|---|\n```", null)
    @Test fun firstTableHeaderWins() =
        check("| A | B |\n|---|---|\n| 1 | 2 |\n\n| C | D |\n|---|---|", "A, B")
    @Test fun quoteBulletTask() = check("> - [x] Ship it", "Ship it")
    @Test fun numberedDot() = check("1. First step", "First step")
    @Test fun numberedParen() = check("2) Second", "Second")
    @Test fun openTask() = check("- [ ] todo", "todo")
    @Test fun link() = check("See [the docs](https://x.y/z) now", "See the docs now")
    @Test fun image() = check("![a chart](c.png) here", "a chart here")
    @Test fun breaks() = check("a<br>b<BR/>c", "a b c")
    @Test fun strike() = check("~~old~~ new", "old new")
    @Test fun escapedPipe() = check("a \\| b", "a | b")
    @Test fun onlyMarksThenNext() = check("**   **\nNext", "Next")
    @Test fun hashtag() = check("#Hashtag", "#Hashtag")
    @Test fun singleEmphasisStays() = check("*just* _this_", "*just* _this_")
    @Test fun plainColon() = check("Bash: npm test", "Bash: npm test")
    @Test fun plainCommand() = check("rm -rf build", "rm -rf build")
    @Test fun firstLineOnly() = check("**All** tests pass\nmore", "All tests pass")
    @Test fun pipeInCodeSpanCell() = check("| a `x|y` | b |\n|---|---|", "a x|y, b")

    // ---- required extra cases ----

    @Test fun crlfLineEnds() {
        check("```\r\ncode\r\n```\r\n## After", "After")
        check("| A | B |\r\n|---|---|\r\n| 1 | 2 |", "A, B")
        check("| A | B |\r\n|---|---|\r\n\r\nNext", "Next")
    }

    @Test fun crLineEnds() = check("---\rText\rmore", "Text")

    @Test fun fenceEndsTableBody() {
        check("| A | B |\n|---|---|\n| 1 | 2 |\n```\n| x | y |\n```\nAfter", "After")
        check("| A | B |\n|---|---|\n```\nnot | a row\n```", "A, B")
    }

    @Test fun stackedPrefixes() {
        check("> > ## 1. - [X] deep", "deep")
        check("> - 3) * + text", "text")
        check(">> # x", "x")
    }

    @Test fun sevenHashesIsNotHeading() = check("####### x", "####### x")
    @Test fun sixHashesIsHeading() = check("###### x", "x")

    @Test fun linkWithEmptyText() {
        check("a [](x) b", "a b")
        check("[](x)\nnext", "next")
        check("![](img.png) caption", "caption")
    }

    @Test fun separatorCellCountMismatch() {
        check("| A | B |\n|---|\nmore", "more")
        check("A | B\n---\nmore", "A | B")
    }

    @Test fun veryLongText() {
        val sb = StringBuilder()
        sb.append("| A | B |\n|---|---|\n")
        repeat(50_000) { sb.append("| ").append(it).append(" | x |\n") }
        repeat(49_998) { sb.append(if (it % 2 == 0) "\n" else "---\n") }
        sb.append("The end")
        val text = sb.toString()
        assertTrue(text.count { it == '\n' } >= 100_000)
        val start = System.nanoTime()
        assertEquals("The end", readableLine(text))
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("took $ms ms", ms < 1000)
    }

    @Test fun veryLongCandidateLines() {
        // Many lines that each look like a table start, and a huge line of brackets.
        val sb = StringBuilder()
        repeat(50_000) { sb.append("| a |\n|\nb\n") }
        sb.append("[".repeat(100_000)).append("x")
        val start = System.nanoTime()
        assertEquals("b", readableLine(sb.toString()))
        assertEquals("[".repeat(100_000) + "x", readableLine("[".repeat(100_000) + "x"))
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("took $ms ms", ms < 1000)
    }

    // ---- further edge cases ----

    @Test fun unclosedFenceAfterText() = check("Hello\n```\nx", "Hello")
    @Test fun tildeFenceIsNotFence() = check("~~~\ncode\n~~~", "~")
    @Test fun loneDashesAreSeparators() = check("-\n--\n:-:\nok", "ok")
    @Test fun spacedRules() = check("* * *\n_ _ _\n-\t-\t-\nok", "ok")
    @Test fun twoMarksAreNotRule() = check("**", null)
    @Test fun mixedMarksNotRule() = check("-*-\nx", "-*-")
    @Test fun rowsAreSkipped() = check("| stray | pipes |\nreal", "real")
    @Test fun headerFromLaterTableWhenFirstEmpty() =
        check("| | |\n|---|---|\n\n| C | D |\n|---|---|", "C, D")
    @Test fun escapedTrailingPipeKept() = check("| A | B \\|\n|---|---|", "A, B |")
    @Test fun escapedPipeInCell() = check("| a \\| b | c |\n|---|---|", "a | b, c")
    @Test fun unclosedBacktickInCellIsText() = check("| a `x | y |\n|---|---|---|", "a x, y")
    @Test fun doubleBacktickSpan() = check("| ``a|`b`` | c |\n|---|---|", "a|b, c")
    @Test fun singleColumnTableWithPipe() = check("| Only |\n|---|\n| 1 |", "Only")
    @Test fun headingOverSeparatorWithoutPipe() = check("Title\n:--", "Title")
    @Test fun arrivingNeedsLeadingPipe() = check("A | B\n|", "A | B")
    @Test fun arrivingWithMoreTextIsNotTable() = check("| A | B |\n|--\nmore", "more")
    @Test fun arrivingWithBlankTail() = check("| A | B |\n| :-\n\n  \n", "A, B")
    @Test fun brVariants() = check("a<br />b<Br  />c<bR>d", "a b c d")
    @Test fun brSpaceNoSlash() = check("a<br >b", "a b")
    @Test fun brTwoSpacesNoSlash() = check("a<br  >b", "a b")
    @Test fun brMixedCaseTwoSpacesSlash() = check("a<Br  />b", "a b")
    @Test fun brTabNoSlash() = check("a<br\t>b", "a b")
    @Test fun brOtherTagsStay() = check("a<brx>b<br//>c", "a<brx>b<br//>c")
    @Test fun brokenLinkStays() = check("see [x] and [y(z)", "see [x] and [y(z)")
    @Test fun linkWithoutClosingParen() = check("[a](b", "[a](b")
    @Test fun whitespaceCollapsed() = check("  a \t  b   c  ", "a b c")
    @Test fun headingNeedsText() = check("##\nnext", "##")
    @Test fun headingOnlyMarks() = check("# **\nnext", "next")
    @Test fun quoteKeepsExtraSpace() = check(">  plain", "plain")
    @Test fun taskBoxNeedsBullet() = check("[x] done", "[x] done")
    @Test fun bulletNeedsSpace() = check("-x", "-x")
    @Test fun bodyEndsAtLineWithoutPipe() = check("| A | B |\n|---|---|\n| 1 | 2 |\nprose", "prose")
    @Test fun nullForOnlyRows() = assertNull(readableLine("| a |\n| b |"))
}
