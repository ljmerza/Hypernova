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
    private val triage = Shortcut(
        "tracker:triage", "triage issues", "[issue]", listOf("tt"), stock = false, connector = "tracker",
    )
    private val list = listOf(Shortcut("deploy", "ship it", "", emptyList(), false), triage)

    @Test fun connectorDefaultsToNull() {
        assertNull(Shortcut("deploy", "ship it", "", emptyList(), false).connector)
        assertNull(Shortcut("deploy", "ship it", "", emptyList(), false, terminal = true).connector)
        assertEquals("tracker", triage.connector)
    }

    @Test fun connectorTakesPartInEquality() {
        val plain = Shortcut("tracker:triage", "triage issues", "[issue]", listOf("tt"), false)
        assertNotEquals(plain, triage)
        assertNotEquals(triage.copy(connector = "issue tracker"), triage)
        assertEquals(triage.copy(), triage)
    }

    @Test fun findByFullNameWithConnector() {
        assertSame(triage, list.named("/tracker:triage"))
        assertSame(triage, list.named("tracker:triage"))
        assertSame(triage, list.named("/tt"))
        assertNull(list.named("/triage"))
    }

    @Test fun refinedTreatsConnectorSkillAsSentToModel() {
        val guess = ShortcutCall.fromText("/tracker:triage 42")!!
        assertEquals("words_sent", guess.category)
        assertSame(guess, guess.checked(list))
        val wrong = ShortcutCall("/tracker:triage", "42", "local", assumed = true)
        val out = wrong.checked(list)
        assertNotSame(wrong, out)
        assertEquals("words_sent", out.category)
        assertEquals("/tracker:triage", out.name)
        assertEquals("42", out.arguments)
        assertTrue(out.assumed)
    }
}
