package com.prudnikweb.hypernova.data.changes

import androidx.compose.runtime.Immutable

enum class FileState { Edited, New, Deleted }

/** One changed file. path is relative to the session's folder, with "/". added/removed are null when not counted. */
@Immutable
data class ChangedPath(
    val path: String,
    val state: FileState,
    val untracked: Boolean,
    val added: Int?,
    val removed: Int?,
    val binary: Boolean,
    val bySession: Boolean,
) {
    /** The last part of path. */
    val fileName: String
        get() = path.substringAfterLast('/')

    /** Everything before the last "/", or "" for a file at the top. */
    val folder: String
        get() = if ('/' in path) path.substringBeforeLast('/') else ""
}

@Immutable
data class ChangeList(
    val inRepository: Boolean,
    val branch: String?,
    val justThisSession: Boolean,
    val files: List<ChangedPath>,
    val elsewhereCount: Int,
    val secretCount: Int,
    val cutShort: Boolean,
    val linesAdded: Int,
    val linesRemoved: Int,
    val upstream: String? = null,
    val ahead: Int? = null,
    val behind: Int? = null,
    val uncommitted: Int? = null,
    val worktree: String? = null,
)

enum class RowKind { Section, Added, Removed, Same, Remark }

/** One row of a diff. oldNumber/newNumber: 0 where there's none. */
@Immutable
data class DiffRow(val kind: RowKind, val text: String, val oldNumber: Int = 0, val newNumber: Int = 0)

@Immutable
data class FileDelta(val path: String, val rows: List<DiffRow>, val cutShort: Boolean, val binary: Boolean)

/** An answer from the server. message: the server's own sentence for a failure, or null when there's none. */
sealed interface Answer<out T> {
    data class Got<T>(val value: T) : Answer<T>
    data class Failed(val message: String?) : Answer<Nothing>
}

/** A coloured stretch of one line of code. Text: a string literal. */
enum class CodeKind { Keyword, Text, Number, Comment }

/** start inclusive, end exclusive. */
@Immutable
data class CodeRun(val start: Int, val end: Int, val kind: CodeKind)
