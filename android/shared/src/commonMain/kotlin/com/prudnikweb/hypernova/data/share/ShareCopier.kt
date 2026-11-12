package com.prudnikweb.hypernova.data.share

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.random.Random

/**
 * One shared file as the sending app describes it. [size] may be wrong, or -1 when unknown; [photo] files are
 * scaled down when sent, so their size doesn't matter. [open] gives the bytes, or null / throws when unreadable.
 */
class ShareSource(val name: String, val size: Long, val photo: Boolean, val open: () -> InputStream?)

/** The copies made, in the sources' order, and how many sources failed or were too big. */
class ShareCopies(val files: List<File>, val failed: Int, val tooBig: Int)

object ShareCopier {
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val NAME_MAX = 120
    private const val FOLDER_NAME_LENGTH = 8
    private const val FOLDER_ATTEMPTS = 100
    private const val CHUNK = 64 * 1024
    private const val FOLDER_ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"

    private enum class Outcome { COPIED, FAILED, TOO_BIG }

    /** Deletes what's in [root] (files and folders) last changed more than 24 hours before [now]. Never throws. */
    fun sweep(root: File, now: Long) {
        val entries = try {
            root.listFiles()
        } catch (_: Exception) {
            null
        } ?: return
        for (entry in entries) {
            try {
                if (now - entry.lastModified() > DAY_MS) entry.deleteRecursively()
            } catch (_: Exception) {
                // An old file that can't go now goes at a later sweep.
            }
        }
    }

    /** Copies each source into its own new folder under [root]. Blocking: the host calls it off the main thread. */
    fun copy(root: File, sources: List<ShareSource>, maxBytes: Long): ShareCopies {
        val files = ArrayList<File>(sources.size)
        var failed = 0
        var tooBig = 0
        for (source in sources) {
            if (!source.photo && source.size > maxBytes) {
                tooBig++
                continue
            }
            var folder: File? = null
            val outcome = try {
                folder = newFolder(root)
                val target = File(folder, safeFileName(source.name))
                copyOne(source, target, maxBytes).also { if (it == Outcome.COPIED) files += target }
            } catch (_: Exception) {
                Outcome.FAILED
            }
            when (outcome) {
                Outcome.COPIED -> Unit
                Outcome.FAILED -> failed++
                Outcome.TOO_BIG -> tooBig++
            }
            if (outcome != Outcome.COPIED) {
                try {
                    folder?.deleteRecursively()
                } catch (_: Exception) {
                    // Left for the next sweep.
                }
            }
        }
        return ShareCopies(files, failed, tooBig)
    }

    private fun copyOne(source: ShareSource, target: File, maxBytes: Long): Outcome {
        val input = source.open() ?: return Outcome.FAILED
        return input.use { stream ->
            FileOutputStream(target).use { out ->
                val buffer = ByteArray(CHUNK)
                var total = 0L
                while (true) {
                    val n = stream.read(buffer)
                    if (n < 0) break
                    if (n == 0) continue
                    total += n
                    if (!source.photo && total > maxBytes) return@use Outcome.TOO_BIG
                    out.write(buffer, 0, n)
                }
                Outcome.COPIED
            }
        }
    }

    private fun newFolder(root: File): File {
        if (!root.isDirectory && !root.mkdirs() && !root.isDirectory) throw IOException("Can't create $root")
        repeat(FOLDER_ATTEMPTS) {
            val name = String(CharArray(FOLDER_NAME_LENGTH) { FOLDER_ALPHABET[Random.nextInt(FOLDER_ALPHABET.length)] })
            val folder = File(root, name)
            if (!folder.exists() && folder.mkdir()) return folder
        }
        throw IOException("No free folder name under $root")
    }

    /** The file name a source is copied to: no path separators, at most 120 characters, never empty, `.` or `..`. */
    internal fun safeFileName(name: String): String {
        var safe = name.replace('/', '_').replace('\\', '_').replace('\u0000', '_')
        if (safe.length > NAME_MAX) {
            safe = safe.take(NAME_MAX)
            // Don't keep half of a character that needs two chars.
            if (safe.last().isHighSurrogate()) safe = safe.dropLast(1)
        }
        return if (safe.isBlank() || safe == "." || safe == "..") "file" else safe
    }
}
