package com.prudnikweb.hypernova.data.vt

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Screens real Claude Code drew, recorded by the daemon's tests (daemon/test/fixtures): each stream
 * beside what the daemon's own reader, a headless xterm, made of it.
 */
class VtRecordedTest {
    private fun fixture(name: String): ByteArray = File("../../daemon/test/fixtures/$name").readBytes()

    private fun compare(stream: String, expected: List<String>, cols: Int, rows: Int, onPty: Boolean = false) {
        val bytes = fixture(stream)
        for (step in listOf(bytes.size, 1, 7)) {
            val vt = VtScreen(cols, rows)
            // What the program wrote, before its terminal made every LF a CR LF.
            if (onPty) vt.feed("\u001b[20h")
            for (at in bytes.indices step step) vt.feed(bytes, at, minOf(bytes.size, at + step))
            val shown = vt.snapshot(evenIfHeld = true).screen.map { it.text().trimEnd() }.dropLastWhile { it.isEmpty() }
            assertEquals("$stream in pieces of $step", expected.joinToString("\n") { it.trimEnd() }, shown.joinToString("\n"))
        }
    }

    private fun compare(stream: String, read: String, cols: Int, rows: Int) =
        compare(stream, String(fixture(read)).split('\n').map { it.trimEnd() }.dropLastWhile { it.isEmpty() }, cols, rows)

    @Test fun aHoldersSnapshotWithAPromptSuggestion() {
        compare("suggestion-screens/box-2.1.322.ansi", "suggestion-screens/box-2.1.322.txt", 100, 34)
        // As the daemon's test reads it: the box's first letter is inverse and the rest dim.
        val vt = VtScreen(100, 34)
        vt.feed(fixture("suggestion-screens/box-2.1.322.ansi"))
        val row = vt.snapshot().screen.first { it.text().startsWith("❯\u00a0check") }
        assertEquals(true, row.style(2).inverse)
        assertEquals(false, row.style(2).dim)
        assertEquals(true, row.style(3).dim)
    }

    @Test fun aHoldersSnapshotWithARecapAtAPhonesSize() =
        compare("suggestion-screens/recap-84x59-2.1.322.ansi", "suggestion-screens/recap-84x59-2.1.322.txt", 84, 59)

    /**
     * Its `.txt` beside it is another moment of the animation, so what's held here is what the daemon's reader
     * (@xterm/headless) makes of these very bytes.
     */
    @Test fun claudesOwnOutputAsItCameFromItsTerminal() = compare(
        "setup-token-screens/opening-2.1.340.raw",
        listOf(
            "",
            " ✶",
            "",
            " *",
            "",
            " ✢",
            "",
            " ·",
            "",
            " ✢",
            "",
            " *",
            "",
            " ✻",
            "",
            " ✽",
            "",
            " ✻",
            "",
            " ✶",
            "",
            " *",
            "",
            " ✢",
            "",
            " ·",
            "",
            " Browser didn't open? Use the URL below to sign in (c to copy)",
            "",
            "",
            "",
            "https://claude.ai/oauth/authorize?FAKEfakeFAKEfakeFAKEfakeFAKEfakeFAKEfake0000",
            "",
            "",
            "",
            " Paste code here if prompted",
            "",
            " >  ",
        ),
        100, 40, onPty = true,
    )
}
