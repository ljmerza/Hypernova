package com.prudnikweb.hypernova.data.files

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DownloadHelpersTest {
    @Test
    fun writePlaces() {
        assertEquals(WritePlace(0, 100), writePlaceFor(200, 0, null, 100))
        assertEquals(WritePlace(0, 100), writePlaceFor(200, 50, "bytes 50-99/100", 100))
        assertEquals(WritePlace(50, 100), writePlaceFor(206, 50, "bytes 50-99/100", 50))
        assertEquals(WritePlace(50, 80), writePlaceFor(206, 50, "bytes 50-79/*", 30))
        assertNull(writePlaceFor(206, 40, "bytes 50-99/100", 50))
        assertNull(writePlaceFor(206, 50, null, 50))
        assertNull(writePlaceFor(206, 50, "items 50-99/100", 50))
        assertNull(writePlaceFor(206, 50, "bytes */100", 50))
    }

    @Test
    fun cacheFolderNames() {
        val a = cacheFolderName("server-1:/home/me/a.txt")
        assertEquals(8, a.length)
        assertTrue(a.all { it in "0123456789abcdef" })
        assertEquals(a, cacheFolderName("server-1:/home/me/a.txt"))
        assertFalse(a == cacheFolderName("server-1:/home/me/b.txt"))
        assertEquals(8, cacheFolderName("").length)
    }

    @Test
    fun cleanFileNames() {
        assertEquals("c.txt", cleanFileName("/a/b/c.txt"))
        assertEquals("c.txt", cleanFileName("C:\\a\\c.txt"))
        assertEquals("a_b_c_d_e_f_g_.txt", cleanFileName("a:b*c?d\"e<f>g|.txt"))
        assertEquals("a_b", cleanFileName("a\u0001b"))
        assertEquals("name", cleanFileName("  name  "))
        assertEquals("name", cleanFileName("..name.."))
        assertEquals("file", cleanFileName(""))
        assertEquals("file", cleanFileName(" . . "))
        assertEquals("file", cleanFileName("dir/"))
        // NFC: e + combining acute becomes é.
        assertEquals("\u00e9.txt", cleanFileName("e\u0301.txt"))

        val long = "x".repeat(200) + ".txt"
        val cut = cleanFileName(long)
        assertEquals(120, cut.length)
        assertTrue(cut.endsWith(".txt"))

        val longExt = "x".repeat(200) + ".averyverylongext"
        assertEquals(120, cleanFileName(longExt).length)
        assertEquals("x".repeat(120), cleanFileName(longExt))

        // A surrogate pair straddling the cut is dropped whole.
        val emoji = "\uD83D\uDE00"
        val tricky = "x".repeat(115) + emoji + "y".repeat(50) + ".txt"
        val cleaned = cleanFileName(tricky)
        assertTrue(cleaned.endsWith(".txt"))
        assertEquals("x".repeat(115) + ".txt", cleaned)
        val tricky2 = "x".repeat(114) + emoji + "y".repeat(50) + ".txt"
        assertEquals("x".repeat(114) + emoji + ".txt", cleanFileName(tricky2))
    }

    @Test
    fun typesForHandOff() {
        assertEquals("text/x-kotlin", typeForHandOff("a.kt", "text/x-kotlin"))
        assertEquals("application/pdf", typeForHandOff("a.PDF", null))
        assertEquals("application/pdf", typeForHandOff("a.pdf", "application/octet-stream"))
        assertEquals("application/pdf", typeForHandOff("a.pdf", "  "))
        val expected = mapOf(
            "zip" to "application/zip", "gz" to "application/gzip", "tar" to "application/x-tar",
            "json" to "application/json", "csv" to "text/csv", "txt" to "text/plain", "md" to "text/markdown",
            "html" to "text/html", "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg",
            "gif" to "image/gif", "webp" to "image/webp", "svg" to "image/svg+xml", "mp4" to "video/mp4",
            "mov" to "video/quicktime", "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "wav" to "audio/wav",
            "doc" to "application/msword", "xls" to "application/vnd.ms-excel", "ppt" to "application/vnd.ms-powerpoint",
            "apk" to "application/vnd.android.package-archive",
        )
        for ((ext, type) in expected) assertEquals(type, typeForHandOff("f.$ext", null), ext)
        for (ext in listOf("docx", "xlsx", "pptx")) assertTrue(typeForHandOff("f.$ext", null).startsWith("application/vnd.openxmlformats"))
        assertEquals("application/octet-stream", typeForHandOff("f.unknownext", null))
        assertEquals("application/octet-stream", typeForHandOff("Makefile", null))
    }

    @Test
    fun previews() {
        for (ext in "pdf doc docx xls xlsx ppt pptx pages numbers key zip gz tgz tar 7z rar mp4 mov mkv avi webm mp3 m4a wav flac aac dmg pkg apk aab jar exe iso sqlite db".split(" ")) {
            assertFalse(hasPreview("f.$ext"), ext)
            assertFalse(hasPreview("F." + ext.uppercase()), ext)
        }
        assertTrue(hasPreview("README"))
        assertTrue(hasPreview("a.txt"))
        assertTrue(hasPreview("a.png"))
        assertTrue(hasPreview("a.md"))
    }

    @Test
    fun fileKinds() {
        assertTrue(looksLikePicture("x", "image/png"))
        assertFalse(looksLikePicture("x", "image/svg+xml"))
        assertTrue(looksLikePicture("a.JPG", null))
        assertTrue(looksLikePicture("a.heic", "application/octet-stream"))
        assertFalse(looksLikePicture("a.svg", null))
        assertTrue(looksBinary(byteArrayOf(1, 2, 0, 3)))
        assertFalse(looksBinary(ByteArray(5000) { if (it == 4096) 0 else 65 }))
        assertTrue(looksBinary(ByteArray(5000) { if (it == 4095) 0 else 65 }))
        assertTrue(hasReadingView("a.MD"))
        assertTrue(hasReadingView("a.Markdown"))
        assertFalse(hasReadingView("a.txt"))
        val t = textPreviewOf("a\tb\r\nc\n".toByteArray())
        assertEquals(listOf("a    b", "c"), t.lines)
        assertFalse(t.cutOff)
        val big = textPreviewOf(ByteArray(TEXT_LIMIT_BYTES + 10) { 'a'.code.toByte() })
        assertTrue(big.cutOff)
        assertEquals(TEXT_LIMIT_BYTES, big.text.length)
    }

    @Test
    fun sweeping() {
        val root = Files.createTempDirectory("sweep").toFile()
        val now = 100L * 24 * 3_600_000L
        val oldDir = File(root, "aaaa1111").apply { mkdirs() }
        val old = File(oldDir, "old.bin").apply { writeText("x"); setLastModified(now - 25 * 3_600_000L) }
        val keepDir = File(root, "bbbb2222").apply { mkdirs() }
        val fresh = File(keepDir, "fresh.bin").apply { writeText("x"); setLastModified(now - 3_600_000L) }
        val staleInKeep = File(keepDir, "stale.part").apply { writeText("x"); setLastModified(now - 48 * 3_600_000L) }
        val emptyDir = File(root, "empty").apply { mkdirs() }
        sweepDownloads(root, now)
        assertFalse(old.exists())
        assertFalse(oldDir.exists())
        assertTrue(fresh.exists())
        assertFalse(staleInKeep.exists())
        assertFalse(emptyDir.exists())
        assertTrue(root.exists())
        // A shorter age limit.
        sweepDownloads(root, now, maxAgeMs = 1000)
        assertFalse(fresh.exists())
        // A missing folder does nothing.
        sweepDownloads(File(root, "missing"), now)
        root.deleteRecursively()
    }
}
