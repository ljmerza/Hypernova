package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Change 5: a command can be an MCP server's prompt, with the prompt's own name. */
class TypedCommandConnectorPromptTest {
    private val outline = Shortcut(
        "mcp__team_notes__outline", "outline a note", "[topic]", emptyList(), stock = false,
        connector = "team notes", connectorPrompt = "outline",
    )
    private val list = listOf(Shortcut("deploy", "ship it", "", emptyList(), false), outline)

    @Test fun connectorPromptDefaultsToNull() {
        assertNull(Shortcut("deploy", "ship it", "", emptyList(), false).connectorPrompt)
        assertNull(
            Shortcut("tracker:triage", "triage", "", emptyList(), false, connector = "tracker").connectorPrompt,
        )
        assertEquals("outline", outline.connectorPrompt)
        assertEquals("team notes", outline.connector)
    }

    @Test fun connectorPromptTakesPartInEquality() {
        assertNotEquals(outline.copy(connectorPrompt = null), outline)
        assertNotEquals(outline.copy(connectorPrompt = "summary"), outline)
        assertEquals(outline.copy(), outline)
    }

    @Test fun namedFindsByFullNameNeverByPromptName() {
        assertSame(outline, list.named("/mcp__team_notes__outline"))
        assertSame(outline, list.named("mcp__team_notes__outline"))
        assertNull(list.named("/outline"))
        assertNull(list.named("outline"))
    }

    @Test fun checkedTreatsConnectorPromptAsWordsSent() {
        val guess = ShortcutCall.fromText("/mcp__team_notes__outline roadmap")!!
        assertEquals("words_sent", guess.category)
        assertSame(guess, guess.checked(list))
        val wrong = ShortcutCall("/mcp__team_notes__outline", "roadmap", "local", assumed = true)
        val out = wrong.checked(list)
        assertNotSame(wrong, out)
        assertEquals("words_sent", out.category)
        assertEquals("/mcp__team_notes__outline", out.name)
        assertEquals("roadmap", out.arguments)
        assertTrue(out.assumed)
    }
}
