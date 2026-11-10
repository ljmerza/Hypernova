// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.widget.WidgetSync
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What the notifications' buttons do, after the phone is unlocked (Android asks first: each action
 * requires authentication). Allow and Deny on an approval go the widget's way
 * ([WidgetSync.answer]: one path, one rule, and the widget says "Allowing…" too); the notification
 * goes once the Mac has the answer, or says it didn't get through. A plan's Approve plan and Keep
 * planning, a question's choice and a terminal menu's option (data/NotifyButtons.kt) go the way
 * the session's cards send them, naming the ask, or the menu and its showing: one that has moved
 * on is refused by the computer and the notification says nothing was sent. Reply on a finished or
 * waiting session sends the words as a prompt, as its composer would. Each goes to the computer the
 * notification came from ([EXTRA_SERVER], data/Servers.kt; the active one for a notification from
 * before there were several), whichever one the app shows. Reached only through the
 * notifications' own PendingIntents (not exported).
 */
class NotifyActions : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AndroidCore.init(context.applicationContext as Application)
        val server = intent.getStringExtra(EXTRA_SERVER)
        when (intent.action) {
            ACTION_SAMPLE -> if (com.prudnikweb.hypernova.BuildConfig.DEBUG) sample()
            ACTION_ALLOW, ACTION_DENY -> {
                val id = intent.getStringExtra(EXTRA_APPROVAL) ?: return
                val async = goAsync()
                WidgetSync.answer(context, id, intent.action == ACTION_ALLOW, server = server, finished = { async.finish() }, onResult = { ok ->
                    if (ok) Core.notifier.answered(id)
                    else {
                        // Still waiting on the Mac: shown again, saying the answer didn't get through.
                        val live = Core.hub(server)
                        val a = live?.pendingApprovals?.firstOrNull { it.id == id }
                        if (a != null) Core.notifier.approval(a, live.session(a.sessionId), failed = true, server = live.serverId)
                    }
                })
            }
            ACTION_PLAN, ACTION_PICK -> {
                val id = intent.getStringExtra(EXTRA_APPROVAL) ?: return
                val sessionId = intent.getStringExtra(EXTRA_SESSION) ?: return
                val answer = if (intent.action == ACTION_PLAN) {
                    if (intent.getBooleanExtra(EXTRA_APPROVE, false)) Answer.ApprovePlan else Answer.KeepPlanning
                } else {
                    val question = intent.getStringExtra(EXTRA_QUESTION) ?: return
                    val label = intent.getStringExtra(EXTRA_LABEL) ?: return
                    // As the question card sends a single pick: its question's text, the label as Claude Code worded it.
                    Answer.Answers(mapOf(question to label))
                }
                val live = Core.hubForApproval(server, id) ?: return
                val async = goAsync()
                Core.scope.launch {
                    try {
                        // The ask's own id: one answered or gone since is refused (409), never another answered.
                        when (withTimeoutOrNull(9_000L) { live.answerSent(id, answer).await() } ?: NotifySent.Failed) {
                            NotifySent.Ok -> Core.notifier.answered(id)
                            NotifySent.Moved -> Core.notifier.answerMoved(sessionId, id, live.serverId)
                            NotifySent.Failed -> {
                                // Still waiting: shown again, saying the answer didn't get through, its buttons there again.
                                val a = live.pendingApprovals.firstOrNull { it.id == id }
                                if (a != null) Core.notifier.approval(a, live.session(a.sessionId), failed = true, server = live.serverId)
                            }
                        }
                    } finally {
                        async.finish()
                    }
                }
            }
            ACTION_MENU -> {
                val sessionId = intent.getStringExtra(EXTRA_SESSION) ?: return
                val menuId = intent.getStringExtra(EXTRA_MENU) ?: return
                val choice = intent.getIntExtra(EXTRA_CHOICE, -1).takeIf { it >= 0 } ?: return
                val shownAt = if (intent.hasExtra(EXTRA_SHOWN)) intent.getLongExtra(EXTRA_SHOWN, 0L) else null
                val live = Core.hub(server) ?: return
                val async = goAsync()
                Core.scope.launch {
                    try {
                        // The menu's id and its showing: one answered, changed or shown again since is refused, nothing pressed.
                        when (withTimeoutOrNull(9_000L) { live.answerMenuFrom(sessionId, menuId, choice, shownAt) } ?: NotifySent.Failed) {
                            // The notice goes, as after a reply.
                            NotifySent.Ok -> Core.notifier.replied(sessionId, server)
                            NotifySent.Moved -> Core.notifier.answerMoved(sessionId, null, server)
                            NotifySent.Failed -> {
                                val s = live.session(sessionId)
                                val m = s?.menu?.takeIf { it.id == menuId }
                                if (m == null) Core.notifier.answerMoved(sessionId, null, server)
                                else Core.notifier.noticeFailed(Notice("menu:$sessionId", Notice.Kind.Waiting, sessionId, s.name, m.title ?: s.name, menu = m), server)
                            }
                        }
                    } finally {
                        async.finish()
                    }
                }
            }
            ACTION_REPLY -> {
                val sessionId = intent.getStringExtra(EXTRA_SESSION) ?: return
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString()?.trim().orEmpty()
                val live = Core.hub(server)
                val title = live?.session(sessionId)?.name ?: context.getString(R.string.app_name)
                if (text.isEmpty()) { Core.notifier.replied(sessionId, server); return }
                if (live == null) {
                    Core.notifier.replyFailed(sessionId, title, context.getString(R.string.notif_reply_failed), server)
                    return
                }
                val async = goAsync()
                Core.scope.launch {
                    try {
                        // A broadcast can't hold the process for long: what hasn't landed by then is said as not sent.
                        val sent = withTimeoutOrNull(9_000L) { live.send(sessionId, text) }
                        if (sent?.isSuccess == true) Core.notifier.replied(sessionId, server)
                        else Core.notifier.replyFailed(sessionId, title, sent?.exceptionOrNull()?.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.notif_reply_failed), server)
                    } finally {
                        async.finish()
                    }
                }
            }
        }
    }

    /**
     * Debug builds: an approval's and a finished session's notification on sample data, to see
     * them without a Mac (nothing is answered or sent: there's no hub):
     *
     *     adb shell run-as com.prudnikweb.hypernova am broadcast --user 0 \
     *       -n com.prudnikweb.hypernova/.data.NotifyActions -a com.prudnikweb.hypernova.notify.SAMPLE
     */
    private fun sample() {
        val now = System.currentTimeMillis()
        val s = Session(hex = "c7", id = "sample-session", name = "release landing copy", project = "0stems", state = SessionState.NeedsYou, model = "opus", mode = "default", activity = "", updatedAt = now)
        Core.notifier.approval(
            WApproval(
                id = "sample-approval", sessionId = s.id, createdAt = now, expiresAt = null, kind = "tool", toolName = "Bash",
                summary = "Bash: git push origin main", input = mapOf("command" to "git push origin main"), reason = null,
                canAlways = true, questions = emptyList(), plan = null,
            ),
            s,
        )
        Core.notifier.notice(Notice("sample-notice", Notice.Kind.Finished, "sample-finished", "hypernova-01", "Both audits are in. Want me to start on the fixes?"))
    }

    companion object {
        /** Debug builds only: the sample notifications ([sample]). */
        const val ACTION_SAMPLE = "com.prudnikweb.hypernova.notify.SAMPLE"
        const val ACTION_ALLOW = "com.prudnikweb.hypernova.notify.ALLOW"
        const val ACTION_DENY = "com.prudnikweb.hypernova.notify.DENY"
        const val ACTION_REPLY = "com.prudnikweb.hypernova.notify.REPLY"
        /** Approve plan or Keep planning ([EXTRA_APPROVE]) on a plan's ask. */
        const val ACTION_PLAN = "com.prudnikweb.hypernova.notify.PLAN"
        /** One choice ([EXTRA_LABEL]) for a question's ask ([EXTRA_QUESTION]). */
        const val ACTION_PICK = "com.prudnikweb.hypernova.notify.PICK"
        /** Option [EXTRA_CHOICE] of a terminal's menu [EXTRA_MENU], in its showing [EXTRA_SHOWN]. */
        const val ACTION_MENU = "com.prudnikweb.hypernova.notify.MENU"
        const val EXTRA_APPROVAL = "approval"
        const val EXTRA_SESSION = "session"
        const val EXTRA_APPROVE = "approve"
        const val EXTRA_QUESTION = "question"
        const val EXTRA_LABEL = "label"
        const val EXTRA_MENU = "menu"
        const val EXTRA_CHOICE = "choice"
        const val EXTRA_SHOWN = "shownAt"
        /** The paired computer the notification came from (data/Servers.kt): the answer goes there. */
        const val EXTRA_SERVER = "server"
        const val KEY_REPLY = "reply"
    }
}
