package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.changes.ChangeList
import com.prudnikweb.hypernova.data.changes.ChangesWords
import com.prudnikweb.hypernova.data.changes.FileDelta
import com.prudnikweb.hypernova.data.changes.readChangeList
import com.prudnikweb.hypernova.data.changes.readFileDelta
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The server's routes for the Changes screen and the session's git line (docs/PROTOCOL.md, "What changed").
 * Reading the answers is the shared part's (`data.changes`); this only asks, on whichever server is active.
 * A failure's message is the server's own words, or the part's general ones.
 */
object ChangesRepo {
    private const val DIFF_ANSWER_MAX = 2L * 1024 * 1024

    suspend fun load(sessionId: String, all: Boolean = false): Result<ChangeList> =
        ask({ it.get("/api/chats/$sessionId/git-status" + if (all) "?everything=1" else "") }) { readChangeList(it.getJSONObject("gitStatus")) }

    suspend fun diff(sessionId: String, path: String): Result<FileDelta> =
        ask({ it.get("/api/chats/$sessionId/git-status/patch?location=${Api.q(path)}", max = DIFF_ANSWER_MAX) }) { readFileDelta(path, it) }

    private suspend fun <T> ask(request: suspend (Api) -> JSONObject, read: (JSONObject) -> T): Result<T> {
        val server = Core.pairing ?: return Result.failure(HubException(ChangesWords.couldNotLoad))
        return try {
            val answer = request(Api(server.baseUrl, server.token))
            Result.success(withContext(Dispatchers.Default) { read(answer) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(HubException((e as? ApiException)?.serverMessage ?: ChangesWords.couldNotLoad))
        }
    }
}
