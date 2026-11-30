package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONObject

/**
 * One MCP server set up for a session's folder (docs/PROTOCOL.md, "A session's MCP servers"). The
 * server decides what may leave: [command] is a base name and [host] only a host, each null when it
 * didn't pass. [transport] null: a kind it doesn't name. [from]: the folder's base name, when it's not
 * the session's own.
 */
@Immutable
data class SessionMcpServer(val name: String, val scope: String, val transport: String?, val command: String?, val host: String?, val from: String?)

/** What a session's folder has. [state] is `~/.claude.json`'s; [forAllProjects] is a count of the user's, never their names. */
@Immutable
data class SessionMcpReply(val state: String, val servers: List<SessionMcpServer>, val forAllProjects: Int, val hidden: Int, val foldersNotRead: Int) {
    companion object {
        const val LOCAL = "local"

        fun wire(o: JSONObject) = SessionMcpReply(
            state = o.text("condition") ?: AgentSettingsFile.UNREADABLE,
            servers = o.list("connectors").eachChild { s ->
                val name = s.text("handle") ?: return@eachChild null
                SessionMcpServer(name, s.text("reach") ?: "project", s.text("connectVia"), s.text("launcher"), s.text("hostname"), s.text("startPoint"))
            },
            forAllProjects = o.wholeNumber("everyWorkspace") ?: 0,
            hidden = o.wholeNumber("notShown") ?: 0,
            foldersNotRead = o.wholeNumber("foldersNotRead") ?: 0,
        )
    }
}

/** The server has no `GET /api/chats/{id}/tool-servers`: it's older than this app. */
class SessionMcpTooOld(message: String) : StationException(message)

/**
 * One server as this session has it (docs/PROTOCOL.md, "A session's MCP connections"). [actions] are the [SessionMcp] words the server offers
 * for it, which differ by the session's kind. [toolCount] null: it didn't say. [tools] empty with a count: ask [sessionMcpTools]. [cut]: its whole name
 * wasn't on the terminal, so only the terminal can act on it. [offForNew]: on in this session, turned off for new ones. [serverMessage]: what a remote server
 * said as it refused the connection, as Claude Code's /mcp page shows it (2.1.329, a terminal's only), masked by the server; null where there's none.
 */
@Immutable
data class SessionMcpRow(
    val name: String,
    val status: String,
    val source: String,
    val toolCount: Int?,
    val tools: List<McpLiveTool>,
    val error: String?,
    val serverMessage: String?,
    val cut: Boolean,
    val offForNew: Boolean,
    val transport: String?,
    val command: String?,
    val host: String?,
    val actions: List<String>,
    val signIn: Boolean,
) {
    companion object {
        fun wire(o: JSONObject): SessionMcpRow? {
            val name = o.text("handle") ?: return null
            return SessionMcpRow(
                name = name,
                status = o.text("standing") ?: Mcp.FAILED,
                source = o.text("comesFrom") ?: "unknown",
                toolCount = o.wholeNumber("toolCount"),
                tools = o.list("functions").eachChild(SessionMcp::tool),
                error = o.text("trouble"),
                serverMessage = o.text("serverMessage"),
                cut = o.flag("trimmed"),
                offForNew = o.flag("offForNew"),
                transport = o.text("connectVia"),
                command = o.text("launcher"),
                host = o.text("hostname"),
                actions = McpWire.strings(o.list("actions")),
                signIn = o.flag("signIn"),
            )
        }
    }
}

/**
 * A session's servers as it has them, however that session can be asked. [live]: they're its own connections; else what a new session would get, or its next
 * turn. [unreadCode] and [unreadWords]: why they couldn't be read this time, and there are no rows.
 */
@Immutable
data class SessionMcpLive(val agent: String, val kind: String, val live: Boolean, val folder: String, val servers: List<SessionMcpRow>, val unreadCode: String?, val unreadWords: String?) {
    companion object {
        fun wire(o: JSONObject) = SessionMcpLive(
            agent = o.text("engine") ?: AgentSettingsReply.CLAUDE,
            kind = o.text("category") ?: SessionMcp.WATCHED,
            live = o.flag("fromRunning"),
            folder = o.text("directory") ?: Mcp.HOME,
            servers = o.list("connections").eachChild(SessionMcpRow::wire),
            unreadCode = o.child("missedNote")?.text("cause"),
            unreadWords = o.child("missedNote")?.text("phrase"),
        )
    }
}

/** What an action really did, by the state read back: [outcome] is one of [SessionMcp]'s. [said]: the agent's own words, masked. */
@Immutable
data class SessionMcpActed(val action: String, val name: String, val outcome: String, val said: String?, val server: SessionMcpRow?, val reply: SessionMcpLive) {
    companion object {
        fun wire(o: JSONObject): SessionMcpActed {
            val reply = o.child("response")?.let(SessionMcpLive::wire) ?: SessionMcpLive.wire(JSONObject())
            return SessionMcpActed(o.text("intent").orEmpty(), o.text("handle").orEmpty(), o.text("ending") ?: SessionMcp.FAILED, o.text("spokenText"), o.child("connector")?.let(SessionMcpRow::wire), reply)
        }
    }
}

object SessionMcp {
    const val TERMINAL = "tty"
    const val JOB = "backgrounded"
    const val TURN = "round"
    const val REST = "remainder"
    const val CODEX = "codex"
    const val WATCHED = "watched"
    const val ENDED = "over"
    const val RECONNECT = "reconnect"
    const val ENABLE = "switch_on"
    const val DISABLE = "switch_off"
    const val DONE = "finished"
    const val FAILED = "broke"
    const val NO_CHANGE = "no_change"
    const val UNCONFIRMED = "unconfirmed"
    const val NEXT_TURN = "following_round"
    const val NEW_SESSIONS = "new_chats"

    internal fun tool(t: JSONObject): McpLiveTool? {
        val n = t.text("handle") ?: return null
        return McpLiveTool(n, t.flag("sideEffectFree"), t.flag("destructive"), t.flag("openWorld"))
    }
}

suspend fun Station.sessionMcpLive(id: String, fresh: Boolean = false): Result<SessionMcpLive> =
    agentExt("GET", "/api/chats/$id/tool-servers/connected" + McpWire.query("recheck" to if (fresh) "1" else null).takeIf { fresh }.orEmpty(), slow = true).map(SessionMcpLive::wire)

suspend fun Station.sessionMcpTools(id: String, name: String): Result<List<McpLiveTool>> =
    agentExt("GET", "/api/chats/$id/tool-servers/connected/tool-list" + McpWire.query("handle" to name), slow = true).map { o -> o.list("functions").eachChild(SessionMcp::tool) }

suspend fun Station.sessionMcpAct(id: String, action: String, name: String): Result<SessionMcpActed> =
    agentExt("POST", "/api/chats/$id/tool-servers/connected", JSONObject().put("intent", action).put("handle", name), slow = true).map(SessionMcpActed::wire)
