package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.AccountWords
import com.prudnikweb.hypernova.data.Notice
import com.prudnikweb.hypernova.data.SERVER_UPDATE_NOTICE
import com.prudnikweb.hypernova.data.Servers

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

    fun notice(server: String?, n: Notice): Int = notice(server, n.sessionId ?: n.id)

    fun account(server: String?): Int = notice(server, AccountWords.NOTICE_ID)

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
    const val SAMPLE = "com.prudnikweb.hypernova.notify.SAMPLE"
    const val ALLOW = "com.prudnikweb.hypernova.notify.ALLOW"
    const val DENY = "com.prudnikweb.hypernova.notify.DENY"
    const val REPLY = "com.prudnikweb.hypernova.notify.REPLY"
    const val PLAN = "com.prudnikweb.hypernova.notify.PLAN"
    const val PICK = "com.prudnikweb.hypernova.notify.PICK"
    const val MENU = "com.prudnikweb.hypernova.notify.MENU"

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
