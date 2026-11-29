package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

/**
 * The fixed list of Claude Code's and Codex's user-level settings on a server (docs/PROTOCOL.md,
 * "Agent settings"). The server decides what may leave, so a key the app has no words for is shown
 * with its raw name, and it decides what may be changed: only [AgentSettingsFile.editable] is, with
 * only its choices.
 */
@Immutable
data class AgentSettingsReply(val claude: AgentSettingsFile, val codex: AgentSettingsFile) {
    fun of(agent: String): AgentSettingsFile = if (agent == CODEX) codex else claude

    companion object {
        const val CLAUDE = "claude"
        const val CODEX = "codex"

        fun wire(o: JSONObject) = AgentSettingsReply(file(o.child(CLAUDE)), file(o.child(CODEX)))

        private fun file(o: JSONObject?): AgentSettingsFile {
            if (o == null) return AgentSettingsFile(AgentSettingsFile.UNREADABLE, emptyList(), null, null)
            val summary = o.child("gist")
            return AgentSettingsFile(
                state = o.text("condition") ?: AgentSettingsFile.UNREADABLE,
                values = o.list("readings").eachChild(::shown),
                claude = summary?.takeIf { it.has("policies") }?.let(::claudeSummary),
                codex = summary?.takeIf { it.has("workspaces") }?.let(::codexSummary),
                hash = o.text("digest"),
                editable = o.list("editable").eachChild(::editable),
                undo = o.child("undo")?.let(::undo),
                whyNot = o.text("whyNot"),
                mcp = o.child("mcp")?.let(::mcp),
                effort = o.child("depthPerModel")?.let(::effort),
            )
        }

        private fun effort(o: JSONObject): EffortTable {
            val rows = o.list("fields").eachChild { r ->
                val shown = shown(r) ?: return@eachChild null
                val model = r.text("llm") ?: return@eachChild null
                EffortRow(model, r.text("handle") ?: model, shown, r.flag("editable"))
            }
            return EffortTable(rows, o.list("choices").eachChild(::choice))
        }

        private fun editable(o: JSONObject): EditableSetting? {
            val key = o.text("field") ?: return null
            return EditableSetting(key, o.list("choices").eachChild(::choice)).takeIf { it.choices.isNotEmpty() }
        }

        private fun choice(o: JSONObject): SettingChoice? = when (val v = o.opt("setTo")) {
            is String -> SettingChoice(v, null, o.flag("loosens"), o.text("caption"))
            is Boolean -> SettingChoice(null, v, o.flag("loosens"), null)
            // Take it out of the file: a model's effort, back to the model's own default.
            else -> if (o.has("setTo") && o.isNull("setTo")) SettingChoice(null, null, false, null) else null
        }

        private fun undo(o: JSONObject): SettingUndo? {
            val key = o.text("field") ?: return null
            val to = o.opt("toward")
            return SettingUndo(key, to as? String, to as? Boolean, o.flag("loosens"))
        }

        private fun shown(o: JSONObject): ShownSetting? {
            val key = o.text("field") ?: return null
            val value = o.opt("setTo")
            return when {
                o.text("condition") == ShownSetting.UNSET -> ShownSetting(key, ShownSetting.UNSET, null, null)
                o.text("condition") == ShownSetting.SET && value is Boolean -> ShownSetting(key, ShownSetting.SET, null, value)
                o.text("condition") == ShownSetting.SET && value is String -> ShownSetting(key, ShownSetting.SET, value, null)
                else -> ShownSetting(key, ShownSetting.UNRECOGNISED, null, null)
            }
        }

        private fun mcp(o: JSONObject) = ClaudeMcp(
            state = o.text("condition") ?: AgentSettingsFile.UNREADABLE,
            servers = o.list("connectors").eachChild { s ->
                val name = s.text("handle") ?: return@eachChild null
                McpName(name, s.text("reach") ?: ClaudeMcp.USER, s.text("workspace"))
            },
            hidden = o.wholeNumber("notShown") ?: 0,
            foldersNotRead = o.wholeNumber("foldersNotRead") ?: 0,
        )

        private fun claudeSummary(o: JSONObject): ClaudeSettingsSummary {
            val rules = o.child("policies")
            return ClaudeSettingsSummary(
                allow = rules?.wholeNumber("permitList"),
                ask = rules?.wholeNumber("checkFirst"),
                deny = rules?.wholeNumber("refuseList"),
                plugins = o.list("extensions")?.let { list ->
                    list.eachChild { p -> p.text("handle")?.let { PluginSetting(it, if (p.isNull("engaged")) null else p.flag("engaged")) } }
                },
                mcpServers = names(o.list("mcpServers")),
                hookEvents = names(o.list("hookTriggers")),
                hidden = o.wholeNumber("notShown") ?: 0,
                hiddenHooks = o.wholeNumber("hiddenHooks") ?: 0,
            )
        }

        private fun codexSummary(o: JSONObject) = CodexSettingsSummary(o.wholeNumber("workspaces"), names(o.list("mcpServers")), o.wholeNumber("notShown") ?: 0)

        private fun names(a: JSONArray?): List<String>? = a?.let { list -> (0 until list.length()).mapNotNull { i -> list.optString(i).takeIf { it.isNotEmpty() } } }
    }
}

/** One agent's file: its [state], the shown [values], and one of the summaries when it was read. */
@Immutable
data class AgentSettingsFile(
    val state: String,
    val values: List<ShownSetting>,
    val claude: ClaudeSettingsSummary?,
    val codex: CodexSettingsSummary?,
    /** The file as read, sent back with a change. Null: it isn't there, or an older server. */
    val hash: String? = null,
    /** What may be changed. Empty: nothing, also from an older server. */
    val editable: List<EditableSetting> = emptyList(),
    /** The last change, if it can still be undone. */
    val undo: SettingUndo? = null,
    /** Why nothing here can be changed though the file reads fine: [LINK], [READ_ONLY], [NO_FOLDER]. */
    val whyNot: String? = null,
    /** Claude Code's MCP servers: beside the file, which needn't be there for them. Null from an older server. */
    val mcp: ClaudeMcp? = null,
    /** Claude Code's effort for each model (docs/DECISIONS.md, "Effort per model"). Null: a server older than this, or a file it can't change. */
    val effort: EffortTable? = null,
) {
    companion object {
        const val OK = "fine"
        const val MISSING = "absent"
        const val MALFORMED = "malformed"
        const val UNREADABLE = "cannot_read"
        const val LINK = "jump"
        const val READ_ONLY = "read_only"
        const val NO_FOLDER = "directory_absent"
    }
}

/** A key that can be changed, and the only values the server takes for it. */
@Immutable
data class EditableSetting(val key: String, val choices: List<SettingChoice>)

/** A value to pick: its [text] or [on], whether picking it now [loosens] a permission (the server's order), and Codex's name for a model. */
@Immutable
data class SettingChoice(val text: String?, val on: Boolean?, val loosens: Boolean, val label: String?) {
    /** Takes the key out of the file. */
    val clears: Boolean get() = on == null && text == null

    /** The value as it goes on the wire. */
    val wire: Any get() = on ?: text ?: JSONObject.NULL

    /** Whether this is what [v] holds. `manual` is `default`'s other name, and only `default` is offered. */
    fun isCurrent(v: ShownSetting?): Boolean = when {
        clears -> v?.state == ShownSetting.UNSET
        v == null || v.state != ShownSetting.SET -> false
        on != null -> v.on == on
        else -> v.text == text || (v.key == "permissions.defaultMode" && v.text == "manual" && text == "default")
    }
}

/** One model's saved effort: its [key] is what a change names, [editable] false where the file's shape can't take one. */
@Immutable
data class EffortRow(val model: String, val name: String, val shown: ShownSetting, val editable: Boolean)

/** A model's effort rows, and the words each can be set to. */
@Immutable
data class EffortTable(val rows: List<EffortRow>, val choices: List<SettingChoice>)

/** What Undo would do: [key] back to [toText] or [toOn]; both null, to not being set. */
@Immutable
data class SettingUndo(val key: String, val toText: String?, val toOn: Boolean?, val loosens: Boolean)

/** What came of a change. [changed] false: it already had that value. */
@Immutable
data class SettingChange(val changed: Boolean, val loosened: Boolean, val hash: String?) {
    companion object {
        fun wire(o: JSONObject) = SettingChange(o.flag("altered"), o.flag("loosened"), o.text("digest"))
    }
}

/** The server refused a change or an undo: its [code], and in [message] its own words to show. */
class AgentSettingRefused(val code: String?, message: String) : StationException(message) {
    companion object {
        const val FILE_CHANGED = "file_changed"
    }
}

/** A shown key: [SET] with its [text] or [on], [UNSET], or [UNRECOGNISED], whose value stayed on the server. */
@Immutable
data class ShownSetting(val key: String, val state: String, val text: String?, val on: Boolean?) {
    companion object {
        const val SET = "applied"
        const val UNSET = "unset"
        const val UNRECOGNISED = "unrecognised"
    }
}

/** [on] null: neither on nor off in the file. */
@Immutable
data class PluginSetting(val name: String, val on: Boolean?)

/** A null is something other than the expected list in the file. [hidden]: names the server held back, of all the lists; [hiddenHooks]: of [hookEvents], the one still shown. */
@Immutable
data class ClaudeSettingsSummary(
    val allow: Int?,
    val ask: Int?,
    val deny: Int?,
    val plugins: List<PluginSetting>?,
    val mcpServers: List<String>?,
    val hookEvents: List<String>?,
    val hidden: Int,
    val hiddenHooks: Int = 0,
)

@Immutable
data class CodexSettingsSummary(val projects: Int?, val mcpServers: List<String>?, val hidden: Int)

/** One MCP server's name and where it's set: [project] is a folder's base name, for local and project scope. */
@Immutable
data class McpName(val name: String, val scope: String, val project: String?)

/** Claude Code's MCP servers on a server (docs/PROTOCOL.md, "Agent settings"). [state] is `~/.claude.json`'s. */
@Immutable
data class ClaudeMcp(val state: String, val servers: List<McpName>, val hidden: Int, val foldersNotRead: Int) {
    companion object {
        const val USER = "user"
    }
}

/** The server has no `GET /api/engines/preferences`: it's older than this app. */
class AgentSettingsTooOld(message: String) : StationException(message)
