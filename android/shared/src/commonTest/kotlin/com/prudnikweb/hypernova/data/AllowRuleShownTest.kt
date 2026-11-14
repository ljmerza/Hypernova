package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Security rule 4 (the masker never leaks across its cut) and every step of shown. */
class AllowRuleShownTest {
    private val m = "•••"
    private val window = Secrets.WINDOW
    private val tail = 420

    /** Exactly [n] characters of lowercase words and single spaces, nothing masked. */
    private fun words(n: Int): String {
        val b = StringBuilder()
        val list = listOf("amber", "birch", "cedar", "delta", "ember", "fjord", "grove", "harbor", "of", "the")
        var i = 0
        while (b.length < n) {
            if (b.isNotEmpty()) b.append(' ')
            b.append(list[i % list.size])
            i += 3
        }
        return b.substring(0, n)
    }

    @Test
    fun shownWindowIsDetailMaxPlus200() {
        assertEquals(600, Secrets.WINDOW)
        assertEquals(400, AllowRule.DETAIL_MAX)
    }

    @Test
    fun shownStep1ShortTextComesBackMasked() {
        assertEquals("hello", Secrets.shown("hello", command = false))
        assertEquals("", Secrets.shown("", command = true))
        assertEquals("curl -u $m https://a", Secrets.shown("curl -u a:b https://a", command = false))
        assertEquals("DB_PASSWORD=$m", Secrets.shown("DB_PASSWORD=letmein", command = true))
        assertEquals("DB_PASSWORD=letmein", Secrets.shown("DB_PASSWORD=letmein", command = false))
    }

    @Test
    fun shownStep3ExactlyWindowLongComesBackWhole() {
        val s = words(window)
        assertEquals(s, Secrets.shown(s, true))
    }

    @Test
    fun shownStep3MaskedShorterThanWindowComesBackWhole() {
        val key = "sk-" + "a1".repeat(60)
        val s = "use $key " + words(window + 50 - key.length - 5)
        assertEquals(window + 50, s.length)
        val want = "use $m " + s.substring(4 + key.length + 1)
        assertTrue(want.length <= window)
        assertEquals(want, Secrets.shown(s, false))
    }

    @Test
    fun shownStep4CutsBackToLastWhitespace() {
        val s = "x".repeat(500) + " " + "y".repeat(200)
        assertEquals("x".repeat(500), Secrets.shown(s, false))
        val w = words(window + 1)
        val got = Secrets.shown(w, false)
        assertTrue(got.length < window)
        assertEquals(w.substring(0, w.lastIndexOf(' ', window - 1)), got)
    }

    @Test
    fun shownStep4NotBackPastHalf() {
        val s = "x".repeat(299) + " " + "y".repeat(400)
        assertEquals(s.substring(0, window), Secrets.shown(s, false))
        // At exactly half, it cuts there.
        val half = "x".repeat(300) + " " + "y".repeat(400)
        assertEquals("x".repeat(300), Secrets.shown(half, false))
    }

    @Test
    fun shownStep4OddLengthHalfRoundsDown() {
        // M is one shorter than the slice (a four-character value became three bullets), so L = 599 and
        // the last whitespace at 299 = 599 / 2 rounded down is far enough on to cut at.
        val s = "x".repeat(299) + " " + "y".repeat(690) + " DB_PASSWORD=abcd " + "z".repeat(200)
        assertTrue(s.length > window + tail)
        assertEquals("x".repeat(299), Secrets.shown(s, true))
    }

    @Test
    fun shownStep2TextLongerThanWindowPlusTail() {
        val s = "word ".repeat(400)
        // M is the first 1020 characters, unmasked; L = 600; the last space before 600 is at 599.
        assertEquals(s.substring(0, 599), Secrets.shown(s, false))
        // L is M's length minus TAIL: masking in the slice moves the cut back.
        val key = "sk-" + "a1".repeat(50) // 103 characters become 3
        val k = "use $key " + "word ".repeat(400)
        val masked = "use $m " + "word ".repeat(400)
        val l = (window + tail - 100) - tail // 500
        val kept = masked.substring(0, l)
        assertEquals(kept.substring(0, kept.lastIndexOf(' ')), Secrets.shown(k, false))
    }

    @Test
    fun shownStep2KeepsNothingWhenMaskingShrinksBelowTail() {
        // The slice is all one key: M is three bullets, L = max(0, 3 - 420) = 0.
        val s = "sk-" + "a".repeat(2000)
        assertEquals("", Secrets.shown(s, false))
    }

    @Test
    fun securityRule4CredentialStraddlingTheSliceEndIsNeverShown() {
        val secretParts = listOf("ops:k9", "Q7zXw")
        for (start in (window - 40)..(window + tail + 20)) {
            for (command in listOf(true, false)) {
                val head = "curl -d '"
                val fill = words(start - head.length - 6)
                val s = head + fill + "' -u " + "\"ops:k9 Q7zXw\"" + " https://a " + words(800)
                val got = Secrets.shown(s, command)
                for (part in secretParts) assertFalse("at $start: $got", got.contains(part))
                assertTrue(got.length <= window)
            }
        }
    }

    @Test
    fun securityRule4KeyValueStraddlingTheWindowIsNeverShown() {
        for (start in (window - 30)..(window + 30)) {
            val s = words(start) + " password=Zx9fQ2mLk8Pq77 " + words(700)
            for (command in listOf(true, false)) {
                val got = Secrets.shown(s, command)
                assertFalse("at $start: $got", got.contains("Zx9"))
                assertFalse(got.contains("Pq77"))
                assertFalse(got.contains("Lk8"))
            }
        }
    }

    @Test
    fun securityRule4KeyCutBySliceIsDroppedNotShownHalf() {
        // The key crosses the slice's end: the slice holds only part of it, which no rule recognises.
        // Nothing from that part reaches the output.
        for (offset in -25..5) {
            val before = window + tail + offset
            val s = words(before - 1) + " ghp_aB3dE6gH9jK2mN5pQ8sT1vW4xY7zA0bC3dE6 " + words(300)
            val got = Secrets.shown(s, true)
            assertFalse(got.contains("ghp_"))
            assertFalse(got.contains("aB3dE6"))
        }
    }

    @Test
    fun securityRule4NeverLongerThanWindow() {
        val units = listOf("word ", "x", "a1 ", "sk-abcdefghijklmnopqrstuvwxyz ", "token=abc ", "curl -u 'a b' ", " ")
        for (unit in units) {
            for (n in (0..1300 step 7) + ((window - 5)..(window + 5)) + ((window + tail - 5)..(window + tail + 5))) {
                val b = StringBuilder()
                while (b.length < n) b.append(unit)
                val s = b.substring(0, n)
                for (command in listOf(true, false)) {
                    val got = Secrets.shown(s, command)
                    assertTrue("${got.length} for ${s.length} of '$unit'", got.length <= window)
                    if (s.length <= window && !command && unit == "word ") assertEquals(s, got)
                }
            }
        }
    }

    @Test
    fun securityRule4MegabyteIsOnlyMaskedAtItsStart() {
        val s = "word ".repeat(200_000) + "sk-" + "a".repeat(40)
        val got = Secrets.shown(s, true)
        assertEquals(s.substring(0, 599), got)
    }
}
