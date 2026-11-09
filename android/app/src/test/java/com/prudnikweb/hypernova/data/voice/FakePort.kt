package com.prudnikweb.hypernova.data.voice

/** Plays the recognizer: records what the logic asks of it. */
class FakePort : SpeechPort {
    val opened = mutableListOf<Map<String, Any>>()
    val calls = mutableListOf<String>()
    var stops = 0
    var aborts = 0
    var closes = 0
    /** Set by the test while it's "inside a recognizer callback": opening then is a bug. */
    var insideCallback = false

    override fun open(extras: Map<String, Any>) {
        check(!insideCallback) { "a session was opened from inside a recognizer callback" }
        opened += extras
        calls += "open"
    }

    override fun stop() {
        stops++
        calls += "stop"
    }

    override fun abort() {
        aborts++
        calls += "abort"
    }

    override fun close() {
        check(!insideCallback) { "close was called from inside a recognizer callback" }
        closes++
        calls += "close"
    }
}
