package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test

class HelperRulesPhrasesTest {
    private val and = " and "

    @Test fun noParts() {
        assertEquals("", Sayings.joined(emptyList(), and))
    }

    @Test fun onePart() {
        assertEquals("a", Sayings.joined(listOf("a"), and))
    }

    @Test fun twoParts() {
        assertEquals("a and b", Sayings.joined(listOf("a", "b"), and))
    }

    @Test fun threeParts() {
        assertEquals("a, b and c", Sayings.joined(listOf("a", "b", "c"), and))
    }

    @Test fun fiveParts() {
        assertEquals("a, b, c, d and e", Sayings.joined(listOf("a", "b", "c", "d", "e"), and))
    }

    @Test fun onlyBlankPartsGiveEmpty() {
        assertEquals("", Sayings.joined(listOf("", " ", "\t", "\n  "), and))
    }

    @Test fun blankPartsDroppedWherever() {
        assertEquals("a", Sayings.joined(listOf("", "a", "  "), and))
        assertEquals("a and b", Sayings.joined(listOf("  ", "a", "b"), and))
        assertEquals("a and b", Sayings.joined(listOf("a", "", "b"), and))
        assertEquals("a and b", Sayings.joined(listOf("a", "b", "\t"), and))
        assertEquals("a, b and c", Sayings.joined(listOf("", "a", " ", "b", "\n", "c", ""), and))
    }

    @Test fun partsWithSpacesKeptAsTheyAre() {
        assertEquals("2 sessions waiting, Codex is slow and you are signed out",
            Sayings.joined(listOf("2 sessions waiting", "Codex is slow", "you are signed out"), and))
        assertEquals(" a , b and  c ", Sayings.joined(listOf(" a ", "b", " c "), and))
    }

    @Test fun anotherLanguagesWord() {
        assertEquals("a, b et c", Sayings.joined(listOf("a", "b", "c"), " et "))
        assertEquals("eins und zwei", Sayings.joined(listOf("eins", "zwei"), " und "))
        assertEquals("solo", Sayings.joined(listOf("solo"), " y "))
    }
}
