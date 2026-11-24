package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/**
 * One thing Claude Code's `/status` says is wrong (docs/PROTOCOL.md, "ClaudeStatus"). [file] is the file it's about when
 * the server could tell; [subject] is what Claude Code put before the message (a path, `/name`, `Keybindings`); [message]
 * is Claude Code's own words.
 */
@Immutable
data class StatusProblem(val file: String?, val subject: String?, val message: String)

/** How Claude Code is signed in: the kind and Claude Code's words for where it comes from. Never a key or a token. */
@Immutable
data class StatusSignIn(val kind: String, val label: String?, val value: String?) {
    companion object {
        const val SUBSCRIPTION = "plan_signin"
        const val NONE = "nothing"
    }
}

/**
 * Claude Code's own `/status` on one server, read there on a client's ask (docs/DECISIONS.md, "Claude Code's status on
 * each server's page"). [at] null: never read, and the facts are empty. [error]: the last try failed, in the server's
 * words; the facts are then the last good read's. [problemsShown] false: this version of Claude Code doesn't list
 * problems, so an empty list says nothing.
 */
@Immutable
data class ClaudeStatus(
    val installed: Boolean,
    val at: Long?,
    val error: String?,
    val reading: Boolean,
    val version: String?,
    val signIn: StatusSignIn?,
    val model: String?,
    val settingSources: List<String>,
    val mcp: String?,
    val memory: String?,
    val problemsShown: Boolean,
    val problems: List<StatusProblem>,
    val moreProblems: Int,
    val rows: List<Pair<String, String>>,
) {
    val read: Boolean get() = at != null
    val hasProblems: Boolean get() = problems.isNotEmpty() || moreProblems > 0
    val problemCount: Int get() = problems.size + moreProblems

    /** What a dismissed notice is kept against: it comes back when the problems change. */
    val problemsKey: String
        get() = buildString {
            append(moreProblems)
            for (p in problems) append('\n').append(p.file ?: p.subject ?: "").append('\t').append(p.message)
        }.hashCode().toUInt().toString(16)

    companion object {
        fun wire(o: JSONObject) = ClaudeStatus(
            installed = o.bool("present"),
            at = o.long("moment"),
            error = o.str("trouble"),
            reading = o.bool("busyChecking"),
            version = o.str("release"),
            signIn = o.obj("signIn")?.let { s -> StatusSignIn(s.str("category") ?: StatusSignIn.NONE, s.str("caption"), s.str("setTo")) },
            model = o.str("llm"),
            settingSources = o.arr("settingSources").strings(),
            mcp = o.str("mcp"),
            memory = o.str("instructionFiles"),
            problemsShown = o.bool("problemsShown"),
            problems = o.arr("problems").mapObjects { p ->
                val message = p.str("sentence") ?: return@mapObjects null
                StatusProblem(p.str("document"), p.str("about"), message)
            },
            moreProblems = o.int("moreProblems") ?: 0,
            rows = o.arr("fields").mapObjects { r ->
                val label = r.str("caption") ?: return@mapObjects null
                label to (r.str("setTo") ?: "")
            },
        )
    }
}

/** Claude Code's `/status` on [this] hub's server: a read a few minutes old, or a fresh one. An older server: [AgentSettingsTooOld]. */
suspend fun Hub.claudeStatus(): Result<ClaudeStatus> =
    agentExt("GET", "/api/engines/health-report" + McpWire.query("engine" to AgentSettingsReply.CLAUDE), slow = true).map(ClaudeStatus::wire)

/** Reads Claude Code's `/status` again now (the server answers from a read only seconds old). */
suspend fun Hub.readClaudeStatus(): Result<ClaudeStatus> =
    agentExt("POST", "/api/engines/health-report/refresh", JSONObject().put("engine", AgentSettingsReply.CLAUDE), slow = true).map(ClaudeStatus::wire)

/**
 * What this device last heard of each server's `/status`, for its page in Settings and Home's notice. Compose state:
 * whatever reads it composes again when it changes. Kept for as long as the process lives.
 */
object ClaudeStatusBook {
    /** One server's: the last answer, the last failure in words, an older server, a read under way, and when it was asked. */
    @Immutable
    data class Entry(
        val status: ClaudeStatus? = null,
        val failure: String? = null,
        val tooOld: Boolean = false,
        val loading: Boolean = false,
        val askedAt: Long = 0L,
    )

    /** How often Home asks for a server's status by itself, at most: the server keeps each read 5 minutes. */
    const val HOME_EVERY_MS = 30L * 60_000

    private var entries: Map<String, Entry> by mutableStateOf(emptyMap())

    /** Which server [hub] is: a paired one's id; a test's hub names its own here. */
    var keyOf: (Hub) -> String = { (it as? LiveHub)?.serverId ?: it.mac.name }

    fun of(hub: Hub): Entry? = entries[keyOf(hub)]

    /** Home may ask for [hub]'s status: never asked, or not for [HOME_EVERY_MS], and nothing under way. */
    fun due(hub: Hub, now: Long): Boolean {
        val e = of(hub) ?: return true
        return !e.loading && now - e.askedAt >= HOME_EVERY_MS
    }

    /** Asks [hub]'s server, [fresh] for Read again; keeps what it answers. [failed] gives a failure's words. */
    suspend fun look(hub: Hub, fresh: Boolean, now: Long, failed: (Throwable) -> String): Result<ClaudeStatus> {
        val key = keyOf(hub)
        entries = entries + (key to (entries[key] ?: Entry()).copy(loading = true, askedAt = now))
        val r = if (fresh) hub.readClaudeStatus() else hub.claudeStatus()
        val before = entries[key] ?: Entry()
        entries = entries + (key to r.fold(
            onSuccess = { before.copy(status = it, failure = null, tooOld = false, loading = false) },
            onFailure = { e -> before.copy(failure = failed(e), tooOld = e is AgentSettingsTooOld, loading = false) },
        ))
        return r
    }

    /** Tests: [entry] as [hub]'s, or forget everything. */
    fun put(hub: Hub, entry: Entry) {
        entries = entries + (keyOf(hub) to entry)
    }

    fun forget() {
        entries = emptyMap()
    }
}
