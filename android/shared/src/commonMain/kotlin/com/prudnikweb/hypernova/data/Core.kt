// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The app's process-wide state: paired servers, one hub per server, which server the screens show, and
 * whether the background link should run. Called on the main thread only, except the write observer.
 */
object Kernel {

    // ---- public state ----------------------------------------------------------------------------------

    lateinit var platform: Platform
        private set
    val jobs: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var pairings: EnrolmentStore
        private set
    lateinit var alerts: Alerter
        private set

    var servers: List<Server> by mutableStateOf(emptyList())
        private set
    var activeId: String? by mutableStateOf(null)
        private set
    var behind: Boolean by mutableStateOf(true)
        private set
    var flashSink: ((String) -> Unit)? = null

    // ---- private state ---------------------------------------------------------------------------------

    private val hubs = mutableStateMapOf<String, NetStation>()
    /** The server last chosen in the switcher (or paired last); what gets saved. */
    private var picked: String? by mutableStateOf(null)
    private var allChosen: Boolean by mutableStateOf(false)
    private var onScreen: Boolean by mutableStateOf(false)
    private var disconnected = false

    private val initCalled = AtomicBoolean(false)
    private var ready = false
    /** A block that sends apply notifications has been posted and hasn't run yet. */
    private val announcePending = AtomicBoolean(false)

    // ---- reading ---------------------------------------------------------------------------------------

    val all: Boolean get() = Servers.allShown(allChosen, servers.size)

    val enrolment: Enrolment?
        get() = activeId?.let { id -> servers.firstOrNull { it.id == id }?.pairing }

    val running: NetStation? get() = activeId?.let { hubs[it] }

    val allHubs: List<NetStation>
        get() = Servers.activeFirst(servers, activeId).mapNotNull { hubs[it.id] }

    fun hub(server: String?): NetStation? =
        Servers.target(server, activeId, hubs.keys.toList())?.let { hubs[it] }

    fun hubForApproval(server: String?, approvalId: String): NetStation? {
        // Built in `servers` order so that "the hub it waits on" is deterministic when two claim the same id.
        val waiting = LinkedHashMap<String, Collection<String>>()
        for (s in servers) hubs[s.id]?.let { h -> waiting[s.id] = h.pendingApprovals.map { it.ref } }
        for ((id, h) in hubs) if (id !in waiting) waiting[id] = h.pendingApprovals.map { it.ref }
        return Servers.approvalTarget(server, approvalId, activeId, waiting)?.let { hubs[it] }
    }

    fun nameOf(server: String): String? =
        hubs[server]?.mac?.name ?: servers.firstOrNull { it.id == server }?.pairing?.computerName

    fun notifyLabel(server: String?): String? =
        if (server != null && servers.size > 1) nameOf(server) else null

    val statuses: List<ServerStatus>
        get() {
            val active = activeId
            return Servers.activeFirst(servers, active).map { s ->
                val h = hubs[s.id]
                val link = h?.link
                ServerStatus(
                    id = s.id,
                    name = h?.mac?.name ?: s.pairing.computerName,
                    state = link?.condition ?: ReachState.Opening,
                    needsYou = h?.let { Servers.needsYou(it.sessions) } ?: 0,
                    active = s.id == active,
                    problem = link?.issue,
                )
            }
        }

    val everyHub: List<Pair<ServerStatus, NetStation>>
        get() {
            val active = activeId
            return servers.mapNotNull { s ->
                val h = hubs[s.id] ?: return@mapNotNull null
                val link = h.link
                ServerStatus(
                    id = s.id,
                    name = h.mac.name.ifBlank { s.pairing.computerName },
                    state = link.condition,
                    needsYou = Servers.needsYou(h.sessions),
                    active = s.id == active,
                    problem = link.issue,
                ) to h
            }
        }

    val inView: Boolean get() = onScreen

    // ---- starting --------------------------------------------------------------------------------------

    fun boot(p: Platform) {
        if (!initCalled.compareAndSet(false, true)) return
        platform = p
        DebugLog.init(p)
        DialLog.open(p.storage.filesDir, p.main, p.log)
        Snapshot.registerGlobalWriteObserver { announce() }
        pairings = EnrolmentStore(p.storage)
        alerts = p.notifier()
        behind = pairings.detached
        val (list, id) = pairings.servers.load()
        ChatDefaults.forgetOldStartMode(p.storage)
        servers = list
        activeId = id
        picked = id
        allChosen = pairings.servers.all
        for (s in list) startHub(s)
        ready = true
        alignService()
        p.started()
    }

    fun applicationStarted() {
        announcePending.set(false)
    }

    private fun announce() {
        if (!announcePending.compareAndSet(false, true)) return
        platform.main.post {
            announcePending.set(false)
            Snapshot.sendApplyNotifications()
        }
    }

    private fun startHub(s: Server): NetStation {
        hubs.remove(s.id)?.close()
        val id = s.id
        val isActive = { activeId == id }
        val hub = NetStation(
            platform, jobs, s.pairing,
            toast = { text -> if (isActive()) flashSink?.invoke(text) },
            onApproval = { a, session -> alerts.permit(a, session, server = id) },
            onApprovalGone = { approval -> alerts.cancelPermit(approval) },
            isVisible = { onScreen && isActive() },
            onNotice = { n -> alerts.alert(n, server = id) },
            onSessionReplaced = { session -> alerts.gotReply(session, server = id) },
            onAccountFine = { alerts.cancelIdentity(id) },
            onServerUpdateFine = { alerts.cancelServerUpdate(id) },
            heldOpen = { platform.background.running },
            serverId = id,
            onScreen = { onScreen },
            isActive = isActive,
        )
        hubs[id] = hub
        hub.start()
        return hub
    }

    private fun activated(id: String) {
        hubs[id]?.let { h ->
            if (h.synced) HostWords.set(platform.storage, h.mac.platform)
            h.foreground(onScreen)
        }
        if (onScreen) alerts.cancelAllPermits(id)
        alignService()
    }

    private fun save() = pairings.servers.save(servers, picked)

    private fun chooseAll(value: Boolean) {
        if (allChosen == value) return
        allChosen = value
        pairings.servers.all = value
    }

    private fun known(id: String?) = id != null && servers.any { it.id == id }

    // ---- changing --------------------------------------------------------------------------------------

    fun enrolled(p: Enrolment) {
        val (list, id) = Servers.withPairing(servers, p)
        servers = list
        activeId = id
        picked = id
        chooseAll(false)
        save()
        disconnected = false
        startHub(list.first { it.id == id })
        activated(id)
    }

    fun restored(back: List<Server>, order: List<String>, active: String?) {
        val fresh = back.filter { b -> !known(b.id) }.distinctBy { it.id }
        if (fresh.isEmpty()) return
        val rank = { id: String -> order.indexOf(id).let { if (it < 0) Int.MAX_VALUE else it } }
        servers = (servers + fresh).sortedBy { rank(it.id) }
        val freshIds = fresh.map { it.id }.toSet()
        for (s in servers) if (s.id in freshIds) startHub(s).foreground(onScreen)
        val show = when {
            active != null && active in freshIds -> active
            known(picked) -> picked!!
            else -> servers.first { it.id in freshIds }.id
        }
        val changed = activeId != show
        activeId = show
        picked = show
        save()
        if (changed) activated(show) else alignService()
    }

    fun switchTo(id: String) {
        if (!known(id)) return
        chooseAll(false)
        if (activeId == id && picked == id) return
        val changed = activeId != id
        activeId = id
        picked = id
        save()
        if (changed) activated(id)
    }

    fun showAll() {
        if (servers.size < 2) return
        chooseAll(true)
        backToPicked()
    }

    fun visit(id: String) {
        if (!known(id)) return
        if (!all) return switchTo(id)
        if (activeId == id) return
        activeId = id
        activated(id)
    }

    fun backToPicked() {
        val p = picked
        if (!known(p) || activeId == p) return
        activeId = p
        activated(p!!)
    }

    fun wipe() {
        activeId?.let { forget(it) }
    }

    fun forget(id: String) {
        if (!known(id)) return
        hubs.remove(id)?.close()
        val before = activeId
        val next = Servers.activeAfterRemoval(servers, id, picked ?: activeId)
        servers = servers.filter { it.id != id }
        activeId = next
        picked = next
        save()
        PhoneCredentialStore(platform.storage, platform.deviceKeys, id).forget(dropKey = servers.isEmpty())
        alerts.cancelAllPermits(id)
        when {
            servers.isEmpty() -> {
                HostWords.reset(platform.storage)
                alignService()
            }
            before != next && next != null -> activated(next)
            else -> alignService()
        }
    }

    fun setNotifications(p: NotificationPrefs) {
        NotificationPrefsStore.set(platform.storage, p)
        alerts.cancelSilenced()
    }

    fun holdReach(on: Boolean) {
        behind = on
        pairings.detached = on
        if (on) disconnected = false
        alignService()
    }

    fun markInView(v: Boolean) {
        onScreen = v
        DebugLog.i("app") { if (v) "came to the foreground" else "went to the background" }
        if (v) {
            disconnected = false
            activeId?.let { alerts.cancelAllPermits(it) }
        }
        for (h in allHubs) h.foreground(v)
        alignService()
    }

    fun dropReach() {
        disconnected = true
        platform.background.stop()
        if (!onScreen) for (h in allHubs) h.pause()
    }

    fun needsService(): Boolean =
        hubs.isNotEmpty() && behind && !disconnected &&
            hubs.values.any { it.link.condition != ReachState.Unenrolled }

    fun alignService() {
        if (!ready) return
        if (needsService()) {
            if (onScreen) platform.background.start()
        } else {
            platform.background.stop()
        }
    }
}
