package com.prudnikweb.hypernova.data

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.prudnikweb.hypernova.data.Core
import com.prudnikweb.hypernova.MainActivity
import com.prudnikweb.hypernova.data.Notice
import com.prudnikweb.hypernova.data.NotificationPrefsStore
import com.prudnikweb.hypernova.data.Notifier
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.WApproval
import com.prudnikweb.hypernova.ui.components.agentName
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.data.strings
import com.prudnikweb.hypernova.data.notify.Card
import com.prudnikweb.hypernova.data.notify.ConnectionCard
import com.prudnikweb.hypernova.data.notify.Desk
import com.prudnikweb.hypernova.data.notify.Door
import com.prudnikweb.hypernova.data.notify.Env
import com.prudnikweb.hypernova.data.notify.Fire
import com.prudnikweb.hypernova.data.notify.InShade
import com.prudnikweb.hypernova.data.notify.KindTag
import com.prudnikweb.hypernova.data.notify.Lane
import com.prudnikweb.hypernova.data.notify.Loudness
import com.prudnikweb.hypernova.data.notify.Opening
import com.prudnikweb.hypernova.data.notify.Say
import com.prudnikweb.hypernova.data.notify.Sort
import com.prudnikweb.hypernova.data.notify.Tray
import com.prudnikweb.hypernova.data.notify.Urgency
import com.prudnikweb.hypernova.data.notify.spell

/** The system's notifications: every decision is the rules' [Desk]; this only speaks Android. */
class AndroidNotifier(context: Context) : Notifier {
    private val context: Context = context.applicationContext ?: context
    private val manager: NotificationManager? = managerOf(this.context)
    private val desk = Desk(AndroidTray(this.context, manager), AndroidEnv(this.context))

    init {
        Lane.notifier.forEach { makeLane(this.context, manager, it) }
    }

    override fun canPost(): Boolean = desk.canPost()

    override fun approval(a: WApproval, s: Session?, failed: Boolean, server: String?) = desk.approval(a, s, failed, server)

    override fun answered(id: String) = desk.answered(id)

    override fun notice(n: Notice, server: String?) = desk.notice(n, server)

    override fun noticeFailed(n: Notice, server: String?) = desk.noticeFailed(n, server)

    override fun answerMoved(sessionId: String, approvalId: String?, server: String?) = desk.answerMoved(sessionId, approvalId, server)

    override fun replied(sessionId: String, server: String?) = desk.replied(sessionId, server)

    override fun replyFailed(sessionId: String, title: String, why: String, server: String?) = desk.replyFailed(sessionId, title, why, server)

    override fun cancelSilenced() = desk.cancelSilenced()

    override fun cancelAccount(server: String?) = desk.cancelAccount(server)

    override fun cancelServerUpdate(server: String?) = desk.cancelServerUpdate(server)

    override fun cancelApproval(id: String) = desk.cancelApproval(id)

    override fun cancelAllApprovals(server: String?) = desk.cancelAllApprovals(server)

    fun connection(title: String, text: String, disconnect: PendingIntent): Notification =
        buildCard(context, ConnectionCard.of(title, text), disconnect)

    companion object {
        const val APPROVALS = "approvals"
        const val SESSIONS = "sessions"
        const val CONNECTION = "connection"
        const val CONNECTION_ID = 4732
        const val NOTIFY_MAX = 240
        const val NOTIFY_LINES = 4

        fun silenceable(kind: Notice.Kind): Bundle = Bundle().apply { putString(KindTag.KEY, KindTag.name(kind)) }
    }
}

// ---- shared with NotifyActions and NoteNotifications ----

internal fun managerOf(context: Context): NotificationManager? = try {
    context.getSystemService(NotificationManager::class.java)
} catch (e: Exception) {
    null
}

/** Below Android 13 always; from 13, whether POST_NOTIFICATIONS is granted. */
internal fun canPostOn(context: Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

internal fun allowsOn(context: Context, kind: Notice.Kind): Boolean = NotificationPrefsStore.get(context.storage).allows(kind)

internal fun spellOn(context: Context, s: Say): String = s.spell(
    { id, args -> if (args.isEmpty()) context.getString(id) else context.getString(id, *args.toTypedArray()) },
    { codex -> agentName(context.resources.strings, codex) },
)

internal fun makeLane(context: Context, manager: NotificationManager?, lane: Lane) {
    val m = manager ?: return
    try {
        val importance = when (lane.loudness) {
            Loudness.Low -> NotificationManager.IMPORTANCE_LOW
            Loudness.Default -> NotificationManager.IMPORTANCE_DEFAULT
            Loudness.High -> NotificationManager.IMPORTANCE_HIGH
        }
        val channel = NotificationChannel(lane.id, context.getString(lane.label), importance)
        channel.description = context.getString(lane.description)
        channel.setShowBadge(lane.badge)
        m.createNotificationChannel(channel)
    } catch (e: Exception) {
        // A channel that can't be made: posting on it fails, and that is swallowed.
    }
}

internal class AndroidTray(private val context: Context, private val manager: NotificationManager?) : Tray {
    override fun post(card: Card) {
        val m = manager ?: return
        try {
            m.notify(card.id, buildCard(context, card, null))
        } catch (e: Exception) {
            // Not posted (no permission, a system that refused): nothing more to do.
        }
    }

    override fun cancel(tag: String?, id: Int) {
        val m = manager ?: return
        try {
            m.cancel(tag, id)
        } catch (e: Exception) {
            // Nothing to take away.
        }
    }

    override fun active(): List<InShade> {
        val m = manager ?: return emptyList()
        return m.activeNotifications.map { InShade(it.tag, it.id, it.notification.extras?.getString(KindTag.KEY)) }
    }
}

private class AndroidEnv(private val context: Context) : Env {
    override fun canPost(): Boolean = canPostOn(context)
    override fun allows(kind: Notice.Kind): Boolean = allowsOn(context, kind)
    override fun label(server: String?): String? = Core.notifyLabel(server)
    override fun session(server: String?, id: String): Session? = Core.hub(server)?.session(id)
    override fun untitled(): String = context.getString(R.string.untitled_session)
}

private const val IMMUTABLE = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

private fun openingIntent(context: Context, o: Opening, code: Int): PendingIntent {
    val intent = MainActivity.command(context).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
    when (o.door) {
        Door.App -> Unit
        Door.Session -> intent.action = MainActivity.ACTION_OPEN_SESSION
        Door.AppUpdate -> intent.action = MainActivity.ACTION_UPDATE
        Door.ServerUpdate -> intent.action = MainActivity.ACTION_SERVER_UPDATE
    }
    o.server?.let { intent.putExtra(MainActivity.EXTRA_SERVER, it) }
    o.session?.let { intent.putExtra(MainActivity.EXTRA_SESSION, it) }
    return PendingIntent.getActivity(context, code, intent, IMMUTABLE)
}

private fun broadcastIntent(context: Context, b: Fire.Broadcast, code: Int): PendingIntent {
    val intent = Intent(context, NotifyActions::class.java).setAction(b.action)
    for ((key, value) in b.extras) {
        when (value) {
            is String -> intent.putExtra(key, value)
            is Boolean -> intent.putExtra(key, value)
            is Int -> intent.putExtra(key, value)
            is Long -> intent.putExtra(key, value)
            else -> intent.putExtra(key, value.toString())
        }
    }
    val flags = when {
        !b.mutable -> IMMUTABLE
        Build.VERSION.SDK_INT >= 31 -> PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        else -> PendingIntent.FLAG_UPDATE_CURRENT
    }
    return PendingIntent.getBroadcast(context, code, intent, flags)
}

/** Builds [card]; [given] is what a [Fire.Given] button sends. */
internal fun buildCard(context: Context, card: Card, given: PendingIntent?): Notification {
    val b = NotificationCompat.Builder(context, card.lane.id)
        .setSmallIcon(R.drawable.ic_notification)
        .setColor(card.hue.argb)
        .setContentTitle(spellOn(context, card.title))
        .setContentText(spellOn(context, card.text))
        .setContentIntent(openingIntent(context, card.tap, card.tapCode))
        .setCategory(
            when (card.sort) {
                Sort.Message -> NotificationCompat.CATEGORY_MESSAGE
                Sort.Status -> NotificationCompat.CATEGORY_STATUS
                Sort.Service -> NotificationCompat.CATEGORY_SERVICE
            },
        )
        .setPriority(
            when (card.urgency) {
                Urgency.Low -> NotificationCompat.PRIORITY_LOW
                Urgency.Default -> NotificationCompat.PRIORITY_DEFAULT
                Urgency.High -> NotificationCompat.PRIORITY_HIGH
            },
        )
        .setAutoCancel(card.autoCancel)
        .setOnlyAlertOnce(card.alertOnce)
        .setOngoing(card.ongoing)
        .setShowWhen(card.showTime)
    if (card.silent) b.setSilent(true)
    if (card.immediate) b.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
    card.big?.let { b.setStyle(NotificationCompat.BigTextStyle().bigText(spellOn(context, it))) }
    card.sub?.let { b.setSubText(spellOn(context, it)) }
    card.kind?.let { b.addExtras(AndroidNotifier.silenceable(it)) }
    card.locked?.let { l ->
        b.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        b.setPublicVersion(
            NotificationCompat.Builder(context, l.lane.id)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(l.hue.argb)
                .setContentTitle(spellOn(context, l.title))
                .setContentText(spellOn(context, l.text))
                .build(),
        )
    }
    for (act in card.acts) {
        val intent = when (val f = act.fire) {
            is Fire.Open -> openingIntent(context, f.to, act.code)
            is Fire.Broadcast -> broadcastIntent(context, f, act.code)
            Fire.Given -> given ?: continue
        }
        val a = NotificationCompat.Action.Builder(0, spellOn(context, act.words), intent)
        if (act.unlock) a.setAuthenticationRequired(true)
        act.typed?.let { t ->
            a.addRemoteInput(RemoteInput.Builder(t.key).setLabel(spellOn(context, t.label)).build())
            a.setAllowGeneratedReplies(false)
            a.setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
        }
        b.addAction(a.build())
    }
    return b.build()
}
