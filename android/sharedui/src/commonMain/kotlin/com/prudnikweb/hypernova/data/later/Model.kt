package com.prudnikweb.hypernova.data.later

import androidx.compose.runtime.staticCompositionLocalOf
import java.time.ZoneId

/** When a deferred message should go. Days are 0 = Sunday … 6 = Saturday. */
sealed interface SendWhen {
    data object WhenFinished : SendWhen
    data object WhenLimitResets : SendWhen
    data class At(val epochMs: Long) : SendWhen
    data class Repeat(val days: Set<Int>, val hour: Int, val minute: Int) : SendWhen
}

enum class LaterStatus(val wire: String) {
    Waiting("waiting"), Ready("ready"), Held("held"), Sent("sent"), Failed("failed");

    companion object {
        fun fromWire(s: String): LaterStatus? = entries.firstOrNull { it.wire == s }
    }
}

enum class LaterWhy(val wire: String) {
    NeedsPerson("needs_person"),
    Limited("limited"),
    SessionGone("session_gone"),
    DeliveryFailed("delivery_failed"),
    RepeatStopped("repeat_stopped"),
    UnknownDelivery("unknown_delivery"),
    Missed("missed"),
    FolderGone("folder_gone");

    companion object {
        fun fromWire(s: String): LaterWhy? = entries.firstOrNull { it.wire == s }
    }
}

/** One deferred message as the server describes it. */
data class WaitingItem(
    val id: String,
    /** The session it goes to; null for an item that starts a new session ([newSession]). */
    val sessionId: String?,
    val text: String,
    val whenToSend: SendWhen,
    val status: LaterStatus = LaterStatus.Waiting,
    /** Why it is held or failed; null when none was given or the reason is not one this client knows. */
    val why: LaterWhy? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val nextAt: Long? = null,
    val lastSentAt: Long? = null,
    val timesSent: Int = 0,
    val failuresInARow: Int = 0,
    /** Set when the item starts a new session instead of going to an existing one. */
    val newSession: NewSession? = null,
    /** For a repeating new-session item, the session it started last time. */
    val lastSessionId: String? = null,
) {
    val isNewSession: Boolean get() = newSession != null
}

enum class LaterAgent(val wire: String) {
    Claude("claude"), Codex("codex");

    companion object {
        fun fromWire(s: String): LaterAgent? = entries.firstOrNull { it.wire == s }
    }
}

/** What a new-session item will start. */
data class NewSession(
    val folder: String,
    val agent: LaterAgent,
    val permissionMode: String? = null,
    val title: String? = null,
) {
    /** The folder's last component: `/home/me/dashboard/` → `dashboard`. */
    val folderName: String
        get() = folder.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifEmpty { folder }
}

/** The colour a status line takes; the UI maps it onto [nebrio.later.ui.LaterLook]. */
enum class LaterTone { Muted, Accent, Warning, Danger, Faint }

/** How times are read on this device: its zone and its 12/24-hour preference. */
data class LaterTime(val zone: ZoneId, val use24Hour: Boolean = false) {
    companion object {
        fun system(): LaterTime = LaterTime(ZoneId.systemDefault(), false)
        fun of(zoneId: String, use24Hour: Boolean = false): LaterTime = LaterTime(ZoneId.of(zoneId), use24Hour)
    }
}

/** Hosts (and tests) may provide the zone and clock preference to the UI through this. */
val LocalLaterTime = staticCompositionLocalOf { LaterTime.system() }
