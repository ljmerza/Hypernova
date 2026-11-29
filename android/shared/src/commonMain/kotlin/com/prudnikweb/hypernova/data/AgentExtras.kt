package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONObject

/**
 * An installed plugin: [scope] is where it's on. [problem]: what the agent says is wrong with it. [shipped]: it comes with
 * Claude Code itself (2.1.332 on), and the server refuses every change to it, so the apps show it read-only.
 */
@Immutable
data class PluginRow(val id: String, val name: String, val marketplace: String?, val version: String?, val scope: String, val enabled: Boolean, val hasConfig: Boolean, val mcpServers: List<String>, val source: String?, val problem: String?, val shipped: Boolean = false)

/** A marketplace: [type] is the agent's word (`github`, `directory`, `local`…), [where] its source, masked. */
@Immutable
data class Marketplace(val name: String, val type: String?, val where: String?)

@Immutable
data class PluginsReply(val agent: String, val plugins: List<PluginRow>, val marketplaces: List<Marketplace>, val scopes: List<String>, val folders: List<McpFolder>) {
    companion object {
        fun folders(o: JSONObject) = o.list("directories").eachChild { f ->
            val id = f.text("ref") ?: return@eachChild null
            McpFolder(id, f.text("handle") ?: id)
        }

        fun wire(o: JSONObject) = PluginsReply(
            agent = o.text("engine") ?: AgentSettingsReply.CLAUDE,
            plugins = o.list("extensions").eachChild { p ->
                val id = p.text("ref") ?: return@eachChild null
                PluginRow(id, p.text("handle") ?: id, p.text("marketplace"), p.text("release"), p.text("reach") ?: Mcp.USER, p.flag("isOn"), p.flag("hasConfig"), McpWire.strings(p.list("mcpServers")), p.text("comesFrom"), p.text("issue"), p.flag("shipped"))
            },
            marketplaces = o.list("marketplaces").eachChild { m ->
                val name = m.text("handle") ?: return@eachChild null
                Marketplace(name, m.text("variety"), m.text("place"))
            },
            scopes = McpWire.strings(o.list("scopes")),
            folders = folders(o),
        )
    }
}

/** A plugin that can be installed, with what the confirm has to say of where it comes from. */
@Immutable
data class AvailablePlugin(val id: String, val description: String?, val marketplace: String?, val version: String?, val source: String?, val marketplaceSource: String?)

@Immutable
data class AvailableReply(val total: Int, val plugins: List<AvailablePlugin>) {
    companion object {
        fun wire(o: JSONObject) = AvailableReply(
            o.wholeNumber("count") ?: 0,
            o.list("extensions").eachChild { p ->
                val id = p.text("ref") ?: return@eachChild null
                AvailablePlugin(id, p.text("about"), p.text("marketplace"), p.text("release"), p.text("comesFrom"), p.text("marketplaceSource"))
            },
        )
    }
}

/** One of a plugin's options. A [sensitive] one is write-only: [value] is never sent, [set] says it has one. */
@Immutable
data class PluginOption(val key: String, val title: String?, val description: String?, val sensitive: Boolean, val set: Boolean, val value: String?)

/** What a plugin brings. */
@Immutable
data class PluginDetail(
    val id: String,
    val description: String?,
    val skills: List<String>,
    val agents: List<String>,
    val hooks: List<String>,
    val mcpServers: List<String>,
    val lspServers: List<String>,
    val commands: List<String>,
    val apps: List<String>,
    val alwaysOnTokens: Int?,
    val options: List<PluginOption>,
) {
    companion object {
        fun wire(o: JSONObject) = PluginDetail(
            id = o.text("ref").orEmpty(),
            description = o.text("about"),
            skills = McpWire.strings(o.list("abilities")),
            agents = McpWire.strings(o.list("workers")),
            hooks = McpWire.strings(o.list("scriptCount")),
            mcpServers = McpWire.strings(o.list("mcpServers")),
            lspServers = McpWire.strings(o.list("lspServers")),
            commands = McpWire.strings(o.list("shortcuts")),
            apps = McpWire.strings(o.list("programCount")),
            alwaysOnTokens = o.wholeNumber("alwaysOnTokens"),
            options = o.list("alternatives").eachChild { p ->
                val key = p.text("field") ?: return@eachChild null
                PluginOption(key, p.text("heading"), p.text("about"), p.flag("sensitive"), p.flag("applied"), p.text("setTo"))
            },
        )
    }
}

/** What came of an install or an update: [acceptCommand] and [command] when it wants a shown command accepted first. */
@Immutable
data class PluginChange(val ok: Boolean, val message: String?, val command: String?, val acceptCommand: String?) {
    companion object {
        fun wire(o: JSONObject): PluginChange {
            val a = o.child("needsAccept")
            return PluginChange(o.flag("success"), o.text("sentence"), a?.text("invocation"), a?.text("sha256"))
        }
    }
}

private fun JSONObject.at(scope: String?, folder: String?) = also { o ->
    scope?.let { o.put("reach", it) }
    folder?.let { o.put("directory", it) }
}

suspend fun Station.plugins(agent: String, folder: String?): Result<PluginsReply> =
    agentExt("GET", "/api/engines/extensions" + McpWire.query("engine" to agent, "directory" to folder), slow = true).map(PluginsReply::wire)
suspend fun Station.pluginsAvailable(agent: String, folder: String?, q: String): Result<AvailableReply> =
    agentExt("GET", "/api/engines/extensions/catalogue" + McpWire.query("engine" to agent, "directory" to folder, "find" to q.ifBlank { null }), slow = true).map(AvailableReply::wire)
suspend fun Station.pluginDetail(agent: String, id: String, folder: String?): Result<PluginDetail> =
    agentExt("GET", "/api/engines/extensions/one" + McpWire.query("engine" to agent, "extension" to id, "directory" to folder), slow = true).map(PluginDetail::wire)
suspend fun Station.pluginInstall(agent: String, id: String, scope: String, folder: String?, accept: String? = null): Result<PluginChange> =
    agentExt("POST", "/api/engines/extensions/add", JSONObject().put("engine", agent).put("extension", id).put("confirmRun", true).at(scope, folder).also { o -> accept?.let { o.put("acceptCommand", it) } }, slow = true).map(PluginChange::wire)
suspend fun Station.pluginUninstall(agent: String, id: String, scope: String, folder: String?): Result<PluginChange> =
    agentExt("POST", "/api/engines/extensions/drop", JSONObject().put("engine", agent).put("extension", id).at(scope, folder), slow = true).map(PluginChange::wire)
suspend fun Station.pluginToggle(agent: String, id: String, scope: String, folder: String?, on: Boolean): Result<PluginChange> =
    agentExt("POST", "/api/engines/extensions/switch-on-off", JSONObject().put("engine", agent).put("extension", id).put("isOn", on).at(scope, folder), slow = true).map(PluginChange::wire)
suspend fun Station.pluginUpdate(agent: String, id: String, scope: String, folder: String?, accept: String? = null): Result<PluginChange> =
    agentExt("POST", "/api/engines/extensions/upgrade", JSONObject().put("engine", agent).put("extension", id).put("confirmRun", true).at(scope, folder).also { o -> accept?.let { o.put("acceptCommand", it) } }, slow = true).map(PluginChange::wire)
suspend fun Station.pluginConfigure(agent: String, id: String, folder: String?, values: Map<String, String>): Result<PluginChange> =
    agentExt("POST", "/api/engines/extensions/options", JSONObject().put("engine", agent).put("extension", id).put("readings", JSONObject().also { v -> values.forEach { (k, x) -> v.put(k, x) } }).at(null, folder), slow = true).map(PluginChange::wire)
suspend fun Station.marketplaceAdd(agent: String, source: String, scope: String, folder: String?): Result<PluginChange> =
    agentExt("POST", "/api/engines/extensions/stores/new", JSONObject().put("engine", agent).put("comesFrom", source).put("confirmRun", true).at(scope, folder), slow = true).map(PluginChange::wire)
suspend fun Station.marketplaceRemove(agent: String, name: String, folder: String?): Result<PluginChange> =
    agentExt("POST", "/api/engines/extensions/stores/drop", JSONObject().put("engine", agent).put("handle", name).at(null, folder), slow = true).map(PluginChange::wire)
/** Codex's also updates its plugins, so there the caller has confirmed first. */
suspend fun Station.marketplaceUpdate(agent: String, name: String?, folder: String?): Result<PluginChange> =
    agentExt("POST", "/api/engines/extensions/stores/refresh", JSONObject().put("engine", agent).also { o -> name?.let { o.put("handle", it) }; if (agent == AgentSettingsReply.CODEX) o.put("confirmRun", true) }.at(null, folder), slow = true).map(PluginChange::wire)

/** One skill. [source]: the agent's word for where it's from. [lockedBy]: why it can't be changed here; null: it can. */
@Immutable
data class SkillRow(val name: String, val displayName: String?, val description: String?, val source: String?, val state: String, val tokens: Int?, val lockedBy: String?)

/** [states]: what a skill can be set to on this agent. Claude Code has four, Codex two. */
@Immutable
data class SkillsReply(val agent: String, val folder: String, val states: List<String>, val skills: List<SkillRow>, val folders: List<McpFolder>) {
    companion object {
        const val ON = "enabled"
        const val NAME_ONLY = "name-only"
        const val USER_ONLY = "user-invocable-only"
        const val OFF = "inactive"

        fun wire(o: JSONObject) = SkillsReply(
            agent = o.text("engine") ?: AgentSettingsReply.CLAUDE,
            folder = o.text("directory") ?: Mcp.HOME,
            states = McpWire.strings(o.list("conditions")),
            skills = o.list("abilities").eachChild { s ->
                val name = s.text("handle") ?: return@eachChild null
                SkillRow(name, s.text("shownName"), s.text("about"), s.text("comesFrom"), s.text("condition") ?: ON, s.wholeNumber("units"), s.text("lockedBy"))
            },
            folders = PluginsReply.folders(o),
        )
    }
}

suspend fun Station.skills(agent: String, folder: String?): Result<SkillsReply> =
    agentExt("GET", "/api/engines/abilities" + McpWire.query("engine" to agent, "directory" to folder), slow = true).map(SkillsReply::wire)
suspend fun Station.skillState(agent: String, name: String, folder: String?, state: String): Result<JSONObject> =
    agentExt("POST", "/api/engines/abilities", JSONObject().put("engine", agent).put("handle", name).put("condition", state).at(null, folder), slow = true)
