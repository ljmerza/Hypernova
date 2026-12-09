// Reads what the server sends (REST answers and live WebSocket messages, as org.json values) into the
// app's own data types. Section layout: 1. the types, 2. the JSON helpers, 3. `object Decode`, the readers.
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
 * @property ref the server's stable id.
 * @property name the computer's display name.
 * @property release the server's version, when it says.
 * @property claudeRelease the installed Claude Code version, when known.
 * @property workspacesBase the folder new projects live under.
 * @property appBuild the build number of the app build the server offers, if any.
 * @property appRelease that build's version name.
 * @property power the computer's battery; `null` when it has none.
 * @property os [Computer.DARWIN] or [Computer.LINUX].
 * @property browseOutsideWorkspaces whether files outside the projects folder may be browsed; `null` when the server doesn't say.
 * @property update the server's self-update state.
 * @property debug the server's debug-logging state.
 * @property missingFeatures features this server can't offer, each mapped to the reason shown to the person.
 */
@Immutable
data class ComputerFacts(
    val ref: String, val name: String, val release: String?, val claudeRelease: String?, val workspacesBase: String?,
    val appBuild: Int? = null, val appRelease: String? = null,
    val power: Power? = null,
    val os: String = Computer.DARWIN,
    val browseOutsideWorkspaces: Boolean? = null,
    val update: ServerUpdate? = null,
    val debug: ServerDebug? = null,
    val missingFeatures: Map<String, String> = emptyMap(),
)

/**
 * One coding-agent session on the computer.
 *
 * Holds what the session list and the session screen draw: identity and place ([ref], [heading], [workFolder],
 * [workspaceName]), where it came from ([startedIn]), its [condition] word (kept as sent), the provider/model/
 * permission settings, times in epoch milliseconds, the last text and current [busyWith], pending
 * approvals, the prompts waiting ([upcoming], [held]), what runs in the background (agents, shells,
 * monitors), why it's [heldUp], the terminal it's linked to ([tty]) and the terminal's own [dialog],
 * which agent drives it ([engine], [movedFrom], [movedTo], [agentJob], [agentRunning],
 * [agentOutdated], [died]), the open [question], the live progress of the current turn ([todo], [turn]),
 * the word the agent's terminal shows for that turn ([verb], e.g. `Pondering`; `null` from older servers),
 * and, for a background job in the "Ready for review" group, how many of its pull requests want the owner
 * ([reviewPrs]; 0 when not sent), and, for a session that runs in its own container, its network and folders
 * ([isolation]; `null` for any other session), and the name a rename made while it waited on an approval, a
 * question or a menu gives it once the session is back at its prompt ([pendingHeading]; `null` when none waits).
 */
@Immutable
data class ChatRecord(
    val ref: String, val heading: String, val workFolder: String, val workspaceName: String, val startedIn: String, val condition: String,
    val backendRef: String?, val llm: String?, val askMode: String,
    val madeTime: Long, val recentTime: Long, val latestWords: String?, val busyWith: String?,
    val openPermitRefs: List<String>, val pausedAway: Boolean, val contextUsedPercent: Double?, val dollars: Double?, val waitingCount: Int,
    val tty: TtyLine? = null,
    val dialog: Dialog? = null,
    val loginScreen: Boolean = false,
    val upcoming: List<UpcomingRecord> = emptyList(),
    val busyWorkerCount: Int = 0,
    val shellsRunning: Int = 0,
    val monitorsRunning: Int = 0,
    val heldUp: HoldUp? = null,
    val canSkipAsking: Boolean = true,
    val closedBy: String? = null,
    val canOpenFolder: Boolean = true,
    val beyondWorkspaces: Boolean = false,
    val engine: String = EngineKind.CLAUDE,
    val movedFrom: String? = null,
    val movedTo: String? = null,
    val agentJob: String? = null,
    val agentRunning: Boolean? = null,
    val agentOutdated: OutdatedClaude? = null,
    val died: Boolean = false,
    val question: String? = null,
    val questionText: String? = null,
    val blockedCalls: Int = 0,
    val held: List<UpcomingRecord> = emptyList(),
    val queueEdit: Boolean = false,
    val removeLeavesOpen: Boolean = false,
    val effort: String? = null,
    val turnStartedAt: Long? = null,
    val todo: TodoNow? = null,
    val turn: TurnNow? = null,
    val verb: String? = null,
    val reviewPrs: Int = 0,
    val isolation: Isolation? = null,
    val pendingHeading: String? = null,
)

/** A sub-agent a session started (possibly inside a workflow [stage]); [progress] is kept as sent. */
@Immutable
data class WorkerRecord(
    val ref: String, val chatRef: String, val callRef: String?, val parentWorkerRef: String?, val pipelineRef: String?, val stage: String?,
    val caption: String, val variety: String, val llm: String?, val detached: Boolean, val progress: String, val busyWith: String?,
    val launchTime: Long, val closeTime: Long?, val recentTime: Long, val units: Long?, val callCount: Int?, val finalWords: String?,
) {
    /** Whether the agent is still running ([progress] is `"in_flight"`). */
    val inFlight: Boolean get() = progress == "in_flight"
}

/** A background command (or, when [monitor], a monitor) a session started. */
@Immutable
data class WShell(
    val id: String, val sessionId: String, val monitor: Boolean, val command: String?, val description: String?,
    val status: String, val startedAt: Long, val endedAt: Long?, val exitCode: Int?,
) {
    /** Whether it is still running ([status] is `"in_flight"`). */
    val running: Boolean get() = status == "in_flight"

    /** Whether the server lost track of it ([status] is `"unclear"`). */
    val unknown: Boolean get() = status == "unclear"
}

/** A workflow run a session started, with its [stages] and agent counts. */
@Immutable
data class PipelineRecord(
    val ref: String, val chatRef: String, val callRef: String?, val name: String, val gist: String?, val progress: String,
    val stages: List<StageRecord>, val workerCount: Int, val finishedCount: Int, val brokeCount: Int,
    val launchTime: Long, val closeTime: Long?, val units: Long?, val callCount: Int?,
) {
    /** Whether the workflow is still running ([progress] is `"in_flight"`). */
    val inFlight: Boolean get() = progress == "in_flight"
}

/** One phase of a workflow. */
@Immutable
data class StageRecord(val heading: String, val subline: String?)

/** A prompt waiting to be sent to the agent (queued or held), with its attached [documents]. */
@Immutable
data class UpcomingRecord(val ref: String, val content: String, val documents: List<Enclosure>, val moment: Long, val sendRef: String?, val editing: Boolean = false)

/** Queued prompts that didn't reach the agent; [cameBack] when they were handed back to the person. */
@Immutable
data class Returned(val cameBack: Boolean, val drafts: List<Draft>) {
    /** One unsent prompt. */
    @Immutable
    data class Draft(val content: String, val sendRef: String?)
}

/** The terminal a session is linked to, with the window counts on the computer ([computerCols]) and on phones ([handsetCols]). */
@Immutable
data class TtyLine(val ref: String, val computerCols: Int, val handsetCols: Int)

/** What the agent's terminal shows instead of its input box, to be answered with buttons. */
@Immutable
data class Dialog(
    val ref: String, val heading: String?, val mainText: List<String>, val alternatives: List<Choice>,
    val caret: Int, val beyondShown: Boolean, val backOut: Boolean, val alternate: Alternate?,
    val permission: Permission? = null,
    val steps: Steps? = null,
    val submit: Int? = null,
    val shownAt: Long? = null,
) {
    /** Whether this menu is a checklist (some option has a check state). */
    val checklist: Boolean get() = alternatives.any { it.checked != null }

    /** The steps of a multi-step form, and which have been answered. */
    @Immutable
    data class Steps(val labels: List<String>, val answered: List<Boolean>)

    /** One option of the menu. */
    @Immutable
    data class Choice(val caption: String, val subline: String?, val selected: Boolean, val checked: Boolean? = null)

    /** An alternative answer typed rather than chosen. */
    @Immutable
    data class Alternate(val submitKey: String, val field: String, val caption: String)

    /** The permission the menu asks for. */
    @Immutable
    data class Permission(val tool: String?, val command: String?, val question: String, val why: Why? = null)
}

/** One hunk of a diff. */
@Immutable
data class ChunkRecord(val beforeFrom: Int, val beforeLength: Int, val afterFrom: Int, val afterLength: Int, val textRows: List<String>)

/** A file's diff, as a tool event shows it. */
@Immutable
data class PatchRecord(val location: String, val linesIn: Int, val linesOut: Int, val chunks: List<ChunkRecord>)

/**
 * One entry of a session's transcript. [stamp] is in epoch milliseconds; when the server sent none, it is
 * the time it was read and [tsGuessed] is `true` (good for ordering, never shown as a time).
 */
@Immutable
sealed interface PostRecord {
    val ref: String
    val stamp: Long
    val tsGuessed: Boolean

    /** What the person sent, with attached [documents] and, for a command, the [slashCall] run. */
    @Immutable
    data class Mine(
        override val ref: String, override val stamp: Long, val content: String,
        val documents: List<Enclosure> = emptyList(),
        val slashCall: ShortcutCall? = null,
        val sendRef: String? = null,
        override val tsGuessed: Boolean = false,
    ) : PostRecord

    /** The agent's reply text, possibly still coming ([stillComing]). */
    @Immutable
    data class Reply(override val ref: String, override val stamp: Long, val content: String, val stillComing: Boolean, override val tsGuessed: Boolean = false) : PostRecord

    /** The agent thought, for [letterCount] characters. */
    @Immutable
    data class Musing(override val ref: String, override val stamp: Long, val letterCount: Int, override val tsGuessed: Boolean = false) : PostRecord

    /** A tool call and its outcome; [chart] is the chart it drew, if the server sent one. */
    @Immutable
    data class Call(
        override val ref: String, override val stamp: Long,
        val callRef: String?, val name: String, val gist: String?, val toolArgs: Map<String, String>,
        val progress: String, val printout: String?, val exitStatus: Int?, val tookMs: Long?, val patch: PatchRecord?, val location: String?,
        override val tsGuessed: Boolean = false,
        val chart: WChart? = null,
    ) : PostRecord

    /** An approval asked for, and how it was resolved. */
    @Immutable
    data class Permit(override val ref: String, override val stamp: Long, val permitRef: String, val gist: String?, val settledAs: String?, override val tsGuessed: Boolean = false) : PostRecord

    /** The end of a turn. */
    @Immutable
    data class RoundEnd(
        override val ref: String, override val stamp: Long,
        val success: Boolean, val tookMs: Long?, val dollars: Double?, val rounds: Int?, val trouble: String?,
        override val tsGuessed: Boolean = false,
    ) : PostRecord

    /**
     * A note from the server; [slashCall] is the id of the user event whose command output this is.
     * [haltedBy] says who stopped the turn on a stopped-turn notice (`person`, `other_chat`, `claude_code`,
     * `unclear`, or a newer word, kept as sent); null on every other notice.
     */
    @Immutable
    data class Alert(
        override val ref: String, override val stamp: Long, val content: String, val mood: String,
        val slashCall: String? = null, val notDelivered: Returned? = null, val holdup: String? = null,
        override val tsGuessed: Boolean = false,
        val haltedBy: String? = null,
    ) : PostRecord

    /** An event of a kind this app doesn't know, shown generically. */
    @Immutable
    data class Unrecognised(override val ref: String, override val stamp: Long, val category: String, val content: String?, override val tsGuessed: Boolean = false) : PostRecord
}

/** A question the agent asked before going on (a tool permission, a plan, or questions to answer). */
@Immutable
data class PermitRecord(
    val ref: String, val chatRef: String, val madeTime: Long, val lapseTime: Long?,
    val category: String, val function: String, val gist: String, val toolArgs: Map<String, String>, val cause: String?,
    val canRemember: Boolean,
    val canForChat: Boolean = false,
    val inquiries: List<Inquiry>,
    val proposal: String?,
    val workerRef: String? = null,
    val workerCaption: String? = null,
    val changePairs: List<Pair<String, String>> = emptyList(),
    val autoDeny: Boolean = false,
    val alwaysRules: List<String> = emptyList(),
    val alwaysScope: String? = null,
    val why: Why? = null,
)

/** A usage window: the percentage used and when it resets (epoch ms, 0 when unknown). */
@Immutable
data class Bucket(val percentUsed: Double, val refillTime: Long)

/** The account's usage windows. */
@Immutable
data class AllowanceRecord(val shortWindow: Bucket?, val weeklyWindow: Bucket?, val comesFrom: String, val seenTime: Long?, val perLlm: List<LlmWeekRecord> = emptyList(), val pace: AllowancePace? = null)

/** A project folder on the computer. */
@Immutable
data class Workspace(val location: String, val name: String, val recentTime: Long?, val chatCount: Int)

/** The model names a provider maps each role to. */
@Immutable
data class BackendLlms(val main: String? = null, val opus: String? = null, val sonnet: String? = null, val haiku: String? = null) {
    /** The non-blank names, trimmed (keys `main`, `opus`, `sonnet`, `haiku`); `{}` when there are none. */
    fun asJson(): JSONObject = JSONObject().also { o ->
        putTrimmed(o, "main", main)
        putTrimmed(o, "opus", opus)
        putTrimmed(o, "sonnet", sonnet)
        putTrimmed(o, "haiku", haiku)
    }
}

/** A model provider the agent can use. */
@Immutable
data class BackendInfo(
    val ref: String, val name: String, val category: String, val endpoint: String?, val secretStored: Boolean,
    val llms: BackendLlms, val shipped: Boolean,
    val standing: BackendStatus? = null,
    val credit: Credit? = null,
)

/** A provider's health ([condition] is one of the constants below, or kept as sent). */
@Immutable
data class BackendStatus(val condition: String, val content: String, val beganTime: Long?, val refillTime: Long? = null, val spendCap: Boolean = false) {
    companion object { const val CREDIT_OUT = "credit_out"; const val KEY_REFUSED = "key_refused"; const val CAPPED = "capped"; const val UNREACHABLE_NOW = "unreachable_now" }
}

/** A provider as the person edits it, to be sent to the server. */
@Immutable
data class BackendForm(val name: String, val category: String, val endpoint: String?, val secretKey: String?, val llms: BackendLlms) {
    /** `handle` (name, trimmed), `category` (as is), `endpoint`/`secretKey` only when not blank (trimmed), `llms` always. */
    fun asJson(): JSONObject = JSONObject().also { o ->
        o.put("handle", name.trim())
        o.put("category", category)
        putTrimmed(o, "endpoint", endpoint)
        putTrimmed(o, "secretKey", secretKey)
        o.put("llms", llms.asJson())
    }
}

/** Everything the app loads first. [replaced] maps sessions a rewind replaced, old id to new. */
@Immutable
data class Overview(
    val computer: ComputerFacts, val allowance: AllowanceRecord?, val chats: List<ChatRecord>, val permits: List<PermitRecord>,
    val workspaces: List<Workspace>, val backends: List<BackendInfo>,
    val identity: Identity? = null,
    val localNet: LocalNetFacts? = null,
    val codex: CodexFacts? = null,
    val claude: ClaudeFacts? = null,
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
fun JSONObject.text(key: String): String? = present(this, key)?.toString()

/** A number, or text that is exactly a number, truncated toward zero and clamped to Long's range; else `null`. */
fun JSONObject.bigNumber(key: String): Long? = when (val v = present(this, key)) {
    is Number -> numberToLong(v)
    is String -> textToLong(v)
    else -> null
}

/** [bigNumber] narrowed with `Long.toInt()`. */
fun JSONObject.wholeNumber(key: String): Int? = bigNumber(key)?.toInt()

/** As [bigNumber], but as a Double with its fraction kept; never NaN (infinities are clamped to ±Double.MAX_VALUE). */
fun JSONObject.real(key: String): Double? = when (val v = present(this, key)) {
    is Number -> finiteDouble(v.toDouble())
    is String -> textToDouble(v)
    else -> null
}

/** `true` for JSON true or text equal to "true" ignoring case; `false` otherwise. */
fun JSONObject.flag(key: String): Boolean = when (val v = present(this, key)) {
    is Boolean -> v
    is String -> v.equals("true", ignoreCase = true)
    else -> false
}

/** The value when it is a JSON object, else `null`. */
fun JSONObject.child(key: String): JSONObject? = opt(key) as? JSONObject

/** The value when it is a JSON list, else `null`. */
fun JSONObject.list(key: String): JSONArray? = opt(key) as? JSONArray

/**
 * Each object entry through [f], in order, keeping non-null results. Entries that aren't objects are
 * skipped; an entry whose [f] throws is dropped and the rest are still read. A `null` list gives empty.
 */
inline fun <T> JSONArray?.eachChild(f: (JSONObject) -> T?): List<T> {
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
fun JSONArray?.texts(): List<String> {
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
object Decode {

    // ── Small private readers, in the words of the specification ──

    /** Non-blank text: [text], but `null` when blank. */
    private fun JSONObject.nonBlankText(key: String): String? = text(key)?.takeIf { it.isNotBlank() }

    /** A positive whole number, else `null`. */
    private fun JSONObject.positive(key: String): Long? = bigNumber(key)?.takeIf { it > 0 }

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
            val v = (if (nonBlank) o.nonBlankText(k) else o.text(k)) ?: continue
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

    // ── computer (wire context `Snapshot.mac`, its `latestApk` offer `AppOffer`, its `power` `Battery`) ──

    /** [m] with the offered app build replaced by [app]'s (cleared when it has no `build`). */
    fun withApp(m: ComputerFacts, app: JSONObject?): ComputerFacts {
        val code = app?.wholeNumber("build")
        return m.copy(appBuild = code, appRelease = if (code != null) app.text("release") else null)
    }

    /** The computer the server runs on. */
    fun computer(o: JSONObject): ComputerFacts {
        val app = o.child("latestApk")
        return ComputerFacts(
            ref = o.text("ref") ?: "",
            name = o.text("handle") ?: "Mac",
            release = o.text("release"),
            claudeRelease = o.text("claudeRelease"),
            workspacesBase = o.text("workspacesBase"),
            appBuild = app?.wholeNumber("build"),
            appRelease = app?.text("release"),
            power = power(o.child("power")),
            os = if (o.text("os") == "linux") Computer.LINUX else Computer.DARWIN,
            browseOutsideWorkspaces = o.child("browsing")?.flag("openBeyondWorkspaces"),
            update = ServerUpdate.parse(o.child("upgrade")),
            debug = ServerDebug.parse(o.child("tracing")),
            missingFeatures = textMap(o.child("missingFeatures"), nonBlank = false),
        )
    }

    /** The computer's battery; `null` without one (no number `charge`). */
    fun power(o: JSONObject?): Power? {
        if (o == null) return null
        val pct = o.real("charge") ?: return null
        val rounded = kotlin.math.floor(pct + 0.5).coerceIn(0.0, 100.0).toInt()
        return Power(
            charge = rounded,
            plugged = o.flag("plugged"),
            onMains = o.flag("onMains"),
            runtimeLeft = o.wholeNumber("runtimeLeft")?.takeIf { it >= 0 },
        )
    }

    // ── chats (wire context `Session` and its `Session.*` parts) ──

    /** One session. Throws [JSONException] without a text `ref`. */
    fun chat(o: JSONObject): ChatRecord {
        val id = o.required("ref")
        val cwd = o.text("workFolder") ?: ""
        val createdAt = o.bigNumber("madeTime")
        return ChatRecord(
            ref = id,
            heading = o.text("heading") ?: "",
            workFolder = cwd,
            workspaceName = o.nonBlankText("workspaceName") ?: lastPart(cwd).ifBlank { "~" },
            startedIn = o.text("startedIn") ?: "this_app",
            condition = o.text("condition") ?: "resting",
            backendRef = o.text("backendRef"),
            llm = o.text("llm"),
            askMode = o.text("askMode") ?: "default",
            madeTime = createdAt ?: 0L,
            recentTime = o.bigNumber("recentTime") ?: createdAt ?: 0L,
            latestWords = o.text("latestWords"),
            busyWith = o.text("busyWith"),
            openPermitRefs = o.list("openPermitRefs").texts(),
            pausedAway = o.flag("pausedAway"),
            contextUsedPercent = o.real("contextUsedPercent"),
            dollars = o.real("dollars"),
            waitingCount = o.wholeNumber("waitingCount") ?: 0,
            tty = o.child("tty")?.let { t -> t.text("ref")?.let { TtyLine(it, t.wholeNumber("computerCols") ?: 0, t.wholeNumber("handsetCols") ?: 0) } },
            dialog = o.child("dialog")?.let(::menu),
            loginScreen = o.flag("loginScreen"),
            upcoming = o.list("upcoming").eachChild(::queued),
            busyWorkerCount = o.wholeNumber("busyWorkerCount") ?: 0,
            shellsRunning = o.wholeNumber("shellsRunning") ?: 0,
            monitorsRunning = o.wholeNumber("monitorsRunning") ?: 0,
            heldUp = try { holdUp(o.child("heldUp")) } catch (e: Exception) { null },
            canSkipAsking = o.trueUnlessFalse("canSkipAsking"),
            closedBy = o.nonBlankText("closedBy"),
            canOpenFolder = o.trueUnlessFalse("canOpenFolder"),
            beyondWorkspaces = o.flag("beyondWorkspaces"),
            engine = o.nonBlankText("engine") ?: EngineKind.CLAUDE,
            movedFrom = o.nonBlankText("movedFrom"),
            movedTo = o.nonBlankText("movedTo"),
            agentJob = o.nonBlankText("runsAsJob"),
            agentRunning = if (o.has("engineBusy")) o.flag("engineBusy") else null,
            agentOutdated = o.child("engineOutdated")?.let { a ->
                val runs = a.nonBlankText("tally")
                val installed = a.nonBlankText("present")
                if (runs != null && installed != null) OutdatedClaude(runs, installed) else null
            },
            died = o.opt("died") is JSONObject,
            question = o.nonBlankText("inquiry"),
            questionText = o.nonBlankText("inquiryWords"),
            blockedCalls = o.wholeNumber("blockedCalls") ?: 0,
            held = o.list("parked").eachChild(::queued),
            queueEdit = o.flag("upcomingEdit"),
            removeLeavesOpen = o.flag("removeLeavesOpen"),
            effort = o.nonBlankText("depth"),
            turnStartedAt = o.positive("roundLaunchTime"),
            todo = o.child("todo")?.let(::todo),
            turn = o.child("round")?.let(::turn),
            verb = verb(o.opt("verb")),
            reviewPrs = reviewPrs(o.opt("reviewPrCount")),
            isolation = Isolation.read(o.opt("isolation")),
            pendingHeading = (o.opt("pendingHeading") as? String)?.takeIf { it.isNotBlank() },
        )
    }

    /** Pull requests waiting for review: a JSON number that is a whole number from 1 to Int.MAX_VALUE, else 0. */
    private fun reviewPrs(v: Any?): Int {
        val n = v as? Number ?: return 0
        val whole: Long = when (n) {
            is Long, is Int, is Short, is Byte -> n.toLong()
            else -> {
                val d = n.toDouble()
                if (d.isNaN() || d.isInfinite() || d != Math.floor(d) || d < 1.0 || d > Int.MAX_VALUE.toDouble()) return 0
                d.toLong()
            }
        }
        return if (whole in 1..Int.MAX_VALUE.toLong()) whole.toInt() else 0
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
        val total = t.wholeNumber("count") ?: 0
        if (total <= 0) return null
        return TodoNow(t.nonBlankText("ongoing"), (t.wholeNumber("finishedCount") ?: 0).coerceIn(0, total), total)
    }

    private fun turn(t: JSONObject): TurnNow = TurnNow(
        waitedMs = (t.bigNumber("waitedMs") ?: 0L).coerceAtLeast(0L),
        waitingSince = t.positive("waitingSince"),
        tokens = t.positive("units"),
        step = t.child("currentTool")?.let { s ->
            s.positive("launchTime")?.let { startedAt ->
                TurnStep(s.text("function") ?: "", s.nonBlankText("invocation"), startedAt, (s.wholeNumber("inFlight") ?: 0).coerceAtLeast(0))
            }
        },
    )

    /** A queued (`upcoming`) or held (`parked`) prompt; `null` without a text `ref` (a blank one is kept). */
    private fun queued(q: JSONObject): UpcomingRecord? {
        val id = q.text("ref") ?: return null
        return UpcomingRecord(
            ref = id,
            content = q.text("content") ?: "",
            documents = q.list("documents").eachChild(::enclosure),
            moment = q.bigNumber("moment") ?: 0L,
            sendRef = q.nonBlankText("sendRef"),
            editing = q.flag("openForChange"),
        )
    }

    /** A terminal menu (`dialog`); `null` without a text `ref`, a list `alternatives` or at least 2 usable options. */
    private fun menu(m: JSONObject): Dialog? {
        val id = m.text("ref") ?: return null
        val entries = m.list("alternatives") ?: return null
        val options = entries.eachChild { e ->
            val label = e.text("caption") ?: return@eachChild null
            Dialog.Choice(
                caption = label,
                subline = e.text("subline"),
                selected = e.flag("selected"),
                checked = if (present(e, "ticked") == null) null else e.flag("ticked"),
            )
        }
        if (options.size < 2) return null
        return Dialog(
            ref = id,
            heading = m.text("heading"),
            mainText = m.list("mainText").texts(),
            alternatives = options,
            caret = m.wholeNumber("caret") ?: 0,
            beyondShown = m.flag("beyondShown"),
            backOut = m.flag("backOut"),
            alternate = m.child("alternate")?.let { a ->
                val enter = a.text("submitKey")
                val key = a.text("field")
                val label = a.text("caption")
                if (enter != null && key != null && label != null) Dialog.Alternate(enter, key, label) else null
            },
            permission = m.child("permission")?.let { p ->
                p.text("inquiry")?.let { q -> Dialog.Permission(p.text("function"), p.nonBlankText("invocation"), q, Why.wire(p.child("because"))) }
            },
            steps = m.child("pages")?.let { s ->
                val labels = s.list("captions").texts()
                if (labels.isEmpty()) null
                else {
                    val answered = s.list("repliedTo")
                    Dialog.Steps(labels, labels.indices.map { i ->
                        when (val v = answered?.opt(i)) {
                            is Boolean -> v
                            is String -> v.equals("true", ignoreCase = true)
                            else -> false
                        }
                    })
                }
            },
            submit = m.wholeNumber("submit")?.takeIf { it in options.indices },
            shownAt = m.bigNumber("appearTime"),
        )
    }

    /** Why a session is held up (wire context `Session.blocked`); `null` without a non-blank `cause`. */
    fun holdUp(o: JSONObject?): HoldUp? {
        if (o == null) return null
        val kind = o.nonBlankText("cause") ?: return null
        return HoldUp(kind, o.text("content") ?: "", o.positive("refillTime"), o.positive("wakeTime"), BackendDecode.pickUp(o.child("pickUp")))
    }

    // ── identity (wire context `Account`) ──

    /** The agent's sign-in and plan; every field has a default, so this never fails. */
    fun identity(o: JSONObject): Identity = Identity(
        condition = o.text("condition") ?: "fine",
        backendRef = o.text("backendRef") ?: "anthropic",
        tier = o.text("tier"),
        cap = o.child("cap")?.let { l ->
            Identity.Cap(
                bucket = l.text("bucket") ?: "short_window",
                caption = l.nonBlankText("caption"),
                refillTime = l.positive("refillTime"),
                wakeTime = l.positive("wakeTime"),
                onCredits = l.flag("onCredits"),
            )
        },
        cause = o.text("cause"),
        content = o.nonBlankText("content"),
        beganTime = o.bigNumber("beganTime"),
        chatRef = o.nonBlankText("chatRef"),
        verifiedTime = o.bigNumber("verifiedTime"),
        signinFlow = o.child("signinFlow")?.let { l ->
            Identity.Signin(
                condition = l.text("condition") ?: "launching",
                link = l.text("link")?.takeIf { it.startsWith("https://") || it.startsWith("http://") },
                onComputer = l.text("place") == "computer",
                trouble = l.nonBlankText("trouble"),
                console = l.text("signinWay") == "console",
            )
        },
        loginExpiresAt = o.positive("accessLapseTime"),
    )

    // ── workers, shells, pipelines (wire contexts `Agent`, `Shell`, `Workflow`) ──

    /** A sub-agent; `null` without a non-blank `ref`. */
    fun worker(o: JSONObject): WorkerRecord? {
        val id = o.nonBlankText("ref") ?: return null
        val startedAt = o.bigNumber("launchTime") ?: 0L
        return WorkerRecord(
            ref = id,
            chatRef = o.text("chatRef") ?: "",
            callRef = o.text("callRef"),
            parentWorkerRef = o.text("parentWorkerRef"),
            pipelineRef = o.text("pipelineRef"),
            stage = o.nonBlankText("stage"),
            caption = o.nonBlankText("caption") ?: o.text("variety") ?: "agent",
            variety = o.nonBlankText("variety") ?: "agent",
            llm = o.text("llm"),
            detached = o.flag("detached"),
            progress = o.text("progress") ?: "in_flight",
            busyWith = o.nonBlankText("busyWith"),
            launchTime = startedAt,
            closeTime = o.bigNumber("closeTime"),
            recentTime = o.bigNumber("recentTime") ?: startedAt,
            units = o.bigNumber("units"),
            callCount = o.wholeNumber("callCount"),
            finalWords = o.nonBlankText("finalWords"),
        )
    }

    /** A background command or monitor; `null` without a non-blank `ref`. */
    fun shell(o: JSONObject): WShell? {
        val id = o.nonBlankText("ref") ?: return null
        return WShell(
            id = id,
            sessionId = o.text("chatRef") ?: "",
            monitor = o.text("category") == "monitor",
            command = o.nonBlankText("invocation"),
            description = o.nonBlankText("about"),
            status = o.text("progress") ?: "unclear",
            startedAt = o.bigNumber("launchTime") ?: 0L,
            endedAt = o.bigNumber("closeTime"),
            exitCode = o.wholeNumber("exitStatus"),
        )
    }

    /** A workflow run; `null` without a non-blank `ref`. */
    fun pipeline(o: JSONObject): PipelineRecord? {
        val id = o.nonBlankText("ref") ?: return null
        return PipelineRecord(
            ref = id,
            chatRef = o.text("chatRef") ?: "",
            callRef = o.text("callRef"),
            name = o.nonBlankText("handle") ?: "workflow",
            gist = o.nonBlankText("gist"),
            progress = o.text("progress") ?: "in_flight",
            stages = o.list("stages").eachChild { p -> p.nonBlankText("heading")?.let { StageRecord(it, p.nonBlankText("subline")) } },
            workerCount = o.wholeNumber("workerCount") ?: 0,
            finishedCount = o.wholeNumber("finishedCount") ?: 0,
            brokeCount = o.wholeNumber("brokeCount") ?: 0,
            launchTime = o.bigNumber("launchTime") ?: 0L,
            closeTime = o.bigNumber("closeTime"),
            units = o.bigNumber("units"),
            callCount = o.wholeNumber("callCount"),
        )
    }

    // ── posts (wire context `Event`) ──

    /** One transcript entry. Throws [JSONException] without a text `ref`. */
    fun post(o: JSONObject): PostRecord {
        val id = o.required("ref")
        val sent = o.bigNumber("stamp")
        val ts = sent ?: System.currentTimeMillis()
        val guessed = sent == null
        return when (val kind = o.text("category")) {
            "user" -> PostRecord.Mine(
                ref = id, stamp = ts,
                content = o.text("content") ?: "",
                documents = o.list("documents").eachChild(::enclosure),
                slashCall = o.child("slashCall")?.let { c -> try { commandRun(c) } catch (e: Exception) { null } },
                sendRef = o.nonBlankText("sendRef"),
                tsGuessed = guessed,
            )
            "assistant" -> PostRecord.Reply(id, ts, o.text("content") ?: "", o.flag("stillComing"), guessed)
            "reasoning" -> PostRecord.Musing(id, ts, o.wholeNumber("letterCount") ?: 0, guessed)
            "call" -> PostRecord.Call(
                ref = id, stamp = ts,
                callRef = o.text("callRef"),
                name = o.text("handle") ?: "Tool",
                gist = o.text("gist"),
                toolArgs = flatInput(o.child("toolArgs")),
                progress = o.text("progress") ?: "finished",
                printout = o.text("printout"),
                exitStatus = o.wholeNumber("exitStatus"),
                tookMs = o.bigNumber("tookMs"),
                patch = o.child("patch")?.let(::diff),
                location = o.text("location"),
                tsGuessed = guessed,
                chart = o.child("graph")?.let { c -> try { WChart.read(c) } catch (e: Exception) { null } },
            )
            "permit" -> PostRecord.Permit(id, ts, o.text("permitRef") ?: "", o.text("gist"), o.text("settledAs"), guessed)
            "outcome_text" -> PostRecord.RoundEnd(
                ref = id, stamp = ts,
                success = o.trueUnlessFalse("success"),
                tookMs = o.bigNumber("tookMs"),
                dollars = o.real("dollars"),
                rounds = o.wholeNumber("rounds"),
                trouble = o.text("trouble"),
                tsGuessed = guessed,
            )
            "heads_up" -> PostRecord.Alert(
                ref = id, stamp = ts,
                content = o.text("content") ?: "",
                mood = o.text("mood") ?: "plain",
                slashCall = (o.opt("slashCall") as? String)?.takeIf { it.isNotBlank() },
                notDelivered = o.child("notDelivered")?.let { u -> try { unsent(u) } catch (e: Exception) { null } },
                holdup = o.nonBlankText("holdup"),
                tsGuessed = guessed,
                haltedBy = (o.opt("haltedBy") as? String)?.takeIf { it.isNotBlank() },
            )
            else -> PostRecord.Unrecognised(id, ts, kind ?: "?", o.text("content") ?: o.text("gist"), guessed)
        }
    }

    /** A user event's `slashCall` (wire context `Command`). */
    private fun commandRun(c: JSONObject): ShortcutCall? {
        val name = c.nonBlankText("handle") ?: return null
        return ShortcutCall(name = name, arguments = c.text("arguments")?.trim() ?: "", category = c.text("category") ?: "local")
    }

    /** A tool event's `patch` (wire contexts `Diff`, `Diff.hunks`). */
    private fun diff(d: JSONObject): PatchRecord = PatchRecord(
        location = d.text("location") ?: "",
        linesIn = d.wholeNumber("linesIn") ?: 0,
        linesOut = d.wholeNumber("linesOut") ?: 0,
        chunks = d.list("chunks").eachChild { h ->
            ChunkRecord(h.wholeNumber("beforeFrom") ?: 0, h.wholeNumber("beforeLength") ?: 0, h.wholeNumber("afterFrom") ?: 0, h.wholeNumber("afterLength") ?: 0, h.list("textRows").texts())
        },
    )

    /** A notice's `notDelivered` (wire contexts `Unsent`, `Unsent.prompts`). */
    private fun unsent(u: JSONObject): Returned = Returned(
        cameBack = u.text("cause") == "handed_back",
        drafts = u.list("drafts").eachChild { p -> Returned.Draft(p.text("content") ?: "", p.nonBlankText("sendRef")) },
    )

    // ── permits (wire context `Approval`) ──

    /** A question the agent asked. Throws [JSONException] without a text `ref`. */
    fun permit(o: JSONObject): PermitRecord {
        val id = o.required("ref")
        val input = o.child("toolArgs")
        return PermitRecord(
            ref = id,
            chatRef = o.text("chatRef") ?: "",
            madeTime = o.bigNumber("madeTime") ?: System.currentTimeMillis(),
            lapseTime = o.bigNumber("lapseTime"),
            category = o.text("category") ?: "call",
            function = o.text("function") ?: "Tool",
            gist = o.text("gist") ?: "",
            toolArgs = flatInput(input),
            cause = o.nonBlankText("cause"),
            canRemember = o.flag("canRemember"),
            canForChat = o.flag("canForChat"),
            inquiries = o.list("inquiries").eachChild { q ->
                Inquiry(
                    inquiry = q.text("inquiry") ?: "",
                    chip = q.text("chip") ?: "",
                    pickMany = q.flag("pickMany"),
                    alternatives = q.list("alternatives").eachChild { op -> Inquiry.Choice(op.text("caption") ?: "", op.nonBlankText("about")) },
                )
            },
            proposal = o.text("proposal"),
            workerRef = o.nonBlankText("workerRef"),
            workerCaption = o.nonBlankText("workerCaption"),
            changePairs = input?.list("edits").eachChild { e -> (e.text("old_string") ?: "") to (e.text("new_string") ?: "") },
            autoDeny = o.flag("autoDeny"),
            alwaysRules = o.list("alwaysRules").let { a ->
                if (a == null) emptyList()
                else (0 until a.length()).mapNotNull { i -> (a.opt(i) as? String)?.takeIf { it.isNotBlank() } }
            },
            alwaysScope = o.nonBlankText("alwaysScope"),
            why = Why.wire(o.child("because")),
        )
    }

    // ── allowance (wire contexts `Usage`, `Window`, `Usage.rate`) ──

    /** The account's usage windows; `null` when [o] is `null`. */
    fun allowance(o: JSONObject?): AllowanceRecord? {
        if (o == null) return null
        return AllowanceRecord(
            shortWindow = window(o.child("shortWindow")),
            weeklyWindow = window(o.child("weeklyWindow")),
            comesFrom = o.text("comesFrom") ?: "nothing",
            seenTime = o.bigNumber("seenTime"),
            perLlm = LlmWeeks.decode(o.list("perLlm")),
            pace = o.child("pace")?.let { r -> AllowancePace(r.real("shortWindow")?.toFloat(), r.real("weeklyWindow")?.toFloat()) },
        )
    }

    private fun window(w: JSONObject?): Bucket? {
        if (w == null) return null
        val pct = w.real("percentUsed") ?: return null
        return Bucket(pct, w.bigNumber("refillTime") ?: 0L)
    }

    // ── workspaces, backends, shortcuts, enclosures ──

    /** A project folder (wire context `Project`). Throws [JSONException] without a text `location`. */
    fun workspace(o: JSONObject): Workspace {
        val path = o.required("location")
        return Workspace(path, o.text("handle") ?: lastPart(path), o.bigNumber("recentTime"), o.wholeNumber("chatCount") ?: 0)
    }

    /** A model provider (wire context `Provider`). Throws [JSONException] without a text `ref`. */
    fun backend(o: JSONObject): BackendInfo {
        val id = o.required("ref")
        val m = o.child("llms")
        return BackendInfo(
            ref = id,
            name = o.text("handle") ?: id,
            category = o.text("category") ?: "self_hosted",
            endpoint = o.text("endpoint"),
            secretStored = o.flag("secretStored"),
            llms = BackendLlms(m?.text("main"), m?.text("opus"), m?.text("sonnet"), m?.text("haiku")),
            shipped = o.flag("shipped"),
            standing = BackendDecode.health(o.child("standing")),
            credit = BackendDecode.credit(o.child("credit")),
        )
    }

    /**
     * A project's "/" command list (wire context `GET /v1/commands answer`). An entry's `connector`
     * (the MCP server it comes from) and its `connectorPrompt` (an MCP prompt's own name) are each read
     * on their own, only when the value is a non-blank JSON string; anything else is `null`.
     */
    fun shortcuts(o: JSONObject): List<Shortcut> = o.list("shortcuts").eachChild { c ->
        val name = c.nonBlankText("handle") ?: return@eachChild null
        Shortcut(
            name = name,
            about = c.text("about") ?: "",
            argsHint = c.text("argHint") ?: "",
            otherNames = c.list("otherNames").texts(),
            stock = c.flag("stock"),
            terminal = c.flag("inTty"),
            connector = (c.opt("connector") as? String)?.takeIf { it.isNotBlank() },
            connectorPrompt = (c.opt("connectorPrompt") as? String)?.takeIf { it.isNotBlank() },
        )
    }

    /** A file the person attached (wire context `Attachment`); `null` without a text `location`. */
    fun enclosure(o: JSONObject): Enclosure? {
        val path = o.text("location") ?: return null
        return Enclosure(path, o.text("handle") ?: path.substringAfterLast('/'), o.text("mediaType"), o.bigNumber("byteCount") ?: 0L)
    }

    // ── overview (wire context `Snapshot`) ──

    /** Everything the app loads first. Malformed list entries are dropped. */
    fun overview(o: JSONObject): Overview = Overview(
        computer = computer(o.child("computer") ?: JSONObject()),
        allowance = allowance(o.child("allowance")),
        chats = o.list("chats").eachChild(::chat),
        permits = o.list("permits").eachChild(::permit),
        workspaces = o.list("workspaces").eachChild(::workspace),
        backends = o.list("backends").eachChild(::backend),
        identity = o.child("identity")?.let { a -> try { identity(a) } catch (e: Exception) { null } },
        localNet = LocalNetFacts.read(o.child("localNet")),
        codex = try { CodexDecode.facts(o.child("codex")) } catch (e: Exception) { null },
        claude = try { ClaudeFacts.read(o.child("claude")) } catch (e: Exception) { null },
        replaced = textMap(o.child("supersededBy"), nonBlank = true),
    )
}
