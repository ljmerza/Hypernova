package com.prudnikweb.hypernova.data.files

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

enum class RowLock { Secret, LeadsOutside, KeyFolder }

@Immutable
data class FolderRow(
    val name: String,
    val path: String,
    val isFolder: Boolean,
    val size: Long,
    val changedAt: Long,
    val type: String?,
    val lock: RowLock? = null,
)

@Immutable
data class FolderPage(val path: String, val rows: List<FolderRow>, val cutShort: Boolean, val total: Int)

/** Something the server sent us to show, as bytes. [viewOnly]: the server shows this but won't let it leave. */
class OpenedFile(val bytes: ByteArray, val type: String?, val viewOnly: Boolean)

/** Folders first, then by name ignoring case (exact name breaks ties so the order is stable). */
internal val rowOrder: Comparator<FolderRow> =
    compareBy<FolderRow> { !it.isFolder }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        .thenBy { it.name }

fun parseFolderPage(answer: JSONObject, askedPath: String): FolderPage {
    val path = stringOrNull(answer, "location")?.takeIf { it.isNotEmpty() } ?: askedPath
    val entries: JSONArray = answer.optJSONArray("listing") ?: JSONArray()
    val rows = ArrayList<FolderRow>(entries.length())
    for (i in 0 until entries.length()) {
        val e = entries.optJSONObject(i) ?: continue
        val entryPath = stringOrNull(e, "location")?.takeIf { it.isNotEmpty() } ?: continue
        val name = stringOrNull(e, "handle")?.takeIf { it.isNotEmpty() } ?: lastPart(entryPath)
        val isFolder = stringOrNull(e, "category") == "directory"
        val size = e.optLong("byteCount", 0L).coerceAtLeast(0L)
        val mtime = e.optLong("modifiedTime", 0L).let { if (it > 0) it else 0L }
        val mime = stringOrNull(e, "mediaType")?.takeIf { it.isNotBlank() }
        rows += FolderRow(name, entryPath, isFolder, size, mtime, mime, lockOf(e))
    }
    rows.sortWith(rowOrder)
    val cutShort = answer.optBoolean("cutShort", false)
    val total = if (answer.has("count") && !answer.isNull("count")) answer.optInt("count", rows.size) else rows.size
    return FolderPage(path, rows, cutShort, maxOf(total, rows.size))
}

private fun lockOf(e: JSONObject): RowLock? {
    if (!e.has("guardedBy") || e.isNull("guardedBy")) return null
    return when (e.opt("guardedBy")) {
        "beyond" -> RowLock.LeadsOutside
        "directory" -> RowLock.KeyFolder
        else -> RowLock.Secret
    }
}

private fun stringOrNull(o: JSONObject, key: String): String? {
    if (!o.has(key) || o.isNull(key)) return null
    val v = o.opt(key)
    return v as? String ?: v?.toString()
}

/** The last part of a path, ignoring any trailing slash. */
fun lastPart(path: String): String {
    val trimmed = path.trimEnd('/')
    if (trimmed.isEmpty()) return "/"
    return trimmed.substringAfterLast('/')
}

/** Strip any trailing `/`, remove the last path part; an empty result is `/`. */
fun parentPath(path: String): String {
    val trimmed = path.trimEnd('/')
    val idx = trimmed.lastIndexOf('/')
    val up = if (idx < 0) "" else trimmed.substring(0, idx)
    return up.ifEmpty { "/" }
}

internal fun samePath(a: String, b: String): Boolean {
    val x = a.trimEnd('/').ifEmpty { "/" }
    val y = b.trimEnd('/').ifEmpty { "/" }
    return x == y
}
