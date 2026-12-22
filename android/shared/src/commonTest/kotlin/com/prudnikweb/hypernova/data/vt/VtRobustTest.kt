package com.prudnikweb.hypernova.data.vt

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Anything at all may arrive; and speed (point 7). */
class VtRobustTest {
    private val pieces = listOf(
        "\u001b", "[", "]", "?", ";", ":", "0", "1", "2", "7", "9", "99999", "h", "l", "m", "H", "J", "K", "L", "M", "P", "@", "X", "r", "S", "T",
        "b", "A", "B", "C", "D", "G", "d", "s", "u", "t", "n", "p", "q", "c", "g", "I", "Z", "$", "!", " ", ">", "(", "#", "\\", "\u0007",
        "\r", "\n", "\t", "\b", "\u000e", "\u000f", "\u0018", "\u009b", "a", "word ", "漢", "é", "\u0301", "👨", "\u200d", "\ufe0f", "🇫", "\ud800",
        "\u001b[", "\u001b]", "\u001bP", "1049", "1047", "2026", "52;c;", "8;;http://x",
    )

    private fun check(vt: VtScreen) {
        val snap = vt.snapshot(evenIfHeld = true)
        assertEquals(vt.rows, snap.screen.size)
        assertTrue(snap.history.size <= 50)
        assertTrue(snap.cursor.col in 0 until vt.cols)
        assertTrue(snap.cursor.row in 0 until vt.rows)
        for (row in snap.screen) {
            assertEquals(vt.cols, row.length)
            for (col in 0 until row.length) {
                // A wide character has its second column, and a second column its character.
                if (row.width(col) == 0) assertEquals(2, row.width(col - 1))
                assertTrue(row.text(col).length <= 64)
            }
        }
        snap.find("a")
        snap.textOf(snap.select(VtPoint(snap.firstLine, 0), VtPoint(snap.endLine - 1, vt.cols - 1)))
        snap.selectWord(VtPoint(snap.screenLine, snap.cursor.col))
    }

    @Test fun randomStreamsNeverThrowOrLeaveTheGrid() {
        repeat(400) { seed ->
            val r = Random(seed)
            val vt = VtScreen(r.nextInt(1, 30), r.nextInt(1, 10), 50, if (r.nextInt(5) == 0) VtWidthRules.Unicode6 else VtWidthRules.Graphemes)
            try {
                repeat(60) {
                    when (r.nextInt(10)) {
                        0 -> vt.resize(r.nextInt(-1, 30), r.nextInt(-1, 10))
                        1 -> vt.feed(r.nextBytes(r.nextInt(40)))
                        else -> vt.feed(buildString { repeat(r.nextInt(30)) { append(pieces.random(r)) } })
                    }
                    check(vt)
                }
            } catch (e: Throwable) {
                throw AssertionError("seed $seed: $e", e)
            }
        }
    }

    @Test fun whatArrivesDoesNotGrowMemory() {
        val vt = VtScreen(80, 24, 100)
        // A title, a clipboard and a sequence that never end, and marks piled on one cell.
        for (start in listOf("\u001b]0;", "\u001b]52;c;", "\u001bP", "\u001b[")) {
            vt.feed(start)
            repeat(200) { vt.feed("1".repeat(65536)) }
            vt.feed("\u0018")
        }
        vt.feed("\u001bce" + "\u0301".repeat(100_000))
        assertTrue(vt.snapshot().screen[0].text(0).length <= 64)
    }

    @Test fun tenMegabytesInAFewSeconds() {
        val line = "\u001b[38;2;215;119;87m●\u001b[0m Read \u001b[1msrc/main.ts\u001b[22m (120 lines) 漢字 ❤️ plain words plain words\r\n" +
            "\u001b[2K\u001b[1G\u001b[48;5;236m+ const x = await thing()\u001b[K\u001b[49m\r\n\u001b[2A\u001b[2B" + "ordinary output of a build step ".repeat(4) + "\r\n"
        val bytes = line.repeat(10_000_000 / line.toByteArray().size + 1).toByteArray()
        val vt = VtScreen(120, 40)
        val began = System.nanoTime()
        var at = 0
        var frames = 0
        while (at < bytes.size) {
            val end = minOf(bytes.size, at + 4093)
            vt.feed(bytes, at, end)
            if (++frames % 8 == 0) vt.snapshot()
            at = end
        }
        val seconds = (System.nanoTime() - began) / 1e9
        assertEquals(5000, vt.snapshot().history.size)
        assertTrue("${bytes.size} bytes took $seconds s", seconds < 20)
    }
}
