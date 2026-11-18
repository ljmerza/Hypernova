package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Claude Code's own working word on a Working line (WorkingWord; docs/DECISIONS.md, "Claude Code's own working words"). */
class WorkingWordTest {
    @Test
    fun theWordIsShownWithClaudeCodesEllipsis() {
        assertEquals("Pondering…", WorkingWord.shown("Pondering"))
        assertEquals("Two words here…", WorkingWord.shown("  Two words here "))
        assertNull(WorkingWord.shown(null))
        assertNull(WorkingWord.shown("   "))
    }

    @Test
    fun theWordStandsInForThinkingAndTheGenericLineOnly() {
        assertEquals("Pondering…", WorkingWord.line("Thinking", "Pondering", generic = "working…"))
        assertEquals("Pondering…", WorkingWord.line("thinking", "Pondering", generic = "working…"))
        assertEquals("Pondering…", WorkingWord.line("", "Pondering", generic = "working…"))
        assertEquals("Pondering…", WorkingWord.line("working…", "Pondering", generic = "working…"))
        for (line in listOf("Bash: npm test", "Read: src/main.ts", "Writing", "$ ls", "Retrying in 5s")) {
            assertEquals(line, line, WorkingWord.line(line, "Pondering", generic = "working…"))
        }
    }

    @Test
    fun withNoWordNothingChanges() {
        assertEquals("Thinking", WorkingWord.line("Thinking", null, generic = "working…"))
        assertEquals("Thinking", WorkingWord.line("Thinking", "  ", generic = "working…"))
        assertEquals("", WorkingWord.line("", null, generic = ""))
    }
}
