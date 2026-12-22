package io.github.ljmerza.nebrio.data.vt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Resize with reflow, the history's limit and the snapshot (point 3). */
class VtResizeTest {
    @Test fun wrappedLinesAreLaidOutAgain() {
        val rig = Rig(10, 4).say("abcdefghijklmnop\r\nsecond\r\n$ ")
        rig.vt.resize(20, 4)
        assertEquals(listOf("abcdefghijklmnop", "second", "$ "), rig.shown)
        assertEquals(2 to 2, rig.at)
        rig.vt.resize(5, 8)
        assertEquals(listOf("abcde", "fghij", "klmno", "p", "secon", "d", "$ "), rig.shown)
        assertEquals(2 to 6, rig.at)
        rig.vt.resize(10, 4)
        assertEquals(emptyList<String>(), rig.history)
        assertEquals(listOf("abcdefghij", "klmnop", "second", "$ "), rig.screen)
        assertEquals(2 to 3, rig.at)
    }

    @Test fun theCursorStaysOnItsText() {
        val rig = Rig(10, 3).say("abcdefghijklm\\e[1;9H")
        rig.vt.resize(4, 6)
        assertEquals(listOf("abcd", "efgh", "ijkl", "m"), rig.shown)
        assertEquals(0 to 2, rig.at)
        rig.say("I")
        assertEquals("Ijkl", rig.screen[2])
    }

    @Test fun aCursorWaitingAtTheEndStaysAfterTheLastCharacter() {
        val rig = Rig(5, 3).say("abcde")
        rig.vt.resize(8, 3)
        assertEquals(5 to 0, rig.at)
        rig.vt.resize(5, 3)
        rig.say("f")
        assertEquals(listOf("abcde", "f"), rig.shown)
    }

    @Test fun aWideCharacterIsNeverSplit() {
        val rig = Rig(6, 3).say("ab漢字cd")
        rig.vt.resize(3, 6)
        assertEquals(listOf("ab", "漢", "字c", "d"), rig.shown)
        rig.vt.resize(10, 3)
        assertEquals(listOf("ab漢字cd"), rig.shown)
    }

    @Test fun fewerRowsKeepTheCursorAndMoreBringTheHistoryBack() {
        val rig = Rig(10, 5).say("1\r\n2\r\n3\r\n4\r\n5")
        rig.vt.resize(10, 2)
        assertEquals(listOf("1", "2", "3"), rig.history)
        assertEquals(listOf("4", "5"), rig.screen)
        rig.vt.resize(10, 4)
        assertEquals(listOf("2", "3", "4", "5"), rig.screen)
        assertEquals(1 to 3, rig.at)
        // Blank rows below the cursor go before anything scrolls away.
        val top = Rig(10, 5).say("1\r\n2")
        top.vt.resize(10, 2)
        assertEquals(emptyList<String>(), top.history)
        assertEquals(listOf("1", "2"), top.screen)
    }

    @Test fun theAlternateScreenIsCutAndTheMainOneReflowed() {
        val rig = Rig(10, 3).say("abcdefghijk\\e[?1049h\\e[Habcdefghij")
        rig.vt.resize(4, 3)
        assertEquals("abcd", rig.screen[0])
        assertEquals("", rig.screen[1])
        rig.say("\\e[?1049l")
        assertEquals(listOf("abcd", "efgh", "ijk"), rig.screen)
        assertEquals(3 to 2, rig.at)
    }

    @Test fun theMainScreenKeepsItsLastLinesWhenNoCursorWasSaved() {
        for (mode in listOf("47", "1047")) {
            val rig = Rig(10, 5).say("1\r\n2\r\n3\r\n4\r\n5\\e[?${mode}h")
            rig.vt.resize(10, 2)
            rig.say("\\e[?${mode}l")
            assertEquals(mode, listOf("4", "5"), rig.screen)
            assertEquals(mode, listOf("1", "2", "3"), rig.history)
        }
    }

    @Test fun afterAResizeTheWholeScreenScrollsAndTabsReachTheNewWidth() {
        val rig = Rig(10, 5).say("\\e[2;3r")
        rig.vt.resize(30, 3)
        rig.say("\\e[3;1Ha\r\n\t\t\tb")
        assertEquals(24, rig.screen[2].indexOf('b'))
        assertEquals(1, rig.history.size)
    }

    @Test fun theHistoryStopsAtItsLimit() {
        assertEquals(5000, run { val vt = VtScreen(10, 3); repeat(6000) { vt.feed("$it\r\n") }; vt.snapshot().history.size })
        val rig = Rig(10, 3, limit = 100)
        repeat(1000) { rig.say("$it\r\n") }
        val snap = rig.snap
        assertEquals(100, snap.history.size)
        assertEquals("898", snap.history.first().text())
        assertEquals(898L, snap.firstLine)
        assertEquals("950", snap.line(950)?.text())
        assertEquals(null, snap.line(10))
    }

    @Test fun rowsOfTheHistoryHoldNoBlankTail() {
        val rig = Rig(200, 2).say("ab\r\n\r\n\r\n")
        assertEquals(2, rig.snap.history[0].length)
        assertEquals(0, rig.snap.history[1].length)
    }

    @Test fun onlyChangedRowsAreNewObjects() {
        val rig = Rig(10, 4).say("a\r\nb\r\nc")
        val one = rig.vt.snapshot()
        rig.say("\\e[2;1HB")
        val two = rig.vt.snapshot()
        assertEquals(listOf(1), two.changed)
        assertSame(one.screen[0], two.screen[0])
        assertNotSame(one.screen[1], two.screen[1])
        assertSame(one.screen[2], two.screen[2])
        // The first one still says what it said.
        assertEquals("b", one.screen[1].text())
        val three = rig.vt.snapshot()
        assertEquals(emptyList<Int>(), three.changed)
        assertSame(two.history, three.history)
    }

    @Test fun aRowThatScrolledIsTheSameObjectInItsNewPlace() {
        val rig = Rig(10, 3).say("a\r\nb\r\nc")
        val one = rig.vt.snapshot()
        rig.say("\r\nd")
        val two = rig.vt.snapshot()
        assertSame(one.screen[1], two.screen[0])
        assertEquals(listOf(0, 1, 2), two.changed)
        assertEquals("a", two.history.single().text())
        rig.say("\r\ne")
        assertSame(two.history[0], rig.vt.snapshot().history[0])
        assertTrue(one.history.isEmpty())
    }
}
