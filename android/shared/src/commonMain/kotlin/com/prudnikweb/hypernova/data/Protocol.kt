// Modified by Leonardo Merza, 2026. See NOTICE.
// Reads what the server sends (REST answers and live WebSocket messages, as org.json values) into the
// app's own data types. Section layout: 1. the types, 2. the JSON helpers, 3. `object Wire`, the readers.
// Reading is lenient throughout: unknown fields are ignored, missing or wrongly typed values read as
// missing and get a default, unknown words are kept as sent. Only the required ids throw.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

// ─────────────────────────────────────────────────────────────────────────────────────────────────
// 1. The types
// ─────────────────────────────────────────────────────────────────────────────────────────────────

/**
 * The computer the server runs on.
 *
 * @property id the server's stable id.
 * @property name the computer's display name.
 * @property daemonVersion the server's version, when it says.
 * @property claudeVersion the installed Claude Code version, when known.
 * @property projectsRoot the folder new projects live under.
 * @property appVersionCode the build number of the app build the server offers, if any.
 * @property appVersionName that build's version name.
 * @property battery the computer's battery; `null` when it has none.
 * @property platform [Mac.DARWIN] or [Mac.LINUX].
 * @property browseOutsideProjects whether files outside the projects folder may be browsed; `null` when the server doesn't say.
 * @property update the server's self-update state.
 * @property debug the server's debug-logging state.
 * @property unavailable features this server can't offer, each mapped to the reason shown to the person.
 */
@Immutable
data class MacInfo(
    val id: String, val name: String, val daemonVersion: String?, val claudeVersion: String?, val projectsRoot: String?,
    val appVersionCode: Int? = null, val appVersionName: String? = null,
    val battery: MacBattery? = null,
    val platform: String = Mac.DARWIN,
    val browseOutsideProjects: Boolean? = null,
    val update: ServerUpdate? = null,
    val debug: ServerDebug? = null,
    val unavailable: Map<String, String> = emptyMap(),
)

/**
 * One coding-agent session on the computer.
 *
 * Holds what the session list and the session screen draw: identity and place ([id], [title], [cwd],
 * [projectName]), where it came from ([origin]), its [state] word (kept as sent), the provider/model/
 * permission settings, times in epoch milliseconds, the last text and current [activity], pending
 * approvals, the prompts waiting ([queue], [held]), what runs in the background (agents, shells,
 * monitors), why it's [blocked], the terminal it's linked to ([term]) and the terminal's own [menu],
 * which agent drives it ([agent], [switchedFrom], [switchedTo], [agentJob], [agentRunning],
 * [agentOutdated], [died]), the open [question], the live progress of the current turn ([todo], [turn]),
 * and the word the agent's terminal shows for that turn ([verb], e.g. `Pondering`; `null` from older servers).
 */
@Immutable
data class WSession(
    val id: String, val title: String, val cwd: String, val projectName: String, val origin: String, val state: String,
    val providerId: String?, val model: String?, val permissionMode: String,
    val createdAt: Long, val lastActivityAt: Long, val lastText: String?, val activity: String?,
    val pendingApprovalIds: List<String>, val stoppedForAway: Boolean, val contextPct: Double?, val costUsd: Double?, val queued: Int,
    val term: TermLink? = null,
    val menu: TermMenu? = null,
    val loginScreen: Boolean = false,
    val queue: List<WQueued> = emptyList(),
    val agentsRunning: Int = 0,
    val shellsRunning: Int = 0,
    val monitorsRunning: Int = 0,
    val blocked: Blocked? = null,
    val bypassAvailable: Boolean = true,
    val endedBy: String? = null,
    val browsable: Boolean = true,
    val outsideProjects: Boolean = false,
    val agent: String = AgentKind.CLAUDE,
    val switchedFrom: String? = null,
    val switchedTo: String? = null,
    val agentJob: String? = null,
    val agentRunning: Boolean? = null,
    val agentOutdated: OutdatedClaude? = null,
    val died: Boolean = false,
    val question: String? = null,
    val questionText: String? = null,
    val blockedCalls: Int = 0,
    val held: List<WQueued> = emptyList(),
    val queueEdit: Boolean = false,
    val removeLeavesOpen: Boolean = false,
    val effort: String? = null,
    val turnStartedAt: Long? = null,
    val todo: TodoNow? = null,
    val turn: TurnNow? = null,
    val verb: String? = null,
)

/** A sub-agent a session started (possibly inside a workflow [phase]); [status] is kept as sent. */
@Immutable
data class WAgent(
    val id: String, val sessionId: String, val toolUseId: String?, val parentAgentId: String?, val workflowId: String?, val phase: String?,
    val label: String, val type: String, val model: String?, val background: Boolean, val status: String, val activity: String?,
    val startedAt: Long, val endedAt: Long?, val lastActivityAt: Long, val tokens: Long?, val toolUses: Int?, val result: String?,
) {
    /** Whether the agent is still running ([status] is `"running"`). */
    val running: Boolean get() = status == "running"
}

/** A background command (or, when [monitor], a monitor) a session started. */
@Immutable
data class WShell(
    val id: String, val sessionId: String, val monitor: Boolean, val command: String?, val description: String?,
    val status: String, val startedAt: Long, val endedAt: Long?, val exitCode: Int?,
) {
    /** Whether it is still running ([status] is `"running"`). */
    val running: Boolean get() = status == "running"

    /** Whether the server lost track of it ([status] is `"unknown"`). */
    val unknown: Boolean get() = status == "unknown"
}

/** A workflow run a session started, with its [phases] and agent counts. */
@Immutable
data class WWorkflow(
    val id: String, val sessionId: String, val toolUseId: String?, val name: String, val summary: String?, val status: String,
    val phases: List<WPhase>, val agentCount: Int, val done: Int, val failed: Int,
    val startedAt: Long, val endedAt: Long?, val tokens: Long?, val toolUses: Int?,
) {
    /** Whether the workflow is still running ([status] is `"running"`). */
    val running: Boolean get() = status == "running"
}

/** One phase of a workflow. */
@Immutable
data class WPhase(val title: String, val detail: String?)

/** A prompt waiting to be sent to the agent (queued or held), with its attached [files]. */
@Immutable
data class WQueued(val id: String, val text: String, val files: List<Attachment>, val at: Long, val clientId: String?, val editing: Boolean = false)

/** Queued prompts that didn't reach the agent; [returned] when they were handed back to the person. */
@Immutable
data class Unsent(val returned: Boolean, val prompts: List<Prompt>) {
    /** One unsent prompt. */
    @Immutable
    data class Prompt(val text: String, val clientId: String?)
}

/** The terminal a session is linked to, with the window counts on the computer ([mac]) and on phones ([phone]). */
@Immutable
data class TermLink(val id: String, val mac: Int, val phone: Int)

/** What the agent's terminal shows instead of its input box, to be answered with buttons. */
@Immutable
data class TermMenu(
    val id: String, val title: String?, val body: List<String>, val options: List<Option>,
    val cursor: Int, val more: Boolean, val cancel: Boolean, val alt: Alt?,
    val permission: Permission? = null,
    val steps: Steps? = null,
    val submit: Int? = null,
    val shownAt: Long? = null,
) {
    /** Whether this menu is a checklist (some option has a check state). */
    val checklist: Boolean get() = options.any { it.checked != null }

    /** The steps of a multi-step form, and which have been answered. */
    @Immutable
    data class Steps(val labels: List<String>, val answered: List<Boolean>)

    /** One option of the menu. */
    @Immutable
    data class Option(val label: String, val detail: String?, val current: Boolean, val checked: Boolean? = null)

    /** An alternative answer typed rather than chosen. */
    @Immutable
    data class Alt(val enter: String, val key: String, val label: String)

    /** The permission the menu asks for. */
    @Immutable
    data class Permission(val tool: String?, val command: String?, val question: String, val why: Why? = null)
}

/** One hunk of a diff. */
@Immutable
data class WHunk(val oldStart: Int, val oldLines: Int, val newStart: Int, val newLines: Int, val lines: List<String>)

/** A file's diff, as a tool event shows it. */
@Immutable
data class WDiff(val path: String, val added: Int, val removed: Int, val hunks: List<WHunk>)

/**
 * One entry of a session's transcript. [ts] is in epoch milliseconds; when the server sent none, it is
 * the time it was read and [tsGuessed] is `true` (good for ordering, never shown as a time).
 */
@Immutable
sealed interface WEvent {
    val id: String
    val ts: Long
    val tsGuessed: Boolean

    /** What the person sent, with attached [files] and, for a command, the [command] run. */
    @Immutable
    data class User(
        override val id: String, override val ts: Long, val text: String,
        val files: List<Attachment> = emptyList(),
        val command: CommandRun? = null,
        val clientId: String? = null,
        override val tsGuessed: Boolean = false,
    ) : WEvent

    /** The agent's reply text, possibly still [streaming]. */
    @Immutable
    data class Assistant(override val id: String, override val ts: Long, val text: String, val streaming: Boolean, override val tsGuessed: Boolean = false) : WEvent

    /** The agent thought, for [chars] characters. */
    @Immutable
    data class Thinking(override val id: String, override val ts: Long, val chars: Int, override val tsGuessed: Boolean = false) : WEvent

    /** A tool call and its outcome; [chart] is the chart it drew, if the server sent one. */
    @Immutable
    data class Tool(
        override val id: String, override val ts: Long,
        val toolUseId: String?, val name: String, val summary: String?, val input: Map<String, String>,
        val status: String, val output: String?, val exitCode: Int?, val durationMs: Long?, val diff: WDiff?, val path: String?,
        override val tsGuessed: Boolean = false,
        val chart: WChart? = null,
    ) : WEvent

    /** An approval asked for, and how it was resolved. */
    @Immutable
    data class Approval(override val id: String, override val ts: Long, val approvalId: String, val summary: String?, val resolution: String?, override val tsGuessed: Boolean = false) : WEvent

    /** The end of a turn. */
    @Immutable
    data class Result(
        override val id: String, override val ts: Long,
        val ok: Boolean, val durationMs: Long?, val costUsd: Double?, val turns: Int?, val error: String?,
        override val tsGuessed: Boolean = false,
    ) : WEvent

    /** A note from the server; [command] is the id of the user event whose command output this is. */
    @Immutable
    data class Notice(
        override val id: String, override val ts: Long, val text: String, val tone: String,
        val command: String? = null, val unsent: Unsent? = null, val blocker: String? = null,
        override val tsGuessed: Boolean = false,
    ) : WEvent

    /** An event of a kind this app doesn't know, shown generically. */
    @Immutable
    data class Unknown(override val id: String, override val ts: Long, val kind: String, val text: String?, override val tsGuessed: Boolean = false) : WEvent
}

/** A question the agent asked before going on (a tool permission, a plan, or questions to answer). */
@Immutable
data class WApproval(
    val id: String, val sessionId: String, val createdAt: Long, val expiresAt: Long?,
    val kind: String, val toolName: String, val summary: String, val input: Map<String, String>, val reason: String?,
    val canAlways: Boolean,
    val canSession: Boolean = false,
    val questions: List<Question>,
    val plan: String?,
    val agentId: String? = null,
    val agentLabel: String? = null,
    val edits: List<Pair<String, String>> = emptyList(),
    val autoDeny: Boolean = false,
    val alwaysRules: List<String> = emptyList(),
    val alwaysScope: String? = null,
    val why: Why? = null,
)

/** A usage window: the percentage used and when it resets (epoch ms, 0 when unknown). */
@Immutable
data class Window(val pct: Double, val resetsAt: Long)

/** The account's usage windows. */
@Immutable
data class WUsage(val fiveHour: Window?, val sevenDay: Window?, val source: String, val observedAt: Long?, val models: List<WModelWeek> = emptyList(), val rate: UsageRate? = null)

/** A project folder on the computer. */
@Immutable
data class Project(val path: String, val name: String, val lastActivityAt: Long?, val sessionCount: Int)

/** The model names a provider maps each role to. */
@Immutable
data class ProviderModels(val default: String? = null, val opus: String? = null, val sonnet: String? = null, val haiku: String? = null) {
    /** The non-blank names, trimmed; `{}` when there are none. */
    fun toJson(): JSONObject = JSONObject().also { o ->
        putTrimmed(o, "default", default)
        putTrimmed(o, "opus", opus)
        putTrimmed(o, "sonnet", sonnet)
        putTrimmed(o, "haiku", haiku)
    }
}

/** A model provider the agent can use. */
@Immutable
data class Provider(
    val id: String, val name: String, val kind: String, val baseUrl: String?, val hasKey: Boolean,
    val models: ProviderModels, val builtIn: Boolean,
    val status: ProviderStatus? = null,
    val balance: Balance? = null,
)

/** A provider's health ([state] is one of the constants below, or kept as sent). */
@Immutable
data class ProviderStatus(val state: String, val text: String, val since: Long?, val resetsAt: Long? = null, val budget: Boolean = false) {
    companion object { const val NO_CREDIT = "no_credit"; const val BAD_KEY = "bad_key"; const val LIMITED = "limited"; const val DOWN = "down" }
}

/** A provider as the person edits it, to be sent to the server. */
@Immutable
data class ProviderInput(val name: String, val kind: String, val baseUrl: String?, val apiKey: String?, val models: ProviderModels) {
    /** `name` trimmed, `kind` as is, `baseUrl`/`apiKey` only when not blank (trimmed), `models` always. */
    fun toJson(): JSONObject = JSONObject().also { o ->
        o.put("name", name.trim())
        o.put("kind", kind)
        putTrimmed(o, "baseUrl", baseUrl)
        putTrimmed(o, "apiKey", apiKey)
        o.put("models", models.toJson())
    }
}

/** Everything the app loads first. [replaced] maps sessions a rewind replaced, old id to new. */
@Immutable
data class Snapshot(
    val mac: MacInfo, val usage: WUsage?, val sessions: List<WSession>, val approvals: List<WApproval>,
    val projects: List<Project>, val providers: List<Provider>,
    val account: Account? = null,
    val lan: LanInfo? = null,
    val codex: CodexState? = null,
    val claude: ClaudeState? = null,
    val replaced: Map<String, String> = emptyMap(),
)

private fun putTrimmed(o: JSONObject, key: String, value: String?) {
    if (value != null && value.isNotBlank()) o.put(key, value.trim())
}

// ─────────────────────────────────────────────────────────────────────────────────────────────────
// 2. The JSON helpers. A key that is absent or holds JSON null is "missing" for all of them.
// ─────────────────────────────────────────────────────────────────────────────────────────────────

/** Text that is exactly a decimal number (no spaces, no NaN/Infinity, no hex, no type suffix). */
private val NUMERIC_TEXT = Regex("[+-]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][+-]?\\d+)?")

private fun present(o: JSONObject, key: String): Any? {
    val v = o.opt(key)
    return if (v == null || JSONObject.NULL == v) null else v
}

/** A number as a Long: exact for integer types, else truncated toward zero and clamped; NaN reads as missing. */
private fun numberToLong(n: Number): Long? = when (n) {
    is Long -> n
    is Int -> n.toLong()
    is Short -> n.toLong()
    is Byte -> n.toLong()
    else -> {
        val d = n.toDouble()
        if (d.isNaN()) null else d.toLong() // Double.toLong truncates toward zero and clamps to Long's range.
    }
}

private fun finiteDouble(d: Double): Double? = when {
    d.isNaN() -> null
    d == Double.POSITIVE_INFINITY -> Double.MAX_VALUE
    d == Double.NEGATIVE_INFINITY -> -Double.MAX_VALUE
    else -> d
}

private fun textToLong(s: String): Long? {
    if (!NUMERIC_TEXT.matches(s)) return null
    s.toLongOrNull()?.let { return it }
    val d = s.toDoubleOrNull() ?: return null
    return if (d.isNaN()) null else d.toLong()
}

private fun textToDouble(s: String): Double? {
    if (!NUMERIC_TEXT.matches(s)) return null
    return s.toDoubleOrNull()?.let(::finiteDouble)
}

/**
 * The value as text: text as is; anything else as its own `toString()` (a number's usual text, `"true"`,
 * an object's or a list's JSON text); missing: `null`.
 */
fun JSONObject.str(key: String): String? = present(this, key)?.toString()

/** A number, or text that is exactly a number, truncated toward zero and clamped to Long's range; else `null`. */
fun JSONObject.long(key: String): Long? = when (val v = present(this, key)) {
    is Number -> numberToLong(v)
    is String -> textToLong(v)
    else -> null
}

/** [long] narrowed with `Long.toInt()`. */
fun JSONObject.int(key: String): Int? = long(key)?.toInt()

/** As [long], but as a Double with its fraction kept; never NaN (infinities are clamped to ±Double.MAX_VALUE). */
fun JSONObject.dbl(key: String): Double? = when (val v = present(this, key)) {
    is Number -> finiteDouble(v.toDouble())
    is String -> textToDouble(v)
    else -> null
}

/** `true` for JSON true or text equal to "true" ignoring case; `false` otherwise. */
fun JSONObject.bool(key: String): Boolean = when (val v = present(this, key)) {
    is Boolean -> v
    is String -> v.equals("true", ignoreCase = true)
    else -> false
}

/** The value when it is a JSON object, else `null`. */
fun JSONObject.obj(key: String): JSONObject? = opt(key) as? JSONObject

/** The value when it is a JSON list, else `null`. */
fun JSONObject.arr(key: String): JSONArray? = opt(key) as? JSONArray

/**
 * Each object entry through [f], in order, keeping non-null results. Entries that aren't objects are
 * skipped; an entry whose [f] throws is dropped and the rest are still read. A `null` list gives empty.
 */
inline fun <T> JSONArray?.mapObjects(f: (JSONObject) -> T?): List<T> {
    if (this == null) return emptyList()
    val n = length()
    val out = ArrayList<T>(n)
    for (i in 0 until n) {
        val entry = opt(i) as? JSONObject ?: continue
        try {
            val r = f(entry)
            if (r != null) out.add(r)
        } catch (e: Exception) {
            // A malformed entry is dropped; the rest of the list is still read.
        }
    }
    return out
}

/** Every entry that isn't JSON null, as text (other entries as their own `toString()`). A `null` list gives empty. */
fun JSONArray?.strings(): List<String> {
    if (this == null) return emptyList()
    val out = ArrayList<String>(length())
    for (i in 0 until length()) {
        val v = opt(i)
        if (v == null || JSONObject.NULL == v) continue
        out.add(v.toString())
    }
    return out
}

// ─────────────────────────────────────────────────────────────────────────────────────────────────
// 3. The readers
// ─────────────────────────────────────────────────────────────────────────────────────────────────

/** Reads the server's JSON (live message payloads, REST answers, the first snapshot) into the app's types. */
object Wire {

    // ── Small private readers, in the words of the specification ──

    /** Non-blank text: [str], but `null` when blank. */
    private fun JSONObject.text(key: String): String? = str(key)?.takeIf { it.isNotBlank() }

    /** A positive whole number, else `null`. */
    private fun JSONObject.positive(key: String): Long? = long(key)?.takeIf { it > 0 }

    /** `false` only for JSON false or text "false" (any case); `true` otherwise, missing included. */
    private fun JSONObject.trueUnlessFalse(key: String): Boolean = when (val v = opt(key)) {
        is Boolean -> v
        is String -> !v.equals("false", ignoreCase = true)
        else -> true
    }

    /** Required JSON text: throws [JSONException] when missing or not text. */
    private fun JSONObject.required(key: String): String =
        opt(key) as? String ?: throw JSONException("JSONObject[\"$key\"] is missing or not text")

    /** The last part of a path after removing any trailing `/`. */
    private fun lastPart(path: String): String = path.trimEnd('/').substringAfterLast('/')

    /** The non-blank text values of an object's keys, by key; values without text left out. */
    private fun textMap(o: JSONObject?, nonBlank: Boolean): Map<String, String> {
        if (o == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (k in o.keys()) {
            val v = (if (nonBlank) o.text(k) else o.str(k)) ?: continue
            out[k] = v
        }
        return out
    }

    /** A tool's input, flattened to strings (see SPEC section 2). */
    private fun flatInput(input: JSONObject?): Map<String, String> {
        if (input == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (k in input.keys()) {
            val v = input.opt(k)
            when {
                v == null || JSONObject.NULL == v -> Unit
                v is JSONObject -> Unit
                v is String -> out[k] = v
                v is JSONArray -> if (v.length() <= 8) {
                    out[k] = (0 until v.length()).joinToString(", ") { v.opt(it).toString() }
                }
                else -> out[k] = v.toString()
            }
        }
        return out
    }

    // ── mac ──

    /** [m] with the offered app build replaced by [app]'s (cleared when it has no `versionCode`). */
    fun withApp(m: MacInfo, app: JSONObject?): MacInfo {
        val code = app?.int("versionCode")
        return m.copy(appVersionCode = code, appVersionName = if (code != null) app.str("versionName") else null)
    }

    /** The computer the server runs on. */
    fun mac(o: JSONObject): MacInfo {
        val app = o.obj("app")
        return MacInfo(
            id = o.str("id") ?: "",
            name = o.str("name") ?: "Mac",
            daemonVersion = o.str("daemonVersion"),
            claudeVersion = o.str("claudeVersion"),
            projectsRoot = o.str("projectsRoot"),
            appVersionCode = app?.int("versionCode"),
            appVersionName = app?.str("versionName"),
            battery = battery(o.obj("battery")),
            platform = if (o.str("platform") == "linux") Mac.LINUX else Mac.DARWIN,
            browseOutsideProjects = o.obj("files")?.bool("browseOutsideProjects"),
            update = ServerUpdate.parse(o.obj("update")),
            debug = ServerDebug.parse(o.obj("debug")),
            unavailable = textMap(o.obj("unavailable"), nonBlank = false),
        )
    }

    /** The computer's battery; `null` without one (no number `percent`). */
    fun battery(o: JSONObject?): MacBattery? {
        if (o == null) return null
        val pct = o.dbl("percent") ?: return null
        val rounded = kotlin.math.floor(pct + 0.5).coerceIn(0.0, 100.0).toInt()
        return MacBattery(
            percent = rounded,
            charging = o.bool("charging"),
            onAC = o.bool("onAC"),
            minutesLeft = o.int("minutesLeft")?.takeIf { it >= 0 },
        )
    }

    // ── sessions ──

    /** One session. Throws [JSONException] without a text `id`. */
    fun session(o: JSONObject): WSession {
        val id = o.required("id")
        val cwd = o.str("cwd") ?: ""
        val createdAt = o.long("createdAt")
        return WSession(
            id = id,
            title = o.str("title") ?: "",
            cwd = cwd,
            projectName = o.text("projectName") ?: lastPart(cwd).ifBlank { "~" },
            origin = o.str("origin") ?: "hypernova",
            state = o.str("state") ?: "idle",
            providerId = o.str("providerId"),
            model = o.str("model"),
            permissionMode = o.str("permissionMode") ?: "default",
            createdAt = createdAt ?: 0L,
            lastActivityAt = o.long("lastActivityAt") ?: createdAt ?: 0L,
            lastText = o.str("lastText"),
            activity = o.str("activity"),
            pendingApprovalIds = o.arr("pendingApprovalIds").strings(),
            stoppedForAway = o.bool("stoppedForAway"),
            contextPct = o.dbl("contextPct"),
            costUsd = o.dbl("costUsd"),
            queued = o.int("queued") ?: 0,
            term = o.obj("term")?.let { t -> t.str("id")?.let { TermLink(it, t.int("mac") ?: 0, t.int("phone") ?: 0) } },
            menu = o.obj("menu")?.let(::menu),
            loginScreen = o.bool("loginScreen"),
            queue = o.arr("queue").mapObjects(::queued),
            agentsRunning = o.int("agentsRunning") ?: 0,
            shellsRunning = o.int("shellsRunning") ?: 0,
            monitorsRunning = o.int("monitorsRunning") ?: 0,
            blocked = try { blocked(o.obj("blocked")) } catch (e: Exception) { null },
            bypassAvailable = o.trueUnlessFalse("bypassAvailable"),
            endedBy = o.text("endedBy"),
            browsable = o.trueUnlessFalse("browsable"),
            outsideProjects = o.bool("outsideProjects"),
            agent = o.text("agent") ?: AgentKind.CLAUDE,
            switchedFrom = o.text("switchedFrom"),
            switchedTo = o.text("switchedTo"),
            agentJob = o.text("agentJob"),
            agentRunning = if (o.has("agentRunning")) o.bool("agentRunning") else null,
            agentOutdated = o.obj("agentOutdated")?.let { a ->
                val runs = a.text("runs")
                val installed = a.text("installed")
                if (runs != null && installed != null) OutdatedClaude(runs, installed) else null
            },
            died = o.opt("died") is JSONObject,
            question = o.text("question"),
            questionText = o.text("questionText"),
            blockedCalls = o.int("blockedCalls") ?: 0,
            held = o.arr("held").mapObjects(::queued),
            queueEdit = o.bool("queueEdit"),
            removeLeavesOpen = o.bool("removeLeavesOpen"),
            effort = o.text("effort"),
            turnStartedAt = o.positive("turnStartedAt"),
            todo = o.obj("todo")?.let(::todo),
            turn = o.obj("turn")?.let(::turn),
            verb = verb(o.opt("verb")),
        )
    }

    /** The session's working word: JSON text, trimmed, non-blank, no control characters, at most 60 characters. */
    private fun verb(v: Any?): String? {
        val raw = v as? String ?: return null
        if (raw.any { it < ' ' || it == '\u007F' }) return null
        val t = raw.trim()
        if (t.isEmpty() || t.codePointCount(0, t.length) > 60) return null
        return t
    }

    private fun todo(t: JSONObject): TodoNow? {
        val total = t.int("total") ?: 0
        if (total <= 0) return null
        return TodoNow(t.text("active"), (t.int("done") ?: 0).coerceIn(0, total), total)
    }

    private fun turn(t: JSONObject): TurnNow = TurnNow(
        waitedMs = (t.long("waitedMs") ?: 0L).coerceAtLeast(0L),
        waitingSince = t.positive("waitingSince"),
        tokens = t.positive("tokens"),
        step = t.obj("step")?.let { s ->
            s.positive("startedAt")?.let { startedAt ->
                TurnStep(s.str("tool") ?: "", s.text("command"), startedAt, (s.int("running") ?: 0).coerceAtLeast(0))
            }
        },
    )

    /** A queued or held prompt; `null` without a text `id` (a blank one is kept). */
    private fun queued(q: JSONObject): WQueued? {
        val id = q.str("id") ?: return null
        return WQueued(
            id = id,
            text = q.str("text") ?: "",
            files = q.arr("files").mapObjects(::attachment),
            at = q.long("at") ?: 0L,
            clientId = q.text("clientId"),
            editing = q.bool("editing"),
        )
    }

    /** A terminal menu; `null` without a text `id`, a list `options` or at least 2 usable options. */
    private fun menu(m: JSONObject): TermMenu? {
        val id = m.str("id") ?: return null
        val list = m.arr("options") ?: return null
        val options = list.mapObjects { e ->
            val label = e.str("label") ?: return@mapObjects null
            TermMenu.Option(
                label = label,
                detail = e.str("detail"),
                current = e.bool("current"),
                checked = if (present(e, "checked") == null) null else e.bool("checked"),
            )
        }
        if (options.size < 2) return null
        return TermMenu(
            id = id,
            title = m.str("title"),
            body = m.arr("body").strings(),
            options = options,
            cursor = m.int("cursor") ?: 0,
            more = m.bool("more"),
            cancel = m.bool("cancel"),
            alt = m.obj("alt")?.let { a ->
                val enter = a.str("enter")
                val key = a.str("key")
                val label = a.str("label")
                if (enter != null && key != null && label != null) TermMenu.Alt(enter, key, label) else null
            },
            permission = m.obj("permission")?.let { p ->
                p.str("question")?.let { q -> TermMenu.Permission(p.str("tool"), p.text("command"), q, Why.wire(p.obj("why"))) }
            },
            steps = m.obj("steps")?.let { s ->
                val labels = s.arr("labels").strings()
                if (labels.isEmpty()) null
                else {
                    val answered = s.arr("answered")
                    TermMenu.Steps(labels, labels.indices.map { i ->
                        when (val v = answered?.opt(i)) {
                            is Boolean -> v
                            is String -> v.equals("true", ignoreCase = true)
                            else -> false
                        }
                    })
                }
            },
            submit = m.int("submit")?.takeIf { it in options.indices },
            shownAt = m.long("shownAt"),
        )
    }

    /** Why a session is blocked; `null` without a non-blank `kind`. */
    fun blocked(o: JSONObject?): Blocked? {
        if (o == null) return null
        val kind = o.text("kind") ?: return null
        return Blocked(kind, o.str("text") ?: "", o.positive("resetsAt"), o.positive("autoResumeAt"), ProviderWire.resume(o.obj("resume")))
    }

    // ── account ──

    /** The agent's sign-in and plan; every field has a default, so this never fails. */
    fun account(o: JSONObject): Account = Account(
        state = o.str("state") ?: Account.OK,
        providerId = o.str("providerId") ?: "anthropic",
        plan = o.str("plan"),
        limit = o.obj("limit")?.let { l ->
            Account.Limit(
                window = l.str("window") ?: "five_hour",
                label = l.text("label"),
                resetsAt = l.positive("resetsAt"),
                autoResumeAt = l.positive("autoResumeAt"),
                usingCredits = l.bool("usingCredits"),
            )
        },
        reason = o.str("reason"),
        text = o.text("text"),
        since = o.long("since"),
        sessionId = o.text("sessionId"),
        checkedAt = o.long("checkedAt"),
        login = o.obj("login")?.let { l ->
            Account.Login(
                state = l.str("state") ?: "starting",
                url = l.str("url")?.takeIf { it.startsWith("https://") || it.startsWith("http://") },
                onMac = l.str("where") == "mac",
                error = l.text("error"),
                console = l.str("method") == "console",
            )
        },
        loginExpiresAt = o.positive("loginExpiresAt"),
    )

    // ── agents, shells, workflows ──

    /** A sub-agent; `null` without a non-blank `id`. */
    fun agent(o: JSONObject): WAgent? {
        val id = o.text("id") ?: return null
        val startedAt = o.long("startedAt") ?: 0L
        return WAgent(
            id = id,
            sessionId = o.str("sessionId") ?: "",
            toolUseId = o.str("toolUseId"),
            parentAgentId = o.str("parentAgentId"),
            workflowId = o.str("workflowId"),
            phase = o.text("phase"),
            label = o.text("label") ?: o.str("type") ?: "agent",
            type = o.text("type") ?: "agent",
            model = o.str("model"),
            background = o.bool("background"),
            status = o.str("status") ?: "running",
            activity = o.text("activity"),
            startedAt = startedAt,
            endedAt = o.long("endedAt"),
            lastActivityAt = o.long("lastActivityAt") ?: startedAt,
            tokens = o.long("tokens"),
            toolUses = o.int("toolUses"),
            result = o.text("result"),
        )
    }

    /** A background command or monitor; `null` without a non-blank `id`. */
    fun shell(o: JSONObject): WShell? {
        val id = o.text("id") ?: return null
        return WShell(
            id = id,
            sessionId = o.str("sessionId") ?: "",
            monitor = o.str("kind") == "monitor",
            command = o.text("command"),
            description = o.text("description"),
            status = o.str("status") ?: "unknown",
            startedAt = o.long("startedAt") ?: 0L,
            endedAt = o.long("endedAt"),
            exitCode = o.int("exitCode"),
        )
    }

    /** A workflow run; `null` without a non-blank `id`. */
    fun workflow(o: JSONObject): WWorkflow? {
        val id = o.text("id") ?: return null
        return WWorkflow(
            id = id,
            sessionId = o.str("sessionId") ?: "",
            toolUseId = o.str("toolUseId"),
            name = o.text("name") ?: "workflow",
            summary = o.text("summary"),
            status = o.str("status") ?: "running",
            phases = o.arr("phases").mapObjects { p -> p.text("title")?.let { WPhase(it, p.text("detail")) } },
            agentCount = o.int("agentCount") ?: 0,
            done = o.int("done") ?: 0,
            failed = o.int("failed") ?: 0,
            startedAt = o.long("startedAt") ?: 0L,
            endedAt = o.long("endedAt"),
            tokens = o.long("tokens"),
            toolUses = o.int("toolUses"),
        )
    }

    // ── events ──

    /** One transcript entry. Throws [JSONException] without a text `id`. */
    fun event(o: JSONObject): WEvent {
        val id = o.required("id")
        val sent = o.long("ts")
        val ts = sent ?: System.currentTimeMillis()
        val guessed = sent == null
        return when (val kind = o.str("kind")) {
            "user" -> WEvent.User(
                id = id, ts = ts,
                text = o.str("text") ?: "",
                files = o.arr("files").mapObjects(::attachment),
                command = o.obj("command")?.let { c -> try { commandRun(c) } catch (e: Exception) { null } },
                clientId = o.text("clientId"),
                tsGuessed = guessed,
            )
            "assistant" -> WEvent.Assistant(id, ts, o.str("text") ?: "", o.bool("streaming"), guessed)
            "thinking" -> WEvent.Thinking(id, ts, o.int("chars") ?: 0, guessed)
            "tool" -> WEvent.Tool(
                id = id, ts = ts,
                toolUseId = o.str("toolUseId"),
                name = o.str("name") ?: "Tool",
                summary = o.str("summary"),
                input = flatInput(o.obj("input")),
                status = o.str("status") ?: "done",
                output = o.str("output"),
                exitCode = o.int("exitCode"),
                durationMs = o.long("durationMs"),
                diff = o.obj("diff")?.let(::diff),
                path = o.str("path"),
                tsGuessed = guessed,
                chart = o.obj("chart")?.let { c -> try { WChart.read(c) } catch (e: Exception) { null } },
            )
            "approval" -> WEvent.Approval(id, ts, o.str("approvalId") ?: "", o.str("summary"), o.str("resolution"), guessed)
            "result" -> WEvent.Result(
                id = id, ts = ts,
                ok = o.trueUnlessFalse("ok"),
                durationMs = o.long("durationMs"),
                costUsd = o.dbl("costUsd"),
                turns = o.int("turns"),
                error = o.str("error"),
                tsGuessed = guessed,
            )
            "notice" -> WEvent.Notice(
                id = id, ts = ts,
                text = o.str("text") ?: "",
                tone = o.str("tone") ?: "info",
                command = (o.opt("command") as? String)?.takeIf { it.isNotBlank() },
                unsent = o.obj("unsent")?.let { u -> try { unsent(u) } catch (e: Exception) { null } },
                blocker = o.text("blocker"),
                tsGuessed = guessed,
            )
            else -> WEvent.Unknown(id, ts, kind ?: "?", o.str("text") ?: o.str("summary"), guessed)
        }
    }

    private fun commandRun(c: JSONObject): CommandRun? {
        val name = c.text("name") ?: return null
        return CommandRun(name = name, args = c.str("args")?.trim() ?: "", kind = c.str("kind") ?: "local")
    }

    private fun diff(d: JSONObject): WDiff = WDiff(
        path = d.str("path") ?: "",
        added = d.int("added") ?: 0,
        removed = d.int("removed") ?: 0,
        hunks = d.arr("hunks").mapObjects { h ->
            WHunk(h.int("oldStart") ?: 0, h.int("oldLines") ?: 0, h.int("newStart") ?: 0, h.int("newLines") ?: 0, h.arr("lines").strings())
        },
    )

    private fun unsent(u: JSONObject): Unsent = Unsent(
        returned = u.str("reason") == "returned",
        prompts = u.arr("prompts").mapObjects { p -> Unsent.Prompt(p.str("text") ?: "", p.text("clientId")) },
    )

    // ── approvals ──

    /** A question the agent asked. Throws [JSONException] without a text `id`. */
    fun approval(o: JSONObject): WApproval {
        val id = o.required("id")
        val input = o.obj("input")
        return WApproval(
            id = id,
            sessionId = o.str("sessionId") ?: "",
            createdAt = o.long("createdAt") ?: System.currentTimeMillis(),
            expiresAt = o.long("expiresAt"),
            kind = o.str("kind") ?: "tool",
            toolName = o.str("toolName") ?: "Tool",
            summary = o.str("summary") ?: "",
            input = flatInput(input),
            reason = o.text("reason"),
            canAlways = o.bool("canAlways"),
            canSession = o.bool("canSession"),
            questions = o.arr("questions").mapObjects { q ->
                Question(
                    question = q.str("question") ?: "",
                    header = q.str("header") ?: "",
                    multiSelect = q.bool("multiSelect"),
                    options = q.arr("options").mapObjects { op -> Question.Option(op.str("label") ?: "", op.text("description")) },
                )
            },
            plan = o.str("plan"),
            agentId = o.text("agentId"),
            agentLabel = o.text("agentLabel"),
            edits = input?.arr("edits").mapObjects { e -> (e.str("old_string") ?: "") to (e.str("new_string") ?: "") },
            autoDeny = o.bool("autoDeny"),
            alwaysRules = o.arr("alwaysRules").let { a ->
                if (a == null) emptyList()
                else (0 until a.length()).mapNotNull { i -> (a.opt(i) as? String)?.takeIf { it.isNotBlank() } }
            },
            alwaysScope = o.text("alwaysScope"),
            why = Why.wire(o.obj("why")),
        )
    }

    // ── usage ──

    /** The account's usage windows; `null` when [o] is `null`. */
    fun usage(o: JSONObject?): WUsage? {
        if (o == null) return null
        return WUsage(
            fiveHour = window(o.obj("fiveHour")),
            sevenDay = window(o.obj("sevenDay")),
            source = o.str("source") ?: "none",
            observedAt = o.long("observedAt"),
            models = ModelWeeks.wire(o.arr("models")),
            rate = o.obj("rate")?.let { r -> UsageRate(r.dbl("fiveHour")?.toFloat(), r.dbl("sevenDay")?.toFloat()) },
        )
    }

    private fun window(w: JSONObject?): Window? {
        if (w == null) return null
        val pct = w.dbl("pct") ?: return null
        return Window(pct, w.long("resetsAt") ?: 0L)
    }

    // ── projects, providers, commands, attachments ──

    /** A project folder. Throws [JSONException] without a text `path`. */
    fun project(o: JSONObject): Project {
        val path = o.required("path")
        return Project(path, o.str("name") ?: lastPart(path), o.long("lastActivityAt"), o.int("sessionCount") ?: 0)
    }

    /** A model provider. Throws [JSONException] without a text `id`. */
    fun provider(o: JSONObject): Provider {
        val id = o.required("id")
        val m = o.obj("models")
        return Provider(
            id = id,
            name = o.str("name") ?: id,
            kind = o.str("kind") ?: "custom",
            baseUrl = o.str("baseUrl"),
            hasKey = o.bool("hasKey"),
            models = ProviderModels(m?.str("default"), m?.str("opus"), m?.str("sonnet"), m?.str("haiku")),
            builtIn = o.bool("builtIn"),
            status = ProviderWire.status(o.obj("status")),
            balance = ProviderWire.balance(o.obj("balance")),
        )
    }

    /** A project's "/" command list. */
    fun commands(o: JSONObject): List<SlashCommand> = o.arr("commands").mapObjects { c ->
        val name = c.text("name") ?: return@mapObjects null
        SlashCommand(
            name = name,
            description = c.str("description") ?: "",
            argumentHint = c.str("argumentHint") ?: "",
            aliases = c.arr("aliases").strings(),
            builtin = c.bool("builtin"),
            terminal = c.bool("terminal"),
        )
    }

    /** A file the person attached; `null` without a text `path`. */
    fun attachment(o: JSONObject): Attachment? {
        val path = o.str("path") ?: return null
        return Attachment(path, o.str("name") ?: path.substringAfterLast('/'), o.str("mime"), o.long("size") ?: 0L)
    }

    // ── snapshot ──

    /** Everything the app loads first. Malformed list entries are dropped. */
    fun snapshot(o: JSONObject): Snapshot = Snapshot(
        mac = mac(o.obj("mac") ?: JSONObject()),
        usage = usage(o.obj("usage")),
        sessions = o.arr("sessions").mapObjects(::session),
        approvals = o.arr("approvals").mapObjects(::approval),
        projects = o.arr("projects").mapObjects(::project),
        providers = o.arr("providers").mapObjects(::provider),
        account = o.obj("account")?.let { a -> try { account(a) } catch (e: Exception) { null } },
        lan = LanInfo.parse(o.obj("lan")),
        codex = try { CodexWire.state(o.obj("codex")) } catch (e: Exception) { null },
        claude = try { ClaudeState.parse(o.obj("claude")) } catch (e: Exception) { null },
        replaced = textMap(o.obj("replaced"), nonBlank = true),
    )
}
