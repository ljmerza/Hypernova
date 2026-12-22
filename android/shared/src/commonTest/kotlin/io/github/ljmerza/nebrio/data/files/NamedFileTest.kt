package io.github.ljmerza.nebrio.data.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the computer's own program may be handed, and a file named with its line. */
class NamedFileTest {
    @Test fun pictureSoundFilmPdfAndPlainTextAreHarmless() {
        for (name in listOf("a.png", "A.JPG", "a.jpeg", "a.gif", "a.webp", "a.bmp", "a.pdf", "a.txt", "notes.log", "README.md", "a.csv", "a.mp3", "a.wav", "a.flac", "a.ogg", "a.m4a", "a.mp4", "a.webm", "a.mkv", "a.mov")) {
            assertTrue("$name", harmlessToOpen(name))
        }
    }

    @Test fun anythingThatCanRunIsNot() {
        for (name in listOf(
            "run.sh", "a.exe", "a.bat", "a.cmd", "a.ps1", "a.py", "a.js", "a.jar", "a.app", "a.command", "a.desktop", "a.lnk", "a.msi", "a.dmg", "a.deb", "a.apk",
            "a.html", "a.htm", "a.svg", "a.xml", "a.docm", "a.xlsm", "a.zip", "a.scr", "a.vbs", "a.url", "a.json", "Makefile", "noextension", ".env", "",
        )) {
            assertFalse("$name", harmlessToOpen(name))
        }
    }

    @Test fun onlyTheLastEndingCounts() {
        assertFalse(harmlessToOpen("report.pdf.exe"))
        assertFalse(harmlessToOpen("holiday.png.sh"))
        assertTrue(harmlessToOpen("archive.tar.gz.txt"))
        assertFalse("a name that ends in a dot has no ending", harmlessToOpen("photo.png."))
        assertFalse("nor one ending in a space", harmlessToOpen("photo.png "))
        assertFalse("a path is judged by its file", harmlessToOpen("/a.png/run.sh"))
    }

    @Test fun aLineIsTakenFromTheEnd() {
        assertEquals("src/a.kt" to 42, splitLine("src/a.kt:42"))
        assertEquals("src/a.kt" to 42, splitLine("src/a.kt:42:7"))
        assertEquals("/home/me/a.kt" to 1, splitLine("/home/me/a.kt:1"))
    }

    @Test fun noLineLeavesTheNameAlone() {
        assertEquals("src/a.kt" to null, splitLine("src/a.kt"))
        assertEquals("C:\\dev\\a.kt" to null, splitLine("C:\\dev\\a.kt"))
        assertEquals("a:b/c.kt" to null, splitLine("a:b/c.kt"))
        assertEquals("a.kt:" to null, splitLine("a.kt:"))
        assertEquals("a.kt:0" to null, splitLine("a.kt:0"))
        assertEquals("a.kt:abc" to null, splitLine("a.kt:abc"))
        assertEquals("a.kt:99999999999" to null, splitLine("a.kt:99999999999"))
    }
}
