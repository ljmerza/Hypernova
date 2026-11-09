package com.prudnikweb.hypernova.data.files

import java.io.File
import java.text.Normalizer

/** An HTTP ETag, sent back with Range and If-Range by the host, and where to pick up from. */
data class ResumePoint(val fromByte: Long, val tag: String)
data class FetchResult(val totalBytes: Long, val tag: String?)
data class WritePlace(val startAt: Long, val total: Long)

private val contentRangeShape = Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE)

/**
 * Where the body of an answer goes in the part file. For a 206, [contentRange] must read `bytes A-B/T` or
 * `bytes A-B/` followed by `*` with `A == askedFrom`, else null. Anything other than 206 is a whole body from 0.
 */
fun writePlaceFor(status: Int, askedFrom: Long, contentRange: String?, contentLength: Long): WritePlace? {
    if (status != 206) return WritePlace(0, contentLength)
    val m = contentRangeShape.matchEntire(contentRange?.trim() ?: return null) ?: return null
    val a = m.groupValues[1].toLongOrNull() ?: return null
    val b = m.groupValues[2].toLongOrNull() ?: return null
    if (a != askedFrom || b < a) return null
    val t = m.groupValues[3]
    val total = if (t == "*") (if (contentLength >= 0) a + contentLength else -1L) else (t.toLongOrNull() ?: return null)
    return WritePlace(a, total)
}

/** A short stable folder name built only from [source]: 8 hexadecimal characters (32-bit FNV-1a over UTF-8). */
fun cacheFolderName(source: String): String {
    var h = 0x811C9DC5.toInt()
    for (byte in source.toByteArray(Charsets.UTF_8)) {
        h = h xor (byte.toInt() and 0xFF)
        h *= 0x01000193
    }
    return (h.toLong() and 0xFFFFFFFFL).toString(16).padStart(8, '0')
}

private const val BAD_NAME_CHARS = "\\/:*?\"<>|"
private const val MAX_NAME = 120
private const val MAX_KEPT_EXTENSION = 12

fun cleanFileName(raw: String): String {
    val lastSep = maxOf(raw.lastIndexOf('/'), raw.lastIndexOf('\\'))
    var name = Normalizer.normalize(raw.substring(lastSep + 1), Normalizer.Form.NFC)
    name = buildString(name.length) {
        for (c in name) append(if (c.code < 32 || c in BAD_NAME_CHARS) '_' else c)
    }
    // Spaces, then dots; repeated so a dot trim can't expose a space at either end.
    name = name.trim { it == ' ' || it == '.' }
    if (name.isEmpty()) return "file"
    if (name.length <= MAX_NAME) return name
    val dot = name.lastIndexOf('.')
    val ext = if (dot > 0 && name.length - dot <= MAX_KEPT_EXTENSION) name.substring(dot) else ""
    val base = if (ext.isEmpty()) name else name.substring(0, dot)
    var keep = MAX_NAME - ext.length
    if (keep in 1..base.length && base[keep - 1].isHighSurrogate()) keep--
    return base.substring(0, keep.coerceIn(0, base.length)) + ext
}

/** The extension after the last dot, lower case; empty when there is none. */
fun extensionOf(name: String): String {
    val last = name.substringAfterLast('/')
    val dot = last.lastIndexOf('.')
    return if (dot < 0) "" else last.substring(dot + 1).lowercase()
}

private val typesByExtension = mapOf(
    // documents
    "pdf" to "application/pdf",
    "doc" to "application/msword",
    "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "xls" to "application/vnd.ms-excel",
    "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "ppt" to "application/vnd.ms-powerpoint",
    "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "odt" to "application/vnd.oasis.opendocument.text",
    "ods" to "application/vnd.oasis.opendocument.spreadsheet",
    "odp" to "application/vnd.oasis.opendocument.presentation",
    "rtf" to "application/rtf",
    "epub" to "application/epub+zip",
    // text and data
    "txt" to "text/plain",
    "log" to "text/plain",
    "md" to "text/markdown",
    "markdown" to "text/markdown",
    "csv" to "text/csv",
    "tsv" to "text/tab-separated-values",
    "html" to "text/html",
    "htm" to "text/html",
    "css" to "text/css",
    "js" to "text/javascript",
    "json" to "application/json",
    "xml" to "application/xml",
    "yaml" to "application/yaml",
    "yml" to "application/yaml",
    // archives
    "zip" to "application/zip",
    "gz" to "application/gzip",
    "tgz" to "application/gzip",
    "tar" to "application/x-tar",
    "7z" to "application/x-7z-compressed",
    "rar" to "application/vnd.rar",
    "jar" to "application/java-archive",
    "apk" to "application/vnd.android.package-archive",
    // images
    "png" to "image/png",
    "jpg" to "image/jpeg",
    "jpeg" to "image/jpeg",
    "gif" to "image/gif",
    "webp" to "image/webp",
    "svg" to "image/svg+xml",
    "bmp" to "image/bmp",
    "heic" to "image/heic",
    "heif" to "image/heif",
    "ico" to "image/x-icon",
    "tif" to "image/tiff",
    "tiff" to "image/tiff",
    // audio
    "mp3" to "audio/mpeg",
    "m4a" to "audio/mp4",
    "wav" to "audio/wav",
    "flac" to "audio/flac",
    "aac" to "audio/aac",
    "ogg" to "audio/ogg",
    "opus" to "audio/opus",
    // video
    "mp4" to "video/mp4",
    "mov" to "video/quicktime",
    "mkv" to "video/x-matroska",
    "avi" to "video/x-msvideo",
    "webm" to "video/webm",
)

const val OCTET_STREAM = "application/octet-stream"

fun typeForHandOff(name: String, servedType: String?): String {
    if (servedType != null && servedType.isNotBlank() && !servedType.trim().equals(OCTET_STREAM, ignoreCase = true)) {
        return servedType
    }
    return typesByExtension[extensionOf(name)] ?: OCTET_STREAM
}

private val noPreviewExtensions = setOf(
    "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "pages", "numbers", "key",
    "zip", "gz", "tgz", "tar", "7z", "rar",
    "mp4", "mov", "mkv", "avi", "webm", "mp3", "m4a", "wav", "flac", "aac",
    "dmg", "pkg", "apk", "aab", "jar", "exe", "iso", "sqlite", "db",
)

/** False for documents and media that can't be shown: the viewer doesn't fetch them at all. */
fun hasPreview(name: String): Boolean = extensionOf(name) !in noPreviewExtensions

/** Delete every file in [folder] and below last modified more than [maxAgeMs] ago, and remove folders left empty. */
fun sweepDownloads(folder: File, nowMs: Long, maxAgeMs: Long = 24 * 3_600_000L) {
    if (!folder.isDirectory) return
    sweepInside(folder, nowMs, maxAgeMs)
}

private fun sweepInside(dir: File, nowMs: Long, maxAgeMs: Long) {
    val children = dir.listFiles() ?: return
    for (child in children) {
        if (child.isDirectory) {
            sweepInside(child, nowMs, maxAgeMs)
            if (child.list()?.isEmpty() == true) child.delete()
        } else if (nowMs - child.lastModified() > maxAgeMs) {
            child.delete()
        }
    }
}

// ---- the transfer's states ----

sealed interface TransferState {
    data object Idle : TransferState
    /** [total] is -1 until known. */
    data class Running(val done: Long, val total: Long) : TransferState
    data class Done(val bytes: Long) : TransferState
    data class Failed(val trouble: Trouble, val done: Long) : TransferState
}

sealed interface TransferEvent {
    data class Begin(val kept: Long = 0) : TransferEvent
    data class Progress(val done: Long, val total: Long) : TransferEvent
    data class Finish(val bytes: Long) : TransferEvent
    data class Fail(val trouble: Trouble) : TransferEvent
    data object Stop : TransferEvent
}

fun nextTransferState(s: TransferState, e: TransferEvent): TransferState = when (e) {
    is TransferEvent.Begin -> when (s) {
        TransferState.Idle -> TransferState.Running(e.kept, -1)
        is TransferState.Failed -> TransferState.Running(if (s.trouble.canRetry) maxOf(s.done, e.kept) else 0, -1)
        is TransferState.Running, is TransferState.Done -> s
    }
    is TransferEvent.Progress ->
        if (s is TransferState.Running) TransferState.Running(maxOf(s.done, e.done), if (e.total > 0) e.total else s.total) else s
    is TransferEvent.Finish -> if (s is TransferState.Running) TransferState.Done(e.bytes) else s
    is TransferEvent.Fail -> if (s is TransferState.Running) TransferState.Failed(e.trouble, s.done) else s
    TransferEvent.Stop -> if (s is TransferState.Running) TransferState.Idle else s
}

/** A finished download on disk. */
class ReadyFile(val path: String, val name: String, val type: String) {
    override fun toString(): String = "ReadyFile($path, $name, $type)"
}
