package com.prudnikweb.hypernova.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HelpersTest {
    @Test fun kindLabels() {
        assertEquals("general", kindLabel("general-purpose"))
        assertEquals("workflow", kindLabel("workflow-subagent"))
        assertEquals("Explore", kindLabel("Explore"))
        assertEquals("", kindLabel(""))
    }

    @Test fun reportLinesExample() {
        assertEquals("Title\none\ntwo", reportLines("# Title\n\n- one\n|---|---|\n> two", 3))
    }

    @Test fun reportLinesHeadingsQuotesMarks() {
        assertEquals("Deep\nquoted\nstar", reportLines("### Deep\n>> quoted\n* star", 5))
        assertEquals("a", reportLines("  - a  ", 1))
        assertEquals("x", reportLines("- * x", 1))
        assertEquals("* x", reportLines("* * x", 1))
        assertEquals("- b", reportLines("- - b", 1))
    }

    @Test fun reportLinesSkipsRulesAndBlanks() {
        assertEquals("x\ny", reportLines("\n   \n| :--- | ---: |\n---\nx\n\n- \ny", 5))
        assertEquals("a\nb", reportLines("a\nb\nc", 2))
    }

    @Test fun reportLinesFewerThanAsked() {
        assertEquals("one", reportLines("one", 3))
        assertEquals("", reportLines("", 3))
        assertEquals("", reportLines("a", 0))
    }

    @Test fun clocks() {
        val r = testWords()
        assertEquals("0s", clock(r, 0))
        assertEquals("59s", clock(r, 59_000))
        assertEquals("59s", clock(r, 59_999))
        assertEquals("1m 0s", clock(r, 60_000))
        assertEquals("2m 14s", clock(r, 134_000))
        assertEquals("59m 59s", clock(r, 3_599_000))
        assertEquals("1h 0m", clock(r, 3_600_000))
        assertEquals("1h 3m", clock(r, 3_780_000))
        assertEquals("0s", clock(r, -5_000))
    }

    @Test fun tokens() {
        assertEquals("0", tokensFigure(0))
        assertEquals("980", tokensFigure(980))
        assertEquals("999", tokensFigure(999))
        assertEquals("1.0k", tokensFigure(1_000))
        assertEquals("8.4k", tokensFigure(8_400))
        assertEquals("10k", tokensFigure(10_000))
        assertEquals("171k", tokensFigure(171_900))
        assertEquals("999k", tokensFigure(999_999))
        assertEquals("1.0M", tokensFigure(1_000_000))
        assertEquals("1.2M", tokensFigure(1_234_567))
    }

    @Test fun webPages() {
        assertTrue(isWebPage("/a/index.html"))
        assertTrue(isWebPage("/a/INDEX.HTM"))
        assertTrue(isWebPage("page.HtMl"))
        assertFalse(isWebPage("/a/index.html.bak"))
        assertFalse(isWebPage("/a/notes.md"))
        assertFalse(isWebPage("html"))
    }
}
