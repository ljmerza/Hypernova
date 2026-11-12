package com.prudnikweb.hypernova.data.share

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShareCopierTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val root: File get() = File(temp.root, "shared")

    /** A stream that remembers being closed. */
    private class Tracked(bytes: ByteArray) : InputStream() {
        private val inner = ByteArrayInputStream(bytes)
        var closed = false
        override fun read(): Int = inner.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len)
        override fun close() { closed = true }
    }

    private class Failing(private val after: Int) : InputStream() {
        var closed = false
        private var given = 0
        override fun read(): Int {
            if (given >= after) throw IOException("gone")
            given++
            return 'x'.code
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (given >= after) throw IOException("gone")
            val n = minOf(len, after - given)
            for (i in 0 until n) b[off + i] = 'x'.code.toByte()
            given += n
            return n
        }
        override fun close() { closed = true }
    }

    private fun source(name: String, bytes: ByteArray, size: Long = bytes.size.toLong(), photo: Boolean = false) =
        ShareSource(name, size, photo) { ByteArrayInputStream(bytes) }

    private fun foldersUnderRoot(): List<File> = root.listFiles()?.toList().orEmpty()

    @Test
    fun copiesBytesAndName() {
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        val result = ShareCopier.copy(root, listOf(source("report.pdf", bytes)), maxBytes = 1_000_000)
        assertEquals(0, result.failed)
        assertEquals(0, result.tooBig)
        val file = result.files.single()
        assertEquals("report.pdf", file.name)
        assertContentEquals(bytes, file.readBytes())
        val folder = file.parentFile
        assertEquals(root.canonicalFile, folder.parentFile.canonicalFile)
        assertTrue(Regex("[A-Za-z0-9]{8}").matches(folder.name), folder.name)
    }

    @Test
    fun eachSourceInItsOwnFolderEvenWithTheSameName() {
        val result = ShareCopier.copy(root, listOf(source("a.txt", byteArrayOf(1)), source("a.txt", byteArrayOf(2))), 10)
        assertEquals(2, result.files.size)
        assertTrue(result.files[0].parentFile != result.files[1].parentFile)
        assertContentEquals(byteArrayOf(1), result.files[0].readBytes())
        assertContentEquals(byteArrayOf(2), result.files[1].readBytes())
    }

    @Test
    fun nameRules() {
        val long = "x".repeat(150)
        val names = listOf("a/b/c.txt", "..\\up\\x", long, "", "   ", ".", "..", "ok.png")
        val result = ShareCopier.copy(root, names.map { source(it, byteArrayOf(7)) }, 10)
        assertEquals(0, result.failed)
        assertEquals(
            listOf("a_b_c.txt", ".._up_x", "x".repeat(120), "file", "file", "file", "file", "ok.png"),
            result.files.map { it.name },
        )
    }

    @Test
    fun slashesBecomeUnderscoresThenCut() {
        assertEquals("a_b", ShareCopier.safeFileName("a/b"))
        assertEquals("a_b", ShareCopier.safeFileName("a\\b"))
        assertEquals("_._", ShareCopier.safeFileName("/./"))
        assertEquals("...", ShareCopier.safeFileName("..."))
        assertEquals(120, ShareCopier.safeFileName("/".repeat(300)).length)
        assertEquals("file", ShareCopier.safeFileName("\t"))
    }

    @Test
    fun tooBigByStatedSizeNeverOpened() {
        var opened = false
        val result = ShareCopier.copy(root, listOf(ShareSource("big.zip", 101, false) { opened = true; ByteArrayInputStream(ByteArray(1)) }), 100)
        assertFalse(opened)
        assertEquals(1, result.tooBig)
        assertEquals(0, result.failed)
        assertEquals(emptyList(), result.files)
        assertEquals(emptyList(), foldersUnderRoot())
    }

    @Test
    fun exactlyMaxIsFine() {
        val result = ShareCopier.copy(root, listOf(source("edge", ByteArray(100))), 100)
        assertEquals(1, result.files.size)
        assertEquals(0, result.tooBig)
    }

    @Test
    fun tooBigByBytesReadLeavesNoFolder() {
        val stream = Tracked(ByteArray(300_000))
        val result = ShareCopier.copy(root, listOf(ShareSource("liar.bin", 10, false) { stream }), 200_000)
        assertEquals(1, result.tooBig)
        assertEquals(0, result.failed)
        assertEquals(emptyList(), result.files)
        assertEquals(emptyList(), foldersUnderRoot())
        assertTrue(stream.closed)
    }

    @Test
    fun unknownSizeIsCopied() {
        val result = ShareCopier.copy(root, listOf(source("u", ByteArray(50), size = -1)), 100)
        assertEquals(1, result.files.size)
    }

    @Test
    fun photosNeverTooBig() {
        val bytes = ByteArray(5_000) { 3 }
        val result = ShareCopier.copy(root, listOf(source("big.jpg", bytes, size = 1_000_000, photo = true)), 10)
        assertEquals(0, result.tooBig)
        assertContentEquals(bytes, result.files.single().readBytes())
    }

    @Test
    fun nullStreamFailsAndLeavesNoFolder() {
        val result = ShareCopier.copy(root, listOf(ShareSource("gone", 1, false) { null }), 10)
        assertEquals(1, result.failed)
        assertEquals(emptyList(), result.files)
        assertEquals(emptyList(), foldersUnderRoot())
    }

    @Test
    fun exceptionOpeningFails() {
        val result = ShareCopier.copy(root, listOf(ShareSource("denied", 1, false) { throw SecurityException("no") }), 10)
        assertEquals(1, result.failed)
        assertEquals(emptyList(), foldersUnderRoot())
    }

    @Test
    fun exceptionReadingFailsClosesAndLeavesNoFolder() {
        val stream = Failing(after = 70_000)
        val result = ShareCopier.copy(root, listOf(ShareSource("half", -1, true) { stream }), 10)
        assertEquals(1, result.failed)
        assertEquals(0, result.tooBig)
        assertTrue(stream.closed)
        assertEquals(emptyList(), foldersUnderRoot())
    }

    @Test
    fun writeFailureCounted() {
        // The root is a file: no folder can be made under it.
        temp.root.mkdirs()
        val notAFolder = File(temp.root, "plain").apply { writeText("x") }
        val stream = Tracked(ByteArray(3))
        val result = ShareCopier.copy(notAFolder, listOf(ShareSource("a", 3, false) { stream }), 10)
        assertEquals(1, result.failed)
        assertEquals(emptyList(), result.files)
    }

    @Test
    fun orderAndCountsMixed() {
        val streams = mutableListOf<Tracked>()
        fun tracked(name: String, n: Int, photo: Boolean = false) =
            ShareSource(name, n.toLong(), photo) { Tracked(ByteArray(n) { 1 }).also { streams += it } }
        val sources = listOf(
            tracked("one", 5),
            ShareSource("bad", 1, false) { null },
            tracked("two", 6),
            ShareSource("huge", 1_000, false) { error("never") },
            tracked("three.jpg", 2_000, photo = true),
            ShareSource("throws", 1, false) { throw IOException() },
        )
        val result = ShareCopier.copy(root, sources, 100)
        assertEquals(listOf("one", "two", "three.jpg"), result.files.map { it.name })
        assertEquals(2, result.failed)
        assertEquals(1, result.tooBig)
        assertEquals(3, foldersUnderRoot().size)
        assertTrue(streams.all { it.closed })
        assertEquals(3, streams.size)
    }

    @Test
    fun createsRoot() {
        val deep = File(temp.root, "a/b/c")
        val result = ShareCopier.copy(deep, listOf(source("x", byteArrayOf(1))), 10)
        assertTrue(result.files.single().isFile)
    }

    @Test
    fun sweepDeletesOnlyOldEntries() {
        val now = 10L * 24 * 60 * 60 * 1000
        val day = 24L * 60 * 60 * 1000
        root.mkdirs()
        val oldFolder = File(root, "oldFoldr").apply { mkdirs() }
        File(oldFolder, "inner.txt").writeText("x")
        val oldFile = File(root, "old.txt").apply { writeText("x") }
        val fresh = File(root, "freshFld").apply { mkdirs() }
        File(fresh, "f.txt").writeText("y")
        val edge = File(root, "edge.txt").apply { writeText("z") }
        oldFolder.setLastModified(now - day - 1)
        oldFile.setLastModified(now - 2 * day)
        fresh.setLastModified(now - day + 60_000)
        edge.setLastModified(now - day)

        ShareCopier.sweep(root, now)

        assertFalse(oldFolder.exists())
        assertFalse(oldFile.exists())
        assertTrue(fresh.exists())
        assertTrue(File(fresh, "f.txt").exists())
        assertTrue(edge.exists())
        assertTrue(root.exists())
    }

    @Test
    fun sweepWithoutRootDoesNothing() {
        val missing = File(temp.root, "never-made")
        ShareCopier.sweep(missing, System.currentTimeMillis())
        assertFalse(missing.exists())
    }

    @Test
    fun sweepOnAFileDoesNotThrow() {
        temp.root.mkdirs()
        val file = File(temp.root, "f").apply { writeText("x") }
        ShareCopier.sweep(file, Long.MAX_VALUE)
        assertTrue(file.exists())
    }
}
