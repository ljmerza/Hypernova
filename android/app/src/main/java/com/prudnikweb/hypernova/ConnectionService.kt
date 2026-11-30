// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.AndroidNotifier
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.data.strings
import com.prudnikweb.hypernova.entry.EntryNames
import com.prudnikweb.hypernova.entry.FollowStep
import com.prudnikweb.hypernova.entry.NotificationSummary
import com.prudnikweb.hypernova.entry.Restart
import com.prudnikweb.hypernova.entry.ServiceLife
import com.prudnikweb.hypernova.entry.Gist
import com.prudnikweb.hypernova.entry.SummaryFollower
import com.prudnikweb.hypernova.entry.Wording

/** Keeps the app's process, and its links to the computers, alive while the app is closed. */
class ConnectionService : Service() {
    private var following: Job? = null

    private val wording = object : Wording {
        override val strings: Strings get() = this@ConnectionService.strings
        override fun text(id: Int): String = getString(id)
        override fun format(id: Int, vararg args: Any): String = getString(id, *args)
        override fun plural(id: Int, count: Int): String = resources.getQuantityString(id, count, count)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AndroidCore.init(application)
        running = true
        val first = NotificationSummary.initial(wording)
        val notification = notification(first)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(AndroidNotifier.CONNECTION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(AndroidNotifier.CONNECTION_ID, notification)
        }
        follow(SummaryFollower(first))
    }

    private fun follow(follower: SummaryFollower) {
        following = Kernel.jobs.launch {
            snapshotFlow { NotificationSummary.summarize(Kernel.running, Kernel.allHubs, wording) }
                .distinctUntilChanged()
                .collect { summary ->
                    when (val step = follower.next(summary, Kernel.needsService())) {
                        FollowStep.Stop -> stopSelf()
                        is FollowStep.Post -> post(step.summary)
                        FollowStep.Nothing -> {}
                    }
                }
        }
    }

    private fun notification(s: Gist): Notification =
        AndroidCore.notifier.connection(s.title, s.text, disconnectIntent())

    private fun post(s: Gist) {
        try {
            getSystemService(NotificationManager::class.java)?.notify(AndroidNotifier.CONNECTION_ID, notification(s))
        } catch (_: Exception) {
            // A failure to post is swallowed: the next change posts again.
        }
    }

    private fun disconnectIntent(): PendingIntent = PendingIntent.getService(
        this,
        DISCONNECT_REQUEST,
        Intent(this, ConnectionService::class.java).setAction(ACTION_DISCONNECT),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val reply = ServiceLife.onStartCommand(intent?.action) { Kernel.needsService() }
        if (reply.disconnect) Kernel.dropReach()
        if (reply.stop) stopSelf()
        return when (reply.restart) {
            Restart.Sticky -> START_STICKY
            Restart.NotSticky -> START_NOT_STICKY
        }
    }

    override fun onDestroy() {
        following?.cancel()
        following = null
        running = false
        super.onDestroy()
    }

    companion object {
        const val ACTION_DISCONNECT = EntryNames.ACTION_DISCONNECT

        private const val DISCONNECT_REQUEST = 1

        var running: Boolean by mutableStateOf(false)
            private set

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, ConnectionService::class.java))
            } catch (_: Exception) {
                // Android refuses background starts in some states.
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, ConnectionService::class.java))
            } catch (_: Exception) {
            }
        }
    }
}
