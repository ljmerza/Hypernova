// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.widget

import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.prudnikweb.hypernova.MainActivity
import com.prudnikweb.hypernova.widget.rules.ActionPlan
import com.prudnikweb.hypernova.widget.rules.ActionRoute
import com.prudnikweb.hypernova.widget.rules.IntentKeys
import com.prudnikweb.hypernova.widget.rules.TapPlan
import com.prudnikweb.hypernova.widget.rules.TapRoute
import java.util.concurrent.atomic.AtomicBoolean

/** The provider: every callback only asks for a picture. */
class SessionsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) = held(context)

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) =
        held(context)

    override fun onEnabled(context: Context) = ask(context)

    override fun onDisabled(context: Context) = ask(context)

    override fun onDeleted(context: Context, appWidgetIds: IntArray) = ask(context)

    /** Holds the broadcast open until the picture is done: Android may end a process it started just for it. */
    private fun held(context: Context) {
        val pending = goAsync()
        val done = AtomicBoolean(false)
        val finish = {
            if (done.compareAndSet(false, true)) {
                try {
                    pending?.finish()
                } catch (_: Throwable) {
                }
            }
        }
        try {
            WidgetPush.start(context.applicationContext as Application)
            WidgetPush.refreshPresence()
            WidgetPush.redraw(context, finish)
        } catch (_: Throwable) {
            finish()
        }
    }

    private fun ask(context: Context) {
        try {
            WidgetPush.start(context.applicationContext as Application)
            WidgetPush.refreshPresence()
            WidgetPush.redraw(context)
        } catch (_: Throwable) {
        }
    }
}

/** The broadcasts the app's own intents and alarm send to the widget. */
class WidgetActions : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val plan = ActionRoute.decide(
            action = intent.action,
            approval = intent.getStringExtra(EXTRA_APPROVAL),
            locked = locked(context),
            menu = intent.getBooleanExtra(EXTRA_MENU, false),
            session = intent.getStringExtra(EXTRA_SESSION),
            server = intent.getStringExtra(EXTRA_SERVER),
            choice = if (intent.hasExtra(EXTRA_CHOICE)) intent.getIntExtra(EXTRA_CHOICE, -1) else null,
        )
        if (plan == ActionPlan.Ignore) return
        val pending = goAsync()
        val done = AtomicBoolean(false)
        val finish = {
            if (done.compareAndSet(false, true)) {
                try {
                    pending?.finish()
                } catch (_: Throwable) {
                }
            }
        }
        try {
            when (plan) {
                ActionPlan.Tick -> WidgetPush.tick(context, finish)
                is ActionPlan.Menu ->
                    WidgetPush.answerMenu(context, plan.server, plan.session, plan.menuId, plan.choice, plan.allow, finish)
                is ActionPlan.Approval ->
                    WidgetPush.answer(context, plan.id, plan.allow, server = plan.server, finished = finish)
                ActionPlan.Ignore -> finish()
            }
        } catch (_: Throwable) {
            finish()
        }
    }

    companion object {
        const val ACTION_ALLOW = IntentKeys.ALLOW_ACTION
        const val ACTION_DENY = IntentKeys.DENY_ACTION
        const val ACTION_TICK = IntentKeys.TICK_ACTION
        const val EXTRA_APPROVAL = IntentKeys.APPROVAL
        const val EXTRA_SERVER = IntentKeys.SERVER
        const val EXTRA_SESSION = IntentKeys.SESSION
        const val EXTRA_MENU = IntentKeys.MENU
        const val EXTRA_CHOICE = IntentKeys.CHOICE
    }
}

/** Where every tap on the list lands. Never shows a window; always finishes at once. */
class WidgetTap : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            val tap = intent ?: Intent()
            val plan = TapRoute.decide(
                doValue = tap.getStringExtra(EXTRA_DO),
                locked = locked(this),
                server = tap.getStringExtra(WidgetActions.EXTRA_SERVER),
                session = tap.getStringExtra(WidgetActions.EXTRA_SESSION),
            )
            when (plan) {
                is TapPlan.Forward -> {
                    val b = Intent(this, WidgetActions::class.java).setAction(plan.action)
                    tap.extras?.let { b.putExtras(it) }
                    sendBroadcast(b)
                }
                is TapPlan.OpenApp -> {
                    val o = MainActivity.command(this)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    plan.server?.let { o.putExtra(MainActivity.EXTRA_SERVER, it) }
                    if (plan.opensSession) {
                        o.action = MainActivity.ACTION_OPEN_SESSION
                        o.putExtra(MainActivity.EXTRA_SESSION, plan.session)
                    } else {
                        o.action = null
                    }
                    startActivity(o)
                }
            }
        } catch (_: Throwable) {
            // A failure to start it is swallowed.
        }
        finish()
    }

    companion object {
        const val EXTRA_DO = IntentKeys.DO
        const val DO_OPEN = IntentKeys.DO_OPEN_VALUE
        const val DO_ALLOW = IntentKeys.DO_ALLOW_VALUE
        const val DO_DENY = IntentKeys.DO_DENY_VALUE
    }
}

/** The phone is locked; when that can't be told, it counts as locked (nothing is answered then). */
private fun locked(ctx: Context): Boolean = try {
    ctx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: true
} catch (_: Throwable) {
    true
}
