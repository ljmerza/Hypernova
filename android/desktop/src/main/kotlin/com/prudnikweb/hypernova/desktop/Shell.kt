package com.prudnikweb.hypernova.desktop

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.prudnikweb.hypernova.data.CallerException
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Computer
import com.prudnikweb.hypernova.data.Http
import com.prudnikweb.hypernova.data.EnrolUrl
import com.prudnikweb.hypernova.data.EnrolUrls
import com.prudnikweb.hypernova.data.Enroller
import com.prudnikweb.hypernova.data.Platform
import com.prudnikweb.hypernova.data.PrefsKeyValue
import com.prudnikweb.hypernova.data.Issue
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.issueText
import com.prudnikweb.hypernova.ui.home.HomeFilter
import com.prudnikweb.hypernova.ui.home.HomeSort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where pairing stands. */
sealed interface PairState {
    data object Idle : PairState
    data class Working(val name: String) : PairState
    /** It didn't pair: what to say, and whether another try with the same link can work. */
    data class Failed(val title: String, val body: String, val link: EnrolUrl?) : PairState
}

/** A link from outside the app, waiting on Add, with what Cancel puts back: the field's words, and Settings if it was up. */
class LinkOffer(val link: EnrolUrl, val before: String, val fromSettings: Boolean)

/** Where the session list's filter and sort are kept on this computer: the phone's own file name, and its keys (HomeFilter, HomeSort). */
internal const val LIST_VIEW_PREFS = "hypernova_ui"

/** What the Sessions list's search, and where it's scrolled, are kept under while All servers is shown: no server's id looks like it. */
internal const val EVERY_SERVER = "*"

/** What's under the top bar: what's alive, History, Statistics or Scheduled. Settings and pairing go over any of them and come back to it. */
enum class Page { Sessions, History, Statistics, Scheduled }

/** One server's History as it was left, for as long as the window is open: nothing here is saved. */
class HistoryView {
    var query by mutableStateOf("")
    var project by mutableStateOf<String?>(null)
    /** Its own choice: going to History and back finds the list's where it was. */
    var chosen by mutableStateOf<String?>(null)
    val list = LazyListState()
}

/**
 * The window's own state, over [Kernel], which has the servers and their links. The pairing is the real one, the
 * phone's ([Enroller], then [Kernel.enrolled]): the link's code over the pinned local route, then a device certificate on
 * this computer's own key, then mutual TLS for everything after it. HubViewModel does the same on a phone.
 */
class Shell(private val platform: Platform, var desk: DeskActions = RealDesk) {
    /** Brings the window to the front: set by Main.kt, which has the window. */
    var raise: () -> Unit = {}

    private var pairingAnother by mutableStateOf(false)
    /** The pairing page is up over a server that's already paired: "Pair another", or a link's question. */
    var adding: Boolean
        get() = pairingAnother || offered != null
        set(on) {
            pairingAnother = on
        }
    /** The question a link from outside put on the pairing page, or null. */
    var offered by mutableStateOf<LinkOffer?>(null)
        private set
    /** The Settings screen is up: it goes over whatever was there, and goes back to it. */
    var settings by mutableStateOf(false)
    /** Settings shows its Isolated sessions page; false goes back to Settings' own page. */
    var isolatedPage by mutableStateOf(false)
    /** The page of Settings' own that is open, by its name (ui/DeskSettings.kt); null: none. */
    var settingsPage by mutableStateOf<String?>(null)
    /** Whose permission rules are open from Settings, or null. */
    var rulesAgent by mutableStateOf<String?>(null)

    /** Settings, open at its Isolated sessions page (the new session's not-ready note links there; owner, 2026-12-09). */
    fun openIsolatedSettings() {
        rulesAgent = null
        isolatedPage = true
        settings = true
    }
    var pair by mutableStateOf<PairState>(PairState.Idle)
        private set
    /** What's typed or pasted in the pairing field. */
    var link by mutableStateOf("")
    var toast by mutableStateOf<String?>(null)
        private set

    /** The owner's own scale, if he has chosen one. */
    val zoom = Zoom(platform.storage.prefs(Zoom.PREFS))
    /** How wide the side pane beside the chat is, kept on this computer. */
    val side = SideWidth(platform.storage.prefs(Zoom.PREFS))
    /** The level, on screen for a moment after it changes. */
    var zoomNote by mutableStateOf<String?>(null)
        private set

    private val listView = PrefsKeyValue(platform.storage.prefs(LIST_VIEW_PREFS))
    /** The Sessions list's filter, kept on this computer between starts, one for every server as on the phone. The logo leaves it. */
    internal var filter by mutableStateOf(HomeFilter.load(listView))
        private set
    /** The Sessions list's sort, kept as the filter is. */
    internal var sort by mutableStateOf(HomeSort.load(listView))
        private set

    internal fun filterTo(next: HomeFilter) {
        next.save(listView)
        filter = next
    }

    internal fun sortTo(next: HomeSort) {
        HomeSort.save(listView, next)
        sort = next
    }

    /** The session on screen beside the list, per server. Not saved: the window opens on nothing chosen. */
    private val chosen = mutableStateMapOf<String, String>()
    /** Where each server's list is scrolled, so Settings and a switch of server come back to the same place. */
    private val lists = HashMap<String, LazyListState>()

    var page by mutableStateOf(Page.Sessions)
    /** New session is up in the right pane. */
    var newSession by mutableStateOf(false)
    /**
     * The phone's one "All servers" ([Kernel.all], kept between starts): the Sessions list, Statistics and Scheduled cover every server
     * rather than the one on screen's. It only shows with two or more paired. Off goes back to the server on screen.
     */
    var statsAll: Boolean
        get() = Kernel.all
        set(on) {
            if (on) Kernel.showAll() else Kernel.activeId?.let(Kernel::switchTo)
        }

    /** New session was asked for while All servers is shown: the box that asks which server first is up. */
    var pickingServer by mutableStateOf(false)

    /** The logo was pressed: the list goes to its top once it's on screen ([goHome]). */
    var toTop by mutableStateOf(false)

    /**
     * The logo, wherever it's shown (owner, 2026-11-03: "reset back to the home screen"): the Sessions list at its top, with
     * what was over it or beside it gone, and its search emptied. The server on screen stays, and History keeps its own place for when it's next opened.
     */
    fun goHome() {
        settings = false
        isolatedPage = false
        settingsPage = null
        newSession = false
        page = Page.Sessions
        pickingServer = false
        Kernel.activeId?.let {
            choose(it, null)
            search(it, "")
        }
        search(EVERY_SERVER, "")
        toTop = true
    }

    /**
     * A click on an alert: the window in front, its server on screen (with All servers shown it stays shown,
     * [Kernel.visit]), and its session in the pane, over whatever was there. An alert with no session leaves the page as it was.
     */
    fun openFromAlert(server: String?, session: String?) {
        server?.let(Kernel::visit)
        settings = false
        settingsPage = null
        adding = false
        val at = server ?: Kernel.activeId
        if (session != null && at != null) {
            isolatedPage = false
            rulesAgent = null
            newSession = false
            pickingServer = false
            page = Page.Sessions
            choose(at, session)
        }
        raise()
    }

    /** A session started from the form: its form goes, and it's what's on screen. */
    fun started(server: String, session: String) {
        newSession = false
        page = Page.Sessions
        choose(server, session)
    }

    private val histories = HashMap<String, HistoryView>()

    /** What's typed in each server's session search, for as long as the window is open: nothing here is saved. */
    private val searches = mutableStateMapOf<String, String>()

    fun historyOf(server: String): HistoryView = histories.getOrPut(server) { HistoryView() }

    fun searchOf(server: String): String = searches[server].orEmpty()

    fun search(server: String, words: String) {
        if (words.isEmpty()) searches.remove(server) else searches[server] = words
    }

    fun chosen(server: String): String? = chosen[server]

    fun choose(server: String, session: String?) {
        if (session == null) chosen.remove(server) else chosen[server] = session
    }

    fun listOf(server: String): LazyListState = lists.getOrPut(server) { LazyListState() }

    private var pairJob: Job? = null
    private var toastJob: Job? = null
    private var zoomNoteJob: Job? = null

    /** A zoom key, in a window whose automatic scale is [auto]. */
    fun zoom(key: ZoomKey, auto: Float) {
        val percent = Zoom.percent(zoom.press(key, auto))
        zoomNote = if (zoom.chosen == null) Ui.desk_zoom_auto.format(percent) else Ui.desk_zoom.format(percent)
        zoomNoteJob?.cancel()
        zoomNoteJob = Kernel.jobs.launch {
            delay(ZOOM_NOTE_MS)
            zoomNote = null
        }
    }

    /** A hub's refusal or lost link, on screen for a while: a message long enough to read. */
    fun say(text: String) {
        toast = text
        toastJob?.cancel()
        toastJob = Kernel.jobs.launch {
            delay(TOAST_MS)
            toast = null
        }
    }

    fun dismissToast() {
        toastJob?.cancel()
        toast = null
    }

    /**
     * A link from outside the app (DeskLinks.kt): the pairing page, filled as if it had been pasted, and the phone's
     * question. Nothing is sent until [acceptOffer]. What isn't such a link is dropped without a word.
     */
    fun offerLink(text: String?) {
        val parsed = readAppLink(text) ?: return
        val earlier = offered
        offered = LinkOffer(parsed, earlier?.before ?: link, earlier?.fromSettings ?: settings)
        link = text.orEmpty()
        settings = false
        raise()
    }

    /** Add server. */
    fun acceptOffer() {
        val offer = offered ?: return
        adding = Kernel.running != null
        offered = null
        pairWith(offer.link)
    }

    fun declineOffer() {
        val offer = offered ?: return
        offered = null
        link = offer.before
        if (offer.fromSettings) settings = true
    }

    /** The pairing field's Pair. */
    fun submit() {
        val text = link.trim()
        val parsed = if (text.length > MAX_LINK) null else EnrolUrls.read(text)
        if (parsed == null) {
            val body = if (text.length > MAX_LINK) Ui.desk_pair_too_long.text() else Ui.desk_bad_link_body.text()
            pair = PairState.Failed(Ui.enrol_invalid_tether.text(), body, null)
            return
        }
        pairWith(parsed)
    }

    fun pairWith(parsed: EnrolUrl) {
        pairJob?.cancel()
        pair = PairState.Working(parsed.computerName)
        pairJob = Kernel.jobs.launch {
            try {
                val p = Enroller.enrol(platform, parsed)
                Kernel.enrolled(p)
                // A first look at this server: nothing of an earlier pairing's stands.
                Kernel.activeId?.let { chosen.remove(it); lists.remove(it); histories.remove(it); searches.remove(it) }
                page = Page.Sessions
                newSession = false
                // The code in the field is spent, and it was a credential until now.
                link = ""
                adding = false
                pair = PairState.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                pair = failed(parsed, Http.problemOf(e))
            }
        }
    }

    /** Back from a failure, or out of "Pair another". */
    fun closePair() {
        pairJob?.cancel()
        pair = PairState.Idle
    }

    fun cancelAdding() {
        closePair()
        link = ""
        adding = false
        offered = null
    }

    /** "Pair again" after the server forgot this computer: that pairing goes, and the pairing field shows. */
    fun pairAgain() {
        Kernel.wipe()
    }

    private fun failed(parsed: EnrolUrl, e: CallerException): PairState.Failed {
        val problem = if (!platform.network.hasNetwork() && e.issue != Issue.CodeSpent) Issue.Offline else e.issue
        // A server's words whatever is paired so far: this screen is before anything has said what it is.
        val res = HostWords.wordedFor(platform.strings, Computer.LINUX)
        return when {
            e.causeWord == "linking_off" -> PairState.Failed(Ui.enrol_shut.text(), Ui.desk_closed_body.text(), null)
            e.causeWord == "attempts_used_up" -> PairState.Failed(Ui.enrol_too_several.text(), Ui.desk_too_many_body.text(), null)
            problem == Issue.CodeSpent -> PairState.Failed(Ui.enrol_lapsed.text(), Ui.desk_expired_body.text(), null)
            // A server too old (or too new) for this app: nothing is paired, and the page says which to update (door-spec.md 2.2).
            problem == Issue.ServerOutdated -> PairState.Failed(
                DesktopStrings.text(Str.gap_server_title),
                String.format(DesktopStrings.locale, DesktopStrings.text(Str.gap_server_body), parsed.computerName),
                parsed,
            )
            problem == Issue.AppOutdated -> PairState.Failed(
                DesktopStrings.text(Str.gap_app_title),
                String.format(DesktopStrings.locale, DesktopStrings.text(Str.gap_app_body), parsed.computerName) + "\n" + Ui.desk_gap_app_step.text(),
                parsed,
            )
            problem == Issue.HostFault && !e.sentence.isNullOrBlank() -> PairState.Failed(Ui.enrol_broke.format(parsed.computerName), e.sentence.orEmpty(), parsed)
            else -> PairState.Failed(Ui.enrol_broke.format(parsed.computerName), issueText(res, problem), parsed)
        }
    }

    private companion object {
        const val TOAST_MS = 6_000L
        const val ZOOM_NOTE_MS = 1_500L
    }
}
