package com.prudnikweb.hypernova.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.lifecycle.AndroidViewModel
import android.app.Application
import com.prudnikweb.hypernova.ui.fx.SceneClock
import com.prudnikweb.hypernova.ui.settings.SettingsLink
import android.os.SystemClock
import androidx.lifecycle.viewModelScope
import com.prudnikweb.hypernova.ui.fx.LimitFeel

/** What the screens share, on top of the process-wide Kernel. */
class StationViewModel(application: Application) : AndroidViewModel(application) {
    init {
        AndroidCore.init(application)
    }

    internal val limitFeel: LimitFeel = LimitFeel()
    val scene: SceneClock = SceneClock()
    val navigator: Navigator = Navigator()

    private val putAway = PutAway()
    private var nextFlashRef = 0L

    // A pairing's number; bumping it orphans whatever pairing was running.
    private var pairingTurn = 0L
    private var pairing: Job? = null

    private val sink: (String) -> Unit = { showFlash(it) }

    override fun onCleared() {
        if (Kernel.flashSink === sink) Kernel.flashSink = null
    }

    // ---- Straight from Kernel

    val enrolment: Enrolment? get() = Kernel.enrolment
    val running: NetStation? get() = Kernel.running
    val station: Station? get() = Kernel.running
    val servers: List<ServerStatus> get() = Kernel.statuses
    val allServers: Boolean get() = Kernel.all
    val everyHub: List<Pair<ServerStatus, NetStation>> get() = Kernel.everyHub
    val agentUpdateWaiting: Boolean get() = Kernel.everyHub.any { it.second.agentUpdateWaiting }
    fun hubOf(server: String): Station? = Kernel.hub(server)

    val behind: Boolean get() = Kernel.behind
    fun holdReach(on: Boolean) = Kernel.holdReach(on)
    fun markInView(v: Boolean) = Kernel.markInView(v)
    val jobs: CoroutineScope get() = Kernel.jobs
    var alertsAsked: Boolean
        get() = Kernel.pairings.askedForAlerts
        set(value) { Kernel.pairings.askedForAlerts = value }

    fun visit(server: String) = Kernel.visit(server)
    fun backToPicked() = Kernel.backToPicked()

    // ---- Which computer is on screen

    fun switchServer(id: String) {
        if (Kernel.activeId == id && !Kernel.all) return
        Kernel.switchTo(id)
        navigator.home()
        alert = null
    }

    fun nextServer() {
        Servers.nextAfter(Kernel.servers, Kernel.activeId, Kernel.all)?.let { switchServer(it) }
    }

    fun showAll() {
        if (Kernel.all) return
        Kernel.showAll()
        navigator.home()
        alert = null
    }

    fun openServerSettings(server: String?) {
        navigator.home()
        SettingsLink.request(SettingsLink.SERVER, server ?: Kernel.activeId)
    }

    var addingServer: Boolean by mutableStateOf(false)
        private set

    fun addServer(on: Boolean) {
        addingServer = on
    }

    // ---- Pairing

    var enrolSteps: EnrolSteps? by mutableStateOf(null)
        private set
    var offeredLink: EnrolUrl? by mutableStateOf(null)
        private set

    fun offerLink(text: String?) {
        val link = EnrolUrls.read(text)
        when {
            link != null -> offeredLink = link
            enrolSteps == null && offeredLink == null -> enrolSteps = UNREADABLE
        }
    }

    fun acceptOffer() {
        val link = offeredLink ?: return
        offeredLink = null
        addingServer = false
        enrol(link)
    }

    fun declineOffer() {
        offeredLink = null
    }

    fun takeLink(text: String?) {
        val link = EnrolUrls.read(text)
        if (link == null) {
            enrolSteps = UNREADABLE
            return
        }
        addingServer = false
        enrol(link)
    }

    fun enrol(link: EnrolUrl) {
        stopPairing()
        enrolSteps = EnrolSteps.Busy(link)
        val turn = pairingTurn
        pairing = viewModelScope.launch {
            val result = try {
                Enroller.enrol(Kernel.platform, link)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (turn == pairingTurn) enrolSteps = failed(link, e)
                return@launch
            }
            if (turn != pairingTurn) return@launch
            Kernel.enrolled(result)
            navigator.home()
            enrolSteps = EnrolSteps.Finished(result.computerName)
        }
    }

    fun closeEnrolSteps() {
        stopPairing()
        enrolSteps = null
    }

    private fun stopPairing() {
        pairingTurn++
        pairing?.cancel()
        pairing = null
    }

    private fun failed(link: EnrolUrl, error: Throwable): EnrolSteps.Broke {
        val c = Http.problemOf(error)
        val issue = when {
            c.issue == Issue.CodeSpent -> c.issue
            !Kernel.platform.network.hasNetwork() -> Issue.Offline
            else -> c.issue
        }
        val wait = c.trouble?.optInt("waitSeconds") ?: 0
        return EnrolSteps.Broke(link, issue, c.sentence, c.causeWord, wait)
    }

    // ---- Forgetting

    fun dropServer(server: String? = null, onDone: (reachedMac: Boolean) -> Unit = {}) {
        val id: String?
        val hub: NetStation?
        if (server == null) {
            id = Kernel.activeId
            hub = Kernel.running
        } else {
            if (Kernel.servers.none { it.id == server }) return
            id = server
            hub = Kernel.everyHub.firstOrNull { it.first.id == server }?.second
        }
        viewModelScope.launch {
            val reached = hub == null || try {
                hub.forget().isSuccess
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                false
            }
            id?.let { Kernel.forget(it) }
            navigator.home()
            onDone(reached)
        }
    }

    fun clearEnrolment() {
        Kernel.wipe()
        navigator.home()
    }

    fun pairAgain() {
        clearEnrolment()
        if (Kernel.servers.isNotEmpty()) addingServer = true
    }

    // ---- Banners

    var alert: Alert? by mutableStateOf(null)
        private set

    fun showAlert(n: Alert): Boolean {
        if (putAway.quiet(n, SystemClock.elapsedRealtime())) return false
        alert = n
        val lasts = if (n.category == Alert.Sort.Done || n.category == Alert.Sort.Upgrade) SHORT_BANNER_MS else BANNER_MS
        viewModelScope.launch {
            delay(lasts)
            if (alert == n) alert = null
        }
        return true
    }

    fun dismissAlert() {
        alert = null
    }

    fun putAwayNotice() {
        val shown = alert ?: return
        putAway.put(shown, SystemClock.elapsedRealtime())
        alert = null
    }

    // ---- Flashes

    var flash: Flash? by mutableStateOf(null)
        private set

    fun showFlash(text: String) {
        val f = Flash(nextFlashRef++, text)
        flash = f
        viewModelScope.launch {
            delay(FLASH_MS)
            if (flash?.ref == f.ref) flash = null
        }
    }

    fun dismissFlash() {
        flash = null
    }

    // ---- Left to the screens

    var areYouSure: AreYouSure? by mutableStateOf(null)
    var openNext: String? by mutableStateOf(null)
    var pendingServer: String? by mutableStateOf(null)

    // Last, so every state the sink touches already exists.
    init {
        Kernel.flashSink = sink
    }

    private companion object {
        val UNREADABLE = EnrolSteps.Broke(null, null, null)
        const val SHORT_BANNER_MS = 6_000L
        const val BANNER_MS = 9_000L
        const val FLASH_MS = 3_600L
    }
}
