package com.prudnikweb.hypernova.data

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.ImageBitmap
import com.prudnikweb.hypernova.R
import androidx.compose.ui.graphics.asImageBitmap
import com.prudnikweb.hypernova.data.phone.DecodedPicture
import com.prudnikweb.hypernova.data.phone.PickedFile
import com.prudnikweb.hypernova.data.phone.PickedNames
import com.prudnikweb.hypernova.data.phone.PictureRules
import com.prudnikweb.hypernova.data.phone.RecentCache
import com.prudnikweb.hypernova.data.phone.Thumbnails
import com.prudnikweb.hypernova.data.phone.UploadRules
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer

val DraftDocument.thumbImage: ImageBitmap? get() = preview as? ImageBitmap

object Chosen {
    const val BYTE_CAP: Long = UploadRules.MAX_BYTES

    fun nameAndSize(context: Context, uri: Uri): Pair<String, Long> {
        var display: String? = null
        var size: Long? = null
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (n >= 0 && !c.isNull(n)) display = c.getString(n)
                    val s = c.getColumnIndex(OpenableColumns.SIZE)
                    if (s >= 0 && !c.isNull(s)) size = c.getLong(s)
                }
            }
        } catch (e: Exception) {
            display = null
            size = null
        }
        return PickedNames.name(display, uri.lastPathSegment, uri.authority) to PickedNames.size(size)
    }

    fun mediaType(context: Context, uri: Uri): String? = try {
        context.contentResolver.getType(uri)
    } catch (e: Exception) {
        null
    }

    suspend fun load(context: Context, uri: Uri): Transfer = withContext(Dispatchers.IO) {
        UploadRules.prepare(
            PickedUri(context, uri),
            tooBig = { context.getString(R.string.enclose_too_big) },
            unreadable = { context.getString(R.string.enclose_unreadable) },
        )
    }

    suspend fun miniature(context: Context, uri: Uri, px: Int = 256): ImageBitmap? = withContext(Dispatchers.IO) {
        try {
            decodeUpright(ImageDecoder.createSource(context.contentResolver, uri), px).asImageBitmap()
        } catch (e: Exception) {
            null
        }
    }

    fun miniature(bytes: ByteArray, px: Int = 320): ImageBitmap? = try {
        decodeUpright(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), px).asImageBitmap()
    } catch (e: Exception) {
        null
    }
}

object Previews {
    private val cache = RecentCache<String, ImageBitmap>(Thumbnails.KEEP)

    fun get(path: String): ImageBitmap? = cache[path]

    fun keep(path: String, image: ImageBitmap) {
        cache[path] = image
    }
}

/** Android's decoder, which applies the camera's rotation, scaled to [PictureRules.target] into a software bitmap. */
private fun decodeUpright(source: ImageDecoder.Source, maxSide: Int): Bitmap =
    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val (w, h) = PictureRules.target(info.size.width, info.size.height, maxSide)
        decoder.setTargetSize(w, h)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }

private class PickedUri(context: Context, private val uri: Uri) : PickedFile {
    private val resolver: ContentResolver = context.contentResolver
    private val info = Chosen.nameAndSize(context, uri)

    override val name: String = info.first
    override val size: Long = info.second
    override val type: String = UploadRules.type(Chosen.mediaType(context, uri))

    override fun bounds(): Pair<Int, Int>? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val stream = resolver.openInputStream(uri) ?: return null
        stream.use { BitmapFactory.decodeStream(it, null, options) }
        return options.outWidth to options.outHeight
    }

    override fun decode(maxSide: Int): DecodedPicture =
        BitmapPicture(decodeUpright(ImageDecoder.createSource(resolver, uri), maxSide))

    override fun open(): InputStream? = resolver.openInputStream(uri)
}

private class BitmapPicture(private val bitmap: Bitmap) : DecodedPicture {
    override val hasAlpha: Boolean get() = bitmap.hasAlpha()

    override fun encode(png: Boolean, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val format = if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        if (!bitmap.compress(format, quality, out)) throw IOException("the picture could not be encoded")
        return out.toByteArray()
    }

    override fun recycle() = bitmap.recycle()
}
