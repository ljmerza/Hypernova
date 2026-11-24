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
            state = o.str("condition") ?: AgentSettingsFile.UNREADABLE,
            servers = o.arr("connectors").mapObjects { s ->
                val name = s.str("handle") ?: return@mapObjects null
                SessionMcpServer(name, s.str("reach") ?: "project", s.str("connectVia"), s.str("launcher"), s.str("hostname"), s.str("startPoint"))
            },
            forAllProjects = o.int("everyWorkspace") ?: 0,
            hidden = o.int("notShown") ?: 0,
            foldersNotRead = o.int("foldersNotRead") ?: 0,
        )
    }
}

/** The server has no `GET /api/chats/{id}/tool-servers`: it's older than this app. */
class SessionMcpTooOld(message: String) : HubException(message)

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
            val name = o.str("handle") ?: return null
            return SessionMcpRow(
                name = name,
                status = o.str("standing") ?: Mcp.FAILED,
                source = o.str("comesFrom") ?: "unknown",
                toolCount = o.int("toolCount"),
                tools = o.arr("functions").mapObjects(SessionMcp::tool),
                error = o.str("trouble"),
                serverMessage = o.str("serverMessage"),
                cut = o.bool("trimmed"),
                offForNew = o.bool("offForNew"),
                transport = o.str("connectVia"),
                command = o.str("launcher"),
                host = o.str("hostname"),
                actions = McpWire.strings(o.arr("actions")),
                signIn = o.bool("signIn"),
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
            agent = o.str("engine") ?: AgentSettingsReply.CLAUDE,
            kind = o.str("category") ?: SessionMcp.WATCHED,
            live = o.bool("fromRunning"),
            folder = o.str("directory") ?: Mcp.HOME,
            servers = o.arr("connections").mapObjects(SessionMcpRow::wire),
            unreadCode = o.obj("missedNote")?.str("cause"),
            unreadWords = o.obj("missedNote")?.str("phrase"),
        )
    }
}

/** What an action really did, by the state read back: [outcome] is one of [SessionMcp]'s. [said]: the agent's own words, masked. */
@Immutable
data class SessionMcpActed(val action: String, val name: String, val outcome: String, val said: String?, val server: SessionMcpRow?, val reply: SessionMcpLive) {
    companion object {
        fun wire(o: JSONObject): SessionMcpActed {
            val reply = o.obj("response")?.let(SessionMcpLive::wire) ?: SessionMcpLive.wire(JSONObject())
            return SessionMcpActed(o.str("intent").orEmpty(), o.str("handle").orEmpty(), o.str("ending") ?: SessionMcp.FAILED, o.str("spokenText"), o.obj("connector")?.let(SessionMcpRow::wire), reply)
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
        val n = t.str("handle") ?: return null
        return McpLiveTool(n, t.bool("sideEffectFree"), t.bool("destructive"), t.bool("openWorld"))
    }
}

suspend fun Hub.sessionMcpLive(id: String, fresh: Boolean = false): Result<SessionMcpLive> =
    agentExt("GET", "/api/chats/$id/tool-servers/connected" + McpWire.query("recheck" to if (fresh) "1" else null).takeIf { fresh }.orEmpty(), slow = true).map(SessionMcpLive::wire)

suspend fun Hub.sessionMcpTools(id: String, name: String): Result<List<McpLiveTool>> =
    agentExt("GET", "/api/chats/$id/tool-servers/connected/tool-list" + McpWire.query("handle" to name), slow = true).map { o -> o.arr("functions").mapObjects(SessionMcp::tool) }

suspend fun Hub.sessionMcpAct(id: String, action: String, name: String): Result<SessionMcpActed> =
    agentExt("POST", "/api/chats/$id/tool-servers/connected", JSONObject().put("intent", action).put("handle", name), slow = true).map(SessionMcpActed::wire)
