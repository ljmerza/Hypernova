package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelWordsFuzzyTest {
    private fun w(word: String, text: String): Int = Loose.termHit(word, text) ?: throw AssertionError("\"$word\" should match \"$text\"")

    private fun above(word: String, better: String, worse: String) {
        val a = w(word, better)
        val b = w(word, worse)
        assertTrue("$word: \"$better\" ($a) should beat \"$worse\" ($b)", a > b)
    }

    private fun strong(word: String, text: String) = assertTrue("$word in $text", w(word, text) >= Loose.SURE)

    private fun weak(word: String, text: String) {
        val s = w(word, text)
        assertTrue("$word in $text: $s", s >= 1 && s < Loose.SURE)
    }

    @Test fun strongIsAboveOne() = assertTrue(Loose.SURE > 1)

    @Test fun words() {
        assertEquals(listOf("lisbon", "trip"), Loose.split("  Lisbon   TRIP "))
        assertEquals(emptyList<String>(), Loose.split(""))
        assertEquals(emptyList<String>(), Loose.split("   \t \n"))
        assertEquals(listOf("a", "b", "c"), Loose.split("a\tb\nc"))
        assertEquals(listOf("one"), Loose.split("ONE"))
    }

    @Test fun missingOrOutOfOrderIsNull() {
        assertNull(Loose.termHit("xyz", "lisbon"))
        assertNull(Loose.termHit("nsl", "lisbon"))
        assertNull(Loose.termHit("lisbonn", "lisbon"))
        assertNull(Loose.termHit("a", ""))
        assertNull(Loose.termHit("ba", "ab"))
    }

    @Test fun eachKindOutranksTheNext() {
        val exact = w("trip", "trip")
        val prefix = w("trip", "tripod")
        val wordStart = w("trip", "lisbon-trip")
        val inside = w("trip", "lisbontrip")
        val letters = w("trip", "t-r-i-p")
        assertTrue(exact > prefix)
        assertTrue(prefix > wordStart)
        assertTrue(wordStart > inside)
        assertTrue(inside > letters)
        assertTrue(inside >= Loose.SURE)
        assertTrue(letters < Loose.SURE)
    }

    @Test fun kindsHoldAcrossWorstAndBestCases() {
        val longTail = "trip" + "x".repeat(500)
        val farStart = "x".repeat(500) + " trip"
        val farInside = "x".repeat(500) + "trip"
        assertTrue(w("trip", longTail) > w("trip", "a trip"))
        assertTrue(w("trip", farStart) > w("trip", "atrip"))
        assertTrue(w("trip", farInside) > w("trip", "tr-ip"))
        assertTrue(w("trip", "trip") > w("trip", "tripx"))
    }

    @Test fun prefixFewerLeftIsBetter() {
        above("lis", "lisb", "lisbon")
        above("lis", "lisbon", "lisbon trip")
    }

    @Test fun wordStartNearerIsBetter() {
        above("trip", "a trip", "abc trip")
        above("trip", "x/trip/abcdef", "xyz/abc/trip")
    }

    @Test fun insideNearerIsBetter() {
        above("trip", "atrip", "abctrip")
        above("on", "bon", "lisbon")
    }

    @Test fun laterWordStartBeatsEarlierInside() {
        // "trip" first appears inside a word, then at a word start: kind 3.
        above("trip", "atrip trip", "atrip")
    }

    @Test fun eachSeparatorStartsAWord() {
        val inside = w("trip", "xtrip")
        for (sep in listOf(" ", "-", "_", ".", "/", ":", "~")) {
            val s = w("trip", "x${sep}trip")
            assertTrue("separator '$sep'", s > inside)
        }
        assertTrue(w("trip", "travel/lisbon-trip") > w("trip", "travellisbontrip"))
    }

    @Test fun camelCaseStartsAWord() {
        assertTrue(w("trip", "myTripNotes") > w("trip", "mytripnotes"))
        // Upper case after upper case is not a word start.
        assertEquals(w("trip", "XTRIP"), w("trip", "xtrip"))
        assertTrue(w("trip", "xTRIP") > w("trip", "XTRIP"))
        // Digit before upper case is not a word start either.
        assertEquals(w("trip", "1Trip"), w("trip", "1trip"))
    }

    @Test fun lettersOnlyStayBelowStrongAndAtLeastOne() {
        weak("lsb", "lisbon")
        weak("ab", "a" + "x".repeat(100_000) + "b")
        val longWord = "ab".repeat(200)
        val longText = longWord.toCharArray().joinToString("-")
        weak(longWord, longText)
        val spaced = longWord.toCharArray().joinToString("Q")
        weak(longWord, spaced)
        weak("ace", "abcde")
    }

    @Test fun closerAndNeighbouringLettersScoreHigher() {
        above("lsb", "lsxb", "lxxxsxxxb")
        above("abc", "abxc", "axbxc")
        above("abc", "xxabxc", "xxaxbxxc")
    }

    @Test fun wordStartLettersScoreHigher() {
        above("ln", "l-n", "lxn")
        above("ln", "x lyyy nz", "xxlyyynz")
    }

    @Test fun lettersMatchedAsEarlyAsTheyCan() {
        // 'b' is taken at 2, not at the tighter 10, so the tail adds nothing.
        assertEquals(w("abc", "axbxxxxxc"), w("abc", "axbxxxxxcxbc"))
    }

    @Test fun caseIsSetAside() {
        assertEquals(w("lisbon", "lisbon"), w("lisbon", "LISBON"))
        assertEquals(w("lis", "lisbon"), w("lis", "LisBon"))
        strong("trip", "TRAVEL/LISBON-TRIP")
        assertNotNull(Loose.termHit("lsb", "LiSBoN"))
    }

    @Test fun scoreSums() {
        assertEquals(0, Loose.rate("", "anything"))
        assertEquals(0, Loose.rate("   ", ""))
        assertNull(Loose.rate("lisbon zzz", "travel/lisbon-trip"))
        val text = "travel/lisbon-trip"
        assertEquals(w("lisbon", text) + w("trip", text), Loose.rate("  Lisbon TRIP ", text))
        assertEquals(w("travel", text), Loose.rate("TRAVEL", text))
    }

    @Test fun keepStrongMixed() {
        val s = Loose.SURE
        val got = Loose.sureOnly(listOf("a" to 5, "b" to s, "c" to s - 1, "d" to s * 3, "e" to 1))
        assertEquals(listOf("b", "d"), got)
    }

    @Test fun keepStrongAllStrongKeepsOrder() {
        val s = Loose.SURE
        assertEquals(listOf("z", "a", "m"), Loose.sureOnly(listOf("z" to s, "a" to s * 4, "m" to s + 1)))
    }

    @Test fun keepStrongAllWeakKeepsAll() {
        assertEquals(listOf(3, 1, 2), Loose.sureOnly(listOf(3 to 1, 1 to 50, 2 to Loose.SURE - 1)))
        assertEquals(emptyList<String>(), Loose.sureOnly(emptyList<Pair<String, Int>>()))
    }

    @Test fun realisticRanking() {
        val names = listOf("travel/lisbon-trip", "lisbon", "notes/lsb", "my-lisbon-notes", "elisbonx")
        val scored = names.mapNotNull { n -> Loose.rate("lisbon", n)?.let { n to it } }
        val sorted = scored.sortedByDescending { it.second }.map { it.first }
        assertEquals(listOf("lisbon", "my-lisbon-notes", "travel/lisbon-trip", "elisbonx"), sorted)
    }
}
