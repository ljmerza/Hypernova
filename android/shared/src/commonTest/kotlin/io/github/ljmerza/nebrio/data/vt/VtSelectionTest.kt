package io.github.ljmerza.nebrio.data.vt

import org.junit.Assert.assertEquals
import org.junit.Test

/** Selecting and finding (point 5). */
class VtSelectionTest {
    private fun VtSnapshot.words(s: VtSelection) = textOf(s)

    @Test fun fromCellToCellJoinsWrappedLinesAndDropsBlanksAtTheEnd() {
        val snap = Rig(10, 5).say("abcdefghijklm   \r\nnext  \r\n\r\nlast").snap
        assertEquals("abcdefghijklm\nnext\n\nlast", snap.words(snap.select(VtPoint(0, 0), VtPoint(4, 9))))
        // Either way round, and from the middle.
        assertEquals("ijklm\nne", snap.words(snap.select(VtPoint(3 - 1, 1), VtPoint(0, 8))))
    }

    @Test fun blanksInsideALineStayAlsoAtAWrap() {
        val snap = Rig(5, 4).say("ab   cd").snap
        assertEquals("ab   cd", snap.words(snap.select(VtPoint(0, 0), VtPoint(1, 4))))
    }

    @Test fun aWideCharacterIsTakenWhole() {
        val rig = Rig(5, 4).say("abcd漢e")
        val snap = rig.snap
        // The column it didn't fit in isn't a blank of the line.
        assertEquals("abcd漢e", snap.words(snap.selectLine(VtPoint(0, 0))))
        val half = snap.select(VtPoint(1, 1), VtPoint(1, 2))
        assertEquals(VtPoint(1, 0), half.start)
        assertEquals("漢e", snap.words(half))
        assertEquals(VtPoint(1, 1), snap.select(VtPoint(1, 0), VtPoint(1, 0)).end)
    }

    @Test fun aWord() {
        val snap = Rig(12, 4).say("see https://x.test/a?b=1 (now), done").snap
        fun word(line: Long, col: Int) = snap.words(snap.selectWord(VtPoint(line, col)))
        assertEquals("see", word(0, 1))
        assertEquals("https://x.test/a?b=1", word(0, 6))
        assertEquals("https://x.test/a?b=1", word(1, 3))
        assertEquals("now", word(2, 3))
        assertEquals("(", word(2, 1))
        assertEquals(VtSelection(VtPoint(0, 3), VtPoint(0, 3)), snap.selectWord(VtPoint(0, 3)))
    }

    @Test fun aLineIsTheWholeWrappedOne() {
        val snap = Rig(5, 6).say("one\r\nabcdefghij k\r\ntwo").snap
        val line = snap.selectLine(VtPoint(2, 3))
        assertEquals(VtPoint(1, 0), line.start)
        assertEquals(3L, line.end.line)
        assertEquals("abcdefghij k", snap.words(line))
    }

    @Test fun numbersHoldWhileOldLinesAreDropped() {
        val rig = Rig(10, 2, limit = 3).say("a\r\nb\r\nc\r\nd\r\ne")
        val point = VtPoint(2, 0)
        assertEquals("c", rig.snap.words(rig.snap.selectLine(point)))
        rig.say("\r\nf")
        assertEquals("c", rig.snap.words(rig.snap.selectLine(point)))
        rig.say("\r\ng")
        assertEquals("", rig.snap.words(rig.snap.selectLine(VtPoint(1, 0))))
    }

    @Test fun findingOverTheHistoryAndAcrossWraps() {
        val rig = Rig(6, 3).say("Needle one\r\nxx\r\nhay needle 漢needle\r\n1\r\n2\r\n3")
        val snap = rig.snap
        val found = snap.find("needle")
        assertEquals(listOf("Needle", "needle", "needle"), found.map { snap.textOf(it) })
        assertEquals(VtPoint(0, 0), found[0].start)
        assertEquals(VtPoint(3, 4), found[1].start)
        assertEquals(VtPoint(4, 3), found[1].end)
        assertEquals(2, snap.find("needle", ignoreCase = false).size)
        assertEquals("漢n", snap.textOf(snap.find("漢n").single()))
        assertEquals(emptyList<VtSelection>(), snap.find(""))
        assertEquals(emptyList<VtSelection>(), snap.find("one\nxx"))
    }
}
