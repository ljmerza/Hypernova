package com.prudnikweb.hypernova.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.PrivateKey
import java.security.PublicKey
import java.util.Locale

/** Words that are the id's name, with any arguments in brackets. */
class StateStrings : Strings {
    override fun text(key: Str): String = key.name.replace("mac", "Mac").replace('_', '-')
    override fun quantityText(key: Plural, quantity: Int): String = "${key.name.replace('_', '-')}=$quantity"
    override val locale: Locale get() = Locale.ROOT
    override fun timePattern(withDay: Boolean): String = "HH:mm"
    override fun getString(key: Str, vararg args: Any?): String = "${text(key)}(${args.joinToString(",")})"
    override fun getQuantityString(key: Plural, quantity: Int, vararg args: Any?): String = "${quantityText(key, quantity)}(${args.joinToString(",")})"
}

class StatePrefs : Prefs {
    val values = HashMap<String, Any?>()
    override fun getString(key: String, default: String?): String? = values[key] as? String ?: default
    override fun getInt(key: String, default: Int): Int = values[key] as? Int ?: default
    override fun getLong(key: String, default: Long): Long = values[key] as? Long ?: default
    override fun getBoolean(key: String, default: Boolean): Boolean = values[key] as? Boolean ?: default
    override fun contains(key: String): Boolean = key in values
    override val all: Map<String, *> get() = values.toMap()
    override fun edit(): PrefsEditor = object : PrefsEditor {
        val changes = ArrayList<() -> Unit>()
        override fun putString(key: String, value: String?) = apply { changes += { values[key] = value } }
        override fun putInt(key: String, value: Int) = apply { changes += { values[key] = value } }
        override fun putLong(key: String, value: Long) = apply { changes += { values[key] = value } }
        override fun putBoolean(key: String, value: Boolean) = apply { changes += { values[key] = value } }
        override fun remove(key: String) = apply { changes += { values.remove(key) } }
        override fun clear() = apply { changes += { values.clear() } }
        override fun apply() { changes.forEach { it() } }
    }
}

class StateStorage : Storage {
    private val files = HashMap<String, StatePrefs>()
    override fun prefs(name: String): StatePrefs = files.getOrPut(name) { StatePrefs() }

    /** An independent copy: a host function that remembers what it said can work out an expected value on it without using this one up. */
    fun copy(): StateStorage = StateStorage().also { c -> files.forEach { (name, p) -> c.prefs(name).values.putAll(p.values) } }
    override val filesDir: File get() = File("build/tmp/state-test")
}

class StateNotes : NoteNotifier {
    private val known = HashSet<String>()
    val posted = ArrayList<Triple<String, String, String>>()
    override fun firstTime(ids: List<String>): Boolean = known.addAll(ids)
    override fun post(key: String, title: String, text: String) { posted += Triple(key, title, text) }
}

class StatePlatform(override val storage: StateStorage = StateStorage(), versionCode: Int = 100) : Platform {
    val noteNotifier = StateNotes()
    override val strings: Strings = StateStrings()
    override val ticks: Ticks = Ticks { 0L }
    override val main: MainThread = MainThread { it() }
    override val log: Log = object : Log {
        override fun d(tag: String, message: String) {}
        override fun w(tag: String, message: String) {}
    }
    override val appInfo: AppInfo = object : AppInfo {
        override val versionCode: Int = versionCode
        override val versionName: String = "1.0"
    }
    override val device: DeviceInfo = object : DeviceInfo {
        override val name: String = "phone"
        override val model: String = "test"
    }
    override val network: NetworkWatcher = object : NetworkWatcher {
        override fun hasNetwork(): Boolean = false
        override fun kind(): NetKind = NetKind.None
        override fun words(): String = "none"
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
    /** The servers whose notifier was asked for, in order. */
    val notesAskedFor = ArrayList<String?>()
    override fun notes(server: String?): NoteNotifier = noteNotifier.also { notesAskedFor += server }
    override fun notifier(): Notifier = throw UnsupportedOperationException("the hub's state doesn't notify directly")
    override fun thumbOf(path: String): Any? = null
    override fun started() {}
}

/** Records everything [StateEvents] hears, in order. */
class StateRecorder : StateEvents {
    val log = ArrayList<String>()
    val approvals = ArrayList<Pair<WApproval, Session?>>()
    val notices = ArrayList<Notice>()
    val gone = ArrayList<String>()
    val replaced = ArrayList<String>()
    val updated = ArrayList<Pair<WSession, WSession>>()
    var published = 0
    var accountFine = 0
    var serverUpdateFine = 0

    override fun approval(a: WApproval, s: Session?) { approvals += a to s; log += "approval:${a.id}" }
    override fun approvalGone(id: String) { gone += id; log += "gone:$id" }
    override fun notice(n: Notice) { notices += n; log += "notice:${n.id}" }
    override fun sessionReplaced(old: String) { replaced += old; log += "replaced:$old" }
    override fun accountFine() { accountFine++; log += "accountFine" }
    override fun serverUpdateFine() { serverUpdateFine++; log += "serverUpdateFine" }
    override fun published() { published++; log += "published" }
    override fun sessionUpdated(old: WSession, new: WSession) { updated += old to new; log += "updated:${new.id}" }
}

class StateQueueStore : QueueStore {
    var json: String? = null
    override fun read(): String? = json
    override fun write(json: String) { this.json = json }
}

/** One [HubState] under test, on a test scheduler whose time is the state's clock. */
class StateHarness(
    var visible: Boolean = false,
    var active: Boolean = true,
    val platform: StatePlatform = StatePlatform(),
    val serverId: String = "srv",
    resetGlobals: Boolean = true,
) {
    val scheduler = TestCoroutineScheduler()
    val scope = CoroutineScope(StandardTestDispatcher(scheduler))
    val events = StateRecorder()
    val offline = OfflineQueue(StateQueueStore()) { now() }
    private val heard = ArrayList<Notice>()

    init {
        if (resetGlobals) {
            ComputerWords.set(platform.storage, Mac.DARWIN)
            NotificationPrefsStore.set(platform.storage, NotificationPrefs())
            ConnLog.clear()
        }
    }

    val state = HubState(
        platform, scope, Pairing("https://pair.example//", "tok", "Paired Mac", "mid", "did"), serverId, offline,
        clock = { now() }, isVisible = { visible }, isActive = { active }, events = events,
    )

    init {
        scope.launch { state.notices.collect { heard += it } }
        scheduler.runCurrent()
    }

    /** Time the clock moved that the scheduler didn't see (the device asleep). */
    var slept = 0L

    fun now(): Long = StateKit.BASE + scheduler.currentTime + slept

    /** The app's words for a computer of [computer]'s kind, as the host's [ComputerWords.wordedFor] gives them. */
    fun words(computer: String = Mac.DARWIN): Strings = ComputerWords.wordedFor(platform.strings, computer)
    fun word(key: Str): String = words().getString(key)
    fun word(key: Str, vararg args: Any?): String = words().getString(key, *args)
    fun plural(key: Plural, n: Int, vararg args: Any?): String = words().getQuantityString(key, n, *args)

    /** The banners so far (running what is due first). */
    fun banners(): List<Notice> {
        scheduler.runCurrent()
        return heard.toList()
    }

    fun advance(ms: Long) {
        scheduler.advanceTimeBy(ms)
        scheduler.runCurrent()
    }

    fun msg(json: String) {
        val m = HubMessage.read(JSONObject(json)) ?: error("not read: $json")
        state.message(m)
        scheduler.runCurrent()
    }

    fun snap(o: JSONObject) {
        state.snapshot(Wire.snapshot(o))
        scheduler.runCurrent()
    }
}

/** Inline JSON in the server's shapes (copied from fixtures/). */
object StateKit {
    const val BASE = 1_800_000_000_000L

    fun obj(vararg pairs: Pair<String, Any?>): JSONObject = JSONObject().also { o -> pairs.forEach { (k, v) -> o.put(k, v ?: JSONObject.NULL) } }
    fun arr(vararg items: Any?): JSONArray = JSONArray().also { a -> items.forEach { a.put(it) } }

    fun session(id: String, state: String = "idle", vararg extra: Pair<String, Any?>): JSONObject = obj(
        "id" to id, "title" to "Title $id", "cwd" to "/home/me/Projects/app", "projectName" to "app", "origin" to "terminal",
        "state" to state, "providerId" to "anthropic", "model" to null, "permissionMode" to "default",
        "createdAt" to BASE - 60_000, "lastActivityAt" to BASE - 1000, "lastText" to null, "activity" to null,
        "pendingApprovalIds" to arr(), "stoppedForAway" to false, "queued" to 0, "agentsRunning" to 0, "blocked" to null,
    ).also { o -> extra.forEach { (k, v) -> o.put(k, v ?: JSONObject.NULL) } }

    fun wsession(id: String, state: String = "idle", vararg extra: Pair<String, Any?>): WSession = Wire.session(session(id, state, *extra))

    fun approval(id: String, sessionId: String, vararg extra: Pair<String, Any?>): JSONObject = obj(
        "id" to id, "sessionId" to sessionId, "kind" to "tool", "toolName" to "Bash", "summary" to "Bash: npm test $id",
        "input" to obj("command" to "npm test"), "canAlways" to true, "agentId" to null, "agentLabel" to null,
        "createdAt" to BASE, "expiresAt" to BASE + 600_000,
    ).also { o -> extra.forEach { (k, v) -> o.put(k, v ?: JSONObject.NULL) } }

    fun provider(id: String, name: String = id, kind: String = "custom", builtIn: Boolean = false, default: String? = null, status: JSONObject? = null): JSONObject = obj(
        "id" to id, "name" to name, "kind" to kind, "baseUrl" to null, "models" to obj("default" to default),
        "builtIn" to builtIn, "hasKey" to false, "status" to status, "balance" to null,
    )

    fun anthropic(): JSONObject = provider("anthropic", "Claude (your subscription)", "anthropic", builtIn = true)

    fun mac(vararg extra: Pair<String, Any?>): JSONObject = obj(
        "id" to "mac-id", "name" to "server", "daemonVersion" to "0.1.0", "claudeVersion" to "2.1.314",
        "projectsRoot" to "/home/me/Projects", "battery" to null, "platform" to "darwin",
    ).also { o -> extra.forEach { (k, v) -> o.put(k, v ?: JSONObject.NULL) } }

    fun snapshot(
        sessions: List<JSONObject> = emptyList(),
        approvals: List<JSONObject> = emptyList(),
        mac: JSONObject = mac(),
        vararg extra: Pair<String, Any?>,
    ): JSONObject = obj(
        "mac" to mac, "usage" to null, "sessions" to JSONArray(sessions), "approvals" to JSONArray(approvals),
        "projects" to arr(), "providers" to arr(anthropic()), "replaced" to obj(),
        "account" to obj("state" to "ok", "providerId" to "anthropic"),
    ).also { o -> extra.forEach { (k, v) -> o.put(k, v ?: JSONObject.NULL) } }

    fun snapshotOf(o: JSONObject): Snapshot = Wire.snapshot(o)

    /** A text made one plain line by the host's [readableLine], empty when none: what a card or notice shows. */
    fun line(text: String): String = readableLine(text) ?: ""
}
