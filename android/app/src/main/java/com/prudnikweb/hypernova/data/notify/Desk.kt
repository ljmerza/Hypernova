package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.Notice
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.WApproval

/** The shade, as the Android side gives it: post, cancel (failures swallowed there) and what's in it now. */
interface Tray {
    fun post(card: Card)
    fun cancel(tag: String?, id: Int)
    /** This app's notifications in the shade; may throw (meaning none). */
    fun active(): List<InShade>
}

/** One of this app's notifications in the shade: its tag, its id and the kind its extras name (null: none). */
data class InShade(val tag: String?, val id: Int, val kind: String?)

/** What the notifier reads each time: the permission, the switches, the computer's name, the hub's sessions. */
interface Env {
    fun canPost(): Boolean
    fun allows(kind: Notice.Kind): Boolean
    /** The computer's name while several are paired (`Core.notifyLabel`). */
    fun label(server: String?): String?
    /** The session as `Core.hub(server)` has it. */
    fun session(server: String?, id: String): Session?
    /** The untitled-session words. */
    fun untitled(): String
}

/** The approvals this notifier posted and hasn't forgotten, each with its computer ("" for none). */
class PostedAsks {
    private val byId = LinkedHashMap<String, String>()

    @Synchronized fun remember(id: String, server: String?) { byId[id] = server ?: "" }

    /** Forgets [id]; whether it was remembered. */
    @Synchronized fun forget(id: String): Boolean = byId.remove(id) != null

    /** Forgets and gives every approval of [server] as remembered, or every one when [server] is null. */
    @Synchronized fun take(server: String?): List<String> {
        val ids = byId.filterValues { server == null || it == server }.keys.toList()
        ids.forEach { byId.remove(it) }
        return ids
    }

    /** Forgets any approval whose notification has the id [notification]. */
    @Synchronized fun forgetNotification(notification: Int) {
        byId.keys.filter { Ids.approval(it) == notification }.forEach { byId.remove(it) }
    }

    @Synchronized fun snapshot(): Map<String, String> = LinkedHashMap(byId)
}

/** Everything the notifier does, without Android: `AndroidNotifier` hands each call here. */
class Desk(private val tray: Tray, private val env: Env) {
    private val asks = PostedAsks()

    private fun gate() = Gate(env.canPost()) { env.allows(it) }

    private fun codex(server: String?, session: String?): Boolean =
        session != null && env.session(server, session)?.codex == true

    private fun apply(m: Move) {
        when (m) {
            is Move.Show -> tray.post(m.card)
            is Move.Drop -> tray.cancel(null, m.id)
            Move.Skip -> Unit
        }
    }

    fun canPost(): Boolean = env.canPost()

    fun approval(a: WApproval, s: Session?, failed: Boolean, server: String?) {
        val m = ApprovalCards.move(gate(), a, s, failed, server, env.label(server), env.untitled())
        if (m is Move.Show) asks.remember(a.id, server)
        apply(m)
    }

    fun answered(id: String) {
        asks.forget(id)
        tray.cancel(null, Ids.approval(id))
    }

    fun notice(n: Notice, server: String?) {
        val g = gate()
        if (!g.canPost) return
        apply(NoticeCards.move(g, n, server, env.label(server), codex(server, n.sessionId)))
    }

    fun noticeFailed(n: Notice, server: String?) {
        if (!env.canPost()) return
        apply(NoticeCards.failed(true, n, server, env.label(server), codex(server, n.sessionId)))
    }

    fun answerMoved(sessionId: String, approvalId: String?, server: String?) {
        if (!env.canPost()) return
        val m = AnswerCards.moved(true, sessionId, approvalId, server, env.session(server, sessionId)?.name, env.label(server))
        if (m is Move.Show && approvalId != null) asks.forget(approvalId)
        apply(m)
    }

    fun replied(sessionId: String, server: String?) = tray.cancel(null, Ids.notice(server, sessionId))

    fun replyFailed(sessionId: String, title: String, why: String, server: String?) {
        if (!env.canPost()) return
        apply(AnswerCards.replyFailed(true, sessionId, title, why, server, env.label(server), codex(server, sessionId)))
    }

    /** Takes away what a switch now silences (by the kind its extras name), also an earlier process's. */
    fun cancelSilenced() {
        val shade = try {
            tray.active()
        } catch (e: Exception) {
            emptyList()
        }
        for (n in shade) {
            val kind = KindTag.kindOf(n.kind) ?: continue
            if (env.allows(kind)) continue
            tray.cancel(n.tag, n.id)
            asks.forgetNotification(n.id)
        }
    }

    fun cancelAccount(server: String?) = tray.cancel(null, Ids.account(server))

    fun cancelServerUpdate(server: String?) = tray.cancel(null, Ids.serverUpdate(server))

    fun cancelApproval(id: String) {
        if (asks.forget(id)) tray.cancel(null, Ids.approval(id))
    }

    fun cancelAllApprovals(server: String?) {
        asks.take(server).forEach { tray.cancel(null, Ids.approval(it)) }
    }

    /** The approvals remembered, with their computers. */
    fun remembered(): Map<String, String> = asks.snapshot()
}
