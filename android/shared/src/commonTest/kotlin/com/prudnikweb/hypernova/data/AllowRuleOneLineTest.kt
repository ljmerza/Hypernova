package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test

class AllowRuleOneLineTest {
    @Test
    fun oneLineTurnsTabsAndLineBreaksIntoOneSpace() {
        assertEquals("git add -A git commit -m wip", AllowRule.oneLine("git add -A\ngit commit -m wip"))
        assertEquals("a b c", AllowRule.oneLine("a\tb\r\nc"))
    }

    @Test
    fun oneLineCollapsesRunsOfWhitespace() {
        assertEquals("a b", AllowRule.oneLine("a   \t\n\n  b"))
    }

    @Test
    fun oneLineRemovesSurroundingWhitespace() {
        assertEquals("ls -la", AllowRule.oneLine("  \n\tls -la \n "))
        assertEquals("", AllowRule.oneLine(" \n\t "))
        assertEquals("", AllowRule.oneLine(""))
        assertEquals("x", AllowRule.oneLine("x"))
    }
}
