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
            val name = o.text("handle") ?: return null
            return EnvUndo(name, o.text("reach") ?: Mcp.USER, o.text("directory"), o.flag("needsCheck"), o.text("edit") ?: name)
        }

        fun wire(o: JSONObject) = EnvReply(
            agent = o.text("engine") ?: AgentSettingsReply.CLAUDE,
            folder = o.text("directory") ?: Mcp.HOME,
            folders = PluginsReply.folders(o),
            files = o.list("documents").eachChild { f ->
                val scope = f.text("reach") ?: return@eachChild null
                EnvFile(scope, f.text("place").orEmpty(), f.text("condition") ?: "cannot_read", f.text("digest"))
            },
            vars = o.list("vars").eachChild { v ->
                val name = v.text("handle") ?: return@eachChild null
                EnvVar(name, v.text("reach") ?: Mcp.USER, v.flag("isHidden"), v.text("setTo"), if (v.has("isToggle")) v.flag("isToggle") else null, !v.has("effective") || v.flag("effective"), v.text("overriddenBy"), v.flag("guarded"), v.flag("blockedName"))
            },
            hidden = o.wholeNumber("notShown") ?: 0,
            undo = o.child("undo")?.let(::undo),
        )
    }
}

suspend fun Station.agentEnv(agent: String, folder: String?): Result<EnvReply> =
    agentExt("GET", "/api/engines/env-vars" + McpWire.query("engine" to agent, "directory" to folder), slow = true).map(EnvReply::wire)

private fun envBody(agent: String, scope: String, folder: String?, name: String, expected: String?, confirmRun: Boolean) =
    JSONObject().put("engine", agent).put("reach", scope).put("handle", name).put("expected", expected ?: JSONObject.NULL).also { o ->
        folder?.let { o.put("directory", it) }
        if (confirmRun) o.put("confirmRun", true)
    }

suspend fun Station.envSet(agent: String, scope: String, folder: String?, name: String, value: String, expected: String?, confirmRun: Boolean = false): Result<JSONObject> =
    agentExt("POST", "/api/engines/env-vars", envBody(agent, scope, folder, name, expected, confirmRun).put("setTo", value), slow = true)
suspend fun Station.envFlip(agent: String, scope: String, folder: String?, name: String, expected: String?, confirmRun: Boolean = false): Result<JSONObject> =
    agentExt("POST", "/api/engines/env-vars", envBody(agent, scope, folder, name, expected, confirmRun).put("flip", true), slow = true)
suspend fun Station.envRemove(agent: String, scope: String, folder: String?, name: String, expected: String?, confirmRun: Boolean = false): Result<JSONObject> =
    agentExt("POST", "/api/engines/env-vars/drop", envBody(agent, scope, folder, name, expected, confirmRun), slow = true)
suspend fun Station.envUndo(agent: String, confirmRun: Boolean = false): Result<JSONObject> =
    agentExt("POST", "/api/engines/env-vars/revert", JSONObject().put("engine", agent).also { if (confirmRun) it.put("confirmRun", true) }, slow = true)
