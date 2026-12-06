package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import kotlin.coroutines.cancellation.CancellationException
import org.json.JSONObject

/** One session's usage: the strip under the chat (model, context, tokens, cost). */
@Immutable
data class ChatSpend(
    val llm: String?,
    val modelCaption: String?,
    val windowUsed: Long?,
    val windowSize: Long?,
    val windowPercent: Int?,
    val windowExact: Boolean,
    val promptUnits: Long,
    val replyUnits: Long,
    val cacheHits: Long,
    val cacheFills: Long,
    val workerUnits: Long,
    val dollars: Double?,
    val preciseCost: Boolean,
) {
    /** The session's own tokens: the four counts added up ([workerUnits] is not part of it). */
    val units: Long get() = promptUnits + replyUnits + cacheHits + cacheFills
}

/** Where one to-do stands. */
enum class TaskStatus { Awaiting, Ongoing, Finished }

/** One entry of the agent's to-do list; [ongoing] is its wording while it is being worked on. */
@Immutable
data class Task(val ref: String, val content: String, val ongoing: String?, val standing: TaskStatus)

/** The answer to "rewind to here": the new session, the message to put back in the box and its files. */
data class WentBack(val chatId: String, val content: String, val documents: List<Enclosure>, val originalStays: String? = null)

/** A session's chat screen's own calls to the server on screen, and the readers of their answers. */
object ChatCalls {

    // ── The calls ─────────────────────────────────────────────────────────────────────────────────

    suspend fun spend(sessionId: String): Result<ChatSpend> = call { api ->
        val o = api.get("/api/chats/$sessionId/spend")
        readSpend(o.child("spend") ?: throw StationException(words(Str.thread_fault_computer)))
    }

    suspend fun tasks(sessionId: String): Result<List<Task>> = call { api ->
        readTasks(api.get("/api/chats/$sessionId/checklist"))
    }

    suspend fun backtrack(sessionId: String, eventId: String): Result<WentBack> = call { api ->
        parseRewound(api.send("/api/chats/$sessionId/go-back", JSONObject().put("postRef", eventId)))
    }

    // ── Reading the answers ───────────────────────────────────────────────────────────────────────

    /** Reads the `spend` object of `GET /api/chats/{chat}/spend`. */
    fun readSpend(o: JSONObject): ChatSpend {
        val context = o.child("windowTokens")
        val tokens = o.child("units")
        return ChatSpend(
            llm = o.text("llm"),
            modelCaption = o.text("modelCaption"),
            windowUsed = context?.bigNumber("consumed"),
            windowSize = context?.bigNumber("bucket"),
            windowPercent = context?.wholeNumber("percentUsed"),
            windowExact = context?.flag("precise") ?: false,
            promptUnits = tokens?.bigNumber("promptUnits") ?: 0L,
            replyUnits = tokens?.bigNumber("replyUnits") ?: 0L,
            cacheHits = tokens?.bigNumber("reusedUnits") ?: 0L,
            cacheFills = tokens?.bigNumber("storedUnits") ?: 0L,
            workerUnits = o.bigNumber("workerUnits") ?: 0L,
            dollars = o.real("dollars"),
            preciseCost = o.flag("preciseCost"),
        )
    }

    /** Reads the whole answer of `GET /api/chats/{chat}/checklist`. */
    fun readTasks(o: JSONObject): List<Task> {
        val list = o.list("checklist") ?: return emptyList()
        val out = ArrayList<Task>(list.length())
        for (i in 0 until list.length()) {
            val e = list.opt(i) as? JSONObject ?: continue
            val text = e.text("content")
            if (text.isNullOrBlank()) continue
            out += Task(
                ref = e.text("ref") ?: i.toString(),
                content = text,
                ongoing = e.text("ongoing")?.takeIf { it.isNotBlank() },
                standing = when (e.text("standing")) {
                    "completed" -> TaskStatus.Finished
                    "in_progress" -> TaskStatus.Ongoing
                    else -> TaskStatus.Awaiting
                },
            )
        }
        return out
    }

    // ── Inside ────────────────────────────────────────────────────────────────────────────────────

    private fun parseRewound(o: JSONObject): WentBack {
        val id = o.child("chat")?.text("ref")
        if (id.isNullOrBlank()) throw StationException(words(Str.thread_fault_computer))
        val list = o.list("documents")
        val files = ArrayList<Enclosure>()
        if (list != null) {
            for (i in 0 until list.length()) {
                val f = list.opt(i) as? JSONObject ?: continue
                Decode.enclosure(f)?.let { files += it }
            }
        }
        val stays = if (o.has("originalStays")) o.text("originalStays")?.takeIf { it.isNotBlank() } else words(Str.chat_rewound_older)
        return WentBack(chatId = id, content = o.text("content") ?: "", documents = files, originalStays = stays)
    }

    /** Runs [block] against the server paired at this moment; every failure but cancellation becomes a [StationException]. */
    private suspend fun <T> call(block: suspend (Caller) -> T): Result<T> {
        val pairing = Kernel.enrolment ?: return Result.failure(StationException(words(Str.thread_fault_computer)))
        return try {
            Result.success(block(Caller(pairing.address, pairing.secret)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(personal(e))
        }
    }

    private fun personal(e: Exception): StationException = when {
        e is StationException -> e
        e is CallerException && !e.sentence.isNullOrBlank() -> StationException(e.sentence.orEmpty()).also { it.initCause(e) }
        e is CallerException && e.httpCode == 404 -> StationException(words(Str.thread_fault_old_computer)).also { it.initCause(e) }
        else -> StationException(words(Str.thread_fault_computer)).also { it.initCause(e) }
    }

    private fun words(key: Str): String = Kernel.platform.strings.getString(key)
}
