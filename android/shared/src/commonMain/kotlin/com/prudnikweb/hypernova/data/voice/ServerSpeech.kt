package com.prudnikweb.hypernova.data.voice

import com.prudnikweb.hypernova.data.Station
import org.json.JSONObject

// Whether the owner's server can turn speech into words, and where it asks (docs/PROTOCOL.md, "Speech"). A failure from a
// server that hasn't it.
private const val SPEECH = "/api/speech"
const val SPEECH_LIVE = "/api/speech/live"

/** [at]: the recognizer's `host:port` as the server sees it; [isReady]: it answered just now. */
data class SpeechServer(val at: String, val isReady: Boolean)

suspend fun Station.speechServer(): Result<SpeechServer> = agentExt("GET", SPEECH).mapCatching(::speechWire)

internal fun speechWire(o: JSONObject): SpeechServer = SpeechServer(o.getString("at"), o.getBoolean("isReady"))
