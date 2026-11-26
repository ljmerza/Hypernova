package com.prudnikweb.hypernova.data.phone

import com.prudnikweb.hypernova.data.StationException
import com.prudnikweb.hypernova.data.Transfer
import com.prudnikweb.hypernova.data.seemsPicture
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** What a picked file is called and how big the picker says it is. */
object PickedNames {
    /** The photo picker's URI authority. */
    const val PHOTO_PICKER = "media"

    fun name(displayName: String?, lastSegment: String?, authority: String?): String {
        val name = when {
            !displayName.isNullOrBlank() -> displayName
            else -> lastSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "file"
        }
        return if (authority == PHOTO_PICKER) photoName(name) else name
    }

    /** The photo picker names photos by number (`20.jpg`): call it `photo.jpg` instead. */
    private fun photoName(name: String): String {
        val dot = name.lastIndexOf('.')
        val base = if (dot >= 0) name.substring(0, dot) else name
        if (base.isEmpty() || !base.all { it in '0'..'9' }) return name
        val ext = if (dot >= 0) name.substring(dot + 1) else ""
        return "photo." + ext.ifEmpty { "jpg" }
    }

    /** The reported size, -1 when unknown. */
    fun size(reported: Long?): Long = reported ?: -1L

    /** [name] with its last extension (if any; a leading dot is not one) replaced by `.png` or `.jpg`. */
    fun renamed(name: String, png: Boolean): String {
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        return base + if (png) ".png" else ".jpg"
    }
}

/** How a picked picture is prepared. */
object PictureRules {
    const val MAX_SIDE = 2048
    const val SMALL_PNG_BYTES = 5L * 1024 * 1024
    const val JPEG_QUALITY = 90
    const val PNG = "image/png"
    const val JPEG = "image/jpeg"
    const val GIF = "image/gif"

    /** A GIF is never re-encoded (it would lose its animation). */
    fun reencodes(type: String): Boolean = !type.equals(GIF, ignoreCase = true)

    /**
     * A small screenshot goes untouched: a PNG of 1 byte to 5 MiB whose bounds are known and
     * at most [MAX_SIDE] on the long side. [bounds] is read only when the rest holds.
     */
    fun keepAsIs(type: String, size: Long, bounds: () -> Pair<Int, Int>?): Boolean {
        if (!type.equals(PNG, ignoreCase = true) || size !in 1..SMALL_PNG_BYTES) return false
        val (w, h) = bounds() ?: return false
        return w > 0 && h > 0 && max(w, h) <= MAX_SIDE
    }

    /** The decoded size: the long side at most [maxSide], never scaled up, each side at least 1 px. */
    fun target(width: Int, height: Int, maxSide: Int = MAX_SIDE): Pair<Int, Int> {
        val long = max(width, height)
        if (long <= maxSide) return max(1, width) to max(1, height)
        val scale = maxSide.toDouble() / long
        fun side(n: Int) = max(1, (n * scale).roundToInt()).coerceAtMost(maxSide)
        return side(width) to side(height)
    }

    /** Lossless PNG for a PNG or a picture with transparency; JPEG otherwise. */
    fun asPng(type: String, hasAlpha: Boolean): Boolean = hasAlpha || type.equals(PNG, ignoreCase = true)
}

/** A picked file, as the upload rules see it. Android's side reads it through the content resolver. */
interface PickedFile {
    val name: String
    /** The reported size, -1 when unknown. */
    val size: Long
    val type: String
    /** Width and height read without decoding the pixels, or null. */
    fun bounds(): Pair<Int, Int>?
    /** The picture decoded upright, its long side at most [maxSide] (see [PictureRules.target]), or null. */
    fun decode(maxSide: Int): DecodedPicture?
    /** A fresh stream of the file's bytes, or null when it can't be opened. */
    fun open(): InputStream?
}

/** A decoded picture in memory. */
interface DecodedPicture {
    val hasAlpha: Boolean
    fun encode(png: Boolean, quality: Int): ByteArray
    fun recycle()
}

/** How a picked file becomes a [Transfer]. */
object UploadRules {
    const val MAX_BYTES: Long = 30L * 1024 * 1024
    const val OCTET_STREAM = "application/octet-stream"
    private const val CHUNK = 64 * 1024

    fun type(mime: String?): String = mime ?: OCTET_STREAM

    fun tooBig(size: Long): Boolean = size > MAX_BYTES

    /** Throws [StationException] with [tooBig] or [unreadable]'s words when the file can't go. */
    fun prepare(file: PickedFile, tooBig: () -> String, unreadable: () -> String): Transfer {
        if (seemsPicture(file.type, file.name) && PictureRules.reencodes(file.type)) {
            picture(file)?.let { return it }
        }
        if (tooBig(file.size)) throw StationException(tooBig())
        val readable = try {
            file.open()?.use { it.read() >= 0 } ?: false
        } catch (e: Exception) {
            false
        }
        if (!readable) throw StationException(unreadable())
        return Transfer(file.name, file.type, -1L) { out -> copy(file, out) }
    }

    /** The picture re-encoded, or null for "as it is". */
    private fun picture(file: PickedFile): Transfer? {
        if (PictureRules.keepAsIs(file.type, file.size) { runCatching { file.bounds() }.getOrNull() }) return null
        val decoded = try {
            file.decode(PictureRules.MAX_SIDE)
        } catch (e: Exception) {
            null
        } ?: return null
        val png = PictureRules.asPng(file.type, decoded.hasAlpha)
        val bytes = try {
            decoded.encode(png, PictureRules.JPEG_QUALITY)
        } catch (e: Exception) {
            return null
        } finally {
            decoded.recycle()
        }
        if (bytes.isEmpty()) return null
        return Transfer(
            PickedNames.renamed(file.name, png),
            if (png) PictureRules.PNG else PictureRules.JPEG,
            bytes.size.toLong(),
        ) { out -> out.write(bytes) }
    }

    private fun copy(file: PickedFile, out: OutputStream) {
        val input = file.open() ?: throw IOException("${file.name} can no longer be opened")
        input.use { it.copyTo(out, CHUNK) }
    }
}
