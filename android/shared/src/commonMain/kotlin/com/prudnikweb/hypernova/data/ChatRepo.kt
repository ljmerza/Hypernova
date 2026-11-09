// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/**
 * A session's usage as the chat's strip shows it (docs/PROTOCOL.md, "Session usage, the to-do list and Rewind"). [contextExact]
 * and [costExact]: Claude Code's own numbers; otherwise worked out on the Mac, so the strip says
 * "about". [costUsd] is null where no price applies (another provider).
 */
@Immutable
data class SessionUsage(
    val model: String?,
    val modelName: String?,
    val contextUsed: Long?,
    val contextWindow: Long?,
    val contextPct: Int?,
    val contextExact: Boolean,
    val input: Long,
    val output: Long,
    val cacheRead: Long,
    val cacheWrite: Long,
    val agentTokens: Long,
    val costUsd: Double?,
    val costExact: Boolean,
) {
    val tokens: Long get() = input + output + cacheRead + cacheWrite
}

enum class TodoStatus { Pending, Active, Done }

/** One line of Claude's to-do list: what it is, and how it reads while under way. */
@Immutable
data class Todo(val id: String, val text: String, val active: String?, val status: TodoStatus)

/**
 * A rewind's result: the session that carries on, the message for its prompt box, and
 * [originalStays]: why the session it replaces is still there (null when it's gone, as it should be):
 * the server's words, or the app's for an older server, which always leaves it.
 */
data class Rewound(val sessionId: String, val text: String, val files: List<Attachment>, val originalStays: String? = null)

/**
 * The chat's own calls to the Mac: the usage strip, Claude's to-do list and "Rewind to here".
 */
object ChatRepo {
    private fun api(): Api {
        val p = Core.pairing ?: throw HubException(Core.platform.strings.getString(Str.chat_err_mac))
        return Api(p.baseUrl, p.token)
    }

    private fun fail(e: Throwable): Throwable = when {
        e is CancellationException -> e
        e is ApiException && e.serverMessage != null -> HubException(e.serverMessage)
        // A Mac that doesn't have these yet answers 404 with no message of its own.
        e is ApiException && e.status == 404 -> HubException(Core.platform.strings.getString(Str.chat_err_old_mac))
        e is HubException -> e
        else -> HubException(Core.platform.strings.getString(Str.chat_err_mac))
    }

    suspend fun usage(sessionId: String): Result<SessionUsage> = try {
        Result.success(parseUsage(api().get("/v1/sessions/$sessionId/usage").getJSONObject("usage")))
    } catch (e: CancellationException) {
        // Left the screen: not a failure to show ("StandaloneCoroutine was cancelled").
        throw e
    } catch (e: Throwable) {
        Result.failure(fail(e))
    }

    suspend fun todos(sessionId: String): Result<List<Todo>> = try {
        Result.success(parseTodos(api().get("/v1/sessions/$sessionId/todos")))
    } catch (e: CancellationException) {
        // Left the screen: not a failure to show ("StandaloneCoroutine was cancelled").
        throw e
    } catch (e: Throwable) {
        Result.failure(fail(e))
    }

    suspend fun rewind(sessionId: String, eventId: String): Result<Rewound> = try {
        val o = api().post("/v1/sessions/$sessionId/rewind", JSONObject().put("eventId", eventId))
        val id = o.obj("session")?.str("id") ?: throw HubException(Core.platform.strings.getString(Str.chat_err_mac))
        val files = o.arr("files")?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(Wire::attachment) } }.orEmpty()
        val stays = if (o.has("originalStays")) o.str("originalStays")?.takeIf { it.isNotBlank() } else Core.platform.strings.getString(Str.chat_rewound_older)
        Result.success(Rewound(id, o.str("text").orEmpty(), files, stays))
    } catch (e: CancellationException) {
        // Left the screen: not a failure to show ("StandaloneCoroutine was cancelled").
        throw e
    } catch (e: Throwable) {
        Result.failure(fail(e))
    }

    fun parseUsage(o: JSONObject): SessionUsage {
        val c = o.obj("context")
        val t = o.obj("tokens")
        return SessionUsage(
            model = o.str("model"),
            modelName = o.str("modelName"),
            contextUsed = c?.long("used"),
            contextWindow = c?.long("window"),
            contextPct = c?.long("pct")?.toInt(),
            contextExact = c?.bool("exact") == true,
            input = t?.long("input") ?: 0,
            output = t?.long("output") ?: 0,
            cacheRead = t?.long("cacheRead") ?: 0,
            cacheWrite = t?.long("cacheWrite") ?: 0,
            agentTokens = o.long("agentTokens") ?: 0,
            costUsd = o.dbl("costUsd"),
            costExact = o.bool("costExact"),
        )
    }

    fun parseTodos(o: JSONObject): List<Todo> {
        val a = o.arr("todos") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val t = a.optJSONObject(i) ?: return@mapNotNull null
            val text = t.str("text")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val status = when (t.str("status")) {
                "completed" -> TodoStatus.Done
                "in_progress" -> TodoStatus.Active
                else -> TodoStatus.Pending
            }
            Todo(t.str("id") ?: "$i", text, t.str("active")?.takeIf { it.isNotBlank() }, status)
        }
    }
}
