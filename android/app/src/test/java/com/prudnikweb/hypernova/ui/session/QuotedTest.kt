package com.prudnikweb.hypernova.ui.session

import org.junit.Assert.assertEquals
import org.junit.Test

class QuotedTest {
    @Test fun everyLineQuotedAndBlankLinesBare() {
        assertEquals("> morning\n>\n> tea please\n\n", quoted("morning\n\ntea please"))
    }

    @Test fun trimmedFirst() {
        assertEquals("> walrus\n\n", quoted("\n  walrus \n\n"))
    }

    @Test fun shortTextNotCut() {
        assertEquals("> abcdefghij\n\n", quoted("abcdefghij", max = 10))
    }

    @Test fun longTextCutAtTheLastSpacePastTheMiddle() {
        // spaces at 4, 9, 14, 19; max 20: the space at 19 is past 10.
        assertEquals("> aaaa bbbb cccc dddd …\n\n", quoted("aaaa bbbb cccc dddd eeee", max = 20))
    }

    @Test fun aSpaceRightAtMaxCounts() {
        assertEquals("> abcdefghi …\n\n", quoted("abcdefghi jkl", max = 9))
    }

    @Test fun noSpacePastTheMiddleCutsAtMax() {
        assertEquals("> ab cdefghi …\n\n", quoted("ab cdefghijklmnop", max = 10))
        assertEquals("> abcdefghij …\n\n", quoted("abcdefghijklmnop", max = 10))
    }

    @Test fun trailingWhitespaceGoesBeforeTheEllipsis() {
        assertEquals("> abcdef …\n\n", quoted("abcdef    ghijklmnop", max = 10))
    }

    @Test fun cutTextKeepsItsLines() {
        assertEquals("> one\n>\n> two …\n\n", quoted("one\n\ntwo three four five six", max = 12))
    }

    @Test fun defaultMaxIs1200() {
        val words = "x".repeat(1300)
        assertEquals("> " + "x".repeat(1200) + " …\n\n", quoted(words))
    }
}
