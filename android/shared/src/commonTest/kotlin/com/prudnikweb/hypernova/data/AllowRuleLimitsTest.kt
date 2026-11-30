package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Security rule 2's limits: not empty, at most max characters, counted as String.length. */
class AllowRuleLimitsTest {
    private fun text(n: Int) = "echo " + "x".repeat(n - 5)

    @Test
    fun securityRule2ExactlyMaxAllowed() {
        val t = text(AllowRule.DETAIL_MAX)
        assertEquals(400, t.length)
        assertEquals(t, AllowRule.exactText(t))
    }

    @Test
    fun securityRule2MaxPlusOneRefused() {
        assertNull(AllowRule.exactText(text(AllowRule.DETAIL_MAX + 1)))
    }

    @Test
    fun securityRule2EmptyRefused() {
        assertNull(AllowRule.exactText(""))
        assertNull(AllowRule.exactText("", max = 10))
    }

    @Test
    fun securityRule2CustomMax() {
        assertEquals("echo xxxxx", AllowRule.exactText("echo xxxxx", max = 10))
        assertNull(AllowRule.exactText("echo xxxxxx", max = 10))
        assertNull(AllowRule.exactText("x", max = 0))
        assertEquals(text(550), AllowRule.exactText(text(550), max = 550))
    }

    @Test
    fun securityRule2LengthCountsUtf16Units() {
        // An emoji beyond U+FFFF counts as two.
        val t = "echo " + "x".repeat(393) + "🙂"
        assertEquals(400, t.length)
        assertEquals(t, AllowRule.exactText(t))
        assertNull(AllowRule.exactText(t + "x"))
    }

    @Test
    fun securityRule2CustomMaxAboveWindowStillRefusesWhatShownCuts() {
        // shown never gives back more than WINDOW characters, so nothing longer passes whatever max says.
        val long = "echo " + "word ".repeat(200)
        assertEquals(1005, long.length)
        assertNull(AllowRule.exactText(long, max = 5000))
    }

    @Test
    fun securityRule2WhitespaceOnlyBashCommandIsNotAnswerable() {
        val a = PermitRecord(
            "a", "s", 0L, null, "call", "Bash", "Bash:", mapOf("command" to "\n \n"), null, false,
            inquiries = emptyList(), proposal = null,
        )
        assertNull(AllowRule.answerable(a))
    }
}
