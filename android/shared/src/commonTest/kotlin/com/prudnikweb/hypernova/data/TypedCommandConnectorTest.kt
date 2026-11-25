package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Change 3: a command can name the MCP server (connector) it is a skill of. */
class TypedCommandConnectorTest {
    private val triage = SlashCommand(
        "tracker:triage", "triage issues", "[issue]", listOf("tt"), builtin = false, connector = "tracker",
    )
    private val list = listOf(SlashCommand("deploy", "ship it", "", emptyList(), false), triage)

    @Test fun connectorDefaultsToNull() {
        assertNull(SlashCommand("deploy", "ship it", "", emptyList(), false).connector)
        assertNull(SlashCommand("deploy", "ship it", "", emptyList(), false, terminal = true).connector)
        assertEquals("tracker", triage.connector)
    }

    @Test fun connectorTakesPartInEquality() {
        val plain = SlashCommand("tracker:triage", "triage issues", "[issue]", listOf("tt"), false)
        assertNotEquals(plain, triage)
        assertNotEquals(triage.copy(connector = "issue tracker"), triage)
        assertEquals(triage.copy(), triage)
    }

    @Test fun findByFullNameWithConnector() {
        assertSame(triage, list.find("/tracker:triage"))
        assertSame(triage, list.find("tracker:triage"))
        assertSame(triage, list.find("/tt"))
        assertNull(list.find("/triage"))
    }

    @Test fun refinedTreatsConnectorSkillAsSentToModel() {
        val guess = CommandRun.typed("/tracker:triage 42")!!
        assertEquals("words_sent", guess.kind)
        assertSame(guess, guess.refined(list))
        val wrong = CommandRun("/tracker:triage", "42", "local", guessed = true)
        val out = wrong.refined(list)
        assertNotSame(wrong, out)
        assertEquals("words_sent", out.kind)
        assertEquals("/tracker:triage", out.name)
        assertEquals("42", out.args)
        assertTrue(out.guessed)
    }
}
