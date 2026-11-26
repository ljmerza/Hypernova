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
import com.prudnikweb.hypernova.data.Ruling
import com.prudnikweb.hypernova.BuildConfig
import com.prudnikweb.hypernova.ConnectionService
import com.prudnikweb.hypernova.data.Kernel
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
internal object WidgetPush {
    /** The wall clock. */
    internal var clock: () -> Long = System::currentTimeMillis

    /** Told of every picture drawn. */
    internal var drawn: ((WidgetState) -> Unit)? = null

    @Volatile private var app: Application? = null
    @Volatile private var shown: WidgetState? = null
    @Volatile private var kept: WidgetState? = null
    @Volatile private var placed = false
    @Volatile private var alarm: AlarmMark = AlarmMark.Unknown
    private var following: Job? = null
    private var wakeReceiver: BroadcastReceiver? = null

    /** The answers on their way and the answers done: Compose state, so a change redraws. */
    private val notes = mutableStateOf<Map<String, AnswerNote>>(emptyMap())
    private val done = mutableStateOf<Set<String>>(emptySet())

    private val book = object : NoteBook {
        override var notes: Map<String, AnswerNote>
            get() = this@WidgetPush.notes.value
            set(value) { this@WidgetPush.notes.value = value }
        override var done: Set<String>
            get() = this@WidgetPush.done.value
            set(value) { this@WidgetPush.done.value = value }
    }

    private val hooks = object : PacerHooks<WidgetState> {
        override fun fresh(): WidgetState = model()

        override fun screenOn(): Boolean = try {
            app?.getSystemService(PowerManager::class.java)?.isInteractive ?: true
        } catch (_: Throwable) {
            true
        }

        override fun same(a: WidgetState, b: WidgetState): Boolean {
            val now = clock()
            return a.at(now).sameContent(b.at(now))
        }

        override fun staleOnWake(): Boolean = AlarmRule.staleOnWake(shown?.live, alarm, clock())

        override suspend fun paint(m: WidgetState) = draw(m)
    }

    private val pacer by lazy { PicturePacer(Kernel.jobs, { clock() }, hooks) }
    private val desk by lazy { AnswerDesk(Kernel.jobs, book, { onShown -> pacer.now(onShown) }) }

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
        following = Kernel.jobs.launch {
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
        Kernel.jobs.launch { applyAlarm(a, AlarmRule.step(alarm, AlarmMark.Off)) }
    }

    // ---- the current model ----

    private fun model(): WidgetState {
        if (Kernel.servers.isEmpty()) return WidgetState.unpaired()
        val sources = Kernel.allHubs.map { h ->
            WidgetState.Source(
                id = h.serverId,
                name = Kernel.nameOf(h.serverId) ?: "",
                link = h.link.condition,
                synced = h.synced,
                sessions = h.sessions,
                approvals = h.pendingApprovals.toList(),
            )
        }
        return WidgetState.of(
            sources = sources,
            live = Kernel.inView || ConnectionService.running,
            answering = notes.value.asAnswering(),
            done = done.value,
            kept = kept,
        )
    }

    /** The last picture as drawn; before any, the kept model as it is now; else unpaired. */
    fun current(): WidgetState = shown ?: kept?.at(clock()) ?: WidgetState.unpaired()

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
            Kernel.jobs.launch {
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
    private suspend fun draw(m: WidgetState) {
        val a = app ?: return
        val now = clock()
        val heard = Kernel.allHubs.maxOfOrNull { it.lastHeardAt } ?: 0L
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

    private fun push(a: Application, pic: WidgetState) {
        val mgr = AppWidgetManager.getInstance(a)
        val ids = try {
            mgr.getAppWidgetIds(component(a))
        } catch (_: Throwable) {
            IntArray(0)
        }
        if (ids.isEmpty()) return
        for (id in ids) {
            try {
                mgr.updateAppWidget(id, WidgetDrawing.build(a, id, pic))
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
        val hubs = Kernel.allHubs
        val allSynced = hubs.all { it.synced }
        if (!allSynced) return
        val asked = HashSet<String>()
        for (h in hubs) {
            for (p in h.pendingApprovals) asked += p.ref
            for (s in h.sessions) s.dialog?.ref?.let { asked += it }
        }
        val left = AnswerMemory.keep(done.value, allSynced, asked)
        if (left != done.value) done.value = left
    }

    // ---- the alarm ----

    private fun setAlarmFor(a: Application, pic: WidgetState) {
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
            Kernel.jobs.launch {
                val hub = try {
                    Kernel.hubForApproval(server, approvalId)
                } catch (_: Throwable) {
                    null
                }
                val send: (suspend () -> Boolean)? = hub?.let { h ->
                    { h.answerAsync(approvalId, if (allow) Ruling.Grant else Ruling.Refuse).await() }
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
            Kernel.jobs.launch {
                val hub = try {
                    Kernel.hub(server)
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

    private fun readKept(a: Application): WidgetState? = try {
        val p = prefs(a)
        if (p.contains(IntentKeys.PREF_OLD_MODEL)) p.edit().remove(IntentKeys.PREF_OLD_MODEL).apply()
        p.getString(IntentKeys.PREF_MODEL, null)?.let { WidgetState.fromJson(JSONObject(it)) }
    } catch (_: Throwable) {
        null
    }

    private fun store(a: Application, pic: WidgetState) {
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
                val o = SecretScan.run()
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
