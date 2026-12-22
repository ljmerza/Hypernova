package io.github.ljmerza.nebrio.data.notify

import io.github.ljmerza.nebrio.data.IdentityText
import io.github.ljmerza.nebrio.data.Alert
import io.github.ljmerza.nebrio.data.SERVER_UPDATE_NOTICE
import io.github.ljmerza.nebrio.data.Servers

/** Notification ids, the computer's key, and `PendingIntent` request codes. */
object Ids {
    const val CONNECTION = 4732
    /** The connection's tap: the one fixed request code. */
    const val CONNECTION_TAP = 1

    /** [key] itself on the first computer (or none), else prefixed with the computer. */
    fun keyed(server: String?, key: String): String =
        if (server == null || server == Servers.LEGACY_ID) key else "$server:$key"

    fun approval(id: String): Int = id.hashCode()

    /** A session's notice (or, without one, a notice by its own id). */
    fun notice(server: String?, sessionOrId: String): Int = noticeSubject(server, sessionOrId).hashCode()

    fun notice(server: String?, n: Alert): Int = notice(server, n.chatId ?: n.ref)

    fun account(server: String?): Int = notice(server, IdentityText.ALERT_ID)

    fun serverUpdate(server: String?): Int = notice(server, SERVER_UPDATE_NOTICE)

    fun note(server: String?, key: String): Int = noteSubject(server, key).hashCode()

    // ---- what a request code is for: the notification, named with its computer ----

    fun askSubject(server: String?, id: String): String = "approval:" + keyed(server, id)

    fun noticeSubject(server: String?, sessionOrId: String): String = "session:" + keyed(server, sessionOrId)

    fun noteSubject(server: String?, key: String): String = "note:" + (server ?: "") + ":" + key

    /**
     * A request code of its own for [purpose] on the notification [subject] ([slot]: which button). Never the
     * connection's fixed 1.
     */
    fun code(purpose: Purpose, subject: String, slot: Int = 0): Int {
        val h = "${purpose.name}#$slot@$subject".hashCode()
        return if (h == CONNECTION_TAP) 0x1EDB0A7 else h
    }
}

/** Why a `PendingIntent` is there. */
enum class Purpose { Tap, Deny, Allow, Button, Reply }

/** The receiver's actions and extras, as the notifications carry them. */
object Wire {
    const val SAMPLE = "io.github.ljmerza.nebrio.notify.SAMPLE"
    const val ALLOW = "io.github.ljmerza.nebrio.notify.ALLOW"
    const val DENY = "io.github.ljmerza.nebrio.notify.DENY"
    const val REPLY = "io.github.ljmerza.nebrio.notify.REPLY"
    const val PLAN = "io.github.ljmerza.nebrio.notify.PLAN"
    const val PICK = "io.github.ljmerza.nebrio.notify.PICK"
    const val MENU = "io.github.ljmerza.nebrio.notify.MENU"

    const val APPROVAL = "approval"
    const val SESSION = "session"
    const val APPROVE = "approve"
    const val QUESTION = "question"
    const val LABEL = "label"
    const val MENU_ID = "menu"
    const val CHOICE = "choice"
    const val SHOWN = "shownAt"
    const val SERVER = "server"
    const val KEY_REPLY = "reply"

    /** How much of a command a notification shows whole. */
    const val MAX_CHARS = 240
    const val MAX_LINES = 4
}
