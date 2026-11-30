package com.prudnikweb.hypernova.data.live

import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.PhoneCredentialStore
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.NetStation
import com.prudnikweb.hypernova.data.Alert
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.Platform
import com.prudnikweb.hypernova.data.Servers
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.Storage
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.data.PermitRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import org.junit.Assert.fail

/**
 * The real [NetStation] against a [FakeDaemon], on a device off Android ([TestDevice]) and a test
 * dispatcher: the hub's own coroutines run only when the test [pump]s, and its delays (the 30 s
 * retry, the watchdog) wait for [advance]. Requests and the socket are real (OkHttp to MockWebServer
 * on loopback), so [until] waits for them in real time. The tests in shared/src/hubTest run on this
 * one here, and on Robolectric's Android with the app's own in app/src/test: the same calls.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HubRig(
    val daemon: FakeDaemon,
    val serverId: String = Servers.LEGACY_ID,
    token: String = "tok-${daemon.name}",
    val deviceId: String? = "dev-1",
    /** Shared by several rigs (several computers), so pumping one runs them all. */
    val dispatcher: TestDispatcher = StandardTestDispatcher(),
    /** Paired as the pairing link names a [FakeDaemon.lan] listener: its fingerprint, 127.0.0.1 and its port. */
    viaLan: Boolean = daemon.lan,
    /** The base URL is that listener, as a pairing link's `u` has been since 2026-10-30 (else the fake's plain-HTTP address, the emulator's kind). */
    baseIsListener: Boolean = viaLan,
) : AutoCloseable {
    val platform: Platform = FakePlatform()
    val res: Strings get() = platform.strings
    val storage: Storage get() = platform.storage
    val scope = CoroutineScope(SupervisorJob() + dispatcher)
    val pairing = Enrolment(address = if (baseIsListener) "https://127.0.0.1:${daemon.lanPort}" else daemon.base, secret = token, computerName = daemon.name, computerId = "m-${daemon.name}", phoneId = deviceId).let {
        if (viaLan) it.copy(certHash = daemon.fingerprint, localnetAddresses = listOf("127.0.0.1"), localnetPort = daemon.lanPort) else it
    }
    private val startedAt = System.currentTimeMillis()
    /** The hub's wall clock: real time at the start, then moving with [advance] only. */
    val now: Long get() = startedAt + dispatcher.scheduler.currentTime

    /** The app on screen and showing this computer. */
    @Volatile var visible = true
    /** The background service holds the link open. */
    @Volatile var heldOpen = true

    val toasts = mutableListOf<String>()
    /** Approvals the hub asked to notify (off screen). */
    val notified = mutableListOf<Pair<PermitRecord, Chat?>>()
    /** Approvals whose notification can go. */
    /** Sessions a rewind replaced, as Core takes their notifications away. */
    val replaced = mutableListOf<String>()
    val gone = mutableListOf<String>()
    /** Notices as system notifications (off screen). */
    val notices = mutableListOf<Alert>()
    /** Notices as banners (on screen): [NetStation.alerts]. */
    val banners = mutableListOf<Alert>()

    init {
        // A fresh install's words (a Mac's): ComputerWords is process-wide and outlives a test.
        HostWords.reset(storage)
    }

    val hub = NetStation(
        platform, scope, pairing,
        toast = { toasts += it },
        onApproval = { a, s -> notified += a to s },
        onApprovalGone = { gone += it },
        onSessionReplaced = { replaced += it },
        isVisible = { visible },
        onNotice = { notices += it },
        heldOpen = { heldOpen },
        serverId = serverId,
        onScreen = { visible },
        clock = { now },
    )

    init {
        online(true)
        scope.launch { hub.alerts.collect { banners += it } }
        pump()
    }

    /** The phone has a network (with the internet) or none. */
    fun online(on: Boolean) {
        TestDevice.network.online = on
    }

    /** The default network became another kind. */
    fun networkChanged() = TestDevice.network.changed()

    /** The screen came on. */
    fun screenOn() = TestDevice.screen.on()

    /** Runs what is due now: the hub's coroutines. */
    fun pump() {
        dispatcher.scheduler.runCurrent()
    }

    /** Waits (in real time: requests and the socket are real) until [cond] holds, pumping meanwhile. */
    fun until(what: String, timeoutMs: Long = 8_000, cond: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            pump()
            if (cond()) return
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what (link ${hub.reach}; ${linkStory()})")
            Thread.sleep(3)
        }
    }

    /** Lets [ms] pass on the clock that counts while the phone sleeps, and no other: it slept. */
    fun slept(ms: Long) {
        TestDevice.elapsed += ms
    }

    /** Lets [ms] pass on every clock the hub reads: its delays, the device's and its wall clock ([now]). */
    fun advance(ms: Long) {
        slept(ms)
        dispatcher.scheduler.advanceTimeBy(ms)
        pump()
    }

    /** Starts the hub and waits for the socket to open. */
    fun connect(): HubRig {
        val before = daemon.opened.get()
        hub.start()
        until("the socket") { hub.reach.condition == ReachState.Open && daemon.opened.get() > before }
        return this
    }

    /** Pushes [msg] and waits until [cond] holds. */
    fun push(msg: org.json.JSONObject, what: String = msg.optString("topic"), cond: () -> Boolean) {
        daemon.push(msg)
        until(what, cond = cond)
    }

    /**
     * Waits until the hub has handled everything pushed so far: a ping goes after it, and the hub
     * handles messages in order, so its pong says the rest are done.
     */
    fun sync() {
        val pongs = daemon.received.count { it.contains("\"beat.returned\"") }
        daemon.push(org.json.JSONObject().put("topic", "beat.sent"))
        until("the pong") { daemon.received.count { it.contains("\"beat.returned\"") } > pongs }
    }

    /** Runs a suspending call of the hub's to its end, pumping while its request is out. */
    fun <T> call(what: String = "the call", block: suspend CoroutineScope.() -> T): T {
        val d: Deferred<T> = scope.async(block = block)
        until(what) { d.isCompleted }
        @Suppress("OPT_IN_USAGE")
        return d.getCompleted()
    }

    /** The scheduled retry's alarm, if one is set. */
    fun retryAlarm(): Any? = TestDevice.alarms.firstOrNull { it.pending != null }

    /** That alarm goes off, as it does when the phone slept through the delay. */
    fun fireRetryAlarm() {
        TestDevice.alarms.firstOrNull { it.pending != null }?.pending?.invoke()
    }

    /** This computer's device certificate, as the app keeps it. */
    fun certs(): PhoneCredentialStore = PhoneCredentialStore(storage, platform.deviceKeys, serverId)

    override fun close() {
        runCatching { hub.shut() }
        pump()
        scope.cancel()
        daemon.close()
    }
}

/** The platform this classpath's tests run on: here, a device off Android ([TestDevice]). */
fun rigPlatform(): Platform = FakePlatform()
