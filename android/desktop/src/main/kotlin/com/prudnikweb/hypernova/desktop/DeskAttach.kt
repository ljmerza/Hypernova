package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.prudnikweb.hypernova.ui.platform.AttachSource
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.Transfer
import com.prudnikweb.hypernova.data.seemsPicture
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.io.File
import java.io.OutputStream
import java.net.URLConnection
import java.nio.file.Files

/**
 * Files from this computer for a prompt, by the phone's rules: a photo goes at most 2048 px on its long side, as a JPEG
 * (or a PNG if it was one); a PNG small enough, and a GIF, go as they are; anything else goes as it is, up to
 * [MAX_BYTES]. What Skia can't read goes as it is too. Every source is a [File].
 */
object DeskAttach : AttachSource {
    /** The largest file (not a picture, which is made smaller) that may go: 30 MiB. */
    const val MAX_BYTES: Long = 30L * 1024 * 1024

    private const val OCTET_STREAM = "application/octet-stream"
    private const val GIF = "image/gif"
    private const val PNG = "image/png"
    private const val JPEG = "image/jpeg"

    /** The long side a photo is brought down to. */
    private const val LONG_SIDE = 2048

    /** The largest PNG that goes as it is (when its long side fits too). */
    private const val PNG_AS_IS_BYTES = 5L * 1024 * 1024

    /** The phone's JPEG quality. */
    private const val JPEG_QUALITY = 88

    /** The file's name and its length in bytes. */
    override fun nameAndSize(source: Any): Pair<String, Long> {
        val file = source as File
        return file.name to file.length()
    }

    /** Whether the file is a picture, by its media type or [name]. */
    override fun isImage(source: Any, name: String): Boolean = seemsPicture(mediaTypeOf(source as File), name)

    /** A picture always fits (it's made smaller); anything else up to [MAX_BYTES]. */
    override fun fits(image: Boolean, size: Long): Boolean = image || size <= MAX_BYTES

    /** The platform's small preview of the file's bytes; null when that fails. */
    override suspend fun thumbnail(source: Any): ImageBitmap? = withContext(Dispatchers.IO) {
        try {
            SharedUi.platform.images.thumbnail((source as File).readBytes())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** The file ready to upload: a picture (not a GIF) by the photo rule when it applies, else the file as it is. */
    override suspend fun read(source: Any): Transfer = withContext(Dispatchers.IO) {
        val file = source as File
        val type = mediaTypeOf(file)
        val photo = if (seemsPicture(type, file.name) && type != GIF) shrinkPhoto(file, type) else null
        photo ?: asItIs(file, type)
    }

    /** Deletes our own copy, ignoring a failure. */
    override suspend fun discard(source: Any) {
        withContext(Dispatchers.IO) {
            try {
                (source as File).delete()
            } catch (_: Exception) {
                // Gone already, or not ours to delete: nothing to do.
            }
        }
    }

    /** The system's guess at the file's media type, else one from its name, else plain bytes. */
    private fun mediaTypeOf(file: File): String {
        val probed = try {
            Files.probeContentType(file.toPath())
        } catch (_: Exception) {
            null
        }
        if (!probed.isNullOrBlank()) return probed
        val named = try {
            URLConnection.guessContentTypeFromName(file.name)
        } catch (_: Exception) {
            null
        }
        return if (named.isNullOrBlank()) OCTET_STREAM else named
    }

    private fun asItIs(file: File, type: String): Transfer =
        Transfer(file.name, type, file.length()) { out -> file.inputStream().use { it.copyTo(out) } }

    /**
     * The photo rule: the picture at most [LONG_SIDE] on its long side, as a PNG for a PNG, else a JPEG. Null (so it
     * goes as it is) when Skia can't read it, when it's a PNG small enough already, or when encoding fails.
     */
    private fun shrinkPhoto(file: File, type: String): Transfer? {
        val png = type == PNG
        val bytes = file.readBytes()
        val image = try {
            Image.makeFromEncoded(bytes)
        } catch (_: Exception) {
            return null
        }
        try {
            val w = image.width
            val h = image.height
            if (w <= 0 || h <= 0) return null
            val long = maxOf(w, h)
            if (png && bytes.size <= PNG_AS_IS_BYTES && long <= LONG_SIDE) return null
            val scale = minOf(1.0, LONG_SIDE.toDouble() / long)
            val nw = Math.round(w * scale).toInt().coerceAtLeast(1)
            val nh = Math.round(h * scale).toInt().coerceAtLeast(1)
            val encoded = redraw(image, nw, nh, png) ?: return null
            val base = file.name.substringBeforeLast('.')
            val name = if (png) "${base}.png" else "${base}.jpg"
            return Transfer(name, if (png) PNG else JPEG, encoded.size.toLong()) { out: OutputStream -> out.write(encoded) }
        } catch (_: Exception) {
            return null
        } finally {
            image.close()
        }
    }

    /** [image] drawn into a raster surface [w] by [h] and encoded; null when encoding fails. */
    private fun redraw(image: Image, w: Int, h: Int, png: Boolean): ByteArray? {
        val surface = Surface.makeRasterN32Premul(w, h)
        try {
            surface.canvas.drawImageRect(
                image,
                Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
                Rect.makeWH(w.toFloat(), h.toFloat()),
                SamplingMode.MITCHELL,
                null,
                true,
            )
            val snapshot = surface.makeImageSnapshot()
            try {
                val data = if (png) snapshot.encodeToData(EncodedImageFormat.PNG) else snapshot.encodeToData(EncodedImageFormat.JPEG, JPEG_QUALITY)
                return data?.bytes
            } finally {
                snapshot.close()
            }
        } finally {
            surface.close()
        }
    }
}
