package com.prudnikweb.hypernova.data.share

import androidx.compose.runtime.Immutable

@Immutable
data class ShareSession(val id: String, val name: String, val project: String, val updatedAt: Long, val ended: Boolean)

@Immutable
data class ShareProject(val path: String, val name: String, val lastActivityAt: Long?, val sessionCount: Int)

/** Where a share can go, already filtered, ordered and cut to size. */
@Immutable
class ShareChoices(val sessions: List<ShareSession>, val projects: List<ShareProject>)

/** Most recent sessions shown on the share screen. */
const val SHARE_MAX_SESSIONS = 8

/** Most recent projects shown on the share screen. */
const val SHARE_MAX_PROJECTS = 10

fun shareChoices(sessions: List<ShareSession>, projects: List<ShareProject>): ShareChoices = ShareChoices(
    sessions = sessions.filter { !it.ended }.sortedByDescending { it.updatedAt }.take(SHARE_MAX_SESSIONS),
    projects = projects.sortedByDescending { it.lastActivityAt ?: 0L }.take(SHARE_MAX_PROJECTS),
)
