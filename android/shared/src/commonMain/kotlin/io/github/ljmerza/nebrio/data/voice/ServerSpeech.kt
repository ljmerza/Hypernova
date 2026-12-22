package io.github.ljmerza.nebrio.data.voice

import io.github.ljmerza.nebrio.data.Station
import org.json.JSONObject

// Whether the owner's server can turn speech into words, and where it asks (docs/PROTOCOL.md, "Speech"). A failure from a
// server that hasn't it.
private const val SPEECH = "/api/speech"
const val SPEECH_LIVE = "/api/speech/live"

/** A server's own recognizer, which it fetches when asked to: [got] of [bytes] so far; [cannot]: why it can't have one; [trouble]: why the last try failed. */
data class SpeechModel(val condition: Condition, val got: Long, val bytes: Long, val cannot: String?, val trouble: String?) {
    enum class Condition { Absent, Fetching, Ready }

    val percent: Int get() = if (bytes <= 0) 0 else (got * 100 / bytes).toInt().coerceIn(0, 100)
}

/**
 * [at]: where the server looks for a recognizer it has already, as `host:port`; [isReady]: it can listen now, with that one
 * or its own. [model] is null from a server that can't have one of its own (an older one).
 */
data class SpeechServer(val at: String, val isReady: Boolean, val model: SpeechModel? = null)

suspend fun Station.speechServer(): Result<SpeechServer> = agentExt("GET", SPEECH).mapCatching(::speechWire)

/** Has the server fetch its own recognizer, some 500 MB. It answers at once; [speechServer] says how far it is. */
suspend fun Station.fetchSpeechModel(): Result<SpeechServer> = agentExt("PUT", "$SPEECH/model", JSONObject().put("isWanted", true)).mapCatching(::speechWire)

suspend fun Station.removeSpeechModel(): Result<SpeechServer> = agentExt("PUT", "$SPEECH/model", JSONObject().put("isWanted", false)).mapCatching(::speechWire)

internal fun speechWire(o: JSONObject): SpeechServer = SpeechServer(o.getString("at"), o.getBoolean("isReady"), o.optJSONObject("model")?.let(::modelWire))

private fun modelWire(o: JSONObject): SpeechModel? {
    val condition = when (o.optString("condition")) {
        "absent" -> SpeechModel.Condition.Absent
        "fetching" -> SpeechModel.Condition.Fetching
        "ready" -> SpeechModel.Condition.Ready
        else -> return null
    }
    fun words(key: String): String? = if (o.isNull(key)) null else o.optString(key).ifEmpty { null }
    return SpeechModel(condition, o.optLong("got"), o.optLong("bytes"), words("cannot"), words("trouble"))
}
