package io.github.ljmerza.nebrio.desktop

import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.Log
import io.github.ljmerza.nebrio.data.Alert
import io.github.ljmerza.nebrio.data.NotificationPrefsStore
import io.github.ljmerza.nebrio.data.Alerter
import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.data.Storage
import io.github.ljmerza.nebrio.data.PermitRecord
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import java.awt.Image
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities

/*
 * The tray alert: the phone's notifications, on a desktop. What's worth an alert is decided where it is on a phone, in
 * the hub (HubState) and NotificationPrefs. This only says it, and never what the request would run or a session said.
 */

/** Where an alert can appear: the system's tray here, a stand-in in a test. */
interface AlertSurface {
    /** There's a tray on this desktop now. A panel can come and go, so it's asked each time. */
    val available: Boolean
    /** Heard when the alert or the tray's icon is clicked. */
    var clicked: () -> Unit
    fun show(title: String, text: String)
}

/**
 * AWT's tray. On Linux it's there only if something on the desktop holds the X11 tray's selection, and plain GNOME
 * has nothing that does (XSystemTrayPeer). Then there's no icon and [show] does nothing but log: whatever AWT throws
 * on a desktop it can't work on stays in here. [image] is only asked for once there's a tray to put it in.
 */
class AwtTray(private val log: Log, private val image: () -> Image) : AlertSurface {
    private var icon: TrayIcon? = null
    override var clicked: () -> Unit = {}

    override val available: Boolean get() = runCatching { SystemTray.isSupported() }.getOrDefault(false)

    /** The icon, once there's somewhere for it. Off the event thread it's sent there: AWT's peers want that. */
    fun start() {
        if (SwingUtilities.isEventDispatchThread()) install() else SwingUtilities.invokeLater { install() }
    }

    private fun install(): TrayIcon? {
        icon?.let { return it }
        if (!available) return null
        return try {
            TrayIcon(image(), APP_NAME).apply {
                isImageAutoSize = true
                // A click on the alert itself on Windows and on X11, a double click on the icon (AWT's own rule).
                addActionListener { clicked() }
                // A plain click on the icon: on a Mac it's the only one that reaches this, since CTrayIcon doesn't hear a click on its notification.
                addMouseListener(object : MouseAdapter() {
                    override fun mouseClicked(e: MouseEvent) {
                        if (SwingUtilities.isLeftMouseButton(e)) clicked()
                    }
                })
                SystemTray.getSystemTray().add(this)
            }.also { icon = it }
        } catch (e: Throwable) {
            log.w(TAG, "no tray icon here (${e.javaClass.simpleName}): no alerts")
            null
        }
    }

    override fun show(title: String, text: String) {
        val tray = install()
        if (tray == null) {
            log.d(TAG, "no tray on this desktop: the window's title counts it")
            return
        }
        runCatching { tray.displayMessage(title, text, TrayIcon.MessageType.INFO) }
            .onFailure { log.w(TAG, "the tray didn't take an alert (${it.javaClass.simpleName})") }
    }

    private companion object {
        const val TAG = "Notify"
    }
}

/**
 * The data layer's [Alerter] on a desktop. [NetStation][io.github.ljmerza.nebrio.data.NetStation] decides when to call it:
 * only with the window not in front or for a server not on screen, an agent's ask only once it has waited, and each
 * approval once ([Kernel.markInView] follows the focus for this: Main.kt). Then this takes the owner's switches
 * ([NotificationPrefsStore]).
 *
 * It says who, never what. A system's alert can sit in a history or show over a locked screen, as a phone's can,
 * and here nothing can tell the two apart. So a session's reply, its error, a command, a note's words and a server's
 * reason are never in it; only the app's own words about an account or a computer are. There's no button on it
 * either: AWT's alert has none, and nothing is allowed or denied from outside the window.
 *
 * An alert can't be taken back on these systems, so what's answered elsewhere just fades. A click finds the list as it is.
 */
class TrayNotifier(
    private val log: Log,
    private val storage: Storage,
    val surface: AlertSurface,
    private val serverLabel: (String?) -> String? = Kernel::notifyLabel,
) : Alerter {
    /** Each request said, newest last, as a second line of defence behind the hub's own. */
    private val told = LinkedHashSet<String>()
    private var lastServer: String? = null
    private var lastSession: String? = null

    /** What a click does, with the server and the session (where it has one) of the last alert. [startCore] sets it. */
    var opened: (server: String?, session: String?) -> Unit = { _, _ -> }

    init {
        surface.clicked = { opened(lastServer, lastSession) }
    }

    override fun mayAlert(): Boolean = surface.available

    override fun permit(a: PermitRecord, s: Chat?, failed: Boolean, server: String?) {
        if (!allowed(Alert.Sort.Permit) || !firstTime("approval:$server:${a.ref}")) return
        val untitled = Ui.unnamed_chat.text()
        val who = (s?.name?.takeIf { it.isNotBlank() && it != untitled } ?: s?.workspace)?.takeIf { it.isNotBlank() }
        val title = when (a.category) {
            "inquiry" -> who?.let { Ui.shade_inquiry.format(it) } ?: Ui.shade_inquiry_bare.text()
            "proposal" -> who?.let { Ui.shade_plan.format(it) } ?: Ui.shade_plan_bare.text()
            else -> who?.let { Ui.shade_action.format(it) } ?: Ui.shade_action_bare.text()
        }
        val agent = a.workerRef != null
        say(title, under(from(server, a.workerCaption.takeIf { agent }, agent), Ui.desk_alert_body.text()), server, a.chatRef)
    }

    override fun alert(n: Alert, server: String?) {
        if (!allowed(n.category)) return
        // The hub says the account's and a failed update's once, each under one id, so only a session's are held to their id.
        if (n.chatId != null && !firstTime("notice:$server:${n.ref}")) return
        // A session's: who, then where it's from. A computer's own: its name is the heading already.
        fun session(heading: Ui, body: Ui) = say(heading.format(n.heading), under(from(server, null, false), body.text()), server, n.chatId)
        when (n.category) {
            Alert.Sort.Done -> session(Ui.alert_heading_wrapped, Ui.desk_alert_done)
            Alert.Sort.Broke -> session(Ui.alert_heading_fault, Ui.desk_alert_broke)
            Alert.Sort.Pending -> session(Ui.alert_heading_pending, Ui.desk_alert_body)
            Alert.Sort.Permit, Alert.Sort.Inquiry, Alert.Sort.Proposal -> session(Ui.alert_heading_wants_you, Ui.desk_alert_body)
            // The server's reason could quote anything; the rest of these are the app's own words.
            Alert.Sort.ServerUpdateFailed -> say(n.heading, Ui.desk_alert_update.text(), server, null)
            Alert.Sort.Power -> say(Ui.alert_heading_wants_you.format(n.heading), n.content, server, null)
            Alert.Sort.Identity, Alert.Sort.Cap, Alert.Sort.Upgrade, Alert.Sort.Later -> say(n.heading, n.content, server, n.chatId)
        }
    }

    /** A server's note: a message that's still waiting. The phone shows its words; here it's only that there is one. */
    fun note(server: String?, title: String) {
        if (!allowed(Alert.Sort.Later)) return
        say(title.ifBlank { APP_NAME }, under(from(server, null, false), Ui.desk_alert_note.text()), server, null)
    }

    private fun allowed(kind: Alert.Sort) = NotificationPrefsStore.get(storage).allows(kind)

    private fun firstTime(key: String): Boolean {
        if (!told.add(key)) return false
        if (told.size > MAX_TOLD) told.remove(told.first())
        return true
    }

    /** Where it's from, while that's worth saying: another computer's name, an agent the main agent started. The phone's words. */
    private fun from(server: String?, agent: String?, anAgent: Boolean): String? {
        val name = serverLabel(server)
        return when {
            name == null -> agent?.let { Ui.shade_from_worker.format(it) } ?: Ui.shade_from_a_worker.text().takeIf { anAgent }
            agent != null -> Ui.notif_server_from_agent.format(name, agent)
            anAgent -> Ui.notif_server_from_an_agent.format(name)
            else -> name
        }
    }

    private fun under(from: String?, words: String): String = listOfNotNull(from, words).joinToString("\n")

    private fun say(title: String, text: String, server: String?, session: String?) {
        lastServer = server
        lastSession = session
        surface.show(title, text)
    }

    override fun permitSettled(id: String) = Unit
    override fun gotReply(sessionId: String, server: String?) = Unit
    override fun cancelSilenced() = Unit
    override fun replyBroke(sessionId: String, title: String, why: String, server: String?) = Unit
    override fun cancelIdentity(server: String?) = Unit
    override fun cancelServerUpdate(server: String?) = Unit
    override fun cancelPermit(id: String) = Unit
    override fun cancelAllPermits(server: String?) = Unit

    private companion object {
        const val TAG = "Notify"
        const val MAX_TOLD = 500
    }
}

/** The window's title: how many sessions need the owner, first. It's what's left on a desktop with no tray, and it shows in the window list on any. */
fun windowTitle(needsYou: Int): String = if (needsYou > 0) "($needsYou) $APP_NAME" else APP_NAME

/**
 * Whether the owner is looking, from the window's focus. It stays "looking" for [graceMs] after the focus goes (or
 * after the window opens without it), so a moment on something else, or a window still on its way up, doesn't
 * turn the next request into an alert.
 */
suspend fun followFocus(focused: Flow<Boolean>, graceMs: Long = FOCUS_GRACE_MS, looking: (Boolean) -> Unit) {
    focused.collectLatest {
        if (!it) delay(graceMs)
        looking(it)
    }
}

const val FOCUS_GRACE_MS = 2_000L
