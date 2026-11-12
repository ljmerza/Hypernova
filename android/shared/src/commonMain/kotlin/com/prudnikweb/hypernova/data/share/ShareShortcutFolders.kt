package com.prudnikweb.hypernova.data.share

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged

@Immutable
data class ShortcutSession(val cwd: String?, val project: String, val updatedAt: Long)

@Immutable
data class ShortcutProject(val path: String, val name: String, val lastActivityAt: Long)

@Immutable
data class ShortcutFolder(val path: String, val name: String)

/** How many folders the launcher icon offers. */
const val SHORTCUT_MAX_FOLDERS = 3

/** The launcher's recent folders: sessions' folders first (most recent first), then projects, each path once, at most three. */
fun shortcutFolders(sessions: List<ShortcutSession>, projects: List<ShortcutProject>): List<ShortcutFolder> {
    val projectByPath = LinkedHashMap<String, ShortcutProject>()
    for (p in projects) projectByPath.putIfAbsent(p.path, p)

    val result = ArrayList<ShortcutFolder>(SHORTCUT_MAX_FOLDERS)
    val seen = HashSet<String>()

    for (session in sessions.sortedByDescending { it.updatedAt }) {
        if (result.size >= SHORTCUT_MAX_FOLDERS) return result
        val cwd = session.cwd
        if (cwd.isNullOrBlank()) continue
        val project = projectByPath[cwd]
        if (projects.isNotEmpty() && project == null) continue
        if (!seen.add(cwd)) continue
        result += ShortcutFolder(cwd, project?.name ?: session.project)
    }
    for (project in projects.sortedByDescending { it.lastActivityAt }) {
        if (result.size >= SHORTCUT_MAX_FOLDERS) return result
        if (!seen.add(project.path)) continue
        result += ShortcutFolder(project.path, project.name)
    }
    return result
}

/** Runs until cancelled: publishes the folders each time they change and then stay the same for [settleMs]. */
@OptIn(FlowPreview::class)
suspend fun followShortcutFolders(
    read: () -> List<ShortcutFolder>,
    publish: suspend (List<ShortcutFolder>) -> Unit,
    settleMs: Long = 3_000,
) {
    snapshotFlow { read() }
        .distinctUntilChanged()
        .debounce(settleMs)
        // A burst that ends where it began (A, B, A) settles on what's already published: don't ask again.
        .distinctUntilChanged()
        .collect { publish(it) }
}
