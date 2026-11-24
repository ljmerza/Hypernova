package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONObject

/**
 * An agent's environment variables on a server (docs/PROTOCOL.md, "An agent's environment variables"). [value] is null when
 * it's masked; [flag] is on or off for what reads as one, whatever form it's written in. [overriddenBy]: the scope that wins this name.
 */
@Immutable
data class EnvVar(val name: String, val scope: String, val masked: Boolean, val value: String?, val flag: Boolean?, val effective: Boolean, val overriddenBy: String?, val guarded: Boolean, val refused: Boolean)

/** A file variables come from. [hash]: its version, to send back with a change. */
@Immutable
data class EnvFile(val scope: String, val where: String, val state: String, val hash: String?) {
    val changeable: Boolean get() = state == OK || state == MISSING

    companion object {
        const val OK = "fine"
        const val MISSING = "absent"
    }
}

/** What Undo would do: [change] says it in words, with secrets masked by the server. */
@Immutable
data class EnvUndo(val name: String, val scope: String, val folder: String?, val needsCheck: Boolean, val change: String)

@Immutable
data class EnvReply(val agent: String, val folder: String, val folders: List<McpFolder>, val files: List<EnvFile>, val vars: List<EnvVar>, val hidden: Int, val undo: EnvUndo?) {
    fun fileOf(scope: String) = files.firstOrNull { it.scope == scope }

    companion object {
        /** The server's way of saying a change needs a confirm: its message says exactly what would change. */
        const val CONFIRM_RUN = "confirm_run"

        fun undo(o: JSONObject): EnvUndo? {
            val name = o.str("handle") ?: return null
            return EnvUndo(name, o.str("reach") ?: Mcp.USER, o.str("directory"), o.bool("needsCheck"), o.str("edit") ?: name)
        }

        fun wire(o: JSONObject) = EnvReply(
            agent = o.str("engine") ?: AgentSettingsReply.CLAUDE,
            folder = o.str("directory") ?: Mcp.HOME,
            folders = PluginsReply.folders(o),
            files = o.arr("documents").mapObjects { f ->
                val scope = f.str("reach") ?: return@mapObjects null
                EnvFile(scope, f.str("place").orEmpty(), f.str("condition") ?: "cannot_read", f.str("digest"))
            },
            vars = o.arr("vars").mapObjects { v ->
                val name = v.str("handle") ?: return@mapObjects null
                EnvVar(name, v.str("reach") ?: Mcp.USER, v.bool("isHidden"), v.str("setTo"), if (v.has("isToggle")) v.bool("isToggle") else null, !v.has("effective") || v.bool("effective"), v.str("overriddenBy"), v.bool("guarded"), v.bool("blockedName"))
            },
            hidden = o.int("notShown") ?: 0,
            undo = o.obj("undo")?.let(::undo),
        )
    }
}

suspend fun Hub.agentEnv(agent: String, folder: String?): Result<EnvReply> =
    agentExt("GET", "/api/engines/env-vars" + McpWire.query("engine" to agent, "directory" to folder), slow = true).map(EnvReply::wire)

private fun envBody(agent: String, scope: String, folder: String?, name: String, expected: String?, confirmRun: Boolean) =
    JSONObject().put("engine", agent).put("reach", scope).put("handle", name).put("expected", expected ?: JSONObject.NULL).also { o ->
        folder?.let { o.put("directory", it) }
        if (confirmRun) o.put("confirmRun", true)
    }

suspend fun Hub.envSet(agent: String, scope: String, folder: String?, name: String, value: String, expected: String?, confirmRun: Boolean = false): Result<JSONObject> =
    agentExt("POST", "/api/engines/env-vars", envBody(agent, scope, folder, name, expected, confirmRun).put("setTo", value), slow = true)
suspend fun Hub.envFlip(agent: String, scope: String, folder: String?, name: String, expected: String?, confirmRun: Boolean = false): Result<JSONObject> =
    agentExt("POST", "/api/engines/env-vars", envBody(agent, scope, folder, name, expected, confirmRun).put("flip", true), slow = true)
suspend fun Hub.envRemove(agent: String, scope: String, folder: String?, name: String, expected: String?, confirmRun: Boolean = false): Result<JSONObject> =
    agentExt("POST", "/api/engines/env-vars/drop", envBody(agent, scope, folder, name, expected, confirmRun), slow = true)
suspend fun Hub.envUndo(agent: String, confirmRun: Boolean = false): Result<JSONObject> =
    agentExt("POST", "/api/engines/env-vars/revert", JSONObject().put("engine", agent).also { if (confirmRun) it.put("confirmRun", true) }, slow = true)
