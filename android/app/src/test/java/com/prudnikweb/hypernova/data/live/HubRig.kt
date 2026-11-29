package com.prudnikweb.hypernova.data.live

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.PhoneCredentialStore
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.NetStation
import com.prudnikweb.hypernova.data.NetworkWatcher
import com.prudnikweb.hypernova.data.Alert
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.Platform
import com.prudnikweb.hypernova.data.Servers
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.Storage
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.data.PermitRecord
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.data.AndroidNetwork
import com.prudnikweb.hypernova.data.AndroidPlatform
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * The real [NetStation] against a [FakeDaemon], on Robolectric's Android (a Context, preferences,
 * the connectivity and alarm services) and a test dispatcher: the hub's own coroutines run only when
 * the test [pump]s, and its delays (the 30 s retry, the watchdog) wait for [advance]. Requests and
 * the socket are real (OkHttp to MockWebServer on loopback), so [until] waits for them in real time.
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
    val context: Context = RuntimeEnvironment.getApplication().also {
        // A fresh install's words (a Mac's): ComputerWords is process-wide and outlives a test.
        HostWords.reset(it.storage)
    }
    // Android's seams, but for this machine's own interfaces, which aren't the test's: a Docker bridge at .1 looks like a
    // hotspot, and the router then re-checks and sweeps it.
    val platform: Platform = object : Platform by AndroidPlatform(context) {
        override val network: NetworkWatcher = object : NetworkWatcher by AndroidNetwork(context) {
            override fun subnets(): List<Pair<String, Int>> = emptyList()
            override fun hotspotGateways(): List<String> = emptyList()
        }
    }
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
    /** Notices as banners (on screen): [NetStation.notices]. */
    val banners = mutableListOf<Alert>()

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

    val connectivity: ConnectivityManager get() = context.getSystemService(ConnectivityManager::class.java)
    val alarms: AlarmManager get() = context.getSystemService(AlarmManager::class.java)

    /** The phone has a network (with the internet) or none. */
    fun online(on: Boolean) {
        val cm = connectivity
        val net = cm.activeNetwork ?: return
        shadowOf(cm).setNetworkCapabilities(net, if (on) wifi() else null)
    }

    /** A validated Wi-Fi network's capabilities. */
    fun wifi(): NetworkCapabilities = ShadowNetworkCapabilities.newInstance().also {
        val s = shadowOf(it)
        s.addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        s.addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        s.addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** Runs what is due now: the hub's coroutines and the main looper (broadcasts, ConnLog). */
    fun pump() {
        dispatcher.scheduler.runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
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

    /** Lets [ms] pass on every clock the hub reads: its delays, SystemClock and its wall clock ([now]). */
    fun advance(ms: Long) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
        dispatcher.scheduler.advanceTimeBy(ms)
        pump()
    }

    /** Starts the hub and waits for the socket to open. */
    fun connect(): HubRig {
        val before = daemon.opened.get()
        hub.start()
        until("the socket") { hub.reach.condition == ReachState.Connected && daemon.opened.get() > before }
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
    fun retryAlarm() = shadowOf(alarms).scheduledAlarms.firstOrNull { it.onAlarmListener != null }

    /** The default network became another kind (a VPN came up on it). */
    fun networkChanged() {
        val cm = connectivity
        val net = cm.activeNetwork!!
        val vpn = wifi().also { shadowOf(it).addTransportType(NetworkCapabilities.TRANSPORT_VPN) }
        for (cb in shadowOf(cm).networkCallbacks.toList()) cb.onCapabilitiesChanged(net, vpn)
    }

    /** The screen came on. */
    fun screenOn() {
        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
    }

    /** Lets [ms] pass on the clock that counts while the phone sleeps, and no other: it slept. */
    fun slept(ms: Long) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
    }

    /** That alarm goes off, as it does when the phone slept through the delay. */
    fun fireRetryAlarm() {
        shadowOf(alarms).fireAlarm(retryAlarm()!!)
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

/** The platform this classpath's tests run on: here, Robolectric's Android. */
fun rigPlatform(): Platform = AndroidPlatform(RuntimeEnvironment.getApplication())

/** What the tests in shared/src/hubTest run under: here, Robolectric's Android. */
class RigRunner(c: Class<*>) : RobolectricTestRunner(c)
