package com.prudnikweb.hypernova.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SlashFindTest {
    private val usage = Shortcut("usage", "Show usage", "", listOf("cost"), true)
    private val model = Shortcut("model", "Pick model", "[name]", emptyList(), true)
    private val shadow = Shortcut("alpha", "", "", listOf("beta"), false)
    private val beta = Shortcut("beta", "", "", emptyList(), false)
    private val list = listOf(usage, shadow, model, beta)

    @Test fun byName() {
        assertSame(model, list.named("model"))
        assertSame(model, list.named("/model"))
    }

    @Test fun onlyOneSlashRemoved() {
        assertNull(list.named("//model"))
    }

    @Test fun byAlias() {
        assertSame(usage, list.named("/cost"))
        assertSame(usage, list.named("cost"))
    }

    @Test fun namePreferredOverEarlierAlias() {
        assertSame(beta, list.named("/beta"))
    }

    @Test fun firstOfDuplicates() {
        val dup = Shortcut("model", "other", "", emptyList(), false)
        assertSame(model, (list + dup).named("model"))
        val a1 = Shortcut("x", "", "", listOf("q"), false)
        val a2 = Shortcut("y", "", "", listOf("q"), false)
        assertSame(a1, listOf(a1, a2).named("q"))
    }

    @Test fun none() {
        assertNull(list.named("/nothing"))
        assertNull(list.named("Model"))
        assertNull(emptyList<Shortcut>().named("model"))
    }

    @Test fun sameEqualStrings() {
        assertTrue(sameShortcut("/x", "/x", null))
        assertTrue(sameShortcut("/x", "/x", list))
    }

    @Test fun aliasPair() {
        assertTrue(sameShortcut("/cost", "/usage", list))
        assertTrue(sameShortcut("/usage", "cost", list))
        assertFalse(sameShortcut("/cost", "/usage", null))
    }

    @Test fun slashAndNoSlash() {
        assertTrue(sameShortcut("model", "/model", list))
        assertFalse(sameShortcut("model", "/model", null))
    }

    @Test fun differentCommands() {
        assertFalse(sameShortcut("/model", "/usage", list))
    }

    @Test fun aNotInList() {
        assertFalse(sameShortcut("/nothing", "/model", list))
        assertFalse(sameShortcut("/nothing", "/nothing2", list))
        assertFalse(sameShortcut("/model", "/nothing", list))
    }

    @Test fun equalEntriesCount() {
        val a = Shortcut("same", "", "", emptyList(), true)
        val b = Shortcut("other", "", "", listOf("same2"), true)
        assertEquals(false, sameShortcut("same", "other", listOf(a, b)))
    }
}
