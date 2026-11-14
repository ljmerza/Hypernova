package com.prudnikweb.hypernova.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import java.io.File
import java.net.InetAddress
import java.security.PrivateKey
import java.security.PublicKey
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Words: each id's name, with its arguments in brackets when it has any. */
class CallsStrings : Strings {
    override fun text(key: Str): String = key.name
    override fun quantityText(key: Plural, quantity: Int): String = key.name
    override val locale: Locale get() = Locale.ROOT
    override fun timePattern(withDay: Boolean): String = "HH:mm"
    override fun getString(key: Str, vararg args: Any?): String =
        if (args.isEmpty()) key.name else key.name + args.joinToString(",", "(", ")")
}

class CallsPrefs : Prefs {
    private val values = HashMap<String, Any?>()
    override fun getString(key: String, default: String?): String? = values[key] as? String ?: default
    override fun getInt(key: String, default: Int): Int = values[key] as? Int ?: default
    override fun getLong(key: String, default: Long): Long = values[key] as? Long ?: default
    override fun getBoolean(key: String, default: Boolean): Boolean = values[key] as? Boolean ?: default
    override fun contains(key: String): Boolean = key in values
    override val all: Map<String, *> get() = values
    override fun edit(): PrefsEditor = object : PrefsEditor {
        override fun putString(key: String, value: String?) = apply { values[key] = value }
        override fun putInt(key: String, value: Int) = apply { values[key] = value }
        override fun putLong(key: String, value: Long) = apply { values[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { values[key] = value }
        override fun remove(key: String) = apply { values.remove(key) }
        override fun clear() = apply { values.clear() }
        override fun apply() {}
    }
}

/** A platform with every member the host declares, doing nothing much. */
class CallsPlatform : Platform {
    private val prefs = HashMap<String, CallsPrefs>()
    override val strings: Strings = CallsStrings()
    override val storage: Storage = object : Storage {
        override fun prefs(name: String): Prefs = prefs.getOrPut(name) { CallsPrefs() }
        override val filesDir: File get() = File("build/calls-files")
    }
    override val ticks: Ticks = Ticks { System.nanoTime() / 1_000_000 }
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
        override val name: String = "Phone"
        override val model: String = "Test"
    }
    override val network: NetworkWatcher = object : NetworkWatcher {
        override fun hasNetwork(): Boolean = true
        override fun kind(): NetKind = NetKind.Wifi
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
        override fun firstTime(ids: List<String>): Boolean = true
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
    override fun thumbOf(path: String): Any? = null
    override fun started() {}
}

class CallsEvents : StateEvents {
    override fun approval(a: WApproval, s: Session?) {}
    override fun approvalGone(id: String) {}
    override fun notice(n: Notice) {}
    override fun sessionReplaced(old: String) {}
    override fun accountFine() {}
    override fun serverUpdateFine() {}
    override fun published() {}
    override fun sessionUpdated(old: WSession, new: WSession) {}
}

/** What the tests feed the state and answer with. */
object CallsData {
    const val NOW = 1_800_000_000_000L
    const val REFUSED = "Server said no"

    /** A session as the server sends it; [extra] (`,"key":value…`) adds or replaces fields. */
    fun session(id: String, title: String = "Applied", extra: String = ""): String {
        val o = JSONObject("""{"id":"$id","title":"$title","cwd":"/p/app","state":"idle","permissionMode":"default"}""")
        val more = JSONObject("{" + extra.removePrefix(",") + "}")
        for (k in more.keys()) o.put(k, more.get(k))
        return o.toString()
    }

    fun snapshot(): JSONObject = JSONObject(
        """
        {
          "mac": {"id": "mac-id", "name": "Studio", "update": {"auto": true, "available": false, "state": "idle"}, "debug": {"on": false}},
          "sessions": [
            ${session("s1", "One", ""","model":"m-old","stoppedForAway":true,"term":{"id":"t1","mac":1,"phone":0}""")},
            ${session("s2", "Two", ""","model":"m-two"""")}
          ],
          "approvals": [
            {"id": "a1", "sessionId": "s1", "kind": "tool", "toolName": "Bash", "summary": "ls", "createdAt": $NOW},
            {"id": "a2", "sessionId": "s1", "kind": "tool", "toolName": "Bash", "summary": "pwd", "createdAt": $NOW},
            {"id": "a3", "sessionId": "s1", "kind": "tool", "toolName": "Bash", "summary": "env", "createdAt": $NOW}
          ],
          "providers": [
            {"id": "anthropic", "name": "Anthropic", "kind": "anthropic", "builtIn": true},
            {"id": "p1", "name": "Proxy", "kind": "custom", "models": {"default": "x"}}
          ],
          "account": {"state": "ok"}
        }
        """.trimIndent(),
    )
}

/** A server on loopback, a real state fed a snapshot, real failures, and the calls under test with what they told. */
class CallsRig(scope: CoroutineScope) {
    val server = MockWebServer().apply { start(InetAddress.getByName("127.0.0.1"), 0) }
    val base = "http://127.0.0.1:${server.port}"
    val api = Api(base, "token", NetRoute(base, RouteKind.Remote, Net.client))
    val platform = CallsPlatform()
    val state = HubState(
        platform, scope, Pairing(base, "token", "Studio", "mac-id", "dev"), "srv",
        OfflineQueue(object : QueueStore {
            override fun read(): String? = null
            override fun write(json: String) {}
        }),
        { CallsData.NOW }, { false }, { true }, CallsEvents(),
    )
    var unpaired = 0
    val failures = HubFailures(platform, { state.words }, { unpaired++ })
    val toasts = ArrayList<String>()
    val menus = ArrayList<String>()
    val sends = ArrayList<Pair<String, String>>()
    var sendResult: Result<String> = Result.success("sent")
    val calls = HubCalls(
        platform, scope, api, state, failures,
        toast = { toasts += it },
        computerName = { "Studio" },
        menuAnswered = { menus += it },
        send = { sid, text -> sends += sid to text; sendResult },
    )

    init {
        state.snapshot(Wire.snapshot(CallsData.snapshot()))
    }

    fun answer(body: String = "{}", code: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body))
    }

    /** A refusal: [code] the status, with the server's code and message when given. */
    fun refuse(status: Int = 400, code: String? = "nope", message: String? = CallsData.REFUSED, extra: JSONObject.() -> Unit = {}) {
        val err = JSONObject()
        if (code != null) err.put("code", code)
        if (message != null) err.put("message", message)
        err.extra()
        answer(JSONObject().put("error", err).toString(), status)
    }

    fun take(): RecordedRequest = server.takeRequest(5, TimeUnit.SECONDS) ?: throw AssertionError("no request arrived")

    /** Stops the server: every request after this one finds nothing listening (refused). */
    fun goAway() = server.shutdown()

    fun close() {
        runCatching { server.shutdown() }
    }
}

fun callsTest(block: suspend TestScope.(CallsRig) -> Unit) = runTest {
    val rig = CallsRig(backgroundScope)
    try {
        block(rig)
    } finally {
        rig.close()
    }
}

fun callsBody(req: RecordedRequest): JSONObject = JSONObject(req.body.readUtf8())

fun callsAssertBody(expected: String, req: RecordedRequest, what: String = "") {
    val text = req.body.readUtf8()
    val got = JSONObject(text)
    assertTrue("$what body: expected $expected, got $text", callsSameJson(JSONObject(expected), got))
}

/**
 * Whether two JSON values are alike: objects with the same keys and alike values, arrays of the same
 * length with alike elements, numbers of the same value, anything else equal. Uses only what Android's
 * own `org.json` has (`keys()`, `length()`, `isNull`, `opt`), never `similar`.
 */
fun callsSameJson(a: Any?, b: Any?): Boolean = when {
    a is JSONObject && b is JSONObject -> {
        val ka = HashSet<String>().also { s -> a.keys().forEach { s.add(it) } }
        val kb = HashSet<String>().also { s -> b.keys().forEach { s.add(it) } }
        ka == kb && ka.all { k ->
            if (a.isNull(k) || b.isNull(k)) a.isNull(k) && b.isNull(k) else callsSameJson(a.opt(k), b.opt(k))
        }
    }
    a is JSONArray && b is JSONArray -> a.length() == b.length() && (0 until a.length()).all { i ->
        if (a.isNull(i) || b.isNull(i)) a.isNull(i) && b.isNull(i) else callsSameJson(a.opt(i), b.opt(i))
    }
    a is Number && b is Number -> java.math.BigDecimal(a.toString()).compareTo(java.math.BigDecimal(b.toString())) == 0
    else -> a == b
}

fun callsAssertRequest(req: RecordedRequest, method: String, path: String, body: String? = null) {
    assertEquals(method, req.method)
    assertEquals(path, req.path)
    if (body != null) callsAssertBody(body, req)
}

fun <T> callsFailure(r: Result<T>): Throwable = r.exceptionOrNull() ?: throw AssertionError("expected a failure, got ${r.getOrNull()}")

/** Runs the test dispatcher while waiting (in real time) for [cond]. */
@OptIn(ExperimentalCoroutinesApi::class)
fun TestScope.callsWaitFor(cond: () -> Boolean) {
    val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
    while (true) {
        runCurrent()
        if (cond()) return
        if (System.nanoTime() > end) fail("timed out waiting")
        Thread.sleep(5)
    }
}
