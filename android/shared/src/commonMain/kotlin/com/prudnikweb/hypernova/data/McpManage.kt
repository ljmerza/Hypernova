package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

/**
 * An agent's MCP servers on a server, to see and to manage (docs/PROTOCOL.md, "An agent's MCP servers"). The server decides
 * what may leave: env and header values never do, and arguments and URLs come masked. Calls go through
 * [Station.agentExt], so the words of a refusal are the server's.
 */
@Immutable
data class McpFolder(val id: String, val name: String)

/** One server in the list. [folder] and [project]: for local and project scope. [approval]: a project server's. */
@Immutable
data class McpRow(val name: String, val scope: String, val folder: String?, val project: String?, val transport: String?, val summary: String?, val approval: String?)

@Immutable
data class McpList(val agent: String, val state: String, val servers: List<McpRow>, val folders: List<McpFolder>, val hidden: Int, val foldersNotRead: Int, val scopes: List<String>, val undo: McpUndo? = null) {
    companion object {
        fun wire(o: JSONObject) = McpList(
            agent = o.text("engine") ?: AgentSettingsReply.CLAUDE,
            state = o.text("condition") ?: AgentSettingsFile.UNREADABLE,
            servers = o.list("connectors").eachChild { s ->
                val name = s.text("handle") ?: return@eachChild null
                McpRow(name, s.text("reach") ?: Mcp.USER, s.text("directory"), s.text("workspace"), s.text("connectVia"), s.text("gist"), s.text("permit"))
            },
            folders = o.list("directories").eachChild { f ->
                val id = f.text("ref") ?: return@eachChild null
                McpFolder(id, f.text("handle") ?: id)
            },
            hidden = o.wholeNumber("notShown") ?: 0,
            foldersNotRead = o.wholeNumber("foldersNotRead") ?: 0,
            scopes = McpWire.strings(o.list("scopes")),
            undo = o.child("undo")?.let { u ->
                val name = u.text("handle") ?: return@let null
                McpUndo(u.text("operation") ?: "insert", name, u.text("reach") ?: Mcp.USER, u.text("directory"), u.flag("needsCheck"), u.text("launcher"))
            },
        )
    }
}

/** What Undo would do. [needsCheck]: it would run something, so it confirms first, showing [command]. */
@Immutable
data class McpUndo(val op: String, val name: String, val scope: String, val folder: String?, val needsCheck: Boolean, val command: String?)

/** How a server is set up, in what may leave. */
@Immutable
data class McpSetup(
    val transport: String?,
    val command: String?,
    val args: List<String>,
    val url: String?,
    val envNames: List<String>,
    val headerNames: List<String>,
    val headersHelper: String?,
    val clientId: String?,
    val callbackPort: Int?,
    val timeout: Int?,
    val hidden: Int,
    /** Codex: the variable its bearer token comes from, its working folder, the tools it lets through or holds back, how long it may take to start. */
    val bearerEnv: String? = null,
    val cwd: String? = null,
    val toolsOn: List<String> = emptyList(),
    val toolsOff: List<String> = emptyList(),
    val startupTimeout: Int? = null,
) {
    companion object {
        fun wire(o: JSONObject): McpSetup {
            val oauth = o.child("oauth")
            return McpSetup(
                transport = o.text("connectVia"),
                command = o.text("launcher"),
                args = McpWire.strings(o.list("arguments")),
                url = o.text("link"),
                envNames = McpWire.strings(o.list("envNames")),
                headerNames = McpWire.strings(o.list("headerNames")),
                headersHelper = o.text("headersHelper"),
                clientId = oauth?.text("clientId"),
                callbackPort = oauth?.wholeNumber("callbackPort"),
                timeout = o.wholeNumber("waitLimit"),
                hidden = o.wholeNumber("notShown") ?: 0,
                bearerEnv = o.text("bearerEnv"),
                cwd = o.text("workFolder"),
                toolsOn = McpWire.strings(o.list("toolsOn")),
                toolsOff = McpWire.strings(o.list("toolsOff")),
                startupTimeout = o.wholeNumber("startupTimeout"),
            )
        }
    }
}

/** A server's page. [where]: its file, in words. [hash]: the version to send back with a change. */
@Immutable
data class McpServer(
    val agent: String,
    val name: String,
    val scope: String,
    val folder: String?,
    val project: String?,
    val where: String?,
    val setup: McpSetup,
    val approval: String?,
    val hash: String?,
    val editable: Boolean,
    val enabled: Boolean?,
    val authStatus: String?,
) {
    companion object {
        fun wire(o: JSONObject) = McpServer(
            agent = o.text("engine") ?: AgentSettingsReply.CLAUDE,
            name = o.text("handle").orEmpty(),
            scope = o.text("reach") ?: Mcp.USER,
            folder = o.text("directory"),
            project = o.text("workspace"),
            where = o.text("place"),
            setup = McpSetup.wire(o),
            approval = o.text("permit"),
            hash = o.text("digest"),
            editable = o.flag("editable"),
            enabled = if (o.has("isOn")) o.flag("isOn") else null,
            authStatus = o.text("authStatus"),
        )
    }
}

@Immutable
data class McpLiveTool(val name: String, val readOnly: Boolean, val destructive: Boolean, val openWorld: Boolean)

/** One server as a process in that folder sees it. [status] is one of [Mcp]'s; [source]: where it's from, the agent's own word. */
@Immutable
data class McpLive(val name: String, val status: String, val source: String, val serverName: String?, val version: String?, val error: String?, val tools: List<McpLiveTool>, val setup: McpSetup?)

@Immutable
data class McpLiveReply(val folder: String, val servers: List<McpLive>) {
    companion object {
        fun one(o: JSONObject): McpLive? {
            val name = o.text("handle") ?: return null
            return McpLive(
                name = name,
                status = o.text("standing") ?: Mcp.FAILED,
                source = o.text("comesFrom") ?: "unknown",
                serverName = o.text("serverName"),
                version = o.text("release"),
                error = o.text("trouble"),
                tools = o.list("functions").eachChild { t ->
                    val n = t.text("handle") ?: return@eachChild null
                    McpLiveTool(n, t.flag("sideEffectFree"), t.flag("destructive"), t.flag("openWorld"))
                },
                setup = o.child("connectInfo")?.let(McpSetup::wire),
            )
        }

        fun wire(o: JSONObject) = McpLiveReply(o.text("directory") ?: Mcp.HOME, o.list("connectors").eachChild(::one))
    }
}

/** One parameter of a tool, in words. */
@Immutable
data class McpParam(val name: String, val type: String, val required: Boolean, val description: String?, val default: String?, val choices: List<String>)

/** A tool in full, from the server itself. Its words are the server's own. */
@Immutable
data class McpTool(
    val name: String,
    val title: String?,
    val description: String?,
    val readOnly: Boolean?,
    val destructive: Boolean?,
    val idempotent: Boolean?,
    val openWorld: Boolean?,
    val params: List<McpParam>,
    val schema: String?,
)

/** A prompt or a resource a server offers. */
@Immutable
data class McpThing(val name: String, val description: String?, val uri: String?, val args: List<String>)

/** [whyNot] says why there's nothing: [Mcp]'s WHY_ words. */
@Immutable
data class McpFacts(val tools: List<McpTool>, val prompts: List<McpThing>, val resources: List<McpThing>, val instructions: String?, val moreTools: Int, val whyNot: String?) {
    companion object {
        private fun flag(o: JSONObject?, k: String): Boolean? = if (o != null && o.has(k)) o.flag(k) else null
        private fun thing(o: JSONObject): McpThing? {
            val name = o.text("handle") ?: return null
            return McpThing(name, o.text("about"), o.text("uri"), McpWire.strings(o.list("arguments")))
        }

        fun wire(o: JSONObject) = McpFacts(
            tools = o.list("functions").eachChild { t ->
                val name = t.text("handle") ?: return@eachChild null
                val a = t.child("annotations")
                McpTool(
                    name = name,
                    title = a?.text("heading"),
                    description = t.text("about"),
                    readOnly = flag(a, "sideEffectFree"),
                    destructive = flag(a, "destructive"),
                    idempotent = flag(a, "idempotent"),
                    openWorld = flag(a, "openWorld"),
                    params = t.list("inputs").eachChild { p ->
                        val n = p.text("handle") ?: return@eachChild null
                        McpParam(n, p.text("variety") ?: "any", p.flag("mandatory"), p.text("about"), p.text("fallback"), McpWire.strings(p.list("choices")))
                    },
                    schema = t.text("schema"),
                )
            },
            prompts = o.list("drafts").eachChild(::thing),
            resources = o.list("resources").eachChild(::thing),
            instructions = o.text("guidance"),
            moreTools = o.wholeNumber("moreTools") ?: 0,
            whyNot = o.text("whyNot"),
        )
    }
}

object Mcp {
    const val HOME = "home"
    const val USER = "user"
    const val LOCAL = "local"
    const val PROJECT = "project"
    const val SETTINGS = "config_file"
    const val PLUGIN = "plugin"
    const val CONNECTED = "linked"
    const val FAILED = "broke"
    const val NEEDS_AUTH = "needs-auth"
    const val PENDING = "awaiting"
    const val DISABLED = "disabled"
    const val WAITING = "queued_up"
    const val REJECTED = "turned_down"
    const val STDIO = "stdio"
    const val HTTP = "http"
    const val SSE = "sse"
    /** Codex's words for how a server signs in: only these two have an OAuth sign-in to start or end. */
    const val CODEX_OAUTH = "o_auth"
    const val CODEX_SIGNED_OUT = "not_logged_in"
}

internal object McpWire {
    fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { i -> a.optString(i).takeIf { it.isNotEmpty() } }
    fun query(vararg parts: Pair<String, String?>): String = parts.filter { it.second != null }.joinToString("&", prefix = "?") { "${it.first}=${Caller.escape(it.second!!)}" }
}

suspend fun Station.mcpList(agent: String): Result<McpList> =
    agentExt("GET", "/api/engines/tool-servers" + McpWire.query("engine" to agent)).map(McpList::wire)

suspend fun Station.mcpLive(agent: String, folder: String?, fresh: Boolean = false): Result<McpLiveReply> =
    agentExt("GET", "/api/engines/tool-servers/health" + McpWire.query("engine" to agent, "directory" to folder, "recheck" to if (fresh) "1" else null), slow = true).map(McpLiveReply::wire)

suspend fun Station.mcpServer(agent: String, name: String, scope: String, folder: String?): Result<McpServer> =
    agentExt("GET", "/api/engines/tool-servers/one" + McpWire.query("engine" to agent, "handle" to name, "reach" to scope, "directory" to folder), slow = true).map(McpServer::wire)

suspend fun Station.mcpTools(agent: String, name: String, scope: String, folder: String?): Result<McpFacts> =
    agentExt("GET", "/api/engines/tool-servers/tool-list" + McpWire.query("engine" to agent, "handle" to name, "reach" to scope, "directory" to folder), slow = true).map(McpFacts::wire)

/** A sign-in started: the page to open, then the address it ends at goes to [mcpLoginFinish]. [done]: nothing to sign in to, and [words] says why. */
@Immutable
data class McpLogin(val done: Boolean, val login: String?, val url: String?, val words: String?)

/** A row of a form's env vars or headers: a new [value], or null to keep what's on the server, which the phone doesn't know. */
@Immutable
data class McpPair(val name: String, val value: String?)

/** What a form sends. Secrets go one way: values aren't read back, and [McpPair.value] null keeps the server's. */
@Immutable
data class McpForm(
    val agent: String,
    val scope: String,
    val folder: String?,
    val name: String,
    val transport: String,
    val command: String,
    val args: List<String>,
    val url: String,
    val env: List<McpPair>,
    val headers: List<McpPair>,
    val clientId: String?,
    val callbackPort: Int?,
    val clientSecret: String?,
    val confirmRun: Boolean,
    val expected: String?,
    /** Codex: the variable a bearer token comes from. */
    val bearerEnv: String? = null,
) {
    fun wire(): JSONObject {
        val pairs = { list: List<McpPair> ->
            JSONArray().also { a ->
                list.forEach { p -> a.put(JSONObject().put("handle", p.name).also { if (p.value == null) it.put("retain", true) else it.put("setTo", p.value) }) }
            }
        }
        val o = JSONObject().put("engine", agent).put("reach", scope).put("handle", name).put("connectVia", transport)
        folder?.let { o.put("directory", it) }
        expected?.let { o.put("expected", it) }
        if (confirmRun) o.put("confirmRun", true)
        if (transport == Mcp.STDIO) {
            o.put("launcher", command).put("arguments", JSONArray().also { a -> args.forEach { x -> a.put(x) } }).put("variables", pairs(env))
        } else {
            o.put("link", url).put("headers", pairs(headers))
            if (agent == AgentSettingsReply.CODEX) {
                o.put("bearerEnv", bearerEnv ?: JSONObject.NULL)
                return o
            }
            val oauth = JSONObject().put("clientId", clientId ?: JSONObject.NULL).put("callbackPort", callbackPort ?: JSONObject.NULL)
            clientSecret?.takeIf { it.isNotEmpty() }?.let { oauth.put("clientSecret", it) }
            o.put("oauth", oauth)
        }
        return o
    }
}

suspend fun Station.mcpAdd(form: McpForm): Result<JSONObject> = agentExt("POST", "/api/engines/tool-servers", form.wire(), slow = true)
suspend fun Station.mcpEdit(form: McpForm): Result<JSONObject> = agentExt("PUT", "/api/engines/tool-servers", form.wire(), slow = true)
suspend fun Station.mcpRemove(s: McpServer): Result<JSONObject> = agentExt("POST", "/api/engines/tool-servers/drop", JSONObject().put("engine", s.agent).put("reach", s.scope).put("handle", s.name).put("expected", s.hash ?: "").also { o -> s.folder?.let { o.put("directory", it) } }, slow = true)
suspend fun Station.mcpToggle(agent: String, name: String, folder: String?, enabled: Boolean): Result<JSONObject> = agentExt("POST", "/api/engines/tool-servers/switch-on-off", JSONObject().put("engine", agent).put("handle", name).put("directory", folder ?: Mcp.HOME).put("isOn", enabled), slow = true)
suspend fun Station.mcpReconnect(agent: String, name: String, folder: String?): Result<McpLive?> = agentExt("POST", "/api/engines/tool-servers/relink", JSONObject().put("engine", agent).put("handle", name).put("directory", folder ?: Mcp.HOME), slow = true).map { o -> o.child("connector")?.let(McpLiveReply::one) }
suspend fun Station.mcpApproval(agent: String, name: String, folder: String?, approved: Boolean): Result<JSONObject> = agentExt("POST", "/api/engines/tool-servers/trust", JSONObject().put("engine", agent).put("handle", name).put("directory", folder ?: Mcp.HOME).put("approved", approved).also { if (approved) it.put("confirmRun", true) }, slow = true)
suspend fun Station.mcpResetChoices(agent: String, folder: String?): Result<JSONObject> = agentExt("POST", "/api/engines/tool-servers/forget-trust", JSONObject().put("engine", agent).put("directory", folder ?: Mcp.HOME), slow = true)
suspend fun Station.mcpLogin(agent: String, name: String, folder: String?): Result<McpLogin> = agentExt("POST", "/api/engines/tool-servers/signin", JSONObject().put("engine", agent).put("handle", name).put("directory", folder ?: Mcp.HOME), slow = true).map { o -> McpLogin(o.flag("finished"), o.text("signinFlow"), o.text("link"), o.text("phrase")) }
suspend fun Station.mcpLoginFinish(agent: String, login: String, address: String): Result<JSONObject> = agentExt("POST", "/api/engines/tool-servers/signin/complete", JSONObject().put("engine", agent).put("signinFlow", login).put("ip", address), slow = true)
suspend fun Station.mcpLoginCancel(agent: String, login: String): Result<JSONObject> = agentExt("POST", "/api/engines/tool-servers/signin/abandon", JSONObject().put("engine", agent).put("signinFlow", login))
suspend fun Station.mcpLogout(agent: String, name: String, folder: String?): Result<JSONObject> = agentExt("POST", "/api/engines/tool-servers/signout", JSONObject().put("engine", agent).put("handle", name).put("directory", folder ?: Mcp.HOME), slow = true)
suspend fun Station.mcpUndo(agent: String, confirmRun: Boolean): Result<JSONObject> = agentExt("POST", "/api/engines/tool-servers/revert", JSONObject().put("engine", agent).also { if (confirmRun) it.put("confirmRun", true) }, slow = true)
