package com.prudnikweb.hypernova.data.changes

import org.json.JSONArray
import org.json.JSONObject

/** Reads the value of `changes` in the server's list answer. Lenient: anything absent takes its quiet default. */
fun readChangeList(changes: JSONObject): ChangeList {
    val array: JSONArray? = changes.optJSONArray("files")
    val files = buildList {
        if (array != null) {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(readChangedPath(item))
            }
        }
    }
    return ChangeList(
        inRepository = changes.optBoolean("git", false),
        branch = changes.stringOrNull("branch"),
        justThisSession = changes.stringOrNull("scope") == "session",
        files = files,
        elsewhereCount = changes.intOrNull("others") ?: 0,
        secretCount = changes.intOrNull("hidden") ?: 0,
        cutShort = changes.optBoolean("more", false),
        linesAdded = changes.intOrNull("totalAdd") ?: 0,
        linesRemoved = changes.intOrNull("totalDel") ?: 0,
        upstream = changes.stringOrNull("upstream")?.takeIf { it.isNotBlank() },
        ahead = changes.intOrNull("ahead"),
        behind = changes.intOrNull("behind"),
        uncommitted = changes.intOrNull("dirty"),
        worktree = changes.stringOrNull("worktree")?.takeIf { it.isNotBlank() },
    )
}

private fun readChangedPath(item: JSONObject): ChangedPath {
    val status = item.stringOrNull("status")?.trim().orEmpty()
    val state = when (status.firstOrNull()) {
        'A' -> FileState.New
        'D' -> FileState.Deleted
        else -> FileState.Edited
    }
    return ChangedPath(
        path = item.stringOrNull("path").orEmpty(),
        state = state,
        untracked = item.optBoolean("untracked", false),
        added = item.intOrNull("add"),
        removed = item.intOrNull("del"),
        binary = item.optBoolean("binary", false),
        bySession = item.optBoolean("touched", false),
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

/** One file's differences from the server's answer: rows from diff, cutShort and binary from truncated and binary. */
fun readFileDelta(path: String, answer: JSONObject): FileDelta = FileDelta(
    path = path,
    rows = readDiffRows(answer.stringOrNull("diff").orEmpty()),
    cutShort = answer.optBoolean("truncated", false),
    binary = answer.optBoolean("binary", false),
)
