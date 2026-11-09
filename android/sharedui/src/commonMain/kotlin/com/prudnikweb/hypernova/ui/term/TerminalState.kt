package com.prudnikweb.hypernova.ui.term

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.prudnikweb.hypernova.data.term.controlCodeOf

enum class TerminalStatus { Connecting, Live, Lost, Ended }
data class TerminalInfo(val cols: Int, val rows: Int, val windows: Int)

/** Retries made by themselves before giving up. */
private const val MAX_RETRIES = 3
/** The wait before a retry, times how many retries so far. */
private const val RETRY_STEP_MS = 700L
/** A connection live for longer than this doesn't count against the retries. */
private const val LASTED_MS = 10_000L

/** The terminal screen's state: connection status, retries, the sticky Ctrl key. Observable by Compose. */
@Stable class TerminalState(
    /** Ask for a new socket and tell the page to open it. A failure's message is shown. */
    private val connect: suspend () -> Result<Unit>,
    /** The session still has a terminal, so a failure to connect may be temporary. */
    private val hasTerminal: () -> Boolean,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val pause: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
) {
    var status: TerminalStatus by mutableStateOf(TerminalStatus.Connecting); private set
    var problem: String? by mutableStateOf(null); private set
    var info: TerminalInfo? by mutableStateOf(null); private set
    var scrolledAway: Boolean by mutableStateOf(false); private set
    var ctrlArmed: Boolean by mutableStateOf(false); private set

    private var connectRequests by mutableIntStateOf(0)
    /** A value the host keys its connecting effect on; it changes whenever another connection is asked for. */
    val connectKey: Any get() = connectRequests

    private var ready = false
    private var foreground = true
    private var retries = 0
    private var liveSince: Long? = null

    private fun askToConnect() { connectRequests++ }

    /** The page is ready to be told to connect. */
    fun pageReady() {
        if (ready) return
        ready = true
        askToConnect()
    }

    /** The page received terminal state. */
    fun pageState(cols: Int, rows: Int, windows: Int) {
        info = TerminalInfo(cols, rows, windows)
        if (status == TerminalStatus.Ended) return
        status = TerminalStatus.Live
        if (liveSince == null) liveSince = now()
    }

    fun socketClosed() {
        val since = liveSince
        if (since != null && now() - since > LASTED_MS) retries = 0
        liveSince = null
        if (status == TerminalStatus.Ended || !foreground) return
        if (retries < MAX_RETRIES) {
            retries++
            status = TerminalStatus.Connecting
            askToConnect()
        } else {
            status = TerminalStatus.Lost
        }
    }

    /** The program exited. */
    fun sessionEnded() {
        status = TerminalStatus.Ended
    }

    fun sessionPresence(hasSession: Boolean, hasTerminal: Boolean) {
        if (!hasSession || (!hasTerminal && status != TerminalStatus.Connecting)) status = TerminalStatus.Ended
    }

    fun onScrolled(away: Boolean) {
        scrolledAway = away
    }

    fun reconnect() {
        problem = null
        retries = 0
        if (status == TerminalStatus.Lost) status = TerminalStatus.Connecting
        askToConnect()
    }

    fun appStopped() {
        foreground = false
    }

    fun appStarted() {
        if (foreground) return
        foreground = true
        retries = 0
        liveSince = null
        if (status != TerminalStatus.Ended) status = TerminalStatus.Connecting
        askToConnect()
    }

    fun toggleCtrl() {
        ctrlArmed = !ctrlArmed
    }

    /** Applies an armed Ctrl to typed text: Ctrl goes off, and when the first character has a control code it's replaced with it. */
    fun withCtrl(text: String): String {
        if (text.isEmpty() || !ctrlArmed) return text
        ctrlArmed = false
        val code = controlCodeOf(text[0]) ?: return text
        return code + text.substring(1)
    }

    private fun mayConnect() = ready && foreground && status != TerminalStatus.Ended

    /** The host's effect, keyed on [connectKey]. */
    suspend fun connectNow() {
        if (!mayConnect()) return
        if (retries > 0) {
            pause(RETRY_STEP_MS * retries)
            if (!mayConnect()) return
        }
        status = TerminalStatus.Connecting
        val result = connect()
        result.onFailure {
            problem = it.message
            if (status != TerminalStatus.Ended) {
                status = if (hasTerminal()) TerminalStatus.Lost else TerminalStatus.Ended
            }
        }
    }
}
