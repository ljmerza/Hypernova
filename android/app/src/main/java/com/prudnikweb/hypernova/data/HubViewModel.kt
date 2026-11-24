package com.prudnikweb.hypernova.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.ui.fx.AmbientClock
import androidx.lifecycle.AndroidViewModel
import android.app.Application
import com.prudnikweb.hypernova.ui.fx.LimitFeel
import android.os.SystemClock
import androidx.lifecycle.viewModelScope
import com.prudnikweb.hypernova.ui.settings.SettingsJump

private const val NOTICE_SHORT_MS = 6_000L
private const val NOTICE_LONG_MS = 9_000L
private const val TOAST_MS = 3_600L

// The pairing refusal's error object: how long the server asks the person to wait, in whole seconds.
private const val WAIT_SECONDS_KEY = "waitSeconds"

/** The root state of the app's screens, above the process-wide [Core]. All calls on the main thread. */
class HubViewModel(application: Application) : AndroidViewModel(application) {
    init {
        AndroidCore.init(application)
    }

    internal val limitFeel: LimitFeel = LimitFeel()
    val clock: AmbientClock = AmbientClock()
    val nav: Nav = Nav()

    private val sink: (String) -> Unit = { showToast(it) }

    init {
        Core.toastSink = sink
    }

    override fun onCleared() {
        if (Core.toastSink === sink) Core.toastSink = null
    }

    // ---- Read from Core each time ----

    val pairing: Pairing? get() = Core.pairing
    val live: LiveHub? get() = Core.live
    val hub: Hub? get() = Core.live
    val servers: List<ServerStatus> get() = Core.statuses
    val allServers: Boolean get() = Core.all
    val everyHub: List<Pair<ServerStatus, LiveHub>> get() = Core.everyHub
    val agentUpdateWaiting: Boolean get() = Core.everyHub.any { it.second.agentUpdateWaiting }
    fun hubOf(server: String): Hub? = Core.hub(server)

    // ---- The computer on screen ----

    fun switchServer(id: String) {
        if (id == Core.activeId && !Core.all) return
        Core.switchTo(id)
        nav.reset()
        notice = null
    }

    fun nextServer() {
        val next = Servers.nextAfter(Core.servers, Core.activeId, Core.all) ?: return
        switchServer(next)
    }

    fun showAll() {
        if (Core.all) return
        Core.showAll()
        nav.reset()
        notice = null
    }

    fun visit(server: String) = Core.visit(server)

    fun backToPicked() = Core.backToPicked()

    fun openServerSettings(server: String?) {
        nav.reset()
        SettingsJump.show(SettingsJump.SERVER, server ?: Core.activeId)
    }

    var addingServer: Boolean by mutableStateOf(false)
        private set

    fun addServer(on: Boolean) {
        addingServer = on
    }

    // ---- Pairing ----

    var pairFlow: PairFlow? by mutableStateOf(null)
        private set
    var offeredLink: PairLink? by mutableStateOf(null)
        private set

    private var pairJob: Job? = null

    fun offerLink(text: String?) {
        val link = PairLinks.parse(text)
        if (link != null) {
            offeredLink = link
        } else if (pairFlow == null && offeredLink == null) {
            pairFlow = unreadable()
        }
    }

    fun acceptOffer() {
        val link = offeredLink ?: return
        offeredLink = null
        addingServer = false
        pair(link)
    }

    fun declineOffer() {
        offeredLink = null
    }

    fun handleLink(text: String?) {
        val link = PairLinks.parse(text)
        if (link == null) {
            pairFlow = unreadable()
            return
        }
        addingServer = false
        pair(link)
    }

    fun pair(link: PairLink) {
        pairJob?.cancel()
        pairJob = null
        pairFlow = PairFlow.Working(link)
        pairJob = viewModelScope.launch {
            val p = try {
                Pairer.pair(Core.platform, link)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Cancelled meanwhile (a pairer that finished anyway): this pairing is no longer the one shown.
                currentCoroutineContext().ensureActive()
                pairFlow = failed(link, e)
                return@launch
            }
            currentCoroutineContext().ensureActive()
            Core.paired(p)
            nav.reset()
            pairFlow = PairFlow.Done(p.macName)
        }
    }

    fun closePairFlow() {
        pairJob?.cancel()
        pairJob = null
        pairFlow = null
    }

    private fun unreadable(): PairFlow = PairFlow.Failed(null, null, null)

    private fun failed(link: PairLink, e: Throwable): PairFlow {
        val c = Net.classify(e)
        val problem = if (c.problem != Problem.CodeExpired && !Core.platform.network.hasNetwork()) Problem.NoNetwork else c.problem
        return PairFlow.Failed(link, problem, c.serverMessage, c.code, c.error?.optInt(WAIT_SECONDS_KEY) ?: 0)
    }

    // ---- Forgetting ----

    fun forget(server: String? = null, onDone: (reachedMac: Boolean) -> Unit = {}) {
        val id: String?
        val target: LiveHub?
        if (server == null) {
            id = Core.activeId
            target = Core.live
        } else {
            if (Core.servers.none { it.id == server }) return
            id = server
            target = Core.everyHub.firstOrNull { it.first.id == server }?.second
        }
        viewModelScope.launch {
            val reached = if (target == null) true else try {
                target.forget().isSuccess
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                false
            }
            if (id != null) Core.forget(id)
            nav.reset()
            onDone(reached)
        }
    }

    fun clearPairing() {
        Core.clear()
        nav.reset()
    }

    fun pairAgain() {
        clearPairing()
        if (Core.servers.isNotEmpty()) addingServer = true
    }

    // ---- Banners ----

    var notice: Notice? by mutableStateOf(null)
        private set

    private val putAway = PutAway()

    fun showNotice(n: Notice): Boolean {
        if (putAway.quiet(n, SystemClock.elapsedRealtime())) return false
        notice = n
        val lasts = when (n.kind) {
            Notice.Kind.Finished, Notice.Kind.Update -> NOTICE_SHORT_MS
            else -> NOTICE_LONG_MS
        }
        viewModelScope.launch {
            delay(lasts)
            if (notice == n) notice = null
        }
        return true
    }

    fun dismissNotice() {
        notice = null
    }

    fun putAwayNotice() {
        val n = notice ?: return
        putAway.put(n, SystemClock.elapsedRealtime())
        notice = null
    }

    // ---- Toasts ----

    var toast: Toast? by mutableStateOf(null)
        private set

    private var nextToastId = 0L

    fun showToast(text: String) {
        val t = Toast(nextToastId++, text)
        toast = t
        viewModelScope.launch {
            delay(TOAST_MS)
            if (toast?.id == t.id) toast = null
        }
    }

    fun dismissToast() {
        toast = null
    }

    // ---- Plain state for the screens ----

    var confirm: Confirm? by mutableStateOf(null)
    var pendingOpen: String? by mutableStateOf(null)
    var pendingServer: String? by mutableStateOf(null)

    // ---- The rest ----

    val background: Boolean get() = Core.background
    fun stayConnected(on: Boolean) = Core.stayConnected(on)
    fun setVisible(v: Boolean) = Core.setVisible(v)
    val appScope: CoroutineScope get() = Core.scope
    var askedNotifications: Boolean
        get() = Core.store.askedNotifications
        set(value) {
            Core.store.askedNotifications = value
        }
}
