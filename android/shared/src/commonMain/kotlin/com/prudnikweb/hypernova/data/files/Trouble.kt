package com.prudnikweb.hypernova.data.files

/** What the host learned from a refused request, or from failing to reach the server ([reached] = false). */
data class Refusal(
    val message: String,
    val status: Int,
    val code: String?,
    val reached: Boolean,
    val size: Long? = null,
    val max: Long? = null,
    val projectsRoot: String? = null,
    val setting: String? = null,
    val viewOnly: Boolean = false,
)

/** The host's exceptions implement this when the server refused or couldn't be reached. */
interface CarriesRefusal { val refusal: Refusal }

enum class TroubleKind { OutsideProjects, HoldsSecrets, KeyPlace, TooBig, Gone, AttachmentExpired, MacBlocked, Unreadable, WrongKind, NoConnection, Other }

data class Trouble(
    val kind: TroubleKind,
    val canRetry: Boolean,
    val message: String,
    val size: Long? = null,
    val max: Long? = null,
    val projectsRoot: String? = null,
    val isActuallyFolder: Boolean = false,
    val settingWouldOpen: Boolean = false,
    val viewOnly: Boolean = false,
)

/** The largest `max` that still counts as the limit for viewing (rather than for downloading). */
const val VIEW_LIMIT_BYTES: Long = 33_554_432L

/** A size refusal for viewing, where a download might still work: `max` unknown or at most [VIEW_LIMIT_BYTES]. */
val Trouble.isViewLimit: Boolean get() = kind == TroubleKind.TooBig && (max == null || max <= VIEW_LIMIT_BYTES)

const val BROWSE_OUTSIDE_SETTING = "openBeyondWorkspaces"

private fun refusalIn(e: Throwable?): Refusal? {
    var t = e
    var depth = 0
    while (t != null && depth < 16) {
        if (t is CarriesRefusal) return t.refusal
        if (t.cause === t) break
        t = t.cause
        depth++
    }
    return null
}

fun troubleOf(e: Throwable?): Trouble {
    val r = refusalIn(e) ?: return Trouble(TroubleKind.Other, canRetry = true, message = e?.message.orEmpty())
    val kind = when (r.code) {
        "beyond_workspaces", "no_dir" -> TroubleKind.OutsideProjects
        "private_file" -> TroubleKind.HoldsSecrets
        "folder_shut" -> TroubleKind.KeyPlace
        "oversized" -> TroubleKind.TooBig
        "nothing_there" -> TroubleKind.Gone
        "upload_missing" -> TroubleKind.AttachmentExpired
        "computer_privacy" -> TroubleKind.MacBlocked
        "opening_refused" -> TroubleKind.Unreadable
        "file_not_folder", "folder_not_file" -> TroubleKind.WrongKind
        else -> when {
            !r.reached -> TroubleKind.NoConnection
            r.status == 413 -> TroubleKind.TooBig
            r.status == 410 -> TroubleKind.AttachmentExpired
            r.status == 404 -> TroubleKind.Gone
            r.status in 500..599 -> TroubleKind.NoConnection
            else -> TroubleKind.Other
        }
    }
    return Trouble(
        kind = kind,
        canRetry = kind == TroubleKind.NoConnection,
        message = r.message,
        size = r.size,
        max = r.max,
        projectsRoot = r.projectsRoot,
        isActuallyFolder = r.code == "folder_not_file",
        settingWouldOpen = kind == TroubleKind.OutsideProjects && r.setting == BROWSE_OUTSIDE_SETTING,
        viewOnly = r.viewOnly,
    )
}
