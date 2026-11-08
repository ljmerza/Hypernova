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

/** The server's notes (data/ServerNotes.kt) on the phone: a channel of their own, and the last 50 ids, so none is told twice. */
class NoteNotifications(private val context: Context, private val server: String? = null) : NoteNotifier {
    private val nm = context.getSystemService(NotificationManager::class.java)
    private val prefs = context.getSharedPreferences("hypernova", Context.MODE_PRIVATE)

    init {
        nm?.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.later_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.later_channel_desc)
            },
        )
        // The channel of the Automations that are gone (docs/DECISIONS.md).
        nm?.deleteNotificationChannel("automations")
    }

    override fun firstTime(ids: List<String>): Boolean {
        val had = prefs.getString(SEEN, null)?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
        val new = ids.filter { it !in had }
        if (new.isEmpty()) return false
        prefs.edit().putString(SEEN, (had + new).takeLast(50).joinToString(",")).apply()
        return true
    }

    override fun post(key: String, title: String, text: String) {
        val can = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!can || nm == null || !NotificationPrefsStore.get(context.storage).allows(server, Notice.Kind.Later)) return
        val open = MainActivity.command(context).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (server != null) open.putExtra(MainActivity.EXTRA_SERVER, server)
        val tag = "note:${server.orEmpty()}:$key"
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFF6FE0C2.toInt())
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, tag.hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .addExtras(AndroidNotifier.silenceable(server, Notice.Kind.Later))
            .build()
        runCatching { nm.notify(tag.hashCode(), n) }
    }

    private companion object {
        const val CHANNEL = "notes"
        const val SEEN = "notesShown"
    }
}
