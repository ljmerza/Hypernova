package com.prudnikweb.hypernova.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.fail
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

// ═══ The device ═════════════════════════════════════════════════════════════════════════════════════

/** Words: each string is its key's name, but for the few a test reads with an argument in it. */
class LiveStrings : Strings {
    override fun text(key: Str): String = when (key) {
        Str.deferred_too_old -> "send later needs a newer daemon on %s"
        else -> key.name
    }
    override fun quantityText(key: Plural, quantity: Int): String = key.name
    override val locale: Locale get() = Locale.ROOT
    override fun timePattern(withDay: Boolean): String = if (withDay) "EEE HH:mm" else "HH:mm"
}

class LivePrefs : Prefs {
    val map = ConcurrentHashMap<String, Any>()
    override fun getString(key: String, default: String?): String? = map[key] as? String ?: default
    override fun getInt(key: String, default: Int): Int = map[key] as? Int ?: default
    override fun getLong(key: String, default: Long): Long = map[key] as? Long ?: default
    override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
    override fun contains(key: String): Boolean = map.containsKey(key)
    override val all: Map<String, *> get() = HashMap(map)
    override fun edit(): PrefsEditor = object : PrefsEditor {
        private val changes = ArrayList<(MutableMap<String, Any>) -> Unit>()
        private fun change(f: (MutableMap<String, Any>) -> Unit): PrefsEditor { changes += f; return this }
        override fun putString(key: String, value: String?) = change { m -> if (value == null) m.remove(key) else m[key] = value }
        override fun putInt(key: String, value: Int) = change { m -> m[key] = value }
        override fun putLong(key: String, value: Long) = change { m -> m[key] = value }
        override fun putBoolean(key: String, value: Boolean) = change { m -> m[key] = value }
        override fun remove(key: String) = change { m -> m.remove(key) }
        override fun clear() = change { m -> m.clear() }
        override fun apply() = changes.forEach { it(map) }
    }
}

class LiveStorage : Storage {
    val files = ConcurrentHashMap<String, LivePrefs>()
    /** Every preferences file asked for, in order. */
    val asked = CopyOnWriteArrayList<String>()
    override fun prefs(name: String): Prefs {
        asked += name
        return files.getOrPut(name) { LivePrefs() }
    }
    override val filesDir: File by lazy { Files.createTempDirectory("livehub").toFile().also { it.deleteOnExit() } }
}

class LiveNetwork : NetworkWatcher {
    @Volatile var online = true
    @Volatile var netKind = Carrier.Cellular
    @Volatile var nets: List<Pair<String, Int>> = emptyList()
    @Volatile var linkChanged: (() -> Unit)? = null
    val stopped = AtomicInteger()
    override fun hasNetwork(): Boolean = online
    override fun kind(): Carrier = netKind
    override fun words(): String = "test network ($netKind)"
    // Never the real interfaces: nothing may be swept but what a test names.
    override fun subnets(): List<Pair<String, Int>> = nets
    override fun hotspotGateways(): List<String> = emptyList()
    override fun active(): Any? = netKind
    override fun watchLink(onChange: () -> Unit): Watch {
        linkChanged = onChange
        return Watch { stopped.incrementAndGet() }
    }
    override fun watchRoute(changed: (why: String) -> Unit): Watch? = Watch { stopped.incrementAndGet() }
}

class LiveScreen : ScreenWatcher {
    @Volatile var onScreenOn: (() -> Unit)? = null
    val stopped = AtomicInteger()
    override fun watch(onScreenOn: () -> Unit): Watch {
        this.onScreenOn = onScreenOn
        return Watch { stopped.incrementAndGet() }
    }
}

class LiveAlarm : RetryAlarm {
    val sets = CopyOnWriteArrayList<Long>()
    val cancels = AtomicInteger()
    @Volatile var pending: (() -> Unit)? = null
    override fun set(waitMs: Long, fire: () -> Unit) {
        sets += waitMs
        pending = fire
    }
    override fun cancel() {
        cancels.incrementAndGet()
        pending = null
    }
    /** The alarm goes off (as when something wakes the device). */
    fun ring() {
        val f = pending ?: return
        pending = null
        f()
    }
}

class LiveKeys : DeviceKeys {
    @Volatile private var pair: KeyPair? = null
    override fun ensure(): Pair<PublicKey, PrivateKey> {
        val p = pair ?: KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair().also { pair = it }
        return p.public to p.private
    }
    override fun privateKey(): PrivateKey? = pair?.private
    override fun publicKey(): PublicKey? = pair?.public
    override fun delete() { pair = null }
}

class LiveNotes : NoteNotifier {
    private val known = HashSet<String>()
    val posted = CopyOnWriteArrayList<Triple<String, String, String>>()
    override fun firstTime(ids: List<String>): Boolean = synchronized(known) { known.addAll(ids) }
    override fun post(key: String, title: String, text: String) { posted += Triple(key, title, text) }
}

class LiveNotifier : Alerter {
    override fun mayAlert(): Boolean = true
    override fun permit(a: PermitRecord, s: Chat?, failed: Boolean, server: String?) {}
    override fun permitSettled(id: String) {}
    override fun alert(n: Alert, server: String?) {}
    override fun gotReply(sessionId: String, server: String?) {}
    override fun cancelSilenced() {}
    override fun replyBroke(sessionId: String, title: String, why: String, server: String?) {}
    override fun cancelIdentity(server: String?) {}
    override fun cancelServerUpdate(server: String?) {}
    override fun cancelPermit(id: String) {}
    override fun cancelAllPermits(server: String?) {}
}

/** A whole device under the test's control: network, screen, alarm and the clock the ticks follow. */
class LivePlatform(private val elapsed: () -> Long) : Platform {
    val net = LiveNetwork()
    val screenWatch = LiveScreen()
    val keys = LiveKeys()
    val store = LiveStorage()
    val alarms = CopyOnWriteArrayList<LiveAlarm>()
    val notesByServer = ConcurrentHashMap<String, LiveNotes>()
    val logged = CopyOnWriteArrayList<String>()
    @Volatile var started = 0

    override val strings: Strings = LiveStrings()
    override val storage: Storage get() = store
    override val ticks: Ticks = Ticks { elapsed() }
    override val main: MainThread = MainThread { it() }
    override val log: Log = object : Log {
        override fun d(tag: String, message: String) { logged += message }
        override fun w(tag: String, message: String) { logged += message }
    }
    override val appInfo: AppInfo = object : AppInfo {
        override val versionCode: Int = 100
        override val versionName: String = "1.0.0"
    }
    override val device: DeviceInfo = object : DeviceInfo {
        override val name: String = "Test phone"
        override val model: String = "TP-1"
    }
    override val network: NetworkWatcher get() = net
    override val screen: ScreenWatcher get() = screenWatch
    override val deviceKeys: DeviceKeys get() = keys
    override val background: BackgroundLink = object : BackgroundLink {
        override var running: Boolean = false
        override fun start() { running = true }
        override fun stop() { running = false }
    }
    override fun retryAlarm(): RetryAlarm = LiveAlarm().also { alarms += it }
    override fun notes(server: String?): NoteNotifier = notesByServer.getOrPut(server ?: "") { LiveNotes() }
    override fun notifier(): Alerter = LiveNotifier()
    override fun thumbOf(path: String): Any? = null
    override fun started() { started++ }
}

// ═══ The server ═════════════════════════════════════════════════════════════════════════════════════

/** One request the mock server saw, with its `Protocol` header (protocol 2: every request the app makes carries it). */
data class LiveSeen(val method: String, val path: String, val body: String, val auth: String?, val protocol: String? = null) {
    val route: String get() = path.substringBefore('?')
    val json: JSONObject get() = if (body.isBlank()) JSONObject() else JSONObject(body)
}

/**
 * The paired server, speaking protocol 2, played by [MockWebServer] on 127.0.0.1: `/api/health` (the version
 * check, [health]), `/api/overview`, the `/api/live` upgrade, and whatever a test sets with [reply] (everything
 * else answers `{}`). With [tls] it is the local listener, on https with that certificate.
 */
class LiveServer(tls: HeldCertificate? = null) : Closeable {
    val requests = CopyOnWriteArrayList<LiveSeen>()
    /** Requests from anything but OkHttp (another program on this machine), in arrival order; never in [requests]. */
    val strangers = CopyOnWriteArrayList<LiveSeen>()
    @Volatile var snapshot: JSONObject = LiveJson.snapshot()
    /** What `GET /api/health` answers: protocol 2 under the computer's name, unless a test says otherwise. */
    @Volatile var health: JSONObject = LiveJson.health()
    @Volatile var snapshotStatus = 200
    @Volatile var socketAllowed = true
    private val replies = ConcurrentHashMap<String, (LiveSeen) -> MockResponse>()
    val fromClient = CopyOnWriteArrayList<String>()
    @Volatile var socket: WebSocket? = null
    val opened = AtomicInteger()
    val gone = AtomicInteger()
    private val mock = MockWebServer()

    init {
        if (tls != null) {
            mock.useHttps(HandshakeCertificates.Builder().heldCertificate(tls).build().sslSocketFactory(), false)
            mock.protocols = listOf(Protocol.HTTP_1_1)
        }
        mock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = answer(request)
        }
        mock.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    val port: Int get() = mock.port
    val baseUrl: String = "http://127.0.0.1:${mock.port}"

    private fun answer(r: RecordedRequest): MockResponse {
        val seen = LiveSeen(r.method.orEmpty(), r.path.orEmpty(), r.body.readUtf8(), r.getHeader("Authorization"), r.getHeader("Protocol"))
        // Change 3: only OkHttp's requests (the hub's, Http.plain's, a test's) are counted; any other
        // program on this machine that knocks on the port is set aside, answered 404, and changes nothing.
        if (!r.getHeader("User-Agent").orEmpty().startsWith("okhttp/")) {
            strangers += seen
            return json(404, "{}")
        }
        requests += seen
        replies["${seen.method} ${seen.path}"]?.let { return it(seen) }
        replies["${seen.method} ${seen.route}"]?.let { return it(seen) }
        return when (seen.route) {
            "/api/health" -> json(200, health.toString())
            "/api/overview" -> json(snapshotStatus, if (snapshotStatus == 200) snapshot.toString() else """{"refusal":{"cause":"broken","sentence":"broken"}}""")
            "/api/live" -> if (socketAllowed) MockResponse().withWebSocketUpgrade(listener) else json(503, "{}")
            else -> json(200, "{}")
        }
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            socket = webSocket
            opened.incrementAndGet()
        }
        override fun onMessage(webSocket: WebSocket, text: String) { fromClient += text }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { gone.incrementAndGet() }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { gone.incrementAndGet() }
    }

    fun json(status: Int, body: String): MockResponse =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    /** Answers `METHOD path` (with its query, or any query when given without one) with [status] and [body]. */
    fun reply(method: String, path: String, status: Int = 200, body: String = "{}") {
        replies["$method $path"] = { json(status, body) }
    }

    fun reply(method: String, path: String, answer: (LiveSeen) -> MockResponse) {
        replies["$method $path"] = answer
    }

    fun seen(method: String, route: String): List<LiveSeen> = requests.filter { it.method == method && it.route == route }
    fun count(method: String, route: String): Int = seen(method, route).size

    /** Sends one message down the socket. */
    fun push(text: String) {
        (socket ?: error("no socket open")).send(text)
    }

    override fun close() {
        try { socket?.cancel() } catch (e: Exception) { }
        try { mock.shutdown() } catch (e: Exception) { }
    }
}

// ═══ The server's JSON ══════════════════════════════════════════════════════════════════════════════

/** What the server sends, in protocol 2's names (wire2/mapping.tsv, by context). */
object LiveJson {
    const val NOW = 1_800_000_000_000L

    /** `GET /api/health` (context `GET /api/health answer`): the version check every attempt makes first. */
    fun health(wireVersion: Int = 2, name: String = "studio", offer: JSONObject? = null): JSONObject =
        JSONObject().put("success", true).put("wireVersion", wireVersion).put("handle", name)
            .apply { if (offer != null) put("latestApk", offer) }

    /** An app build the server offers (context `AppOffer`). */
    fun offer(versionCode: Int, versionName: String): JSONObject = JSONObject().put("build", versionCode).put("release", versionName)

    /** A refusal (context `Error`): `{"refusal":{"cause","sentence"}}`. */
    fun refusal(cause: String, sentence: String): String =
        JSONObject().put("refusal", JSONObject().put("cause", cause).put("sentence", sentence)).toString()

    /** A session (context `Session`); [state] is a `Session.state` word. */
    fun session(id: String, title: String, state: String = "resting", at: Long = NOW - 60_000, more: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject()
            .put("ref", id).put("heading", title).put("workFolder", "/home/me/Projects/app").put("workspaceName", "app")
            .put("startedIn", "this_app").put("condition", state).put("backendRef", "anthropic").put("llm", "claude-opus-5-5")
            .put("askMode", "default").put("madeTime", at).put("recentTime", at)
            .put("openPermitRefs", JSONArray()).put("upcoming", JSONArray()).put("waitingCount", 0)
            .apply(more)

    /** A permit (context `Approval`). */
    fun approval(id: String, sessionId: String, summary: String = "npm test", agentId: String? = null, createdAt: Long = NOW): JSONObject =
        JSONObject()
            .put("ref", id).put("chatRef", sessionId).put("madeTime", createdAt).put("category", "call")
            .put("function", "Bash").put("gist", summary).put("toolArgs", JSONObject().put("command", summary))
            .put("canRemember", true)
            .apply { if (agentId != null) put("workerRef", agentId).put("workerCaption", "Reviewer") }

    /** The allowance (contexts `Usage`, `Window`). */
    fun usage(fivePct: Int, weekPct: Int, now: Long = NOW): JSONObject = JSONObject()
        .put("shortWindow", JSONObject().put("percentUsed", fivePct).put("refillTime", now + 3_600_000))
        .put("weeklyWindow", JSONObject().put("percentUsed", weekPct).put("refillTime", now + 86_400_000))
        .put("comesFrom", "from_anthropic").put("seenTime", now)

    /** The overview (context `Snapshot`, its computer `Snapshot.mac`). Parameter names are this kit's, unchanged. */
    fun snapshot(
        sessions: List<JSONObject> = listOf(session("s1", "Fix the parser"), session("s2", "Write the docs", at = NOW - 120_000)),
        approvals: List<JSONObject> = emptyList(),
        account: JSONObject = JSONObject().put("condition", "fine"),
        lan: JSONObject? = null,
        replaced: Map<String, String> = emptyMap(),
        name: String = "studio",
        update: JSONObject? = JSONObject().put("automatic", true).put("present", false).put("condition", "resting"),
        app: JSONObject? = null,
    ): JSONObject = JSONObject()
        .put(
            "computer",
            JSONObject().put("ref", "mac-1").put("handle", name).put("release", "1.2.3").put("claudeRelease", "2.1.0")
                .put("workspacesBase", "/home/me/Projects").put("os", "linux")
                .put("browsing", JSONObject().put("openBeyondWorkspaces", false))
                .apply { if (update != null) put("upgrade", update) }
                .apply { if (app != null) put("latestApk", app) },
        )
        .put("allowance", usage(25, 40))
        .put("chats", JSONArray(sessions))
        .put("permits", JSONArray(approvals))
        .put("workspaces", JSONArray().put(JSONObject().put("location", "/home/me/Projects/app").put("handle", "app").put("chatCount", 2)))
        .put("backends", JSONArray().put(JSONObject().put("ref", "anthropic").put("handle", "Anthropic").put("category", "anthropic").put("shipped", true)))
        .put("identity", account)
        .put("claude", JSONObject().put("present", true).put("release", "2.1.0"))
        .put("codex", JSONObject().put("present", true).put("isOn", false).put("linked", false))
        .put("supersededBy", JSONObject(replaced))
        .apply { if (lan != null) put("localNet", lan) }

    /** A `post.added` live message (context `{t:"event"}`, its post `Event`). */
    fun event(sessionId: String, id: String, text: String, ts: Long = NOW): String =
        JSONObject().put("topic", "post.added").put("chatRef", sessionId)
            .put("post", JSONObject().put("ref", id).put("category", "assistant").put("stamp", ts).put("content", text)).toString()

    /** The heartbeat (`ping` → `beat.sent`) and the app's answer (`pong` → `beat.returned`). */
    const val BEAT = """{"topic":"beat.sent"}"""
    const val BEAT_BACK = """{"topic":"beat.returned"}"""
}

// ═══ The rig: a NetStation, its device, its server and its dispatcher ═══════════════════════════════════

/**
 * A [StandardTestDispatcher] scope advanced by hand ([pump] runs what is due while real time lets the
 * requests and the socket go), a [LivePlatform] and a [LiveServer]; [make] builds the real [NetStation] with
 * every callback recorded here.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveRig(val server: LiveServer = LiveServer()) : Closeable {
    val scheduler = TestCoroutineScheduler()
    val dispatcher = StandardTestDispatcher(scheduler)
    private val job = SupervisorJob()
    val scope = CoroutineScope(dispatcher + job)

    @Volatile var now = LiveJson.NOW
    val clock: () -> Long = { now }
    val platform = LivePlatform { now - LiveJson.NOW + 1_000_000 }

    val approvals = CopyOnWriteArrayList<Pair<PermitRecord, Chat?>>()
    val gone = CopyOnWriteArrayList<String>()
    val notices = CopyOnWriteArrayList<Alert>()
    val replaced = CopyOnWriteArrayList<String>()
    val toasts = CopyOnWriteArrayList<String>()
    val accountFine = AtomicInteger()
    val updateFine = AtomicInteger()

    @Volatile var visible = false
    @Volatile var onScreen = true
    @Volatile var active = true
    @Volatile var heldOpen = true

    private val hubs = ArrayList<NetStation>()

    fun pairing(deviceId: String? = null, base: String = server.baseUrl): Enrolment =
        Enrolment(base, TOKEN, "Studio", "mac-1", deviceId)

    fun make(serverId: String = "srv-1", pairing: Enrolment = pairing()): NetStation = NetStation(
        platform, scope, pairing,
        toast = { toasts += it },
        onApproval = { a, s -> approvals += a to s },
        onApprovalGone = { gone += it },
        isVisible = { visible },
        onNotice = { notices += it },
        onSessionReplaced = { replaced += it },
        onAccountFine = { accountFine.incrementAndGet() },
        onServerUpdateFine = { updateFine.incrementAndGet() },
        heldOpen = { heldOpen },
        serverId = serverId,
        onScreen = { onScreen },
        isActive = { active },
        clock = clock,
    ).also { adopt(it) }

    /** Closes [hub] with the rig. */
    fun adopt(hub: NetStation) { synchronized(hubs) { hubs += hub } }

    /** Starts [hub] and waits for its socket. */
    fun connect(hub: NetStation) {
        hub.start()
        pump("the socket to open") { hub.reach.condition == ReachState.Open && server.opened.get() >= 1 }
    }

    /** Runs what is due on the dispatcher until [until] holds, letting real time pass for the network. */
    fun pump(what: String = "the condition", timeoutMs: Long = 15_000, until: () -> Boolean) {
        val end = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            scheduler.runCurrent()
            if (until()) return
            if (System.nanoTime() > end) fail("timed out waiting for $what")
            Thread.sleep(5)
        }
    }

    /** Runs what is due for [ms] of real time: room for anything that shouldn't happen to happen. */
    fun idle(ms: Long = 400) {
        val end = System.nanoTime() + ms * 1_000_000
        while (System.nanoTime() < end) {
            scheduler.runCurrent()
            Thread.sleep(5)
        }
        scheduler.runCurrent()
    }

    /** Moves both clocks on by [ms] and runs what fell due. */
    fun later(ms: Long) {
        now += ms
        scheduler.advanceTimeBy(ms)
        scheduler.runCurrent()
    }

    /** Runs a suspending call on the hub's scope and waits for its answer. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun <T> call(what: String = "the call", block: suspend () -> T): T {
        val d = scope.async { block() }
        pump(what) { d.isCompleted }
        return d.getCompleted()
    }

    /** Pushes [text] down the socket and pumps until [until]. */
    fun push(text: String, what: String = "the message to land", until: () -> Boolean) {
        server.push(text)
        pump(what, until = until)
    }

    override fun close() {
        synchronized(hubs) { hubs.forEach { runCatching { it.shut() } } }
        runCatching { scheduler.runCurrent() }
        scope.cancel()
        server.close()
    }

    companion object {
        const val TOKEN = "tok-live-123"
    }
}
