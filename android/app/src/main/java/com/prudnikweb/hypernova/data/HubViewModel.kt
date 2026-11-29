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
import com.prudnikweb.hypernova.ui.settings.SettingsLink

private const val NOTICE_SHORT_MS = 6_000L
private const val NOTICE_LONG_MS = 9_000L
private const val TOAST_MS = 3_600L

// The pairing refusal's error object: how long the server asks the person to wait, in whole seconds.
private const val WAIT_SECONDS_KEY = "waitSeconds"

/** The root state of the app's screens, above the process-wide [Kernel]. All calls on the main thread. */
class StationViewModel(application: Application) : AndroidViewModel(application) {
    init {
        AndroidCore.init(application)
    }

    internal val limitFeel: LimitFeel = LimitFeel()
    val clock: AmbientClock = AmbientClock()
    val nav: Navigator = Navigator()

    private val sink: (String) -> Unit = { showToast(it) }

    init {
        Kernel.flashSink = sink
    }

    override fun onCleared() {
        if (Kernel.flashSink === sink) Kernel.flashSink = null
    }

    // ---- Read from Kernel each time ----

    val pairing: Enrolment? get() = Kernel.enrolment
    val live: NetStation? get() = Kernel.running
    val hub: Station? get() = Kernel.running
    val servers: List<ServerStatus> get() = Kernel.statuses
    val allServers: Boolean get() = Kernel.all
    val everyHub: List<Pair<ServerStatus, NetStation>> get() = Kernel.everyHub
    val agentUpdateWaiting: Boolean get() = Kernel.everyHub.any { it.second.agentUpdateWaiting }
    fun hubOf(server: String): Station? = Kernel.hub(server)

    // ---- The computer on screen ----

    fun switchServer(id: String) {
        if (id == Kernel.activeId && !Kernel.all) return
        Kernel.switchTo(id)
        nav.home()
        notice = null
    }

    fun nextServer() {
        val next = Servers.nextAfter(Kernel.servers, Kernel.activeId, Kernel.all) ?: return
        switchServer(next)
    }

    fun showAll() {
        if (Kernel.all) return
        Kernel.showAll()
        nav.home()
        notice = null
    }

    fun visit(server: String) = Kernel.visit(server)

    fun backToPicked() = Kernel.backToPicked()

    fun openServerSettings(server: String?) {
        nav.home()
        SettingsLink.show(SettingsLink.SERVER, server ?: Kernel.activeId)
    }

    var addingServer: Boolean by mutableStateOf(false)
        private set

    fun addServer(on: Boolean) {
        addingServer = on
    }

    // ---- Pairing ----

    var pairFlow: EnrolSteps? by mutableStateOf(null)
        private set
    var offeredLink: EnrolUrl? by mutableStateOf(null)
        private set

    private var pairJob: Job? = null

    fun offerLink(text: String?) {
        val link = EnrolUrls.read(text)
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
        val link = EnrolUrls.read(text)
        if (link == null) {
            pairFlow = unreadable()
            return
        }
        addingServer = false
        pair(link)
    }

    fun pair(link: EnrolUrl) {
        pairJob?.cancel()
        pairJob = null
        pairFlow = EnrolSteps.Busy(link)
        pairJob = viewModelScope.launch {
            val p = try {
                Enroller.enrol(Kernel.platform, link)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Cancelled meanwhile (a pairer that finished anyway): this pairing is no longer the one shown.
                currentCoroutineContext().ensureActive()
                pairFlow = failed(link, e)
                return@launch
            }
            currentCoroutineContext().ensureActive()
            Kernel.enrolled(p)
            nav.home()
            pairFlow = EnrolSteps.Finished(p.computerName)
        }
    }

    fun closePairFlow() {
        pairJob?.cancel()
        pairJob = null
        pairFlow = null
    }

    private fun unreadable(): EnrolSteps = EnrolSteps.Broke(null, null, null)

    private fun failed(link: EnrolUrl, e: Throwable): EnrolSteps {
        val c = Http.problemOf(e)
        val problem = if (c.issue != Issue.CodeSpent && !Kernel.platform.network.hasNetwork()) Issue.Offline else c.issue
        return EnrolSteps.Broke(link, problem, c.sentence, c.causeWord, c.trouble?.optInt(WAIT_SECONDS_KEY) ?: 0)
    }

    // ---- Forgetting ----

    fun forget(server: String? = null, onDone: (reachedMac: Boolean) -> Unit = {}) {
        val id: String?
        val target: NetStation?
        if (server == null) {
            id = Kernel.activeId
            target = Kernel.running
        } else {
            if (Kernel.servers.none { it.id == server }) return
            id = server
            target = Kernel.everyHub.firstOrNull { it.first.id == server }?.second
        }
        viewModelScope.launch {
            val reached = if (target == null) true else try {
                target.forget().isSuccess
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                false
            }
            if (id != null) Kernel.forget(id)
            nav.home()
            onDone(reached)
        }
    }

    fun clearPairing() {
        Kernel.wipe()
        nav.home()
    }

    fun pairAgain() {
        clearPairing()
        if (Kernel.servers.isNotEmpty()) addingServer = true
    }

    // ---- Banners ----

    var notice: Alert? by mutableStateOf(null)
        private set

    private val putAway = PutAway()

    fun showNotice(n: Alert): Boolean {
        if (putAway.quiet(n, SystemClock.elapsedRealtime())) return false
        notice = n
        val lasts = when (n.category) {
            Alert.Sort.Done, Alert.Sort.Upgrade -> NOTICE_SHORT_MS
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

    var toast: Flash? by mutableStateOf(null)
        private set

    private var nextToastId = 0L

    fun showToast(text: String) {
        val t = Flash(nextToastId++, text)
        toast = t
        viewModelScope.launch {
            delay(TOAST_MS)
            if (toast?.ref == t.ref) toast = null
        }
    }

    fun dismissToast() {
        toast = null
    }

    // ---- Plain state for the screens ----

    var confirm: AreYouSure? by mutableStateOf(null)
    var pendingOpen: String? by mutableStateOf(null)
    var pendingServer: String? by mutableStateOf(null)

    // ---- The rest ----

    val background: Boolean get() = Kernel.behind
    fun stayConnected(on: Boolean) = Kernel.holdReach(on)
    fun setVisible(v: Boolean) = Kernel.markInView(v)
    val appScope: CoroutineScope get() = Kernel.jobs
    var askedNotifications: Boolean
        get() = Kernel.pairings.askedForAlerts
        set(value) {
            Kernel.pairings.askedForAlerts = value
        }
}
