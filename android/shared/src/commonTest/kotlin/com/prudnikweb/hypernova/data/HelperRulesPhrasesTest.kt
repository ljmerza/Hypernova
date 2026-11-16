package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test

class HelperRulesPhrasesTest {
    private val and = " and "

    @Test fun noParts() {
        assertEquals("", Phrases.list(emptyList(), and))
    }

    @Test fun onePart() {
        assertEquals("a", Phrases.list(listOf("a"), and))
    }

    @Test fun twoParts() {
        assertEquals("a and b", Phrases.list(listOf("a", "b"), and))
    }

    @Test fun threeParts() {
        assertEquals("a, b and c", Phrases.list(listOf("a", "b", "c"), and))
    }

    @Test fun fiveParts() {
        assertEquals("a, b, c, d and e", Phrases.list(listOf("a", "b", "c", "d", "e"), and))
    }

    @Test fun onlyBlankPartsGiveEmpty() {
        assertEquals("", Phrases.list(listOf("", " ", "\t", "\n  "), and))
    }

    @Test fun blankPartsDroppedWherever() {
        assertEquals("a", Phrases.list(listOf("", "a", "  "), and))
        assertEquals("a and b", Phrases.list(listOf("  ", "a", "b"), and))
        assertEquals("a and b", Phrases.list(listOf("a", "", "b"), and))
        assertEquals("a and b", Phrases.list(listOf("a", "b", "\t"), and))
        assertEquals("a, b and c", Phrases.list(listOf("", "a", " ", "b", "\n", "c", ""), and))
    }

    @Test fun partsWithSpacesKeptAsTheyAre() {
        assertEquals("2 sessions waiting, Codex is slow and you are signed out",
            Phrases.list(listOf("2 sessions waiting", "Codex is slow", "you are signed out"), and))
        assertEquals(" a , b and  c ", Phrases.list(listOf(" a ", "b", " c "), and))
    }

    @Test fun anotherLanguagesWord() {
        assertEquals("a, b et c", Phrases.list(listOf("a", "b", "c"), " et "))
        assertEquals("eins und zwei", Phrases.list(listOf("eins", "zwei"), " und "))
        assertEquals("solo", Phrases.list(listOf("solo"), " y "))
    }
}
