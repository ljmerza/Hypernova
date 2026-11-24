package com.prudnikweb.hypernova.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.fail
import java.io.File
import java.net.InetAddress
import java.security.PrivateKey
import java.security.PublicKey
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Words that are their id's name. */
class ChatStrings : Strings {
    override fun text(key: Str): String = key.name
    override fun quantityText(key: Plural, quantity: Int): String = key.name
    override val locale: Locale get() = Locale.ROOT
    override fun timePattern(withDay: Boolean): String = "HH:mm"
}

class ChatPrefs : Prefs {
    private val map = HashMap<String, Any?>()
    override fun getString(key: String, default: String?): String? = map[key] as? String ?: default
    override fun getInt(key: String, default: Int): Int = map[key] as? Int ?: default
    override fun getLong(key: String, default: Long): Long = map[key] as? Long ?: default
    override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
    override fun contains(key: String): Boolean = key in map
    override val all: Map<String, *> get() = map
    override fun edit(): PrefsEditor = object : PrefsEditor {
        override fun putString(key: String, value: String?) = apply { map[key] = value }
        override fun putInt(key: String, value: Int) = apply { map[key] = value }
        override fun putLong(key: String, value: Long) = apply { map[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { map[key] = value }
        override fun remove(key: String) = apply { map.remove(key) }
        override fun clear() = apply { map.clear() }
        override fun apply() {}
    }
}

/** A platform with every member the host declares; only words and thumbnails matter here. */
class ChatPlatform : Platform {
    val thumbsAsked = ArrayList<String>()
    private val prefs = HashMap<String, ChatPrefs>()
    override val strings: Strings = ChatStrings()
    override val storage: Storage = object : Storage {
        override fun prefs(name: String): Prefs = prefs.getOrPut(name) { ChatPrefs() }
        override val filesDir: File get() = File("build/chat-test-files")
    }
    override val ticks: Ticks = Ticks { 0L }
    override val main: MainThread = MainThread { it() }
    override val log: Log = object : Log {
        override fun d(tag: String, message: String) {}
        override fun w(tag: String, message: String) {}
    }
    override val appInfo: AppInfo = object : AppInfo {
        override val versionCode: Int = 1
        override val versionName: String = "1"
    }
    override val device: DeviceInfo = object : DeviceInfo {
        override val name: String = "test"
        override val model: String = "test"
    }
    override val network: NetworkWatcher = object : NetworkWatcher {
        override fun hasNetwork(): Boolean = true
        override fun kind(): NetKind = NetKind.values().first()
        override fun words(): String = "test network"
        override fun subnets(): List<Pair<String, Int>> = emptyList()
        override fun hotspotGateways(): List<String> = emptyList()
        override fun active(): Any? = null
        override fun watchLink(onChange: () -> Unit): Watch = Watch {}
        override fun watchRoute(changed: (why: String) -> Unit): Watch? = null
    }
    override val screen: ScreenWatcher = ScreenWatcher { Watch {} }
    override val deviceKeys: DeviceKeys = object : DeviceKeys {
        override fun ensure(): Pair<PublicKey, PrivateKey> = throw UnsupportedOperationException()
        override fun privateKey(): PrivateKey? = null
        override fun delete() {}
    }
    override val background: BackgroundLink = object : BackgroundLink {
        override val running: Boolean = false
        override fun start() {}
        override fun stop() {}
    }
    override fun retryAlarm(): RetryAlarm = object : RetryAlarm {
        override fun set(waitMs: Long, fire: () -> Unit) {}
        override fun cancel() {}
    }
    override fun notes(server: String?): NoteNotifier = object : NoteNotifier {
        override fun firstTime(ids: List<String>): Boolean = false
        override fun post(key: String, title: String, text: String) {}
    }
    override fun notifier(): Notifier = object : Notifier {
        override fun canPost(): Boolean = false
        override fun approval(a: WApproval, s: Session?, failed: Boolean, server: String?) {}
        override fun answered(id: String) {}
        override fun notice(n: Notice, server: String?) {}
        override fun replied(sessionId: String, server: String?) {}
        override fun cancelSilenced() {}
        override fun replyFailed(sessionId: String, title: String, why: String, server: String?) {}
        override fun cancelAccount(server: String?) {}
        override fun cancelServerUpdate(server: String?) {}
        override fun cancelApproval(id: String) {}
        override fun cancelAllApprovals(server: String?) {}
    }
    override fun thumbOf(path: String): Any? {
        thumbsAsked += path
        return "thumb:$path"
    }
    override fun started() {}
}

class ChatStore : QueueStore {
    var json: String? = null
    override fun read(): String? = json
    override fun write(json: String) { this.json = json }
}

/** One canned answer for requests of [method] to exactly [path] (the query left out). */
class ChatRoute(val method: String, val path: String, val response: () -> MockResponse, val sticky: Boolean)

const val ChatT0 = 1_800_000_000_000L

/**
 * A real [HubState] and a [HubChat] over a MockWebServer on 127.0.0.1, on a test dispatcher whose clock is
 * advanced by hand (requests run in real time: [pump] waits for them).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatRig : AutoCloseable {
    val server = MockWebServer()
    val routes = CopyOnWriteArrayList<ChatRoute>()
    val requests = CopyOnWriteArrayList<RecordedRequest>()

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val path = request.path.orEmpty().substringBefore('?')
                synchronized(routes) {
                    val r = routes.firstOrNull { it.method == request.method && it.path == path }
                    if (r != null) {
                        if (!r.sticky) routes.remove(r)
                        return r.response()
                    }
                }
                return MockResponse().setResponseCode(404).setBody("""{"refusal":{"cause":"nothing_there","sentence":"no route"}}""")
            }
        }
        server.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    val base = "http://127.0.0.1:${server.port}"
    val scope = TestScope(StandardTestDispatcher())
    var now = ChatT0
    var link = LinkState.Connected
    val toasts = ArrayList<String>()
    var unpaired = 0
    val starts = ArrayList<NewSessionRequest>()
    var startResult: Result<String> = Result.success("new-session")
    val platform = ChatPlatform()
    val store = ChatStore()
    val offline = OfflineQueue(store) { now }
    lateinit var chat: HubChat
    val state = HubState(
        platform, scope, Pairing(base, "tok", "Mac", null, null), "0", offline, { now }, { true }, { false },
        object : StateEvents {
            override fun approval(a: WApproval, s: Session?) {}
            override fun approvalGone(id: String) {}
            override fun notice(n: Notice) {}
            override fun sessionReplaced(old: String) {}
            override fun accountFine() {}
            override fun serverUpdateFine() {}
            override fun published() = chat.published()
            override fun sessionUpdated(old: WSession, new: WSession) = chat.sessionUpdated(old, new)
        },
    )
    val failures = HubFailures(platform, { state.words }, { unpaired++ })

    init {
        chat = HubChat(platform, scope, Api(base, "tok"), state, failures, offline, { now }, { toasts += it }, { link }, { r ->
            starts += r
            startResult
        })
    }

    // ── The server ──

    fun respond(method: String, path: String, body: JSONObject, code: Int = 200, sticky: Boolean = false) {
        routes += ChatRoute(method, path, { MockResponse().setResponseCode(code).setBody(body.toString()) }, sticky)
    }

    fun refuse(method: String, path: String, code: Int, errorCode: String?, message: String? = null, extra: JSONObject.() -> Unit = {}) {
        val err = JSONObject()
        if (errorCode != null) err.put("cause", errorCode)
        if (message != null) err.put("sentence", message)
        err.extra()
        respond(method, path, JSONObject().put("refusal", err), code)
    }

    /** Nothing answers: the connection drops before any reply (every time, retries included, until [undrop]). */
    fun drop(method: String, path: String) {
        routes.add(0, ChatRoute(method, path, { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }, true))
    }

    fun undrop(method: String, path: String) {
        routes.removeIf { it.method == method && it.path == path && it.sticky }
    }

    /** An answer held back until the returned latch is released. */
    fun gate(method: String, path: String, body: JSONObject, code: Int = 200): CountDownLatch {
        val latch = CountDownLatch(1)
        routes += ChatRoute(method, path, {
            latch.await(10, TimeUnit.SECONDS)
            MockResponse().setResponseCode(code).setBody(body.toString())
        }, false)
        return latch
    }

    fun history(sessionId: String, events: List<JSONObject>, sticky: Boolean = false) =
        respond("GET", "/api/chats/$sessionId/posts", JSONObject().put("posts", JSONArray(events)), sticky = sticky)

    fun noBoard(sessionId: String) = respond("GET", "/api/chats/$sessionId/workers", JSONObject(), sticky = true)

    fun answerPrompt(sessionId: String, body: JSONObject = JSONObject()) = respond("POST", "/api/chats/$sessionId/say", body)

    fun requestsTo(method: String, path: String): List<RecordedRequest> =
        requests.filter { it.method == method && it.path.orEmpty().substringBefore('?') == path }

    fun bodyOf(r: RecordedRequest): JSONObject = JSONObject(r.body.clone().readUtf8())

    // ── Time ──

    /** Runs what's due until [done] (requests take real time). */
    fun pump(done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        while (true) {
            scope.runCurrent()
            if (done()) return
            if (System.nanoTime() > end) fail("timed out waiting")
            Thread.sleep(3)
        }
    }

    /** Runs what's due for a short real while (to let anything in flight finish). */
    fun drain(ms: Long = 150) {
        val end = System.nanoTime() + ms * 1_000_000
        while (System.nanoTime() < end) {
            scope.runCurrent()
            Thread.sleep(3)
        }
        scope.runCurrent()
    }

    fun <T> call(block: suspend () -> T): T {
        val d = scope.async { block() }
        pump { d.isCompleted }
        @Suppress("OPT_IN_USAGE")
        return d.getCompleted()
    }

    fun advance(ms: Long) {
        now += ms
        scope.advanceTimeBy(ms)
        scope.runCurrent()
    }

    // ── The state ──

    fun snapshot(vararg sessions: JSONObject) {
        state.snapshot(Snapshot(MacInfo("mac", "Mac", null, null, null), null, sessions.map { Wire.session(it) }, emptyList(), emptyList(), emptyList()))
        chat.snapshotApplied()
    }

    fun session(s: JSONObject) = state.message(HubMessage.SessionChanged(Wire.session(s)))

    fun live(sessionId: String, e: JSONObject) = chat.event(sessionId, Wire.event(e))

    /** Opens [id] with [events] as its history, and waits for the load. */
    fun openWith(id: String, events: List<JSONObject>) {
        history(id, events)
        noBoard(id)
        chat.opened(id)
        pump { !chat.loadingTranscript(id) }
    }

    override fun close() {
        server.shutdown()
    }
}

// ── JSON builders ──

fun ChatSession(id: String, state: String = "resting", at: Long = ChatT0, more: JSONObject.() -> Unit = {}): JSONObject =
    JSONObject().put("ref", id).put("heading", "Session $id").put("workFolder", "/p/$id").put("condition", state)
        .put("recentTime", at).put("askMode", "acceptEdits").put("startedIn", "this_app").apply(more)

fun ChatTerm(o: JSONObject): JSONObject = o.put("tty", JSONObject().put("ref", "term-1").put("computerCols", 1).put("handsetCols", 0))

fun ChatMenu(o: JSONObject): JSONObject = o.put(
    "dialog",
    JSONObject().put("ref", "menu-1").put("heading", "Pick").put(
        "alternatives",
        JSONArray().put(JSONObject().put("caption", "One")).put(JSONObject().put("caption", "Two")),
    ),
)

fun ChatQueued(id: String, text: String, clientId: String? = null, at: Long = ChatT0, files: List<String> = emptyList()): JSONObject =
    JSONObject().put("ref", id).put("content", text).put("moment", at).apply {
        if (clientId != null) put("sendRef", clientId)
        if (files.isNotEmpty()) put("documents", JSONArray(files.map { JSONObject().put("location", it).put("handle", it.substringAfterLast('/')) }))
    }

fun ChatUser(id: String, ts: Long, text: String, clientId: String? = null, files: List<String> = emptyList()): JSONObject =
    JSONObject().put("ref", id).put("category", "user").put("stamp", ts).put("content", text).apply {
        if (clientId != null) put("sendRef", clientId)
        if (files.isNotEmpty()) put("documents", JSONArray(files.map { JSONObject().put("location", it).put("handle", it.substringAfterLast('/')) }))
    }

fun ChatSaid(id: String, ts: Long, text: String = "reply $id"): JSONObject =
    JSONObject().put("ref", id).put("category", "assistant").put("stamp", ts).put("content", text)

fun ChatNotice(id: String, ts: Long, text: String, tone: String = "plain", more: JSONObject.() -> Unit = {}): JSONObject =
    JSONObject().put("ref", id).put("category", "heads_up").put("stamp", ts).put("content", text).put("mood", tone).apply(more)

fun ChatUnsent(id: String, ts: Long, returned: Boolean, vararg prompts: Pair<String, String?>): JSONObject =
    ChatNotice(id, ts, "unsent") {
        put(
            "notDelivered",
            JSONObject().put("cause", if (returned) "handed_back" else "discarded").put(
                "drafts",
                JSONArray(prompts.map { (t, c) -> JSONObject().put("content", t).apply { if (c != null) put("sendRef", c) } }),
            ),
        )
    }

fun ChatEvents(vararg ids: String): List<JSONObject> = ids.mapIndexed { i, id -> ChatSaid(id, ChatT0 + i * 1000L) }

fun ChatIds(list: List<WEvent>): List<String> = list.map { it.id }
