package com.prudnikweb.hypernova.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Handshake
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import kotlin.random.Random

/** What the link hands to the rest of the hub. See SPEC.md, section 4. */
interface LinkEvents<M : Any> {
    /** A snapshot loaded by REST, on the main thread, before the socket opens; a throw fails the attempt. */
    fun snapshot(s: Overview)

    /** One socket message (not a ping) as a value, on the socket's thread; null or a throw drops it. */
    fun read(message: JSONObject): M?

    /** A value [read] made, on the main thread, in the order the messages came. */
    fun message(m: M)

    /** The socket opened. */
    fun connected()
}

/**
 * The live link to one paired server: the route (through its own [LocalNetLanes]), the snapshot, the WebSocket,
 * reconnecting, and the device certificate. Everything but [LinkEvents.read] and the socket's own bookkeeping
 * runs on [scope] (the main thread in the app).
 */
class HubLink<M : Any>(
    private val platform: Platform,
    private val scope: CoroutineScope,
    private val pairing: Enrolment,
    private val api: Caller,
    private val certs: PhoneCredentialStore,
    private val clock: () -> Long,
    private val heldOpen: () -> Boolean,
    private val onScreen: () -> Boolean,
    private val events: LinkEvents<M>,
) {
    // ═══ The public state ═════════════════════════════════════════════════════════════════════════

    /** How the link stands, as observable state. */
    var link: Reach by mutableStateOf(Reach(ReachState.Opening))
        private set

    /** When the server was last heard from on the socket (by [clock]; 0 if never). */
    @Volatile
    var lastHeardAt: Long = 0L
        private set

    val routeKind: LaneKind get() = router.lane.category
    val routeBase: String get() = router.lane.root
    val connected: Boolean get() = link.condition == ReachState.Open
    val away: Boolean
        get() = when (link.condition) {
            ReachState.Opening, ReachState.Reopening, ReachState.Cut -> true
            ReachState.Open, ReachState.Unenrolled -> false
        }

    // ═══ What it holds ════════════════════════════════════════════════════════════════════════════

    private val router = LocalNetLanes(platform.network, platform.ticks, scope, pairing, certs) { r -> routeChanged(r) }

    private var started = false
    private var closed = false
    private var paused = false
    private var unpaired = false

    /** The socket has been open at least once since this link was made. */
    private var everOpen = false

    /** Failures in a row since the socket last opened (or a trigger set it back to zero). */
    private var failures = 0

    /** The running attempt: its number (any older one's results are ignored), its job, its chosen route. */
    private var attemptGen = 0
    private var attemptJob: Job? = null
    private var attemptStartedAt = Long.MIN_VALUE / 2

    /** The number of the attempt waiting on the router's round, or 0. */
    private var waitingOnRouter = 0

    /** The newest socket; only its callbacks count. Read on the socket's thread too. */
    @Volatile
    private var sock: Sock? = null

    /** The next attempt, scheduled on two clocks: [scheduledJob]'s delay and the [alarm]. */
    private var scheduled = false
    private var scheduleGen = 0
    private var scheduledJob: Job? = null
    private var alarm: RetryAlarm? = null

    /** A device certificate has been asked for since the last failure. */
    private var certAsked = false
    private var certJob: Job? = null

    private var netWatch: Watch? = null
    private var screenWatch: Watch? = null

    // ═══ Lifecycle ════════════════════════════════════════════════════════════════════════════════

    fun start() {
        if (started || closed || unpaired) return
        started = true
        netWatch = platform.network.watchLink { networkChanged() }
        screenWatch = platform.screen.watch { scope.launch { screenOn() } }
        DialLog.put(DialKind.Reach, DialResult.Note, null, null, "starting the link to ${pairing.computerName}")
        router.begin()
        begin(REASON_START)
    }

    fun close() {
        if (closed) return
        closed = true
        shutDown()
    }

    fun pause() {
        if (closed || unpaired || paused) return
        DialLog.put(DialKind.Reach, DialResult.Note, null, null, "disconnected from the notification until the app opens")
        paused = true
        stopAll()
        link = Reach(ReachState.Cut, link.issue, offer = link.offer)
    }

    fun retry() {
        if (closed || paused || unpaired || link.condition == ReachState.Open) return
        begin(REASON_RETRY)
    }

    fun foreground() {
        if (closed || unpaired) return
        if (paused) {
            paused = false
            failures = 0
            begin(REASON_BACK)
            return
        }
        when (link.condition) {
            ReachState.Cut, ReachState.Reopening -> {
                failures = 0
                if (!freshAttempt()) begin(REASON_BACK)
            }
            ReachState.Open -> if (clock() - lastHeardAt > SILENT_MS) {
                failures = 0
                begin(REASON_SILENT)
            }
            ReachState.Opening, ReachState.Unenrolled -> Unit
        }
    }

    fun unpair() {
        becomeUnpaired()
    }

    // ═══ The server's local listener and the device certificate ══════════════════════════════════

    fun listener(lan: LocalNetFacts?) {
        if (closed || unpaired) return
        router.localNet = lan
        if (lan != null && !lan.phoneCredential) askCert()
    }

    /** The router's word on the listener, as [listener] and [addresses] left it (for tests in this module). */
    internal val lan: LocalNetFacts? get() = router.localNet

    fun addresses(lan: LocalNetFacts?) {
        if (closed || unpaired) return
        router.localNet = lan?.copy(phoneCredential = router.localNet?.phoneCredential ?: true)
    }

    /** Asks the server for this device's certificate, at most once between two failures, and only with a deviceId. */
    private fun askCert() {
        val deviceId = pairing.phoneId ?: return
        if (closed || unpaired || certAsked || certJob?.isActive == true) return
        certAsked = true
        certJob = scope.launch {
            try {
                certs.obtain(api, deviceId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (closed || unpaired) return@launch
                if (Http.problemOf(e).issue == Issue.Unenrolled) {
                    becomeUnpaired()
                    return@launch
                }
                platform.log.w("Hypernova", "device cert: ${e.message}")
                if (!connected) {
                    router.pause(LaneKind.Near, HOLD_MS, "no device certificate from the Mac")
                    begin(REASON_WITHOUT_LOCAL)
                }
                return@launch
            }
            if (closed || unpaired) return@launch
            DialLog.put(DialKind.Reach, DialResult.Fine, LaneKind.Near, null, "the Mac issued a device certificate")
            router.keysChanged()
            if (!connected) begin(REASON_NEW_CERT)
        }
    }

    // ═══ Triggers ═════════════════════════════════════════════════════════════════════════════════

    /** [NetworkWatcher.watchLink]'s callback, on any thread. */
    private fun networkChanged() {
        DebugLog.i("net") { "the network changed for ${pairing.computerName}: now ${platform.network.words()}" }
        scope.launch {
            if (closed || paused || unpaired) return@launch
            if (!onScreen() && !heldOpen()) return@launch
            val s = link.condition
            if (s != ReachState.Cut && s != ReachState.Reopening) return@launch
            failures = 0
            if (!freshAttempt()) begin(REASON_NETWORK)
        }
    }

    /** The screen came on (on the main thread). */
    private fun screenOn() {
        if (closed || paused || unpaired) return
        if (!scheduled || attemptJob?.isActive == true) return
        if (platform.ticks.elapsed() - attemptStartedAt < Retry.EVERY) return
        begin(REASON_SCREEN)
    }

    /** The router's onRoute: its route changed (on the main thread). */
    private fun routeChanged(r: HttpLane) {
        if (!started || closed || paused || unpaired || waitingOnRouter != 0) return
        DialLog.put(DialKind.Reach, DialResult.Note, r.category, DialScrub.where(r.root), "the route changed: reconnecting over it")
        failures = 0
        begin(REASON_ROUTE)
    }

    /** An attempt that only started, still running or opening its socket: starting another would throw it away. */
    private fun freshAttempt(): Boolean {
        if (scheduled || link.condition == ReachState.Open) return false
        val running = attemptJob?.isActive == true || sock?.open == false
        return running && platform.ticks.elapsed() - attemptStartedAt < FRESH_MS
    }

    // ═══ An attempt ═══════════════════════════════════════════════════════════════════════════════

    private fun begin(reason: String) {
        if (closed || paused || unpaired) return
        cancelSchedule()
        stopAttempt()
        dropSocket()
        attemptStartedAt = platform.ticks.elapsed()
        val now = link
        link = if (now.condition == ReachState.Cut) {
            now.copy(tryingAgain = true, nextTryTime = null)
        } else {
            Reach(
                if (everOpen) ReachState.Reopening else ReachState.Opening,
                issue = now.issue,
                attempts = now.attempts,
                fellBackTo = now.fellBackTo,
            )
        }
        val gen = ++attemptGen
        attemptJob = scope.launch { attempt(gen, reason) }
    }

    private suspend fun attempt(gen: Int, reason: String) {
        waitingOnRouter = gen
        val report: LaneReport? = try {
            router.ready(reason)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            if (waitingOnRouter == gen) waitingOnRouter = 0
        }
        if (gen != attemptGen) return
        if (report == null || report.pick == null) {
            fail(Failure(CallerException(Issue.NoRoute), null, noRoute = true, tried = report ?: router.findings))
            return
        }
        val route = router.lane
        // The protocol version check, on the route this attempt goes by, before anything is read.
        val fit = try {
            WireCheck.check(api)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (gen == attemptGen) fail(Failure(checkFailure(e), route.category))
            return
        }
        if (gen != attemptGen) return
        val offer = fit.offer(pairing.address)
        if (fit.newer) {
            fail(Failure(CallerException(Issue.AppOutdated, 0, WireCheck.APP_TOO_OLD), route.category, offer = offer))
            return
        }
        DialLog.put(DialKind.Reach, DialResult.Note, route.category, DialScrub.where(route.root), "$reason: asking for the snapshot")
        try {
            val json = api.get(OVERVIEW)
            val snap = withContext(Dispatchers.Default) { Decode.overview(json) }
            if (gen != attemptGen) return
            events.snapshot(snap)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (gen == attemptGen) fail(Failure(Http.problemOf(e), route.category, offer = offer))
            return
        }
        if (gen != attemptGen || closed || paused || unpaired) return
        openSocket(route.category, offer)
    }

    /** A failed version check, as the attempt's failure: never [Issue.Unenrolled] (a 401 there never unpairs). */
    private fun checkFailure(e: Throwable): CallerException {
        val c = Http.problemOf(e)
        if (c.issue != Issue.Unenrolled) return c
        return CallerException(Issue.HostFault, c.httpCode, c.causeWord, c.sentence, c, c.trouble)
    }

    private fun stopAttempt() {
        attemptGen++
        attemptJob?.cancel()
        attemptJob = null
        waitingOnRouter = 0
    }

    // ═══ The socket ═══════════════════════════════════════════════════════════════════════════════

    /** What a socket's callbacks hand to the main thread, in order. */
    private sealed interface SockEvent {
        class Opened(val code: Int, val handshake: Handshake?) : SockEvent
        class Heard(val value: Any?) : SockEvent
        object Ping : SockEvent
        class Closing(val code: Int) : SockEvent
        class Closed(val code: Int, val reason: String) : SockEvent
        class Failed(val error: Throwable, val status: Int?, val refusal: CallerException?) : SockEvent
    }

    /** One socket: its listener (on the socket's thread) and its inbox, read in order on the main thread. */
    private inner class Sock(val route: LaneKind, val offer: AppOffer?) : WebSocketListener() {
        val inbox = Channel<SockEvent>(Channel.UNLIMITED)
        var ws: WebSocket? = null
        var open = false
        var reader: Job? = null
        var watchdog: Job? = null

        override fun onOpen(webSocket: WebSocket, response: Response) {
            inbox.trySend(SockEvent.Opened(response.code, response.handshake))
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val json = try {
                JSONObject(text)
            } catch (e: Exception) {
                null
            }
            DebugLog.feed(text, json)
            if (sock !== this) return
            val ev = when {
                json == null -> SockEvent.Heard(null)
                json.opt(TOPIC) == BEAT_SENT -> SockEvent.Ping
                else -> SockEvent.Heard(
                    try {
                        events.read(json)
                    } catch (e: Exception) {
                        null
                    },
                )
            }
            inbox.trySend(ev)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (sock === this) inbox.trySend(SockEvent.Heard(null))
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            inbox.trySend(SockEvent.Closing(code))
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            inbox.trySend(SockEvent.Closed(code, reason))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val status = response?.code
            val refusal = if (status == 401 || status == 426) {
                try {
                    Caller.refusalOf(status, response.peekBody(MAX_REFUSAL_BYTES).string())
                } catch (e: Exception) {
                    Caller.refusalOf(status, "")
                }
            } else {
                null
            }
            inbox.trySend(SockEvent.Failed(t, status, refusal))
        }
    }

    private fun openSocket(route: LaneKind, offer: AppOffer?) {
        val s = Sock(route, offer)
        sock = s
        s.reader = scope.launch {
            for (ev in s.inbox) {
                if (sock !== s || closed) break
                handle(s, ev)
            }
        }
        try {
            s.ws = api.openLive(LIVE, s)
        } catch (e: Exception) {
            if (sock === s) fail(Failure(Http.problemOf(e), route))
        }
    }

    private fun handle(s: Sock, ev: SockEvent) {
        when (ev) {
            is SockEvent.Opened -> opened(s, ev.code, ev.handshake)
            is SockEvent.Heard -> {
                lastHeardAt = clock()
                val v = ev.value ?: return
                @Suppress("UNCHECKED_CAST")
                safely("message") { events.message(v as M) }
            }
            SockEvent.Ping -> {
                lastHeardAt = clock()
                s.ws?.send(PONG)
            }
            is SockEvent.Closing -> DebugLog.i("ws") { "live socket to ${pairing.computerName} closing: the server said ${ev.code}" }
            is SockEvent.Closed -> {
                val text = "the Mac closed the socket: ${ev.code}" + (if (ev.reason.isNotBlank()) " ${ev.reason}" else "")
                DialLog.put(DialKind.Live, DialResult.Shut, s.route, null, text)
                fail(Failure(CallerException(Issue.NoRoute), s.route))
            }
            is SockEvent.Failed -> {
                val (kind, detail) = LaneRules.sortOut(ev.error)
                val text = "the socket failed" + (ev.status?.let { ": HTTP $it" } ?: "") + (detail?.let { ": $it" } ?: "")
                DialLog.put(DialKind.Live, if (ev.status != null) DialResult.BadHttp else kind, s.route, null, text)
                DebugLog.w("ws", ev.error) { "live socket to ${pairing.computerName} failed" + (ev.status?.let { " with HTTP $it" } ?: "") }
                when {
                    ev.status == 401 && ev.refusal?.causeWord == CERT_REQUIRED -> fail(Failure(ev.refusal, s.route))
                    ev.status == 401 -> becomeUnpaired()
                    ev.status == 426 && ev.refusal != null -> fail(Failure(ev.refusal, s.route, offer = s.offer))
                    else -> fail(Failure(Http.problemOf(ev.error), s.route))
                }
            }
        }
    }

    private fun opened(s: Sock, code: Int, handshake: Handshake?) {
        s.open = true
        failures = 0
        everOpen = true
        link = Reach(ReachState.Open)
        lastHeardAt = clock()
        DialLog.put(DialKind.Live, DialResult.Fine, s.route, target(), "the live socket is open")
        DebugLog.i("ws") { "live socket to ${pairing.computerName} open: HTTP $code, ${DebugNet.tlsWords(handshake)}" }
        safely("connected") { events.connected() }
        if (sock !== s || closed) return
        s.watchdog = scope.launch {
            while (true) {
                delay(WATCH_EVERY_MS)
                if (sock !== s || closed) return@launch
                if (clock() - lastHeardAt > DEAD_MS) {
                    DialLog.put(DialKind.Live, DialResult.TooSlow, s.route, null, "nothing from the Mac for 70s: the socket is dead")
                    dropSocket()
                    fail(Failure(CallerException(Issue.NoRoute), s.route))
                    return@launch
                }
            }
        }
    }

    private fun dropSocket() {
        val s = sock ?: return
        sock = null
        s.reader?.cancel()
        s.watchdog?.cancel()
        s.inbox.close()
        try {
            s.ws?.cancel()
        } catch (e: Exception) {
            // already gone
        }
    }

    // ═══ A failure ════════════════════════════════════════════════════════════════════════════════

    /**
     * One failure. [route] is the kind of route the attempt went by (null before one was chosen); [noRoute]: no
     * route answered, with the round's report in [tried].
     */
    private class Failure(
        val e: CallerException,
        val route: LaneKind?,
        val noRoute: Boolean = false,
        val tried: LaneReport? = null,
        /** The app the server offers, from this attempt's version check: kept only for [Issue.AppOutdated]. */
        val offer: AppOffer? = null,
    )

    private fun fail(f: Failure) {
        if (closed || paused || unpaired) return
        val e = f.e
        if (!f.noRoute) logFailure(e, f.route)
        var problem = e.issue
        // One side speaks an older protocol: no route is to blame, and the link goes Offline at once.
        val outdated = problem == Issue.AppOutdated || problem == Issue.ServerOutdated
        if (problem == Issue.Unenrolled) {
            if (e.causeWord != CERT_REQUIRED) {
                becomeUnpaired()
                return
            }
            if (f.route == LaneKind.Near && !certAsked && pairing.phoneId != null) {
                // The listener wants this device's certificate: the link waits for it.
                stopAttempt()
                dropSocket()
                askCert()
                return
            }
            // The router told first: its failed() resets the route's hold end, and the 60 s hold must stand.
            if (f.route != null) router.broke(f.route)
            router.pause(LaneKind.Near, HOLD_MS, "the Mac still wants a device certificate")
            problem = Issue.NoRoute
        } else if (!f.noRoute && f.route != null && !outdated) {
            router.broke(f.route)
        }
        stopAll()
        failures++
        certAsked = false

        val noNetwork = !platform.network.hasNetwork()
        if (noNetwork) problem = Issue.Offline
        val tried = if (f.noRoute) f.tried else null
        val failedOver = if (f.noRoute || outdated) null else f.route
        val offer = if (problem == Issue.AppOutdated) f.offer else null
        if (noNetwork || (!onScreen() && !heldOpen())) {
            link = Reach(ReachState.Cut, problem, null, false, tried, failedOver, offer)
            val words = if (noNetwork) {
                "no network: waiting for one"
            } else {
                "off screen without the background connection: trying again when the app opens"
            }
            DialLog.put(DialKind.Pause, DialResult.Note, null, null, words)
            return
        }
        val wait = Retry.wait(failures, Random.nextDouble(0.9, 1.0))
        val state = if (everOpen && failures <= 2 && !outdated) ReachState.Reopening else ReachState.Cut
        link = Reach(state, problem, clock() + wait, false, tried, failedOver, offer)
        schedule(wait)
        DialLog.put(DialKind.Pause, DialResult.Note, null, null, "next try in ${(wait + 500) / 1000}s (attempt $failures)")
    }

    private fun logFailure(e: CallerException, route: LaneKind?) {
        val cause = e.cause
        val classified = cause?.let(LaneRules::sortOut)
        val result = when (e.issue) {
            Issue.Stopped -> DialResult.Rejected
            Issue.NoName -> DialResult.NoDns
            Issue.BadTls -> DialResult.BadTls
            Issue.HostFault, Issue.Unenrolled -> DialResult.BadHttp
            else -> classified?.first ?: DialResult.Broke
        }
        val text = buildString {
            append("failed: ").append(logWord(e.issue))
            if (e.httpCode > 0) append(", HTTP ").append(e.httpCode)
            e.causeWord?.let { append(", ").append(it) }
            classified?.second?.let { append(", ").append(it) }
            when (e.issue) {
                Issue.AppOutdated -> append(": the server speaks a newer protocol, so this app must be updated")
                Issue.ServerOutdated -> append(": the server speaks an older protocol, so the server must be updated")
                else -> Unit
            }
        }
        DialLog.put(DialKind.Reach, result, route, target(), text)
    }

    /**
     * The failure's word in the connection log line, kept as data: the log is stored and read by a person, so it
     * keeps the word each [Issue] entry had before the Kotlin rename (2026-11-26), whatever the entry is called now.
     */
    private fun logWord(p: Issue): String = when (p) {
        Issue.Offline -> "NoNetwork"
        Issue.NoName -> "NoName"
        Issue.NoRoute -> "Unreachable"
        Issue.Stopped -> "NotRunning"
        Issue.BadTls -> "Tls"
        Issue.Unencrypted -> "Cleartext"
        Issue.Unenrolled -> "Unauthorized"
        Issue.CodeSpent -> "CodeExpired"
        Issue.HostFault -> "Server"
        Issue.AppOutdated -> "AppOutdated"
        Issue.ServerOutdated -> "ServerOutdated"
    }

    // ═══ Scheduling ═══════════════════════════════════════════════════════════════════════════════

    private fun schedule(wait: Long) {
        cancelSchedule()
        val gen = ++scheduleGen
        scheduled = true
        scheduledJob = scope.launch {
            delay(wait)
            fireScheduled(gen)
        }
        val a = alarm ?: platform.retryAlarm().also { alarm = it }
        a.set(wait) { scope.launch { fireScheduled(gen) } }
    }

    private fun fireScheduled(gen: Int) {
        if (!scheduled || gen != scheduleGen) return
        scheduled = false
        scheduledJob = null
        begin(REASON_NEXT)
    }

    private fun cancelSchedule() {
        scheduled = false
        scheduleGen++
        scheduledJob?.cancel()
        scheduledJob = null
        alarm?.cancel()
    }

    // ═══ Stopping ═════════════════════════════════════════════════════════════════════════════════

    /** The scheduled attempt (and its alarm), the running attempt, the watchdog and the socket. */
    private fun stopAll() {
        cancelSchedule()
        stopAttempt()
        dropSocket()
    }

    private fun becomeUnpaired() {
        if (closed || unpaired) return
        unpaired = true
        link = Reach(ReachState.Unenrolled, Issue.Unenrolled)
        shutDown()
    }

    /** Everything stops for good: as [close] and unpairing do. */
    private fun shutDown() {
        stopAll()
        certJob?.cancel()
        certJob = null
        router.shut()
        netWatch?.let(::stopQuietly)
        netWatch = null
        screenWatch?.let(::stopQuietly)
        screenWatch = null
    }

    private fun stopQuietly(w: Watch) {
        try {
            w.stop()
        } catch (e: Exception) {
            // stopped either way
        }
    }

    private fun target(): String? = DialScrub.where(router.lane.root)

    private inline fun safely(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DebugLog.w("ws", e) { "events.$what threw" }
            platform.log.w("Hypernova", "link: events.$what threw ${e.javaClass.simpleName}")
        }
    }

    private companion object {
        // The server's wire words (protocol 2).
        const val OVERVIEW = "/api/overview"
        const val LIVE = "/api/live"
        const val TOPIC = "topic"
        const val BEAT_SENT = "beat.sent"
        const val PONG = "{\"topic\":\"beat.returned\"}"
        const val CERT_REQUIRED = "certificate_needed"
        const val HOLD_MS = 60_000L
        const val FRESH_MS = 3_000L
        const val SILENT_MS = 30_000L
        const val DEAD_MS = 70_000L
        const val WATCH_EVERY_MS = 10_000L
        const val MAX_REFUSAL_BYTES = 64L * 1024

        const val REASON_START = "start"
        const val REASON_NEXT = "the next try"
        const val REASON_RETRY = "Retry now"
        const val REASON_BACK = "the app is back"
        const val REASON_SILENT = "the app is back and the socket was silent"
        const val REASON_NETWORK = "the network changed"
        const val REASON_SCREEN = "the screen came on"
        const val REASON_ROUTE = "connecting"
        const val REASON_NEW_CERT = "with the new device certificate"
        const val REASON_WITHOUT_LOCAL = "trying without Local"
    }
}
