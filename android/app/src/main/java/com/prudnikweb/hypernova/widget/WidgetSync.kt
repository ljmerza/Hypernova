// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.widget

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.PowerManager
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.prudnikweb.hypernova.data.Answer
import com.prudnikweb.hypernova.BuildConfig
import com.prudnikweb.hypernova.ConnectionService
import com.prudnikweb.hypernova.data.Core
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.widget.rules.AlarmMark
import com.prudnikweb.hypernova.widget.rules.AlarmRule
import com.prudnikweb.hypernova.widget.rules.AlarmStep
import com.prudnikweb.hypernova.widget.rules.AnswerDesk
import com.prudnikweb.hypernova.widget.rules.AnswerMemory
import com.prudnikweb.hypernova.widget.rules.AnswerNote
import com.prudnikweb.hypernova.widget.rules.DebugCheck
import com.prudnikweb.hypernova.widget.rules.IntentKeys
import com.prudnikweb.hypernova.widget.rules.NoteBook
import com.prudnikweb.hypernova.widget.rules.PacerHooks
import com.prudnikweb.hypernova.widget.rules.PicturePacer
import com.prudnikweb.hypernova.widget.rules.PictureStamp
import org.json.JSONObject
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps the widget current: follows every paired computer (as Compose state), hands each new model to the pacing
 * rules ([PicturePacer]), draws pictures, keeps the last one, sets the alarm and answers from the widget.
 */
internal object WidgetSync {
    /** The wall clock. */
    internal var clock: () -> Long = System::currentTimeMillis

    /** Told of every picture drawn. */
    internal var drawn: ((WidgetModel) -> Unit)? = null

    @Volatile private var app: Application? = null
    @Volatile private var shown: WidgetModel? = null
    @Volatile private var kept: WidgetModel? = null
    @Volatile private var placed = false
    @Volatile private var alarm: AlarmMark = AlarmMark.Unknown
    private var following: Job? = null
    private var wakeReceiver: BroadcastReceiver? = null

    /** The answers on their way and the answers done: Compose state, so a change redraws. */
    private val notes = mutableStateOf<Map<String, AnswerNote>>(emptyMap())
    private val done = mutableStateOf<Set<String>>(emptySet())

    private val book = object : NoteBook {
        override var notes: Map<String, AnswerNote>
            get() = this@WidgetSync.notes.value
            set(value) { this@WidgetSync.notes.value = value }
        override var done: Set<String>
            get() = this@WidgetSync.done.value
            set(value) { this@WidgetSync.done.value = value }
    }

    private val hooks = object : PacerHooks<WidgetModel> {
        override fun fresh(): WidgetModel = model()

        override fun screenOn(): Boolean = try {
            app?.getSystemService(PowerManager::class.java)?.isInteractive ?: true
        } catch (_: Throwable) {
            true
        }

        override fun same(a: WidgetModel, b: WidgetModel): Boolean {
            val now = clock()
            return a.at(now).sameContent(b.at(now))
        }

        override fun staleOnWake(): Boolean = AlarmRule.staleOnWake(shown?.live, alarm, clock())

        override suspend fun paint(m: WidgetModel) = draw(m)
    }

    private val pacer by lazy { PicturePacer(Core.scope, { clock() }, hooks) }
    private val desk by lazy { AnswerDesk(Core.scope, book, { onShown -> pacer.now(onShown) }) }

    // ---- starting ----

    fun start(a: Application) {
        synchronized(this) {
            if (app != null) return
            app = a
        }
        kept = readKept(a)
        refreshPresence()
        debugCheck(a)
    }

    /** Whether any widget is placed; follows the computers while one is, and nothing (no alarm either) otherwise. */
    fun refreshPresence() {
        val a = app ?: return
        val now = try {
            AppWidgetManager.getInstance(a).getAppWidgetIds(component(a)).isNotEmpty()
        } catch (_: Throwable) {
            false
        }
        synchronized(this) {
            placed = now
            if (now) follow(a) else unfollow(a)
        }
    }

    private fun follow(a: Application) {
        if (following != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                pacer.wake()
            }
        }
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            ContextCompat.registerReceiver(a, r, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            wakeReceiver = r
        } catch (_: Throwable) {
        }
        following = Core.scope.launch {
            snapshotFlow { model() }.collect { pacer.offer(it) }
        }
    }

    private fun unfollow(a: Application) {
        following?.cancel()
        following = null
        wakeReceiver?.let {
            try {
                a.unregisterReceiver(it)
            } catch (_: Throwable) {
            }
        }
        wakeReceiver = null
        Core.scope.launch { applyAlarm(a, AlarmRule.step(alarm, AlarmMark.Off)) }
    }

    // ---- the current model ----

    private fun model(): WidgetModel {
        if (Core.servers.isEmpty()) return WidgetModel.unpaired()
        val sources = Core.allHubs.map { h ->
            WidgetModel.Source(
                id = h.serverId,
                name = Core.nameOf(h.serverId) ?: "",
                link = h.link.state,
                synced = h.synced,
                sessions = h.sessions,
                approvals = h.pendingApprovals.toList(),
            )
        }
        return WidgetModel.of(
            sources = sources,
            live = Core.visible || ConnectionService.running,
            answering = notes.value.asAnswering(),
            done = done.value,
            kept = kept,
        )
    }

    /** The last picture as drawn; before any, the kept model as it is now; else unpaired. */
    fun current(): WidgetModel = shown ?: kept?.at(clock()) ?: WidgetModel.unpaired()

    // ---- drawing ----

    /**
     * The platform asks: which widgets are placed is checked first (a widget placed after [start] is followed from
     * here), then whatever waits is dropped and the current model drawn now; then [finished].
     */
    fun redraw(ctx: Context, finished: () -> Unit = {}) {
        val f = once(finished)
        try {
            start(ctx.applicationContext as Application)
            refreshPresence()
            pacer.now(f)
        } catch (_: Throwable) {
            f()
        }
    }

    /** The alarm went off: which widgets are placed is checked first, as in [redraw]. */
    fun tick(ctx: Context, finished: () -> Unit) {
        val f = once(finished)
        try {
            val a = ctx.applicationContext as Application
            start(a)
            refreshPresence()
            Core.scope.launch {
                try {
                    val last = shown
                    if (last != null && AlarmRule.tickOnlyChecks(last.live, model().live)) {
                        setAlarmFor(a, last)
                        f()
                    } else {
                        pacer.now(f)
                    }
                } catch (_: Throwable) {
                    f()
                }
            }
        } catch (_: Throwable) {
            f()
        }
    }

    /** One picture: stamped, made true at now, kept, built for every placed widget, told; then answers and alarm. */
    private suspend fun draw(m: WidgetModel) {
        val a = app ?: return
        val now = clock()
        val heard = Core.allHubs.maxOfOrNull { it.lastHeardAt } ?: 0L
        val time = PictureStamp.of(
            paired = m.paired, has = m.updatedAt, live = m.live, now = now, lastHeard = heard,
            lastPicture = shown?.updatedAt ?: 0L, kept = kept?.updatedAt ?: 0L,
        )
        val pic = m.copy(updatedAt = time).at(now)
        shown = pic
        kept = pic
        store(a, pic)
        withContext(Dispatchers.Default) { push(a, pic) }
        try {
            drawn?.invoke(pic)
        } catch (_: Throwable) {
        }
        forgetAnswers()
        setAlarmFor(a, pic)
    }

    private fun push(a: Application, pic: WidgetModel) {
        val mgr = AppWidgetManager.getInstance(a)
        val ids = try {
            mgr.getAppWidgetIds(component(a))
        } catch (_: Throwable) {
            IntArray(0)
        }
        if (ids.isEmpty()) return
        for (id in ids) {
            try {
                mgr.updateAppWidget(id, WidgetViews.build(a, id, pic))
            } catch (_: Throwable) {
                // Android refused this one: skipped.
            }
        }
        try {
            @Suppress("DEPRECATION")
            mgr.notifyAppWidgetViewDataChanged(ids, R.id.w_list)
        } catch (_: Throwable) {
        }
    }

    private fun forgetAnswers() {
        val hubs = Core.allHubs
        val allSynced = hubs.all { it.synced }
        if (!allSynced) return
        val asked = HashSet<String>()
        for (h in hubs) {
            for (p in h.pendingApprovals) asked += p.id
            for (s in h.sessions) s.menu?.id?.let { asked += it }
        }
        val left = AnswerMemory.keep(done.value, allSynced, asked)
        if (left != done.value) done.value = left
    }

    // ---- the alarm ----

    private fun setAlarmFor(a: Application, pic: WidgetModel) {
        val step = AlarmRule.plan(
            previous = alarm, paired = pic.paired, placed = placed, live = pic.live, updatedAt = pic.updatedAt,
            expiries = pic.expiries(), now = clock(), zone = TimeZone.getDefault(),
        )
        applyAlarm(a, step)
    }

    private fun applyAlarm(a: Application, step: AlarmStep) {
        when (step) {
            AlarmStep.Keep -> return
            AlarmStep.Cancel -> try {
                val pi = PendingIntent.getBroadcast(
                    a, IntentKeys.ALARM_REQUEST, tickIntent(a), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
                )
                if (pi != null) {
                    a.getSystemService(AlarmManager::class.java)?.cancel(pi)
                    pi.cancel()
                }
            } catch (_: Throwable) {
            }
            is AlarmStep.Set -> try {
                val pi = PendingIntent.getBroadcast(
                    a, IntentKeys.ALARM_REQUEST, tickIntent(a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                a.getSystemService(AlarmManager::class.java)?.setWindow(AlarmManager.RTC, step.windowStart, step.windowLength, pi)
            } catch (_: Throwable) {
            }
        }
        alarm = AlarmRule.after(alarm, step)
    }

    private fun tickIntent(a: Context): Intent = Intent(a, WidgetActions::class.java).setAction(WidgetActions.ACTION_TICK)

    // ---- answering ----

    fun answer(
        ctx: Context,
        approvalId: String,
        allow: Boolean,
        server: String? = null,
        onResult: (Boolean) -> Unit = {},
        finished: () -> Unit,
    ) {
        val f = once(finished)
        try {
            start(ctx.applicationContext as Application)
            Core.scope.launch {
                val hub = try {
                    Core.hubForApproval(server, approvalId)
                } catch (_: Throwable) {
                    null
                }
                val send: (suspend () -> Boolean)? = hub?.let { h ->
                    { h.answerAsync(approvalId, if (allow) Answer.Allow else Answer.Deny).await() }
                }
                desk.approval(approvalId, allow, send, onResult, f)
            }
        } catch (_: Throwable) {
            onResult(false)
            f()
        }
    }

    fun answerMenu(ctx: Context, server: String?, sessionId: String, menuId: String, choice: Int, allow: Boolean, finished: () -> Unit) {
        val f = once(finished)
        try {
            start(ctx.applicationContext as Application)
            Core.scope.launch {
                val hub = try {
                    Core.hub(server)
                } catch (_: Throwable) {
                    null
                }
                val send: (suspend () -> Boolean)? = hub?.let { h ->
                    { h.answerMenu(sessionId, menuId, choice).isSuccess }
                }
                desk.menu(menuId, allow, choice, send, f)
            }
        } catch (_: Throwable) {
            f()
        }
    }

    /** SessionsWidget's component. */
    fun component(ctx: Context): ComponentName = ComponentName(ctx, SessionsWidget::class.java)

    // ---- kept ----

    private fun prefs(a: Context): SharedPreferences = a.getSharedPreferences(IntentKeys.PREFS, Context.MODE_PRIVATE)

    private fun readKept(a: Application): WidgetModel? = try {
        val p = prefs(a)
        if (p.contains(IntentKeys.PREF_OLD_MODEL)) p.edit().remove(IntentKeys.PREF_OLD_MODEL).apply()
        p.getString(IntentKeys.PREF_MODEL, null)?.let { WidgetModel.fromJson(JSONObject(it)) }
    } catch (_: Throwable) {
        null
    }

    private fun store(a: Application, pic: WidgetModel) {
        try {
            prefs(a).edit().putString(IntentKeys.PREF_MODEL, pic.toJson().toString()).apply()
        } catch (_: Throwable) {
        }
    }

    // ---- the debug check ----

    private fun debugCheck(a: Application) {
        val p = try {
            prefs(a)
        } catch (_: Throwable) {
            return
        }
        val checked = try {
            p.getInt(IntentKeys.PREF_SECRETS_CHECKED, Int.MIN_VALUE)
        } catch (_: Throwable) {
            Int.MIN_VALUE
        }
        if (!DebugCheck.due(BuildConfig.DEBUG, checked, BuildConfig.VERSION_CODE)) return
        Thread {
            try {
                val o = SecretsCheck.run()
                if (o.failures.isEmpty()) {
                    Log.i(IntentKeys.LOG_TAG, DebugCheck.summary(o.cases, o.slowestMs))
                } else {
                    for (failure in o.failures) Log.e(IntentKeys.LOG_TAG, failure)
                }
                p.edit().putInt(IntentKeys.PREF_SECRETS_CHECKED, BuildConfig.VERSION_CODE).apply()
            } catch (_: Throwable) {
            }
        }.apply { name = "widget-secrets-check" }.start()
    }

    private fun once(f: () -> Unit): () -> Unit {
        val ran = AtomicBoolean(false)
        return {
            if (ran.compareAndSet(false, true)) {
                try {
                    f()
                } catch (_: Throwable) {
                }
            }
        }
    }
}
