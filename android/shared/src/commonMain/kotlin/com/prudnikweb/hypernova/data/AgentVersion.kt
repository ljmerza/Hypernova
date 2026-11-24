package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONObject

/**
 * An agent's update, running or finished (docs/PROTOCOL.md, "AgentVersion"). [message] is the server's plain words for how it
 * ended, from the version read back after it, so it's what to believe. [output] is the updater's own last lines, scrubbed.
 */
@Immutable
data class AgentUpdateJob(
    val state: String,
    val from: String? = null,
    val to: String? = null,
    val message: String? = null,
    val output: List<String> = emptyList(),
) {
    val running get() = state == RUNNING
    companion object {
        const val RUNNING = "in_flight"
        const val UPDATED = "updated"
        const val UNCHANGED = "as_before"
        const val FAILED = "broke"
        fun wire(o: JSONObject) = AgentUpdateJob(
            state = o.str("condition") ?: FAILED,
            from = o.str("oldRelease"),
            to = o.str("toward"),
            message = o.str("sentence"),
            output = o.arr("printout")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty(),
        )
    }
}

/**
 * Claude Code or Codex on one server: what's installed and, after a check, what's newest and whether it can update from
 * here (docs/PROTOCOL.md, "Updating an agent"). The sentences are the server's, so the app holds no copy of what each install
 * kind can do. Each hub answers for its own server.
 */
@Immutable
data class AgentVersion(
    val installed: Boolean,
    val version: String? = null,
    /** Sessions on this server that aren't over, for the confirm. */
    val running: Int = 0,
    /** How it was installed, in words; null before a check. */
    val words: String? = null,
    val channel: String? = null,
    /** It also keeps itself up to date; null when that isn't known. */
    val autoUpdates: Boolean? = null,
    val latest: String? = null,
    val checkedAt: Long? = null,
    /** Why a check couldn't say what's newest. */
    val problem: String? = null,
    val newer: Boolean = false,
    val canUpdate: Boolean = false,
    /** Why it can't update from here. */
    val why: String? = null,
    /** What to run at a terminal instead. Only for a person: nothing here runs it. */
    val command: String? = null,
    /** What an update does to what's running; said on the confirm. */
    val effect: String? = null,
    /** What else the confirm has to say: a Codex past what this server was checked with, a network disk. */
    val warning: String? = null,
    val job: AgentUpdateJob? = null,
) {
    val updating get() = job?.running == true
    companion object {
        fun wire(o: JSONObject) = AgentVersion(
            installed = o.bool("present"),
            version = o.str("release"),
            running = o.int("inFlight") ?: 0,
            words = o.str("phrase"),
            channel = o.str("track"),
            autoUpdates = if (o.has("selfUpgrades") && !o.isNull("selfUpgrades")) o.bool("selfUpgrades") else null,
            latest = o.str("latest"),
            checkedAt = o.long("verifiedTime"),
            problem = o.str("issue"),
            newer = o.bool("newer"),
            canUpdate = o.bool("canUpgrade"),
            why = o.str("because"),
            command = o.str("invocation"),
            effect = o.str("effect"),
            warning = o.str("caution"),
            job = o.obj("chore")?.let(AgentUpdateJob::wire),
        )
    }
}

/**
 * A newer version of an agent that the server's last check found, the daily one or a tap's (the snapshot's `claude.update` and
 * `codex.update`, docs/PROTOCOL.md). It's only news: nothing updates until someone confirms, as on the Version section.
 * [command] is what to run at a terminal when it can't update from here; [updating]: an update runs on the server now.
 */
@Immutable
data class AgentUpdateNotice(val latest: String, val canUpdate: Boolean, val command: String? = null, val updating: Boolean = false) {
    companion object {
        /** Null for none, and from an older server, which doesn't send it. */
        fun wire(o: JSONObject?): AgentUpdateNotice? {
            val latest = o?.str("latest")?.takeIf { it.isNotBlank() } ?: return null
            return AgentUpdateNotice(latest, o.bool("canUpgrade"), o.str("invocation")?.takeIf { it.isNotBlank() }, o.bool("updating"))
        }
    }
}

/** Any agent on this server has a newer version waiting: the Settings tab's dot. Claude Code's counts only where it's installed. */
object AgentUpdates {
    fun waiting(claude: ClaudeState?, codex: CodexState?): Boolean =
        (AgentLead.claudeAvailable(claude) && claude?.update != null) || codex?.update != null
}

/** This server has an agent with a newer version waiting. */
val Hub.agentUpdateWaiting: Boolean get() = AgentUpdates.waiting(claude, codex)

/** What's installed and the last check. Asks nobody outside the server. An older server: [AgentSettingsTooOld]. */
suspend fun Hub.agentVersion(agent: String): Result<AgentVersion> =
    agentExt("GET", "/api/engines/release" + McpWire.query("engine" to agent)).map(AgentVersion::wire)

/** Asks what's newest, now or from a look a few minutes old. Needs no confirm: it installs nothing. */
suspend fun Hub.checkAgentVersion(agent: String): Result<AgentVersion> =
    agentExt("POST", "/api/engines/release/look", JSONObject().put("engine", agent), slow = true).map(AgentVersion::wire)

/** Starts the agent's own updater, and answers at once; [AgentVersion.job] follows. The caller has confirmed first. */
suspend fun Hub.updateAgent(agent: String): Result<AgentVersion> =
    agentExt("POST", "/api/engines/release/upgrade", JSONObject().put("engine", agent).put("confirmRun", true), slow = true).map(AgentVersion::wire)
