package com.prudnikweb.hypernova.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SlashFindTest {
    private val usage = SlashCommand("usage", "Show usage", "", listOf("cost"), true)
    private val model = SlashCommand("model", "Pick model", "[name]", emptyList(), true)
    private val shadow = SlashCommand("alpha", "", "", listOf("beta"), false)
    private val beta = SlashCommand("beta", "", "", emptyList(), false)
    private val list = listOf(usage, shadow, model, beta)

    @Test fun byName() {
        assertSame(model, list.find("model"))
        assertSame(model, list.find("/model"))
    }

    @Test fun onlyOneSlashRemoved() {
        assertNull(list.find("//model"))
    }

    @Test fun byAlias() {
        assertSame(usage, list.find("/cost"))
        assertSame(usage, list.find("cost"))
    }

    @Test fun namePreferredOverEarlierAlias() {
        assertSame(beta, list.find("/beta"))
    }

    @Test fun firstOfDuplicates() {
        val dup = SlashCommand("model", "other", "", emptyList(), false)
        assertSame(model, (list + dup).find("model"))
        val a1 = SlashCommand("x", "", "", listOf("q"), false)
        val a2 = SlashCommand("y", "", "", listOf("q"), false)
        assertSame(a1, listOf(a1, a2).find("q"))
    }

    @Test fun none() {
        assertNull(list.find("/nothing"))
        assertNull(list.find("Model"))
        assertNull(emptyList<SlashCommand>().find("model"))
    }

    @Test fun sameEqualStrings() {
        assertTrue(sameCommand("/x", "/x", null))
        assertTrue(sameCommand("/x", "/x", list))
    }

    @Test fun aliasPair() {
        assertTrue(sameCommand("/cost", "/usage", list))
        assertTrue(sameCommand("/usage", "cost", list))
        assertFalse(sameCommand("/cost", "/usage", null))
    }

    @Test fun slashAndNoSlash() {
        assertTrue(sameCommand("model", "/model", list))
        assertFalse(sameCommand("model", "/model", null))
    }

    @Test fun differentCommands() {
        assertFalse(sameCommand("/model", "/usage", list))
    }

    @Test fun aNotInList() {
        assertFalse(sameCommand("/nothing", "/model", list))
        assertFalse(sameCommand("/nothing", "/nothing2", list))
        assertFalse(sameCommand("/model", "/nothing", list))
    }

    @Test fun equalEntriesCount() {
        val a = SlashCommand("same", "", "", emptyList(), true)
        val b = SlashCommand("other", "", "", listOf("same2"), true)
        assertEquals(false, sameCommand("same", "other", listOf(a, b)))
    }
}
