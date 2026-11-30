package com.prudnikweb.hypernova.data.phone

import com.prudnikweb.hypernova.data.StationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

class SeamPickedNamesTest {
    private fun name(display: String?, segment: String?, authority: String? = "com.android.providers.downloads.documents") =
        PickedNames.name(display, segment, authority)

    @Test fun displayName() = assertEquals("report.pdf", name("report.pdf", "document/42"))
    @Test fun noDisplayNameUsesSegment() = assertEquals("42", name(null, "document/42"))
    @Test fun blankDisplayNameUsesSegment() = assertEquals("foo.pdf", name("  ", "primary:Download/foo.pdf"))
    @Test fun segmentWithoutSlash() = assertEquals("foo.pdf", name("", "foo.pdf"))
    @Test fun noSegmentIsFile() = assertEquals("file", name(null, null))
    @Test fun blankSegmentIsFile() = assertEquals("file", name(null, "dir/"))

    @Test fun photoPickerNumberWithExtension() = assertEquals("photo.jpg", name("20.jpg", "20", "media"))
    @Test fun photoPickerNumberPng() = assertEquals("photo.png", name("1000000034.png", null, "media"))
    @Test fun photoPickerNumberWithoutExtension() = assertEquals("photo.jpg", name("20", null, "media"))
    @Test fun photoPickerSegmentNumber() = assertEquals("photo.jpg", name(null, "picker/0/com.android.providers.media.photopicker/media/20", "media"))
    @Test fun photoPickerWordsUntouched() = assertEquals("IMG_1.jpg", name("IMG_1.jpg", null, "media"))
    @Test fun otherAuthorityUntouched() = assertEquals("20.jpg", name("20.jpg", null, "com.android.providers.media.documents"))
    @Test fun photoPickerOnlyExtensionUntouched() = assertEquals(".jpg", name(".jpg", null, "media"))

    @Test fun sizes() {
        assertEquals(-1L, PickedNames.size(null))
        assertEquals(0L, PickedNames.size(0L))
        assertEquals(12L, PickedNames.size(12L))
    }

    @Test fun renamed() {
        assertEquals("IMG_1.jpg", PickedNames.renamed("IMG_1.HEIC", png = false))
        assertEquals("a.b.png", PickedNames.renamed("a.b.png", png = true))
        assertEquals("a.b.jpg", PickedNames.renamed("a.b.png", png = false))
        assertEquals("notes.jpg", PickedNames.renamed("notes", png = false))
        assertEquals(".hidden.jpg", PickedNames.renamed(".hidden", png = false))
        assertEquals(".hidden.png", PickedNames.renamed(".hidden", png = true))
    }
}

class SeamPicturesTest {
    private val mib5 = 5L * 1024 * 1024

    @Test fun gifNeverReencoded() {
        assertFalse(PictureRules.reencodes("image/gif"))
        assertFalse(PictureRules.reencodes("IMAGE/GIF"))
        assertTrue(PictureRules.reencodes("image/jpeg"))
        assertTrue(PictureRules.reencodes("image/png"))
    }

    private fun keep(type: String, size: Long, bounds: Pair<Int, Int>?): Boolean {
        var asked = false
        val kept = PictureRules.keepAsIs(type, size) { asked = true; bounds }
        if (!(type == "image/png" && size in 1..mib5)) assertFalse("bounds read needlessly", asked)
        return kept
    }

    @Test fun smallPngEdges() {
        assertFalse(keep("image/png", 0, 10 to 10))
        assertTrue(keep("image/png", 1, 10 to 10))
        assertTrue(keep("image/png", mib5, 10 to 10))
        assertFalse(keep("image/png", mib5 + 1, 10 to 10))
        assertFalse(keep("image/png", -1, 10 to 10))
    }

    @Test fun smallPngBounds() {
        assertTrue(keep("image/png", 100, 2048 to 1000))
        assertTrue(keep("image/png", 100, 1000 to 2048))
        assertFalse(keep("image/png", 100, 2049 to 1000))
        assertFalse(keep("image/png", 100, 1000 to 2049))
        assertFalse(keep("image/png", 100, null))
        assertFalse(keep("image/png", 100, -1 to -1))
        assertFalse(keep("image/png", 100, 0 to 10))
    }

    @Test fun onlyPngKept() {
        assertFalse(keep("image/jpeg", 100, 10 to 10))
        assertFalse(keep("image/webp", 100, 10 to 10))
    }

    @Test fun targetLandscape() = assertEquals(2048 to 1536, PictureRules.target(4032, 3024))
    @Test fun targetPortrait() = assertEquals(1536 to 2048, PictureRules.target(3024, 4032))
    @Test fun targetSquare() = assertEquals(2048 to 2048, PictureRules.target(5000, 5000))
    @Test fun targetAlreadySmall() = assertEquals(800 to 600, PictureRules.target(800, 600))
    @Test fun targetNeverScalesUp() = assertEquals(2048 to 10, PictureRules.target(2048, 10))
    @Test fun targetPanoramaNeverZero() = assertEquals(2048 to 1, PictureRules.target(30000, 1))
    @Test fun targetTallPanoramaNeverZero() = assertEquals(1 to 2048, PictureRules.target(1, 30000))
    @Test fun targetRounds() = assertEquals(2048 to 1365, PictureRules.target(3000, 2000))
    @Test fun targetRoundsUp() = assertEquals(256 to 171, PictureRules.target(3000, 2001, 256))
    @Test fun targetForThumbnail() = assertEquals(256 to 192, PictureRules.target(4032, 3024, 256))

    @Test fun pngOrJpeg() {
        assertTrue(PictureRules.asPng("image/png", hasAlpha = false))
        assertTrue(PictureRules.asPng("image/webp", hasAlpha = true))
        assertTrue(PictureRules.asPng("image/heic", hasAlpha = true))
        assertFalse(PictureRules.asPng("image/heic", hasAlpha = false))
        assertFalse(PictureRules.asPng("image/jpeg", hasAlpha = false))
    }

    @Test fun jpegQualityHigh() = assertTrue(PictureRules.JPEG_QUALITY in 80..95)
}

/** A picked file in memory for the upload rules. */
private class FakeFile(
    override val name: String,
    override val size: Long,
    override val type: String,
    val bytes: ByteArray? = ByteArray(10) { it.toByte() },
    val bounds: Pair<Int, Int>? = 100 to 100,
    val hasAlpha: Boolean = false,
    val decodes: Boolean = true,
    val opensFail: Boolean = false,
) : PickedFile {
    var decodedAt: Int? = null
    var encodedAs: Pair<Boolean, Int>? = null
    var recycled = false
    var opened = 0
    var closed = 0

    override fun bounds() = bounds
    override fun decode(maxSide: Int): DecodedPicture? {
        if (!decodes) return null
        decodedAt = maxSide
        return object : DecodedPicture {
            override val hasAlpha = this@FakeFile.hasAlpha
            override fun encode(png: Boolean, quality: Int): ByteArray {
                encodedAs = png to quality
                return if (png) byteArrayOf(1, 2, 3) else byteArrayOf(9, 9)
            }
            override fun recycle() { recycled = true }
        }
    }
    override fun open(): InputStream? {
        if (opensFail) throw SecurityException("no")
        val b = bytes ?: return null
        opened++
        return object : ByteArrayInputStream(b) {
            override fun close() { closed++; super.close() }
        }
    }
}

class SeamSizeRuleTest {
    private val max = UploadRules.MAX_BYTES
    private fun prepare(f: PickedFile) = UploadRules.prepare(f, { "too big" }, { "unreadable" })

    @Test fun maxIs30MiB() = assertEquals(30L * 1024 * 1024, max)

    @Test fun overMaxRefused() {
        assertTrue(UploadRules.tooBig(max + 1))
        val e = assertThrows(StationException::class.java) { prepare(FakeFile("a.zip", max + 1, "application/zip")) }
        assertEquals("too big", e.message)
    }

    @Test fun exactlyMaxAccepted() {
        assertFalse(UploadRules.tooBig(max))
        assertEquals("a.zip", prepare(FakeFile("a.zip", max, "application/zip")).name)
    }

    @Test fun unknownAccepted() {
        assertFalse(UploadRules.tooBig(-1))
        assertEquals("a.zip", prepare(FakeFile("a.zip", -1, "application/zip")).name)
    }

    @Test fun typeDefault() {
        assertEquals("application/octet-stream", UploadRules.type(null))
        assertEquals("text/plain", UploadRules.type("text/plain"))
    }
}

class SeamUploadTest {
    private fun prepare(f: PickedFile) = UploadRules.prepare(f, { "too big" }, { "unreadable" })

    @Test fun plainFileStreamsAllBytes() {
        val data = ByteArray(100_000) { (it % 251).toByte() }
        val f = FakeFile("a.bin", data.size.toLong(), "application/octet-stream", bytes = data)
        val u = prepare(f)
        assertEquals("a.bin", u.name)
        assertEquals("application/octet-stream", u.mediaType)
        assertEquals(-1L, u.byteCount)
        assertEquals(1, f.opened)
        assertEquals(1, f.closed)
        val out = ByteArrayOutputStream()
        u.pour(out)
        assertArrayEquals(data, out.toByteArray())
        assertEquals(2, f.opened)
        assertEquals(2, f.closed)
    }

    @Test fun emptyFileUnreadable() {
        val e = assertThrows(StationException::class.java) { prepare(FakeFile("a.txt", 0, "text/plain", bytes = ByteArray(0))) }
        assertEquals("unreadable", e.message)
    }

    @Test fun nothingOpenedUnreadable() {
        val e = assertThrows(StationException::class.java) { prepare(FakeFile("a.txt", 5, "text/plain", bytes = null)) }
        assertEquals("unreadable", e.message)
    }

    @Test fun throwingOpenUnreadable() {
        val e = assertThrows(StationException::class.java) { prepare(FakeFile("a.txt", 5, "text/plain", opensFail = true)) }
        assertEquals("unreadable", e.message)
    }

    @Test fun writeThrowsIOExceptionWhenGone() {
        var gone = false
        val f = object : PickedFile by FakeFile("a.txt", 5, "text/plain") {
            override fun open(): InputStream? = if (gone) null else ByteArrayInputStream(byteArrayOf(1))
        }
        val u = prepare(f)
        gone = true
        assertThrows(IOException::class.java) { u.pour(ByteArrayOutputStream()) }
    }

    @Test fun gifGoesAsPlainFile() {
        val f = FakeFile("a.gif", 100, "image/gif")
        val u = prepare(f)
        assertNull(f.decodedAt)
        assertEquals("a.gif", u.name)
        assertEquals("image/gif", u.mediaType)
        assertEquals(-1L, u.byteCount)
    }

    @Test fun bigGifRefused() {
        assertThrows(StationException::class.java) { prepare(FakeFile("a.gif", UploadRules.MAX_BYTES + 1, "image/gif")) }
    }

    @Test fun smallPngAsItIs() {
        val f = FakeFile("shot.png", 1000, "image/png", bounds = 1080 to 2048)
        val u = prepare(f)
        assertNull(f.decodedAt)
        assertEquals("shot.png", u.name)
        assertEquals(-1L, u.byteCount)
    }

    @Test fun photoReencodedAsJpeg() {
        val f = FakeFile("IMG_1.HEIC", 3_000_000, "image/heic")
        val u = prepare(f)
        assertEquals(2048, f.decodedAt)
        assertEquals(false to PictureRules.JPEG_QUALITY, f.encodedAs)
        assertTrue(f.recycled)
        assertEquals("IMG_1.jpg", u.name)
        assertEquals("image/jpeg", u.mediaType)
        assertEquals(2L, u.byteCount)
        val out = ByteArrayOutputStream(); u.pour(out)
        assertArrayEquals(byteArrayOf(9, 9), out.toByteArray())
    }

    @Test fun bigPngReencodedAsPng() {
        val f = FakeFile("big.png", 9_000_000, "image/png")
        val u = prepare(f)
        assertEquals(true, f.encodedAs?.first)
        assertEquals("big.png", u.name)
        assertEquals("image/png", u.mediaType)
        assertEquals(3L, u.byteCount)
    }

    @Test fun transparentWebpAsPng() {
        val u = prepare(FakeFile("sticker.webp", 1000, "image/webp", hasAlpha = true))
        assertEquals("sticker.png", u.name)
        assertEquals("image/png", u.mediaType)
    }

    @Test fun hugePhotoStillPrepared() {
        val u = prepare(FakeFile("pano.jpg", UploadRules.MAX_BYTES + 1, "image/jpeg"))
        assertEquals("image/jpeg", u.mediaType)
        assertEquals(2L, u.byteCount)
    }

    @Test fun undecodableGoesAsItIs() {
        val f = FakeFile("x.jpg", 100, "image/jpeg", decodes = false)
        val u = prepare(f)
        assertEquals("x.jpg", u.name)
        assertEquals(-1L, u.byteCount)
    }

    @Test fun undecodableTooBigRefused() {
        assertThrows(StationException::class.java) {
            prepare(FakeFile("x.jpg", UploadRules.MAX_BYTES + 1, "image/jpeg", decodes = false))
        }
    }

    @Test fun decodeThrowingGoesAsItIs() {
        val f = object : PickedFile by FakeFile("x.jpg", 100, "image/jpeg") {
            override fun decode(maxSide: Int): DecodedPicture? = throw IOException("bad")
        }
        assertEquals(-1L, prepare(f).byteCount)
    }

    @Test fun pictureByNameWithUnknownType() {
        val f = FakeFile("x.jpg", 100, "application/octet-stream")
        val u = prepare(f)
        assertEquals("image/jpeg", u.mediaType)
    }
}
