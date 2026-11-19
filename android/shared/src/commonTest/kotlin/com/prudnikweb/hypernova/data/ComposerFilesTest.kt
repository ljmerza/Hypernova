package com.prudnikweb.hypernova.data

import androidx.compose.runtime.snapshots.Snapshot
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private fun file(name: String = "f.txt", image: Boolean = false) = DraftFile(AttachDrafts.nextId(), name, image)

class ComposerFilesImageTest {
    @Test fun table() {
        assertTrue(isImage("image/png", "a"))
        assertFalse(isImage("image/svg+xml", "logo.svg"))
        assertTrue(isImage("image/svg+xml", "logo.PNG"))
        assertTrue(isImage(null, "Holiday.HEIC"))
        assertTrue(isImage("application/pdf", "scan.jpg"))
        assertFalse(isImage("text/plain", "notes.txt"))
        assertFalse(isImage(null, "README"))
        assertFalse(isImage(null, "archive.tar.gz"))
    }

    @Test fun everyExtension() {
        for (e in listOf("bmp", "gif", "heic", "heif", "jpeg", "jpg", "png", "webp")) {
            assertTrue(e, isImage(null, "x.$e"))
            assertTrue(e, isImage(null, "x." + e.uppercase()))
        }
        assertFalse(isImage(null, "png"))
        assertFalse(isImage(null, "x.png.txt"))
        assertFalse(isImage(null, "x."))
    }

    @Test fun attachment() {
        assertTrue(Attachment("/up/a.jpg", "a.jpg", null, 10).isImage)
        assertTrue(Attachment("/up/a", "a", "image/gif", 10).isImage)
        assertFalse(Attachment("/up/a.svg", "a.svg", "image/svg+xml", 10).isImage)
        assertEquals(Attachment("/p", "n", null, 1), Attachment("/p", "n", null, 1))
    }

    @Test fun uploadStreams() {
        val u = Upload("a.bin", "application/octet-stream", -1) { it.write(byteArrayOf(1, 2, 3)) }
        val out = ByteArrayOutputStream()
        u.write(out)
        assertEquals(3, out.size())
        assertEquals(-1L, u.length)
    }
}

class ComposerFilesDraftFileTest {
    @Test fun startingValues() {
        val f = DraftFile(5, "a.png", true)
        assertEquals(5L, f.id)
        assertEquals("a.png", f.name)
        assertTrue(f.isImage)
        assertFalse(f.onServer)
        assertNull(f.thumb)
        assertNull(f.attachment)
        assertNull(f.failed)
        assertNull(f.job)
        assertNull(f.source)
        assertFalse(f.temporary)
        assertTrue(f.uploading)
        assertTrue(DraftFile(6, "b", false, onServer = true).onServer)
    }

    @Test fun uploadingFollowsState() {
        val f = DraftFile(7, "a.txt", false)
        f.failed = "No network"
        assertFalse(f.uploading)
        f.failed = null
        assertTrue(f.uploading)
        f.attachment = Attachment("/up/a.txt", "a.txt", "text/plain", 3)
        assertFalse(f.uploading)
    }

    @Test fun stateIsObservable() {
        val f = DraftFile(8, "a.txt", false)
        val reads = mutableSetOf<Any>()
        Snapshot.observe(readObserver = { reads.add(it) }) { f.thumb; f.attachment; f.failed }
        assertEquals(3, reads.size)
    }
}

class ComposerFilesDraftsTest {
    @Test fun maxIsTen() = assertEquals(10, AttachDrafts.MAX)

    @Test fun emptyBox() {
        assertEquals(emptyList<DraftFile>(), AttachDrafts.of("cf-empty"))
        assertEquals(emptyList<DraftFile>(), AttachDrafts.take("cf-empty"))
    }

    @Test fun nextIdIncreases() {
        val a = AttachDrafts.nextId()
        val b = AttachDrafts.nextId()
        val c = AttachDrafts.nextId()
        assertTrue(a >= 1)
        assertEquals(a + 1, b)
        assertEquals(b + 1, c)
    }

    @Test fun addKeepsOrder() {
        val k = "cf-add"
        val a = file("a"); val b = file("b")
        AttachDrafts.add(k, a)
        AttachDrafts.add(k, b)
        assertEquals(listOf(a, b), AttachDrafts.of(k))
    }

    @Test fun removeThatFile() {
        val k = "cf-remove"
        val a = file("a"); val b = file("b")
        AttachDrafts.add(k, a)
        AttachDrafts.add(k, b)
        AttachDrafts.remove(k, a)
        assertEquals(listOf(b), AttachDrafts.of(k))
        AttachDrafts.remove(k, file("stranger"))
        AttachDrafts.remove(k, DraftFile(b.id, b.name, false)) // same id, another object
        assertEquals(listOf(b), AttachDrafts.of(k))
        AttachDrafts.remove(k, b)
        assertEquals(emptyList<DraftFile>(), AttachDrafts.of(k))
        AttachDrafts.remove("cf-remove-none", a)
        assertEquals(emptyList<DraftFile>(), AttachDrafts.of("cf-remove-none"))
    }

    @Test fun takeEmptiesBox() {
        val k = "cf-take"
        val a = file("a"); val b = file("b")
        AttachDrafts.add(k, a)
        AttachDrafts.add(k, b)
        assertEquals(listOf(a, b), AttachDrafts.take(k))
        assertEquals(emptyList<DraftFile>(), AttachDrafts.of(k))
        assertEquals(emptyList<DraftFile>(), AttachDrafts.take(k))
    }

    @Test fun restoreGoesInFrontAndDropsDuplicates() {
        val k = "cf-restore"
        val a = file("a"); val b = file("b"); val c = file("c")
        AttachDrafts.add(k, a)
        AttachDrafts.add(k, b)
        val sent = AttachDrafts.take(k)
        AttachDrafts.add(k, c)
        val twin = DraftFile(c.id, "twin", false)
        AttachDrafts.restore(k, sent + twin)
        assertEquals(listOf(a, b, twin), AttachDrafts.of(k))
        assertSame(twin, AttachDrafts.of(k)[2])
        AttachDrafts.restore(k, listOf(a, a))
        assertEquals(listOf(a, b, twin), AttachDrafts.of(k))
    }

    @Test fun restoreIntoEmptyAndNothing() {
        val k = "cf-restore-empty"
        AttachDrafts.restore(k, emptyList())
        assertEquals(emptyList<DraftFile>(), AttachDrafts.of(k))
        val a = file("a")
        AttachDrafts.restore(k, listOf(a))
        assertEquals(listOf(a), AttachDrafts.of(k))
        AttachDrafts.restore(k, emptyList())
        assertEquals(listOf(a), AttachDrafts.of(k))
    }

    @Test fun giveBackAndTakeBack() {
        val k = "cf-back"
        assertNull(AttachDrafts.givenBack(k))
        AttachDrafts.giveBack(k, "   ")
        AttachDrafts.giveBack(k, "")
        assertNull(AttachDrafts.givenBack(k))
        AttachDrafts.giveBack(k, "fix the tests")
        assertEquals("fix the tests", AttachDrafts.givenBack(k))
        assertEquals("fix the tests", AttachDrafts.givenBack(k))
        AttachDrafts.giveBack(k, "and the docs")
        assertEquals("fix the tests\nand the docs", AttachDrafts.givenBack(k))
        AttachDrafts.giveBack(k, " \n")
        assertEquals("fix the tests\nand the docs", AttachDrafts.givenBack(k))
        assertEquals("fix the tests\nand the docs", AttachDrafts.takeBack(k))
        assertNull(AttachDrafts.givenBack(k))
        assertNull(AttachDrafts.takeBack(k))
    }

    @Test fun giveBackJoinsAroundCommand() {
        val k = "cf-back-cmd"
        AttachDrafts.giveBack(k, "/compact")
        AttachDrafts.giveBack(k, "later")
        assertEquals("later\n/compact", AttachDrafts.takeBack(k))
    }

    @Test fun joinedTable() {
        assertEquals("fix the tests", AttachDrafts.joined("fix the tests", ""))
        assertEquals("fix the tests", AttachDrafts.joined("fix the tests", "   "))
        assertEquals("fix the tests\nand the docs", AttachDrafts.joined("fix the tests", "and the docs"))
        assertEquals("and the docs\n/review all of it", AttachDrafts.joined("/review all of it", "and the docs"))
        assertEquals("then go on\n  /compact", AttachDrafts.joined("  /compact", "then go on"))
        assertEquals("/srv/app/x.log is empty\nlook", AttachDrafts.joined("/srv/app/x.log is empty", "look"))
        assertEquals("see /review\nx", AttachDrafts.joined("see /review", "x"))
    }

    @Test fun joinedEdges() {
        assertEquals("/\nx", AttachDrafts.joined("/", "x"))
        assertEquals("/ a\nx", AttachDrafts.joined("/ a", "x"))
        assertEquals("x\n/a\nb", AttachDrafts.joined("/a\nb", "x"))
        assertEquals("/a/\nx", AttachDrafts.joined("/a/", "x"))
    }

    @Test fun readsAreObserved() {
        val k = "cf-observe"
        val reads = mutableListOf<Any>()
        Snapshot.observe(readObserver = { reads.add(it) }) { AttachDrafts.of(k) }
        assertTrue(reads.isNotEmpty())
        val backReads = mutableListOf<Any>()
        Snapshot.observe(readObserver = { backReads.add(it) }) { AttachDrafts.givenBack(k) }
        assertTrue(backReads.isNotEmpty())
    }
}

class ComposerFilesCarryTest {
    @Test fun filesAlone() {
        val old = "cc-files-old"; val to = "cc-files-to"
        val a = file("a"); val b = file("b"); val c = file("c")
        AttachDrafts.add(old, a)
        AttachDrafts.add(old, b)
        AttachDrafts.add(to, c)
        SessionCarry.moved(old, to)
        assertEquals(listOf(a, b, c), AttachDrafts.of(to))
        assertEquals(emptyList<DraftFile>(), AttachDrafts.of(old))
        assertNull(AttachDrafts.givenBack(to))
    }

    @Test fun givenBackAlone() {
        val old = "cc-back-old"; val to = "cc-back-to"
        AttachDrafts.giveBack(old, "retry this")
        SessionCarry.moved(old, to)
        assertEquals("retry this", AttachDrafts.givenBack(to))
        assertNull(AttachDrafts.givenBack(old))
        assertEquals(emptyList<DraftFile>(), AttachDrafts.of(to))
    }

    @Test fun typedAlone() {
        val old = "cc-typed-old"; val to = "cc-typed-to"
        SessionCarry.typing(old, "half a thought")
        SessionCarry.moved(old, to)
        assertEquals("half a thought", AttachDrafts.givenBack(to))
        // Forgotten under old: moving again carries nothing more.
        SessionCarry.moved(old, "cc-typed-third")
        assertNull(AttachDrafts.givenBack("cc-typed-third"))
    }

    @Test fun emptyTypingForgets() {
        val old = "cc-forget-old"; val to = "cc-forget-to"
        SessionCarry.typing(old, "draft")
        SessionCarry.typing(old, "")
        SessionCarry.moved(old, to)
        assertNull(AttachDrafts.givenBack(to))
    }

    @Test fun everythingTogetherWithWordsWaiting() {
        val old = "cc-all-old"; val to = "cc-all-to"
        val a = file("a"); val c = file("c")
        AttachDrafts.add(old, a)
        AttachDrafts.add(to, c)
        AttachDrafts.giveBack(to, "waiting")
        AttachDrafts.giveBack(old, "failed send")
        SessionCarry.typing(old, "typed since")
        SessionCarry.moved(old, to)
        assertEquals(listOf(a, c), AttachDrafts.of(to))
        assertEquals("waiting\nfailed send\ntyped since", AttachDrafts.givenBack(to))
        assertEquals(emptyList<DraftFile>(), AttachDrafts.of(old))
        assertNull(AttachDrafts.givenBack(old))
        SessionCarry.moved(old, "cc-all-third")
        assertNull(AttachDrafts.givenBack("cc-all-third"))
        assertEquals(emptyList<DraftFile>(), AttachDrafts.of("cc-all-third"))
    }

    @Test fun nothingToMove() {
        SessionCarry.moved("cc-none-old", "cc-none-to")
        assertEquals(emptyList<DraftFile>(), AttachDrafts.of("cc-none-to"))
        assertNull(AttachDrafts.givenBack("cc-none-to"))
    }

    @Test fun sameIdChangesNothing() {
        val k = "cc-same"
        val a = file("a")
        AttachDrafts.add(k, a)
        AttachDrafts.giveBack(k, "words")
        SessionCarry.typing(k, "typed")
        SessionCarry.moved(k, k)
        assertEquals(listOf(a), AttachDrafts.of(k))
        assertEquals("words", AttachDrafts.givenBack(k))
    }
}
