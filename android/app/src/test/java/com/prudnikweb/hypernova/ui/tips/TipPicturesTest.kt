package com.prudnikweb.hypernova.ui.tips

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import javax.imageio.ImageIO

/**
 * The tips page's pictures stay the real screens. Each is cut from a
 * screenshot test's baseline (src/test/tips-pictures.json, scripts/tips-pictures.py): when a screen changes, its baseline
 * is recorded again, and the part under a picture no longer hashes as it did when it was cut, so this fails until the
 * pictures are cut again. It also holds the list, the bundled files and the tips' outlines to each other.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TipPicturesTest {
    /** A picture's cut: [crop] of [from], less the rows of [skip] (top until bottom) when it has one. */
    private class Cut(val name: String, val from: String, val crop: IntArray, val sha256: String?, val skip: IntArray? = null) {
        val width: Int get() = crop[2] - crop[0]
        val height: Int get() = crop[3] - crop[1] - (skip?.let { it[1] - it[0] } ?: 0)

        fun keeps(y: Int): Boolean = skip == null || y < skip[0] || y >= skip[1]
    }

    private val cuts: List<Cut> by lazy {
        val doc = JSONObject(File("src/test/tips-pictures.json").readText())
        val list = doc.getJSONArray("pictures")
        (0 until list.length()).map { i ->
            val o = list.getJSONObject(i)
            val c = o.getJSONArray("crop")
            val skip = o.optJSONArray("skip")?.let { s -> IntArray(2) { s.getInt(it) } }
            Cut(o.getString("name"), o.getString("from"), IntArray(4) { c.getInt(it) }, o.optString("sha256").ifEmpty { null }, skip)
        }
    }

    @Test fun everyPictureIsCutFromItsScreenshotAsItIsNow() {
        val stale = cuts.filter { sha256Of(it) != it.sha256 }.map { "${it.name} (from ${it.from})" }
        if (stale.isNotEmpty()) {
            fail(
                "These tips' pictures no longer match their screenshots: ${stale.joinToString()}. Cut them again with " +
                    "`python3 -I scripts/tips-pictures.py cut` from the repository's root, look at tips_page, and check each tip's outline.",
            )
        }
    }

    @Test fun theListAndThePicturesTheTipsUseAreTheSame() {
        assertEquals(TipPicture.entries.map { it.file }.sorted(), cuts.map { it.name }.sorted())
        assertEquals("every picture is some tip's", TipPicture.entries.toSet(), Tips.all.map { it.picture }.toSet())
        assertEquals("tips' ids are unique", Tips.all.size, Tips.ids.size)
    }

    @Test fun eachBundledPictureIsItsCutsSizeAndSmall() {
        var total = 0L
        for (c in cuts) {
            val f = File("src/main/res/drawable-nodpi/${c.name}.webp")
            assertTrue("${f.path} is there", f.isFile)
            total += f.length()
            assertEquals("${c.name}'s size", c.width to c.height, webpSize(f.readBytes()))
        }
        assertTrue("the pictures together stay under 150 KB (now $total bytes)", total < 150_000)
    }

    @Test fun everyOutlineIsInsideItsPicture() {
        for (t in Tips.all) {
            val c = cuts.first { it.name == t.picture.file }
            val w = c.width
            val h = c.height
            val m = t.mark
            assertTrue("${t.id}'s outline $m inside ${w}x$h", m.left in 0 until m.right && m.right <= w && m.top in 0 until m.bottom && m.bottom <= h)
        }
    }

    /** The part's pixels as R, G, B, A bytes, row by row, as scripts/tips-pictures.py hashes them. */
    private fun sha256Of(c: Cut): String {
        val img = ImageIO.read(File("src/test/snapshots/${c.from}")) ?: error("can't read ${c.from}")
        val d = MessageDigest.getInstance("SHA-256")
        val row = ByteArray((c.crop[2] - c.crop[0]) * 4)
        for (y in c.crop[1] until c.crop[3]) {
            if (!c.keeps(y)) continue
            var i = 0
            for (x in c.crop[0] until c.crop[2]) {
                val argb = img.getRGB(x, y)
                row[i++] = (argb shr 16).toByte()
                row[i++] = (argb shr 8).toByte()
                row[i++] = argb.toByte()
                row[i++] = (argb ushr 24).toByte()
            }
            d.update(row)
        }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    /** A WebP file's width and height, from its header (lossy, lossless or extended). */
    private fun webpSize(b: ByteArray): Pair<Int, Int> {
        fun u(i: Int) = b[i].toInt() and 0xff
        assertEquals("RIFF", String(b, 0, 4))
        assertEquals("WEBP", String(b, 8, 4))
        return when (String(b, 12, 4)) {
            "VP8X" -> (1 + (u(24) or (u(25) shl 8) or (u(26) shl 16))) to (1 + (u(27) or (u(28) shl 8) or (u(29) shl 16)))
            "VP8L" -> {
                val bits = u(21) or (u(22) shl 8) or (u(23) shl 16) or (u(24) shl 24)
                (1 + (bits and 0x3fff)) to (1 + ((bits shr 14) and 0x3fff))
            }
            "VP8 " -> ((u(26) or (u(27) shl 8)) and 0x3fff) to ((u(28) or (u(29) shl 8)) and 0x3fff)
            else -> error("not a WebP image")
        }
    }
}
