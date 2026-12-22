package com.prudnikweb.hypernova.data.vt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Printing and C0 (point 2). */
class VtPrintTest {
    @Test fun theLastColumnWaitsBeforeWrapping() {
        val rig = Rig(5, 3).say("abcde")
        assertEquals(4 to 0, rig.at)
        assertFalse(rig.snap.screen[0].wrapped)
        rig.say("f")
        assertEquals(listOf("abcde", "f"), rig.shown)
        assertTrue(rig.snap.screen[0].wrapped)
        assertEquals(1 to 1, rig.at)
    }

    @Test fun aReturnWhileWaitingStaysOnTheLine() {
        assertEquals(listOf("abcde", "x"), Rig(5, 3).say("abcde\r\nx").shown)
        assertEquals(listOf("Xbcde"), Rig(5, 3).say("abcde\rX").shown)
        assertEquals(listOf("abcXe"), Rig(5, 3).say("abcde\bX").shown)
    }

    @Test fun withoutAutowrapTheLastColumnIsOverwritten() {
        assertEquals(listOf("abcdg"), Rig(5, 3).say("\\e[?7labcdefg").shown)
    }

    @Test fun aWideCharacterTakesTwoColumnsAndWrapsWhole() {
        val rig = Rig(5, 3).say("漢字")
        assertEquals(2, rig.snap.screen[0].width(0))
        assertEquals(0, rig.snap.screen[0].width(1))
        assertEquals("字", rig.snap.screen[0].text(2))
        assertEquals(4 to 0, rig.at)
        rig.say("語")
        assertEquals(listOf("漢字", "語"), rig.shown)
        assertTrue(rig.snap.screen[0].wrapped)
    }

    @Test fun writingOverHalfOfAWideCharacterBlanksTheOtherHalf() {
        assertEquals(" x", Rig().say("漢\\e[2Gx").screen[0])
        assertEquals("x", Rig().say("漢\\e[1Gx").screen[0])
        assertEquals(1, Rig().say("漢\\e[1Gx").snap.screen[0].width(0))
    }

    @Test fun combiningMarksAndEmojiSequencesAreOneCell() {
        for ((text, width) in listOf(
            "é" to 1, "❤️" to 2, "👨‍👩‍👧" to 2, "👋🏽" to 2, "🇫🇷" to 2, "1️⃣" to 2, "한" to 2, "🚀" to 2, "✻" to 1, "⏺" to 1,
        )) {
            val rig = Rig().say(text)
            assertEquals(text, text, rig.snap.screen[0].text(0))
            assertEquals(text, width to 0, rig.at)
        }
        // Two flags are two, not one long one.
        assertEquals(4 to 0, Rig().say("🇫🇷🇫🇷").at)
        // A mark with nothing before it on the row still takes no other row's cell.
        assertEquals(listOf("ab", "c"), Rig().say("ab\r\n\u0301c").shown.map { it.replace("\u0301", "") })
        // A mark after the last column joins the character there.
        assertEquals("é", Rig(2, 2).say("aé").snap.screen[0].text(1))
    }

    @Test fun theOlderWidthsCountEmojiAsOne() {
        assertEquals(1 to 0, Rig(widths = VtWidthRules.Unicode6).say("🚀").at)
        assertEquals(2 to 0, Rig(widths = VtWidthRules.Unicode6).say("漢").at)
    }

    @Test fun tabsBackspaceBellAndLineFeeds() {
        val rig = Rig(20, 5).say("a\tb\u0007\nc\u000bd\u000ce\b\bf")
        assertEquals(listOf("a       b", "         c", "          d", "          fe"), rig.shown)
        assertEquals(listOf<VtEvent>(VtEvent.Bell), rig.events)
    }

    @Test fun shiftOutDrawsLines() {
        assertEquals("┌─┐│qx", Rig().say("\\e(0lqkx\\e(Bqx").screen[0])
        assertEquals("a─a", Rig().say("\\e)0a\u000eq\u000fa").screen[0])
    }
}
