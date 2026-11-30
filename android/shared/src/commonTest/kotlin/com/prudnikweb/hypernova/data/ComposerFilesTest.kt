package com.prudnikweb.hypernova.data

import androidx.compose.runtime.snapshots.Snapshot
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private fun file(name: String = "f.txt", image: Boolean = false) = DraftDocument(EncloseDrafts.freshId(), name, image)

class ComposerFilesImageTest {
    @Test fun table() {
        assertTrue(seemsPicture("image/png", "a"))
        assertFalse(seemsPicture("image/svg+xml", "logo.svg"))
        assertTrue(seemsPicture("image/svg+xml", "logo.PNG"))
        assertTrue(seemsPicture(null, "Holiday.HEIC"))
        assertTrue(seemsPicture("application/pdf", "scan.jpg"))
        assertFalse(seemsPicture("text/plain", "notes.txt"))
        assertFalse(seemsPicture(null, "README"))
        assertFalse(seemsPicture(null, "archive.tar.gz"))
    }

    @Test fun everyExtension() {
        for (e in listOf("bmp", "gif", "heic", "heif", "jpeg", "jpg", "png", "webp")) {
            assertTrue(e, seemsPicture(null, "x.$e"))
            assertTrue(e, seemsPicture(null, "x." + e.uppercase()))
        }
        assertFalse(seemsPicture(null, "png"))
        assertFalse(seemsPicture(null, "x.png.txt"))
        assertFalse(seemsPicture(null, "x."))
    }

    @Test fun attachment() {
        assertTrue(Enclosure("/up/a.jpg", "a.jpg", null, 10).picture)
        assertTrue(Enclosure("/up/a", "a", "image/gif", 10).picture)
        assertFalse(Enclosure("/up/a.svg", "a.svg", "image/svg+xml", 10).picture)
        assertEquals(Enclosure("/p", "n", null, 1), Enclosure("/p", "n", null, 1))
    }

    @Test fun uploadStreams() {
        val u = Transfer("a.bin", "application/octet-stream", -1) { it.write(byteArrayOf(1, 2, 3)) }
        val out = ByteArrayOutputStream()
        u.pour(out)
        assertEquals(3, out.size())
        assertEquals(-1L, u.byteCount)
    }
}

class ComposerFilesDraftFileTest {
    @Test fun startingValues() {
        val f = DraftDocument(5, "a.png", true)
        assertEquals(5L, f.ref)
        assertEquals("a.png", f.name)
        assertTrue(f.picture)
        assertFalse(f.onServer)
        assertNull(f.preview)
        assertNull(f.upload)
        assertNull(f.broke)
        assertNull(f.work)
        assertNull(f.comesFrom)
        assertFalse(f.scratch)
        assertTrue(f.inTransit)
        assertTrue(DraftDocument(6, "b", false, onServer = true).onServer)
    }

    @Test fun uploadingFollowsState() {
        val f = DraftDocument(7, "a.txt", false)
        f.broke = "No network"
        assertFalse(f.inTransit)
        f.broke = null
        assertTrue(f.inTransit)
        f.upload = Enclosure("/up/a.txt", "a.txt", "text/plain", 3)
        assertFalse(f.inTransit)
    }

    @Test fun stateIsObservable() {
        val f = DraftDocument(8, "a.txt", false)
        val reads = mutableSetOf<Any>()
        Snapshot.observe(readObserver = { reads.add(it) }) { f.preview; f.upload; f.broke }
        assertEquals(3, reads.size)
    }
}

class ComposerFilesDraftsTest {
    @Test fun maxIsTen() = assertEquals(10, EncloseDrafts.LIMIT)

    @Test fun emptyBox() {
        assertEquals(emptyList<DraftDocument>(), EncloseDrafts.forKey("cf-empty"))
        assertEquals(emptyList<DraftDocument>(), EncloseDrafts.claim("cf-empty"))
    }

    @Test fun nextIdIncreases() {
        val a = EncloseDrafts.freshId()
        val b = EncloseDrafts.freshId()
        val c = EncloseDrafts.freshId()
        assertTrue(a >= 1)
        assertEquals(a + 1, b)
        assertEquals(b + 1, c)
    }

    @Test fun addKeepsOrder() {
        val k = "cf-add"
        val a = file("a"); val b = file("b")
        EncloseDrafts.put(k, a)
        EncloseDrafts.put(k, b)
        assertEquals(listOf(a, b), EncloseDrafts.forKey(k))
    }

    @Test fun removeThatFile() {
        val k = "cf-remove"
        val a = file("a"); val b = file("b")
        EncloseDrafts.put(k, a)
        EncloseDrafts.put(k, b)
        EncloseDrafts.drop(k, a)
        assertEquals(listOf(b), EncloseDrafts.forKey(k))
        EncloseDrafts.drop(k, file("stranger"))
        EncloseDrafts.drop(k, DraftDocument(b.ref, b.name, false)) // same id, another object
        assertEquals(listOf(b), EncloseDrafts.forKey(k))
        EncloseDrafts.drop(k, b)
        assertEquals(emptyList<DraftDocument>(), EncloseDrafts.forKey(k))
        EncloseDrafts.drop("cf-remove-none", a)
        assertEquals(emptyList<DraftDocument>(), EncloseDrafts.forKey("cf-remove-none"))
    }

    @Test fun takeEmptiesBox() {
        val k = "cf-take"
        val a = file("a"); val b = file("b")
        EncloseDrafts.put(k, a)
        EncloseDrafts.put(k, b)
        assertEquals(listOf(a, b), EncloseDrafts.claim(k))
        assertEquals(emptyList<DraftDocument>(), EncloseDrafts.forKey(k))
        assertEquals(emptyList<DraftDocument>(), EncloseDrafts.claim(k))
    }

    @Test fun restoreGoesInFrontAndDropsDuplicates() {
        val k = "cf-restore"
        val a = file("a"); val b = file("b"); val c = file("c")
        EncloseDrafts.put(k, a)
        EncloseDrafts.put(k, b)
        val sent = EncloseDrafts.claim(k)
        EncloseDrafts.put(k, c)
        val twin = DraftDocument(c.ref, "twin", false)
        EncloseDrafts.putBack(k, sent + twin)
        assertEquals(listOf(a, b, twin), EncloseDrafts.forKey(k))
        assertSame(twin, EncloseDrafts.forKey(k)[2])
        EncloseDrafts.putBack(k, listOf(a, a))
        assertEquals(listOf(a, b, twin), EncloseDrafts.forKey(k))
    }

    @Test fun restoreIntoEmptyAndNothing() {
        val k = "cf-restore-empty"
        EncloseDrafts.putBack(k, emptyList())
        assertEquals(emptyList<DraftDocument>(), EncloseDrafts.forKey(k))
        val a = file("a")
        EncloseDrafts.putBack(k, listOf(a))
        assertEquals(listOf(a), EncloseDrafts.forKey(k))
        EncloseDrafts.putBack(k, emptyList())
        assertEquals(listOf(a), EncloseDrafts.forKey(k))
    }

    @Test fun giveBackAndTakeBack() {
        val k = "cf-back"
        assertNull(EncloseDrafts.handedBack(k))
        EncloseDrafts.handBack(k, "   ")
        EncloseDrafts.handBack(k, "")
        assertNull(EncloseDrafts.handedBack(k))
        EncloseDrafts.handBack(k, "fix the tests")
        assertEquals("fix the tests", EncloseDrafts.handedBack(k))
        assertEquals("fix the tests", EncloseDrafts.handedBack(k))
        EncloseDrafts.handBack(k, "and the docs")
        assertEquals("fix the tests\nand the docs", EncloseDrafts.handedBack(k))
        EncloseDrafts.handBack(k, " \n")
        assertEquals("fix the tests\nand the docs", EncloseDrafts.handedBack(k))
        assertEquals("fix the tests\nand the docs", EncloseDrafts.reclaim(k))
        assertNull(EncloseDrafts.handedBack(k))
        assertNull(EncloseDrafts.reclaim(k))
    }

    @Test fun giveBackJoinsAroundCommand() {
        val k = "cf-back-cmd"
        EncloseDrafts.handBack(k, "/compact")
        EncloseDrafts.handBack(k, "later")
        assertEquals("later\n/compact", EncloseDrafts.reclaim(k))
    }

    @Test fun joinedTable() {
        assertEquals("fix the tests", EncloseDrafts.joined("fix the tests", ""))
        assertEquals("fix the tests", EncloseDrafts.joined("fix the tests", "   "))
        assertEquals("fix the tests\nand the docs", EncloseDrafts.joined("fix the tests", "and the docs"))
        assertEquals("and the docs\n/review all of it", EncloseDrafts.joined("/review all of it", "and the docs"))
        assertEquals("then go on\n  /compact", EncloseDrafts.joined("  /compact", "then go on"))
        assertEquals("/srv/app/x.log is empty\nlook", EncloseDrafts.joined("/srv/app/x.log is empty", "look"))
        assertEquals("see /review\nx", EncloseDrafts.joined("see /review", "x"))
    }

    @Test fun joinedEdges() {
        assertEquals("/\nx", EncloseDrafts.joined("/", "x"))
        assertEquals("/ a\nx", EncloseDrafts.joined("/ a", "x"))
        assertEquals("x\n/a\nb", EncloseDrafts.joined("/a\nb", "x"))
        assertEquals("/a/\nx", EncloseDrafts.joined("/a/", "x"))
    }

    @Test fun readsAreObserved() {
        val k = "cf-observe"
        val reads = mutableListOf<Any>()
        Snapshot.observe(readObserver = { reads.add(it) }) { EncloseDrafts.forKey(k) }
        assertTrue(reads.isNotEmpty())
        val backReads = mutableListOf<Any>()
        Snapshot.observe(readObserver = { backReads.add(it) }) { EncloseDrafts.handedBack(k) }
        assertTrue(backReads.isNotEmpty())
    }
}

class ComposerFilesCarryTest {
    @Test fun filesAlone() {
        val old = "cc-files-old"; val to = "cc-files-to"
        val a = file("a"); val b = file("b"); val c = file("c")
        EncloseDrafts.put(old, a)
        EncloseDrafts.put(old, b)
        EncloseDrafts.put(to, c)
        SessionCarry.moved(old, to)
        assertEquals(listOf(a, b, c), EncloseDrafts.forKey(to))
        assertEquals(emptyList<DraftDocument>(), EncloseDrafts.forKey(old))
        assertNull(EncloseDrafts.handedBack(to))
    }

    @Test fun givenBackAlone() {
        val old = "cc-back-old"; val to = "cc-back-to"
        EncloseDrafts.handBack(old, "retry this")
        SessionCarry.moved(old, to)
        assertEquals("retry this", EncloseDrafts.handedBack(to))
        assertNull(EncloseDrafts.handedBack(old))
        assertEquals(emptyList<DraftDocument>(), EncloseDrafts.forKey(to))
    }

    @Test fun typedAlone() {
        val old = "cc-typed-old"; val to = "cc-typed-to"
        SessionCarry.typing(old, "half a thought")
        SessionCarry.moved(old, to)
        assertEquals("half a thought", EncloseDrafts.handedBack(to))
        // Forgotten under old: moving again carries nothing more.
        SessionCarry.moved(old, "cc-typed-third")
        assertNull(EncloseDrafts.handedBack("cc-typed-third"))
    }

    @Test fun emptyTypingForgets() {
        val old = "cc-forget-old"; val to = "cc-forget-to"
        SessionCarry.typing(old, "draft")
        SessionCarry.typing(old, "")
        SessionCarry.moved(old, to)
        assertNull(EncloseDrafts.handedBack(to))
    }

    @Test fun everythingTogetherWithWordsWaiting() {
        val old = "cc-all-old"; val to = "cc-all-to"
        val a = file("a"); val c = file("c")
        EncloseDrafts.put(old, a)
        EncloseDrafts.put(to, c)
        EncloseDrafts.handBack(to, "waiting")
        EncloseDrafts.handBack(old, "failed send")
        SessionCarry.typing(old, "typed since")
        SessionCarry.moved(old, to)
        assertEquals(listOf(a, c), EncloseDrafts.forKey(to))
        assertEquals("waiting\nfailed send\ntyped since", EncloseDrafts.handedBack(to))
        assertEquals(emptyList<DraftDocument>(), EncloseDrafts.forKey(old))
        assertNull(EncloseDrafts.handedBack(old))
        SessionCarry.moved(old, "cc-all-third")
        assertNull(EncloseDrafts.handedBack("cc-all-third"))
        assertEquals(emptyList<DraftDocument>(), EncloseDrafts.forKey("cc-all-third"))
    }

    @Test fun nothingToMove() {
        SessionCarry.moved("cc-none-old", "cc-none-to")
        assertEquals(emptyList<DraftDocument>(), EncloseDrafts.forKey("cc-none-to"))
        assertNull(EncloseDrafts.handedBack("cc-none-to"))
    }

    @Test fun sameIdChangesNothing() {
        val k = "cc-same"
        val a = file("a")
        EncloseDrafts.put(k, a)
        EncloseDrafts.handBack(k, "words")
        SessionCarry.typing(k, "typed")
        SessionCarry.moved(k, k)
        assertEquals(listOf(a), EncloseDrafts.forKey(k))
        assertEquals("words", EncloseDrafts.handedBack(k))
    }
}
