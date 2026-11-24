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
        val o = api.get("/api/chats/$sessionId/spend")
        parseUsage(o.obj("spend") ?: throw HubException(words(Str.chat_err_mac)))
    }

    suspend fun todos(sessionId: String): Result<List<Todo>> = call { api ->
        parseTodos(api.get("/api/chats/$sessionId/checklist"))
    }

    suspend fun rewind(sessionId: String, eventId: String): Result<Rewound> = call { api ->
        parseRewound(api.post("/api/chats/$sessionId/go-back", JSONObject().put("postRef", eventId)))
    }

    // ── Reading the answers ───────────────────────────────────────────────────────────────────────

    /** Reads the `spend` object of `GET /api/chats/{chat}/spend`. */
    fun parseUsage(o: JSONObject): SessionUsage {
        val context = o.obj("windowTokens")
        val tokens = o.obj("units")
        return SessionUsage(
            model = o.str("llm"),
            modelName = o.str("modelCaption"),
            contextUsed = context?.long("consumed"),
            contextWindow = context?.long("bucket"),
            contextPct = context?.int("percentUsed"),
            contextExact = context?.bool("precise") ?: false,
            input = tokens?.long("promptUnits") ?: 0L,
            output = tokens?.long("replyUnits") ?: 0L,
            cacheRead = tokens?.long("reusedUnits") ?: 0L,
            cacheWrite = tokens?.long("storedUnits") ?: 0L,
            agentTokens = o.long("workerUnits") ?: 0L,
            costUsd = o.dbl("dollars"),
            costExact = o.bool("preciseCost"),
        )
    }

    /** Reads the whole answer of `GET /api/chats/{chat}/checklist`. */
    fun parseTodos(o: JSONObject): List<Todo> {
        val list = o.arr("checklist") ?: return emptyList()
        val out = ArrayList<Todo>(list.length())
        for (i in 0 until list.length()) {
            val e = list.opt(i) as? JSONObject ?: continue
            val text = e.str("content")
            if (text.isNullOrBlank()) continue
            out += Todo(
                id = e.str("ref") ?: i.toString(),
                text = text,
                active = e.str("ongoing")?.takeIf { it.isNotBlank() },
                status = when (e.str("standing")) {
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
        val id = o.obj("chat")?.str("ref")
        if (id.isNullOrBlank()) throw HubException(words(Str.chat_err_mac))
        val list = o.arr("documents")
        val files = ArrayList<Attachment>()
        if (list != null) {
            for (i in 0 until list.length()) {
                val f = list.opt(i) as? JSONObject ?: continue
                Wire.attachment(f)?.let { files += it }
            }
        }
        val stays = if (o.has("originalStays")) o.str("originalStays")?.takeIf { it.isNotBlank() } else words(Str.chat_rewound_older)
        return Rewound(sessionId = id, text = o.str("content") ?: "", files = files, originalStays = stays)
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
