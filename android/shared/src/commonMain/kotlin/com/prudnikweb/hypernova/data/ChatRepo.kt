// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import kotlin.coroutines.cancellation.CancellationException
import org.json.JSONObject

/** One session's usage: the strip under the chat (model, context, tokens, cost). */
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
    /** The session's own tokens: the four counts added up ([agentTokens] is not part of it). */
    val tokens: Long get() = input + output + cacheRead + cacheWrite
}

/** Where one to-do stands. */
enum class TodoStatus { Pending, Active, Done }

/** One entry of the agent's to-do list; [active] is its wording while it is being worked on. */
@Immutable
data class Todo(val id: String, val text: String, val active: String?, val status: TodoStatus)

/** The answer to "rewind to here": the new session, the message to put back in the box and its files. */
data class Rewound(val sessionId: String, val text: String, val files: List<Attachment>, val originalStays: String? = null)

/** A session's chat screen's own calls to the server on screen, and the readers of their answers. */
object ChatRepo {

    // ── The calls ─────────────────────────────────────────────────────────────────────────────────

    suspend fun usage(sessionId: String): Result<SessionUsage> = call { api ->
        val o = api.get("/v1/sessions/$sessionId/usage")
        parseUsage(o.obj("usage") ?: throw HubException(words(Str.chat_err_mac)))
    }

    suspend fun todos(sessionId: String): Result<List<Todo>> = call { api ->
        parseTodos(api.get("/v1/sessions/$sessionId/todos"))
    }

    suspend fun rewind(sessionId: String, eventId: String): Result<Rewound> = call { api ->
        parseRewound(api.post("/v1/sessions/$sessionId/rewind", JSONObject().put("eventId", eventId)))
    }

    // ── Reading the answers ───────────────────────────────────────────────────────────────────────

    /** Reads the `usage` object of `GET /v1/sessions/{id}/usage`. */
    fun parseUsage(o: JSONObject): SessionUsage {
        val context = o.obj("context")
        val tokens = o.obj("tokens")
        return SessionUsage(
            model = o.str("model"),
            modelName = o.str("modelName"),
            contextUsed = context?.long("used"),
            contextWindow = context?.long("window"),
            contextPct = context?.int("pct"),
            contextExact = context?.bool("exact") ?: false,
            input = tokens?.long("input") ?: 0L,
            output = tokens?.long("output") ?: 0L,
            cacheRead = tokens?.long("cacheRead") ?: 0L,
            cacheWrite = tokens?.long("cacheWrite") ?: 0L,
            agentTokens = o.long("agentTokens") ?: 0L,
            costUsd = o.dbl("costUsd"),
            costExact = o.bool("costExact"),
        )
    }

    /** Reads the whole answer of `GET /v1/sessions/{id}/todos`. */
    fun parseTodos(o: JSONObject): List<Todo> {
        val list = o.arr("todos") ?: return emptyList()
        val out = ArrayList<Todo>(list.length())
        for (i in 0 until list.length()) {
            val e = list.opt(i) as? JSONObject ?: continue
            val text = e.str("text")
            if (text.isNullOrBlank()) continue
            out += Todo(
                id = e.str("id") ?: i.toString(),
                text = text,
                active = e.str("active")?.takeIf { it.isNotBlank() },
                status = when (e.str("status")) {
                    "completed" -> TodoStatus.Done
                    "in_progress" -> TodoStatus.Active
                    else -> TodoStatus.Pending
                },
            )
        }
        return out
    }

    // ── Inside ────────────────────────────────────────────────────────────────────────────────────

    private fun parseRewound(o: JSONObject): Rewound {
        val id = o.obj("session")?.str("id")
        if (id.isNullOrBlank()) throw HubException(words(Str.chat_err_mac))
        val list = o.arr("files")
        val files = ArrayList<Attachment>()
        if (list != null) {
            for (i in 0 until list.length()) {
                val f = list.opt(i) as? JSONObject ?: continue
                Wire.attachment(f)?.let { files += it }
            }
        }
        val stays = if (o.has("originalStays")) o.str("originalStays")?.takeIf { it.isNotBlank() } else words(Str.chat_rewound_older)
        return Rewound(sessionId = id, text = o.str("text") ?: "", files = files, originalStays = stays)
    }

    /** Runs [block] against the server paired at this moment; every failure but cancellation becomes a [HubException]. */
    private suspend fun <T> call(block: suspend (Api) -> T): Result<T> {
        val pairing = Core.pairing ?: return Result.failure(HubException(words(Str.chat_err_mac)))
        return try {
            Result.success(block(Api(pairing.baseUrl, pairing.token)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(personal(e))
        }
    }

    private fun personal(e: Exception): HubException = when {
        e is HubException -> e
        e is ApiException && !e.serverMessage.isNullOrBlank() -> HubException(e.serverMessage.orEmpty()).also { it.initCause(e) }
        e is ApiException && e.status == 404 -> HubException(words(Str.chat_err_old_mac)).also { it.initCause(e) }
        else -> HubException(words(Str.chat_err_mac)).also { it.initCause(e) }
    }

    private fun words(key: Str): String = Core.platform.strings.getString(key)
}
