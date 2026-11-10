// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.prudnikweb.hypernova.MainActivity
import com.prudnikweb.hypernova.R

/** Notification channels, approval notifications and the quiet "connected" notification. */
class AndroidNotifier(private val context: Context) : Notifier {
    private val nm = context.getSystemService(NotificationManager::class.java)
    /** The approvals notified, each with the computer it's waiting on ("" for none named). */
    private val shown = HashMap<String, String>()

    init {
        nm?.createNotificationChannel(
            NotificationChannel(APPROVALS, context.getString(R.string.notif_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                description = context.getString(R.string.notif_channel_desc)
            },
        )
        nm?.createNotificationChannel(
            NotificationChannel(SESSIONS, context.getString(R.string.notif_sessions_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.notif_sessions_channel_desc)
            },
        )
        nm?.createNotificationChannel(
            NotificationChannel(CONNECTION, context.getString(R.string.notif_connection_channel), NotificationManager.IMPORTANCE_LOW).apply {
                description = context.getString(R.string.notif_connection_channel_desc)
                setShowBadge(false)
            },
        )
    }

    override fun canPost(): Boolean = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Opens the app ([server] made the active computer first, when one is named), at [sessionId] if given. */
    private fun openApp(sessionId: String?, requestCode: Int, server: String? = null): PendingIntent {
        val i = MainActivity.command(context).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (sessionId != null) i.setAction(MainActivity.ACTION_OPEN_SESSION).putExtra(MainActivity.EXTRA_SESSION, sessionId)
        if (server != null) i.putExtra(MainActivity.EXTRA_SERVER, server)
        return PendingIntent.getActivity(context, requestCode, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /**
     * A key that is [server]'s own (data/Servers.kt): the first computer's as it always was, another's
     * with its id, so two computers' notifications (their batteries, their accounts) never replace
     * each other, nor share a tap.
     */
    private fun keyed(server: String?, key: String): String = if (server == null || server == Servers.LEGACY_ID) key else "$server:$key"

    /**
     * The small line naming where it's from, while several computers are paired: "z2", or
     * "z2, from implement:fix" for an agent's ask. Null with one computer: [agent] alone, as before.
     */
    private fun from(server: String?, agent: String?, anAgent: Boolean): String? {
        val name = Core.notifyLabel(server)
        return when {
            name == null -> agent?.let { context.getString(R.string.notif_from_agent, it) } ?: context.getString(R.string.notif_from_an_agent).takeIf { anAgent }
            agent != null -> context.getString(R.string.notif_server_from_agent, name, agent)
            anAgent -> context.getString(R.string.notif_server_from_an_agent, name)
            else -> name
        }
    }

    /**
     * "0stems needs you" (a question, a plan in their words): opens the session. One from an agent
     * the main agent started names it, "From implement:fix" (LiveHub only calls this for one still
     * waiting after 10 seconds: agents often settle their own). Words only: a notification can't
     * draw, so they read as a phrase, never "·"-joined.
     *
     * A tool's request carries Deny, and Allow when its exact command shows whole (the widget's
     * rule, [WidgetModel.answerable], kept short enough for the expanded notification); both ask
     * for the phone to be unlocked first, and the lock screen shows neither the command nor the
     * buttons. A plan has Keep planning and Approve plan; a question has its choices, or Open
     * ([NotifyButtons.forApproval]), under the same lock ([setAuthenticationRequired] needs
     * Android 12; before it, the buttons go to the expanded, unlocked notification only).
     */
    override fun approval(a: WApproval, s: Session?, failed: Boolean, server: String?) {
        if (!canPost() || nm == null) return
        if (!NotificationPrefsStore.get(context.storage).allows(Notice.Kind.Approval)) return
        // The session's name, as on its card (owner, 2026-10-31); its folder only when it has none.
        val untitled = context.getString(R.string.untitled_session)
        val project = (s?.name?.takeIf { it.isNotBlank() && it != untitled } ?: s?.project)?.takeIf { it.isNotBlank() }
        val title = when (a.kind) {
            "question" -> project?.let { context.getString(R.string.notif_question, it) } ?: context.getString(R.string.notif_question_plain)
            "plan" -> project?.let { context.getString(R.string.notif_plan, it) } ?: context.getString(R.string.notif_plan_plain)
            else -> project?.let { context.getString(R.string.notif_tool, it) } ?: context.getString(R.string.notif_tool_plain)
        }
        val exact = com.prudnikweb.hypernova.widget.WidgetModel.answerable(a, NOTIFY_MAX)?.takeIf { it.lines().size <= NOTIFY_LINES }
        val buttons = NotifyButtons.forApproval(a)
        val big = listOfNotNull(
            context.getString(R.string.notif_answer_failed).takeIf { failed },
            exact ?: a.summary,
            a.reason,
            choices(buttons),
        ).joinToString("\n")
        // What the lock screen shows: who asks, never what.
        val public = NotificationCompat.Builder(context, APPROVALS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFFFA63C.toInt())
            .setContentTitle(title)
            .setContentText(context.getString(R.string.notif_unlock_to_see))
            .build()
        val n = NotificationCompat.Builder(context, APPROVALS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFFFA63C.toInt())
            .setContentTitle(title)
            .setContentText(if (failed) context.getString(R.string.notif_answer_failed) else a.summary)
            // Who asks beyond the session: another computer's name, an agent the main agent started.
            .setSubText(from(server, a.agentLabel.takeIf { a.agentId != null }, anAgent = a.agentId != null))
            .setStyle(NotificationCompat.BigTextStyle().bigText(big))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setOnlyAlertOnce(failed)
            .setAutoCancel(true)
            .setContentIntent(openApp(a.sessionId, a.id.hashCode(), server))
            .addExtras(silenceable(Notice.Kind.Approval))
            .apply {
                if (a.kind == "tool") {
                    addAction(answer(a.id, allow = false, server))
                    if (exact != null) addAction(answer(a.id, allow = true, server))
                } else {
                    buttons?.forEachIndexed { i, b -> addAction(button(b, i, a.sessionId, a.id, server)) }
                }
            }
            .build()
        runCatching { nm.notify(a.id.hashCode(), n) }
        shown[a.id] = server.orEmpty()
    }

    /**
     * Choices on buttons in Claude Code's own words, listed whole for the expanded notification:
     * Android may cut a button's words to fit, and this is where they can be read in full. Null
     * when the buttons are the app's own (Yes, Open…).
     */
    private fun choices(buttons: List<NotifyButtons.Button>?): String? =
        buttons?.mapNotNull { it.label }?.takeIf { it.isNotEmpty() }?.joinToString("\n") { "• $it" }

    /**
     * One of [NotifyButtons]' answers (the [i]th on its notification) as an action, asking for the
     * phone to be unlocked first: an answer goes to [NotifyActions] for [server], Open opens the
     * session. [approvalId] names a question's or a plan's ask; a terminal's menu has none.
     */
    private fun button(b: NotifyButtons.Button, i: Int, sessionId: String, approvalId: String?, server: String?): NotificationCompat.Action {
        val title = b.label ?: context.getString(
            when (b.word) {
                NotifyButtons.Word.Yes -> R.string.notif_yes
                NotifyButtons.Word.No -> R.string.notif_no
                NotifyButtons.Word.ApprovePlan -> R.string.approve_plan
                NotifyButtons.Word.KeepPlanning -> R.string.keep_planning
                NotifyButtons.Word.Open, null -> R.string.notif_open
            },
        )
        // Each button its own: extras don't tell two PendingIntents apart.
        val code = ("answer:" + keyed(server, approvalId ?: sessionId) + ":" + i).hashCode()
        val pi = when (val p = b.press) {
            NotifyButtons.Press.Open -> openApp(sessionId, code, server)
            else -> {
                val intent = Intent(context, NotifyActions::class.java).putExtra(NotifyActions.EXTRA_SESSION, sessionId)
                if (server != null) intent.putExtra(NotifyActions.EXTRA_SERVER, server)
                if (approvalId != null) intent.putExtra(NotifyActions.EXTRA_APPROVAL, approvalId)
                when (p) {
                    is NotifyButtons.Press.Plan -> intent.setAction(NotifyActions.ACTION_PLAN).putExtra(NotifyActions.EXTRA_APPROVE, p.approve)
                    is NotifyButtons.Press.Pick -> intent.setAction(NotifyActions.ACTION_PICK).putExtra(NotifyActions.EXTRA_QUESTION, p.question).putExtra(NotifyActions.EXTRA_LABEL, p.label)
                    is NotifyButtons.Press.Menu -> {
                        intent.setAction(NotifyActions.ACTION_MENU).putExtra(NotifyActions.EXTRA_MENU, p.menuId).putExtra(NotifyActions.EXTRA_CHOICE, p.choice)
                        p.shownAt?.let { intent.putExtra(NotifyActions.EXTRA_SHOWN, it) }
                    }
                    NotifyButtons.Press.Open -> Unit
                }
                PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            }
        }
        return NotificationCompat.Action.Builder(0, title, pi)
            .setAuthenticationRequired(true)
            .build()
    }

    /** Allow or Deny on an approval's notification, after the phone is unlocked (data/NotifyActions.kt). */
    private fun answer(id: String, allow: Boolean, server: String?): NotificationCompat.Action {
        val intent = Intent(context, NotifyActions::class.java)
            .setAction(if (allow) NotifyActions.ACTION_ALLOW else NotifyActions.ACTION_DENY)
            .putExtra(NotifyActions.EXTRA_APPROVAL, id)
        if (server != null) intent.putExtra(NotifyActions.EXTRA_SERVER, server)
        val pi = PendingIntent.getBroadcast(context, (id + allow).hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Action.Builder(0, context.getString(if (allow) R.string.allow else R.string.deny), pi)
            .setAuthenticationRequired(true)
            .build()
    }

    /** Answered from the notification and the Mac has it: the notification goes. */
    override fun answered(id: String) {
        shown.remove(id)
        runCatching { nm?.cancel(id.hashCode()) }
    }

    /**
     * A session finished, waits in its terminal or failed (or a newer app is on the Mac) while
     * Hypernova isn't on screen. One notification per session, replaced by its next one; one that's
     * silenced (data/NotificationPrefs.kt) still takes the last one's place, so a "waiting" doesn't
     * stay behind once a session has moved on to something the owner turned off.
     */
    override fun notice(n: Notice, server: String?) {
        if (!canPost() || nm == null) return
        if (!NotificationPrefsStore.get(context.storage).allows(n.kind)) {
            runCatching { nm.cancel(noticeId(server, n.sessionId ?: n.id)) }
            return
        }
        post(n, server, failed = false)
    }

    /**
     * A menu answered from the notice didn't get through: the notice says so, its buttons there
     * again. Whatever the switches say, as [replyFailed]: it answers what the owner just did.
     */
    override fun noticeFailed(n: Notice, server: String?) {
        if (!canPost() || nm == null) return
        post(n, server, failed = true)
    }

    /**
     * The session's notice. A wait on a terminal's menu or dialog ([Notice.menu]) carries its
     * answers ([NotifyButtons.forMenu]) in place of Reply, and the lock screen shows only who
     * waits; a wait with none has Reply and Open.
     */
    private fun post(n: Notice, server: String?, failed: Boolean) {
        val nm = nm ?: return
        val menu = n.menu?.takeIf { n.kind == Notice.Kind.Waiting && n.sessionId != null }
        val buttons = menu?.let { NotifyButtons.forMenu(it, NOTIFY_MAX, NOTIFY_LINES) }
        val text = if (failed) context.getString(R.string.notif_answer_failed) else n.text
        val big = if (menu == null) text else listOfNotNull(
            context.getString(R.string.notif_answer_failed).takeIf { failed },
            asked(menu, buttons.orEmpty()),
            choices(buttons),
        ).joinToString("\n")
        // Its title as a phrase ("cosmos renderer finished"), never "cosmos renderer · Finished". A
        // limit's, the account's, a provider's and an update's titles already say it.
        val title = when (n.kind) {
            Notice.Kind.Finished -> context.getString(R.string.notice_title_finished, n.title)
            Notice.Kind.Waiting -> context.getString(R.string.notice_title_waiting, n.title)
            Notice.Kind.Error -> context.getString(R.string.notice_title_error, n.title)
            Notice.Kind.Approval, Notice.Kind.Question, Notice.Kind.Plan, Notice.Kind.Power -> context.getString(R.string.notice_title_needs_you, n.title)
            else -> n.title
        }
        val open = if (n.kind == Notice.Kind.Update && n.text.isNotEmpty()) {
            val i = MainActivity.command(context).setAction(MainActivity.ACTION_UPDATE).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (server != null) i.putExtra(MainActivity.EXTRA_SERVER, server)
            PendingIntent.getActivity(context, 7, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        } else if (n.kind == Notice.Kind.ServerUpdateFailed) {
            val i = MainActivity.command(context).setAction(MainActivity.ACTION_SERVER_UPDATE).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (server != null) i.putExtra(MainActivity.EXTRA_SERVER, server)
            // Each computer's its own: extras don't tell two PendingIntents apart.
            PendingIntent.getActivity(context, ("server-update:" + keyed(server, n.id)).hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        } else openApp(n.sessionId, keyed(server, n.sessionId ?: n.id).hashCode(), server)
        val notif = NotificationCompat.Builder(context, SESSIONS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(if (n.kind == Notice.Kind.Error || n.kind == Notice.Kind.ServerUpdateFailed) 0xFFEE4468.toInt() else 0xFF6FE0C2.toInt())
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(big))
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setOnlyAlertOnce(failed)
            .setContentIntent(open)
            .addExtras(silenceable(n.kind))
            // Another computer's (while several are paired): its name under the title.
            .setSubText(Core.notifyLabel(server))
            .apply {
                if (menu != null && n.sessionId != null) {
                    // What the lock screen shows: who waits, never what's asked.
                    setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    setPublicVersion(locked(SESSIONS, title, R.string.notif_unlock_to_answer))
                    buttons?.forEachIndexed { i, b -> addAction(button(b, i, n.sessionId, null, server)) }
                } else if ((n.kind == Notice.Kind.Finished || n.kind == Notice.Kind.Waiting) && n.sessionId != null) {
                    // Reply from the notification (after unlocking): the words go to the session as a
                    // prompt, as from its composer.
                    addAction(reply(n.sessionId, server))
                    // A wait with nothing to press here (a question in words): Open, at its card.
                    if (n.kind == Notice.Kind.Waiting) addAction(button(NotifyButtons.Button(NotifyButtons.Press.Open, NotifyButtons.Word.Open), 0, n.sessionId, null, server))
                }
            }
            .build()
        runCatching { nm.notify(noticeId(server, n.sessionId ?: n.id), notif) }
    }

    /**
     * What a terminal's menu asks, for its expanded notification. A permission dialog: its title, its
     * command (whole beside a Yes, else masked and cut, as the widget's row) and its question;
     * any other menu its question, masked.
     */
    private fun asked(m: TermMenu, buttons: List<NotifyButtons.Button>): String {
        val p = m.permission
        if (p != null) {
            val cmd = p.command?.trim()?.takeIf { it.isNotEmpty() }
            val whole = buttons.any { it.word == NotifyButtons.Word.Yes }
            val shown = cmd?.let { if (whole) it else AllowRule.oneLine(Secrets.shown(it, command = true)).take(NOTIFY_MAX) }
            return listOfNotNull(p.tool, shown, p.question).joinToString("\n")
        }
        val said = m.title?.takeIf { it.isNotBlank() } ?: m.body.lastOrNull { it.isNotBlank() }.orEmpty()
        return Secrets.shown(said, command = false)
    }

    /** The lock screen's version of a notification: who asks ([title]), never what. */
    private fun locked(channel: String, title: String, text: Int): android.app.Notification =
        NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFFFA63C.toInt())
            .setContentTitle(title)
            .setContentText(context.getString(text))
            .build()

    /**
     * An answer from a notification found its question, plan or menu had moved on (answered
     * elsewhere, changed, gone), so nothing was sent: the notification says so, with no answers
     * left on it, and opens the session. Whatever the switches say: it answers what the owner did.
     * Out of [shown], so the ask going doesn't take the explanation with it.
     */
    override fun answerMoved(sessionId: String, approvalId: String?, server: String?) {
        if (!canPost() || nm == null) return
        val name = Core.hub(server)?.session(sessionId)?.name?.takeIf { it.isNotBlank() }
        val title = name?.let { context.getString(R.string.notice_title_needs_you, it) } ?: context.getString(R.string.app_name)
        val why = context.getString(R.string.notif_moved_on)
        val channel = if (approvalId != null) APPROVALS else SESSIONS
        val notif = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFFFA63C.toInt())
            .setContentTitle(title)
            .setContentText(why)
            .setStyle(NotificationCompat.BigTextStyle().bigText(why))
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(locked(channel, title, R.string.notif_unlock_to_answer))
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(openApp(sessionId, keyed(server, approvalId ?: sessionId).hashCode(), server))
            .setSubText(Core.notifyLabel(server))
            .build()
        if (approvalId != null) shown.remove(approvalId)
        runCatching { nm.notify(approvalId?.hashCode() ?: noticeId(server, sessionId), notif) }
    }

    /** One notification per session (or per [Notice.id] without one), replaced by its next; each computer's its own. */
    private fun noticeId(server: String?, key: String) = ("session:" + keyed(server, key)).hashCode()

    /** Reply on a session's notice: a line of text, sent as a prompt (to [server]) once the phone is unlocked. */
    private fun reply(sessionId: String, server: String?): NotificationCompat.Action {
        val intent = Intent(context, NotifyActions::class.java).setAction(NotifyActions.ACTION_REPLY).putExtra(NotifyActions.EXTRA_SESSION, sessionId)
        if (server != null) intent.putExtra(NotifyActions.EXTRA_SERVER, server)
        // Mutable: the system adds the typed words to it.
        val pi = PendingIntent.getBroadcast(context, ("reply:" + keyed(server, sessionId)).hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        // "Tell Claude what's next", or Codex for a Codex session.
        val codex = Core.hub(server)?.session(sessionId)?.codex == true
        val input = androidx.core.app.RemoteInput.Builder(NotifyActions.KEY_REPLY).setLabel(context.getString(R.string.notif_reply_hint, com.prudnikweb.hypernova.ui.components.agentName(context.resources.strings, codex))).build()
        return NotificationCompat.Action.Builder(0, context.getString(R.string.notif_reply), pi)
            .addRemoteInput(input)
            .setAllowGeneratedReplies(false)
            .setAuthenticationRequired(true)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .build()
    }

    /** A reply from a session's notice reached the Mac: the notice goes. */
    override fun replied(sessionId: String, server: String?) {
        runCatching { nm?.cancel(noticeId(server, sessionId)) }
    }

    /**
     * What the switches now silence goes from the shade: read from Android's own list, each with the
     * kind it was posted with ([silenceable]), so it holds for one posted before the process last
     * ended. The permanent notification, the voice's and a failed reply carry none.
     */
    override fun cancelSilenced() {
        val manager = nm ?: return
        val prefs = NotificationPrefsStore.get(context.storage)
        val active = runCatching { manager.activeNotifications }.getOrNull() ?: return
        for (sbn in active) {
            val extras = sbn.notification.extras
            val kind = extras.getString(EXTRA_KIND)?.let { k -> Notice.Kind.entries.firstOrNull { it.name == k } } ?: continue
            if (prefs.allows(kind)) continue
            runCatching { manager.cancel(sbn.tag, sbn.id) }
            shown.keys.removeAll { it.hashCode() == sbn.id }
        }
    }

    /**
     * A reply that didn't get through: the notice says so (a notification answered with words
     * must change, or it keeps turning), and Reply is there again. Whatever the switches say: it
     * answers what the owner just did, and the words would be lost without it.
     */
    override fun replyFailed(sessionId: String, title: String, why: String, server: String?) {
        if (!canPost() || nm == null) return
        val notif = NotificationCompat.Builder(context, SESSIONS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFEE4468.toInt())
            .setContentTitle(title)
            .setContentText(why)
            .setStyle(NotificationCompat.BigTextStyle().bigText(why))
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(openApp(sessionId, keyed(server, sessionId).hashCode(), server))
            .setSubText(Core.notifyLabel(server))
            .addAction(reply(sessionId, server))
            .build()
        runCatching { nm.notify(noticeId(server, sessionId), notif) }
    }

    /**
     * The account needs nothing from the owner any more (it's fine, or only resting at a limit
     * that ends by itself): the notification that asked them to sign in or renew goes.
     */
    override fun cancelAccount(server: String?) {
        runCatching { nm?.cancel(noticeId(server, AccountWords.NOTICE_ID)) }
    }

    /** That server's update went through after all, or the setting was turned off: the failure's notification goes. */
    override fun cancelServerUpdate(server: String?) {
        runCatching { nm?.cancel(noticeId(server, SERVER_UPDATE_NOTICE)) }
    }

    override fun cancelApproval(id: String) {
        if (shown.remove(id) != null) runCatching { nm?.cancel(id.hashCode()) }
    }

    /** Every approval notified for [server] goes (its approvals are on screen now, or it's forgotten); null: every one. */
    override fun cancelAllApprovals(server: String?) {
        val ids = shown.filter { server == null || it.value == server }.keys.toList()
        for (id in ids) {
            runCatching { nm?.cancel(id.hashCode()) }
            shown.remove(id)
        }
    }

    /** The service's permanent notification: Mac name, a calm summary, and Disconnect. */
    fun connection(title: String, text: String, disconnect: PendingIntent): android.app.Notification =
        NotificationCompat.Builder(context, CONNECTION)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFF6FE0C2.toInt())
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp(null, 1))
            .addAction(0, context.getString(R.string.notif_disconnect), disconnect)
            .build()

    companion object {
        const val APPROVALS = "approvals"
        const val SESSIONS = "sessions"
        const val CONNECTION = "connection"
        const val CONNECTION_ID = 4732
        /** An Allow on a notification needs the whole command in its expanded view: this many characters, this many lines. */
        const val NOTIFY_MAX = 240
        const val NOTIFY_LINES = 4
        private const val EXTRA_KIND = "hypernova.kind"

        /** What a notification carries so [cancelSilenced] can tell what kind it is. */
        fun silenceable(kind: Notice.Kind): android.os.Bundle = android.os.Bundle().apply {
            putString(EXTRA_KIND, kind.name)
        }
    }
}
