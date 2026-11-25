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
object Core {

    // ---- public state ----------------------------------------------------------------------------------

    lateinit var platform: Platform
        private set
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var store: PairingStore
        private set
    lateinit var notifier: Notifier
        private set

    var servers: List<Server> by mutableStateOf(emptyList())
        private set
    var activeId: String? by mutableStateOf(null)
        private set
    var background: Boolean by mutableStateOf(true)
        private set
    var toastSink: ((String) -> Unit)? = null

    // ---- private state ---------------------------------------------------------------------------------

    private val hubs = mutableStateMapOf<String, LiveHub>()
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

    val pairing: Pairing?
        get() = activeId?.let { id -> servers.firstOrNull { it.id == id }?.pairing }

    val live: LiveHub? get() = activeId?.let { hubs[it] }

    val allHubs: List<LiveHub>
        get() = Servers.activeFirst(servers, activeId).mapNotNull { hubs[it.id] }

    fun hub(server: String?): LiveHub? =
        Servers.target(server, activeId, hubs.keys.toList())?.let { hubs[it] }

    fun hubForApproval(server: String?, approvalId: String): LiveHub? {
        // Built in `servers` order so that "the hub it waits on" is deterministic when two claim the same id.
        val waiting = LinkedHashMap<String, Collection<String>>()
        for (s in servers) hubs[s.id]?.let { h -> waiting[s.id] = h.pendingApprovals.map { it.id } }
        for ((id, h) in hubs) if (id !in waiting) waiting[id] = h.pendingApprovals.map { it.id }
        return Servers.approvalTarget(server, approvalId, activeId, waiting)?.let { hubs[it] }
    }

    fun nameOf(server: String): String? =
        hubs[server]?.mac?.name ?: servers.firstOrNull { it.id == server }?.pairing?.macName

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
                    name = h?.mac?.name ?: s.pairing.macName,
                    state = link?.state ?: LinkState.Connecting,
                    needsYou = h?.let { Servers.needsYou(it.sessions) } ?: 0,
                    active = s.id == active,
                    problem = link?.problem,
                )
            }
        }

    val everyHub: List<Pair<ServerStatus, LiveHub>>
        get() {
            val active = activeId
            return servers.mapNotNull { s ->
                val h = hubs[s.id] ?: return@mapNotNull null
                val link = h.link
                ServerStatus(
                    id = s.id,
                    name = h.mac.name.ifBlank { s.pairing.macName },
                    state = link.state,
                    needsYou = Servers.needsYou(h.sessions),
                    active = s.id == active,
                    problem = link.problem,
                ) to h
            }
        }

    val visible: Boolean get() = onScreen

    // ---- starting --------------------------------------------------------------------------------------

    fun init(p: Platform) {
        if (!initCalled.compareAndSet(false, true)) return
        platform = p
        DebugLog.init(p)
        ConnLog.init(p.storage.filesDir, p.main, p.log)
        Snapshot.registerGlobalWriteObserver { announce() }
        store = PairingStore(p.storage)
        notifier = p.notifier()
        background = store.background
        val (list, id) = store.servers.load()
        NewSessionMemory.forgetOldStartMode(p.storage)
        servers = list
        activeId = id
        picked = id
        allChosen = store.servers.all
        for (s in list) startHub(s)
        ready = true
        syncService()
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

    private fun startHub(s: Server): LiveHub {
        hubs.remove(s.id)?.close()
        val id = s.id
        val isActive = { activeId == id }
        val hub = LiveHub(
            platform, scope, s.pairing,
            toast = { text -> if (isActive()) toastSink?.invoke(text) },
            onApproval = { a, session -> notifier.approval(a, session, server = id) },
            onApprovalGone = { approval -> notifier.cancelApproval(approval) },
            isVisible = { onScreen && isActive() },
            onNotice = { n -> notifier.notice(n, server = id) },
            onSessionReplaced = { session -> notifier.replied(session, server = id) },
            onAccountFine = { notifier.cancelAccount(id) },
            onServerUpdateFine = { notifier.cancelServerUpdate(id) },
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
            if (h.synced) ComputerWords.set(platform.storage, h.mac.platform)
            h.foreground(onScreen)
        }
        if (onScreen) notifier.cancelAllApprovals(id)
        syncService()
    }

    private fun save() = store.servers.save(servers, picked)

    private fun chooseAll(value: Boolean) {
        if (allChosen == value) return
        allChosen = value
        store.servers.all = value
    }

    private fun known(id: String?) = id != null && servers.any { it.id == id }

    // ---- changing --------------------------------------------------------------------------------------

    fun paired(p: Pairing) {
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
        if (changed) activated(show) else syncService()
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

    fun clear() {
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
        DeviceCertStore(platform.storage, platform.deviceKeys, id).clear(dropKey = servers.isEmpty())
        notifier.cancelAllApprovals(id)
        when {
            servers.isEmpty() -> {
                ComputerWords.clear(platform.storage)
                syncService()
            }
            before != next && next != null -> activated(next)
            else -> syncService()
        }
    }

    fun setNotifications(p: NotificationPrefs) {
        NotificationPrefsStore.set(platform.storage, p)
        notifier.cancelSilenced()
    }

    fun stayConnected(on: Boolean) {
        background = on
        store.background = on
        if (on) disconnected = false
        syncService()
    }

    fun setVisible(v: Boolean) {
        onScreen = v
        DebugLog.i("app") { if (v) "came to the foreground" else "went to the background" }
        if (v) {
            disconnected = false
            activeId?.let { notifier.cancelAllApprovals(it) }
        }
        for (h in allHubs) h.foreground(v)
        syncService()
    }

    fun disconnect() {
        disconnected = true
        platform.background.stop()
        if (!onScreen) for (h in allHubs) h.pause()
    }

    fun wantsService(): Boolean =
        hubs.isNotEmpty() && background && !disconnected &&
            hubs.values.any { it.link.state != LinkState.Unpaired }

    fun syncService() {
        if (!ready) return
        if (wantsService()) {
            if (onScreen) platform.background.start()
        } else {
            platform.background.stop()
        }
    }
}
