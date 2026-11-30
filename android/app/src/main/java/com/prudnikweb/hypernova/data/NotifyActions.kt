// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.Ruling
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.BuildConfig
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.NetStation
import com.prudnikweb.hypernova.data.NotifySent
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.PermitRecord
import com.prudnikweb.hypernova.widget.WidgetPush
import com.prudnikweb.hypernova.data.notify.Bag
import com.prudnikweb.hypernova.data.notify.Errand
import com.prudnikweb.hypernova.data.notify.Errands
import com.prudnikweb.hypernova.data.notify.HubFinder
import com.prudnikweb.hypernova.data.notify.HubLink
import com.prudnikweb.hypernova.data.notify.Intake
import java.util.concurrent.atomic.AtomicBoolean

/** The notifications' buttons: reads the intent, then the rules' [Errands] do the rest. */
class NotifyActions : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AndroidCore.init(context.applicationContext as Application)
        val errand = Intake.read(intent.action, IntentBag(intent), BuildConfig.DEBUG)
        if (errand == Errand.None) return
        val errands = Errands(CoreHubs, Kernel.alerts) { spellOn(context, it) }
        when (errand) {
            Errand.Sample -> errands.sample()
            is Errand.Verdict -> verdict(context, errand, errands)
            else -> {
                val held: PendingResult? = goAsync()
                try {
                    Kernel.jobs.launch {
                        try {
                            errands.run(errand)
                        } catch (e: Exception) {
                            // Nothing more to say: the broadcast still finishes.
                        } finally {
                            held?.finish()
                        }
                    }
                } catch (e: Exception) {
                    held?.finish()
                }
            }
        }
    }

    /** Allow and Deny take the widget's own path, which calls `finished` once. */
    private fun verdict(context: Context, e: Errand.Verdict, errands: Errands) {
        val held: PendingResult? = goAsync()
        val done = AtomicBoolean(false)
        val finish = { if (done.compareAndSet(false, true)) held?.finish() }
        try {
            WidgetPush.answer(
                context, e.id, e.allow, server = e.server,
                onResult = { taken ->
                    try {
                        errands.allowed(e, taken)
                    } catch (x: Exception) {
                        // The answer's outcome is the widget's; a failed re-post is swallowed.
                    }
                },
                finished = finish,
            )
        } catch (x: Exception) {
            finish()
        }
    }

    companion object {
        const val ACTION_SAMPLE = "com.prudnikweb.hypernova.notify.SAMPLE"
        const val ACTION_ALLOW = "com.prudnikweb.hypernova.notify.ALLOW"
        const val ACTION_DENY = "com.prudnikweb.hypernova.notify.DENY"
        const val ACTION_REPLY = "com.prudnikweb.hypernova.notify.REPLY"
        const val ACTION_PLAN = "com.prudnikweb.hypernova.notify.PLAN"
        const val ACTION_PICK = "com.prudnikweb.hypernova.notify.PICK"
        const val ACTION_MENU = "com.prudnikweb.hypernova.notify.MENU"
        const val EXTRA_APPROVAL = "approval"
        const val EXTRA_SESSION = "session"
        const val EXTRA_APPROVE = "approve"
        const val EXTRA_QUESTION = "question"
        const val EXTRA_LABEL = "label"
        const val EXTRA_MENU = "menu"
        const val EXTRA_CHOICE = "choice"
        const val EXTRA_SHOWN = "shownAt"
        const val EXTRA_SERVER = "server"
        const val KEY_REPLY = "reply"
    }
}

private class IntentBag(private val intent: Intent) : Bag {
    override fun text(key: String): String? = intent.getStringExtra(key)
    override fun flag(key: String): Boolean = intent.getBooleanExtra(key, false)
    override fun whole(key: String): Int? = if (intent.hasExtra(key)) intent.getIntExtra(key, -1) else null
    override fun long(key: String): Long? = if (intent.hasExtra(key)) intent.getLongExtra(key, 0L) else null
    override fun typed(): String? = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(NotifyActions.KEY_REPLY)?.toString()
}

private object CoreHubs : HubFinder {
    override fun hub(server: String?): HubLink? = Kernel.hub(server)?.let { LiveLink(it) }
    override fun forApproval(server: String?, id: String): HubLink? = Kernel.hubForApproval(server, id)?.let { LiveLink(it) }
}

private class LiveLink(private val hub: NetStation) : HubLink {
    override val serverId: String get() = hub.serverId
    override fun pending(id: String): PermitRecord? = hub.pendingApprovals.firstOrNull { it.ref == id }
    override fun session(id: String): Chat? = hub.chat(id)
    override suspend fun answer(id: String, answer: Ruling): NotifySent = hub.answerSent(id, answer).await()
    override suspend fun pressMenu(sessionId: String, menuId: String, choice: Int, shownAt: Long?): NotifySent =
        hub.answerMenuFrom(sessionId, menuId, choice, shownAt)
    override suspend fun send(sessionId: String, text: String): Result<String> = hub.deliver(sessionId, text)
}
