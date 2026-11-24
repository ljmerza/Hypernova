package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONObject

/**
 * A settings file as raw JSON (docs/PROTOCOL.md, "JSON mode"). [text] holds what's safe to send, with [placeholder] where a
 * secret stays on the server. Null: [state] says why there's nothing to edit.
 */
@Immutable
data class RawFile(val scope: String, val folder: String?, val folders: List<McpFolder>, val where: String, val state: String, val hash: String?, val text: String?, val placeholder: String, val hidden: Int, val line: Int?, val column: Int?, val undo: RawUndo?) {
    companion object {
        const val OK = "fine"
        const val MISSING = "absent"
        const val MALFORMED = "malformed"

        fun wire(o: JSONObject) = RawFile(
            scope = o.str("reach") ?: Mcp.USER,
            folder = o.str("directory"),
            folders = PluginsReply.folders(o),
            where = o.str("place").orEmpty(),
            state = o.str("condition") ?: "cannot_read",
            hash = o.str("digest"),
            text = o.str("content"),
            placeholder = o.str("maskText").orEmpty(),
            hidden = o.int("notShown") ?: 0,
            line = o.int("rowNumber"),
            column = o.int("column"),
            undo = o.obj("undo")?.let { u -> RawUndo(u.str("reach") ?: Mcp.USER, u.str("directory"), u.bool("needsCheck")) },
        )
    }
}

/** What Undo would do, and whether it asks. */
@Immutable
data class RawUndo(val scope: String, val folder: String?, val needsCheck: Boolean)

/** What came of a save. [changed] false: it was already that. */
@Immutable
data class RawSaved(val changed: Boolean, val hash: String?) {
    companion object {
        fun wire(o: JSONObject) = RawSaved(o.bool("altered"), o.str("digest"))
    }
}

suspend fun Hub.rawFile(agent: String, scope: String, folder: String?): Result<RawFile> =
    agentExt("GET", "/api/engines/settings-file" + McpWire.query("engine" to agent, "reach" to scope, "directory" to folder), slow = true).map(RawFile::wire)
suspend fun Hub.rawSave(agent: String, scope: String, folder: String?, text: String, expected: String?, confirmRun: Boolean = false): Result<RawSaved> =
    agentExt("POST", "/api/engines/settings-file", JSONObject().put("engine", agent).put("reach", scope).put("content", text).put("expected", expected ?: JSONObject.NULL).also { o ->
        folder?.let { o.put("directory", it) }
        if (confirmRun) o.put("confirmRun", true)
    }, slow = true).map(RawSaved::wire)
suspend fun Hub.rawUndo(agent: String, confirmRun: Boolean = false): Result<JSONObject> =
    agentExt("POST", "/api/engines/settings-file/revert", JSONObject().put("engine", agent).also { if (confirmRun) it.put("confirmRun", true) }, slow = true)
