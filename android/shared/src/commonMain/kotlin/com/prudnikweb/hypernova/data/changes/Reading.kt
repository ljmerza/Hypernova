package com.prudnikweb.hypernova.data.changes

import org.json.JSONArray
import org.json.JSONObject

/** Reads the value of `gitStatus` in the server's list answer. Lenient: anything absent takes its quiet default. */
fun readChangeList(changes: JSONObject): ChangeList {
    val array: JSONArray? = changes.optJSONArray("documents")
    val files = buildList {
        if (array != null) {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(readChangedPath(item))
            }
        }
    }
    return ChangeList(
        inRepository = changes.optBoolean("isRepo", false),
        branch = changes.stringOrNull("headName"),
        justThisSession = changes.stringOrNull("reach") == "chat",
        files = files,
        elsewhereCount = changes.intOrNull("elsewhereCount") ?: 0,
        secretCount = changes.intOrNull("notShown") ?: 0,
        cutShort = changes.optBoolean("beyondShown", false),
        linesAdded = changes.intOrNull("plusTotal") ?: 0,
        linesRemoved = changes.intOrNull("minusTotal") ?: 0,
        upstream = changes.stringOrNull("upstream")?.takeIf { it.isNotBlank() },
        ahead = changes.intOrNull("ahead"),
        behind = changes.intOrNull("trailing"),
        uncommitted = changes.intOrNull("uncommitted"),
        worktree = changes.stringOrNull("worktree")?.takeIf { it.isNotBlank() },
    )
}

private fun readChangedPath(item: JSONObject): ChangedPath {
    val status = item.stringOrNull("standing")?.trim().orEmpty()
    val state = when (status.firstOrNull()) {
        'A' -> FileState.New
        'D' -> FileState.Deleted
        else -> FileState.Edited
    }
    return ChangedPath(
        path = item.stringOrNull("location").orEmpty(),
        state = state,
        untracked = item.optBoolean("newFile", false),
        added = item.intOrNull("plusLines"),
        removed = item.intOrNull("minusLines"),
        binary = item.optBoolean("nonText", false),
        bySession = item.optBoolean("editedHere", false),
    )
}

private fun JSONObject.stringOrNull(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return when (val v = opt(key)) {
        is String -> v
        null -> null
        else -> v.toString()
    }
}

private fun JSONObject.intOrNull(key: String): Int? {
    if (!has(key) || isNull(key)) return null
    return when (val v = opt(key)) {
        is Number -> v.toInt()
        is String -> v.trim().toIntOrNull()
        else -> null
    }
}

private val sectionHeader = Regex("""^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@""")

/** Reads a unified diff into rows. See the specification's "Reading the differences". */
fun readDiffRows(diff: String): List<DiffRow> {
    val rows = ArrayList<DiffRow>()
    var started = false
    var oldLine = 0
    var newLine = 0
    for (raw in diff.split('\n')) {
        val line = raw.removeSuffix("\r")
        val header = if (line.startsWith("@@ -")) sectionHeader.find(line) else null
        if (header != null) {
            started = true
            oldLine = header.groupValues[1].toIntOrNull() ?: 0
            newLine = header.groupValues[3].toIntOrNull() ?: 0
            rows += DiffRow(RowKind.Section, line)
            continue
        }
        if (!started || line.isEmpty()) continue
        when (line[0]) {
            '+' -> rows += DiffRow(RowKind.Added, line.substring(1), newNumber = newLine++)
            '-' -> rows += DiffRow(RowKind.Removed, line.substring(1), oldNumber = oldLine++)
            ' ' -> rows += DiffRow(RowKind.Same, line.substring(1), oldLine++, newLine++)
            '\\' -> rows += DiffRow(RowKind.Remark, line.substring(1).removePrefix(" "))
            else -> rows += DiffRow(RowKind.Same, line, oldLine++, newLine++)
        }
    }
    return rows
}

/** One file's differences from the server's answer: rows from patch, cutShort and binary from cutShort and nonText. */
fun readFileDelta(path: String, answer: JSONObject): FileDelta = FileDelta(
    path = path,
    rows = readDiffRows(answer.stringOrNull("patch").orEmpty()),
    cutShort = answer.optBoolean("cutShort", false),
    binary = answer.optBoolean("nonText", false),
)
